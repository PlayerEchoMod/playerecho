package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 目标层的约束链（v3.1 §2.2、§6 (c)，v3_contracts §1.1，AC-M2-4 / AC-M2-5）：纯逻辑，脚本事实逐 tick 喂 SimpleTargetPolicy + ConstraintChain，
 * 对照目标序列。不用 MC 类
 */
class TargetChainTest {
    static final UUID LEADER = new UUID(1, 1), A = new UUID(2, 2), B = new UUID(3, 3);
    static final int IA = 20, IB = 30;

    /**
     * 跟随视距圈 + 只自卫两条 ⇔ FollowCombatScope.allowed：同一组状态与证据穷举（含有没有只自卫承诺）。v3_contracts §7 起保留与新获取同一判法、
     * 约束不改归队状态（承诺只由需要层开）；FollowScope 挡掉已知在圈外的敌人时记下 rejected（情境 outOfScope）
     */
    @Test
    void followScopeAndDefendOnlyTogetherEqualTheScopeCheck() {
        Vec3[] selves = {Vec3.ZERO, new Vec3(24, 0, 0), new Vec3(30, 0, 0)};
        Vec3[] centres = {Vec3.ZERO, null};
        UUID[] attacks = {null, A};
        Vec3[] knowns = {null, new Vec3(3, 0, 0), new Vec3(25, 0, 0), new Vec3(40, 0, 0)};
        Object task = new Object();
        int cases = 0;
        for (Vec3 self : selves)
            for (Vec3 centre : centres)
                for (UUID attack : attacks)
                    for (boolean follow : new boolean[]{true, false})
                        for (boolean committed : new boolean[]{true, false})
                            for (Vec3 known : knowns)
                                for (boolean close : new boolean[]{true, false})
                                    for (boolean attacked : new boolean[]{true, false})
                                    for (boolean retained : new boolean[]{true, false})
                                        for (UUID who : new UUID[]{A, B}) {
                                            ReturnCommitment ret = new ReturnCommitment();
                                            FollowCombatScope sc = new FollowCombatScope(ret);
                                            sc.update(task, LEADER, "overworld", follow, self, centre, FollowCombatScope.radius(2), attack, 2.5);
                                            if (committed) ret.begin(0, ReturnCommitment.Reason.OUT_OF_SCOPE);
                                            ConstraintChain.FollowScope scope = new ConstraintChain.FollowScope(sc);
                                            ConstraintChain chain = new ConstraintChain(List.of(scope, new ConstraintChain.DefendOnly(sc)), List.of());
                                            boolean wasReturning = sc.returning();
                                            // 只自卫放行的「贴身自卫」= 够得着 ∧ 近期打过我（fix-designs R3-6）
                                            boolean want = !sc.bounded() || sc.allowed(who, known, close && attacked);
                                            boolean got = chain.allows(new ConstraintChain.Fact(who == A ? IA : IB, who, known, close, attacked), retained);
                                            String at = "self=" + self + " centre=" + centre + " attack=" + attack + " follow=" + follow + " committed=" + committed
                                                    + " known=" + known + " close=" + close + " attacked=" + attacked + " retained=" + retained + " who=" + who;
                                            assertEquals(want, got, at);
                                            assertEquals(wasReturning, sc.returning(), "constraints never change the return state: " + at);
                                            assertEquals(sc.bounded() && known != null && !sc.inside(who, known), scope.rejected(), "rejected = known and outside: " + at);
                                            scope.fresh();
                                            assertFalse(scope.rejected());
                                            cases++;
                                        }
        assertEquals(3 * 2 * 2 * 2 * 2 * 4 * 2 * 2 * 2 * 2, cases);
    }

