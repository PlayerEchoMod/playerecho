package io.github.noncontextual.playerecho.brain.core;


import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/** 随机源；接口形式便于注入、记录（RecordingRng）和测试换成回放桩 */
public interface Rng {
    double nextDouble();

    float nextFloat();

    int nextInt(int bound);

    long nextLong();

    boolean nextBoolean();

    double nextGaussian();

    /** 经 of() 造出的随机源累计抽取次数（AC-CMD-1 决策记录按兵按 tick 取差值；只计数，不改序列） */
    long[] DRAWS = new long[1];

    /** 逐个转发给 g 的同名方法，java.util.Random 的序列与直接调用它相同；大脑工作线程上抽数直接抛异常（perf_mt.md §3.5 守卫） */
    static Rng of(RandomGenerator g) {
        return new Rng() {
            @Override
            public double nextDouble() {
                MtGuard.check("Rng.nextDouble");
                DRAWS[0]++;
                return g.nextDouble();
            }

            @Override
            public float nextFloat() {
                MtGuard.check("Rng.nextFloat");
                DRAWS[0]++;
                return g.nextFloat();
            }

            @Override
            public int nextInt(int bound) {
                MtGuard.check("Rng.nextInt");
                DRAWS[0]++;
                return g.nextInt(bound);
            }

            @Override
            public long nextLong() {
                MtGuard.check("Rng.nextLong");
                DRAWS[0]++;
                return g.nextLong();
            }

            @Override
            public boolean nextBoolean() {
                MtGuard.check("Rng.nextBoolean");
                DRAWS[0]++;
                return g.nextBoolean();
            }

            @Override
            public double nextGaussian() {
                MtGuard.check("Rng.nextGaussian");
                DRAWS[0]++;
                return g.nextGaussian();
            }
        };
    }

    static Rng seeded(long seed) {
        if (Centre.ON.get()) return Centre.RNG;
        return of(new SplittableRandom(seed));
    }

    /**
     * 只给 GameTest 的"最好的兵"夹具（UnitDraw.bestBotForTests）用：出兵抽习惯那一段在本线程打开，抽签一律取分布中心——
     * nextDouble = 0.5、nextGaussian = 0、nextInt(n) = n / 2：均匀取中点、正态 / 对数正态取中位、经验 / 份额取中位那一档。只在抽签期间开，运行时的随机不受影响
     */
    final class Centre {
        public static final ThreadLocal<Boolean> ON = ThreadLocal.withInitial(() -> false);
        public static final Rng RNG = new Rng() {
            public double nextDouble() {return 0.5;}
            public float nextFloat() {return 0.5f;}
            public int nextInt(int bound) {return bound / 2;}
            public long nextLong() {return 0;}
            public boolean nextBoolean() {return false;}
            public double nextGaussian() {return 0;}
        };

        private Centre() {}
    }
}
