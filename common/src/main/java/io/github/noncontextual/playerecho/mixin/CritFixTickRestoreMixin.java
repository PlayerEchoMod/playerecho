package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.input.CritFixCompat;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Crit Fix 的 Entity.tick TAIL 回调之后（AC-ENV-2）：受控兵的 fallDistance 还原成它加之前的值 */
@Mixin(value = Entity.class, priority = 1100)
public abstract class CritFixTickRestoreMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void fakesoldiers$critFixRestore(CallbackInfo ci) {
        CritFixCompat.restore((Entity) (Object) this);
    }
}
