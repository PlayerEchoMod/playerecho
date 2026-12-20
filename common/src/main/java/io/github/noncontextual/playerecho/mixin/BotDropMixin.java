package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.bot.BotDrop;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 多名 Bot 阵亡会掉一地装备。落定的 Bot 掉落物只在原版本来就要动的 tick 跑整段：
 * 落定后每 4 tick 一次的移动检查、每 40 tick 一次的合并；其余 tick 只走拾取延迟和寿命
 */
@Mixin(ItemEntity.class)
public abstract class BotDropMixin extends Entity implements BotDrop {
    @Shadow
    private int age;
    @Shadow
    private int pickupDelay;
    @Unique
    private boolean fakesoldiers$botDrop;

    private BotDropMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Override
    public void fakesoldiers$botDrop() {
        fakesoldiers$botDrop = true;
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$settled(CallbackInfo ci) {
        if (!fakesoldiers$botDrop || tickCount < 20 || !onGround() || (tickCount + getId()) % 4 == 0 || tickCount % 40 == 0
                || age < 0 || age >= 5990 || isInWater() || getRemainingFireTicks() > 0 || getDeltaMovement().horizontalDistanceSqr() > 1.0E-5) return;
        if (pickupDelay > 0 && pickupDelay != 32767) pickupDelay--;
        age++;
        ci.cancel();
    }
}
