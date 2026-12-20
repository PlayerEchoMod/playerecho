package io.github.noncontextual.playerecho.brain.core;


/**
 * B1a 连续视图的延迟（docs/SKILLS.md §3.7.2）：d = base（传输 + 插值）+ r_simple，每 resample tick 重抽一次 r_simple；
 * 返回的帧号单调不减（延迟变小时视图跳到更新的帧，变大时停在原帧等时间追上，不倒退）。每兵一份。
 */
public final class ViewDelay {
    private final int base;
    private final Dist simple;
    private final int resample;
    private int d = -1;
    /** 完全体：只剩传输与插值，没有 r_simple */
    public boolean instant;
    private long nextAt, last = Long.MIN_VALUE;

    public ViewDelay(int base, Dist simple, int resample) {
        this.base = base;
        this.simple = simple;
        this.resample = Math.max(1, resample);
    }

    /** 本 tick 读哪一帧（每 tick 调一次） */
    public long frame(long tick, Rng rng) {
        if (instant) {
            d = base;
            nextAt = tick;
        } else if (d < 0 || tick >= nextAt) {
            d = base + (int) Math.max(0, Math.round(simple.sample(rng)));
            nextAt = tick + resample;
        }
        long f = Math.max(last, tick - d);
        last = Math.min(f, tick);
        return last;
    }

    /** 最近一次 frame() 给出的帧离当时的 tick 差 */
    public int lag(long tick) {
        return last == Long.MIN_VALUE ? 0 : (int) (tick - last);
    }
}
