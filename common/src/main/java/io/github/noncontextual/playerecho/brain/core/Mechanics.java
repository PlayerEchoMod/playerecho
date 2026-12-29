package io.github.noncontextual.playerecho.brain.core;

/** 纯计算的原版机制（docs/SKILLS.md §2.2）；与旧 BotUnit 同为 float 运算，边界逐位相同 */
public final class Mechanics {
    private Mechanics() {}

    public static int cancelSlot(int selected, int count, java.util.function.IntPredicate differentStack) {
        for (int i = 1; i < count; i++) {
            int slot = (selected + i) % count;
            if (differentStack.test(slot)) return slot;
        }
        return (selected + 1) % count;
    }

    public static boolean ranged(String cls) {
        return "bow".equals(cls) || "crossbow".equals(cls);
    }

    // LOOP1226
    public static final int SPLASH_FALL = 3;
    private static final double REACH_XZ = 4, REACH_Y = 2, TOLERANCE = 0.3;

    public static double splashStrength(Vec3 impact, Vec3 feet, Vec3 eye, double gap) {
        return splashStrength(impact, feet, Math.max(0.5, (eye.y() - feet.y()) / 0.9), gap);
    }

    static double splashStrength(Vec3 impact, Vec3 feet, double height, double gap) {
        double x = Math.abs(impact.x() - feet.x()) - Thrown.HALF - Ballistics.BODY_HALF_WIDTH;
        double z = Math.abs(impact.z() - feet.z()) - Thrown.HALF - Ballistics.BODY_HALF_WIDTH;
        double y = Math.max(impact.y() - feet.y() - height, feet.y() - impact.y() - 2 * Thrown.HALF);
        if (x >= REACH_XZ || z >= REACH_XZ || y >= REACH_Y) return 0;
        double dx = Math.max(0, x - TOLERANCE), dy = Math.max(0, y - TOLERANCE), dz = Math.max(0, z - TOLERANCE);
        return Math.max(0, 1 - (gap + Math.sqrt(dx * dx + dy * dy + dz * dz)) / REACH_XZ);
    }

    public static Vec3 splashDrift(Snapshot s, double pitch) {
        var v = Thrown.POTION.launch(s.self.projectileMotion, s.self.onGround, s.self.yaw, pitch);
        return new Vec3(v.x() * SPLASH_FALL, 0, v.z() * SPLASH_FALL);
    }

    /** 原版盾的 block_delay_seconds 换算为 tick。 */
    public static final int SHIELD_DELAY = 5;

    /** 对手主手类别的满冷却 tick 数，按原版基础攻速（剑 1.6、斧 1.0、锤 0.6、三叉戟 1.1、其余按空手 4.0）；矛暂按剑，B1a 的 SwingWatcher 替换 */
    public static float attackCooldownTicks(String cls) {
        if (cls == null) return 5f;
        return switch (cls) {
            case "axe" -> 20f;
            case "mace" -> 20f / 0.6f;
            case "trident" -> 20f / 1.1f;
            case "sword", "spear" -> 12.5f;
            default -> 5f;
        };
    }

    /** 一件东西拿在主手的原版属性：满蓄力一下的基础伤害，两下之间的冷却 tick */
    public record Blade(double damage, float ticks) {
        /** 只知道类别时按钻石那一档 */
        static Blade of(String cls) {
            return new Blade(baseDamage(cls), attackCooldownTicks(cls));
        }
    }

    /** 武器类别满蓄力一下的基础伤害（原版属性，不计附魔与材质差；剑按钻石）；空手和其他类别 = 拳头 1。全仓唯一一张表（C4 WEAPONONE1212） */
    public static double baseDamage(String cls) {
        if (cls == null) return 1;
        return switch (cls) {
            case "sword" -> 7;
            case "axe", "trident" -> 9;
            case "mace" -> 6;
            case "spear" -> 5;
            default -> 1;
        };
    }

    /** 攻击冷却进度到 target 还要几 tick；perTick = 满冷却 tick 数（getAttackCooldownProgressPerTick） */
    public static int ticksToReady(float progress, float perTick, float target) {
        return progress >= target ? 0 : (int) Math.ceil((target - progress) * perTick - 1e-4f);
    }

    /**
     * 看得见的连续举盾 tick 数（REALISM §2 只用看得见的信息）：这一 tick 看不见就算观察中断、归零，重新看见后从 1 数起；没举盾归零
     */
    public static int seenBlocking(int prev, boolean visible, boolean blocking) {
        return visible && blocking ? prev + 1 : 0;
    }

    /** 空中到 END 时 fallDistance > 0 还要几 tick：下一 tick 按当前竖直速度移动，之后每 tick 先移动再 (v − 0.08) × 0.98 */
    public static int ticksToFall(double vy, double fallDistance) {
        if (fallDistance > 0) return 0;
        double v = vy;
        int k = 1;
        while (v >= 0 && k < 20) {
            v = Ballistics.nextFallVy(v);
            k++;
        }
        return k;
    }
}
