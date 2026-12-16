package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** hotbar_v2 §2 取物原子：开 → 换到目标格（快捷栏 / 副手 / 胸甲槽）→ 关，整套 inv.fetchTicks tick；目标格只问 LoadoutPlan.target */
class FetchTest {
    static final String PEARL = "minecraft:ender_pearl", TOTEM = "minecraft:totem_of_undying";

    /** 士兵 kit 的快捷栏（剑 0、斧 1、金苹果 2、图腾 3、方块 4、珍珠 5、工具 6、空 7、食物 8），背包 20 有一组珍珠 */
    static Snapshot soldier() {
        Snapshot s = new Snapshot();
        String[] hot = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "TOOL", null, "FOOD"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.mace.emptySlot = 7;
        s.inv.mainKinds[20] = "PEARL";
        s.inv.packSlots.put(PEARL, 20);
        s.inv.mainKinds[21] = "TOTEM";
        s.inv.packSlots.put(TOTEM, 21);
        return s;
    }

    static HabitView habit(double fetchTicks) {
        return new HabitView() {
            public double num(String path, double fallback) { return "inv.fetchTicks".equals(path) ? fetchTicks : fallback; }
            public String str(String path, String fallback) { return fallback; }
        };
    }

    @Test void aPackItemGoesToTheEmptySlotWithOneSwap() {
        Snapshot s = soldier();
        Fetch f = Fetch.toHotbar(s, PEARL, null, null);
        assertNotNull(f);
        assertEquals(20, f.from());
        assertEquals(7, f.to(), "the empty slot first");
        assertEquals(List.of(InvOp.swapPlayer(20, 7)), f.txn().clicks());
        assertEquals(InvTxn.Menu.PLAYER, f.txn().menu());
        assertEquals(1, f.txn().ticks(), "inv.fetchTicks defaults to 1");
    }

    @Test void withoutAnEmptySlotTheRightmostNonLifesaverThatIsNotInUseIsReplaced() {
        Snapshot s = soldier();
        s.inv.mainKinds[7] = "WIND";
        s.mace.emptySlot = -1;
        s.inv.selected = 8;
        assertEquals(6, Fetch.toHotbar(s, PEARL, null, null).to(), "8 is in hand this tick; 7 holds wind charges, swapped out last (P-112)");
        s.inv.selected = 0;
        assertEquals(8, Fetch.toHotbar(s, PEARL, null, null).to());
    }

    @Test void alreadyInHandOrMissingIsNotFetched() {
        Snapshot s = soldier();
        s.inv.slots.put(PEARL, 5);
        assertNull(Fetch.toHotbar(s, PEARL, null, null), "on the hotbar: nothing to fetch");
        assertNull(Fetch.toHotbar(s, "minecraft:bow", null, null), "not carried");
    }

    @Test void totemGoesStraightIntoTheOffhand() {
        Fetch f = Fetch.toOffhand(soldier(), TOTEM, null, null);
        assertEquals(Fetch.OFFHAND, f.to());
        assertEquals(List.of(InvOp.swapPlayer(21, Fetch.OFFHAND)), f.txn().clicks());
    }

    @Test void chestSlotIsPickedUpClickedAndPutBack() {
        Fetch f = Fetch.of(14, Fetch.CHEST, 1, "elytra", null);
        assertEquals(List.of(InvOp.pickup(14), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(14)), f.txn().clicks());
        assertThrows(IllegalArgumentException.class, () -> Fetch.of(3, 0, 1, "x", null), "sources are screen slots 9-44");
        assertThrows(IllegalArgumentException.class, () -> Fetch.of(20, 9, 1, "x", null));
    }

    /** TODO 4zal 根因：换到快捷栏 6 是一笔 SWAP（改前 Fetch.CHEST == 6，换到 6 被当成穿胸甲：拿起 → 点胸甲槽 → 放回，noEffect 6） */
    @Test void hotbarSixIsASwapNotTheChestSlot() {
        assertEquals(List.of(InvOp.swapPlayer(17, 6)), Fetch.of(17, 6, 1, "#food", null).txn().clicks());
        assertNotEquals(6, Fetch.CHEST);
        assertEquals(List.of(InvOp.pickup(17), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(17)), Fetch.of(17, Fetch.CHEST, 1, "elytra", null).txn().clicks());
    }

    @Test void chestSwapCanPutTheOldChestplateIntoAHotbarSlot() {
        Fetch f = Fetch.toChest(14, 36 + 6, 1, "elytra", null);
        assertEquals(Fetch.CHEST, f.to());
        assertEquals(List.of(InvOp.pickup(14), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(42)), f.txn().clicks());
        assertThrows(IllegalArgumentException.class, () -> Fetch.toChest(14, -1, 1, "x", null));
    }

