package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.DiveLine;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 一条航线值多少血：−（窗口内会挨的 + 撞墙）− 会死的 − 少打出去的 − 烟花。转弯照自己转头的快慢算，转完才放烟花，
 * 所以改主意的代价已经在分里。一次决策建一个，候选共用
 */
public final class FlightCourse {
    public record Line(double yaw, double pitch, Displacement move, double value) {}

    /** 已经在滑翔、不放烟花 */
    public static final Displacement.Launch COAST = new Displacement.Launch(0, 0, 0, false);
    /** 从基准方向试的偏角；分数一样取排在前面的 */
    public static final double[] TURNS = {0, -85, 85, -38, 38, -135, 135, 180};
    /** 隔几 tick 重看一次航线：撞墙要留出这么久再加掉头 */
    public static final int REVIEW = 4;
    private static final int QUARTER = 90;

    private final Snapshot s;
    private final NeedValue.Output out;
    private final BurstThreat.Diver diver;
    private final MotionPath path, still;
    private final double[] v = new double[3];

    public FlightCourse(Snapshot s) {
        this.s = s;
        out = NeedValue.output(s);
        diver = NeedValue.smashDuring(s, NeedValue.H) > 0 ? BurstThreat.diver(s) : null;
        path = diver == null ? null : new MotionPath(s, diver.contact().horizon());
        still = diver == null ? null : new MotionPath(s, diver.contact().horizon()).finish();
    }

    public Line best(Displacement.Launch launch, double yaw, double pitch) {
        Line best = null;
        for (double turn : TURNS) {
            var line = line(launch, yaw + turn, pitch);
            if (best == null || line.value > best.value) best = line;
        }
        return best;
    }

    public Line line(Displacement.Launch launch, double yaw, double pitch) {
        var me = s.self;
        int turn = Ballistics.turnTicks(s.lift.flightTurnTicks, Math.hypot(Angles.wrap(yaw - me.yaw), pitch - me.pitch));
        double delay = 0, hands = 0;
        int wait = 0;
        Vec3 speed;
        if (me.gliding) {
            int fire = launch.rocket() ? Math.max(launch.delay(), turn) : Exposure.LOOKAHEAD;
            if (launch.rocket()) hands = fire;
            speed = Exposure.glide(s, yaw, pitch, turn, me.fireworkBoostLeft, fire, v);
        } else {
            wait = Math.max(0, turn - launch.equipAt());
            delay = hands = launch.delay() + wait;
            speed = Exposure.glide(s, yaw, pitch, 1, launch.rocket() ? Exposure.LOOKAHEAD : 0, Exposure.LOOKAHEAD, v);
        }
        double hv = Math.hypot(v[0], v[2]), wall = s.descend.wall(yaw), far = speed.horizontalLength() * Exposure.LOOKAHEAD;
        double crash = DiveLine.crash(s, yaw, hv * (REVIEW + Ballistics.turnTicks(s.lift.flightTurnTicks, QUARTER)), hv);
        var on = new Vec3(v[0], v[1], v[2]);
        if (far > wall) {
            speed = new Vec3(speed.x() * wall / far, speed.y(), speed.z() * wall / far);
            on = new Vec3(0, v[1], 0);
        }
        double struck = diver == null ? 1 : diver.contact().risk(body(launch, yaw, pitch, turn, wait), still);
        var motion = new Displacement.Motion(speed, delay, s.mace.glideChange, launch.equipAt(), crash, struck, hands);
        double ticks = Math.max(delay + Exposure.LOOKAHEAD, hands);
        var end = me.pos.add(speed.scale(Exposure.LOOKAHEAD));
        double gap = speed.length() * Exposure.LOOKAHEAD;
        double until = Math.min(NeedValue.H, delay + Exposure.LOOKAHEAD), blows = motion.fate(0).hurt(s, until);
        for (var foe : s.locatedEnemies()) {
            blows += Exposure.later(s, foe, end, on, until, NeedValue.H, s.mace.glideChange);
            if (!NeedValue.ranged(foe)) gap = Math.min(gap, apart(foe, end, ticks));
        }
        var move = new Displacement(ticks, gap, launch.rocket() ? ItemIds.ROCKET : null, null, motion);
        double hurt = struck * NeedValue.loss(s, Math.max(blows, motion.smash(s, NeedValue.H))) + (1 - struck) * NeedValue.loss(s, blows);
        return new Line(yaw, pitch, move, -hurt - missed(end, ticks, hv) - NeedValue.cost(s, move.item()));
    }

    /** 不飞这条线，扔一件东西把自己送到 end */
    public double thrown(Vec3 end, double ticks, String item) {
        return NeedValue.travel(s, end, ticks, item) - missed(end, ticks, 0);
    }

    /** 飞到 end 再回来够到目标，少打出去多少 */
    private double missed(Vec3 end, double ticks, double speed) {
        var t = s.target();
        return t == null ? 0 : out.value(0) - out.value(ticks + apart(t, end, ticks) / Math.max(NeedValue.CLOSE_SPEED, speed));
    }

    private static double apart(Snapshot.EnemyView foe, Vec3 end, double ticks) {
        return Math.max(0, end.sub(foe.visible ? foe.pos.add(foe.lead().scale(ticks)) : foe.pos).length() - foe.maxReach());
    }

    private MotionPath body(Displacement.Launch launch, double yaw, double pitch, int turn, int wait) {
        var me = s.self;
        var look = Ballistics.direction(yaw, pitch);
        path.reset();
        if (me.gliding) {
            for (int i = 1; i <= turn; i++) path.turn(Exposure.turning(me, yaw, pitch, (double) i / turn)).until(i);
            if (launch.rocket()) path.until(Math.max(launch.delay(), turn)).boost(look);
        } else {
            path.until(wait + launch.equipAt());
            if (me.onGround) path.launch(MoveGuard.JUMP);
            path.until(wait + launch.openAt()).glide(look).until(wait + launch.delay());
            if (launch.rocket()) path.boost(look);
        }
        return path.finish();
    }
}
