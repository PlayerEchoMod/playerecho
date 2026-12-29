package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DescendView;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.DiveLine;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/** W4-F（movement_fit_o11 §9 #17；coding_loop「W4 L5 落地」） */
final class WallRisk {
    private WallRisk() {}

    enum Choice { CONTINUE, OVER, ABORT }

    static final double TURN_AWAY = 45;
    /** 预计撞墙伤害不到半颗心不算墙：两边一样高时砸中与落地打相等，一点零头就会取消整个俯冲 */
    static final double SCRAPE = 1;

    static double cost(Snapshot s) {
        DiveLine d = s.mace.dive;
        if (d == null) return 0;
        int turn = TravelGlide.turn(s.lift.flightTurnTicks, 1, TURN_AWAY);
        double hit = d.wallHitCost(s.self.pos, s.self.vel, turn);
        if (hit > 0 && covered(s, d)) {
            double speed = s.self.vel.horizontalLength(), travel = speed * turn;
            if (travel + DiveForecast.HALF <= DescendView.WALL_SIGHT)
                return DiveLine.crash(s, d.yaw(), travel, speed);
        }
        return Ballistics.protect(hit, s.mace.protection);
    }

    // OVERHANG1228
    private static boolean covered(Snapshot s, DiveLine d) {
        if (!s.self.gliding || !s.descend.probed || s.descend.walls == null || s.descend.aheadBlocked
                || !(s.mace.headroom < MaceView.HEADROOM_OPEN) || d.plan().floors().isEmpty()) return false;
        double[] floor = d.plan().floors().getFirst();
        return floor.length > 0 && floor[0] == Double.NEGATIVE_INFINITY;
    }

    /** 撞上去亏多少，撞死算一条命 */
    static double loss(Snapshot s) {
        double wall = cost(s);
        return wall <= 0 ? 0 : NeedValue.loss(s, wall) - NeedValue.loss(s, 0);
    }

    static double aversion(HabitView h) {
        return h.required("dive.wallAversion");
    }

    static double strike(Snapshot s) {
        var t = s.target();
        MaceView m = s.mace;
        double fall = t == null ? 0 : Math.max(0, s.self.pos.y() - t.pos.y());
        return m.smash(t, fall);
    }

    static double ground(Snapshot s) {
        return s.mace.smash(s.target(), 0);
    }

    static Choice choose(Snapshot s, HabitView h, boolean canClimb) {
        return pick(strike(s), loss(s), aversion(h), ground(s), canClimb);
    }

    static Choice pick(double hit, double wall, double aversion, double down, boolean canClimb) {
        if (wall < SCRAPE) return Choice.CONTINUE;
        double straight = hit - aversion * wall, over = canClimb ? hit : Double.NEGATIVE_INFINITY;
        if (over > straight && over >= down) return Choice.OVER;
        return straight >= down ? Choice.CONTINUE : Choice.ABORT;
    }
}
