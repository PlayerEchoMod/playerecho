package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.LeaderCommands;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.OrderCommands;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 领袖命令框架的结构（AC-CMD-10、15 ②、16 ①、17、18 单元、24 ④，leader_commands §2、§4、§8、§10） */
class LeaderRegistryTest {
    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
    }

    private static JsonObject base() {
        return LeaderOrderSpec.read(LeaderOrderSpec.class.getResourceAsStream(LeaderOrderSpec.RESOURCE));
    }

    private static final UnitOrders.Pt A = new UnitOrders.Pt("minecraft:overworld", 10.5, 64, 20.5, 90f);

    /**
     * AC-CMD-16 ① / AC-CMD-17 ①②：2 种姿态 × 4 种常驻指令（驻扎、自由活动各测带与不带目的地，共 6 种情形）：姿态门槛只由姿态决定，
     * 锚点种类、到点方式、获取半径策略只由指令决定，与 §10.1 表一致（自由活动 = fixed，其余 dynamic）
     */
    @Test
    void orderViewMatrix() {
        LeaderOrderSpec s = LeaderOrderSpec.get();
        String[][] cases = {{"follow", "-"}, {"hold", "-"}, {"hold", "dest"}, {"free", "-"}, {"free", "dest"}, {"patrol", "route"}, {"stand", "-"}};
        OrderView.Anchor[] anchor = {OrderView.Anchor.LEADER, OrderView.Anchor.SELF, OrderView.Anchor.SELF, OrderView.Anchor.SELF, OrderView.Anchor.POINT,
                OrderView.Anchor.ROUTE, OrderView.Anchor.SELF};
        int n = 0;
        for (LeaderOrderSpec.Option st : s.stances) {
            for (int i = 0; i < cases.length; i++) {
                LeaderOrderSpec.Option o = s.order(cases[i][0]);
                boolean dest = !cases[i][1].equals("-");
                assertEquals(st.id().equals("passive") ? OrderView.Gate.PASSIVE : st.id().equals("ceasefire") ? OrderView.Gate.CEASEFIRE : OrderView.Gate.ENEMY,
                        LeaderOrderSpec.gate(st));
                assertEquals(anchor[i], LeaderOrderSpec.anchor(o, dest, true), cases[i][0] + " " + cases[i][1]);
                assertEquals(o.id().equals("free") ? OrderView.Station.WANDER : o.id().equals("stand") ? OrderView.Station.STAND : OrderView.Station.FORMATION,
                        LeaderOrderSpec.station(o));
                assertEquals(o.id().equals("free") ? OrderView.Scan.FIXED : OrderView.Scan.DYNAMIC, LeaderOrderSpec.scan(o));
                n++;
            }
        }
        assertEquals(21, n);
        // 移动命令按允许的移动由少到多排（作者 11-07：坚守原地 · 驻扎 · 跟随 · 巡逻 · 自由活动）；出兵默认仍是跟随我
        assertEquals(List.of("stand", "hold", "follow", "patrol", "free"), s.orders.stream().map(LeaderOrderSpec.Option::id).toList());
        // 目的地 / 路线在别的维度 → 就地点；跟随我不受影响
        for (String id : List.of("hold", "free", "patrol")) assertEquals(OrderView.Anchor.LOCAL, LeaderOrderSpec.anchor(s.order(id), true, false), id);
        assertEquals(OrderView.Anchor.LEADER, LeaderOrderSpec.anchor(s.order("follow"), false, false));
        // 出兵默认 = 第一个姿态 + 第一个锚点为领袖的指令
        assertEquals("active", s.defStance());
        assertEquals("follow", s.defOrder());
    }

    @Test
    void loadValidation() {
        JsonObject bad = base();
        bad.getAsJsonArray("stances").get(0).getAsJsonObject().getAsJsonObject("effects").addProperty("target", "nobody");
        var e = assertThrows(IllegalArgumentException.class, () -> OrderFixtures.install(bad));
        assertTrue(e.getMessage().contains("$.stances[0].effects.target"), e.getMessage());
        JsonObject dup = base();
        JsonArray od = dup.getAsJsonArray("orders");
        od.add(od.get(1).deepCopy());
        assertThrows(IllegalArgumentException.class, () -> OrderFixtures.install(dup));
        // 面板格不在数据里（stance_v3 §7：交战姿态 / 移动命令各在自己的属性页上按列表顺序排）：旧数据带 cell 照样加载
        JsonObject cell = base();
        cell.getAsJsonArray("orders").get(1).getAsJsonObject().addProperty("cell", 18);
        assertDoesNotThrow(() -> OrderFixtures.install(cell));
        JsonObject icon = base();
        icon.getAsJsonArray("orders").get(2).getAsJsonObject().remove("icon");
        assertThrows(IllegalArgumentException.class, () -> OrderFixtures.install(icon));
        JsonObject param = base();
        param.getAsJsonArray("orders").get(3).getAsJsonObject().getAsJsonArray("params").add("region");
        assertThrows(IllegalArgumentException.class, () -> OrderFixtures.install(param));
        // 校验失败保留旧配置
        assertNotNull(LeaderOrderSpec.get().stance("passive"));
        // 阵营 id 与子命令重名
        assertThrows(IllegalArgumentException.class, () -> LeaderDispatcher.validate(List.of("order")));
        assertThrows(IllegalArgumentException.class, () -> LeaderDispatcher.validate(List.of("stance")));
    }

    /** AC-CMD-15 ②（解析部分）：尾部 @… 单独取出（move 写法 CMDV2-1213 删） */
    @Test
    void selectorParse() {
        LeaderDispatcher.Action a = LeaderCommands.parse(null, "order", "area 1 2 3 @1,3,5");
        assertEquals("1,3,5", a.selector());
        assertEquals(List.of("area", "1", "2", "3"), a.args());
        assertNull(LeaderCommands.parse(null, "stance", "passive").selector());
        assertEquals("all", LeaderCommands.parse("null", "stance", "passive @all").selector());
        assertEquals("名下全部", LeaderDispatcher.groupLabel(null, "all", List.of()));
        assertEquals("本军全部", LeaderDispatcher.groupLabel("null", "all", List.of()));
        LeaderArmy army = LeaderArmy.nul();
        assertEquals("第1队、未编队", LeaderDispatcher.groupLabel(null, "1,0",
                java.util.stream.IntStream.concat(java.util.stream.IntStream.of(1), java.util.Arrays.stream(Squad.POOLS))
                        .mapToObj(n -> army.squads[n]).toList()));
        assertEquals("第1队、未编队：" + TroopFixture.SOLDIER.label, LeaderDispatcher.groupLabel(null, "1,0s", List.of(army.squads[1], army.squads[28])));
    }

    /** AC-CMD-17 ③：下指令前后姿态字段不变；切姿态前后指令字段、各点、路线不变 */
    @Test
    void stanceTimesOrder() {
        LeaderArmy army = LeaderArmy.nul();
        Squad s = army.squads[1];
        army.order(null, List.of(s), new UnitOrders.Order("hold", A, null, army.id()), 0);
        UnitOrders.Order before = s.state.order();
        assertEquals(1, army.stance(List.of(s), "passive"));
        assertTrue(s.state.order() == before, "stance changed the order");
        army.order(null, List.of(s), new UnitOrders.Order("free", null, null, army.id()), 0);
        assertEquals("passive", s.state.stance());
        // 其它编队不受影响（C4）
        assertEquals("active", army.squads[2].state.stance());
        assertEquals("follow", army.squads[2].state.order().type());
    }

    /** AC-CMD-18 单元：编队状态里没有队列字段；连下两条常驻指令后状态 = 只下第二条的状态 */
    @Test
    void noQueue() {
        for (Field f : UnitOrders.State.class.getDeclaredFields())
            if (!Modifier.isStatic(f.getModifiers())) assertFalse(List.class.isAssignableFrom(f.getType()) || f.getType().isArray(), "queue field " + f.getName());
        LeaderArmy a = LeaderArmy.nul(), b = LeaderArmy.of("other");
        UnitOrders.Route r = new UnitOrders.Route("minecraft:overworld", true, List.of(A, new UnitOrders.Pt("minecraft:overworld", 40, 64, 20, 0), new UnitOrders.Pt("minecraft:overworld", 40, 64, 50, 0)));
        a.order(null, List.of(a.squads[1]), new UnitOrders.Order("hold", A, null, 7), 0);
        a.order(null, List.of(a.squads[1]), new UnitOrders.Order("patrol", null, r, 8), 0);
        b.order(null, List.of(b.squads[1]), new UnitOrders.Order("patrol", null, r, 8), 0);
        assertEquals(b.squads[1].state, a.squads[1].state);
    }

    /** AC-CMD-24 ④：设值动作 dispatch(a); dispatch(a) 后的状态 = dispatch(a) 后的状态（序号不升） */
    @Test
    void idempotentSetters() {
        LeaderArmy army = LeaderArmy.nul();
        List<Squad> all = List.of(army.squads);
        army.stance(all, "passive");
        String once = army.file.json().toString();
        assertEquals(0, army.stance(all, "passive"));
        assertEquals(once, army.file.json().toString());
        for (UnitOrders.Order o : List.of(new UnitOrders.Order("hold", null, null, 1), new UnitOrders.Order("hold", A, null, 2), new UnitOrders.Order("free", null, null, 3),
                new UnitOrders.Order("free", A, null, 4), new UnitOrders.Order("follow", null, null, 5))) {
            assertFalse(army.order(null, all, o, 0).isEmpty(), o.type());
            String after = army.file.json().toString();
            // 同一条再发一次（锚点编号不同也算同一条）：不改、不升序号
            assertTrue(army.order(null, all, new UnitOrders.Order(o.type(), o.dest(), o.route(), 99), 0).isEmpty(), o.type() + " again");
            assertEquals(after, army.file.json().toString(), o.type());
        }
    }

    /** C3：攻击替换常驻指令时记下回退；攻击中再攻击（换目标）保留同一个回退；结束回到原指令；攻击中下常驻指令 = 攻击结束、不回退 */
    @Test
    void attackRevert() {
        LeaderArmy army = LeaderArmy.nul();
        Squad s = army.squads[1];
        army.order(null, List.of(s), new UnitOrders.Order("hold", A, null, army.id()), 0);
        UnitOrders.Order hold = s.state.order();
        s.set(new UnitOrders.State(s.state.stance(), s.state.order(), new UnitOrders.Temp("attack", 1, UUID.randomUUID(), "C", A, s.state.order())));
        s.set(new UnitOrders.State(s.state.stance(), s.state.order(), new UnitOrders.Temp("attack", 2, UUID.randomUUID(), "D", A, s.state.temp().fallback())));
        assertTrue(s.state.temp().fallback() == hold);
        int seq = s.seq;
        army.revert(null, s);
        assertNull(s.state.temp());
        assertTrue(s.state.order() == hold);
        assertEquals(seq + 1, s.seq);
        s.set(new UnitOrders.State(s.state.stance(), s.state.order(), new UnitOrders.Temp("attack", 3, UUID.randomUUID(), "E", A, s.state.order())));
        UnitOrders.Order free = new UnitOrders.Order("free", null, null, army.id());
        assertEquals(1, army.order(null, List.of(s), free, 0).size());
        assertNull(s.state.temp());
        assertEquals("free", s.state.order().type());
        // 同一常驻指令在攻击中再下一次也算换（攻击结束），不是"已经是"
        s.set(new UnitOrders.State(s.state.stance(), s.state.order(), new UnitOrders.Temp("attack", 4, UUID.randomUUID(), "F", A, s.state.order())));
        assertEquals(1, army.order(null, List.of(s), free, 0).size());
    }

    /** 巡逻路线的前进：首尾相连 A B C A …，来回走 A B C B A B … */
    @Test
    void routeNext() {
        UnitOrders.Pt b = new UnitOrders.Pt("w", 1, 0, 0, 0), c = new UnitOrders.Pt("w", 2, 0, 0, 0);
        UnitOrders.Route loop = new UnitOrders.Route("w", true, List.of(A, b, c)), line = new UnitOrders.Route("w", false, List.of(A, b, c));
        StringBuilder l = new StringBuilder(), m = new StringBuilder();
        int[] s = {0, 1}, t = {0, 1};
        for (int i = 0; i < 7; i++) {
            l.append(s[0]);
            m.append(t[0]);
            s = loop.next(s[0], s[1]);
            t = line.next(t[0], t[1]);
        }
        assertEquals("0120120", l.toString());
        assertEquals("0121012", m.toString());
    }

    /**
     * AC-CMD-10 ①②③（单元部分）：写出再读回逐项相同（各编队姿态、常驻指令与目的地、路线、各兵点、成员）；攻击读回为回退指令；
     */
    @Test
    void leaderOrdersRoundTrip() {
        JsonObject root = new JsonObject();
        LeaderArmyFile.load(root);
        LeaderArmy a = LeaderArmy.nul();
        for (Squad s : a.squads) {
            assertEquals("active", s.state.stance());
            assertEquals("follow", s.state.order().type());
        }
        UnitOrders.Route r = new UnitOrders.Route("minecraft:overworld", true, List.of(A, new UnitOrders.Pt("minecraft:overworld", 40, 64, 20, 0), new UnitOrders.Pt("minecraft:overworld", 40, 64, 50, 0)));
        a.stance(List.of(a.squads[1]), "passive");
        a.squads[1].set(new UnitOrders.State("passive", new UnitOrders.Order("hold", new UnitOrders.Pt("minecraft:the_nether", 1.5, 64, -3.5, 90f), null, 3), null));
        a.squads[2].set(new UnitOrders.State("active", new UnitOrders.Order("patrol", null, r, 4), null));
        a.squads[3].set(new UnitOrders.State("active", new UnitOrders.Order("hold", null, null, 5), null));
        UnitOrders.Order freeAt = new UnitOrders.Order("free", A, null, 6);
        a.squads[4].set(new UnitOrders.State("active", freeAt, new UnitOrders.Temp("attack", 9, UUID.randomUUID(), "C", A, freeAt)));
        a.join("unit1", 3);
        a.join("unit2", 3);
        a.join("unit3", 0);
        a.pts("unit1").hold.put("minecraft:overworld", new UnitOrders.Pt("minecraft:overworld", 1, 2, 3, 0));
        a.pts("unit2").hold.put("minecraft:overworld", new UnitOrders.Pt("minecraft:overworld", 7, 8, 9, 0));
        a.pts("unit2").slot = new UnitOrders.Pt("minecraft:the_nether", 4, 5, 6, 10);
        a.counter.hit(UUID.randomUUID(), 0);
        String before = a.file.json().toString();
        LeaderArmy.store(root);
        LeaderArmyFile.load(JsonParser.parseString(root.toString()).getAsJsonObject());
        LeaderArmy b = LeaderArmy.nul();
        assertEquals(before, b.file.json().toString());
        assertNull(b.squads[4].state.temp());
        assertTrue(b.squads[4].state.order().same(freeAt));
        assertEquals(0, b.counter.size(0));
        assertEquals(3, b.squadOf("unit2"));
        assertEquals(0, b.squadOf("unit3"));
        // 上一版存档
    }

    /** 审计 #9：存档里巡逻路线缺 pts / loop、pts 为空或路点坐标非有限数时，读档不抛异常，这一编队回默认指令（跟随我），其余编队照常 */
    @Test
    void badRouteLoad() {
        for (String bad : new String[]{"pts", "loop", "empty", "nan"}) {
            LeaderArmyFile.load(new JsonObject());
            LeaderArmy a = LeaderArmy.nul();
            UnitOrders.Route r = new UnitOrders.Route("minecraft:overworld", true, List.of(A, new UnitOrders.Pt("minecraft:overworld", 40, 64, 20, 0)));
            a.squads[2].set(new UnitOrders.State("active", new UnitOrders.Order("patrol", null, r, 4), null));
            a.squads[3].set(new UnitOrders.State("passive", new UnitOrders.Order("hold", null, null, 5), null));
            JsonObject root = new JsonObject();
            LeaderArmy.store(root);
            String js = root.toString();
            int i = js.indexOf("\"route\":{");
            assertTrue(i > 0, js);
            String route = js.substring(i, js.indexOf("]", i) + 1);
            String broken = switch (bad) {
                case "pts" -> route.replaceAll(",?\"pts\":\\[.*\\]", "");
                case "loop" -> route.replace("\"loop\":true,", "");
                case "empty" -> route.replaceAll("\"pts\":\\[.*\\]", "\"pts\":[]");
                default -> route.replaceFirst("\"x\":[-0-9.E]+", "\"x\":\"NaN\"");
            };
            assertNotEquals(route, broken, bad);
            LeaderArmyFile.load(JsonParser.parseString(js.replace(route, broken)).getAsJsonObject());
            LeaderArmy b = LeaderArmy.nul();
            assertEquals("follow", b.squads[2].state.order().type(), bad);
            assertEquals("passive", b.squads[3].state.stance(), bad);
            assertEquals("hold", b.squads[3].state.order().type(), bad);
        }
    }

    /** 默认填充（squad_templates §3）：第 1–27 队、未编队兵种池和人物单人队；池的编号与命令写法 */
    @Test
    void defaultFill() {
        assertEquals(Squad.POOL_SOLDIER, TroopFixture.pool(TroopFixture.SOLDIER));
        assertEquals(Squad.POOL_GENERAL, TroopFixture.pool(TroopFixture.GENERAL));
        assertEquals(Squad.POOL_COMMANDER, TroopFixture.pool(TroopFixture.COMMANDER));
        assertEquals(Squad.POOL_WRAITH, TroopFixture.pool(TroopFixture.WRAITH));
        assertEquals(Squad.COUNT, LeaderArmy.nul().squads.length);
        assertEquals("未编队：" + TroopFixture.WRAITH.label, LeaderArmy.nul().squads[Squad.POOL_WRAITH].label());
        assertEquals("未编队：" + TroopFixture.SOLDIER.label, LeaderArmy.nul().squads[Squad.POOL_SOLDIER].label());
        assertFalse(Squad.exists("null", Squad.SPECIAL));
        assertEquals("第 7 队", LeaderArmy.nul().squads[7].spaced());
        assertArrayEquals(Squad.POOLS, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0"));
        assertEquals(28, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0s")[0]);
        assertEquals(29, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0g")[0]);
        assertEquals(30, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0c")[0]);
        assertArrayEquals(new int[]{36, 37, 159}, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0p"));
        assertArrayEquals(new int[]{36, 37, 159}, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0特殊"));
        assertArrayEquals(new int[]{36}, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0slicee"));
        assertArrayEquals(new int[]{37}, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0underscore"));
        assertEquals(31, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "0w")[0]);
        assertEquals("0w", Squad.token(LeaderArmy.ROOT_KEYED, 31));
        assertEquals(27, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "27")[0]);
        assertEquals(-1, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "28")[0]);
        assertEquals(-1, LeaderDispatcher.parseSquad(LeaderArmy.ROOT_KEYED, "x")[0]);
    }

    @Test
    void radiusSurvivesSavingAndCountsAsAChange() {
        assertEquals(List.of("stand", "hold", "hold", "free", "free"), java.util.stream.IntStream.of(0, 1, 7, 8, 128).mapToObj(OrderCommands::areaType).toList());
        UnitOrders.Order o = new UnitOrders.Order("hold", A, null, 4).withRadius(6);
        assertEquals(6, Squad.readOrder(o.json()).radius());
        assertFalse(o.same(o.withRadius(5)));
        assertTrue(o.same(o.withAnchor(9)));
        assertEquals("区域，半径 6 格", io.github.noncontextual.playerecho.army.SquadOps.orderLabel(o));
        assertEquals("跟随第 3 队，半径 12 格", io.github.noncontextual.playerecho.army.SquadOps.orderLabel(new UnitOrders.Order("follow", null, null, 0, 3).withRadius(12)));
    }
}
