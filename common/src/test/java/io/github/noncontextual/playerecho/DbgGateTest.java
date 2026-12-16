package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Dbg;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** tick_profile.md §15 A：调试行限频门——第一行、签名变了、隔满 N tick 打；其余压掉并在下一行行尾报压掉几行；各键互不影响 */
class DbgGateTest {
    @Test
    void printsOnChangeAndEveryN() {
        assertFalse(Dbg.FULL, "unit tests run without full debug");
        Dbg.Gate g = new Dbg.Gate(5);
        Object a = new Object(), b = new Object();
        assertTrue(g.pass(a, 1, 100));
        assertEquals("", g.suffix());
        assertFalse(g.pass(a, 1, 101));
        assertFalse(g.pass(a, 1, 104));
        assertTrue(g.pass(b, 1, 104), "another unit has its own record");
        assertTrue(g.pass(a, 1, 105), "N ticks after the last printed line");
        assertEquals(" (+2 quiet)", g.suffix());
        assertTrue(g.pass(a, 2, 106), "signature changed");
        assertEquals("", g.suffix());
        assertFalse(g.pass(a, 2, 107));
        assertTrue(g.pass(a, 3, 108));
        assertEquals(" (+1 quiet)", g.suffix());
    }

    /** AC-LOG-DEDUP-1（TODO 4zal，原 LogLimitTest，AG1128 R8.7 并进 Dbg.Gate）：同键同内容每 every tick 至多一行，再打出时附压掉的次数；内容变了、换了键当场打 */
    @Test
    void sameLineIsPrintedOncePerWindowWithTheSuppressedCount() {
        Dbg.Gate g = Dbg.Gate.strict(100);
        assertEquals("", g.line("Reinhold32", "____F____", 0));
        for (int t = 1; t < 100; t++) assertNull(g.line("Reinhold32", "____F____", t), "tick " + t);
        assertEquals(" (+99 quiet)", g.line("Reinhold32", "____F____", 100));
    }

    @Test
    void aChangedLineOrAnotherKeyPrintsAtOnce() {
        Dbg.Gate g = Dbg.Gate.strict(100);
        assertEquals("", g.line("a", "x", 0));
        assertNull(g.line("a", "x", 1));
        assertNotNull(g.line("a", "y", 2), "new target");
        assertEquals("", g.line("b", "y", 2), "another attacker");
        assertNull(g.line("a", "y", 3));
    }

    @Test
    void anEarlierTickStartsANewWindow() {
        Dbg.Gate g = Dbg.Gate.strict(100);
        assertEquals("", g.line("a", "line", 500));
        assertNull(g.line("a", "line", 501));
        assertEquals(" (+1 quiet)", g.line("a", "line", 10));
        assertNull(g.line("a", "line", 11));
    }

    @Test
    void signatureMixesInOrder() {
        long ab = Dbg.sig(Dbg.sig(0, true), false), ba = Dbg.sig(Dbg.sig(0, false), true);
        assertTrue(ab != ba);
        assertTrue(Dbg.sig(Dbg.sig(0, 1), 2) != Dbg.sig(Dbg.sig(0, 2), 1));
    }
}
