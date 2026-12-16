package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlaceAtomTest {
    static final long CELL = 1234L;
    static final PlaceAtom.View EMPTY = new PlaceAtom.View(false, true, false), FILLED = new PlaceAtom.View(true, true, false),
            NO_BLOCK = new PlaceAtom.View(false, false, false), OCCUPIED = new PlaceAtom.View(false, true, true);

    private final AtomFailMemory mem = new AtomFailMemory();
    private final List<Integer> navFails = new ArrayList<>();
    private final List<AtomResult> results = new ArrayList<>();
    private int presses;

    private PlaceAtom atom(int patience) {
        return new PlaceAtom(CELL, patience, mem, 100, navFails::add, results::add);
    }

    private boolean click() {
        presses++;
        return true;
    }

    // ---------------- 前提 ----------------

    @Test
    void noBlockIsPremiseLostWithoutPressing() {
        PlaceAtom a = atom(10);
        assertFalse(a.tick(NO_BLOCK, 0, this::click));
        assertEquals(AtomResult.Kind.PREMISE_LOST, a.result().kind());
        assertEquals("noBlock", a.result().reason());
        assertEquals(0, presses);
    }

    @Test
    void recentFailureInMemoryIsPremiseLost() {
        mem.fail(AtomFailMemory.Kind.PLACE, CELL, 50);
        PlaceAtom a = atom(10);
        a.tick(EMPTY, 10, this::click);
        assertEquals("failedRecently", a.result().reason());
        assertEquals(0, presses);
        // 到期后同一格照常放
        PlaceAtom b = atom(10);
        assertTrue(b.tick(EMPTY, 50, this::click));
        assertNull(b.result());
    }

    @Test
    void cellFilledFromTheStartIsNotReplaceable() {
        PlaceAtom a = atom(10);
        a.tick(FILLED, 0, this::click);
        assertEquals(AtomResult.Kind.PREMISE_LOST, a.result().kind());
        assertEquals("notReplaceable", a.result().reason());
        assertEquals(0, presses);
    }

    // ---------------- 效果 ----------------

    @Test
    void blockAppearingAfterThePressIsDoneOnce() {
        PlaceAtom a = atom(10);
        assertTrue(a.tick(EMPTY, 0, this::click));
        assertNull(a.result());
        assertFalse(a.tick(FILLED, 1, this::click));
        assertTrue(a.result().done());
        a.tick(FILLED, 2, this::click);
        assertEquals(1, results.size());
        assertEquals(1, presses);
        assertTrue(navFails.isEmpty());
    }

    @Test
    void notAimedYetDoesNotUsePatience() {
        PlaceAtom a = atom(3);
        // 调用方还没对准（press 返回 false）：不算点过，等多久都不失败
        for (int t = 0; t < 20; t++) assertFalse(a.tick(EMPTY, t, () -> false));
        assertNull(a.result());
    }

    // ---------------- 节奏 / 失败 ----------------

    @Test
    void occupiedCellIsNotPressedAndFailsAtPatience() {
        PlaceAtom a = atom(3);
        assertFalse(a.tick(OCCUPIED, 0, this::click));
        assertFalse(a.tick(OCCUPIED, 1, this::click));
        assertNull(a.result());
        assertFalse(a.tick(OCCUPIED, 2, this::click));
        assertEquals(AtomResult.Kind.FAILED, a.result().kind());
        assertEquals("occupied", a.result().reason());
        assertEquals(0, presses);
        assertTrue(mem.failed(AtomFailMemory.Kind.PLACE, CELL, 101));
        assertFalse(mem.failed(AtomFailMemory.Kind.PLACE, CELL, 102));
        assertEquals(List.of(2), navFails);
    }

    @Test
    void occupantLeavingLetsThePressThrough() {
        PlaceAtom a = atom(5);
        assertFalse(a.tick(OCCUPIED, 0, this::click));
        assertTrue(a.tick(EMPTY, 1, this::click));
        assertEquals(1, presses);
        a.tick(FILLED, 2, this::click);
        assertTrue(a.result().done());
    }

    @Test
    void pressedWithoutEffectFailsAtPatience() {
        PlaceAtom a = atom(3);
        assertTrue(a.tick(EMPTY, 0, this::click));
        assertTrue(a.tick(EMPTY, 1, this::click));
        assertTrue(a.tick(EMPTY, 2, this::click));
        assertFalse(a.tick(EMPTY, 3, this::click));
        assertEquals("notPlaced", a.result().reason());
        assertEquals(3, presses);
        assertTrue(mem.failed(AtomFailMemory.Kind.PLACE, CELL, 3));
        assertEquals(List.of(3), navFails);
    }

    @Test
    void externalWatchdogFailureWritesBothSidesOnce() {
        PlaceAtom a = atom(60);
        a.tick(EMPTY, 0, this::click);
        assertEquals(AtomResult.Kind.FAILED, a.fail("stuck", 7).kind());
        a.fail("again", 9);
        assertEquals("stuck", a.result().reason());
        assertEquals(List.of(7), navFails);
        assertEquals(1, results.size());
        assertTrue(mem.failed(AtomFailMemory.Kind.PLACE, CELL, 106));
        assertFalse(mem.failed(AtomFailMemory.Kind.PLACE, CELL, 107));
    }

    @Test
    void nullMemoryAndHookAreAllowed() {
        PlaceAtom a = new PlaceAtom(CELL, 1, null, 100, null, null);
        a.tick(OCCUPIED, 0, this::click);
        assertEquals(AtomResult.Kind.FAILED, a.result().kind());
    }
}
