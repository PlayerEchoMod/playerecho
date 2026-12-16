package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.CountKeys;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-SCALE-COUNT-KEYS-1 ①：数字键 1–7 → 100–700，按 NULL 上限与指挥官字母收紧（ui_text_pass §30） */
class CountKeysTest {
    @Test
    void keysOneToSevenMapToHundreds() {
        for (int b = 0; b < 7; b++) {
            assertTrue(CountKeys.key(b));
            assertEquals((b + 1) * 100, CountKeys.wanted(b));
        }
        assertFalse(CountKeys.key(7), "key 8");
        assertFalse(CountKeys.key(8), "key 9");
        assertFalse(CountKeys.key(40), "F (offhand swap)");
        assertFalse(CountKeys.key(-1));
    }

    @Test
    void unclampedHasNoNote() {
        var v = CountKeys.clamp(300, 700, -1, "x");
        assertEquals(300, v.value());
        assertTrue(v.note().isEmpty());
    }

    @Test
    void unitCapClampsAndSaysSo() {
        var v = CountKeys.clamp(700, 450, -1, "x");
        assertEquals(450, v.value());
        assertTrue(v.note().contains("NULL 上限 450") && v.note().contains("700"), v.note());
    }

    @Test
    void commanderLettersClampBelowTheUnitCap() {
        var v = CountKeys.clamp(100, 700, 26, "指挥官上限（A–Z）");
        assertEquals(26, v.value());
        assertTrue(v.note().contains("指挥官上限（A–Z） 26"), v.note());
        var none = CountKeys.clamp(100, 50, 0, "指挥官空字母");
        assertEquals(0, none.value());
        assertTrue(none.note().contains("指挥官空字母 0"), none.note());
    }
}
