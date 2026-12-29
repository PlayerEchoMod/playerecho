package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;
import io.github.noncontextual.playerecho.brain.skill.style.StyleWeapon;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 主手武器一条规则：出生发装备与 EquipmentNormalizer（StyleWeapon）拿同一格 */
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
    private static final MeleeArm AXE = new MeleeArm(1, "axe", "minecraft:netherite_axe", 10, 20, 0, 100),
            SWORD = new MeleeArm(3, "sword", "minecraft:netherite_sword", 8, 12.5, 0, 0),
            MACE = new MeleeArm(4, "mace", "minecraft:mace", 6, 20 / .6, 4, 0),
            PICKAXE = new MeleeArm(6, null, "minecraft:netherite_pickaxe", 6, 20 / 1.2, 0, 0);

    private static int slot(MeleeArm... arms) {
        var hotbar = new MeleeArm[9];
        for (var a : arms) hotbar[a.slot()] = a;
        int born = Arms.slot(hotbar, HABIT);
        var s = new Snapshot();
        s.inv.arms = java.util.Arrays.copyOf(hotbar, 36);
        for (var a : arms) if (a.cls() != null) s.inv.slots.put("#" + a.cls(), a.slot());
        Object key = StyleWeapon.of(new SkillContext(s, null, null, HABIT, null, Rng.seeded(1)));
        int fight = key == null ? -1 : key instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot h ? h.slot() : s.inv.slotOf((String) key);
        assertEquals(fight, born);
        return born;
    }

    @Test
    void theHandHoldsWhateverHitsHardestPerTick() {
        assertEquals(3, slot(AXE, SWORD));
        assertEquals(1, slot(AXE, MACE));
        assertEquals(4, slot(MACE), "mace only: the normalizer holds the mace, so the host does too");
        assertEquals(6, slot(MACE, PICKAXE), "a bare target: 6 every 16.7 ticks beats 6 every 33.3");
        assertEquals(-1, slot());
    }
}
