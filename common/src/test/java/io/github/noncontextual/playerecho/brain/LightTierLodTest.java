package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** perf_1106 P2 轻档：真 Brain 的 skip；宿主只给身体条件（light）与快照里的目标 / 命令层要不要走，far 恒假 */
class LightTierLodTest {
    @org.junit.jupiter.api.BeforeEach
    void attention() { Attention.params = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention(); }

    static final class Host implements BrainHost {
        boolean body = true, commandMove;
        int target = -1;
        public String name() { return "light"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException e) { throw e; }
        public List<Mount> skills() { return List.of(); }
        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.targetFacts = target < 0 ? TargetFacts.NONE : new TargetFacts(target, TargetFacts.NONE.source(), true, false, "test");
            s.commandMove = commandMove;
        }
        public void flush(IntentSink out) {}
        public void write(List<Intent> granted) {}
        public boolean far() { return false; }
        public boolean light() { return body; }
        public void backfill() {}
    }

    /** 跑 tick 0..15（相位 1；跳过的 tick 不决策），返回跳过的 tick 数 */
    static int skipped(Host h, boolean lod) {
        Brain b = new Brain(h);
        b.phase = 1;
        int n = 0;
        for (long t = 0; t < 16; t++) {
            if (b.skip(t, lod)) n++;
            else b.tick(t, new long[6], false);
        }
        return n;
    }

    @Test
    void idleGroundedSoldierWithoutTargetDecidesOnceEveryFourTicks() {
        Host h = new Host();
        // 首个 tick（还没决策过）+ 相位 tick 3/7/11/15 决策，其余 11 tick 跳过
        assertEquals(11, skipped(h, true));
        assertEquals(0, skipped(h, false), "LOD off: every tick");
    }

    @Test
    void targetCommandMoveOrBusyBodyKeepsEveryTick() {
        Host target = new Host();
        target.target = 7;
        assertEquals(0, skipped(target, true), "has target");
        Host travel = new Host();
        travel.commandMove = true;
        assertEquals(0, skipped(travel, true), "command layer moving");
        Host body = new Host();
        body.body = false;
        assertEquals(0, skipped(body, true), "airborne / water / using item / nav busy");
    }

    @Test
    void lodSwitchDefaultsOnAndOnlyExplicitFalseTurnsItOff() {
        assertTrue(BrainSystem.lodSwitch(null));
        assertTrue(BrainSystem.lodSwitch("true"));
        assertFalse(BrainSystem.lodSwitch("false"));
    }
}