    /**
     * TODO 4zal：11-07 实机 Wraith 的背包转储（快捷栏 锤 剑 斧 鞘翅 矛 风弹 三叉戟 烟花 附魔金苹果、盾在背包 17）。不避时换向 6（三叉戟格）；
     * 避开 6（上一笔没换成）换向 5；只剩被避的那一格能放时还用它。食物换进吃的那一格（金苹果 8），那一格被避时照上面挑
     */
    @Test void aRetryAvoidsTheSlotTheFailedFetchUsed() {
        Snapshot s = new Snapshot();
        String[] hot = {"MACE", "SWORD", "AXE", "GLIDER", "SPEAR", "WIND", "SPEAR", "FLIGHT_FIREWORK", "APPLE"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.mace.emptySlot = -1;
        s.inv.selected = 1;
        s.inv.mainKinds[17] = "SHIELD";
        s.inv.packSlots.put("#shield", 17);
        assertEquals(6, Fetch.toHotbar(s, "#shield", null, null).to());
        assertEquals(6, Fetch.toHotbar(s, "#shield", null, null, -1).to());
        assertEquals(4, Fetch.toHotbar(s, "#shield", null, null, 6).to(), "slot 6 failed last time; 5 holds wind charges (P-112)");
        s.inv.mainKinds[18] = "FOOD";
        s.inv.packSlots.put("#food", 18);
        assertEquals(8, Fetch.toHotbar(s, "#food", null, null).to(), "food goes into the eat slot");
        assertEquals(6, Fetch.toHotbar(s, "#food", null, null, 8).to(), "the eat slot failed last time: ordinary target");
        String[] only = {"APPLE", "SWORD", "APPLE", "APPLE", "PEARL", "PEARL", "SPEAR", "APPLE", "APPLE"};
        System.arraycopy(only, 0, s.inv.mainKinds, 0, 9);
        assertEquals(6, Fetch.toHotbar(s, "#shield", null, null, 6).to(), "no other slot: the avoided one is still used");
    }

    @Test void aKnownPackSlotUsesTheSameTarget() {
        Snapshot s = soldier();
        Fetch f = Fetch.toHotbar(s, 20, "bow", null, null);
        assertEquals(7, f.to(), "same LoadoutPlan.target as the selector form");
        assertNull(Fetch.toHotbar(s, 5, "bow", null, null), "a hotbar slot is not fetched");
    }

    @Test void theIntentHoldsTheSameTransactionAndReleasesBothButtons() {
        Fetch f = Fetch.toHotbar(soldier(), PEARL, null, null);
        var owner = new io.github.noncontextual.playerecho.brain.core.IntentOwner() {
            public io.github.noncontextual.playerecho.brain.core.Band band() { return io.github.noncontextual.playerecho.brain.core.Band.MAIN; }
            public int regOrder() { return 0; }
            public void denied(io.github.noncontextual.playerecho.brain.core.Intent i) {}
        };
        var it = f.intent(owner);
        assertSame(f.txn(), it.get(Channel.HOTBAR));
        assertSame(f.txn(), f.intent(owner).get(Channel.HOTBAR), "resubmitted every tick as the same object");
        assertEquals(Button.RELEASE, it.get(Channel.MOUSE_L));
        assertEquals(Button.RELEASE, it.get(Channel.MOUSE_R));
    }

    @Test void needPicksTheFirstPackItemUnlessOneIsAlreadyInHand() {
        Snapshot s = soldier();
        assertEquals(PEARL, Fetch.need(s, "minecraft:bow", PEARL, TOTEM));
        s.inv.offhand = TOTEM;
        assertNull(Fetch.need(s, PEARL, TOTEM), "one of them is already in hand");
        assertNull(Fetch.need(s, "minecraft:bow"));
    }

    @Test void oneTickFetchOpensSwapsAndClosesInTheSameTick() {
        var m = new InvTxnRunnerTest.Menu();
        m.slots[20] = "pearl"; m.slots[36 + 7] = null;
        var runner = new InvTxnRunner();
        Fetch f = Fetch.of(20, 7, Fetch.ticks(habit(1)), "pearl", null);
        runner.grant(f.txn(), 10);
        var tick = runner.step(m, 11, 5);
        assertTrue(tick.opened() && tick.closed(), "fetchTicks 1 ignores stepGap: FLASH");
        assertEquals(AtomResult.DONE, f.result());
        assertTrue(f.done());
        assertEquals("pearl", m.slots[43]);
        assertEquals(List.of("open", "PLAYER_SWAP:20", "close"), m.log);
    }

    @Test void longerFetchSpreadsOpenSwapCloseOverFetchTicks() {
        var m = new InvTxnRunnerTest.Menu();
        m.slots[20] = "pearl";
        var runner = new InvTxnRunner();
        Fetch f = Fetch.of(20, 7, Fetch.ticks(habit(3)), "pearl", null);
        assertEquals(3, f.txn().ticks());
        runner.grant(f.txn(), 10);
        assertTrue(runner.step(m, 11, 0).opened());
        assertEquals(List.of("open"), m.log, "stepGap 0 does not shorten a timed fetch");
        runner.grant(f.txn(), 11);
        runner.step(m, 12, 0);
        assertEquals(List.of("open", "PLAYER_SWAP:20"), m.log);
        runner.grant(f.txn(), 12);
        assertTrue(runner.step(m, 13, 0).closed());
        assertEquals(List.of("open", "PLAYER_SWAP:20", "close"), m.log);
        assertTrue(f.done());
    }

    @Test void aSecondFetchWhileOneIsRunningIsTurnedAway() {
        var runner = new InvTxnRunner();
        Fetch a = Fetch.of(20, 7, 3, "a", null), b = Fetch.of(21, 6, 1, "b", null);
        runner.grant(a.txn(), 10);
        runner.grant(b.txn(), 10);
        assertEquals(AtomResult.premiseLost("busy"), b.result(), "one inventory transaction at a time (InvTxnRunner)");
        assertFalse(a.finished());
    }

    @Test void fetchTicksComesFromTheHabitAndIsAtLeastOne() {
        assertEquals(1, Fetch.ticks(null));
        assertEquals(2, Fetch.ticks(habit(2)));
        assertEquals(1, Fetch.ticks(habit(0)));
    }
}
