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

    private ShieldFront() {}

    /** "对手 → from" 相对对手头朝向的水平夹角（度，0 = 正对，180 = 正背后）；重合时为 0 */
    public static double angle(Snapshot.EnemyView t, Vec3 from) {
        double dx = from.x() - t.pos.x(), dz = from.z() - t.pos.z();
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return 0;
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
