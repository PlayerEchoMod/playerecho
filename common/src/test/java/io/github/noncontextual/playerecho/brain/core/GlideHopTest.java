package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 短程鞘翅跳（作者 2026-11-17，design/role_travel.md「2026-11-17 短程滑翔」）：GlideHop 的推演、选俯仰、放不放烟花。
 * 闭环用原版滑翔 / 烟花物理（Ballistics）在方块格子世界里飞：每 tick 决定一次，俯仰每 tick 至多转 15°，烟花推 40 tick（三级最短）
 */
class GlideHopTest {
    /** 沿 +x 的二维地形（z 不限）：solid(x, y) 按格 */
    interface Terrain { boolean solid(int x, int y); }

    static GlideHop.Clear clear(Terrain t) {
        return (a, b, m) -> {
            double x0 = Math.min(a.x(), b.x()) - 0.3 - m, x1 = Math.max(a.x(), b.x()) + 0.3 + m;
            double y0 = Math.min(a.y(), b.y()) - m, y1 = Math.max(a.y(), b.y()) + 0.6 + m;
            for (int x = (int) Math.floor(x0); x <= (int) Math.floor(x1 - 1e-9); x++)
                for (int y = (int) Math.floor(y0); y <= (int) Math.floor(y1 - 1e-9); y++) if (t.solid(x, y)) return false;
            return true;
        };
    }

    /** wallHits = 水平撞上东西时的水平速度（原版撞墙伤害 = 10 × 速度差 − 3） */
    record Flight(boolean landed, double x, double y, double apex, int rockets, int ticks, double impactVy, double wallHit) {}

    static boolean DEBUG = false;
    static final double YAW = Ballistics.yawTo(1, 0);

    /** 原版滑翔体（0.6 见方）在 (x, y) 撞不撞 */
    static boolean hits(Terrain t, double x, double y) {
        for (int bx = (int) Math.floor(x - 0.3); bx <= (int) Math.floor(x + 0.3 - 1e-9); bx++)
            for (int by = (int) Math.floor(y); by <= (int) Math.floor(y + 0.6 - 1e-9); by++) if (t.solid(bx, by)) return true;
        return false;
    }

    /** 闭环：从 feet 跳起开翼，朝 goal 飞到着地 / 200 tick；移动按原版先竖直后水平分轴挡 */
    static Flight fly(Terrain t, Vec3 feet, Vec3 goal, int rockets) {
        return fly(t, feet, GlideHop.launchPos(feet, 1, 0, 0.5), GlideHop.launchVel(1, 0), goal, rockets, 15);
    }

    static Flight fly(Terrain t, Vec3 feet, Vec3 pos, Vec3 vel, Vec3 goal, int rockets) {
        return fly(t, feet, pos, vel, goal, rockets, -30);
    }

    /** 从 pos / vel 开翼（栏杆后原地起跳：脚高出地面约 0.8、竖直 0.1、没有水平速度） */
    /** pitch0 = 开翼那一刻的俯仰（GameTest 实测走下坑沿时约 15°，原地起跳时 −30°） */
    static Flight fly(Terrain t, Vec3 feet, Vec3 pos, Vec3 vel, Vec3 goal, int rockets, double pitch0) {
        return fly(t, feet, pos, vel, goal, rockets, pitch0, Double.NaN, null);
    }

