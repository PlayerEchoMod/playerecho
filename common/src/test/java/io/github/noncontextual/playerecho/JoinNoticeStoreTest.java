package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.WorldFixtures;
import io.github.noncontextual.playerecho.dev.PvpSpar;
import io.github.noncontextual.playerecho.ui.JoinNotice;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.world.JoinNoticeStore;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 进入世界提示的存档记录（docs/design/join_notice_1117.md）：每人每个 mod 版本一次、版本比较、本版升级的内置 kit 名单 */
class JoinNoticeStoreTest {
    private static final String P = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", Q = "another-player";

    private static Map<String, Integer> kits(int a, int b) {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("troop:law_lawman.lettuce", a);
        m.put("nether:clownpierce", b);
        return m;
    }

    @Test void oncePerModVersionAndAnyOtherRecordedVersionShowsAgain() {
        JsonObject root = new JsonObject();
        assertTrue(JoinNoticeStore.due(root, P, "0.9.7"));
        JoinNoticeStore.markSeen(root, P, "0.9.7", kits(1, 1));
        JsonObject reread = JsonParser.parseString(root.toString()).getAsJsonObject();
        assertFalse(JoinNoticeStore.due(reread, P, "0.9.7"), "same version: not again, also after a reload");
        assertTrue(JoinNoticeStore.due(reread, Q, "0.9.7"), "per player");
        assertTrue(JoinNoticeStore.due(reread, P, "0.9.8"), "newer version");
        assertTrue(JoinNoticeStore.due(reread, P, "0.9.6"), "older version (rolled back) also counts as different");
    }

    @Test void oldNoticeKeyIsNotRead() {
        JsonObject root = JsonParser.parseString("{\"leaderKitUpdateNotices\":{\"" + P + "\":3}}").getAsJsonObject();
        assertTrue(JoinNoticeStore.due(root, P, "0.9.7"));
        JoinNoticeStore.markSeen(root, P, "0.9.7", kits(1, 1));
        assertEquals(3, root.getAsJsonObject("leaderKitUpdateNotices").get(P).getAsInt(), "old key stays untouched");
    }

    @Test void bumpListComparesWithWhatThePlayerSawLast() {
        JsonObject root = new JsonObject();
        assertTrue(JoinNoticeStore.kitsLoaded(root, kits(1, 1), List.of(), "0.9.6"));
        JoinNoticeStore.markSeen(root, P, "0.9.6", kits(1, 1));
        assertFalse(JoinNoticeStore.kitsLoaded(root, kits(1, 1), List.of(), "0.9.6"), "same versions: nothing to save");
        assertTrue(WorldFixtures.bumped(root, P, kits(1, 1), "0.9.6").isEmpty());
        // 0.9.7 升了 LAW：他和新来的人都列 LAW
        assertTrue(JoinNoticeStore.kitsLoaded(root, kits(2, 1), List.of(), "0.9.7"));
        assertEquals(List.of("troop:law_lawman.lettuce"), WorldFixtures.bumped(root, P, kits(2, 1), "0.9.7"));
        assertEquals(List.of("troop:law_lawman.lettuce"), WorldFixtures.bumped(root, Q, kits(2, 1), "0.9.7"), "no record: this version's bumps");
        // 他没进 0.9.7，0.9.8 又升了下界王国：两套都列；新来的人只列 0.9.8 升的
        assertTrue(JoinNoticeStore.kitsLoaded(root, kits(2, 2), List.of(), "0.9.8"));
        assertEquals(List.of("troop:law_lawman.lettuce", "nether:clownpierce"), WorldFixtures.bumped(root, P, kits(2, 2), "0.9.8"));
        assertEquals(List.of("nether:clownpierce"), WorldFixtures.bumped(root, Q, kits(2, 2), "0.9.8"));
        JoinNoticeStore.markSeen(root, P, "0.9.8", kits(2, 2));
        assertTrue(WorldFixtures.bumped(root, P, kits(2, 2), "0.9.8").isEmpty());
    }

