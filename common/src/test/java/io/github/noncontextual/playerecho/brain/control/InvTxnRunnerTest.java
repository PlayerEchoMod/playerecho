package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/** invTxn 执行器（first_principles_1104 S2-6，atoms_framework §2）：前提 / 节奏 / 效果 / 失败四项 */
class InvTxnRunnerTest {
    /** 玩家背包的最小模型：PICKUP 交换光标与格，SWAP 交换格与快捷栏格，QUICK_MOVE 把格挪到第一个空的背包格 */
    static final class Menu implements InvTxnRunner.Hands {
        final String[] slots = new String[InvOp.OFFHAND_SLOT + 1];
        String cursor;
        int id = 0;
        boolean player = true, fresh, open;
        final List<String> log = new ArrayList<>();

        public boolean playerMenu() { return player; }
        public int menuId() { return id; }
        public boolean freshOwnedContainer() { return fresh; }
        public boolean cursorEmpty() { return cursor == null; }
        public boolean validSlot(int slot) { return slot >= 0 && slot < slots.length; }
        public boolean slotEmpty(int slot) { return slots[slot] == null; }
        public Object slot(int slot) { return Objects.toString(slots[slot]); }
        /** 这个模型里格里的字符串就是种类 */
        public boolean holds(int slot, String kind) { return Objects.equals(slots[slot], kind); }
        public int resolve(InvOp op) {
            for (int i = 0; i < 27; i++) if (("res" + op.argument()).equals(slots[i])) return i;
            return -1;
        }
        public void openPlayer() { open = true; log.add("open"); }
        public void click(InvOp op, int slot) {
            log.add(op.kind() + ":" + slot);
            switch (op.kind()) {
                case PICKUP -> { String c = cursor; cursor = slots[slot]; slots[slot] = c; }
                case PLAYER_SWAP -> { int h = op.argument() == Fetch.OFFHAND ? InvOp.OFFHAND_SLOT : 36 + op.argument(); String c = slots[h]; slots[h] = slots[slot]; slots[slot] = c; }
                default -> { for (int i = 27; i < 45; i++) if (slots[i] == null) { slots[i] = slots[slot]; slots[slot] = null; return; } }
            }
        }
        public void close() { open = false; log.add("close"); }
    }

    final Menu m = new Menu();
    final InvTxnRunner r = new InvTxnRunner();


    @Test void singleSwapProtectsTheHandBeforeTheMenuCloses() {
        for (int ticks = 1; ticks <= 8; ticks++) {
            var hands = new Menu();
            var runner = new InvTxnRunner();
            hands.slots[17] = "totem";
            var txn = Fetch.of(17, Fetch.OFFHAND, ticks, "totem", null).txn();
            for (int t = 1; t <= ticks; t++) {
                runner.grant(txn, t - 1);
                var step = runner.step(hands, t, 0);
                assertEquals(t == ticks, step.closed());
                assertEquals(t > InvTxn.offset(ticks, 1, 1), "totem".equals(hands.slots[InvOp.OFFHAND_SLOT]));
            }
            assertTrue(txn.result().done());
        }
    }

    @Test void stepGapZeroDoesTheWholeTransactionInOneTick() {
        m.slots[16] = "potion"; m.slots[44] = "sword";
        var t = InvTxn.player(InvOp.pickup(16), InvOp.pickup(44), InvOp.pickup(16));
        r.grant(t, 10);
        var tick = r.step(m, 11, 0);
        assertTrue(tick.opened() && tick.closed() && !tick.openAtEnd(), "open and close in the same tick");
        assertEquals(AtomResult.DONE, t.result());
        assertEquals(List.of("open", "PICKUP:16", "PICKUP:44", "PICKUP:16", "close"), m.log);
        assertEquals("potion", m.slots[44]); assertEquals("sword", m.slots[16]); assertNull(m.cursor);
        assertFalse(r.busy());
    }

    @Test void stepGapSpacesEveryStep() {
        m.slots[9] = "carrot";
        var t = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        r.grant(t, 0);
        assertTrue(r.step(m, 1, 2).opened());
        assertEquals(List.of("open"), m.log);
        int[] clickedAt = new int[2];
        for (long now = 2; now <= 6; now++) {
            r.grant(t, now - 1);
            int before = m.log.size();
            assertTrue(r.step(m, now, 2).openAtEnd(), "still open between steps at " + now);
            if (m.log.size() > before) clickedAt[m.log.size() - 2] = (int) now;
        }
        assertArrayEquals(new int[]{3, 5}, clickedAt, "opened at 1, clicks at 1 + 2 and 1 + 4");
        r.grant(t, 6);
        assertTrue(r.step(m, 7, 2).closed());
        assertEquals(List.of("open", "PICKUP:9", "PICKUP:39", "close"), m.log);
        assertTrue(t.result().done());
    }

