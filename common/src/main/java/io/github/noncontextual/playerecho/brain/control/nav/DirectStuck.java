package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 直走段的卡住判据（fix-designs R4-2，Navigator 直走用）：看身体水平位移，不看到目的地的距离。
 * 从锚点起水平位移不到 step × stuckTicks 格就记一 tick 没动，连着 stuckTicks tick 没动 = 卡住（这一段改用 A*）；
 * 位移够了锚点挪到当前位置、计数清零；离目的地不超过目标半径时不计数（已经到了）。
 * 原先按到目的地的距离 0.05 内没变小计数：兵已在目标半径内、或追同速移动的站位时距离本来不降，误判卡住起 0 扩展 / 1–4 步的微 A*
 * （ac_trail_follow_l_wall int3f：best 0.5–1.0 在 r2 目标内 directStuck 到 20，worst A* per unit 8）
 */
public final class DirectStuck {
    private double ax, az;
    private boolean anchored;
    private int count;

    /** 重新进直走：锚点与计数作废 */
    public void reset() {
        anchored = false;
        count = 0;
    }

    /**
     * 记本 tick：(x, z) 身体水平位置，d 离目的地水平距离，radius 目标半径（格），stuckTicks 连着多少 tick 没动算卡住，
     * step 每 tick 至少的平均水平位移（格）。返回 true = 卡住（锚点挪到当前位置、计数清零）
     */
    public boolean tick(double x, double z, double d, double radius, int stuckTicks, double step) {
        if (!anchored || d <= radius || Math.hypot(x - ax, z - az) >= step * stuckTicks) {
            anchor(x, z);
            return false;
        }
        if (++count < stuckTicks) return false;
        anchor(x, z);
        return true;
    }

    private void anchor(double x, double z) {
        ax = x;
        az = z;
        anchored = true;
        count = 0;
    }

    /** 连着没动的 tick 数（诊断） */
    public int count() {
        return count;
    }
}
