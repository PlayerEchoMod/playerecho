package io.github.noncontextual.playerecho.brain.control.route;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.noncontextual.playerecho.brain.control.route.MoveIntentTest.GOAL;
import static io.github.noncontextual.playerecho.brain.control.route.MoveIntentTest.ZERO;
import static io.github.noncontextual.playerecho.brain.control.route.MoveIntentTest.c;
import static org.junit.jupiter.api.Assertions.*;

/** W3-11 */
class RouteShadowTest {
    private static List<String> run(MoveIntent mi) {
        List<Candidate> cs = new ArrayList<>(List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 85), c(MeansKind.ELYTRA, 20, 60)));
        RouteScorer.Verifier v = x -> x.kind() == MeansKind.ELYTRA ? RouteScorer.Verdict.no("x") : RouteScorer.Verdict.ok(null);
        MoveIntent.Lift up = new MoveIntent.Lift(true, "ROUTE", false, true);
        List<String> out = new ArrayList<>();
        for (long t = 0; t < 120; t += 10) {
            MoveIntent.Decision d = mi.decide(GOAL, cs, ZERO, 3, v, t, t % 20 == 0 ? MoveIntent.Lift.NONE : up);
            out.add(d.act() + " " + (d.plan() == null ? "-" : d.plan().chosen().kind()) + " " + mi.failed(cs.get(2), t + 1));
            if (t == 50) cs.set(0, c(MeansKind.WALK, 20, 10));
        }
        out.add(String.valueOf(mi.choose(cs, ZERO, 3, v, 200, up).chosen()));
        return out;
    }

    @Test
    void theShadowListenerDoesNotChangeDecisions() {
        List<String> plain = run(new MoveIntent("a", MoveIntent.Source.TRAVEL));
        List<String> lines = new ArrayList<>();
        MoveIntent.DecisionListener tap = (src, who, tick, cands, chosen, lift) -> lines.add(MoveIntentShadow.decisionLine(src, who, tick, cands, chosen, lift));
        MoveIntent.subscribe(MoveIntentShadow.DECISION_LINES);
        MoveIntent.subscribe(tap);
        try {
            assertEquals(plain, run(new MoveIntent("a", MoveIntent.Source.TRAVEL)));
        } finally {
            MoveIntent.unsubscribe(tap);
            MoveIntent.unsubscribe(MoveIntentShadow.DECISION_LINES);
        }
        assertEquals(13, lines.size(), "one line per decide / choose");
        assertTrue(lines.getFirst().startsWith("[route-shadow] who=a at=travel t=0 lift=- chosen=PEARL scorer=PEARL cands="), lines.getFirst());
        assertTrue(lines.getFirst().contains("ELYTRA/ELYTRA/t:-1000000000(60.0/0.0/0.0/0)!"), "refused candidate keeps its features and is marked infeasible: " + lines.getFirst());
        assertTrue(lines.get(1).contains(" lift=ROUTE "), lines.get(1));
    }

    @Test
    void giveUpLogsNoChoice() {
        String l = MoveIntentShadow.decisionLine(MoveIntent.Source.DESCEND, "d", 5, List.of(), null, MoveIntent.Lift.NONE);
        assertEquals("[route-shadow] who=d at=descend t=5 lift=- chosen=- scorer=- cands=", l);
    }
}
