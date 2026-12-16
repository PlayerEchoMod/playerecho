package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.RetreatDir;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** atoms_framework §5 第 3 步：step 原子。地面顶面 y = 0（y &lt; 0 实心），脚在 y = 0 */
class StepAtomTest {
    static final BlockGrid OPEN = new BlockGrid() {
        @Override
        public int cell(int x, int y, int z) {
            return y < 0 ? Cell.SOLID : Cell.OPEN;
        }

        @Override
        public int breakTicks(int x, int y, int z) {
            return NO_BREAK;
        }

        @Override
        public boolean hasBlocks() {
            return false;
        }
    };

    static final Vec3 AT = new Vec3(0.5, 0, 0.5);

    static double angle(Steer a, double x, double z) {
        double c = (a.dx() * x + a.dz() * z) / (Math.hypot(a.dx(), a.dz()) * Math.hypot(x, z));
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, c))));
    }

    @Test
    void firstChoiceMatchesRetreatDir() {
        var nav = NullTuning.get().nav;
        RetreatDir.Dir d = RetreatDir.pick(OPEN, AT.x(), AT.y(), AT.z(), 3, 1, nav.maxFall(), nav.maxFallWater());
        assertNotNull(d);
        Steer s = new StepAtom().away(OPEN, AT, 3, 1, 0);
        assertEquals(d.x(), s.dx(), 1e-12);
        assertEquals(d.z(), s.dz(), 1e-12);
    }

    /** 每 tick 调一次但位置不变：第 PATIENCE 次判失败，下一次换到被封方向 30° 以外 */
    @Test
    void stuckInPlaceBansTheDirection() {
        StepAtom a = new StepAtom();
        Steer first = null;
        for (int t = 0; t < StepAtom.PATIENCE; t++) {
            Steer s = a.away(OPEN, AT, 1, 0, t);
            if (first == null) first = s;
            assertEquals(0, angle(s, first.dx(), first.dz()), 1e-6, "same direction while confirming");
            if (t < StepAtom.PATIENCE - 1) assertNull(a.lastResult(), "not yet at tick " + t);
        }
        AtomResult r = a.lastResult();
        assertNotNull(r);
        assertEquals(AtomResult.Kind.FAILED, r.kind());
        assertEquals("blocked", r.reason());
        Steer next = a.away(OPEN, AT, 1, 0, StepAtom.PATIENCE);
        assertTrue(angle(next, first.dx(), first.dz()) >= 30 - 1e-6, "turned away from the banned direction, got " + next);
    }

    /** 调用间隔超过 1 tick（技能断续跑）：每次重新起算，不判卡住 */
    @Test
    void gapsRestartTheWindow() {
        StepAtom a = new StepAtom();
        for (int i = 0; i < 3 * StepAtom.PATIENCE; i++) a.away(OPEN, AT, 1, 0, 2L * i);
        assertNull(a.lastResult());
        // 连续 PATIENCE − 1 次、断一下、再连续 PATIENCE − 1 次
        for (int t = 0; t < StepAtom.PATIENCE - 1; t++) a.away(OPEN, AT, 1, 0, 100 + t);
        for (int t = 0; t < StepAtom.PATIENCE - 1; t++) a.away(OPEN, AT, 1, 0, 200 + t);
        assertNull(a.lastResult());
    }

    /** 真在动（每 tick 0.04 格，用物品时的后退速度）不判卡住 */
    @Test
    void slowRetreatIsNotStuck() {
        StepAtom a = new StepAtom();
        for (int t = 0; t < 3 * StepAtom.PATIENCE; t++) a.away(OPEN, new Vec3(0.5 + 0.04 * t, 0, 0.5), 1, 0, t);
        assertNull(a.lastResult());
    }

    @Test
    void noGridBacksStraightAway() {
        Steer s = new StepAtom().away(null, AT, 2, -3, 0);
        assertEquals(2, s.dx(), 0);
        assertEquals(-3, s.dz(), 0);
    }
}
