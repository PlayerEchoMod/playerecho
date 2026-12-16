package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.PortalFollow;
import org.junit.jupiter.api.Test;

import java.util.UUID;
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

    @Test void aDepartedLeaderIsNotAnInvitationToChaseTheOldReturnGate() {
        var key = new PortalFollow.ReturnKey(LEADER, "life1", OVERWORLD, NETHER);
        assertFalse(key.matches(null, "life1", NETHER, null));
        assertFalse(key.matches(LEADER, "life1", NETHER, END));
    }
}
