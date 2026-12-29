package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

/** CHOICE1227 */
public record ContactSearch(double miss, int tick, double descent, double sure) {
    static ContactSearch current(Snapshot s, Snapshot.EnemyView e, int tier, boolean smash, boolean impulse) {
        return closest(s, e, s.self.pos, s.self.vel, s.self.fallDistance, 0,
                tier, smash, impulse, smash ? 45 : 30);
    }

    static ContactSearch closest(Snapshot s, Snapshot.EnemyView e, Vec3 pos, Vec3 vel, double fall,
                                 double lead, int tier, boolean smash, boolean impulse, int limit) {
        return closest(s, e, pos, vel, fall, lead, tier, smash, impulse, 0, limit);
    }

    public static ContactSearch closest(Snapshot s, Snapshot.EnemyView e, Vec3 pos, Vec3 vel, double fall,
                                        double lead, int tier, boolean smash, boolean impulse, int first, int limit) {
        return closest(s, e, pos, vel, fall, lead, tier, smash, impulse, first, limit, s.self.pos.y() + s.mace.headroom);
    }

    public static ContactSearch closest(Snapshot s, Snapshot.EnemyView e, Vec3 pos, Vec3 vel, double fall,
                                        double lead, int tier, boolean smash, boolean impulse, int first, int limit, double ceiling) {
        double x = pos.x(), y = pos.y(), z = pos.z();
        double vx = vel.x(), vy = vel.y(), vz = vel.z();
        double floor = DiveForecast.support(s);
        double height = e.height();
        var target = MaceKit.TargetPath.of(s, e);
        MaceKit.TargetPath physical = null;
        var arrival = lead == 0 && pos.equals(s.self.pos) ? MaceKit.arrival(s, limit) : null;
        double display = lead + e.displayDelay();
        double best = Double.POSITIVE_INFINITY, descent = 0, sure = 0, drift = Foresight.drift(e);
        int at = -1;
        boolean lunge = impulse && AirLunge.able(s);
        for (int k = 0; k <= limit; k++) {
            if (arrival != null && k == arrival.tick()) {
                x = arrival.feet().x();
                y = arrival.feet().y();
                z = arrival.feet().z();
                floor = arrival.floor();
                fall = 0;
            }
            if (y <= floor && vy <= 0 && (k > 0 || smash)) break;
            if (k >= first && (!smash || vy < 0 && fall > DiveForecast.MIN_FALL)) {
                target.advance(display + k);
                double eye = y + DiveForecast.EYE;
                double vertical = Math.max(target.y() - eye, eye - target.y() - height);
                boolean met = best <= 0;
                if (met && eye < target.y()) break;
                if ((!smash || vertical <= DiveForecast.REACH) && (met || vertical < best + DiveForecast.REACH)) {
                    double steer = tier >= 2 ? Ballistics.airSteer(k, true) : tier == 1 ? 0.5 * Ballistics.airSteer(k, false) : 0;
                    if (lunge) steer += AirLunge.reach(s, k);
                    sure = Math.max(sure, Foresight.melee(x - target.x(), z - target.z(), vertical, DivePlan.STEER_USE * steer, drift * (display + k)));
                    if (met && vertical <= 0) break;
                    double distance = DiveForecast.distanceSquared(x, eye, z, target.x(), target.y(), target.z(), height, steer);
                    double miss = Math.sqrt(distance) - DiveForecast.REACH;
                    if (miss <= 0 && e.viewDelay > 0) {
                        if (physical == null) physical = MaceKit.TargetPath.of(s, e);
                        physical.advance(lead + e.viewDelay + k);
                        double actual = DiveForecast.distanceSquared(x, eye, z, physical.x(), physical.y(), physical.z(), height, steer);
                        miss = Math.max(miss, Math.sqrt(actual) - DiveForecast.REACH - Range.ATTACK_TOLERANCE);
                    }
                    if (!met && miss < best) {
                        best = miss;
                        at = k;
                        descent = fall;
                        if (miss <= 0 && vertical <= 0) break;
                    }
                }
            }
            x += vx;
            y += vy;
            z += vz;
            fall = vy > 0 ? 0 : fall - vy;
            if (vy > 0 && y >= ceiling) {
                y = ceiling;
                vy = 0;
            }
            vx *= DiveForecast.DRAG_XZ;
            vz *= DiveForecast.DRAG_XZ;
            vy = Ballistics.nextFallVy(vy);
        }
        return new ContactSearch(Math.max(0, best), at, descent, sure);
    }
}
