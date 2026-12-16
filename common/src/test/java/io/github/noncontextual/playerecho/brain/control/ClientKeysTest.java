package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.InventoryScreen.Phase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 右键按下 / 按住、空格边沿、背包界面（UseKey、JumpKey、InventoryScreen） */
class ClientKeysTest {
    @Test
    void externalMenusBlockKeysAndCloseWithoutAnInventoryKey() {
        var screen = new InventoryScreen();
        screen.observeContainer(7);
        Phase open = screen.advance();
        assertEquals(Phase.OPEN, open);
        assertFalse(InventoryScreen.moves(open)); assertFalse(InventoryScreen.selects(open));
        screen.requestClose(); assertEquals(Phase.CLOSED_JUST, screen.advance());
        screen.observeContainer(-1); assertEquals(Phase.CLOSED, screen.advance());
        screen.requestOpen(); assertEquals(Phase.OPENING, screen.advance());
        screen.observeContainer(-1); assertEquals(Phase.OPEN, screen.advance());
    }

    @Test
    void replacingAMenuCannotApplyThePreviousMenusCloseRequest() {
        var screen = new InventoryScreen();
        screen.observeContainer(7); screen.requestClose(); screen.observeContainer(8);
        assertEquals(Phase.OPEN, screen.advance());
        screen.observeContainer(-1); assertEquals(Phase.CLOSED, screen.advance());
    }

    @Test
    void heldUseRepeatsEveryFourTicks() {
        UseKey k = new UseKey();
        int uses = 0;
        for (int t = 0; t < 20; t++) {
            k.tick();
            if (k.repeats(true, false)) {
                k.used();
                uses++;
            }
        }
        assertEquals(5, uses);
    }

    @Test
    void pressesIgnoreCooldownButResetIt() {
        UseKey k = new UseKey();
        k.tick();
        // 同一 tick 两次按下：都执行，各自把 cooldown 设成 4
        k.used();
        k.used();
        assertEquals(UseKey.COOLDOWN, k.cooldown());
        assertFalse(k.repeats(true, false), "按下之后同一 tick 的按住重复被 cooldown 挡住");
        for (int t = 0; t < 3; t++) {
            k.tick();
            assertFalse(k.repeats(true, false));
        }
        k.tick();
        assertTrue(k.repeats(true, false));
        assertFalse(k.repeats(true, true), "正在用物品时不重复");
        assertFalse(k.repeats(false, false));
    }

    @Test
    void jumpEdgeOnlyOnPress() {
        JumpKey j = new JumpKey();
        assertTrue(j.press(true));
        assertFalse(j.press(true));
        assertFalse(j.press(false));
        assertTrue(j.press(true));
    }

    @Test
    void inventoryPhases() {
        InventoryScreen s = new InventoryScreen();
        assertEquals(Phase.CLOSED, s.advance());
        s.requestOpen();
        assertEquals(Phase.OPENING, s.advance());
        assertEquals(Phase.OPEN, s.advance());
        s.requestOpen();
        assertEquals(Phase.OPEN, s.advance(), "开着时再按打开无效");
        s.requestClose();
        assertEquals(Phase.CLOSED_JUST, s.advance());
        assertEquals(Phase.CLOSED, s.advance());
        s.requestClose();
        assertEquals(Phase.CLOSED, s.advance(), "关着时关闭无效");
    }

    @Test
    void inventoryPermissions() {
        assertTrue(InventoryScreen.selects(Phase.OPENING));
        assertFalse(InventoryScreen.selects(Phase.OPEN));
        assertFalse(InventoryScreen.acts(Phase.OPENING));
        assertFalse(InventoryScreen.acts(Phase.OPEN));
        assertTrue(InventoryScreen.acts(Phase.CLOSED_JUST));
        assertFalse(InventoryScreen.moves(Phase.OPENING));
        assertFalse(InventoryScreen.moves(Phase.OPEN));
        assertTrue(InventoryScreen.looks(Phase.OPENING));
        assertFalse(InventoryScreen.looks(Phase.OPEN));
        assertTrue(InventoryScreen.clicksSlots(Phase.OPEN));
        assertFalse(InventoryScreen.clicksSlots(Phase.OPENING), "打开那一 tick 的帧在打开之后，最早下一 tick 才点得到");
        assertFalse(InventoryScreen.clicksSlots(Phase.CLOSED));
        assertTrue(InventoryScreen.clicksSlots(Phase.CLOSED_JUST), "关闭前的点格子属于关上那一 tick");
    }
}
