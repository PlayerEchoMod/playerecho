package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 卡住兜底的计时（D，作者 11-08「找不到路或没有进展，过一段每兵 3–5 秒的时间就朝目标直接挖」，NAVIGATION §6）。
 * 锚点 = 开始计时那一 tick 的位置与离目的地的距离；离锚点水平走开 ≥ {@link #MOVED} 格、或离目的地比锚点时近 ≥ {@link #CLOSER} 格算有进展，重新计时。
 * 不在往够不着的目的地走（没有目的地、已经在目的地附近、正在改地形 / 排队 / 爬梯，调用方判）时清掉。纯数据，不读 Minecraft
 */
public final class StuckWatch {
    public static final double MOVED = 2.0, CLOSER = 1.5;
    private int delay;
    private double ax, az, ad = Double.NaN;
    private int since;

    public StuckWatch(int delay) {
        this.delay = delay;
    }

    public int delay() {
        return delay;
    }

    public void delay(int ticks) {
        delay = ticks;
    }

    /** 每 tick：active = 此刻在往一个还没到的目的地走；返回 true = 连续 delay tick 没有进展 */
    public boolean tick(double x, double z, double dist, boolean active, int now) {
        if (!active) {
            ad = Double.NaN;
            return false;
        }
        if (Double.isNaN(ad) || Math.hypot(x - ax, z - az) >= MOVED || dist <= ad - CLOSER) {
            anchor(x, z, dist, now);
            return false;
        }
        return now - since >= delay;
    }

    /** 从这里重新计时 */
    public void anchor(double x, double z, double dist, int now) {
        ax = x;
        az = z;
        ad = dist;
        since = now;
    }

    /** 挖开一格走进去之后：只给 after tick 看新开的口能不能走出路，还没走开就接着挖（不再等满 delay） */
    public void rearm(double x, double z, double dist, int now, int after) {
        anchor(x, z, dist, now - Math.max(0, delay - after));
    }
}
