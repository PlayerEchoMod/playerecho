package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * brain_model §10 证伪实验 + N2 实施细则：NeedLayer 用发货的 needs.json 喂脚本事实序列，任意连续 20 tick（1 秒）内切换 ≤ 2 次；
 * 每个序列跑两遍：N1（不问可行性）与 N2（有效急迫度 = 急迫度 × 可行）。另测可行性的前二、缓存与冷却
 */
class NeedGateFalsificationTest {
    /** 开吃线 8、逃逸线 6、连续受击 4 次、续药线 200 */
    private static final SituationTags.Context CTX = new SituationTags.Context(8, 6, 4, 200);
    private static final int SECOND = 20, MAX_PER_SECOND = 2;

    private record Run(List<Need> needs, int maxPerSecond, int switches) {}

    /** 逐 tick 改快照（script）、问可行性（feas，null = N1），返回每 tick 的当前需要与任意 20 tick 窗口里最多的切换次数 */
    private static Run run(int ticks, IntConsumer script, Snapshot s, NeedLayer.Feasibility feas) {
        NeedLayer l = new NeedLayer(NeedLayer.Table.get());
        List<Need> needs = new ArrayList<>();
        boolean[] switched = new boolean[ticks];
        int total = 0;
        for (int t = 0; t < ticks; t++) {
            script.accept(t);
            needs.add(l.update(s, CTX, null, t, feas));
            switched[t] = l.lastDwell() >= 0;
            if (switched[t]) total++;
        }
        int max = 0;
        for (int from = 0; from + SECOND <= ticks; from++) {
            int n = 0;
            for (int t = from; t < from + SECOND; t++) if (switched[t]) n++;
            max = Math.max(max, n);
        }
        return new Run(needs, max, total);
    }

