package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Knockback;
import io.github.noncontextual.playerecho.brain.core.WebWindow;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/** TIMELINE1226 */
public final class Footing {
    private Footing() {}

    /** WINDOW1226 */
    public record Scene(TrialGround ground, Vec3 contact, int at, int busy, int from, int until, double stride) {
        public Scene(TrialGround ground, Vec3 contact, int at, int busy) {
            this(ground, contact, at, busy, 0, 0, Double.POSITIVE_INFINITY);
        }

        Scene terrain(TrialGround built) {
            return ground == built ? this : new Scene(built, contact, at, busy, from, until, stride);
        }

        double mobility(double tick, Prediction p) {
            if (p.trapped()) return WebWindow.SPEED / Primitives.RUN;
            return tick >= from && tick < until ? Math.min(1, stride / Primitives.RUN) : 1;
        }

        double travel(double duration, double speed) {
            if (speed <= stride) return duration;
            double limited = Math.max(0, Math.min(at + duration, until) - Math.max(at, from));
            return duration - limited * (1 - stride / speed);
        }

        public static final Scene NOW = new Scene(TrialGround.EMPTY, null, 0, 0);

        public Vec3 origin(Snapshot.EnemyView t) { return contact == null ? t.pos : contact; }
    }

    public record Prediction(Vec3 feet, boolean webFeet, boolean webHead, boolean handsBusy, WebWindow exit) {
        public boolean trapped() { return webFeet || webHead; }
        public boolean exposed() { return !webFeet || !webHead; }
    }

    public static Vec3 after(Vec3 self, Snapshot.EnemyView foe, double ticks) {
        return forecast(self, foe, ticks, Scene.NOW).feet;
    }

    public static Vec3 after(Vec3 self, Snapshot.EnemyView foe, double ticks, TrialGround ground) {
        return forecast(self, foe, ticks, new Scene(ground, null, 0, 0)).feet;
    }

    /** CARTWORTH1226 */
    public static Vec3 meet(Vec3 self, Snapshot.EnemyView foe, double ticks, TrialGround ground) {
        Vec3 feet = after(self, foe, ticks, ground), from = foe.pos.sub(self), to = feet.sub(self);
        return from.x() * to.x() + from.z() * to.z() < 0 ? new Vec3(self.x(), feet.y(), self.z()) : feet;
    }

    private static Prediction clear(Vec3 pos) {
        return new Prediction(pos, false, false, false, null);
    }

    public static Prediction forecast(Vec3 self, Snapshot.EnemyView foe, double ticks, Scene scene) {
        if (!foe.visible) return clear(foe.pos);
        Vec3 feet = scene.origin(foe);
        TrialGround ground = scene.ground;
        Vec3 v = foe.lead();
        if (scene.contact != null && v.horizontalLength() > Primitives.RUN)
            v = v.scale(Primitives.RUN / v.horizontalLength());
        if (foe.webFeet || foe.webHead) {
            var extra = ground.webAt(feet, foe.height(), ticks);
            if (extra != null && extra.from() >= WebWindow.observed(foe).ticks()) extra = null;
            return restrained(self, foe, feet, v, ticks, 0, scene, extra);
        }
        double duration = Math.max(0, ticks - scene.at);
        boolean air = scene.contact == null && !foe.onGround && !foe.gliding && foe.hurtTime > 0
                && Double.isFinite(foe.lastFloor) && !foe.wet;
        double edge = Double.POSITIVE_INFINITY, wall = Double.POSITIVE_INFINITY;
        double speed = v.horizontalLength();
        if (scene.contact == null && (foe.onGround || air) && (Double.isFinite(foe.pushEdge) || Double.isFinite(foe.pushWall))) {
            Vec3 axis = feet.sub(self);
            double outward = v.x() * axis.x() + v.z() * axis.z();
            double boundary = Math.min(foe.pushEdge, foe.pushWall);
            if (outward > 0 && Math.abs(v.x() * axis.z() - v.z() * axis.x()) * boundary <= Ballistics.BODY_HALF_WIDTH * outward) {
                double scale = axis.horizontalLength() * speed / outward;
                edge = foe.pushEdge * scale;
                wall = foe.pushWall * scale;
            }
        }
        if (foe.onGround && !foe.gliding) duration = scene.travel(duration, speed);
        boolean straight = !air && Math.min(wall, edge) >= duration * speed;
        if (straight && ground == TrialGround.EMPTY)
            return clear(new Vec3(feet.x() + v.x() * duration, feet.y(), feet.z() + v.z() * duration));
        double floor = air ? foe.lastFloor - feet.y() : 0;
        var path = straight ? null : new Knockback(air ? speed * Ballistics.AIR_DRAG : speed,
                air ? Ballistics.nextFallVy(v.y()) : 0, air ? 0 : speed, wall, !air);
        Vec3 pos = feet;
        for (int i = 0; i <= Math.ceil(duration); i++) {
            double time = Math.min(i, duration);
            Vec3 next;
            if (straight) {
                next = new Vec3(feet.x() + v.x() * time, feet.y(), feet.z() + v.z() * time);
            } else if (i == 0) {
                next = feet;
            } else {
                double ahead = path.nextX();
                double factor = speed > 0 ? ahead / speed : 0;
                double x = feet.x() + v.x() * factor, z = feet.z() + v.z() * factor;
                double base = ahead > edge ? floor - foe.pushDrop : floor;
                path.advance(Math.max(base, ground.floor(x, pos.y(), z) - feet.y()));
                next = new Vec3(x, feet.y() + path.y, z);
                if (time < i) next = pos.add(next.sub(pos).scale(time - i + 1));
            }
            if (ground.touches(next, foe.height(), true, time + scene.at)) return clear(pos);
            var web = ground.webAt(next, foe.height(), time + scene.at);
            if (web != null) return restrained(self, foe, next, v, ticks, time + scene.at, scene, web);
            pos = next;
        }
        return clear(pos);
    }

    private static Prediction restrained(Vec3 self, Snapshot.EnemyView foe, Vec3 pos, Vec3 v, double ticks,
                                          double caught, Scene scene, TrialGround.Web web) {
        boolean low = foe.webFeet || web != null && web.y() <= pos.y();
        boolean high = foe.webHead || web != null && web.y() > pos.y();
        int x = web != null ? web.x() : (int) Math.floor(pos.x());
        int z = web != null ? web.z() : (int) Math.floor(pos.z());
        WebWindow exit = WebWindow.estimate(foe, pos, x, z, low && high ? 2 : 1, foe.webElapsed);
        double held = ticks - caught, free = Math.max(0, held - exit.ticks());
        boolean trapped = held < exit.ticks();
        boolean teleport = exit.route() == WebWindow.Route.PEARL || exit.route() == WebWindow.Route.FRUIT;
        double speed = v.horizontalLength();
        boolean observed = foe.webFeet || foe.webHead;
        Vec3 heading = speed > 0 ? v : pos.sub(self);
        double scale = heading.horizontalLength();
        double travel = free * (observed || teleport ? Primitives.RUN : speed);
        if (exit.route() == WebWindow.Route.WALK)
            pos = pos.add(WebWindow.walk(pos, x, z, heading).scale(Math.min(held, exit.ticks())));
        if (!trapped && exit.route() == WebWindow.Route.PEARL) travel += foe.webTiming.pearlRange();
        Vec3 end = scale == 0 ? pos : pos.add(new Vec3(heading.x(), 0, heading.z()).scale(travel / scale));
        if (scene.ground.touches(end, foe.height(), true, ticks)) end = pos;
        return new Prediction(end, trapped && low, trapped && high, held < exit.hands(), exit);
    }
}
