package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 合成输入上的各手段估值：只验口径、可行性与单调性，不验拟合后的具体数 */
class MeansTest {
    /** 平地 y = 64，x ∈ [gapFrom, gapFrom + gap) 是虚空；webAt 列有网 */
    static Affordances.ColumnSource ground(int gapFrom, int gap, int webAt) {
        return (x, z, yRef) -> x >= gapFrom && x < gapFrom + gap ? Affordances.Column.VOID : Affordances.Column.at(64, false, x == webAt);
    }

    static Affordances aff(Vec3 from, Vec3 goal, Affordances.ColumnSource src) {
        return Affordances.scan(from, goal, 0, src, 3);
    }

    static RouteContext ctx(Vec3 from, Vec3 goal, Map<Stock.Item, Integer> n, boolean wings) {
        RouteContext c = new RouteContext();
        c.from = from;
        c.goal = goal;
        c.stock = Stock.of(n, wings);
        return c;
    }

    static Map<Stock.Item, Integer> full() {
        Map<Stock.Item, Integer> m = new EnumMap<>(Stock.Item.class);
        for (Stock.Item i : Stock.Item.values()) m.put(i, 16);
        m.put(Stock.Item.BLOCKS, 64);
        m.put(Stock.Item.BUCKET, 1);
        return m;
    }

    static Map<Stock.Item, Integer> without(Stock.Item i) {
        Map<Stock.Item, Integer> m = full();
        m.put(i, 0);
        return m;
    }

