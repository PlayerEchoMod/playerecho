package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill;

import java.util.Set;

/** 按当前打法该拿在手上的主武器（R1126 H2）：选中弩打法且有目标 = 弩；否则近战组那件（MeleeSkill.mainWeapon）。都没有为 null */
public final class StyleWeapon {
    /** 近战组的武器类（ItemCaps.weaponClass）：手上是其中一件就算拿着主武器组（锤兵手上的锤，R1126 fix1） */
    private static final Set<String> MELEE = Set.of("sword", "axe", "mace", "spear", "trident");

    private StyleWeapon() {}

    public static String of(SkillContext c) {
        if (crossbow(c)) return ItemIds.CROSSBOW;
        return MeleeSkill.mainWeapon(c);
    }

    /** 手上已是主武器组的一件：近战武器，或弩打法下的弩 */
    public static boolean held(SkillContext c) {
        String cls = c.self().mainHandClass;
        if (!"crossbow".equals(cls)) return cls != null && MELEE.contains(cls);
        // 射程边缘可能暂时改为追击。目标还在近战范围外时，整理动作不收起已装填的弩。
        var target = c.snap.target();
        return crossbow(c) || target != null && !target.inReach && c.snap.host.shooterTicks == 0;
    }

    private static boolean crossbow(SkillContext c) {
        return CrossbowStyle.ID.equals(c.snap.primary) && c.snap.target() != null && c.snap.inv.slotOf(ItemIds.CROSSBOW) >= 0;
    }
}
