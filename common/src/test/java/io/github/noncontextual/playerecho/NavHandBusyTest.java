package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.move.LeaderDeck;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R1126 I1：Snapshot.nav.handBusy 的取值（BotInput.navHandBusy / navHandCarry / editsAfter）。快照在寻路之前建，读到的是上一 tick 的写入
 */
class NavHandBusyTest {
    private static Path.Step step(int x, Moves.Kind k, long... edits) {
        return new Path.Step(x, 64, 0, k, edits.length == 0 ? null : edits);
    }

    @Test
    void acceptsExitWorkFactFromPreviousTick() {
        assertTrue(BotInput.navHandBusy(99, 100, true, false, false));
        assertFalse(BotInput.navHandBusy(99, 100, false, false, false));
    }

    @Test
    void betweenPlacementsPathStillHasEdits() {
        Path p = new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.WALK), step(2, Moves.Kind.BRIDGE, 7L), step(3, Moves.Kind.BRIDGE, 8L),
                step(4, Moves.Kind.WALK)), true);
        // 放完第一块、走在两块之间：后面还有放块步
        assertTrue(BotInput.editsAfter(p, 0));
        assertTrue(BotInput.editsAfter(p, 2));
        // 最后一块之后
        assertFalse(BotInput.editsAfter(p, 3));
        assertFalse(BotInput.editsAfter(null, 0));
        assertTrue(BotInput.navHandBusy(100, 100, false, false, BotInput.editsAfter(p, 2)));
        // 卡住挖出进行中
        assertTrue(BotInput.navHandBusy(100, 100, false, true, false));
    }

    @Test
    void deckRetryHoldsBlocksOnlyForTheFirstCheckAfterBuilding() {
        long last = 120;
        long retry = last + 1 + LeaderDeck.RETRY;
        assertTrue(LeaderDeck.handBusy(last + 1, last, Long.MIN_VALUE));
        assertFalse(LeaderDeck.handBusy(last + 2, last, Long.MIN_VALUE));
        for (long t = last + 2; t <= retry; t++) assertTrue(LeaderDeck.handBusy(t, last, retry));
        assertFalse(LeaderDeck.handBusy(retry + 1, last, retry + LeaderDeck.RETRY));
        assertFalse(LeaderDeck.handBusy(retry, Long.MIN_VALUE / 2, retry));
    }

    @Test
    void staleAfterOneTick() {
        // 写入 tick 早于上一 tick：交战中不进寻路，过期 = 不占手
        assertFalse(BotInput.navHandBusy(98, 100, true, true, true));
        assertFalse(BotInput.navHandBusy(Integer.MIN_VALUE, 100, true, true, true));
    }

    @Test
    void lodBackfillCarriesLastDecision() {
        // 远档每 4 tick 决策：100 写，101..103 回填续上，104 建快照时仍是上一 tick 的写入
        int at = 100;
        for (int t = 101; t <= 103; t++) at = BotInput.navHandCarry(at, t);
        assertTrue(BotInput.navHandBusy(at, 104, true, false, false));
        // 决策 tick 没进寻路（没有新写入）：回填不再续，下一次决策时过期
        int stale = 103;
        stale = BotInput.navHandCarry(stale, 105);
        assertEquals(103, stale);
        assertFalse(BotInput.navHandBusy(stale, 108, true, false, false));
    }
}
