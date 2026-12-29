package io.github.noncontextual.playerecho.unit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildSitesTest {
    @Test
    void aSoldierWhoNeverBuiltHasFreeHands() {
        BuildSites sites = new BuildSites(null);
        assertFalse(sites.building(700, Long.MIN_VALUE / 2));
        sites.deckActiveAt = 700;
        assertTrue(sites.building(702, Long.MIN_VALUE / 2));
        assertFalse(sites.building(703, Long.MIN_VALUE / 2));
    }
}