    /** 驻扎区（v3_contracts §7 起推广为牵引区，驻扎 / 巡逻 / 自由活动共用 LeashZoneBand）：进线 = 外线 − 3（不小于一半）；获取看进线、保留看外线；攻击指令目标不受限；不在驻扎不生效 */
    @Test
    void holdZoneBandEntersInsideAndKeepsUntilTheOuterLine() {
        LeashZoneBand z = new LeashZoneBand();
        assertFalse(z.active());
        assertTrue(z.within(new Vec3(1000, 0, 0), false), "inactive zone filters nothing");
        z.update(Vec3.ZERO, 16, null);
        assertEquals(13, z.enter(), 1e-9);
        assertEquals(5, LeashZoneBand.enter(8), 1e-9);
        assertEquals(2.5, LeashZoneBand.enter(5), 1e-9, "never below half the radius");
        assertTrue(z.allows(fact(IA, A, 12.9), false));
        assertFalse(z.allows(fact(IA, A, 13.5), false), "in the band: not acquired");
        assertTrue(z.allows(fact(IA, A, 15.9), true), "in the band: kept");
        assertTrue(z.allows(fact(IA, A, 16), true));
        assertFalse(z.allows(fact(IA, A, 16.1), true), "beyond the outer line: dropped");
        assertFalse(z.allows(new ConstraintChain.Fact(IA, A, null, true, true), true), "unknown position is not in the zone");
        assertTrue(z.allows(new ConstraintChain.Fact(IA, A, new Vec3(0, 12, 0), false, false), false), "three-dimensional like the hold leash");
        z.update(Vec3.ZERO, 16, A);
        assertTrue(z.allows(fact(IA, A, 50), false), "the named attack target is exempt");
        assertFalse(z.allows(fact(IB, B, 50), false));
        z.update(null, 16, null);
        assertFalse(z.active());
        z.update(Vec3.ZERO, 0, null);
        assertFalse(z.active());
    }

    private static ConstraintChain.Fact fact(int id, UUID u, double x) {
        return new ConstraintChain.Fact(id, u, new Vec3(x, 0, 0), false, false);
    }

    /**
     * 只自卫只对打自己的（fix-designs R3-6，作者裁定「边走边还手只对打自己的」）：出界归队中，被放掉的靶子走到够得着处、从没打过我 → 不取；
     * 打过我、够得着 → 放行；打过我但够不着 → 不取（不偏步去追）。int3 hold t23698– 的目标是被放掉的靶子而非攻击者，就是只看够得着的结果
     */
    @Test
    void defendOnlyLetsThroughOnlyCloseEnemiesThatHitMe() {
        assertEquals(100, ConstraintChain.ATTACKED_WINDOW, "same as vanilla getAttacker's 100-tick memory");
        ReturnCommitment ret = new ReturnCommitment();
        FollowCombatScope sc = new FollowCombatScope(ret);
        sc.update(new Object(), LEADER, "overworld", true, Vec3.ZERO, Vec3.ZERO, FollowCombatScope.radius(2), null, 2.5);
        ConstraintChain chain = new ConstraintChain(List.of(new ConstraintChain.FollowScope(sc), new ConstraintChain.DefendOnly(sc)), List.of());
        ConstraintChain.Fact released = new ConstraintChain.Fact(IA, A, new Vec3(2, 0, 0), true, false);
        ConstraintChain.Fact attacker = new ConstraintChain.Fact(IB, B, new Vec3(-2, 0, 0), true, true);
        ConstraintChain.Fact farAttacker = new ConstraintChain.Fact(IB, B, new Vec3(-6, 0, 0), false, true);
        assertTrue(chain.allows(released, false), "not returning: an enemy inside the circle is taken normally");
        ret.begin(0, ReturnCommitment.Reason.OUT_OF_SCOPE);
        for (boolean retained : new boolean[]{true, false}) {
            assertFalse(chain.allows(released, retained), "returning: close but never hit me");
            assertTrue(chain.allows(attacker, retained), "returning: close and hit me → hit back");
            assertFalse(chain.allows(farAttacker, retained), "returning: hit me but out of reach → keep walking");
        }
    }

