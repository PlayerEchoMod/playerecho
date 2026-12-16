package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/** 记录模式：转发给内层 Rng，按调用顺序记下（调用点, 方法, 返回值）；调用点取栈上第一个不实现 Rng 的帧 */
public final class RecordingRng implements Rng {
    public record Call(String site, String op, Object value) {}

    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final Rng inner;
    private final List<Call> calls = new ArrayList<>();

    public RecordingRng(Rng inner) {
        this.inner = inner;
    }

    public Rng inner() {
        return inner;
    }

    public List<Call> calls() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    private <T> T rec(String op, T value) {
        String site = WALKER.walk(s -> s.filter(f -> !Rng.class.isAssignableFrom(f.getDeclaringClass()))
                .findFirst()
                .map(f -> f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber())
                .orElse("?"));
        synchronized (calls) {
            calls.add(new Call(site, op, value));
        }
        return value;
    }

    @Override
    public double nextDouble() {
        return rec("nextDouble", inner.nextDouble());
    }

    @Override
    public float nextFloat() {
        return rec("nextFloat", inner.nextFloat());
    }

    @Override
    public int nextInt(int bound) {
        return rec("nextInt(" + bound + ")", inner.nextInt(bound));
    }

    @Override
    public long nextLong() {
        return rec("nextLong", inner.nextLong());
    }

    @Override
    public boolean nextBoolean() {
        return rec("nextBoolean", inner.nextBoolean());
    }

    @Override
    public double nextGaussian() {
        return rec("nextGaussian", inner.nextGaussian());
    }
}
