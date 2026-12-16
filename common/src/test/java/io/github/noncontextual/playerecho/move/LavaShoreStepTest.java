package io.github.noncontextual.playerecho.move;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 泡岩浆脱困：岸太高、贴到岸边时垫一块（LavaShore.escape） */
class LavaShoreStepTest {
    @Test
    void stepsOnlyAtAHighBankWithinReach() {
        assertFalse(LavaShore.needsStep(65, 64, 1.0), "1 high: swim + jump climbs it");
        assertTrue(LavaShore.needsStep(66, 64, 1.0), "2 high at the bank: place a step");
        assertTrue(LavaShore.needsStep(64 + LavaShore.HIGH_DY, 64, 1.5), "3 high bank is recognised and stepped");
        assertFalse(LavaShore.needsStep(67, 64, 4.0), "not at the bank yet: keep swimming toward it");
    }
}
