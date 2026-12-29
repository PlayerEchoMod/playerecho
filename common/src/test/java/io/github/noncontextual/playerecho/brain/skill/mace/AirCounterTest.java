package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AirCounterTest {
    private static final GlideChoice.Scores NOTHING = new GlideChoice.Scores(GlideChoice.Offer.NONE, null);
    private final AirEscapeSteerTest setup = new AirEscapeSteerTest();
    private final Snapshot s = setup.f.s;

    /** 平着往 +z 滑，有人从高 up 格的地方以 vy 掉下来，正好落在我的航线上 */
    private AirCounter.Threat diver(double up, double vy) {
        s.self.pos = new Vec3(0, 60, 0);
        s.self.eye = new Vec3(0, 60.4, 0);
        s.self.vel = new Vec3(0, -0.1, 1);
        s.self.yaw = s.self.pitch = 0;
        s.self.gliding = true;
        s.self.onGround = false;
        s.self.hp = 20;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var v = new Snapshot.ThreatView();
        v.visible = true;
        v.mainHandClass = "mace";
        v.pos = new Vec3(0, 60 + up, Ballistics.ticksToLand(up - 2, vy));
        v.vel = v.vel3 = new Vec3(0, vy, 0);
        v.observedFall = 10;
        s.threats.clear();
        s.threats.add(v);
        return AirCounter.diver(s);
    }

    private AirCounter.Plan best(AirCounter.Threat threat, boolean rocket, GlideChoice.Scores scores) {
        return AirCounter.best(setup.f.ctx, threat, rocket, scores, null, true);
    }

    private GlideChoice.Climb pullUp(double height, float pitch, int remaining) {
        var h = setup.f.h;
        h.override("firework.mace", 1);
        h.override("firework.afterLift", 1);
        h.override("dive.cruiseAbove", 13.2);
        s.need = io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
        s.self.pos = new Vec3(0, height, 0);
        s.self.eye = new Vec3(0, height + 0.4, 0);
        s.self.vel = new Vec3(0, -1.1, 0.4);
        s.self.yaw = 0;
        s.self.pitch = pitch;
        s.self.fireworkBoostLeft = remaining;
        s.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var target = new Snapshot.EnemyView();
        target.visible = target.onGround = true;
        target.pos = new Vec3(0, 0, 3);
        target.eye = new Vec3(0, 1.62, 3);
        s.targets.clear();
        s.targets.add(target);
        return GlideChoice.flight(s, h, 1, remaining).climb();
    }

    @Test void aGroundedOpponentIsReachableAfterTheSwapEvenWithLittleHeightLeft() {
        pullUp(2.5, 45, 0);
        s.self.fallDistance = 8;
        var drop = GlideChoice.flight(s, setup.f.h, 1, 0).dive();
        assertTrue(Double.isFinite(drop.net()));
        s.target().onGround = false;
        assertTrue(Double.isFinite(GlideChoice.flight(s, setup.f.h, 1, 0).dive().net()));
        pullUp(1.8, 45, 0);
        assertSame(GlideChoice.Offer.NONE, GlideChoice.flight(s, setup.f.h, 1, 0).dive());
    }

    @Test void theSameDiveRetainsOnlyFallAlreadyCarriedThroughTheSwap() {
        pullUp(4, 50, 0);
        s.self.vel = new Vec3(0, -1, .6);
        s.self.fallDistance = 1;
        var a = DivePlan.plan(s, 2, 0, 0, 50);
        assertTrue(a.swapNow());
        var low = GlideChoice.flight(s, setup.f.h, 1, 0, a.touch());
        s.self.fallDistance = 12;
        var b = DivePlan.plan(s, 2, 0, 0, 50);
        assertTrue(b.swapNow());
        assertEquals(a.touch().tick(), b.touch().tick());
        assertEquals(11, b.touch().descent() - a.touch().descent(), 1e-9);
        var high = GlideChoice.flight(s, setup.f.h, 1, 0, b.touch());
        assertTrue(high.dive().net() > low.dive().net());
        assertEquals(low.climbValue(), high.climbValue());
    }

    @Test void aLateTurnOrIgnitionCannotClaimAFullRocketAfterLanding() {
        assertNull(pullUp(3, 60, 0));
        assertNull(pullUp(1, -88, 0));
        var aligned = pullUp(4, -88, 0);
        assertNotNull(aligned);
        assertEquals(2, aligned.turn());
        var room = pullUp(18, 60, 0);
        assertNotNull(room);
        assertTrue(room.turn() > aligned.turn());
        s.self.itemCooldowns.put(io.github.noncontextual.playerecho.brain.core.ItemIds.ROCKET, 8);
        assertNull(pullUp(4, -88, 0));
    }

    @Test void thePreviousRocketActsDuringTheTurnEvenWhenTheSlotIsEmpty() {
        s.mace.firework = -1;
        assertNull(pullUp(12, -88, 0));
        assertNull(pullUp(1, -88, 5));
        assertNotNull(pullUp(2, -88, 5));
        assertNull(pullUp(2, 60, 5));
    }

    /** 手里在吃，放不了烟花：来得及就滑着转开 */
    @Test void aGlidingManEatingStillTurnsAway() {
        var threat = diver(26, -1.2);
        s.self.usingItem = true;
        assertEquals(AirCounter.Act.TURN, best(threat, true, NOTHING).act());
    }

    /** 他那一锤不疼，我正要砸到人：接着砸 */
    @Test void aWeakBlowDoesNotCallOffAGoodDive() {
        var threat = diver(26, -1.2);
        s.self.usingItem = true;
        var scores = new GlideChoice.Scores(new GlideChoice.Offer(30, 0), null);
        assertEquals(AirCounter.Act.DIVE, best(new AirCounter.Threat(threat.view(), threat.contact(), threat.still(), threat.peak(), 1), true, scores).act());
        assertEquals(AirCounter.Act.TURN, best(new AirCounter.Threat(threat.view(), threat.contact(), threat.still(), threat.peak(), 40), true, scores).act());
    }

    // THRUST1228
    @Test void aClimbProjectsTheFirstPulseAndDoesNotRenewTheTail() {
        var fresh = pullUp(4, -88, 0);
        var path = fresh.project(s, new MotionPath(s, 6)).finish();
        var aim = Ballistics.direction(fresh.yaw(), fresh.pitch());
        var coast = new MotionPath(s, 6).turn(aim).finish();
        assertEquals(3, path.changed(coast));
        s.mace.firework = -1;
        var tail = pullUp(12, -88, 5);
        assertNotNull(tail);
        assertEquals(-1, tail.flight());
        var actual = tail.project(s, new MotionPath(s, 10)).finish();
        var expected = new MotionPath(s, 10).turn(Ballistics.direction(tail.yaw(), tail.pitch())).finish();
        for (int k = 0; k <= Math.min(10, tail.liftedAt()); k++)
            assertEquals(expected.y(k), actual.y(k), 1e-8);
        if (tail.liftedAt() < 10) {
            assertEquals(DiveForecast.HEIGHT, actual.height(tail.liftedAt()));
            assertTrue(actual.y(10) < expected.y(10));
        }
    }

    private MotionPath straightRocket() {
        var look = Ballistics.direction(s.self.yaw, s.self.pitch);
        return new MotionPath(s, DiveForecast.HORIZON).until(Ballistics.THRUST_DELAY - 1).boost(look).finish();
    }

    @Test void aStraightBoostCanChangeTheContactTickWithoutEscapingTheHit() {
        var threat = diver(12, -2);
        assertEquals(5, threat.contact().etaMin());
        var still = new MotionPath(s, DiveForecast.HORIZON).finish();
        var rocket = straightRocket();
        assertEquals(3, rocket.changed(still));
        assertEquals(7, threat.contact().strike(still, still).tick());
        assertEquals(6, threat.contact().strike(rocket, still).tick());
        assertEquals(1, threat.contact().risk(rocket, still));
        double hp = s.self.hp + s.self.absorption;
        double hurt = DiveForecast.received(s.self, threat.contact().strike(rocket, still).fall(), false, 1);
        assertTrue(hurt > hp);
        assertTrue(hurt < DiveForecast.received(s.self, threat.peak().fall(), false, 1));
        assertTrue(threat.pain() <= hp + NeedValue.DEATH);
        assertEquals(AirCounter.Act.STAY, best(threat, true, NOTHING).act());
    }

    @Test void withNoTimeToTurnHeBoostsAlongHisHeading() {
        var foe = diver(12, -2).view();
        foe.pos = foe.pos.add(new Vec3(0, 0, -1));
        var threat = AirCounter.diver(s);
        assertNotNull(threat);
        assertEquals(6, threat.contact().etaMin());
        var still = new MotionPath(s, DiveForecast.HORIZON).finish();
        assertEquals(1, threat.contact().risk(still, still));
        assertEquals(0, threat.contact().risk(straightRocket(), still));
        assertEquals(AirCounter.Act.STAY, best(threat, false, NOTHING).act());
        var plan = best(threat, true, NOTHING);
        assertEquals(AirCounter.Act.ROCKET, plan.act());
        assertEquals(s.self.yaw, plan.yaw(), 1);
        assertTrue(plan.cost() < threat.pain() / 2);
    }
}
