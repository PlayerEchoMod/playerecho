package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public final class ArmyPanels implements LeaderDispatcher.Presentation {
    @Override public String selectedFaction(ServerPlayer player) {
        return StrikePanel.faction(player);
    }

    @Override public void forget(UUID player) {
        StrikePanel.forget(player);
    }

    @Override public void primaryTargetChanged(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            if (player.containerMenu instanceof StrikePanel panel) panel.refresh();
    }

    @Override public void commandApplied(MinecraftServer server) {
        refreshAfterCommand(server);
    }

    static void refreshAfterCommand(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            if (player.containerMenu instanceof StrikePanel panel) panel.refresh();
            else if (player.containerMenu instanceof SquadPanel panel) panel.refresh();
    }

    @Override public void presetChanged(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            if (player.containerMenu instanceof StrikePanel panel) panel.refresh();
            else if (player.containerMenu instanceof SpecialItemsPanel panel) panel.refresh();
    }

    @Override public boolean patrolParticles(UUID player) {
        return UxSettings.patrolParticles(player);
    }
}
