package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 烟花弩打法（SKILLS §4.7 CrossbowVolley；s2_design S2b）：装填 → 对准 → 齐射，打不了的那一 tick 顺手近战（裁决 5，CrossbowPlan.MELEE）。
 * 宿主提供弩的准备时间（含取物），没有弹药或仍在贴身滞回时不可用。与其他打法按效用和偏好比较。
 */
public final class CrossbowStyle extends StyleBase implements FightStyle.Shooting {

    public static final String ID = "crossbowStyle";

    @Override public double followUp(SkillContext c, Footing.Scene scene) {
        if (c.snap.host.shooterTicks == Integer.MAX_VALUE || !ready(c)) return 0;
        return AttackUtility.crossbow(c.snap).follow(c.snap, scene);
    }

    @Override public boolean usesRocketCrossbow() { return true; }
    @Override public boolean controlsUse() { return true; }

    @Override public String moveItem(SkillContext c) {
        return Fetch.need(c.snap, ItemIds.CROSSBOW);
    }

    public CrossbowStyle() {
        super(StyleDecl.CROSSBOW);
    }

    @Override public String id() { return ID; }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        return Approach.usable(c) && tier(c.habit) > 0 && s.host.shooterTicks != Integer.MAX_VALUE
                && (s.host.shots == null || AttackUtility.crossbow(s).keep() > 0);
    }

    /** 弦上到一半，上完还赶在第一刀前面：换手去砍也早不了，先上完 */
    @Override
    public boolean holdsSelection(SkillContext c) {
        Snapshot s = c.snap;
        return s.host.shots == null && s.target() != null && s.self.usingItem && ItemIds.CROSSBOW.equals(s.self.activeItem)
                && s.host.shooterTicks < SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s));
    }

    @Override
    public double value(SkillContext c) {
        Snapshot s = c.snap;
        if (s.target() == null) return Double.NaN;
        var shot = AttackUtility.crossbow(s);
        if (s.host.shots != null) return shot.worth(s, 1, ShotValue.cost(s, shot));
        double ammo = shot.projectile() == WeaponTrace.Projectile.ROCKET ? ItemValue.consumeCost(ItemIds.ROCKET, Math.max(1, s.inv.count(ItemIds.STAR_ROCKET)))
                : ItemValue.consumeCost("ARROW", Math.max(1, s.inv.arrows));
        return shot.worth(s, Skill.tierFactor(tier(c.habit)), ammo);
    }

    /** 已在射位且追上去也来不及打出一刀，别带着向前跑跳的惯性进入下一次齐射。 */
    public static boolean keepPosition(Snapshot s, int toFire) {
        if (toFire == Integer.MAX_VALUE || s == null) return false;
        var t = s.target();
        var tuning = NullTuning.get();
        return t != null && t.visible && t.dist >= tuning.rangedBackOffWithin && t.dist <= tuning.rangedApproachBeyond
                && toFire < SwitchCost.meleeEta(s, AttackUtility.closingSpeed(s));
    }

    @Override
    FightPort.Step run(SkillRun r, SkillContext c) {
        return approach.crossbow(r, c, this);
    }
}
