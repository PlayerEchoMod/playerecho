package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.HabitView;

/**
 * 连续倒退搭路的档位阶梯（design/bridge_ladder_design.md §3，0.8.0 part 9）：纯函数，宿主（Navigator.bridgeRun）按它执行。
 * 档位定点击节奏、潜行提前量、瞄准抖动和能用哪些技巧；每兵习惯定选哪种技巧和偏好俯仰。god bridge（面朝前进）原版不可行，不在表里。
 * 档 2 是占位（作者搭路录像 n = 0，AI 助手代定）。
 */
public final class BridgeLadder {
    private BridgeLadder() {}

    public enum Tech {
        HOLD("hold", false, false), DIAG_HOLD("diagHold", true, false), NINJA("ninja", false, true), DIAG_NINJA("diagNinja", true, true);

        public final String key;
        public final boolean diag, ninja;

        Tech(String key, boolean diag, boolean ninja) {
            this.key = key;
            this.diag = diag;
            this.ninja = ninja;
        }
    }

    /**
     * 本档允许的技巧（设计稿 §3"档 1 只能 hold / diagHold，档 2 再加 ninja"；档 3 完美体只留最快的 ninja / 斜向 ninja——按住潜行在原版里
     * 不是最优，AI 助手代定，偏离设计稿"档 3 全开"）
     */
    public static boolean allowed(Tech t, int tier) {
        return switch (Math.max(1, Math.min(3, tier))) {
            case 1 -> t == Tech.HOLD || t == Tech.DIAG_HOLD;
            case 2 -> t != Tech.DIAG_NINJA;
            default -> t == Tech.NINJA || t == Tech.DIAG_NINJA;
        };
    }

    /** 基础权重（styles.json bridgeLadder.base 的缺省，AI 助手代定） */
    static final double[] BASE = {0.85, 0.15, 1.2, 0.6};

    /** 基础权重 × 每兵倍数，在本档允许的技巧里归一，按 u ∈ [0, 1) 取 */
    public static Tech pick(int tier, double[] base, double[] mult, double u) {
        Tech[] all = Tech.values();
        double sum = 0;
        for (Tech t : all) if (allowed(t, tier)) sum += base[t.ordinal()] * mult[t.ordinal()];
        double x = u * sum;
        Tech last = null;
        for (Tech t : all) {
            if (!allowed(t, tier)) continue;
            last = t;
            x -= base[t.ordinal()] * mult[t.ordinal()];
            if (x < 0) return t;
        }
        return last;
    }

    /**
     * 一名兵的搭路参数。clickEvery：0 = 按住右键（原版每 4 tick 重复），k ≥ 1 = 每 k tick 按一次；aimSd = 每块俯仰 / 偏航抖动（°）；
     * sneakErr = ninja 潜行时机误差（±tick，均匀整数）；lead = ninja 潜行提前量（下一 tick 越边预测超过它就按潜行，格）
     */
    public record Params(Tech tech, int tier, double pitch, double yawOff, int clickEvery, double aimSd, int sneakErr, double lead) {}

    /** 档 → 点击节奏 / 抖动 / 潜行时机（设计稿 §3 表） */
    public static Params params(Tech tech, int tier, double pitch, double yawOff) {
        int t = Math.max(1, Math.min(3, tier));
        return switch (t) {
            case 1 -> new Params(tech, 1, pitch, yawOff, 0, 2.0, 0, 0.27);
            case 2 -> new Params(tech, 2, pitch, yawOff, 2, 1.5, 2, -0.10);
            // 斜向 ninja 用 +0.10 时仿真 2 / 30 掉（ladder.py），完美体不掉：斜向退回 −0.10（AI 助手代定）
            default -> new Params(tech, 3, pitch, yawOff, 1, 1.0, 1, tech.diag ? -0.10 : 0.10);
        };
    }

