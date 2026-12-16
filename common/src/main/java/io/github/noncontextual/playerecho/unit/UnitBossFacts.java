package io.github.noncontextual.playerecho.unit;

import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;

public record UnitBossFacts(BiFunction<BotUnit, ServerPlayer, UUID> lockedTarget,
                            Predicate<UUID> bossPlayer) {
    static final UnitBossFacts NONE = new UnitBossFacts((unit, player) -> null,
            id -> false);
}
