package io.github.noncontextual.playerecho.gtmixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.noncontextual.playerecho.GameTestLimits;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** 测试第一 tick 对齐到服务器周期（docs/design/determinism.md §4），不占用单项 maxTicks。 */
@Mixin(GameTestInfo.class)
public abstract class TestStartAlignMixin {
    @Shadow @Final private ServerLevel level;
    @Unique private static int playerecho$lastWaitTick = -1;

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;allMatch(Ljava/util/function/Predicate;)Z"))
    private boolean playerecho$alignStart(boolean ready) {
        var server = level.getServer();
        int tick = server.getTickCount();
        // GameTestServer 不按实时时钟跑。仅在原版仍等异步加载时让出一个 tick，同批多个测试共用这次等待。
        if (!ready && server instanceof GameTestServer && playerecho$lastWaitTick != tick) {
            playerecho$lastWaitTick = tick;
            LockSupport.parkNanos(server.tickRateManager().nanosecondsPerTick());
        }
        int period = GameTestLimits.ALIGN_PERIOD;
        return ready && (period <= 0 || tick % period == 0);
    }
}
