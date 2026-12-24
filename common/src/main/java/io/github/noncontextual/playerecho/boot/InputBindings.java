package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.InputHost;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.MtSense;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.unit.SplashImpact;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.brain.core.Intent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

final class InputBindings implements InputHost {
    @Override public Unit unit(ServerPlayer player) { return NullArmy.unitOf(player); }
    @Override public boolean friendly(ServerPlayer player, Entity other) { return Relations.friendly(player, other); }
    @Override public boolean enemy(ServerPlayer player, Entity other) { return CalloutAnswer.enemyOf(player, other); }
    @Override public boolean digAllowed(ServerPlayer player) { return LeaderArmy.digAllowed(player); }
    @Override public boolean placeAllowed(ServerPlayer player) { return LeaderArmy.placeAllowed(player); }
    @Override public boolean entryRide(ServerPlayer player) { return io.github.noncontextual.playerecho.deploy.EntryRides.riding(player); }
    @Override public boolean equipmentHeld(ServerPlayer player) { return EquipmentEscrow.held(player); }
    @Override public boolean splashAllowed(ServerPlayer player, ItemStack stack) { return SplashImpact.canUse(player, stack); }
    @Override public boolean matchesSupply(int kind, ItemStack stack) { return ShulkerProbe.matches(kind, stack); }
    @Override public int foodSlot(ServerPlayer player, String selector) { return Survival.foodSlot(player, selector); }

    @Override public void traceCrosshair(ServerPlayer player, Vec3 eye, Vec3 end, double maxSq, double reach) {
        MtSense.seen(player, eye, end, maxSq, reach);
    }

    @Override public void acknowledgeRoute(ServerPlayer player, BotInput input) {
        MacePack.acknowledgeRoute(player, input);
    }

    @Override public void guardMotors(ServerPlayer player, BotInput input, List<Intent> granted, boolean escapeLook,
                                      List<BotInput.Action> escapeRockets, List<BotInput.Action> orbitRockets) {
        MacePack.guardInputMotors(player, input, granted, escapeLook, escapeRockets, orbitRockets);
    }

    static void installMovementReflexes() {
        SwimControl.wireUnitLookup(BotUnit::swimControl);
        BotInput.wireMovementReflexes(new BotInput.MovementReflexes() {
            @Override public void removeGlider(UUID id) {
                ElytraNet.remove(id);
            }

            @Override public void tickGlider(ServerPlayer player, BotInput input) {
                ElytraNet.tick(player, input);
            }

            @Override public void acceptGliderInputs(ServerPlayer player, BotInput input, long now, boolean lookApplied, boolean moveApplied) {
                ElytraNet.acceptRecoveryInputs(player, input, now, lookApplied, moveApplied);
            }

            @Override public boolean prepareSwimLook(ServerPlayer player, BotInput input) {
                return SwimControl.prepareReflexLook(player, input);
            }

            @Override public BotInput.SwimKeys swimKeys(ServerPlayer player, BotInput input) {
                return SwimControl.reflexKeys(player, input);
            }
        });
    }
}