    @Test void containerPaceLooksFirstThenClicksThenLeaves() {
        m.slots[9] = "carrot"; m.slots[10] = "apple";
        var t = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        var pace = new InvTxnRunner.Pace(5, 2, 3);
        long[] at = new long[3];
        r.grant(t, 0);
        for (long now = 1; now <= 20 && !t.finished(); now++) {
            int before = m.log.size();
            r.step(m, now, pace);
            if (m.log.size() > before && before > 0) at[before - 1] = now;
            r.grant(t, now);
        }
        assertEquals(List.of("open", "PICKUP:9", "PICKUP:39", "close"), m.log);
        assertArrayEquals(new long[]{6, 8, 11}, at, "opened at 1: look 5, click 2, leave 3");
        assertTrue(t.result().done());
    }

    @Test void menuReplacedMidTransactionLosesThePremiseAndCloses() {
        m.slots[9] = "carrot";
        var t = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        r.grant(t, 0);
        r.step(m, 1, 1);
        m.id = 7; m.player = false;
        r.grant(t, 1);
        var tick = r.step(m, 2, 1);
        assertTrue(tick.closed());
        assertEquals(AtomResult.Kind.PREMISE_LOST, t.result().kind());
        assertEquals("menuChanged", t.result().reason());
        assertEquals(List.of("open", "close"), m.log, "no click lands in the replacing menu");
    }

    @Test void cursorLeftOccupiedFailsAndStillCloses() {
        m.slots[9] = "carrot";
        var t = InvTxn.player(InvOp.pickup(9));
        r.grant(t, 0);
        assertTrue(r.step(m, 1, 0).closed());
        assertEquals(AtomResult.failed("cursorNotEmpty"), t.result());
        assertEquals("close", m.log.getLast(), "vanilla close returns or drops the cursor stack");
    }

    @Test void clickWithoutEffectFailsMidwayAndSkipsTheRest() {
        m.slots[44] = "sword";
        var t = InvTxn.player(InvOp.pickup(16), InvOp.pickup(44), InvOp.pickup(16));
        r.grant(t, 0);
        assertTrue(r.step(m, 1, 0).closed());
        assertEquals(AtomResult.Kind.FAILED, t.result().kind());
        assertEquals(List.of("open", "PICKUP:16", "close"), m.log);
        assertEquals("sword", m.slots[44]);
    }

    @Test void swapWithOccupiedCursorLosesThePremise() {
        m.slots[20] = "pearl"; m.cursor = "stick";
        var t = InvTxn.player(InvOp.swapPlayer(20, 3));
        r.grant(t, 0);
        assertFalse(r.step(m, 1, 0).ran(), "the menu is not even opened");
        assertEquals(AtomResult.premiseLost("cursor"), t.result());
        assertTrue(m.log.isEmpty());
    }

