package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 需要层 N1（brain_model §9）：矩阵求和、argmax、防抖（余量 / 最短保持）、前提失效即重选、从 JSON 读 */
class NeedLayerTest {
    private static final SituationTags.Context CTX = new SituationTags.Context(8, 6, 4, 200);

    private static final String JSON = """
            {"switchMargin": {"value": 0.1, "status": "t"}, "minDwell": 5,
             "needs": {"avoid": {"base": 0, "requires": ["voidOrLethalFall"]},
                       "heal": {"base": 0, "requires": ["lowHealth"]},
                       "fight": {"base": 0, "requires": ["hasTarget"]},
                       "command": {"base": 0, "requires": ["commandMove"]},
                       "supply": {"base": 0, "requires": ["supplyDue"]},
                       "idle": {"base": 0.1, "requires": []}},
             "weights": {"lowHealth": {"heal": 0.7, "fight": -0.2},
                         "hasTarget": {"fight": 0.45},
                         "targetVisible": {"fight": 0.1},
                         "voidOrLethalFall": {"avoid": 2.0},
                         "commandMove": {"command": 0.4},
                         "eating": {"heal": 0.1}}}
            """;

    private static NeedLayer.Table table() {
        return NeedLayer.Table.parse(JsonParser.parseString(JSON).getAsJsonObject());
    }

