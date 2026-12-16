package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.BrainHost;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

public interface UnitHost extends BrainHost {
    public void bind(ServerPlayer player, Player master);
}
