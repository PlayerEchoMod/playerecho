package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

/** TNT 矿车轰炸的计划（design/tnt_minecart.md §2.2，AC-TNT-MINECART-1 的计算部分） */
class TntPlanTest {
    private static TntPlan.Settings settings(int waves, int gap, int gates, int carts, int speed, int spread) {
        TntPlan.Settings s = new TntPlan.Settings();
        s.waves = waves; s.gap = gap; s.gates = gates; s.carts = carts; s.speed = speed; s.spread = spread;
        s.clamp();
        return s;
    }

    @Test void defaultsAndClamp() {
        TntPlan.Settings s = new TntPlan.Settings();
        assertEquals(List.of(4, 20, TntPlan.GATES_HALF, 1, 15, 10), List.of(s.waves, s.gap, s.gates, s.carts, s.speed, s.spread), "default speed 0.15 (11-12 second ruling)");
        s = settings(99, 1, 999, 9, 150, 90);
        assertEquals(List.of(16, 5, 128, 4, 40, 30), List.of(s.waves, s.gap, s.gates, s.carts, s.speed, s.spread), "speed above 0.40 clamps to 0.40");
        s = settings(0, 500, -3, 0, -7, -5);
        assertEquals(List.of(1, 100, TntPlan.GATES_HALF, 1, TntPlan.SPEED_AUTO, 0), List.of(s.waves, s.gap, s.gates, s.carts, s.speed, s.spread));
        assertEquals(0, settings(1, 5, 1, 1, 0, 0).speed, "0.00 is a speed, not auto");
        assertEquals("0.15 格/tick", TntPlan.speedLabel(15));
        assertEquals("auto", TntPlan.speedArg(TntPlan.SPEED_AUTO));
        assertEquals("0.40", TntPlan.speedArg(40));
    }

    /** 每波门数：一半向上取整、不多于已开的 */
    @Test void gatesPerWave() {
        assertEquals(4, TntPlan.gatesPerWave(TntPlan.GATES_HALF, 8));
        assertEquals(5, TntPlan.gatesPerWave(TntPlan.GATES_HALF, 9));
        assertEquals(1, TntPlan.gatesPerWave(TntPlan.GATES_HALF, 1));
        assertEquals(3, TntPlan.gatesPerWave(5, 3));
        assertEquals(0, TntPlan.gatesPerWave(5, 0));
    }

    /** 总数 ≤ 256：没超不动；超了每波上限 ⌊256 ÷ 波数⌋，先减每门辆数再减门数，实际数写进说明 */
    @Test void capTightensAndReportsTheActualNumbers() {
        TntPlan.Plan p = TntPlan.plan(new TntPlan.Settings(), 24);
        assertEquals(new TntPlan.Plan(4, 20, 12, 1, 48, false), p);
        assertFalse(p.summary().contains("收紧"));
        p = TntPlan.plan(settings(16, 20, 128, 4, 6, 10), 128);
        assertTrue(p.tightened() && p.total() <= TntPlan.TOTAL_CAP, p.toString());
        assertEquals(1, p.cartsPerGate());
        assertEquals(16, p.gatesPerWave());
        assertEquals(256, p.total());
        assertTrue(p.summary().contains("16 波 × 16 座门 × 1 辆 = 256 辆") && p.summary().contains("收紧"), p.summary());
        p = TntPlan.plan(settings(8, 20, 8, 4, 6, 10), 8);   // 8 × 8 × 4 = 256：正好不收紧
        assertEquals(new TntPlan.Plan(8, 20, 8, 4, 256, false), p);
        p = TntPlan.plan(settings(8, 20, 16, 4, 6, 10), 16); // 8 × 16 × 4 = 512 → 每波 32：每门 2 辆 × 16 座
        assertEquals(new TntPlan.Plan(8, 20, 16, 2, 256, true), p);
        for (int w = 1; w <= 16; w++) for (int g = 1; g <= 128; g += 7) for (int n = 1; n <= 4; n++) {
            TntPlan.Plan q = TntPlan.plan(settings(w, 20, g, n, 6, 10), 128);
            assertTrue(q.total() <= TntPlan.TOTAL_CAP && q.gatesPerWave() >= 1 && q.cartsPerGate() >= 1, q.toString());
            assertTrue(q.gatesPerWave() <= g && q.cartsPerGate() <= n, "only ever tightened: " + q);
            assertEquals(q.waves() * q.gatesPerWave() * q.cartsPerGate(), q.total());
        }
    }

