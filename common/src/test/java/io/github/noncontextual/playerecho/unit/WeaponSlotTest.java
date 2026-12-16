package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 主手武器一条规则：宿主的 holdWeapon 与 EquipmentNormalizer（StyleWeapon → MeleeSkill.weapon）拿同一格 */
class WeaponSlotTest {
    private static final HabitView HABIT = new HabitView() {
        @Override
        public double num(String path, double fallback) {
            return fallback;
        }

        @Override
        public String str(String path, String fallback) {
            return fallback;
        }
    };

    private static int slot(String... hotbar) {
        return SoldierHands.weaponSlot(java.util.Arrays.copyOf(hotbar, 9), HABIT);
    }

    @Test
    void swordFirstThenTheGroundWeapon() {
        assertEquals(3, slot(null, ItemIds.AXE, null, ItemIds.SWORD));
        assertEquals(1, slot(null, ItemIds.AXE, null, null, ItemIds.MACE), "axe and mace: the mace is no ground weapon");
        assertEquals(4, slot(null, null, null, null, ItemIds.MACE), "mace only: the normalizer holds the mace, so the host does too (old rule: -1)");
        assertEquals(-1, slot("#crossbow"));
    }
}
