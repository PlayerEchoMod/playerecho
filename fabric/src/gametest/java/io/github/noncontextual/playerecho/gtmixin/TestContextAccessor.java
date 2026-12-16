package io.github.noncontextual.playerecho.gtmixin;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只在 GameTest：LiveTests 由 TestContext 找回它的 GameTestState（是否已结束、测试框） */
@Mixin(GameTestHelper.class)
public interface TestContextAccessor {
    @Accessor("testInfo") GameTestInfo fakesoldiers$state();
}
