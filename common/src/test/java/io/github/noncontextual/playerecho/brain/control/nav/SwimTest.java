package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** docs/design/swimming.md：游泳的纯函数部分（操纵、气的预算、潜水者的节点与边、档表） */
class SwimTest {
    /** 档 3 的潜水者：满气 300、余量 40 */
    static final Swim.Caps DIVER = new Swim.Caps(true, AirBudget.planBudget(300, 0, 40), 0, Swim.SPRINT_SWIM);
    /** 档 1：疾跑游泳但不规划水下路 */
    static final Swim.Caps SURFACE = new Swim.Caps(false, AirBudget.planBudget(300, 0, 160), 0, Swim.SPRINT_SWIM);

    /** 运河：x 2..7（6 宽）、水 y −3..−1（3 深）、z −25..24（50 长），两岸是 y &lt; 0 的实地 */
    static PathSearchTest.Grid canal() {
        return new PathSearchTest.Grid().box(2, -3, -25, 7, -1, 24, Cell.WATER);
    }

    // ---------------- 档表 ----------------

    @Test void tierTable() {
        assertFalse(Swim.tier(0).sprintSwim());
        assertFalse(Swim.tier(0).dive());
        assertTrue(Swim.tier(1).sprintSwim());
        assertFalse(Swim.tier(1).dive());
        assertTrue(Swim.tier(2).dive());
        assertTrue(Swim.tier(3).dive());
        assertTrue(Swim.tier(3).margin() < Swim.tier(2).margin() && Swim.tier(2).margin() < Swim.tier(1).margin(), "higher tiers cut it finer");
        assertEquals(Swim.tier(3), Swim.tier(7), "clamped");
        assertEquals(Swim.tier(0), Swim.tier(-2), "clamped");
    }

    // ---------------- 操纵（SwimSteer） ----------------

    @Test void levelTargetSwimsLevel() {
        var o = SwimSteer.steer(0, 0, 0, 0, 0, 10, true, new SwimSteer.Out());
        assertEquals(SwimSteer.Mode.SWIM, o.mode);
        assertTrue(o.forward && o.sprint && !o.jump && !o.sneak);
        assertEquals(0, o.pitch, 1e-6);
        assertEquals(0, o.yaw, 1e-6, "+z is yaw 0");
        var e = SwimSteer.steer(0, 0, 0, 10, 0, 0, true, new SwimSteer.Out());
        assertEquals(-90, e.yaw, 1e-4, "+x is yaw -90");
    }

    /** 稳态坡度等于要的坡度（没被俯仰上限截住时）：竖直位移 / 水平位移 = dy / dh */
    @Test void pitchGivesTheWantedSlope() {
        for (double dy : new double[]{-4, -2, -1, -0.3, 0.3, 1, 2, 3}) {
            double dh = 6;
            double pitch = SwimSteer.pitchFor(dy, dh);
            double slope = SwimSteer.verticalSpeed(pitch) / SwimSteer.H_SPEED;
            assertEquals(dy / dh, slope, 1e-6, "dy " + dy + " pitch " + pitch);
            assertEquals(dy < 0, pitch > 0, "looking down to go down");
        }
    }

    @Test void steeperThanVanillaAllowsSaturates() {
        // 往下最陡约 0.317 / 0.196 = 1.62：要 3 的坡度时俯仰到底（−asin(−1) = 90，限到 80）
        assertEquals(SwimSteer.MAX_PITCH, SwimSteer.pitchFor(-6, 2), 1e-9);
        assertEquals(-SwimSteer.MAX_PITCH, SwimSteer.pitchFor(6, 2), 1e-9);
        assertEquals(0.317, SwimSteer.K_DOWN, 1e-3);
        assertEquals(0.242, SwimSteer.K_UP, 1e-3);
    }

    @Test void straightUpOrDownFloats() {
        var up = SwimSteer.steer(0, 0, 0, 0.2, 3, 0.2, true, new SwimSteer.Out());
        assertEquals(SwimSteer.Mode.FLOAT, up.mode);
        assertTrue(up.jump && !up.sprint && !up.sneak, "rise by jumping (swimUpward)");
        var down = SwimSteer.steer(0, 0, 0, 0.2, -3, 0.2, true, new SwimSteer.Out());
        assertTrue(down.sneak && !down.jump && !down.sprint, "sink by sneaking (knockDownwards)");
    }