    /** 每波不放回抽门：互不重复、都在已开范围内；每波重新抽，各波的门集合不全相同 */
    @Test void gatesAreRedrawnEachWave() {
        TntPlan.Schedule s = new TntPlan.Schedule(TntPlan.plan(settings(8, 20, 5, 2, 6, 10), 24), 24, Rng.seeded(42));
        for (int t = 0; t <= 7 * 20; t++) {
            s.advance(t);
            s.take(0);
        }
        assertEquals(8, s.drawn.size());
        Set<Set<Integer>> distinct = new HashSet<>();
        for (List<Integer> wave : s.drawn) {
            assertEquals(5, wave.size());
            assertEquals(5, new HashSet<>(wave).size(), "no gate twice in one wave");
            for (int g : wave) assertTrue(g >= 0 && g < 24);
            distinct.add(new HashSet<>(wave));
        }
        assertTrue(distinct.size() > 1, "waves use different gate sets");
        assertEquals(8 * 5 * 2, s.launched);
        // 同一种子同一结果（按首领 / 轰炸的种子，可复现）
        TntPlan.Schedule again = new TntPlan.Schedule(TntPlan.plan(settings(8, 20, 5, 2, 6, 10), 24), 24, Rng.seeded(42));
        for (int t = 0; t <= 7 * 20; t++) again.advance(t);
        assertEquals(s.drawn, again.drawn);
        // 均匀：一门被抽中的频率 ≈ k / n
        int[] hits = new int[10];
        Rng rng = Rng.seeded(7);
        for (int i = 0; i < 20000; i++) for (int g : TntPlan.drawGates(10, 3, rng)) hits[g]++;
        for (int h : hits) assertEquals(0.3, h / 20000.0, 0.02);
    }

    /** 波次节拍：第 i 波在第 i × 波间隔 tick 排进队 */
    @Test void wavesFireOnTheGap() {
        TntPlan.Schedule s = new TntPlan.Schedule(TntPlan.plan(settings(4, 20, 2, 1, 6, 10), 4), 4, Rng.seeded(1));
        int[] at = new int[4];
        java.util.Arrays.fill(at, -1);
        for (int t = 0; t <= 100; t++) {
            int before = s.wavesDue;
            s.advance(t);
            for (int w = before; w < s.wavesDue; w++) at[w] = t;
            for (TntPlan.Launch l : s.take(0)) assertEquals(at[l.wave()], t, "launched the tick its wave is due when nothing is live");
        }
        assertArrayEquals(new int[]{0, 20, 40, 60}, at);
        assertTrue(s.done());
    }

    /** 同时存活 ≤ 64：多的留在队里顺延，按排队顺序出，一辆不丢 */
    @Test void liveCapDefersTheOverflow() {
        TntPlan.Plan plan = TntPlan.plan(settings(2, 5, 64, 2, 6, 10), 64); // 每波 64 × 2 = 128 → 收紧到 2 × 128？每波上限 128
        assertEquals(256, plan.total());
        TntPlan.Schedule s = new TntPlan.Schedule(plan, 64, Rng.seeded(3));
        int live = 0, maxLive = 0, ticks = 0, total = 0;
        java.util.ArrayDeque<Integer> ages = new java.util.ArrayDeque<>();
        while (!s.done() && ticks < 1000) {
            s.advance(ticks);
            List<TntPlan.Launch> l = s.take(live);
            live += l.size();
            total += l.size();
            for (int i = 0; i < l.size(); i++) ages.add(ticks);
            maxLive = Math.max(maxLive, live);
            // 每辆 30 tick 后炸掉
            while (!ages.isEmpty() && ticks - ages.peek() >= 30) { ages.poll(); live--; }
            ticks++;
        }
        assertTrue(s.done());
        assertEquals(256, total, "nothing dropped");
        assertEquals(TntPlan.LIVE_CAP, maxLive, "never above 64, and the cap is used");
        assertTrue(ticks > 30, "overflow deferred to later ticks: " + ticks);
        assertTrue(s.take(0).isEmpty());
    }