    /** 按住潜行正后退的俯仰窗口（每 tick 点时 77.5–86°）、ninja 的（78–82°）、斜向按住（74.5–80.5°）、斜向 ninja（72.5–78.5°） */
    public static double clampPitch(Tech t, double pitch) {
        // 斜向两种共用习惯 diagPitch ~ N(76, 1.5)，按仿真各自的窗口中心平移（ladder.py：斜向按住 77.5、斜向 ninja 75.5；AI 助手代定）：
        // 斜向时视线在面所在平面上的横向落点 = 水平距离 × tan(偏航)，与俯仰无关，俯仰低就得退得更远才点得上，横向落点会出这块的面
        if (t == Tech.DIAG_HOLD) return Math.max(74.5, Math.min(80.5, pitch + 1.5));
        if (t.diag) return Math.max(72.5, Math.min(78.5, pitch - 0.5));
        if (t.ninja) return Math.max(78, Math.min(82, pitch));
        return Math.max(77.5, Math.min(86, pitch));
    }

    /** 从习惯解析：tier.bridge（缺省 2）、bridgeLadder.*、bridgeRun.pitch / yawOff */
    public static Params resolve(HabitView h) {
        int tier = (int) Math.round(h.required("tier.bridge"));
        double[] base = {h.num("bridgeLadder.base.hold", BASE[0]), h.num("bridgeLadder.base.diagHold", BASE[1]),
                h.num("bridgeLadder.base.ninja", BASE[2]), h.num("bridgeLadder.base.diagNinja", BASE[3])};
        double[] mult = {h.num("bridgeLadder.mHold", 1), h.num("bridgeLadder.mDiagHold", 1), h.num("bridgeLadder.mNinja", 1), h.num("bridgeLadder.mDiagNinja", 1)};
        String forced = h.str("bridgeLadder.tech", null);
        Tech tech = null;
        if (forced != null) for (Tech t : Tech.values()) if (t.key.equals(forced)) tech = t;
        if (tech == null) tech = pick(tier, base, mult, h.num("bridgeLadder.u", 0.5));
        double pitch, yawOff;
        if (tech.diag) {
            pitch = h.num("bridgeLadder.diagPitch", 76);
            yawOff = (h.num("bridgeLadder.diagLeft", 0) > 0.5 ? -1 : 1) * h.num("bridgeLadder.diagYaw", 45);
        } else {
            pitch = h.required("bridgeRun.pitch");
            yawOff = h.required("bridgeRun.yawOff");
        }
        return params(tech, tier, clampPitch(tech, pitch), yawOff);
    }

    /**
     * 准星落在脚下那块朝前进方向的面上的俯仰窗口（°）：身体中心越边 past、眼睛比那块顶面高 h、偏航偏离正后方 yawOff 时，
     * 视线水平走到面所在平面的距离 = past / cos(yawOff)，俯仰 ∈ [atan(h / d), atan((h + 1) / d)]；past ≤ 0 返回 null
     */
    public static double[] window(double past, double h, double yawOffDeg) {
        if (past <= 1e-6) return null;
        double d = past / Math.max(0.2, Math.cos(Math.toRadians(yawOffDeg)));
        return new double[]{Math.toDegrees(Math.atan(h / d)), Math.toDegrees(Math.atan((h + 1) / d))};
    }

    /** AC-BRIDGE-11 物理下限：放块间隔中位不能短于这个（tick） */
    public static double floorTicks(Tech t) {
        return switch (t) {
            case HOLD -> 15;
            case DIAG_HOLD -> 10.8;
            default -> 6;
        };
    }

    /** 这一 tick 是不是点击的一拍（节拍器：每 clickEvery tick 一拍，相位 beat0；按住右键的档恒 false）——准星何时到达不影响拍子 */
    public static boolean beat(Params p, long now, long beat0) {
        return p.clickEvery() >= 1 && Math.floorMod(now - beat0, p.clickEvery()) == 0;
    }

    /**
     * ninja 这一 tick 按不按潜行（仿真 bridge_sim.run 同式）：pred = past + max(v, 0)·(1 + err) + 0.1·[err ≥ 0]，pred &gt; lead 或不在地上就按
     */
    public static boolean ninjaSneak(Params p, double past, double along, int err, boolean onGround) {
        double pred = past + Math.max(along, 0) * (1 + err) + (err >= 0 ? 0.1 : 0);
        return pred > p.lead() || !onGround;
    }
}
