package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DigAtomTest {
    static final long CELL = 99L;
    static final DigAtom.View AIMED = new DigAtom.View(false, true, true, false), OFF = new DigAtom.View(false, true, false, false),
            LOCKED = new DigAtom.View(false, true, true, true), GONE = new DigAtom.View(true, true, false, false), FAR = new DigAtom.View(false, false, true, false);

    private final AtomFailMemory mem = new AtomFailMemory();
    private final List<Integer> navFails = new ArrayList<>();
    private final List<AtomResult> results = new ArrayList<>();

    private DigAtom atom(int patience, int aimPatience, boolean resets) {
        return new DigAtom(CELL, patience, aimPatience, resets, mem, 100, navFails::add, results::add);
    }

    @Test
    void patienceIsExpectedTimesOneAndAHalfPlusTen() {
        assertEquals(10, DigAtom.patience(0));
        assertEquals(32, DigAtom.patience(15));
        assertEquals(160, DigAtom.patience(100));
    }

    // ---------------- 前提 ----------------

    @Test
    void recentFailureAndReachArePremises() {
        mem.fail(AtomFailMemory.Kind.DIG, CELL, 20);
        DigAtom a = atom(30, 10, true);
        assertFalse(a.tick(AIMED, 5));
        assertEquals("failedRecently", a.result().reason());
        DigAtom b = atom(30, 10, true);
        assertFalse(b.tick(FAR, 20));
        assertEquals(AtomResult.Kind.PREMISE_LOST, b.result().kind());
        assertEquals("outOfReach", b.result().reason());
        assertTrue(navFails.isEmpty());
    }

    // ---------------- 执行 / 效果 ----------------

    @Test
    void holdsWhileAimedAndDoneWhenTheBlockIsGone() {
        DigAtom a = atom(30, 10, true);
        assertTrue(a.tick(AIMED, 0));
        assertTrue(a.tick(AIMED, 1));
        assertFalse(a.tick(GONE, 2));
        assertTrue(a.result().done());
        assertEquals(1, results.size());
        assertTrue(navFails.isEmpty());
        assertFalse(mem.failed(AtomFailMemory.Kind.DIG, CELL, 2));
    }

    @Test
    void lockedAttackIsNotHeld() {
        DigAtom a = atom(30, 2, true);
        // 连续计数时左键被锁不算对不上
        for (int t = 0; t < 10; t++) assertFalse(a.tick(LOCKED, t));
        assertNull(a.result());
    }

    // ---------------- 节奏 / 失败 ----------------

    @Test
    void patienceCountsFromTheFirstHold() {
        DigAtom a = atom(4, 10, true);
        // 转头 5 tick：不算进破坏耐心
        for (int t = 0; t < 5; t++) assertFalse(a.tick(OFF, t));
        for (int t = 5; t <= 9; t++) assertTrue(a.tick(AIMED, t), "tick " + t);
        assertNull(a.result());
        assertFalse(a.tick(AIMED, 10));
        assertEquals(AtomResult.Kind.FAILED, a.result().kind());
        assertEquals("notBroken", a.result().reason());
        assertTrue(mem.failed(AtomFailMemory.Kind.DIG, CELL, 109));
        assertFalse(mem.failed(AtomFailMemory.Kind.DIG, CELL, 110));
        assertEquals(List.of(10), navFails);
    }

    @Test
    void consecutiveAimMissesFailWhenResetting() {
        DigAtom a = atom(100, 3, true);
        // 对上一次就清零：交替对不上不因 notAimed 失败
        for (int t = 0; t < 20; t++) a.tick(t % 2 == 0 ? OFF : AIMED, t);
        assertNull(a.result());
        DigAtom b = atom(100, 3, true);
        for (int t = 0; t < 3; t++) b.tick(OFF, t);
        assertNull(b.result());
        b.tick(OFF, 3);
        assertEquals("notAimed", b.result().reason());
        assertEquals(List.of(3), navFails);
    }

    @Test
    void cumulativeAimMissesAndLockedTicksFailWhenNotResetting() {
        DigAtom a = atom(100, 3, false);
        a.tick(OFF, 0);
        a.tick(AIMED, 1);
        a.tick(LOCKED, 2);
        a.tick(AIMED, 3);
        a.tick(OFF, 4);
        assertNull(a.result());
        a.tick(OFF, 5);
        assertEquals(AtomResult.Kind.FAILED, a.result().kind());
        assertEquals("notAimed", a.result().reason());
    }

    @Test
    void externalFailureWritesOnce() {
        DigAtom a = atom(30, 10, true);
        a.tick(AIMED, 0);
        a.fail("x", 4);
        a.fail("y", 8);
        assertEquals("x", a.result().reason());
        assertEquals(List.of(4), navFails);
        assertEquals(1, results.size());
        assertFalse(a.tick(AIMED, 9));
    }
}