    @Test void cannotSprintPaddles() {
        var o = SwimSteer.steer(0, 0, 0, 0, -2, 10, false, new SwimSteer.Out());
        assertEquals(SwimSteer.Mode.FLOAT, o.mode);
        assertTrue(o.forward && !o.sprint && !o.sneak, "hungry: paddle at the surface, no dive");
    }

    // ---------------- 气（AirBudget） ----------------

    @Test void airBudget() {
        assertEquals(300, AirBudget.ticks(300, 0), 1e-9);
        assertEquals(300 * 4 * AirBudget.SAFETY, AirBudget.ticks(300, 3), 1e-9, "Respiration III: 1/4 chance to lose air each tick");
        assertEquals(0, AirBudget.ticks(-5, 0), 1e-9);
        assertEquals(260, AirBudget.planBudget(300, 0, 40));
        assertEquals(0, AirBudget.startWet(300, 300, 0));
        assertEquals(100, AirBudget.startWet(200, 300, 0));
        // 底下 6 格、往上 7.4 tick / 格 ≈ 45 tick：档 3 余量 40 → 气剩 85 以下就上去
        assertFalse(AirBudget.mustSurface(90, 0, 40, 45));
        assertTrue(AirBudget.mustSurface(85, 0, 40, 45));
        assertTrue(AirBudget.mustSurface(300, 0, 40, Double.POSITIVE_INFINITY), "no known way up: always");
    }

    @Test void topUpBeforeADiveAndHysteresis() {
        assertTrue(AirBudget.topUp(150, 300, 0, 40, 200), "150 < 200 + 40: top up first");
        assertFalse(AirBudget.topUp(260, 300, 0, 40, 200));
        assertFalse(AirBudget.topUp(300, 300, 0, 40, 1000), "full: nothing to gain");
        assertFalse(AirBudget.refilled(250, 300, 0, 40, 200), "need 200 + 2 x 40");
        assertTrue(AirBudget.refilled(280, 300, 0, 40, 200));
        assertTrue(AirBudget.refilled(300, 300, 0, 40, 1000), "full ends it");
    }

    // ---------------- 节点与边（SwimSurface / SwimMoves） ----------------

