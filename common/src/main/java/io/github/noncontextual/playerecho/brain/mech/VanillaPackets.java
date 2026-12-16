package io.github.noncontextual.playerecho.brain.mech;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;

/** Server-thread packet boundary. Bytecode sources and headless prediction limits: docs/INPUT.md. */
public final class VanillaPackets {
    private int sequence;
    private static ServerPlayer receiving;
    private static InteractionResult result;

    public static void clearRuntime() {
        receiving = null;
        result = null;
    }

    public int nextSequence() {
        return ++sequence;
    }

    public void action(ServerPlayer player, ServerboundPlayerActionPacket.Action action, BlockPos pos, Direction side) {
        boolean sequenced = action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                || action == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, side, sequenced ? nextSequence() : 0));
    }

    /** Observe the handler's one execution; never call the interaction a second time to obtain its result. */
    public InteractionResult interact(ServerPlayer player, Runnable packet) {
        if (!player.level().getServer().isSameThread()) throw new IllegalStateException("bot packet off server thread");
        ServerPlayer previous = receiving;
        InteractionResult previousResult = result;
        receiving = player;
        result = InteractionResult.PASS;
        try {
            packet.run();
            return result;
        } finally {
            receiving = previous;
            result = previousResult;
        }
    }

    public static InteractionResult observe(ServerPlayer player, InteractionResult value) {
        if (receiving == player) result = value;
        return value;
    }
}