    /** span = 往下短跳的俯仰曲线（GlideHop.decide），pitches 收每 tick 的实际俯仰 */
    static Flight fly(Terrain t, Vec3 feet, Vec3 pos, Vec3 vel, Vec3 goal, int rockets, double pitch0, double span, java.util.List<Double> pitches) {
        var clear = clear(t);
        double pitch = pitch0, apex = pos.y(), apexCap = Math.max(feet.y(), goal.y()) + FollowLiftHop.APEX, wallHit = 0;
        int boost = 0, used = 0;
        for (int tick = 1; tick <= 200; tick++) {
            double reach = boost == 0 ? GlideHop.reachPitch(pos, vel, YAW, goal, clear) : Double.NaN;
            boolean reaches = !Double.isNaN(reach);
            var d = GlideHop.decide(pos, vel, YAW, pitch, true, boost, used < rockets, 40, reach, reaches, goal, apexCap, span, false, clear);
            if (DEBUG) System.out.printf("t=%d pos=%.2f,%.2f v=%.2f,%.2f pitch=%.0f want=%.1f fire=%s boost=%d reach=%s sim=%s%n", tick, pos.x(), pos.y(), vel.x(), vel.y(), pitch, d.pitch(), d.fire(), boost, reaches, d.sim());
            pitch += Math.clamp(d.pitch() - pitch, -8, 8);
            if (pitches != null) pitches.add(pitch);
            if (d.fire()) { used++; boost = 40; }
            double[] v = {vel.x(), vel.y(), vel.z()};
            Vec3 look = Ballistics.direction(YAW, pitch);
            Ballistics.glideStep(v, look);
            double x = pos.x(), y = pos.y();
            if (hits(t, x, y + v[1])) {
                if (v[1] < 0) { var f = new Flight(true, x, Math.round(y * 2) / 2.0, apex, used, tick, v[1], wallHit); System.out.println("[glideHop] " + f); return f; }
                v[1] = 0;
            } else y += v[1];
            if (hits(t, x + v[0], y)) { wallHit = Math.max(wallHit, Math.abs(v[0])); v[0] = 0; } else x += v[0];
            if (boost > 0 && !d.fire()) { Ballistics.fireworkStep(v, look); boost--; }
            pos = new Vec3(x, y, 0); vel = new Vec3(v[0], v[1], 0);
            apex = Math.max(apex, y);
            if (y < -40) break;
        }
        return new Flight(false, pos.x(), pos.y(), apex, used, 200, vel.y(), wallHit);
    }

    /** 同层坑：x 0..width−1 挖空到 −30，其余 y &lt; 0 实心 */
    static Terrain gap(int width, int farDrop) {
        return (x, y) -> x < 0 ? y < 0 : x < width ? false : y < -farDrop;
    }

    /** helper constant holder mirroring FollowLift's hop apex allowance */
    static final class FollowLiftHop { static final double APEX = 2; }

    @Test void clickCoastsBeforeTheAttachedRocketMovesThePlayer() {
        GlideHop.Clear open = (a, b, m) -> true;
        Vec3 goal = new Vec3(80, 0, 0);
        var attached = GlideHop.simulate(new Vec3(5.48570, 12.00248, 0), new Vec3(.98570, .00248, 0), YAW, -10, 1, goal, 2, open);
        assertEquals(7.75880, attached.end().x(), .0002);
        assertEquals(12.15775, attached.end().y(), .0002);

        Vec3 pos = new Vec3(4.5, 12, 0), vel = new Vec3(1, 0, 0);
        for (boolean cut : new boolean[]{false, true}) {
            var d = GlideHop.decide(pos, vel, YAW, -6, true, 0, true, 20, Double.NaN, false, goal, 14, Double.NaN, cut, open);
            assertTrue(d.fire(), d.toString());
            double pitch = -6 + Math.clamp(d.pitch() + 6, -GlideHop.TURN, GlideHop.TURN);
            double[] v = {1, 0, 0};
            Ballistics.glideStep(v, YAW, pitch);
            Vec3 moved = new Vec3(v[0], v[1], v[2]);
            int ticks = cut ? GlideHop.PUSH_HORIZON : GlideHop.HORIZON;
            assertEquals(ticks, d.sim().ticks());
            var rest = GlideHop.simulate(pos.add(moved), moved, YAW, pitch, d.pitch(), 20, goal, ticks - 1, open);
            assertEquals(rest.end(), d.sim().end());
        }
    }

    @Test void sameLevelGapIsNotGlideReachable() {
        var t = gap(10, 0);
        assertFalse(GlideHop.glideReaches(GlideHop.launchPos(new Vec3(-0.5, 0, 0), 1, 0, 0.5), GlideHop.launchVel(1, 0), YAW, new Vec3(13, 0, 0), clear(t)),
                "a 10-block same-level gap from standstill needs a rocket");
    }

    @Test void sameLevelGapIsALowArcWithOneRocket() {
        var f = fly(gap(10, 0), new Vec3(-0.5, 0, 0), new Vec3(13, 0, 0), 5);
        assertTrue(f.landed() && f.x() >= 10 && Math.abs(f.y()) < 0.6, "lands on the far side: " + f);
        assertEquals(1, f.rockets(), "one rocket: " + f);
        assertTrue(f.apex() <= 6, "low arc, apex " + f.apex() + " (old close-platform climb went ~50 up)");
        assertTrue(f.impactVy() >= GlideHop.SAFE_VY - 0.05 && f.wallHit() < GlideHop.WALL_SPEED, "no fall / wall damage: " + f);
    }

