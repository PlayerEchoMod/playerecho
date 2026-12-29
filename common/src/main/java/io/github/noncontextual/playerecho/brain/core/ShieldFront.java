package io.github.noncontextual.playerecho.brain.core;

/**
 * 「在不在盾前」（0.9.3 F1；斧破盾、绕背、弓弩共用这一个判断）。原版 1.21.11 的规则（javap 核过 LivingEntity.getDamageBlockedAmount 与
 * BlocksAttacksComponent.DamageReduction.getReductionAmount）：受击者在用带 blocks_attacks 的物品且已举满 block_delay（盾 0.25 s = 5 tick），
 * 伤害来源位置（箭 / 烟花 = 命中时那支箭、那发烟花的位置）减受击者脚下位置、只取水平分量，与受击者头朝向（getRotationVector(0, headYaw)）的夹角
 * &gt; horizontal_blocking_angle（盾 90°）时不减伤，否则挡下。即挡正面 180° 扇区，边界 90° 本身算挡。来源位置未知时按 180° 不挡。
 * 远处射来的箭命中点在受击者朝射手的那一侧，所以按射手位置算夹角。
 */
public final class ShieldFront {
    /** 原版盾的 horizontal_blocking_angle（Items.SHIELD 的 DamageReduction 第一个参数） */
    public static final double BLOCK_ANGLE = 90;
    /** 不知道他会不会一直举着时，举盾的人挡得住的那一份 */
    public static final double COVER = 0.5;

    private ShieldFront() {}

    public static double opening(Snapshot s, Snapshot.EnemyView foe, ArrowProfile weapon) {
        if (!ShieldFront.raisedAt(foe, s.self.pos) || weapon != null && weapon.piercing() > 0) return 0;
        double age = Math.max(1, foe.raiseTicks);
        double left = foe.observedShieldDuration > age ? foe.observedShieldDuration - age : age;
        return Math.ceil(left) + 1;
    }

    // CONTACT1228
    public static Vec3 face(Snapshot s, Snapshot.ThreatView v, DiveForecast.Forecast f) {
        var hit = f.first();
        double x = hit.x() - hit.mx(), z = hit.z() - hit.mz();
        if (Math.hypot(x, z) < 1e-6) {
            x = v.pos.x() - s.self.pos.x();
            z = v.pos.z() - s.self.pos.z();
        }
        if (Math.hypot(x, z) < 1e-6) {
            Vec3 ahead = Ballistics.direction(s.self.yaw, 0);
            x = ahead.x() * DiveForecast.HALF;
            z = ahead.z() * DiveForecast.HALF;
        }
        return new Vec3(s.self.eye.x() + x, v.pos.y() + v.eyeHeight, s.self.eye.z() + z);
    }

    // GUARDSIDE1228
    private static final double ZERO_LENGTH = 1e-5F;

    public record Cover(double x, double z, int ready, int through) {
        public Cover(double x, double z, int ready) {
            this(x, z, ready, Integer.MAX_VALUE);
        }

        boolean active(int tick) { return tick >= ready && tick <= through; }

        public boolean blocks(double dx, double dz, int tick) {
            return active(tick) && (x * dx + z * dz >= 0 || dx * dx + dz * dz < ZERO_LENGTH * ZERO_LENGTH);
        }
    }

    public static Cover cover(Snapshot s, Vec3 face, int turn) {
        return new Cover(face.x() - s.self.eye.x(), face.z() - s.self.eye.z(), lead(s, turn));
    }

    public static int turn(Snapshot s, Vec3 face, java.util.function.IntUnaryOperator estimate) {
        double yaw = Ballistics.yawTo(face.x() - s.self.eye.x(), face.z() - s.self.eye.z());
        return turn(yaw, s.self.yaw, estimate);
    }

    public static int turn(double front, double yaw, java.util.function.IntUnaryOperator estimate) {
        double angle = Math.abs(Angles.wrap(front - yaw)) - BLOCK_ANGLE;
        return angle <= 0 ? 0 : Ballistics.turnTicks(estimate, angle);
    }

    // CONTACT1228
    public static int lead(Snapshot s, int turn) {
        if (ItemUse.raising(s.self)) return Math.max(turn, Mechanics.SHIELD_DELAY - s.self.useTicks);
        return Math.max(turn, Mechanics.SHIELD_DELAY + (s.self.usingItem ? 1 : 0)) + 1;
    }

    /** "对手 → from" 相对对手头朝向的水平夹角（度，0 = 正对，180 = 正背后）；重合时为 0 */
    public static double angle(Snapshot.EnemyView t, Vec3 from) {
        return angle(t, from.x() - t.pos.x(), from.z() - t.pos.z());
    }

    // PASSGUARD1228
    public static boolean ready(Snapshot s, Snapshot.EnemyView t, double after) {
        if (t == null || !t.visible) return false;
        if (t.blocking) return true;
        long age = t.shieldFrame == Long.MIN_VALUE ? 0 : Math.max(0, s.tick - t.shieldFrame);
        return t.raising && t.raiseTicks + age + after >= Mechanics.SHIELD_DELAY;
    }

    public static boolean guarded(Snapshot s, Snapshot.EnemyView t, double after, double dx, double dz) {
        return ready(s, t, after) && angle(t, dx, dz) <= BLOCK_ANGLE;
    }

    private static double angle(Snapshot.EnemyView t, double dx, double dz) {
        double len = Math.hypot(dx, dz);
        if (len < ZERO_LENGTH) return 0;
        double yaw = Math.toRadians(t.headYaw);
        double lx = -Math.sin(yaw), lz = Math.cos(yaw);
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (dx * lx + dz * lz) / len))));
    }

    /** from 在对手盾挡得住的正面扇区里 */
    public static boolean inFront(Snapshot.EnemyView t, Vec3 from) {
        return angle(t, from) <= BLOCK_ANGLE;
    }

    /**
     * 远程射过去会被盾挡：看得见对手的举盾动画（raising，开始用就看得见；箭飞到时 5 tick 的格挡延迟已过）且 from 在它的正面扇区。
     * 盾在冷却（被斧打掉 100 tick）时原版用不了盾、吃东西时手上是食物，两种情形 raising 都为假，照常射
     */
    public static boolean raisedAt(Snapshot.EnemyView t, Vec3 from) {
        return t != null && t.visible && t.raising && inFront(t, from);
    }
}