    /**
     * 场景 (c) 的目标序列（AC-M2-5）：驻扎区外线 16、进线 13。敌人 A 走进 12 格 → 取；在 13–16 的带里来回 → 一直留着；出到 17 → 弃；
     * 在 15 与 17 之间抖 → 不再取（只在进线内取）；回到 12 → 再取。每 tick = 一次 SimpleTargetPolicy.select，来源只有「保留」与「最近」
     */
    @Test
    void holdZoneTargetSequenceHasNoFlickerOnTheBoundary() {
        LeashZoneBand z = new LeashZoneBand();
        z.update(Vec3.ZERO, 16, null);
        ConstraintChain chain = new ConstraintChain(List.of(z), List.of());
        SimpleTargetPolicy policy = new SimpleTargetPolicy(40);
        double[] script = {20, 12, 14, 15.5, 13.2, 15.9, 14, 17, 15, 17, 15, 17, 15.5, 12, 15};
        StringBuilder seq = new StringBuilder();
        for (int t = 0; t < script.length; t++) {
            ConstraintChain.Fact a = fact(IA, A, script[t]);
            int id = policy.select(t, () -> -1, i -> i == IA && chain.allows(a, true), () -> -1, () -> chain.allows(a, false) ? IA : -1);
            seq.append(id == IA ? 'A' : '-');
        }
        assertEquals("-AAAAAA------AA", seq.toString());
    }

    /** 改前（只有拴绳、无滞回）同一脚本会在边界上反复取弃：对照说明滞回是新行为（差异清单一行） */
    @Test
    void withoutTheBandTheSameScriptFlickers() {
        SimpleTargetPolicy policy = new SimpleTargetPolicy(40);
        double[] script = {17, 15, 17, 15, 17, 15};
        StringBuilder seq = new StringBuilder();
        for (int t = 0; t < script.length; t++) {
            double x = script[t];
            int id = policy.select(t, () -> -1, i -> i == IA && x <= 16, () -> -1, () -> x <= 16 ? IA : -1);
            seq.append(id == IA ? 'A' : '-');
        }
        assertEquals("-A-A-A", seq.toString());
    }

    /** 攻击指定：没亲眼看见的攻击目标不经扫描获取，保留不受影响；看见后照常 */
    @Test
    void attackOrderBlocksOnlyScanAcquisitionOfTheUnseenTarget() {
        ConstraintChain.AttackOrder atk = new ConstraintChain.AttackOrder();
        ConstraintChain chain = new ConstraintChain(List.of(), List.of(atk));
        assertTrue(chain.acquirable(fact(IA, A, 1)));
        atk.update(IA);
        assertFalse(chain.acquirable(fact(IA, A, 1)));
        assertTrue(chain.acquirable(fact(IB, B, 1)));
        assertTrue(atk.allows(fact(IA, A, 1), true));
        assertTrue(chain.allows(fact(IA, A, 1), false), "the scope part does not see the attack rule");
        atk.update(-1);
        assertTrue(chain.acquirable(fact(IA, A, 1)));
    }

    @Test
    void escrowBlocksEverything() {
        ConstraintChain.EscrowBody escrow = new ConstraintChain.EscrowBody();
        ConstraintChain chain = new ConstraintChain(List.of(escrow), List.of());
        assertTrue(chain.allows(fact(IA, A, 1), true));
        escrow.update(true);
        assertFalse(chain.allows(fact(IA, A, 1), true));
        assertFalse(chain.allows(fact(IA, A, 1), false));
    }

    /** 来源（TargetFacts.source）：按选中那一 tick 的来源；攻击指令目标一律记指定 */
    @Test
    void sourceFollowsHowTheTargetWasAcquired() {
        assertEquals(TargetSource.NONE, ConstraintChain.source(SimpleTargetPolicy.Source.NONE, false, false));
        assertEquals(TargetSource.ORDERED, ConstraintChain.source(SimpleTargetPolicy.Source.EXPLICIT, false, false));
        assertEquals(TargetSource.ORDERED, ConstraintChain.source(SimpleTargetPolicy.Source.NEAREST, true, true));
        assertEquals(TargetSource.PROTECT_LEADER, ConstraintChain.source(SimpleTargetPolicy.Source.LEADER, false, false));
        assertEquals(TargetSource.HEARD, ConstraintChain.source(SimpleTargetPolicy.Source.CALLOUT, false, false));
        assertEquals(TargetSource.ATTACKER, ConstraintChain.source(SimpleTargetPolicy.Source.NEAREST, true, false));
        assertEquals(TargetSource.SEEN, ConstraintChain.source(SimpleTargetPolicy.Source.NEAREST, false, false));
        assertEquals(TargetSource.SEEN, ConstraintChain.source(SimpleTargetPolicy.Source.RETAINED, false, false));
    }
}
