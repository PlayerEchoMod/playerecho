package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import static org.junit.jupiter.api.Assertions.*;

class PortalReturnTest {
    private static final UUID LEADER = new UUID(1, 2), OTHER = new UUID(3, 4);
    private static final ResourceKey<Level> OVERWORLD = world("overworld"), NETHER = world("the_nether"), END = world("the_end");

    private static ResourceKey<Level> world(String name) {
        return ResourceKey.create(ResourceKey.createRegistryKey(Identifier.fromNamespaceAndPath("minecraft", "dimension")), Identifier.fromNamespaceAndPath("minecraft", name));
    }

    @Test void returnBelongsToTheActualLeaderAndTheSameLivingBody() {
        var key = new PortalFollow.ReturnKey(LEADER, "life1", OVERWORLD, NETHER);
        assertTrue(key.matches(LEADER, "life1", NETHER, OVERWORLD));
        assertFalse(key.matches(OTHER, "life1", NETHER, OVERWORLD));
        assertFalse(key.matches(LEADER, "life2", NETHER, OVERWORLD));
        assertFalse(key.matches(LEADER, "life1", OVERWORLD, OVERWORLD));
        assertFalse(key.matches(LEADER, "life1", NETHER, NETHER));
    }

    @Test void sameWorldNetworkLeavesTheRouteToTravel() {
        BlockPos at = new BlockPos(12, 70, 3);
        LongSet cells = LongSet.of(at.asLong());
        var network = new PortalFollow.Exit(OVERWORLD, cells, at, false, false, true, 10, new HashSet<>());
        assertEquals(PortalFollow.Entry.TRAVEL, network.entry(true, null));
        assertEquals(PortalFollow.Entry.FOLLOW, network.entry(false, null));
        assertEquals(PortalFollow.Entry.DONE, network.entry(false, network));

        var gateway = new PortalFollow.Exit(END, cells, at, false, true, false, 10, Set.of());
        assertEquals(PortalFollow.Entry.FOLLOW, gateway.entry(true, null));
        assertEquals(PortalFollow.Entry.DONE, gateway.entry(true, gateway));
        assertEquals(PortalFollow.Entry.FOLLOW, gateway.entry(true, network));

        var a = new PortalFollow.Departure(network, 13);
        var b = new PortalFollow.Departure(network, 14);
        assertFalse(a.start(12));
        assertTrue(network.taken().isEmpty());
        assertTrue(a.start(14));
        assertFalse(b.start(14));
        assertTrue(b.start(18));
        assertEquals(Set.of(14L, 18L), network.taken());
    }

    @Test void aDepartedLeaderIsNotAnInvitationToChaseTheOldReturnGate() {
        var key = new PortalFollow.ReturnKey(LEADER, "life1", OVERWORLD, NETHER);
        assertFalse(key.matches(null, "life1", NETHER, null));
        assertFalse(key.matches(LEADER, "life1", NETHER, END));
    }
}
