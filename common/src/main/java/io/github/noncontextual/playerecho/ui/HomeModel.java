package io.github.noncontextual.playerecho.ui;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §3 主面板（3 行：5 个核心玩法 + 1 个高级入口）与高级/自定义二级页（6 行：9 个底层目录与编辑器）。
 * page = 点下去打开的页；catalog = 用 HomeCatalogPage 列的只读目录。lang 键 home.&lt;key&gt;.{name,about,source,open}
 */
public final class HomeModel {
    private HomeModel() {}

    public static final int ROWS = 3, ADVANCED_ROWS = 6;

    public enum Dest {
        // 主面板（3 行）：外圈黑玻璃，第 2 行 5 个核心入口 + 全局设置 + 高级入口
        KIT(10, "kit", Items.DIAMOND_CHESTPLATE, KitPanel.class, null, false),
        LEADER(11, "leader", Items.TOTEM_OF_UNDYING, SpecialItemsPanel.class, null, false),
        ITEMS(12, "items", Items.FISHING_ROD, SpecialItemsPanel.class, null, false),
        SPAR(13, "spar", Items.IRON_SWORD, SparPage.class, null, false),
        SUMMON(14, "summon", Items.BEACON, SummonPanel.class, null, false),
        DEV(15, "dev", Items.COMPARATOR, StrikePanel.class, null, false),
        ADVANCED(16, "advanced", Items.CRAFTING_TABLE, EntryPanel.class, null, false),
        // 高级与自定义二级页（6 行）
        BOT(10, "bot", Items.PLAYER_HEAD, BotPanel.class, null, true),
        SQUADS(13, "squads", Items.IRON_HELMET, HomeCatalogPage.class, HomeCatalogs.Kind.SQUADS, true),
        ARMIES(16, "faction", Items.WHITE_BANNER, FactionPanel.class, null, true),
        ID(19, "id", Items.NAME_TAG, HomeCatalogPage.class, HomeCatalogs.Kind.NAMES, true),
        SKIN(21, "skin", Items.ARMOR_STAND, HomeCatalogPage.class, HomeCatalogs.Kind.SKINS, true),
        PROFICIENCY(23, "proficiency", Items.EXPERIENCE_BOTTLE, ProficiencyPanel.class, null, true),
        PREFERENCE(25, "style", Items.BOOK, StylePanel.class, null, true),
        TRAITS(28, "traits", Items.ITEM_FRAME, HomeCatalogPage.class, HomeCatalogs.Kind.TRAITS, true),
        ABILITIES(30, "abilities", Items.NETHER_STAR, HomeCatalogPage.class, HomeCatalogs.Kind.ABILITIES, true);

        public final int slot;
        public final String key;
        public final Item icon;
        public final Class<?> page;
        public final HomeCatalogs.Kind catalog;
        public final boolean advanced;

        Dest(int slot, String key, Item icon, Class<?> page, HomeCatalogs.Kind catalog, boolean advanced) {
            this.slot = slot;
            this.key = key;
            this.icon = icon;
            this.page = page;
            this.catalog = catalog;
            this.advanced = advanced;
        }
    }

    /** 主面板这一格的去处；空格为 null */
    public static Dest at(int slot) {
        return at(slot, false);
    }

    /** 主面板（advanced = false）或高级页（advanced = true）这一格的去处；空格为 null */
    public static Dest at(int slot, boolean advanced) {
        for (Dest d : Dest.values()) if (d.advanced == advanced && d.slot == slot) return d;
        return null;
    }
}
