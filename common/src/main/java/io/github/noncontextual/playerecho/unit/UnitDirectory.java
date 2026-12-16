package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

public interface UnitDirectory {
    BotUnit player(ServerPlayer player);
    BotUnit id(UUID id);
    UUID leader(BotUnit unit);
    Formation formation();
    int crowd(UUID owner, String world, long now);
    int shout(BotUnit unit, ServerPlayer player, LivingEntity attack, long now);
    boolean leaderImmune();
    int squad(BotUnit unit, String name);
    String sharedRouteFaction(String name);
    boolean followsLeaderAnchor(String orderType);
    boolean nullSquadOrder(String name, int heardSquad, int viewSequence);
    boolean currentSquadOrder(BotUnit unit, String name, int heardSquad, int viewSequence);
    long postureSequence();
    long postureSetFor(String name);
    Ceremony ceremonyFor(String name);
    Ceremony.Equip equipFor(String name);
    UnitOrders.ForcedOrder forcedFor(String name);
    void forcedDone(String name, long id);
    void observeGreeting(ServerPlayer player, Snapshot.IdleView view);
}
