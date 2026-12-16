package io.github.noncontextual.playerecho.mixin;

import io.github.noncontextual.playerecho.platform.Hooks;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Hooks.BE_LOAD / BE_UNLOAD（neoforge_port_p3_multiloader §3.2）：注入点同 fabric-lifecycle-events server/LevelChunkMixin；
 * 那里 getBlockEntity 的 @Redirect 这里写成 @WrapOperation，与 Fabric API 自己的那条共存
 */
@Mixin(value = LevelChunk.class, priority = 500)
public abstract class HookBlockEntityMixin {
    @Shadow
    public abstract Level getLevel();

    @ModifyExpressionValue(method = "setBlockEntity", at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
    private <V> V fakesoldiers$loaded(V removed, BlockEntity blockEntity) {
        if (blockEntity != null && blockEntity != removed && getLevel() instanceof ServerLevel w) Hooks.BE_LOAD.forEach(l -> l.accept(blockEntity, w));
        return removed;
    }

    @Inject(method = "setBlockEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/BlockEntity;setRemoved()V", shift = At.Shift.AFTER))
    private void fakesoldiers$replaced(BlockEntity blockEntity, CallbackInfo ci, @Local(ordinal = 1) BlockEntity removed) {
        if (getLevel() instanceof ServerLevel w) Hooks.BE_UNLOAD.forEach(l -> l.accept(removed, w));
    }

    @WrapOperation(method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;createBlockEntity(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;")))
    private Object fakesoldiers$dropped(Map<?, ?> map, Object key, Operation<Object> original) {
        Object removed = original.call(map, key);
        if (removed != null && getLevel() instanceof ServerLevel w) Hooks.BE_UNLOAD.forEach(l -> l.accept((BlockEntity) removed, w));
        return removed;
    }

    @Inject(method = "removeBlockEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/BlockEntity;setRemoved()V"))
    private void fakesoldiers$removed(BlockPos pos, CallbackInfo ci, @Local BlockEntity removed) {
        if (removed != null && getLevel() instanceof ServerLevel w) Hooks.BE_UNLOAD.forEach(l -> l.accept(removed, w));
    }
}
