package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ListenerCount;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4c #3：EntityTrackerMixin.noViewer 按 ListenerCount 跳过 stopTracking(player) 后，追踪器的 listeners 与 stopTracking 的副作用次数逐步与改前相同。
 * 追踪器用小模型代替，照 1.21.11 字节码：updateTrackedStatus 的 add、stopTracking(player) 的 remove + entry.stopTracking、
 * stopTracking()（卸载）对每个 listener 调 entry.stopTracking 但不清 listeners。两份世界吃同一串随机操作：一份改前（noViewer 每次 stopTracking），
 * 一份改后（noop 时跳过）。L-099：计数挂在处理器上，处理器本身不变；会变的是各追踪器的 listeners，逐步比较
 */
class ListenerCountTest {
    static class Handler implements ListenerCount.Holder {
        int n;

        @Override
        public int playerecho$listening() {
            return n;
        }

        @Override
        public void playerecho$listening(int n) {
            this.n = n;
        }
    }

    /** 原版 EntityTracker 的模型；counted = 带 P4c 的计数钩子 */
    static final class Tracker {
        final Set<Object> listeners = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean retired;
        int sideEffects;

        void add(Object h, boolean counted) {
            boolean changed = listeners.add(h);
            if (counted) ListenerCount.added(h, changed, retired);
            if (changed) sideEffects++;
        }

        void stopTracking(Object h, boolean counted) {
            boolean changed = listeners.remove(h);
            if (counted) ListenerCount.removed(h, changed, retired);
            if (changed) sideEffects++;
        }

        void retire(boolean counted) {
            if (counted && !retired) {
                retired = true;
                ListenerCount.retire(listeners);
            }
            sideEffects += listeners.size();
        }

        /** 兵当观察者：改前每次 stopTracking；改后 noop 时跳过 */
        boolean noViewer(Object h, boolean fast) {
            if (fast && ListenerCount.noop(h, retired)) return true;
            stopTracking(h, fast);
            return false;
        }
    }

    @Test
    void skippingNeverChangesListenersOrSideEffects() {
        boolean was = ListenerCount.on;
        ListenerCount.on = true;
        ListenerCount.broken = false;
        try {
            Random rnd = new Random(0x4c3aL);
            int skipped = 0, ops = 0;
            for (int world = 0; world < 40; world++) {
                int players = 2 + rnd.nextInt(12);
                List<Handler> oldH = new ArrayList<>(), newH = new ArrayList<>();
                for (int i = 0; i < players; i++) {
                    oldH.add(new Handler());
                    newH.add(new Handler());
                }
                List<Tracker> oldT = new ArrayList<>(), newT = new ArrayList<>();
                for (int step = 0; step < 6_000; step++) {
                    int op = rnd.nextInt(100);
                    if (oldT.isEmpty() || op < 4) {
                        oldT.add(new Tracker());
                        newT.add(new Tracker());
                        continue;
                    }
                    int t = rnd.nextInt(oldT.size()), p = rnd.nextInt(players);
                    Tracker a = oldT.get(t), b = newT.get(t);
                    if (op < 30) {
                        // 原版 updateTrackedStatus（不是兵，或兵还没接管）：在范围内就 add，否则 stopTracking(player)
                        if (rnd.nextBoolean()) {
                            a.add(oldH.get(p), false);
                            b.add(newH.get(p), true);
                        } else {
                            a.stopTracking(oldH.get(p), false);
                            b.stopTracking(newH.get(p), true);
                        }
                    } else if (op < 33) {
                        // 卸载：追踪器 stopTracking()，偶尔重复调；退役后的追踪器仍可能被调用
                        a.retire(false);
                        b.retire(true);
                        if (rnd.nextInt(4) == 0) {
                            oldT.remove(t);
                            newT.remove(t);
                        }
                    } else if (op < 36) {
                        // 别处直接 stopTracking(player)（玩家卸载）
                        a.stopTracking(oldH.get(p), false);
                        b.stopTracking(newH.get(p), true);
                    } else {
                        a.noViewer(oldH.get(p), false);
                        if (b.noViewer(newH.get(p), true)) skipped++;
                    }
                    ops++;
                    assertEquals(a.sideEffects, b.sideEffects, "side effects at step " + step);
                    for (int i = 0; i < players; i++)
                        assertEquals(a.listeners.contains(oldH.get(i)), b.listeners.contains(newH.get(i)), "membership at step " + step);
                }
                for (int i = 0; i < players; i++) {
                    int live = 0;
                    for (Tracker tr : newT) if (!tr.retired && tr.listeners.contains(newH.get(i))) live++;
                    assertTrue(newH.get(i).n >= live, "count never below the live membership");
                }
            }
            assertFalse(ListenerCount.broken);
            assertTrue(ops >= 100_000 && skipped > 5_000, "ops " + ops + " skipped " + skipped);
        } finally {
            ListenerCount.on = was;
            ListenerCount.broken = false;
        }
    }

    @Test
    void offOrBrokenNeverSkips() {
        boolean was = ListenerCount.on;
        try {
            Handler h = new Handler();
            ListenerCount.on = false;
            assertFalse(ListenerCount.noop(h, false));
            ListenerCount.on = true;
            assertTrue(ListenerCount.noop(h, false));
            assertFalse(ListenerCount.noop(h, true), "retired tracker");
            assertFalse(ListenerCount.noop(new Object(), false), "handler without a count");
            ListenerCount.removed(h, true, false);
            assertTrue(ListenerCount.broken, "an unseen add shows up as a negative count");
            assertFalse(ListenerCount.noop(h, false));
        } finally {
            ListenerCount.on = was;
            ListenerCount.broken = false;
        }
    }
    /** 真人的处理器不计数（mixin_audit_1120 (1) 第 2 条）：增删与退役都不碰它的数，noop 对它恒为 false，也不会把计数弄坏 */
    @Test
    void realPlayerHandlersAreNotCounted() {
        boolean was = ListenerCount.on;
        try {
            ListenerCount.on = true;
            ListenerCount.broken = false;
            Handler real = new Handler() {
                @Override
                public boolean playerecho$counted() {
                    return false;
                }
            };
            ListenerCount.added(real, true, false);
            assertEquals(0, real.n, "adds on a real player's handler are not counted");
            assertFalse(ListenerCount.noop(real, false), "a real player's stopTracking is never skipped");
            ListenerCount.removed(real, true, false);
            ListenerCount.retire(List.of(real));
            assertFalse(ListenerCount.broken, "uncounted removes must not look like an unseen add");
        } finally {
            ListenerCount.on = was;
            ListenerCount.broken = false;
        }
    }
}
