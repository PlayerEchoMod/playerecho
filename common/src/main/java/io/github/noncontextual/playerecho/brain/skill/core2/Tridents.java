package io.github.noncontextual.playerecho.brain.skill.core2;

import io.github.noncontextual.playerecho.brain.control.ShotLaunch;
import io.github.noncontextual.playerecho.brain.core.*;

import java.util.ArrayList;

/** One trajectory per release. Only the owner's inventory can confirm a pickup. */
final class Tridents {
    enum Phase { FLIGHT, STUCK, RETURNING, GONE }

    static final int SHAKE = 7, DESPAWN = 1200;
    static final double PICKUP = Ballistics.BODY_HALF_WIDTH + 1 + 0.25;

    static final class Cast {
        final WeaponProfile weapon;
        final int loyalty;
        final double floor;
        final int contact;
        Vec3 pos, velocity;
        Phase phase = Phase.FLIGHT;
        int age, stuck, shake;

        Cast(Snapshot s, int item, Snapshot.Flight aim, boolean hit, boolean actual) {
            var profile = s.inv.uses[item].arrow();
            var shot = ShotLaunch.of(s, profile, false);
            loyalty = profile.loyalty();
            weapon = item < s.inv.hotbarItems.length ? s.inv.weapons[item] : s.inv.otherWeapon;
            pos = shot.muzzle();
            var dir = actual ? Ballistics.direction(s.self.yaw, s.self.pitch) : Ballistics.direction(aim.yaw(), aim.pitch());
            velocity = dir.scale(shot.speed()).add(shot.launch());
            contact = hit && aim != null ? (int) Math.ceil(aim.ticks()) : -1;
            var t = s.target();
            floor = t != null && t.onGround ? t.pos.y() : t != null && Double.isFinite(t.lastFloor)
                    ? t.lastFloor : s.self.pos.y();
        }

        private Cast(Cast c) {
            weapon = c.weapon;
            loyalty = c.loyalty;
            floor = c.floor;
            contact = c.contact;
            pos = c.pos;
            velocity = c.velocity;
            phase = c.phase;
            age = c.age;
            stuck = c.stuck;
            shake = c.shake;
        }

        void step(Vec3 eye) {
            if (phase == Phase.GONE) return;
            age++;
            if (shake > 0) shake--;
            if (phase == Phase.STUCK) {
                if (loyalty > 0 && stuck > 4) phase = Phase.RETURNING;
                else {
                    if (++stuck >= DESPAWN) phase = Phase.GONE;
                    return;
                }
            }
            if (phase == Phase.RETURNING) {
                // ThrownTrident.tick pulls toward the eye before AbstractArrow moves.
                var d = eye.sub(pos);
                pos = pos.add(new Vec3(0, d.y() * 0.015 * loyalty, 0));
                velocity = velocity.scale(0.95);
                if (d.lengthSqr() > 0) velocity = velocity.add(d.scale(0.05 * loyalty / d.length()));
                pos = pos.add(velocity);
                velocity = velocity.scale(Ballistics.ARROW_DRAG);
                return;
            }
            if (velocity.y() < 0 && pos.y() + velocity.y() <= floor) {
                pos = pos.add(velocity.scale(Math.max(0, (floor - pos.y()) / velocity.y())));
                velocity = Vec3.ZERO;
                phase = Phase.STUCK;
                shake = SHAKE;
                return;
            }
            pos = pos.add(velocity);
            if (age == contact) {
                // ProjectileDeflection.REVERSE followed by the trident's impact damping.
                var v = velocity.scale(-0.5);
                velocity = new Vec3(v.x() * 0.02, v.y() * 0.2, v.z() * 0.02);
                if (loyalty > 0) phase = Phase.RETURNING;
            }
            velocity = velocity.scale(Ballistics.ARROW_DRAG).sub(new Vec3(0, Ballistics.ARROW_GRAVITY, 0));
        }

        boolean overlaps(Vec3 feet) {
            var d = pos.sub(feet);
            return Math.abs(d.x()) < PICKUP && Math.abs(d.z()) < PICKUP
                    && d.y() > -1 && d.y() < Ballistics.BODY_HALF_HEIGHT * 2 + 0.5;
        }

