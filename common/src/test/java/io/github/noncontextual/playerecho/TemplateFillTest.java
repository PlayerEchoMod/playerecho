package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderArmyFile;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 编队模板的纯逻辑（design/squad_templates.md，AC-TPL-1、2、3、4、5 ⑦、8 的单元部分） */
class TemplateFillTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-00000000abcd");
    private static final TroopFixture S = TroopFixture.SOLDIER, G = TroopFixture.GENERAL, C = TroopFixture.COMMANDER;

    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
        SquadTemplates.clear();
    }

    private static SquadTemplates.Template tpl(String name, int s, int g, int c, String... persons) {
        var rows = new java.util.ArrayList<Position>();
        if (s != 0) rows.add(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, s));
        if (g != 0) rows.add(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "general").bot, g));
        if (c != 0) rows.add(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "commander").bot, c));
        for (String person : persons) rows.add(Positions.named(person));
        return new SquadTemplates.Template(name, rows);
    }

    /** 生成一名：按 §5.1 算落队，再记成已预定（同 BotSpawning.spawn 在生成那一刻写进 PENDING） */
    private static int spawn(LeaderArmy a, SquadTemplates.Roster r, TroopFixture k) {
        int n = SquadTemplates.joinSquad(a.squads, r, seat(k));
        r.add(n, k.bot, java.util.UUID.randomUUID().toString(), seat(k));
        return n;
    }

    /** AC-TPL-2 ① / AC-TPL-10：没有自建模板时，10 士兵 + 2 将军 + 1 指挥官逐兵落进自己兵种的未编队池；第 1–27 队初始都无绑定 */
    @Test
    void noTemplatesToPools() {
        LeaderArmy a = LeaderArmy.nul();
        for (int i = 0; i < Squad.COUNT; i++) assertNull(a.squads[i].template, "squad " + i);
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        List<TroopFixture> wave = new ArrayList<>();
        for (int i = 0; i < 10; i++) wave.add(S);
        wave.add(G);
        wave.add(G);
        wave.add(C);
        for (TroopFixture k : wave) assertEquals(TroopFixture.pool(k), spawn(a, r, k), k.name());
        assertEquals(10, r.have[Squad.POOL_SOLDIER][S.ordinal()]);
        assertEquals(2, r.have[Squad.POOL_GENERAL][G.ordinal()]);
        assertEquals(1, r.have[Squad.POOL_COMMANDER][C.ordinal()]);
        assertEquals("10 人", SquadTemplates.kind(a.squads[Squad.POOL_SOLDIER], r));
        for (int i = 1; i <= Squad.NUMBERED; i++) assertNull(SquadTemplates.kind(a.squads[i], r), "squad " + i);
        // AC-TPL-11：没有模板队要的人物进入自己的单人队
        assertEquals(Squad.personPool("slicee"), SquadTemplates.joinSquad(a.squads, r, slicee()));
    }

    /**
     * AC-TPL-2 ②：模板 U「士兵 2」在第 5 队、模板 T「指挥官 1、将军 1、士兵 5」在第 7 队，两队士兵都已阵亡：普通生成 8 士兵 → 第 5 队 2、第 7 队 5、
     * 未编队·士兵 1（编号小的自建模板队先，补满后才进池）。③ 预定算进"已有"，第二次补兵时缺额为 0
     */
    @Test
    void customTemplatesFirst() {
        LeaderArmy a = LeaderArmy.nul();
        a.squads[5].template = new Squad.Binding(OWNER, tpl("U", 2, 0, 0));
        a.squads[7].template = new Squad.Binding(OWNER, tpl("T", 5, 1, 1));
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        r.add(7, G.bot, java.util.UUID.randomUUID().toString(), seat(G));
        r.add(7, C.bot, java.util.UUID.randomUUID().toString(), seat(C));
        assertEquals(2, SquadTemplates.missing(a.squads[5], r)[S.ordinal()]);
        assertEquals(5, SquadTemplates.missing(a.squads[7], r)[S.ordinal()]);
        List<Integer> got = new ArrayList<>();
        for (int i = 0; i < 8; i++) got.add(spawn(a, r, S));
        assertEquals(List.of(5, 5, 7, 7, 7, 7, 7, Squad.POOL_SOLDIER), got);
        for (int m : SquadTemplates.missing(a.squads[5], r)) assertEquals(0, m);
        for (int m : SquadTemplates.missing(a.squads[7], r)) assertEquals(0, m);
        // 将军、指挥官：第 7 队已满，进各自的池
        assertEquals(Squad.POOL_GENERAL, spawn(a, r, G));
        assertEquals(Squad.POOL_COMMANDER, spawn(a, r, C));
        // 超编（第 7 队士兵多于模板数）不占补兵名额，也不让缺额变负
        r.add(7, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertEquals(0, SquadTemplates.missing(a.squads[7], r)[S.ordinal()]);
        assertTrue(SquadTemplates.kind(a.squads[7], r).contains("编外 1"), SquadTemplates.kind(a.squads[7], r));
    }

    /** AC-TPL-3 的显示：第 7 队（突击组）死 2 名士兵 → 「模板：突击组 6/8」「缺 士兵 2」；全员阵亡 → 0/8，绑定仍在 */
    @Test
    void kindAndShortfall() {
        LeaderArmy a = LeaderArmy.nul();
        SquadTemplates.Template t = tpl("突击组", 5, 1, 1, "slicee");
        a.squads[7].template = new Squad.Binding(OWNER, t);
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        for (int i = 0; i < 3; i++) r.add(7, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        r.add(7, G.bot, java.util.UUID.randomUUID().toString(), seat(G));
        r.add(7, C.bot, java.util.UUID.randomUUID().toString(), seat(C));
        r.add(7, null, "slicee", slicee());
        String k = SquadTemplates.kind(a.squads[7], r);
        assertTrue(k.startsWith("模板：突击组 6/8"), k);
        assertTrue(k.contains("缺 " + S.label + " 2"), k);
        // 军队的 _slicee 走 NULL 兵路径、收编队命令（TODO 4z2e）：没有提示；只有还是独立重锤手的人物才写
        assertFalse(k.contains("只跟随首领"), k);
        r.standalone.add("slicee");
        assertTrue(SquadTemplates.kind(a.squads[7], r).contains("_slicee 只跟随首领（独立重锤手不收编队命令）"), SquadTemplates.kind(a.squads[7], r));
        assertEquals(6, RosterFixtures.filled(a.squads[7], r));
        String empty = SquadTemplates.kind(a.squads[7], new SquadTemplates.Roster());
        assertTrue(empty.startsWith("模板：突击组 0/8"), empty);
        assertTrue(empty.contains("缺：_slicee（补兵时生成）"), empty);
        // 池与手动队
        r.add(Squad.POOL_SOLDIER, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        r.add(Squad.POOL_SOLDIER, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertEquals("2 人", SquadTemplates.kind(a.squads[Squad.POOL_SOLDIER], r));
        r.add(9, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertEquals("手动 1 人", SquadTemplates.kind(a.squads[9], r));
        assertNull(SquadTemplates.kind(a.squads[10], r));
    }

    /**
     * AC-TPL-5 的显示与落队：_slicee 在手动第 9 队 → 第 7 队说明「_slicee 在第 9 队」、分子不计它、补兵不生成（人物落队跳过已填的、在别队的不算缺）；
     * _slicee 不在场 → 人物步骤落进第 7 队；手动队里阵亡的人物「缺：_slicee（不补充）」
     */
    @Test
    void personSlots() {
        LeaderArmy a = LeaderArmy.nul();
        a.squads[7].template = new Squad.Binding(OWNER, tpl("突击组", 1, 0, 0, "slicee"));
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        r.add(7, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertEquals(7, SquadTemplates.joinSquad(a.squads, r, slicee()));
        r.add(9, null, "slicee", slicee());
        r.add(9, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        String k = SquadTemplates.kind(a.squads[7], r);
        assertTrue(k.startsWith("模板：突击组 1/2"), k);
        assertTrue(k.contains("_slicee 在第 9 队"), k);
        // 人物落队只看没填的位：已在第 7 队时不再指向第 7 队
        r.add(7, null, "slicee", slicee());
        assertEquals(Squad.personPool("slicee"), SquadTemplates.joinSquad(a.squads, r, slicee()));
        // 手动队里阵亡
        a.join("hans", 9);
        a.join("_slicee", 9);
        a.personGone("_slicee");
        assertEquals(List.of("_slicee"), a.squads[9].fallen);
        SquadTemplates.Roster r2 = new SquadTemplates.Roster();
        r2.add(9, S.bot, java.util.UUID.randomUUID().toString(), seat(S));
        assertTrue(SquadTemplates.kind(a.squads[9], r2).contains("缺：_slicee（不补充）"), SquadTemplates.kind(a.squads[9], r2));
        // 没有模板要它时人物进未编队
        a.squads[7].template = null;
        assertEquals(Squad.personPool("slicee"), SquadTemplates.joinSquad(a.squads, new SquadTemplates.Roster(), slicee()));
    }

    /** AC-TPL-1 校验：合计 0、某兵种 &gt;50、不在人物表的 id、同一人物写两次、与内置模板重名、改名撞已有名字被拒；每人每阵营最多 9 个；被覆盖时同名替换 */
    @Test
    void validation() {
        assertNull(SquadTemplates.put(OWNER, "null", tpl("突击组", 5, 1, 1, "slicee")));
        assertNotNull(SquadTemplates.check(tpl("空", 0, 0, 0), "null"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> tpl("多", SquadTemplates.MAX_COUNT + 1, 0, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> tpl("人", 1, 0, 0, "nobody"));
        assertNotNull(SquadTemplates.check(tpl("两个", 1, 0, 0, "slicee", "slicee"), "null"));
        assertNotNull(SquadTemplates.check(tpl("a b", 1, 0, 0), "null"));
        assertNotNull(SquadTemplates.check(tpl("x".repeat(17), 1, 0, 0), "null"));
        assertNull(SquadTemplates.check(tpl("只有人物", 0, 0, 0, "slicee"), "null"));
        assertNull(SquadTemplates.put(OWNER, "null", tpl("乙", 1, 0, 0)));
        assertNotNull(SquadTemplates.rename(OWNER, "null", "乙", "突击组"));
        assertNull(SquadTemplates.put(OWNER, "null", tpl("突击组", 6, 1, 1, "slicee")));
        assertEquals(6, SquadTemplates.find(OWNER, "null", "突击组").count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot));
        assertEquals(2, SquadTemplates.of(OWNER, "null").size());
        for (int i = 3; i <= SquadTemplates.MAX_PER; i++) assertNull(SquadTemplates.put(OWNER, "null", tpl("t" + i, 1, 0, 0)));
        assertNotNull(SquadTemplates.put(OWNER, "null", tpl("第十个", 1, 0, 0)));
        assertEquals(C.label + " 1、" + G.label + " 1、" + S.label + " 6、_slicee", SquadTemplates.find(OWNER, "null", "突击组").summary(LeaderArmy.ROOT_KEYED));
    }

    /** AC-TPL-4（单元）：手动第 9 队成员一个个离开，最后一名走的那一刻撤销（状态回默认、序号升）；模板队与内置模板队空了不撤销 */
    @Test
    void manualSquadDissolves() {
        LeaderArmy a = LeaderArmy.nul();
        a.join("u1", 9);
        a.join("u2", 9);
        a.squads[9].set(new UnitOrders.State("passive", new UnitOrders.Order("hold", null, null, 3), null));
        a.forget("u1");
        assertEquals("passive", a.squads[9].state.stance());
        int seq = a.squads[9].seq;
        a.move("u2", 1);
        assertEquals("active", a.squads[9].state.stance());
        assertEquals("follow", a.squads[9].state.order().type());
        assertEquals(seq + 1, a.squads[9].seq);
        // 模板队：空了照旧保留状态与绑定
        a.squads[7].template = new Squad.Binding(OWNER, tpl("T", 1, 0, 0));
        a.join("u3", 7);
        a.squads[7].set(new UnitOrders.State("passive", new UnitOrders.Order("hold", null, null, 4), null));
        a.forget("u3");
        assertEquals("passive", a.squads[7].state.stance());
        assertNotNull(a.squads[7].template);
        // 池空了也不撤销
        a.join("u4", Squad.POOL_SOLDIER);
        a.squads[Squad.POOL_SOLDIER].set(new UnitOrders.State("passive", a.squads[Squad.POOL_SOLDIER].state.order(), null));
        a.forget("u4");
        assertEquals("passive", a.squads[Squad.POOL_SOLDIER].state.stance());
        // 没有成员离开过的空编队设了指令也不撤销（空编队保留状态，leader_commands §2.1）
        a.squads[12].set(new UnitOrders.State("passive", a.squads[12].state.order(), null));
        a.sweep(n -> true);
        assertEquals("passive", a.squads[12].state.stance());
        // 放进未编队的标记：离开未编队就清掉
        a.join("u5", Squad.POOL_SOLDIER);
        a.placed.add("u5");
        a.move("u5", 4);
        assertFalse(a.placed.contains("u5"));
    }

    /**
     * AC-TPL-5 ⑦（单元）：军队的 _slicee（NULL 兵路径，收编队命令）单独成队 → 没有提示；还是独立重锤手的人物单独成队 → 回执提示「编队命令待 4z2e」；
     * 含通用兵的队没有提示
     */
    @Test
    void personOnlyNote() {
        LeaderArmy a = LeaderArmy.nul();
        a.join("_slicee", 5);
        assertNull(SquadOps.personOnlyNote(a, List.of(a.squads[5]), n -> false));
        String note = SquadOps.personOnlyNote(a, List.of(a.squads[5]), "_slicee"::equals);
        assertNotNull(note);
        assertTrue(note.contains("第 5 队只有 _slicee") && note.contains("编队命令待 4z2e"), note);
        a.join("hans", 6);
        assertNull(SquadOps.personOnlyNote(a, List.of(a.squads[6]), "_slicee"::equals));
        a.join("_slicee", 6);
        assertNull(SquadOps.personOnlyNote(a, List.of(a.squads[6], a.squads[5]), "_slicee"::equals));
    }

    /**
     * AC-TPL-8（单元）：模板（含 persons）、编队 template 快照、fallen、idlefill、人物编队号、"亲手放进未编队"标记写出读回逐项相同；
     */
    @Test
    void persistence() {
        LeaderArmy a = LeaderArmy.nul();
        SquadTemplates.Template t = tpl("突击组", 5, 1, 1, "slicee");
        assertNull(SquadTemplates.put(OWNER, "null", t));
        assertNull(SquadTemplates.put(OWNER, "null", tpl("乙", 2, 0, 0)));
        a.squads[7].template = new Squad.Binding(OWNER, t);
        a.join("_slicee", 9);
        a.squads[7].fell("_slicee");
        a.squads[9].fell("_slicee");
        a.join("hans", Squad.POOL_SOLDIER);
        a.placed.add("hans");
        a.idlefill = false;
        JsonObject root = new JsonObject();
        LeaderArmy.store(root);
        SquadTemplates.store(root);
        String before = a.file.json().toString();
        JsonObject read = JsonParser.parseString(root.toString()).getAsJsonObject();
        LeaderArmyFile.load(read);
        SquadTemplates.load(read);
        LeaderArmy b = LeaderArmy.nul();
        assertEquals(before, b.file.json().toString());
        assertEquals(t, b.squads[7].template.tpl());
        assertEquals(OWNER, b.squads[7].template.owner());
        assertNull(b.squads[1].template);
        assertEquals(List.of("_slicee"), b.squads[9].fallen);
        assertFalse(b.idlefill);
        assertTrue(b.placed.contains("hans"));
        assertEquals(9, b.squadOf("_slicee"));
        assertEquals(List.of(t, tpl("乙", 2, 0, 0)), SquadTemplates.of(OWNER, "null"));
        JsonObject again = new JsonObject();
        SquadTemplates.store(again);
        assertEquals(root.get(SquadTemplates.KEY), again.get(SquadTemplates.KEY));
    }

    /** 模板的 Wraith 计数往返、补缺和未编队分配。 */
    @Test
    void wraithCountAndPool() {
        SquadTemplates.Template t = new SquadTemplates.Template("W", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "wraith").bot, 2)));
        assertEquals(t, RosterFixtures.of(t.json()));
        assertEquals(io.github.noncontextual.playerecho.army.TroopFixture.WRAITH.label + " 2", t.summary(LeaderArmy.ROOT_KEYED));
        LeaderArmy a = LeaderArmy.nul();
        SquadTemplates.Roster r = new SquadTemplates.Roster();
        assertEquals(Squad.POOL_WRAITH, spawn(a, r, TroopFixture.WRAITH));
        a.squads[5].template = new Squad.Binding(OWNER, t);
        assertEquals(5, spawn(a, r, TroopFixture.WRAITH));
        assertEquals(5, spawn(a, r, TroopFixture.WRAITH));
        assertEquals(Squad.POOL_WRAITH, spawn(a, r, TroopFixture.WRAITH));
        assertEquals("模板：W 2/2", SquadTemplates.kind(a.squads[5], r));
    }

    private static io.github.noncontextual.playerecho.unit.Placement seat(io.github.noncontextual.playerecho.army.TroopFixture rank) {
        var row = io.github.noncontextual.playerecho.unit.Position.bot(rank.bot, 1);
        var ref = io.github.noncontextual.playerecho.army.TroopFixture.bot(io.github.noncontextual.playerecho.army.TroopFixture.era(rank.faction, null), rank.key);
        return io.github.noncontextual.playerecho.army.Positions.placement(null, row, ref, null, false);
    }

    private static io.github.noncontextual.playerecho.unit.Placement slicee() {
        return io.github.noncontextual.playerecho.army.SquadPersons.byId("slicee").spec().placement();
    }
}
