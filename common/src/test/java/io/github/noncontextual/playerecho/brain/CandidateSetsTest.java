package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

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
        /** 偏好在人群中心的参考值（HabitCentre 下报它） */
        double reference = 1;
        /** 期望血量差（打 / 避险 / 回血下读）；NaN = 没有血量口径 */
        double value = Double.NaN;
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
        public boolean ready(SkillContext c) { return true; }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.RUNNING; }
        public Need serves() { return serves; }
        public double preference(HabitView h) { return h instanceof io.github.noncontextual.playerecho.brain.data.HabitCentre ? reference : pref; }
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
        for (Style s : ss) out.add(new CandidateSets.Entry(s, null, () -> s.feasible, () -> s.commit, () -> false, () -> s.value));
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

    /** UESC1216：避险 / 回血下期望血量差明显最好的那个（比别的高出使用代价 + 近似平手带以上）一定选它，偏好再低（含 0）也一样 */
    @Test
    void aClearlyBestOptionIsChosenWhateverThePreference() {
        Style pearl = new Style("pearl", Need.AVOID), walk = new Style("walk", Need.AVOID);
        pearl.pref = 0;
        pearl.value = -3;
        walk.pref = 50;
        walk.value = -12;
        FixedRng rng = new FixedRng(0.99);
        assertSame(pearl, sets(pearl, walk).choose(Need.AVOID, snap, null, rng, null), "preference 0 does not veto the clearly best option");
        assertEquals(0, rng.calls, "only one option left inside the tie band: no draw");
        assertTrue(CandidateSets.viable(pearl, Need.AVOID, null, 0, () -> true), "preference 0 still counts for the need's feasibility (R4-7)");
    }

    /** 近似平手（扣完偏好代价后差 ≤ 1 生命点）之间按偏好 × 档 × 标签抽：份额跟着偏好走；带外的从不选 */
    @Test
    void nearTiesFollowThePreferenceDistribution() {
        Style a = new Style("a", Need.AVOID), b = new Style("b", Need.AVOID), far = new Style("far", Need.AVOID);
        a.pref = 3;
        a.value = -5;
        b.pref = 1;
        b.value = -5;
        far.pref = 1;
        far.value = -6.5;
        Rng rng = CandidateSets.stream(7);
        int na = 0, n = 4000;
        for (int i = 0; i < n; i++) {
            Skill k = sets(a, b, far).choose(Need.AVOID, snap, null, rng, null);
            assertNotSame(far, k, "1.5 below the best: outside the band");
            if (k == a) na++;
        }
        assertEquals(0.75, na / (double) n, 0.03, "inside the band the split is the preference split 3 : 1");
    }

    /** 带内全是偏好 0 也不空：取期望值最高的（不会出现需要可行、主技能空） */
    @Test
    void zeroPreferenceTiesNeverLeaveTheSelectionEmpty() {
        Style a = new Style("a", Need.HEAL), b = new Style("b", Need.HEAL);
        a.pref = b.pref = 0;
        a.value = 2;
        b.value = 2.5;
        assertSame(b, sets(a, b).choose(Need.HEAL, snap, null, new FixedRng(0), null));
        b.value = Double.NaN;
        assertSame(a, sets(a, b).choose(Need.HEAL, snap, null, new FixedRng(0), null), "no value = a tie member, but a valued option ranks first");
    }

    /** 在跑的那个放宽到两倍带宽才换（不在带边上每拍进出）；掉出两倍带宽就换成更好的；新做法进了平手不重抽 */
    @Test
    void theRunningOptionKeepsUntilItFallsTwoBandsBehind() {
        Style a = new Style("a", Need.AVOID), b = new Style("b", Need.AVOID);
        a.value = -5;
        b.value = -20;
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.99);
        assertSame(a, c.choose(Need.AVOID, snap, null, rng, null));
        b.value = -3.5;
        assertSame(a, c.choose(Need.AVOID, snap, null, rng, a), "1.5 behind: still within twice the band");
        b.value = -4.5;
        assertSame(a, c.choose(Need.AVOID, snap, null, rng, a), "b entering the tie does not trigger a redraw");
        assertEquals(0, rng.calls);
        b.value = -2.5;
        assertSame(b, c.choose(Need.AVOID, snap, null, rng, a), "2.5 behind: dropped, the better option takes over");
    }

    /** 承诺期间进来的做法把在跑的份额压到一半以下：承诺一过照份额重判，权重没变不算留着的理由 */
    @Test
    void aShareThatCollapsedDuringACommitmentIsRedrawnWhenItEnds() {
        Style a = new Style("a", Need.AVOID), b = new Style("b", Need.AVOID);
        a.value = b.value = -5;
        b.pref = 3;
        b.feasible = false;
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.99);
        assertSame(a, c.choose(Need.AVOID, snap, null, rng, null));
        b.feasible = true;
        a.commit = 1;
        assertSame(a, c.choose(Need.AVOID, snap, null, rng, a), "committed: kept");
        a.commit = 0;
        b.value = -4.5;
        assertSame(b, c.choose(Need.AVOID, snap, null, rng, a), "commitment over, a holds a quarter of the share and is not the best: redrawn");
        assertEquals(1, rng.calls);
    }

    /** 在跑的是扣完代价后最好的：份额塌了也不换，对手在带边上来回时不每 tick 切 */
    @Test
    void theBestRunningOptionDoesNotFlipWhenARivalHoversAtTheBandEdge() {
        Style a = new Style("a", Need.AVOID), b = new Style("b", Need.AVOID);
        a.pref = 0;
        a.value = -5;
        CandidateSets c = sets(a, b);
        FixedRng rng = new FixedRng(0.5);
        double aCharged = -5 - 1.5;
        b.value = aCharged - 0.99;
        Skill run = c.choose(Need.AVOID, snap, null, rng, null);
        assertSame(b, run, "a at preference 0 carries no weight in the tie");
        b.value = aCharged - 2.01;
        run = c.choose(Need.AVOID, snap, null, rng, run);
        assertSame(a, run, "b fell two bands behind");
        for (int i = 0; i < 6; i++) {
            b.value = aCharged - (i % 2 == 0 ? 0.99 : 2.01);
            run = c.choose(Need.AVOID, snap, null, rng, run);
            assertSame(a, run, "tick " + i);
        }
    }

    /** 打和避险、回血一个口径：偏好 0 不否决明显最好的那招，档 0（不会）仍不进候选 */
    @Test
    void fightingIsChosenByValueToo() {
        Style best = new Style("best", Need.FIGHT), liked = new Style("liked", Need.FIGHT);
        best.pref = 0;
        best.value = 9;
        liked.pref = 50;
        liked.value = 3;
        assertTrue(CandidateSets.viable(best, Need.FIGHT, null, 0, () -> true));
        assertSame(best, sets(best, liked).choose(Need.FIGHT, snap, null, new FixedRng(0.99), null));
        best.tier = 0;
        assertSame(liked, sets(best, liked).choose(Need.FIGHT, snap, null, new FixedRng(0.99), null));
    }

    /** 偏好 → 使用代价（UESC1216）：偏好 0 的只有比最好的高出代价 1.5 + 带宽 1 以上才选 */
    @Test
    void aZeroPreferenceOptionMustBeatTheBestByItsCostPlusTheBand() {
        Style web = new Style("web", Need.AVOID), walk = new Style("walk", Need.AVOID);
        web.pref = 0;
        walk.pref = 1;
        walk.value = -10;
        FixedRng rng = new FixedRng(0);
        web.value = -8;
        assertSame(walk, sets(web, walk).choose(Need.AVOID, snap, null, rng, null), "2 better: after the 1.5 cost still a near tie, and it weighs 0");
        web.value = -7.6;
        assertSame(walk, sets(web, walk).choose(Need.AVOID, snap, null, rng, null), "2.4 better: still inside cost + band");
        web.value = -7.4;
        assertSame(web, sets(web, walk).choose(Need.AVOID, snap, null, rng, null), "2.6 better: clearly best even after the cost");
    }

    /** N1：代价只看各做法自己的偏好对参考值，别的做法的权重和档不进来——偏好在参考值上的不扣，档 1 也不扣 */
    @Test
    void costIgnoresOtherOptionsAndTier() {
        Style net = new Style("net", Need.AVOID), walk = new Style("walk", Need.AVOID);
        net.pref = net.reference = 0.37;
        net.tier = 1;
        walk.pref = 5;
        net.value = -5.9;
        walk.value = -5;
        Rng rng = CandidateSets.stream(3);
        int nNet = 0, n = 2000;
        for (int i = 0; i < n; i++) if (sets(net, walk).choose(Need.AVOID, snap, null, rng, null) == net) nNet++;
        double w = 0.37 / 3;
        assertEquals(w / (w + 5), nNet / (double) n, 0.02, "0.9 behind, no cost: still inside the band");
    }

    /** 效用相同时偏好低的明显少选：参考值 1 时偏好 0.4 扣 0.9 生命点仍在带内、按权重抽；偏好低于参考值的三分之一时代价超过带宽 */
    @Test
    void equalValueLowPreferenceIsChosenClearlyLess() {
        Style hi = new Style("hi", Need.AVOID), lo = new Style("lo", Need.AVOID);
        hi.pref = 1;
        lo.pref = 0.4;
        hi.value = lo.value = -5;
        Rng rng = CandidateSets.stream(11);
        int nLo = 0, n = 4000;
        for (int i = 0; i < n; i++) if (sets(hi, lo).choose(Need.AVOID, snap, null, rng, null) == lo) nLo++;
        assertEquals(0.4 / 1.4, nLo / (double) n, 0.03, "inside the band the split is still the weight split");
        assertTrue(nLo / (double) n < 0.35, "well below an even split");
        lo.pref = 0.1;
        for (int i = 0; i < 200; i++) assertSame(hi, sets(hi, lo).choose(Need.AVOID, snap, null, rng, null), "cost 1.35 > band: dropped");
    }
}
