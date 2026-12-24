package io.github.noncontextual.playerecho.army;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public record ArmyBossFacts(Predicate<LeaderArmy> leads,
                            Predicate<UUID> player,
                            Predicate<String> army,
                            BooleanSupplier anyHostileArmies,
                            BiPredicate<LeaderArmy, String> hostileArmy,
                            BiPredicate<LeaderArmy, Entity> hostilePlayer,
                            BiPredicate<LeaderArmy, Boolean> blockEditAllowed,
                            BiPredicate<LeaderArmy, UUID> locks,
                            Function<LeaderArmy, String> carrier,
                            Consumer<UUID> targetGone,
                            Consumer<ServerPlayer> refillTotem,
                            BiConsumer<ServerPlayer, ItemStack> poppedTotem,
                            Consumer<LeaderArmy> cancelStaging,
                            Consumer<LeaderArmy> voided,
                            BiPredicate<LeaderArmy, Entity> allied,
                            java.util.function.BiFunction<io.github.noncontextual.playerecho.unit.BotUnit, UUID,
                                    io.github.noncontextual.playerecho.unit.UnitOrders.March> march) {
    private static ArmyBossFacts current = new ArmyBossFacts(a -> false, id -> false, f -> false,
            () -> false, (a, f) -> false, (a, e) -> false, (a, dig) -> true, (a, id) -> false,
            a -> null, id -> {}, p -> {}, (p, stack) -> {}, a -> {}, a -> {}, (a, e) -> false, (unit, leader) -> null);

    public static void install(ArmyBossFacts facts) {
        current = facts;
    }

    static ArmyBossFacts current() {
        return current;
    }
}
