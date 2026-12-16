package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.TokenItems;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 掉在地上的信物只有真人玩家和这支军队自己的兵捡得起（design/army_model.md §2.1 总则 5、army_model_addendum_1115 §1）。漏斗照常能吸走：它不问这两处 */
@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {
    /** 原版生物捡掉落物的统一循环（MobEntity.tickMovement，以及海豚、狐狸、熊猫、袭击者各自的目标）在动手前问的那一次；玩家捡东西不经过这里 */
    @Inject(method = "hasPickUpDelay", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$tokenNotForMobs(CallbackInfoReturnable<Boolean> cir) {
        if (TokenItems.guarded((ItemEntity) (Object) this)) cir.setReturnValue(true);
    }

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$tokenNotForSoldiers(Player player, CallbackInfo ci) {
        if (TokenItems.refuses((ItemEntity) (Object) this, player)) ci.cancel();
    }

    /** 兵捡起了自己军队的信物：记下信物在它身上（拾取事件，一次；不扫兵的背包） */
    @Inject(method = "playerTouch", at = @At("RETURN"))
    private void fakesoldiers$tokenPickedUp(Player player, CallbackInfo ci) {
        if (TokenItems.guarded((ItemEntity) (Object) this)) TokenItems.pickedUp((ItemEntity) (Object) this, player);
    }
}
