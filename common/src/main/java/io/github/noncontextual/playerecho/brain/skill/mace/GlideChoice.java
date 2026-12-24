package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.TravelGlide;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

/** MACE §4.6 GLIDE1223 */
enum GlideChoice {
    KEEP, DIVE, CLIMB;

    static boolean available(Snapshot s, HabitView h) {
        return MaceDive.netReady(s, h) && MaceKit.tier(h, "glide") >= 2
                && s.need != Need.AVOID && s.need != Need.HEAL && ElytraFlight.diveLands(s)
                && h.required("glideSmash.use") > 0;
    }

    static GlideChoice choose(Snapshot s, HabitView h) {
        if (!available(s, h)) return KEEP;
        var scores = flight(s, h, h.required("glideSmash.use"), s.self.fireworkBoostLeft);
        double keep = (1 - h.required("glideSmash.use")) * WallRisk.ground(s);
        double dive = scores.dive.net(), climb = scores.climbValue();
        if (Math.max(dive, climb) <= keep) return KEEP;
        return dive >= climb ? DIVE : CLIMB;
    }

    // SPAR11
    record Offer(double gain, double exposure) {
        static final Offer NONE = new Offer(Double.NEGATIVE_INFINITY, 0);
        double cost(double danger) { return Math.max(danger, exposure) - gain; }
        double net() { return -cost(0); }
    }

    record Climb(Offer offer, double yaw, double pitch, int turn) {}
    record Scores(Offer dive, Climb climb) {
        double climbValue() { return climb == null ? Double.NEGATIVE_INFINITY : climb.offer.net(); }
    }

    static Scores flight(Snapshot s, HabitView h, double weight, int boostLeft) {
        var t = s.target();
        var me = s.self;
        Vec3 to = t.eye.sub(me.eye);
        double angle = MaceKit.aimError(s, Ballistics.yawTo(to.x(), to.z()),
                Ballistics.pitchTo(to.x(), to.y(), to.z()));
        int turn = TravelGlide.turn(s.lift.flightTurnTicks, 1, angle);
        Vec3 target = LiftReach.there(s, t, turn);
        Vec3 after = me.pos.add(me.vel.scale(turn));
        double flat = Math.max(0, Vec3.horizontalDistance(after, target) - DivePlan.REACH);
        double above = after.y() - target.y();
        double incoming = NeedValue.rate(s);
        double speed = Math.max(me.vel.horizontalLength(), Math.sqrt(2 * Ballistics.GLIDE_GRAVITY * Math.max(0, above)));
        Offer dive = Offer.NONE;
        if (above > Ballistics.SMASH_MIN_FALL) {
            double time = turn + Math.max(flat / speed, Ballistics.ticksToLand(above, me.vel.y()));
            double sure = contact(s, after, speed * (time - turn), time);
            dive = value(s, weight * sure, above, time, incoming, WallRisk.cost(s) * WallRisk.aversion(h), time);
        }

        if (!me.gliding) return new Scores(dive, null);
        return new Scores(dive, climb(s, h, weight, boostLeft, incoming, 0));
    }

    // SPAR14
    static Scores airborne(Snapshot s, HabitView h) {
        var m = s.mace;
        var drop = falling(s);
        if (!m.elytraUsable || (m.wearingElytra ? m.chestHotbar : m.elytraHotbar) < 0
                || MaceKit.tier(h, "glide") < 1 || MaceKit.tier(h, "armorSwap") < 1
                || !ElytraFlight.canBoost(s, h)) return new Scores(drop, null);
        int open = Math.max(ElytraTiming.ticksToApex(s.self.vel.y()), m.wearingElytra ? 0 : 1) + ElytraTiming.OPEN_TICKS;
        double floor = m.height(s.self.pos.y());
        if (!Double.isFinite(floor))
            return new Scores(drop, null);
        return new Scores(drop, climb(s, h, 1, 0, NeedValue.rate(s), open));
    }

