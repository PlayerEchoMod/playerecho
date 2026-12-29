package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.MaceCounter;
import io.github.noncontextual.playerecho.brain.skill.flight.FlightActions;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/**
 * 各种拉升去不去得了对手那里（REACH1218）：从起手推到砸下来，给出砸得到的概率、从多高砸、一共几 tick。
 * 风弹跳、激流、烟花和珍珠风弹用同一套落点判断，选哪种由这三个数定。
 */
record LiftReach(double sure, double height, double ticks, String spent, int delay, Vec3 from, Vec3 impulse, Vec3 other) {
    MaceCounter.Rise rise() {
        return impulse == null ? null : MaceCounter.Rise.impulse(delay, from, impulse, other);
    }

    double value(Snapshot s, double chance) {
        return value(s, chance, s.threats.isEmpty() ? null : rise());
    }

    double value(Snapshot s, double chance, MaceCounter.Rise rise) {
        return NeedValue.aloft(s, Math.min(1, chance * sure), s.mace.smash(s.target(), height), delay, ticks, rise) - NeedValue.cost(s, spent);
    }

    /** 不算正朝我砸来的那一锤，给防锤比招用 */
    double apart(Snapshot s, double chance) {
        return NeedValue.aloftApart(s, Math.min(1, chance * sure), s.mace.smash(s.target(), height), delay, ticks) - NeedValue.cost(s, spent);
    }

    /** 珍珠这一发砸得到的可能，算上他自己也会起飞 */
    static double sure(Snapshot s, PearlWindAim.Plan p) {
        var t = s.target();
        return t == null ? p.sure() : p.sure() * (1 - Foresight.climbs(t, p.height() - Ballistics.SMASH_MIN_FALL, PearlWindAim.preparation(s, p) + p.ticks()));
    }

    static double apart(Snapshot s, PearlWindAim.Plan p, double chance) {
        int prep = PearlWindAim.preparation(s, p);
        return NeedValue.aloftApart(s, Math.min(1, chance * sure(s, p)), s.mace.smash(s.target(), p.height()), prep + p.meet().tick(), prep + p.ticks()) - pearlCost(s);
    }

    static MaceCounter.Rise rise(Snapshot s, PearlWindAim.Plan plan) {
        int at = PearlWindAim.liftTicks(s, plan);
        return new MaceCounter.Rise(Integer.MAX_VALUE, (m, late) -> m.arrive(late + at, plan.meet().beforeImpact(), false), null);
    }

    static double value(Snapshot s, PearlWindAim.Plan p, double chance) {
        if (p == null) return Double.NaN;
        int prep = PearlWindAim.preparation(s, p);
        return NeedValue.aloft(s, Math.min(1, chance * sure(s, p)), s.mace.smash(s.target(), p.height()), prep + p.meet().tick(), prep + p.ticks(), s.threats.isEmpty() ? null : rise(s, p)) - pearlCost(s);
    }

    /** 低头准备时朝对手走的那一段，和离地那一刻朝对手的速度（格、格 / tick） */
    private static final double WIND_CARRY = 1, WIND_SPEED = 0.15;
    /** 跑着扔：爆炸落在身后，只升这么高 */
    private static final double MOVING_APEX = 5.6;
    static final double MOVING_VY = Ballistics.speedFor(MOVING_APEX);

    /** 烟花：地面起飞到砸下来的固定部分，每 tick 走多远；拉到多高看这名兵的 dive.cruiseAbove */
    static final int WIND_AIR = Ballistics.ticksToLand(Ballistics.WIND_VY, Ballistics.nextFallVy(Ballistics.WIND_VY)) + 1;

    private static final double ROCKET_TICKS = 45;
    static final double ROCKET_SPEED = 1.6;

    static double pearlCost(Snapshot s) {
        // GROUP1226
        return NeedValue.cost(s, ItemIds.PEARL) + NeedValue.cost(s, ItemIds.WIND) + TravelPearl.damage(s);
    }

    /** 适合度 1 = 比留在地上多打掉这么多血 */
    static final double WORTH = 14;

    // CHOICE1227
    record Drop(double sure, int fall, double descent) {}

    static Drop drop(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 vel, double before) {
        var hit = ContactSearch.closest(s, e, at, vel, before == 0 ? s.self.fallDistance : 0, before,
                3, true, true, Ballistics.MAX_DIVE);
        return new Drop(hit.sure(), hit.tick() < 0 ? Ballistics.MAX_DIVE : hit.tick(), hit.descent());
    }

    private static final int[] GLIDE = {0, 15, 30, 45, 60, 75};

