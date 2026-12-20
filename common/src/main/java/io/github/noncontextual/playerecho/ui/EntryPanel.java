package io.github.noncontextual.playerecho.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

/** pecho_ui_1214 §3 主面板（6 行）：格与去处见 HomeModel；lore 三行（内容、来源、左键去哪），R 无效；只给管理员，无存档写入 */
public final class EntryPanel extends PanelMenu {
    private EntryPanel(int id, Inventory inventory, ServerPlayer viewer, SimpleContainer display) {
        super(MenuType.GENERIC_9x6, id, inventory, display, HomeModel.ROWS, viewer);
        for (int slot = 0; slot < display.getContainerSize(); slot++) display.setItem(slot, StrikePanel.filler());
        for (HomeModel.Dest d : HomeModel.Dest.values()) {
            String key = "home." + d.key + ".";
            display.setItem(d.slot, PanelCell.of(d.icon).name(PanelLore.tr(key + "name"), ChatFormatting.AQUA)
                    .about(PanelLore.tr(key + "about")).about(PanelLore.tr(key + "source")).left(PanelLore.tr(key + "open")).build());
        }
    }

    public static void open(ServerPlayer player) {
        PanelMenu.show(player, Component.literal(PanelTitle.ENTRY),
                (id, inventory) -> new EntryPanel(id, inventory, player, new SimpleContainer(HomeModel.ROWS * 9)));
    }

    @Override
    protected PanelClick.Kind kindAt(int slot) {
        HomeModel.Dest d = HomeModel.at(slot);
        return d == null ? null : PanelClick.Kind.ENTRY;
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
        HomeModel.Dest d = HomeModel.at(slot);
        if (d == null) return false;
        go(viewer, d);
        return true;
    }

    /** HomeModel.Dest.page 与这里一一对应（HomePanelTest 核对） */
    static void go(ServerPlayer p, HomeModel.Dest d) {
        Runnable home = () -> open(p);
        switch (d) {
            case KIT -> KitPanel.open(p, home);
            case LEADER -> SpecialItemsPanel.openTokens(p);
            case SUMMON -> SummonPanel.open(p);
            case SPAR -> SparPage.open(p, home);
            case SKIN, ID, TRAITS, ABILITIES, SQUADS -> HomeCatalogPage.open(p, d, home);
            case PROFICIENCY -> ProficiencyPanel.open(p);
            case PREFERENCE -> StylePanel.open(p);
            case ITEMS -> SpecialItemsPanel.open(p);
            case BOT -> BotPanel.open(p);
            case ARMIES -> FactionPanel.open(p);
        }
    }
}
