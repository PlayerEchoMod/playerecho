package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/** 鞘翅这一路的纯计算：顶点外推、目标预判、停滑时修落点。不持状态，{@link ElytraFlight} 静态导入后照原名调用 */
final class ElytraTiming {
    private ElytraTiming() {}

    /** 第二段要同一发烟花剩下的推进（作者切回 → 终切 8 / 9 / 10 tick） */
    static final int ROCKET_LEG = 9;

    /** 切回右键 → 滑翔标志为真（右键下一 tick 生效、再下一 tick 空格边沿、第 3 tick 滑翔） */
    static final int OPEN_TICKS = 3;

    /**
     * 这一趟要的顶点（高出预判目标脚下，格）：档 3 = 13.2 固定（作者 20:29 成功顶点中位；试过 15.2 = p90，ac_ely_6 烟花 → 停滑 6 tick、切回 16–18 格，
     * 超出 AC-P2-33 的 ≤ 4 tick，AI 助手代定取中位）；档 2 = LogNormal(中位 13.2, σ 0.11)（作者 12.2 / 13.2 / 15.2）
     */
    static double drawNeedApex(int glideTier, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        return glideTier >= 3 ? 13.2 : 13.2 * Math.exp(0.11 * rng.nextGaussian());
    }

    /**
     * 档 3 换甲到接触至少 CRIT_LEAD tick（AC-CRIT-3）：右键换甲后手上是鞘翅（攻击速度 4、满冷却 5 tick），出手那一 tick 同 tick 切锤时原版按鞘翅的蓄力判暴击，
     * (k + 0.5) / 5 &gt; 0.9 要 k ≥ 5。换甲点按"g..g + 5 tick 内碰到"规划，所以档 3 的 g 抬到 5；多落的几 tick 也让摔落更深。档 0–2 照档表
     */
    static int critLead(int g, int smashTier, int swapTier) {
        return AirSmash.PERFECT_CRIT && AirSmash.CRIT_LEAD_ON && smashTier >= 3 && swapTier >= 2 ? Math.max(g, CRIT_LEAD) : g;
    }

    static final int CRIT_LEAD = 5;

    /** 档 3 远处两段式的爬升俯仰上限（最平）：−50° 时烟花竖直分量 1.15、4 tick 内顶点仍够 13 格（同一推演） */
    static final double T3_CLIMB_FLAT = -50;

    /**
     * 顶点门取离 needApex 最近的那一 tick：推进还在加速时，下一 tick 停的顶点按 vy 增量外推一步，取两者中点比（现在停与下一 tick 停哪个更接近要的高度）。
     * ac_ely_6 10-29：只看"现在"时一半回合多等 1 tick、切回 15.5–16 格且烟花 → 停滑 5 tick；整步外推又一律早 1 tick、切回只有 9–11 格
     */
    static double apexNearest(double y, double vy, double prevVy, boolean boosting, double pitch) {
        double now = apex(y, vy);
        if (!boosting || vy <= prevVy) return now;
        // 增量外推不超过烟花这一 tick 能给的（FireworkRocketEntity：v += L·0.1 + (L·1.5 − v)·0.5，L = 视线竖直分量）
        double l = Math.sin(Math.toRadians(-pitch));
        double v = Math.min(vy + (vy - prevVy), vy + l * 0.1 + (l * 1.5 - vy) * 0.5);
        return (now + apex(y + v, v)) / 2;
    }

    /** 自由上抛还有几 tick 到顶 */
    static int ticksToApex(double vy) {
        int n = 0;
        for (; n < 40 && vy > 0; n++) vy = Ballistics.nextFallVy(vy);
        return n;
    }

    /** 从 y、竖直速度 vy 起自由上抛（普通重力 / 阻力）的顶点高度 */
    static double apex(double y, double vy) {
        for (int k = 0; k < 40 && vy > 0; k++) {
            y += vy;
            vy = Ballistics.nextFallVy(vy);
        }
        return y;
    }

    /** 预判目标 k tick 后的位置（AC-ELY-5）：从看到的那一帧起 lag + k，档 0–2 截 15 */
    static Vec3 predicted(Snapshot s, double k) {
        Snapshot.EnemyView t = s.target();
        double lag = Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG);
        return MaceKit.ahead(s, t, lag + (s.predictTier >= 3 ? k : Math.min(15, k)));
    }

    /** 停滑惯性飘 n tick 后的水平位置（不滑翔：水平 × 0.91 / tick） */
    static Vec3 drifted(Snapshot s, int n) {
        double f = Ballistics.airDrift(n);
        return s.self.pos.add(new Vec3(s.self.vel.x() * f, 0, s.self.vel.z() * f));
    }

    /** 档 3 停滑（自由下落，原版空中 WASD 0.02 / tick）：把 n tick 后的落点修到预判位置上方，差 < 0.3 格松开（AC-ELY-5） */
    static void stallSteer(SkillRun r, IntentSink out, Snapshot s, int n) {
        Vec3 at = predicted(s, n + ROCKET_LEG), p = drifted(s, n);
        double dx = at.x() - p.x(), dz = at.z() - p.z();
        if (Math.hypot(dx, dz) < 0.3) return;
        out.submit(Intent.of(r).subPriority(r.subPriority() + 1).put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Steer(dx, dz)).put(Channel.JUMP, false)
                .put(Channel.SPRINT, false).put(Channel.SNEAK, false));
    }

}
