package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.control.route.ItemCounts.Item;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemCountsTest {
    @Test
    void nIsTheWholeInventoryAndHotbarIsSeparate() {
        Snapshot s = new Snapshot();
        // 珍珠只在背包主区：n = 16，不在快捷栏
        s.inv.counts.put("minecraft:ender_pearl", 16);
        s.inv.packSlots.put("minecraft:ender_pearl", 12);
        // 风弹在快捷栏
        s.inv.counts.put("minecraft:wind_charge", 3);
        s.inv.slots.put("minecraft:wind_charge", 6);
        // 方块：快捷栏 4 号 32 块 + 背包 64 块 + 副手 10 块
        s.inv.mainKinds[4] = "BLOCKS"; s.inv.mainCounts[4] = 32;
        s.inv.mainKinds[20] = "BLOCKS"; s.inv.mainCounts[20] = 64;
        s.inv.offhandKind = "BLOCKS"; s.inv.offhandCount = 10;
        s.inv.slots.put("#block", 4);
        ItemCounts n = ItemCounts.of(s);
        assertEquals(16, n.n(Item.PEARL));
        assertFalse(n.inHotbar(Item.PEARL));
        assertEquals(3, n.n(Item.WIND));
        assertTrue(n.inHotbar(Item.WIND));
        assertEquals(106, n.n(Item.BLOCK));
        assertTrue(n.inHotbar(Item.BLOCK));
        assertEquals(0, n.n(Item.FIREWORK));
        assertFalse(n.inHotbar(Item.WATER_BUCKET));
    }

    @Test
    void coolingCountsAsNone() {
        Snapshot s = new Snapshot();
        s.inv.counts.put("minecraft:ender_pearl", 5);
        s.inv.slots.put("minecraft:ender_pearl", 5);
        s.self.itemCooldowns.put("minecraft:ender_pearl", 1);
        ItemCounts n = ItemCounts.of(s);
        assertTrue(n.cooling(Item.PEARL));
        assertEquals(0, n.n(Item.PEARL));
        assertTrue(n.inHotbar(Item.PEARL), "where it is does not change while cooling");
    }

    /** 改前各处的快捷栏门（s.inv.slotOf(id) >= 0）原样保留 */
    @Test
    void inHotbarIsTheOldSlotOfGate() {
        Snapshot s = new Snapshot();
        for (Item i : Item.values()) assertFalse(ItemCounts.of(s).inHotbar(i));
        s.inv.slots.put("minecraft:ender_pearl", 0);
        s.inv.slots.put("minecraft:water_bucket", 8);
        assertEquals(s.inv.slotOf("minecraft:ender_pearl") >= 0, ItemCounts.of(s).inHotbar(Item.PEARL));
        assertEquals(s.inv.slotOf("minecraft:water_bucket") >= 0, ItemCounts.of(s).inHotbar(Item.WATER_BUCKET));
    }
}
