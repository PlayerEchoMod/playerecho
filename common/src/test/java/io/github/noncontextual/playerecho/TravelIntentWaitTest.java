package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.TravelIntent;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.GateOffer;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 A5：M7 等待项的宿主侧（TravelIntent.resourceOf / waitIn） */
class TravelIntentWaitTest {
    private static final String W = "minecraft:overworld";

    private static UUID id(int n) { return new UUID(0, n); }

    @Test
    void scorerWaitHookOnlyAddsToFeasibleCandidates() {
        var a = Candidate.of(MeansKind.PEARL, new Vec3(0.5, 64, 0.5), "land0", 10).with(new Features(30, 0, 0, 1));
        var b = Candidate.of(MeansKind.PEARL, new Vec3(3.5, 64, 0.5), "land1", 10).with(new Features(35, 0, 0, 1));
        var x = Candidate.of(MeansKind.WALK, null, "line", 0).with(Features.NONE);
        Reservations t = new Reservations();
        t.reserve(TravelIntent.resourceOf(W, a), id(1), 0, 40);
        t.reserve(TravelIntent.resourceOf(W, a), id(2), 0, 40);
        var out = RouteScorer.withWait(List.of(a, b, x), TravelIntent.waitIn(t, W, id(3), 0));
        assertTrue(out.get(0).features().T() > 30);
        assertEquals(35, out.get(1).features().T(), 1e-9);
        assertSame(x, out.get(2));
        RouteScorer.Offsets o = RouteScorer.Offsets.population(Tuning.get());
        assertEquals("land0", RouteScorer.choose(List.of(a, b), o, 3, null).chosen().detail());
        assertEquals("land1", RouteScorer.choose(out, o, 3, null).chosen().detail(), "the held landing loses to the free one once its wait counts");
    }

    @Test
    void flightPicksItsLandingLaterAndDoesNotQueueAtTheLipOrCentre() {
        var at = new Vec3(3.5, 64, 1.5);
        var t = new Reservations();
        t.reserve(Reservations.Resource.of(Reservations.Kind.LANDING, W, 3, 64, 1), id(1), 0, 40);
        var wait = TravelIntent.waitIn(t, W, id(2), 0);
        for (var c : List.of(Candidate.of(MeansKind.ELYTRA, at, "hop", 8), Candidate.of(MeansKind.ELYTRA, at, "direct", 18),
                Candidate.of(MeansKind.WIND_GLIDE, at, "edge", 8), Candidate.of(MeansKind.WIND_GLIDE, at, "wind", 18),
                Candidate.of(MeansKind.BUILD_GLIDE, at, "pillar2", 2))) {
            assertNull(TravelIntent.resourceOf(W, c));
            assertEquals(0, wait.wait(c));
        }
        for (var kind : List.of(MeansKind.PEARL, MeansKind.WIND_PEARL, MeansKind.WIND_JUMP, MeansKind.GATE))
            assertTrue(wait.wait(Candidate.of(kind, at, "via", 8)) > 0);
    }

    // GATEFOLLOW1228
    @Test void queueWaitDoesNotSpendTheGateExecutionBudget() {
        var owner = id(123);
        var offer = new GateOffer(8, new Vec3(3.5, 64, 2.5), new Vec3(300, 64, 0), 80, new long[]{2});
        var c = Candidate.of(MeansKind.GATE, offer.entry(), "gate#8", 4).with(new Features(100, 0, 0, 0));
        var t = new TravelIntent();
        t.gate = offer;
        t.intent.commit(c, offer.exit(), 0);
        assertNull(t.gateGoal(owner, false, true, 590));
        t.intent.commit(c, offer.exit(), t.intent.plan().since());
        assertSame(offer.entry(), t.gateGoal(owner, false, false, 600));
        assertSame(offer.entry(), t.gateGoal(owner, false, false, 1200));
        assertNull(t.gateGoal(owner, false, false, 1201));
        assertEquals("gate:timeout", t.intent.lastFail());

        t.gate = offer;
        t.intent.commit(c, offer.exit(), 1300);
        var slot = TravelIntent.resourceOf(W, c);
        assertTrue(Reservations.get().reserve(slot, owner, 1900, 20));
        assertNull(t.gateGoal(owner, false, true, 1901));
        assertNull(Reservations.get().holder(slot, 1901));
        assertNull(t.intent.plan());
        assertNull(t.intent.lastFail());

        t.gate = offer;
        t.intent.commit(c, offer.exit(), 2000);
        assertNull(t.gateGoal(owner, true, false, 2001));
        assertNull(t.gate);
    }

    @Test
    void resourceOfMapsLandingAndBridgeHead() {
        var p = Candidate.of(MeansKind.PEARL, new Vec3(0.5, 63.995, -0.5), "land0", 10);
        assertEquals(Reservations.Resource.of(Reservations.Kind.LANDING, W, 0, 64, -1), TravelIntent.resourceOf(W, p));
        assertEquals(Reservations.Kind.BRIDGE_HEAD, TravelIntent.resourceOf(W, Candidate.of(MeansKind.EDIT_PATH, new Vec3(2, 64, 2), "gap3", 0)).kind());
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.EDIT_PATH, new Vec3(2, 64, 2), "path", 0)));
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.WALK, new Vec3(2, 64, 2), "line", 0)));
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.PEARL, null, "land0", 10)));
    }
}
