package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.world.TeamCache;

import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.WolfCannon;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.function.Consumer;

public final class ArmyWeapons {
    /** 竿 / 号角所属军队的信物没开这项能力时拒绝编辑（ontology §5 配置来源） */
    public static boolean refuse(ServerPlayer player, LeaderArmy army, String ability) {
        String message = army.token().refusal(ability);
        if (message != null) LeaderNotify.actionBar(player, message);
        return message != null;
    }

    private ArmyWeapons() {}

    /** 手持竿左键（同珍珠炮 PearlRodPanel.leftClick：挥手 / 左键方块 / 左键实体，同一手势只开一次）：这根竿的设置页 */
    public static boolean mobOrbitalLeftClick(ServerPlayer player, boolean swing, Consumer<ServerPlayer> openSettings) {
        if (!MobOrbital.isRod(player.getMainHandItem())) return false;
        if (HornControl.freshLeft(player, swing, LeaderClick.GESTURE_GAP)) {
            LeaderArmy army = ToolTag.leader(player, player.getMainHandItem());
            if (army == null || refuse(player, army, Abilities.MOB_ORBITAL)) return true;
            openSettings.accept(player);
        }
        return true;
    }

    public static void useMobOrbital(ServerPlayer player, ItemStack rod) {
        MobOrbital.use(player, rod, LeaderNotify::actionBar);
    }

    public static int launchWolves(ServerLevel world, LivingEntity shooter, BlockPos target, int count) {
        return WolfCannon.launch(world, shooter, target, count, TeamCache::teammate);
    }

    public static void useWolfCannon(ServerPlayer player, ItemStack rod) {
        WolfCannon.use(player, rod, TeamCache::teammate, LeaderNotify::actionBar);
    }
}
