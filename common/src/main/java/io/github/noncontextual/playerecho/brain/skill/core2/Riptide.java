package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.mace.ContactSearch;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.skill.core2.Planner.Clock.Exposure;

/** One push, with separate landings for contact and a clean miss. */
final class Riptide {
    record Plan(Vec3 look, double contact, double smash, double fall, double taken, double gain) {
        int turn(Snapshot s) {
            double error = MaceKit.aimError(s, Ballistics.yawTo(Vec3.ZERO, look),
                    Ballistics.pitchTo(look.y(), look.horizontalLength()));
            return Ballistics.turnTicks(s.lift.flightTurnTicks, error);
        }
    }
    private record End(int at, double gap, double fall, Exposure exposed) {}

    private final Snapshot s;
    private final Planner.Clock clock;
    private final int slot, hold;
    private final double strength, floor, ceiling, earned;
    private final Vec3 start, drift;
    private final WeaponProfile weapon;
    private final Planner.Return base;
    private final Primitives.Jump jump;

    private Riptide(Snapshot s, Planner.Clock clock, int slot, int item, int hold, Planner.Return base, double earned) {
        this.s = s;
        this.clock = clock;
        this.slot = slot;
        this.hold = hold;
        this.base = base;
        this.earned = earned;
        strength = s.inv.uses[item].spin();
        weapon = item == slot ? s.inv.weapons[slot] : s.inv.otherWeapon;
        var me = s.self;
        jump = me.inWater || me.climbing || me.blind || me.vehicle ? null : Primitives.jump(s.mace.headroom);
        floor = DiveForecast.support(s);
        ceiling = s.mace.headroom >= MaceView.HEADROOM_OPEN ? Double.POSITIVE_INFINITY : me.pos.y() + s.mace.headroom;
        double h = me.pos.y() - floor;
        double left = Ballistics.heightAfter(h, me.vel.y(), hold);
        boolean ground = me.onGround || left == 0;
        double drag = ground ? DiveForecast.GROUND_DECAY : Ballistics.AIR_DRAG;
        double span = (1 - Math.pow(drag, hold)) / (1 - drag);
        start = Spin.start(new Vec3(me.pos.x() + span * me.vel.x(), floor + left,
                me.pos.z() + span * me.vel.z()), ground);
        double vy = me.vel.y();
        for (int i = 0; i < hold; i++) vy = Ballistics.nextFallVy(vy);
        drift = new Vec3(me.vel.x() * Math.pow(drag, hold), ground ? Ballistics.nextFallVy(0) : vy, me.vel.z() * Math.pow(drag, hold));
    }

    static Plan best(Snapshot s, Planner.Clock clock, int slot, int item, int hold, Planner.Return base, double earned) {
        if (!Double.isFinite(DiveForecast.support(s))) return null;
        return new Riptide(s, clock, slot, item, hold, base, earned).search();
    }

    private Plan search() {
        var t = s.target();
        // STOP_USE launches on the incoming look. Never price a turn on that tick.
        if (hold == 0) return fly(Ballistics.direction(s.self.yaw, s.self.pitch));
        var path = MaceKit.TargetPath.of(s, t);
        int arrival = (int) Math.ceil(Vec3.horizontalDistance(start, t.pos) / strength);
        path.advance(t.viewDelay + hold + arrival);
        Vec3 delta = path.feet().sub(start).sub(drift.scale(Ballistics.airDrift(arrival)));
        Vec3 forward = Ballistics.direction(Ballistics.yawTo(Vec3.ZERO, delta), 0);
        Plan best = fly(forward);
        Plan away = fly(forward.scale(-1));
        if (away != null && (best == null || away.gain > best.gain)) best = away;
        // Solve for the high arc too. Use the horizontal impulse left
        // after cancelling our drift. AirStrike can correct the residual.
        if (s.mace.mace >= 0) {
            Plan high = fly(arc());
            if (high != null && (best == null || high.gain > best.gain)) best = high;
        }
        return best;
    }