    @Test void firstRunWithoutSnapshotKnowsOnlyTheUpgradedOrKeptOverrides() {
        JsonObject root = new JsonObject();
        assertTrue(JoinNoticeStore.kitsLoaded(root, kits(3, 3), List.of("nether:clownpierce"), "0.9.7"));
        assertEquals(List.of("nether:clownpierce"), JoinNoticeStore.bumpedIn(root, kits(3, 3), "0.9.7"));
        assertTrue(JoinNoticeStore.bumpedIn(root, kits(3, 3), "0.9.8").isEmpty(), "bumps belong to the version they happened in");
    }

    @Test void newBuiltinKitIsNotAnUpgrade() {
        JsonObject root = new JsonObject();
        Map<String, Integer> before = new LinkedHashMap<>(Map.of("troop:law_lawman.lettuce", 1));
        JoinNoticeStore.kitsLoaded(root, before, List.of(), "0.9.6");
        JoinNoticeStore.markSeen(root, P, "0.9.6", before);
        JoinNoticeStore.kitsLoaded(root, kits(1, 5), List.of(), "0.9.7");
        assertTrue(WorldFixtures.bumped(root, P, kits(1, 5), "0.9.7").isEmpty());
        assertTrue(JoinNoticeStore.bumpedIn(root, kits(1, 5), "0.9.7").isEmpty());
    }

    @Test void splitSeparatesEditedFromReplaced() {
        var s = JoinNoticeStore.split(List.of("a", "b", "c"), Set.of("b")::contains);
        assertEquals(List.of("a", "c"), s.fresh());
        assertEquals(List.of("b"), s.kept());
    }