    static Drop glide(Snapshot s, Snapshot.EnemyView e, HabitView h, Vec3 at, Vec3 vel, int before, int open) {
        double rise = Math.max(0, -Ballistics.fallen(vel.y(), ElytraTiming.ticksToApex(vel.y())));
        double sunk = Ballistics.fallen(vel.y(), open), vy = vel.y();
        for (int i = 0; i < open; i++) vy = Ballistics.nextFallVy(vy);
        double far = Ballistics.airDrift(open), slow = Ballistics.airDecay(open);
        var from = new Vec3(at.x() + vel.x() * far, at.y() - sunk, at.z() + vel.z() * far);
        return glide(s, e, from, new Vec3(vel.x() * slow, vy, vel.z() * slow), rise + sunk, before + open,
                ElytraTiming.critLead(2, MaceKit.tier(h, "maceSmash"), MaceKit.tier(h, "quickSwap")));
    }

    private static Drop glide(Snapshot s, Snapshot.EnemyView e, Vec3 at, Vec3 vel, double fallen, int before, int swap) {
        int last = Ballistics.MAX_DIVE;
        double[] tx = new double[last + 1], ty = new double[last + 1], tz = new double[last + 1];
        var path = MaceKit.TargetPath.of(s, e);
        double lag = before + e.displayDelay();
        for (int k = 0; k <= last; k++) {
            path.advance(lag + k);
            tx[k] = path.x();
            ty[k] = path.y();
            tz[k] = path.z();
        }
        double floor = DiveForecast.support(s), tall = e.height();
        double carry = Ballistics.airDrift(swap), steer = DivePlan.STEER_USE * Ballistics.airSteer(swap, false);
        double sink = Ballistics.fallen(0, swap), keep = Ballistics.fallen(-1, swap) - sink;
        double worth = 0, drift = Foresight.drift(e);
        Drop best = new Drop(0, last, 0);
        double[] v = new double[3];
        for (int pitch : GLIDE) {
            double x = at.x(), y = at.y(), z = at.z(), fall = fallen, yaw = s.self.yaw;
            v[0] = vel.x();
            v[1] = vel.y();
            v[2] = vel.z();
            for (int k = 1; k + swap <= last; k++) {
                yaw += Math.clamp(Angles.signedDiff(Ballistics.yawTo(tx[k] - x, tz[k] - z), yaw), -DivePlan.YAW_RATE, DivePlan.YAW_RATE);
                Ballistics.glideStep(v, yaw, pitch);
                x += v[0];
                y += v[1];
                z += v[2];
                if (y <= floor) break;
                fall = v[1] > Ballistics.GLIDE_SAFE_VY ? Math.min(1, fall - Math.min(0, v[1])) : fall - v[1];
                double down = sink - v[1] * keep;
                if (v[1] > 0 || y - down <= floor || fall + down <= DiveForecast.MIN_FALL) continue;
                int hit = k + swap;
                double eye = y - down + DiveForecast.EYE;
                double sure = Foresight.melee(x + v[0] * carry - tx[hit], z + v[2] * carry - tz[hit],
                        Math.max(ty[hit] - eye, eye - ty[hit] - tall), steer, drift * (lag + hit));
                if (sure <= 0) continue;
                double value = sure * s.mace.smash(e, fall + down) * NeedValue.H / (NeedValue.H + before + hit);
                if (value <= worth) continue;
                worth = value;
                best = new Drop(sure, hit, fall + down);
            }
        }
        return best;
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
    static double fleeing(Snapshot s, Snapshot.EnemyView e) {
        double dx = e.pos.x() - s.self.pos.x(), dz = e.pos.z() - s.self.pos.z();
        Vec3 run = e.lead();
        return (run.x() * dx + run.z() * dz) / Math.max(0.01, Math.hypot(dx, dz));
    }

    /** 这一种去不了时返回 null；珍珠风弹由 PearlWindAim 推 */
    static LiftReach of(MaceAir.Lift l, Snapshot s, Snapshot.EnemyView e, HabitView h) {
        LiftReach r = switch (l.source) {
            case WIND -> wind(s, e, l.wind);
            case RIPTIDE -> riptide(s, e);
            case ELYTRA -> elytra(s, e, h);
            case PEARL -> null;
        };
        if (r == null || r.height <= Ballistics.SMASH_MIN_FALL) return null;
        double gone = Foresight.climbs(e, r.height - Ballistics.SMASH_MIN_FALL, r.ticks);
        return gone == 0 ? r : new LiftReach(r.sure * (1 - gone), r.height, r.ticks, r.spent, r.delay, r.from, r.impulse, r.other);
    }

    // SPAR9
    private static final double APPROACH_SPEED = 1.9 / Ballistics.airDrift(10);
    private static final double MOVING_SPEED = 3.3 / Ballistics.airDrift(10);

    private static LiftReach wind(Snapshot s, Snapshot.EnemyView e, WindLift.Use use) {
        double d = Vec3.horizontalDistance(s.self.pos, e.pos);
        Vec3 o = outward(s, e);
        boolean moving = use == WindLift.Use.MOVING;
        boolean run = use == WindLift.Use.HEIGHT && d > WindLift.RUN_TO;
        Vec3 from = run ? s.self.pos.add(o.scale(WIND_CARRY)) : s.self.pos;
        Drop p;
        Vec3 first, second = null;
        if (moving) {
            double angle = Math.toRadians(WindLift.movingAngle(d));
            Vec3 forward = o.scale(MOVING_SPEED * Math.cos(angle)).add(new Vec3(0, MOVING_VY, 0));
            Vec3 side = new Vec3(-o.z(), 0, o.x()).scale(MOVING_SPEED * Math.sin(angle));
            first = forward.add(side);
            second = forward.sub(side);
            Drop left = drop(s, e, from, first, Ballistics.WIND_PREP);
            Drop right = drop(s, e, from, second, Ballistics.WIND_PREP);
            p = new Drop((left.sure + right.sure) / 2, left.fall, left.descent);
        } else {
            double speed = use == WindLift.Use.APPROACH ? APPROACH_SPEED : run ? WIND_SPEED : 0;
            first = new Vec3(o.x() * speed, Ballistics.WIND_VY, o.z() * speed);
            p = drop(s, e, from, first, Ballistics.WIND_PREP);
        }
        return new LiftReach(p.sure, p.descent, Ballistics.WIND_PREP + p.fall, ItemIds.WIND, Ballistics.WIND_PREP, from, first, second);
    }

    private static LiftReach riptide(Snapshot s, Snapshot.EnemyView e) {
        int prep = RiptideLift.exposure(s);
        Vec3 goal = there(s, e, prep);
        double dist = Vec3.horizontalDistance(s.self.pos, goal), max = RiptideLift.range(s).hi();
        double up = RiptideLift.vertical(dist, max), along = Math.sqrt(1 - up * up) * s.mace.riptideStrength;
        double dx = (goal.x() - s.self.pos.x()) / Math.max(0.01, dist), dz = (goal.z() - s.self.pos.z()) / Math.max(0.01, dist);
        var at = s.self.pos.add(new Vec3(0, Ballistics.RIPTIDE_GROUND_LIFT, 0));
        var impulse = new Vec3(dx * along, up * s.mace.riptideStrength, dz * along);
        Drop p = drop(s, e, at, impulse, prep);
        return new LiftReach(p.sure, p.descent, prep + p.fall, null, prep, at, impulse, null);
    }

    /** 烟花够就追得上、拉得高；没有烟花时先看风弹跳落不落得到，落不到再滑过去 */
    private static LiftReach elytra(Snapshot s, Snapshot.EnemyView e, HabitView h) {
        double d = Vec3.horizontalDistance(s.self.pos, e.pos), dy = e.pos.y() - s.self.pos.y();
        double closing = ROCKET_SPEED - fleeing(s, e);
        if (closing < 0.2) return null;
        double fly = d / closing, far = Math.max(d, fly * ROCKET_SPEED);
        if (ElytraFlight.flight(s, h) >= 0 && Ballistics.glideReach(far, dy, s.inv.count(ItemIds.ROCKET), s.mace.fireworkFlight)) {
            var site = ElytraFlight.site(s, h);
            if (!site.ok()) return null;
            double ticks = site.ticks() + ROCKET_TICKS + fly, fall = Math.min(site.walk() == null ? s.mace.headroom : Double.POSITIVE_INFINITY, ElytraFlight.rise(s, h)) - dy;
            // 走去起飞格、穿翅膀、跳起、展开这几 tick 人还在地上，照样挨打
            int ground = (int) Math.min(ticks, (site.walk() == null ? 0 : site.ticks()) + FlightActions.ticks(s, FlightActions.Goal.GLIDE));
            double blind = fall <= 0 ? 0 : Math.min(Ballistics.ticksToLand(fall, 0), DivePlan.FALL_TICKS);
            double sure = fall <= 0 ? 0 : Foresight.odds(DiveForecast.REACH, 0, Foresight.drift(e, ticks - blind) * blind);
            return new LiftReach(sure, fall, ticks, ItemIds.ROCKET, ground, null, null, null);
        }
        if (!WindLift.stocked(s)) return null;
        LiftReach drop = wind(s, e, WindLift.Use.HEIGHT);
        int open = ElytraTiming.ticksToApex(Ballistics.WIND_VY) + ElytraTiming.OPEN_TICKS;
        Drop p = glide(s, e, h, drop.from, drop.impulse, Ballistics.WIND_PREP, open);
        var soar = new LiftReach(p.sure, p.descent, Ballistics.WIND_PREP + open + p.fall, ItemIds.WIND, drop.delay, drop.from, drop.impulse, null);
        return soar.value(s, 1) > drop.value(s, 1) ? soar : drop;
    }
}
