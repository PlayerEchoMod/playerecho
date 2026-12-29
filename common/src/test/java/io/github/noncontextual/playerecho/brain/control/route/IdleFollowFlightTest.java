package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * W5R-I1 / W5R-I2（docs/waves/W5.md；数据在本机 data/20261123_w5_play4）：Dusk 闲置期每 ~9 s 风弹起飞飞回首领的死循环。
 * 首领静止在 (-126.35, 73, -2368.43)，Dusk 的跟随站位 slot=38 在 (-135.69, 73, -2365.40)，离首领 9.8 格；身上鞘翅 + 风弹。
 */
class IdleFollowFlightTest {
    static final Vec3 LEADER = new Vec3(-126.35, 73, -2368.43), SLOT = new Vec3(-135.69, 73, -2365.40);
    static final double Y = 73;

    static Map<Stock.Item, Integer> kit() {
        Map<Stock.Item, Integer> m = new EnumMap<>(Stock.Item.class);
        for (Stock.Item i : Stock.Item.values()) m.put(i, 0);
        m.put(Stock.Item.WIND, 16);
        m.put(Stock.Item.ROCKET, 14);
        return m;
    }

    /** SoldierHost.liftView 同一口径：M0 的这趟终点 */
    static Vec3 dest(Vec3 from) {
        return MoveIntent.anchorTrip(Goals.Source.FOLLOW, LEADER, SLOT, from) ? LEADER : SLOT;
    }

    /** 平地上这一趟的打分选择（地面没有现成的路：walkTicks = NaN，TravelIntent 直线走时同样如此） */
    static List<Candidate> candidates(Vec3 from, Map<Stock.Item, Integer> stock) {
        Vec3 goal = dest(from);
        RouteContext c = new RouteContext();
        c.from = from;
        c.goal = goal;
        c.stock = Stock.of(stock, true);
        c.situation = Situation.FOLLOW;
        Affordances a = Affordances.scan(from, goal, 0, (x, z, yRef) -> Affordances.Column.at(Y, false, false), 3);
        return RouteScorer.candidates(a, c);
    }

    static Candidate choose(Vec3 from) {
        return choose(candidates(from, kit()));
    }

    static Candidate choose(List<Candidate> cs) {
        Tuning t = Tuning.get();
        return RouteScorer.choose(cs, RouteScorer.Offsets.population(t), t.kPerFamily(), null).chosen();
    }

    static Vec3 lerp(Vec3 a, Vec3 b, double f) {
        return a.add(b.sub(a).scale(f));
    }

    @Test
    void walkingOutToTheSlotAndStandingOnItNeverFliesBackToTheLeader() {
        assertEquals(9.8, LEADER.sub(SLOT).horizontalLength(), 0.05);
        for (double f = 0; f <= 1.0001; f += 0.05) {
            Vec3 at = lerp(LEADER, SLOT, f);
            assertFalse(MoveIntent.anchorTrip(Goals.Source.FOLLOW, LEADER, SLOT, at), "step " + f);
            Candidate ch = choose(at);
            assertNotNull(ch);
            // 这一趟的终点是站位：选不选飞由效用定（离站位 ≥ minSpan 时可能滑过去），但不会朝身后的首领飞
            assertEquals(SLOT, ch.via(), "step " + f + " chose " + ch);
            if (at.sub(SLOT).horizontalLength() < io.github.noncontextual.playerecho.brain.control.route.WindGlide.minSpan(0))
                assertNotEquals(MeansFamily.ELYTRA, ch.family(), "step " + f + " chose " + ch);
        }
        // 已经站在站位上（录像里起飞的那一刻，站位外 0.1 格）
        Vec3 settled = new Vec3(-135.8, Y, -2365.2);
        assertEquals(SLOT, dest(settled));
        assertEquals(MeansKind.WALK, choose(settled).kind());
    }

    @Test
    void farFromTheLeaderStillGlidesToTheLeader() {
        // 首领远离 30 格（往站位那一侧走出去 30 格，以及站位的对侧 30 格）
        Vec3 west = new Vec3(LEADER.x() - 30, Y, LEADER.z()), east = new Vec3(LEADER.x() + 30, Y, LEADER.z());
        for (Vec3 from : new Vec3[]{west, east}) {
            assertTrue(MoveIntent.anchorTrip(Goals.Source.FOLLOW, LEADER, SLOT, from));
            assertEquals(LEADER, dest(from));
            // DIRECTROUTE1228
            var stock = kit();
            var options = candidates(from, stock);
            var wind = options.stream().filter(x -> x.kind() == MeansKind.WIND_GLIDE && "wind".equals(x.detail())).findFirst().orElseThrow();
            var direct = options.stream().filter(x -> x.kind() == MeansKind.ELYTRA && "direct".equals(x.detail())).findFirst().orElseThrow();
            assertTrue(wind.features().feasible() && direct.features().feasible());
            assertEquals(LEADER, wind.via());
            assertEquals(LEADER, direct.via());
            Candidate ch = choose(options);
            assertNotNull(ch);
            var offset = RouteScorer.Offsets.population(Tuning.get());
            assertEquals(Math.max(RouteScorer.utility(wind, offset), RouteScorer.utility(direct, offset)), RouteScorer.utility(ch, offset), 1e-9);
            assertEquals(LEADER, ch.via());

            stock.remove(Stock.Item.ROCKET);
            Candidate glide = choose(candidates(from, stock));
            assertNotNull(glide);
            assertEquals(MeansKind.WIND_GLIDE, glide.kind());
            assertEquals("wind", glide.detail());
            assertEquals(LEADER, glide.via());
        }
    }

    @Test
    void onlyFollowAndRegroupTripsUseTheAnchor() {
        Vec3 far = new Vec3(LEADER.x() + 30, Y, LEADER.z());
        assertTrue(MoveIntent.anchorTrip(Goals.Source.REGROUP, LEADER, SLOT, far));
        assertFalse(MoveIntent.anchorTrip(Goals.Source.STATION, LEADER, SLOT, far));
        assertFalse(MoveIntent.anchorTrip(Goals.Source.FOLLOW, null, SLOT, far));
    }

    @Test
    void aSettledFollowerHasNoFollowTrip() {
        assertFalse(MoveIntent.followLive(false, false), "arrived (move=false) and no lift wanted");
        assertTrue(MoveIntent.followLive(true, false));
        assertTrue(MoveIntent.followLive(false, true), "station on an unreachable high place still lifts");
    }

    /** 宿主接线：终点按 anchorTrip 定（起飞中不改），到站后（followLive 为假、没在飞）跟随终点不进 M0 */
    @Test
    void hostWiresBothJudgements() throws Exception {
        String shadow = Files.readString(java.nio.file.Path.of("common/src/main/java/io/github/noncontextual/playerecho/unit/FlightIntake.java")).replace("host.", "");
        assertTrue(shadow.contains("if (!mace.lift.active()) m0Anchor = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.anchorTrip(goal.source(), leader, goal.at(), s.self.pos);"));
        assertTrue(shadow.contains("MoveIntent.aimsAtAnchor(goal.source()) && !followOn && !mace.lift.active()) goal = null;"));
        assertTrue(shadow.contains("boolean followOn = order != null && io.github.noncontextual.playerecho.brain.control.route.MoveIntent.followLive(order.move(), cmd.wantsLift());"));
        assertFalse(shadow.contains("aimsAtAnchor(goal.source()) && leader != null ? leader : goal.at()"), "the unconditional anchor substitution is gone");
    }
}