    @Test void downhillHopGlidesWithoutRockets() {
        var t = gap(12, 6);
        Vec3 goal = new Vec3(15, -6, 0);
        assertTrue(GlideHop.glideReaches(GlideHop.launchPos(new Vec3(-0.5, 0, 0), 1, 0, 0.5), GlideHop.launchVel(1, 0), YAW, goal, clear(t)));
        var f = fly(t, new Vec3(-0.5, 0, 0), goal, 0);
        assertTrue(f.landed() && f.x() >= 12.3 && Math.abs(f.y() + 6) < 0.6, "glides onto the lower side: " + f);
        assertEquals(0, f.rockets());
        assertTrue(f.impactVy() >= GlideHop.SAFE_VY - 0.05, "no fall damage on touch-down: " + f);
    }

    /** 11-17 ac_flight_bridge_1_downhill：低 3 格、4 格宽，落点在对岸沿口后约 5.5 格；从走下沿口（低头约 15°）开翼，不放烟花落到对岸 */
    @Test void shortDownhillHopHoldsTheReachingPitch() {
        var t = gap(4, 3);
        Vec3 goal = new Vec3(5.5, -3, 0);
        assertTrue(GlideHop.glideReaches(GlideHop.launchPos(new Vec3(-0.5, 0, 0), 1, 0, 0.5), GlideHop.launchVel(1, 0), YAW, goal, clear(t)));
        var f = fly(t, new Vec3(-0.5, 0, 0), goal, 0);
        assertTrue(f.landed() && f.x() >= 4.3 && Math.abs(f.y() + 3) < 0.6, "glides onto the lower side, not into the gap: " + f);
        assertEquals(0, f.rockets());
    }

    @Test void downhillTooFarWithoutRocketsIsRefused() {
        // 走下沿口开翼（比原地跳起低约 1 格）：低 4 格、12 格宽的坑已经滑不到
        assertFalse(GlideHop.glideReaches(GlideHop.launchPos(new Vec3(-0.5, 0, 0), 1, 0, 0.5), GlideHop.launchVel(1, 0), YAW, new Vec3(14, -4, 0), clear(gap(12, 4))));
        var t = gap(40, 2);
        assertFalse(GlideHop.glideReaches(GlideHop.launchPos(new Vec3(-0.5, 0, 0), 1, 0, 0.5), GlideHop.launchVel(1, 0), YAW, new Vec3(42, -2, 0), clear(t)));
    }

    private static Terrain railing() {
        return (x, y) -> x < 0 ? y < 0 : x == 0 ? y < 2 : x < 24 ? y < -20 : y < -6;
    }

    @Test void onlyAReachableTurnCanFireAtTheRailing() {
        var clear = clear(railing());
        Vec3 pos = new Vec3(-0.6, 0.8, 0), vel = new Vec3(0, 0.1, 0), goal = new Vec3(26, -6, 0);
        var late = GlideHop.decide(pos, vel, YAW, -46, true, 0, true, 40, Double.NaN, false, goal, 2, Double.NaN, false, clear);
        var ready = GlideHop.decide(pos, vel, YAW, -54, true, 0, true, 40, Double.NaN, false, goal, 2, Double.NaN, false, clear);
        assertEquals(late.pitch(), ready.pitch());
        assertTrue(Math.abs(ready.pitch() + 54) > 20);
        assertFalse(late.fire(), late.toString());
        assertTrue(ready.fire(), ready.toString());
    }

    @Test void poweredFlareUsesHeightAfterThePendingDescent() {
        GlideHop.Clear open = (a, b, m) -> true;
        Vec3 pos = new Vec3(0, 4, 0), vel = new Vec3(.8, -1.3, 0), goal = new Vec3(20, 0, 0);
        var carried = GlideHop.simulate(pos, vel, YAW, 30, 45, 1, goal, 1, open);
        var coasting = GlideHop.simulate(pos, vel, YAW, 30, 45, 0, goal, 1, open);
        var leveling = GlideHop.simulate(pos, vel, YAW, 30, GlideHop.FLARE_PITCH, 0, goal, 1, open);
        assertEquals(leveling.end(), carried.end());
        assertNotEquals(coasting.end(), carried.end());
    }

