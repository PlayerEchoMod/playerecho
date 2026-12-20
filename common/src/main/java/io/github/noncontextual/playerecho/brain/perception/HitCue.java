package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Hearing;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * ATTN1211 受击线索（docs/design/kit_gym_1211.md §0）：真人挨打知道的是方向（受击镜头偏转、箭飞来的方向），不知道射手多远。
 * 近战只保留接触点的水平方位；投射物只给方向，距离按 GUESS 格估
 */
public final class HitCue {
    private HitCue() {}

    /** A burst is a point, not a sighting of the player. Sound alone gives block precision. */
    public record Burst(Vec3 at, boolean particles) {}

    static Burst wind(Vec3 at, boolean particles) {
        return new Burst(particles ? at : net.minecraft.core.BlockPos.containing(at).getCenter(), particles);
    }

    public static Burst wind(ServerPlayer self, Seen vision, long after, java.util.List<Hearing.Sound> sounds) {
        SoundTape.windSince(self.level(), after, sounds);
        double nearest = Double.POSITIVE_INFINITY;
        Vec3 at = null;
        for (var sound : sounds) {
            double d = self.position().distanceToSqr(sound.x(), sound.y(), sound.z());
            if (sound.emitter() != self.getId() && d < sound.range() * sound.range() && d < nearest && !explained(self, vision, sound.emitter())) {
                nearest = d;
                at = new Vec3(sound.x(), sound.y(), sound.z());
            }
        }
        if (at == null) return null;
        double fog = Visibility.fogRange(self);
        return wind(at, nearest < fog * fog && vision.inCone(self, at) && Visibility.clear(self, self.getEyePosition(), at));
    }

    /** 放风弹的人我正看得见：这一声有了来源，不是看不见的人的线索（真人看见队友风弹起跳不会抬头去找人） */
    static boolean explained(ServerPlayer self, Seen vision, int emitter) {
        var e = self.level().getEntity(emitter);
        if (e == null) return false;
        Vec3 eye = e.getEyePosition();
        double fog = Visibility.fogRange(self);
        return self.distanceToSqr(eye) < fog * fog && vision.inCone(self, eye) && Visibility.clear(self, self.getEyePosition(), eye);
    }

    public static void flyingPearl(ServerPlayer self, ServerPlayer player, Seen vision, TargetMemory memory, int now) {
        for (var pearl : player.getEnderPearls()) {
            if (!memory.newPearl(pearl.getId()) || pearl.isRemoved() || !WorldScope.same(pearl, self) || pearl.getOwner() != player) continue;
            Vec3 at = pearl.position();
            double fog = Visibility.fogRange(self);
            boolean visible = self.distanceToSqr(at) < fog * fog && vision.inCone(self, at)
                    && Visibility.clear(self, self.getEyePosition(), at);
            if (visible) memory.pearl(now, player.getId(), pearl.getId(), visible, vec(at), vec(pearl.getDeltaMovement()), self.getY());
        }
    }

    private static io.github.noncontextual.playerecho.brain.core.Vec3 vec(Vec3 v) {
        return new io.github.noncontextual.playerecho.brain.core.Vec3(v.x, v.y, v.z);
    }

    /** 统一看不见目标的线索合并入口（受击 > 珍珠落地高显著事件） */
    public static io.github.noncontextual.playerecho.brain.core.Vec3 unseenCue(ServerPlayer self, LivingEntity target, Vec3 hitAt, int now) {
        if (hitAt != null) return vec(hitAt);
        if (target == null) return null;
        if (SoundTape.hasPearl()) {
            var sounds = new java.util.ArrayList<Hearing.Sound>(4);
            SoundTape.pearlSince(self.level(), now - 4, sounds);
            for (int i = sounds.size() - 1; i >= 0; i--) {
                var s = sounds.get(i);
                if (s.emitter() == target.getId() && self.position().distanceToSqr(s.x(), s.y(), s.z()) <= s.range() * s.range())
                    return new io.github.noncontextual.playerecho.brain.core.Vec3(s.x(), s.y(), s.z());
            }
        }
        return null;
    }

    /** 投射物受击时估的射手距离（格，设计值，待回放校准） */
    public static final double GUESS = 16;

    static Vec3 horizontal(Vec3 self, Vec3 from) {
        return new Vec3(from.x, self.y, from.z);
    }

    public static Vec3 at(ServerPlayer self, DamageSource src, LivingEntity attacker) {
        Entity direct = src == null ? null : src.getDirectEntity();
        if (direct == null || direct == attacker) return horizontal(self.position(), attacker.position());
        Vec3 v = direct.getDeltaMovement();
        double h = Math.sqrt(v.x * v.x + v.z * v.z);
        if (h < 1e-3) {
            Vec3 from = direct.position().subtract(self.position());
            h = Math.sqrt(from.x * from.x + from.z * from.z);
            if (h < 1e-3) return self.position();
            return self.position().add(from.x / h * GUESS, 0, from.z / h * GUESS);
        }
        return self.position().add(-v.x / h * GUESS, 0, -v.z / h * GUESS);
    }
}
