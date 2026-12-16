package io.github.noncontextual.playerecho.brain.mt;

import java.util.Arrays;

/**
 * 内核的键（perf_mt.md §3.2）：按写入顺序的一串字段，每个字段带一个标签（未命中时报的「哪一项变了」）。数值字段按位比较（double 取原始位，
 * -0.0 与 0.0 不同、NaN 按位）；引用字段按身份比较。按实例记忆的输入，要把实例在原地会变的属性另写成数值字段（L-099：数量、耐久、组件），
 * 只写引用会把「同一个物品堆被 decrement 到 0」当成命中。反复使用，不按 tick 新建。
 */
public final class MtKey {
    public static final String SHAPE = "shape";
    private long[] v = new long[16];
    private Object[] r = new Object[16];
    private String[] t = new String[16];
    private boolean[] ref = new boolean[16];
    private int n;

    public MtKey clear() {
        Arrays.fill(r, 0, n, null);
        n = 0;
        return this;
    }

    private void grow() {
        if (n < v.length) return;
        int c = v.length * 2;
        v = Arrays.copyOf(v, c);
        r = Arrays.copyOf(r, c);
        t = Arrays.copyOf(t, c);
        ref = Arrays.copyOf(ref, c);
    }

    public MtKey l(String tag, long x) {
        grow();
        v[n] = x;
        r[n] = null;
        t[n] = tag;
        ref[n++] = false;
        return this;
    }

    public MtKey d(String tag, double x) {
        return l(tag, Double.doubleToRawLongBits(x));
    }

    public MtKey f(String tag, float x) {
        return l(tag, Float.floatToRawIntBits(x));
    }

    public MtKey b(String tag, boolean x) {
        return l(tag, x ? 1 : 0);
    }

    public MtKey o(String tag, Object x) {
        grow();
        v[n] = 0;
        r[n] = x;
        t[n] = tag;
        ref[n++] = true;
        return this;
    }

    /** null = 相同；否则第一个不同字段的标签，字段数或字段种类不同报 {@link #SHAPE} */
    public String diff(MtKey o) {
        int m = Math.min(n, o.n);
        for (int i = 0; i < m; i++) {
            if (t[i] != o.t[i] || ref[i] != o.ref[i]) return SHAPE;
            if (ref[i] ? r[i] != o.r[i] : v[i] != o.v[i]) return t[i];
        }
        return n == o.n ? null : SHAPE;
    }
}
