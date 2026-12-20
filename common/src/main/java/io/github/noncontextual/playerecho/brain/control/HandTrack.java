package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Angles;
import io.github.noncontextual.playerecho.brain.core.Rng;

/**
 * 盯着一个会动的目标时的手（docs/design/hand_track_1219.md）。手有惯性：看到的目标慢几 tick，准星在目标身上就不动，偏出去才追，
 * 追的速度逐 tick 变。误差来自看晚了和估偏了，不来自每 tick 的抖动。
 */
final class HandTrack {
    /**
     * @param lag       看到的目标落后几 tick
     * @param lead      落后的那段补回来多少（0–1）
     * @param bias      估偏的标准差（× 目标半宽）
     * @param theta     估偏每 tick 回落多少
     * @param dead      偏多少以内不动手（× 目标半宽）
     * @param deadPitch 俯仰离瞄点多少度以内不动手，不超出目标的上下沿
     * @param gain      每 tick 追回偏差的比例
     * @param follow    跟着目标一起转的比例
     * @param ease      手速每 tick 向想要的手速靠多少
     * @param noise     手速的随机起伏（× 手速）
     */
    record Params(double lag, double lead, double bias, double theta, double dead, double deadPitch, double gain, double follow,
                  double ease, double noise) {}

    /** 手速低于它（度 / tick）且不用追时停手 */
    private static final double REST = 0.1;
    /** 目标一下挪开这么多度就当成新目标 */
    private static final double JUMP = 60;
    /** 俯仰离目标上下沿至少留多少（× 目标高度，不超过 EDGE_MAX 度） */
    private static final double EDGE = 0.2, EDGE_MAX = 2;

    private final Params p;
    private final Rng rng;
    private final double gain, ease;
    private boolean on;
    private double seenYaw, seenPitch, offYaw, offPitch, vYaw, vPitch;

    HandTrack(Params p, double speed, Rng rng) {
        this.p = p;
        this.rng = rng;
        gain = 1 - Math.pow(1 - p.gain(), 1 / speed);
        ease = 1 - Math.pow(1 - p.ease(), 1 / speed);
        offYaw = rng.nextGaussian();
        offPitch = rng.nextGaussian();
    }

    Params params() {
        return p;
    }

    void stop() {
        on = false;
    }

    /** 这一 tick 想转的 {偏航, 俯仰}（度）；接手时从上一 tick 的手速接着转 */
    double[] step(double yaw, double pitch, double desYaw, double desPitch, Aim.Box box, double lastYaw, double lastPitch) {
        double half = (box.yawHi() - box.yawLo()) / 2, mid = desYaw + (box.yawHi() + box.yawLo()) / 2;
        if (!on) {
            vYaw = lastYaw;
            vPitch = lastPitch;
        }
        if (!on || Math.abs(Angles.wrap(mid - seenYaw)) > JUMP) {
            seenYaw = mid;
            seenPitch = desPitch;
            on = true;
        }
        double a = 1 / (1 + p.lag()), moveYaw = a * Angles.wrap(mid - seenYaw), movePitch = a * (desPitch - seenPitch);
        seenYaw += moveYaw;
        seenPitch += movePitch;
        double keep = 1 - p.theta(), kick = Math.sqrt(1 - keep * keep), ahead = p.lead() * p.lag();
        offYaw = offYaw * keep + kick * rng.nextGaussian();
        offPitch = offPitch * keep + kick * rng.nextGaussian();
        double ey = Angles.wrap(seenYaw + ahead * moveYaw + offYaw * p.bias() * half - yaw);
        ey = Math.copySign(Math.max(0, Math.abs(ey) - p.dead() * half), ey);
        double at = seenPitch + ahead * movePitch + 0.6 * offPitch * p.bias() * half, edge = Math.min(EDGE_MAX, (box.pitchHi() - box.pitchLo()) * EDGE);
        double lo = Math.min(at, Math.max(at - p.deadPitch(), desPitch + box.pitchLo() + edge));
        double hi = Math.max(at, Math.min(at + p.deadPitch(), desPitch + box.pitchHi() - edge));
        double ep = pitch < lo ? lo - pitch : pitch > hi ? hi - pitch : 0;
        vYaw = speed(vYaw, ey, moveYaw);
        vPitch = speed(vPitch, ep, movePitch);
        return new double[]{vYaw, vPitch};
    }

    private double speed(double v, double error, double move) {
        v += ease * (gain * error + (error == 0 ? 0 : p.follow() * move) - v);
        v *= 1 + p.noise() * rng.nextGaussian();
        return error == 0 && Math.abs(v) < REST ? 0 : v;
    }
}
