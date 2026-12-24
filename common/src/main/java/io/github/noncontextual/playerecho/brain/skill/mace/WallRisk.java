package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveLine;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;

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
        return Ballistics.protect(d.wallHitCost(s.self.pos, s.self.vel, turn), s.mace.protection);
    }

    static double aversion(HabitView h) {
        return h.required("dive.wallAversion");
    }

    static double strike(Snapshot s) {
        var t = s.target();
        MaceView m = s.mace;
        double fall = t == null ? 0 : Math.max(0, s.self.pos.y() - t.pos.y());
        return smash(m, fall);
    }

    static double ground(Snapshot s) {
        return smash(s.mace, 0);
    }

    /** 致密和破甲在两把锤上时不叠加，取打得多的那把 */
    static double smash(MaceView m, double fall) {
        if (m.maceBreach < 0) return Ballistics.smashVsNetherite(fall, m.density, m.breach);
        return Math.max(Ballistics.smashVsNetherite(fall, m.density, 0), Ballistics.smashVsNetherite(fall, 0, m.breach));
    }

    static Choice choose(Snapshot s, HabitView h, boolean canClimb) {
        double wall = cost(s);
        // C1 存活优先：预计撞墙/撞树动能伤害危及生命（≥ 70% 当前有效血量）时，绝不为了高锤伤硬撞，改拉升或中止俯冲
        if (wall > 0 && s.self.hp > 0 && wall >= 0.70 * (s.self.hp + s.self.absorption)) {
            return canClimb ? Choice.OVER : Choice.ABORT;
        }
        return pick(strike(s), wall, aversion(h), ground(s), canClimb);
    }

    static Choice pick(double hit, double wall, double aversion, double down, boolean canClimb) {
        if (wall < SCRAPE) return Choice.CONTINUE;
        double straight = hit - aversion * wall, over = canClimb ? hit : Double.NEGATIVE_INFINITY;
        if (over > straight && over >= down) return Choice.OVER;
        return straight >= down ? Choice.CONTINUE : Choice.ABORT;
    }

    static double keep(Snapshot s, HabitView h) {
        return keep(strike(s), cost(s), aversion(h));
    }

    static double keep(double hit, double wall, double aversion) {
        if (wall <= 0) return 1;
        hit = Math.max(1e-6, hit);
        return hit / (hit + aversion * wall);
    }
}
