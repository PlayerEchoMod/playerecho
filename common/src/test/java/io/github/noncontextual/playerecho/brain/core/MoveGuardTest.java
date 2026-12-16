package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-MOVE-GUARD-1（design/end_campaign.md §2.0）：后果检查的推演与原版逐项对照（对照值用独立写的原版递推，不调被测代码），
 * 再验作者描述的地形（虚空边侧向上台阶）、跨空隙、平地跑跳、计划落点。
 */
class MoveGuardTest {
    /** 假世界：整块（或给定高度的）方块、虚空底部 */
    static final class Grid implements MoveGuard.World {
        final Map<Long, Double> tops = new HashMap<>();
        final Map<Long, Boolean> danger = new HashMap<>(), water = new HashMap<>();
        double bottom = 0;

        static long key(int x, int y, int z) {
            return ((long) x & 0xFFFFF) << 40 | ((long) y & 0xFFFFF) << 20 | ((long) z & 0xFFFFF);
        }

        Grid block(int x, int y, int z) {
            return block(x, y, z, 1.0);
        }

        Grid block(int x, int y, int z, double h) {
            tops.put(key(x, y, z), h);
            return this;
        }

        Grid fill(int x0, int y0, int z0, int x1, int y1, int z1) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) block(x, y, z);
            return this;
        }

        @Override
        public void boxes(double x0, double y0, double z0, double x1, double y1, double z1, List<double[]> out) {
            for (int x = (int) Math.floor(x0); x <= (int) Math.floor(x1); x++)
                for (int y = (int) Math.floor(y0) - 1; y <= (int) Math.floor(y1); y++)
                    for (int z = (int) Math.floor(z0); z <= (int) Math.floor(z1); z++) {
                        Double h = tops.get(key(x, y, z));
                        if (h != null) out.add(new double[]{x, y, z, x + 1, y + h, z + 1});
                    }
        }

        @Override
        public boolean danger(int x, int y, int z) {
            return danger.containsKey(key(x, y, z));
        }

        @Override
        public boolean water(int x, int y, int z) {
            return water.containsKey(key(x, y, z));
        }

        @Override
        public double bottom() {
            return bottom;
        }
    }

    private static final int MAX_FALL = 3;

    private static MoveGuard.Body stand(double x, double y, double z, float yaw) {
        // 站着时竖直速度带着一次重力：(0 − 0.08) × 0.98
        return new MoveGuard.Body(x, y, z, 0, -0.0784, 0, true, 0, yaw, false);
    }

    private static List<double[]> trace(MoveGuard.World w, MoveGuard.Body b, MoveGuard.Keys k, int hold) {
        List<double[]> t = new ArrayList<>();
        MoveGuard.simulate(w, b, k, true, hold, MAX_FALL, t);
        return t;
    }

    // ---------------- 与原版逐项对照 ----------------

    /** 地面加速与摩擦：移速 0.1 × 0.21600002 / 0.6³ × 输入 0.98，速度每 tick × 0.6 × 0.91；走路极速 0.21585、疾跑 0.2806 */
    @Test
    void groundAccelerationAndFriction() {
        Grid g = new Grid().fill(-50, 9, -2, 50, 9, 2);
        g.bottom = -64;
        float f = 0.6f, slip = f * 0.91f;
        for (boolean sprint : new boolean[]{false, true}) {
            List<double[]> t = trace(g, stand(0.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, sprint, false), 40);
            double accel = (float) (0.1 * (sprint ? 1.3 : 1)) * (0.21600002f / (f * f * f)) * 0.98f;
            double v = 0, x = 0.5;
            for (int i = 0; i < t.size(); i++) {
                v += accel;
                x += v;
                v *= slip;
                assertEquals(x, t.get(i)[0], 1e-6, "tick " + (i + 1) + " sprint " + sprint);
                assertEquals(10, t.get(i)[1], 1e-9);
            }
            double top = t.get(t.size() - 1)[0] - t.get(t.size() - 2)[0];
            assertEquals(sprint ? 0.2806 : 0.21585, top, 2e-4);
        }
    }

    /** 起跳 vy 0.42、之后 (vy − 0.08) × 0.98：顶点 1.2522 格、落回同层第 12 tick；疾跑跳起跳那一 tick 水平多 0.2 */
    @Test
    void jumpAndSprintJump() {
        Grid g = new Grid().fill(-50, 9, -2, 50, 9, 2);
        g.bottom = -64;
        List<double[]> t = trace(g, stand(0.5, 10, 0.5, 0f), new MoveGuard.Keys(0, 0, true, false, false), 1);
        double vy = 0.42, y = 10, peak = 10;
        int land = -1;
        for (int i = 0; i < t.size(); i++) {
            y += vy;
            vy = (vy - 0.08) * 0.98;
            if (y <= 10) {
                land = i + 1;
                break;
            }
            peak = Math.max(peak, y);
            assertEquals(y, t.get(i)[1], 1e-9, "tick " + (i + 1));
        }
        assertEquals(1.2522, peak - 10, 1e-4);
        assertEquals(12, land);
        assertEquals(12, t.size());
        assertEquals(10, t.get(t.size() - 1)[1], 1e-9);
        // 疾跑跳（yaw −90 = +x）：起跳 tick 先加 0.2，再加地面加速度、移动、× 0.546
        MoveGuard.Body run = new MoveGuard.Body(0.5, 10, 0.5, 0.2806 * 0.546, -0.0784, 0, true, 0, -90f, true);
        List<double[]> s = trace(g, run, new MoveGuard.Keys(1, 0, true, true, false), 1);
        float f = 0.6f;
        double v0 = 0.2806 * 0.546 + Math.sin(Math.toRadians(90)) * 0.2 + (float) (0.1 * 1.3) * (0.21600002f / (f * f * f)) * 0.98f;
        assertEquals(0.5 + v0, s.get(0)[0], 1e-6);
        assertEquals(10.42, s.get(0)[1], 1e-9);
    }

    /** 空中操控：每 tick 加 0.02（疾跑 0.026）× 0.98，再 × 0.91；竖直照自由下落 */
    @Test
    void airControlGravityDrag() {
        Grid g = new Grid();
        g.bottom = -200;
        for (boolean sprint : new boolean[]{false, true}) {
            MoveGuard.Body b = new MoveGuard.Body(0, 100, 0, 0.1, 0, 0, false, 0, -90f, sprint);
            List<double[]> t = trace(g, b, new MoveGuard.Keys(1, 0, false, sprint, false), 1);
            double a = (sprint ? 0.025999999f : 0.02f) * 0.98f, vx = 0.1, x = 0, vy = 0, y = 100;
            for (int i = 0; i < 15; i++) {
                vx += a;
                x += vx;
                vx *= 0.91f;
                y += vy;
                vy = (vy - 0.08) * 0.98;
                assertEquals(x, t.get(i)[0], 1e-6, "x tick " + (i + 1));
                assertEquals(y, t.get(i)[1], 1e-9, "y tick " + (i + 1));
            }
        }
    }

    /** 撞墙：位移裁到墙面（碰撞箱半宽 0.3），该分量速度清零；斜着撞只清撞上的那一轴 */
    @Test
    void wallCollision() {
        Grid g = new Grid().fill(-5, 9, -5, 5, 9, 5).fill(2, 10, -5, 2, 11, 5);
        g.bottom = -64;
        List<double[]> t = trace(g, stand(1.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, true, false), 20);
        double[] last = t.get(t.size() - 1);
        assertEquals(1.7, last[0], 1e-7);
        assertEquals(0, last[3], 0);
        // yaw −45：朝 +x、+z 斜走，x 被挡、z 继续走
        List<double[]> d = trace(g, stand(1.5, 10, 0.5, -45f), new MoveGuard.Keys(1, 0, false, false, false), 10);
        assertEquals(1.7, d.get(d.size() - 1)[0], 1e-7);
        assertTrue(d.get(d.size() - 1)[2] > 1.0);
    }

    /** 上台阶：0.5 高的台阶自动迈上（不跳），整块挡住；跳起来能上整块 */
    @Test
    void stepUp() {
        Grid g = new Grid().fill(-5, 9, -5, 12, 9, 5);
        for (int x = 3; x <= 12; x++) g.block(x, 10, 0, 0.5);
        g.bottom = -64;
        List<double[]> t = trace(g, stand(1.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, false, false), 20);
        assertEquals(10.5, t.get(t.size() - 1)[1], 1e-9);
        assertTrue(t.get(t.size() - 1)[0] > 3.3);
        Grid w = new Grid().fill(-5, 9, -5, 8, 9, 5).block(3, 10, 0);
        w.bottom = -64;
        List<double[]> u = trace(w, stand(1.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, false, false), 20);
        assertEquals(10, u.get(u.size() - 1)[1], 1e-9);
        assertEquals(2.7, u.get(u.size() - 1)[0], 1e-7);
        MoveGuard.Outcome o = MoveGuard.simulate(w, stand(2.6, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, true, false, false), true, MAX_FALL);
        assertTrue(o.safe());
        assertEquals(11, o.end().y(), 1e-9);
    }

    // ---------------- 作者描述的地形与验收单元 ----------------

    /**
     * 虚空边侧向上台阶（作者 11-01「方块前面是虚空，左边是高一格」）：下层桥沿 +x 到 x = 5 为止，正前方虚空；左边（−z）(5, 10, −1) 高一格，
     * 上层路从台阶往 −z 走。站在桥头、带着往 +x 走路的速度，斜着（偏 +x 50°）按 W + 跳：推演落进虚空 → 去掉跳、只走一步安全；转正（yaw 180）放行
     */
    static Grid stepEdge() {
        Grid g = new Grid().fill(0, 9, 0, 5, 9, 0).block(5, 10, -1).fill(5, 10, -5, 5, 10, -2);
        g.bottom = 0;
        return g;
    }

    @Test
    void sidewaysStepAtVoidEdge() {
        Grid g = stepEdge();
        MoveGuard.Body skew = new MoveGuard.Body(5.5, 10, 0.5, 0.1, -0.0784, 0, true, 0, 230f, false);
        MoveGuard.Keys k = new MoveGuard.Keys(1, 0, true, false, false);
        MoveGuard.Verdict v = MoveGuard.guard(g, skew, k, null, MAX_FALL);
        assertEquals(MoveGuard.Kind.VOID, v.before().kind(), v.before().toString());
        assertTrue(v.changed());
        assertFalse(v.keys().jump());
        assertTrue(v.after().safe());
        MoveGuard.Body straight = new MoveGuard.Body(5.5, 10, 0.5, 0, -0.0784, 0, true, 0, 180f, false);
        MoveGuard.Verdict s = MoveGuard.guard(g, straight, k, null, MAX_FALL);
        assertFalse(s.changed(), s.before().toString());
        assertTrue(s.before().safe());
        assertEquals(11, s.before().end().y(), 1e-9);
    }

    /** 跨 2 格空隙：站着起跳不疾跑落进虚空（去掉跳安全）；疾跑助跑到边上起跳落到对岸 */
    @Test
    void twoGapNeedsSprint() {
        Grid g = new Grid().fill(-4, 9, 0, 0, 9, 0).fill(3, 9, 0, 7, 9, 0);
        g.bottom = 0;
        MoveGuard.Verdict v = MoveGuard.guard(g, stand(0.8, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, true, false, false), null, MAX_FALL);
        assertEquals(MoveGuard.Kind.VOID, v.before().kind(), v.before().toString());
        assertTrue(v.changed());
        MoveGuard.Body run = new MoveGuard.Body(0.8, 10, 0.5, 0.2806 * 0.546, -0.0784, 0, true, 0, -90f, true);
        MoveGuard.Outcome o = MoveGuard.simulate(g, run, new MoveGuard.Keys(1, 0, true, true, false), true, MAX_FALL);
        assertTrue(o.safe(), o.toString());
        assertTrue(o.end().x() > 3);
    }

    /** 起跳包络的轨迹（LedgeGuard）：起点在前，逐 tick 到落地为止；疾跑跳一跳约 3–4 格、只往前不往旁边 */
    @Test
    void flightTraceRunsFromTakeoffToLanding() {
        Grid g = new Grid().fill(-30, 9, -3, 30, 9, 3);
        g.bottom = 0;
        double[] xs = new double[MoveGuard.HORIZON + 1], zs = new double[MoveGuard.HORIZON + 1];
        MoveGuard.Body run = new MoveGuard.Body(0.5, 10, 0.5, 0.2806 * 0.546, -0.0784, 0, true, 0, -90f, true);
        int n = MoveGuard.flight(g, run, new MoveGuard.Keys(1, 0, true, true, false), MAX_FALL, xs, zs);
        assertEquals(0.5, xs[0], 1e-9);
        assertTrue(n >= 10 && n <= 14, "about a dozen airborne ticks, got " + n);
        assertTrue(xs[n - 1] - xs[0] > 3 && xs[n - 1] - xs[0] < 5, "sprint jump reach " + (xs[n - 1] - xs[0]));
        for (int i = 0; i < n; i++) assertEquals(0.5, zs[i], 1e-6, "straight along the facing");
    }

    /** 平地正常跑跳不拦（疾跑连跳、侧移、刚落地再跳） */
    @Test
    void flatGroundRunJumpNotBlocked() {
        Grid g = new Grid().fill(-30, 9, -30, 30, 9, 30);
        g.bottom = 0;
        for (float yaw = -180; yaw < 180; yaw += 30) {
            MoveGuard.Body b = new MoveGuard.Body(0.5, 10, 0.5, 0.15, -0.0784, -0.1, true, 0, yaw, true);
            for (MoveGuard.Keys k : List.of(new MoveGuard.Keys(1, 0, true, true, false), new MoveGuard.Keys(1, 1, true, true, false),
                    new MoveGuard.Keys(0, -1, true, false, false), new MoveGuard.Keys(1, 0, false, true, false))) {
                MoveGuard.Verdict v = MoveGuard.guard(g, b, k, null, MAX_FALL);
                assertFalse(v.changed(), yaw + " " + k + " " + v.before());
            }
        }
    }

    /** 下高处：10 格高台边走下去。计划落点是走下去的那一格底下 → 放行；计划落点在别处（偏 4 格）→ 拦下（去掉 W 安全） */
    @Test
    void plannedDropMustMatch() {
        Grid g = new Grid().fill(-5, 19, -2, 0, 19, 2).fill(-5, 9, -5, 8, 9, 5);
        g.bottom = -64;
        MoveGuard.Body edge = new MoveGuard.Body(0.75, 20, 0.5, 0.18, -0.0784, 0, true, 0, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        MoveGuard.Verdict none = MoveGuard.guard(g, edge, w, null, MAX_FALL);
        assertEquals(MoveGuard.Kind.FALL, none.before().kind(), none.before().toString());
        assertTrue(none.changed());
        MoveGuard.Verdict good = MoveGuard.guard(g, edge, w, MoveGuard.Plan.land(new Vec3(1.5, 10, 0.5), "descend"), MAX_FALL);
        assertFalse(good.changed(), good.before().toString());
        MoveGuard.Verdict bad = MoveGuard.guard(g, edge, w, MoveGuard.Plan.land(new Vec3(5.5, 10, 0.5), "descend"), MAX_FALL);
        assertTrue(bad.changed(), bad.before().toString());
        assertEquals(0, bad.keys().forward());
        // 飞行段（鞘翅、风弹起飞）：推演模型管不到，按计划放行
        assertFalse(MoveGuard.guard(g, edge, w, MoveGuard.Plan.flight("elytra"), MAX_FALL).changed());
    }

    /** 已经在掉（全去掉也不安全）不干预；落进水不算摔；碰进危险格算不安全 */
    @Test
    void alreadyFallingWaterAndDanger() {
        Grid g = new Grid();
        g.bottom = 0;
        MoveGuard.Body air = new MoveGuard.Body(0.5, 30, 0.5, 0.2, -0.5, 0, false, 5, -90f, false);
        MoveGuard.Verdict v = MoveGuard.guard(g, air, new MoveGuard.Keys(1, 0, false, false, false), null, MAX_FALL);
        assertFalse(v.changed());
        assertFalse(v.before().safe());
        Grid pool = new Grid().fill(-5, 19, -2, 0, 19, 2);
        pool.bottom = -64;
        for (int x = 1; x <= 4; x++) for (int z = -2; z <= 2; z++) pool.water.put(Grid.key(x, 9, z), true);
        MoveGuard.Body edge = new MoveGuard.Body(0.75, 20, 0.5, 0.18, -0.0784, 0, true, 0, -90f, false);
        assertTrue(MoveGuard.simulate(pool, edge, new MoveGuard.Keys(1, 0, false, false, false), true, MAX_FALL).safe());
        Grid fire = new Grid().fill(-5, 9, -2, 5, 9, 2);
        fire.bottom = 0;
        fire.danger.put(Grid.key(1, 10, 0), true);
        MoveGuard.Verdict d = MoveGuard.guard(fire, stand(0.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, true, false), null, MAX_FALL);
        assertEquals(MoveGuard.Kind.DANGER, d.before().kind());
        assertTrue(d.changed());
    }

    @Test
    void deferredDropNeverRestoresRejectedVoidDangerOrUnmatchedLandingKeys() {
        MoveGuard.Body air = new MoveGuard.Body(.5, 30, .5, .2, -.5, 0, false, 5, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        MoveGuard.Plan wrong = MoveGuard.Plan.land(new Vec3(99.5, 10, .5), "descend.pearl");
        Grid voidWorld = new Grid();
        Grid fallWorld = new Grid().fill(-32, 9, -32, 32, 9, 32);
        Grid dangerWorld = new Grid().fill(-32, 9, -32, 32, 9, 32);
        for (int x = -32; x <= 32; x++) for (int z = -32; z <= 32; z++) dangerWorld.danger.put(Grid.key(x, 10, z), true);
        for (Grid g : new Grid[]{voidWorld, dangerWorld, fallWorld}) {
            var original = MoveGuard.guard(g, air, w, wrong, MAX_FALL, 4096);
            assertFalse(original.changed(), "ordinary already-falling policy remains unchanged: " + original);
            var strict = MoveGuard.guardDrop(g, air, w, wrong, MAX_FALL, 4096);
            assertFalse(strict.before().safe());
            assertTrue(strict.changed(), strict.toString());
            assertEquals(0, strict.keys().forward());
            assertEquals(0, strict.keys().strafe());
            assertFalse(strict.keys().jump());
            assertFalse(strict.keys().sprint());
        }
    }

    @Test
    void deferredDropKeepsTheExistingVerifiedLongLandingRule() {
        Grid g = new Grid().fill(-5, 19, -2, 0, 19, 2).fill(-5, 9, -5, 8, 9, 5);
        g.bottom = -64;
        MoveGuard.Body edge = new MoveGuard.Body(.75, 20, .5, .18, -.0784, 0, true, 0, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        var result = MoveGuard.guardDrop(g, edge, w, MoveGuard.Plan.land(new Vec3(1.5, 10, .5), "descend.pearl"), MAX_FALL, 4096);
        assertEquals(MoveGuard.Kind.FALL, result.before().kind());
        assertFalse(result.changed(), result.toString());
        assertEquals(w, result.keys());
    }

    /** 侧向上台阶的掉落侧：原地往虚空那边 A / D 走一步会出去时，去掉侧移 */
    @Test
    void strafeOffEdgeRemoved() {
        Grid g = new Grid().fill(0, 9, 0, 5, 9, 0);
        g.bottom = 0;
        // 朝 +x（yaw −90），左手 −z；桥只有 z = 0 一格宽，站在 z = 0.3 往左按 A
        MoveGuard.Body b = new MoveGuard.Body(2.5, 10, 0.15, 0, -0.0784, -0.15, true, 0, -90f, false);
        MoveGuard.Verdict v = MoveGuard.guard(g, b, new MoveGuard.Keys(1, 1, false, false, false), null, MAX_FALL);
        assertTrue(v.changed(), v.before().toString());
        assertEquals(0, v.keys().strafe());
    }

    /** 潜行贴边：潜行着往边外走不会走下去（原版 clipAtLedge） */
    @Test
    void sneakDoesNotWalkOff() {
        Grid g = new Grid().fill(0, 9, 0, 0, 9, 0);
        g.bottom = 0;
        MoveGuard.Outcome o = MoveGuard.simulate(g, stand(0.5, 10, 0.5, -90f), new MoveGuard.Keys(1, 0, false, false, true), true, 10, MAX_FALL, null);
        assertTrue(o.safe(), o.toString());
        assertTrue(o.end().x() < 1.3 + 1e-6);
    }

    /** 已经挂在桥头边上（碰撞箱只压住 0.04 格）、潜行：朝虚空起跳不安全、哪组键都停不稳——退而去掉跳和移动，挂着不动（GameTest 三次掉落的形状） */
    @Test
    void hangingAtRimDropsTheJump() {
        Grid g = stepEdge();
        MoveGuard.Body b = new MoveGuard.Body(6.26, 10, 0.5, 0.05, -0.0784, -0.06, true, 0, -172f, false);
        MoveGuard.Verdict v = MoveGuard.guard(g, b, new MoveGuard.Keys(1, 0, true, true, true), null, MAX_FALL);
        assertEquals(MoveGuard.Kind.VOID, v.before().kind(), v.before().toString());
        assertTrue(v.changed(), v.before() + " / " + v.after());
        assertFalse(v.keys().jump());
        assertNotEquals(MoveGuard.Kind.VOID, v.after().kind());
        assertNotEquals(MoveGuard.Kind.FALL, v.after().kind());
    }

    /** 推演落点旁边一列的计划落点：沿 x 偏 off 格，取让 floor(x) 变的那一边（按落点格核对必不相符） */
    private static Vec3 beside(MoveGuard.Outcome o, double off, double y) {
        double x = o.end().x(), frac = x - Math.floor(x);
        return new Vec3(frac < off ? x - off : x + off, y, o.end().z());
    }

    /**
     * AC-FIX-R5-9（v3_fixes_1105 R5-9 A 修订）：寻路走下去（path.down）计划下落 ≥ 2 格时不要求贴近计划格，落点能站、不危险、下落距离不超过放行落差就放行。
     * 6 格高台边按 W 走下去，计划落点放在推演落点旁边一列（偏 0.6 / 1.3 / 1.7 / 4 格）：放行；放行落差 5 &lt; 6、不带放行（按 maxFall）、不是 path.down 仍拦
     */
    @Test
    void ac_fix_r5_9_pathDownToleratesNeighbourColumn() {
        Grid g = new Grid().fill(-5, 19, -2, 0, 19, 2).fill(-5, 13, -5, 12, 13, 5);
        g.bottom = -64;
        MoveGuard.Body edge = new MoveGuard.Body(0.75, 20, 0.5, 0.18, -0.0784, 0, true, 0, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        MoveGuard.Outcome o = MoveGuard.simulate(g, edge, w, true, MAX_FALL);
        assertEquals(MoveGuard.Kind.FALL, o.kind(), o.toString());
        assertEquals(14, o.end().y(), 1e-9);
        for (double off : new double[]{0.6, 1.3, 1.7, 4}) {
            MoveGuard.Plan plan = MoveGuard.Plan.path(beside(o, off, 14), MoveGuard.Plan.PATH_DOWN);
            assertFalse(plan.inCell(o), off + " " + o);
            MoveGuard.Verdict v = MoveGuard.guard(g, edge, w, plan, MAX_FALL, 8);
            assertFalse(v.changed(), off + " " + v.before());
            MoveGuard.Verdict over = MoveGuard.guard(g, edge, w, plan, MAX_FALL, 5);
            assertTrue(over.changed(), off + " " + over.before());
            assertEquals(0, over.keys().forward());
            assertTrue(MoveGuard.guard(g, edge, w, plan, MAX_FALL).changed(), off + " no approval");
        }
        assertTrue(MoveGuard.guard(g, edge, w, MoveGuard.Plan.path(beside(o, 0.6, 14), "path.leap"), MAX_FALL, 8).changed());
    }

    /** AC-FIX-R5-9 修订：path.down 计划下落 ≥ 2 格、推演落点脚下是危险格（岩浆块之类）仍拦（去掉 W） */
    @Test
    void ac_fix_r5_9_pathDownStillBlocksDangerLanding() {
        Grid g = new Grid().fill(-5, 19, -2, 0, 19, 2).fill(-5, 13, -5, 12, 13, 5);
        g.bottom = -64;
        MoveGuard.Body edge = new MoveGuard.Body(0.75, 20, 0.5, 0.18, -0.0784, 0, true, 0, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        MoveGuard.Outcome o = MoveGuard.simulate(g, edge, w, true, MAX_FALL);
        double x = o.end().x(), z = o.end().z();
        for (int bx = (int) Math.floor(x - MoveGuard.HALF); bx <= (int) Math.floor(x + MoveGuard.HALF); bx++)
            for (int bz = (int) Math.floor(z - MoveGuard.HALF); bz <= (int) Math.floor(z + MoveGuard.HALF); bz++) g.danger.put(Grid.key(bx, 13, bz), true);
        MoveGuard.Verdict v = MoveGuard.guard(g, edge, w, MoveGuard.Plan.path(new Vec3(x, 14, z), MoveGuard.Plan.PATH_DOWN), MAX_FALL, 8);
        assertEquals(MoveGuard.Kind.DANGER, v.before().kind(), v.before().toString());
        assertTrue(v.changed());
        assertEquals(0, v.keys().forward());
    }

    /**
     * AC-FIX-R5-9：1 格台阶照旧按落点格零容差（守 AC-MOVE-GUARD-1）。maxFall −1 = 落下就算摔，只为让 1 格台阶的推演走到落点核对
     *（原版落差下 1 格本来是 SAFE / EDGE）；计划落点偏 0.6 格到旁边一列，matches 相符但仍拦
     */
    @Test
    void ac_fix_r5_9_oneBlockStepStaysInCell() {
        Grid g = new Grid().fill(-5, 13, -2, 0, 13, 2).fill(-5, 12, -5, 12, 12, 5);
        g.bottom = -64;
        MoveGuard.Body edge = new MoveGuard.Body(0.75, 14, 0.5, 0.18, -0.0784, 0, true, 0, -90f, false);
        MoveGuard.Keys w = new MoveGuard.Keys(1, 0, false, false, false);
        MoveGuard.Outcome o = MoveGuard.simulate(g, edge, w, true, -1);
        assertEquals(MoveGuard.Kind.FALL, o.kind(), o.toString());
        assertEquals(13, o.end().y(), 1e-9);
        MoveGuard.Plan plan = MoveGuard.Plan.path(beside(o, 0.6, 13), MoveGuard.Plan.PATH_DOWN);
        assertTrue(plan.matches(o));
        assertFalse(plan.inCell(o));
        MoveGuard.Verdict v = MoveGuard.guard(g, edge, w, plan, -1, 8);
        assertTrue(v.changed(), v.before().toString());
        assertEquals(0, v.keys().forward());
        // 计划落点就在推演落点那一格：放行
        assertFalse(MoveGuard.guard(g, edge, w, MoveGuard.Plan.path(new Vec3(o.end().x(), 13, o.end().z()), MoveGuard.Plan.PATH_DOWN), -1, 8).changed());
    }
}
