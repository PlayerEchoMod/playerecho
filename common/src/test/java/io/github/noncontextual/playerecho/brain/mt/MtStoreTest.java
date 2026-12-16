package io.github.noncontextual.playerecho.brain.mt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 带键结果缓冲区（perf_mt.md §3.2）：键对不上就现算；按实例的输入要带原地会变的属性（L-099）；
 * 同一段脚本在 brainThreads = 0 / 1 / N 下逐 tick 结果相同（§3.6 的论证：结果只取决于键是否相同）
 */
class MtStoreTest {
    @Test
    void keyDiffReportsTheFirstChangedFieldByTag() {
        Object a = new Object(), b = new Object();
        MtKey x = new MtKey().o("target", a).l("d", 2).d("pos", 1.5), y = new MtKey();
        y.o("target", a).l("d", 2).d("pos", 1.5);
        assertNull(x.diff(y));
        y.clear().o("target", a).l("d", 3).d("pos", 1.5);
        assertEquals("d", x.diff(y));
        y.clear().o("target", b).l("d", 2).d("pos", 1.5);
        assertEquals("target", x.diff(y), "references compare by identity");
        y.clear().o("target", a).l("d", 2).d("pos", 1.5).l("extra", 0);
        assertEquals(MtKey.SHAPE, x.diff(y));
        assertNotNull(new MtKey().d("v", 0.0).diff(new MtKey().d("v", -0.0)), "doubles compare by raw bits");
        MtKey big = new MtKey(), big2 = new MtKey();
        for (int i = 0; i < 100; i++) {
            big.l("i", i);
            big2.l("i", i);
        }
        assertNull(big.diff(big2), "keys grow past their initial capacity");
    }

    @Test
    void takeGivesTheResultOnlyForTheSameGenerationAndKeyAndOnlyOnce() {
        MtBuffer buf = new MtBuffer(0);
        Object result = new Object();
        buf.put(MtKernel.THREAT, "at", result, 10).l("d", 2);
        MtKey now = new MtKey().l("d", 2);
        assertNull(buf.take(MtKernel.THREAT, "at", now, 11));
        assertEquals(MtBuffer.NONE, buf.lastMiss, "an entry from another tick is no prefetch");
        buf.put(MtKernel.THREAT, "at", result, 10).l("d", 2);
        assertSame(result, buf.take(MtKernel.THREAT, "at", now, 10));
        assertNull(buf.lastMiss);
        assertNull(buf.take(MtKernel.THREAT, "at", now, 10), "a result is used once");
        buf.put(MtKernel.THREAT, "at", result, 12).l("d", 2);
        assertNull(buf.take(MtKernel.THREAT, "at", new MtKey().l("d", 5), 12));
        assertEquals("d", buf.lastMiss, "key mismatch → the caller recomputes");
        assertNull(buf.take(MtKernel.THREAT, "other", now, 12));
        assertEquals(MtBuffer.NONE, buf.lastMiss);
    }

    @Test
    void recordedArgumentsLiveUntilTheNextDecisionBegins() {
        MtBuffer buf = new MtBuffer(0);
        buf.begin(5);
        assertEquals(0, buf.nextCall(MtKernel.XHAIR));
        assertEquals(1, buf.nextCall(MtKernel.XHAIR));
        buf.record(MtKernel.XHAIR, 0, 4.5, 0);
        buf.record(MtKernel.XHAIR, 1, 3.0, 1);
        assertEquals(2, buf.recorded(MtKernel.XHAIR).size(), "the next fork reads what this decision recorded");
        buf.begin(5);
        assertEquals(2, buf.recorded(MtKernel.XHAIR).size(), "begin twice in one tick keeps the records");
        buf.begin(6);
        assertTrue(buf.recorded(MtKernel.XHAIR).isEmpty());
        assertEquals(0, buf.nextCall(MtKernel.XHAIR));
    }

    @Test
    void threadSwitchParsesAndRespectsAvailableProcessors() {
        assertEquals(Math.min(8, Math.max(0, Runtime.getRuntime().availableProcessors() - 1)), Mt.requested(null));
        assertEquals(0, Mt.requested("x"));
        assertEquals(0, Mt.requested("-3"));
        assertEquals(8, Mt.requested(" 8 "));
        assertEquals(0, Mt.effective(0));
        assertEquals(1, Mt.effective(1));
        assertEquals(Math.min(8, Runtime.getRuntime().availableProcessors()), Mt.effective(8));
        assertEquals("mt:pred:threat:hit", MtKernel.THREAT.key(null));
        assertEquals("mt:pred:threat:none", MtKernel.THREAT.key(MtBuffer.NONE));
        assertEquals("mt:pred:threat:miss:d", MtKernel.THREAT.key("d"));
    }

    // ---------------- 脚本：0 / 1 / N 逐 tick 相同 ----------------

    /** 原地会变的输入（模拟同一个物品堆被 decrement） */
    private static final class Stack {
        final int id;
        int count;

        Stack(int id, int count) {
            this.id = id;
            this.count = count;
        }
    }

