package io.github.noncontextual.playerecho.boot;

import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.weapons.ExplosionRules;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeStateTest {
    @Test
    void stopClearsServerSamplesAndProbe() {
        var owner = RuntimeFixtures.owners().stream()
                .filter(o -> o.name().equals("MsptGuard") && o.phase() == RuntimeState.Phase.STOPPED)
                .findFirst().orElseThrow();
        MsptGuard.probe = () -> 75;
        MsptGuard.lagMs = 3;
        MsptGuard.last = 75;
        try {
            owner.clear().accept(null);
            assertNull(MsptGuard.probe);
            assertEquals(0, MsptGuard.lagMs);
            assertEquals(0, MsptGuard.last);
        } finally {
            MsptGuard.clearRuntime();
        }
    }

    @Test
    void reloadCallbacksAndDelegatedStopHaveSeparateOwners() {
        assertEquals("McBlockGrid", RuntimeFixtures.delegates().get("ReachCache"));
        var names = RuntimeFixtures.owners().stream().filter(o -> o.phase() == RuntimeState.Phase.RELOADED)
                .map(RuntimeState.Owner::name).toList();
        assertTrue(names.containsAll(java.util.List.of("AttentionProbe", "DeploymentReservations", "ReachCache", "ContentRegistry")));
        assertEquals("AttentionProbe", RuntimeFixtures.delegates().get("Attention"));
        assertFalse(names.contains("StrikePanel"));
    }

    @Test
    void stopDiscardsWorldSettingsAndSeededRandomStream() {
        var stream = Rng.of(new java.util.Random(20));
        GlobalRng.set(stream);
        ExplosionRules.restoreForTests(true, true, true, true);
        runOwner("GlobalRng", RuntimeState.Phase.STOPPED);
        runOwner("ExplosionRules", RuntimeState.Phase.STOPPED);
        assertNotSame(stream, GlobalRng.get());
        assertTrue(ExplosionRules.tntTerrain && ExplosionRules.orbitalTerrain && ExplosionRules.cannonTerrain && !ExplosionRules.drops);
    }

    @Test
    void reloadDiscardsDerivedParametersAndKeepsPublishedContent() {
        var content = ContentRegistry.get();
        var old = ContentRegistry.followFlight();
        var route = RouteParams.get();
        assertSame(route, RouteParams.get());
        runOwner("ContentRegistry", RuntimeState.Phase.RELOADED);
        assertSame(content, ContentRegistry.get());
        assertNotSame(old, ContentRegistry.followFlight());
        assertNotSame(route, RouteParams.get());
        assertEquals(route, RouteParams.get());
    }

    private static void runOwner(String name, RuntimeState.Phase phase) {
        RuntimeFixtures.owners().stream().filter(o -> o.name().equals(name) && o.phase() == phase)
                .findFirst().orElseThrow().clear().accept(null);
    }
}
