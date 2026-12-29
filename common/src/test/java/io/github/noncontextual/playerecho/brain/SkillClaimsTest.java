package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Decl;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.SkillClaims.Item;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * X1 第 2 步（design/x1_registry_n3.md §4 第 2 步、§7）：资源声明表覆盖注册表每一条。推导门 vs 改前门转写的穷举对照（§7 分类表）随 legacy 列
 * 在 legacy_migration S0 删除。单元不起 Minecraft。
 */
class SkillClaimsTest {
    @Test
    void tableCoversEveryRegistryEntryOnce() {
        var mounts = SkillLayoutTest.registry().entries();
        Set<String> entries = mounts.stream().map(e -> e.decl().id()).collect(Collectors.toSet());
        for (var e : mounts) assertEquals(e.slot.stage() == SkillRegistry.Stage.ATTACK ? SkillClaims.ATTACK : e.id(), e.decl().id());
        assertTrue(entries.add("escape#flight"));
        assertTrue(entries.add("escape#mace"));
        assertEquals(entries, SkillClaims.decls().stream().map(Decl::id).collect(Collectors.toSet()));
        assertEquals(entries.size(), SkillClaims.decls().size());
    }

    @Test
    void onlyAnOngoingDefensiveWebCanContinueAcrossMaceSlotUse() {
        var plan = SkillClaims.plan("maceDefence");
        var facts = EnumSet.noneOf(Fact.class);
        assertTrue(plan.gate(facts::contains, false));
        facts.add(Fact.SLOT);
        assertFalse(plan.gate(facts::contains, false));
        facts.add(Fact.MACE_WEB);
        assertTrue(plan.gate(facts::contains, false));
        assertFalse(plan.gate(facts::contains, true));
    }

    @Test
    void rangedTechniquesCanStartDuringChaseAndYieldToSustain() {
        for (var e : SkillLayoutTest.registry().entries()) {
            if (e.slot.stage() != SkillRegistry.Stage.ATTACK) continue;
            String id = e.id();
            var plan = SkillClaims.plan(e.decl());
            var chase = EnumSet.of(Fact.FIGHTING, Fact.LOADOUT);
            assertTrue(plan.gate(chase::contains, false), id);
            chase.add(Fact.SUSTAIN);
            assertFalse(plan.gate(chase::contains, false), id);
            assertEquals(SkillClaims.layer("fight"), SkillClaims.layer(e.decl().id()), id);
        }
    }

    /**
     * S2a 车道的门：出门同改前近战段的门（腿 / 视角 / 载体没被别人占；命令赶路不算），出门那一 tick 持腿让打法挂载（S2b）与没在赶路的指令技能不开始；
     * 姿态只看手（命令赶路、步行后撤占腿时照做，进食 / 拉弓占手时不做）
     */
    @Test
    void laneGatesFollowTheMeleeSegmentForTheExitAndTheHandsForPosture() {
        Decl exit = SkillClaims.of("portalExit"), posture = SkillClaims.of("postureKeep");
        assertEquals(EnumSet.of(Resource.LEGS, Resource.LOOK, Resource.CARRIER), exit.claims(), "exit claims = the old melee segment's");
        for (Fact walking : new Fact[]{Fact.FOLLOWING, Fact.MOVING_TO, Fact.REGROUPING}) {
            assertTrue(SkillClaims.plan(exit).gate(f -> f == walking, false), "command travel does not keep it in the portal: " + walking);
            assertTrue(SkillClaims.plan(posture).gate(f -> f == walking, false), "posture while walking (Q6): " + walking);
        }
        assertFalse(SkillClaims.plan(exit).gate(f -> f == Fact.SUSTAIN, false), "eating keeps the legs");
        assertFalse(SkillClaims.plan(SkillClaims.of("fight")).gate(f -> f == Fact.PORTAL_EXIT, false), "the exit tick closes the fight mount");
        assertFalse(SkillClaims.plan(SkillClaims.of("follow")).gate(f -> f == Fact.PORTAL_EXIT, false), "a follow not yet walking waits");
        assertTrue(SkillClaims.plan(SkillClaims.of("follow")).gate(f -> f == Fact.PORTAL_EXIT || f == Fact.FOLLOWING, false), "a running follow is not gated again");
        assertFalse(SkillClaims.plan(posture).gate(f -> f == Fact.SUSTAIN, false), "eating holds the hands");
        assertFalse(SkillClaims.plan(posture).gate(f -> f == Fact.LOADOUT, false), "loadout holds the hands");
        assertTrue(SkillClaims.plan(posture).gate(f -> f == Fact.PORTAL_EXIT, false), "the exit does not hold the hands");
        assertTrue(SkillClaims.plan(SkillClaims.of("postureKeep")).gate(f -> f == Fact.RETREAT, false), "retreat holds only legs and look");
        assertFalse(SkillClaims.plan(SkillClaims.of("postureKeep")).gate(f -> f == Fact.BOW, false), "a bow draw is not released");
        assertTrue(SkillClaims.selfBlind().contains("portalExit"), "the exit hold is set during its own tick");
    }

