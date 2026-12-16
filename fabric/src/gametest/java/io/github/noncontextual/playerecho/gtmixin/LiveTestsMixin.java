package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.LiveTests;
import net.minecraft.gametest.framework.GameTestInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 只在 GameTest：测试函数开跑前登记（start 里随后调用测试函数），同批别的测试的清理据此认出它还在跑；整批结束还原全局开关 */
@Mixin(GameTestInfo.class)
public abstract class LiveTestsMixin {
    @Inject(method = "startTest", at = @At("HEAD"))
    private void fakesoldiers$live(CallbackInfo ci) {
        LiveTests.started((GameTestInfo) (Object) this);
    }

    /** 通过（completeIfSuccessful）与失败 / 超时（tick 里见到 exception）都经 complete */
    @Inject(method = "finish", at = @At("TAIL"))
    private void fakesoldiers$done(CallbackInfo ci) {
        LiveTests.completed((GameTestInfo) (Object) this);
    }
}
