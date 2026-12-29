package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReturnDiveTest {
    private static final int AHEAD = (int) ElytraFlight.CLIMB_AHEAD;
    private final DivePlan.ReturnScan scan = new DivePlan.ReturnScan();
    private final Snapshot s = new Snapshot();

    ReturnDiveTest() {
        var t = new Snapshot.EnemyView();
        t.id = 1;
        t.visible = t.onGround = true;
        t.eye = new Vec3(0, Ballistics.EYE, 0);
        s.targets.add(t);
        s.mace.groundY = 0;
        s.predictTier = 3;
    }

    private DivePlan.Touch from(double height, double span, int boost) {
        s.self.pos = new Vec3(0, height, -span);
        s.self.vel = new Vec3(0, Ballistics.nextFallVy(0), 0);
        s.self.pitch = (float) Ballistics.pitchTo(-height, span);
        double[] state = {0, height, -span, 0, s.self.vel.y(), 0, 0, 0};
        return scan.find(s, state, AHEAD, s.self.pitch, boost, 1);
    }

    private void compareFull(double height, double span, int boost, int count, double pitch) {
        var hit = from(height, span, boost);
        var full = DivePlan.plan(s, 1, 0, boost, s.self.pitch);
        assertNotNull(hit);
        assertEquals(pitch, full.pitch());
        assertEquals(AHEAD + full.touch().swap(), hit.swap());
        assertEquals(full.touch().falling(), hit.falling());
        assertEquals(full.touch().descent(), hit.descent(), 1e-9);
        assertEquals(count, scan.angles);
        assertTrue(scan.glides <= count * DivePlan.HORIZON);
        assertTrue(scan.checks < 1 + scan.glides);
    }

    @Test void adjacentPitchFindsTheShallowReturnAndZeroMissReopensTheFullRange() {
        compareFull(19, 14, 0, 8, 35);
        compareFull(40, 3, 3, 23, 80);
    }

    @Test void currentSwapKeepsTheFallingDistanceAndPaysTheGearDelay() {
        s.target().viewDelay = 6;
        double[] state = {0, 14, -4, 0, -1.58, .62, 27.94, 0};
        var hit = scan.find(s, state, AHEAD, 68.5, 0, 1);
        assertNotNull(hit);
        assertEquals(AHEAD, hit.swap());
        assertEquals(AHEAD + 7, hit.tick());
        assertEquals(state[6] + Ballistics.fallen(state[4], 7), hit.descent(), 1e-9);
        assertEquals(1, scan.checks);
        assertEquals(0, scan.glides);
        assertNull(scan.find(s, state, AHEAD, 68.5, 0, 11));
    }

    @Test void onlyTheRemainingThrustCanAccelerateTheReturn() {
        var free = from(18, 10, 0);
        var powered = from(18, 10, 3);
        assertNotNull(free);
        assertNotNull(powered);
        assertEquals(AHEAD + 33, free.tick());
        assertEquals(AHEAD + 13, powered.tick());
        assertTrue(powered.descent() > free.descent());
        assertNull(from(18, 100, 0));
        assertEquals(8, scan.angles);
        assertTrue(scan.checks <= 1 + 8 * DivePlan.HORIZON);
    }

    @Test void aNarrowImmediateWindowCompetesWithContinuingToGlide() {
        double[] state = {0, 13.5, -4, 0, -1.58, .62, 27.94, 0};
        assertNotNull(DivePlan.immediate(s, state, 1, 68.5));
        var later = scan.find(s, state, AHEAD, 68.5, 0, 1);
        assertNotNull(later);
        assertEquals(AHEAD + 2, later.swap());
        assertEquals(8, scan.angles);
        var now = scan.find(s, state, AHEAD, 68.5, 0, 7);
        assertNotNull(now);
        assertEquals(AHEAD, now.swap());
        assertEquals(later.tick(), now.tick());
        assertEquals(6, scan.angles);
    }

    @Test void rocketRunsOutInArmorAndAnUnpricedReturnKeepsTheApproach() {
        var f = new MaceSkillsTest();
        var snap = f.s;
        f.h.override("dive.cruiseAbove", 13.2);
        f.h.override("dive.boost.use", 1);
        snap.need = Need.FIGHT;
        snap.mace.groundY = 0;
        snap.mace.firework = -1;
        snap.mace.chestHotbar = 4;
        snap.self.onGround = false;
        snap.mace.wearingElytra = snap.self.gliding = true;
        snap.self.pitch = -88;
        snap.self.pos = new Vec3(0, 18, -1);
        snap.self.eye = new Vec3(0, 18.4, -1);
        snap.target().onGround = true;
        snap.lift.flightTurnTicks = angle -> Math.max(1, (angle + 24) / 25);
        var first = GlideChoice.flight(snap, f.h, 1, 1, null, 1).climb();
        var expired = GlideChoice.flight(snap, f.h, 1, 13, null, 1).climb();
        var active = GlideChoice.flight(snap, f.h, 1, 14, null, 1).climb();
        assertNotNull(first);
        assertEquals(first, expired);
        assertNotEquals(expired.offer(), active.offer());
        assertEquals(expired.turn(), active.turn());
        assertEquals(-1, active.flight());
        var approach = GlideChoice.flight(snap, f.h, 1, 14).climb();
        assertEquals(approach, GlideChoice.flight(snap, f.h, 1, 14, null, DivePlan.FALL_TICKS + 1).climb());
        f.h.override("dive.boost.use", 0);
        assertEquals(approach, GlideChoice.flight(snap, f.h, 1, 14, null, 1).climb());
        assertEquals(expired, GlideChoice.flight(snap, f.h, 1, 13, null, 1).climb());
    }
}
