package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;

/**
 * 鞘翅这一路的纯计算（vexbot_mpr_1116 批 1 从 {@link ElytraFlight} 搬出，逐字不改）：两段式的停滑 / 切回时刻、顶点外推、目标预判、
 * 爬升变体的份额与射程、终切窗口。不持状态，{@link ElytraFlight} 静态导入后照原名调用
 */
final class ElytraTiming {
    private ElytraTiming() {}

    /** 两段式够得着的起飞水平距离（格）：第二段有同一发烟花剩下的推进，比只靠惯性滑远（原 14） */
    static final double STEEP_REACH = 20;

    /**
     * 两段式停滑时长（tick）：作者 owner_struct 各录像 p50 8–13、p90 13–28。抽法：8–13 均匀，两成再加 0–14 的长尾
     * （全体约 p50 11、p90 20）
     */
    static int stallTicks(io.github.noncontextual.playerecho.brain.core.Rng rng) {
        return 8 + rng.nextInt(6) + (rng.nextDouble() < 0.2 ? rng.nextInt(15) : 0);
    }

    /** 档 ≥ 2 的停留（AC-ELY-4）：作者 10-29 示范 20:29 成功 n = 21，p10 / p50 / p90 = 8 / 9 / 11；离散形状 AI 助手代定 */
    static int stallTicksOwner(io.github.noncontextual.playerecho.brain.core.Rng rng) {
        double u = rng.nextDouble();
        return u < 0.25 ? 8 : u < 0.60 ? 9 : u < 0.80 ? 10 : u < 0.95 ? 11 : 12;
    }

    /** 切回鞘翅前视线至少低头这么多（度）：作者 20:29 成功切回俯仰 p10 60，取略低于它 */
    static final double REOPEN_PITCH = 55;

    /** 第二段要同一发烟花剩下的推进（作者切回 → 终切 8 / 9 / 10 tick） */
    static final int ROCKET_LEG = 9;

    /** 切回右键 → 滑翔标志为真（右键下一 tick 生效、再下一 tick 空格边沿、第 3 tick 滑翔） */
    static final int OPEN_TICKS = 3;

    /**
     * 档 3 的切回时刻（AC-ELY-4）：展开落在顶点（顶点最高 → 摔落最深 → 重锤伤害最大），即自由下落 OPEN_TICKS tick 后 vy ≤ 0 的那一 tick；
     * 展开时同一发烟花剩余推进不够 ROCKET_LEG 时提前。leftAtOpen = 按平均寿命估的展开时剩余推进
     */
    static boolean apexRedeploy(double vy, int leftAtOpen) {
        double v = vy;
        for (int i = 0; i < OPEN_TICKS; i++) v = Ballistics.nextFallVy(v);
        return v <= 0 || leftAtOpen <= ROCKET_LEG;
    }

    /**
     * 切回鞘翅的状态门（AC-ELY-6）：档 3 = apexRedeploy；档 2 = 右键那一 tick vy ≤ 每段抽的 redeployVy（顶点区），同样在烟花剩余不够 ROCKET_LEG 时提前。
     * 档 2 的 redeployVy 由作者的停留换算：作者停滑那一 tick vy 中位 +1.03（20:29 成功），自由下落停 8 / 9 / 10 / 11 / 12 tick 后 vy
     * = +0.29 / +0.21 / +0.13 / +0.04 / −0.04，权重同 stallTicksOwner（AI 助手代定）。这样不论烟花多长、停滑起点 vy 多少，都在顶点区切回
     */
    static boolean redeployDue(int glideTier, double vy, int leftAtOpen, double redeployVy) {
        return glideTier >= 3 ? apexRedeploy(vy, leftAtOpen) : vy <= redeployVy || leftAtOpen <= ROCKET_LEG;
    }

    /** 作者停滑那一 tick 的 vy 中位（owner_elytra_demo_1029 §3.2，20:29 成功 n = 21） */
    static final double OWNER_STALL_VY = 1.03;

    static double redeployVyOwner(io.github.noncontextual.playerecho.brain.core.Rng rng) {
        double v = OWNER_STALL_VY;
        for (int n = stallTicksOwner(rng); n > 0; n--) v = Ballistics.nextFallVy(v);
        return v;
    }

    /**
     * 爬升 → 停滑的状态门（AC-ELY-6）：在往上冲（vy ≥ 0.6，作者 36/36 切甲时仍在上升）且满足其一就切胸甲：
     * ①现在停滑、自由上抛的顶点已高出预判目标脚下 needApex；②推进看到过（推进在时 vy 涨过 ≥ PLATEAU_DVY）、现在没了或 vy 不再涨（&lt; PLATEAU_DVY / tick，烟花对竖直速度的加成到头）。
     * 不按"烟花后第几 tick"：时长 1 / 2 / 3 的烟花与没放成都走这一条
     */
    static boolean stallDue(double vy, double lastVy, boolean sawBoost, boolean boosting, double apexAbove, double needApex) {
        if (vy < 0.6) return false;
        return apexAbove >= needApex || sawBoost && (!boosting || vy - lastVy < PLATEAU_DVY);
    }

