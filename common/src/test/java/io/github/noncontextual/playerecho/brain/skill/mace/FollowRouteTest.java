package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FollowRouteTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final FollowLift lift = new FollowLift(f.tiers, null);
    final SkillRun run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);

    FollowRouteTest() {
        f.s.targets.clear();
        f.s.self.eye = new Vec3(0, 1.62, 0); f.s.self.yaw = -90; f.s.self.pitch = -30;
        f.s.mace.wearingElytra = true; f.s.mace.fireworks = 32;
        f.s.lift.goal = new Vec3(70, 0, 0); f.s.lift.leader = f.s.lift.goal; f.s.lift.wanted = true;
        f.s.lift.route = List.of(new Vec3(12, 6, 0), new Vec3(54, 6, 0), f.s.lift.goal);
    }

    void tick() { f.out.clear(); lift.tick(run, f.ctx, f.out::add); f.s.tick++; }
    boolean uses() { return f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK); }

    @Test void routeStartsWithShallowClimbAndWaitsForActualBoost() {
        f.h.override("firework.mace", 0);
        tick(); assertEquals("jump", lift.state());
        f.s.self.onGround = false; f.s.self.gliding = true;
        tick(); assertEquals("route", lift.state());
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(f.s.mace.firework).equals(i.get(Channel.HOTBAR))));
        Aim aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        Vec3 direction = aim.at().sub(f.s.self.eye);
        double pitch = Ballistics.pitchTo(direction.x(), direction.y(), direction.z());
        assertTrue(pitch >= -35 && pitch <= 15, "open route must not request vertical thrust");
        f.s.self.fireworkBoostLeft = 20; f.s.tick += 10;
        tick(); assertFalse(uses(), "a real active boost prevents another rocket");
    }

    @Test void aTargetTwoBlocksLowerStillGetsAPoweredFirstLeg() {
        var leg = Primitives.directLeg(30, -2);
        assertNotNull(leg);
        assertFalse(Primitives.poweredStart(4));
        assertTrue(Primitives.poweredStart(leg.rise()));
        f.s.lift.leader = f.s.lift.goal = new Vec3(30, -2, 0);
        f.s.lift.route = List.of(new Vec3(leg.run(), leg.rise(), 0), new Vec3(30 - leg.back(), 4, 0), f.s.lift.goal);
        tick();
        assertEquals("jump", lift.state());
        f.s.self.onGround = false;
        f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, Primitives.JUMP_PEAK, 0);
        f.s.self.eye = f.s.self.pos.add(new Vec3(0, .4, 0));
        tick();
        assertEquals("route", lift.state());
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK
                && new HotbarSlot(f.s.mace.firework).equals(i.get(Channel.HOTBAR))));
    }

    @Test void preflightedAirEntryCanEquipAndOpenWingsButOrdinaryFallCannot() {
        f.s.self.onGround = false;
        tick(); assertFalse(lift.active(), "an unplanned fall belongs to rescue");
        f.s.lift.airEntry = true;
        tick(); assertTrue(lift.launching(), "a planned airborne entry may open its wings");
        f.s.self.gliding = true;
        tick(); assertEquals("route", lift.state()); assertTrue(uses());
    }

    /** 选路 M0 选了风弹起跳纯滑翔（s.lift.windGlide；11-21 起取代 travel.windLaunch 抽签，o11_decision_registry #42） */
    void groundWindCandidate(){
        f.s.lift.windGlide=true;f.h.override("tier.windThrow",3);
        f.s.mace.groundY=f.s.self.pos.y();f.s.mace.chestHotbar=2;
    }
    @Test void windTakeoffsNeedAUsableChargeInTheHotbar() {
        groundWindCandidate();
        assertTrue(FollowLift.windReady(f.s));
        f.s.mace.wind = -1;
        assertFalse(FollowLift.windReady(f.s));
        assertNull(FollowLift.pick(f.s, f.s.lift.goal));
        tick();
        assertFalse(lift.active());
        assertFalse(uses());
        f.s.lift.windGlide = false;
        f.s.lift.windJump = f.s.lift.goal;
        assertNull(FollowLift.pick(f.s, f.s.lift.goal));
    }

    @Test void aChargeLostDuringEquipDoesNotTurnIntoAnOrdinaryGroundJump() {
        groundWindCandidate();
        f.s.mace.wearingElytra = false;
        f.s.mace.elytraHotbar = 8;
        tick();
        assertEquals("equip", lift.state());
        f.s.mace.wearingElytra = true;
        f.s.mace.wind = -1;
        tick();
        assertEquals("swapback", lift.state());
        assertFalse(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
    }

    @Test void preflightAirEntryOverridesStaleGroundFlagAndNeverSelectsGroundWind(){
        groundWindCandidate();f.s.lift.airEntry=true;f.s.mace.wearingElytra=false;f.s.mace.elytraHotbar=8;
        f.s.self.pos=new Vec3(0,48,0);f.s.self.eye=new Vec3(0,49.62,0);f.s.mace.groundY=0;
        tick();assertEquals("equip",lift.state());
        f.s.mace.wearingElytra=true;f.s.self.onGround=false;tick();assertEquals("jump",lift.state());
        f.s.self.gliding=true;tick();assertEquals("route",lift.state());assertEquals(0,lift.failures());
    }
    @Test void aStaleGroundFlagFarAboveActualSupportCannotSelectWindEvenWithoutEntryMetadata(){
        groundWindCandidate();f.s.self.pos=new Vec3(0,48,0);f.s.mace.groundY=0;
        tick();assertEquals("jump",lift.state());
    }
    @Test void equipRechecksGroundBeforeExecutingItsEarlierWindChoice(){
        groundWindCandidate();f.s.mace.wearingElytra=false;f.s.mace.elytraHotbar=8;
        tick();assertEquals("equip",lift.state());
        f.s.mace.wearingElytra=true;f.s.self.onGround=false;tick();assertEquals("jump",lift.state());
    }
    @Test void windPreparationLostGroundOpensTheWingInsteadOfAbandoningRouteOrKeepingDownwardLook(){
        groundWindCandidate();tick();assertEquals("wind",lift.state());
        f.s.self.onGround=false;tick();assertEquals("jump",lift.state());
        var aims=f.out.stream().filter(i->i.has(Channel.LOOK)).toList();assertEquals(1,aims.size(),"failed wind's downward LOOK must not precede and steal the fallback LOOK");
        var aim=(Aim)aims.getFirst().get(Channel.LOOK);var direction=aim.at().sub(f.s.self.eye);
        assertTrue(Ballistics.pitchTo(direction.x(),direction.y(),direction.z())<0);
        f.s.self.gliding=true;tick();assertEquals("route",lift.state());assertEquals(0,lift.failures());
    }
    @Test void failedNonTimeoutCleanupStillOwnsLandingLookWhileGliding(){
        groundWindCandidate();tick();assertEquals("wind",lift.state());
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.elytraUsable=false;
        f.s.self.pos=new Vec3(80,12,0);f.s.self.eye=new Vec3(80,13.62,0);
        tick();assertEquals("swapback",lift.state());tick();
        var aim=(Aim)f.out.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        assertTrue(aim.at().x()<f.s.self.eye.x(),"failed cleanup must actively turn back toward the goal after flying past it");
        assertFalse(uses(),"cleanup is unpowered landing guidance");
    }
    @Test void acceptedCombatDiveReleasesRouteWithoutArrivalOrFailure() {
        f.h.override("firework.mace", 0);
        var hook = new MaceDive(f.h, Rng.seeded(1));
        lift.dive(hook::dive); f.h.override("glideSmash.use", 1);
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, 6, 0); f.s.self.eye = new Vec3(0, 7.62, 0);
        f.s.mace.chestHotbar = 2; f.s.mace.targetGroundY = 0;
        tick();
        var enemy = new Snapshot.EnemyView(); enemy.id = 10; enemy.visible = true;
        enemy.pos = new Vec3(14, 0, 0); enemy.eye = new Vec3(14, 1.62, 0); f.s.targets.add(enemy);
        tick();
        assertFalse(lift.active()); assertEquals(0, lift.failures()); assertTrue(f.out.isEmpty());
        assertTrue(hook.takeYield(), "the existing combat controller must receive its normal handoff");
    }

    @Test void routeDoesNotAbandonFlightForAnUnusableCombatDive() {
        var hook = new MaceDive(f.h, Rng.seeded(1));
        lift.dive(hook::dive); f.h.override("glideSmash.use", 1);
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, 6, 0); f.s.self.eye = new Vec3(0, 7.62, 0); tick();
        var enemy = new Snapshot.EnemyView(); enemy.id = 10; enemy.visible = true;
        enemy.pos = new Vec3(14, 0, 0); enemy.eye = new Vec3(14, 1.62, 0); f.s.targets.add(enemy);
        f.s.mace.chestHotbar = 2; f.s.mace.targetGroundY = Double.NaN;
        tick(); assertTrue(lift.active(), "no known landing surface must not trigger a dive");
        f.s.mace.targetGroundY = 0; f.h.override("tier.glide", 1);
        tick(); assertTrue(lift.active(), "a unit must retain its actual flight proficiency");
        f.h.override("tier.glide", 3); enemy.visible = false;
        tick(); assertTrue(lift.active(), "an unseen target must not receive a dive");
        enemy.visible = true; f.s.mace.chestHotbar = -1;
        tick(); assertTrue(lift.active(), "missing combat armor must not give away flight control");
        assertFalse(hook.takeYield());
    }

    @Test void firstGroundContactImmediatelyEquipsAndCrouchesUntilConfirmed() {
        tick(); f.s.self.onGround = false; f.s.self.gliding = true; tick();
        // This landing case follows a confirmed launch; unresolved use has its own serial regression.
        f.s.self.fireworkBoostLeft = 20; tick(); f.s.self.fireworkBoostLeft = 0;
        f.s.self.pos = f.s.lift.goal; f.s.self.onGround = true; f.s.self.gliding = false;
        f.s.self.vel = new Vec3(.67, 0, 0); f.s.mace.chestHotbar = 2;
        tick();
        assertEquals("swapback", lift.state()); assertTrue(uses(), "do not wait three ticks after touching a narrow platform");
        assertTrue(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        f.s.mace.wearingElytra = false;
        tick(); assertTrue(lift.active(), "one contact frame is not a settled landing");
        tick(); assertFalse(lift.active()); assertEquals(0, lift.failures());
    }

    @Test void landingAlreadyInArmorStillWaitsForStableGroundContact() {
        tick(); f.s.self.onGround = false; f.s.self.gliding = true; tick();
        f.s.self.fireworkBoostLeft = 20; tick(); f.s.self.fireworkBoostLeft = 0;
        f.s.self.pos = f.s.lift.goal; f.s.self.onGround = true; f.s.self.gliding = false;
        f.s.mace.wearingElytra = false; f.s.mace.chestHotbar = -1;
        tick(); assertTrue(lift.active(), "arriving in armor must not bypass the ground-contact confirmation");
        assertTrue(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        tick(); assertTrue(lift.active());
        tick(); assertFalse(lift.active()); assertEquals(0, lift.failures());
    }

    @Test void slippingOffAfterContactDoesNotCountAsSuccessfulArrival() {
        tick(); f.s.self.onGround = false; f.s.self.gliding = true; tick();
        f.s.self.pos = f.s.lift.goal; f.s.self.onGround = true; f.s.self.gliding = false; f.s.mace.chestHotbar = 2;
        tick();
        f.s.mace.wearingElytra = false; f.s.self.onGround = false;
        f.s.self.pos = f.s.self.pos.add(new Vec3(0, -1, 0));
        tick(); assertTrue(lift.active()); assertEquals(0, lift.failures(), "a slipped landing still needs an airborne owner");
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        f.s.self.onGround = true; tick(); tick(); tick();
        assertFalse(lift.active()); assertEquals(1, lift.failures(), "actual landing below the goal must not retain the old success flag");
    }

    void timeoutFlight(boolean blocked) {
        f.s.tick += FollowLift.COOLDOWN + 1;
        f.s.self.pos = Vec3.ZERO; f.s.self.eye = new Vec3(0, 1.62, 0);
        f.s.self.onGround = true; f.s.self.gliding = false;
        f.s.mace.wearingElytra = true; f.s.mace.chestHotbar = 2;
        f.s.lift.routeClear = true; tick();
        f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, 10, 0); f.s.self.eye = new Vec3(0, 11.62, 0); tick();
        if (blocked) {
            f.s.lift.routeClear = false; f.s.lift.safety = f.s.lift.goal; tick();
        }
        f.s.tick += FollowLift.LIMIT; tick();
        assertEquals("swapback", lift.state(), "the time limit must still stop powered travel");
    }

    void settleAt(Vec3 position) {
        f.s.self.pos = position; f.s.self.onGround = true; f.s.self.gliding = false;
        tick(); f.s.mace.wearingElytra = false; f.s.mace.elytraHotbar = 4;
        tick(); assertTrue(lift.active(), "a late landing must still confirm stable ground contact");
        tick(); assertFalse(lift.active());
    }

    @Test void threeConfirmedLateArrivalsDoNotDisableFutureFlights() {
        for (int i = 0; i < 3; i++) {
            timeoutFlight(false); settleAt(f.s.lift.goal);
        }
        assertTrue(lift.canTry(f.s), "reaching the goal after timed-out flight must not exhaust navigation retries");
        assertEquals(0, lift.failures());
    }

    @Test void oneMissYieldsUntilTheCommandFlightDelayExpires() {
        timeoutFlight(false); settleAt(Vec3.ZERO);
        assertEquals(1,lift.failures());
        f.s.lift.retryAllowed=false;
        for(int i=0;i<100;i++){
            tick(); assertFalse(lift.active()); assertFalse(lift.canTry(f.s));
        }
        f.s.lift.returnRetries++;
        assertFalse(lift.canTry(f.s),"a ground-navigation retry must not bypass the flight cooldown");
        f.s.lift.retryAllowed=true;
        assertTrue(lift.canTry(f.s)); tick(); assertTrue(lift.active());
    }

    @Test void cooldownDoesNotResetOrReleaseAnAirborneOwner() {
        timeoutFlight(false); assertTrue(lift.active());
        f.s.lift.retryAllowed=false; f.s.lift.taskKey=new Object(); f.s.lift.returnRetries++;
        int before=lift.failures();
        assertTrue(lift.canTry(f.s)); tick();
        assertEquals(before,lift.failures());
        assertEquals("swapback",lift.state()); assertTrue(lift.active());
    }

    @Test void repeatedSpacedMissesDoNotPermanentlyDisableFlight() {
        for(int i=0;i<4;i++){
            timeoutFlight(false); settleAt(Vec3.ZERO);
            f.s.lift.retryAllowed=false; assertFalse(lift.canTry(f.s));
            f.s.tick+=500; f.s.lift.retryAllowed=true;
            assertTrue(lift.canTry(f.s),"each completed cooldown permits another supplied attempt");
        }
        assertEquals(4,lift.failures());
        f.s.mace.fireworks=0;f.s.mace.wind=-1;
        assertFalse(lift.canTry(f.s),"cooldown expiry must never manufacture propulsion");
    }

    @Test void timedOutFlightLandingElsewhereStillFails() {
        timeoutFlight(false); settleAt(new Vec3(0, 0, 0));
        assertEquals(1, lift.failures(), "a safe landing away from the goal is not arrival");
    }

    @Test void previousLateArrivalDoesNotHideANewEquipmentFailure() {
        timeoutFlight(false); settleAt(f.s.lift.goal);
        f.s.tick += FollowLift.COOLDOWN + 1;
        f.s.self.pos = Vec3.ZERO; f.s.mace.elytraHotbar = 0;
        tick(); assertEquals("equip", lift.state());
        f.s.tick += 21; f.s.self.pos = f.s.lift.goal; tick();
        tick(); tick();
        assertFalse(lift.active()); assertEquals(1, lift.failures());
    }

    @Test void timedOutBlockedRouteStillFailsAtItsFallbackLanding() {
        timeoutFlight(true); settleAt(f.s.lift.goal);
        assertEquals(1, lift.failures(), "a blocked corridor must still request replanning");
    }

    @Test void timedOutFlightStopsAttemptsButRetainsLandingControlWhileStillAirborne() {
        timeoutFlight(false); f.s.tick += 201; tick();
        assertTrue(lift.active()); assertEquals(0, lift.failures()); assertFalse(uses());
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
        settleAt(Vec3.ZERO); assertEquals(1, lift.failures());
    }

    @Test void timedOutGlideStillSteersToLandingWithoutMoreRockets() {
        timeoutFlight(false);
        assertFalse(uses(), "timeout must not extend powered travel");
        Aim aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        Vec3 direction = aim.at().sub(f.s.self.eye), goal = f.s.lift.goal.sub(f.s.self.pos);
        assertEquals(Ballistics.yawTo(goal.x(), goal.z()), Ballistics.yawTo(direction.x(), direction.z()), .01);
        assertEquals("swapback", lift.state(), "landing guidance must not restart the route");
    }

    @Test void timedOutGlidePreparesNativeLedgeProtectionBeforeContact() {
        timeoutFlight(false);
        f.s.self.pos = f.s.lift.goal.add(new Vec3(0, .13, 0));
        f.s.self.vel = new Vec3(-.34, -1.13, -.37); tick();
        assertTrue(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        assertFalse(uses()); assertEquals("swapback", lift.state());
    }

    @Test void descendingApproachArmsSneakBeforeTheContactFrame() {
        f.s.lift.route=List.of();f.s.lift.goal=new Vec3(3,25,0);
        tick();f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(2,30,0);
        f.s.self.vel=new Vec3(.1,-.2,0);tick();
        f.s.self.pos=new Vec3(2,25.13,0);f.s.self.vel=new Vec3(-.34,-1.13,-.37);
        tick();
        assertTrue(f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))),"arm native ledge clipping before movement first touches the platform");
        assertTrue(f.s.self.gliding,"preparing a landing must not force the glide flag");
    }
    @Test void highDescentDoesNotCrouchDuringCruiseOrClimb() {
        f.s.lift.route=List.of();f.s.lift.goal=new Vec3(3,25,0);
        tick();f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(2,35,0);
        f.s.self.vel=new Vec3(.1,-.2,0);tick();
        assertFalse(f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))));
        f.s.self.pos=new Vec3(2,25.8,0);f.s.self.vel=new Vec3(.1,.4,0);tick();
        assertFalse(f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.SNEAK))));
    }

    @Test void blockedCorridorBrakesWithoutMoreRockets() {
        tick(); f.s.self.onGround = false; f.s.self.gliding = true; f.s.self.vel = new Vec3(1, 0, 0);
        tick(); f.s.lift.routeClear = false; f.s.lift.safety = new Vec3(6, 0, 0);
        tick(); assertEquals("descend", lift.state()); assertFalse(uses());
        assertTrue(lift.active(), "a blocked corridor retains its flight owner until actual landing");
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR) && i.plan() != null && i.plan().flight()));
    }

    @Test void missingResourcesOrUntrainedGlideDoNotStart() {
        f.s.mace.firework = -1; tick(); assertFalse(lift.active()); assertTrue(f.out.isEmpty());
        f.s.mace.firework = 7; f.h.override("tier.glide", 0);
        tick(); assertFalse(lift.active()); assertTrue(f.out.isEmpty());
    }

    @Test void highPlatformWithoutRouteRetainsVerticalClearance() {
        f.s.lift.route = List.of(); f.s.lift.goal = new Vec3(3, 25, 0);
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        tick(); assertEquals("climb", lift.state());
        tick();
        Aim aim = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        Vec3 direction = aim.at().sub(f.s.self.eye);
        assertTrue(Ballistics.pitchTo(direction.x(), direction.y(), direction.z()) < -80, "retain the dedicated under-platform strategy");
    }

    @Test void platformApproachBrakesMomentumBeforeDivingPastTheLanding() {
        f.s.lift.route = List.of(); f.s.lift.goal = new Vec3(5, 0, 0);
        tick(); f.s.self.onGround = false; f.s.self.gliding = true;
        f.s.self.pos = new Vec3(0, 24, 0); f.s.self.eye = new Vec3(0, 25.62, 0);
        f.s.self.vel = new Vec3(.49, -.68, 0);
        tick(); tick();
        assertEquals("brake", lift.state(), "do not carry cruise momentum through the platform");
        f.s.self.vel = new Vec3(.1, -.1, 0); tick();
        assertEquals("descend", lift.state());
        f.s.self.vel = new Vec3(.4, -.3, 0); tick();
        assertEquals("descend", lift.state(), "only one landing flare per approach");
    }
}
