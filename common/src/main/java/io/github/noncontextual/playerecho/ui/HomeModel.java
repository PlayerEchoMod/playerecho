package io.github.noncontextual.playerecho.ui;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * pecho_ui_1214 §3 主面板（6 行）：格号 → 去处。page = 点下去打开的页；
 * catalog = 用 HomeCatalogPage 列的只读目录。lang 键 home.&lt;key&gt;.{name,about,source,open}
 */
public final class HomeModel {
    private HomeModel() {}

    public static final int ROWS = 6;

    public enum Dest {
        KIT(10, "kit", Items.DIAMOND_CHESTPLATE, KitPanel.class, null),
        LEADER(12, "leader", Items.TOTEM_OF_UNDYING, SpecialItemsPanel.class, null),
        SUMMON(14, "summon", Items.BEACON, SummonPanel.class, null),
        SPAR(16, "spar", Items.IRON_SWORD, SparPage.class, null),
        SKIN(30, "skin", Items.ARMOR_STAND, HomeCatalogPage.class, HomeCatalogs.Kind.SKINS),
        ID(28, "id", Items.NAME_TAG, HomeCatalogPage.class, HomeCatalogs.Kind.NAMES),
        PROFICIENCY(32, "proficiency", Items.EXPERIENCE_BOTTLE, ProficiencyPanel.class, null),
        PREFERENCE(34, "style", Items.BOOK, StylePanel.class, null),
        TRAITS(37, "traits", Items.ITEM_FRAME, HomeCatalogPage.class, HomeCatalogs.Kind.TRAITS),
        ABILITIES(39, "abilities", Items.NETHER_STAR, HomeCatalogPage.class, HomeCatalogs.Kind.ABILITIES),
        ITEMS(41, "items", Items.FISHING_ROD, SpecialItemsPanel.class, null),
        BOT(19, "bot", Items.PLAYER_HEAD, BotPanel.class, null),
        SQUADS(22, "squads", Items.IRON_HELMET, HomeCatalogPage.class, HomeCatalogs.Kind.SQUADS),
        ARMIES(25, "faction", Items.WHITE_BANNER, FactionPanel.class, null);

        public final int slot;
        public final String key;
        public final Item icon;
        public final Class<?> page;
        public final HomeCatalogs.Kind catalog;

        Dest(int slot, String key, Item icon, Class<?> page, HomeCatalogs.Kind catalog) {
            this.slot = slot;
            this.key = key;
            this.icon = icon;
            this.page = page;
            this.catalog = catalog;
        }
    }

    /** 这一格的去处；空格为 null */
    public static Dest at(int slot) {
        for (Dest d : Dest.values()) if (d.slot == slot) return d;
        return null;
    }
}
