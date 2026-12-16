package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.Stance;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-HORN-RECALL-1（群 N20）：号角召来途中只还手贴身打我的；怪不在反击记录里、或在 BUSY_WITHIN 外都不接 */
class StanceRecallTest {
    @Test void aRecalledUnitOnlyHitsBackAtCloseAttackers() {
        assertTrue(Stance.recall(true, 2));
        assertTrue(Stance.recall(true, BotUnit.BUSY_WITHIN));
        assertFalse(Stance.recall(true, BotUnit.BUSY_WITHIN + 0.1), "an attacker that backed off: let it go, keep flying");
        assertFalse(Stance.recall(false, 1), "a mob next to the path that never hit me: not taken");
    }
}
