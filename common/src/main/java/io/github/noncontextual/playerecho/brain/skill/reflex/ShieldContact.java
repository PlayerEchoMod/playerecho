package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.function.ToIntFunction;

/** SHIELD1228 */
final class ShieldContact implements ToIntFunction<Snapshot.EnemyView> {
    private final SkillContext context;
    private final boolean held;
    private final int down;
    private boolean blind;
    /** up = 几 tick 后盾才挡得住；swing = 自己下一剑几 tick 后够得到 */
    final int up;
    final double saved, swing;
    int first = Integer.MAX_VALUE;
    boolean breaker, side;

    ShieldContact(SkillContext c, int hold) {
        Snapshot s = c.snap;
        context = c;
        held = ItemUse.raising(s.self);
        int duration = held ? hold : Arbiter.SHIELD_HOLD;
        up = ShieldFront.lead(s, 0);
        down = Math.max(1, duration - s.self.useTicks);
        swing = Math.max(run(s), charge(s));
        ToIntFunction<Snapshot.EnemyView> timing = held || hasTiming() ? this : null;
        // 熟练度是看准挥手节奏的把握，看不准的那份按平均频次估
        double sure = timing == null ? 1 : Proficiency.tierX(c.habit, "shieldUse") / 3;
        double raw = 0;
        if (sure < 1) {
            blind = true;
            raw = (1 - sure) * NeedValue.raise(s, duration, timing);
            blind = false;
        }
        raw += sure * NeedValue.raise(s, duration, timing);
        saved = raw > 0 && !breaker ? NeedValue.loss(s, raw) - NeedValue.loss(s, 0) : raw;
    }

    private static double run(Snapshot s) {
        return s.target() == null ? 0 : Math.max(0, s.target().dist - DiveForecast.REACH) * Primitives.SPRINT;
    }

    private static double charge(Snapshot s) {
        return Mechanics.ticksToReady(s.self.attackProgress, s.self.attackPerTick, ShieldUse.THREAT_COOLDOWN);
    }

    /** 举到放下自己这一剑晚出多少，折成血；举着盾跑得慢，也算在里面 */
    double delayed(Snapshot s) {
        double left = Math.max(0, run(s) - down * Primitives.SPRINT / Primitives.USING_ITEM);
        return NeedValue.beaten(s.foeEhp, NeedValue.sooner(s, Math.max(down + left, charge(s)) - swing));
    }

    private boolean hasTiming() {
        Snapshot s = context.snap;
        for (var e : s.visibleEnemies()) if (timing(e) >= 0 || sideWeapon(s, e)) return true;
        return false;
    }

    private static boolean sideWeapon(Snapshot s, Snapshot.EnemyView e) {
        return e != s.target() && e.visible && e.mainHandClass != null && !Mechanics.ranged(e.mainHandClass)
                && !e.large && !e.riding;
    }

    private int timing(Snapshot.EnemyView e) {
        if (!e.visible || Mechanics.ranged(e.weaponClass()) || e.large || e.riding) return -1;
        if (e.swingIntervals >= 2 && Float.isFinite(e.swingInterval)) return ShieldUse.swingIn(e);
        return held && up <= 1 && e.swingDue() ? 1 : -1;
    }

    @Override
    public int applyAsInt(Snapshot.EnemyView e) {
        int at = blind ? -1 : timing(e);
        if (at < 0) {
            boolean aside = sideWeapon(context.snap, e), axe = held && e.breaksShield();
            if (!aside && !axe) return -1;
            for (int i = up; i <= down; i++) if (reaches(context.snap, e, i)) {
                side |= aside;
                breaker |= e.breaksShield();
                return aside || blind ? -1 : ShieldUse.swingIn(e);
            }
            return Integer.MAX_VALUE;
        }
        // -1 让 raise 按平均频次估算。已看到节奏但这刀够不到，窗口内不能再按平均频次算一遍。
        if (at < up || at > down || !reaches(context.snap, e, at)) return Integer.MAX_VALUE;
        first = Math.min(first, at);
        breaker |= e.breaksShield();
        return at;
    }

    private static boolean reaches(Snapshot s, Snapshot.EnemyView e, int at) {
        var v = e.lead();
        int ticks = at + e.viewDelay;
        double span = ticks, y = e.eye.y();
        if (e.gliding || e.wet) y += v.y() * ticks;
        else if (!e.onGround) {
            span = Ballistics.AIR_DRAG * Ballistics.airDrift(ticks);
            double support = DiveForecast.floor(s, e.id, e.pos);
            y += Math.max(support - e.pos.y(), -Ballistics.fallen(Ballistics.nextFallVy(v.y()), ticks));
        }
        var me = DiveForecast.defender(s);
        double[] feet = DiveForecast.selfAt(me, s.self.onGround, at);
        double x = e.pos.x() + span * v.x(), z = e.pos.z() + span * v.z();
        double d = DiveForecast.distanceSquared(x, y, z, feet[0], feet[1], feet[2], me.height(), 0);
        if (d < e.minReach() * e.minReach() || d > e.maxReach() * e.maxReach()) return false;
        double yaw = Math.toRadians(s.self.yaw);
        return new ShieldFront.Cover(-Math.sin(yaw), Math.cos(yaw), 0).blocks(x - feet[0], z - feet[2], at);
    }
}
