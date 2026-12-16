package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.function.IntUnaryOperator;

/** Navigation only. Bounded kinematic estimates do not certify terrain clearance or native contact. */
public final class TravelGlide {
    static final int HORIZON = 96, CANDIDATES = 8;
    public static final int MAX_STEPS = HORIZON * CANDIDATES * 2;
    private static final double[] PITCHES = {-25, -15, -5, 5, 15, 30, 50, 70};
    public record Choice(double yaw, double pitch, boolean complete, double miss, double peak, int steps) {}
    record Trace(boolean complete, double miss, double peak, int steps) {}
    private Object route;
    private long observedAt = Long.MIN_VALUE, boostAt = Long.MIN_VALUE;
    private int cadence = 4;

    /** A long residual boost must not move irreversible descent back before the checked final approach leg. */
    public static boolean finalLeg(java.util.List<Vec3> route, Vec3 self, Vec3 goal, double contactTolerance) {
        if (route.size() < 2 || self.y() <= goal.y() + contactTolerance) return false;
        Vec3 approach = route.get(route.size() - 2), leg = goal.sub(approach), progress = self.sub(approach);
        return leg.horizontalLength() > .01 && progress.x() * leg.x() + progress.z() * leg.z() >= 0;
    }

    /** Same flight and attached rocket, even when the leader turns onto a different corridor. */
    public void retarget(Object route) { this.route = route; }

    public void observe(Object route, Snapshot s) {
        if (this.route != route) {
            this.route = route; observedAt = boostAt = Long.MIN_VALUE; cadence = 4;
        }
        if (observedAt != Long.MIN_VALUE && s.tick > observedAt)
            cadence = (int) Math.clamp(s.tick - observedAt, 1, 8);
        observedAt = s.tick;
        if (s.self.fireworkBoostLeft <= 0) boostAt = Long.MIN_VALUE;
        else if (boostAt == Long.MIN_VALUE) boostAt = s.tick;
    }

    int remaining(Snapshot s) {
        if (s.self.fireworkBoostLeft <= 0) return 0;
        // The snapshot is a presence flag, not the entity's random remaining lifetime.
        return Math.max(1, Ballistics.fireworkLifeMax(s.mace.fireworkFlight)
                - (int) Math.min(Integer.MAX_VALUE, Math.max(0, s.tick - boostAt)));
    }

    /** Same bounded actual-motor/cadence estimate for rescue admission; no change to normal Follow selection. */
    public int turn(Snapshot s, double angle) {
        return turn(s.lift.flightTurnTicks, cadence, angle);
    }

    public static int turn(IntUnaryOperator estimate, int cadence, double angle) {
        int decisions = estimate == null ? (int) Math.ceil(angle / Ballistics.PITCH_RATE)
                : estimate.applyAsInt((int) Math.ceil(angle));
        // AimModel.turnTicks already includes the profile's speed multiplier.
        return (int) Math.min(HORIZON + 1L, (long) Math.max(1, decisions) * Math.max(1, cadence));
    }

    public double approachDistance(Snapshot s) {
        return 6 + s.self.vel.horizontalLength() * (remaining(s) + turn(s, Math.abs(s.self.pitch - 15)) + 12);
    }

    public Choice steer(Snapshot s, Vec3 goal) {
        Vec3 delta = goal.sub(s.self.pos);
        double yaw = delta.horizontalLength() > .3 ? Ballistics.yawTo(delta.x(), delta.z()) : s.self.yaw;
        int boost = remaining(s), work = 0;
        Choice best = new Choice(yaw, 15, false, Double.POSITIVE_INFINITY, s.self.pos.y(), 0);
        double score = Double.POSITIVE_INFINITY;
        for (double pitch : PITCHES) {
            Trace low = trace(s, goal, yaw, pitch, 0);
            Trace high = boost == 0 ? low : trace(s, goal, yaw, pitch, boost);
            work += low.steps + (boost == 0 ? 0 : high.steps);
            boolean complete = low.complete && high.complete;
            double miss = Math.max(low.miss, high.miss), peak = Math.max(low.peak, high.peak);
            // Prefer a completed approach; a high arc is not a substitute for reaching the landing area.
            double candidate = miss + .15 * Math.max(0, peak - s.self.pos.y()) + (complete ? 0 : 10000);
            if (Double.isFinite(candidate) && candidate < score) {
                score = candidate; best = new Choice(yaw, pitch, complete, miss, peak, 0);
            }
        }
        // An incomplete horizon must not request a pull-up on the strength of a missing landing prediction.
        return new Choice(yaw, best.complete ? best.pitch : 15, best.complete, best.miss, best.peak, work);
    }

    Trace trace(Snapshot s, Vec3 goal, double yaw, double pitch, int boost) {
        double[] v = {s.self.vel.x(), s.self.vel.y(), s.self.vel.z()};
        double x = s.self.pos.x(), y = s.self.pos.y(), z = s.self.pos.z(), peak = y;
        double yawDelta = Angles.signedDiff(yaw, s.self.yaw), pitchDelta = pitch - s.self.pitch;
        int turning = turn(s, Math.hypot(yawDelta, pitchDelta));
        boolean above = y > goal.y() + .1;
        for (int tick = 1; tick <= HORIZON; tick++) {
            double u = Math.min(1, (double) tick / turning), blend = smooth(u);
            double actualYaw = s.self.yaw + yawDelta * blend;
            double actualPitch = s.self.pitch + pitchDelta * blend;
            // Assume post-tick snapshots and glide movement before the rocket velocity update.
            // Native trajectory validation is required; this is never a collision certificate.
            Ballistics.glideStep(v, actualYaw, actualPitch);
            double oldX = x, oldY = y, oldZ = z;
            x += v[0]; y += v[1]; z += v[2]; peak = Math.max(peak, y);
            if (above && y <= goal.y() && v[1] < 0) {
                double f = Math.clamp((oldY - goal.y()) / (oldY - y), 0, 1);
                x = oldX + (x - oldX) * f; z = oldZ + (z - oldZ) * f;
                return new Trace(true, Math.hypot(x - goal.x(), z - goal.z()), peak, tick);
            }
            above |= y > goal.y() + .1;
            if (tick <= boost) Ballistics.fireworkStep(v, Ballistics.direction(actualYaw, actualPitch));
            if (!Double.isFinite(x + y + z + v[0] + v[1] + v[2])) break;
        }
        return new Trace(false, Math.hypot(x - goal.x(), z - goal.z()), peak, HORIZON);
    }

    private static double smooth(double t) { return t * t * t * (10 + t * (-15 + 6 * t)); }
}
