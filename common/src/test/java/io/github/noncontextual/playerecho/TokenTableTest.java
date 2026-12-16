package io.github.noncontextual.playerecho;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 信物状态一张表（design/army_model.md §4.2、S1.2）：表是新的，盘上的键和内容不变——这一版之前的存档读进来再写出去逐项相同 */
class TokenTableTest {
    private static final String A = "0a0a0a0a-0000-4000-8000-000000000001", B = "0b0b0b0b-0000-4000-8000-000000000002",
            C = "0c0c0c0c-0000-4000-8000-000000000003", D = "0d0d0d0d-0000-4000-8000-000000000004";

    @AfterEach
    void restore() {
        Tokens.load(new JsonObject(), BossSummons::ownsToken);
        LeaderArmy.clearAll();
    }

    private static JsonObject save() {
        return JsonParser.parseString("{\"totemId\":\"11111111-1111-4111-8111-111111111111\","
                + "\"nullTotemOwnership\":{\"holder\":\"" + A + "\",\"name\":\"Alice\",\"futureKey\":7},"
                + "\"tokens\":{\"gt_b\":{\"totemId\":\"22222222-2222-4222-8222-222222222222\",\"holder\":\"" + D + "\",\"name\":\"Bob\"}},"
                + "\"unrelated\":1}").getAsJsonObject();
    }

    @Test void anExistingSaveReadsAndWritesBackUnchanged() {
        JsonObject root = save(), before = root.deepCopy();
        Tokens.load(root, BossSummons::ownsToken);
        Tokens.store(root);
        assertEquals(before, root, "the NULL army stays at the root keys, other armies under tokens.<id>; keys this version does not know are kept");
        JsonObject fresh = new JsonObject();
        Tokens.store(fresh);
        before.remove("unrelated");
        before.getAsJsonObject("nullTotemOwnership").remove("futureKey");
        assertEquals(before, fresh, "written from the table alone the three keys carry the same content");
    }

    @Test void nothingIsWrittenForAnArmyWithoutATokenOrHolder() {
        Tokens.load(new JsonObject(), BossSummons::ownsToken);
        JsonObject out = new JsonObject();
        Tokens.store(out);
        assertEquals(0, out.size());
        Tokens.load(save(), BossSummons::ownsToken);
        ArmyFixtures.forget("gt_b");
        Tokens.store(out);
        assertFalse(out.has(Tokens.TOKENS), "a forgotten army leaves no record");
        assertTrue(out.has("totemId") && out.has(Tokens.OWNERSHIP), "control: the NULL army's record is untouched by forgetting another army");
    }

    @Test void consumingOneArmysTokenLeavesTheOthers() {
        Tokens.load(save(), BossSummons::ownsToken);
        Tokens.consumed("gt_b");
        JsonObject out = new JsonObject();
        Tokens.store(out);
        assertFalse(out.getAsJsonObject(Tokens.TOKENS).getAsJsonObject("gt_b").has("totemId"), "the popped army has no valid token");
        assertEquals(D, out.getAsJsonObject(Tokens.TOKENS).getAsJsonObject("gt_b").get("holder").getAsString(), "its last holder stays on record");
        assertEquals("11111111-1111-4111-8111-111111111111", out.get("totemId").getAsString(), "control: the NULL army's token number is untouched");
        Tokens.consumed(LeaderArmy.nul().faction);
        Tokens.store(out);
        assertFalse(out.has("totemId"), "the NULL entry point is the same function for the NULL army");
    }

    /** design/army_model.md §4.2：kind / carried / returning 三个键只在不是缺省值时写，读进来原样写回 */
    @Test void theThreeNewKeysRoundTrip() {
        JsonObject root = save();
        JsonObject nul = root.getAsJsonObject("nullTotemOwnership");
        nul.addProperty("carried", false);
        nul.addProperty("returning", true);
        nul.addProperty("kind", "bot");
        root.getAsJsonObject("tokens").getAsJsonObject("gt_b").addProperty("carried", true);
        Tokens.load(root, BossSummons::ownsToken);
        assertFalse(Tokens.carried("null"), "carried: false is read");
        assertTrue(ArmyFixtures.returning("null"), "returning: true is read");
        assertTrue(Tokens.carried("gt_b") && Tokens.carriedAway("gt_b"), "an explicit carried: true means it was confirmed when the holder logged out");
        JsonObject out = new JsonObject();
        Tokens.store(out);
        JsonObject o = out.getAsJsonObject(Tokens.OWNERSHIP);
        assertFalse(o.get("carried").getAsBoolean());
        assertTrue(o.get("returning").getAsBoolean());
        assertEquals("bot", o.get("kind").getAsString(), "a holder kind this version does not act on is kept");
        assertTrue(out.getAsJsonObject(Tokens.TOKENS).getAsJsonObject("gt_b").get("carried").getAsBoolean());
    }

    @Test void onlineHolderHasNoLogoutConfirmation() {
        Tokens.load(save(), BossSummons::ownsToken);
        assertTrue(Tokens.carried("null") && !Tokens.carriedAway("null") && !ArmyFixtures.returning("null"),
                "a save from before these keys reads as carried (an offline leader keeps his army), but that is an assumption, not a confirmation");
        JsonObject out = new JsonObject();
        Tokens.store(out);
        JsonObject o = out.getAsJsonObject(Tokens.OWNERSHIP);
        assertFalse(o.has("carried") || o.has("returning") || o.has("kind"), "and none of the three keys is written in that state");
    }

    /** 作者 11-26：boss 在场时退出世界，读档后 boss 不在场，信物还记在他名下 → 领不了也召唤不了。读档时这种记录当成没有归属 */
    @Test void aBossHolderIsDroppedOnLoad() {
        JsonObject root = save();
        JsonObject nul = root.getAsJsonObject("nullTotemOwnership");
        nul.addProperty("holder", UUIDUtil.createOfflinePlayerUUID("SpokeIsHere").toString());
        nul.addProperty("name", "SpokeIsHere");
        nul.addProperty("carried", false);
        root.getAsJsonObject("tokens").getAsJsonObject("gt_b").addProperty("name", "SpokeIsHere");
        Tokens.load(root, BossSummons::ownsToken);
        assertNull(Tokens.holder("null"), "the boss's record reads as no holder");
        JsonObject out = new JsonObject();
        Tokens.store(out);
        assertFalse(out.has("totemId"), "and the token he had (dropped on the ground at shutdown) is void");
        assertEquals(D, Tokens.holder("gt_b").toString(), "control: a player who only shares a boss's name keeps his record (different UUID)");
    }

    @Test void aHolderWithoutANameIsNotAHolder() {
        JsonObject root = save();
        root.getAsJsonObject("nullTotemOwnership").remove("name");
        root.getAsJsonObject("tokens").getAsJsonObject("gt_b").addProperty("name", " ");
        Tokens.load(root, BossSummons::ownsToken);
        JsonObject out = new JsonObject();
        Tokens.store(out);
        // 根键那条档案里只剩下不再读写的 needsKit：整个键不写了
        assertFalse(out.has(Tokens.OWNERSHIP), "a holder without a name is dropped; nothing else is left to write for the root-keyed army");
        assertFalse(out.getAsJsonObject(Tokens.TOKENS).getAsJsonObject("gt_b").has("holder"));
    }
}