    /**
     * S2b 打法挂载：只在没锤视图；claims LEGS LOOK、门每 tick 重判（selfblind，同旧近战段：自己的占用不让它跳过门，别人持腿就不跑）；换需要那一 tick 命令赶路的占用
     * 不挡；它在接近原子的非交战阶段持腿视角（FIGHTING），改前能在旧近战段跑着时开始的技能照旧开始；持腿就有推进契约
     */
    @Test
    void theFightMountGatesLikeTheOldMeleeSegmentAndHoldsTheLegsAsAFormalHolder() {
        Decl fight = SkillClaims.of("fight");
        assertNotNull(fight);
        assertTrue(SkillLayoutTest.registry().entry("fight").role().serves(io.github.noncontextual.playerecho.brain.core.Need.FIGHT));
        assertTrue(SkillLayoutTest.registry().entry("engageSlot").role().serves(io.github.noncontextual.playerecho.brain.core.Need.FIGHT));
        assertEquals(EnumSet.of(Resource.LEGS, Resource.LOOK), fight.claims());
        assertTrue(SkillClaims.selfBlind().contains("fight"));
        assertTrue(SkillClaims.plan(fight).gate(f -> f == Fact.FIGHTING, false));
        assertFalse(SkillClaims.plan(fight).gate(f -> f == Fact.FIGHTING || f == Fact.SUSTAIN, false), "re-judged every tick: eating keeps it out even while it holds");
        assertFalse(SkillClaims.plan(fight).gate(f -> f == Fact.BOW, false), "a bow draw holds the legs");
        assertFalse(SkillClaims.plan(fight).gate(f -> f == Fact.LOADOUT, false), "the emergency weapon fetch holds the legs");
        for (Fact walking : new Fact[]{Fact.FOLLOWING, Fact.MOVING_TO, Fact.REGROUPING})
            assertTrue(SkillClaims.plan(fight).gate(f -> f == walking, false), "the command travel's last tick does not block the fight: " + walking);
        assertEquals(EnumSet.of(Resource.LEGS, Resource.LOOK), SkillClaims.heldBody("fight", f -> f == Fact.FIGHTING));
        assertTrue(SkillClaims.progress().containsKey("fight"));
        assertTrue(SkillClaims.progress().get("fight").signals().contains(SkillClaims.Signal.STEP));
        for (String id : List.of("sustain", "buff", "retreat", "restock", "invisibility", "escape#flight", "bow", "portalExit", "lift", "follow", "moveTo", "regroup",
                "pickup", "mend", "loadout"))
            assertTrue(SkillClaims.plan(SkillClaims.of(id)).gate(f -> f == Fact.FIGHTING, false), id + " starts while a style holds the legs (the old segment held nothing)");
    }

    @Test
    void exprFollowsJavaPrecedenceAndShortCircuit() {
        SkillClaims.Expr e = new SkillClaims.Expr("!SUSTAIN && (RESTOCK || INVIS) || VOID_FALL && !(SLOT || ESCAPE)");
        assertEquals(EnumSet.of(Fact.SUSTAIN, Fact.RESTOCK, Fact.INVIS, Fact.VOID_FALL, Fact.SLOT, Fact.ESCAPE), e.facts());
        assertTrue(e.eval(f -> f == Fact.RESTOCK));
        assertFalse(e.eval(f -> f == Fact.SUSTAIN || f == Fact.RESTOCK));
        assertTrue(e.eval(f -> f == Fact.VOID_FALL));
        assertFalse(e.eval(f -> f == Fact.VOID_FALL || f == Fact.ESCAPE));
        List<Fact> read = new ArrayList<>();
        new SkillClaims.Expr("SUSTAIN && RESTOCK").eval(f -> { read.add(f); return false; });
        assertEquals(List.of(Fact.SUSTAIN), read, "&& stops at the first false, as in Java");
        assertThrows(IllegalArgumentException.class, () -> new SkillClaims.Expr("!NO_SUCH_FACT"));
        assertThrows(IllegalArgumentException.class, () -> new SkillClaims.Expr("(SUSTAIN"));
    }

