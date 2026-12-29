package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.control.EatMove;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;

import static io.github.noncontextual.playerecho.brain.skill.style.NeedValue.*;

/** STEP1226 */
final class Pursuit {
    private final Snapshot s;
    private final Snapshot.EnemyView foe;
    private final Vec3 me;
    private final double x, z;
    private final boolean sprint;
    private final io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit strike;

    Pursuit(Snapshot s, Snapshot.EnemyView foe, Vec3 me, HabitView habit) {
        this(s, foe, me, habit, null);
    }

    Pursuit(Snapshot s, Snapshot.EnemyView foe, Vec3 me, HabitView habit,
            io.github.noncontextual.playerecho.brain.skill.melee.OpeningHit strike) {
        this.strike = strike;
        this.s = s;
        this.foe = foe;
        this.me = me;
        Vec3 away = me.sub(foe.pos);
        double d = Math.max(1e-9, away.horizontalLength());
        x = away.x() / d;
        z = away.z() / d;
        sprint = (strike != null && strike.running() || habit != null && EatMove.away(habit)) && s.self.canSprint && !s.self.usingItem;
    }

    private boolean wall(double x, double z) {
        return (s.wallMask & Snapshot.side((int) Math.signum(x), (int) Math.signum(z))) != 0;
    }

    private Vec3 step(int side) {
        double dx = x - side * z, dz = z + side * x;
        if (dx != 0 && wall(dx, 0)) dx = 0;
        if (dz != 0 && wall(0, dz)) dz = 0;
        double len = Math.hypot(dx, dz);
        if (len < 1e-9) return null;
        return new Vec3(dx / len, 0, dz / len);
    }

    Opening.Step stay(int start, int meal, double at, double held) {
        return forecast(Vec3.ZERO, me, start, start, meal, at, held, null);
    }

    Opening.Step move(int side, int start, int meal, double at, double held, Opening.Timeline timeline) {
        Vec3 delta = step(side);
        if (delta == null) return null;
        boolean run = sprint && delta.x() * x + delta.z() * z > 0;
        double time = run ? Primitives.SPRINT : Primitives.WALK;
        int ticks = (int) Math.min(Math.ceil(time), Math.max(1, H - meal - start));
        int end = start + ticks;
        Vec3 to = me.add(delta.scale(Math.min(1, ticks / time)));
        double room = GroundSpot.room(s, to, end);
        return forecast(delta, me.add(to.sub(me).scale(room)), start, end, meal, at, held, timeline);
    }

    private Opening.Step forecast(Vec3 delta, Vec3 to, int start, int end, int meal, double at, double held,
                                 Opening.Timeline timeline) {
        if (timeline != null) timeline.begin();
        double out = 0, back = H, loss = 0, before = 0, reach = 0;
        for (var seen : s.locatedEnemies()) {
            var e = seen.id == foe.id ? foe : seen;
            boolean ranged = ranged(e);
            if (ranged || !e.visible) {
                double hit = from(s, e, H);
                loss += hit;
                before += from(s, e, Math.min(H, end + meal));
                double first = arrival(e);
                back = Math.min(back, first);
                if (ranged) out = H;
                if (timeline != null && hit > 0) {
                    if (ranged && e.visible && crossing(s, e)) {
                        double rate = contactRate(s, e);
                        double lag = Snapshot.EnemyView.CLIENT_LAG;
                        double missed = Math.clamp(H - hit / rate, 0, lag);
                        timeline.add(0, lag - missed, rate);
                        timeline.add(lag, H, rate);
                    } else timeline.add(first, H, hit / (H - first));
                }
                continue;
            }
            double slowAt = e == foe && held > 0 ? at : H, duration = e == foe ? held : 0;
            if (e.webFeet || e.webHead) {
                slowAt = 0;
                duration = WebWindow.observed(e).ticks();
            }
            double change = to.sub(e.pos).length() - me.sub(e.pos).length();
            var path = new Reach(e.dist, e.maxReach(), end + meal);
            double closing = CLOSE_SPEED;
            Vec3 v = e.lead();
            double flat = Vec3.horizontalDistance(me, e.pos);
            if (flat > 0 && v.horizontalLength() > 0)
                closing = ((me.x() - e.pos.x()) * v.x() + (me.z() - e.pos.z()) * v.z()) / flat;
            double coast = Math.min(slowAt, 1 / (1 - Primitives.RUN_FRICTION));
            boolean hit = strike != null && start > 0;
            double recoil = hit && flat > 0 ? -strike.forward() * ((me.x() - e.pos.x()) * x + (me.z() - e.pos.z()) * z)
                    / (flat * Snapshot.EnemyView.CLIENT_LAG) : 0;
            double distance = path.gap;
            double rate = contactRate(s, e);
            while (path.time < H) {
                double next = H;
                if (path.time < coast) next = coast;
                if (path.time < slowAt) next = Math.min(next, slowAt);
                else if (path.time < slowAt + duration) next = Math.min(next, slowAt + duration);
                if (path.time < start) next = Math.min(next, start);
                else if (path.time < end) next = Math.min(next, end);
                double chase = path.time < coast ? closing
                        : path.time >= slowAt && path.time < slowAt + duration ? WebWindow.SPEED : CLOSE_SPEED;
                double move = path.time >= start && path.time < end ? change / (end - start) : 0;
                if (hit && path.time >= start && path.time < start + Snapshot.EnemyView.CLIENT_LAG) {
                    next = Math.min(next, start + Snapshot.EnemyView.CLIENT_LAG);
                    if (e == foe) chase = -strike.pushed() / Snapshot.EnemyView.CLIENT_LAG;
                    move += recoil;
                }
                path.advance(next, move - chase, timeline, rate);
                if (next == end) distance = path.gap;
            }
            loss += rate * path.exposed;
            before += rate * path.before;
            if (e == foe && distance > 0) reach = Math.min(path.returns, end + distance / CLOSE_SPEED);
            out = Math.max(out, path.left);
            back = Math.min(back, path.returns);
        }
        return new Opening.Step(delta, to, end, out, back, reach, loss, before);
    }

    private static final class Reach {
        private final double meal, min;
        double gap, time, exposed, before, left, returns;

        Reach(double distance, double reach, double meal) {
            gap = distance - reach;
            min = 2 * Ballistics.BODY_HALF_WIDTH - reach;
            this.meal = meal;
            left = gap > 0 ? 0 : H;
            returns = gap > 0 ? H : 0;
        }

        void advance(double next, double speed, Opening.Timeline timeline, double rate) {
            double after = Math.max(min, gap + speed * (next - time));
            double from = time, until = next;
            if (gap <= 0 && after > 0) {
                left = until = time - gap / speed;
                returns = H;
            } else if (gap > 0 && after <= 0) {
                returns = from = time - gap / speed;
            } else if (gap > 0) until = from;
            if (timeline != null) timeline.add(from, until, rate);
            exposed += until - from;
            before += Math.max(0, Math.min(until, meal) - from);
            time = next;
            gap = after;
        }
    }
}
