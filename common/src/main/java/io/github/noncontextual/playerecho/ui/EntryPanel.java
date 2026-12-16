package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** pecho_ui_1214 §3 主面板：六个入口，lore 三行（是什么、例子或选项、左键去哪），R 无效；只给管理员，无存档写入 */
public final class EntryPanel extends PanelMenu {
    public static final int KIT = 11, STYLE = 13, PROFICIENCY = 15, BOT = 29, FACTION = 31, SUMMON = 33;
    private static final int[] SLOTS = {KIT, STYLE, PROFICIENCY, BOT, FACTION, SUMMON};

    private EntryPanel(int id, Inventory inventory, ServerPlayer viewer, SimpleContainer display) {
        super(MenuType.GENERIC_9x6, id, inventory, display, PanelClick.ROWS, viewer);
        for (int slot = 0; slot < display.getContainerSize(); slot++) display.setItem(slot, StrikePanel.filler());
        for (int slot : SLOTS) {
            String key = "home." + key(slot) + ".";
            display.setItem(slot, PanelCell.of(icon(slot)).name(PanelLore.tr(key + "name"), ChatFormatting.AQUA)
                    .about(PanelLore.tr(key + "about")).about(PanelLore.tr(key + "example")).left(PanelLore.tr(key + "open")).build());
        }
    }

    public static void open(ServerPlayer player) {
        PanelMenu.show(player, Component.literal(PanelTitle.ENTRY),
                (id, inventory) -> new EntryPanel(id, inventory, player, new SimpleContainer(PanelClick.SIZE)));
    }

    private static String key(int slot) {
        return switch (slot) {
            case KIT -> "kit";
            case STYLE -> "style";
            case PROFICIENCY -> "proficiency";
            case BOT -> "bot";
            case FACTION -> "faction";
            default -> "summon";
        };
    }

    private static Item icon(int slot) {
        return switch (slot) {
            case KIT -> Items.DIAMOND_CHESTPLATE;
            case STYLE -> Items.IRON_SWORD;
            case PROFICIENCY -> Items.EXPERIENCE_BOTTLE;
            case BOT -> Items.PLAYER_HEAD;
            case FACTION -> Items.WHITE_BANNER;
            default -> Items.BEACON;
        };
    }

    @Override
    protected PanelClick.Kind kindAt(int slot) {
        for (int s : SLOTS) if (s == slot) return PanelClick.Kind.ENTRY;
        return null;
    }

    @Override
    protected boolean opOnly(int slot, PanelClick.Click click) {
        return true;
    }

    @Override
    protected String opRefusal(int slot) {
        return "仅管理员可打开此面板";
    }

    @Override
    protected void refused() {
        viewer.closeContainer();
    }

    @Override
    protected boolean onClick(int slot, PanelClick.Click click) {
        switch (slot) {
            case KIT -> KitPanel.open(viewer, () -> open(viewer));
            case BOT -> BotPanel.open(viewer);
            case STYLE -> StylePanel.open(viewer);
            case PROFICIENCY -> ProficiencyPanel.open(viewer);
            case FACTION -> FactionPanel.open(viewer);
            case SUMMON -> SummonPanel.open(viewer);
            default -> {
                return false;
            }
        }
        return true;
    }
}