    @Test
    void affordancesFindGapLandingEdgeAndWeb() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(30.5, 64, 0.5);
        Affordances a = aff(from, goal, ground(10, 5, 20));
        assertEquals(1, a.gaps.size());
        assertEquals(5, a.gaps.getFirst().width());
        assertTrue(Double.isInfinite(a.gaps.getFirst().depth()));
        assertEquals(15.5, a.gaps.getFirst().far().x(), 1e-9);
        assertEquals(1, a.edges.size());
        assertEquals(1, a.webs.size());
        assertTrue(a.landings.stream().anyMatch(l -> l.at().x() == 15.5));
        assertTrue(a.landings.stream().anyMatch(l -> l.at().x() == 30.5), "last standable column on the line is a landing");
    }

    /** 9 格深的沟（底 y 55），对岸是悬出来的一层台面（x ≥ 13，台面 y 64、底下空着到沟底）；读列同 WorldColumns：从 yRef + 8 往下找第一个上面两格空的面 */
    @Test
    void affordancesKeepTheEdgeHeightAcrossAPitSoAnOverhangingBankIsFound() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(20.5, 64, 0.5);
        Affordances.ColumnSource src = (x, z, yRef) -> x < 3 ? Affordances.Column.at(64, false, false)
                : x < 13 || yRef + 8 < 65 ? Affordances.Column.at(55, false, false) : Affordances.Column.at(64, false, false);
        Affordances a = aff(from, goal, src);
        assertEquals(1, a.gaps.size());
        assertEquals(13.5, a.gaps.getFirst().far().x(), 1e-9);
        assertTrue(a.landings.stream().allMatch(l -> l.at().y() == 64), "landings on the bank top, not the pit floor under it: " + a.landings);
    }

    @Test
    void affordancesAreSharedPerRegionAndBudgeted() {
        Affordances.clear();
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(30.5, 64, 0.5);
        int[] reads = {0};
        Affordances.ColumnSource src = (x, z, y) -> {
            reads[0]++;
            return Affordances.Column.at(64, false, false);
        };
        Object world = "w";
        Affordances a = Affordances.ensure(world, 100, from, goal, src, 3);
        int first = reads[0];
        assertTrue(first > 0 && first <= Affordances.MAX_COLS + 1);
        // anyone in the same 16×16 region toward the same goal cell within PERIOD reuses it
        assertSame(a, Affordances.ensure(world, 105, from.add(new Vec3(5, 0, 3)), goal, src, 3));
        assertEquals(first, reads[0]);
        assertSame(a, Affordances.of(Affordances.Region.of(world, from, goal)));
        assertNotSame(a, Affordances.ensure(world, 100 + Affordances.PERIOD, from, goal, src, 3), "stale → rescan");
        assertNotSame(a, Affordances.ensure("other world", 105, from, goal, src, 3));
        for (int i = 0; i < Affordances.SCANS_PER_TICK; i++) Affordances.ensure(world, 500, new Vec3(100 + 32 * i, 64, 0), goal, src, 3);
        assertSame(Affordances.EMPTY, Affordances.ensure(world, 500, new Vec3(-500, 64, 0), goal, src, 3), "per-tick budget");
    }

    /**
     * AG1128 S-T2：①方块变了，覆盖那一列块的表 / 洞口当场作废（不等 PERIOD），别处的不动；②停服清表：换存档后 tick 从 0 起，
     * 不清的话上一局 tick 50000 的表在新局 tick 5 被当成「5 − 50000 ＜ PERIOD」的新表复用
     */
    @Test
    void affordancesDropOnBlockChangeAndOnStop() {
        Affordances.clear();
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(30.5, 64, 0.5);
        int[] reads = {0};
        Affordances.ColumnSource src = (x, z, y) -> {
            reads[0]++;
            return Affordances.Column.at(64, false, false);
        };
        Affordances a = Affordances.ensure("w", 100, from, goal, src, 3);
        Affordances.blockChanged("w", 200, 200, 101);
        Affordances.blockChanged("other", 20, 0, 101);
        assertSame(a, Affordances.ensure("w", 102, from, goal, src, 3), "a change outside the profile or in another world keeps the table");
        Affordances.blockChanged("w", 20, 0, 103);
        Affordances b = Affordances.ensure("w", 104, from, goal, src, 3);
        assertNotSame(a, b, "a change on the profile drops the table at once");
        assertSame(b, Affordances.ensure("w", 105, from, goal, src, 3), "the rescan made after the change stays valid");

        RouteContext.Mouth m = new RouteContext.Mouth(new Vec3(2.5, 15, 0.5), new Vec3(3.5, 15, 0.5), List.of("stone"), 14);
        int[] calls = {0};
        Affordances.MouthSource ms = (x, y, z, f) -> {
            calls[0]++;
            return List.of(m);
        };
        Affordances.mouths("w", 300, new Vec3(0.5, 15, 0.5), ms, 3);
        Affordances.blockChanged("w", 3, 0, 301);
        Affordances.mouths("w", 302, new Vec3(0.5, 15, 0.5), ms, 3);
        assertEquals(2, calls[0], "a change next to the cell drops its mouths");

        Affordances old = Affordances.ensure("w", 50_000, new Vec3(500.5, 64, 0.5), new Vec3(530.5, 64, 0.5), src, 3);
        Affordances.clear();
        assertSame(Affordances.EMPTY, Affordances.of(Affordances.Region.of("w", new Vec3(500.5, 64, 0.5), new Vec3(530.5, 64, 0.5))), "stop clears the tables");
        assertNotSame(old, Affordances.ensure("w", 5, new Vec3(500.5, 64, 0.5), new Vec3(530.5, 64, 0.5), src, 3), "next server's tick 5 scans afresh");
        Affordances.clear();
    }

    @Test
    void primitivesAreTheOnlyTimeSourceAndTierSlowsThem() {
        RouteContext lo = new RouteContext();
        lo.tiers = new RouteContext.Tiers(0, 0, 0, 0, 0, 0);
        assertEquals(10 * Moves.SPRINT, Primitives.time(Primitives.Prim.SPRINT, 10, null), 1e-9);
        assertTrue(Primitives.time(Primitives.Prim.PLACE_BRIDGE, 3, lo) > Primitives.time(Primitives.Prim.PLACE_BRIDGE, 3, null));
        assertEquals(Ballistics.windJumpPeak(1), Primitives.windPeak(1));
        Vec3 o = new Vec3(0, 64, 0);
        double exact = Primitives.pearlFlight(o, 0, new Vec3(20, 64, 0), true), table = Primitives.pearlFlight(o, 0, new Vec3(20, 64, 0), false);
        assertTrue(Double.isFinite(exact) && Math.abs(exact - table) < 3, exact + " vs " + table);
        assertTrue(Double.isInfinite(Primitives.pearlFlight(o, 0, new Vec3(200, 64, 0), true)), "out of reach");
    }

    @Test
    void walkUsesPathTicksElseLineAndIsOffWithoutRoad() {
        RouteContext c = ctx(new Vec3(0, 64, 0), new Vec3(20, 64, 0), full(), false);
        Walk w = new Walk();
        Candidate cand = w.propose(Affordances.EMPTY, c).getFirst();
        assertEquals(20 * Moves.SPRINT * Tuning.get().m("walkDetour"), w.estimate(cand, c).T(), 1e-9);
        c.walkTicks = 70;
        assertEquals(70, w.estimate(cand, c).T(), 1e-9);
        c.noRoad = true;
        assertTrue(w.propose(Affordances.EMPTY, c).isEmpty());
    }

    @Test
    void editPathUsesPlacePrimitivesAndBlockCountIsHardFeasibility() {
        Vec3 from = new Vec3(0, 64, 0), goal = new Vec3(20, 64, 0);
        RouteContext c = ctx(from, goal, full(), false);
        c.edit = new RouteContext.EditPlan(50, 4, 2, 0, 3);
        EditPath m = new EditPath();
        Candidate cand = m.propose(Affordances.EMPTY, c).getFirst();
        Features f = m.estimate(cand, c);
        assertEquals(50 + Primitives.time(Primitives.Prim.PLACE_BRIDGE, 4, c) + Primitives.time(Primitives.Prim.PLACE_PILLAR, 2, c), f.T(), 1e-9);
        assertEquals(6, f.items());
        assertEquals(Tuning.get().risk(MeansKind.EDIT_PATH, 3, 3), f.R(), 1e-12);
        Map<Stock.Item, Integer> five = full();
        five.put(Stock.Item.BLOCKS, 5);
        RouteContext few = ctx(from, goal, five, false);
        few.edit = c.edit;
        assertFalse(m.estimate(cand, few).feasible(), "6 blocks needed, 5 held");
        RouteContext g = ctx(new Vec3(0.5, 64, 0.5), new Vec3(30.5, 64, 0.5), full(), false);
        List<Candidate> gaps = m.propose(aff(g.from, g.goal, ground(10, 5, -1)), g);
        assertEquals(1, gaps.size());
        assertEquals(5, gaps.getFirst().span());
        RouteContext lo = ctx(g.from, g.goal, full(), false);
        lo.tiers = new RouteContext.Tiers(0, 0, 0, 0, 0, 0);
        assertTrue(m.estimate(gaps.getFirst(), lo).T() > m.estimate(gaps.getFirst(), g).T(), "low tier slower");
        assertTrue(m.estimate(gaps.getFirst(), lo).R() > m.estimate(gaps.getFirst(), g).R(), "low tier riskier");
    }

    @Test
    void pearlLandsOnFarBankWithKeepCostAndVerifies() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(30.5, 64, 0.5);
        Affordances a = aff(from, goal, ground(10, 8, -1));
        RouteContext c = ctx(from, goal, full(), false);
        c.situation = Situation.FOLLOW;
        Pearl m = new Pearl();
        Candidate cand = m.propose(a, c).stream().filter(x -> x.via().x() == 18.5).findFirst().orElseThrow();
        Features f = m.estimate(cand, c);
        assertTrue(f.T() > Primitives.time(Primitives.Prim.AIM, 1, c) && f.T() < 120, "aim + flight + walk " + f.T());
        assertTrue(f.R() >= 5 * Tuning.get().m("hpTicks"), "5 HP landing damage");
        assertEquals(Tuning.get().keep(c, 1), f.keep(), 1e-12);
        assertTrue(m.propose(a, c).stream().noneMatch(x -> x.via().x() > 10 && x.via().x() < 18), "no landing in the void");
        // W3-5：落点区建在离候选 1 格的地方，T 按那里的实际弹道 + 剩余走路重算；够不着为 NONE
        Candidate est = cand.with(f);
        Features near = m.check(est, cand.via(), c, a), moved = m.check(est, new Vec3(19.5, 64, 0.5), c, a);
        assertTrue(near.feasible() && Math.abs(near.T() - f.T()) < 3, "same landing: real arc ≈ table " + near.T() + " vs " + f.T());
        double arc = Primitives.pearlFlight(Primitives.Release.standing(from, 0), new Vec3(19.5, 64, 0.5), 0).ticks();
        assertEquals(f.T() - Primitives.pearlFlight(from, 0, cand.via(), false) - Primitives.walkRest(cand.via(), goal, c) + arc + Primitives.walkRest(new Vec3(19.5, 64, 0.5), goal, c),
                moved.T(), 1e-9);
        assertEquals(f.R(), moved.R(), 1e-12);
        assertFalse(m.check(est, new Vec3(200.5, 64, 0.5), c, a).feasible(), "out of reach");
        assertTrue(m.propose(a, ctx(from, goal, without(Stock.Item.PEARL), false)).isEmpty());
    }

    @Test
    void windPearlReleasesAtTheApexAndReachesFartherThanAGroundPearl() {
        // owner #12 d150: wind jump, pearl from ~9 blocks up, lands 55–90 blocks on
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(40.5, 64, 0.5);
        Affordances a = aff(from, goal, (x, z, y) -> Affordances.Column.at(64, false, false));
        RouteContext c = ctx(from, goal, full(), false);
        Candidate air = new WindPearl().propose(a, c).getFirst();
        double groundReach = new Pearl().propose(a, c).stream().mapToDouble(Candidate::span).max().orElse(0);
        assertTrue(air.span() >= groundReach, "apex release " + air.span() + " vs ground " + groundReach);
        Features f = new WindPearl().estimate(air, c);
        assertTrue(f.feasible());
        assertEquals(2, f.items());
        assertEquals(Tuning.get().keep(c, 1), f.keep(), 1e-12, "normal pearl keep, no extra surcharge");
        assertTrue(new WindPearl().propose(a, ctx(from, goal, without(Stock.Item.WIND), false)).isEmpty());
        assertEquals(MeansFamily.PEARL, air.family());
    }

    @Test
    void elytraTimeGrowsSlowerThanWalkingSoDistanceFavoursFlight() {
        Elytra e = new Elytra();
        Walk w = new Walk();
        double[] gain = new double[3];
        int[] dist = {40, 80, 150};
        for (int i = 0; i < 3; i++) {
            RouteContext c = ctx(new Vec3(0, 64, 0), new Vec3(dist[i], 64, 0), full(), true);
            gain[i] = w.estimate(w.propose(Affordances.EMPTY, c).getFirst(), c).T() - e.estimate(e.propose(Affordances.EMPTY, c).getFirst(), c).T();
        }
        assertTrue(gain[0] < gain[1] && gain[1] < gain[2], "§9.4: farther → flight relatively better");
        // 11-21：常规航线从 40 格起出（更近的只出短程跳 / 近处高台爬升，Elytra 的航线形状分界）；平地 20 格没有起飞沿 = 不出鞘翅候选
        assertTrue(e.propose(Affordances.EMPTY, ctx(new Vec3(0, 64, 0), new Vec3(20, 64, 0), full(), true)).isEmpty());
        Map<Stock.Item, Integer> one = full();
        one.put(Stock.Item.ROCKET, 1);
        RouteContext far = ctx(new Vec3(0, 64, 0), new Vec3(150, 64, 0), one, true);
        assertFalse(e.estimate(e.propose(Affordances.EMPTY, far).getFirst(), far).feasible(), "150 blocks needs 4 rockets");
        assertTrue(e.propose(Affordances.EMPTY, ctx(new Vec3(0, 64, 0), new Vec3(50, 64, 0), full(), false)).isEmpty(), "no wings");
        RouteContext noRoute = ctx(new Vec3(0, 64, 0), new Vec3(50, 64, 0), full(), true);
        noRoute.flightRoute = false;
        assertFalse(e.verify(e.propose(Affordances.EMPTY, noRoute).getFirst(), noRoute, Affordances.EMPTY));
    }

    @Test
    void glidesNeedWingsAndEdgeGlideCostsNoCharge() {
        Affordances.ColumnSource cliff = (x, z, y) -> Affordances.Column.at(x >= 3 ? 54 : 64, false, false);
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(40.5, 54, 0.5);
        Affordances a = aff(from, goal, cliff);
        RouteContext c = ctx(from, goal, full(), true);
        List<Candidate> cs = new WindGlide().propose(a, c);
        Candidate edge = cs.stream().filter(x -> x.detail().equals("edge")).findFirst().orElseThrow();
        assertEquals(0, new WindGlide().estimate(edge, c).items());
        Candidate wind = cs.stream().filter(x -> x.detail().equals("wind")).findFirst().orElseThrow();
        assertEquals(1, new WindGlide().estimate(wind, c).items());
        assertTrue(new WindGlide().propose(a, ctx(from, goal, full(), false)).isEmpty());
        // W4T-L2 / W4T-L7b (ac_w4t_wind_up, docs/waves/W4.md): windThrow tier 3 glides up +10 at 5 blocks; the old wing-open cap (AC-HOTBAR-1 11-21) is void
        Vec3 low = new Vec3(0.5, 54, 0.5), up = new Vec3(5.5, 64, 0.5);
        RouteContext upCtx = ctx(low, up, full(), true);
        Candidate upWind = new WindGlide().propose(aff(low, up, cliff), upCtx).stream().filter(x -> x.detail().equals("wind")).findFirst().orElseThrow();
        assertTrue(Double.isFinite(new WindGlide().estimate(upWind, upCtx).T()));
        // flat 30 blocks: pillar ceil(30 / 8) = 4 then glide
        RouteContext flat = ctx(new Vec3(0, 64, 0), new Vec3(30, 64, 0), full(), true);
        Candidate p = new BuildGlide().propose(Affordances.EMPTY, flat).getFirst();
        assertEquals(4, p.span());
        assertEquals(4, new BuildGlide().estimate(p, flat).items());
    }

    /** 平地 y = 64，x ∈ [lo, hi] 是高 top 的台（z 不限） */
    static Affordances.ColumnSource deck(int lo, int hi, double top) {
        return (x, z, yRef) -> Affordances.Column.at(x >= lo && x <= hi ? top : 64, false, false);
    }

    @Test
    void windJumpOnlyWithinTheLiftGate() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(2.5, 69, 0.5);
        RouteContext near = ctx(from, goal, full(), false);
        WindJump m = new WindJump();
        Candidate c = m.propose(aff(from, goal, deck(2, 4, 69)), near).getFirst();
        assertEquals(Primitives.time(Primitives.Prim.WIND_JUMP, 1, near), m.estimate(c, near).T(), 1e-9);
        Vec3 high = new Vec3(2.5, 74, 0.5);
        assertTrue(m.propose(aff(from, high, deck(2, 4, 74)), ctx(from, high, full(), false)).isEmpty(), "10 high > WIND_DY");
    }

    /** BILI1207 B2-a：落点那一层没有可站、没被占的格 = 落不上去，不出候选；台面有空格落到空格 */
    @Test
    void windJumpLandsOnAFreeCellOfTheGoalLayer() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(2.5, 68, 0.5);
        WindJump m = new WindJump();
        RouteContext pillar = ctx(from, goal, full(), false);
        pillar.bodies = List.of(new Vec3(2.4, 68, 0.6));
        assertTrue(m.propose(aff(from, goal, deck(2, 2, 68)), pillar).isEmpty(), "1x1 pillar top is taken");
        RouteContext free = ctx(from, goal, full(), false);
        assertEquals(new Vec3(2.5, 68, 0.5), m.propose(aff(from, goal, deck(2, 2, 68)), free).getFirst().via(), "empty pillar top");
        Vec3 far = new Vec3(3.5, 68, 0.5);
        RouteContext deck = ctx(from, far, full(), false);
        deck.bodies = List.of(far);
        assertEquals(new Vec3(2.5, 68, 0.5), m.propose(aff(from, far, deck(1, 3, 68)), deck).getFirst().via(), "next free cell on the deck");
        Vec3 onTop = new Vec3(1.5, 68, 0.5);
        assertTrue(m.propose(aff(from, far, deck(1, 3, 68)), ctx(onTop, far, full(), false)).isEmpty(), "already on the deck: a shared table's ledge is below the feet");
    }

    @Test
    void bucketDescendsLedgesAndClearsWebs() {
        Affordances.ColumnSource pit = (x, z, y) -> Affordances.Column.at(x >= 5 ? 50 : 64, false, x == 8);
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(12.5, 50, 0.5);
        Affordances a = aff(from, goal, pit);
        RouteContext c = ctx(from, goal, full(), false);
        WaterBucket m = new WaterBucket();
        List<Candidate> cs = m.propose(a, c);
        Candidate d = cs.stream().filter(x -> x.detail().equals("descend")).findFirst().orElseThrow();
        Features f = m.estimate(d, c);
        assertEquals(14, d.span(), 1e-9);
        assertTrue(f.R() > 0 && f.R() < 14 * Tuning.get().m("hpTicks"), "only the miss chance of the fall");
        assertTrue(cs.stream().anyMatch(x -> x.detail().equals("web")));
        assertTrue(m.propose(a, ctx(from, goal, without(Stock.Item.BUCKET), false)).isEmpty());
    }

    @Test
    void digUsesTheDigLineEstimateAndWebCut() {
        RouteContext c = ctx(new Vec3(0.5, 64, 0.5), new Vec3(20.5, 64, 0.5), full(), false);
        Dig m = new Dig();
        assertTrue(m.propose(Affordances.EMPTY, c).isEmpty());
        c.digTicks = 90;
        assertEquals(90, m.estimate(m.propose(Affordances.EMPTY, c).getFirst(), c).T(), 1e-9);
        assertTrue(m.propose(aff(c.from, c.goal, ground(100, 0, 8)), c).stream().anyMatch(x -> x.detail().equals("web")));
    }

    @Test
    void allMeansOnAGapWithALongDetourDoNotWalkAndYieldToCombat() {
        Vec3 from = new Vec3(0.5, 64, 0.5), goal = new Vec3(20.5, 64, 0.5);
        Affordances a = aff(from, goal, ground(6, 8, -1));
        RouteContext c = ctx(from, goal, full(), false);
        c.walkTicks = 400;
        List<Candidate> cs = RouteScorer.candidates(a, c);
        assertTrue(cs.stream().anyMatch(x -> x.kind() == MeansKind.PEARL));
        assertTrue(cs.stream().anyMatch(x -> x.kind() == MeansKind.EDIT_PATH));
        assertTrue(cs.stream().allMatch(x -> x.status() != Candidate.Status.FEASIBLE), "nothing verified before choose");
        Tuning t = Tuning.get();
        RouteScorer.Choice ch = RouteScorer.choose(cs, RouteScorer.Offsets.population(t), t.kPerFamily(), RouteScorer.verifier(c, a));
        assertNotEquals(MeansKind.WALK, ch.chosen().kind());
        assertEquals(Candidate.Status.FEASIBLE, ch.chosen().status());
        assertTrue(new Pearl().shouldCancel(ch.chosen(), MotionFact.UNKNOWN, true));
        assertFalse(new Pearl().shouldCancel(ch.chosen(), MotionFact.UNKNOWN, false));
    }

    /** W3 I1：洞里往山里扫，SOLID 列不出沿 / 沟 / 落点（旧口径读成虚空：脚前一格就是无底沟） */
    @Test
    void solidColumnsEmitNoEdgeGapOrLanding() {
        Vec3 from = new Vec3(0.5, 15, 0.5), goal = new Vec3(40.5, 15, 0.5);
        Affordances a = aff(from, goal, (x, z, y) -> x <= 0 ? Affordances.Column.at(15, false, false) : x < 30 ? Affordances.Column.SOLID : Affordances.Column.at(15, false, false));
        assertTrue(a.edges.isEmpty() && a.gaps.isEmpty(), a.toString());
        assertTrue(a.landings.stream().allMatch(l -> l.at().x() >= 30), "landings only on standable columns");
        assertTrue(new Pearl().propose(a, ctx(from, goal, full(), false)).stream().allMatch(c -> c.via().x() >= 30));
        // 同一剖面换成 VOID：照旧是沟
        Affordances v = aff(from, goal, (x, z, y) -> x <= 0 || x >= 30 ? Affordances.Column.at(15, false, false) : Affordances.Column.VOID);
        assertEquals(1, v.gaps.size());
    }

    /** W3-4：洞口按格共享（同一格不重扫）、占全服扫描额度；有不用挖的方向就不出洞口 */
    @Test
    void mouthsAreSharedPerCellAndBudgeted() {
        Affordances.clear();
        Object world = new Object();
        int[] calls = {0};
        RouteContext.Mouth m = new RouteContext.Mouth(new Vec3(2.5, 15, 0.5), new Vec3(3.5, 15, 0.5), List.of("stone", "stone"), 14);
        Affordances.MouthSource src = (x, y, z, fall) -> {
            calls[0]++;
            return List.of(m);
        };
        assertEquals(List.of(m), Affordances.mouths(world, 100, new Vec3(0.2, 15, 0.7), src, 3));
        assertEquals(List.of(m), Affordances.mouths(world, 105, new Vec3(0.8, 15, 0.1), src, 3), "same cell, another soldier");
        assertEquals(1, calls[0]);
        Affordances.mouths(world, 100 + Affordances.MOUTH_TTL, new Vec3(0.5, 15, 0.5), src, 3);
        assertEquals(2, calls[0], "stale → rescan");
        for (int i = 0; i < Affordances.SCANS_PER_TICK; i++) Affordances.mouths(world, 900, new Vec3(10 + i, 15, 0.5), src, 3);
        assertTrue(Affordances.mouths(world, 900, new Vec3(50, 15, 0.5), src, 3).isEmpty(), "per-tick budget shared with the column scans");
        RouteContext.Mouth open = new RouteContext.Mouth(new Vec3(0.5, 15, 1.5), new Vec3(0.5, 15, 2.5), List.of(), 14);
        assertTrue(Affordances.mouths(world, 1000, new Vec3(70, 15, 0.5), (x, y, z, f) -> List.of(m, open), 3).isEmpty(), "an open way out: the edges cover it");
        Affordances.clear();
    }

    /** W3-4：挖到洞口的 T = Σ每块用时 + 块数 × breakPenalty × digVsDetour；没有硬度门、没有烟花档门；挖不动不可行 */
    @Test
    void mouthDigCostIsPerBlockTimeAndHabitPenalty() {
        Vec3 from = new Vec3(0.5, 15, 0.5), goal = new Vec3(-40.5, 15, 0.5);
        RouteContext c = ctx(from, goal, full(), true);
        c.mouths = List.of(new RouteContext.Mouth(new Vec3(3.5, 15, 0.5), new Vec3(4.5, 15, 0.5), List.of("stone", "stone", "obsidian", "obsidian"), 14));
        c.breakTicks = b -> b.equals("obsidian") ? 190 : 2;
        c.tiers = new RouteContext.Tiers(3, 3, 3, 3, 0, 3);
        Dig d = new Dig();
        Candidate cand = d.propose(Affordances.EMPTY, c).stream().filter(x -> Dig.MOUTH.equals(x.detail())).findFirst().orElseThrow();
        Features f = d.estimate(cand, c);
        assertTrue(f.feasible(), "obsidian and firework tier 0 are costs, not gates");
        c.digVsDetour = 2;
        double pen = RouteParams.get().breakPenalty();
        assertEquals(4 * pen, d.estimate(cand, c).T() - f.T(), 1e-9, "penalty × blocks × digVsDetour");
        c.digVsDetour = 1;
        c.breakTicks = b -> 2;
        assertEquals(2 * 188, f.T() - d.estimate(cand, c).T(), 1e-9, "Σ per-block dig time");
        RouteContext top = ctx(from, goal, full(), true);
        top.mouths = c.mouths;
        top.breakTicks = c.breakTicks;
        assertTrue(d.estimate(cand, top).R() < d.estimate(cand, c).R(), "firework tier goes into risk");
        c.breakTicks = b -> b.equals("obsidian") ? Integer.MAX_VALUE : 2;
        assertFalse(d.estimate(cand, c).feasible(), "undiggable");
    }
    /** W3 R3 L2：洞口只出在下一次决策接得上的飞法上——不到常规航线距离时出口要朝目标（剖面第 1 列就是出口，短程跳 / 沿口滑才有那条沿）；够常规航线距离时竖直起飞，方向不论 */
    @Test
    void mouthFlightNeedsAFollowUpShape() {
        Vec3 from = new Vec3(0.5, 15, 0.5);
        Dig d = new Dig();
        RouteContext.Mouth away = new RouteContext.Mouth(new Vec3(2.5, 15, 0.5), new Vec3(3.5, 15, 0.5), List.of("stone", "stone"), 14);
        RouteContext.Mouth toward = new RouteContext.Mouth(new Vec3(-1.5, 15, 0.5), new Vec3(-2.5, 15, 0.5), List.of("stone", "stone"), 14);
        for (double gx : new double[]{-20.5, -60.5}) {
            RouteContext c = ctx(from, new Vec3(gx, 15, 0.5), full(), true);
            c.mouths = List.of(away, toward);
            c.breakTicks = b -> 2;
            List<Candidate> cs = d.propose(Affordances.EMPTY, c).stream().filter(x -> Dig.MOUTH.equals(x.detail())).toList();
            assertEquals(2, cs.size());
            Features fa = d.estimate(cs.stream().filter(x -> x.via().equals(away.lip())).findFirst().orElseThrow(), c);
            Features ft = d.estimate(cs.stream().filter(x -> x.via().equals(toward.lip())).findFirst().orElseThrow(), c);
            assertTrue(ft.feasible(), "exit toward the goal");
            assertEquals(gx < -40, fa.feasible(), "exit away from the goal: only a direct flight (≥ HOP_MAX) follows");
        }
        assertTrue(Affordances.firstColumn(new Vec3(0.5, 15, 0.5), new Vec3(10.5, 15, 3.5), new Vec3(1.5, 15, 0.5)));
        assertFalse(Affordances.firstColumn(new Vec3(0.5, 15, 0.5), new Vec3(10.5, 15, 9.5), new Vec3(1.5, 15, 0.5)), "diagonal line: first column is the corner cell");
    }
}
