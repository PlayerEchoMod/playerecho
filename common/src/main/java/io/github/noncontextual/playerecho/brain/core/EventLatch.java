package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 离散事件锁存（docs/SKILLS.md §3.7.2）：事件在 tick 首次可观测，加一次判断性反应后才进决策。按 id 去重：
 * 同一 id 已在排队时新的同类事件不再入队（第一次的反应还在走）。每兵一份。
 */
public final class EventLatch {
    private record Pending(int id, long due) {}

    private final List<Pending> queue = new ArrayList<>();

    /** id 在 tick 可观测，reaction tick 后送达；已在排队的 id 忽略 */
    public void post(int id, long tick, int reaction) {
        for (Pending p : queue) if (p.id() == id) return;
        queue.add(new Pending(id, tick + Math.max(0, reaction)));
    }

    /** 本 tick 到期的 id（按入队顺序取出第一个满足 accept 的；不满足的到期项作废），没有为 −1 */
    public int poll(long tick, java.util.function.IntPredicate accept) {
        int out = -1;
        for (Iterator<Pending> it = queue.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (p.due() > tick) continue;
            it.remove();
            if (out < 0 && accept.test(p.id())) out = p.id();
        }
        return out;
    }

    public boolean pending(int id) {
        for (Pending p : queue) if (p.id() == id) return true;
        return false;
    }

    public void clear() {
        queue.clear();
    }
}
