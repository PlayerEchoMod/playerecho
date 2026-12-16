package io.github.noncontextual.playerecho.dev.mixin.tickprof;

import io.github.noncontextual.playerecho.dev.TickProf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 整 tick 画像 §2.2 / H1：兵自己的 move（碰撞）计时；推挤对数（兵推兵 / 兵与其他 / 其他之间） */
@Mixin(Entity.class)
public abstract class TpEntityMixin {
    @Inject(method = "move", at = @At("HEAD"))
    private void playerecho$moveBegin(MoverType type, Vec3 movement, CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.begin(TickProf.S_MOVE);
    }

    @Inject(method = "move", at = @At("RETURN"))
    private void playerecho$moveEnd(MoverType type, Vec3 movement, CallbackInfo ci) {
        if (TickProf.on && TickProf.self(this)) TickProf.end(TickProf.S_MOVE);
    }

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void playerecho$push(Entity other, CallbackInfo ci) {
        if (TickProf.on) TickProf.push((Entity) (Object) this, other);
    }
}
