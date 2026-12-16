package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.army.PerfNoTrack;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * perf_1106 P1：updatePosition(player) 开头遍历全部 entityTrackers——自己那条按全世界玩家更新谁追踪自己，其余每条调 updateTrackedStatus(player)。
 * 兵不当观察者（EntityTrackerMixin），后者对兵全是空操作；这里把遍历换成只含自己那条，O(实体数) → O(1)。
 * 后半段（观察区段、区块票 handleChunkLeave / Enter、发区块包）不动，区块加载与 canTickChunk 照原版。
 */
@Mixin(ChunkMap.class)
public abstract class ServerChunkLoadingManagerMixin {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private net.minecraft.server.level.PlayerMap playerMap;
    @Unique private io.github.noncontextual.playerecho.world.FireSpreadNear<ServerPlayer> fakesoldiers$fire;

    /**
     * 作者 11-17「岩浆判定卡死」：岩浆随机刻判断火能否蔓延时原版把全部玩家挨个比距离，同结果快路见 FireSpreadNear。
     * -Dplayerecho.fireSpreadFast=false 回到原版
     */
    @Inject(method = "anyPlayerCloseEnoughTo", at = @At("HEAD"), cancellable = true)
    private void fakesoldiers$fireSpreadFast(net.minecraft.core.BlockPos pos, int radius, CallbackInfoReturnable<Boolean> cir) {
        if (!io.github.noncontextual.playerecho.world.FireSpreadFast.ON) return;
        if (fakesoldiers$fire == null) fakesoldiers$fire = io.github.noncontextual.playerecho.world.FireSpreadFast.create();
        cir.setReturnValue(fakesoldiers$fire.anyWithin(playerMap.getAllPlayers(), pos.getX(), pos.getY(), pos.getZ(), radius, level.getGameTime()));
    }

    /**
     * 待命兵不挂玩家区块票、不生成区块（PerfNoTrack.noChunkTickets）。原版 handlePlayerAddedOrRemoved 与 updatePosition 都按这个判断挂 / 摘票，
     * 判断变了的那次 updatePosition 换票。require = 0：别的 mod 改掉这个方法时退回原版（待命兵照样挂票）
     */
    @ModifyReturnValue(method = "skipPlayer", at = @At("RETURN"), require = 0)
    private boolean fakesoldiers$stagedNoChunks(boolean original, @Local(argsOnly = true) ServerPlayer player) {
        return original || PerfNoTrack.noChunkTickets(player);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @WrapOperation(method = "move", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;values()Lit/unimi/dsi/fastutil/objects/ObjectCollection;"))
    private ObjectCollection fakesoldiers$ownTrackerOnly(Int2ObjectMap trackers, Operation<ObjectCollection> original,
                                                       @Local(argsOnly = true) ServerPlayer player) {
        if (!PerfNoTrack.skip(player)) return original.call(trackers);
        Object own = trackers.get(player.getId());
        return own == null ? ObjectLists.emptyList() : ObjectLists.singleton(own);
    }

    /**
     * tick_profile.md §15 B（inputLean）：挪动的玩家自己那条追踪器按全世界玩家逐个 updateTrackedStatus(q)；q 是不当观察者的兵（P1）且一定不在
     * listeners 里（ListenerCount.noop）时，那次调用在 EntityTrackerMixin.noViewer 开头就取消、什么都不做——这里先把这些 q 拿掉，不进那次调用。
     * 其余 q 照原次序原样调用。law215 上兵每次移动包都走这里（300 名玩家里约 100 名是兵），JFR 估 1.3 ms / tick
     */
    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;players()Ljava/util/List;"))
    private List<ServerPlayer> fakesoldiers$liveObservers(ServerLevel world, Operation<List<ServerPlayer>> original) {
        List<ServerPlayer> all = original.call(world);
        return io.github.noncontextual.playerecho.brain.mech.Lean.INPUT ? PerfNoTrack.observers(all) : all;
    }
}
