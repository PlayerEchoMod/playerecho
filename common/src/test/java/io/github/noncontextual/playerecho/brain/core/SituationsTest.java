package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.SituationRows;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 情境表执行器（v3.1 §2.3，v3_contracts §1.2，AC-M2-1..3）：脚本事实逐 tick 喂进去，对照标签序列。不用 MC 类
 */
class SituationsTest {
    private static final SituationTags.Context CTX = new SituationTags.Context(8, 6, 4, 200);

    private static HabitView reaction(double tier) {
        Map<String, Double> m = Map.of("tier.reaction", tier);
        return new HabitView() {
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    private static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.self.hp = 20;
        s.self.onGround = true;
        return s;
    }

    /** 每 tick 先改事实再求一次，记下 tag 在不在 */
    private static String sequence(Snapshot s, Situations st, HabitView h, String tag, int ticks, java.util.function.IntConsumer script) {
        StringBuilder b = new StringBuilder();
        for (int t = 0; t < ticks; t++) {
            script.accept(t);
            s.tick = t;
            st.eval(s, CTX, h, t);
            b.append(st.has(tag) ? '1' : '0');
        }
        return b.toString();
    }

    @Test
    void shippedTableKeepsTheOldBitsInOrderAndAddsTheNewTags() {
        List<String> old = List.of("lowHealth", "lowHp", "comboed", "hasTarget", "targetVisible", "targetInReach", "voidOrLethalFall", "commandMove",
                "supplyDue", "eating", "blocking", "airborne", "gliding", "enemyNear", "armorLow");
        for (int i = 0; i < old.size(); i++) assertEquals(i, SituationTags.index(old.get(i)), old.get(i) + " keeps its bit");
        for (String t : List.of("trapped", "leaderLeftWorld", "lethalFallPredicted", "lethalFallSolvable", "sitEscape", "sitHeal", "sitEngage",
                "sitApproach", "sitChase", "hpBand", "outOfScope"))
            assertTrue(Situations.id(t) >= old.size(), t);
        assertEquals(-1, Situations.id("usingItem"));
        assertTrue(Situations.rows().size() <= 64);
        for (int i = 0; i < old.size(); i++) {
            Situations.Row r = Situations.rows().get(i);
            assertEquals(0.5, r.enter());
            assertEquals(0.5, r.exit());
            assertEquals(0, r.notice().ticks(reaction(0)), r.id() + ": old tags have no notice delay");
        }
    }

    /** AC-M2-2：hasTarget 只读目标层；宿主没填目标层的手搭快照退回快照目标 */
    @Test
    void hasTargetReadsTheTargetLayer() {
        Snapshot s = snap();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.pos = new Vec3(30, 0, 0);
        s.targets.add(e);
        Situations st = new Situations();
        st.eval(s, CTX, null, 0);
        assertTrue(st.has("hasTarget"), "no target layer: falls back to the snapshot target");
        s.targetFacts = new TargetFacts(-1, TargetSource.NONE, true, false, "hold");
        st.eval(s, CTX, null, 1);
        assertFalse(st.has("hasTarget"), "target layer says none (e.g. filtered by the hold zone) although a body is in the snapshot");
        s.targets.clear();
        s.targetFacts = new TargetFacts(7, TargetSource.SEEN, true, false, "none");
        st.eval(s, CTX, null, 2);
        assertTrue(st.has("hasTarget"));
        // v3_contracts §7 第 4 条：只自卫放行的贴身攻击者——只在归队的只自卫承诺中不让需要切到打（还手归执行命令的指令技能）；其他只自卫情形照旧算目标（AI 助手 11-05 夜收窄）
        s.targetFacts = new TargetFacts(7, TargetSource.ATTACKER, true, true, "defendOnly");
        st.eval(s, CTX, null, 3);
        assertFalse(st.has("hasTarget"), "defendOnly (on the way somewhere): a close attacker is hit back, not a FIGHT target");
    }

    /**
     * v3_contracts §7：outOfScope 照抄宿主事实，无注意延迟（换需要那一 tick 就要读到）；fix-designs B2：带保持 20 tick——最近 20 tick 内出过界就算
     * （圈外敌人每 4 tick 扫一次，只看本 tick 时换需要那一 tick 常读不到）
     */
    @Test
    void outOfScopeIsTheHostFactWithoutDelayHeldTwentyTicks() {
        Snapshot s = snap();
        Situations st = new Situations();
        st.eval(s, CTX, null, 0);
        assertFalse(st.has("outOfScope"));
        s.outOfScope = true;
        st.eval(s, CTX, null, 1);
        assertTrue(st.has("outOfScope"), "no notice delay");
        s.outOfScope = false;
        for (long t = 2; t <= 21; t++) {
            st.eval(s, CTX, null, t);
            assertTrue(st.has("outOfScope"), "held: last out of scope at t1, now t" + t);
        }
        st.eval(s, CTX, null, 22);
        assertFalse(st.has("outOfScope"), "21 ticks after the last out-of-scope tick: gone");
        s.outOfScope = true;
        st.eval(s, CTX, null, 23);
        s.outOfScope = false;
        st.eval(s, CTX, null, 30);
        assertTrue(st.has("outOfScope"), "a new out-of-scope tick restarts the hold");
    }

    /** 作者 11-06 傍晚暴击流的「对手在进攻」：当前目标 20 tick 内打中过我（宿主 struckBy → targetHitAgo）；别的攻击者、没有目标都不算；无注意延迟 */
    @Test
    void targetAttackingIsAHitByTheCurrentTargetWithinTwentyTicks() {
        Snapshot s = snap();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        s.targets.add(e);
        Situations st = new Situations();
        Map<Integer, Integer> struck = new java.util.HashMap<>(Map.of(7, 10));
        for (int now = 10; now <= 30; now++) {
            s.targetHitAgo = SituationTags.hitAgo(struck, e.id, now);
            st.eval(s, CTX, reaction(0), now);
            assertTrue(st.has("targetAttacking"), "hit by the target at t10, now t" + now);
        }
        s.targetHitAgo = SituationTags.hitAgo(struck, e.id, 31);
        st.eval(s, CTX, reaction(0), 31);
        assertFalse(st.has("targetAttacking"), "21 ticks after the hit: gone");
        struck.clear();
        struck.put(8, 31);
        s.targetHitAgo = SituationTags.hitAgo(struck, e.id, 32);
        st.eval(s, CTX, reaction(0), 32);
        assertFalse(st.has("targetAttacking"), "hit by a different attacker, not the target");
        struck.put(7, 32);
        s.targetHitAgo = SituationTags.hitAgo(struck, e.id, 32);
        st.eval(s, CTX, reaction(0), 32);
        assertTrue(st.has("targetAttacking"), "felt at once: no notice delay even at reaction tier 0");
        s.targets.clear();
        st.eval(s, CTX, reaction(0), 33);
        assertFalse(st.has("targetAttacking"), "no target");
    }

    /** 保持（hold）是表的一列：自定义行、带注意延迟时只从注意到的那一 tick 起算；负数拒绝 */
    @Test
    void holdKeepsANoticedTagForItsTicksOnly() {
        var rows = SituationRows.parse(JsonParser.parseString("""
                {"tags": {"rows": [ {"id": "walls", "fn": "trapped", "enter": 2.5, "exit": 2.5, "notice": {"median0": 2, "median3": 2}, "hold": 3} ]}}""")
                .getAsJsonObject());
        assertEquals(3, rows.get(0).hold());
        Situations st = new Situations(rows);
        Snapshot s = snap();
        // 0 起三面墙（2 起注意到），4 起两面：注意到的最后一 tick 是 3，保持到 6
        int[] walls = {3, 3, 3, 3, 2, 2, 2, 2, 2, 3, 2};
        StringBuilder b = new StringBuilder();
        for (int t = 0; t < walls.length; t++) {
            s.walledSides = walls[t];
            st.eval(s, CTX, null, t);
            b.append(st.has("walls") ? '1' : '0');
        }
        assertEquals("00111110000", b.toString(), "a one-tick blip at 9 is never noticed, so it is not held either");
        assertThrows(IllegalArgumentException.class, () -> SituationRows.parse(JsonParser.parseString(
                "{\"tags\": {\"rows\": [ {\"id\": \"a\", \"fn\": \"trapped\", \"hold\": -1} ]}}").getAsJsonObject()));
    }

    /** AC-M2-3：trapped = 网，或 ≥ 3 面墙；注意延迟按本兵反应档，失去立即消失 */
    @Test
    void trappedNeedsThreeWallsOrAWebAndIsNoticedAfterTheReactionDelay() {
        int fast = new Situations.Notice(8, 2).ticks(reaction(3)), slow = new Situations.Notice(8, 2).ticks(reaction(0));
        assertEquals(2, fast);
        assertEquals(8, slow);
        Snapshot s = snap();
        Situations st = new Situations();
        // 0–1 两面墙；2 起三面（4 起注意到）；8 起只剩两面（当 tick 消失）；10 起进网（12 起注意到）
        String got = sequence(s, st, reaction(3), "trapped", 14, t -> {
            s.walledSides = t < 2 ? 2 : t < 8 ? 3 : 2;
            s.web.trapped = t >= 10;
        });
        assertEquals("00001111000011", got);
        Situations slowSt = new Situations();
        Snapshot s2 = snap();
        String gotSlow = sequence(s2, slowSt, reaction(0), "trapped", 12, t -> s2.walledSides = 3);
        assertEquals("000000001111", gotSlow, "tier 0 notices after 8 ticks");
    }

    @Test
    void leaderLeftWorldIsNoticedLateAndDropsAtOnce() {
        Snapshot s = snap();
        Situations st = new Situations();
        int d = new Situations.Notice(20, 5).ticks(reaction(3));
        assertEquals(5, d);
        String got = sequence(s, st, reaction(3), "leaderLeftWorld", 10, t -> s.leaderElsewhere = t >= 1 && t < 9);
        assertEquals("0000001110", got);
    }

    /** lethalFallPredicted = 旧 voidOrLethalFall；可救与无解按载体做法分开 */
    @Test
    void lethalFallSplitsSolvableFromHopeless() {
        Snapshot s = snap();
        s.self.onGround = false;
        s.self.hp = 6;
        s.descend.falling = true;
        s.descend.fallDamage = 9;
        Situations st = new Situations();
        st.eval(s, CTX, null, 0);
        assertTrue(st.has("lethalFallPredicted"));
        assertTrue(st.has("voidOrLethalFall"), "the old name stays the same predicate");
        assertFalse(st.has("lethalFallSolvable"), "no water, no gear, no ground known: hopeless");
        s.descend.waterNear = new Vec3(2, 0, 0);
        st.eval(s, CTX, null, 1);
        assertFalse(st.has("lethalFallSolvable"), "R1126 A3: same window as Descend.rescueUsable, which needs a known landing height");
        s.descend.groundY = s.self.pos.y() - 20;
        st.eval(s, CTX, null, 2);
        assertTrue(st.has("lethalFallPredicted") && st.has("lethalFallSolvable"), "water reachable by steering");
        s.descend.fallDamage = 2;
        st.eval(s, CTX, null, 3);
        assertFalse(st.has("lethalFallPredicted") || st.has("lethalFallSolvable"), "not lethal");
    }

    private static String sitTag(Situation x) {
        String n = x.name();
        return "sit" + n.charAt(0) + n.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    @Test
    void situationTagsReflectTheClassification() {
        Snapshot s = snap();
        Situations st = new Situations();
        for (Situation x : Situation.values()) {
            s.situation = x;
            s.hpLow = x == Situation.HEAL;
            st.eval(s, CTX, null, x.ordinal());
            if (x != Situation.IDLE) assertTrue(st.has(sitTag(x)), x.name());
            int sits = 0;
            for (Situation y : Situation.values()) if (y != Situation.IDLE && st.has(sitTag(y))) sits++;
            assertEquals(x == Situation.IDLE ? 0 : 1, sits, "one-hot");
            assertEquals(x == Situation.HEAL, st.has("hpBand"));
        }
    }

    /** fix-designs D2：lowHp 带滞回——逃逸线 retreatHp.enter（6）进、retreatHp.exit（10）出（classify 的逃逸桶 s.escapeLow），同 lowHealth 读 hpBand 的写法 */
    @Test
    void lowHpHoldsUntilTheEscapeExitLine() {
        SituationLayer.Thresholds th = new SituationLayer.Thresholds(6, 10, 8, 14, 4, 3.0, SituationLayerTest.GEO);
        SituationLayer layer = new SituationLayer();
        Snapshot s = snap();
        Situations st = new Situations();
        float[] hp = {20, 5, 7, 9, 9.5f, 10, 7};
        StringBuilder b = new StringBuilder();
        for (int t = 0; t < hp.length; t++) {
            s.tick = t;
            s.self.hp = hp[t];
            io.github.noncontextual.playerecho.brain.Brain.classify(s, th, layer);
            st.eval(s, CTX, null, t);
            b.append(st.has("lowHp") ? '1' : '0');
        }
        assertEquals("0111100", b.toString(), "below 6 enters; stays until health + absorption is back at 10; 7 after that does not re-enter");
        Snapshot bare = snap();
        bare.self.hp = 5;
        Situations raw = new Situations();
        raw.eval(bare, CTX, null, 0);
        assertTrue(raw.has("lowHp"), "no situation layer (escapeLow false): the raw line still enters");
    }

    /** fix-designs C3：情境 pressed = (lowHp ∨ comboed) ∧ enemyNear */
    @Test
    void pressedIsLowHpOrComboedWithAnEnemyClose() {
        Snapshot s = snap();
        Situations st = new Situations();
        s.self.hp = 5;
        st.eval(s, CTX, null, 0);
        assertTrue(st.has("lowHp"));
        assertFalse(st.has("pressed"), "low but nobody close");
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = true;
        e.pos = new Vec3(3, 0, 0);
        s.targets.add(e);
        st.eval(s, CTX, null, 1);
        assertTrue(st.has("pressed"));
        e.pos = new Vec3(7, 0, 0);
        st.eval(s, CTX, null, 2);
        assertFalse(st.has("pressed"), "enemy beyond enemyNear (6)");
        e.pos = new Vec3(2, 0, 0);
        s.self.hp = 20;
        st.eval(s, CTX, null, 3);
        assertFalse(st.has("pressed"), "full health, not comboed");
        s.self.hitsInRow = 4;
        st.eval(s, CTX, null, 4);
        assertTrue(st.has("pressed"), "comboed with the enemy close");
    }

    /**
     * fix-designs C3：敌压逃生 = 避险 ∧ pressed（门表事实 ESCAPE_SIT 与空中逃生 AirEscape.needed 同读 SituationTags.pressedAvoid）。
     * 满血致死下落归载体车道 Descend；有食物且敌人靠近时才验证回血的空中「拉开再吃」。
     */
    @Test
    void escapeUnderPressureIsAvoidWithPressedNotALethalFall() {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = true;
        e.pos = new Vec3(2, 0, 0);
        Snapshot fall = snap();
        fall.targets.add(e);
        fall.self.onGround = false;
        fall.descend.falling = true;
        fall.descend.fallDamage = 30;
        assertEquals(Need.AVOID, new NeedLayer().update(fall, CTX, null, 0));
        assertFalse(SituationTags.pressedAvoid(fall), "lethal fall at full health: avoid, but not under enemy pressure");
        assertFalse(AirEscape.needed(fall));
        Snapshot low = snap();
        low.targets.add(e);
        low.self.hp = 5;
        assertEquals(Need.AVOID, new NeedLayer().update(low, CTX, null, 0));
        assertTrue(SituationTags.pressedAvoid(low));
        assertTrue(AirEscape.needed(low));
        low.need = Need.HEAL;
        assertFalse(SituationTags.pressedAvoid(low));
        assertFalse(AirEscape.needed(low), "no healing food to eat after pulling away");
        low.inv.slots.put(ItemIds.HEAL, 1);
        assertTrue(AirEscape.needed(low), "food and a nearby visible enemy: pull away in the air, then eat");
    }

    /** 滞回（enter > exit）：自定义行，取值在两线之间时保持原状态 */
    @Test
    void enterExitHysteresisHoldsInsideTheBand() {
        var rows = SituationRows.parse(JsonParser.parseString("""
                {"tags": {"rows": [ {"id": "walls", "fn": "trapped", "enter": 2.5, "exit": 1.5} ]}}""").getAsJsonObject());
        Situations st = new Situations(rows);
        Snapshot s = snap();
        int[] walls = {0, 2, 3, 2, 2, 1, 2, 3};
        StringBuilder b = new StringBuilder();
        for (int t = 0; t < walls.length; t++) {
            s.walledSides = walls[t];
            st.eval(s, CTX, null, t);
            b.append(st.has("walls") ? '1' : '0');
        }
        assertEquals("00111001", b.toString());
    }

    @Test
    void parseRejectsUnknownFunctionsDuplicatesAndInvertedLines() {
        List<String> bad = new ArrayList<>(List.of(
                "{\"tags\": {\"rows\": [ {\"id\": \"a\", \"fn\": \"noSuchFn\"} ]}}",
                "{\"tags\": {\"rows\": [ {\"id\": \"a\", \"fn\": \"eating\"}, {\"id\": \"a\", \"fn\": \"blocking\"} ]}}",
                "{\"tags\": {\"rows\": [ {\"id\": \"a\", \"fn\": \"trapped\", \"enter\": 1, \"exit\": 2} ]}}",
                "{\"distance\": []}"));
        Consumer<String> rejected = j -> assertThrows(IllegalArgumentException.class, () -> SituationRows.parse(JsonParser.parseString(j).getAsJsonObject()), j);
        bad.forEach(rejected);
    }

    /**
     * AC-M2-6，场景 (f)（发货的 needs.json）：满血贴身打着看得见够得着的敌人，跟随的首领离开本维度 → 注意延迟后执行命令压过打；
     * 残血（逃逸线以下）时避险照旧压过执行命令；首领回来 → 当 tick 标签消失，打重新成立
     */
    @Test
    void scenarioFLeaderLeavingTheWorldMakesCommandWinUnlessLethal() {
        NeedLayer needs = new NeedLayer();
        Snapshot s = snap();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = e.inReach = true;
        e.pos = new Vec3(2, 0, 0);
        e.dist = 2;
        s.targets.add(e);
        s.targetFacts = new TargetFacts(9, TargetSource.SEEN, true, false, "follow");
        int delay = new Situations.Notice(20, 5).ticks(null);
        long left = 20, noticed = -1;
        for (long t = 0; t < 60; t++) {
            s.tick = t;
            s.leaderElsewhere = t >= left;
            Need n = needs.update(s, CTX, null, t, null, 0);
            if (t < left + delay) assertEquals(Need.FIGHT, n, "t" + t);
            else if (noticed < 0 && n == Need.COMMAND) noticed = t;
        }
        assertEquals(left + delay, noticed, "COMMAND from the tick the departure is noticed");
        assertEquals(Need.COMMAND, needs.current());
        s.tick = 60;
        s.leaderElsewhere = false;
        assertEquals(Need.FIGHT, needs.update(s, CTX, null, 60, null, 0), "leader back: COMMAND loses its precondition at once");

        NeedLayer low = new NeedLayer();
        s.self.hp = 5;
        for (long t = 100; t < 160; t++) {
            s.tick = t;
            s.leaderElsewhere = true;
            low.update(s, CTX, null, t, null, 0);
        }
        assertEquals(Need.AVOID, low.current(), "below the escape line with the enemy close: avoid still beats following");
    }

    /** 需要层经 SituationTags.eval 读同一份，也写进 s.tags */
    @Test
    void needLayerEntryWritesTheSnapshotTags() {
        Snapshot s = snap();
        s.self.hp = 5;
        long tags = SituationTags.eval(s, CTX);
        assertEquals(tags, s.tags);
        assertNotEquals(0, tags & 1L << SituationTags.index("lowHealth"));
    }
}
