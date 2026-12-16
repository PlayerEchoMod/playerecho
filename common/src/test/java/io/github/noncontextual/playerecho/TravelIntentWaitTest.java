package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.TravelIntent;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.ReservationShadow;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** R1126 A5：M7 等待项的宿主侧（TravelIntent.resourceOf / waitIn / shadowRecord） */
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
    void resourceOfMapsLandingAndBridgeHead() {
        var p = Candidate.of(MeansKind.PEARL, new Vec3(0.5, 63.995, -0.5), "land0", 10);
        assertEquals(Reservations.Resource.of(Reservations.Kind.LANDING, W, 0, 64, -1), TravelIntent.resourceOf(W, p));
        assertEquals(Reservations.Kind.BRIDGE_HEAD, TravelIntent.resourceOf(W, Candidate.of(MeansKind.EDIT_PATH, new Vec3(2, 64, 2), "gap3", 0)).kind());
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.EDIT_PATH, new Vec3(2, 64, 2), "path", 0)));
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.WALK, new Vec3(2, 64, 2), "line", 0)));
        assertNull(TravelIntent.resourceOf(W, Candidate.of(MeansKind.PEARL, null, "land0", 10)));
    }

    @Test
    void shadowRecordCountsBothTables() {
        ReservationShadow.reset();
        var a = Candidate.of(MeansKind.PEARL, new Vec3(0.5, 64, 0.5), "land0", 10).with(new Features(30, 0, 0, 1));
        var b = Candidate.of(MeansKind.PEARL, new Vec3(3.5, 64, 0.5), "land1", 10).with(new Features(35, 0, 0, 1));
        var g = Candidate.of(MeansKind.EDIT_PATH, new Vec3(6.5, 64, 0.5), "gap3", 0).with(new Features(50, 0, 0, 1));
        var w = Candidate.of(MeansKind.WALK, null, "line", 0).with(new Features(80, 0, 0, 0));
        List<Candidate> cs = List.of(a, b, g, w);
        RouteScorer.Offsets o = RouteScorer.Offsets.population(Tuning.get());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            UUID who = new UUID(0, i % 3 + 1);
            List<Candidate> pool = i == 3 ? List.of(g, w) : cs;
            RouteScorer.Choice plain = RouteScorer.choose(pool, o, 3, null);
            RouteScorer.Choice waited = TravelIntent.shadowRecord(who, "w", i * 10L, plain, pool, o, 3, null);
            out.append(waited.chosen().detail()).append(' ');
        }
        // 11fa1660a 上 ReservationShadow.record 的输出
        assertEquals("land0 land1 land0 gap3 | n=4 top=0.75 topVia=0.75 switches/100t=3.33 landingConflicts=2/3 kinds={EDIT_PATH=1, PEARL=3} {PEARL@0,64,0=3, EDIT_PATH@6,64,0=1} | n=4 top=0.75 topVia=0.50 switches/100t=3.33 landingConflicts=1/3 kinds={EDIT_PATH=1, PEARL=3} {PEARL@0,64,0=2, PEARL@3,64,0=1, EDIT_PATH@6,64,0=1}", out + "| " + ReservationShadow.PLAIN.summary() + " " + ReservationShadow.PLAIN.chosenVia + " | " + ReservationShadow.WAITED.summary() + " " + ReservationShadow.WAITED.chosenVia);
        ReservationShadow.reset();
    }
}
