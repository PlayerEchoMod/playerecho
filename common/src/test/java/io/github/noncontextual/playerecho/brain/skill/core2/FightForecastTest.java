package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class FightForecastTest {
    private static final Snapshot.Use BLOCK = new Snapshot.Use(5, null, true, 0);
    private static final Snapshot.Use SHOT = new Snapshot.Use(-1, ArrowProfile.PLAIN, false, 0);

    @Test void passiveHandsPackAndDisabledShieldBypassPlanning() {
        var uses = new Snapshot.Use[37];
        uses[0] = new Snapshot.Use(-1, null, false, 0);
        uses[9] = new Snapshot.Use(5, null, true, 0);
        uses[36] = new Snapshot.Use(5, null, true, 1);
        assertFalse(Snapshot.Use.available(uses, 9));
        uses[36] = uses[9];
        assertTrue(Snapshot.Use.available(uses, 9));
        uses[36] = null;
        uses[8] = new Snapshot.Use(-1, io.github.noncontextual.playerecho.brain.core.ArrowProfile.PLAIN, true, 0);
        assertTrue(Snapshot.Use.available(uses, 9));
    }

    private static Snapshot fight() {
        var s = new Snapshot();
        var t = new Snapshot.EnemyView();
        s.targets.add(t);
        t.visible = t.frameSeen = true;
        t.id = 9;
        t.viewDelay = 2;
        t.mainHandClass = "sword";
        t.reachDist = t.dist = 18;
        t.pos = new Vec3(18, 0, 0);
        t.eye = new Vec3(18, 1.62, 0);
        t.swingAgo = 100;
        s.self.hp = 20;
        s.self.attackProgress = 1;
        s.self.attackPerTick = 12.5f;
        s.inv.weapons = new WeaponProfile[9];
        s.inv.weapons[0] = new WeaponProfile(0, 0, 0, 3, 0, 7, 12.5, 0, 0, false, false, null);
        s.inv.uses = new Snapshot.Use[37];
        s.inv.uses[1] = SHOT;
        s.inv.arrows = 1;
        s.host.shots = (q, enemy, wait, w, rocket) -> new Snapshot.Flight(-90, 0, 6, 1, enemy.pos);
        return s;
    }

    @Test void yardstickStartsAtTheItemRateAndCountsOnlyReflexTime() {
        var s = fight();
        var p = new Planner.Pace();
        s.fight.set("test", Snapshot.FightView.Phase.ENGAGE);
        s.target().inReach = true;
        assertEquals(1, p.share());
        for (int i = 0; i < 25; i++) {
            s.tick++;
            p.observe(s);
            p.count(s);
        }
        assertEquals(1.0 / 3, p.share(), 1e-9);
        s.tick++;
        p.observe(s);
        assertEquals(1.0 / 3, p.share(), 1e-9);
        s.target().id++;
        s.tick++;
        p.observe(s);
        assertEquals(1, p.share());
    }

    @Test void visibleFlashMustMatchTheContactAndCannotCountTwice() {
        var s = fight();
        var p = new Planner.Pace();
        s.target().inReach = true;
        s.fight.set("test", Snapshot.FightView.Phase.ENGAGE);
        for (int i = 0; i < 25; i++) {
            s.tick++;
            s.report.hitEntity = i == 3 || i == 12;
            s.report.hitId = s.target().id;
            s.target().hurtTime = i >= 14 ? Math.max(0, 24 - i) : 0;
            p.observe(s);
            p.count(s);
        }
        assertEquals(2.0 / 3, p.share(), 1e-9);
    }

    @Test void reachAndReturnToMeleeCanOutweighADraw() {
        var s = fight();
        var p = new Planner();
        assertEquals(Planner.Action.SELECT, p.choose(s).action());
        s.target().reachDist = 2;
        assertNull(p.choose(s));
        assertTrue(Planner.melee(s, 1, 21) < Planner.melee(s, 0, 0));
    }

    @Test void openAndContestedTimeUseOneClockForBothChoices() {
        var s = fight();
        s.target().reachDist = 2;
        s.target().share = .5;
        var clock = new Planner.Clock(s);
        var stay = clock.exchange(s, 0, 0);
        var shoot = clock.exchange(s, 1, 21);
        assertTrue(clock.taken(stay) > 0);
        assertEquals(34, shoot.ready());
        assertEquals(34 * .5 * s.target().blowAgainst(s.self) / s.target().blowTicks(),
                clock.taken(shoot) - clock.taken(stay), 1e-6);
        s.self.immunity = 10;
        assertTrue(new Planner.Clock(s).taken(shoot) < clock.taken(shoot));
        s.target().swingAgo = 0;
        s.target().mainHandClass = "axe";
        assertEquals(18, new Planner.Clock(s).impact(0));
    }

    @Test void contactDependsOnUseAndDoesNotCancelAnArrowAlreadyFlying() {
        var s = fight();
        s.target().reachDist = 5;
        s.target().share = .5;
        var clock = new Planner.Clock(s);
        assertTrue(clock.impact(20) < clock.impact(0));
        assertTrue(clock.taken(clock.exchange(s, 1, 20)) > clock.taken(clock.exchange(s, 0, 0)));
        assertEquals(1, clock.finish(s, 1, 1, 1));
        assertEquals(.5, clock.finish(s, 21, 1, 1));
        assertEquals(1, clock.finish(s, 21, 1, 0));
        s.target().reachDist = 2;
        assertEquals(.25, new Planner.Clock(s).finish(s, 21, 1, 1));
    }

    @Test void onlyLethalHitsStopAThrowAndLaterThrowsUseCumulativeRisk() {
        var s = fight();
        s.target().reachDist = 2;
        s.target().share = .5;
        var clock = new Planner.Clock(s);
        double blow = s.target().blowAgainst(s.self);
        assertEquals(1, clock.survive(s, 11));
        s.self.hp = (float) (blow / 2);
        assertEquals(.5, clock.survive(s, 11));
        assertEquals(.25, clock.survive(s, 21));
        s.self.absorption = (float) blow;
        assertEquals(.75, clock.survive(s, 21));
    }

    @Test void tiesAndUnreachableShotsLeaveAllControlsFree() {
        var s = fight();
        var p = new Planner();
        s.host.shots = (q, t, wait, w, rocket) -> null;
        assertFalse(p.decide(s, "test"));
        s.host.shots = (q, t, wait, w, rocket) -> new Snapshot.Flight(-90, 0, 6, 0, t.pos);
        assertFalse(p.decide(s, "test"));
        s.inv.uses[1] = BLOCK;
        assertFalse(p.decide(s, "test"));
    }

    @Test void mainUsePrecedesOffhandAndPassiveStackExposesIt() {
        var s = fight();
        s.inv.uses[36] = BLOCK;
        assertEquals(1, Planner.resolve(s, 1));
        assertEquals(36, Planner.resolve(s, 0));
        s.inv.uses[0] = new Snapshot.Use(-1, null, true, 0);
        assertEquals(0, Planner.resolve(s, 0));
    }

    private static final ArrowProfile CAST = ArrowProfile.trident(8, 3);

    @Test void tridentUsesItsOwnLaunchSpeedAndUnscaledImpact() {
        var s = fight();
        var flight = new Snapshot.Flight(-90, 0, 5, 1, s.target().pos);
        assertEquals(2.5, CAST.speed());
        assertEquals(8, CAST.hit(s.target(), flight, Vec3.ZERO));
        assertEquals(10.5, ArrowProfile.trident(10.5, 0).hit(s.target(), flight, Vec3.ZERO));
    }

    @Test void airborneOffhandUsesTenTicksAndTheIncomingLook() {
        var s = fight();
        s.inv.uses[1] = null;
        s.inv.uses[36] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        s.self.onGround = false;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.target().dist = s.target().reachDist = 30;
        s.target().pos = new Vec3(30, 0, 0);
        s.host.shots = (q, e, wait, w, rocket) -> new Snapshot.Flight(-90, -7, 13, 1, new Vec3(30, .9, 0));
        var p = new Planner();
        assertEquals(36, p.choose(s).item());
        assertEquals(11, p.choose(s).event());
        s.self.usingItem = s.self.usingOff = true;
        s.self.useTicks = 9;
        assertEquals(Planner.Action.HOLD, p.choose(s).action());
        s.self.useTicks = 10;
        assertEquals(Planner.Action.HOLD, p.choose(s).action());
        s.self.yaw = -90;
        s.self.pitch = -5;
        assertEquals(Planner.Action.RELEASE, p.choose(s).action());
    }

    @Test void cancellingChargesTheActualNextSlotAndDoesNotRefundThisTick() {
        var s = fight();
        s.self.useTicks = 6;
        s.target().reachDist = 2;
        var use = Snapshot.Use.trident(false, 0, false, 0, CAST);
        var clock = new Planner.Clock(s);
        s.inv.hotbarItems[0] = s.inv.hotbarItems[1] = "minecraft:trident";
        s.inv.mainCounts[0] = s.inv.mainCounts[1] = 1;
        assertEquals(1, clock.baseline(s, 0, use, null).ready());
        s.inv.mainCounts[3] = 1;
        s.inv.hotbarItems[3] = "minecraft:diamond_sword";
        s.inv.weapons[3] = s.inv.weapons[0];
        assertEquals(13, clock.baseline(s, 0, use, null).ready());
        s.self.usingOff = true;
        assertEquals(1, clock.baseline(s, 0, use, null).ready());
        assertEquals(0, clock.baseline(s, 0, null, null).ready());
    }

    @Test void onlyTheThrownStackLeavesAndItsReplacementHasToCharge() {
        var s = fight();
        s.target().reachDist = 2;
        s.inv.mainCounts[0] = 1;
        var clock = new Planner.Clock(s);
        var main = clock.exchange(s, 0, 11, 0);
        var off = clock.exchange(s, 0, 11, 36);
        assertEquals(16, main.ready());
        assertEquals(11, off.ready());
        assertTrue(main.dealt() < off.dealt());
        s.inv.weapons[2] = s.inv.weapons[0];
        s.inv.mainCounts[2] = 1;
        var spare = clock.exchange(s, 0, 11, 0);
        assertEquals(24, spare.ready());
        assertTrue(spare.dealt() > main.dealt());
        assertTrue(spare.dealt() < off.dealt());
    }

    @Test void independentReturnsUseTheEyeAndTheFirstFreeInventorySlot() {
        var s = fight();
        s.inv.mainCounts[0] = s.inv.mainCounts[1] = 1;
        s.inv.uses[36] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        s.inv.otherWeapon = s.inv.weapons[0];
        s.self.eye = new Vec3(0, 1.62, 0);
        var aim = new Snapshot.Flight(-90, 0, 2, 1, new Vec3(5, 1, 0));
        var hit = new Tridents.Cast(s, 36, aim, true, false);
        var miss = new Tridents.Cast(s, 36, aim, false, false);
        assertEquals(2, Tridents.firstFree(s, 36));
        assertEquals(0, Tridents.firstFree(s, 0));
        assertTrue(hit.arrival(s) < miss.arrival(s));
        assertEquals(Tridents.Phase.FLIGHT, hit.phase);
        for (int i = 0; i < 2; i++) hit.step(s.self.eye);
        assertEquals(Tridents.Phase.RETURNING, hit.phase);
        var before = hit.pos;
        var v = hit.velocity;
        hit.step(s.self.eye);
        assertEquals(.05 * CAST.loyalty(),
                hit.velocity.scale(1 / Ballistics.ARROW_DRAG).sub(v.scale(.95)).length(), 1e-8);
        assertTrue(hit.pos.x() < before.x());
        while (miss.age < Planner.WINDOW && miss.phase == Tridents.Phase.FLIGHT) miss.step(s.self.eye);
        assertEquals(Tridents.Phase.STUCK, miss.phase);
        for (int i = 0; i < 5; i++) miss.step(s.self.eye);
        assertEquals(Tridents.Phase.STUCK, miss.phase);
        miss.step(s.self.eye);
        assertEquals(Tridents.Phase.RETURNING, miss.phase);
        java.util.Arrays.fill(s.inv.mainCounts, 1);
        assertEquals(-1, Tridents.firstFree(s, 36));
    }

    @Test void inventoryGainRetiresOnlyOneOfTwoRealReleases() {
        var s = fight();
        s.inv.uses[0] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = -90;
        var aim = new Snapshot.Flight(-90, 0, 8, 1, new Vec3(18, .9, 0));
        var book = new Tridents();
        s.inv.tridents = 3;
        for (int i = 0; i < 2; i++) {
            s.inv.uses[i] = s.inv.uses[0];
            book.draw(s, i, aim);
            s.tick++;
            s.inv.tridentUses++;
            s.inv.tridents &= ~(1L << i);
            book.observe(s, "test");
        }
        assertNotNull(book.next(s));
        s.inv.tridents = 1;
        book.observe(s, "test");
        assertNotNull(book.next(s));
        s.inv.tridents = 3;
        book.observe(s, "test");
        assertNull(book.next(s));
    }

    @Test void plainDropMustSettleOnTheActualChaseAndEventuallyExpires() {
        var s = fight();
        s.self.eye = new Vec3(0, 1.62, 0);
        s.inv.uses[0] = Snapshot.Use.trident(false, 0, false, 0, ArrowProfile.trident(8, 0));
        var f = new Snapshot.Flight(-90, 0, 2, 1, new Vec3(5, .9, 0));
        var hit = new Tridents.Cast(s, 0, f, true, false);
        var miss = new Tridents.Cast(s, 0, f, false, false);
        assertTrue(hit.pickup(s, .28) < Planner.WINDOW);
        assertEquals(Planner.WINDOW, miss.pickup(s, .28));
        assertEquals(Planner.WINDOW, hit.arrival(s));
        for (int i = 0; i < Tridents.DESPAWN + Planner.WINDOW; i++) hit.step(s.self.eye);
        assertEquals(Tridents.Phase.GONE, hit.phase);
    }

    @Test void losingTheOnlyWeaponBeyondTheWindowCanOutweighTheProjectile() {
        var s = fight();
        s.inv.uses[0] = Snapshot.Use.trident(false, 0, false, 0, ArrowProfile.trident(8, 0));
        s.inv.uses[1] = null;
        s.inv.mainCounts[0] = 1;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.target().dist = s.target().reachDist = 30;
        s.target().pos = new Vec3(30, 0, 0);
        s.host.shots = (q, e, wait, w, rocket) -> new Snapshot.Flight(-90, -7, 13, 1, new Vec3(30, .9, 0));
        assertNull(new Planner().choose(s));
        s.inv.weapons[1] = s.inv.weapons[0];
        s.inv.mainCounts[1] = 1;
        assertNotNull(new Planner().choose(s));
    }

    @Test void aSpareCanBeUsedBeforeItCanSwingButCannotBeSpentTwice() {
        var s = fight();
        s.target().reachDist = 2;
        s.inv.uses[0] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        s.inv.uses[1] = null;
        s.inv.weapons[0] = new WeaponProfile(0, 0, 0, 3, 0, 9, 20 / 1.1, 0, 0, false, false, null);
        s.inv.mainCounts[0] = 1;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.host.shots = (q, e, wait, w, rocket) -> new Snapshot.Flight(-90, 0, 1, 1, new Vec3(2, .9, 0));
        var planner = new Planner();
        assertNull(planner.choose(s));
        for (int i = 1; i < 3; i++) {
            s.inv.uses[i] = s.inv.uses[0];
            s.inv.weapons[i] = s.inv.weapons[0];
            s.inv.mainCounts[i] = 1;
        }
        assertNull(planner.choose(s)); // ready swings at 0 and 18 beat two surviving throws
        s.self.attackPerTick = (float) s.inv.weapons[0].cooldown();
        s.self.attackProgress = 0;
        assertEquals(Planner.Action.PRESS, planner.choose(s).action());
        s.inv.uses[1] = s.inv.uses[2] = null;
        assertNull(planner.choose(s));
    }

    @Test void onlyIdenticalUncommittedLooksShareWorkWithinOneDecision() {
        var s = fight();
        var calls = new ArrayList<Double>();
        s.host.shots = (q, e, wait, w, rocket) -> {
            calls.add(wait);
            return new Snapshot.Flight(-90, 0, 2, 1, e.eye);
        };
        var clock = new Planner.Clock(s);
        assertSame(clock.flight(s, 11, CAST), clock.flight(s, 23, CAST));
        clock.flight(s, 1, CAST);
        clock.flight(s, 11, ArrowProfile.trident(8, 0));
        new Planner.Clock(s).flight(s, 11, CAST);
        assertEquals(java.util.List.of(2.0, 1.0, 2.0, 2.0), calls);
    }

    @Test void drawTimeConsumesTheClockButOnlyTheFinalLookCommitsTheAim() {
        var s = fight();
        var waits = new ArrayList<Double>();
        s.host.shots = (q, e, wait, w, rocket) -> {
            waits.add(wait);
            return new Snapshot.Flight(-90, 0, 6, 1, e.eye);
        };
        Planner.forecast(s, 1, CAST);
        Planner.forecast(s, 11, CAST);
        Planner.forecast(s, 35, CAST);
        Planner.forecast(s, 21, ArrowProfile.PLAIN);
        assertEquals(java.util.List.of(1.0, 2.0, 2.0, 21.0), waits);
        s.inv.uses[1] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        s.host.shots = (q, e, wait, w, rocket) -> new Snapshot.Flight(-90, 0, 30, 1, e.eye);
        assertNull(new Planner().choose(s)); // 12 ticks to throw plus 30 in flight
    }

    @Test void aFreshSidewaysTrackCanStopBeforeImpactWithOrWithoutLoyalty() {
        var s = fight();
        var lead = new io.github.noncontextual.playerecho.brain.skill.ranged.ShotLead();
        s.host.shots = lead;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.target().estVel = new Vec3(0, 0, .2);
        double p = Planner.forecast(s, 1, CAST).chance();
        assertTrue(p > 0 && p < 1);
        assertEquals(p, Planner.forecast(s, 1, ArrowProfile.trident(8, 0)).chance());
        s.target().estVel = Vec3.ZERO;
        s.tick++;
        assertEquals(1, Planner.forecast(s, 1, CAST).chance());
    }

    @Test void overlappingFramesOfOneRunCannotProveHeWillKeepRunning() {
        var s = fight();
        var lead = new io.github.noncontextual.playerecho.brain.skill.ranged.ShotLead();
        var f = new Snapshot.Flight(-90, 0, 8, 1, s.target().pos);
        s.target().estVel = new Vec3(0, 0, .2);
        for (int i = 0; i < 26; i++) lead.see(9, i, new Vec3(18, 0, (i - 25) * .2), true);
        assertTrue(lead.trackingChance(s.target(), f, Vec3.ZERO, CAST.speed(), 1, false) < 1);
        lead.see(9, 26, s.target().pos, true);
        s.target().estVel = Vec3.ZERO;
        assertEquals(1, lead.trackingChance(s.target(), f, Vec3.ZERO, CAST.speed(), 1, false));
    }

    @Test void futureAimSamplesOtherMovementPhasesAndForgetsLostTracks() {
        var s = fight();
        var lead = new io.github.noncontextual.playerecho.brain.skill.ranged.ShotLead();
        var f = new Snapshot.Flight(-90, 0, 1, .1, s.target().pos);
        for (int i = 0; i < 12; i++) lead.see(9, i, new Vec3(4, 0, 0), true);
        assertEquals(1, lead.trackingChance(s.target(), f, Vec3.ZERO, CAST.speed(), 2, true));
        lead.see(9, 12, new Vec3(4, 0, .6), true);
        assertTrue(lead.trackingChance(s.target(), f, Vec3.ZERO, CAST.speed(), 2, true) < 1);
        lead.see(9, 14, new Vec3(4, 0, .6), true);
        assertEquals(f.chance(), lead.trackingChance(s.target(), f, Vec3.ZERO, CAST.speed(), 2, true));
    }

    @Test void nextDurabilityPointCannotBeThrown() {
        var s = fight();
        s.inv.uses[0] = Snapshot.Use.trident(true, 0, true, 0, CAST);
        assertNull(s.inv.uses[0].arrow());
        s.inv.uses[36] = BLOCK;
        assertEquals(36, Planner.resolve(s, 0));
    }

    @Test void drySpinFallsThroughToOffhandThrow() {
        var s = fight();
        s.inv.uses[0] = Snapshot.Use.trident(false, 1.5, false, 0, null);
        s.inv.uses[36] = Snapshot.Use.trident(false, 0, false, 0, CAST);
        assertEquals(36, Planner.resolve(s, 0));
        assertEquals(3, s.inv.uses[36].arrow().loyalty());
    }

    @Test void waterOrRainMakesSpinConsumeTheClickWithoutThrowing() {
        var s = fight();
        s.inv.uses[0] = Snapshot.Use.trident(false, 1.5, true, 0, null);
        s.inv.uses[36] = SHOT;
        assertEquals(0, Planner.resolve(s, 0));
        assertNull(s.inv.uses[0].arrow());
    }

    @Test void spinIsAvailableWetAndUsesTheIncomingLookOnRelease() {
        var s = fight();
        s.self.onGround = s.self.rain = true;
        s.inv.uses[1] = null;
        s.inv.uses[0] = Snapshot.Use.trident(false, 3, false, 0, null);
        assertFalse(Snapshot.Use.available(s.inv.uses, 9));
        s.inv.uses[0] = Snapshot.Use.trident(false, 3, true, 0, null);
        assertTrue(Snapshot.Use.available(s.inv.uses, 9));
        var clock = new Planner.Clock(s);
        var plan = Riptide.best(s, clock, 0, 0, 0, clock.exchange(s, 0, 0), 1);
        assertEquals(Ballistics.direction(s.self.yaw, s.self.pitch), plan.look());
        s.self.spinning = true;
        assertFalse(new Planner().decide(s, "wet"));
    }

    @Test void sameWetUseCanBuyASmashOnlyWithAMace() {
        var s = fight();
        var t = s.target();
        s.self.rain = s.self.onGround = t.onGround = true;
        s.self.canSprint = true;
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        s.inv.uses[0] = Snapshot.Use.trident(false, 3, true, 0, null);
        t.pos = new Vec3(8, 0, 0);
        t.dist = t.reachDist = 8;
        t.motionError = 0;
        var clock = new Planner.Clock(s);
        var base = clock.exchange(s, 0, 0);
        var plain = Riptide.best(s, clock, 0, 0, 10, base, 1);
        assertEquals(0, plain.smash());
        s.mace.mace = 1;
        var high = Riptide.best(s, clock, 0, 0, 10, base, 1);
        assertTrue(high.smash() > 0);
        assertTrue(high.look().y() > 0);
        assertEquals(0, high.fall(), 1e-6);
        t.carriesGuard = true;
        assertEquals(0, Riptide.best(s, clock, 0, 0, 10, base, 1).smash());
    }

    @Test void aRechargeLongEnoughForDescentBuysTheReflexMoreDamage() {
        var s = fight();
        s.self.onGround = true;
        s.target().dist = s.target().reachDist = 2;
        s.self.attackProgress = 0;
        var c = new Planner.Clock(s);
        var base = c.baseline(s, 0, null, null);
        var jump = io.github.noncontextual.playerecho.brain.control.route.Primitives.jump(MaceView.HEADROOM_OPEN);
        assertTrue(c.groundNet(s, base, Planner.WINDOW, 1, jump) > c.net(base, 1));
        assertEquals(c.net(base, 1), c.groundNet(s, base, Planner.WINDOW, 1, null));
    }

    @Test void aSeenShieldNeedsReactionAndRaiseTime() {
        var s = fight();
        var t = s.target();
        int ready = t.viewDelay + Mechanics.SHIELD_DELAY;
        assertEquals(1, Riptide.unguarded(t, ready));
        t.carriesGuard = true;
        assertEquals(1, Riptide.unguarded(t, ready - 1));
        assertEquals(0, Riptide.unguarded(t, ready));
    }

    @Test void independentTridentsInBarAndOffhandUseMainFirst() {
        var s = fight();
        s.inv.uses[8] = Snapshot.Use.trident(false, 0, false, 0, ArrowProfile.trident(8, 0));
        s.inv.uses[36] = Snapshot.Use.trident(false, 0, true, 0, CAST);
        assertEquals(8, Planner.resolve(s, 8));
        assertEquals(0, s.inv.uses[8].arrow().loyalty());
        assertEquals(36, Planner.resolve(s, 0));
        assertEquals(1, Planner.resolve(s, 1));
        s.inv.uses[1] = new Snapshot.Use(-1, null, false, 0);
        assertEquals(36, Planner.resolve(s, 1));
        s.inv.uses[1] = new Snapshot.Use(-1, null, true, 0);
        assertEquals(1, Planner.resolve(s, 1));
    }

    @Test void shieldHasToBeActiveBeforeContact() {
        var s = fight();
        s.inv.uses[1] = null;
        s.inv.uses[36] = BLOCK;
        s.target().arrowAt = 4;
        var p = new Planner();
        assertNull(p.choose(s));
        s.target().arrowAt = 5;
        assertEquals(36, p.choose(s).item());
    }

    @Test void drawSurvivesUntilChargeButAnObservedSwingReopensIt() {
        var s = fight();
        s.inv.selected = 1;
        var p = new Planner();
        assertTrue(p.decide(s, "test"));
        s.self.usingItem = true;
        for (int i = 1; i < ArrowProfile.DRAW; i++) {
            s.tick++;
            s.self.useTicks++;
            assertTrue(p.decide(s, "test"));
            assertEquals(1, p.plans());
        }
        s.tick++;
        s.self.useTicks++;
        assertTrue(p.decide(s, "test"));
        assertEquals(2, p.plans());
        s.tick++;
        s.self.useTicks++;
        s.target().swingAgo = 0;
        assertTrue(p.decide(s, "test"));
        assertEquals(3, p.plans());
    }

    @Test void approachOrNewThreatInterruptsBeforeThePromisedRelease() {
        var s = fight();
        s.inv.selected = 1;
        var p = new Planner();
        assertTrue(p.decide(s, "test"));
        s.self.usingItem = true;
        s.tick++;
        s.target().swingAgo = 0;
        assertTrue(p.decide(s, "test"));
        assertEquals(2, p.plans());
        s.tick++;
        s.threats.add(new Snapshot.ThreatView());
        assertTrue(p.decide(s, "test"));
        assertEquals(3, p.plans());
        s.tick++;
        s.target().reachDist = 2;
        s.target().inReach = true;
        s.inv.selected = 1;
        s.self.freshHit = true;
        assertTrue(p.decide(s, "test"));
        assertEquals(4, p.plans());
    }

    @Test void releaseUsesTheIncomingLook() {
        var s = fight();
        s.self.eye = new Vec3(0, 1.62, 0);
        var flight = new Snapshot.Flight(-90, 0, 7, 1, new Vec3(18, 0.9, 0));
        assertFalse(Planner.aligned(s, ArrowProfile.PLAIN, flight));
        s.self.yaw = -90;
        assertTrue(Planner.aligned(s, ArrowProfile.PLAIN, flight));
    }

    @Test void foreignDrawStaysWithItsOwner() {
        var s = fight();
        s.inv.selected = 1;
        s.self.usingItem = true;
        assertFalse(new Planner().decide(s, "test"));
    }

    @Test void onlyRightButtonSlotAndAimAreSubmittedTogether() {
        var s = fight();
        s.inv.selected = 1;
        var p = new Planner();
        assertTrue(p.decide(s, "test"));
        var out = new ArrayList<Intent>();
        p.play(s, out::add, null);
        var i = out.getFirst();
        assertEquals(1, out.size());
        assertTrue(i.has(Channel.LOOK) && i.has(Channel.HOTBAR));
        assertEquals(Button.CLICK, i.get(Channel.MOUSE_R));
        assertFalse(i.has(Channel.MOUSE_L) || i.has(Channel.MOVE_PLANAR));
        p.denied(i);
        s.tick++;
        s.self.usingItem = true;
        assertFalse(p.decide(s, "test"));
    }

    @Test void unknownAndUndelayedTargetsCannotActivateTheForecast() {
        var s = fight();
        var p = new Planner();
        s.target().visible = false;
        assertFalse(p.decide(s, "test"));
        s.target().visible = true;
        s.target().frameSeen = false;
        assertFalse(p.decide(s, "test"));
        s.target().frameSeen = true;
        s.target().viewDelay = 1;
        assertFalse(p.decide(s, "test"));
        assertEquals(0, p.plans());
    }

    @Test void guardStopsACommittedShotButOnlyBuysTimeAgainstAnObserver() {
        var s = fight();
        var t = s.target();
        t.reachDist = 2;
        t.share = .5;
        var clock = new Planner.Clock(s);
        double stopped = t.blowAgainst(s.self) * t.share;
        assertEquals(stopped, clock.stopped(1, 2, 0, 0));
        assertEquals(stopped / t.blowTicks(), clock.stopped(5, 6, 0, 0), 1e-9);
        assertEquals(0, clock.stopped(20, 21, 0, 0));
        assertTrue(clock.stopped(5, 6, 0, 100) < 0);
        t.arrowAt = 5;
        assertEquals(stopped, clock.stopped(5, 6, 0, 100));
    }

    @Test void visibleDisableIsRememberedOnlyForThatOpponent() {
        var s = fight();
        var t = s.target();
        var p = new Planner();
        s.inv.uses[1] = null;
        s.inv.uses[36] = BLOCK;
        t.reachDist = 2;
        t.swingAgo = 5;
        t.breaks = 100;
        s.self.attackProgress = 0;
        assertFalse(p.decide(s, "test"));
        s.tick++;
        t.breaks = 0;
        assertFalse(p.decide(s, "test"));
        t.id++;
        s.tick++;
        assertTrue(p.decide(s, "test"));
    }

    @Test void shieldContinuesThroughImpactThenExplicitlyReleases() {
        var s = fight();
        s.inv.uses[1] = null;
        s.inv.uses[36] = BLOCK;
        s.target().arrowAt = 5;
        var p = new Planner();
        for (int i = 0; i <= 6; i++) {
            s.tick = i;
            s.self.usingItem = s.self.usingOff = i > 0;
            s.self.useTicks = i;
            if (i == 6) s.target().arrowAt = Double.NaN;
            assertTrue(p.decide(s, "test"));
            var out = new ArrayList<Intent>();
            p.play(s, out::add, null);
            assertEquals(i == 0 ? Button.CLICK : i == 6 ? Button.RELEASE : Button.HOLD, out.getFirst().get(Channel.MOUSE_R));
        }
        assertEquals(2, p.plans());
    }

    @Test void rechargedOffhandDoesNotSpendTheSelectedWeapon() {
        var s = fight();
        s.target().reachDist = 2;
        s.self.attackProgress = 0;
        assertEquals(Planner.melee(s, 0, 0), Planner.melee(s, 0, 5));
        assertTrue(Planner.melee(s, 0, 5) > Planner.melee(s, 1, 5));
    }

    @Test void firstSwingIsPaidImmediatelyAndTheLastSharesTheViewUncertainty() {
        var s = fight();
        s.target().reachDist = 2;
        s.inv.weapons[0] = new WeaponProfile(0, 0, 0, 3, 0, 9, 20 / 1.1, 0, 0, false, false, null);
        assertEquals(27, Planner.melee(s, 0, 0)); // 0, 18, 36
        assertEquals(18, Planner.melee(s, 0, 18)); // 18, 36
        assertEquals(15, Planner.melee(s, 0, 20), Math.ulp(15.0));
        assertEquals(12, Planner.melee(s, 0, 21));
        assertEquals(9, Planner.melee(s, 0, 22));
        assertEquals(0, Planner.melee(s, 0, 40));
    }

    @Test void mortalityRemovesOnlySwingsAfterTheLethalBlow() {
        var s = fight();
        s.target().reachDist = 2;
        s.target().share = 1;
        var clock = new Planner.Clock(s);
        var line = clock.exchange(s, 0, 0);
        assertEquals(28, line.dealt());
        assertEquals(21, clock.castNet(s, line, 1) + clock.taken(line), 1e-6);
    }

    @Test void switchingBackStartsAtHalfATick() {
        var s = fight();
        s.target().reachDist = 2;
        var clock = new Planner.Clock(s);
        assertEquals(18, clock.exchange(s, 1, 5).ready());
        assertEquals(14, Planner.melee(s, 1, 5)); // 18, 30
        s.inv.slotLock = 10;
        assertEquals(23, clock.exchange(s, 1, 5).ready());
        assertEquals(14, Planner.melee(s, 1, 5)); // 23, 35
    }

    @Test void noCreditForAnArrowOutsideTheWindow() {
        var s = fight();
        s.host.shots = (q, t, wait, w, rocket) -> new Snapshot.Flight(0, 0, 40, 1, t.pos);
        assertNull(new Planner().choose(s));
    }

    @Test void loadedCrossbowIsOneClickEvenWithoutLooseAmmo() {
        var s = fight();
        s.inv.selected = 1;
        s.inv.arrows = 0;
        s.inv.uses[1] = new Snapshot.Use(-1, new ArrowProfile(true, true, 25, 2, 0, 0, 1, 0), false, 0);
        var l = new Planner().choose(s);
        assertEquals(Planner.Action.FIRE, l.action());
        assertEquals(1, l.event());
    }

    @Test void crossbowChargeMustEndBeforeItCanFire() {
        var s = fight();
        s.inv.selected = 1;
        s.inv.uses[1] = new Snapshot.Use(-1, new ArrowProfile(true, false, 25, 2, 0, 0, 1, 0), false, 0);
        var p = new Planner();
        assertEquals(Planner.Action.PRESS, p.choose(s).action());
        s.self.usingItem = true;
        s.self.useTicks = 24;
        assertEquals(Planner.Action.HOLD, p.choose(s).action());
        s.self.useTicks++;
        assertEquals(Planner.Action.RELEASE, p.choose(s).action());
    }

    @Test void slotLockAndDefenceOnlyExcludeNewDraws() {
        var s = fight();
        var p = new Planner();
        s.inv.slotLock = 1;
        assertNull(p.choose(s));
        s.inv.slotLock = 0;
        s.combatDefendOnly = true;
        assertNull(p.choose(s));
    }

    @Test void blockedOrOffTargetContactIsNotALandedSwing() {
        var s = fight();
        var p = new Planner.Pace();
        s.fight.set("test", Snapshot.FightView.Phase.ENGAGE);
        s.target().inReach = true;
        for (int i = 0; i < 25; i++) {
            s.tick++;
            s.report.hitEntity = i == 3 || i == 10;
            s.report.hitId = i == 3 ? s.target().id : 42;
            s.target().hurtTime = i == 12 ? 10 : 0;
            p.observe(s);
            p.count(s);
        }
        assertEquals(1.0 / 3, p.share(), 1e-9);
    }

    @Test void staleOwnerCannotResumeAfterLostSight() {
        var s = fight();
        s.inv.selected = 1;
        var p = new Planner();
        assertTrue(p.decide(s, "test"));
        s.self.usingItem = true;
        s.tick += 2;
        assertFalse(p.decide(s, "test"));
    }
}
