package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Attention.Reason;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 交战分档（docs/design/engage_tiers.md）接到真 Brain.skip 上：宿主按 tick 报档，far 恒假、不闲置（命令层要走）；规则本身见 AttentionTest */
class EngageTierLodTest {
    static final class Host implements BrainHost {
        LongFunction<Reason> tier = t -> Reason.AUTO;
        boolean commandMove = true, far, light;
        final List<Long> asked = new ArrayList<>();
        public String name() { return "tiers"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException e) { throw e; }
        public List<Mount> skills() { return List.of(); }
        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
            s.targetFacts = TargetFacts.NONE;
            s.commandMove = commandMove;
        }
        public void flush(IntentSink out) {}
        public void write(List<Intent> granted) {}
        public boolean far() { return far; }
        public boolean light() { return light; }
        public void backfill() {}
        @Override public Reason attention(long tick, int phase, boolean busy, boolean airSkill) {
            asked.add(tick);
            return tier.apply(tick);
        }
    }

    boolean lod, far;

    @BeforeEach
    void save() {
        lod = BrainSystem.lod;
        far = BrainSystem.lodFar;
        BrainSystem.lod = true;
        BrainSystem.lodFar = true;
        Attention.params = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention();
    }

    @AfterEach
    void restore() {
        BrainSystem.lod = lod;
        BrainSystem.lodFar = far;
        Attention.params = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention();
    }

    /** 跑 tick 0..n−1，返回决策了的 tick */
    static List<Long> decided(Brain b, int n) {
        List<Long> out = new ArrayList<>();
        for (long t = 0; t < n; t++) {
            if (b.skip(t, BrainSystem.lod)) continue;
            b.tick(t, new long[6], false);
            out.add(t);
        }
        return out;
    }

    static Brain brain(Host h, int phase) {
        Brain b = new Brain(h);
        b.phase = phase;
        return b;
    }

    @Test
    void fullTierDecidesEveryTick() {
        Host h = new Host();
        h.tier = t -> Reason.NEAR;
        assertEquals(16, decided(brain(h, 1), 16).size());
        for (Reason r : Reason.values()) if (r.full()) {
            Host x = new Host();
            x.tier = t -> r;
            assertEquals(16, decided(brain(x, 3), 16).size(), r.key);
        }
    }

    @Test
    void halfEveryTwoAutopilotEveryFourOnThePhase() {
        Host half = new Host();
        half.tier = t -> Reason.MID;
        // tick 0 = 首次决策（还没决策过不跳）；之后 (t + 1) 为偶数的 tick
        assertEquals(List.of(0L, 1L, 3L, 5L, 7L, 9L, 11L), decided(brain(half, 1), 12));
        Host auto = new Host();
        auto.tier = t -> Reason.AUTO;
        assertEquals(List.of(0L, 3L, 7L, 11L, 15L), decided(brain(auto, 1), 16));
    }

    @Test
    void phasesStaggerUnitsOfTheSameTier() {
        int[] per = new int[4];
        for (int phase = 0; phase < 4; phase++) {
            Host h = new Host();
            for (long t : decided(brain(h, phase), 20)) if (t >= 4) per[(int) (t % 4)]++;
        }
        // 四个相位各占 4 的一个余类：每个余类正好一名兵
        for (int c : per) assertEquals(4, c);
    }

    @Test
    void fullConditionOnASkippedTickUpgradesImmediately() {
        Host h = new Host();
        h.tier = t -> t == 6 ? Reason.ALERT_HURT : t == 9 ? Reason.NEAR : Reason.AUTO;
        List<Long> d = decided(brain(h, 0), 13);
        // 相位 0、自动驾驶：0、4、8、12；挨打（6）与敌人进 12 格（9）当 tick 决策
        assertEquals(List.of(0L, 4L, 6L, 8L, 9L, 12L), d);
    }

    @Test
    void perTickPathStepAndCommandChangeKeepFull() {
        Host h = new Host();
        h.tier = t -> t >= 3 && t < 9 ? Reason.STEP : t == 10 ? Reason.ALERT_COMMAND : Reason.AUTO;
        List<Long> d = decided(brain(h, 0), 12);
        assertEquals(List.of(0L, 3L, 4L, 5L, 6L, 7L, 8L, 10L), d);
    }

    @Test
    void lodOffDecidesEveryTick() {
        Host h = new Host();
        BrainSystem.lod = false;
        Host g = new Host();
        assertEquals(16, decided(brain(g, 1), 16).size(), "LOD off: every tick");
        assertTrue(g.asked.isEmpty());
    }

    @Test
    void idleUnitsKeepTheExistingLightTierAndAreNotAsked() {
        Host h = new Host();
        h.commandMove = false;
        h.light = true;
        h.tier = t -> Reason.NEAR;
        // 闲置 + 身体稳定：现有轻档每 4 tick（与 LightTierLodTest 同），分档不改它
        assertEquals(List.of(0L, 3L, 7L, 11L, 15L), decided(brain(h, 1), 16));
        Host body = new Host();
        body.commandMove = false;
        body.light = false;
        body.tier = t -> Reason.AUTO;
        assertEquals(16, decided(brain(body, 1), 16).size(), "idle but body not light: every tick as today, tiers do not slow it");
        assertTrue(body.asked.isEmpty());
    }

    @Test
    void existingFarRuleKeepsPriorityUnlessSwitchedOff() {
        Host h = new Host();
        h.far = true;
        h.tier = t -> Reason.NEAR;
        assertEquals(List.of(0L, 3L, 7L, 11L, 15L), decided(brain(h, 1), 16), "far (no real player within 64) as today");
        BrainSystem.lodFar = false;
        Host g = new Host();
        g.far = true;
        g.tier = t -> Reason.NEAR;
        assertEquals(16, decided(brain(g, 1), 16).size(), "lodFar off: tiers decide");
    }

    @Test
    void attnFieldRecordsTheTierForTheProfiler() {
        Host h = new Host();
        h.tier = t -> Reason.MID;
        Brain b = brain(h, 0);
        assertFalse(b.skip(0, true));
        assertEquals(Reason.NONE, b.attn, "first decision: tiers not consulted");
        b.tick(0, new long[6], false);
        assertTrue(b.skip(1, true));
        assertEquals(Reason.MID, b.attn);
        assertFalse(b.skip(1, false));
        assertEquals(Reason.NONE, b.attn);
    }

    @Test
    void periodsFollowParams() {
        Attention.params = new Attention.Params(12, 3, 40, 100, 48, 48, 15, 2, 8, 30, 8, 16, 12, 2, 24, 30, 10, 20, 30, 0.9,
                1.0, 96, 1.3, 0.45, 14, 4, 4, 4);
        Host h = new Host();
        h.tier = t -> Reason.MID;
        assertEquals(List.of(0L, 3L, 7L, 11L), decided(brain(h, 1), 12), "halfPeriod 4");
        assertThrows(IllegalArgumentException.class, () -> new Attention.Params(12, 3, 40, 100, 48, 48, 15, 2, 8, 30, 8, 16, 12, 2, 24, 30, 10, 20, 30, 0.9,
                1.0, 96, 1.3, 0.45, 14, 4, 3, 4), "period 3 does not divide the mod-4 phase");
    }
}
