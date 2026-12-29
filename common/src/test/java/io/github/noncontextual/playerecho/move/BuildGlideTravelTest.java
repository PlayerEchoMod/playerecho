package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.route.Affordances;
import io.github.noncontextual.playerecho.brain.control.route.Candidate;
import io.github.noncontextual.playerecho.brain.control.route.Features;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.GlideHop;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.mace.FollowLift;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BuildGlideTravelTest {
    private static final UUID ID = new UUID(0, 12);
    private static final Vec3 BASE = new Vec3(0.5, 64, 0.5), TOP = new Vec3(0.5, 66, 0.5), DEST = new Vec3(10.5, 64, 0.5);
    private static final TravelIntent.BuildOrder ORDER = new TravelIntent.BuildOrder(Goals.Source.FOLLOW, "overworld", 42);

    private static final Vec3 DOWN = new Vec3(12.5, 58, 0.5), LIP = new Vec3(5.5, 64, 0.5);

    private static TravelIntent laterEdge(MeansKind kind, String world) {
        var t = new TravelIntent();
        var a = Affordances.scan(BASE, DOWN, 0, (x, z, y) -> x == 2 || x == 6
                ? Affordances.Column.VOID : Affordances.Column.at(64, false, false), 3);
        var c = new RouteContext();
        c.from = BASE;
        c.goal = DOWN;
        c.stock = Stock.of(java.util.Map.of(Stock.Item.ROCKET, 1), true);
        var cs = RouteScorer.candidates(a, c, x -> x.kind() == kind && ("edge".equals(x.detail()) || "hop".equals(x.detail())), null);
        assertEquals(2, cs.size());
        t.intent.reject(cs.getFirst(), "hop refused", 0);
        var d = t.intent.decide(DOWN, cs, RouteScorer.Offsets.population(Tuning.get()), 3, ignored -> RouteScorer.Verdict.ok(null), 1);
        assertEquals(LIP, d.plan().chosen().via());
        assertEquals(7.0, d.plan().chosen().span());
        t.stage(d.plan(), a, world, c, 1, 42);
        return t;
    }

    @Test
    void secondLipRoutesToItsOwnGroundBeforeHandingOff() {
        for (var kind : List.of(MeansKind.ELYTRA, MeansKind.WIND_GLIDE)) {
            var t = laterEdge(kind, "two-lips");
            assertEquals(LIP, t.mouthGoal(BASE, 2, DOWN, true, true, true, "two-lips", null));
            assertEquals(LIP, t.mouthGoal(LIP, 3, DOWN, false, true, true, "two-lips", null));
            assertFalse(t.pendingLift());
            assertNull(t.mouthGoal(LIP, 4, DOWN, true, true, true, "two-lips", null));
            assertEquals(kind, t.flight);
            assertEquals(LIP, t.flightVia);
        }
    }

    @Test
    void cancelledAndInvalidApproachesCannotStartFlight() {
        var t = laterEdge(MeansKind.ELYTRA, "stale");
        t.intent.arrived(2);
        assertNull(t.mouthGoal(LIP, 3, DOWN, true, true, true, "stale", null));
        assertFalse(t.pendingLift());
        t = laterEdge(MeansKind.ELYTRA, "spent");
        assertNull(t.mouthGoal(LIP, 3, DOWN, true, true, false, "spent", null));
        assertFalse(t.pendingLift());
        t = laterEdge(MeansKind.WIND_GLIDE, "lost-lip");
        Affordances.blockChanged("lost-lip", 5, 0, 2);
        assertNull(t.mouthGoal(LIP, 3, DOWN, true, true, true, "lost-lip", null));
        assertFalse(t.pendingLift());
    }

    private static Vec3 chooseWind(TravelIntent t, RouteContext c, Affordances a, Reservations table, long tick) {
        var cs = RouteScorer.candidates(a, c, x -> x.kind() == MeansKind.WIND_JUMP && t.live(x, tick),
                TravelIntent.waitIn(table, "deck", ID, tick));
        var d = t.intent.decide(c.goal, cs, RouteScorer.Offsets.population(Tuning.get()), 3, RouteScorer.verifier(c, a), tick);
        t.stage(d.plan(), a, "deck", c, tick, 42);
        return t.windJump;
    }

    @Test
    void windJumpUsesAReachableCellInsideTheDeckAndRespectsOtherLandings() {
        var c = new RouteContext();
        c.from = BASE;
        c.goal = new Vec3(8.5, 69, 0.5);
        c.stock = Stock.of(java.util.Map.of(Stock.Item.WIND, 1), false);
        var a = Affordances.scan(BASE, c.goal, 0, (x, z, y) -> Affordances.Column.at(x >= 2 ? 69 : 64, false, false), 3);
        var t = new TravelIntent();
        var table = new Reservations();
        var best = new Vec3(5.5, 69, 0.5);
        assertEquals(best, chooseWind(t, c, a, table, 0));
        var s = new Snapshot();
        s.self.pos = BASE;
        s.self.onGround = s.mace.probed = true;
        s.mace.wind = 0;
        s.mace.groundY = BASE.y();
        s.lift.windJump = t.windJump;
        assertEquals(FollowLift.Method.WIND, FollowLift.pick(s, best));
        assertNull(FollowLift.pick(s, c.goal));

        var landing = TravelIntent.resourceOf("deck", t.intent.plan().chosen());
        c.bodies = List.of(new Vec3(1.5, 64, 0.5)); // isolate the direct jumps: the step is occupied
        table.reserve(landing, new UUID(0, 13), 1, 40);
        t = new TravelIntent();
        assertEquals(new Vec3(4.5, 69, 0.5), chooseWind(t, c, a, table, 1));
        t.observe(new FollowLift.End(2, FollowLift.Method.WIND, false, true), ID, 2);
        assertNull(t.windJump);
        assertEquals(new Vec3(3.5, 69, 0.5), chooseWind(t, c, a, table, 2));
        c.bodies = a.cells;
        assertNull(chooseWind(t, c, a, table, 3), "occupied deck");
        c.bodies = List.of();
        assertNull(chooseWind(t, c, Affordances.EMPTY, table, 4), "no known support");
        var distant = Affordances.scan(BASE, c.goal, 5, (x, z, y) -> Affordances.Column.at(x == 8 ? 69 : 64, false, false), 3);
        assertNull(chooseWind(t, c, distant, table, 5), "walk first");
        assertEquals(new Vec3(7.5, 64, 0.5), t.mouthGoal(BASE, 5, c.goal, true, false, false, "deck", null));
    }

    @Test
    void aReservedLandingCanMakeWalkingThenJumpingWorthwhile() {
        var c = new RouteContext();
        c.from = BASE;
        c.goal = new Vec3(6.5, 69, 0.5);
        c.stock = Stock.of(java.util.Map.of(Stock.Item.WIND, 1), false);
        var a = Affordances.scan(BASE, c.goal, 0, (x, z, y) -> Affordances.Column.at(x >= 2 ? 69 : 64, false, false), 3);
        var table = new Reservations();
        var t = new TravelIntent();
        var now = new Vec3(5.5, 69, 0.5);
        var foot = new Vec3(1.5, 64, 0.5);
        assertEquals(now, chooseWind(t, c, a, table, 0), "equal cost, no extra step");
        var landing = TravelIntent.resourceOf("deck", t.intent.plan().chosen());
        table.reserve(landing, ID, 0, 40);
        assertEquals(now, chooseWind(new TravelIntent(), c, a, table, 1));
        table.release(ID, Reservations.Kind.LANDING);
        table.reserve(landing, new UUID(0, 13), 1, 40);
        t = new TravelIntent();
        assertNull(chooseWind(t, c, a, table, 1), "walk first");
        assertEquals(c.goal, t.intent.plan().chosen().via());
        var s = new Snapshot();
        s.self.onGround = s.self.rain = s.mace.probed = true;
        s.mace.groundY = BASE.y();
        s.mace.wind = 0;
        s.self.pos = new Vec3(1.05, 64, 0.5);
        assertTrue(TravelIntent.windAllowed(t.intent.plan().chosen(), s, true, 42));
        assertFalse(TravelIntent.windAllowed(t.intent.plan().chosen(), s, false, 42), "fixed goal ignores a via");
        assertFalse(TravelIntent.windAllowed(t.intent.plan().chosen(), s, true, -1), "lost target");
        t.checkWind(s, c.goal, "deck", 42, ID, 2);
        assertEquals(foot, t.mouthGoal(s.self.pos, 2, c.goal, true, false, false, "deck", null), "in the cell, still short");
        assertEquals(foot, t.mouthGoal(foot, 3, c.goal, false, false, false, "deck", null));
        assertNull(t.windJump);
        s.self.pos = foot;
        t.checkWind(s, c.goal, "deck", 42, ID, 4);
        assertNull(t.mouthGoal(foot, 4, c.goal, true, false, false, "deck", null));
        assertEquals(c.goal, t.windJump);
        s.lift.windJump = t.windJump;
        assertEquals(FollowLift.Method.WIND, FollowLift.pick(s, c.goal));
        t.observe(new FollowLift.End(5, FollowLift.Method.WIND, false, true), ID, 5);
        assertEquals(new Vec3(4.5, 69, 0.5), chooseWind(t, c, a, table, 6), "miss only affects the selected cell");

        for (String change : List.of("target", "item", "cooldown", "water", "terrain")) {
            t = new TravelIntent();
            assertNull(chooseWind(t, c, a, table, 1));
            s.mace.wind = change.equals("item") ? -1 : 0;
            s.self.itemCooldowns.clear();
            if (change.equals("cooldown")) s.self.itemCooldowns.put(ItemIds.WIND, 2);
            s.self.inWater = change.equals("water");
            if (!change.equals("target") && !change.equals("terrain"))
                assertFalse(TravelIntent.windAllowed(t.intent.plan().chosen(), s, true, 42), change);
            if (change.equals("terrain")) {
                t.stage(t.intent.plan(), a, "changed-deck", c, 1, 42);
                Affordances.blockChanged("changed-deck", 6, 0, 2);
            }
            t.checkWind(s, c.goal, change.equals("terrain") ? "changed-deck" : "deck", change.equals("target") ? 43 : 42, ID, 3);
            assertNull(t.intent.plan(), change);
            assertNull(t.mouth, change);
            assertNull(t.windJump, change);
        }
    }

    private static List<Candidate> pillars(TravelIntent t, RouteContext c, long tick) {
        return RouteScorer.candidates(Affordances.EMPTY, c, x -> x.kind() == MeansKind.BUILD_GLIDE && t.live(x, tick), null);
    }

    @Test
    void onePillarProbePerTurnCanReachTheFourthBlockAfterTwoRealRefusals() {
        var t = new TravelIntent();
        var c = new RouteContext();
        c.from = BASE;
        c.goal = DEST;
        c.sprintLaunch = c.buildGlide = true;
        c.stock = Stock.of(java.util.Map.of(Stock.Item.BLOCKS, 4), true);
        var offsets = RouteScorer.Offsets.population(Tuning.get());
        int beat = Affordances.PERIOD;
        var first = pillars(t, c, 0);
        assertEquals(1, first.size());
        assertEquals(2, first.getFirst().span());
        t.intent.decide(DEST, first, offsets, 3, ignored -> RouteScorer.Verdict.DEFERRED, 0);
        assertFalse(t.intent.failed(first.getFirst(), 1));
        for (int i = 1; i <= 2; i++) {
            var choices = pillars(t, c, i * beat);
            assertEquals(1, choices.size());
            assertEquals(i + 1, choices.getFirst().span());
            t.intent.decide(DEST, choices, offsets, 3, ignored -> RouteScorer.Verdict.no("pillar:launch"), i * beat);
        }
        c.from = new Vec3(1.5, 64, 0.5);
        assertEquals(2, pillars(t, c, 3 * beat).getFirst().span(), "another pillar has its own clearance");
        c.from = BASE;
        var fourth = pillars(t, c, 3 * beat);
        assertEquals(1, fourth.size());
        assertEquals(4, fourth.getFirst().span());
        c.stock = Stock.of(java.util.Map.of(Stock.Item.BLOCKS, 3), true);
        assertTrue(pillars(t, c, 3 * beat).isEmpty());
        c.stock = Stock.of(java.util.Map.of(Stock.Item.BLOCKS, 4), true);
        var d = t.intent.decide(DEST, fourth, offsets, 3, ignored -> RouteScorer.Verdict.ok(null), 3 * beat);
        t.beginBuild(ORDER, BASE, d.plan().chosen(), 3 * beat);
        assertEquals(new Vec3(0.5, 68, 0.5), t.buildVia());
    }

    private static TravelIntent start() {
        var t = new TravelIntent();
        var c = Candidate.of(MeansKind.BUILD_GLIDE, DEST, "pillar2", 2).with(new Features(100, 0, 0, 2));
        t.intent.decide(DEST, List.of(c), RouteScorer.Offsets.population(Tuning.get()), 1, ignored -> RouteScorer.Verdict.ok(null), 0);
        t.beginBuild(ORDER, BASE, c, 0);
        return t;
    }

    @Test
    void onlyGroundedAtTheTopHandsOffEvenAfterTheLastBlock() {
        var t = start();
        assertEquals(TOP, t.buildVia());
        assertFalse(t.pendingLift());
        t.buildProgress(ORDER, DEST, TOP, false, 0, ID, 12);
        assertFalse(t.pendingLift());
        t.buildProgress(ORDER, DEST, new Vec3(0.5, 65, 0.5), true, 1, ID, 13);
        assertFalse(t.pendingLift());
        t.buildProgress(ORDER, DEST, TOP, true, 0, ID, 25);
        assertEquals(MeansKind.BUILD_GLIDE, t.flight);
        assertTrue(t.pendingLift());
        assertTrue(TravelIntent.liftUsable(t.flight, true, false, true));
        t.routed(true, true, "hop notAtEdge", TOP, false, ID, 26);
        assertNull(t.buildVia());
        assertFalse(t.pendingLift());
        assertTrue(t.intent.failedNear(MeansKind.BUILD_GLIDE, DEST, MoveIntent.GOAL_SLACK, 27));
    }

    @Test
    void aCheckedDownhillHopKeepsItsGlidePastThePoweredFlightBoundary() {
        var goal = new Vec3(BASE.x() + 46, BASE.y() - 10, BASE.z());
        assertTrue(GlideHop.glideReaches(GlideHop.plannedOpen(BASE, 1, 0, .5, true), GlideHop.launchVel(1, 0, true),
                -90, goal, (a, b, margin) -> Math.min(a.y(), b.y()) - margin >= goal.y()));
        var t = new TravelIntent();
        t.flight = MeansKind.WIND_GLIDE;
        t.flightDetail = "edge";
        var s = new Snapshot();
        s.mace.probed = s.mace.elytraUsable = s.mace.wearingElytra = true;
        t.hopMode(s.lift, t.flight, FlightRoutes.MIN_LEG_GAP, false, BASE.x(), BASE.z());
        assertFalse(s.lift.hop || s.lift.glideOnly, "no route");
        s.lift.route = List.of(new Vec3(BASE.x() + 4, BASE.y(), BASE.z()), goal);
        t.hopMode(s.lift, t.flight, FlightRoutes.MIN_LEG_GAP, false, BASE.x(), BASE.z());
        assertTrue(s.lift.hop && s.lift.glideOnly);
        assertEquals(FollowLift.Method.ELYTRA, FollowLift.method(s, goal));
        t.hopMode(s.lift, t.flight, FlightRoutes.MIN_LEG, false, BASE.x(), BASE.z());
        assertFalse(s.lift.hop || s.lift.glideOnly, "not a checked hop");
        t.flight = MeansKind.ELYTRA;
        t.flightDetail = "hop";
        t.hopMode(s.lift, t.flight, FlightRoutes.MIN_LEG_GAP, false, BASE.x(), BASE.z());
        assertNull(FollowLift.method(s, goal), "ordinary long route still needs rockets");
    }

    @Test
    void launchFailureIsReadBackByTheSameCandidateCheck() {
        var t = start();
        t.buildProgress(ORDER, DEST, TOP, true, 0, ID, 25);
        var pillar = t.intent.plan().chosen();
        t.observe(new FollowLift.End(26, FollowLift.Method.ELYTRA, false, true), ID, 27);
        assertTrue(t.intent.failed(pillar, 28));
        assertTrue(t.intent.failedNear(MeansKind.BUILD_GLIDE, DEST, MoveIntent.GOAL_SLACK, 28));
        for (var kind : List.of(MeansKind.ELYTRA, MeansKind.WIND_GLIDE)) {
            t = laterEdge(kind, "miss");
            t.mouthGoal(LIP, 2, DOWN, true, true, true, "miss", null);
            var edge = t.intent.plan().chosen();
            t.observe(new FollowLift.End(3, FollowLift.Method.ELYTRA, false, true), ID, 4);
            assertTrue(t.intent.failed(edge, 5));
            assertFalse(t.intent.failed(Candidate.of(kind, new Vec3(4.5, 64, 0.5), edge.detail(), 8), 5));
        }
    }

    @Test
    void lostStockAndNoProgressRememberTheFailedDestination() {
        var t = start();
        t.buildProgress(ORDER, DEST, BASE, true, 1, ID, 2);
        assertNull(t.buildVia());
        assertTrue(t.intent.failedNear(MeansKind.BUILD_GLIDE, DEST, MoveIntent.GOAL_SLACK, 3));
        t = start();
        t.buildProgress(ORDER, DEST, TOP, false, 0, ID, MoveIntent.FAIL_TTL - 1);
        t.buildProgress(ORDER, DEST, BASE, true, 2, ID, MoveIntent.FAIL_TTL);
        assertNull(t.buildVia());
        assertTrue(t.intent.failedNear(MeansKind.BUILD_GLIDE, DEST, MoveIntent.GOAL_SLACK, MoveIntent.FAIL_TTL + 1));
    }

    @Test
    void losingTheOrderOrChangingTheTargetDropsTheViaAndNeverLaunches() {
        assertNull(TravelIntent.BuildOrder.of(new Goals.Goal(ORDER.source(), ORDER.world(), DEST, 0, Float.NaN, false, false), 42));
        assertNull(TravelIntent.BuildOrder.of(new Goals.Goal(ORDER.source(), ORDER.world(), DEST, 0, Float.NaN, true, true), 42));
        for (var order : new TravelIntent.BuildOrder[]{null, new TravelIntent.BuildOrder(ORDER.source(), ORDER.world(), 43),
                new TravelIntent.BuildOrder(ORDER.source(), "end", 42), ORDER}) {
            var t = start();
            t.buildProgress(order, order == ORDER ? BASE : DEST, TOP, true, 0, ID, 10);
            assertNull(t.buildVia());
            assertFalse(t.pendingLift());
            assertNull(t.intent.plan());
        }
    }
}
