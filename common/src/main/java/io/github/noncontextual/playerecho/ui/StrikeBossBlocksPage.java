package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.LeaderNotify;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

final class StrikeBossBlocksPage extends StrikePanel {
    StrikeBossBlocksPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.BOSS_BLOCKS, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        MinecraftServer server = viewer.level().getServer();
        String msg;
        switch (c) {
            case BOSS_PLACE -> msg = BossBlockRule.PLACE.toggle(DevTools::resync);
            case BOSS_DIG -> msg = BossBlockRule.DIG.toggle(DevTools::resync);
            default -> {
                return false;
            }
        }
        if (msg != null) LeaderNotify.actionBar(viewer, msg);
        ArmyPanels.refreshAfterCommand(server);
        return false;
    }

    @Override
    void renderPage() {
        put(slot(BOSS_BLOCKS_L, Control.BOSS_PLACE), switchCell(devToggle(Items.COBBLESTONE, BossBlockRule.PLACE.label, BossBlockRule.PLACE.enabled),
                "控制 Boss 战中 Bot 是否允许放置方块", "按编队权限放置方块", "禁止放置方块", "Boss 及其 Bot"));
        put(slot(BOSS_BLOCKS_L, Control.BOSS_DIG), switchCell(devToggle(Items.IRON_PICKAXE, BossBlockRule.DIG.label, BossBlockRule.DIG.enabled),
                "控制 Boss 战中 Bot 是否允许挖掘方块", "按编队权限挖掘方块", "停止挖掘方块", "Boss 及其 Bot"));
    }
}