    /** Case A（10_39_30）：栏杆在坑沿（按格算 2 格高，比 1.5 保守），坑 20 深，对岸低 6 格、落点 23 格外 */
    @Test void railingEdgeClimbsOutAndCrosses() {
        Terrain t = railing();
        var clear = clear(t);
        // 栏杆挡住起跳那一刻的纯滑翔
        Vec3 jump = new Vec3(-0.6, 0.8, 0), up = new Vec3(0, 0.1, 0);
        assertFalse(GlideHop.glideReaches(jump, up, YAW, new Vec3(26, -6, 0), clear));
        var f = fly(t, new Vec3(-0.6, 0, 0), jump, up, new Vec3(26, -6, 0), 5);
        assertTrue(f.landed() && f.x() >= 24 && Math.abs(f.y() + 6) < 0.6, "over the railing onto the lower side: " + f);
        assertTrue(f.rockets() <= 1, "at most one rocket: " + f);
        assertTrue(f.apex() <= 10, "apex " + f.apex());
        assertTrue(f.impactVy() >= GlideHop.SAFE_VY - 0.05 && f.wallHit() < GlideHop.WALL_SPEED, "no fall / wall damage: " + f);
    }

    /** Case B（10_41_13）：1 格宽的台沿，西边是墙，头顶 11 格有檐，东边是虚空，首领在 14 格外低 6 格的台子上 */
    @Test void ledgeOverVoidGlidesDownUnderTheEave() {
        Terrain t = (x, y) -> x < -1 ? y < 12 : x == -1 ? y < 0 || y == 11 : x <= 1 ? y == 11 : x >= 12 && x < 20 ? y < -6 && y >= -8 : false;
        Vec3 goal = new Vec3(14.5, -6, 0);
        var f = fly(t, new Vec3(-0.5, 0, 0), goal, 5);
        assertTrue(f.landed() && f.x() >= 12 && Math.abs(f.y() + 6) < 0.6, "glides onto the lower platform: " + f);
        assertEquals(0, f.rockets(), "downhill within glide reach: no rocket");
        assertTrue(f.apex() < 11, "stays under the eave");
        assertTrue(f.impactVy() >= GlideHop.SAFE_VY - 0.05 && f.wallHit() < GlideHop.WALL_SPEED, "no fall / wall damage: " + f);
    }

    /**
     * 作者 11-17 录像场景 1（同层 10 格沟）：疾跑起跳、跳顶开翼（高 1.2、水平 0.26），一发烟花近平视推（GlideHop.PUSH_PITCH），每 tick 判「此刻换甲」的自由落体落点
     *（DiveCut.zoneDrop，上升中也算），落在对岸离沿口 ≥ 1.5 格（往回 1.5 格都有地）就换，之后无鞘翅抛物线。录像近平视三次：最高 +1.6–2.1、掉血 0、空中不掉头
     */
    @Test void sameLevelHopCutsThePushAndArcsOntoTheFarSide() {
        var t = gap(10, 0);
        var clear = clear(t);
        Vec3 feet = new Vec3(-0.5, 0, 0), goal = new Vec3(11.5, 0, 0);
        Vec3 pos = GlideHop.launchPos(feet, 1, 0, 0.5, true), vel = GlideHop.launchVel(1, 0, true);
        double pitch = GlideHop.PUSH_PITCH, apex = pos.y(), minVx = vel.x(), cutVy = Double.NaN;
        int boost = 0, used = 0, cut = -1, pushed = 0;
        for (int tick = 1; tick <= 80; tick++) {
            if (cut < 0 && used > 0) {
                var drop = DiveCut.zoneDrop(pos, vel, goal, 20, 3, true);
                // 对岸（x ≥ 10）往回 1.5 格、往前 0.6 格都有地
                if (drop != null && drop.land().x() - 1.5 - 0.3 >= 10) { cut = tick; cutVy = vel.y(); }
            }
            double[] v = {vel.x(), vel.y(), vel.z()};
            boolean firing = false;
            if (cut < 0) {
                var d = GlideHop.decide(pos, vel, YAW, pitch, true, boost, used < 1, 40, Double.NaN, false, goal, 2, Double.NaN, true, clear);
                pitch += Math.clamp(d.pitch() - pitch, -8, 8);
                firing = d.fire();
                if (firing) { used++; boost = 40; }
                Ballistics.glideStep(v, YAW, pitch);
            }
            double x = pos.x(), y = pos.y();
            if (hits(t, x, y + v[1])) {
                if (v[1] < 0) {
                    System.out.printf("[glideHop] cut hop: landed x=%.2f apex=%.2f pushed=%d cutTick=%d cutVy=%.2f ticks=%d%n", x, apex, pushed, cut, cutVy, tick);
                    assertTrue(x >= 11.5 && Math.abs(y) < 0.6, "lands on the far side at least 1.5 past its lip: x " + x);
                    assertEquals(1, used, "one rocket");
                    assertTrue(apex <= 2.5, "low arc: apex " + apex);
                    assertTrue(pushed <= 6, "the push is cut after a few ticks: " + pushed);
                    assertTrue(minVx > 0, "never turns back in the air");
                    return;
                }
                v[1] = 0;
            } else y += v[1];
            if (hits(t, x + v[0], y)) fail("hit the far wall at " + x + "," + y);
            x += v[0];
            if (cut >= 0) { v[0] *= 0.91; v[1] = (v[1] - 0.08) * 0.98; }
            else if (boost > 0 && !firing) { Ballistics.fireworkStep(v, Ballistics.direction(YAW, pitch)); boost--; pushed++; }
            pos = new Vec3(x, y, 0); vel = new Vec3(v[0], v[1], 0);
            apex = Math.max(apex, y); minVx = Math.min(minVx, v[0]);
        }
        fail("did not land: " + pos);
    }

