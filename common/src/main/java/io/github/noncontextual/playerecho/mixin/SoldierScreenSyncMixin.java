package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.mech.Lean;
import io.github.noncontextual.playerecho.army.PerfNoAdvancements;
import com.llamalad7.mixinextras.injector.WrapWithCondition;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * tick_profile.md §15 D（bodyLean）：本 mod 的兵每 tick 的界面同步（ServerPlayerEntity.tick 里 currentScreenHandler.sendContentUpdates：46 格逐格比对、
 * 变了就复制一份）不做。它只做两件事：把格子发给兵的客户端（Carpet 假人的连接丢包），和通知界面监听者——兵身上只有原版那一个，
 * 唯一的动作是 Criteria.INVENTORY_CHANGED，兵的成就不登记（P3c，PerfNoAdvancements.skip 为真时才跳）。背包本身、点格子（onClickSlot 末尾照样同步）、
 * canUse / 关界面都不动。law215：兵的 s_screen 0.65 ms / tick
 */
@Mixin(ServerPlayer.class)
public abstract class SoldierScreenSyncMixin {
    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V"))
    private boolean playerecho$syncOnlyWithClient(AbstractContainerMenu handler) {
        return !Lean.BODY || !PerfNoAdvancements.skip((ServerPlayer) (Object) this);
    }
}
