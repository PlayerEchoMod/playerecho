package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W4-B */
class SwitchCostTest {
    private static Snapshot snap(double hd, double up, int shooterTicks) {
        Snapshot s = new Snapshot();
        var t = new Snapshot.EnemyView();
        t.pos = new Vec3(hd, up, 0);
        t.inReach = hd <= SwitchCost.REACH && up <= SwitchCost.REACH_UP;
        s.targets.add(t);
        s.host.shooterTicks = shooterTicks;
        s.host.closeEnter = 5;
        s.self.attackProgress = 1;
        return s;
    }

    @Test
    void anEnemyHoppingAboveKeepsTheSwordWhenTheCrossbowNeedsLoading() {
        Snapshot s = snap(3.5, 8, 25);
        assertNotNull(s.target());
        assertTrue(SwitchCost.keepMelee(s), SwitchCost.meleeEta(s) + " vs " + SwitchCost.shootEta(s));
    }

    @Test
    void aFarEnemyOrALoadedCrossbowSwitches() {
        assertFalse(SwitchCost.keepMelee(snap(30, 0, 25)), "30 blocks away: shoot");
        assertFalse(SwitchCost.keepMelee(snap(3.5, 20, 0)), "loaded crossbow, enemy 20 up");
    }

    @Test
    void pulledApartOnTheGroundTheCrossbowTakesOverAsTheOwnerRuled() {
        assertFalse(SwitchCost.keepMelee(snap(8, 0, 25)), "Q5: pulled apart past closeEnter, switch back to the crossbow even if it needs loading");
    }

    @Test
    void noCrossbowNoCommitment() {
        Snapshot s = snap(3.5, 8, 25);
        s.host.shooterTicks = Integer.MAX_VALUE;
        assertFalse(SwitchCost.keepMelee(s));
    }
}
