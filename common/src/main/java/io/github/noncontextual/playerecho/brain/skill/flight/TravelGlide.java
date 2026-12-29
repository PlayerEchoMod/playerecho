package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.Primitives.Arrival;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.function.IntUnaryOperator;

/** Navigation only. Bounded kinematic estimates do not certify terrain clearance or native contact. */
public final class TravelGlide {
    static final int HORIZON = Primitives.APPROACH_HORIZON, CANDIDATES = 8;
    public static final int MAX_STEPS = HORIZON * CANDIDATES * 2;
    private static final double[] PITCHES = {-25, -15, -5, 5, 15, 30, 50, 70};
    public record Choice(double yaw, double pitch, boolean complete, double miss, double peak, int steps) {}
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
        int decisions = Ballistics.turnTicks(estimate, angle);
        return (int) Math.min(HORIZON + 1L, (long) decisions * Math.max(1, cadence));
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
            Arrival low = trace(s, goal, yaw, pitch, 0);
            Arrival high = boost == 0 ? low : trace(s, goal, yaw, pitch, boost);
            work += low.steps() + (boost == 0 ? 0 : high.steps());
            boolean complete = low.complete() && high.complete();
            double miss = Math.max(low.miss(), high.miss()), peak = Math.max(low.peak(), high.peak());
            // Prefer a completed approach; a high arc is not a substitute for reaching the landing area.
            double candidate = miss + .15 * Math.max(0, peak - s.self.pos.y()) + (complete ? 0 : 10000);
            if (Double.isFinite(candidate) && candidate < score) {
                score = candidate; best = new Choice(yaw, pitch, complete, miss, peak, 0);
            }
        }
        // An incomplete horizon must not request a pull-up on the strength of a missing landing prediction.
        return new Choice(yaw, best.complete ? best.pitch : 15, best.complete, best.miss, best.peak, work);
    }

    // DIRECTROUTE1228
    Arrival trace(Snapshot s, Vec3 goal, double yaw, double pitch, int boost) {
        double dyaw = Angles.signedDiff(yaw, s.self.yaw), dpitch = pitch - s.self.pitch;
        return Primitives.arrival(s.self.pos, s.self.vel, goal, s.self.yaw, s.self.pitch, dyaw, dpitch,
                turn(s, Math.hypot(dyaw, dpitch)), boost, false, s.self.hp);
    }
}