        // Intersect the chase the reflex already makes. It stops in reach,
        // so a spear on the far side of the target needs a separate route.
        int pickup(Snapshot s, double run) {
            var to = s.target().pos.sub(s.self.pos);
            double distance = to.horizontalLength();
            double chase = Math.max(0, distance - weapon.maxReach());
            var dir = distance == 0 ? Vec3.ZERO : new Vec3(to.x() / distance, 0, to.z() / distance);
            var copy = new Cast(this);
            for (int i = 1; i < Planner.WINDOW; i++) {
                copy.step(s.self.eye);
                if (copy.phase != Phase.STUCK || copy.shake > 0) continue;
                if (copy.overlaps(s.self.pos.add(dir.scale(Math.min(chase, run * i))))) return i;
            }
            return Planner.WINDOW;
        }

        // Even with a free path a dropped weapon cannot be used before
        // reaching the landing cell, waiting out shake and charging again.
        double earliest(Snapshot s, double run) {
            var copy = new Cast(this);
            while (copy.phase == Phase.FLIGHT && copy.age < Planner.WINDOW) copy.step(s.self.eye);
            double walk = Math.max(0, Vec3.horizontalDistance(s.self.pos, copy.pos) - PICKUP) / run;
            return Math.max(copy.age + SHAKE, walk) + Math.ceil(weapon.cooldown() - 0.5);
        }

        int arrival(Snapshot s) {
            if (loyalty == 0) return Planner.WINDOW;
            var copy = new Cast(this);
            for (int i = 1; i < Planner.WINDOW; i++) {
                copy.step(s.self.eye);
                if (copy.phase == Phase.RETURNING && copy.shake == 0 && copy.overlaps(s.self.pos)) return i;
            }
            return Planner.WINDOW;
        }
    }

    private final ArrayList<Cast> away = new ArrayList<>();
    private Cast drawing;
    private int uses, from;
    private long slots, tick;
    private boolean active;

    void draw(Snapshot s, int item, Snapshot.Flight aim) {
        active = true;
        drawing = new Cast(s, item, aim, aim != null && Planner.aligned(s, s.inv.uses[item].arrow(), aim), true);
        from = item;
        uses = s.inv.tridentUses;
        slots = s.inv.tridents;
        tick = s.tick;
    }

    void observe(Snapshot s, String name) {
        if (!active) return;
        if (drawing != null && !s.self.usingItem) {
            // ITEM_USED counts melee too. Only a charged use ending here can launch.
            if (s.inv.tridentUses > uses) {
                away.add(drawing);
                slots &= ~(1L << from);
                if (DebugCat.CHASE.on) ModLog.LOG.info("[loosed] {} {} {} {}", name, s.tick - 1, from, drawing.loyalty);
            }
            drawing = null;
        }
        for (int i = away.size() - 1; i >= 0; i--) {
            var c = away.get(i);
            for (long j = tick; j < s.tick && c.phase != Phase.GONE; j++) c.step(s.self.eye);
            if (c.phase == Phase.GONE || s.self.hp <= 0) away.remove(i);
        }
        // A returning stack fills the first free inventory slot. Several identical
        // tridents may be out together, so pair each observed arrival only once.
        long gained = s.inv.tridents & ~slots;
        int added = Long.bitCount(s.inv.tridents) - Long.bitCount(slots);
        while (gained != 0 && added-- > 0 && !away.isEmpty()) {
            int best = 0;
            for (int i = 1; i < away.size(); i++)
                if (away.get(i).pos.sub(s.self.pos).lengthSqr() < away.get(best).pos.sub(s.self.pos).lengthSqr()) best = i;
            away.remove(best);
            gained &= gained - 1;
        }
        tick = s.tick;
        slots = s.inv.tridents;
        active = drawing != null || !away.isEmpty();
    }

    static int firstFree(Snapshot s, int spent) {
        for (int i = 0; i < s.inv.mainCounts.length; i++)
            if (i == spent || s.inv.mainCounts[i] == 0) return i;
        return -1;
    }

    record Arrival(Cast cast, int ticks) {}

    Arrival next(Snapshot s) {
        Cast next = null;
        int earliest = Planner.WINDOW;
        for (var c : away) {
            int at = c.arrival(s);
            if (at < earliest) {
                next = c;
                earliest = at;
            }
        }
        return next == null ? null : new Arrival(next, earliest);
    }
}
