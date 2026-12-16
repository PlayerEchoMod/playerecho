package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 鞘翅逃逸的连续效用评估与自然航线调制：在平飞蛇形拉扯（WEAVE_GLIDE）、拉高重置（CLIMB_RESET）、
 * 高空抛珍珠落位（AERIAL_PEARL）、盘旋降落补状态（SPIRAL_LAND）之间按局势连续打分，
 * 并用平滑正弦压坡与战区牵引替代僵硬直线飞出加载区。
 */
public final class AirEscapeUtility {
    public enum Maneuver { WEAVE_GLIDE, CLIMB_RESET, AERIAL_PEARL, SPIRAL_LAND }

    public record Directive(Maneuver mode, double yaw, double pitch, double utility) {}

    private AirEscapeUtility() {}

    /**
     * 按当前位置、离起点距离、已爬升高度、最近威胁、是否有珍珠安全落点与习惯爬升倾向打分，返回最高效用动作及自然弯曲后的目标朝向。
     */
    public static Directive evaluate(Snapshot s, Vec3 origin, double baseYaw, double sideSign, long elapsed,
                                     boolean pressured, boolean boosting, boolean canRocket, boolean ate,
                                     boolean canPearl, boolean hasPearlPick, double climbBias) {
        double awayDist = origin == null ? 0 : s.self.pos.sub(origin).horizontalLength();
        double climbGain = origin == null ? 0 : s.self.pos.y() - origin.y();
        double nearest = nearestEnemy(s);
        double sign = sideSign < 0 ? -1.0 : 1.0;

        // 战区牵引：超过 28 格起平滑惩罚继续向外直窜，48 格附近强力引导转入盘旋降落或抛珍珠
        double tetherPenalty = Math.max(0, (awayDist - 28.0) / 14.0);
        double closeThreat = nearest < 10.0 ? (10.0 - nearest) / 10.0 : 0.0;

        // 1. 蛇形平飞拉扯（WEAVE_GLIDE）：中近距未脱压时主力，附带平滑 S 形横摆与微俯仰起伏
        double weaveU = 0.72 + (pressured ? 0.35 : -0.15) + (awayDist < PearlPlan.MIN_AWAY ? 0.30 : 0.0)
                - tetherPenalty - (ate ? 0.35 : 0.0) - Math.max(0, (climbGain - 16.0) / 25.0);
        double weaveAmp = pressured ? 24.0 : 14.0;
        double weaveYaw = Angles.wrapWithOffset(baseYaw + sign * weaveAmp * Math.sin(elapsed * 0.18));
        double weavePitch = (boosting ? AirEscape.CRUISE : 10.0) + 5.0 * Math.cos(elapsed * 0.14);

        // 2. 向上爬升重置（CLIMB_RESET）：有推进/烟花且高度未见顶、尤其贴身承压时高分，自然拉高甩开地面/追兵
        double climbU = Double.NEGATIVE_INFINITY;
        double climbYaw = baseYaw;
        double climbPitch = -40.0;
        if ((boosting || canRocket) && climbGain < AirEscape.CLIMB_PEAK_DY + 6.0 && awayDist < AirEscape.MAX_ESCAPE_DIST) {
            climbU = 0.52 + 0.28 * Math.clamp(climbBias, 0, 2) + 0.42 * closeThreat
                    - Math.max(0, (climbGain - 10.0) / 14.0) - 0.5 * tetherPenalty;
            climbYaw = Angles.wrapWithOffset(baseYaw + sign * 16.0 * Math.sin(elapsed * 0.14));
            climbPitch = -Math.clamp(34.0 + 8.0 * climbBias + 10.0 * closeThreat, 32.0, 56.0);
        }

        // 3. 高空抛珍珠落位（AERIAL_PEARL）：爬高后或脱压时直接抛向好方向落回地面补药/补状态
        double pearlU = Double.NEGATIVE_INFINITY;
        if (canPearl && hasPearlPick && !boosting) {
            double hpNeed = s.self.hp + s.self.absorption < 14.0 ? 0.30 : 0.0;
            pearlU = 0.48 + 0.032 * Math.max(0, climbGain) + 0.015 * Math.min(awayDist, 45.0)
                    + (pressured ? -0.10 : 0.35) + hpNeed + (ate ? 0.15 : 0.0);
        }

        // 4. 盘旋降落补状态（SPIRAL_LAND）：飞够距离、爬够高度、脱压或吃完苹果后平滑压坡回落地面
        double landU = Double.NEGATIVE_INFINITY;
        double landYaw = baseYaw;
        double landPitch = AirEscape.LAND_PITCH;
        // 脚下是岩浆（下界岩浆海、炸坑岩浆湖）：不在这里压坡降落，继续平飞 / 爬升飞出岩浆面再降
        if (!boosting && !s.buff.lavaBelow) {
            landU =0.25 + Math.max(0, (awayDist - 22.0) / 16.0) + Math.max(0, climbGain / 26.0)
                    + (pressured ? -0.25 : 0.42) + (ate ? 0.35 : 0.0) + (!canRocket ? 0.20 : 0.0);
            // 距起点较远时温和向场内侧旋，避免越飞越远
            double bank = awayDist >= AirEscape.MAX_ESCAPE_DIST * 0.85
                    ? 75.0 + 25.0 * Math.sin(elapsed * 0.12)
                    : 38.0 + 22.0 * Math.sin(elapsed * 0.15);
            landYaw = Angles.wrapWithOffset(baseYaw + sign * bank);
            if (origin != null && awayDist >= AirEscape.MAX_ESCAPE_DIST) {
                Vec3 back = origin.sub(s.self.pos);
                double inwardYaw = Ballistics.yawTo(back.x(), back.z());
                landYaw = Angles.wrapWithOffset(inwardYaw + sign * 42.0);
            }
            landPitch = 26.0 + 8.0 * Math.max(0, Math.min(1, climbGain / 20.0));
        }

        Directive best = new Directive(Maneuver.WEAVE_GLIDE, weaveYaw, weavePitch, weaveU);
        if (climbU > best.utility()) best = new Directive(Maneuver.CLIMB_RESET, climbYaw, climbPitch, climbU);
        if (pearlU > best.utility()) best = new Directive(Maneuver.AERIAL_PEARL, baseYaw, 10.0, pearlU);
        if (landU > best.utility()) best = new Directive(Maneuver.SPIRAL_LAND, landYaw, landPitch, landU);
        return best;
    }

    private static double nearestEnemy(Snapshot s) {
        double closest = Double.POSITIVE_INFINITY;
        for (var e : PearlPlan.visibleEnemies(s)) {
            if (e.located() && e.pos != null) closest = Math.min(closest, e.pos.sub(s.self.pos).horizontalLength());
        }
        return closest;
    }
}
