package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;

import io.github.noncontextual.playerecho.army.ListenerCount;
import io.github.noncontextual.playerecho.army.PerfNoTrack;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;

/**
 * perf_1106 P1：受控兵不当任何实体的观察者。原版 updateTrackedStatus(player) 按距离 / 视距 / 区块把 player 加进或移出这个实体的 listeners
 * （加入时发生成包、onStartedTrackingBy）；对兵直接退出。出兵那一刻（还没接管）加进去的 listeners 在这里顺手移除，
 * 之后该实体换区段（tickEntityMovement）或兵下线（unloadEntity）时都会走到。
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class EntityTrackerMixin {
    @Shadow
    public abstract void removePlayer(ServerPlayer player);

    @Inject(method = "updatePlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$noViewer(ServerPlayer player, CallbackInfo ci) {
        if (!PerfNoTrack.skip(player)) return;
        if (!ListenerCount.noop(player.connection, playerecho$retired)) removePlayer(player);
        ci.cancel();
    }

    // P4c #3：ListenerCount 的计数——listeners 的增、删与追踪器退役（ListenerCount 类注释里是为什么跳过逐位相同）
    @Shadow
    @Final
    Set<ServerPlayerConnection> seenBy;
    @Unique
    private boolean playerecho$retired;

    // mixin_audit_1120 (1) 第 2 条：原来两处 WrapOperation 每次都经 MixinExtras 转调（没出兵也走）。改成读 add / remove 的返回值计数，
    // 「一定是空操作」的跳过挪到 stopTracking(player) 开头：处理器不在 listeners 里时原版 remove 返回 false、整个方法什么都不做，逐位相同
    @ModifyExpressionValue(method = "updatePlayer(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/Set;add(Ljava/lang/Object;)Z"))
    private boolean playerecho$countAdd(boolean changed, @Local(argsOnly = true) ServerPlayer player) {
        if (changed) ListenerCount.added(player.connection, true, playerecho$retired);
        return changed;
    }

    @Inject(method = "removePlayer(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("HEAD"), cancellable = true)
    private void playerecho$skipNoopRemove(ServerPlayer player, CallbackInfo ci) {
        // tick_profile.md §15 B（inputLean）：计数说处理器一定不在 listeners 里（law215：兵挪动时自己那条追踪器对地图 NPC 观察者逐个 stopTracking，约 0.8 ms / tick）
        if (io.github.noncontextual.playerecho.brain.mech.Lean.INPUT && ListenerCount.noop(player.connection, playerecho$retired)) {
            Hooks.observation.trackerNoRemove();
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method = "removePlayer(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/Set;remove(Ljava/lang/Object;)Z"))
    private boolean playerecho$countRemove(boolean changed, @Local(argsOnly = true) ServerPlayer player) {
        if (changed) ListenerCount.removed(player.connection, true, playerecho$retired);
        return changed;
    }

    @Inject(method = "broadcastRemoved()V", at = @At("HEAD"))
    private void playerecho$retire(CallbackInfo ci) {
        if (playerecho$retired) return;
        playerecho$retired = true;
        ListenerCount.retire(seenBy);
    }
}
