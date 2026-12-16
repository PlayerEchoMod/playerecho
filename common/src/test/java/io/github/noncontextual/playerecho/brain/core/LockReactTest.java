package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Boss 锁定期间被近身打中的三种反应（作者 11-19，LockReact） */
class LockReactTest {
    @Test
    void ignoreNeverLeavesTheLock() {
        LockReact r = new LockReact();
        assertEquals(-1, r.step(LockReact.Mode.IGNORE, false, false, 7));
        assertEquals(-1, r.current());
    }

    @Test
    void retaliateReturnsWhenTheHitRecordLapsesOrTheAttackerLeaves() {
        LockReact r = new LockReact();
        assertEquals(7, r.step(LockReact.Mode.RETALIATE, false, false, 7));
        assertEquals(7, r.step(LockReact.Mode.RETALIATE, true, true, 7));
        // 还在近身，但它 HIT_FROM_KEEP 内没再打中我：回锁定目标
        assertEquals(-1, r.step(LockReact.Mode.RETALIATE, true, false, -1));
        assertEquals(7, r.step(LockReact.Mode.RETALIATE, false, false, 7));
        // 打退出近身范围
        assertEquals(-1, r.step(LockReact.Mode.RETALIATE, false, true, -1));
    }

    @Test
    void nearestKeepsTheAttackerUntilItLeavesCloseRange() {
        LockReact r = new LockReact();
        assertEquals(7, r.step(LockReact.Mode.NEAREST, false, false, 7));
        // 受击记录过期了也不放，只看近身
        assertEquals(7, r.step(LockReact.Mode.NEAREST, true, false, -1));
        // 另一名更近的攻击者出现也先打完这一名
        assertEquals(7, r.step(LockReact.Mode.NEAREST, true, false, 9));
        assertEquals(9, r.step(LockReact.Mode.NEAREST, false, false, 9));
        assertEquals(-1, r.step(LockReact.Mode.NEAREST, false, false, -1));
    }

    @Test
    void habitNames() {
        assertEquals(LockReact.Mode.IGNORE, LockReact.Mode.of("ignore"));
        assertEquals(LockReact.Mode.RETALIATE, LockReact.Mode.of("retaliate"));
        assertEquals(LockReact.Mode.NEAREST, LockReact.Mode.of("nearest"));
        assertEquals(LockReact.Mode.IGNORE, LockReact.Mode.of("?"));
    }
}
