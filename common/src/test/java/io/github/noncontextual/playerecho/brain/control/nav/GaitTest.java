package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 步态习惯（docs/NAVIGATION.md §5.1）：半马尔可夫链的驻留分布与情境切换、起跳 / 追击 / 近远 / 留暴击的概率模型、起跳安全检查（含撞头跳的 LOW）、
 * 撞头跳的运动学（1.21.11 常数）、人群分布
 */
class GaitTest {
    /** critRelease 同一 tick 只掷一次：测试里每次调用用新的 tick */
    static long tick;
    static final Gait.Params P = Gait.Params.parse(ContentRegistry.get().skill("gait").json);
    static final Gait.Jump GOOD = new Gait.Jump(Gait.Clearance.OPEN, 6, 0);

    static HabitView habit(Map<String, Object> extra) {
        Map<String, Object> m = new HashMap<>(Map.of("gait.style", "mixed", "gait.chaseCrit", 0.0, "gait.walkWithin", 8.0, "gait.dwellScale", 1.0));
        m.putAll(extra);
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.get(path) instanceof Number d ? d.doubleValue() : fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return m.get(path) instanceof String s ? s : fallback;
            }
        };
    }

    static HabitView habit(String style, double chaseCrit, double walkWithin) {
        return habit(Map.of("gait.style", style, "gait.chaseCrit", chaseCrit, "gait.walkWithin", walkWithin));
    }

    /** 一段连续同状态的记录：状态、驻留（WALK / SPRINT 着地 tick，CHAIN 起跳次数） */
    record Seg(Gait.State state, int n) {}

    /** 简化运动学：起跳后 11 tick 在空中；每个着地 tick 调一次链，起跳机会处处都好 */
    static List<Seg> run(Gait g, Gait.Context c, int ticks) {
        List<Seg> segs = new ArrayList<>();
        int air = 0;
        Gait.State cur = null;
        int n = 0;
        for (int t = 0; t < ticks; t++) {
            boolean ground = air == 0;
            if (!ground) air--;
            Gait.Out o = g.tick(c, true, ground, ground ? GOOD : Gait.Jump.NONE);
            if (!ground) continue;
            if (g.state() != cur) {
                if (cur != null) segs.add(new Seg(cur, n));
                cur = g.state();
                n = 0;
            }
            if (cur == Gait.State.CHAIN ? o.jump : true) n++;
            if (o.jump) air = 11;
        }
        return segs;
    }

    @Test
    void dwellFollowsTheStyleDistribution() {
        Gait g = new Gait(P, habit("mixed", 0, 8), Rng.seeded(1));
        List<Seg> segs = run(g, Gait.Context.TRAVEL, 400_000);
        double sprint = segs.stream().filter(s -> s.state() == Gait.State.SPRINT).mapToInt(Seg::n).average().orElse(0);
        double chain = segs.stream().filter(s -> s.state() == Gait.State.CHAIN).mapToInt(Seg::n).average().orElse(0);
        double walk = segs.stream().filter(s -> s.state() == Gait.State.WALK).mapToInt(Seg::n).average().orElse(0);
        // LogNormal(median m, σ) 的均值 m·exp(σ²/2)：疾跑 30·e^0.18 = 35.9、走 40·e^0.125 = 45.3、连跳 3·e^0.125 = 3.40 次（取整、至少 1）
        System.out.printf("mixed travel: segments %d, mean dwell sprint %.1f walk %.1f chain %.2f%n", segs.size(), sprint, walk, chain);
        // 4x 场景倍率也乘在驻留上（长路 TRAVEL 各状态 × scenario）
        double[] k = P.scenario()[Gait.Context.TRAVEL.ordinal()];
        assertEquals(35.9 * k[1], sprint, 2.5 * k[1]);
        assertEquals(45.3 * k[0], walk, 3 * k[0]);
        assertEquals(3.4 * k[2], chain, 0.3 * k[2]);
        for (int i = 1; i < segs.size(); i++) assertNotEquals(segs.get(i - 1).state(), segs.get(i).state());
    }

    @Test
    void contextSwitchRedrawsAndMasksStates() {
        for (long seed = 1; seed <= 200; seed++) {
            Gait g = new Gait(P, habit("walk", 0, 8), Rng.seeded(seed));
            g.tick(Gait.Context.TRAVEL_NEAR, true, true, GOOD);
            assertEquals(Gait.State.WALK, g.state(), "walk 风格近距离只走");
            for (int t = 0; t < 300; t++) {
                g.tick(Gait.Context.CHASE, true, t % 12 == 0, GOOD);
                assertNotEquals(Gait.State.WALK, g.state(), "追击不走路");
            }
        }
        double chase = chainShare("sprintJump", Gait.Context.CHASE), combat = chainShare("sprintJump", Gait.Context.COMBAT),
                sprintChase = chainShare("sprint", Gait.Context.CHASE), sprintCombat = chainShare("sprint", Gait.Context.COMBAT);
        System.out.printf("chain share: sprintJump chase %.3f combat %.3f; sprint chase %.3f combat %.3f%n", chase, combat, sprintChase, sprintCombat);
        assertTrue(chase > combat && sprintChase > sprintCombat);
    }

    static double chainShare(String style, Gait.Context c) {
        Gait g = new Gait(P, habit(style, 0, 8), Rng.seeded(7));
        int air = 0, chain = 0, all = 0;
        for (int t = 0; t < 200_000; t++) {
            boolean ground = air == 0;
            if (!ground) air--;
            Gait.Out o = g.tick(c, true, ground, ground ? GOOD : Gait.Jump.NONE);
            all++;
            if (g.state() == Gait.State.CHAIN) chain++;
            if (o.jump) air = 11;
        }
        return chain / (double) all;
    }

    /** 起跳 logistic：直路越长越想跳、朝向越偏越不想跳；头顶低时会的兵更想跳、不会的几乎不跳；不安全为 0 */
    @Test
    void jumpProbabilityFollowsFeatures() {
        Gait g = new Gait(P, habit(Map.of()), Rng.seeded(1));
        double p1 = g.jumpProbability(new Gait.Jump(Gait.Clearance.OPEN, 1, 0)), p3 = g.jumpProbability(new Gait.Jump(Gait.Clearance.OPEN, 3, 0)),
                p6 = g.jumpProbability(new Gait.Jump(Gait.Clearance.OPEN, 6, 0)), p3off = g.jumpProbability(new Gait.Jump(Gait.Clearance.OPEN, 3, 30));
        Gait know = new Gait(P, habit(Map.of("knows.headHitter", 1.0)), Rng.seeded(1));
        double lowNot = g.jumpProbability(new Gait.Jump(Gait.Clearance.LOW, 6, 0)), lowKnow = know.jumpProbability(new Gait.Jump(Gait.Clearance.LOW, 6, 0));
        System.out.printf("p(jump): straight 1 %.2f, 3 %.2f, 6 %.2f, 3 & 30° off %.2f; low ceiling knower %.2f, not %.3f%n", p1, p3, p6, p3off, lowKnow, lowNot);
        assertTrue(p1 < p3 && p3 < p6 && p3off < p3);
        assertTrue(lowKnow > p6 && lowNot < 0.2);
        assertEquals(0, g.jumpProbability(Gait.Jump.NONE));
        // 本兵截距：同一处地形不同兵不同
        Gait eager = new Gait(P, habit(Map.of("gait.jumpBias", 1.0)), Rng.seeded(1));
        assertTrue(eager.jumpProbability(new Gait.Jump(Gait.Clearance.OPEN, 3, 0)) > p3);
    }

    /** 追击判定是随机的：同样的径向速度，开始追的延迟在不同随机种子下不同；离开得越快越早开始 */
    @Test
    void chaseSwitchIsStochastic() {
        List<Integer> delays = new ArrayList<>();
        for (long seed = 1; seed <= 300; seed++) {
            Gait g = new Gait(P, habit(Map.of()), Rng.seeded(seed));
            int t = 0;
            while (g.context(true, 10, 0.2) != Gait.Context.CHASE && t < 500) t++;
            delays.add(t);
        }
        double mean = delays.stream().mapToInt(Integer::intValue).average().orElse(0);
        double sd = Math.sqrt(delays.stream().mapToDouble(d -> (d - mean) * (d - mean)).sum() / delays.size());
        System.out.printf("chase start delay at 0.2 b/t: mean %.1f sd %.1f ticks%n", mean, sd);
        assertTrue(mean > 2 && mean < 30 && sd > 1, "随机、但不拖太久");
        // 不拉开（径向 −0.1）几乎不进入追击
        Gait g = new Gait(P, habit(Map.of()), Rng.seeded(9));
        int chased = 0;
        for (int t = 0; t < 2000; t++) if (g.context(true, 10, -0.1) == Gait.Context.CHASE) chased++;
        assertTrue(chased < 20, "不拉开时追击 tick " + chased);
    }

    /** 回阵位近 / 远：每趟抽一个门槛，近的分界距离围绕 walkWithin 随机（logistic 的标准差 ≈ 1.5 × π / √3 ≈ 2.7 格） */
    @Test
    void nearSwitchDistanceIsRandomPerTrip() {
        double sum = 0, sq = 0;
        int n = 1000;
        // 同一名兵走很多趟（每趟之间宿主调 newTrip，二审 #5）
        Gait g = new Gait(P, habit(Map.of("gait.walkWithin", 8.0)), Rng.seeded(1));
        for (int trip = 0; trip < n; trip++) {
            g.newTrip();
            double at = 0;
            for (double d = 25; d >= 0; d -= 0.25) {
                if (g.context(false, d, 0) == Gait.Context.TRAVEL_NEAR) {
                    at = d;
                    break;
                }
            }
            sum += at;
            sq += at * at;
        }
        double mean = sum / n, sd = Math.sqrt(sq / n - mean * mean);
        System.out.printf("near switch distance: mean %.2f sd %.2f%n", mean, sd);
        assertEquals(8, mean, 0.5);
        assertEquals(2.7, sd, 0.6);
    }

    /**
     * 4f 远路步态：跟着在走的首领时阵位总在 3 格外，按到阵位的距离判几乎全是近距离（多半走、不连跳）；把看到的首领速度 × leaderLookahead
     * 计进路程后，首领走路（0.216 格 / tick）时大多按远距离赶路
     */
    @Test
    void followingAWalkingLeaderCountsAsTravel() {
        int n = 2000, nearStill = 0, nearWalking = 0;
        for (int i = 0; i < n; i++) {
            Gait a = new Gait(P, habit(Map.of("gait.walkWithin", 8.0)), Rng.seeded(i)), b = new Gait(P, habit(Map.of("gait.walkWithin", 8.0)), Rng.seeded(i));
            if (a.context(false, 3, 0, 0) == Gait.Context.TRAVEL_NEAR) nearStill++;
            if (b.context(false, 3, 0, 0.216) == Gait.Context.TRAVEL_NEAR) nearWalking++;
        }
        System.out.printf("follow 3 blocks from the slot: near share leader still %.3f, leader walking %.3f%n", nearStill / (double) n, nearWalking / (double) n);
        assertTrue(nearStill / (double) n > 0.9, "leader standing: short trip is near");
        assertTrue(nearWalking / (double) n < 0.35, "leader walking away: mostly travel");
        assertEquals(40, P.leaderLookahead(), 1e-9);
    }

    /**
     * A3（11-05 夜）：快到目的地不起跳的余地，追打时也加上目的地还会往前挪的距离（目标离我而去的速度 × leaderLookahead，同跟首领口径）。
     * 目标疾跑离开（0.28 格 / tick）时离接近点 5.2 格、2 格都还跳；目标站着或迎面来时照旧 JUMP_REACH 内不跳
     */
    @Test
    void chaseLookaheadKeepsRoomToJump() {
        double look = P.leaderLookahead();
        double fleeing = Gait.tripAhead(true, 0.28, 0, look);
        assertEquals(0.28 * look, fleeing, 1e-9);
        assertTrue(Gait.roomToJump(5.2, fleeing), "fleeing sprinter 5.2 blocks away: keep jumping");
        assertTrue(Gait.roomToJump(2.0, fleeing), "fleeing sprinter close: still room");
        assertFalse(Gait.roomToJump(4.0, Gait.tripAhead(true, 0, 0, look)), "target standing: no jump inside JUMP_REACH");
        assertFalse(Gait.roomToJump(4.0, Gait.tripAhead(true, -0.2, 0, look)), "target closing in: no jump inside JUMP_REACH");
        assertTrue(Gait.roomToJump(Gait.JUMP_REACH, 0));
        // 追打只看目标的速度、跟首领只看首领的速度；读数坏了按 0
        assertEquals(0, Gait.tripAhead(true, 0, 0.216, look), 1e-9);
        assertEquals(0.216 * look, Gait.tripAhead(false, 0.3, 0.216, look), 1e-9);
        assertEquals(0, Gait.tripAhead(true, Double.NaN, 0, look), 1e-9);
    }

    /** 4i 审查 #4：宿主不让留暴击时（超车途中）取消本次腾空已松的疾跑 */
    @Test
    void cancelCritRestoresSprint() {
        Gait g = new Gait(P, habit(Map.of("gait.style", "sprint", "gait.chaseCrit", 1.0, "gait.force", "SPRINT")), Rng.seeded(4));
        long t = 0;
        while (!g.critSet() && t < 5000) g.critRelease(Gait.Context.CHASE, false, -0.1, 3.1, 3.0, 0.2, ++t);
        assertTrue(g.critSet());
        assertFalse(g.tick(Gait.Context.CHASE, true, false, Gait.Jump.NONE).sprint, "crit setup releases sprint");
        g.cancelCrit();
        assertFalse(g.critSet());
        assertTrue(g.tick(Gait.Context.CHASE, true, false, Gait.Jump.NONE).sprint, "sprint back after cancel");
    }

    @Test
    void critReleaseIsProbabilisticAndGated() {
        // 习惯为 0、不是追击、上升段：从不
        Gait never = new Gait(P, habit("sprintJump", 0.0, 8), Rng.seeded(5));
        Gait g = new Gait(P, habit("sprintJump", 1.0, 8), Rng.seeded(5));
        for (int i = 0; i < 500; i++) {
            assertFalse(never.critRelease(Gait.Context.CHASE, false, -0.1, 3.2, 3.0, 0.1, ++tick));
            assertFalse(g.critRelease(Gait.Context.COMBAT, false, -0.1, 3.2, 3.0, 0.1, ++tick));
            assertFalse(g.critRelease(Gait.Context.CHASE, false, 0.2, 3.2, 3.0, 0.1, ++tick));
        }
        // 近处比远处容易松、拉近得快比慢容易松
        double near = releaseRate(3.3, 0.1), far = releaseRate(5.5, 0.1), slow = releaseRate(4.2, -0.05), fast = releaseRate(4.2, 0.2);
        System.out.printf("crit release per descending tick: dist 3.3 %.3f, 5.5 %.3f; closing −0.05 %.3f, 0.2 %.3f%n", near, far, slow, fast);
        assertTrue(near > far && fast > slow);
        // 同一 tick 调两次只掷一次（二审 #4）
        int both = 0, n2 = 20_000;
        for (int i = 0; i < n2; i++) {
            Gait d = new Gait(P, habit("sprintJump", 1.0, 8), Rng.seeded(300_000 + i));
            long t = ++tick;
            d.critRelease(Gait.Context.CHASE, false, -0.1, 3.3, 3.0, 0.1, t);
            if (d.critRelease(Gait.Context.CHASE, false, -0.1, 3.3, 3.0, 0.1, t)) both++;
        }
        assertEquals(near, both / (double) n2, 0.02, "同一 tick 第二次调用不再掷签");
        // 松了之后保持到落地
        Gait h = new Gait(P, habit("sprintJump", 1.0, 8), Rng.seeded(3));
        int t = 0;
        while (!h.critRelease(Gait.Context.CHASE, false, -0.1, 3.0, 3.0, 0.2, ++tick) && t < 1000) t++;
        assertTrue(h.critSet());
        assertFalse(h.tick(Gait.Context.CHASE, true, false, Gait.Jump.NONE).sprint, "留暴击时不按疾跑");
        h.ground(true);
        assertFalse(h.critSet(), "落地清掉");
    }

    static double releaseRate(double dist, double closing) {
        int set = 0, n = 20_000;
        for (int i = 0; i < n; i++) {
            Gait g = new Gait(P, habit("sprintJump", 1.0, 8), Rng.seeded(100_000 + i));
            if (g.critRelease(Gait.Context.CHASE, false, -0.1, dist, 3.0, closing, ++tick)) set++;
        }
        return set / (double) n;
    }

    @Test
    void clearAheadRules() {
        PathSearchTest.Grid flat = new PathSearchTest.Grid();
        assertEquals(Gait.Clearance.OPEN, Gait.clearAhead(flat, 0.5, 0, 0.5, 1, 0, 4), "平地");
        // 两格高的通道（头顶上方第二格是实心）：撞头跳，LOW
        PathSearchTest.Grid low = new PathSearchTest.Grid().box(-2, 2, -3, 10, 2, 3, Cell.SOLID);
        assertEquals(Gait.Clearance.LOW, Gait.clearAhead(low, 0.5, 0, 0.5, 1, 0, 4), "在通道里");
        // 起跳处头顶空、前方才开始有顶：跳起来撞顶的正面，不跳（二审 #2）；跳出通道口可以；盖着—空—又盖上不跳
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(3, 2, -3, 10, 2, 3, Cell.SOLID), 0.5, 0, 0.5, 1, 0, 4), "通道口外");
        assertEquals(Gait.Clearance.LOW, Gait.clearAhead(new PathSearchTest.Grid().box(-2, 2, -3, 2, 2, 3, Cell.SOLID), 0.5, 0, 0.5, 1, 0, 4), "跳出通道口");
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(-2, 2, -3, 1, 2, 3, Cell.SOLID).box(3, 2, -3, 10, 2, 3, Cell.SOLID),
                0.5, 0, 0.5, 1, 0, 4), "顶中间有个缺口");
        // 头顶是危险格（岩浆块这类）不跳；头那一格就挡住（过不去）也不跳
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(-2, 2, -3, 10, 2, 3, Cell.SOLID | Cell.AVOID), 0.5, 0, 0.5, 1, 0, 4));
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(3, 1, -3, 10, 1, 3, Cell.SOLID), 0.5, 0, 0.5, 1, 0, 4));
        // 前方 3 格处是 2 格深的坑（边）
        PathSearchTest.Grid ledge = new PathSearchTest.Grid().box(3, -2, -3, 10, -1, 3, Cell.OPEN);
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(ledge, 0.5, 0, 0.5, 1, 0, 4));
        PathSearchTest.Grid step = new PathSearchTest.Grid().box(3, -1, -3, 10, -1, 3, Cell.OPEN);
        assertEquals(Gait.Clearance.OPEN, Gait.clearAhead(step, 0.5, 0, 0.5, 1, 0, 4), "往下一格的台阶");
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(2, -1, -3, 2, -1, 3, Cell.OPEN), 0.5, 0, 0.5, 1, 0, 4), "下去再上来不算平");
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().set(2, 0, 0, Cell.DOOR).set(2, 1, 0, Cell.DOOR), 0.5, 0, 0.5, 1, 0, 4));
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().set(3, 0, 0, Cell.WATER), 0.5, 0, 0.5, 1, 0, 4));
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().set(2, 0, 1, Cell.AVOID), 0.5, 0, 0.5, 1, 0, 4));
        assertEquals(Gait.Clearance.BLOCKED, Gait.clearAhead(new PathSearchTest.Grid().box(3, 0, -3, 3, 1, 3, Cell.SOLID), 0.5, 0, 0.5, 1, 0, 4), "前方墙");
    }

    @Test
    void straightRunCountsStraightFlatWaypoints() {
        PathFollow f = new PathFollow();
        List<Path.Step> st = new ArrayList<>();
        st.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int x = 1; x <= 5; x++) st.add(new Path.Step(x, 0, 0, Moves.Kind.WALK, null));
        f.set(new Path(st, true));
        assertEquals(5, f.straightRun(8));
        assertEquals(3, f.straightRun(3));
        List<Path.Step> turn = new ArrayList<>(st.subList(0, 3));
        turn.add(new Path.Step(2, 0, 1, Moves.Kind.WALK, null));
        f.set(new Path(turn, true));
        assertEquals(2, f.straightRun(8), "两步后转弯");
        List<Path.Step> up = new ArrayList<>(st.subList(0, 2));
        up.add(new Path.Step(2, 1, 0, Moves.Kind.ASCEND, null));
        f.set(new Path(up, true));
        assertEquals(1, f.straightRun(8), "上台阶断开");
        List<Path.Step> down = new ArrayList<>(st.subList(0, 2));
        down.add(new Path.Step(2, -1, 0, Moves.Kind.DESCEND, null));
        down.add(new Path.Step(3, -1, 0, Moves.Kind.WALK, null));
        f.set(new Path(down, true));
        assertEquals(3, f.straightRun(8), "下 1 格算平");
    }

    /**
     * 1.21.11 常数的运动学（docs/NAVIGATION.md §5.1；字节码：LivingEntity.jump 疾跑 +0.2、getOffGroundSpeed 0.026、阻力地面 0.546 / 空中 0.91、
     * 竖直 (v − 0.08) × 0.98、Entity.move 撞到上下方块时 Block.onEntityLand 把竖直速度清零、松开空格时 jumpingCooldown 归零）：
     * 撞头跳（头顶只有 0.2 格空）比开阔处连跳快、开阔处连跳比疾跑快
     */
    @Test
    void headHitterIsFasterInVanillaKinematics() {
        double sprint = speed(false, Double.POSITIVE_INFINITY), open = speed(true, Double.POSITIVE_INFINITY), head = speed(true, 0.2);
        System.out.printf("400 ticks mean speed: sprint %.4f, open sprint-jump %.4f, head-hitter %.4f b/t%n", sprint, open, head);
        assertEquals(0.280, sprint, 0.003);
        assertEquals(0.353, open, 0.004);
        assertTrue(head > open * 1.2, "撞头跳 " + head);
    }

    static double speed(boolean jump, double ceiling) {
        double x = 0, vx = 0, y = 0, vy = 0;
        boolean ground = true;
        for (int t = 0; t < 400; t++) {
            if (jump && ground) {
                vy = 0.42;
                vx += 0.2;
            }
            vx += ground ? 0.13 * 0.98 : 0.026 * 0.98;
            x += vx;
            double ny = y + vy;
            if (ny > ceiling) {
                ny = ceiling;
                vy = 0;
            }
            boolean landed = ny <= 0;
            if (landed) {
                ny = 0;
                vy = 0;
            }
            y = ny;
            vx *= ground ? 0.546 : 0.91;
            ground = landed;
            if (!ground) vy = (vy - 0.08) * 0.98;
        }
        return x / 400;
    }

    /**
     * 人群：按 styles.json 出兵抽习惯（GaitDraw），每兵在非交战远距离赶路 6000 tick（简化运动学，处处能跳、直路 6 格），
     * 统计每兵疾跑着地 / 疾跑腾空 / 走路占移动 tick 的比例与每 100 疾跑着地 tick 的起跳数。要求人群覆盖走为主、只疾跑、连跳为主几类
     */
    @Test
    void populationSpreadsOverGaits() {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile legacy = reg.unit("null", null);
        int n = 400, walkers = 0, sprinters = 0, hoppers = 0, knowers = 0;
        double[] jumpRate = new double[n], air = new double[n];
        double sumG = 0, sumA = 0, sumW = 0;
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(1000 + i));
            if (r.profile().num("knows.headHitter", 0) >= 0.5) knowers++;
            Gait g = new Gait(P, r.profile(), Rng.seeded(5000 + i));
            int airLeft = 0, gs = 0, as = 0, w = 0, jumps = 0;
            for (int t = 0; t < 6000; t++) {
                boolean ground = airLeft == 0;
                if (!ground) airLeft--;
                Gait.Out o = g.tick(Gait.Context.TRAVEL, true, ground, ground ? GOOD : Gait.Jump.NONE);
                if (!o.sprint) w++;
                else if (ground) gs++;
                else as++;
                if (o.jump) {
                    airLeft = 11;
                    jumps++;
                }
            }
            double all = gs + as + w;
            sumG += gs / all;
            sumA += as / all;
            sumW += w / all;
            air[i] = as / all;
            jumpRate[i] = gs == 0 ? 0 : 100.0 * jumps / gs;
            if (w / all >= 0.5) walkers++;
            // 4x 之后长路上人人多少都跑跳：疾跑派按"着地疾跑占一半以上"数（原来 ≥ 0.7）
            if (gs / all >= 0.5) sprinters++;
            if (as / all >= 0.4) hoppers++;
        }
        Arrays.sort(jumpRate);
        Arrays.sort(air);
        System.out.printf("population travel (n=%d): mean ground-sprint %.3f air-sprint %.3f walk %.3f | walkers %d sprinters %d hoppers %d headHitter %d"
                        + " | jumps/100 ground-sprint q10/50/90 %.1f/%.1f/%.1f | air q10/50/90 %.3f/%.3f/%.3f%n",
                n, sumG / n, sumA / n, sumW / n, walkers, sprinters, hoppers, knowers, jumpRate[n / 10], jumpRate[n / 2], jumpRate[9 * n / 10],
                air[n / 10], air[n / 2], air[9 * n / 10]);
        assertTrue(walkers >= n * 0.05 && sprinters >= n * 0.10 && hoppers >= n * 0.05, "人群要覆盖走 / 疾跑 / 连跳");
        assertTrue(jumpRate[9 * n / 10] > 5 * Math.max(0.5, jumpRate[n / 10]), "起跳率在人群里分散");
        assertEquals(0.25, knowers / (double) n, 0.06, "会撞头跳的份额");
    }

    /** 人群在某情境下的平均疾跑腾空份额；setup 在每兵开跑前调一次（对峙要先过 context 设距离） */
    static double airShare(Gait.Context c, java.util.function.Consumer<Gait> setup) {
        ContentRegistry reg = ContentRegistry.get();
        ResolvedProfile legacy = reg.unit("null", null);
        int n = 200;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            HabitDraw.Result r = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(1000 + i));
            Gait g = new Gait(P, r.profile(), Rng.seeded(5000 + i));
            setup.accept(g);
            int airLeft = 0, as = 0, all = 0;
            for (int t = 0; t < 3000; t++) {
                boolean ground = airLeft == 0;
                if (!ground) airLeft--;
                Gait.Out o = g.tick(c, true, ground, ground ? GOOD : Gait.Jump.NONE);
                all++;
                if (o.sprint && !ground) as++;
                if (o.jump) airLeft = 11;
            }
            sum += as / (double) all;
        }
        return sum / n;
    }

    /** 4x（作者 10-28）：长路跟随、追击时人群多半跑跳；回阵位小挪、对峙时少跳 */
    @Test
    void scenarioWeightsSprintJumpByContext() {
        double travel = airShare(Gait.Context.TRAVEL, g -> {}), chase = airShare(Gait.Context.CHASE, g -> {}),
                near = airShare(Gait.Context.TRAVEL_NEAR, g -> {}),
                face = airShare(Gait.Context.COMBAT, g -> g.context(true, 3, 0)), far = airShare(Gait.Context.COMBAT, g -> g.context(true, 20, 0));
        System.out.printf("4x air share: travel %.3f chase %.3f travelNear %.3f combat far %.3f faceoff %.3f%n", travel, chase, near, far, face);
        assertTrue(travel >= 0.40, "long routes: air share " + travel);
        assertTrue(chase >= 0.50, "chasing: air share " + chase);
        assertTrue(near <= 0.05, "formation shuffles: air share " + near);
        assertTrue(face < 0.5 * far, "face-off " + face + " vs approach " + far);
    }

    /** 平路上 WALK 走 ground 个着地 tick（起跳后 11 tick 在空中），返回每 100 着地 tick 的起跳次数 */
    static double walkHops(double hop, Gait.Context ctx, Gait.Jump j, int ground, long seed, boolean faceoff) {
        Gait g = new Gait(P, habit(Map.of("gait.force", "WALK", "compose.march.walkHop", hop)), Rng.seeded(seed));
        Gait.Context c = ctx;
        if (faceoff) c = g.context(true, 2.0, 0);
        int air = 0, n = 0, jumps = 0;
        while (n < ground) {
            boolean on = air == 0;
            if (!on) air--;
            else n++;
            Gait.Out o = g.tick(c, true, on, on ? j : Gait.Jump.NONE);
            if (o.jump) {
                jumps++;
                air = 11;
            }
        }
        return jumps * 100.0 / ground;
    }

    /** AC-COMP-3：慢走偶尔单跳（compose.march.walkHop）：有跳的兵占比、有跳兵速率分位、不安全不跳、对峙 × 0.05 */
    @Test
    void walkHopRates() {
        var legacy = ContentRegistry.get().unit("null", null);
        int units = 400, with = 0;
        List<Double> rates = new ArrayList<>();
        for (int u = 0; u < units; u++) {
            double h = GaitDraw.draw(new HabitDraw.Result(legacy, Map.of(), Map.of()), Rng.seeded(7000 + u)).drawn().get("compose.march.walkHop");
            if (h <= 0) continue;
            with++;
            rates.add(walkHops(h, Gait.Context.TRAVEL, GOOD, 6000, 900 + u, false));
        }
        rates.sort(null);
        double share = with / (double) units, q50 = rates.get(rates.size() / 2);
        int below = 0;
        for (double r : rates) if (r < 2.9) below++;
        double ownerQ = below / (double) rates.size();
        double blocked = walkHops(3, Gait.Context.TRAVEL, Gait.Jump.NONE, 6000, 1, false);
        double flat = walkHops(3, Gait.Context.TRAVEL, GOOD, 60_000, 2, false), face = walkHops(3, Gait.Context.COMBAT, GOOD, 60_000, 2, true);
        System.out.printf("AC-COMP-3 unit: hoppers %.3f, hopper q50 %.2f per 100 ground ticks, owner 2.9 at q%.2f, blocked %.2f, faceoff/flat %.3f / %.3f%n",
                share, q50, ownerQ, blocked, face, flat);
        assertTrue(share >= 0.45 && share <= 0.55, "share " + share);
        assertTrue(q50 >= 1.0 && q50 <= 2.5, "q50 " + q50);
        assertTrue(ownerQ >= 0.55 && ownerQ <= 0.85, "owner quantile " + ownerQ);
        assertEquals(0, blocked);
        assertTrue(face <= 0.1 * flat, "faceoff " + face + " vs flat " + flat);
    }
}
