package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot;
import io.github.noncontextual.playerecho.brain.skill.ranged.BowShot;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 共用接近原子与打法（s2_design S2b）：次序同改前 act()（脱困 → 环格 → 分支）；阶段写进 Snapshot.fight；故意站着的阶段自报推进（4(d)）；
 * 交战记给下一 tick（B7）；过渡续做只在本打法上一 tick 在走、仍有目标时（裁决 2，L-104）；搭桥承诺只由在走的打法报（A5）；弩可行看物品与贴身滞回、不看军衔（Q2 / Q5）
 */
class ApproachTest {
    /** 脚本宿主：各分支回 step，记调用顺序 */
    static final class Port implements FightPort {
        final List<String> calls = new ArrayList<>();
        boolean stuck, ring, working, bridging, crit;
        Step melee = Step.walk(Phase.APPROACH), crossbow = Step.stand(null), dragon = Step.stand(null);

        public boolean unstick(IntentOwner o) { calls.add("unstick"); return stuck; }
        public boolean ring(IntentOwner o) { calls.add("ring"); return ring; }
        public Step dragonWait(IntentOwner o, FightStyle.Motion motionKind) { calls.add("dragon"); return dragon; }
        public Step melee(IntentOwner o, FightStyle.Motion motionKind, boolean skirmish, boolean wasEngaged) { calls.add("melee" + (skirmish ? ":skirmish" : "") + (wasEngaged ? ":engaged" : "")); return melee; }
        public Step crossbow(IntentOwner o, FightStyle.Motion motionKind, boolean wasEngaged) { calls.add("crossbow"); return crossbow; }
        public void retreatKeys(IntentOwner o) { calls.add("retreat"); }
        public boolean bridging() { return bridging; }
        public boolean working() { return working; }
        public boolean chaseCrit() { return crit; }
    }

    final Port port = new Port();
    final Approach approach = new Approach(port);
    final FightSlot slot = new FightSlot(approach, List.of(new CrossbowStyle(), new DragonWaitStyle(), new SkirmishStyle(), new KnockStyle(), new CritStyle()));
    final Snapshot snap = new Snapshot();
    final Snapshot.EnemyView e = new Snapshot.EnemyView();
    final Map<String, Double> habit = new HashMap<>();
    final HabitView h = new HabitView() {
        public double num(String path, double fallback) { return habit.getOrDefault(path, fallback); }

        public String str(String path, String fallback) { return fallback; }
    };
    final SkillContext c = new SkillContext(snap, null, null, h, null, Rng.seeded(1), 7);
    final SkillRun mount = new SkillRun(slot, null, Band.MAIN, 7, 0, null);

    ApproachTest() {
        snap.self.pos = Vec3.ZERO;
        snap.self.eye = new Vec3(0, 1.62, 0);
        snap.self.onGround = true;
        e.id = 3;
        e.visible = true;
        e.pos = new Vec3(8, 0, 0);
        e.eye = new Vec3(8, 1.62, 0);
        e.dist = 8;
        snap.targets.add(e);
    }

    StyleBase style(String id) {
        for (var k : slot.techniques()) if (k.id().equals(id)) return (StyleBase) k;
        throw new IllegalArgumentException(id);
    }

    /** 选中 id、建快照（清 Snapshot.fight，同宿主）、跑一 tick 打法挂载 */
    Status tick(long t, String id) {
        snap.tick = t;
        snap.fight.reset();
        snap.primary = id;
        return slot.tick(mount, c, intent -> {});
    }

    @Test
    void theOrderIsUnstickThenRingThenTheBranch() {
        port.stuck = true;
        tick(1, "knockStyle");
        assertEquals(List.of("unstick"), port.calls, "stuck: digging out consumes the tick (A14 first)");
        assertNull(snap.fight.phase, "unsticking is not a melee phase");
        assertEquals("knockStyle", snap.fight.style);
        port.calls.clear();
        port.stuck = false;
        port.ring = true;
        tick(2, "knockStyle");
        assertEquals(List.of("unstick", "ring"), port.calls, "dragon ring before any branch (A15)");
        port.calls.clear();
        port.ring = false;
        tick(3, "knockStyle");
        assertEquals(List.of("unstick", "ring", "melee"), port.calls);
        assertEquals(Phase.APPROACH, snap.fight.phase);
    }

