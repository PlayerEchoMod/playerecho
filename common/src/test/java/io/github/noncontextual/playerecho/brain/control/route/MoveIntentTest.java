package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MoveIntentTest {
    static final RouteScorer.Offsets ZERO = new RouteScorer.Offsets(new EnumMap<>(MeansFamily.class));
    static final Vec3 GOAL = new Vec3(20, 64, 0);

    static Candidate c(MeansKind k, double x, double T) {
        return Candidate.of(k, new Vec3(x, 64, 0), "t", 0).with(new Features(T, 0, 0, 0));
    }

    @Test
    void firstDecisionStartsWithTheBestCandidate() {
        MoveIntent mi = new MoveIntent("s");
        MoveIntent.Decision d = mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 40)), ZERO, 3, null, 0);
        assertEquals(MoveIntent.Act.START, d.act());
        assertEquals(MeansKind.PEARL, d.plan().chosen().kind());
    }

    @Test
    void keepsTheCurrentPlanUnlessTheNewBestBeatsItByTheThreshold() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 0);
        // 珍珠只快 15 tick（< 门槛 20）：守住走路
        MoveIntent.Decision keep = mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 85)), ZERO, 3, null, 10);
        assertEquals(MoveIntent.Act.KEEP, keep.act());
        assertEquals(MeansKind.WALK, keep.plan().chosen().kind());
        assertEquals(0, keep.plan().since(), "keeping does not restart the plan clock");
        // 快 30 tick（> 门槛）：换
        MoveIntent.Decision sw = mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 70)), ZERO, 3, null, 20);
        assertEquals(MoveIntent.Act.SWITCH, sw.act());
        assertEquals(MeansKind.PEARL, sw.plan().chosen().kind());
        assertEquals(30, sw.uBest() - sw.uCurrent(), 1e-9);
    }

    @Test
    void aNewGoalIsAFreshStartNotASwitch() {
        MoveIntent mi = new MoveIntent("s");
        mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 0);
        MoveIntent.Decision d = mi.decide(new Vec3(-40, 64, 0), List.of(c(MeansKind.WALK, -40, 100)), ZERO, 3, null, 5);
        assertEquals(MoveIntent.Act.START, d.act());
    }

    @Test
    void currentPlanThatDisappearsIsReplacedWithoutThreshold() {
        MoveIntent mi = new MoveIntent("s", 1000, 200);
        mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 0);
        MoveIntent.Decision d = mi.decide(GOAL, List.of(c(MeansKind.PEARL, 20, 99)), ZERO, 3, null, 5);
        assertEquals(MoveIntent.Act.SWITCH, d.act());
        assertEquals(MeansKind.PEARL, d.plan().chosen().kind());
    }

    @Test
    void failedCandidateStaysOutUntilItsTtlExpires() {
        MoveIntent mi = new MoveIntent("s", 20, 100);
        List<Candidate> cs = List.of(c(MeansKind.PEARL, 20, 40), c(MeansKind.WALK, 20, 100));
        assertEquals(MeansKind.PEARL, mi.decide(GOAL, cs, ZERO, 3, null, 0).plan().chosen().kind());
        mi.fail("landing-blocked", 10);
        assertNull(mi.plan());
        assertTrue(mi.failed(cs.get(0), 50));
        assertEquals(MeansKind.WALK, mi.decide(GOAL, cs, ZERO, 3, null, 50).plan().chosen().kind(), "pearl to that cell is in failure memory");
        assertFalse(mi.failed(cs.get(0), 110), "TTL 100 from tick 10");
        // 走路现计划仍在，珍珠回来、快 60 tick > 门槛：换回
        assertEquals(MoveIntent.Act.SWITCH, mi.decide(GOAL, cs, ZERO, 3, null, 110).act());
    }

    /** W4-E：起飞失败按起飞格认，落点格跟着首领挪了也是同一处 */
    @Test
    void liftFailureIsRememberedByTakeoffCell() {
        MoveIntent mi = new MoveIntent("s", 20, 100);
        mi.decide(GOAL, List.of(c(MeansKind.ELYTRA, 20, 40)), ZERO, 3, null, 0);
        mi.fail("lift:ELYTRA", 1, new Vec3(5.3, 64, 7.8));
        assertFalse(mi.failed(c(MeansKind.ELYTRA, 26, 40), 2), "landing moved");
        assertTrue(mi.failedFrom(MeansKind.ELYTRA, "t", new Vec3(5.9, 64.2, 7.1), 2), "same takeoff cell");
        assertFalse(mi.failedFrom(MeansKind.ELYTRA, "t", new Vec3(6.1, 64, 7.1), 2), "next cell");
        assertFalse(mi.failedFrom(MeansKind.ELYTRA, "other", new Vec3(5.5, 64, 7.5), 2), "other detail");
        assertFalse(mi.failedFrom(MeansKind.ELYTRA, "t", new Vec3(5.5, 64, 7.5), 101), "TTL");
    }

    /** follow_combat_1208 §8（a20）：带起飞格的落空，同一落点、同一候选换个起飞格可以马上再试；落点查询 / 精确键都不挡它，只 failedFrom 挡同一起飞格 */
    @Test
    void liftMissWithATakeoffDoesNotBlockTheLandingFromAnotherTakeoff() {
        MoveIntent mi = new MoveIntent("s", 20, 100);
        Candidate cand = c(MeansKind.ELYTRA, 20, 40);
        mi.decide(GOAL, List.of(cand), ZERO, 3, null, 0);
        mi.fail("lift:ELYTRA", 1, new Vec3(5.3, 64, 7.8));
        assertFalse(mi.failed(cand, 2), "same candidate, exact key");
        assertFalse(mi.failedNear(MeansKind.ELYTRA, cand.via(), MoveIntent.GOAL_SLACK, 2), "same landing");
        assertTrue(mi.failedFrom(MeansKind.ELYTRA, cand.detail(), new Vec3(5.5, 64, 7.5), 2), "same takeoff cell still out");
        assertEquals(MeansKind.ELYTRA, mi.decide(GOAL, List.of(cand), ZERO, 3, null, 2).plan().chosen().kind(), "chosen again (takeoff checked by the verifier)");
        // 没有起飞格的失败照旧按落点挡
        mi.fail("lift:ELYTRA:no-start", 3);
        assertTrue(mi.failed(cand, 4));
        assertTrue(mi.failedNear(MeansKind.ELYTRA, cand.via(), MoveIntent.GOAL_SLACK, 4));
    }

    @Test
    void failureMemoryIsPerLandingCellNotPerMeans() {
        MoveIntent mi = new MoveIntent("s", 20, 100);
        mi.decide(GOAL, List.of(c(MeansKind.PEARL, 20, 40)), ZERO, 3, null, 0);
        mi.fail("miss", 1);
        assertTrue(mi.failed(c(MeansKind.PEARL, 20, 40), 2));
        assertFalse(mi.failed(c(MeansKind.PEARL, 25, 40), 2), "another bank is a different candidate");
    }

    @Test
    void unreachableIsReportedUpwardWithReasonAndStableSinceAndRateLimited() {
        List<Object[]> got = new ArrayList<>();
        MoveIntent.Listener l = (who, goal, reason, since) -> got.add(new Object[]{who, goal, reason, since});
        MoveIntent.subscribe(l);
        try {
            MoveIntent mi = new MoveIntent("s7", 20, 100);
            mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 0);
            mi.fail("watchdog", 5);
            MoveIntent.Decision d = mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 30);
            assertEquals(MoveIntent.Act.GIVE_UP, d.act());
            assertEquals(1, got.size());
            assertEquals("s7", got.get(0)[0]);
            assertEquals("watchdog", got.get(0)[2]);
            assertEquals(30L, got.get(0)[3]);
            assertEquals(Double.POSITIVE_INFINITY, mi.eta(GOAL, 31));
            // 同一目标 100 tick 内不重报；since 不随之后的 decide 变
            mi.decide(GOAL, List.of(), ZERO, 3, null, 60);
            assertEquals(1, got.size());
            mi.decide(GOAL, List.of(), ZERO, 3, null, 131);
            assertEquals(2, got.size());
            assertEquals(30L, got.get(1)[3]);
            assertEquals(30L, mi.unreachableSince());
            // 又有路了：清掉
            mi.decide(GOAL, List.of(c(MeansKind.PEARL, 20, 50)), ZERO, 3, null, 140);
            assertEquals(Long.MIN_VALUE, mi.unreachableSince());
        } finally {
            MoveIntent.unsubscribe(l);
        }
    }

    @Test
    void allInfeasibleWithoutAFailureSaysSo() {
        List<String> got = new ArrayList<>();
        MoveIntent.Listener l = (who, goal, reason, since) -> got.add(reason);
        MoveIntent.subscribe(l);
        try {
            MoveIntent mi = new MoveIntent("s");
            mi.decide(GOAL, List.of(Candidate.of(MeansKind.PEARL, GOAL, "t", 0).with(Features.NONE)), ZERO, 3, null, 0);
            new MoveIntent("s2").decide(GOAL, List.of(), ZERO, 3, null, 0);
            assertEquals(List.of("all-infeasible", "no-candidates"), got);
        } finally {
            MoveIntent.unsubscribe(l);
        }
    }

    @Test
    void etaCountsDownFromThePlanAndIsNaNForOtherGoals() {
        MoveIntent mi = new MoveIntent("s");
        mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 1000);
        assertEquals(60, mi.eta(GOAL, 1040), 1e-9);
        assertEquals(0, mi.eta(GOAL, 1200), 1e-9);
        assertTrue(Double.isNaN(mi.eta(new Vec3(-50, 64, 0), 1040)));
        assertEquals(60, mi.eta(new Vec3(21, 64, 1), 1040), 1e-9, "goal within slack is the same goal");
    }

    @Test
    void ringKeepsTheNewestEntriesAndExportsTickAlignedLines() {
        MoveIntent mi = new MoveIntent("s");
        for (int i = 0; i < MoveIntent.RING + 10; i++) mi.initiated(MoveIntent.Initiator.NAVIGATOR, MoveIntent.Act.SWITCH, "n" + i, i);
        assertEquals(MoveIntent.RING, mi.ring().size());
        assertEquals(10, mi.ring().getFirst().tick());
        mi.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 500);
        String last = mi.export().getLast();
        assertTrue(last.startsWith("t=500 by=M0 act=START chosen=WALK@20,64,0"), last);
        assertTrue(last.contains("cands=WALK@20,64,0:-100"), last);
    }

    @Test
    void windowsCountDistinctInitiatorsIncludingEmptyWindows() {
        MoveIntent mi = new MoveIntent("s");
        mi.startWindows(1000);
        mi.initiated(MoveIntent.Initiator.NAVIGATOR, MoveIntent.Act.START, "a", 1005);
        mi.initiated(MoveIntent.Initiator.NAVIGATOR, MoveIntent.Act.SWITCH, "b", 1050);       // 窗口 0：1 个发起者
        mi.initiated(MoveIntent.Initiator.EXECUTOR, MoveIntent.Act.SWITCH, "w", 1120);
        mi.initiated(MoveIntent.Initiator.FLIGHT_CHOICE, MoveIntent.Act.START, "f", 1130);     // 窗口 1：2 个
        mi.initiated(MoveIntent.Initiator.COMBAT_NAV, MoveIntent.Act.KEEP, "lazy", 1310);
        mi.initiated(MoveIntent.Initiator.NAVIGATOR, MoveIntent.Act.SWITCH, "s", 1320);        // 窗口 3：含 KEEP 2 个、不含 1 个
        var ws = new io.github.noncontextual.playerecho.MoveWindows();
        ws.add(mi.windows(1450));                                                              // 0..3 收齐，窗口 4 未满不收
        assertEquals(4, ws.windows);
        assertEquals(3, ws.active);
        assertEquals(2, ws.multi);
        assertEquals(1, ws.multiNoKeep);
        assertEquals(Integer.valueOf(1), ws.pairs.get("EXECUTOR+FLIGHT_CHOICE"));
        assertEquals(Integer.valueOf(1), ws.pairs.get("NAVIGATOR+COMBAT_NAV"));
        assertNull(ws.pairsNoKeep.get("NAVIGATOR+COMBAT_NAV"));
    }

    @Test
    void episodesMeasureActualAgainstPredictedT() {
        MoveIntent mi = new MoveIntent("s");
        Vec3 via = new Vec3(10.5, 64, 0.5);
        mi.chose(MeansFamily.WALK, MoveIntent.Initiator.NAVIGATOR, 40, via, 1.5, false, "p", 100, new Vec3(0, 64, 0));
        // 同族同终点的重找：同一段，不重开
        mi.chose(MeansFamily.WALK, MoveIntent.Initiator.NAVIGATOR, 30, via, 1.5, false, "p2", 120, new Vec3(5, 64, 0));
        mi.heartbeat(130, new Vec3(8, 64, 0));
        assertNotNull(mi.episode());
        mi.heartbeat(150, new Vec3(10, 64, 0.5));
        assertNull(mi.episode());
        MoveIntent.Closed c = mi.closed().getFirst();
        assertEquals("arrived", c.outcome());
        assertEquals(50, c.actual());
        assertEquals(40, c.e().predT(), 1e-9);
        // 换手段族：旧段记 switched
        mi.chose(MeansFamily.WALK, MoveIntent.Initiator.NAVIGATOR, 40, new Vec3(30, 64, 0), 1.5, false, "q", 200, new Vec3(10, 64, 0));
        mi.chose(MeansFamily.PEARL, MoveIntent.Initiator.PEARL_CROSSING, 25, new Vec3(30, 64, 0), 2.5, false, "x", 210, new Vec3(12, 64, 0));
        assertEquals("switched", mi.closed().get(1).outcome());
        // 超时：4×25 + 400
        mi.heartbeat(711, new Vec3(12, 64, 0));
        assertEquals("timeout", mi.closed().get(2).outcome());
        // 已经站在终点上：不开段
        mi.chose(MeansFamily.WALK, MoveIntent.Initiator.NAVIGATOR, 5, new Vec3(12, 64, 0), 1.5, false, "here", 800, new Vec3(12, 64, 0));
        assertNull(mi.episode());
    }

    static Candidate d(MeansKind k, double x, String detail, double T) {
        return Candidate.of(k, x < 0 ? null : new Vec3(x, 64, 0), detail, 0).with(new Features(T, 0, 0, 0));
    }

    @Test
    void preferPicksTheCheapestWithoutTouchingThePlanAndSkipsRejected() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        mi.commit(d(MeansKind.WALK, 20, "path", 100), GOAL, 0);
        Candidate walk = d(MeansKind.WALK, 20, "cmp-walk", 100), dig = d(MeansKind.DIG, 20, "cmp", 99);
        assertSame(dig, mi.prefer(List.of(walk, dig), ZERO, 1), "no threshold: 1 tick cheaper is enough to verify");
        assertEquals("path", mi.plan().chosen().detail(), "prefer does not change the plan");
        assertSame(walk, mi.prefer(List.of(walk, d(MeansKind.DIG, 20, "cmp", 100)), ZERO, 1), "ties stay with the first (walk)");
        mi.reject(dig, "lost", 10);
        assertSame(walk, mi.prefer(List.of(walk, dig), ZERO, 11));
        assertTrue(mi.failedNear(null, "cmp", new Vec3(21.5, 64.2, 0.5), 2, 50), "near the same goal on the same level");
        assertFalse(mi.failedNear(null, "cmp", new Vec3(20, 66, 0), 2, 50), "another level");
        assertFalse(mi.failedNear(null, "cmp", new Vec3(25, 64, 0), 2, 50), "beyond slack");
        assertFalse(mi.failedNear(null, "cmp-walk", new Vec3(20, 64, 0), 2, 50), "detail separates the memories");
        assertFalse(mi.failedNear(null, "cmp", new Vec3(20, 64, 0), 2, 210), "TTL 200 from tick 10");
    }

    @Test
    void verdictKeepsTheFollowedPathUnlessTheEditIsClearlyCheaper() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        mi.commit(d(MeansKind.WALK, 20, "path", 100), GOAL, 0);
        MoveIntent.Decision k = mi.decide(GOAL, List.of(d(MeansKind.WALK, 20, "cmp-walk", 100), d(MeansKind.DIG, 20, "cmp", 90)), ZERO, 2, null, 5);
        assertEquals(MoveIntent.Act.KEEP, k.act());
        assertEquals("cmp-walk", k.plan().chosen().detail());
        MoveIntent.Decision s = mi.decide(GOAL, List.of(d(MeansKind.WALK, 20, "cmp-walk", 100), d(MeansKind.DIG, 20, "cmp", 70)), ZERO, 2, null, 6);
        assertEquals(MoveIntent.Act.SWITCH, s.act());
        assertEquals("cmp", s.plan().chosen().detail());
    }

    /** BILI1207 B2-c：选路手段的失败按（手段，落点格）认，同一格换个候选名不算新的一条 */
    @Test
    void meansFailureIgnoresTheCandidateName() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        mi.commit(d(MeansKind.WIND_JUMP, 20, "goal", 50), GOAL, 0);
        mi.fail("miss", 5);
        assertTrue(mi.failedNear(MeansKind.WIND_JUMP, new Vec3(20.5, 64, 0.5), MoveIntent.GOAL_SLACK, 6), "ledge on the same cell");
        assertFalse(mi.failedNear(MeansKind.WALK, new Vec3(20.5, 64, 0.5), MoveIntent.GOAL_SLACK, 6), "another means");
        assertFalse(mi.failedNear(MeansKind.WIND_JUMP, new Vec3(20.5, 68, 0.5), MoveIntent.GOAL_SLACK, 6), "another layer");
    }

    @Test
    void directStuckIsATimeOnlyMemoryAndForgetClearsIt() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        mi.reject(d(MeansKind.WALK, -1, "direct", 0), "directStuck", 100, 40);
        assertTrue(mi.failedNear(MeansKind.WALK, "direct", null, 0, 139));
        assertFalse(mi.failedNear(MeansKind.WALK, "direct", null, 0, 140));
        assertFalse(mi.failedNear(MeansKind.WALK, "direct", GOAL, 99, 120), "a located query never matches the unlocated memory");
        mi.reject(d(MeansKind.WALK, -1, "direct", 0), "directStuck", 200, 40);
        mi.forget("direct");
        assertFalse(mi.failedNear(MeansKind.WALK, "direct", null, 0, 201));
    }

    @Test
    void unreachableHoldsTheSameGoalForTheTtlAndReportsOncePerTtl() {
        MoveIntent mi = new MoveIntent("s", 20, 200);
        List<String> got = new ArrayList<>();
        MoveIntent.Listener l = (who, goal, reason, since) -> got.add(who + " " + reason + " " + since);
        MoveIntent.subscribe(l);
        try {
            mi.commit(d(MeansKind.WALK, 20, "path", 100), GOAL, 0);
            assertEquals(MoveIntent.Act.GIVE_UP, mi.unreachable(GOAL, "NO_PATH", 50).act());
            assertNull(mi.plan());
            assertTrue(mi.holding(GOAL, 100));
            assertTrue(mi.holding(new Vec3(21, 64, 1), 100), "within GOAL_SLACK");
            assertFalse(mi.holding(new Vec3(30, 64, 0), 100), "another goal is a new decision");
            assertFalse(mi.holding(GOAL, 250), "TTL over: retry once");
            mi.unreachable(GOAL, "NO_PATH", 120);
            mi.unreachable(GOAL, "NO_PATH", 250);
            assertEquals(List.of("s NO_PATH 50", "s NO_PATH 50"), got, "rate-limited per TTL, since = first tick");
            assertEquals(Double.POSITIVE_INFINITY, mi.eta(GOAL, 260));
            mi.release();
            assertFalse(mi.holding(GOAL, 251));
        } finally {
            MoveIntent.unsubscribe(l);
        }
    }

    /** I2 */
    @Test
    void verifierRefusalsEnterFailureMemoryForVerifyTtl() {
        MoveIntent mi = new MoveIntent("s");
        List<Candidate> cs = List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 40));
        RouteScorer.Verifier noPearl = x -> x.kind() == MeansKind.PEARL ? RouteScorer.Verdict.no("no-bank") : RouteScorer.Verdict.ok(null);
        assertEquals(MeansKind.WALK, mi.decide(GOAL, cs, ZERO, 3, noPearl, 0).plan().chosen().kind());
        assertTrue(mi.failed(cs.get(1), 1), "refused pearl is in M0 failure memory");
        assertEquals(MeansKind.WALK, mi.decide(GOAL, cs, ZERO, 3, null, 5).plan().chosen().kind(), "not re-verified inside the TTL");
        assertFalse(mi.failed(cs.get(1), MoveIntent.VERIFY_TTL));
        assertTrue(mi.ring().stream().anyMatch(e -> "no-bank".equals(e.fail())));
    }

    /** I3 */
    @Test
    void everyTaggedDecisionEmitsOnceWithTheCallersLift() {
        List<Object[]> seen = new ArrayList<>();
        MoveIntent.DecisionListener l = (src, who, tick, cands, chosen, lift) -> seen.add(new Object[]{src, who, tick, cands, chosen, lift});
        MoveIntent.subscribe(l);
        try {
            MoveIntent.Lift lift = new MoveIntent.Lift(false, "idle", true, false);
            MoveIntent tagged = new MoveIntent("t", MoveIntent.Source.TRAVEL);
            tagged.decide(GOAL, List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 40)), ZERO, 3, null, 7, lift);
            assertEquals(1, seen.size());
            Object[] e = seen.getFirst();
            assertEquals(MoveIntent.Source.TRAVEL, e[0]);
            assertEquals("t", e[1]);
            assertEquals(7L, e[2]);
            @SuppressWarnings("unchecked") List<MoveIntent.Scored> sc = (List<MoveIntent.Scored>) e[3];
            assertEquals(List.of(-100.0, -40.0), sc.stream().map(MoveIntent.Scored::u).toList());
            assertEquals(MeansKind.PEARL, ((Candidate) e[4]).kind());
            assertSame(lift, e[5], "lift is forwarded, not rebuilt");
            new MoveIntent("u", MoveIntent.Source.DESCEND).choose(List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 8, lift);
            assertEquals(MoveIntent.Source.DESCEND, seen.get(1)[0]);
            new MoveIntent("shadow").decide(GOAL, List.of(c(MeansKind.WALK, 20, 100)), ZERO, 3, null, 9);
            assertEquals(2, seen.size(), "untagged intents (shadow / tests) do not emit");
            tagged.decide(GOAL, List.of(), ZERO, 3, null, 10, lift);
            assertNull(seen.get(2)[4], "give-up emits with no chosen candidate");
        } finally {
            MoveIntent.unsubscribe(l);
        }
    }

    /** I3 */
    @Test
    void aSubscriberDoesNotChangeTheDecision() {
        List<Candidate> cs = List.of(c(MeansKind.WALK, 20, 100), c(MeansKind.PEARL, 20, 85), c(MeansKind.ELYTRA, 20, 60));
        RouteScorer.Verifier v = x -> x.kind() == MeansKind.ELYTRA ? RouteScorer.Verdict.no("x") : RouteScorer.Verdict.ok(null);
        MoveIntent a = new MoveIntent("a", MoveIntent.Source.GROUND), b = new MoveIntent("b", MoveIntent.Source.GROUND);
        MoveIntent.Decision da = a.decide(GOAL, cs, ZERO, 3, v, 0, MoveIntent.Lift.NONE);
        MoveIntent.DecisionListener l = (src, who, tick, cands, chosen, lift) -> {};
        MoveIntent.subscribe(l);
        try {
            MoveIntent.Decision db = b.decide(GOAL, cs, ZERO, 3, v, 0, MoveIntent.Lift.NONE);
            assertEquals(da.act(), db.act());
            assertEquals(da.plan().chosen(), db.plan().chosen());
            assertEquals(a.failed(cs.get(2), 1), b.failed(cs.get(2), 1));
        } finally {
            MoveIntent.unsubscribe(l);
        }
    }

    /** I9 / W3-1 */
    @Test
    void goalSourcesMapToPurposesInOneTable() {
        assertEquals(Situation.FOLLOW, MoveIntent.purpose(Goals.Source.FOLLOW));
        assertEquals(Situation.FOLLOW, MoveIntent.purpose(Goals.Source.REGROUP));
        assertEquals(Situation.FOLLOW, MoveIntent.purpose(Goals.Source.STATION));
        assertEquals(Situation.FOLLOW, MoveIntent.purpose(Goals.Source.HOLD_CELL));
        assertEquals(RouteParams.keepWeight(Situation.FOLLOW), RouteParams.keepWeight(MoveIntent.purpose(Goals.Source.STATION)));
        assertEquals(Situation.CHASE, MoveIntent.purpose(Goals.Source.HUNT));
        assertEquals(Situation.CHASE, MoveIntent.purpose(Goals.Source.ATTACK));
        assertNull(MoveIntent.purpose(Goals.Source.PATROL));
        assertNull(MoveIntent.purpose(Goals.Source.TAKEOFF), "M0's own via is not a destination");
        assertNull(MoveIntent.purpose(null));
    }

    /** W3 R3 L1：跟随 / 集合瞄首领，驻扎 / 守格 / 追敌瞄终点本身 */
    @Test
    void followAndRegroupAimAtTheAnchor() {
        assertTrue(MoveIntent.aimsAtAnchor(Goals.Source.FOLLOW));
        assertTrue(MoveIntent.aimsAtAnchor(Goals.Source.REGROUP));
        for (Goals.Source s : new Goals.Source[]{Goals.Source.STATION, Goals.Source.HOLD_CELL, Goals.Source.STAND_CELL, Goals.Source.HUNT, Goals.Source.ATTACK, null})
            assertFalse(MoveIntent.aimsAtAnchor(s), String.valueOf(s));
    }

    /**
     * W3 R3 L1（ac_rfa_cave 录到的登记节拍：需要层隔 4–12 tick 登记一次，宿主每 4 tick 看一次）：两次登记之间终点不算消失，
     * 挖到洞口的计划跨决策 KEEP；登记停了 GOAL_LIVE 以后才算没终点
     */
    @Test
    void aCommittedPlanSurvivesGapsBetweenGoalRegistrations() {
        long[] reg = {610, 614, 626, 634, 646, 654, 666, 670, 678, 686};
        MoveIntent mi = new MoveIntent("s");
        Vec3 lip = new Vec3(65.5, 15, 40.5), goal = new Vec3(3.5, 1, 40.5);
        Candidate dig = Candidate.of(MeansKind.DIG, lip, "mouth", 2).with(new Features(157, 1, 0, 0));
        Candidate walk = Candidate.of(MeansKind.WALK, goal, "line", 0).with(new Features(265, 0, 0, 0));
        int r = 0, starts = 0;
        for (long t = 614; t <= 686 + MoveIntent.GOAL_LIVE; t += 4) {
            while (r + 1 < reg.length && reg[r + 1] <= t) r++;
            boolean live = MoveIntent.goalLive(reg[r], t);
            assertEquals(t - reg[r] <= MoveIntent.GOAL_LIVE, live);
            if (!live) {
                mi.arrived(t);
                continue;
            }
            if (t <= 690 && (t - 614) % 12 == 0 && mi.decide(goal, List.of(walk, dig), ZERO, 3, null, t).act() == MoveIntent.Act.START) starts++;
        }
        assertEquals(1, starts, "one START, then KEEP");
        assertFalse(MoveIntent.goalLive(686, 686 + MoveIntent.GOAL_LIVE + 1));
        assertFalse(MoveIntent.goalLive(Long.MIN_VALUE, 0));
    }

    /** K1a：FollowLift 准备/执行期间 navTo 暂停刷新，hold = true 时已登记的终点不过期，未登记仍为 false */
    @Test
    void goalStaysLiveWhileLiftPrepares() {
        long setAt = 984;
        long later = setAt + MoveIntent.GOAL_LIVE + 50;
        assertFalse(MoveIntent.goalLive(setAt, later, false));
        assertTrue(MoveIntent.goalLive(setAt, later, true));
        assertFalse(MoveIntent.goalLive(Long.MIN_VALUE, later, true));
    }

    /** O11 §2.8 / K1b：交战技能已认领身体时，M0 不为 ATTACK 终点做赶路决策；FOLLOW / HUNT 不受影响 */
    @Test
    void combatClaimSuppressesAttackPurposeOnly() {
        assertEquals(Situation.CHASE, MoveIntent.purpose(Goals.Source.ATTACK, false));
        assertNull(MoveIntent.purpose(Goals.Source.ATTACK, true));
        assertEquals(Situation.FOLLOW, MoveIntent.purpose(Goals.Source.FOLLOW, true));
        assertEquals(Situation.CHASE, MoveIntent.purpose(Goals.Source.HUNT, true));
        assertNull(MoveIntent.purpose(null, true));
    }

    /** climb_back §2 / C4 / K3：ColumnClimb 活跃段内不会飞的跟随兵由 ColumnClimb 整体管攀爬，M0 让出 */
    @Test
    void yieldsToActiveColumnClimbUnlessChasingOrWinged() {
        assertTrue(MoveIntent.yieldsToClimb(false, false, true));
        assertFalse(MoveIntent.yieldsToClimb(false, false, false));
        assertFalse(MoveIntent.yieldsToClimb(true, false, true));
        assertFalse(MoveIntent.yieldsToClimb(false, true, true));
    }
}