    @Test void openWaterHasTheSameNodesAsW1() {
        var w1 = canal();
        var diver = canal().swim(DIVER);
        int nW1 = 0, nDiver = 0, nOld = 0;
        for (int x = 2; x <= 7; x++) for (int y = -3; y <= -1; y++) for (int z = -25; z <= 24; z++) {
            if (Moves.standable(w1, x, y, z)) nW1++;
            if (Moves.standable(diver, x, y, z)) nDiver++;
            if (SwimSurface.waterBody(w1, x, y, z)) nOld++;
        }
        assertEquals(900, nOld, "before W1 every water cell was a node");
        assertEquals(300, nW1);
        assertEquals(300, nDiver, "diving adds no node in open water");
        // 开阔运河里水节点的出边：潜入支不触发（邻列同高都是节点）
        List<int[]> out = new ArrayList<>();
        SwimMoves.expand(diver, 4, -1, 0, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertEquals(8, out.size());
        assertTrue(out.stream().allMatch(e -> e[1] == -1), "all at the surface");
    }

    @Test void crossingTheCanalCostsNoMoreSearchThanW1() {
        PathSearch w1 = PathSearchTest.run(canal(), 0, 0, 0, new Goal(10, 0, 0, 0), false);
        PathSearch d = PathSearchTest.run(canal().swim(DIVER), 0, 0, 0, new Goal(10, 0, 0, 0), false);
        assertEquals(Status.FOUND, d.status());
        assertTrue(d.expanded() <= w1.expanded(), "diver " + d.expanded() + " vs W1 " + w1.expanded());
        for (Path.Step st : d.path().steps()) if (st.x() >= 2 && st.x() <= 7) assertEquals(-1, st.y(), "surface: " + st);
    }

    /** 一堵墙从水面往上（桥面贴水）、下面 2 格是水：W1 过不去，潜水者从下面钻 */
    static PathSearchTest.Grid wallIntoWater(int gapTop) {
        // 池子 x 0..12、z −3..3、水 y −3..−1；x 6 一堵基岩墙 y gapTop+1..5（下面 y −3..gapTop 是水）；四周岸高 0 以上全是墙，只能游
        // 岸上 y 0..5 全是实心（没有陆路绕），池子上方 y 0..5 是空气
        return new PathSearchTest.Grid().box(-10, 0, -10, 22, 5, 10, Cell.SOLID).box(0, 0, -3, 12, 5, 3, Cell.OPEN)
                .box(0, -3, -3, 12, -1, 3, Cell.WATER).box(6, gapTop + 1, -3, 6, 5, 3, Cell.SOLID);
    }

    @Test void underABridgeDeckOnTheWater() {
        var w1 = wallIntoWater(-2);
        PathSearch a = PathSearchTest.run(w1, 2, -1, 0, new Goal(10, -1, 0, 0), false);
        assertNotEquals(Status.FOUND, a.status(), "W1 cannot get under the wall");
        var d = wallIntoWater(-2).swim(DIVER);
        assertTrue(Moves.standable(d, 6, -2, 0), "the cell right under the deck is the diver's node");
        assertFalse(Moves.standable(w1, 6, -2, 0), "W1 needs two cells there");
        PathSearch b = PathSearchTest.run(d, 2, -1, 0, new Goal(10, -1, 0, 0), false);
        assertEquals(Status.FOUND, b.status());
        assertTrue(b.path().steps().stream().anyMatch(s -> s.x() == 6 && s.y() == -2), "goes under: " + b.path().steps());
    }

    @Test void throughAOneHighGap() {
        // 只留 y −2 一格高的缝：墙 y −1..5 和 y −3
        var d = wallIntoWater(-2).swim(DIVER);
        d.box(6, -3, -3, 6, -3, 3, Cell.SOLID);
        assertTrue(Moves.standable(d, 6, -2, 0));
        PathSearch b = PathSearchTest.run(d, 2, -1, 0, new Goal(10, -1, 0, 0), false);
        assertEquals(Status.FOUND, b.status(), "a swimmer fits a one-high gap");
        var w1 = wallIntoWater(-2).box(6, -3, -3, 6, -3, 3, Cell.SOLID);
        assertNotEquals(Status.FOUND, PathSearchTest.run(w1, 2, -1, 0, new Goal(10, -1, 0, 0), false).status());
    }

    /** 下池 x 0..4、水 y −3..−1；x 5、z 0 一列瀑布水 y −3..5；上池 x 6..10、水 y 3..5、底 y 2；x 5..10 别处到 y 5 是实地（没有陆路上去） */
    static PathSearchTest.Grid waterfall() {
        return new PathSearchTest.Grid().box(5, 0, -2, 10, 2, 2, Cell.SOLID).box(5, 3, -2, 5, 5, 2, Cell.SOLID)
                .box(0, -3, -2, 4, -1, 2, Cell.WATER).box(5, -3, 0, 5, 5, 0, Cell.WATER).box(6, 3, -2, 10, 5, 2, Cell.WATER);
    }

    @Test void upAWaterfall() {
        var d = waterfall().swim(DIVER);
        List<int[]> out = new ArrayList<>();
        SwimMoves.expand(d, 4, -1, 0, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertTrue(out.stream().anyMatch(e -> e[0] == 5 && e[1] == 5), "rise edge to the top of the falling column");
        PathSearch s = PathSearchTest.run(d, 2, -1, 0, new Goal(8, 5, 0, 0), false);
        assertEquals(Status.FOUND, s.status());
        PathSearch w1 = PathSearchTest.run(waterfall(), 2, -1, 0, new Goal(8, 5, 0, 0), false);
        assertNotEquals(Status.FOUND, w1.status(), "W1 has no vertical water edge");
    }

    @Test void noRiseThroughADownwardBubbleColumn() {
        var d = waterfall().swim(DIVER);
        d.set(5, 0, 0, Cell.WATER | Cell.OPEN | Cell.DOWNDRAFT);
        List<int[]> out = new ArrayList<>();
        SwimMoves.expand(d, 4, -1, 0, (x, y, z, c, k, e) -> out.add(new int[]{x, y, z}));
        assertTrue(out.stream().noneMatch(e -> e[0] == 5 && e[1] > -1), "magma column drags down");
    }

    // ---------------- 气标签（PathSearch） ----------------

    /** 两个池子由一条长 len、一格见方、整段被盖住的水下通道连着（x 方向），唯一的路 */
    static PathSearchTest.Grid tunnel(int len) {
        var g = new PathSearchTest.Grid();
        g.box(-5, -3, -3, -1, -1, 3, Cell.WATER);
        g.box(0, -2, 0, len - 1, -2, 0, Cell.WATER);
        g.box(len, -3, -3, len + 4, -1, 3, Cell.WATER);
        // 通道上方到 y 5 都是实心（盖住、也挡住陆路），两池四周的岸墙到 y 5
        g.box(0, -1, -4, len - 1, 5, 4, Cell.SOLID).box(-6, 0, -4, len + 5, 5, -4, Cell.SOLID).box(-6, 0, 4, len + 5, 5, 4, Cell.SOLID);
        g.box(-6, 0, -4, -6, 5, 4, Cell.SOLID).box(len + 5, 0, -4, len + 5, 5, 4, Cell.SOLID);
        return g;
    }

    @Test void aTunnelLongerThanOneBreathIsNotPlanned() {
        // 60 格 × 5.6 tick ≈ 336 tick > 300 − 40：不规划
        PathSearch s = PathSearchTest.run(tunnel(60).swim(DIVER), -3, -1, 0, new Goal(62, -1, 0, 0), false);
        assertNotEquals(Status.FOUND, s.status());
        assertTrue(s.airRefused() > 0);
        // 40 格 ≈ 224 tick ≤ 260：一口气够
        PathSearch t = PathSearchTest.run(tunnel(40).swim(DIVER), -3, -1, 0, new Goal(42, -1, 0, 0), false);
        assertEquals(Status.FOUND, t.status(), "a sprint-swimmer does 40 blocks on one breath");
        // 水下呼吸 III：60 格也够。通道比搜索盒（起点 ± SEGMENT + 外扩）长：盒外照走换不了气的格与出口第一格，部分路径停在东池出口
        var resp = new Swim.Caps(true, AirBudget.planBudget(300, 3, 40), 0, Swim.SPRINT_SWIM);
        PathSearch r = PathSearchTest.run(tunnel(60).swim(resp), -3, -1, 0, new Goal(62, -1, 0, 0), false);
        Path.Step end = r.path().last();
        assertTrue(r.status() == Status.FOUND || end.x() >= 60 && !SwimSurface.covered(tunnel(60), end.x(), end.y(), end.z()), "through the tunnel: " + r.status() + " end " + end);
    }

    @Test void startingShortOfAirShortensTheBudget() {
        var tired = new Swim.Caps(true, AirBudget.planBudget(300, 0, 40), AirBudget.startWet(100, 300, 0), Swim.SPRINT_SWIM);
        // 起点在通道里（换不了气）、已经用掉 200（剩 60）：往东 30 格（168 tick）、往西 11 格（约 62 tick）都超出
        PathSearch s = PathSearchTest.run(tunnel(40).swim(tired), 10, -2, 0, new Goal(42, -1, 0, 0), false);
        assertNotEquals(Status.FOUND, s.status());
        var fresh = new Swim.Caps(true, AirBudget.planBudget(300, 0, 40), 0, Swim.SPRINT_SWIM);
        assertEquals(Status.FOUND, PathSearchTest.run(tunnel(40).swim(fresh), 10, -2, 0, new Goal(42, -1, 0, 0), false).status());
    }

    @Test void coveredCells() {
        var g = wallIntoWater(-2);
        assertFalse(SwimSurface.covered(g, 2, -1, 0), "open surface");
        assertTrue(SwimSurface.covered(g, 6, -2, 0), "under the deck");
        assertTrue(SwimSurface.covered(g, 2, -2, 0), "water above");
        assertFalse(SwimSurface.covered(g, 2, 0, 0), "dry");
    }
}