    @Test
    void standingPhasesReportProgressWalkingDoesNot() {
        long before = slot.progress();
        tick(1, "knockStyle");
        assertEquals(before, slot.progress(), "walking: the MOVE signal covers it");
        port.melee = FightPort.Step.stand(Phase.SEEK);
        tick(2, "knockStyle");
        assertEquals(before + 1, slot.progress(), "seek look-around at the spot: a STEP");
        port.melee = FightPort.Step.stand(Phase.APPROACH);
        tick(3, "knockStyle");
        assertEquals(before + 2, slot.progress(), "perch stance wait: a STEP");
        snap.host.shooterTicks = 0;
        tick(4, "crossbowStyle");
        assertEquals(before + 3, slot.progress(), "crossbow standing shots: a STEP");
        port.melee = FightPort.Step.walk(Phase.APPROACH);
        port.working = true;
        tick(5, "knockStyle");
        assertEquals(before + 4, slot.progress(), "the navigator queues / waits / digs: a STEP");
        port.working = false;
        port.stuck = true;
        tick(6, "knockStyle");
        assertEquals(before + 5, slot.progress(), "digging out of a block: a STEP");
        assertTrue(slot.holding(6));
    }

    @Test
    void dragonWaitStandsAndReportsProgress() {
        e.dragon = true;
        e.pos = new Vec3(4, 10, 0);
        e.eye = new Vec3(4, 11.62, 0);
        assertTrue(style("dragonWaitStyle").ready(c));
        assertFalse(style("knockStyle").ready(c), "a high dragon is the waiting style's");
        long before = slot.progress();
        tick(1, "dragonWaitStyle");
        assertEquals(List.of("unstick", "ring", "dragon"), port.calls);
        assertEquals(before + 1, slot.progress());
        assertTrue(slot.holding(1), "standing on purpose holds the legs");
        snap.host.onFire = true;
        assertFalse(style("dragonWaitStyle").ready(c), "burning: not standing still (as act() before)");
        assertTrue(style("knockStyle").ready(c), "burning under a high dragon: the melee branch, as before");
    }

    @Test
    void engagingIsRecordedForTheNextTickAndDoesNotHoldTheLegs() {
        port.melee = new FightPort.Step(Phase.ENGAGE, false, false);
        tick(10, "critStyle");
        assertEquals(Phase.ENGAGE, snap.fight.phase);
        assertTrue(snap.fight.engage() && snap.fight.melee() && !snap.fight.retreat());
        assertTrue(approach.wasEngaged(11), "B7: the next tick reads 'engaged last tick'");
        assertFalse(approach.wasEngaged(12));
        assertFalse(slot.holding(10), "the parts move the legs while engaged");
        port.calls.clear();
        tick(11, "critStyle");
        assertTrue(port.calls.contains("melee:engaged"), "the crit setup is only judged while approaching: the branch knows it engaged last tick");
    }

    @Test
    void chaseCritIsWrittenAfterTheApproach() {
        port.crit = true;
        tick(1, "knockStyle");
        assertTrue(snap.host.chaseCrit, "B4: after the approach, from this tick's navigator state");
    }

    @Test
    void skirmishRetreatHandsTheKeysInsideTheStyle() {
        snap.command = new io.github.noncontextual.playerecho.brain.core.CommandParams(io.github.noncontextual.playerecho.brain.core.CommandMode.FOLLOW, null, 0, "skirmish", false, false);
        assertTrue(style("skirmishStyle").ready(c));
        assertFalse(style("knockStyle").ready(c), "the skirmish formation is its own style");
        port.melee = FightPort.Step.walk(Phase.RETREAT);
        tick(1, "skirmishStyle");
        assertEquals(List.of("unstick", "ring", "melee:skirmish", "retreat"), port.calls);
        assertTrue(snap.fight.retreat());
    }

    @Test
    void onlySelfDefenceOrNoTargetDoesNothing() {
        snap.combatDefendOnly = true;
        assertEquals(Status.FAILURE, tick(1, "knockStyle"), "no work: hand back (L-104)");
        assertTrue(port.calls.isEmpty());
        assertNull(snap.fight.style);
        snap.combatDefendOnly = false;
        snap.targets.clear();
        assertEquals(Status.FAILURE, tick(2, "critStyle"));
        assertTrue(port.calls.isEmpty());
    }

