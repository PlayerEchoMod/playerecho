package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;

final class StrikeExplosionPage extends StrikePanel {
    StrikeExplosionPage(int id, Inventory inv, ServerPlayer viewer, int page) {
        super(id, inv, viewer, View.EXPLOSION, page);
    }

    @Override
    boolean clickPage(int slot, Control c, PanelClick.Click click) {
        MinecraftServer server = viewer.level().getServer();
        String msg;
        switch (c) {
            case EXPLOSION_DROPS -> msg = ExplosionRules.toggleDrops(DevTools::resync);
            case EXPLOSION_TNT -> msg = ExplosionRules.toggleTnt(DevTools::resync);
            case EXPLOSION_ORBITAL -> msg = ExplosionRules.toggleOrbital(DevTools::resync);
            case EXPLOSION_CANNON -> msg = ExplosionRules.toggleCannon(DevTools::resync);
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
        put(slot(EXPLOSION_L, Control.EXPLOSION_DROPS), switchCell(devToggle(Items.CHEST, "掉落物", ExplosionRules.drops),
                "控制爆炸破坏方块后是否掉落物品", "被炸方块掉落物品", "被炸方块不掉落", "全服"));
        put(slot(EXPLOSION_L, Control.EXPLOSION_TNT), switchCell(devToggle(Items.TNT_MINECART, "TNT 矿车破坏地形", ExplosionRules.tntTerrain),
                "控制 TNT 矿车爆炸是否破坏地形", "跟随规则 tntExplodes", "只伤实体、不破坏方块", "全服"));
        put(slot(EXPLOSION_L, Control.EXPLOSION_ORBITAL), switchCell(devToggle(Items.TNT, "TNT 轨道炮破坏地形", ExplosionRules.orbitalTerrain),
                "控制轨道炮爆炸是否破坏地形", "跟随规则 tntExplodes", "只伤实体、不破坏方块", "全服"));
        put(slot(EXPLOSION_L, Control.EXPLOSION_CANNON), switchCell(devToggle(Items.WITHER_SKELETON_SKULL, "凋零轨道炮破坏地形", ExplosionRules.cannonTerrain),
                "控制凋零轨道炮是否破坏地形", "跟随规则 mobGriefing", "只伤实体、不破坏方块", "全服"));
    }

}