    @Test
    void derivedReadsOnlyOtherSkills() {
        Decl buff = SkillClaims.of("buff");
        assertTrue(SkillClaims.plan(buff).derived(f -> false));
        assertFalse(SkillClaims.plan(buff).derived(f -> f == Fact.MEND), "mend holds HANDS / INVENTORY");
        assertTrue(SkillClaims.plan(buff).derived(f -> f == Fact.BUFF), "its own hold does not block it");
        assertFalse(SkillClaims.plan(SkillClaims.of("buff")).derived(f -> f == Fact.SLOT));
        // 锤列 Engage 两个挂载是同一个技能实例：互不挡
        Decl esc = SkillClaims.of("engageSlotEscape");
        assertEquals(esc.skill(), SkillClaims.of("engageSlot").skill());
        assertFalse(blockers(esc).contains(Fact.SLOT));
        // 宿主事实：背包事务占 INVENTORY
        assertTrue(blockers(SkillClaims.of("restock")).contains(Fact.BACKPACK));
        assertFalse(blockers(SkillClaims.of("fight")).contains(Fact.BACKPACK));
    }

    @Test
    void whenIsTheNonResourcePartExceptDisjunctiveOrRuledOnes() {
        List<String> others = new ArrayList<>();
        for (Decl d : SkillClaims.decls()) if (!whenHolds(d, false).isEmpty()) others.add(d + " " + whenHolds(d, false));
        assertEquals(Set.of("maceDefence [SLOT]", "recovery [DESCEND, ESCAPE, PEARL, SLOT]", "descend [SLOT]", "bowl [SLOT]", "escape [SLOT]",
                "jumpReset [SLOT]", "shieldReact [SLOT]", "comboBreak [SLOT]", "engage [SLOT]",
                "sprintTail [SLOT]", "keepRange [SLOT]", "strafe [SLOT]", "shieldUse [SLOT]", "aimTrack [SLOT]"), Set.copyOf(others));
        List<String> own = new ArrayList<>();
        for (Decl d : SkillClaims.decls()) if (!whenHolds(d, true).isEmpty()) own.add(d.toString());
        assertTrue(own.isEmpty(), own.toString());
        assertFalse(SkillClaims.plan("portalExit").free(f -> f == Fact.SLOT));
        assertTrue(SkillClaims.plan("sustain").gate(f -> f == Fact.SUSTAIN || f == Fact.HEAL_PENDING, false));
        assertTrue(SkillClaims.plan("descend").gate(f -> f == Fact.DESCEND || f == Fact.AIR_ENTRY, false));
    }

    /** R6-7 后续（r6a2）：解饿在等手（EAT_PENDING）时背包普通整理不开始，两个视图都是；已在做的一笔照做完（门只管开始） */
    @Test
    void loadoutDoesNotStartWhileAMealIsWaiting() {
        Decl d = SkillClaims.of("loadout");
        assertTrue(SkillClaims.plan(d).gate(f -> f == Fact.CARRIES, false), "idle and fed");
        assertFalse(SkillClaims.plan(d).gate(f -> f == Fact.CARRIES || f == Fact.EAT_PENDING, false), "hungry with food on the body: the meal goes first");
        assertTrue(SkillClaims.plan(d).gate(f -> f == Fact.CARRIES || f == Fact.EAT_PENDING || f == Fact.LOADOUT, false), "a move already running finishes");
    }

