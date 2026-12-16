package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** hotbar_v2 §1：inv.where 查整个背包（36 格 + 副手），可行 = 身上任何地方，能出手 = 快捷栏 / 副手 */
class InventoryWhereTest {
    static final String PEARL = "minecraft:ender_pearl", TOTEM = "minecraft:totem_of_undying", SWORD = "#sword";

    @Test void hotbarWinsOverOffhandAndPack() {
        Snapshot.InventoryView inv = new Snapshot().inv;
        inv.slots.put(PEARL, 5);
        inv.packSlots.put(PEARL, 20);
        assertEquals(new Snapshot.Where(Snapshot.Where.Loc.HOTBAR, 5), inv.where(PEARL));
        assertTrue(inv.has(PEARL));
        assertTrue(inv.ready(PEARL));
    }

    @Test void offhandIsReadyAndComesBeforeThePack() {
        Snapshot.InventoryView inv = new Snapshot().inv;
        inv.offhand = TOTEM;
        inv.packSlots.put(TOTEM, 12);
        assertEquals(Snapshot.Where.OFFHAND, inv.where(TOTEM));
        assertTrue(inv.ready(TOTEM));
        inv.offhand = "minecraft:shield";
        inv.offhandSelectors.add(SWORD);
        assertEquals(Snapshot.Where.Loc.OFFHAND, inv.where(SWORD).loc(), "class selectors of the offhand item count too");
    }

    @Test void packOnlyIsFeasibleButNotReady() {
        Snapshot.InventoryView inv = new Snapshot().inv;
        inv.packSlots.put(SWORD, 17);
        Snapshot.Where w = inv.where(SWORD);
        assertEquals(Snapshot.Where.Loc.PACK, w.loc());
        assertEquals(17, w.slot());
        assertTrue(w.has() && w.pack() && !w.ready());
        assertTrue(inv.has(SWORD));
        assertFalse(inv.ready(SWORD));
        assertEquals(-1, inv.slotOf(SWORD), "slotOf stays the hotbar lookup");
    }

    @Test void missingEverywhereIsNone() {
        Snapshot.InventoryView inv = new Snapshot().inv;
        assertSame(Snapshot.Where.NONE, inv.where(PEARL));
        assertSame(Snapshot.Where.NONE, inv.where(null));
        assertFalse(inv.has(PEARL));
        assertFalse(inv.ready(PEARL));
    }
}
