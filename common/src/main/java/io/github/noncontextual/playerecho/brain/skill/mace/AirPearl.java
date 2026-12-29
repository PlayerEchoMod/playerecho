package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.Foresight;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Thrown;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/** CONTACT1228 */
record AirPearl(double yaw, double pitch, int turn, PearlPlan.Impact hit, double odds) {
    int arrives() { return turn + 1 + hit.ticks(); }

    static boolean ready(Snapshot s) {
        return s.mace.pearl >= 0 && !s.self.gliding && !s.self.onGround && !s.self.inWater && !s.self.vehicle
                && !s.self.usingItem && s.handsFree() && !s.mainHeld() && s.self.ownPearls == 0
                && s.self.cooldownTicks(ItemIds.PEARL) == 0;
    }

    static List<AirPearl> options(Snapshot s, Snapshot.EnemyView target) {
        if (target == null || !target.visible || target.allyInCrosshair || !ready(s)) return List.of();
        var me = s.self;
        var body = DiveForecast.defender(s);
        double support = DiveForecast.support(s);
        int end = Double.isFinite(support) ? Math.min(DiveForecast.HORIZON, Ballistics.ticksToLand(body.y() - support, body.vy()))
                : DiveForecast.HORIZON;
        if (end <= 2) return List.of();
        var shots = new ArrayList<AirPearl>();
        var path = MaceKit.TargetPath.of(s, target);
        Vec3[] feet = new Vec3[end];
        for (int at = 2; at < end; at++) {
            path.advance(target.viewDelay + at);
            feet[at] = path.feet();
        }
        Vec3 from = Thrown.release(me.eye), motion = me.projectileMotion;
        double drift = Foresight.drift(target);
        for (int go = 0; go + 2 < end; go++) {
            var shot = trace(s, target, feet, from, motion, go, drift);
            if (shot != null) shots.add(shot);
            motion = new Vec3(body.vx(), body.vy(), body.vz());
            from = from.add(motion);
            body = DiveForecast.ballisticStep(body);
        }
        return shots;
    }

    // CONTACT1228
    private static AirPearl trace(Snapshot s, Snapshot.EnemyView target, Vec3[] positions, Vec3 from, Vec3 motion, int turn, double drift) {
        var air = Ballistics.PEARL_AIR;
        double height = target.height(), inset = Math.max(0, height / 2 - DiveForecast.HALF);
        Vec3 fixed = turn == 0 ? Thrown.PEARL.launch(motion, false, s.self.yaw, s.self.pitch) : null;
        Vec3 previous = from;
        for (int k = 1; turn + 1 + k < positions.length; k++) {
            int at = turn + 1 + k;
            Vec3 feet = positions[at];
            double error = drift * (at + target.viewDelay);
            if (fixed != null) {
                Vec3 next = air.at(from, fixed, k);
                var hit = impact(previous, next, feet, height, k, error, turn, s.self.yaw, s.self.pitch);
                if (hit != null) return hit;
                previous = next;
                continue;
            }
            Vec3 offset = air.at(from, motion, k);
            double radius = air.radius(k);
            double possible = Contact.enter(previous.x() - feet.x(), previous.y() - feet.y(), previous.z() - feet.z(),
                    offset.x() - previous.x(), offset.y() - previous.y(), offset.z() - previous.z(), height, radius + Thrown.margin(k));
            previous = offset;
            if (possible > 1) continue;
            double x = feet.x() - offset.x(), y = feet.y() + height / 2 - offset.y(), z = feet.z() - offset.z();
            double vertical = Math.sqrt(Math.max(0, radius * radius - x * x - z * z));
            double axis = Math.clamp(Math.copySign(vertical, y), y - inset, y + inset);
            var shot = aim(s, from, motion, feet, height, k, error, turn, x, axis, z);
            if (axis != y && (shot == null || shot.odds < 1)) {
                var center = aim(s, from, motion, feet, height, k, error, turn, x, y, z);
                if (center != null && (shot == null || center.odds > shot.odds)) shot = center;
            }
            if (shot != null) return shot;
        }
        return null;
    }

    private static AirPearl aim(Snapshot s, Vec3 from, Vec3 motion, Vec3 feet, double height, int k, double error, int turn,
                                double x, double y, double z) {
        double distance = Math.sqrt(x * x + y * y + z * z);
        if (distance == 0) return null;
        double scale = Ballistics.PEARL_SPEED / distance;
        Vec3 launch = new Vec3(motion.x() + x * scale, motion.y() + y * scale, motion.z() + z * scale);
        var air = Ballistics.PEARL_AIR;
        Vec3 before = air.at(from, launch, k - 1), next = air.at(from, launch, k);
        double yaw = Ballistics.yawTo(x, z), pitch = Ballistics.pitchTo(x, y, z);
        if (Ballistics.turnTicks(s.lift.flightTurnTicks, MaceKit.aimError(s, yaw, pitch)) > turn) return null;
        return impact(before, next, feet, height, k, error, turn, yaw, pitch);
    }

    private static AirPearl impact(Vec3 before, Vec3 next, Vec3 feet, double height, int k, double error, int turn, double yaw, double pitch) {
        Vec3 step = next.sub(before);
        double entry = Thrown.enter(before, step, feet, height, k);
        if (!(entry > 0 && entry <= 1)) return null;
        double odds = Thrown.hitChance(before.sub(feet), step, height, k, entry, Ballistics.PEARL_AIR.spread(k), error);
        return new AirPearl(yaw, pitch, turn, new PearlPlan.Impact(feet, before, step, false, true, k), odds);
    }

    // CONTACT1228
    boolean clear(Snapshot s, BiPredicate<Vec3, Vec3> clear) {
        Vec3 from = Thrown.release(s.self.eye);
        Vec3 launch = Thrown.PEARL.launch(s.self.projectileMotion, false, yaw, pitch);
        var bodies = s.visibleEnemies();
        var nearby = PearlPlan.nearby(s);
        Vec3 p = from;
        for (int k = 1; k <= hit.ticks(); k++) {
            Vec3 next = Ballistics.PEARL_AIR.at(from, launch, k);
            Vec3 step = next.sub(p);
            if (k == hit.ticks()) {
                double t = Thrown.enter(p, step, hit.support(), s.target().height(), k);
                if (!(t > 0 && t <= 1)) return false;
                step = step.scale(t);
            }
            for (var e : bodies) {
                if (e.id == s.target().id) continue;
                if (Thrown.enter(p, step, MaceKit.ahead(s, e, e.viewDelay + k + 1), e.height(), k) <= 1) return false;
            }
            for (Vec3 feet : nearby) if (Thrown.enter(p, step, feet, DiveForecast.HEIGHT, k) <= 1) return false;
            if (!clear.test(p, p.add(step))) return false;
            p = next;
        }
        return !(clear instanceof PearlPlan.Terrain terrain)
                || terrain.fits(hit.teleport(), hit.spread()) && !terrain.lava(hit.teleport()) && !terrain.web(hit.teleport());
    }
}
