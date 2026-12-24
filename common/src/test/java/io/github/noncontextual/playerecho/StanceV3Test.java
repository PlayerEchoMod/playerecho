package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.PrimaryTarget;
import io.github.noncontextual.playerecho.army.LeaderCommands;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.CounterTable;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** stance_v3 §2 §3 §6（AC-STANCE3-1..5 的单元部分）：交战姿态真值表、首领先打不算、首要目标、跟随某玩家、坚守原地、停火的需要限制 */
class StanceV3Test {
    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
    }

    /**
     * 真值表：主动 = 主动目标 ∪ 反击 ∪ 首领正在打的 ∪ 首要目标；被动 = 反击 ∪ 首领正在打的 ∪ 首要目标（路过的敌对怪不打）；停火 = 只有首要目标；
     * 隐身投送途中（HOSTILE）= 原被动规则（敌对怪 ∪ 反击）
     */
    @Test
    void attackableTruthTable() {
        for (OrderView.Gate g : List.of(OrderView.Gate.ENEMY, OrderView.Gate.PASSIVE, OrderView.Gate.CEASEFIRE, OrderView.Gate.HOSTILE))
            for (int bits = 0; bits < 16; bits++) {
                boolean counter = (bits & 1) != 0, leader = (bits & 2) != 0, primary = (bits & 4) != 0, hostileMob = (bits & 8) != 0;
                boolean want = switch (g) {
                    case ENEMY, HOSTILE -> counter || leader || primary || hostileMob;
                    case PASSIVE -> counter || leader || primary;
                    default -> primary;
                };
                assertEquals(want, Stance.gate(g, counter, leader, primary, () -> hostileMob),
                        g + " counter=" + counter + " leader=" + leader + " primary=" + primary + " hostileMob=" + hostileMob);
            }
        // 被动：没打过我们的敌对怪不打，打过之后打
        assertFalse(Stance.gate(OrderView.Gate.PASSIVE, false, false, false, () -> true));
        assertTrue(Stance.gate(OrderView.Gate.PASSIVE, true, false, false, () -> true));
        // 停火：被打（反击记录里）也不还手；首要目标照打
        assertFalse(Stance.gate(OrderView.Gate.CEASEFIRE, true, true, false, () -> true));
        assertTrue(Stance.gate(OrderView.Gate.CEASEFIRE, false, false, true, () -> false));
        // 主动、被动不算「自己那一类」时不问它（惰性）
        assertTrue(Stance.gate(OrderView.Gate.ENEMY, true, false, false, () -> { throw new AssertionError("not needed"); }));
        assertFalse(Stance.gate(OrderView.Gate.PASSIVE, false, false, false, () -> { throw new AssertionError("passive never asks"); }));
    }

    /** 首领正在打的只活 100 tick，反击记录 600 tick，两份互不相干（「首领先打不算」） */
    @Test
    void leaderTargetsAreShortLivedAndSeparate() {
        LeaderArmy a = LeaderArmy.of("null");
        UUID pig = UUID.randomUUID();
        a.leaderTargets.hit(pig, 1000);
        assertTrue(a.leaderTargets.has(pig, 1099));
        assertFalse(a.leaderTargets.has(pig, 1100));
        assertFalse(a.counter.has(pig, 1001), "the leader's own hit must not write the counter record");
        a.counter.hit(pig, 1000);
        assertTrue(a.counter.has(pig, 1599));
        assertFalse(a.counter.has(pig, 1600));
        assertEquals(CounterTable.TTL, 600);
        OrderView v = new OrderView(OrderView.Anchor.LEADER, null, OrderView.Station.FORMATION, OrderView.Gate.PASSIVE, OrderView.Scan.DYNAMIC, null, null, 0, 0,
                new CounterTable(), 1050, a.leaderTargets, Set.of());
        assertTrue(v.leaderHit(pig));
        assertFalse(v.countered(pig));
        assertFalse(v.primary(pig));
    }

    @Test
    void ceasefireStanceRoundTrips() {
        LeaderArmy a = LeaderArmy.of("null");
        assertEquals(1, a.stance(List.of(a.squads[3]), "ceasefire"));
        assertEquals(OrderView.Gate.CEASEFIRE, LeaderOrderSpec.gate(LeaderOrderSpec.get().stance("ceasefire")));
        JsonObject saved = a.file.json();
        LeaderArmy b = LeaderArmy.of("other");
        b.file.read(saved);
        assertEquals("ceasefire", b.squads[3].state.stance());
        assertEquals("停火", LeaderOrderSpec.get().label("ceasefire"));
    }

    /** 首要目标只在牵引区里打（作者 11-08，AC-LAYER-PRIMARY-1）：只有跟随的编队发攻击指令去猎杀，坚守原地 / 驻扎 / 巡逻 / 自由活动都不发 */
    @Test
    void onlyFollowingSquadsHuntPrimaryTargets() {
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        Map<String, Boolean> want = Map.of("follow", true, "stand", false, "hold", false, "patrol", false, "free", false);
        for (var o : spec.orders) assertEquals(want.get(o.id()), PrimaryTarget.huntsPrimary(o), o.id());
        assertEquals(want.keySet(), spec.orders.stream().map(LeaderOrderSpec.Option::id).collect(java.util.stream.Collectors.toSet()), "every order is covered");
        assertTrue(PrimaryTarget.huntsPrimary(null), "an unknown order counts as the default (follow)");
    }

    @Test
    void primaryTargetsSetClearPersistAndGone() {
        LeaderArmy a = LeaderArmy.of("null");
        UUID x = UUID.randomUUID(), y = UUID.randomUUID();
        Map<UUID, String> ids = new LinkedHashMap<>();
        ids.put(x, "X");
        ids.put(y, "Y");
        assertEquals(2, a.primaryPick.primary(null, List.of(a.squads[1], a.squads[2]), ids));
        assertEquals(0, a.primaryPick.primary(null, List.of(a.squads[1]), ids), "same set again changes nothing");
        assertEquals(Set.of(x, y), a.primaryPick.primary(1));
        assertTrue(a.primaryPick.primary(5).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> a.primaryPick.primary(1).add(UUID.randomUUID()), "read API is read-only");
        JsonObject saved = a.file.json();
        assertTrue(saved.getAsJsonObject("primary").has("1"));
        LeaderArmy b = LeaderArmy.of("copy");
        b.file.read(saved);
        assertEquals(Set.of(x, y), b.primaryPick.primary(2));
        assertEquals("Y", b.primaryPick.primaryName(null, y));
        // 真阵亡 / 下线：从所有编队里移除（作者 11-07），空了的编队整项去掉
        assertTrue(PrimaryTarget.primaryGone(null, x, "已阵亡"));
        assertEquals(Set.of(y), a.primaryPick.primary(1));
        assertEquals(Set.of(y), b.primaryPick.primary(2));
        assertFalse(PrimaryTarget.primaryGone(null, x, "已阵亡"));
        assertEquals(1, a.primaryPick.primary(null, List.of(a.squads[1]), Map.of()));
        assertTrue(a.primaryPick.primary(1).isEmpty());
        assertEquals(Set.of(y), a.primaryPick.primary(2));
        PrimaryTarget.primaryGone(null, y, "已下线");
        assertFalse(a.file.json().has("primary"), "nothing left: primary not written");
        assertTrue(a.primaryNames.isEmpty());
    }

    @Test
    void followPlayerOrderRoundTrips() {
        UUID p = UUID.randomUUID();
        UnitOrders.Order o = new UnitOrders.Order("follow", null, null, 7, 0, p, "Steve");
        UnitOrders.Order back = Squad.readOrder(o.json());
        assertEquals(p, back.player());
        assertEquals("Steve", back.playerName());
        assertEquals(0, back.squad());
        assertTrue(o.same(back));
        assertFalse(o.same(new UnitOrders.Order("follow", null, null, 7)), "follow player ≠ follow me");
        assertEquals("跟随 Steve", SquadOps.orderLabel(back));
        assertEquals(p, o.withAnchor(9).player());
        // 不是跟随类的指令不读 player
        JsonObject hold = new UnitOrders.Order("hold", null, null, 3).json();
        hold.addProperty("player", p.toString());
        assertNull(Squad.readOrder(hold).player());
    }

    /** 坚守原地：一项常驻指令，不是系统退回（到场 / 恢复领袖时不被改回跟随我），按自己的点站 */
    @Test
    void standOrder() {
        LeaderOrderSpec.Option st = LeaderOrderSpec.get().order("stand");
        assertNotNull(st);
        assertEquals("区域", st.label());
        assertEquals("区域", LeaderOrderSpec.get().label("hold"));
        assertEquals(OrderView.Station.STAND, LeaderOrderSpec.station(st));
        assertTrue(LeaderOrderSpec.slots(st));
        assertFalse(LeaderArmy.fallback(new UnitOrders.Order("stand", null, null, 0)));
        assertTrue(LeaderArmy.fallback(new UnitOrders.Order("hold", null, null, 0)), "control: the internal hold-here fallback");
        assertEquals("follow", LeaderOrderSpec.get().defOrder());
        LeaderArmy a = LeaderArmy.of("null");
        a.squads[4].set(new UnitOrders.State("active", new UnitOrders.Order("stand", null, null, 5), null));
        LeaderArmy b = LeaderArmy.of("copy");
        b.file.read(a.file.json());
        assertEquals("stand", b.squads[4].state.order().type());
        assertEquals("区域，半径 0 格", SquadOps.orderLabel(b.squads[4].state.order()));
    }

    /** 停火不躲不撤（致死 / 被困照躲）；坚守原地不逃不补给（致死照躲），被推开时不打只走回去；吃喝（回血）都照常 */
    @Test
    void postureNeeds() {
        long lowHp = 1L << SituationTags.index("lowHp"), lethal = 1L << SituationTags.index("voidOrLethalFall"), trapped = 1L << SituationTags.index("trapped");
        assertFalse(NeedLayer.postureAllows(Need.AVOID, lowHp, true, false, false));
        assertTrue(NeedLayer.postureAllows(Need.AVOID, lowHp | lethal, true, false, false));
        assertTrue(NeedLayer.postureAllows(Need.AVOID, trapped, true, false, false));
        assertTrue(NeedLayer.postureAllows(Need.HEAL, lowHp, true, false, false));
        assertTrue(NeedLayer.postureAllows(Need.FIGHT, 0, true, false, false));
        assertFalse(NeedLayer.postureAllows(Need.AVOID, lowHp | trapped, false, true, false));
        assertTrue(NeedLayer.postureAllows(Need.AVOID, lethal, false, true, false));
        assertFalse(NeedLayer.postureAllows(Need.SUPPLY, 0, false, true, false));
        assertTrue(NeedLayer.postureAllows(Need.HEAL, lowHp, false, true, true));
        assertTrue(NeedLayer.postureAllows(Need.FIGHT, 0, false, true, false));
        assertFalse(NeedLayer.postureAllows(Need.FIGHT, 0, false, true, true));
        assertTrue(NeedLayer.postureAllows(Need.COMMAND, 0, false, true, true));
        for (Need n : Need.values()) assertTrue(NeedLayer.postureAllows(n, lowHp, false, false, false), "no posture: " + n);
    }

    @Test
    void targetCommandParses() {
        var a = LeaderCommands.parse("null", "target", "set Alex Steve @1,3");
        assertEquals("target", a.path());
        assertEquals(List.of("set", "Alex", "Steve"), a.args());
        assertEquals("1,3", a.selector());
        assertTrue(LeaderDispatcher.SUBS.contains("target"));
        assertTrue(LeaderCommands.VERBS.stream().anyMatch(v -> v.verb().equals("target") && v.path().equals("target")));
    }
}
