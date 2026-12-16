package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** docs/design/perf_parallel_decide.md ADR M1 */
@Mixin(Level.class)
public abstract class MtLevelWriteGuardMixin {
    @Inject(method = {"setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z"}, at = @At("HEAD"))
    private void fakesoldiers$guardBlockWrite(CallbackInfoReturnable<Boolean> cir) {
        MtGuard.check("Level block write");
    }
}
