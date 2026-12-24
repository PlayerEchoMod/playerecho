package io.github.noncontextual.playerecho.ui;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

/** pecho_ui_1214 §3 主面板（3 行：5 核心 + 高级入口）与高级/自定义页（6 行）；格与去处见 HomeModel；只给管理员，无存档写入 */
public final class EntryPanel extends PanelMenu {
    private final boolean advanced;

    private EntryPanel(int id, Inventory inventory, ServerPlayer viewer, SimpleContainer display, boolean advanced) {
        super(advanced ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x3, id, inventory, display, advanced ? HomeModel.ADVANCED_ROWS : HomeModel.ROWS, viewer);
        this.advanced = advanced;
        for (int slot = 0; slot < display.getContainerSize(); slot++) display.setItem(slot, StrikePanel.filler());
        for (HomeModel.Dest d : HomeModel.Dest.values()) {
            if (d.advanced != advanced) continue;
            String key = "home." + d.key + ".";
            display.setItem(d.slot, PanelCell.of(d.icon).name(PanelLore.tr(key + "name"), ChatFormatting.AQUA)
                    .about(PanelLore.tr(key + "about")).about(PanelLore.tr(key + "source")).left(PanelLore.tr(key + "open")).build());
        }
        if (advanced) display.setItem(PanelClick.BACK, PanelClick.backCell(PanelLore.tr("home.title")).build());
    }

    public static void open(ServerPlayer player) {
        PanelMenu.show(player, Component.literal(PanelTitle.ENTRY),
                (id, inventory) -> new EntryPanel(id, inventory, player, new SimpleContainer(HomeModel.ROWS * 9), false));
    }

    public static void openAdvanced(ServerPlayer player) {
        PanelMenu.show(player, PanelTitle.page("home.advanced.name"),
                (id, inventory) -> new EntryPanel(id, inventory, player, new SimpleContainer(HomeModel.ADVANCED_ROWS * 9), true));
    }

    @Override
    protected PanelClick.Kind kindAt(int slot) {
        if (advanced && slot == PanelClick.BACK) return PanelClick.Kind.ENTRY;
        HomeModel.Dest d = HomeModel.at(slot, advanced);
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
        if (advanced && slot == PanelClick.BACK) {
            open(viewer);
            return true;
        }
        HomeModel.Dest d = HomeModel.at(slot, advanced);
        if (d == null) return false;
        go(viewer, d);
        return true;
    }

    /** HomeModel.Dest.page 与这里一一对应（HomePanelTest 核对） */
    static void go(ServerPlayer p, HomeModel.Dest d) {
        Runnable home = () -> open(p);
        Runnable adv = () -> openAdvanced(p);
        switch (d) {
            case KIT -> KitPanel.open(p, home);
            case LEADER -> SpecialItemsPanel.openTokens(p);
            case SUMMON -> SummonPanel.open(p);
            case SPAR -> SparPage.open(p, home);
            case ITEMS -> SpecialItemsPanel.open(p, home);
            case DEV -> StrikePanel.openDev(p);
            case ADVANCED -> EntryPanel.openAdvanced(p);
            case SKIN, ID, TRAITS, ABILITIES, SQUADS -> HomeCatalogPage.open(p, d, adv);
            case PROFICIENCY -> ProficiencyPanel.open(p, adv);
            case PREFERENCE -> StylePanel.open(p, adv);
            case BOT -> BotPanel.open(p, adv);
            case ARMIES -> FactionPanel.open(p, adv);
        }
    }
}