    private static Climb climb(Snapshot s, HabitView h, double weight, int boostLeft, double incoming, int open) {
        var me = s.self;
        boolean fresh = ElytraFlight.canBoost(s, h) && !me.glideStalled;
        if (boostLeft <= 0 && !fresh) return null;
        Vec3 goal = ElytraTiming.predicted(s, ElytraFlight.CLIMB_AHEAD);
        double yaw = Ballistics.yawTo(goal.x() - me.pos.x(), goal.z() - me.pos.z());
        double pitch = ElytraFlight.climbPitch(s, goal);
        int turn = open + TravelGlide.turn(s.lift.flightTurnTicks, 1, MaceKit.aimError(s, yaw, pitch));
        double remaining = Math.max(0, boostLeft - turn);
        double want = Math.min(s.mace.headroom, ElytraFlight.rise(s, h));
        double duration = fresh ? Ballistics.fireworkLifeMean(s.mace.fireworkFlight) : 0;
        double speed = -Math.sin(Math.toRadians(pitch)) * LiftReach.ROCKET_SPEED;
        double rise = Math.min(want, (remaining + duration) * speed);
        if (rise <= 0) return null;
        Vec3 after = me.pos.add(me.vel.scale(turn));
        if (open > 0) {
            double floor = s.mace.height(me.pos.y());
            double y = Ballistics.heightAfter(floor, me.vel.y(), turn);
            if (y <= 0) return null;
            after = new Vec3(after.x(), me.pos.y() + y - floor, after.z());
        }
        double up = rise / speed;
        Vec3 target = LiftReach.there(s, s.target(), turn + up);
        double height = after.y() + rise - target.y();
        if (height <= Ballistics.SMASH_MIN_FALL) return null;
        double flat = Math.max(0, Vec3.horizontalDistance(after, target) - DivePlan.REACH);
        double time = turn + Math.max(up, Math.hypot(flat, rise) / LiftReach.ROCKET_SPEED) + Ballistics.ticksToLand(height, 0);
        double sure = contact(s, after, LiftReach.ROCKET_SPEED * (time - turn), time);
        double cost = up <= remaining ? 0 : NeedValue.cost(s, ItemIds.ROCKET);
        return new Climb(value(s, weight * sure, height, time, incoming, cost, turn + 1), yaw, pitch, turn);
    }

    static Offer falling(Snapshot s) {
        var t = s.target();
        if (t == null || !t.visible) return Offer.NONE;
        if (t.inReach && t.crosshair && !s.self.gliding && s.self.vel.y() < 0 && s.self.fallDistance > Ballistics.SMASH_MIN_FALL)
            return value(s, 1, s.self.fallDistance, 0, 0, 0, 0);
        var drop = LiftReach.drop(s, t, s.self.pos, s.self.vel, 0);
        double height = s.self.fallDistance + s.self.pos.y() - drop.targetY();
        if (height <= Ballistics.SMASH_MIN_FALL) return Offer.NONE;
        return value(s, drop.sure(), height, Math.max(1, drop.fall()), NeedValue.rate(s), 0, drop.fall());
    }

    static Offer pearl(Snapshot s, PearlWindAim.Plan p) {
        int prep = PearlWindAim.preparation(s, p);
        return value(s, p.sure(), p.height(), prep + p.ticks(), NeedValue.rate(s), LiftReach.pearlCost(s), prep + p.meet().tick());
    }

    private static double contact(Snapshot s, Vec3 from, double travel, double ticks) {
        var at = LiftReach.there(s, s.target(), ticks);
        double miss = Math.max(0, Vec3.horizontalDistance(from, at) - travel - DivePlan.REACH);
        return DivePlan.REACH / (DivePlan.REACH + miss);
    }

    private static Offer value(Snapshot s, double weight, double height, double ticks, double incoming, double cost, double committed) {
        double exposure = Math.min(NeedValue.H, committed);
        double risk = NeedValue.exposureCost(s, exposure, incoming * exposure);
        double pressure = s.target() != null && s.target().eating ? WallRisk.ground(s) * Math.max(0, 1 - ticks / HealingFood.EAT_TICKS) : 0;
        double detour = s.need == Need.FIGHT ? 0 : WallRisk.ground(s) * ticks / (NeedValue.H + ticks);
        return new Offer(weight * WallRisk.smash(s.mace, height) * NeedValue.H / (NeedValue.H + ticks)
                + weight * pressure - cost - detour, risk);
    }
}