    private static final class Unit {
        int target, d;
        Stack stack;
        final MtBuffer buf = new MtBuffer(0);
    }

    private static final class World {
        final int[] cells = new int[8];
        long version;
        final Unit[] units = new Unit[6];
        final Stack[] spare = new Stack[6];

        World() {
            for (int i = 0; i < cells.length; i++) cells[i] = i * 3 + 1;
            for (int i = 0; i < units.length; i++) {
                Unit u = units[i] = new Unit();
                u.target = i % cells.length;
                u.d = 1 + i % 3;
                u.stack = new Stack(i, 5 + i);
                spare[i] = new Stack(10 + i, 9 - i);
            }
        }
    }

    /** 内核：只读输入的纯函数 */
    private static long kernel(World w, Unit u) {
        return (long) w.cells[u.target] * 1_000_003L + u.d * 7919L + u.stack.count * 31L + u.stack.id * 101L;
    }

    private static MtKey key(MtKey k, World w, Unit u, boolean withCount) {
        k.l("target", u.target).l("d", u.d).o("stack", u.stack).l("cells", w.version);
        if (withCount) k.l("count", u.stack.count);
        return k;
    }

    /** 本兵 begin 里的脚本化变化（fork 之后、消费之前）：换目标、重抽 d、原地扣数量、换一个物品堆 */
    private static void begin(World w, Unit u, int tick, int i) {
        int r = (tick * 7 + i * 13) % 11;
        if (r == 0) u.target = (u.target + 1) % w.cells.length;
        else if (r == 1) u.d = 1 + (u.d + 1) % 3;
        else if (r == 2 && u.stack.count > 0) u.stack.count--;
        else if (r == 3) {
            Stack s = u.stack;
            u.stack = w.spare[i];
            w.spare[i] = s;
        }
    }

    private record Run(List<Long> out, int hits, int misses, Set<String> threads) {}

    private static Run run(int threads, boolean withCount) {
        World w = new World();
        List<Long> out = new ArrayList<>();
        int[] hits = {0}, misses = {0};
        Set<String> ran = Collections.synchronizedSet(new HashSet<>());
        MtKey now = new MtKey();
        for (int tick = 0; tick < 40; tick++) {
            final int t = tick;
            if (threads >= 1) {
                List<Runnable> tasks = new ArrayList<>();
                for (Unit u : w.units) tasks.add(() -> {
                    ran.add(Thread.currentThread().getName());
                    long v = kernel(w, u);
                    key(u.buf.put(MtKernel.THREAT, MtKernel.THREAT, v, t), w, u, withCount);
                });
                if (threads == 1) tasks.forEach(Runnable::run);
                else {
                    List<BrainWorker> ws = new ArrayList<>();
                    for (int k = 0; k < threads; k++) {
                        int lane = k;
                        ws.add(new BrainWorker(() -> {
                            for (int j = lane; j < tasks.size(); j += threads) tasks.get(j).run();
                        }, "mt-script-" + k));
                    }
                    ws.forEach(Thread::start);
                    for (BrainWorker bw : ws) assertDoesNotThrow(() -> bw.join(5000));
                }
            }
            for (int i = 0; i < w.units.length; i++) {
                Unit u = w.units[i];
                begin(w, u, tick, i);
                long v;
                Object got = threads == 0 ? null : u.buf.take(MtKernel.THREAT, MtKernel.THREAT, key(now.clear(), w, u, withCount), tick);
                if (got != null) {
                    v = (Long) got;
                    hits[0]++;
                } else {
                    v = kernel(w, u);
                    if (threads > 0) misses[0]++;
                }
                out.add(v);
                // DECIDE：前面的兵改了共享状态，后面的兵当 tick 就要看到（键里的 cells 版本号）
                if (v % 4 == 0) {
                    w.cells[(u.target + 3) % w.cells.length] += 1;
                    w.version++;
                }
            }
        }
        return new Run(out, hits[0], misses[0], ran);
    }

    @Test
    void scriptedSequenceIsIdenticalForZeroOneAndManyThreads() {
        Run zero = run(0, true), one = run(1, true), many = run(4, true);
        assertEquals(zero.out(), one.out());
        assertEquals(zero.out(), many.out());
        assertTrue(one.hits() > 0 && one.misses() > 0, "the script exercises both hit and recompute: " + one.hits() + "/" + one.misses());
        assertEquals(one.hits(), many.hits(), "hit or miss depends on the key only, not on the thread that computed it");
        assertTrue(many.threads().stream().allMatch(n -> n.startsWith("mt-script-")) && many.threads().size() > 1, String.valueOf(many.threads()));
    }

    @Test
    void identityOnlyKeyForAnInPlaceMutatedInputGivesWrongResults() {
        // L-099：同一个物品堆原地扣数量，键只有实例 → 当成命中，结果与现算不同；带上数量就对
        Run zero = run(0, false), identityOnly = run(1, false);
        assertNotEquals(zero.out(), identityOnly.out());
    }
}
