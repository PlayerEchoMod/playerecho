package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.kits.KitStore;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KitStoreTest {
    private static List<JsonElement> items(int n) {
        List<JsonElement> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(i % 3 == 0 ? JsonNull.INSTANCE : new JsonPrimitive("item" + i));
        return l;
    }

    @Test
    void overrideRoundTripsThroughSavedJson() {
        JsonObject root = new JsonObject();
        root.addProperty("totemId", "abc");
        KitStore.putOverride(root, "troop:null_general.spoke", items(41));
        // 存盘再读回（WorldState 用 Gson 写 playerecho.json）
        JsonObject reread = JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
        assertEquals(items(41), KitStore.override(reread, "troop:null_general.spoke", 41));
        assertNull(KitStore.override(reread, "troop:null_soldier.spoke", 41));
        assertEquals("abc", reread.get("totemId").getAsString());
    }

    @Test
    void preferredEraRoundTripsPerPlayerAndPerson() {
        JsonObject root = new JsonObject();
        UUID first = new UUID(0, 1), second = new UUID(0, 2);
        String wemmbu = "person:Wemmbu", jaden = "person:Jaden_MAN";
        assertNull(KitStore.preferredEra(root, first, wemmbu));
        KitStore.putPreferredEra(root, first, wemmbu, wemmbu + ".jaden_2");
        KitStore.putPreferredEra(root, first, jaden, jaden + ".base");
        KitStore.putPreferredEra(root, second, wemmbu, wemmbu + ".mesamafia");
        KitStore.putPreferredEra(root, first, wemmbu, wemmbu + ".kingdoms");
        JsonObject reread = JsonParser.parseString(root.toString()).getAsJsonObject();
        assertEquals(wemmbu + ".kingdoms", KitStore.preferredEra(reread, first, wemmbu));
        assertEquals(jaden + ".base", KitStore.preferredEra(reread, first, jaden));
        assertEquals(wemmbu + ".mesamafia", KitStore.preferredEra(reread, second, wemmbu));
        assertNull(KitStore.preferredEra(reread, second, jaden));
    }

    @Test
    void overridePadsAndTruncatesToKitSize() {
        JsonObject root = new JsonObject();
        KitStore.putOverride(root, "person:SpokeIsHere.null_leader", items(5));
        List<JsonElement> padded = KitStore.override(root, "person:SpokeIsHere.null_leader", 41);
        assertEquals(41, padded.size());
        assertEquals(items(5), padded.subList(0, 5));
        assertTrue(padded.subList(5, 41).stream().allMatch(JsonElement::isJsonNull));
        KitStore.putOverride(root, "person:SpokeIsHere.null_leader", items(50));
        assertEquals(items(41), KitStore.override(root, "person:SpokeIsHere.null_leader", 41));
    }

    @Test
    void putReplacesAndRemoveRestoresDefault() {
        JsonObject root = new JsonObject();
        KitStore.putOverride(root, "Marlowww", items(41));
        KitStore.putOverride(root, "person:Wemmbu.kingdoms", items(41));
        List<JsonElement> changed = items(41);
        changed.set(0, new JsonPrimitive("mace"));
        KitStore.putOverride(root, "Marlowww", changed);
        assertEquals(changed, KitStore.override(root, "Marlowww", 41));

        assertTrue(KitStore.removeOverride(root, "Marlowww"));
        assertNull(KitStore.override(root, "Marlowww", 41));
        assertFalse(KitStore.removeOverride(root, "Marlowww"));
        assertTrue(root.has(KitStore.KEY));
        assertTrue(KitStore.removeOverride(root, "person:Wemmbu.kingdoms"));
        // 最后一份覆盖删掉后不留空对象
        assertFalse(root.has(KitStore.KEY));
    }

    @Test
    void malformedOverrideIsIgnored() {
        JsonObject root = JsonParser.parseString("{\"kitOverrides\":{\"null:soldier\":{\"items\":3},\"null:general\":[]}}").getAsJsonObject();
        assertNull(KitStore.override(root, "troop:null_soldier.spoke", 41));
        assertNull(KitStore.override(root, "troop:null_general.spoke", 41));
        JsonObject wrongType = JsonParser.parseString("{\"kitOverrides\":7}").getAsJsonObject();
        assertNull(KitStore.override(wrongType, "troop:null_soldier.spoke", 41));
        KitStore.putOverride(wrongType, "troop:null_soldier.spoke", items(41));
        assertEquals(items(41), KitStore.override(wrongType, "troop:null_soldier.spoke", 41));
    }

    @Test
    void enderSectionIsStoredSeparatelyAndOptional() {
        JsonObject root = new JsonObject();
        KitStore.putOverride(root, "troop:null_soldier.spoke", items(41));
        // 没设末影箱：读回 null
        assertNull(KitStore.ender(root, "troop:null_soldier.spoke", 27));
        KitStore.putEnder(root, "troop:null_soldier.spoke", items(27));
        KitStore.putEnder(root, "person:Wemmbu.kingdoms", items(3));
        JsonObject reread = JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
        assertEquals(items(41), KitStore.override(reread, "troop:null_soldier.spoke", 41));
        assertEquals(items(27), KitStore.ender(reread, "troop:null_soldier.spoke", 27));
        // 只设了末影箱的内置 kit：背包仍用默认，但算改过
        assertNull(KitStore.override(reread, "person:Wemmbu.kingdoms", 41));
        assertEquals(27, KitStore.ender(reread, "person:Wemmbu.kingdoms", 27).size());
        assertTrue(KitStore.edited(reread, "person:Wemmbu.kingdoms"));
        assertFalse(KitStore.edited(reread, "troop:null_general.spoke"));
        // 存背包不动末影箱，背包恢复默认也不动末影箱
        KitStore.putOverride(reread, "troop:null_soldier.spoke", items(41));
        assertEquals(items(27), KitStore.ender(reread, "troop:null_soldier.spoke", 27));
        assertTrue(KitStore.removeOverride(reread, "troop:null_soldier.spoke"));
        assertEquals(items(27), KitStore.ender(reread, "troop:null_soldier.spoke", 27));
        assertNull(KitStore.override(reread, "troop:null_soldier.spoke", 41));
        // 不设末影箱 = 删掉那段；两段都没了条目消失，最后一个条目消失后不留空对象
        KitStore.putEnder(reread, "troop:null_soldier.spoke", null);
        assertFalse(KitStore.edited(reread, "troop:null_soldier.spoke"));
        KitStore.putEnder(reread, "person:Wemmbu.kingdoms", null);
        assertFalse(reread.has(KitStore.KEY));
        KitStore.putEnder(reread, "person:Wemmbu.kingdoms", null);
        assertFalse(reread.has(KitStore.KEY));
    }

    @Test
    void customKitEntryRoundTripsWithAndWithoutEnder() {
        JsonObject withEnder = new JsonObject();
        withEnder.addProperty("name", "a");
        KitStore.putSection(withEnder, KitStore.ITEMS, items(41));
        KitStore.putSection(withEnder, KitStore.ENDER, items(27));
        JsonObject old = JsonParser.parseString("{\"name\":\"b\",\"items\":[null,\"x\"]}").getAsJsonObject();
        JsonObject a = JsonParser.parseString(new Gson().toJson(withEnder)).getAsJsonObject();
        assertEquals(items(27), KitStore.section(a, KitStore.ENDER, 27));
        assertEquals(items(41), KitStore.section(a, KitStore.ITEMS, 41));
        assertNull(KitStore.section(old, KitStore.ENDER, 27));
        assertEquals(41, KitStore.section(old, KitStore.ITEMS, 41).size());
        KitStore.putSection(a, KitStore.ENDER, null);
        assertFalse(a.has(KitStore.ENDER));
    }

    @Test
    void claimLeavesEnderAloneOnlyWhenKitHasNone() {
        List<String> mine = List.of("pearl", "", "shulker");
        // 没设（null）：原样
        assertEquals(mine, KitStore.enderAfterClaim(mine, null, ""));
        // 设成空箱：清空
        assertEquals(List.of("", "", ""), KitStore.enderAfterClaim(mine, List.of(), ""));
        assertEquals(List.of("", "", ""), KitStore.enderAfterClaim(mine, List.of("", "", ""), ""));
        // 设了内容：整箱替换，不足的补空
        assertEquals(List.of("apple", "", ""), KitStore.enderAfterClaim(mine, List.of("apple"), ""));
    }

    @Test
    void enderChestsGoToFirstFreeMainSlot() {
        List<String> kit = new ArrayList<>();
        for (int i = 0; i < 41; i++) kit.add("");
        // 快捷栏和盔甲格空着也不放
        assertEquals(9, EquipmentFixtures.enderChestSlot(kit, String::isEmpty));
        kit.set(9, "elytra");
        kit.set(10, "gapple");
        assertEquals(11, EquipmentFixtures.enderChestSlot(kit, String::isEmpty));
        for (int i = 9; i < 36; i++) kit.set(i, "x");
        kit.set(36, "");
        assertEquals(-1, EquipmentFixtures.enderChestSlot(kit, String::isEmpty));
        kit.set(35, "");
        assertEquals(35, EquipmentFixtures.enderChestSlot(kit, String::isEmpty));
    }
    /** AC-KIT-12⑤：kit 写法解析（类别 + 编号、#、英文别名连写、内置 id），不认识的返回 null */
    @Test
    void parseKitRef() {
        assertEquals(new KitStore.Ref("troop", 4, null), KitStore.parseRef("兵种 4"));
        assertEquals(new KitStore.Ref("troop", 4, null), KitStore.parseRef("  troop   #4 "));
        assertEquals(new KitStore.Ref("troop", 4, null), KitStore.parseRef("T.4"));
        assertEquals(new KitStore.Ref("freak", 2, null), KitStore.parseRef("陌生人与怪胎 2"));
        assertEquals(new KitStore.Ref("freak", 2, null), KitStore.parseRef("怪胎 2"));
        assertEquals(new KitStore.Ref("custom", 3, null), KitStore.parseRef("自建 3"));
        assertEquals(new KitStore.Ref("custom", 3, null), KitStore.parseRef("c.3"));
        assertEquals(new KitStore.Ref("leader", 1, null), KitStore.parseRef("领袖 1"));
        assertEquals(new KitStore.Ref(null, 0, "troop:law_lawman.lettuce"), KitStore.parseRef("troop:law_lawman.lettuce"));
        assertEquals(new KitStore.Ref(null, 0, "person:JamatoP.null_leader"), KitStore.parseRef("person:JamatoP.null_leader"));
        for (String bad : List.of("12", "", "兵种", "兵种 0", "兵种 x", "士兵 3", "lawman", "兵种 3 4", "-1", "troop.", "99999999999"))
            assertNull(KitStore.parseRef(bad), bad);
    }

    @Test
    void customNumbersAreNeverReused() {
        JsonObject root = new JsonObject();
        com.google.gson.JsonArray kits = new com.google.gson.JsonArray();
        root.add("kits", kits);
        for (int i = 0; i < 3; i++) {
            JsonObject k = new JsonObject();
            k.addProperty(KitStore.NO, KitStore.takeNo(root));
            kits.add(k);
        }
        assertEquals(List.of(1, 2, 3), kits.asList().stream().map(e -> e.getAsJsonObject().get(KitStore.NO).getAsInt()).toList());
        kits.remove(2);
        kits.remove(1);
        assertEquals(4, KitStore.takeNo(root));
        kits.add(new JsonObject());
        kits.get(1).getAsJsonObject().addProperty(KitStore.NO, KitStore.takeNo(root));
        assertEquals(5, kits.get(1).getAsJsonObject().get(KitStore.NO).getAsInt());
        // 手改过存档、kitNextNo 落后于现有最大号时不撞号
        root.addProperty(KitStore.NEXT_NO, 2);
        assertEquals(6, KitStore.takeNo(root));
    }

    @Test
    void categoryAliases() {
        for (String a : List.of("领袖", "leader", "L")) assertEquals("leader", KitStore.categoryKey(a));
        for (String a : List.of("兵种", "troop", "t")) assertEquals("troop", KitStore.categoryKey(a));
        for (String a : List.of("陌生人与怪胎", "怪胎", "freak", "F")) assertEquals("freak", KitStore.categoryKey(a));
        for (String a : List.of("PvP", "tier", "段位")) assertEquals("tier", KitStore.categoryKey(a));
        for (String a : KitStore.CUSTOM_ALIASES) assertEquals("custom", KitStore.categoryKey(a));
        for (String a : List.of("人物", "person")) assertEquals("person", KitStore.categoryKey(a));
    }
}