    /** 文字资源：每行一个键、都有 text；推荐玩法里的兵数上限与代码同源（UnitCap.MAX） */
    @Test void textResourceIsWellFormedAndTheUnitCapMatchesCode() throws Exception {
        JsonObject t;
        try (var in = JoinNoticeStoreTest.class.getResourceAsStream(JoinNotice.RESOURCE)) {
            assertNotNull(in);
            t = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        for (var e : t.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            assertTrue(e.getValue().getAsJsonObject().has("text"), e.getKey());
            assertTrue(e.getValue().getAsJsonObject().has("ops"), e.getKey());
            String s = e.getValue().getAsJsonObject().get("text").getAsString();
            assertEquals(s.chars().filter(c -> c == '{').count(), s.chars().filter(c -> c == '}').count(), e.getKey());
        }
        assertTrue(JoinNotice.fill(t.getAsJsonObject("playLoad").get("text").getAsString()).contains("最高 " + UnitCap.MAX), "hard cap in the text = UnitCap.MAX");
        for (var e : t.entrySet())
            if (e.getValue() instanceof JsonObject line && line.has("text"))
                assertFalse(JoinNotice.fill(line.get("text").getAsString()).matches("(?s).*%[A-Za-z]+%.*"), e.getKey() + ": unknown placeholder");
        assertFalse(t.getAsJsonObject("header").get("ops").getAsBoolean());
        assertTrue(t.getAsJsonObject("kit").get("ops").getAsBoolean(), "kit only for operators (owner 11-06 night)");
        assertTrue(t.getAsJsonObject("summon").get("ops").getAsBoolean(), "summon only for operators");
    }

    /** 欢迎语陪练行（CONSTRAINTS C26同步测试）：每条可点的命令都走真命令树（管理员命令源）完整解析；开打那条把选项交给 PvpSpar.check（= 命令执行时的同一套检查），
     * 结束那条必须落在字面量 stop 上；kit 与等级范围走占位符，填出来的范围是「小–大」 */
    @Test void sparLineRunsThroughTheRealCommandTree() throws Exception {
        String raw = text().getAsJsonObject("spar").get("text").getAsString();
        for (String token : List.of("%kits%", "%levelMin%–%levelMax%")) assertTrue(raw.contains(token), "spar line reads " + token + " from code");
        assertSparCommandsParse(raw);
        String filled = JoinNotice.fill(raw);
        assertTrue(filled.contains(String.join(" / ", io.github.noncontextual.playerecho.kits.McTiers.KITS)), filled);
        assertTrue(filled.contains(io.github.noncontextual.playerecho.army.Proficiencies.MIN_LEVEL + "–" + io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL), filled);
        assertTrue(filled.contains("背包") && filled.contains("不恢复"), "the line warns that the fight replaces the inventory: " + filled);
    }

    /** 12-16 审计用来证明旧测试测不出的四种故意错误，现在都要红 */
    @Test void sparSyncCatchesDeliberateBreakage() throws Exception {
        String raw = text().getAsJsonObject("spar").get("text").getAsString();
        for (String broken : List.of(raw.replace("tier 1}", "tier +1}"), raw.replace("tier 1}", "tier 1 style invalid}"),
                raw.replace("{/pecho dev spar stop}", "{/pecho dev spar end}"), raw.replace("%levelMin%–%levelMax%", "%levelMax%–%levelMin%"))) {
            assertNotEquals(raw, broken);
            assertThrows(AssertionError.class, () -> {
                assertSparCommandsParse(broken);
                assertTrue(JoinNotice.fill(broken).contains(io.github.noncontextual.playerecho.army.Proficiencies.MIN_LEVEL + "–" + io.github.noncontextual.playerecho.army.Proficiencies.MAX_LEVEL));
                assertTrue(broken.contains("%levelMin%–%levelMax%"));
            }, broken);
        }
    }

    /** 欢迎语上限：本存档当前值与硬上限两个数都从代码取 */
    @Test void unitCapLineShowsWorldValueAndHardCap() throws Exception {
        String raw = text().getAsJsonObject("playLoad").get("text").getAsString();
        try {
            var root = new JsonObject();
            root.addProperty(UnitCap.KEY, 42);
            UnitCap.load(root);
            assertTrue(JoinNotice.fill(raw).contains("当前上限 42，最高 " + UnitCap.MAX), JoinNotice.fill(raw));
        } finally {
            UnitCap.clearRuntime();
        }
    }

    private static JsonObject text() throws Exception {
        try (var in = JoinNoticeStoreTest.class.getResourceAsStream(JoinNotice.RESOURCE)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void assertSparCommandsParse(String raw) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var dispatcher = new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();
        io.github.noncontextual.playerecho.ui.PlayerEchoCommands.register(dispatcher, null, null,
                () -> io.github.noncontextual.playerecho.dev.DeveloperCommands.node(io.github.noncontextual.playerecho.ui.DevToolCommands.PANEL,
                        io.github.noncontextual.playerecho.ui.DevToolCommands.controls()), server -> {});
        var src = new net.minecraft.commands.CommandSourceStack(net.minecraft.commands.CommandSource.NULL, net.minecraft.world.phys.Vec3.ZERO,
                net.minecraft.world.phys.Vec2.ZERO, null, net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER, "test",
                net.minecraft.network.chat.Component.literal("test"), null, null);
        var m = java.util.regex.Pattern.compile("\\{(/pecho [^}]*)}").matcher(raw);
        String spar = "player " + io.github.noncontextual.playerecho.army.Players.DEFAULT_BOT;
        assertEquals(3, PvpSpar.check(src, spar + " skin wins wins 3 kit sword").wins());
        var single = PvpSpar.check(src, spar + " skin at kit sword");
        assertNull(single.error());
        assertEquals(1, single.wins());
        for (String invalid : List.of("wins 99", "wins 0", "wins 2 wins 3", "wins", "AT ~ ~ ~", "ffa"))
            assertNotNull(PvpSpar.check(src, spar + " " + invalid).error(), invalid);
        int starts = 0, stops = 0;
        while (m.find()) {
            String cmd = m.group(1).substring(1);
            var parse = dispatcher.parse(cmd, src);
            assertFalse(parse.getReader().canRead(), "the whole command parses: " + cmd + " " + parse.getExceptions());
            var ctx = parse.getContext().build(cmd);
            while (ctx.getChild() != null) ctx = ctx.getChild();   // /pecho 是重定向，真正的节点在子上下文
            assertNotNull(ctx.getCommand(), "reaches an executable node: " + cmd);
            var last = ctx.getNodes().getLast().getNode().getName();
            if (last.equals("stop")) stops++;
            else {
                assertEquals("selection", last, cmd);
                var checked = PvpSpar.check(src, ctx.getArgument("selection", String.class));
                assertNull(checked.error(), cmd);
                starts++;
            }
        }
        assertEquals(1, starts, "one clickable spar start");
        assertEquals(1, stops, "one clickable spar stop");
    }
}
