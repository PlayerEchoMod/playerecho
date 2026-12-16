package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;

/**
 * 本兵这一 tick 的运动阶段（movement_fit_o11 §2.8）：执行层（M5）每 tick 发布一份，战斗技能只读，不各自重算。
 * predicted = 预计轨迹（按 tick 的位置；没有为空表），只读。glideStalled：W4-F（Primitives.GLIDE_STALL_*）。
 */
public record MotionFact(Phase phase, long tick, Vec3 pos, Vec3 vel, java.util.List<Vec3> predicted, boolean glideStalled) {
    public enum Phase { GROUND, LAUNCH, GLIDE, ROCKET, FALLING, SWIMMING, PEARL_IN_FLIGHT }

    public static final MotionFact UNKNOWN = new MotionFact(Phase.GROUND, -1, Vec3.ZERO, Vec3.ZERO, java.util.List.of(), false);

    public MotionFact {
        predicted = predicted == null ? java.util.List.of() : java.util.List.copyOf(predicted);
    }

    public boolean airborne() {
        return phase == Phase.LAUNCH || phase == Phase.GLIDE || phase == Phase.ROCKET || phase == Phase.FALLING;
    }
}