    @Test
    void itemPrerequisitesReadTheSnapshot() {
        Snapshot s = new Snapshot();
        for (Item i : Item.values()) assertEquals(i == Item.NONE, i.has.test(s), i.name());
        s.mace.wind = 3;
        assertTrue(Item.AIR_RECOVERY_GEAR.has.test(s), "AirRecovery needs elytra or a wind charge, not a mace");
        assertFalse(Item.MACE.has.test(s));
        s.mace.wind = -1;
        s.mace.wearingElytra = true;
        s.mace.elytraUsable = true;
        assertTrue(Item.AIR_RECOVERY_GEAR.has.test(s));
        assertEquals(Item.AIR_RECOVERY_GEAR, SkillClaims.of("recovery").requires());
    }

    @Test
    void descendMayRescueDuringARedirectedOrRevokedLift() {
        var d = SkillClaims.of("descend");
        var on = EnumSet.of(Fact.AIR_ENTRY, Fact.LIFT_ROUTING);
        assertFalse(SkillClaims.plan(d).derived(on::contains));
        on.add(Fact.RESCUE_NEEDED);
        assertTrue(SkillClaims.plan(d).derived(on::contains));
        on.add(Fact.LIFT_LAUNCHING);
        assertFalse(SkillClaims.plan(d).derived(on::contains));
        on.remove(Fact.LIFT_ROUTING);
        on.add(Fact.LIFT_REVOKED);
        assertTrue(SkillClaims.plan(d).derived(on::contains));
    }

    /** 推进契约（X1 第 4 步，design §4.4）：持有 LEGS / CARRIER 的技能每个都有 progress 行（建表即校验，没有豁免名单）；飞行一族（持 CARRIER）上限 60
     *  （下高处 80：自己的珍珠等待 60 tick），其余 100 */
    @Test
    void everyBodyHolderDeclaresItsProgress() {
        Set<String> body = new TreeSet<>(), carrier = new TreeSet<>();
        for (SkillClaims.Holds h : SkillClaims.holds()) {
            if (h.skill().equals(SkillClaims.HOST)) continue;
            if (h.resources().contains(Resource.LEGS) || h.resources().contains(Resource.CARRIER)) body.add(h.skill());
            if (h.resources().contains(Resource.CARRIER)) carrier.add(h.skill());
        }
        assertEquals(body, new TreeSet<>(SkillClaims.progress().keySet()), "progress lines = exactly the body holders");
        for (SkillClaims.Progress p : SkillClaims.progress().values()) {
            assertEquals(p.skill().equals("descend") ? 80 : carrier.contains(p.skill()) ? 60 : 100, p.limit(), p.skill());
            assertTrue(p.signals().contains(SkillClaims.Signal.MOVE), p.skill() + ": displacement always counts");
        }
        assertEquals(Set.of("lift", "descend", "escape", "slot", "recovery"), carrier);
    }

    /** B3-2b（movement_fit_o11 §2.8）：锤战位在地上跑宏时，追敌赶路起得了手且目标不在攻击距离（CHASE_CARRY）才能开始；开始时锤战位被打断表挂起 */
    @Test
    void chaseTravelStartsOverTheMaceSlotOnlyOutOfAttackRange() {
        Decl lift = SkillClaims.of("lift");
        assertFalse(SkillClaims.plan(lift).free(f -> f == Fact.SLOT), "a running mace slot keeps ordinary lifts out");
        assertTrue(SkillClaims.plan(lift).free(f -> f == Fact.SLOT || f == Fact.CHASE_CARRY));
        Decl slot = SkillClaims.of("engageSlot");
        assertTrue(SkillClaims.plan(slot).rows().stream().anyMatch(r -> r.preempting().equals("lift")), "lift starting suspends the mace slot");
    }

    /** 持有 x 所 claims 资源的别人的占用事实（不含打断表里 x 抢占的） */
    private static Set<Fact> blockers(Decl x) {
        return SkillClaims.HOLDS.stream().filter(h -> !h.skill().equals(x.skill()) && !java.util.Collections.disjoint(h.resources(), x.claims())
                && !SkillClaims.preempts(x, h.skill())).map(SkillClaims.Holds::fact).collect(Collectors.toCollection(() -> EnumSet.noneOf(Fact.class)));
    }

    /** when 里出现的占用事实：自身的与别人的 */
    private static Set<Fact> whenHolds(Decl x, boolean own) {
        return x.when().facts().stream().filter(f -> SkillClaims.HOLDS.stream().anyMatch(h -> h.fact() == f && h.skill().equals(x.skill()) == own))
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Fact.class)));
    }
}
