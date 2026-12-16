package io.github.noncontextual.playerecho.brain.core;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;

/**
 * 调试的开销（tick_profile.md §15 A）：debug 常常整局开着，所以 debug 本身要便宜（AG1128 S-T7 起 debug 只在本次开服有效，不进存档）。
 * <ul>
 * <li>{@link #diag()}：日志行以外的重诊断（物理审计 PhysicsAudit、起飞判断全量 liftTrace）只在 {@code dev diag} 开时做；
 * diag 默认关、不存盘（每次开服都关），{@code -Dplayerecho.debug=audit} 启动即开。</li>
 * <li>{@link Gate}：逐 tick / 逐采样重复的行按「兵 × 标签」限频：要紧的字段（签名）变了就打，没变的最多每 N tick 一行，
 * 下一行行尾附「(+k quiet)」= 中间压掉了几行。各标签的 N 与签名写在用它的地方。按内容去重的行（实机 `[leader] X attacks Y` 同一行 12063 次，TODO 4zal）
 * 用 {@link Gate#strict} + {@link Gate#line}：签名 = 这行的内容，FULL 时也限频。全模组只有这一个限频器（AG1128 R8.7 并入原 LogLimit）。</li>
 * </ul>
 * {@code -Dplayerecho.debug=full} 开全量调试。GameTest 的默认全量由构建配置注入。
 */
public final class Dbg {
    public static final boolean FULL = DebugCat.FULL.on || Boolean.getBoolean("playerecho.debugFull");
    /** dev diag（不存盘） */
    public static boolean diag = DebugCat.AUDIT.on;

    private static BooleanSupplier inputDebug = () -> false;
    private static Runnable quietCounter = () -> {};

    private Dbg() {}

    public static void wire(BooleanSupplier debug, Runnable counter) {
        inputDebug = debug;
        quietCounter = counter;
    }

    /** 重诊断要不要做：dev diag 开，或 FULL 时 debug 开 */
    public static boolean diag() {
        return diag || FULL && inputDebug.getAsBoolean();
    }

    /**
     * 一个标签的限频门。键 = 兵（玩家对象，弱引用：兵没了条目随之回收）；只在服务端线程用。
     * {@link #pass} 只看签名与 tick，不建字符串：调用方先过门、过了才拼这一行
     */
    public static final class Gate {
        public static final class Once {
            private final int limit;
            private final java.util.Set<String> seen = new java.util.HashSet<>();

            public Once(int limit) {
                this.limit = limit;
            }

            public synchronized boolean pass(String key) {
                return seen.size() < limit && seen.add(key);
            }
        }

        public static final class First {
            private int remaining;

            public First(int limit) {
                this.remaining = limit;
            }

            public synchronized boolean pass() {
                if (remaining <= 0) return false;
                remaining--;
                return true;
            }
        }

        private final int every;
        private final boolean strict;
        private final Map<Object, long[]> last = new WeakHashMap<>();
        private long quiet;

        public Gate(int every) {
            this(every, false);
        }

        private Gate(int every, boolean strict) {
            this.every = every;
            this.strict = strict;
        }

        /** FULL（GameTest）时也限频的门：实机刷屏的同一行（按内容去重） */
        public static Gate strict(int every) {
            return new Gate(every, true);
        }

        /** 按内容的一行：null = 不打；否则是要附在行尾的后缀（"" 或「 (+k quiet)」） */
        public String line(Object who, String text, long now) {
            return pass(who, text.hashCode(), now) ? suffix() : null;
        }

        /** 这一行要不要打：签名变了、这名兵第一次、或距上一行 ≥ every tick */
        public boolean pass(Object who, long sig, long now) {
            if (FULL && !strict) {
                quiet = 0;
                return true;
            }
            long[] l = last.get(who);
            if (l == null) {
                last.put(who, new long[]{sig, now, 0});
                quiet = 0;
                return true;
            }
            if (l[0] != sig || now < l[1] || now - l[1] >= every) {
                quiet = l[2];
                l[0] = sig;
                l[1] = now;
                l[2] = 0;
                return true;
            }
            l[2]++;
            quietCounter.run();
            return false;
        }

        /** 刚放行的那一行前面压掉的行数的行尾（没有为 ""）；紧接在 pass 返回 true 之后读 */
        public String suffix() {
            return quiet == 0 ? "" : " (+" + quiet + " quiet)";
        }
    }

    /** 签名拼接：把几个小整数 / 布尔压进一个 long（只用来比较相等，冲突只会多打一行或少打到下一个 N） */
    public static long sig(long h, long v) {
        return h * 31 + v;
    }

    public static long sig(long h, boolean v) {
        return h * 31 + (v ? 1 : 2);
    }
}
