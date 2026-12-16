package io.github.noncontextual.playerecho.brain;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * P4 G2（perf_p4.md §3.2）：挂载上叠起来的门（Mount.gated）压平成一个数组：按叠门顺序逐个求值，遇到第一个假就停——与改前
 * {@code () -> old.getAsBoolean() && g.getAsBoolean()} 一层套一层的结果与求值序列相同，少掉每层一次接口调用。不可变：再叠一道门复制出新数组，
 * 同一个底座挂载各自再叠门（SoldierHost.skills 的 replaceAll）互不影响
 */
final class GateChain implements BooleanSupplier {
    private final BooleanSupplier[] parts;

    private GateChain(BooleanSupplier[] parts) {
        this.parts = parts;
    }

    /** old ∧ g（old 先求） */
    static BooleanSupplier and(BooleanSupplier old, BooleanSupplier g) {
        if (old instanceof GateChain c) {
            BooleanSupplier[] p = Arrays.copyOf(c.parts, c.parts.length + 1);
            p[c.parts.length] = g;
            return new GateChain(p);
        }
        return new GateChain(new BooleanSupplier[]{old, g});
    }

    @Override
    public boolean getAsBoolean() {
        for (BooleanSupplier g : parts) if (!g.getAsBoolean()) return false;
        return true;
    }
}
