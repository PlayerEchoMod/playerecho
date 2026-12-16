package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** ClientPlayerInteractionManager attackBlock / updateBlockBreakingProgress / cancelBlockBreaking; INPUT.md. */
public final class ClientBlockBreaking {
    private BlockPos pos;
    private ItemStack tool = ItemStack.EMPTY;
    private float progress;
    private int cooldown;

    public boolean breaking() { return pos != null; }
    public int cooldown() { return cooldown; }
    /** 正按住在挖 at 这一格 */
    public boolean breakingAt(BlockPos at) { return at.equals(pos); }

    public void cancel(ServerPlayer player, VanillaPackets packets) {
        if (pos != null) packets.action(player, Action.ABORT_DESTROY_BLOCK, pos, Direction.DOWN);
        pos = null;
        progress = 0;
    }

    /** Held attack, after right-click processing. A new target starts without accumulating progress until the next update. */
    public boolean update(ServerPlayer player, HitResult hit, VanillaPackets packets) {
        if (cooldown > 0) {
            cooldown--;
            return true;
        }
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) {
            cancel(player, packets);
            return false;
        }
        BlockPos at = block.getBlockPos();
        var world = player.level();
        var state = world.getBlockState(at);
        if (state.isAir()) {
            pos = null;
            return false;
        }
        if (!at.equals(pos) || !ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) {
            return start(player, block, packets);
        }
        progress += state.getDestroyProgress(player, world, at);
        if (progress >= 1) {
            packets.action(player, Action.STOP_DESTROY_BLOCK, at, block.getDirection());
            pos = null;
            progress = 0;
            cooldown = 5;
        }
        return true;
    }

    public boolean start(ServerPlayer player, BlockHitResult block, VanillaPackets packets) {
        BlockPos at = block.getBlockPos();
        if (!player.isCreative() && at.equals(pos) && ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) return true;
        cancel(player, packets);
        var world = player.level();
        if (player.blockActionRestricted(world, at, player.gameMode.getGameModeForPlayer())
                || !world.getWorldBorder().isWithinBounds(at)) return false;
        var state = world.getBlockState(at);
        if (state.isAir()) return false;
        float delta = state.getDestroyProgress(player, world, at);
        packets.action(player, Action.START_DESTROY_BLOCK, at, block.getDirection());
        if (player.isCreative()) {
            cooldown = 5;
        } else if (delta < 1) {
            pos = at.immutable();
            tool = player.getMainHandItem().copy();
            progress = 0;
        }
        return true;
    }
}
