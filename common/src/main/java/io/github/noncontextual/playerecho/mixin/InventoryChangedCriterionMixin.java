package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.PerfNoAdvancements;
import net.minecraft.advancements.criterion.InventoryChangeTrigger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** perf_1106 P3c：原版每次背包格变化先数一遍全部格子（满 / 空 / 占用）再进 trigger；兵没登记条件，这一遍也省掉 */
@Mixin(InventoryChangeTrigger.class)
public abstract class InventoryChangedCriterionMixin {
    @Inject(method = "trigger(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noCount(ServerPlayer player, Inventory inventory, ItemStack stack, CallbackInfo ci) {
        if (PerfNoAdvancements.skip(player)) ci.cancel();
    }
}
