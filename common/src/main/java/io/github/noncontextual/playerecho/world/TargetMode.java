package io.github.noncontextual.playerecho.world;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

public final class TargetMode {
    private TargetMode() {}

    public static boolean permitsCombat(Entity entity) {
        return !entity.isSpectator() && !(entity instanceof Player player && player.isCreative());
    }
}
