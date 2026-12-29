package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import io.github.noncontextual.playerecho.brain.perception.MobIndex;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.input.Sight;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** COMPOSE1227 */
public final class WeaponLane {
    static final double NEAR = 8.5;
    private static final boolean BOX_FIRST = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapSpearLane"));
    private final ArrayList<LivingEntity> nearby = new ArrayList<>();
    private final ArrayList<Player> players = new ArrayList<>();

    static boolean needed(BotUnit u, Snapshot s) {
        return !s.mace.weapons.isEmpty() && (u.target != null || !s.threats.isEmpty() || s.mace.lunge > 0);
    }

    List<Player> observe(ServerPlayer p, BotUnit u, Snapshot s, MeleeKeys.Neighbors frame) {
        List<Player> mates = frame == null ? null : frame.mates();
        if (!needed(u, s)) return mates;
        var m = s.mace;
        var eye = p.getEyePosition();
        var dir = p.getHeadLookAngle();
        double extension = Math.max(0, p.getKnownMovement().dot(dir));
        int slots = 0;
        double reach = 0;
        for (int i = 0; i < m.weapons.size(); i++) {
            var w = m.weapons.get(i);
            reach = Math.max(reach, w.maxReach() + w.margin() + extension);
            slots |= 1 << w.slot();
        }
        double radius = Math.max(NEAR, reach + 3);
        var bounds = new net.minecraft.world.phys.AABB(eye, eye.add(dir.scale(reach))).inflate(3);
        if (frame != null && frame.players() != null && radius <= NEAR) {
            var staged = frame.players();
            for (int i = 0; i < staged.size(); i++) {
                var e = staged.get(i);
                if (bounds.intersects(e.getBoundingBox())) nearby.add(e);
            }
        } else {
            PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), radius, e -> {
                if (e == p || !(e instanceof Player pl)) return;
                if (mates == null) players.add(pl);
                if (bounds.intersects(e.getBoundingBox())) nearby.add(e);
            });
        }
        MobIndex.box(p.level(), bounds, e -> true, nearby::add);
        boolean early = BOX_FIRST && !io.github.noncontextual.playerecho.brain.mt.Mt.on;
        m.blockedWeapons = blocked(nearby, slots, e -> early && Sight.seenBoxQuiet(p, e),
                e -> e.isAlive() && !e.isSpectator() && !e.isInvisibleTo(p) && !u.hostileTo(p, e)
                        && LosCache.canSee(p, e, IdleFacts.IDLE_MATE_LOS_TTL, false),
                e -> overlaps(p, e, m, eye, dir, extension));
        m.spearAllyAhead = m.blocked(m.spear);
        nearby.clear();
        return mates == null ? players : mates;
    }

    void clear() {
        nearby.clear();
        players.clear();
    }

    private static int overlaps(ServerPlayer p, LivingEntity e, MaceView m, Vec3 eye, Vec3 dir, double extension) {
        var body = Sight.seenBox(p, e);
        int hits = 0;
        for (int i = 0; i < m.weapons.size(); i++) {
            var w = m.weapons.get(i);
            var start = eye.add(dir.scale(w.minReach()));
            var end = eye.add(dir.scale(w.maxReach() + extension));
            var box = body.inflate(w.margin());
            if (box.contains(start) || box.clip(start, end).isPresent()) hits |= 1 << w.slot();
        }
        return hits;
    }

    public static <T> int blocked(List<T> candidates, int slots, Predicate<T> quiet, Predicate<T> visible,
                                  ToIntFunction<T> collision) {
        int result = 0;
        for (int i = 0; i < candidates.size() && result != slots; i++) {
            T e = candidates.get(i);
            boolean early = quiet.test(e);
            if (!early && !visible.test(e)) continue;
            int mask = collision.applyAsInt(e) & slots & ~result;
            if (mask != 0 && (!early || visible.test(e))) result |= mask;
        }
        return result;
    }
}
