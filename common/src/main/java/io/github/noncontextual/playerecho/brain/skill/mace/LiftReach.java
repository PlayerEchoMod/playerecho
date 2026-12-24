package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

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
    private static final double ROCKET_TICKS = 45, ROCKET_HEIGHT = 20;
    static final double ROCKET_SPEED = 1.6;
    /** 没有烟花、滑过去换甲时离对手多高 */
    private static final double GLIDE_HEIGHT = 3.6;

    static double pearlUtility(Snapshot s, PearlWindAim.Plan p) {
        if (p == null) return 0;
        int prep = PearlWindAim.preparation(s, p);
        double risk = NeedValue.exposureCost(s, prep + p.meet().tick(), 0);
        return pearlUtility(s, p, prep, risk);
    }

    static double pearlUtility(Snapshot s, PearlWindAim.Plan p, int prep, double risk) {
        return smashUtility(s, p.sure(), p.height(), prep + p.ticks(), pearlCost(s) + risk);
    }

    static double pearlCost(Snapshot s) {
        return NeedValue.cost(s, ItemIds.PEARL) + NeedValue.cost(s, ItemIds.WIND);
    }

    /** 适合度 1 = 每 40 tick 打出这么多伤害 */
    static final double WORTH = 25;

    /** 砸得到的概率 × 从多高砸 ÷ 用多久 − 东西值多少：几种拉升同一把尺，去哪儿用哪种由它分出来 */
    static double smashUtility(Snapshot s, double sure, double height, double ticks, double cost) {
        double smash = Ballistics.MACE_ATTACK + Ballistics.maceBonus(height, s.mace.density);
        return Math.max(0, (sure * smash * (NeedValue.H / ticks) - cost) / WORTH);
    }

    /** 落得到人的概率、落到对手身高要几 tick */
    record Drop(double sure, int fall, double targetY) {}

    /** 从 at、速度 vel 自由落到对手身高；before = 起手到此刻的 tick */
    static Drop drop(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 vel, double before) {
        boolean glide = s.self.gliding;
        Vec3 v = vel;
        int fall = 0;
        // SPAR10
        double targetY = e.pos.y();
        boolean projected = e.onGround;
        for (; fall < 60; fall++) {
            if (v.y() < 0) {
                if (!projected) {
                    targetY = MaceKit.ahead(s, e, MaceKit.horizon(s, before + fall)).y();
                    double floor = e == s.target() && Double.isFinite(s.mace.targetGroundY) ? s.mace.targetGroundY : s.mace.groundY;
                    if (Double.isFinite(floor)) targetY = Math.max(targetY, Math.min(e.pos.y(), floor));
                    projected = true;
                }
                if (at.y() <= targetY + 3) break;
            }
            at = at.add(v);
            v = glide ? new Vec3(v.x() * 0.97, v.y(), v.z() * 0.97) : new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            if (glide && fall > 15) break;
        }
        double miss = Vec3.horizontalDistance(at, there(s, e, before + fall)) - Ballistics.airSteer(fall, true) - AirLunge.reach(s, fall);
        return new Drop(miss <= 1.5 ? 1 : Math.max(glide ? 0.5 : 0.02, 1 - (miss - 1.5) / 2), fall, targetY);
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
            case WIND_HEIGHT, WIND_MOVING, WIND_APPROACH -> wind(s, e, l);
            case RIPTIDE -> riptide(s, e);
            case ELYTRA -> elytra(s, e, h);
            case PEARL, PEARL_ANGLED -> null;
        };
        return r == null || r.height <= Ballistics.SMASH_MIN_FALL ? null : r;
    }

    // SPAR9
    private static final double APPROACH_SPEED = 1.9 / Ballistics.airDrift(10);
    private static final double MOVING_SPEED = 3.3 / Ballistics.airDrift(10);

    private static LiftReach wind(Snapshot s, Snapshot.EnemyView e, MaceAir.Lift lift) {
        double d = Vec3.horizontalDistance(s.self.pos, e.pos);
        Vec3 o = outward(s, e);
        boolean moving = lift == MaceAir.Lift.WIND_MOVING;
        boolean run = lift == MaceAir.Lift.WIND_HEIGHT && d > WindLift.RUN_TO;
        Vec3 from = run ? s.self.pos.add(o.scale(WIND_CARRY)) : s.self.pos;
        Drop p;
        if (moving) {
            double angle = Math.toRadians(WindLift.movingAngle(d));
            Vec3 forward = o.scale(MOVING_SPEED * Math.cos(angle)).add(new Vec3(0, MOVING_VY, 0));
            Vec3 side = new Vec3(-o.z(), 0, o.x()).scale(MOVING_SPEED * Math.sin(angle));
            Drop left = drop(s, e, from, forward.add(side), WIND_PREP);
            Drop right = drop(s, e, from, forward.sub(side), WIND_PREP);
            p = new Drop((left.sure + right.sure) / 2, left.fall, left.targetY);
        } else {
            double speed = lift == MaceAir.Lift.WIND_APPROACH ? APPROACH_SPEED : run ? WIND_SPEED : 0;
            p = drop(s, e, from, new Vec3(o.x() * speed, WIND_VY, o.z() * speed), WIND_PREP);
        }
        double height = Math.min(s.mace.headroom, moving ? MOVING_APEX : WIND_APEX) + s.self.pos.y() - p.targetY;
        return new LiftReach(p.sure, height, WIND_PREP + p.fall);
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
        LiftReach drop = wind(s, e, MaceAir.Lift.WIND_HEIGHT);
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