    /** 裁决 2：换到回血 / 避险 / 补给时上一 tick 还在走、仍有目标、腿没被拿走 = 维持类续做；没目标、腿被仲裁拿走、换到执行命令都不续 */
    @Test
    void theTransitionContinuationNeedsMovementAndWork() {
        tick(1, "knockStyle");
        snap.tick = 2;
        snap.primary = "sustain";
        snap.need = Need.HEAL;
        assertEquals(Continuation.MAINTAIN, slot.continues(c));
        snap.need = Need.COMMAND;
        assertEquals(Continuation.NONE, slot.continues(c), "to the command need: no continuation (as the command skills)");
        snap.need = Need.AVOID;
        snap.tick = 3;
        assertEquals(Continuation.NONE, slot.continues(c), "did not move last tick");
        snap.tick = 2;
        snap.targets.clear();
        assertEquals(Continuation.NONE, slot.continues(c), "no target: no work");
        snap.targets.add(e);
        style("knockStyle").denied(new SkillRun(style("knockStyle"), null, Band.MAIN, 7, 1, null), Intent.of(mount).put(Channel.MOVE_PLANAR, Move.NONE));
        assertEquals(Continuation.NONE, slot.continues(c), "the arbiter gave the legs to someone else");
        tick(4, "knockStyle");
        snap.need = Need.SUPPLY;
        assertEquals(Continuation.MAINTAIN, slot.continues(c), "chosen again: the lost legs are forgotten");
    }

    /** A5：搭桥承诺只由此刻在走的那个打法报；别的打法、站着、不搭桥都是 0 */
    @Test
    void theBridgeCommitmentBelongsToTheMovingStyle() {
        habit.put("commit.bridge", 0.6);
        habit.put("tier.bridge", 3.0);
        port.bridging = true;
        tick(1, "knockStyle");
        assertEquals(0.6, slot.commitment(c), 1e-12);
        assertEquals(0.6, style("knockStyle").commitment(c), 1e-12);
        assertEquals(0, style("critStyle").commitment(c), "not the style that walked");
        port.bridging = false;
        assertEquals(0, slot.commitment(c));
        port.bridging = true;
        port.melee = FightPort.Step.stand(Phase.SEEK);
        tick(5, "knockStyle");
        assertEquals(0, slot.commitment(c), "standing: no bridge in progress for this style");
        approach.full(mount, c, new BowShot(null));
        assertEquals(0, slot.commitment(c), "the bow's chase owns the atom now");
    }

    @Test
    void crossbowFeasibilityIsItemAndCloseLatchNotRank() {
        Range.CloseLatch latch = new Range.CloseLatch(5, 8);
        assertFalse(latch.update(12));
        assertTrue(latch.update(5), "entered the close line");
        assertTrue(latch.update(7.9), "still inside the hysteresis band");
        assertTrue(latch.update(8), "exit is strictly beyond closeExit");
        assertFalse(latch.update(8.1), "back beyond closeExit");
        CrossbowStyle bow = new CrossbowStyle();
        snap.host.shooterTicks = 0;
        assertTrue(bow.ready(c));
        snap.combatDefendOnly = true;
        assertFalse(bow.ready(c));
        snap.combatDefendOnly = false;
        snap.host.shooterTicks = Integer.MAX_VALUE;
        assertFalse(bow.ready(c));
        assertTrue(style("knockStyle").ready(c) || style("critStyle").ready(c), "close: a melee style takes over");
    }

    @Test
    void aLoadedCrossbowIsWorthMoreAndOnlyAnUnfinishedChargeIsHeld() {
        var bow = style(CrossbowStyle.ID);
        snap.inv.slots.put(ItemIds.CROSSBOW, 0);
        snap.inv.slots.put(ItemIds.BLAST_ROCKET, 7);
        e.dist = 12;
        e.pos = new Vec3(e.dist, 0, 0);
        snap.host.shooterTicks = 20;
        double reload = bow.value(c);
        assertFalse(bow.holdsSelection(c));
        snap.host.shooterTicks = 0;
        assertTrue(bow.value(c) > reload);
        assertFalse(bow.holdsSelection(c), "a loaded bolt survives the swap");
        snap.self.usingItem = true;
        snap.self.activeItem = ItemIds.CROSSBOW;
        snap.host.shooterTicks = 5;
        assertTrue(bow.holdsSelection(c));
        e.dist = 3;
        e.pos = new Vec3(e.dist, 0, 0);
        snap.host.shooterTicks = 20;
        assertFalse(bow.holdsSelection(c), "the blade lands before the charge is done");
        snap.host.shooterTicks = Integer.MAX_VALUE;
        assertFalse(bow.ready(c));
        assertFalse(bow.holdsSelection(c));
    }

