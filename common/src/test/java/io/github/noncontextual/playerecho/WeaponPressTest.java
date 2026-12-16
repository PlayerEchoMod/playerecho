package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierHands;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 11-07 回归修复 C1（s2_design「11-07 回归修复」）：打法接近时拿武器只在武器不在手上时按数字键，
 * 不再每 tick 空按占住 HOTBAR、饿死 EquipmentNormalizer 的换副手选格（AC-B1-8）
 */
class WeaponPressTest {
    @Test
    void weaponAlreadyInHandIsNotPressedAgain() {
        assertFalse(SoldierHands.pressWeapon(0, -1, 0));
    }

    @Test
    void weaponNotInHandIsPressed() {
        // 换副手刚选了盾那一格（selected 1）：拿回剑照按（F 那一 tick 由 slotLock 挡，BotInput.hold 内）
        assertTrue(SoldierHands.pressWeapon(1, -1, 0));
    }

    @Test
    void anotherSelectionThisTickIsStillOverridden() {
        // 同一 tick 前面的宿主代码已经选了别的格：照改前覆盖回武器
        assertTrue(SoldierHands.pressWeapon(0, 3, 0));
        assertFalse(SoldierHands.pressWeapon(2, 0, 0));
    }

    @Test
    void noWeaponNoPress() {
        assertFalse(SoldierHands.pressWeapon(0, -1, -1));
    }
}
