package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** WINDOW1227 */
public record Displacement(double exposure, double deltaGap, String item, String extra, Motion motion, double chance) {
    public static final double FLIGHT_EXPOSURE = Exposure.LOOKAHEAD;

    public record Launch(int equipAt, int openAt, int delay, boolean rocket) {
        public boolean swapsHand() { return rocket || equipAt > 0; }
    }

    /** crash = 撞墙掉的血；struck = 要来的那一锤砸得中这条线的可能；hands = 第几 tick 起手空出来（吃、扔瓶子可以叠上去） */
    public record Motion(Vec3 velocity, double delay, Snapshot.Armor armor, int equipAt, double crash, double struck, double hands) {
        public Motion(Vec3 velocity, double delay, Snapshot.Armor armor, int equipAt) {
            this(velocity, delay, armor, equipAt, 0, 1, Double.POSITIVE_INFINITY);
        }

        double hurt(Snapshot s, double until) {
            double sum = crash;
            for (var foe : s.locatedEnemies()) sum += Exposure.hurt(s, foe, velocity, delay, until, armor, equipAt);
            return Math.max(sum, struck > 0 ? smash(s, until) : 0);
        }

        double smash(Snapshot s, double until) {
            double smash = NeedValue.smashDuring(s, until);
            return smash > 0 && s.smashDue - s.tick >= equipAt && armor != Snapshot.Armor.ZERO && s.smashGlideDamage > 0 ? s.smashGlideDamage : smash;
        }

        Motion fate(double hit) {
            return new Motion(velocity, delay, armor, equipAt, crash, hit, hands);
        }
    }

    // CHOICE1227
    public interface Source extends io.github.noncontextual.playerecho.brain.skill.Skill {
        Displacement movement(io.github.noncontextual.playerecho.brain.skill.SkillContext c);
    }

    static Motion flightMotion(Snapshot s, double yaw, double pitch, Launch launch) {
        int boost = launch.rocket ? Exposure.LOOKAHEAD : Math.max(0, s.self.fireworkBoostLeft - launch.delay);
        var speed = Exposure.glide(s, yaw, pitch, boost);
        return new Motion(speed, launch.delay, s.mace.glideChange, launch.equipAt);
    }

    public Displacement(double exposure, double deltaGap, String item, String extra, Motion motion) {
        this(exposure, deltaGap, item, extra, motion, 1);
    }

    public Displacement(double exposure, double deltaGap, String item, String extra) {
        this(exposure, deltaGap, item, extra, null);
    }

    public Displacement(double exposure, double deltaGap, String item) {
        this(exposure, deltaGap, item, null);
    }

    /** 脱身安全距离（格）：拉开到近战威胁圈外 */
    public static final double SAFE_GAP = 6.0;
    public static final double REACH_UP = SwitchCost.REACH_UP;
    public static final double WALK_EXPOSURE = 20;

    /** 有效暴露 tick：deltaGap ≥ SAFE_GAP 时等于原 exposure；不足时按缺口补进窗口 H 内的继续挨打时间 */
    public double effectiveExposure() {
        return exposed(deltaGap);
    }

    private double exposed(double gap) {
        double frac = Math.clamp(gap / SAFE_GAP, 0.0, 1.0);
        return exposure + (1.0 - frac) * Math.max(0.0, NeedValue.H - exposure);
    }

    /** 统一生命点净收益（HEAL = 拉开再吃；AVOID = 脱身） */
    public double value(io.github.noncontextual.playerecho.brain.skill.SkillContext c, Need need) {
        var s = c.snap;
        if (motion != null && motion.struck > 0 && motion.struck < 1 && NeedValue.smashDuring(s, NeedValue.H) > 0)
            return motion.struck * moving(motion.fate(1)).value(c, need) + (1 - motion.struck) * moving(motion.fate(0)).value(c, need);
        ActionEffect move = ActionEffect.item(s, exposure, exposure, item);
        if (extra != null) move = move.together(ActionEffect.item(s, exposure, exposure, extra));
        double missed = chance >= 1 ? 0 : NeedValue.displaced(c, need, move, 0, exposed(0), motion);
        if (chance <= 0) return missed;
        double done = settled(c, need, move);
        return chance >= 1 ? done : chance * done + (1 - chance) * missed;
    }

    private Displacement moving(Motion m) {
        return new Displacement(exposure, deltaGap, item, extra, m, chance);
    }

    /** 路上手就空出来的，从那时起接着吃，不等飞到 */
    private double settled(io.github.noncontextual.playerecho.brain.skill.SkillContext c, Need need, ActionEffect move) {
        double gap = Math.max(0, deltaGap), until = effectiveExposure();
        if (need != Need.HEAL || motion == null || motion.hands >= until)
            return NeedValue.displaced(c, need, move, gap, until, motion);
        return Composition.afterGap(c, motion.hands, gap + (until - motion.hands) * NeedValue.CLOSE_SPEED,
                motion.hurt(c.snap, until) - move.self(), null) - move.cost();
    }
}