    private static Snapshot.EnemyView enemy(boolean visible, boolean inReach) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = visible;
        e.inReach = inReach;
        return e;
    }

    private static void assertCalm(String name, Run r) {
        assertTrue(r.maxPerSecond() <= MAX_PER_SECOND, name + ": " + r.maxPerSecond() + " switches inside one second (total " + r.switches() + ") " + r.needs());
    }

    /** j：残血（4 < 逃逸线 6 < 开吃线 8）、没有食物、有珍珠、贴身；敌人每 10 tick 打中一次，自己每 50 tick 打中一次（连续受击 0..4 循环），击退让够不够得着 6/4 交替 */
    private static IntConsumer lowHpNoFoodPearlClinch(Snapshot s) {
        return t -> {
            s.self.hp = 4;
            s.self.absorption = 0;
            s.self.onGround = true;
            s.self.usingItem = false;
            s.self.hitsInRow = (t % 50) / 10;
            s.targets.clear();
            boolean close = t % 10 < 6;
            s.targets.add(enemy(true, close));
            // 4 血、没有回血物、对手 2.5 / 5 格时 NeedValue 的量级；有一口吃的会更好，但做不了
            s.needValue[Need.AVOID.ordinal()] = close ? -38.4 : -34.5;
            s.needValue[Need.FIGHT.ordinal()] = close ? -41.2 : -40.7;
            s.needValue[Need.SUPPLY.ordinal()] = close ? -45 : -44.1;
            s.needValue[Need.HEAL.ordinal()] = -30;
        };
    }

    private static final NeedLayer.Feasibility NO_FOOD_HAS_PEARL = n -> n == Need.HEAL ? "noFood" : null;

    @Test
    void jLowHpNoFoodPearlClinchSwitchesAtMostTwicePerSecond() {
        Snapshot a = new Snapshot();
        assertCalm("j N1", run(400, lowHpNoFoodPearlClinch(a), a, null));
        Snapshot b = new Snapshot();
        Run n2 = run(400, lowHpNoFoodPearlClinch(b), b, NO_FOOD_HAS_PEARL);
        assertCalm("j N2", n2);
        assertFalse(n2.needs().contains(Need.HEAL), "no food: HEAL is infeasible and must never be the current need " + n2.needs());
    }

    /** f：驻扎的兵满血不动；敌人以 1 Hz 跨驻扎区界，区内 10 tick（选中为目标、看得见、够不着）/ 区外 10 tick（不是目标） */
    private static IntConsumer garrisonBoundaryCrossing(Snapshot s) {
        return t -> {
            s.self.hp = 20;
            s.self.onGround = true;
            s.commandMove = false;
            s.targets.clear();
            if (t % SECOND < SECOND / 2) s.targets.add(enemy(true, false));
        };
    }

    @Test
    void fEnemyCrossingGarrisonBoundaryAtOneHertzSwitchesAtMostTwicePerSecond() {
        Snapshot a = new Snapshot();
        assertCalm("f N1", run(400, garrisonBoundaryCrossing(a), a, null));
        Snapshot b = new Snapshot();
        assertCalm("f N2", run(400, garrisonBoundaryCrossing(b), b, n -> n == Need.FIGHT && b.target() == null ? "noTargetInZone" : null));
    }

    /** e：跟随中滑翔（无锤），t ≥ 40 看见敌人（地形遮挡让看得见每 7 tick 翻一次，够不着），t ≥ 140 丢失目标；没锤的兵飞行中打不了 */
    private static IntConsumer followGlideSeesEnemy(Snapshot s) {
        return t -> {
            s.self.hp = 20;
            s.self.onGround = false;
            s.self.gliding = true;
            s.commandMove = true;
            s.targets.clear();
            if (t >= 40 && t < 140) s.targets.add(enemy((t / 7) % 2 == 0, false));
        };
    }

    @Test
    void eFollowGlideSeesEnemyWithoutMaceSwitchesAtMostTwicePerSecond() {
        Snapshot a = new Snapshot();
        assertCalm("e N1", run(200, followGlideSeesEnemy(a), a, null));
        Snapshot b = new Snapshot();
        Run n2 = run(200, followGlideSeesEnemy(b), b, n -> n == Need.FIGHT && b.self.gliding ? "noMaceInFlight" : null);
        assertCalm("e N2", n2);
        assertFalse(n2.needs().contains(Need.FIGHT), "no mace in flight: FIGHT is infeasible " + n2.needs());
    }

    private static final String JSON = """
            {"infeasibleCooldown": 10,
             "needs": {"avoid": {"base": 0.5, "requires": []},
                       "heal": {"base": 0.4, "requires": []},
                       "fight": {"base": 0.3, "requires": []},
                       "command": {"base": 0.2, "requires": []},
                       "supply": {"base": 0.15, "requires": []},
                       "idle": {"base": 0.1, "requires": []}}}
            """;

    private static NeedLayer.Table table() {
        return NeedLayer.Table.parse(JsonParser.parseString(JSON).getAsJsonObject());
    }

    @Test
    void feasibilityAsksOnlyTheTopTwoAndZeroesInfeasible() {
        List<Need> asked = new ArrayList<>();
        NeedLayer l = new NeedLayer(table());
        Snapshot s = new Snapshot();
        Need n = l.update(s, CTX, null, 0, k -> {
            asked.add(k);
            return k == Need.FIGHT ? null : "no";
        });
        assertEquals(List.of(Need.AVOID, Need.HEAL), asked);
        assertEquals(0, s.needUrgency[Need.AVOID.ordinal()]);
        assertEquals(0, s.needUrgency[Need.HEAL.ordinal()]);
        // fight was not asked (only top two) and keeps its raw urgency
        assertEquals(0.3, s.needUrgency[Need.FIGHT.ordinal()], 1e-9);
        assertEquals(Need.FIGHT, n);
        assertEquals("no", l.infeasible(Need.AVOID, 0));
        assertNull(l.infeasible(Need.FIGHT, 0));
    }

    @Test
    void feasibleIsCachedFourTicksAndInfeasibleCoolsDown() {
        int[] avoidAsks = {0}, healAsks = {0};
        NeedLayer.Feasibility f = k -> {
            if (k == Need.AVOID) {
                avoidAsks[0]++;
                return "noPearl";
            }
            if (k == Need.HEAL) healAsks[0]++;
            return null;
        };
        NeedLayer l = new NeedLayer(table());
        Snapshot s = new Snapshot();
        for (int t = 0; t < NeedLayer.FEASIBLE_CACHE; t++) assertEquals(Need.HEAL, l.update(s, CTX, null, t, f));
        assertEquals(1, avoidAsks[0]);
        assertEquals(1, healAsks[0]);
        l.update(s, CTX, null, NeedLayer.FEASIBLE_CACHE, f);
        assertEquals(2, healAsks[0], "feasible result expires after the cache");
        assertEquals(1, avoidAsks[0], "infeasible stays cached for the cooldown");
        assertEquals("noPearl", l.infeasible(Need.AVOID, 9));
        l.update(s, CTX, null, 10, f);
        assertEquals(2, avoidAsks[0], "asked again once the cooldown (10) has passed");
    }

    /** IDLE1210：需要被判可行、抽签却没有可行候选——调度方回报后按不可行冷却，当前需要随即让位，不再白站 */
    @Test
    void reportedNoPrimaryCoolsTheNeedDownAndItYields() {
        int[] asks = {0};
        NeedLayer.Feasibility f = k -> {
            asks[0]++;
            return null;
        };
        NeedLayer l = new NeedLayer(table());
        Snapshot s = new Snapshot();
        Need held = l.update(s, CTX, null, 0, f);
        l.reportNoPrimary(held, 1);
        Need next = l.update(s, CTX, null, 2, f);
        assertNotEquals(held, next);
        assertEquals("noPrimary", l.infeasible(held, 2));
    }

    /** IDLE1210 v18/v19：回报抽不出主技能的需要即使别的需要都进不了平手带也让位；一般的不可行仍要赢过平手带（v19 全放开时打 → 闲置抖动） */
    @Test
    void onlyReportedNoPrimaryWaivesTheNearTie() {
        // 平手带调到够大，任何对手都赢不过它；打没有目标，不参选
        var o = JsonParser.parseString(JSON).getAsJsonObject();
        o.addProperty("tieBand", 2000);
        o.getAsJsonObject("needs").getAsJsonObject("fight").add("requires", JsonParser.parseString("[\"hasTarget\"]"));
        NeedLayer.Table wide = NeedLayer.Table.parse(o);
        boolean[] healOk = {true};
        NeedLayer.Feasibility f = k -> k == Need.AVOID ? "noPearl" : k == Need.HEAL && !healOk[0] ? "noFood" : null;
        NeedLayer plain = new NeedLayer(wide), reported = new NeedLayer(wide);
        Snapshot s = new Snapshot();
        assertEquals(Need.HEAL, plain.update(s, CTX, null, 0, f));
        assertEquals(Need.HEAL, reported.update(s, CTX, null, 0, f));
        reported.reportNoPrimary(Need.HEAL, 1);
        assertNotEquals(Need.HEAL, reported.update(s, CTX, null, 2, f));
        assertEquals(NeedLayer.Cause.INFEASIBLE, reported.cause());
        healOk[0] = false;
        Need next = Need.HEAL;
        for (int t = NeedLayer.FEASIBLE_CACHE; t < NeedLayer.FEASIBLE_CACHE + 3; t++) next = plain.update(s, CTX, null, t, f);
        assertEquals(Need.HEAL, next, "plain infeasibility still needs a rival beyond a near tie");
    }

    /**
     * AVOID1212：抽不出主技能的当前需要排第三（前二是打和一个不可行的补给）时也要让位。以前只问前二，当前需要的 noPrimary 冷却没人读，
     * 平手带不豁免，兵站在躲上不动（g1212_diag_nopri3 dRfkJYXujQ t3531–3602：躲 0.25、打 0.35、补给 0.30 不可行）
     */
    @Test
    void reportedNoPrimaryYieldsEvenWhenTheCurrentNeedIsNotInTheTopTwo() {
        NeedLayer.Table t = NeedLayer.Table.parse(JsonParser.parseString("""
                {"tieBand": 4, "infeasibleCooldown": 20,
                 "needs": {"avoid": {"base": 0.25, "requires": []},
                           "heal": {"base": 0.02, "requires": []},
                           "fight": {"base": 0.35, "requires": []},
                           "command": {"base": 0.01, "requires": []},
                           "supply": {"base": 0.30, "requires": []},
                           "idle": {"base": 0.1, "requires": []}}}
                """).getAsJsonObject());
        double[] avoidBoost = {1};
        HabitNumbers h = (path, fallback) -> path.equals("need.avoid.offset") ? avoidBoost[0] : fallback;
        NeedLayer.Feasibility f = k -> k == Need.SUPPLY ? "noFood" : null;
        NeedLayer l = new NeedLayer(t);
        Snapshot s = new Snapshot();
        assertEquals(Need.AVOID, l.update(s, CTX, h, 0, f));
        avoidBoost[0] = 0;
        assertEquals(Need.AVOID, l.update(s, CTX, h, 1, f), "fight is a near tie");
        l.reportNoPrimary(Need.AVOID, 1);
        assertEquals(Need.FIGHT, l.update(s, CTX, h, 2, f));
        assertEquals(NeedLayer.Cause.INFEASIBLE, l.cause());
    }

    @Test
    void nullFeasibilityIsTheN1Path() {
        Snapshot a = new Snapshot(), b = new Snapshot();
        a.targets.add(enemy(true, true));
        b.targets.add(enemy(true, true));
        NeedLayer.Table t = NeedLayer.Table.get();
        assertEquals(new NeedLayer(t).update(a, CTX, null, 0), new NeedLayer(t).update(b, CTX, null, 0, null));
        assertArrayEquals(a.needUrgency, b.needUrgency);
    }

    @Test
    void cooldownIsReadFromJsonWithDefault() {
        assertEquals(10, table().infeasibleCooldown());
        var o = JsonParser.parseString(JSON).getAsJsonObject();
        o.remove("infeasibleCooldown");
        assertEquals(NeedLayer.DEFAULT_INFEASIBLE_COOLDOWN, NeedLayer.Table.parse(o).infeasibleCooldown());
        assertTrue(NeedLayer.Table.get().infeasibleCooldown() >= 0);
    }

    @Test
    void postureAndConstraintRolesServeNoNeed() {
        for (MountRole r : List.of(MountRole.POSTURE, MountRole.CONSTRAINT))
            for (Need n : Need.values()) assertFalse(r.serves(n));
        assertThrows(IllegalArgumentException.class, () -> new MountRole(MountRole.Kind.POSTURE, java.util.Set.of(Need.FIGHT)));
    }

    /** 场景 (a) 一次跑的结果：避险可行性被问的 tick、回血 → 避险的切换 tick、被放下的进食口数 */
    private record Eat(List<Integer> avoidAsks, List<Integer> healToAvoid, int dropped) {}

    /**
     * brain_v3_target §6 场景 (a) 的脚本事实序列（M1-c）：残血 5、敌人贴身并连击，避险比回血强 10 生命点、比打强 40，有珍珠与金苹果。
     * 珍珠：当前需要是避险且冷却好了就扔，冷却 20 tick；避险的可行性 = 珍珠好了，againAt 报冷却结束的 tick。进食：当前需要是回血的下一 tick 开吃，
     * 32 tick 吃完；承诺 = commit.eat ×（开吃 0.5、过半 1）；当前需要离开回血时在吃的那一口记放下
     */
    private static Eat scenarioA(double commitEat, int ticks) {
        NeedLayer l = new NeedLayer(NeedLayer.Table.get());
        Snapshot s = new Snapshot();
        s.self.hp = 5;
        s.self.onGround = true;
        s.self.hitsInRow = 4;
        s.targets.add(enemy(true, true));
        s.needValue[Need.AVOID.ordinal()] = -20;
        s.needValue[Need.HEAL.ordinal()] = -30;
        s.needValue[Need.FIGHT.ordinal()] = -60;
        s.needValue[Need.SUPPLY.ordinal()] = -65;
        int[] now = {0};
        long[] pearlReady = {0};
        List<Integer> asks = new ArrayList<>(), switches = new ArrayList<>();
        NeedLayer.Feasibility f = new NeedLayer.Feasibility() {
            public String infeasible(Need n) {
                if (n != Need.AVOID) return null;
                asks.add(now[0]);
                return now[0] >= pearlReady[0] ? null : "pearlCooldown";
            }

            public long againAt(Need n) {
                return n == Need.AVOID ? pearlReady[0] : -1;
            }
        };
        int eatStart = -1, dropped = 0;
        for (int t = 0; t < ticks; t++) {
            now[0] = t;
            boolean finished = eatStart >= 0 && t - eatStart >= 32;
            if (finished) eatStart = -1;
            else if (eatStart < 0 && l.current() == Need.HEAL) eatStart = t;
            s.self.usingItem = s.self.activeConsumable = eatStart >= 0;
            double lock = eatStart < 0 ? 0 : t - eatStart >= 16 ? commitEat : 0.5 * commitEat;
            Need before = l.current();
            Need n = l.update(s, CTX, null, t, f, lock);
            if (before == Need.HEAL && n == Need.AVOID) switches.add(t);
            if (eatStart >= 0 && n != Need.HEAL) {
                dropped++;
                eatStart = -1;
            }
            if (n == Need.AVOID && t >= pearlReady[0]) pearlReady[0] = t + 20;
        }
        return new Eat(asks, switches, dropped);
    }

    @Test
    void scenarioAInfeasibleAvoidIsReaskedWhenThePearlIsReadyAndCommitmentDecides() {
        // t0 扔珍珠；t4 避险不可行，换回血，t5 开吃。再次问避险在 t20
        Eat high = scenarioA(1.0, 50);
        assertEquals(List.of(0, 4, 20), high.avoidAsks().subList(0, 3), "reasked at the pearl-ready tick, not 4 + 20");
        // t20 避险比回血强 0.5，不到平手带 0.05 + 进食承诺 0.5，t37 吃完才切
        assertEquals(0, high.dropped(), "high commitment finishes the apple");
        assertEquals(List.of(37), high.healToAvoid());
        // 承诺弱：t20 珍珠一好就切，放下这一口（在珍珠好的那一 tick 决定，不是固定冷却到期的那一 tick）
        Eat low = scenarioA(0.0, 25);
        assertEquals(List.of(20), low.healToAvoid());
        assertEquals(1, low.dropped());
    }

    @Test
    void reportedAgainAtOverridesTheFixedCooldownBothWays() {
        // 表的固定冷却 10（JSON）；报 40 → 冷却内（含 10 之后）不再问；不报 → 固定 10
        int[] asks = {0};
        long[] again = {40};
        NeedLayer.Feasibility f = new NeedLayer.Feasibility() {
            public String infeasible(Need n) {
                if (n != Need.AVOID) return null;
                asks[0]++;
                return "pearlCooldown";
            }

            public long againAt(Need n) {
                return again[0];
            }
        };
        NeedLayer l = new NeedLayer(table());
        Snapshot s = new Snapshot();
        l.update(s, CTX, null, 0, f);
        assertEquals(1, asks[0]);
        for (int t = 1; t < 40; t++) l.update(s, CTX, null, t, f);
        assertEquals(1, asks[0], "no reask before the reported tick 40, although the fixed cooldown is 10");
        assertEquals("pearlCooldown", l.infeasible(Need.AVOID, 39));
        again[0] = -1;
        l.update(s, CTX, null, 40, f);
        assertEquals(2, asks[0]);
        l.update(s, CTX, null, 49, f);
        assertEquals(2, asks[0]);
        l.update(s, CTX, null, 50, f);
        assertEquals(3, asks[0], "unreported: fixed cooldown 10");
    }
}
