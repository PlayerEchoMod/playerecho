package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.WorldFixtures;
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
        m.put("law:lawman", a);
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
        assertEquals(List.of("law:lawman"), WorldFixtures.bumped(root, P, kits(2, 1), "0.9.7"));
        assertEquals(List.of("law:lawman"), WorldFixtures.bumped(root, Q, kits(2, 1), "0.9.7"), "no record: this version's bumps");
        // 他没进 0.9.7，0.9.8 又升了下界王国：两套都列；新来的人只列 0.9.8 升的
        assertTrue(JoinNoticeStore.kitsLoaded(root, kits(2, 2), List.of(), "0.9.8"));
        assertEquals(List.of("law:lawman", "nether:clownpierce"), WorldFixtures.bumped(root, P, kits(2, 2), "0.9.8"));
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
        Map<String, Integer> before = new LinkedHashMap<>(Map.of("law:lawman", 1));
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
        assertTrue(t.getAsJsonObject("playLoad").get("text").getAsString().contains("上限 " + UnitCap.MAX), "unit cap in the text = UnitCap.MAX");
        assertFalse(t.getAsJsonObject("header").get("ops").getAsBoolean());
        assertTrue(t.getAsJsonObject("kit").get("ops").getAsBoolean(), "kit only for operators (owner 11-06 night)");
        assertTrue(t.getAsJsonObject("summon").get("ops").getAsBoolean(), "summon only for operators");
    }
}