    /** 冷却 = 一次轰炸的总时长 + 200 tick（作者 11-12 题 3） */
    @Test void cooldownIsDurationPlus200() {
        assertEquals(3 * 20 + 200, TntPlan.plan(new TntPlan.Settings(), 8).cooldownTicks());
        assertEquals(200, TntPlan.plan(settings(1, 50, 1, 1, 6, 10), 8).cooldownTicks());
        assertEquals(15 * 100 + 200, TntPlan.plan(settings(16, 100, 1, 1, 6, 10), 8).cooldownTicks());
    }

    /** 0–0.4 的设置值原样用、方向不变（0.4 以内原版逐轴截断碰不到）；0 = 竖直落下 */
    @Test void speedIsUsedAsSet() {
        for (int sp : new int[]{0, 5, 15, 40}) {
            double[] v = TntPlan.velocity(10, 5, 10, settings(1, 20, 1, 1, sp, 0), Rng.seeded(1));
            assertEquals(sp / 100.0, Math.hypot(v[0], v[1]), 1e-9);
            assertTrue(Math.abs(v[0]) <= TntPlan.AXIS_CAP && Math.abs(v[1]) <= TntPlan.AXIS_CAP);
            if (sp > 0) assertEquals(0, TntPlan.angleDeg(v[0], v[1], 10, 5), 1e-6, "direction kept");
        }
    }

    /** 面板状态格：自动 → 0.00 → 0.05 → … → 0.40 → 自动，右键反向；不在格点上的先落到相邻格点 */
    @Test void speedCycles() {
        assertEquals(0, TntPlan.cycleSpeed(TntPlan.SPEED_AUTO, 1));
        assertEquals(TntPlan.SPEED_AUTO, TntPlan.cycleSpeed(40, 1));
        assertEquals(40, TntPlan.cycleSpeed(TntPlan.SPEED_AUTO, -1));
        assertEquals(20, TntPlan.cycleSpeed(15, 1));
        assertEquals(10, TntPlan.cycleSpeed(15, -1));
        assertEquals(15, TntPlan.cycleSpeed(12, 1));
        assertEquals(10, TntPlan.cycleSpeed(12, -1));
        int v = TntPlan.SPEED_AUTO, n = 0;
        do { v = TntPlan.cycleSpeed(v, 1); n++; } while (v != TntPlan.SPEED_AUTO && n < 50);
        assertEquals(10, n, "auto + 9 stops 0.00..0.40");
    }

    /** 威力：4.0 + 1.5 × min(落差 ÷ 10, 5)；落差 50 格以上不再增加；页上那一行 */
    @Test void powerGrowsWithTheDrop() {
        assertEquals(4.0, TntPlan.maxPower(0), 1e-12);
        assertEquals(5.5, TntPlan.maxPower(10), 1e-12);
        assertEquals(11.5, TntPlan.maxPower(50), 1e-12);
        assertEquals(11.5, TntPlan.maxPower(120), 1e-12);
        assertTrue(TntPlan.maxPower(13.4) > 6, "above a charged creeper (6) from 13.4 blocks");
        assertEquals("落差 12–30 格 → 威力 4.0–8.5", TntPlan.dropLine(12.3, 30.0));
        assertEquals(4, TntPlan.MIN_DROP, 1e-12);
        assertEquals(100, TntPlan.DUD_TICKS);
    }

    /** 路径与落点距离同一套原版步进 */
    @Test void pathMatchesTravel() {
        double[][] p = TntPlan.path(0.15, 80);
        assertEquals(0.15, p[0][0], 1e-12);
        assertEquals(-0.04, p[0][1], 1e-12);
        int t = 0;
        while (p[t][1] > -10) t++;
        double prevY = t == 0 ? 0 : p[t - 1][1], prevS = t == 0 ? 0 : p[t - 1][0];
        double f = (prevY + 10) / (prevY - p[t][1]);
        assertEquals(TntPlan.travel(0.15, 10), prevS + f * (p[t][0] - prevS), 1e-9);
    }

