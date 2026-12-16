package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.Attention;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AttentionProbeTest {
    @Test
    void spectatorDoesNotEnterHostileFacts() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        // Mode checks need a player, but no world state or connection.
        ModePlayer player = (ModePlayer) ((Unsafe) field.get(null)).allocateInstance(ModePlayer.class);
        var position = Entity.class.getDeclaredField("position");
        position.setAccessible(true);
        position.set(player, new Vec3(2, 1, 3));
        player.mode = GameType.SPECTATOR;
        Attention.Facts facts = new Attention.Facts();
        assertEquals(-1, AttentionProbe.recordHostile(facts, player));
        assertEquals(0, facts.hostiles);
        player.mode = GameType.CREATIVE;
        assertEquals(-1, AttentionProbe.recordHostile(facts, player));
        player.mode = GameType.SURVIVAL;
        assertEquals(0, AttentionProbe.recordHostile(facts, player));
        assertEquals(1, facts.hostiles);
    }

    private static final class ModePlayer extends Player {
        private GameType mode;

        private ModePlayer() {
            super(null, null);
        }

        @Override
        public GameType gameMode() {
            return mode;
        }
    }
}