    @Test void putBackWithNothingDisplacedIsNotClicked() {
        m.slots[9] = "carrot";
        var t = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39), InvOp.pickup(9));
        r.grant(t, 0);
        r.step(m, 1, 0);
        assertTrue(t.result().done());
        assertEquals(List.of("open", "PICKUP:9", "PICKUP:39", "close"), m.log);
    }

    @Test void containerNeedsAMenuOpenedThisTickAndTakesTheFirstResourceSlot() {
        var miss = InvTxn.container(InvOp.takeShulkerResource(4));
        r.grant(miss, 0);
        assertFalse(r.step(m, 1, 0).ran());
        assertEquals(AtomResult.failed("noMenu"), miss.result());
        m.player = false; m.fresh = true; m.id = 9; m.slots[2] = "res4"; m.slots[5] = "res4";
        var take = InvTxn.container(InvOp.takeShulkerResource(4));
        r.grant(take, 1);
        var tick = r.step(m, 2, 0);
        assertTrue(tick.closed() && !tick.opened(), "the block click opened it; the transaction only clicks and closes");
        assertTrue(take.result().done());
        assertEquals(List.of("SHULKER_TAKE:2", "close"), m.log);
    }

    /** SA1210 §1：存进容器的格号执行时才定；容器放不下（解析为 −1）就不点，后面的取照做，整笔照样完成 */
    @Test void containerDepositIsResolvedAtExecutionAndSkippedWhenTheContainerHasNoRoom() {
        m.player = false; m.fresh = true; m.id = 9; m.slots[2] = "res4";
        var t = InvTxn.container(InvOp.depositToContainer(20), InvOp.takeShulkerResource(4));
        r.grant(t, 1);
        r.step(m, 2, 0);
        assertTrue(t.result().done());
        assertEquals(List.of("SHULKER_TAKE:2", "close"), m.log, "no room for the deposit: not clicked, the take still runs");
        assertEquals(InvOp.Kind.CONTAINER_DEPOSIT, InvOp.depositToContainer(20).kind());
        assertEquals(20, InvOp.depositToContainer(20).argument());
    }

    @Test void transactionNotRegrantedIsReleased() {
        m.slots[9] = "carrot";
        var t = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        r.grant(t, 0);
        assertFalse(r.step(m, 5, 0).ran());
        assertEquals(AtomResult.premiseLost("released"), t.result());
        var mid = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        r.grant(mid, 10);
        r.step(m, 11, 5);
        assertTrue(r.open());
        assertTrue(r.step(m, 11 + InvTxnRunner.STALE + 1, 5).closed());
        assertEquals(AtomResult.premiseLost("released"), mid.result());
    }

    @Test void secondTransactionWhileBusyIsRefusedAndAbortClosesTheOpenOne() {
        m.slots[9] = "carrot";
        var first = InvTxn.player(InvOp.pickup(9), InvOp.pickup(39));
        var second = InvTxn.player(InvOp.pickup(10));
        r.grant(first, 0);
        r.grant(second, 0);
        assertEquals(AtomResult.premiseLost("busy"), second.result());
        r.step(m, 1, 3);
        assertTrue(m.open);
        r.abort(m, AtomResult.premiseLost("closed by owner"));
        assertFalse(m.open);
        assertEquals(AtomResult.premiseLost("closed by owner"), first.result());
    }

    /** R6-9：来源复核——计划时 36 号格是 OTHER，执行前被换成了剑：第一下之前关、PREMISE_LOST source，什么都不点 */
    @Test void aSourceThatChangedSincePlanningIsNotMoved() {
        m.slots[36] = "SWORD";
        var t = InvTxn.player(InvOp.pickup(36), InvOp.pickup(9), InvOp.pickup(36)).expect(36, "OTHER");
        r.grant(t, 0);
        assertTrue(r.step(m, 1, 0).closed());
        assertEquals(AtomResult.premiseLost("source 36"), t.result());
        assertEquals(List.of("open", "close"), m.log);
        assertEquals("SWORD", m.slots[36]);
        assertNull(m.slots[9]);
    }

    /** R6-9：来源没变照常做完；复核只在第一下之前（之后来源格被自己拿空、放回别的东西是事务本身） */
    @Test void anUnchangedSourceIsCheckedOnlyBeforeTheFirstClick() {
        m.slots[36] = "SWORD"; m.slots[9] = "APPLE";
        var t = InvTxn.player(InvOp.pickup(36), InvOp.pickup(9), InvOp.pickup(36)).expect(36, "SWORD");
        r.grant(t, 0);
        r.step(m, 1, 1);
        for (long now = 2; now <= 5 && !t.finished(); now++) {
            r.grant(t, now - 1);
            r.step(m, now, 1);
        }
        assertEquals(AtomResult.DONE, t.result());
        assertEquals("SWORD", m.slots[9]); assertEquals("APPLE", m.slots[36]);
    }

    @Test void listenerHearsTheResultOnce() {
        List<AtomResult> heard = new ArrayList<>();
        m.slots[9] = "carrot";
        var t = InvTxn.player(heard::add, List.of(InvOp.OPEN, InvOp.pickup(9), InvOp.pickup(39), InvOp.CLOSE));
        assertEquals(List.of(InvOp.pickup(9), InvOp.pickup(39)), t.clicks(), "leading OPEN / trailing CLOSE are implied");
        r.grant(t, 0);
        r.step(m, 1, 0);
        t.finish(AtomResult.failed("late"));
        assertEquals(List.of(AtomResult.DONE), heard);
    }

}
