package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.MotionPath;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeightedChoice;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitCentre;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.Skill;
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
        var scores = flight(s, h, 1, s.self.fireworkBoostLeft);
        double dive = scores.dive.net(), climb = scores.climbValue();
        if (Math.max(dive, climb) <= dislike(h, "glideSmash.use")) return KEEP;
        return dive >= climb ? DIVE : CLIMB;
    }

    /** 不顺手的使用代价（WeightedChoice.prefCost） */
    private static double dislike(HabitView h, String habit) {
        return WeightedChoice.prefCost(h.required(habit), new HabitCentre(h).required(habit), NeedLayer.Table.get().prefCost());
    }

    // SPAR11
    record Offer(double gain, double exposure) {
        static final Offer NONE = new Offer(Double.NEGATIVE_INFINITY, 0);
        double cost(double danger) { return Math.max(danger, exposure) - gain; }
        double net() { return -cost(0); }
    }

    // IGNITE1228. A climb using only the current tail has no new stack to spend.
    record Climb(Offer offer, double yaw, double pitch, int turn, int flight, int open, int aimTicks, int tail, int liftedAt) {
        // THRUST1228
        MotionPath project(Snapshot s, MotionPath path) {
            var me = s.self;
            double angle = MaceKit.aimError(s, yaw, pitch), dyaw = Angles.signedDiff(yaw, me.yaw);
            var aim = Ballistics.direction(yaw, pitch);
            double roof = ElytraTiming.glideCeiling(s);
            path.reset().until(open).climb(aim, tail, roof);
            int first = flight < 0 ? Integer.MAX_VALUE : turn;
            int end = Math.min(path.length() - 1, Math.min(liftedAt, Math.max(open + aimTicks, flight < 0 ? 0 : first)));
            for (int t = open + 1; t <= end; t++) {
                double u = progress(s, angle, aimTicks, t - open);
                var look = u == 1 ? aim : Ballistics.direction(me.yaw + dyaw * u, me.pitch + (pitch - me.pitch) * u);
                if (t == first) path.boost(look);
                path.turn(look).until(t);
            }
            path.turn(aim).until(liftedAt);
            if (liftedAt < path.length() && s.mace.chestHotbar >= 0)
                path.fold(ElytraTiming.chestCeiling(roof, path.y(liftedAt)));
            return path;
        }

        boolean request(long remaining) {
            return flight >= 0 && remaining >= Ballistics.THRUST_DELAY;
        }
    }
    record Scores(Offer dive, Climb climb) {
        double climbValue() { return climb == null ? Double.NEGATIVE_INFINITY : climb.offer.net(); }
    }

    static Scores flight(Snapshot s, HabitView h, double weight, int boostLeft) {
        return flight(s, h, weight, boostLeft, null);
    }

    // DIVE1228
    static Scores flight(Snapshot s, HabitView h, double weight, int boostLeft, DivePlan.Touch touch) {
        return flight(s, h, weight, boostLeft, touch, 0);
    }

    static Scores flight(Snapshot s, HabitView h, double weight, int boostLeft, DivePlan.Touch touch, int g) {
        var t = s.target();
        double incoming = NeedValue.rate(s);
        if (touch != null) {
            var drop = value(s, weight * touch.chance(t), touch.descent(), touch.tick(), incoming,
                    WallRisk.loss(s) * WallRisk.aversion(h), touch.tick());
            return new Scores(drop, climb(s, h, weight, boostLeft, incoming, 0, g));
        }
        var me = s.self;
        Vec3 to = t.boxPoint(me.eye, t.pos).sub(me.eye);
        double angle = MaceKit.aimError(s, Ballistics.yawTo(to.x(), to.z()),
                Ballistics.pitchTo(to.x(), to.y(), to.z()));
        int turn = TravelGlide.turn(s.lift.flightTurnTicks, 1, angle);
        Vec3 target = LiftReach.there(s, t, turn);
        Vec3 after = me.pos.add(me.vel.scale(turn));
        double ceiling = ElytraTiming.glideCeiling(s);
        if (!me.gliding) ceiling = ElytraTiming.chestCeiling(ceiling, me.pos.y());
        double vy = me.vel.y();
        if (after.y() > ceiling) {
            after = new Vec3(after.x(), ceiling, after.z());
            vy = 0;
        }
        double flat = Math.max(0, Vec3.horizontalDistance(after, target) - DivePlan.REACH);
        double above = after.y() - target.y();
        double speed = Math.max(me.vel.horizontalLength(), Math.sqrt(2 * Ballistics.GLIDE_GRAVITY * Math.max(0, above)));
        Offer dive = Offer.NONE;
        if (above > Ballistics.SMASH_MIN_FALL) {
            double time = turn + Math.max(flat / speed, Ballistics.ticksToLand(above, vy));
            double sure = contact(s, after, speed * (time - turn), time);
            dive = value(s, weight * sure, above, time, incoming, WallRisk.loss(s) * WallRisk.aversion(h), time);
        }

        // DROP1228
        if (me.vel.y() < 0 && turn <= DivePlan.FALL_TICKS
                && (!me.gliding || ElytraFlight.boostedDiveAllowed(h, boostLeft))) {
            int first = Math.max(turn, s.mace.wearingElytra ? 2 : 1);
            var hit = ContactSearch.closest(s, t, me.pos, me.vel, me.fallDistance, 0,
                    MaceKit.tier(h, "maceSmash"), true, false, first, DivePlan.FALL_TICKS);
            if (hit.miss() <= 0) {
                var drop = value(s, weight * hit.sure(), hit.descent(), hit.tick(), incoming,
                        WallRisk.loss(s) * WallRisk.aversion(h), hit.tick());
                if (drop.net() > dive.net()) dive = drop;
            }
        }
        if (!me.gliding) return new Scores(dive, null);
        return new Scores(dive, climb(s, h, weight, boostLeft, incoming, 0, g));
    }

    // CHOICE1227
    static boolean reopen(Snapshot s, HabitView h, String habit, int delay) {
        var again = again(s, h, delay);
        return again != Offer.NONE && again.net() - dislike(h, habit) > Math.max(0, falls(s).net());
    }

    /** 重新展翅再砸一趟，比就地落下多值多少；路上挨的两边都要挨，不算 */
    static double redive(Snapshot s, HabitView h, int delay) {
        return worth(again(s, h, delay), Math.min(MaceKit.tier(h, "glide"), MaceKit.tier(h, "armorSwap")));
    }

    /** 就这么落下去接着砸 */
    static double chain(Snapshot s, HabitView h) {
        return worth(falls(s), MaceKit.tier(h, "maceSmash"));
    }

    private static double worth(Offer offer, int tier) {
        return offer == Offer.NONE || tier < 1 ? Double.NEGATIVE_INFINITY : Skill.tierFactor(tier) * offer.gain;
    }

    /** 落下去够得着的人里最值的那一下 */
    private static Offer falls(Snapshot s) {
        double incoming = NeedValue.rate(s);
        Offer best = falling(s, s.target(), incoming);
        for (var e : s.mace.others) {
            if (s.target() != null && e.id == s.target().id) continue;
            Offer o = falling(s, e, incoming);
            if (o.net() > best.net()) best = o;
        }
        return best;
    }

    private static Offer again(Snapshot s, HabitView h, int delay) {
        var m = s.mace;
        if (s.combatDefendOnly || s.self.slowFalling || s.need == Need.HEAL || s.need == Need.AVOID
                || m.elytraHotbar < 0 || !m.elytraUsable || m.wearingElytra || !ElytraFlight.diveLands(s)
                || !s.target().located() || MaceKit.tier(h, "glide") < 1 || MaceKit.tier(h, "armorSwap") < 1) return Offer.NONE;
        int open = Math.max(ElytraTiming.ticksToApex(s.self.vel.y()), Math.max(1, delay)) + ElytraTiming.OPEN_TICKS;
        double incoming = NeedValue.rate(s);
        Offer best = Offer.NONE;
        if (ElytraFlight.canBoost(s, h)) {
            var powered = climb(s, h, 1, 0, incoming, open, 0);
            if (powered != null) best = powered.offer();
        }
        var soar = LiftReach.glide(s, s.target(), h, s.self.pos, s.self.vel, 0, open);
        if (soar.sure() > 0) {
            var coast = value(s, soar.sure(), soar.descent(), open + soar.fall(), incoming, 0, open);
            if (coast.net() > best.net()) best = coast;
        }
        return best;
    }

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
        return new Scores(drop, climb(s, h, 1, 0, NeedValue.rate(s), open, 0));
    }

    // CLIMB1228
    private static int thrustAt(Snapshot s, HabitView h, int aligned) {
        var tier = MaceKit.params(t -> ContentRegistry.get().skill("mace").tier(Integer.toString(t)), h, "firework");
        var gap = tier.dist("firework.gap");
        double delay = gap instanceof Dist.Uniform u ? (u.lo() + u.hi()) / 2 : gap instanceof Dist.Fixed f ? f.v() : Double.NaN;
        if (!Double.isFinite(delay)) return Integer.MAX_VALUE;
        long click = Math.max(aligned + Math.max(0, Math.round(delay)), Math.max(s.inv.slotLock, s.self.cooldownTicks(ItemIds.ROCKET)));
        return (int) Math.min(Integer.MAX_VALUE, click + (s.self.usingItem ? 1 : 0) + Ballistics.THRUST_DELAY);
    }

    private static double progress(Snapshot s, double angle, int turn, int elapsed) {
        if (angle == 0) return 1;
        if (s.lift.turnLeft == null) return Math.min(1, (double) elapsed / turn);
        return Math.clamp(1 - Ballistics.turnLeft(s.lift.turnLeft, angle, elapsed) / angle, 0, 1);
    }

    private static Climb climb(Snapshot s, HabitView h, double weight, int boostLeft, double incoming, int open, int g) {
        var me = s.self;
        Vec3 goal = ElytraTiming.predicted(s, ElytraFlight.CLIMB_AHEAD);
        double yaw = Ballistics.yawTo(me.pos, goal), pitch = ElytraFlight.climbPitch(s, goal);
        double angle = MaceKit.aimError(s, yaw, pitch), dyaw = Angles.signedDiff(yaw, me.yaw);
        int turn = TravelGlide.turn(s.lift.flightTurnTicks, 1, angle);
        boolean available = ElytraFlight.canBoost(s, h) && !me.glideStalled && !s.mace.inventoryBusy && s.inv.cursorEmpty
                && !s.descend.screenOpen && (s.parallel == null || s.descend.glideVoid || s.descend.voidFall);
        if (boostLeft <= 0 && !available) return null;
        double floor = DiveForecast.support(s), ceiling = ElytraTiming.glideCeiling(s);
        double beforeOpen = ElytraTiming.chestCeiling(ceiling, me.pos.y());
        double want = Math.min(ceiling, me.pos.y() + ElytraFlight.rise(s, h));
        double[] v = {me.vel.x(), me.vel.y(), me.vel.z()};
        double[] pos = {me.pos.x(), me.pos.y(), me.pos.z()};
        double lookYaw = me.yaw, lookPitch = me.pitch;
        int end = available ? Primitives.APPROACH_HORIZON : Math.min(boostLeft, Primitives.APPROACH_HORIZON);
        int t = 0, thrust = Integer.MAX_VALUE, life = 0;
        boolean lifted = false;
        while (t < end) {
            if (t < open) {
                pos[0] += v[0]; pos[1] += v[1]; pos[2] += v[2];
                if (pos[1] > beforeOpen) {
                    pos[1] = beforeOpen;
                    v[1] = 0;
                }
                v[0] *= DiveForecast.DRAG_XZ; v[1] = Ballistics.nextFallVy(v[1]); v[2] *= DiveForecast.DRAG_XZ;
                if (pos[1] <= floor) return null;
                t++;
                continue;
            }
            if (available && t >= boostLeft && ElytraFlight.climbAligned(lookPitch, pitch)) {
                thrust = thrustAt(s, h, t);
                available = false;
                life = (int) Math.round(Ballistics.fireworkLifeMean(s.mace.fireworkFlight));
                end = (int) Math.min(end, (long) thrust + life);
            }
            // THRUST1228
            t++;
            double u = progress(s, angle, turn, t - open);
            lookYaw = me.yaw + dyaw * u;
            lookPitch = me.pitch + (pitch - me.pitch) * u;
            Vec3 look = Ballistics.direction(lookYaw, lookPitch);
            boolean tail = t <= boostLeft, fresh = t >= thrust;
            ElytraTiming.glide(pos, v, look, ceiling, t, boostLeft, fresh);
            if (pos[1] <= floor) return null;
            if ((tail || fresh) && v[1] > 0 && (ElytraTiming.apex(pos[1], v[1]) >= want || t == end)) {
                lifted = true;
                break;
            }
        }
        if (!lifted) return null;
        double y = pos[1];
        double limit = ElytraTiming.chestCeiling(ceiling, y);
        int coast = ElytraTiming.ticksToApex(v[1], limit - y);
        double drift = Ballistics.airDrift(coast), top = ElytraTiming.apex(y, v[1]), peak = Math.min(limit, top);
        Vec3 at = new Vec3(pos[0] + v[0] * drift, peak, pos[2] + v[2] * drift);
        Vec3 target = LiftReach.there(s, s.target(), t + coast);
        double height = peak - target.y(), span = Vec3.horizontalDistance(at, target);
        if (height <= Ballistics.SMASH_MIN_FALL) return null;
        boolean fresh = t >= thrust;
        double cost = fresh ? NeedValue.cost(s, ItemIds.ROCKET) : 0;
        // RETURN1228
        int expiry = fresh ? thrust + life : boostLeft;
        DivePlan.Touch hit = g > 0 && top <= limit && peak >= want && v[1] > FlightTable.RISING
                ? returning(s, h, at, v, lookYaw, lookPitch, t, coast, expiry, g) : null;
        double time, sure;
        if (hit != null) {
            time = hit.tick();
            height = hit.descent();
            sure = hit.chance(s.target());
        } else {
            double back = MaceKit.aimError(lookYaw, lookPitch, Ballistics.yawTo(at, target), Ballistics.pitchTo(-height, span));
            int face = TravelGlide.turn(s.lift.flightTurnTicks, 1, back);
            double approach = Math.max(Ballistics.ticksToLand(height, 0), (span - DivePlan.REACH) / LiftReach.ROCKET_SPEED);
            time = t + Math.max(face, coast + approach);
            sure = contact(s, at, LiftReach.ROCKET_SPEED * (time - t - coast), time);
        }
        return new Climb(value(s, weight * sure, height, time, incoming, cost, time), yaw, pitch,
                fresh ? thrust : Math.min(open + turn, t), fresh ? s.mace.fireworkFlight : -1, open, turn, Math.min(boostLeft, t), t);
    }

    // RETURN1228
    private static DivePlan.Touch returning(Snapshot s, HabitView h, Vec3 peak, double[] v, double yaw, double pitch,
                                           int liftedAt, int coast, int expiry, int g) {
        int wait = 0;
        double vy = v[1];
        while (wait < coast && vy > FlightTable.STILL) {
            vy = Ballistics.nextFallVy(vy);
            wait++;
        }
        int open = wait + ElytraTiming.OPEN_TICKS, ahead = liftedAt + open;
        int boost = Math.max(0, expiry - ahead);
        if (!ElytraFlight.boostedDiveAllowed(h, boost)) return null;
        double fall = 0;
        for (int k = wait; k < open; k++) {
            if (vy < 0) fall -= vy;
            vy = Ballistics.nextFallVy(vy);
        }
        double extra = Ballistics.airDrift(open) - Ballistics.airDrift(coast), keep = Ballistics.airDecay(open);
        Vec3 from = new Vec3(peak.x() + v[0] * extra, peak.y() - fall, peak.z() + v[2] * extra);
        if (from.y() <= DivePlan.ground(s)) return null;
        Vec3 target = ElytraTiming.predicted(s, ahead);
        double toYaw = Ballistics.yawTo(from, target), toPitch = Ballistics.pitchTo(target.y() - from.y(), Vec3.horizontalDistance(from, target));
        double angle = MaceKit.aimError(yaw, pitch, toYaw, toPitch);
        double u = progress(s, angle, TravelGlide.turn(s.lift.flightTurnTicks, 1, angle), open - 1);
        double[] state = {from.x(), from.y(), from.z(), v[0] * keep, vy, v[2] * keep, fall, yaw + Angles.signedDiff(toYaw, yaw) * u};
        return new DivePlan.ReturnScan().find(s, state, ahead, pitch + (toPitch - pitch) * u, boost, g);
    }

    static Offer falling(Snapshot s) {
        return s.target() != null && s.target().visible ? falling(s, s.target(), NeedValue.rate(s)) : Offer.NONE;
    }

    private static Offer falling(Snapshot s, Snapshot.EnemyView t, double incoming) {
        if (t == null || !t.located()) return Offer.NONE;
        if (t.inReach && t.crosshair && !s.self.gliding && s.self.vel.y() < 0 && s.self.fallDistance > Ballistics.SMASH_MIN_FALL)
            return value(s, t, 1, s.self.fallDistance, 0, 0, 0, 0);
        var drop = LiftReach.drop(s, t, s.self.pos, s.self.vel, 0);
        double height = drop.descent();
        if (height <= Ballistics.SMASH_MIN_FALL) return Offer.NONE;
        return value(s, t, drop.sure(), height, Math.max(1, drop.fall()), incoming, 0, drop.fall());
    }

    static Offer pearl(Snapshot s, PearlWindAim.Plan p) {
        int prep = PearlWindAim.preparation(s, p);
        return value(s, LiftReach.sure(s, p), p.height(), prep + p.ticks(), NeedValue.rate(s), LiftReach.pearlCost(s), prep + p.meet().tick());
    }

    private static double contact(Snapshot s, Vec3 from, double travel, double ticks) {
        var at = LiftReach.there(s, s.target(), ticks);
        // 滑过去的路上一直能跟着他转，收翅膀直落的那几拍才追不了
        double blind = Math.min(ticks, DivePlan.FALL_TICKS);
        return Foresight.odds(DivePlan.REACH, Math.max(0, Vec3.horizontalDistance(from, at) - travel),
                Foresight.drift(s.target(), ticks - blind) * blind);
    }

    private static Offer value(Snapshot s, double weight, double height, double ticks, double incoming, double cost, double committed) {
        return value(s, s.target(), weight, height, ticks, incoming, cost, committed);
    }

    private static Offer value(Snapshot s, Snapshot.EnemyView target, double weight, double height, double ticks,
                               double incoming, double cost, double committed) {
        double exposure = Math.min(NeedValue.H, committed);
        double risk = NeedValue.exposureCost(s, exposure, incoming * exposure);
        double pressure = target != null && target.eating ? WallRisk.ground(s) * Math.max(0, 1 - ticks / HealingFood.EAT_TICKS) : 0;
        double detour = s.need == Need.FIGHT ? 0 : WallRisk.ground(s) * ticks / (NeedValue.H + ticks);
        return new Offer(weight * NeedValue.smashGain(s, target, height, ticks, true, 0) * NeedValue.H / (NeedValue.H + ticks)
                + weight * pressure - cost - detour, risk);
    }
}