    /** 他跳到头上、弩还没上：等他落下来砍，剑先不换；要回血要躲照样能放下 */
    @Test
    void waitingForHimToLandHoldsTheWeaponNotTheNeed() {
        var sword = style("knockStyle");
        e.pos = new Vec3(3.5, 8, 0);
        e.dist = e.pos.length();
        snap.self.attackProgress = 1;
        snap.host.closeEnter = 5;
        snap.host.shooterTicks = 25;
        assertTrue(sword.holdsSelection(c));
        assertEquals(0, sword.commitment(c));
        snap.host.shooterTicks = 0;
        assertFalse(sword.holdsSelection(c), "the bolt is already loaded");
    }

    @Test
    void cooldownDoesNotStartAChaseThatCannotReachBeforeTheShot() {
        e.pos = new Vec3(14, 0, 0);
        e.dist = 14;
        assertTrue(CrossbowStyle.keepPosition(snap, 4));
        assertFalse(CrossbowStyle.keepPosition(snap, Integer.MAX_VALUE));
        e.visible = false;
        assertFalse(CrossbowStyle.keepPosition(snap, 4));
        e.visible = true;
        snap.routeEta = 3;
        assertTrue(CrossbowStyle.keepPosition(snap, 4), "the sword is still on cooldown");
        snap.self.attackProgress = 1;
        assertFalse(CrossbowStyle.keepPosition(snap, 4));

        // ROUTEREACH1228
        snap.routeEta = Double.NaN;
        double direct = SwitchCost.meleeEta(snap);
        int ready = (int) Math.ceil(direct);
        assertFalse(CrossbowStyle.keepPosition(snap, ready));
        var steps = new ArrayList<Path.Step>();
        steps.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int z = 1; z <= 4; z++) steps.add(new Path.Step(0, 0, z, Moves.Kind.WALK, null));
        for (int x = 1; x <= 14; x++) steps.add(new Path.Step(x, 0, 4, Moves.Kind.WALK, null));
        for (int z = 3; z >= 0; z--) steps.add(new Path.Step(14, 0, z, Moves.Kind.WALK, null));
        double[] elapsed = new double[steps.size()];
        snap.routeWalk = Primitives.pathTime(new Path(steps, true), 0, Primitives.SWIM, null, elapsed);
        assertEquals(8 * Primitives.SPRINT, SwitchCost.meleeEta(snap) - direct, 1e-6);
        assertEquals(4 * Primitives.SPRINT, elapsed[4], 1e-6);
        assertEquals(SwitchCost.meleeEta(snap), AttackUtility.walkIn(snap, SwitchCost.REACH), 1e-6);
        assertTrue(CrossbowStyle.keepPosition(snap, ready));
        snap.routeEta = 3;
        assertFalse(CrossbowStyle.keepPosition(snap, ready));
        e.inReach = true;
        assertEquals(0, SwitchCost.meleeEta(snap), 1e-6);
        e.inReach = false;
        e.dist = 5;
        assertFalse(CrossbowStyle.keepPosition(snap, 1));
        e.dist = 19;
        assertFalse(CrossbowStyle.keepPosition(snap, 1));
    }

    private boolean keepsStyle(StyleBase running, boolean admitted) {
        return keepsStyle(running, admitted, 100);
    }

    private boolean keepsStyle(StyleBase running, boolean admitted, double cartWorth) {
        var def = ContentRegistry.get().skill("tntCart");
        var cart = new TntCart(t -> def.tier(String.valueOf(t)), null);
        var rival = style("critStyle");
        boolean[] gate = {false, false};
        var choices = new CandidateSets(List.of(
                new CandidateSets.Entry(running, h, () -> running.ready(c), () -> 0,
                        () -> running.holdsSelection(c), () -> 1),
                new CandidateSets.Entry(rival, h, () -> gate[1], () -> 0, () -> false, () -> 1),
                new CandidateSets.Entry(cart, h, () -> gate[0] && cart.ready(c), () -> 0, () -> false, () -> cartWorth)));
        assertSame(running, choices.choose(Need.FIGHT, snap, h, Rng.seeded(1), running));
        gate[1] = true;
        assertSame(running, choices.choose(Need.FIGHT, snap, h, Rng.seeded(1), running), "an equal rival is no reason to change");
        gate[0] = admitted;
        return choices.choose(Need.FIGHT, snap, h, Rng.seeded(1), running) == running;
    }

    @Test void closeMeleeGivesWayToACartByWhatItIsWorth() {
        var melee = style("knockStyle");
        e.dist = 4.5;
        snap.inv.slots.put(ItemIds.RAIL, 2);
        snap.inv.slots.put(ItemIds.TNT_CART, 3);
        snap.inv.slots.put(ItemIds.FLAME_BOW, 4);
        snap.inv.arrows = 16;
        assertTrue(keepsStyle(melee, false));
        assertFalse(keepsStyle(melee, true));
        e.dist = 2.5;
        e.inReach = true;
        snap.self.attackProgress = 1;
        assertFalse(keepsStyle(melee, true), "being in reach is not a lock");
        assertTrue(keepsStyle(melee, true, 0.5), "a cart worth less than the swing");
    }

    @Test
    void loadedRocketCanYieldWhenTheCartHasItsOwnFlameBow() {
        var bow = style(CrossbowStyle.ID);
        snap.host.shooterTicks = 0;
        snap.inv.slots.put(ItemIds.CROSSBOW, 4);
        snap.inv.slots.put(ItemIds.BLAST_ROCKET, 7);
        snap.inv.slots.put(ItemIds.RAIL, 0);
        snap.inv.packSlots.put(ItemIds.TNT_CART, 12);
        snap.inv.packSlots.put(ItemIds.FLAME_BOW, 13);
        snap.inv.arrows = 1;
        assertTrue(bow.ready(c));
        assertTrue(keepsStyle(bow, false));
        assertFalse(keepsStyle(bow, true));
        snap.inv.arrows = 0;
        assertTrue(keepsStyle(bow, true));
    }

    @Test
    void loadedArrowCanYieldToCartSetup() {
        var bow = style(CrossbowStyle.ID);
        snap.host.shooterTicks = 0;
        snap.inv.slots.put(ItemIds.CROSSBOW, 4);
        snap.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 4);
        snap.inv.slots.put(ItemIds.FLINT, 3);
        snap.inv.slots.put(ItemIds.RAIL, 0);
        snap.inv.packSlots.put(ItemIds.TNT_CART, 12);
        assertTrue(bow.ready(c));
        assertTrue(keepsStyle(bow, false));
        assertFalse(keepsStyle(bow, true));
        snap.inv.packSlots.clear();
        assertTrue(keepsStyle(bow, true));
    }

    @Test
    void onlyTheSelectedCrossbowFetchesFromThePack() {
        snap.inv.packSlots.put(ItemIds.CROSSBOW, 22);
        snap.host.shooterTicks = 1;
        assertTrue(style("crossbowStyle").ready(c));
        snap.primary = "knockStyle";
        assertNull(slot.moveItem(c));
        snap.primary = "crossbowStyle";
        assertEquals(ItemIds.CROSSBOW, slot.moveItem(c));
        snap.inv.slots.put(ItemIds.CROSSBOW, 2);
        assertNull(slot.moveItem(c));
        habit.put("tier.crossbowVolley", 0.0);
        assertFalse(style("crossbowStyle").ready(c));
    }

    @Test
    void bowAndMaceApproachNeverOverrideThePickWithACrossbow() {
        snap.inv.slots.put(ItemIds.CROSSBOW, 2);
        snap.host.shooterTicks = 0;
        approach.full(mount, c, new BowShot(null));
        assertEquals(List.of("unstick", "ring", "melee"), port.calls);
        assertEquals("bowShot", snap.fight.style);
        port.calls.clear();
        approach.full(mount, c, new EngageSlot(List.of(), null, null, null));
        assertEquals(List.of("unstick", "ring", "melee"), port.calls);
        port.calls.clear();
        e.dragon = true;
        e.pos = new Vec3(4, 10, 0);
        approach.full(mount, c, new EngageSlot(List.of(), null, null, null));
        assertEquals(List.of("unstick", "ring", "dragon"), port.calls);
    }

    @Test void stayingAtTheSameSearchPointDoesNotRenewProgress() {
        port.melee = FightPort.Step.stand(Phase.SEEK);
        tick(1, "knockStyle");
        long arrived = slot.progress();
        port.working = true;
        for (int t = 2; t <= 100; t++) tick(t, "knockStyle");
        assertEquals(arrived, slot.progress());
    }
}