    private static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.self.hp = 20;
        s.self.onGround = true;
        return s;
    }

    private static Snapshot.EnemyView enemy(boolean visible) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = visible;
        return e;
    }

    private static HabitView habits(Map<String, Double> m) {
        return new HabitView() {
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    @Test
    void detachedScoresPreserveNeedsAndFeasibilityOrder() {
        var inline = new NeedLayer(table());
        var split = new NeedLayer(table());
        var a = snap();
        var b = snap();
        var h = habits(Map.of("need.fight.offset", 0.1));
        var inlineCalls = new java.util.ArrayList<Need>();
        var splitCalls = new java.util.ArrayList<Need>();
        for (int tick = 0; tick < 16; tick++) {
            for (var s : java.util.List.of(a, b)) {
                s.tick = tick;
                s.self.hp = tick < 8 ? 20 : 5;
                s.commandMove = tick != 6;
                s.ceasefire = tick == 7;
                s.targets.clear();
                if (tick >= 4) s.targets.add(enemy(true));
            }
            var detached = split.prepare(b, CTX, h).compute();
            var want = inline.update(a, CTX, h, tick, n -> {
                inlineCalls.add(n);
                return n == Need.HEAL ? "noFeasibleMount" : null;
            }, 0);
            var found = split.finish(b, h, tick, n -> {
                splitCalls.add(n);
                return n == Need.HEAL ? "noFeasibleMount" : null;
            }, 0, detached);
            assertEquals(want, found);
            assertEquals(a.needTags, b.needTags);
            assertArrayEquals(a.needUrgency, b.needUrgency);
            assertEquals(inlineCalls, splitCalls);
        }
    }

    @Test
    void urgencyIsBasePlusMatrixSumAndIneligibleIsMinusInfinity() {
        Snapshot s = snap();
        s.targets.add(enemy(true));
        s.self.hp = 5;
        s.self.usingItem = true;
        s.self.activeConsumable = true;
        NeedLayer l = new NeedLayer(table());
        assertEquals(Need.HEAL, l.update(s, CTX, null, 0));
        assertEquals(0.8, s.needUrgency[Need.HEAL.ordinal()], 1e-9);
        assertEquals(0.35, s.needUrgency[Need.FIGHT.ordinal()], 1e-9);
        assertEquals(0.1, s.needUrgency[Need.IDLE.ordinal()], 1e-9);
        assertEquals(Double.NEGATIVE_INFINITY, s.needUrgency[Need.AVOID.ordinal()]);
        assertEquals(Double.NEGATIVE_INFINITY, s.needUrgency[Need.COMMAND.ordinal()]);
        assertEquals(Need.HEAL, s.need);
        long want = 1L << SituationTags.index("lowHealth") | 1L << SituationTags.index("lowHp") | 1L << SituationTags.index("hasTarget")
                | 1L << SituationTags.index("targetVisible") | 1L << SituationTags.index("eating") | 1L << SituationTags.index("enemyNear")
                | 1L << SituationTags.index("pressed");
        assertEquals(want, s.needTags);
    }

    @Test
    void eatingAndBlockingAreSeparateTags() {
        // v3.1 §2.3（M1-b）：回血 +0.1 只给进食；举盾、拉弓不算进食
        Snapshot eat = snap();
        eat.self.hp = 5;
        eat.self.usingItem = true;
        eat.self.activeConsumable = true;
        eat.self.activeItem = "minecraft:golden_apple";
        new NeedLayer(table()).update(eat, CTX, null, 0);
        assertEquals(0.8, eat.needUrgency[Need.HEAL.ordinal()], 1e-9);
        assertNotEquals(0, eat.needTags & 1L << SituationTags.index("eating"));
        assertEquals(0, eat.needTags & 1L << SituationTags.index("blocking"));
        Snapshot block = snap();
        block.self.hp = 5;
        block.self.usingItem = true;
        block.self.activeItem = ItemIds.SHIELD;
        new NeedLayer(table()).update(block, CTX, null, 0);
        assertEquals(0.7, block.needUrgency[Need.HEAL.ordinal()], 1e-9, "a raised shield adds nothing to heal");
        assertNotEquals(0, block.needTags & 1L << SituationTags.index("blocking"));
        assertEquals(0, block.needTags & 1L << SituationTags.index("eating"));
        Snapshot bow = snap();
        bow.self.usingItem = true;
        bow.self.activeItem = "minecraft:bow";
        new NeedLayer(table()).update(bow, CTX, null, 0);
        assertEquals(0, bow.needTags & (1L << SituationTags.index("eating") | 1L << SituationTags.index("blocking")), "drawing a bow is neither");
        assertEquals(-1, SituationTags.index("usingItem"), "usingItem is gone");
    }

    @Test
    void perUnitOffsetIsAdded() {
        Snapshot s = snap();
        NeedLayer l = new NeedLayer(table());
        l.update(s, CTX, habits(Map.of("need.idle.offset", 0.25)), 0);
        assertEquals(0.35, s.needUrgency[Need.IDLE.ordinal()], 1e-9);
    }

    @Test
    void switchNeedsMarginAndDecayingCommitment() {
        NeedLayer.Table t = table();
        NeedLayer l = new NeedLayer(t);
        Snapshot s = snap();
        assertEquals(Need.IDLE, l.update(s, CTX, null, 0));
        // At tick 1 the current need still adds 0.24 to idle 0.1 + margin 0.1.
        s.commandMove = true;
        assertEquals(Need.IDLE, l.update(s, CTX, null, 1));
        assertEquals(-1, l.lastDwell());
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 4));
        assertEquals(4, l.lastDwell());
        assertEquals(4, l.since());
        // The switch margin remains after the commitment decays.
        s.targets.add(enemy(false));
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 20));
        // visible adds 0.1: fight 0.55 ≥ 0.4 + 0.1
        s.targets.set(0, enemy(true));
        assertEquals(Need.FIGHT, l.update(s, CTX, null, 21));
        assertEquals(17, l.lastDwell());
    }

    @Test
    void habitOverridesMarginAndDwell() {
        NeedLayer l = new NeedLayer(table());
        Snapshot s = snap();
        HabitView h = habits(Map.of("need.minDwell", 0.0, "need.switchMargin", 0.5));
        l.update(s, CTX, h, 0);
        s.commandMove = true;
        // 0.4 < 0.1 + 0.5
        assertEquals(Need.IDLE, l.update(s, CTX, h, 1));
        HabitView loose = habits(Map.of("need.minDwell", 0.0, "need.switchMargin", 0.0));
        assertEquals(Need.COMMAND, l.update(s, CTX, loose, 1));
    }

    @Test
    void lostPreconditionReselectsImmediately() {
        NeedLayer l = new NeedLayer(table());
        Snapshot s = snap();
        s.targets.add(enemy(true));
        assertEquals(Need.FIGHT, l.update(s, CTX, null, 0));
        // target gone one tick later: inside minDwell, still reselected at once
        s.targets.clear();
        assertEquals(Need.IDLE, l.update(s, CTX, null, 1));
        assertEquals(1, l.lastDwell());
        // v3.1 §2.4：致死预测不等最短保持（改前要等到 since + minDwell）
        s.descend.voidFall = true;
        assertEquals(Need.AVOID, l.update(s, CTX, null, 2));
        assertEquals(1, l.lastDwell());
    }

    @Test
    void lethalFallPreservesExistingResponseAndAHighScoreCanSwitchEarly() {
        // v3.1 §2.4（修 NeedLayer 最短保持对致死也生效）：当前需要刚切换 1 tick、承诺 5，致死预测成立当 tick 切到避险
        NeedLayer l = new NeedLayer(table());
        Snapshot s = snap();
        s.commandMove = true;
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 0, null, 0));
        s.targets.add(enemy(true));
        assertEquals(Need.FIGHT, l.update(s, CTX, null, 10, null, 0));
        long since = l.since();
        s.descend.voidFall = true;
        assertEquals(Need.AVOID, l.update(s, CTX, null, since + 1, null, 5.0), "lethal fall one tick after the last switch, commitment 5");
        assertEquals(1, l.lastDwell());
        assertEquals(NeedLayer.Cause.OUTRANKED, l.cause());
        assertEquals(Need.FIGHT, l.previous());
        s.descend.voidFall = false;
        s.self.hp = 20;
        assertEquals(Need.FIGHT, l.update(s, CTX, null, since + 2, null, 0), "lost precondition still reselects at once");
        s.self.hp = 5;
        assertEquals(Need.HEAL, l.update(s, CTX, null, since + 3, null, 0), "heal 0.7 clears fight 0.35 plus margin 0.1 and bonus 0.24");
    }

    /** 带残血 / 连击 / 敌近权重的小表（同发货表的形状，数值钉死，不随发货表调参变） */
    private static final String REACT_JSON = """
            {"switchMargin": 0.1, "minDwell": 10,
             "needs": {"avoid": {"base": 0, "requires": ["voidOrLethalFall", "lowHp", "comboed"]},
                       "heal": {"base": 0, "requires": ["lowHealth", "lowHp"]},
                       "fight": {"base": 0, "requires": ["hasTarget"]},
                       "command": {"base": 0, "requires": ["commandMove"]},
                       "supply": {"base": 0, "requires": ["supplyDue"]},
                       "idle": {"base": 0.1, "requires": []}},
             "weights": {"lowHealth": {"heal": 0.7, "fight": -0.2},
                         "lowHp": {"heal": 0.2, "avoid": 0.4},
                         "comboed": {"avoid": 0.3},
                         "hasTarget": {"fight": 0.5},
                         "targetVisible": {"fight": 0.1},
                         "voidOrLethalFall": {"avoid": 2.0},
                         "commandMove": {"command": 0.4},
                         "enemyNear": {"avoid": 0.8}}}
            """;

    private static NeedLayer.Table reactTable() {
        return NeedLayer.Table.parse(JsonParser.parseString(REACT_JSON).getAsJsonObject());
    }

    /** fix-designs C1【代定】：残血新进入引起的切向避险当 tick 切，不等最短保持；承诺锁照算；不是新进入（敌人后到）的照等最短保持 */
    @Test
    void lowHpEnteringSwitchesWithoutWaitingMinDwell() {
        NeedLayer l = new NeedLayer(reactTable());
        Snapshot s = snap();
        s.targets.add(enemy(true));
        assertEquals(Need.FIGHT, l.update(s, CTX, null, 0, null, 0));
        s.self.hp = 5;
        assertEquals(Need.AVOID, l.update(s, CTX, null, 1, null, 0), "lowHp entered this tick: avoid 1.2 wins at once although FIGHT began 1 tick ago");
        assertEquals(1, l.lastDwell());

        NeedLayer locked = new NeedLayer(reactTable());
        Snapshot k = snap();
        k.targets.add(enemy(true));
        locked.update(k, CTX, null, 0, null, 0);
        k.self.hp = 5;
        assertEquals(Need.FIGHT, locked.update(k, CTX, null, 1, null, 1.0), "the commitment lock still counts (only minDwell is bypassed)");

        NeedLayer late = new NeedLayer(reactTable());
        Snapshot h = snap();
        h.self.hp = 5;
        assertEquals(Need.HEAL, late.update(h, CTX, null, 0, null, 0));
        h.targets.add(enemy(true));
        for (long t = 1; t < 4; t++) assertEquals(Need.HEAL, late.update(h, CTX, null, t, null, 0), "lowHp was already on: commitment still counts (t" + t + ")");
        assertEquals(Need.AVOID, late.update(h, CTX, null, 4, null, 0));
    }

    /** C1：被连击新进入引起的切向避险同样不等（敌人后到本身不算） */
    @Test
    void comboedEnteringBypassesMinDwellForAvoid() {
        NeedLayer l = new NeedLayer(reactTable());
        Snapshot s = snap();
        s.self.hp = 5;
        assertEquals(Need.HEAL, l.update(s, CTX, null, 0, null, 0));
        s.targets.add(enemy(true));
        l.update(s, CTX, null, 1, null, 0);
        assertEquals(Need.HEAL, l.current(), "enemy arrival alone waits");
        s.self.hitsInRow = 4;
        assertEquals(Need.AVOID, l.update(s, CTX, null, 2, null, 0), "comboed entered and raises avoid: switch now");
    }

    /** fix-designs D1：不可行冷却内局面键（该需要的情境位、快捷栏 / 副手物品、当前目标）变了就重问，不变沿用冷却；与该需要无关的标签不算 */
    @Test
    void infeasibleCacheIsInvalidatedWhenTheSceneChanges() {
        NeedLayer l = new NeedLayer(reactTable());
        Snapshot s = snap();
        s.self.hp = 5;
        Snapshot.EnemyView e = enemy(true);
        e.id = 7;
        s.targets.add(e);
        int[] asked = new int[Need.values().length];
        NeedLayer.Feasibility f = n -> {
            asked[n.ordinal()]++;
            return n == Need.AVOID ? "noFeasibleMount" : null;
        };
        int a = Need.AVOID.ordinal();
        assertNotEquals(Need.AVOID, l.update(s, CTX, null, 0, f, 0));
        assertEquals(1, asked[a]);
        l.update(s, CTX, null, 1, f, 0);
        assertEquals(1, asked[a], "nothing changed: the cooldown holds");
        s.inv.hotbarItems[3] = "minecraft:ender_pearl";
        l.update(s, CTX, null, 2, f, 0);
        assertEquals(2, asked[a], "hotbar changed: asked again");
        l.update(s, CTX, null, 3, f, 0);
        assertEquals(2, asked[a]);
        s.inv.offhand = "minecraft:shield";
        l.update(s, CTX, null, 4, f, 0);
        assertEquals(3, asked[a], "offhand changed: asked again");
        e.id = 9;
        l.update(s, CTX, null, 5, f, 0);
        assertEquals(4, asked[a], "target changed: asked again");
        s.commandMove = true;
        l.update(s, CTX, null, 6, f, 0);
        assertEquals(4, asked[a], "a tag avoid does not read (commandMove) changed: the cooldown holds");
        s.self.hitsInRow = 4;
        l.update(s, CTX, null, 7, f, 0);
        assertEquals(5, asked[a], "comboed (an avoid tag) entered: asked again");
        assertEquals("noFeasibleMount", l.infeasible(Need.AVOID, 8));
        for (long t = 8; t < 27; t++) l.update(s, CTX, null, t, f, 0);
        assertEquals(5, asked[a], "unchanged until the cooldown (20) runs out");
        l.update(s, CTX, null, 27, f, 0);
        assertEquals(6, asked[a]);
    }

    /**
     * fix-designs B3【代定】：出界 / 首领离开维度的只自卫回程中（ReturnCommitment.defending → 情境 returnDefending），补给不许插队
     * （need_transitions.json deny 行）；承诺解除后照常切到补给。已在补给时不受影响（只管切入）
     */
    @Test
    void supplyMayNotCutInWhileReturningDefendOnly() {
        NeedLayer l = new NeedLayer(NeedLayer.Table.get());
        Snapshot s = snap();
        s.commandMove = true;
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 0, null, 0));
        s.ret.begin(0, ReturnCommitment.Reason.OUT_OF_SCOPE);
        assertTrue(s.ret.defending());
        s.restock.working = true;
        for (long t = 20; t < 40; t++) assertEquals(Need.COMMAND, l.update(s, CTX, null, t, null, 0), "defend-only return: supply does not cut in (t" + t + ")");
        assertEquals(Double.NEGATIVE_INFINITY, s.needUrgency[Need.SUPPLY.ordinal()]);
        s.ret.release();
        assertEquals(Need.SUPPLY, l.update(s, CTX, null, 40, null, 0), "back in range: supply now");
        s.ret.begin(41, ReturnCommitment.Reason.LEADER_LEFT_WORLD);
        assertEquals(Need.SUPPLY, l.update(s, CTX, null, 41, null, 0), "only cutting in is denied, a running supply need stays");
    }

    @Test
    void armorLowMakesHealEligibleButLosesToAVisibleTarget() {
        // N3 §2.5：穿着的修补护甲 ≤ 15% → 回血成立、+0.5：没敌人时回血（修甲），看得见目标时打（0.6+）；经验瓶不进标签
        NeedLayer.Table t = NeedLayer.Table.get();
        Snapshot s = snap();
        s.mend.mending[1] = true;
        s.mend.armor[1] = 0.10f;
        assertEquals(Need.HEAL, new NeedLayer(t).update(s, CTX, null, 0));
        assertNotEquals(0, s.needTags & 1L << SituationTags.index("armorLow"));
        Snapshot f = snap();
        f.mend.mending[1] = true;
        f.mend.armor[1] = 0.10f;
        f.targets.add(enemy(true));
        assertEquals(Need.FIGHT, new NeedLayer(t).update(f, CTX, null, 0));
        Snapshot plain = snap();
        plain.mend.armor[1] = 0.10f;
        new NeedLayer(t).update(plain, CTX, null, 0);
        assertEquals(0, plain.needTags & 1L << SituationTags.index("armorLow"), "armor without Mending is not armorLow");
    }

    @Test
    void commitmentRaisesTheBarExceptForLethalAvoid() {
        // N3 §2.2：被急迫度超过而切换要 新 ≥ 当前 + 余量 + 承诺；致死预测的避险不看承诺；当前需要前提失效照旧立即重选
        NeedLayer l = new NeedLayer(table());
        Snapshot s = snap();
        s.commandMove = true;
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 0, null, 0));
        // fight 0.55 ≥ command 0.4 + 0.1，但再加承诺 0.2 就不够
        s.targets.add(enemy(true));
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 10, null, 0.2), "commitment 0.2 holds the current need");
        assertEquals(-1, l.lastDwell());
        assertEquals(Need.FIGHT, l.update(s, CTX, null, 11, null, 0));
        assertEquals(NeedLayer.Cause.OUTRANKED, l.cause());
        assertEquals(Need.COMMAND, l.previous());
        s.descend.voidFall = true;
        assertEquals(Need.AVOID, l.update(s, CTX, null, 30, null, 5.0), "a lethal fall ignores any commitment");
        s.descend.voidFall = false;
        s.targets.clear();
        assertEquals(Need.COMMAND, l.update(s, CTX, null, 31, null, 5.0), "lost precondition reselects regardless of commitment");
        assertEquals(NeedLayer.Cause.SATISFIED, l.cause());
        assertEquals(Need.AVOID, l.previous());
    }

    @Test
    void contextNoneKeepsThresholdTagsFalse() {
        Snapshot s = snap();
        s.self.hp = 1;
        s.self.hitsInRow = 50;
        long tags = SituationTags.eval(s, SituationTags.Context.NONE);
        assertEquals(0, tags & (1L << SituationTags.index("lowHealth") | 1L << SituationTags.index("lowHp") | 1L << SituationTags.index("comboed")));
    }

    @Test
    void shippedTableLoadsFromJson() {
        NeedLayer.Table t = NeedLayer.Table.get();
        assertTrue(t.switchMargin() >= 0);
        assertTrue(t.minDwell() >= 0);
        assertEquals(0, t.requires[Need.IDLE.ordinal()], "idle must always be eligible");
        for (Need n : Need.values())
            if (n != Need.IDLE) assertNotEquals(0, t.requires[n.ordinal()], n + " needs a precondition");
        // a calm, idle snapshot picks IDLE; a visible target picks FIGHT
        NeedLayer l = new NeedLayer(t);
        Snapshot s = snap();
        assertEquals(Need.IDLE, l.update(s, CTX, null, 0));
        Snapshot f = snap();
        f.targets.add(enemy(true));
        assertEquals(Need.FIGHT, new NeedLayer(t).update(f, CTX, null, 0));
        // N3 §2.5：残血（5 < 逃逸线 6）且看得见的敌人贴身 → 避险（0.4 + enemyNear 0.8 > 回血 0.7 + 0.2）；敌人在 6 格外 → 回血
        Snapshot a = snap();
        a.targets.add(enemy(true));
        a.self.hp = 5;
        assertEquals(Need.AVOID, new NeedLayer(t).update(a, CTX, null, 0));
        Snapshot h = snap();
        Snapshot.EnemyView far = enemy(true);
        far.pos = new Vec3(7, 0, 0);
        h.targets.add(far);
        h.self.hp = 5;
        assertEquals(Need.HEAL, new NeedLayer(t).update(h, CTX, null, 0));
    }

    @Test
    void shippedNumericWeightsRetainOriginalBitsAndLethalFallWins() {
        var old = JsonParser.parseString("""
                {"switchMargin": 0.1, "minDwell": 10,
                 "needs": {"avoid": {"base": 0, "requires": ["voidOrLethalFall", "lowHp", "comboed", "trapped"]},
                           "heal": {"base": 0, "requires": ["lowHealth", "lowHp", "armorLow"]},
                           "fight": {"base": 0, "requires": ["hasTarget"]},
                           "command": {"base": 0, "requires": ["commandMove", "leaderLeftWorld"]},
                           "supply": {"base": 0, "requires": ["supplyDue", "wantedItemNearby"]}, "idle": {"base": 0.1}},
                 "weights": {"lowHealth": {"heal": 0.7, "fight": -0.2}, "lowHp": {"heal": 0.2, "avoid": 0.4},
                             "comboed": {"avoid": 0.3}, "hasTarget": {"fight": 0.5, "command": -0.1},
                             "targetVisible": {"fight": 0.1}, "targetInReach": {"fight": 0.1}, "voidOrLethalFall": {"avoid": 2.0},
                             "commandMove": {"command": 0.4}, "supplyDue": {"supply": 0.75, "fight": -0.15}, "eating": {"heal": 0.1},
                             "enemyNear": {"avoid": 0.8, "supply": -1.2}, "armorLow": {"heal": 0.5}, "leaderLeftWorld": {"command": 1.0},
                             "wantedItemNearby": {"supply": 0.4}, "trapped": {"avoid": 1.0}}}
                """).getAsJsonObject();
        var original = NeedLayer.Table.parse(old);
        var shipped = NeedLayer.Table.get();
        int[] rows = old.getAsJsonObject("weights").keySet().stream().mapToInt(SituationTags::index).sorted().toArray();
        double[] want = new double[Need.values().length], got = want.clone();
        double[] values = new double[SituationTags.TABLE.size()];
        var transitions = NeedTransitions.get();
        long lethal = 1L << SituationTags.index("voidOrLethalFall");
        long buffLow = 1L << SituationTags.index("buffLow");
        for (int combination = 0; combination < (1 << rows.length); combination++) {
            long tags = 0;
            for (int i = 0; i < rows.length; i++) if ((combination & (1 << i)) != 0) tags |= 1L << rows[i];
            for (Need need : Need.values()) {
                int n = need.ordinal();
                want[n] = Double.NEGATIVE_INFINITY;
                if (original.requires[n] != 0 && (original.requires[n] & tags) == 0) continue;
                double score = original.base[n];
                for (int row : rows) if ((tags & (1L << row)) != 0) score += original.weight[row][n];
                want[n] = score;
            }
            NeedLayer.score(shipped, transitions, null, tags, values, false, false, false, null, null, got);
            assertArrayEquals(want, got);
            if ((tags & lethal) != 0) {
                NeedLayer.score(shipped, transitions, null, tags | buffLow, values, false, false, false, null, null, got);
                double other = Arrays.stream(got, Need.AVOID.ordinal() + 1, got.length).max().orElseThrow();
                assertTrue(got[Need.AVOID.ordinal()] > other, "tag combination " + combination);
            }
        }
    }

    @Test
    void buffCurveClampsAndUsesOnlyEffectsWithMatchingStock() {
        Snapshot s = snap();
        s.restock.boxReady = true;
        s.inv.invisibilityInv = 16;
        var layer = new NeedLayer();
        int supply = Need.SUPPLY.ordinal();
        for (int ticks : new int[]{900, 600, 300, 0}) {
            s.self.invisibilityTicks = ticks;
            s.buff.strengthTicks = 0;
            layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
            assertEquals(0.75 + 0.75 * Math.clamp((600 - ticks) / 600.0, 0, 1), s.needUrgency[supply], 1e-9);
        }
        s.self.invisibilityTicks = 600;
        s.inv.slots.put(Snapshot.BuffView.STRENGTH, 2);
        s.buff.strengthTicks = 300;
        var detached = layer.prepare(s, SituationTags.Context.NONE, null);
        s.buff.strengthTicks = 0;
        layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
        assertEquals(1.50, s.needUrgency[supply], 1e-9);
        layer.finish(s, null, s.tick, null, 0, detached.compute());
        assertEquals(1.125, s.needUrgency[supply], 1e-9, "parallel scoring owns the observed duration");
        s.inv.invisibilityInv = -1;
        s.inv.slots.clear();
        s.restock.boxReady = false;
        layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
        assertEquals(Double.NEGATIVE_INFINITY, s.needUrgency[supply]);
    }

    @Test
    void logisticUsesMidpointSlopeAndMaximum() {
        var json = JsonParser.parseString(JSON).getAsJsonObject();
        var row = JsonParser.parseString("""
                {"supply":{"curve":"logistic","midpoint":300,"slope":-0.1,"max":0.5}}
                """);
        json.getAsJsonObject("weights").add("buffLow", row);
        var layer = new NeedLayer(NeedLayer.Table.parse(json));
        var s = snap();
        s.inv.invisibilityInv = 16;
        s.restock.boxReady = true;
        int supply = Need.SUPPLY.ordinal();
        s.self.invisibilityTicks = 300;
        layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
        assertEquals(0.25, s.needUrgency[supply]);
        s.self.invisibilityTicks = Integer.MAX_VALUE;
        layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
        assertEquals(0.0, s.needUrgency[supply]);
        s.self.invisibilityTicks = 0;
        layer.update(s, SituationTags.Context.NONE, null, ++s.tick);
        assertEquals(0.5, s.needUrgency[supply], 1e-12);
    }

    @Test
    void unknownTagOrNeedIsRejected() {
        String badTag = JSON.replace("\"eating\"", "\"noSuchTag\"");
        assertThrows(IllegalArgumentException.class, () -> NeedLayer.Table.parse(JsonParser.parseString(badTag).getAsJsonObject()));
        String badNeed = JSON.replace("{\"heal\": 0.1}", "{\"sleep\": 0.1}");
        assertThrows(IllegalArgumentException.class, () -> NeedLayer.Table.parse(JsonParser.parseString(badNeed).getAsJsonObject()));
        var missing = JsonParser.parseString(JSON).getAsJsonObject();
        missing.getAsJsonObject("needs").remove("idle");
        assertThrows(IllegalArgumentException.class, () -> NeedLayer.Table.parse(missing));
    }

    @Test
    void mountRoleServesTheNeedsItIsACandidateFor() {
        // 11-05 晚：交战技能只服务交战（N3 §2.1 原意保留）；逃生类可同时进避险与回血（「拉开再吃」，brain_model §5），每次运行只为一个
        MountRole r = MountRole.need(Need.FIGHT);
        assertTrue(r.serves(Need.FIGHT));
        assertFalse(r.serves(Need.HEAL));
        assertFalse(r.serves(Need.IDLE));
        assertFalse(MountRole.REFLEX.serves(Need.FIGHT));
        MountRole gap = MountRole.need(Need.AVOID, Need.HEAL);
        assertTrue(gap.serves(Need.AVOID) && gap.serves(Need.HEAL) && !gap.serves(Need.FIGHT));
        assertThrows(IllegalArgumentException.class, () -> new MountRole(MountRole.Kind.NEED, java.util.Set.of()));
    }

    /** W5R ac_wl_4_escape_lunge：空中判不可行后落地，onGround 变化使缓存立即失效 */
    @Test
    void landingInvalidatesInfeasibleCache() {
        NeedLayer l = new NeedLayer(reactTable());
        Snapshot s = snap();
        s.targets.add(enemy(true));
        s.self.hp = 5;
        s.self.onGround = false;
        int[] calls = {0};
        NeedLayer.Feasibility f = n -> {
            if (n != Need.AVOID) return null;
            calls[0]++;
            return s.self.onGround ? null : "air";
        };
        // t0：空中判 AVOID 不可行，落到 HEAL
        assertEquals(Need.HEAL, l.update(s, CTX, null, 0, f));
        assertEquals(1, calls[0]);
        // t1：仍在空中，命中缓存不重问
        assertEquals(Need.HEAL, l.update(s, CTX, null, 1, f));
        assertEquals(1, calls[0]);
        // t2：落地（onGround false -> true），缓存失效立即重问，AVOID 可行
        s.self.onGround = true;
        l.update(s, CTX, null, 2, f);
        assertEquals(2, calls[0], "onGround change must invalidate infeasible cache");
        assertTrue(s.needUrgency[Need.AVOID.ordinal()] > 0, "AVOID must not stay zeroed after landing");
    }

    @Test void changingSeatsInvalidatesPositiveAndNegativeFeasibility() {
        NeedLayer layer = new NeedLayer(reactTable());
        Snapshot s = snap();
        s.targets.add(enemy(true));
        s.self.hp = 5;
        int[] calls = {0};
        NeedLayer.Feasibility f = n -> {
            if (n != Need.AVOID) return null;
            calls[0]++;
            return s.self.firingFromSeat() ? "passenger" : null;
        };
        layer.update(s, CTX, null, 0, f);
        s.self.vehicle = true;
        layer.update(s, CTX, null, 1, f);
        s.self.mountedFire = true;
        layer.update(s, CTX, null, 2, f);
        assertEquals("passenger", layer.infeasible(Need.AVOID, 2));
        s.self.mountedFire = false;
        layer.update(s, CTX, null, 3, f);
        assertNull(layer.infeasible(Need.AVOID, 3));
        assertEquals(4, calls[0]);
    }
}
