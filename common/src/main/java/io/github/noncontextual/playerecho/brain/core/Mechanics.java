package io.github.noncontextual.playerecho.brain.core;

/** 纯计算的原版机制（docs/SKILLS.md §2.2）；与旧 BotUnit 同为 float 运算，边界逐位相同 */
public final class Mechanics {
    private Mechanics() {}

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
