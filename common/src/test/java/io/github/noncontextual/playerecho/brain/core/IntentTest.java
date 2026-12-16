package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

class IntentTest {
    @Test
    void channelsAreTheEightInputs() {
        assertEquals(EnumSet.of(Channel.MOVE_PLANAR, Channel.JUMP, Channel.SPRINT, Channel.SNEAK,
                Channel.LOOK, Channel.HOTBAR, Channel.MOUSE_L, Channel.MOUSE_R), EnumSet.allOf(Channel.class));
    }

    @Test
    void bandValuesDescend() {
        Band[] b = Band.values();
        for (int i = 1; i < b.length; i++) assertTrue(b[i - 1].value > b[i].value);
        assertEquals(100, Band.REFLEX.value);
        assertEquals(10, Band.BASELINE.value);
    }

    @Test
    void bundleCarriesChannelsAndOwnerPriority() {
        TestOwner o = new TestOwner(Band.MAIN, 3, 7);
        Intent it = Intent.of(o).put(Channel.HOTBAR, "#axe").put(Channel.MOUSE_L, Button.CLICK);
        assertEquals(EnumSet.of(Channel.HOTBAR, Channel.MOUSE_L), it.channels());
        assertEquals("#axe", it.get(Channel.HOTBAR));
        assertFalse(it.has(Channel.MOUSE_R));
        assertNull(it.get(Channel.MOUSE_R));
        assertEquals(Band.MAIN, it.band());
        assertEquals(3, it.subPriority());
        assertSame(o, it.owner());
    }

    @Test
    void bandCanBeOverriddenForCleanup() {
        Intent it = Intent.of(new TestOwner(Band.MAIN, 0)).band(Band.ESCAPE).subPriority(2);
        assertEquals(Band.ESCAPE, it.band());
        assertEquals(2, it.subPriority());
    }

    @Test
    void nullValueRejected() {
        Intent it = Intent.of(new TestOwner(Band.MAIN, 0));
        assertThrows(NullPointerException.class, () -> it.put(Channel.JUMP, null));
    }

    @Test
    void moveRejectsOutOfRangeKeys() {
        assertThrows(IllegalArgumentException.class, () -> new Move(2, 0));
        assertEquals(new Move(0, 0), Move.NONE);
    }
}
