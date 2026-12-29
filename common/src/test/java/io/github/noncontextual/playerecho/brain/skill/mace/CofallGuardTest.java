package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CofallGuardTest {
    private final MaceSkillsTest f = new MaceSkillsTest();
    private final Snapshot s = f.s;
    private final Snapshot.ThreatView low = new Snapshot.ThreatView();
    private final SkillRun run = f.owner();
    private final Arbiter keys = new Arbiter();

    CofallGuardTest() {
        f.h.override("tier.maceDefence", 3);
        s.need = Need.FIGHT;
        s.mace.carries = true;
        s.mace.groundY = s.mace.targetGroundY = 0;
        s.mace.attackCharge = 1;
        s.self.onGround = false;
        s.self.mainHandClass = "mace";
        s.self.fallDistance = 12;
        s.self.pos = new Vec3(0, 65, 0);
        s.self.vel = new Vec3(0, -1.4, 0);
        s.inv.slots.put(ItemIds.MACE, 0);
        s.inv.offhand = ItemIds.TOTEM;
        s.inv.slots.put(ItemIds.SHIELD, 2);
        s.target().inReach = s.target().crosshair = s.target().onGround = false;
        low.id = s.target().id;
        low.visible = true;
        low.mainHandClass = s.target().mainHandClass = "mace";
        low.pos = new Vec3(0, 57.5, 2);
        low.vel = new Vec3(0, -0.8, 0);
        low.observedFall = 4;
        s.threats.add(low);
        observe();
        f.air.beginRetake(run, f.ctx, AirCounter.Act.DIVE);
    }

    private void observe() {
        s.self.eye = s.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
        low.frame = s.tick;
        s.target().pos = low.pos;
        s.target().eye = low.pos.add(new Vec3(0, Ballistics.EYE, 0));
        s.target().estVel = low.vel;
        s.target().dist = s.target().pos.sub(s.self.pos).length();
    }

    private void advance() {
        s.tick++;
        s.self.pos = s.self.pos.add(s.self.vel);
        s.self.fallDistance -= s.self.vel.y();
        s.self.vel = new Vec3(0, Ballistics.nextFallVy(s.self.vel.y()), 0);
        low.vel = new Vec3(0, Ballistics.nextFallVy(low.vel.y()), 0);
        low.pos = low.pos.add(low.vel);
        low.observedFall -= low.vel.y();
        observe();
    }

    private void play() {
        play(f.air);
    }

    private void play(MaceAir air) {
        f.out.clear();
        air.tickBody(run, f.ctx, f.out::add);
        keys.resolve(s.tick, f.out, List.of(run), s.self.usingItem);
    }

    @Test void lowerEyesReachMyFeetFirstAndTheShieldCoversContact() {
        new CofallGuardTest().compareHandsAndDeadlines();
        int contact = AirCounter.diver(s).contact().etaMin();
        assertTrue(contact >= Mechanics.SHIELD_DELAY + 1);
        for (;;) {
            play();
            assertEquals(Button.HOLD, keys.get(Channel.MOUSE_R), "tick " + s.tick);
            assertNotEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
            assertEquals(new HotbarSlot(s.inv.slotOf(ItemIds.SHIELD)), keys.get(Channel.HOTBAR));
            var face = ((Aim) keys.get(Channel.LOOK)).at();
            assertTrue(face.y() < s.self.eye.y() && face.z() > s.self.eye.z());
            if (s.tick == contact) break;
            s.inv.selected = s.inv.slotOf(ItemIds.SHIELD);
            s.self.useTicks = (int) s.tick;
            s.self.usingItem = true;
            s.self.activeItem = ItemIds.SHIELD;
            advance();
        }
        assertTrue(ItemUse.blocking(s.self));
        assertFalse(s.self.onGround || low.onGround);
        assertTrue(low.pos.y() < s.self.pos.y());
        assertTrue(DiveForecast.distanceSquared(s.target().eye, s.self.pos, DiveForecast.HEIGHT, 0) <= DiveForecast.REACH * DiveForecast.REACH);
        assertTrue(DiveForecast.distanceSquared(s.self.eye, low.pos, DiveForecast.HEIGHT, 0) > DiveForecast.REACH * DiveForecast.REACH);
        advance();
        s.threats.clear();
        play();
        assertEquals(Button.RELEASE, keys.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(s.inv.slotOf(ItemIds.MACE)), keys.get(Channel.HOTBAR));
    }

    private void packed() {
        low.pos = new Vec3(0, 56.5, 2);
        observe();
        f.h.override("maceShield.use", 1);
        f.h.override("tier.spearStab", 3);
        s.mace.airSkillActive = true;
        s.mace.elytraHotbar = 8;
        s.mace.elytraInv = s.mace.emptySlot = -1;
        s.inv.slots.remove(ItemIds.SHIELD);
        String[] hot = {"MACE", "SPEAR", "AXE", "PEARL", "SWORD", "APPLE", "WIND", "FLIGHT_FIREWORK", "GLIDER"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, hot.length);
        s.inv.mainKinds[17] = "SHIELD";
        s.inv.packSlots.put(ItemIds.SHIELD, 17);
        s.demand = new ItemDemand();
    }

    @Test void oneMoreTickInTheMenuMissesTheSameCofall() {
        packed();
        s.mace.groundY = s.mace.targetGroundY = 46;
        var threat = AirCounter.diver(s);
        int eta = threat.contact().etaMin();
        assertEquals(eta, threat.peak().tick());
        int reaction = 2;
        int fetch = eta - reaction - ShieldFront.lead(s, 0);
        assertTrue(fetch > 0);
        var late = new CofallGuardTest();
        late.packed();
        late.s.mace.groundY = late.s.mace.targetGroundY = 46;
        late.tryPack(reaction, fetch + 1, false);
        tryPack(reaction, fetch, true);
    }

    @Test void takingTheSameShieldOnlyPaysWithoutABetterAttack() {
        new CofallGuardTest().lateFetch(false);
        lateFetch(true);
    }

    private void lateFetch(boolean defendOnly) {
        packed();
        s.combatDefendOnly = defendOnly;
        s.inv.mainKinds[2] = null;
        s.mace.groundY = s.mace.targetGroundY = 44;
        s.self.protEpf = 16;
        var threat = AirCounter.diver(s);
        assertEquals(threat.contact().etaMin() + 1, threat.peak().tick());
        int reaction = 2;
        int fetch = threat.peak().tick() - reaction - ShieldFront.lead(s, 0);
        assertEquals(2, fetch);
        tryPack(reaction, fetch, defendOnly);
    }

    private void tryPack(int reaction, int fetch, boolean worthIt) {
        s.inv.fetchTicks = fetch;
        var air = new MaceAir(f.tiers, reaction);
        air.beginRetake(run, f.ctx, AirCounter.Act.DIVE);
        for (int i = 0; i < reaction; i++) {
            play(air);
            assertEquals(0, s.demand.early(s.tick));
            advance();
        }
        var seen = AirCounter.diver(s);
        var idle = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
        assertNotEquals(AirCounter.Act.BLOCK, AirCounter.best(f.ctx, seen, false, idle, null, true).act());
        assertEquals(0, s.demand.hp("SHIELD", s.tick));
        play(air);
        assertNotEquals(Button.HOLD, keys.get(Channel.MOUSE_R));
        assertEquals(worthIt, s.demand.early(s.tick) > 0);
        if (!worthIt) return;
        var inv = LoadoutPlan.Inv.of(s);
        var move = LoadoutPlan.next(inv, ItemCategories.Ctx.of(s, f.h, inv.kinds));
        assertNotNull(move);
        assertEquals(17, move.from());
        assertEquals(2, move.to());
        s.demand.checked(s.tick);
        for (int k = 0; k < fetch; k++) advance();
        s.inv.mainKinds[17] = s.inv.mainKinds[2];
        s.inv.mainKinds[2] = "SHIELD";
        s.inv.packSlots.remove(ItemIds.SHIELD);
        s.inv.slots.put(ItemIds.SHIELD, 2);
        play(air);
        assertEquals(Button.HOLD, keys.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(2), keys.get(Channel.HOTBAR));
        assertEquals(ItemIds.TOTEM, s.inv.offhand);
        assertTrue(AirCounter.diver(s).contact().etaMin() >= Mechanics.SHIELD_DELAY);
    }

    @Test void aBrokenViewAndOccupiedHandsCannotStartAFetch() {
        packed();
        low.pos = new Vec3(0, 56, 2);
        observe();
        var pressure = new AirPressure(1);
        assertNull(pressure.shield(f.ctx, AirCounter.diver(s)));
        advance();
        low.visible = false;
        assertNull(AirCounter.diver(s));
        advance();
        low.visible = true;
        assertNull(pressure.shield(f.ctx, AirCounter.diver(s)));
        advance();
        var seen = AirCounter.diver(s);
        s.compose.plannedAttack = s.tick + 1;
        assertNull(pressure.shield(f.ctx, seen));
        s.compose.plannedAttack = IntentOwner.NO_PLAN;
        s.self.itemCooldowns.put(ItemIds.SHIELD, 1);
        assertNull(pressure.shield(f.ctx, seen));
        s.self.itemCooldowns.clear();
        s.parallel = "eat";
        assertNull(pressure.shield(f.ctx, seen));
        s.parallel = null;
        f.h.override("maceShield.use", 0);
        assertNull(pressure.shield(f.ctx, seen));
        f.h.override("maceShield.use", 1);
        assertNotNull(pressure.shield(f.ctx, seen));
        assertEquals(0, s.demand.early(s.tick));
    }

    private void leavingWhileCovered() {
        f.air.flightClear((a, b) -> true);
        f.h.override("airEscape.glide", 1);
        f.h.override("airEat.glide", 1);
        f.h.override("tier.glide", 2);
        s.inv.offhand = ItemIds.SHIELD;
        play();
        assertEquals(Button.HOLD, keys.get(Channel.MOUSE_R));
        s.tick += 17;
        s.need = Need.HEAL;
        s.escapeLow = true;
        s.inv.slots.put(ItemIds.HEAL, 5);
        s.mace.elytraHotbar = 8;
        s.mace.rocketStock = s.mace.fireworks = 12;
        s.mace.groundY = s.mace.targetGroundY = 64;
        s.self.pos = new Vec3(51.09, 75.36, -28.53);
        s.self.vel = new Vec3(.005, -.258, -.003);
        s.self.fallDistance = .58f;
        s.self.hp = 15.8f;
        s.self.yaw = 177.8f;
        s.self.pitch = -34.8f;
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.SHIELD;
        s.self.useTicks = 17;
        low.pos = new Vec3(50.98, 74.34, -30.12);
        low.vel = new Vec3(-.017, -.617, .061);
        low.observedFall = 3;
        low.mainHandClass = "ender_pearl";
        low.mayMace = true;
        observe();
    }

    @Test void theShieldIsNotSurrenderedToEquipWingsInsideAnOpenSmashWindow() {
        leavingWhileCovered();
        assertEquals(0, AirCounter.diver(s).contact().etaMin());
        assertTrue(AirCounter.guardBeforeFlight(s, f.h));
        assertFalse(f.air.willEscape(s, f.h));
        play();
        assertEquals(Button.HOLD, keys.get(Channel.MOUSE_R));
        assertFalse(f.air.phase().startsWith("escape."));
        advance();
        low.visible = false;
        assertTrue(f.air.willEscape(s, f.h));
        play();
        assertTrue(f.air.phase().startsWith("escape."));
        assertEquals(Button.RELEASE, keys.get(Channel.MOUSE_R));
    }

    @Test void giveUpTheGuardWhenItCannotWorkOrThereIsNoTimeToOpenLater() {
        leavingWhileCovered();
        s.self.yaw = 0;
        s.lift.flightTurnTicks = a -> 3;
        assertFalse(AirCounter.guardBeforeFlight(s, f.h));
        s.self.yaw = 177.8f;
        s.self.useTicks = 1;
        assertFalse(AirCounter.guardBeforeFlight(s, f.h));
        s.self.useTicks = 17;
        assertTrue(AirCounter.guardBeforeFlight(s, f.h));
        s.mace.groundY = s.self.pos.y() - 3.5;
        assertFalse(AirCounter.guardBeforeFlight(s, f.h));
        assertTrue(f.air.willEscape(s, f.h));
        s.mace.groundY = 64;
        s.mace.wearingElytra = true;
        assertFalse(AirCounter.guardBeforeFlight(s, f.h));
    }

    @Test void aHeldUseAddsAReleaseToWearButNotToUnfold() {
        leavingWhileCovered();
        var start = FlightActions.estimate(f.ctx, true, false);
        assertEquals(2, start.equipAt());
        assertEquals(3, start.openAt());
        assertEquals(4, start.delay());
        assertEquals(0, FlightActions.ticks(s, FlightActions.Goal.ACCESS));
        assertEquals(start.equipAt(), FlightActions.ticks(s, FlightActions.Goal.EQUIP));
        assertEquals(start.openAt(), FlightActions.ticks(s, FlightActions.Goal.GLIDE));
        assertEquals(start.delay(), FlightActions.propulsionTicks(s));
        s.self.usingItem = false;
        assertEquals(2, FlightActions.estimate(f.ctx, true, false).openAt());
        s.self.usingItem = true;
        s.mace.wearingElytra = true;
        var worn = FlightActions.estimate(f.ctx, false, false);
        assertEquals(0, worn.equipAt());
        assertEquals(1, worn.openAt());
    }

    private MotionPath atShieldContact(double height) {
        f.falling();
        s.self.pos = new Vec3(0, height, 0);
        s.inv.offhand = s.self.activeItem = ItemIds.SHIELD;
        s.self.usingItem = true;
        s.self.useTicks = Mechanics.SHIELD_DELAY;
        low.pos = new Vec3(0, 0, 2);
        low.vel = Vec3.ZERO;
        observe();
        s.target().onGround = s.target().crosshair = s.target().inReach = true;
        s.target().armor = 20;
        s.target().toughness = 12;
        s.lift.flightTurnTicks = angle -> 1;
        return new MotionPath(s, DiveForecast.HORIZON).finish();
    }

    @Test void offhandGuardCannotSpendTheReleaseTickOnASmash() {
        var shortFall = atShieldContact(1.5);
        Vec3 face = s.target().eye;
        assertTrue(shortFall.smashFall(1) > DiveForecast.MIN_FALL);
        assertEquals(0, shortFall.smashFall(2));
        assertTrue(NeedValue.smashOpportunity(s, s.target(), shortFall, 0, 1, 0, 0, true, 0) > 0);
        assertEquals(0, NeedValue.afterGuard(s, shortFall, 0, face, false));

        var enough = atShieldContact(2.1);
        assertTrue(enough.smashFall(2) > DiveForecast.MIN_FALL);
        assertEquals(0, NeedValue.afterGuard(s, enough, 1, face, false));
        double off = NeedValue.afterGuard(s, enough, 0, face, false);
        s.inv.shieldHand = 1;
        double swapped = NeedValue.afterGuard(s, enough, 0, face, false);
        s.inv.shieldHand = -1;
        s.inv.offhand = ItemIds.TOTEM;
        s.inv.selected = s.inv.slotOf(ItemIds.SHIELD);
        s.self.mainHandClass = "shield";
        double main = NeedValue.afterGuard(s, enough, 0, face, true);
        assertEquals(main, swapped, 1e-9);
        assertTrue(off > main && main > 0);
    }

    @Test void alreadyDisabledOffhandShieldLeavesTheNextClickAvailable() {
        atShieldContact(0.7);
        f.smash().tick(run, f.ctx, f.out::add);
        assertEquals(0, f.attacks());
        f.out.clear();
        s.self.activeItem = null;
        s.self.usingItem = false;
        s.self.useTicks = 0;
        s.self.itemCooldowns.put(ItemIds.SHIELD, 1);
        f.smash().tick(run, f.ctx, f.out::add);
        assertEquals(1, f.attacks());
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOUSE_L)
                && new HotbarSlot(s.mace.mace).equals(i.get(Channel.HOTBAR))));
    }

    private AirCounter.Threat lungeWindow() {
        f.h.override("tier.spearStab", 3);
        s.predictTier = 3;
        s.combatDefendOnly = true;
        s.mace.spear = 1;
        s.mace.lunge = 3;
        s.inv.slots.remove(ItemIds.SHIELD);
        s.mace.groundY = s.mace.targetGroundY = 64;
        s.self.pos = new Vec3(0, 72, 0);
        s.self.vel = new Vec3(0, -.6, 0);
        s.self.yaw = s.self.pitch = 0;
        s.self.protEpf = 16;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 14) / 15);
        low.pos = new Vec3(0, 71.5, 1.5);
        low.vel = new Vec3(0, DiveForecast.G - .6 / DiveForecast.DRAG_Y, 0);
        low.observedFall = 2;
        observe();
        var threat = AirCounter.diver(s);
        assertEquals(0, threat.contact().etaMin());
        assertEquals(8, threat.peak().tick());
        return threat;
    }

    @Test void canLungePastALaterSmashEvenWhenTheFirstIsInReach() {
        var threat = lungeWindow();
        var nothing = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
        var best = AirCounter.best(f.ctx, threat, false, nothing, null, true);
        assertEquals(AirCounter.Act.LUNGE, best.act());
        assertTrue(best.cost() > 0 && best.cost() < threat.pain());
        play();
        assertEquals(new HotbarSlot(s.mace.spear), keys.get(Channel.HOTBAR));
        assertEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
        advance();
        s.report.attack = Snapshot.Outcome.EXECUTED;
        s.report.lungeImpulse = Ballistics.lungeImpulse(s, s.mace.lunge);
        play();
        assertNotEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
    }

    @Test void turningAndChargingCanOverlapBeforeTheLunge() {
        lungeWindow();
        s.self.pitch = 25;
        s.inv.selected = s.mace.wind;
        s.self.attackPerTick = Mechanics.attackCooldownTicks(null);
        s.mace.attackCharge = .6f;
        assertEquals(2, AirLunge.prepare(f.ctx).pressAt(s, 0));
        play();
        assertNotEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
        assertTrue(keys.get(Channel.LOOK) instanceof Aim);
        advance();
        s.self.pitch = 12;
        s.mace.attackCharge = .8f;
        play();
        assertNotEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
        advance();
        s.self.pitch = 0;
        s.mace.attackCharge = 1;
        play();
        assertEquals(new HotbarSlot(s.mace.spear), keys.get(Channel.HOTBAR));
        assertEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
    }

    @Test void noLungeValueIfTheFirstMovementComesAfterContact() {
        var threat = lungeWindow();
        var nothing = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
        s.self.pitch = 25;
        s.lift.flightTurnTicks = angle -> threat.peak().tick();
        assertEquals(AirCounter.Act.STAY, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
        s.self.pitch = 0;
        s.mace.wind = -1;
        s.mace.attackCharge = 0;
        s.self.attackPerTick = threat.peak().tick();
        assertEquals(AirCounter.Act.STAY, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
        s.mace.attackCharge = 1;
        s.mace.spearAllyAhead = true;
        assertEquals(AirCounter.Act.STAY, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
    }

    @Test void aFasterChargeStillNeedsAFreeHandOnTheClickTick() {
        var threat = lungeWindow();
        s.self.attackPerTick = Mechanics.attackCooldownTicks("mace");
        s.mace.attackCharge = 0;
        int wait = AirLunge.prepare(f.ctx).pressAt(s, 0);
        assertEquals(Mechanics.ticksToReady(0, Mechanics.attackCooldownTicks(null), 1), wait);
        var side = new AirLunge();
        assertTrue(side.dodge(run, f.ctx, f.out::add, 0, threat.peak().tick()));
        keys.resolve(s.tick, f.out, List.of(run), false);
        assertEquals(new HotbarSlot(s.mace.wind), keys.get(Channel.HOTBAR));
        assertNotEquals(Button.CLICK, keys.get(Channel.MOUSE_L));
        f.out.clear();
        s.tick += wait;
        s.inv.selected = s.mace.wind;
        s.mace.attackCharge = 1;
        s.self.usingItem = true;
        assertFalse(side.dodge(run, f.ctx, f.out::add, 0, threat.peak().tick() - wait));
        assertTrue(f.out.isEmpty());
    }

    @Test void aGlidingTurnCanShowMyBackAfterMyOriginalLandingTime() {
        s.self.pos = new Vec3(0, 68, 0);
        s.self.vel = new Vec3(0, -0.85, 0.32);
        s.self.yaw = 0;
        s.self.pitch = 45;
        s.self.gliding = s.mace.wearingElytra = true;
        s.self.armor = 20;
        s.self.toughness = 12;
        s.self.mainHandClass = "sword";
        s.inv.offhand = s.self.activeItem = ItemIds.SHIELD;
        s.self.usingItem = true;
        s.self.useTicks = Mechanics.SHIELD_DELAY;
        s.mace.groundY = s.mace.targetGroundY = 64;
        low.pos = new Vec3(0, 68.5, 2.55);
        low.vel = low.vel3 = new Vec3(0, -0.4 / DiveForecast.DRAG_Y + DiveForecast.G, 0);
        low.observedFall = 2;
        observe();
        s.self.eye = s.self.pos.add(new Vec3(0, 0.4, 0));
        var threat = AirCounter.diver(s);
        var face = ShieldFront.face(s, low, threat.contact());
        var dir = face.sub(s.self.eye);
        int turn = ShieldFront.turn(s, face, s.lift.flightTurnTicks);
        var guard = ShieldFront.cover(s, face, turn);
        assertEquals(0, guard.ready());
        var still = threat.still();
        var motion = new MotionPath(s, DiveForecast.HORIZON).until(turn).turn(dir.scale(1 / dir.length())).finish();
        assertEquals(5, still.touchdown());
        assertEquals(7, motion.touchdown());
        assertEquals(-1, threat.contact().strike(motion, still, guard, 5).tick());
        assertTrue(motion.y(6) > s.mace.groundY && motion.z(6) > low.pos.z());
        assertEquals(6, threat.contact().strike(motion, still, guard, 6).tick());
        assertEquals(7, threat.contact().strike(motion, still, guard, motion.touchdown()).tick());
        double exposed = threat.guarded(s, motion, guard);
        assertTrue(exposed > 0);
        assertEquals(threat.danger(motion, s), exposed, 1e-8);
    }

    @Test void aLateShieldStillCutsOffTheHeavierReachableSmash() {
        s.self.protEpf = 16;
        s.mace.groundY = s.mace.targetGroundY = 48;
        s.inv.offhand = ItemIds.SHIELD;
        s.self.yaw = 180;
        var threat = AirCounter.diver(s);
        var still = threat.still();
        var nothing = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
        assertEquals(7, threat.contact().etaMin());
        assertEquals(8, threat.peak().tick());
        var late = new ShieldFront.Cover(0, 1, 8);
        var exposed = threat.contact().strike(still, still, late);
        assertEquals(7, exposed.tick());
        assertTrue(exposed.fall() < threat.peak().fall());
        s.lift.flightTurnTicks = angle -> 7;
        var best = AirCounter.best(f.ctx, threat, false, nothing, null, true);
        assertEquals(AirCounter.Act.BLOCK, best.act());
        assertTrue(best.cost() > 0 && best.cost() < threat.pain());
        s.lift.flightTurnTicks = angle -> 8;
        assertEquals(AirCounter.Act.STAY, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
        assertEquals(threat.peak(), threat.contact().strike(still, still, new ShieldFront.Cover(0, 1, 0, 7)));
    }

    private void compareHandsAndDeadlines() {
        s.mace.groundY = s.mace.targetGroundY = 48;
        var threat = AirCounter.diver(s);
        assertEquals(8, threat.peak().tick());
        var nothing = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
        s.inv.offhand = ItemIds.SHIELD;
        play();
        assertEquals(Button.HOLD, keys.get(Channel.MOUSE_R));
        assertNotEquals(new HotbarSlot(s.inv.slotOf(ItemIds.SHIELD)), keys.get(Channel.HOTBAR));
        s.self.itemCooldowns.put(ItemIds.SHIELD, 1);
        assertNotEquals(AirCounter.Act.BLOCK, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
        s.self.itemCooldowns.clear();
        s.self.yaw = 180;
        s.lift.flightTurnTicks = a -> threat.contact().etaMin() + 1;
        assertNotEquals(AirCounter.Act.BLOCK, AirCounter.best(f.ctx, threat, false, nothing, null, true).act());
        s.self.yaw = 0;
        for (int k = 0; k < threat.contact().etaMin(); k++) advance();
        var now = AirCounter.diver(s);
        assertEquals(0, now.contact().etaMin());
        assertNotEquals(AirCounter.Act.BLOCK, AirCounter.best(f.ctx, now, false, nothing, null, true).act());
        s.self.activeItem = ItemIds.SHIELD;
        s.self.usingItem = true;
        s.self.useTicks = Mechanics.SHIELD_DELAY;
        assertEquals(AirCounter.Act.BLOCK, AirCounter.best(f.ctx, now, false, nothing, null, true).act());
    }
}