    static final double PLATEAU_DVY = 0.05;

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

    /**
     * 作者 P(两段式 | 放了烟花，起飞时与目标水平距离)：打到玩家的烟花序列 < 8 格 9/17、≥ 8 格 3/15
     * （research/owner_elytra_mace.md §10，按距离分只有弱支持）；没放烟花的序列几乎不切换（1/129）
     */
    static double steepShare(double d) {
        return d < 8 ? 0.53 : 0.20;
    }

    /**
     * 档 3 两段式够得着终切窗口的起飞距离（预判位置）：切回鞘翅时离目标 ≤ 5 格，第二段才能近乎竖直俯冲（vy ≤ −1.5 要俯冲线 ≥ ~68°，高 14 格时水平 ≤ 5.5）。
     * 原版滑翔 + 烟花逐 tick 推演（爬升俯仰 = 档 3 规则，停滑到顶点）：起飞 14 格切回时 3.0 格、16 格 5.0、18 格 7.0（tools/sim/t3_twostage_reach.py）
     */
    static final double T3_REACH = 16;

    /** 烟花时长 1：第二段几乎没有剩余推进修横向误差（AC-ELY-6 最短寿命切回时剩余 ≈ 0），射程收到 12 格（AI 助手代定） */
    static final double T3_REACH_SHORT = 12;

    /** 档 3 远处两段式的爬升俯仰上限（最平）：−50° 时烟花竖直分量 1.15、4 tick 内顶点仍够 13 格（同一推演） */
    static final double T3_CLIMB_FLAT = -50;

    /** 档 3 选变体时看目标多少 tick 后的位置：作者起跳 → smash 中位 29 tick，减起跳 → 展开 3 tick（owner_elytra_demo_1029 §2） */
    static final int TWO_STAGE_AHEAD = 26;

    /** 档 3 两段式能不能到终切窗口：预判位置的水平距离 ≤ 射程 */
    static boolean twoStageReaches(double predictedHd, int flight) {
        return predictedHd <= (flight >= 2 ? T3_REACH : T3_REACH_SHORT);
    }

    /**
     * 档 3（完美体）选爬升变体（AC-P2-45 part 10 例外）：两段式在终切窗口里的命中更高（作者示范 0.83），够得着就选；
     * 目标太远 / 正在跑开、两段式到不了才斜飞。不读 steepScale
     */
    static boolean tier3TwoStage(Snapshot s) {
        if (s.target() == null) return false;
        // 同瞄点的档 3 外推（地面目标最多外推 15 tick：地面上的人走不了 26 tick 直线，AC-PRED-1）
        return twoStageReaches(io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, predicted(s, TWO_STAGE_AHEAD)), s.mace.fireworkFlight);
    }

    /** 这一趟爬升做不做两段式（档 ≤ 2）：每兵 elytra.steepScale × 作者份额，钳在 [0.05, 0.95]；档 3 见 tier3TwoStage（AC-P2-45） */
    static boolean drawTwoStage(io.github.noncontextual.playerecho.brain.core.Rng rng, double steepScale, double hd) {
        return rng.nextDouble() < Math.min(0.95, Math.max(0.05, steepScale * steepShare(hd)));
    }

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

    /** 档 3 照 apexRedeploy 还要停几 tick（自由下落推 vy，烟花剩余按每 tick 减 1） */
    static int ticksToApexOpen(double vy, int leftAtOpen) {
        return ticksToRedeploy(3, vy, leftAtOpen, 0);
    }

    /** 照 redeployDue 还要停几 tick */
    static int ticksToRedeploy(int glideTier, double vy, int leftAtOpen, double redeployVy) {
        int n = 0;
        while (n < 20 && !redeployDue(glideTier, vy, leftAtOpen - n, redeployVy)) {
            vy = Ballistics.nextFallVy(vy);
            n++;
        }
        return n;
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

    /**
     * 输入管线：这一 tick 决定的右键在下一 tick 开头执行（换上胸甲时脚在 a1），T + 1 决定的切锤 + 左键在 T + 2 开头执行（脚在 a2）。
     * 作者的"切甲 tick 高出 2.15、切锤 tick 0.62"对应 a1 / a2。档 3：a2 ∈ [0.5, 1.5]（低于 0.5 时出锤那一 tick 已着地，ac_p2_air_elytra_twostage 10-29 实测），
     * 一步跨过这个区间时取它上面那一 tick
     */
    static boolean terminalSwap(int swapTier, double above, double hd, double vy, double r, double vyMax, double h) {
        double v1 = Ballistics.nextFallVy(vy), v2 = Ballistics.nextFallVy(v1);
        double a1 = above + vy, a2 = a1 + v1, a3 = a2 + v2;
        boolean overhead = hd <= r && vy <= vyMax && above >= 1.0;
        return swapTier >= 3 ? overhead && a2 >= 0.5 && (a2 <= 1.5 || a3 < 0.5)
                : overhead && AirSmash.heightReached(above, vy, h);
    }
}
