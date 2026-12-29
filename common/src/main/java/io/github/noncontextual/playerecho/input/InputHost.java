package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public interface InputHost {
    interface Unit {
        HabitView inputHabits();
        boolean loadoutActive();
        io.github.noncontextual.playerecho.brain.core.Snapshot seen();
        boolean ownsSupplyMenu(ServerPlayer player);
        Vec3 lavaBank(ServerPlayer player, int tick);
        void clearLavaBank();
        Ceremony keyPosture();
        /** 兵的统一失败记忆（backoff_audit_1207 §6.9 a26） */
        io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails();
    }

    Unit unit(ServerPlayer player);
    boolean friendly(ServerPlayer player, Entity other);
    boolean enemy(ServerPlayer player, Entity other);
    boolean digAllowed(ServerPlayer player);
    boolean placeAllowed(ServerPlayer player);
    boolean entryRide(ServerPlayer player);
    boolean equipmentHeld(ServerPlayer player);
    boolean splashAllowed(ServerPlayer player, ItemStack stack);
    boolean matchesSupply(int kind, ItemStack stack);
    int foodSlot(ServerPlayer player, String selector);
    void traceCrosshair(ServerPlayer player, Vec3 eye, Vec3 end, double maxSq, double reach);
    void acknowledgeRoute(ServerPlayer player, BotInput input);
    void guardMotors(ServerPlayer player, BotInput input, List<Intent> granted, boolean escapeLook,
                     List<BotInput.Action> escapeRockets, List<BotInput.Action> orbitRockets);
}