    /**
     * 作者 11-17 录像场景 2（低 3 格、4 格宽）：疾跑起跳开翼，不放烟花；俯仰曲线开头低头、进场拉平（前 1/3 中位 18、后 1/3 中位 2）。
     * ac_flight_bridge_1_downhill 的形状：落点在对岸沿口后 3.5 格
     */
    @Test void shortDownhillDivesFirstThenFlattens() {
        var t = gap(4, 3);
        Vec3 feet = new Vec3(-0.5, 0, 0), goal = new Vec3(7.5, -3, 0);
        Vec3 pos = GlideHop.launchPos(feet, 1, 0, 0.5, true), vel = GlideHop.launchVel(1, 0, true);
        double span = Math.hypot(goal.x() - feet.x(), goal.z() - feet.z());
        assertTrue(GlideHop.glideReaches(pos, vel, YAW, goal, clear(t)), "sprint-jump launch reaches without a rocket");
        var pitches = new java.util.ArrayList<Double>();
        var f = fly(t, feet, pos, vel, goal, 0, 0, span, pitches);
        System.out.println("[glideHop] downhill pitches " + pitches);
        assertTrue(f.landed() && f.x() >= 4.3 && Math.abs(f.y() + 3) < 0.6, "glides onto the lower side: " + f);
        assertEquals(0, f.rockets());
        assertTrue(f.impactVy() >= GlideHop.SAFE_VY - 0.05 && f.wallHit() < GlideHop.WALL_SPEED, "no fall / wall damage: " + f);
        assertTrue(pitches.stream().limit(4).mapToDouble(Double::doubleValue).max().orElse(0) >= 12, "dives first: " + pitches);
        assertTrue(pitches.getLast() <= 6, "flattens for the touch-down: " + pitches);
    }

    @Test void descentPitchFollowsTheOwnerCurve() {
        assertEquals(20, GlideHop.descentPitch(1), 1e-9);
        assertEquals(2, GlideHop.descentPitch(0.1), 1e-9);
        assertTrue(GlideHop.descentPitch(0.5) >= 7 && GlideHop.descentPitch(0.5) <= 14, "mid third 7–14");
    }

    @Test void rocketOnlyWhenSlowAndNeeded() {
        assertTrue(GlideHop.wantRocket(false, true, 0.2, false));
        assertFalse(GlideHop.wantRocket(false, true, 1.3, false), "fast enough: no rocket");
        assertFalse(GlideHop.wantRocket(false, true, 0.2, true), "glide reaches: no rocket");
        assertFalse(GlideHop.wantRocket(true, true, 0.2, false), "one already pushing");
        assertFalse(GlideHop.wantRocket(false, false, 0.2, false), "no rockets");
    }

    @Test void blockedCandidatesAreNeverChosen() {
        // 正前方 3 格一堵到顶的墙：没有不撞的俯仰
        Terrain wall = (x, y) -> y < 0 || x == 3;
        var c = GlideHop.choose(new Vec3(0, 1, 0), new Vec3(1, 0, 0), YAW, 0, new Vec3(10, 0, 0), 10, clear(wall));
        assertTrue(Double.isNaN(c.pitch()), "every candidate hits the wall: " + c);
    }
}
