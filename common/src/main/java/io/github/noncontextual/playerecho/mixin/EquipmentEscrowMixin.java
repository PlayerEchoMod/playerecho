package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class EquipmentEscrowMixin implements EquipmentEscrow.Holder {
    @Unique private EquipmentEscrow.Data playerecho$escrow;
    @Unique private java.util.List<EquipmentEscrow.Recovery> playerecho$recovery = java.util.List.of();

    @Override public EquipmentEscrow.Data playerecho$getEscrow() { return playerecho$escrow; }
    @Override public void playerecho$setEscrow(EquipmentEscrow.Data data) { playerecho$escrow = data; }
    @Override public java.util.List<EquipmentEscrow.Recovery> playerecho$getRecovery() { return playerecho$recovery; }
    @Override public void playerecho$setRecovery(java.util.List<EquipmentEscrow.Recovery> recovery) { playerecho$recovery = java.util.List.copyOf(recovery); }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void playerecho$save(ValueOutput view, CallbackInfo ci) {
        if (playerecho$escrow != null) view.store(EquipmentEscrow.KEY, EquipmentEscrow.Data.CODEC, playerecho$escrow);
        if (!playerecho$recovery.isEmpty()) view.store(EquipmentEscrow.RECOVERY_KEY, EquipmentEscrow.Recovery.CODEC.listOf(), playerecho$recovery);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void playerecho$load(ValueInput view, CallbackInfo ci) {
        playerecho$escrow = view.read(EquipmentEscrow.KEY, EquipmentEscrow.Data.CODEC).orElse(null);
        playerecho$recovery = view.read(EquipmentEscrow.RECOVERY_KEY, EquipmentEscrow.Recovery.CODEC.listOf()).orElse(java.util.List.of());
    }

    @Inject(method = "die", at = @At("HEAD"))
    private void playerecho$death(DamageSource source, CallbackInfo ci) {
        EquipmentEscrow.restore((ServerPlayer) (Object) this);
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void playerecho$respawn(ServerPlayer oldPlayer, boolean alive, CallbackInfo ci) {
        EquipmentEscrow.transfer(oldPlayer, (ServerPlayer) (Object) this, alive);
    }
}
