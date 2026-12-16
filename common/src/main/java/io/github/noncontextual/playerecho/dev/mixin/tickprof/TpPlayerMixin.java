package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 整 tick 画像 §2.2 / H1：兵的界面同步（ServerPlayerEntity.tick 里的 sendContentUpdates：逐格比对 46 格）与背包逐格 inventoryTick（PlayerEntity.tickMovement）。
 * playerTick 整段与输入层头尾在 mixin/ServerPlayerEntityMixin（与输入层同一个注入，顺序确定）
 */
@Mixin({ServerPlayer.class, Player.class})
public abstract class TpPlayerMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V"))
    private void playerecho$screenBegin(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.begin(TickProf.S_SCREEN);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V", shift = At.Shift.AFTER))
    private void playerecho$screenEnd(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.end(TickProf.S_SCREEN);
    }

    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;tick()V"))
    private void playerecho$invBegin(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.begin(TickProf.S_INV);
    }

    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;tick()V", shift = At.Shift.AFTER))
    private void playerecho$invEnd(CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.end(TickProf.S_INV);
    }
}
