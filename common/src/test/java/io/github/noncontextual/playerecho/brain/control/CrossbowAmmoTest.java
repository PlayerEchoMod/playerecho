package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo.Ammo;
import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo.Load;
import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo.Plan;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 原版弩的装填顺序（Player.getProjectile）与缓降箭上弦的打算 */
class CrossbowAmmoTest {
    /** 背包 36 格，主手（选中格 0）是弩；at = 格号、Ammo 交替 */
    private static Ammo[] inv(Object... at) {
        Ammo[] a = new Ammo[36];
        Arrays.fill(a, Ammo.NONE);
        for (int i = 0; i < at.length; i += 2) a[(int) at[i]] = (Ammo) at[i + 1];
        return a;
    }

    @Test
    void hotbarBeforeMainInventory() {
        assertEquals(4, CrossbowAmmo.next(inv(20, Ammo.ARROW, 4, Ammo.SLOW_FALL), Ammo.NONE, 0));
        assertEquals(9, CrossbowAmmo.next(inv(9, Ammo.ARROW, 30, Ammo.SLOW_FALL), Ammo.NONE, 0));
        assertEquals(-1, CrossbowAmmo.next(inv(), Ammo.NONE, 0));
    }

    @Test
    void heldAmmoWinsOffhandFirst() {
        assertEquals(CrossbowAmmo.OFFHAND, CrossbowAmmo.next(inv(1, Ammo.SLOW_FALL), Ammo.ARROW, 0));
        assertEquals(3, CrossbowAmmo.next(inv(1, Ammo.SLOW_FALL, 3, Ammo.ARROW), Ammo.NONE, 3), "main hand holds arrows");
        assertEquals(CrossbowAmmo.OFFHAND, CrossbowAmmo.next(inv(3, Ammo.ARROW), Ammo.ROCKET, 3));
    }

    @Test
    void fireworksOnlyFromHands() {
        assertEquals(5, CrossbowAmmo.next(inv(1, Ammo.ROCKET, 5, Ammo.ARROW), Ammo.NONE, 0));
        assertEquals(-1, CrossbowAmmo.next(inv(1, Ammo.ROCKET, 12, Ammo.ROCKET), Ammo.NONE, 0));
        assertEquals(CrossbowAmmo.OFFHAND, CrossbowAmmo.next(inv(5, Ammo.ARROW), Ammo.ROCKET, 0));
        assertEquals(2, CrossbowAmmo.next(inv(2, Ammo.ROCKET, 5, Ammo.ARROW), Ammo.NONE, 2), "rocket in the main hand");
    }

    @Test
    void slowFallAlreadyFirstNeedsNoMove() {
        assertEquals(new Plan(Load.READY, 6, 6), CrossbowAmmo.slowFall(inv(6, Ammo.SLOW_FALL, 7, Ammo.ARROW), Ammo.NONE, 0));
        assertEquals(new Plan(Load.READY, 20, 20), CrossbowAmmo.slowFall(inv(20, Ammo.SLOW_FALL), Ammo.NONE, 0), "only slow-fall arrows carried");
        assertEquals(new Plan(Load.READY, 20, 20), CrossbowAmmo.slowFall(inv(1, Ammo.ROCKET, 20, Ammo.SLOW_FALL), Ammo.NONE, 0));
    }

    @Test
    void normalArrowEarlierMeansOneSwap() {
        assertEquals(new Plan(Load.MOVE, 30, 2), CrossbowAmmo.slowFall(inv(2, Ammo.ARROW, 30, Ammo.SLOW_FALL), Ammo.NONE, 0));
        assertEquals(new Plan(Load.MOVE, 25, 11), CrossbowAmmo.slowFall(inv(11, Ammo.ARROW, 25, Ammo.SLOW_FALL, 26, Ammo.ARROW), Ammo.NONE, 0));
    }

    @Test
    void heldAmmoOrNoSlowFall() {
        assertEquals(Load.HANDS, CrossbowAmmo.slowFall(inv(4, Ammo.SLOW_FALL), Ammo.ROCKET, 0).load(), "rocket in the offhand loads first");
        assertEquals(Load.HANDS, CrossbowAmmo.slowFall(inv(), Ammo.SLOW_FALL, 0).load(), "the offhand is no place for slow-fall arrows");
        assertEquals(Load.NONE, CrossbowAmmo.slowFall(inv(4, Ammo.ARROW), Ammo.ROCKET, 0).load());
    }

    /** 副手的弹药没处换时按 F 换到快捷栏：空格优先，其次不是弹药、不是弩的格；从不换到箭格（换回来的箭进副手照样先装） */
    @Test
    void offhandAmmoGoesToAnEmptyOrHarmlessHotbarSlot() {
        boolean[] empty = new boolean[9];
        empty[6] = true;
        assertEquals(6, CrossbowAmmo.clearTo(inv(1, Ammo.ARROW), empty, 0));
        assertEquals(2, CrossbowAmmo.clearTo(inv(1, Ammo.ARROW), new boolean[9], 0), "slot 0 is the crossbow, 1 holds arrows");
        Ammo[] full = inv(1, Ammo.ARROW, 2, Ammo.ROCKET, 3, Ammo.SLOW_FALL, 4, Ammo.ARROW, 5, Ammo.ARROW, 6, Ammo.ARROW, 7, Ammo.ARROW, 8, Ammo.ARROW);
        assertEquals(-1, CrossbowAmmo.clearTo(full, new boolean[9], 0));
    }

    @Test
    void swapIsPickUpPutDownPutBack() {
        var f = Fetch.swap(44, 30, 1, "slowFallArrow", null);
        assertEquals(List.of(InvOp.pickup(44), InvOp.pickup(30), InvOp.pickup(44)), f.txn().clicks());
    }
}
