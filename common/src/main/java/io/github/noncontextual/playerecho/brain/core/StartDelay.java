package io.github.noncontextual.playerecho.brain.core;

/** A reaction pause once per non-combat movement episode, using its own random stream. */
public final class StartDelay {
    /** defaults.json follow.start（AG1128 R6 S-T9：数值只在 JSON，宿主按习惯读） */
    public record Params(double median0, double median3, double sigma, int min, int max) {}

    private final Rng rng;
    private final Params params;
    private boolean moving;
    private long until = -1;

    public StartDelay(Rng rng, Params params) {
        this.rng = rng;
        this.params = params;
    }

    public boolean waiting(long tick, boolean requested, boolean safe, double tier) {
        if (!requested) {
            moving = false;
            until = -1;
            return false;
        }
        if (!safe) {
            skip();
            return false;
        }
        if (!moving) {
            moving = true;
            double median = params.median0() * Math.pow(params.median3() / params.median0(), Math.max(0, Math.min(3, tier)) / 3);
            int delay = (int) Math.round(Math.max(params.min(), Math.min(params.max(), median * Math.exp(Math.max(0, params.sigma()) * rng.nextGaussian()))));
            until = tick + delay;
        }
        return until > tick;
    }

    /** Already moving or responding to combat: do not add another pause to that episode. */
    public void skip() {
        moving = true;
        until = -1;
    }

    public long wakeAt() {
        return until;
    }
}
