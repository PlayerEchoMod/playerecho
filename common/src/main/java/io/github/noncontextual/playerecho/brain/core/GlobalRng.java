package io.github.noncontextual.playerecho.brain.core;

import java.util.Random;

/**
 * 迁移期的全局随机源（SKILLS.md §11.4 C0.5）：原先各类的 static Random 都指向 INSTANCE，调用点与调用顺序不变；
 * 目标可替换（set）或包一层记录（startRecording）。C5 起战斗抽签改每兵 Rng，不参与战斗的仍用这里。
 */
public final class GlobalRng implements Rng {
    public static final GlobalRng INSTANCE = new GlobalRng();

    private static volatile Rng target = Rng.of(new Random());

    private GlobalRng() {}

    public static Rng get() {
        return target;
    }

    public static void set(Rng rng) {
        target = rng;
    }

    public static void reset() {
        target = Rng.of(new Random());
    }

    public static synchronized RecordingRng startRecording() {
        if (target instanceof RecordingRng r) return r;
        RecordingRng r = new RecordingRng(target);
        target = r;
        return r;
    }

    /** 返回停止前的记录器；没在记录时返回 null */
    public static synchronized RecordingRng stopRecording() {
        if (!(target instanceof RecordingRng r)) return null;
        target = r.inner();
        return r;
    }

    @Override
    public double nextDouble() {
        return target.nextDouble();
    }

    @Override
    public float nextFloat() {
        return target.nextFloat();
    }

    @Override
    public int nextInt(int bound) {
        return target.nextInt(bound);
    }

    @Override
    public long nextLong() {
        return target.nextLong();
    }

    @Override
    public boolean nextBoolean() {
        return target.nextBoolean();
    }

    @Override
    public double nextGaussian() {
        return target.nextGaussian();
    }
}
