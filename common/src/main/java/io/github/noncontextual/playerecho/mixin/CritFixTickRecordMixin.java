package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.input.CritFixCompat;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Crit Fix 的 Entity.tick TAIL 回调（priority 1000）之前（AC-ENV-2）：TAIL 回调按应用顺序插在 return 前，900 先跑 */
@Mixin(value = Entity.class, priority = 900)
public abstract class CritFixTickRecordMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void fakesoldiers$critFixRecord(CallbackInfo ci) {
        CritFixCompat.record((Entity) (Object) this);
    }
}
