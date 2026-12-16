package io.github.noncontextual.playerecho.gtmixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 只在测试服（docs/design/determinism.md §4 出兵时刻）：Carpet 出假人时按 UUID 在下载线程上异步查档案
 * （ProfileComponent.resolve → Util.getDownloadWorkerExecutor，再 whenCompleteAsync 回服务端线程），上线落在哪一 tick、同一 tick 出的几名谁先上线
 * 随线程调度与网络变：大脑登记顺序、错相相位、玩家列表（原版逐个处理玩家的移动与攻击）都跟着变。测试服直接给一个已完成的空名档案，
 * Carpet 照它自己的退路用本地造的离线档案，在出兵命令里同步上线。P2 起本模组的兵与测试替身都是 BotPlayer（同步上线），这里只管 GtBots.spawnCarpet 出的地图 Carpet 假人。
 * -Dplayerecho.asyncSpawn=true（-PasyncSpawn=true）恢复原版异步，作对照。
 */
@Pseudo
@Mixin(targets = "carpet.patches.EntityPlayerMPFake", remap = false)
public abstract class CarpetSyncProfileMixin {
    @Inject(method = "fetchGameProfile", at = @At("HEAD"), cancellable = true, remap = false)
    private static void playerecho$syncProfile(MinecraftServer server, UUID id, CallbackInfoReturnable<CompletableFuture<GameProfile>> cir) {
        if (Boolean.getBoolean("playerecho.asyncSpawn")) return;
        cir.setReturnValue(CompletableFuture.completedFuture(new GameProfile(id, "")));
    }
}
