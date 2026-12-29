package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;

/** COMPOSE1227 */
public record FlightPass(Snapshot.EnemyView target, Snapshot.ThreatView threat, Vec3 look,
                         Vec3 offset, Vec3 relative, double height, double distance,
                         double speed, double closing, double delay, double until,
                         double loss, double survival, Displacement.Launch launch) {
    public boolean swapsHand() { return launch.swapsHand(); }

    static FlightPass predict(Snapshot s, Snapshot.EnemyView t, Snapshot.ThreatView other,
                              Vec3 centre, Vec3 velocity, Vec3 aim, Displacement.Launch launch) {
        var eye = s.self.eye;
        double delay = launch.delay();
        if (delay >= NeedValue.H) return null;
        if (s.self.gliding && delay > 0) eye = eye.add(s.self.vel.scale(delay));
        var ahead = centre.add(velocity.scale(delay)).sub(eye);
        var delta = aim == null ? ahead : aim.sub(eye);
        double length = delta.length();
        if (length < 1e-6) return null;
        var motion = movement(s, delta, launch);
        if (aim == null && velocity.lengthSqr() > 1e-6) {
            double dot = WeaponProfile.forward(ahead, velocity);
            double disc = dot * dot + ahead.lengthSqr() * (motion.velocity().lengthSqr() - velocity.lengthSqr());
            double denom = Math.sqrt(Math.max(0, disc)) - dot;
            if (disc >= 0 && denom > 1e-6) {
                double at = Math.min(NeedValue.H - delay, ahead.lengthSqr() / denom);
                delta = ahead.add(velocity.scale(at));
                length = delta.length();
                if (length < 1e-6) return null;
                motion = movement(s, delta, launch);
            }
        }
        var look = delta.scale(1 / length);
        var relative = motion.velocity().sub(velocity);
        double speed = WeaponProfile.forward(motion.velocity(), look);
        double closing = WeaponProfile.forward(relative, look);
        double distance = WeaponProfile.forward(ahead, look);
        double height = t != null ? t.gliding ? 2 * Ballistics.BODY_HALF_WIDTH : t.height()
                : other.gliding ? 2 * Ballistics.BODY_HALF_WIDTH : Math.max(.5, other.eyeHeight / .9);
        var offset = new Vec3(-ahead.x(), .5 * height - ahead.y(), -ahead.z());
        double travel = aim == null || speed <= 0 ? NeedValue.H : length / speed;
        double meet = closing <= 0 ? travel : Math.max(0, distance / closing);
        double until = Math.min(NeedValue.H, delay + Math.min(travel, meet));
        double hurt = motion.hurt(s, until);
        double hp = s.self.hp + s.self.absorption;
        double risk = NeedValue.death(hurt, hp);
        double loss = hurt + NeedValue.DEATH * risk - NeedValue.loss(s, NeedValue.during(s, until));
        double survival = hurt <= 0 ? 1 : NeedValue.survival(risk, NeedValue.death(0, hp));
        return new FlightPass(t, other, look, offset, relative, height, distance, speed, closing, delay,
                until, loss, survival, launch);
    }

    private static Displacement.Motion movement(Snapshot s, Vec3 delta, Displacement.Launch launch) {
        return Displacement.flightMotion(s, Ballistics.yawTo(Vec3.ZERO, delta),
                Ballistics.pitchTo(delta.x(), delta.y(), delta.z()), launch);
    }

    double contact(WeaponProfile p, double ready) {
        return touch(p, target == null ? ready : Math.max(ready, target.hurtTime - delay));
    }

    double touch(WeaponProfile p, double ready) {
        double pad = (2 * Ballistics.BODY_HALF_WIDTH + 2 * p.margin()) * Math.hypot(look.x(), look.z())
                + (.5 * height + p.margin()) * Math.abs(look.y());
        double start = Math.max(0, ready), end = until - delay;
        double near = distance - p.maxReach() - pad - Math.max(0, speed);
        double far = distance - p.minReach() + pad;
        if (closing > 0) {
            start = Math.max(start, near / closing);
            end = Math.min(end, far / closing);
        } else if (closing < 0) {
            start = Math.max(start, far / closing);
            end = Math.min(end, near / closing);
        } else if (near > 0 || far < 0) return Double.POSITIVE_INFINITY;
        for (int i = (int) Math.ceil(start); i <= end; i++) {
            if (p.intersects(offset.x() + relative.x() * i, offset.y() + relative.y() * i,
                    offset.z() + relative.z() * i, look, height, speed)) return i;
        }
        return Double.POSITIVE_INFINITY;
    }

    double worth(Snapshot s, double raw, double at) {
        if (raw <= 0 || !Double.isFinite(at) || delay + at > until) return 0;
        if (target != null && delay + at < target.hurtTime) return 0;
        if (ShieldFront.guarded(s, target, delay + at,
                offset.x() + relative.x() * at, offset.z() + relative.z() * at)) return 0;
        double hit = target != null ? Math.min(target.foeEhp, target.meleeTaken(raw, 0)) : threat.meleeTaken(raw);
        return survival * hit * NeedValue.H / (NeedValue.H + delay + at);
    }

    double net(Snapshot s, double best) {
        return best <= 0 ? Double.NaN : best - loss - (launch.rocket() ? NeedValue.cost(s, ItemIds.ROCKET) : 0);
    }

    double fit(Snapshot s, double best) {
        if (best <= 0) return 0;
        double cost = launch.rocket() ? NeedValue.cost(s, ItemIds.ROCKET) : 0;
        return (best + Math.max(0, -loss)) / (best + cost + Math.max(0, loss));
    }
}
