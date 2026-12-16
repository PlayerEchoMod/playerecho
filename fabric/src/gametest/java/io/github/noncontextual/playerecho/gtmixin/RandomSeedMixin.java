package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.DeterministicSeeds;
import net.minecraft.world.level.levelgen.RandomSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 只在测试服（决策记录对照）：DeterministicSeeds 打开时，服务端主线程上新建的原版随机源（实体、弹射物的 Random.create）按计数器给种子，
 * 不再按 nanoTime；别的线程照旧
 */
@Mixin(RandomSupport.class)
public abstract class RandomSeedMixin {
    @Inject(method = "generateUniqueSeed", at = @At("HEAD"), cancellable = true)
    private static void fakesoldiers$seed(CallbackInfoReturnable<Long> cir) {
        if (DeterministicSeeds.thread == Thread.currentThread()) cir.setReturnValue(DeterministicSeeds.next());
    }
}
