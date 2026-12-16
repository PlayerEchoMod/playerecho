package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.AimTrackGameTests;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * AimTrackGameTests 的钉脚（F6 瞄准跟踪夹具）：登记在 PINNED 里的实体水平方向不移动、水平速度清零，竖直照常（还能起跳）。
 * 兵照常按键、照常决策，只是身体不平移，两人连线的方位变化全由靶子的路径给。PINNED 平时为空，什么都不做
 */
@Mixin(Entity.class)
public abstract class AimPinMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true)
    private Vec3 playerecho$pinHorizontal(Vec3 movement, MoverType type) {
        Entity self = (Entity) (Object) this;
        if (AimTrackGameTests.PINNED.isEmpty() || !AimTrackGameTests.PINNED.contains(self)) return movement;
        Vec3 v = self.getDeltaMovement();
        self.setDeltaMovement(0, v.y, 0);
        return new Vec3(0, movement.y, 0);
    }
}
