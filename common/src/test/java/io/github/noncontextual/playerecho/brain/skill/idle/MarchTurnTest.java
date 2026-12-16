package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** fix-designs R6-4（作者 11-06「加真人式微转向」「行军加一个 3% 概率朝后看倒着往前走几秒」）：MarchTurn 与 ComposeDrive 行军段 */
class MarchTurnTest {
    private static final HabitView DEFAULTS = ComposeDriveTest.habit(Map.of());

    /** 倒走触发率：可倒走的 tick 每 20 个判一次，触发 / 判定 ≈ backwalkP（0.03）；判定次数 = 可倒走 tick / 20 */
    @Test
    void backwalkRatePerSecond() {
        MarchTurn m = new MarchTurn(7);
        long eligibleTicks = 0, starts = 0;
        boolean was = false;
        for (long t = 0; t < 3_000_000; t++) {
            boolean before = m.backwalking(t);
            m.tick(t, 0, true, true, DEFAULTS);
            boolean now = m.backwalking(t + 1);
            if (!before) eligibleTicks++;
            if (now && !was) starts++;
            was = now;
        }
        double rate = m.backwalks / (double) m.checks;
        System.out.printf("R6-4 unit: backwalk %d / %d checks = %.4f per eligible second (eligible ticks %d)%n", m.backwalks, m.checks, rate, eligibleTicks);
        assertEquals(starts, m.backwalks);
        assertEquals(eligibleTicks / MarchTurn.CHECK, m.checks, 1.0, "one check per 20 eligible ticks");
        assertEquals(0.03, rate, 0.003, "3% per second");
    }

    /** 每次倒走 U[40, 80] tick（2–4 秒），倒走中返回 180° */
    @Test
    void backwalkDuration() {
        MarchTurn m = new MarchTurn(11);
        HabitView always = ComposeDriveTest.habit(Map.of("compose.march.backwalkP", 1.0));
        int min = Integer.MAX_VALUE, max = 0, run = 0;
        for (long t = 0; t < 200_000; t++) {
            double y = m.tick(t, 0, true, true, always);
            if (y == 180) run++;
            else if (run > 0) {
                min = Math.min(min, run);
                max = Math.max(max, run);
                run = 0;
            }
        }
        System.out.printf("R6-4 unit: backwalk lengths %d..%d over %d backwalks%n", min, max, m.backwalks);
        assertTrue(m.backwalks > 1000);
        assertTrue(min >= MarchTurn.BACK_MIN && max <= MarchTurn.BACK_MAX, min + ".." + max);
        assertTrue(min <= MarchTurn.BACK_MIN + 2 && max >= MarchTurn.BACK_MAX - 2, "both ends reachable: " + min + ".." + max);
    }

    /** 不可倒走时不触发；进行中不可倒走 / 看路朝向转过 20° / 中间断了立即结束 */
    @Test
    void backwalkSafety() {
        HabitView always = ComposeDriveTest.habit(Map.of("compose.march.backwalkP", 1.0));
        MarchTurn m = new MarchTurn(3);
        for (long t = 0; t < 10_000; t++) assertNotEquals(180, m.tick(t, 0, true, false, always), "unsafe tick never backwalks");
        assertEquals(0, m.backwalks);

        // 进行中变得不安全：这一 tick 起不再朝后
        m = new MarchTurn(3);
        long t = startBackwalk(m, always, 0);
        assertEquals(180, m.tick(t, 0, true, true, always));
        assertNotEquals(180, m.tick(t + 1, 0, true, false, always), "hurt / enemy / edge ends it at once");
        assertFalse(m.backwalking(t + 2));

        // 首领转向：看路朝向转过 20° 结束，20° 内不结束
        m = new MarchTurn(4);
        t = startBackwalk(m, always, 0);
        assertEquals(180, m.tick(t, 15, true, true, always));
        assertNotEquals(180, m.tick(t + 1, 25, true, true, always), "path turned > 20 deg");

        // 中间断了（看路不自由 / 不在行军的 tick 不调）：倒走作废
        m = new MarchTurn(5);
        t = startBackwalk(m, always, 0);
        assertFalse(m.backwalking(t + 5), "a gap is not a continuing backwalk");
        assertNotEquals(180, m.tick(t + 5, 0, true, false, always));
    }

    /** 跑到刚开始倒走，返回下一个 tick */
    private static long startBackwalk(MarchTurn m, HabitView h, long from) {
        for (long t = from; t < from + 100; t++) if (m.tick(t, 0, true, true, h) == 180) return t + 1;
        fail("no backwalk within 100 ticks at p = 1");
        return -1;
    }