    /** 抽门只在给定的（够高的）门里抽 */
    @Test void scheduleDrawsOnlyCapableGates() {
        List<Integer> capable = List.of(2, 5, 7);
        TntPlan.Schedule s = new TntPlan.Schedule(TntPlan.plan(settings(6, 5, 2, 1, 15, 10), capable.size()), capable, Rng.seeded(5));
        for (int t = 0; t <= 30; t++) {
            s.advance(t);
            for (TntPlan.Launch l : s.take(0)) assertTrue(capable.contains(l.gate()), "gate " + l.gate());
        }
        assertEquals(6, s.drawn.size());
        for (List<Integer> w : s.drawn) assertTrue(capable.containsAll(w) && w.size() == 2, w.toString());
    }

    /** 散布：偏角在 ±散布 内、两侧都有；0 = 正对目标 */
    @Test void spreadStaysWithinTheAngle() {
        TntPlan.Settings s = settings(1, 20, 1, 1, 6, 10);
        Rng rng = Rng.seeded(9);
        double lo = 0, hi = 0;
        for (int i = 0; i < 2000; i++) {
            double[] v = TntPlan.velocity(3, 8, 10, s, rng);
            double a = Math.toDegrees(Math.atan2(v[1], v[0]) - Math.atan2(8, 3));
            assertTrue(Math.abs(a) <= 10 + 1e-9, "angle " + a);
            lo = Math.min(lo, a);
            hi = Math.max(hi, a);
        }
        assertTrue(lo < -8 && hi > 8, lo + " " + hi);
        double[] v = TntPlan.velocity(3, 8, 10, settings(1, 20, 1, 1, 6, 0), rng);
        assertEquals(0, TntPlan.angleDeg(v[0], v[1], 3, 8), 1e-9);
    }

    /** 原版离轨运动的落点距离：速度越大越远；飞行中水平速度每 tick × 0.95，所以有上限 */
    @Test void travelMatchesVanillaSteps() {
        // 手算：v = 0.4、落差 0.1：第 1 tick vy = −0.04 → y −0.04；s 0.4；第 2 tick vy = −0.038 − 0.04 = −0.078 → y −0.118 越过 −0.1
        double s = TntPlan.travel(0.4, 0.1);
        double expect = 0.4 + 0.4 * 0.95 * ((0.1 - 0.04) / 0.078);
        assertEquals(expect, s, 1e-9);
        assertTrue(TntPlan.travel(0.4, 10) > TntPlan.travel(0.2, 10));
        assertTrue(TntPlan.travel(0.4, 200) < 0.4 / 0.05 + 1e-9, "air drag bounds the range at v / 0.05");
    }

    /** 自动初速度：落到目标高度时的水平距离 = 门到目标的距离；够不着用上限；落差不到 1 格用上限 */
    @Test void autoSpeedLandsOnTheTarget() {
        for (double drop : new double[]{4, 8, 15, 30})
            for (double dist : new double[]{0.5, 2, 4, 6}) {
                double cap = 0.4;
                double v = TntPlan.autoSpeed(dist, drop, cap);
                assertTrue(v <= cap + 1e-12 && v >= TntPlan.AUTO_MIN, v + "");
                if (TntPlan.travel(cap, drop) > dist && v > TntPlan.AUTO_MIN) assertEquals(dist, TntPlan.travel(v, drop), 0.01, "drop " + drop + " dist " + dist);
                else assertTrue(TntPlan.travel(cap, drop) <= dist || TntPlan.travel(TntPlan.AUTO_MIN, drop) >= dist, "floored only when the target is closer than the minimum throw");
            }
        assertEquals(0.4, TntPlan.autoSpeed(50, 6, 0.4), 1e-12, "out of reach: full speed");
        assertEquals(0.4, TntPlan.autoSpeed(3, 0.5, 0.4), 1e-12, "no drop: full speed");
        assertEquals(TntPlan.AUTO_MIN, TntPlan.autoSpeed(0, 6.5, 0.4), 1e-12, "a gate right above the target still clears its 1-block platform");
        assertTrue(TntPlan.travel(TntPlan.AUTO_MIN, 1.5) >= 1.0, "the minimum clears the platform before dropping 1.5 blocks");
        TntPlan.Settings auto = settings(1, 20, 1, 1, TntPlan.SPEED_AUTO, 0);
        double[] v = TntPlan.velocity(3, 4, 10, auto, Rng.seeded(1));
        assertEquals(5, TntPlan.travel(Math.hypot(v[0], v[1]), 10), 0.01);
    }

}
