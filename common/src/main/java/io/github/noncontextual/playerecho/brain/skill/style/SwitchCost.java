package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Snapshot;

/** W4-B（coding_loop「W4 L5 落地」） */
final class SwitchCost {
    private SwitchCost() {}

    static final double REACH = 3, REACH_UP = 2.5, RUN = 0.28, GRAVITY = 0.08;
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

    static double meleeEta(Snapshot s) {
        return meleeEta(s, 0);
    }

    /** 下一剑到达 tick（closing > 0 表示目标朝我逼近，< 0 表示目标后撤；C4 与 AttackUtility 共用） */
    static double meleeEta(Snapshot s, double closing) {
        var t = s.target();
        if (t == null) return Double.POSITIVE_INFINITY;
        double charge = Math.max(0, 1 - s.self.attackProgress) * s.self.attackPerTick;
        if (t.inReach) return charge;
        double hd = Math.hypot(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        // CART1211：上下差也要走（绕路 / 搭 / 下坡），按格数计进路程
        double gap = Math.max(0, hd - REACH) + Math.max(0, Math.abs(t.pos.y() - s.self.pos.y()) - REACH_UP);
        double speed = RUN + closing;
        double walk = gap <= 0 ? 0 : (speed <= 0.05 ? Double.POSITIVE_INFINITY : gap / speed);
        if (s.routeEta < walk) walk = s.routeEta;
        double up = t.pos.y() - s.self.pos.y() - REACH_UP;
        double fall = up > 0 ? Math.sqrt(2 * up / GRAVITY) : 0;
        return Math.max(charge, Math.max(walk, fall));
    }

    static double shootEta(Snapshot s) {
        return SWAP + s.host.shooterTicks + s.self.attackProgress * s.self.attackPerTick;
    }
}
