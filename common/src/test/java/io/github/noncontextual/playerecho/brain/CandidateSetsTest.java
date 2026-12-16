package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 主技能选择（brain_v3_target §2.5，v3_contracts §1.5）：权重 = 偏好 × 熟练度系数 × 标签修正；0 档不进候选；同需要、权重没变或在跑的有承诺时留着在跑的；
 * 选择流不计全局抽签数
 */
class CandidateSetsTest {
    static final class Style implements Skill {
        final String id;
        final Need serves;
        double pref = 1, tagFactor = 1, commit;
        int tier = 3;
        /** 另外也服务的需要（null = 只 serves）；兜底层 */
        Need also;
        int fallback;
        long tagBit;
        boolean feasible = true;

        Style(String id, Need serves) {
            this.id = id;
            this.serves = serves;
        }

        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(); }
        public boolean ready(SkillContext c) { return true; }
        public double suitability(SkillContext c) { return 1; }
        public Range effectiveRange(SkillContext c) { return new Range(0, 0); }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public Need serves() { return serves; }
        public double preference(HabitView h) { return pref; }
        public int tier(HabitView h) { return tier; }
        public double tagWeight(long tags) { return (tags & tagBit) != 0 ? tagFactor : 1; }
        public boolean servesNeed(Need n) { return n != null && (n == serves || n == also); }
        public int fallback(Need n) { return fallback; }
    }

    /** 固定抽签值；calls = 抽了几次 */
    static final class FixedRng implements Rng {
        double v;
        int calls;

        FixedRng(double v) { this.v = v; }

        public double nextDouble() { calls++; return v; }
        public float nextFloat() { throw new UnsupportedOperationException(); }
        public int nextInt(int bound) { throw new UnsupportedOperationException(); }
        public long nextLong() { throw new UnsupportedOperationException(); }
        public boolean nextBoolean() { throw new UnsupportedOperationException(); }
        public double nextGaussian() { throw new UnsupportedOperationException(); }
    }

    private static CandidateSets sets(Style... ss) {
        List<CandidateSets.Entry> out = new ArrayList<>();
        for (Style s : ss) out.add(new CandidateSets.Entry(s, null, () -> s.feasible, () -> s.commit));
        return new CandidateSets(out);
    }

    private final Snapshot snap = new Snapshot();

    @Test
    void weightIsPreferenceTimesTierFactorTimesTagWeight() {
        Style a = new Style("a", Need.FIGHT);
        a.pref = 2;
        assertEquals(2, io.github.noncontextual.playerecho.brain.skill.Skill.weight(a, null, 0), 1e-12);
        a.tier = 1;
        assertEquals(2.0 / 3, io.github.noncontextual.playerecho.brain.skill.Skill.weight(a, null, 0), 1e-12);
        a.tagBit = 1L << 5;
        a.tagFactor = 0.5;
        assertEquals(2.0 / 3, io.github.noncontextual.playerecho.brain.skill.Skill.weight(a, null, 0), 1e-12, "tag not set: no modifier");
        assertEquals(1.0 / 3, io.github.noncontextual.playerecho.brain.skill.Skill.weight(a, null, 1L << 5), 1e-12);
        assertEquals(0, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(0));
        assertEquals(1.0 / 3, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(1), 1e-12);
        assertEquals(1, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(3), 1e-12);
        assertEquals(1, io.github.noncontextual.playerecho.brain.skill.Skill.tierFactor(7), 1e-12, "above 3 clamps");
    }

    @Test
    void drawIsProportionalToWeight() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        a.pref = 2;
        // Σw = 3：r = U × 3，a 占 [0, 2)、b 占 [2, 3)
        assertSame(a, sets(a, b).choose(Need.FIGHT, snap, null, new FixedRng(0.66), null));
        assertSame(b, sets(a, b).choose(Need.FIGHT, snap, null, new FixedRng(0.67), null));
    }

    @Test
    void tierZeroAndInfeasibleAreNotCandidates() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        a.tier = 0;
        a.pref = 100;
        b.tier = 1;
        FixedRng rng = new FixedRng(0);
        assertSame(b, sets(a, b).choose(Need.FIGHT, snap, null, rng, null));
        assertEquals(0, rng.calls, "a single candidate is not drawn");
        b.feasible = false;
        assertNull(sets(a, b).choose(Need.FIGHT, snap, null, rng, null));
        assertNull(sets(a).choose(Need.FIGHT, snap, null, rng, null), "tier 0 alone: no main skill");
    }

    @Test
    void onlyCandidatesServingTheNeedAreChosen() {
        Style fight = new Style("fight", Need.FIGHT), heal = new Style("heal", Need.HEAL);
        CandidateSets c = sets(fight, heal);
        assertTrue(c.has(Need.FIGHT));
        assertFalse(c.has(Need.AVOID));
        assertSame(heal, c.choose(Need.HEAL, snap, null, new FixedRng(0.99), fight), "need changed: the FIGHT main skill is not kept");
        assertNull(c.choose(Need.AVOID, snap, null, new FixedRng(0), heal));
    }

    @Test
    void unchangedNeedAndWeightsKeepTheRunningSkillWithoutDrawing() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.1);
        assertSame(a, c.choose(Need.FIGHT, snap, null, rng, null));
        rng.v = 0.99;
        assertSame(a, c.choose(Need.FIGHT, snap, null, rng, a));
        assertEquals(1, rng.calls, "no redraw while nothing changed");
    }

    @Test
    void tagChangeRedrawsUnlessTheRunningSkillIsCommitted() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        b.tagBit = 1L << 3;
        b.tagFactor = 4;
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.1);
        assertSame(a, c.choose(Need.FIGHT, snap, null, rng, null));
        snap.needTags = 1L << 3;
        rng.v = 0.99;
        a.commit = 0.4;
        assertSame(a, c.choose(Need.FIGHT, snap, null, rng, a), "commitment lock keeps the running main skill");
        assertEquals(1, rng.calls);
        snap.needTags = 0;
        c.choose(Need.FIGHT, snap, null, rng, a);
        snap.needTags = 1L << 3;
        a.commit = 0;
        assertSame(b, c.choose(Need.FIGHT, snap, null, rng, a), "weights changed and no commitment: redraw");
    }

    @Test
    void driftingWeightsKeepTheDrawnSkillUntilItsShareHalves() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.1);
        assertSame(a, c.choose(Need.FIGHT, snap, null, rng, null));
        for (int i = 0; i < 10; i++) {
            a.pref *= 0.93;
            b.pref *= 0.97;
            rng.v = 0.99;
            assertSame(a, c.choose(Need.FIGHT, snap, null, rng, a), "crit/knock-style siblings drifting with distance: no re-roll every beat");
        }
        assertEquals(1, rng.calls);
        a.pref = 1;
        b.pref = 4;
        assertSame(b, c.choose(Need.FIGHT, snap, null, rng, a), "share fell from 0.5 to 0.2: redraw");
    }

    @Test
    void infeasibleRunningSkillIsReplaced() {
        Style a = new Style("a", Need.FIGHT), b = new Style("b", Need.FIGHT);
        CandidateSets c = sets(a, b);
        assertSame(a, c.choose(Need.FIGHT, snap, null, new FixedRng(0.1), null));
        a.feasible = false;
        a.commit = 1;
        assertSame(b, c.choose(Need.FIGHT, snap, null, new FixedRng(0.1), a), "commitment does not keep an infeasible skill");
    }

    @Test
    void aTechniqueServingTwoNeedsIsACandidateForBoth() {
        // M5-A（v3_contracts §6）：拉开的做法 = 避险 + 回血的「拉开再吃」
        Style gap = new Style("gap", Need.AVOID), eat = new Style("eat", Need.HEAL);
        gap.also = Need.HEAL;
        CandidateSets c = sets(gap, eat);
        assertTrue(c.has(Need.AVOID) && c.has(Need.HEAL));
        assertSame(gap, c.choose(Need.AVOID, snap, null, new FixedRng(0.99), null));
        eat.feasible = false;
        assertSame(gap, c.choose(Need.HEAL, snap, null, new FixedRng(0.99), null), "no eating gap: the gap technique heals by making one");
    }

    @Test
    void fallbackLayersOnlyDrawWhenEveryLowerLayerIsInfeasible() {
        // brain_v3_target §9：疾跑击退在道具做法之后、步行后撤兜底；回血下拉开做法在吃之后
        Style pearl = new Style("pearl", Need.AVOID), knock = new Style("knock", Need.AVOID), walk = new Style("walk", Need.AVOID);
        knock.fallback = 1;
        walk.fallback = 2;
        knock.pref = walk.pref = 100;
        CandidateSets c = sets(pearl, knock, walk);
        FixedRng rng = new FixedRng(0.99);
        assertSame(pearl, c.choose(Need.AVOID, snap, null, rng, null));
        assertEquals(0, rng.calls, "one candidate in the lowest feasible layer: no draw");
        pearl.feasible = false;
        assertSame(knock, c.choose(Need.AVOID, snap, null, rng, pearl));
        knock.feasible = false;
        assertSame(walk, c.choose(Need.AVOID, snap, null, rng, knock));
        pearl.feasible = true;
        assertSame(pearl, c.choose(Need.AVOID, snap, null, rng, walk), "a lower layer becoming feasible counts as a changed situation");
    }

    @Test
    void selectionStreamIsPerUnitAndLeavesTheGlobalDrawCountAlone() {
        long before = Rng.DRAWS[0];
        Rng x = CandidateSets.stream(CandidateSets.seed("NULL_1")), y = CandidateSets.stream(CandidateSets.seed("NULL_1"));
        for (int i = 0; i < 5; i++) assertEquals(x.nextDouble(), y.nextDouble());
        assertEquals(before, Rng.DRAWS[0], "the selection stream is not counted as a decision draw (AC-CMD-1)");
        assertNotEquals(CandidateSets.seed("NULL_1"), CandidateSets.seed("NULL_2"));
    }
}
