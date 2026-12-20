package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.BotEntries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 审计 #21：数据包 kit 与同名内置 kit 共存，内部 id 分开（pack:&lt;引用&gt;），各走各的内容 */
class PackKitIdTest {
    static final String SAME = "mctiers:axe.standard", ONLY = "harbor:deckhand";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    static List<ItemStack> one(net.minecraft.world.item.Item item) {
        var items = new ArrayList<>(Collections.nCopies(Kits.SIZE, ItemStack.EMPTY));
        items.set(0, new ItemStack(item));
        return items;
    }

    @BeforeEach
    void publish() {
        assertTrue(Kits.allBuiltinIds().contains(SAME));
        KitFixtures.publishPacks(Map.of(SAME, one(Items.STICK), ONLY, one(Items.FISHING_ROD)));
    }

    @AfterEach
    void clear() {
        KitFixtures.publishPacks(Map.of());
    }

    @Test
    void sameIdKeepsTwoInternalIds() {
        assertEquals(java.util.Set.of(KitPacks.PACK + SAME, KitPacks.PACK + ONLY), KitPacks.packIds());
        assertEquals(SAME, KitPacks.kitId("preset:" + SAME));
        assertEquals(KitPacks.PACK + SAME, KitPacks.kitId(SAME));
        assertEquals("custom:3", KitPacks.kitId("custom:3"));
        assertNull(KitPacks.packId(SAME), "bare built-in id stays built-in");
        assertEquals(KitPacks.PACK + ONLY, KitPacks.packId(ONLY), "legacy bare pack id falls back to the pack");
        assertEquals(SAME, KitPacks.packRef(KitPacks.PACK + SAME));
        assertEquals(ONLY, KitPacks.packRef(ONLY));
        assertEquals(SAME, KitPacks.packRef(SAME));
    }

    @Test
    void eachIdResolvesToItsOwnContent() {
        assertEquals(SAME, Kits.builtinName(KitPacks.PACK + SAME));
        assertNotEquals(SAME, Kits.builtinName(SAME));
        assertTrue(Kits.effective(null, KitPacks.PACK + SAME).getFirst().is(Items.STICK));
        assertTrue(Kits.effective(null, ONLY).getFirst().is(Items.FISHING_ROD));
        assertEquals(SAME, KitFamilies.source(KitPacks.PACK + SAME));
        assertEquals(KitPacks.PACK + SAME, KitFamilies.family(KitPacks.PACK + SAME));
        assertEquals("mctiers:axe", KitFamilies.family(SAME));
    }

    @Test
    void botKitRefAndCommandTextPickTheirSide() {
        for (String ref : List.of(SAME, "preset:" + SAME)) {
            var bot = new BotEntries.Bot("t", "Grunt", null, new JsonPrimitive(ref), new JsonPrimitive("preset:null"), "preset:neutral", "preset:neutral");
            assertEquals(List.of(KitPacks.kitId(ref)), BotEntries.toPlayer(bot).kit().labels());
        }
        var cards = List.of(new Kits.Kit("builtin", List.of(), null, SAME, null, false),
                new Kits.Kit(SAME, List.of(), null, KitPacks.PACK + SAME, null, false));
        assertFalse(cards.get(0).isPack());
        assertTrue(cards.get(1).isPack());
        assertEquals(1, Kits.resolve(cards, SAME).index());
        assertEquals(0, Kits.resolve(cards, "preset:" + SAME).index());
    }

    @Test
    void ownKitsAreFoundByNameAfterIds() {
        var cards = List.of(new Kits.Kit("builtin", List.of(), null, SAME, null, false), new Kits.Kit("锤 手", List.of(), null, null, null, false, 3, null),
                new Kits.Kit("Twin", List.of(), null, null, null, false, 4, null), new Kits.Kit("twin", List.of(), null, null, null, false, 5, null));
        assertEquals(1, Kits.resolve(cards, " 锤 手 ").index());
        assertEquals(1, Kits.resolve(cards, "自建 3").index());
        assertEquals(0, Kits.resolve(cards, "preset:" + SAME).index());
        assertEquals(-1, Kits.resolve(cards, "TWIN").index());
        assertTrue(Kits.resolve(cards, "TWIN").error().contains("自建 4、自建 5"));
    }

    /** 领袖 kit 按引用解析，短的数据包 Bot 引用（h:cap）不越界；与 Bot 同键时只领自己那一套 */
    @Test
    void leaderKitsParseRefsInsteadOfCuttingAPrefix() {
        assertEquals(List.of(KitPacks.PACK + ONLY), FactionDefs.leaderKits("h:cap", List.of(KitPacks.PACK + ONLY)));
        assertEquals(List.of(), FactionDefs.leaderKits("h:cap", List.of()));
        assertEquals(List.of("person:SpokeIsHere.null_leader"), FactionDefs.leaderKits("preset:person:SpokeIsHere.null_leader",
                List.of("person:SpokeIsHere.null_leader", "person:JamatoP.null_leader")));
        assertEquals(List.of(KitPacks.PACK + "harbor:captain"), FactionDefs.leaderKits("harbor:captain", List.of(KitPacks.PACK + ONLY, KitPacks.PACK + "harbor:captain")));
    }
}
