package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 寻路缓存的方块变化通知（11-04 P4）。WorldChunk.setBlockState 是活区块改方块的唯一入口：World.setBlockState（玩家放挖、
 * 爆炸、流体、活塞、命令、结构放置）与 WrapperProtoChunk 都经过它；直接写 ChunkSection 的只有世界生成（ProtoChunk）。
 * HEAD 处比对现状，只在状态真的要变时通知；setBlockState 里递归触发的连锁改块各自再进这里。
 */
@Mixin(LevelChunk.class)
public abstract class WorldChunkBlockChangeMixin {
    @Inject(method = "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("HEAD"))
    private void fakesoldiers$navBlockChanged(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        MtGuard.check("LevelChunk.setBlockState");
        io.github.noncontextual.playerecho.world.SpentLava.changing((LevelChunk) (Object) this, pos, state);
        // 没有寻路缓存（没出过兵）：无可失效，不读方块（mixin_audit_1120 (4)）。MT-0 预测也只在有兵时做，同样不用记
        if (!McBlockGrid.live && !io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute.live) return;
        LevelChunk chunk = (LevelChunk) (Object) this;
        if (chunk.getLevel() instanceof ServerLevel world && chunk.getBlockState(pos) != state) {
            McBlockGrid.blockChanged(world, pos);
            io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute.blockChanged(world, pos.getX(), pos.getY(), pos.getZ(), world.getServer().isSameThread());
            // MT-0 预测键的方块版本（perf_mt.md §2.1「方块代号」）
            io.github.noncontextual.playerecho.brain.mt.Mt.blockChanged();
        }
    }

    @Inject(method = {"setBlockEntity", "removeBlockEntity"}, at = @At("HEAD"))
    private void fakesoldiers$guardBlockEntityWrite(CallbackInfo ci) {
        MtGuard.check("LevelChunk block entity write");
    }
}
