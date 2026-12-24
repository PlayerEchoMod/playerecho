package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 烟花弩打法（SKILLS §4.7 CrossbowVolley；s2_design S2b）：装填 → 对准 → 齐射，打不了的那一 tick 顺手近战（裁决 5，CrossbowPlan.MELEE）。
 * 宿主提供弩的准备时间（含取物），没有弹药或仍在贴身滞回时不可用。与其他打法按效用和偏好比较。
 */
public final class CrossbowStyle extends StyleBase {

    public static final String ID = "crossbowStyle";

    @Override public boolean usesRocketCrossbow() { return true; }

    @Override public String moveItem(SkillContext c) {
        return Fetch.need(c.snap, ItemIds.CROSSBOW);
    }

    @Override public boolean yieldsHold(Snapshot s) { return s.host.shooterTicks == 0; }

    public CrossbowStyle() {
        super(StyleDecl.CROSSBOW);
    }

    @Override public String id() { return ID; }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        return Approach.usable(c) && tier(c.habit) > 0 && s.host.shooterTicks != Integer.MAX_VALUE;
    }

    @Override
    public boolean holdsSelection(SkillContext c) {
        Snapshot s = c.snap;
        var t = s.target();
        // 上弦后保留已选打法，等齐射安全窗口或侧移。贴身滞回由 ready 排除。
        if (s.host.shooterTicks == 0 && t != null && t.visible && t.dist <= NullTuning.get().rangedShootWithin) return true;
        // 对手已冲进 7.5 格近中距时不再死锁装填通道，允许近战 / 重锤 / 矿车随时接管
        if (t != null && t.dist <= 7.5) {
            return false;
        }
        return s.self.usingItem && ItemIds.CROSSBOW.equals(s.self.activeItem);
    }

    @Override
    public double selectionFactor(SkillContext c) {
        return AttackUtility.crossbowFactor(c.snap);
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
