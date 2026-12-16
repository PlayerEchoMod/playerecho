package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class PortalRingEntryTest {
    private static final Vec3 PIT = new Vec3(0, 20, 0);
    private record Site(int x, int z, int floor) {}

    @Test void thePitChoosesOnlyAnExistingOneStepRimAtItsRealStandingHeight() {
        assertEquals(new Vec3(3, 21, 0), PortalRing.rimEntry(true, PIT, 20, (x, z) -> x == 3 && z == 0));
        assertNull(PortalRing.rimEntry(true, PIT, 20, (x, z) -> false), "no supported clear rim means no invented route");
        assertEquals(new Vec3(-3, 21, 0), PortalRing.rimEntry(true, PIT, 20, (x, z) -> x == -3 && z == 0), "a blocked preferred side cannot become a placement target");
        assertEquals(16, PortalRing.RIM_CELLS.size());
        assertTrue(PortalRing.RIM_CELLS.stream().allMatch(c -> PortalRing.rim(c[0], c[1])));
    }

    @Test void airborneAlreadyOnTheRimAndOtherHeightsNeverAcquireAnEntry() {
        AtomicInteger probes = new AtomicInteger();
        PortalRing.Solid terrain = (x, z) -> { probes.incrementAndGet(); return true; };
        assertNull(PortalRing.rimEntry(false, PIT, 20, terrain));
        assertNull(PortalRing.rimEntry(true, new Vec3(0, 21, 0), 20, terrain));
        assertNull(PortalRing.rimEntry(true, new Vec3(0, 19, 0), 20, terrain));
        assertNull(PortalRing.rimEntry(true, new Vec3(2.5, 20, 0), 20, terrain));
        assertNull(PortalRing.rimEntry(true, new Vec3(4, 20, 0), 20, terrain));
        assertEquals(0, probes.get(), "an unrelated body must not query terrain");
    }

    @Test void nearestSupportedRimAndCoordinateTiesAreStable() {
        Vec3 first = PortalRing.rimEntry(true, PIT, 20, (x, z) -> true);
        assertEquals(new Vec3(-2, 21, -2), first);
        assertEquals(new Vec3(3, 21, 0), PortalRing.rimEntry(true, new Vec3(2, 20, 0), 20,
                (x, z) -> x == 3 && z == 0 || x == -3 && z == 0));
    }

    @Test void threeHundredBodiesShareOneProbeAndSiteChangesCannotRenewTheTickBudget() {
        var cache = new PortalRing.RimCache<Site>();
        AtomicInteger probes = new AtomicInteger();
        PortalRing.Solid east = (x, z) -> { probes.incrementAndGet(); return x == 3 && z == 0; };
        Site a = new Site(0, 0, 20), b = new Site(100, 100, 20);
        assertEquals(new Vec3(3, 21, 0), cache.entry(10, a, true, PIT, 20, east));
        for (int i = 0; i < 300; i++) {
            assertNull(cache.entry(10, b, true, PIT, 20, east), "a different site's terrain is not the first site's terrain");
            assertEquals(new Vec3(3, 21, 0), cache.entry(10, new Site(0, 0, 20), true, PIT, 20, east));
        }
        assertEquals(16, probes.get(), "16 probes, at most three world reads each, regardless of Bot count");
        PortalRing.Solid west = (x, z) -> { probes.incrementAndGet(); return x == -3 && z == 0; };
        assertEquals(new Vec3(-3, 21, 0), cache.entry(11, b, true, PIT, 20, west));
        assertNull(cache.entry(11, a, true, PIT, 20, west));
        assertEquals(32, probes.get(), "a new tick gets one fresh site's budget");
        for (int i = 0; i < 300; i++) {
            assertTrue(cache.supported(12, b, 20, -3, 0, west), "an airborne entry rechecks the same shared terrain");
            assertFalse(cache.supported(12, a, 20, -3, 0, west));
        }
        assertEquals(48, probes.get(), "held entries do not acquire a separate scan budget");
    }

    @Test void oneGroundedEntrySurvivesTheRealStepArcAndEndsOnlyWhenStandingOnTheRim() {
        var entry = new PortalRing.RimEntry<String>();
        PortalRing.Solid east = (x, z) -> x == 3 && z == 0;
        Vec3 rim = new Vec3(3, 21, 0);
        assertNull(entry.step(0, "order", true, false, PIT, 20, east), "airborne bodies cannot start an entry");
        assertEquals(rim, entry.step(1, "order", true, true, PIT, 20, east));
        assertEquals(rim, entry.step(2, "order", true, false, new Vec3(2.3, 20.8, 0), 20, east));
        assertEquals(rim, entry.step(3, "order", true, false, new Vec3(2.7, 21.2522, 0), 20, east), "a normal step apex is above the rim standing level");
        assertNull(entry.step(4, "order", true, true, rim, 20, east), "real grounded arrival hands back to the original job");
        assertNull(entry.step(5, "order", true, false, new Vec3(2.7, 21.2, 0), 20, east), "arrival consumed the previous entry");
    }

    @Test void anEntryCannotSurviveChangedIdentityInvalidSupportOrLeavingItsLocalAction() {
        PortalRing.Solid east = (x, z) -> x == 3 && z == 0;
        for (int failure = 0; failure < 7; failure++) {
            var entry = new PortalRing.RimEntry<String>();
            assertNotNull(entry.step(10, "world/site/order", true, true, PIT, 20, east));
            Vec3 self = switch (failure) {
                case 3 -> new Vec3(3.6, 20.8, 0);
                case 4 -> new Vec3(2, 21.7, 0);
                case 6 -> new Vec3(2, 19.8, 0);
                default -> new Vec3(2, 20.8, 0);
            };
            assertNull(entry.step(failure == 2 ? 12 : 11, failure == 0 ? "other world/site/order" : "world/site/order",
                    failure != 1, false, self, 20, failure == 5 ? (x, z) -> false : east), "failure=" + failure);
            assertNull(entry.step(13, "world/site/order", true, false, new Vec3(2, 20.8, 0), 20, east), "an invalid entry cannot resurrect in midair");
        }
    }
}
