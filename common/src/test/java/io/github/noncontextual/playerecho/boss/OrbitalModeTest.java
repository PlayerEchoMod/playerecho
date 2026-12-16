package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SOLOSTAB1213 / BLASTSAFE1213（design/orbital_wolf_cannon_1124.md §4） */
class OrbitalModeTest {
    @Test
    void aSingleEnemyGetsStabAGroupOrAGliderGetsNuke() {
        assertEquals(OrbitalCannon.STAB, AutoSkills.orbitalMode(true, true, 1, false));
        assertEquals(OrbitalCannon.STAB, AutoSkills.orbitalMode(true, true, 0, false));
        assertEquals(OrbitalCannon.NUKE, AutoSkills.orbitalMode(true, true, 2, false));
        assertEquals(OrbitalCannon.NUKE, AutoSkills.orbitalMode(true, true, 1, true));
        assertEquals(OrbitalCannon.STAB, AutoSkills.orbitalMode(true, false, 2, false));
        assertEquals(OrbitalCannon.NUKE, AutoSkills.orbitalMode(false, true, 1, false));
        assertNull(AutoSkills.orbitalMode(true, false, 1, true));
        assertNull(AutoSkills.orbitalMode(false, false, 2, false));
    }

    @Test
    void blastZonesFollowTheStrikeShape() {
        double reach = OrbitalCannon.nukeReach();
        assertTrue(reach > 66 && reach < 67, "reach " + reach);
        assertFalse(OrbitalCannon.clearOf(OrbitalCannon.STAB, 0, 12, 0, 12));
        assertTrue(OrbitalCannon.clearOf(OrbitalCannon.STAB, 0, 19, 0, 19));
        assertTrue(OrbitalCannon.clearOf(OrbitalCannon.STAB, 9, 0, 0, 0));
        assertFalse(OrbitalCannon.clearOf(OrbitalCannon.NUKE, 50, 0, 0, 0));
        assertTrue(OrbitalCannon.clearOf(OrbitalCannon.NUKE, 80, 0, 0, 0));
        assertTrue(OrbitalCannon.clearOf(OrbitalCannon.NUKE, 10, 30, 0, 30));
        assertFalse(OrbitalCannon.clearOf(OrbitalCannon.NUKE, 10, 5, 0, 5));
    }

    @Test
    void selfPredictionFallsGlidesAndWalks() {
        java.util.function.DoubleBinaryOperator flat = (x, z) -> 0;
        int nuke = OrbitalCannon.detonationTick(OrbitalCannon.NUKE), stab = OrbitalCannon.detonationTick(OrbitalCannon.STAB);
        assertEquals(0, AutoSkills.predictSelf(0, 0, 0, 0.2, 0, 0, true, false, 0, 0, nuke, flat)[3]);
        assertEquals(0.2 * nuke, AutoSkills.predictSelf(0, 0, 0, 0.2, 0, 0, true, false, 0, 0, nuke, flat)[0], 1e-9);
        assertEquals(0, AutoSkills.predictSelf(0, 30, 0, 0, 0, 0, false, false, 0, 0, nuke, flat)[3]);
        assertTrue(AutoSkills.predictSelf(0, 10, 0, 0, 0, 0, false, false, 0, 0, stab, flat)[3] > 9);
        assertTrue(AutoSkills.predictSelf(0, 200, 0, 1.2, 0, 0, false, true, -90, 0, nuke, flat)[3] > OrbitalCannon.TNT_BLAST);
        assertEquals(0, AutoSkills.predictSelf(0, 60, 0, 1.2, 0, 0, false, true, -90, 60, nuke, flat)[3]);
    }
}
