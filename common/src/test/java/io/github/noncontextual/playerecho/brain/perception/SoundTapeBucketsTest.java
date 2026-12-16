package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Hearing;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** P3a #4：SoundTape 分桶与原"每记一条整表 removeIf、since 全表过滤"逐条相同；响度粗筛不改随机抽数 */
class SoundTapeBucketsTest {
    /** 改前的实现原样搬来作对照 */
    private static final class Reference {
        record Entry(Object world, Hearing.Sound sound) {}

        final List<Entry> entries = new ArrayList<>();

        void add(Object w, Hearing.Sound s) {
            entries.removeIf(e -> e.sound().tick() < s.tick() - 8);
            entries.add(new Entry(w, s));
        }

        List<Hearing.Sound> since(Object w, long after) {
            List<Hearing.Sound> out = new ArrayList<>();
            for (Entry e : entries) if (e.world() == w && e.sound().tick() > after) out.add(e.sound());
            return out;
        }
    }

    @Test
    void bucketsMatchReferenceOnRandomStreams() {
        Object[] worlds = {new Object(), new Object(), new Object()};
        for (int seed = 0; seed < 50; seed++) {
            Random r = new Random(seed);
            Reference ref = new Reference();
            SoundTape.Buckets<Object> tape = new SoundTape.Buckets<>(8);
            long tick = r.nextInt(100);
            int id = 0;
            List<Hearing.Sound> got = new ArrayList<>();
            for (int step = 0; step < 3000; step++) {
                int op = r.nextInt(10);
                if (op < 5) {
                    Hearing.Sound s = new Hearing.Sound(tick, id++, r.nextDouble(), 0, 0, 1f, 16f);
                    Object w = worlds[r.nextInt(worlds.length)];
                    ref.add(w, s);
                    tape.add(w, s);
                } else if (op < 8) {
                    Object w = worlds[r.nextInt(worlds.length)];
                    // 上次 poll 可以是上一 tick、几 tick 前（LOD 跳过）或很久以前
                    long after = r.nextInt(4) == 0 ? Long.MIN_VALUE + r.nextInt(3) : tick - 1 - r.nextInt(r.nextBoolean() ? 3 : 30);
                    got.clear();
                    tape.since(w, after, got);
                    assertEquals(ref.since(w, after), got, "seed " + seed + " step " + step);
                } else {
                    // 有的 tick 没有声音，有的 tick 一下跳很远
                    tick += r.nextInt(6) == 0 ? r.nextInt(40) : r.nextInt(2);
                }
            }
        }
    }

    @Test
    void inaudibleNeverDrawsAndPerceiveAgrees() {
        Random r = new Random(9);
        long[] draws = {0};
        java.util.Random g = new java.util.Random(1);
        Rng counting = new Rng() {
            public double nextDouble() { draws[0]++; return g.nextDouble(); }
            public float nextFloat() { draws[0]++; return g.nextFloat(); }
            public int nextInt(int bound) { draws[0]++; return g.nextInt(bound); }
            public long nextLong() { draws[0]++; return g.nextLong(); }
            public boolean nextBoolean() { draws[0]++; return g.nextBoolean(); }
            public double nextGaussian() { draws[0]++; return g.nextGaussian(); }
        };
        int inaudible = 0;
        for (int i = 0; i < 20000; i++) {
            Hearing.Params p = new Hearing.Params(r.nextDouble() * 0.3, 0.2 + r.nextDouble(), 10, 1, 0.3, 0.2);
            Vec3 ear = new Vec3(r.nextGaussian() * 20, r.nextGaussian() * 5, r.nextGaussian() * 20);
            Hearing.Sound s = new Hearing.Sound(5, 1, r.nextGaussian() * 20, r.nextGaussian() * 5, r.nextGaussian() * 20,
                    (float) (r.nextDouble() * 2), r.nextInt(5) == 0 ? 0f : (float) (r.nextDouble() * 32));
            long before = draws[0];
            Hearing.Heard h = Hearing.perceive(s, ear, (float) (r.nextDouble() * 360), 3, p, counting);
            if (!Hearing.audible(s, ear, p)) {
                inaudible++;
                assertNull(h);
                assertEquals(before, draws[0]);
            } else assertTrue(draws[0] > before, "audible sounds reach the notice draw");
        }
        assertTrue(inaudible > 1000 && inaudible < 19000, "both branches exercised: " + inaudible);
    }
}
