package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AbSideTest {
    @AfterEach
    void off() { AbSide.set(null, null); }

    @Test
    void offByDefaultNothingMatches() {
        assertFalse(AbSide.active());
        assertFalse(AbSide.matches("ab_a", "Lead"));
        Snapshot.SelfView self = new Snapshot.SelfView();
        assertFalse(self.abSide);
        assertFalse(AbSide.on(self, "iframeWait"));
    }

    @Test
    void oneSideOneFlag() {
        AbSide.set("AB_A", "iframeWait");
        assertTrue(AbSide.matches("ab_a", null));
        assertTrue(AbSide.matches(null, "Ab_A"));
        assertFalse(AbSide.matches("ab_b", "other"));
        Snapshot.SelfView self = new Snapshot.SelfView();
        assertFalse(AbSide.on(self, "iframeWait"));
        self.abSide = true;
        assertTrue(AbSide.on(self, "iframeWait"));
        assertFalse(AbSide.on(self, "other"));
        AbSide.set(null, null);
        assertFalse(AbSide.active());
    }
}
