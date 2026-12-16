package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.world.CarpetFall;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** carpetFakeFall（AC-ENV-5..11）：记下 move 前的位置，move 结束后按实际位移给不受控 Carpet 假人结算下落 */
@Mixin(Entity.class)
public abstract class CarpetFakeFallMixin {
    @Unique
    private Vec3 fakesoldiers$moveFrom;

    @Inject(method = "move", at = @At("HEAD"))
    private void fakesoldiers$moveHead(MoverType type, Vec3 movement, CallbackInfo ci) {
        fakesoldiers$moveFrom = CarpetFall.fakeFall() ? ((Entity) (Object) this).position() : null;
    }

    @Inject(method = "move", at = @At("TAIL"))
    private void fakesoldiers$moveTail(MoverType type, Vec3 movement, CallbackInfo ci) {
        Vec3 from = fakesoldiers$moveFrom;
        fakesoldiers$moveFrom = null;
        if (from != null) CarpetFall.moved((Entity) (Object) this, type, from);
    }
}
