package io.github.noncontextual.playerecho.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.SpentLava;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** TAIL1226 */
@Mixin(BucketItem.class)
public abstract class BucketPlacementMixin {
    @WrapOperation(method = "emptyContents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean playerecho$pour(Level level, BlockPos pos, BlockState state, int flags, Operation<Boolean> original, LivingEntity actor) {
        if (state != Blocks.LAVA.defaultBlockState() || !(level instanceof ServerLevel world)
                || !(actor instanceof ServerPlayer player) || BotInput.active(player) == null || world.getBlockState(pos) == state)
            return original.call(level, pos, state, flags);
        SpentLava.begin(world, pos);
        boolean placed = false;
        try {
            placed = original.call(level, pos, state, flags);
            return placed;
        } finally {
            if (!placed) SpentLava.cancel(world, pos);
        }
    }
}