    /** 微转向：偏角 = 幅度 × [0.6, 1]、每次换到行进方向另一侧、半周期 = 周期 / 2 × [0.7, 1.3]；幅度夹在 [2, 15]；microOk 为假时 0 */
    @Test
    void microTurnShape() {
        for (double amp : new double[]{2, 6, 15}) {
            for (double period : new double[]{10, 20, 30, 45}) {
                HabitView h = ComposeDriveTest.habit(Map.of("compose.march.microTurn", amp, "compose.march.microTurnPeriod", period, "compose.march.backwalkP", 0.0));
                MarchTurn m = new MarchTurn((long) (amp * 100 + period));
                double prev = 0;
                long changedAt = -1;
                int changes = 0;
                for (long t = 0; t < 20_000; t++) {
                    double y = m.tick(t, 0, true, true, h);
                    assertTrue(Math.abs(y) <= amp + 1e-9, "within amplitude " + y);
                    if (y != prev) {
                        assertTrue(Math.abs(y) >= MarchTurn.SWING_LO * amp - 1e-9, "at least 0.6 x amplitude: " + y);
                        if (prev != 0) assertTrue(Math.signum(y) == -Math.signum(prev), "crosses the path direction");
                        if (changedAt >= 0) {
                            long half = t - changedAt;
                            assertTrue(half >= Math.max(3, Math.floor(period / 2 * 0.7)) && half <= Math.ceil(period / 2 * 1.3), "half period " + half);
                        }
                        changedAt = t;
                        changes++;
                        prev = y;
                    }
                }
                assertTrue(changes > 20_000 / period, "keeps drifting and correcting: " + changes);
            }
        }
        HabitView huge = ComposeDriveTest.habit(Map.of("compose.march.microTurn", 100.0, "compose.march.backwalkP", 0.0));
        MarchTurn m = new MarchTurn(1);
        for (long t = 0; t < 5000; t++) assertTrue(Math.abs(m.tick(t, 0, true, true, huge)) <= MarchTurn.AMP_HI + 1e-9, "clamped to 15");
        m = new MarchTurn(1);
        for (long t = 0; t < 5000; t++) assertEquals(0, m.tick(t, 0, false, false, DEFAULTS), "glancing / unsafe: no micro turn");
    }

    private static Snapshot safe() {
        Snapshot s = new Snapshot();
        s.self.travelGazeSafe = true;
        s.self.onGround = true;
        s.host.marching = true;
        s.host.navLookFree = true;
        s.host.navYaw = 0;
        return s;
    }

    /** 看向的偏航（相对看路朝向）：LOOK 申请的点相对眼睛的方位 */
    private static double lookYaw(Snapshot s, List<Intent> out) {
        for (Intent it : out) {
            if (it.get(Channel.LOOK) instanceof Aim a) {
                assertEquals(Band.BASELINE, it.band());
                return Angles.wrap(Ballistics.yawTo(s.self.eye, a.at()) - s.host.navYaw);
            }
        }
        return Double.NaN;
    }

    /** ComposeDrive 行军段：安全平地 + 看路自由时倒走朝后看（LOOK 只申请看向，移动交给命令层）、微转向不超过幅度；不安全立即收回；倒走中不开环顾 */
    @Test
    void composeMarchUsesMarchTurn() {
        Map<String, Double> m = new HashMap<>(Map.of("compose.march.glanceGap", 1e15, "compose.march.backwalkP", 1.0, "idle.shieldSeed", 77.0));
        ComposeDrive d = new ComposeDrive();
        Snapshot s = safe();
        SkillContext c = new SkillContext(s, null, null, ComposeDriveTest.habit(m), null, Rng.seeded(5));
        SkillRun r = new SkillRun(d, null, Band.BASELINE, 20, 0, null);
        List<Intent> out = new ArrayList<>();
        long t = 0, backAt = -1;
        for (; t < 200; t++) {
            s.tick = t;
            out.clear();
            d.tick(r, c, out::add);
            for (Intent it : out) assertEquals(java.util.Set.of(Channel.LOOK), it.channels(), "march look only");
            double y = lookYaw(s, out);
            if (!Double.isNaN(y) && Math.abs(y) > 170) {
                backAt = t;
                break;
            }
            if (!Double.isNaN(y)) assertTrue(Math.abs(y) <= 15 + 3.5 + 1e-9, "micro turn (+ travel drift) stays small: " + y);
        }
        assertTrue(backAt >= 0 && backAt <= 25, "p = 1 backwalks at the first check: " + backAt);
        // 挨打：这一 tick 起不再朝后看
        s.tick = ++t;
        s.self.hurtTime = 5;
        out.clear();
        d.tick(r, c, out::add);
        double y = lookYaw(s, out);
        assertTrue(Double.isNaN(y) || Math.abs(y) < 90, "hurt ends the backwalk: " + y);
        // 不安全的地面上不倒走、不微转向
        m.put("compose.march.glanceGap", 1e15);
        ComposeDrive d2 = new ComposeDrive();
        Snapshot u = safe();
        u.self.travelGazeSafe = false;
        SkillContext c2 = new SkillContext(u, null, null, ComposeDriveTest.habit(m), null, Rng.seeded(5));
        SkillRun r2 = new SkillRun(d2, null, Band.BASELINE, 20, 0, null);
        for (long k = 0; k < 2000; k++) {
            u.tick = k;
            d2.tick(r2, c2, it -> fail("edge / unsafe ground: no backwalk, no micro turn"));
        }
    }

    /** 倒走中到期的环顾等倒走结束 */
    @Test
    void noGlanceDuringBackwalk() {
        Map<String, Double> m = new HashMap<>(Map.of("compose.march.glanceGap", 10.0, "compose.march.yawSd", 30.0, "compose.march.backwalkP", 1.0,
                "compose.march.backwalkMin", 200.0, "compose.march.backwalkMax", 200.0, "tier.base", 2.0));
        ComposeDrive d = new ComposeDrive();
        Snapshot s = safe();
        SkillContext c = new SkillContext(s, null, null, ComposeDriveTest.habit(m), null, Rng.seeded(8));
        SkillRun r = new SkillRun(d, null, Band.BASELINE, 20, 0, null);
        List<Intent> out = new ArrayList<>();
        int backTicks = 0, glancesDuring = 0;
        for (long t = 0; t < 3000; t++) {
            s.tick = t;
            out.clear();
            int g = d.glances;
            d.tick(r, c, out::add);
            double y = lookYaw(s, out);
            if (!Double.isNaN(y) && Math.abs(y) > 170) {
                backTicks++;
                if (d.glances > g) glancesDuring++;
            }
        }
        assertTrue(backTicks > 0, "some backwalk happened");
        assertEquals(0, glancesDuring, "no glance starts while walking backwards");
    }
}
