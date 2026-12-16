package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Ballistics;

/**
 * 游泳的按键与朝向（docs/design/swimming.md §A）：和鞘翅一样「把身体对准要去的地方」。纯函数。
 * <p>原版运动学（swimming.md §1.3）：潜泳姿态（isSwimming）时水平只看偏航与前进键（travelInWater：疾跑 f = 0.9，每 tick 位移稳态 0.196 格），
 * 竖直只看俯仰：PlayerEntity.travel 每 tick vy += (d − vy) · e，d = 视线的 y 分量 = −sin(pitch)，e = d &lt; −0.2 ? 0.085 : 0.06；
 * 疾跑时没有水里的重力（applyFluidMovingSpeed 跳过），之后 vy × 0.8。稳态竖直位移 = d · e / (0.2 + 0.8e)：往下 0.317 d、往上 0.242 d 格 / tick。
 * 往上那一项只在眼前（脚 + 0.9）还有水或按着跳时才加：对着水面游会停在水面下，不会自己冲出水。
 * <p>所以：要的坡度 = 竖直差 / 水平差，换成 d = 坡度 × 0.196 / k，俯仰 = −asin(d)。几乎正上 / 正下（水平差 &lt; VERTICAL_R）时疾跑游泳转不过来，
 * 改成不疾跑的上浮 / 下沉：跳 = 往上游（LivingEntity.swimUpward +0.04），潜行 = 往下沉（knockDownwards −0.04）。
 */
public final class SwimSteer {
    private SwimSteer() {}

    public enum Mode { SWIM, FLOAT }

    /** 疾跑游泳的水平稳态位移（格 / tick） */
    public static final double H_SPEED = io.github.noncontextual.playerecho.brain.control.route.Primitives.SPRINT_SWIM_SPEED;
    /** 竖直稳态位移 = d × K（往上 / 往下；d ∈ [−0.2, 0] 时 e 也是 0.06，按 K_UP） */
    public static final double K_UP = 0.06 / (0.2 + 0.8 * 0.06), K_DOWN = 0.085 / (0.2 + 0.8 * 0.085);
    /**
     * 目标在这个水平距离以内、竖直差超过 VERTICAL_DY：按上浮 / 下沉处理（竖井、瀑布、气泡柱）。竖直差小的不改：漂浮是站立姿态，
     * 进不了一格高的水下缝（11-12：竖直差 0.5 时就改漂，兵在通道口站起来、顶在洞口外 300 tick）
     */
    public static final double VERTICAL_R = 0.8, VERTICAL_DY = 1.2;
    /** 俯仰上限：再陡原版也只是竖直分量饱和，转得太陡准星离开前方 */
    public static final double MAX_PITCH = 80;

    public static final class Out {
        public float yaw, pitch;
        public boolean forward, sprint, jump, sneak;
        public Mode mode;
    }

    /**
     * 脚在 (px, py, pz)，要去的脚点 (tx, ty, tz)。canSwim = 这一 tick 能疾跑游泳（档、饱食度 &gt; 6、没失明、没在用挡疾跑的物品）。
     * 返回的朝向是想要的朝向（由瞄准模型转过去）
     */
    public static Out steer(double px, double py, double pz, double tx, double ty, double tz, boolean canSwim, Out o) {
        double dx = tx - px, dz = tz - pz, dy = ty - py, dh = Math.sqrt(dx * dx + dz * dz);
        o.yaw = dh < 1e-6 ? o.yaw : (float) Ballistics.yawTo(dx, dz);
        o.jump = o.sneak = false;
        if (!canSwim || dh < VERTICAL_R && Math.abs(dy) > VERTICAL_DY) {
            o.mode = Mode.FLOAT;
            o.sprint = false;
            o.forward = dh > 0.35;
            o.jump = dy > 0.15;
            o.sneak = dy < -VERTICAL_DY && canSwim;
            o.pitch = (float) Math.max(-MAX_PITCH, Math.min(MAX_PITCH, Ballistics.pitchTo(dy, Math.max(dh, 0.5))));
            return o;
        }
        o.mode = Mode.SWIM;
        o.forward = true;
        o.sprint = true;
        o.pitch = (float) pitchFor(dy, dh);
        return o;
    }

    /** 竖直差 dy、水平差 dh 时的俯仰（度，正 = 低头）：让稳态坡度等于 dy / dh */
    public static double pitchFor(double dy, double dh) {
        double vs = dy / Math.max(dh, 0.5) * H_SPEED;
        double d = vs >= 0 || vs / K_UP >= -0.2 ? vs / K_UP : vs / K_DOWN;
        d = Math.max(-1, Math.min(1, d));
        double pitch = -Math.toDegrees(Math.asin(d));
        return Math.max(-MAX_PITCH, Math.min(MAX_PITCH, pitch));
    }

    /** 俯仰 pitch（度）时稳态每 tick 的竖直位移（单测与文档用） */
    public static double verticalSpeed(double pitchDeg) {
        double d = -Math.sin(Math.toRadians(pitchDeg));
        return d * (d < -0.2 ? K_DOWN : K_UP);
    }
}