    private Vec3 arc() {
        var t = s.target();
        Vec3 look = new Vec3(0, 1, 0);
        int prior = -1;
        for (int i = 0; i < 4; i++) {
            int ticks = Ballistics.ticksToLand(start.y() - floor, drift.y() + strength * look.y());
            if (ticks <= 0 || ticks == prior) break;
            prior = ticks;
            var path = MaceKit.TargetPath.of(s, t);
            path.advance(t.viewDelay + hold + ticks);
            Vec3 v = path.feet().sub(start).scale(1 / Ballistics.airDrift(ticks)).sub(drift);
            double x = v.x() / strength, z = v.z() / strength;
            double h = Math.hypot(x, z);
            if (h >= 1) return new Vec3(x / h, 0, z / h);
            look = new Vec3(x, Math.sqrt(1 - h * h), z);
        }
        return look;
    }

    private record Smash(double chance, double damage, int at) {
        static final Smash NONE = new Smash(0, 0, -1);
    }

    static double unguarded(Snapshot.EnemyView target, int notice) {
        if (!target.carriesGuard || notice < target.viewDelay + Mechanics.SHIELD_DELAY) return 1;
        return 1 - target.shieldHolds();
    }

    private Smash smash(Vec3 look, End end) {
        if (s.mace.mace < 0 || end.at - hold <= Spin.TICKS || end.fall <= Ballistics.SMASH_MIN_FALL)
            return Smash.NONE;
        var t = s.target();
        var pass = ContactSearch.closest(s, t, start, Spin.push(drift, look, strength), 0,
                hold, s.predictTier, true, false, Spin.TICKS, end.at - hold, ceiling);
        if (pass.tick() < Spin.TICKS || pass.sure() <= 0) return Smash.NONE;
        int at = hold + pass.tick();
        int notice = s.self.usingItem ? s.self.useTicks + at : at;
        double chance = pass.sure() * unguarded(t, notice);
        double damage = s.mace.smashAt(s.self, t, pass.descent(), at, true, hold + 1);
        return new Smash(chance, damage, at);
    }

    private Plan fly(Vec3 look) {
        var t = s.target();
        Vec3 pos = start, v = Spin.push(drift, look, strength);
        double fall = Spin.fall(s.self.fallDistance, start.y() - s.self.pos.y(), s.self.inWater);
        Exposure exposure = clock.new Exposure(hold);
        var target = MaceKit.TargetPath.of(s, t);
        double probability = 0, contact = 0;
        int hitAt = -1;
        End bounce = null, miss = null;
        boolean grounded = false;
        double landedFall = 0;
        for (int k = 1; k <= 3 * Planner.WINDOW; k++) {
            int at = hold + k;
            target.advance(t.viewDelay + at);
            Vec3 feet = target.feet(), next = move(pos, v);
            double gap = gap(next, feet);
            exposure.pass(at, gap);
            // The server attack precedes fall bookkeeping for this step.
            // In particular the upward move off the floor is not a crit.
            double beforeMove = fall;
            fall = Spin.fall(fall, next.y() - pos.y(), false);
            if (grounded) {
                v = new Vec3(v.x() * DiveForecast.GROUND_DECAY, 0, v.z() * DiveForecast.GROUND_DECAY);
            } else v = drag(next, v);
            if (k <= Spin.TICKS) {
                double d = Spin.miss(pos, next, feet, t.height());
                // A distribution with an infinite tail cannot make a body
                // cross more than its observed momentum plus running speed.
                double possible = Math.max(Primitives.RUN, t.lead().horizontalLength()) * (t.viewDelay + at);
                if (Double.isFinite(d) && d <= Spin.WIDTH + possible) {
                    double spread = Foresight.drift(t, hold) * (t.viewDelay + at);
                    double p = Foresight.odds(Spin.WIDTH, d, spread);
                    if (p > probability) {
                        probability = p;
                        hitAt = at;
                        contact = damage(at, next.y() <= floor ? 0 : beforeMove, next, feet);
                        bounce = land(next, Spin.rebound(v), fall, at, clock.new Exposure(exposure));
                    }
                }
            }
            pos = next;
            if (pos.y() <= floor && v.y() <= 0) {
                if (!grounded) landedFall = fall;
                grounded = true;
                // Landing does not stop spin. Follow the slide until the
                // reflex can reach him or ground control overtakes inertia.
                if (k >= Spin.TICKS || gap <= DiveForecast.REACH || v.horizontalLength() <= Primitives.RUN_V) {
                    miss = new End(at, gap, landedFall, exposure);
                    break;
                }
            }
        }
        if (miss == null) return null;
        if (bounce == null) bounce = miss;
        int window = Math.max(Planner.WINDOW, 1 + Math.max(miss.at, bounce.at));
        double p = probability;
        // Touch ends the spin and reverses velocity. Only the untouched
        // branch can follow the planned arc. A successful smash clears fall.
        var smash = smash(look, miss);
        double success = (1 - p) * smash.chance;
        double failed = (1 - p) * (1 - smash.chance);
        double dealt = p * (contact + melee(bounce, hitAt, window)) + failed * melee(miss, -1, window);
        if (success > 0) dealt += success * (smash.damage + melee(miss, smash.at, window));
        double hurt = p * taken(bounce, window) + (1 - p) * taken(miss, window);
        double cost = p * fallCost(bounce) + failed * fallCost(miss);
        double gain = dealt * clock.survive(s, hold) - hurt - cost - clock.groundNet(s, base, window, earned, jump);
        return new Plan(look, p * contact, success * smash.damage, cost, hurt, gain);
    }

