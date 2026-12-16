package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.UnitTracker;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MinecartItem;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecartItem.class)
public abstract class CartPlacementObservationMixin {
    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"))
    private void playerecho$recordCart(UseOnContext use, CallbackInfoReturnable<InteractionResult> cir) {
        if (use.getPlayer() instanceof ServerPlayer player && use.getItemInHand().is(Items.TNT_MINECART)) {
            UnitTracker.cartPlaced(player);
        }
    }
}
