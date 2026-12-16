package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightInventoryGateTest {
    @Test void anUnstartedPlanKeepsItsIdentityAndResumesOnceAfterHotbarUse() {
        var menu = new InvTxnRunnerTest.Menu();
        menu.slots[9] = "sword"; menu.slots[43] = "rockets64";
        var txn = InvTxn.player(InvOp.pickup(9), InvOp.pickup(43), InvOp.pickup(9)).expect(9, "sword");
        var runner = new InvTxnRunner();
        runner.grant(txn, 100);
        assertFalse(FlightInventoryGate.blocked(false, menu.playerMenu(), menu.cursorEmpty(), runner.open(), false));
        assertFalse(runner.observeClosed(true, true, true), "closed idle inventory must not cancel an unstarted plan");
        assertSame(txn, runner.current());
        assertTrue(runner.busy()); assertFalse(txn.finished()); assertTrue(menu.log.isEmpty());
        menu.slots[43] = "rockets63"; // The native hotbar use does not execute or falsely finish the suspended clicks.
        runner.grant(txn, 120);
        assertTrue(runner.step(menu, 120, 0).closed());
        assertEquals(AtomResult.DONE, txn.result());
        assertEquals("rockets63", menu.slots[9]); assertEquals("sword", menu.slots[43]);
        int actions = menu.log.size();
        runner.step(menu, 121, 0);
        assertEquals(actions, menu.log.size(), "resuming a paused plan must not repeat native clicks");
    }

    @Test void aStartedTransactionOwnsHandsUntilTheRealCloseHasReturnedItsCursor() {
        var menu = new InvTxnRunnerTest.Menu();
        menu.slots[9] = "sword"; menu.slots[43] = "rockets64";
        var txn = InvTxn.player(InvOp.pickup(9), InvOp.pickup(43), InvOp.pickup(9));
        var runner = new InvTxnRunner();
        var screen = new InventoryScreen();
        runner.grant(txn, 100); runner.step(menu, 100, 1);
        screen.txnOpened();
        assertTrue(menu.cursorEmpty());
        assertTrue(FlightInventoryGate.blocked(false, true, true, runner.open(), false), "started remains a physical reservation even before its first click");
        runner.grant(txn, 101); runner.step(menu, 101, 1);
        assertEquals("sword", menu.cursor);
        assertFalse(runner.observeClosed(true, true, false), "a nonempty cursor cannot be cleared by the handoff");
        assertFalse(txn.finished());
        screen.requestClose();
        assertFalse(runner.observeClosed(!screen.busy(), true, false), "a requested close is not a confirmed native close");
        assertEquals(InventoryScreen.Phase.CLOSED_JUST, screen.advance());
        assertTrue(runner.open(), "screen.advance alone must not acknowledge the native close");
        // Model the existing native close, which returns the cursor before announcing the closed screen.
        menu.slots[9] = menu.cursor; menu.cursor = null; menu.close();
        int actions = menu.log.size();
        assertTrue(runner.observeClosed(!screen.busy(), menu.playerMenu(), menu.cursorEmpty()));
        assertEquals(actions, menu.log.size(), "acknowledgement cannot perform menu operations");
        assertEquals(AtomResult.premiseLost("menuClosed"), txn.result());
        assertFalse(runner.open()); assertFalse(txn.result().done());
        assertFalse(FlightInventoryGate.blocked(false, true, true, runner.open(), false));
        assertEquals("sword", menu.slots[9]); assertEquals("rockets64", menu.slots[43]);
    }

    @Test void menuRequestsForeignMenusCursorsAndQueuedClicksStillBlock() {
        var screen = new InventoryScreen();
        screen.requestOpen();
        assertTrue(FlightInventoryGate.blocked(screen.busy(), true, true, false, false));
        screen.cancelRequests();
        assertFalse(FlightInventoryGate.blocked(screen.busy(), true, true, false, false));
        assertTrue(FlightInventoryGate.blocked(false, false, true, false, false));
        assertTrue(FlightInventoryGate.blocked(false, true, false, false, false));
        assertTrue(FlightInventoryGate.blocked(false, true, true, false, true));
    }
}