    private double damage(int at, double fall, Vec3 pos, Vec3 feet) {
        var t = s.target();
        if (at < t.hurtTime - t.viewDelay || ShieldFront.guarded(s, t, at, pos.x()-feet.x(), pos.z()-feet.z())) return 0;
        double q = s.self.attackProgress + at / s.self.attackPerTick;
        if (slot != s.inv.selected && s.inv.weapons[slot] != null) q = (at - .5) / s.inv.weapons[slot].cooldown();
        boolean crit = fall > 0 && !s.self.inWater && !s.self.blind && !s.self.climbing;
        double raw = Spin.raw(Math.min(1, q), weapon == null ? 0 : weapon.traits().enchant(), crit);
        return t.meleeTaken(raw, 0) * unguarded(t, at + (s.self.usingItem ? s.self.useTicks : 0));
    }

    private double melee(End end, int hitAt, int window) {
        return earned * clock.exchange(s, slot, end.at, -1, window, end.gap, hitAt, jump).dealt();
    }

    private double taken(End end, int window) {
        return end.exposed.through(end.at, end.gap, window);
    }

    private double fallCost(End end) {
        return Ballistics.protectedFallDamage(end.fall, s.mace.protection);
    }

    private double gap(Vec3 pos, Vec3 feet) {
        double dy = Math.max(0, Math.max(pos.y() - feet.y() - DiveForecast.HEIGHT, feet.y() - pos.y() - s.target().height()));
        return Math.hypot(Math.max(0, Vec3.horizontalDistance(pos, feet) - Ballistics.BODY_HALF_WIDTH), dy);
    }

    private Vec3 move(Vec3 p, Vec3 v) {
        return new Vec3(p.x() + v.x(), Math.clamp(p.y() + v.y(), floor, ceiling), p.z() + v.z());
    }

    private Vec3 drag(Vec3 pos, Vec3 v) {
        return new Vec3(v.x() * Ballistics.AIR_DRAG, Ballistics.nextFallVy(pos.y() == ceiling ? 0 : v.y()),
                v.z() * Ballistics.AIR_DRAG);
    }

    private End land(Vec3 pos, Vec3 v, double fall, int at, Exposure exposed) {
        var t = s.target();
        var target = MaceKit.TargetPath.of(s, t);
        target.advance(t.viewDelay + at);
        while (pos.y() > floor || v.y() > 0) {
            var next = move(pos, v);
            fall = Spin.fall(fall, next.y() - pos.y(), false);
            pos = next;
            v = drag(pos, v);
            target.advance(t.viewDelay + ++at);
            exposed.pass(at, gap(pos, target.feet()));
        }
        return new End(at, gap(pos, target.feet()), fall, exposed);
    }
}
