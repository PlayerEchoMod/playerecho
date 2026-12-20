package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

/**
 * 各种拉升去不去得了对手那里（REACH1218）：从起手推到砸下来，给出砸得到的概率、从多高砸、一共几 tick。
 * 风弹跳、激流、烟花和珍珠风弹用同一套落点判断，选哪种由这三个数定。
 */
record LiftReach(double sure, double height, double ticks) {
    /** 风弹跳：到顶 8.8 格；从起手到离地 8 tick（ac_wind1218） */
    static final double WIND_APEX = 8.8;
    static final int WIND_PREP = 8;
    /** 低头准备时朝对手走的那一段，和离地那一刻朝对手的速度（格、格 / tick） */
    private static final double WIND_CARRY = 1, WIND_SPEED = 0.15;
    /** 跑着扔：爆炸落在身后，只升这么高 */
    private static final double MOVING_APEX = 5.6;
    private static final double WIND_VY = speedFor(WIND_APEX), MOVING_VY = speedFor(MOVING_APEX);

    /** 烟花：地面起飞到砸下来的固定部分，每 tick 走多远，拉到多高 */
    private static final double ROCKET_TICKS = 45, ROCKET_SPEED = 1.6, ROCKET_HEIGHT = 20;
    /** 没有烟花、滑过去换甲时离对手多高 */
    private static final double GLIDE_HEIGHT = 3.6;

    /** 落得到人的概率、落到对手身高要几 tick */
    record Drop(double sure, int fall) {}

    /** 从 at、速度 vel 自由落到对手身高；before = 起手到此刻的 tick */
    static Drop drop(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 vel, double before) {
        boolean glide = s.self.gliding;
        Vec3 v = vel;
        int fall = 0;
        for (; fall < 60 && !(v.y() < 0 && at.y() <= e.pos.y() + 3); fall++) {
            at = at.add(v);
            v = glide ? new Vec3(v.x() * 0.97, v.y(), v.z() * 0.97) : new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            if (glide && fall > 15) break;
        }
        double miss = Vec3.horizontalDistance(at, there(s, e, before + fall)) - Ballistics.airSteer(fall, true) - AirLunge.reach(s, fall);
        return new Drop(miss <= 1.5 ? 1 : Math.max(glide ? 0.5 : 0.02, 1 - (miss - 1.5) / 2), fall);
    }

    /** k tick 后对手在哪：ahead 只推 15 tick，一直往远处跑的人把远离我的那一份速度推满全程 */
    static Vec3 there(Snapshot s, Snapshot.EnemyView e, double k) {
        Vec3 there = MaceKit.ahead(s, e, MaceKit.horizon(s, k));
        double away = fleeing(s, e) * Math.max(0, k - 15);
        if (!e.onGround || away <= 0) return there;
        Vec3 o = outward(s, e);
        return there.add(o.scale(away));
    }

    private static Vec3 outward(Snapshot s, Snapshot.EnemyView e) {
        double x = e.pos.x() - s.self.pos.x(), z = e.pos.z() - s.self.pos.z(), l = Math.max(0.01, Math.hypot(x, z));
        return new Vec3(x / l, 0, z / l);
    }

    /** 对手远离我的速度（格 / tick）；朝我来为负 */
    private static double fleeing(Snapshot s, Snapshot.EnemyView e) {
        Vec3 o = outward(s, e), run = e.lead();
        return run.x() * o.x() + run.z() * o.z();
    }

    /** 这一种去不了时返回 null；珍珠风弹由 PearlWindAim 推 */
    static LiftReach of(MaceAir.Lift l, Snapshot s, Snapshot.EnemyView e, HabitView h) {
        LiftReach r = switch (l) {
            case WIND_HEIGHT, WIND_MOVING -> wind(s, e, l == MaceAir.Lift.WIND_HEIGHT);
            case WIND_APPROACH -> wind(s, e, true);
            case RIPTIDE -> riptide(s, e);
            case ELYTRA -> elytra(s, e, h);
            case PEARL, PEARL_ANGLED -> null;
        };
        return r == null || r.height <= Ballistics.SMASH_MIN_FALL ? null : r;
    }

    private static LiftReach wind(Snapshot s, Snapshot.EnemyView e, boolean toward) {
        double d = Vec3.horizontalDistance(s.self.pos, e.pos);
        boolean walk = toward && d > WindLift.RUN_TO;
        Vec3 o = outward(s, e), from = walk ? s.self.pos.add(o.scale(WIND_CARRY)) : s.self.pos;
        Drop p = drop(s, e, from, new Vec3(walk ? o.x() * WIND_SPEED : 0, toward ? WIND_VY : MOVING_VY, walk ? o.z() * WIND_SPEED : 0), WIND_PREP);
        return new LiftReach(p.sure, Math.min(s.mace.headroom, toward ? WIND_APEX : MOVING_APEX) + s.self.pos.y() - e.pos.y(), WIND_PREP + p.fall);
    }

    private static LiftReach riptide(Snapshot s, Snapshot.EnemyView e) {
        int prep = RiptideLift.exposure(s);
        Vec3 goal = there(s, e, prep);
        double dist = Vec3.horizontalDistance(s.self.pos, goal), max = RiptideLift.range(s).hi();
        double up = RiptideLift.vertical(dist, max), along = Math.sqrt(1 - up * up) * s.mace.riptideStrength;
        double dx = (goal.x() - s.self.pos.x()) / Math.max(0.01, dist), dz = (goal.z() - s.self.pos.z()) / Math.max(0.01, dist);
        Drop p = drop(s, e, s.self.pos.add(new Vec3(0, Ballistics.RIPTIDE_GROUND_LIFT, 0)), new Vec3(dx * along, up * s.mace.riptideStrength, dz * along), prep);
        double rise = Ballistics.RIPTIDE_GROUND_LIFT + Ballistics.rise(up * s.mace.riptideStrength);
        return new LiftReach(p.sure, Math.min(s.mace.headroom, rise) + s.self.pos.y() - e.pos.y(), prep + p.fall);
    }

    /** 烟花够就追得上、拉得高；没有烟花时先看风弹跳落不落得到，落不到再滑过去 */
    private static LiftReach elytra(Snapshot s, Snapshot.EnemyView e, HabitView h) {
        double d = Vec3.horizontalDistance(s.self.pos, e.pos), dy = e.pos.y() - s.self.pos.y();
        double closing = ROCKET_SPEED - fleeing(s, e);
        if (closing < 0.2) return null;
        double fly = d / closing, far = Math.max(d, fly * ROCKET_SPEED);
        if (ElytraFlight.flight(s, h) >= 0 && Ballistics.glideReach(far, dy, s.inv.count(ItemIds.ROCKET), s.mace.fireworkFlight))
            return new LiftReach(1, Math.min(s.mace.headroom, ROCKET_HEIGHT), ROCKET_TICKS + fly);
        if (!WindLift.stocked(s)) return null;
        LiftReach drop = wind(s, e, true);
        if (drop.sure >= 1) return drop;
        return Ballistics.glideReach(far, dy - Math.min(s.mace.headroom, WIND_APEX), 0, 1)
                ? new LiftReach(1, GLIDE_HEIGHT, WIND_PREP + 28 + fly) : drop;
    }

    /** 升到 rise 格要的起跳速度 */
    private static double speedFor(double rise) {
        double lo = 0, hi = 4;
        for (int i = 0; i < 40; i++) {
            double m = (lo + hi) / 2;
            if (Ballistics.rise(m) < rise) lo = m;
            else hi = m;
        }
        return hi;
    }
}
