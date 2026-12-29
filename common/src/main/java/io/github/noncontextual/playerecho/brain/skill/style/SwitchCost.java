package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.skill.melee.Exchange;

/** W4-B（coding_loop「W4 L5 落地」） */
final class SwitchCost {
    private SwitchCost() {}

    static final double REACH = 3, REACH_UP = 2.5, RUN = 1 / Primitives.SPRINT, GRAVITY = 0.08;
    static final int SWAP = 1;

    static boolean keepMelee(Snapshot s) {
        if (s.host.shooterTicks == Integer.MAX_VALUE || !besideHorizontally(s)) return false;
        return meleeEta(s) <= shootEta(s);
    }

    /** W4-B；作者 Q5（legacy_migration.md:100） */
    static boolean besideHorizontally(Snapshot s) {
        var t = s.target();
        if (t == null || Double.isNaN(s.host.closeEnter)) return false;
        return Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()) <= s.host.closeEnter;
    }

    // HAND1227
    static MeleeArm arm(Snapshot s) {
        return s.host.shots != null && s.inv.choice != null ? s.inv.choice.main() : null;
    }

    static boolean armed(Snapshot s) {
        var arm = arm(s);
        if (arm != null) return s.inv.selected == arm.slot();
        return s.inv.heldDamage >= s.inv.bestMeleeDmg;
    }

    static double rearm(Snapshot s) {
        var arm = arm(s);
        return SWAP + (arm == null ? s.inv.bestMeleeCd : arm.cooldown());
    }

    static double charge(Snapshot s) {
        return armed(s) ? Math.max(0, 1 - s.self.attackProgress) * s.self.attackPerTick : rearm(s);
    }

    static double meleeEta(Snapshot s) {
        return meleeEta(s, 0);
    }

    /** 下一剑到达 tick（closing > 0 表示目标朝我逼近，< 0 表示目标后撤；C4 与 AttackUtility 共用） */
    static double meleeEta(Snapshot s, double closing) {
        var t = s.target();
        if (t == null) return Double.POSITIVE_INFINITY;
        double charge = charge(s);
        if (s.host.shots != null && t.visible) return Math.max(charge, walkIn(s, t, t.dist, 0, 0));
        if (t.inReach) return charge;
        double walk = walkIn(s, REACH, closing);
        double up = t.pos.y() - s.self.pos.y() - REACH_UP;
        double fall = up > 0 ? Math.sqrt(2 * up / GRAVITY) : 0;
        return Math.max(charge, Math.max(walk, fall));
    }

    // ROUTEREACH1228
    static double walkIn(Snapshot s, double reach, double closing) {
        var t = s.target();
        double hd = Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        double gap = Math.max(0, hd - reach) + Math.max(0, Math.abs(t.pos.y() - s.self.pos.y()) - REACH_UP);
        if (Double.isFinite(s.routeWalk)) gap = Math.max(gap, s.routeWalk * RUN - reach);
        double speed = RUN + closing;
        double walk = gap <= 0 ? 0 : speed <= 0 ? Double.POSITIVE_INFINITY : gap / speed;
        return s.routeEta < walk ? s.routeEta : walk;
    }

    // BOWUSE2
    static double walkIn(Snapshot s, Snapshot.EnemyView t, double distance, double wait, double push) {
        boolean target = t == s.target();
        if (wait == 0 && t.inReach && distance == t.dist) return 0;
        var path = Exchange.approachPath(s, t);
        var axis = t.pos.sub(s.self.pos);
        var v = t.lead();
        double horizontal = axis.horizontalLength();
        double range = horizontal + distance - t.dist + push;
        double lateral = horizontal == 0 ? v.horizontalLength() : (v.x() * axis.z() - v.z() * axis.x()) / horizontal;
        double end = target && Double.isFinite(s.routeEta) ? Math.min(NeedValue.H, wait + s.routeEta) : NeedValue.H;
        for (int i = 0; i < end; i++) {
            if (i >= wait) {
                double gap = Math.max(0, Math.hypot(range + path.x, lateral * (i + t.displayDelay())) - REACH)
                        + Math.max(0, Math.abs(t.pos.y() - s.self.pos.y() + path.y) - REACH_UP);
                if (target && Double.isFinite(s.routeWalk)) gap = Math.max(gap, s.routeWalk * RUN - REACH);
                if (gap <= (i - wait) * RUN) return i;
            }
            path.advance(path.floor(t.pushEdge, t.pushDrop));
        }
        return end;
    }

    static double shootEta(Snapshot s) {
        return SWAP + s.host.shooterTicks + (armed(s) ? s.self.attackProgress * s.self.attackPerTick : 0);
    }
}
