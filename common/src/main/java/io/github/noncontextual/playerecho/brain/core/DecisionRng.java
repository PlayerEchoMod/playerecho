package io.github.noncontextual.playerecho.brain.core;

import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/** A soldier's SplittableRandom stream, with a cursor that can be committed at a skill's roster slot. */
public final class DecisionRng implements Rng {
    private static final long GAMMA = 0x9e3779b97f4a7c15L;

    private static final class Cursor implements RandomGenerator {
        long seed;
        final SplittableRandom random;

        Cursor(long seed) {
            this.seed = seed;
            random = new SplittableRandom(seed);
        }

        @Override public long nextLong() {
            seed += GAMMA;
            return random.nextLong();
        }

        @Override public int nextInt() {
            seed += GAMMA;
            return random.nextInt();
        }
    }

    private final boolean draft;
    private final long initialSeed;
    private Cursor cursor;
    private int draws;

    private DecisionRng(long seed, boolean draft) {
        this.draft = draft;
        initialSeed = seed;
        if (!draft) cursor = new Cursor(seed);
    }

    public static Rng seeded(long seed) {
        return Rng.Centre.ON.get() ? Rng.Centre.RNG : new DecisionRng(seed, false);
    }

    public DecisionRng fork() { return new DecisionRng(cursor.seed, true); }

    public boolean commit(DecisionRng work) {
        MtGuard.check("DecisionRng.commit");
        if (work.draws == 0) return true;
        if (cursor.seed != work.initialSeed) return false;
        cursor = work.cursor;
        DRAWS[0] += work.draws;
        return true;
    }

    private Cursor draw() {
        if (draft) draws++;
        else {
            MtGuard.check("DecisionRng.draw");
            DRAWS[0]++;
        }
        if (cursor == null) cursor = new Cursor(initialSeed);
        return cursor;
    }

    @Override public double nextDouble() { return draw().nextDouble(); }
    @Override public float nextFloat() { return draw().nextFloat(); }
    @Override public int nextInt(int bound) { return draw().nextInt(bound); }
    @Override public long nextLong() { return draw().nextLong(); }
    @Override public boolean nextBoolean() { return draw().nextBoolean(); }
    @Override public double nextGaussian() { return draw().nextGaussian(); }
}
