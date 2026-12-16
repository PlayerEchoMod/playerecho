package io.github.noncontextual.playerecho.kits;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** PLAYER1213 P4：kit 随机化的分类与默认表（design/player_layer_1213.md §2b） */
class KitRandomTest {
    @Test void defaultTableParses() {
        KitRandom.Table t = KitRandom.table();
        for (KitRandom.Category c : KitRandom.Category.values()) assertFalse(t.replace().get(c).labels().isEmpty(), c.name());
        assertFalse(t.junkKinds().labels().isEmpty());
    }

    @Test void categoriesFollowNamesAndNeverTouchSpecialGear() {
        KitRandom.Table t = KitRandom.table();
        Map<String, KitRandom.Category> want = Map.of(
                "minecraft:iron_helmet", KitRandom.Category.ARMOR, "minecraft:netherite_boots", KitRandom.Category.ARMOR,
                "minecraft:diamond_sword", KitRandom.Category.SWORD, "minecraft:stone_pickaxe", KitRandom.Category.TOOLS,
                "minecraft:golden_axe", KitRandom.Category.TOOLS, "minecraft:cobblestone", KitRandom.Category.BLOCKS,
                "minecraft:cooked_beef", KitRandom.Category.SUPPLIES);
        want.forEach((id, c) -> assertEquals(c, KitRandom.categoryOf(t, id), id));
        for (String id : new String[]{"minecraft:mace", "minecraft:crossbow", "minecraft:totem_of_undying", "minecraft:potion",
                "minecraft:trident", "minecraft:obsidian", "minecraft:ender_pearl", "minecraft:turtle_helmet", "minecraft:elytra"})
            assertNull(KitRandom.categoryOf(t, id), id);
    }

    @Test void replacementKeepsTheSlotShape() {
        assertEquals("minecraft:golden_leggings", KitRandom.replacementId(KitRandom.Category.ARMOR, "minecraft:iron_leggings", "golden"));
        assertEquals("minecraft:wooden_axe", KitRandom.replacementId(KitRandom.Category.TOOLS, "minecraft:diamond_axe", "wooden"));
        assertEquals("minecraft:bread", KitRandom.replacementId(KitRandom.Category.SUPPLIES, "minecraft:cooked_beef", "minecraft:bread"));
    }
}
