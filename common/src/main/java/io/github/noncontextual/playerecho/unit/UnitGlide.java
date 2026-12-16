package io.github.noncontextual.playerecho.unit;

import net.minecraft.server.level.ServerPlayer;

public interface UnitGlide {
    boolean active();
    Object taskOverride(BotUnit unit, ServerPlayer actor);
    ServerPlayer caller(BotUnit unit, ServerPlayer actor);
    boolean airEntry(BotUnit unit, long tick);
    boolean pendingOpening(BotUnit unit, ServerPlayer actor, long tick);
    void openingObserved(BotUnit unit, ServerPlayer actor, long tick);
}
