package io.github.noncontextual.playerecho.brain.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ATTN1211 串行注意（docs/design/kit_gym_1211.md §0）：每兵一条。一件事可被处理的 tick = max(首次看到 + 本事件反应, 上一件被注意到 + 不应期)；
 * 第一次登记时定下，之后不变，直到 clear。只有一件事时与改前一样快；几件事同时冒出来时后登记的依次往后排。不应期按 tier.reaction（reaction.json refractory）
 */
public final class AttentionQueue {
    private final Map<String, Long> at = new LinkedHashMap<>();
    private int refractory;

    public void refractory(int ticks) {
        refractory = Math.max(0, ticks);
    }

    /** key 这件事可被处理的 tick；ready = 首次看到 + 本事件自己的反应 */
    public long admit(String key, long ready) {
        Long v = at.get(key);
        if (v != null) return v;
        // 只按还在登记的事排队：被清掉（消失 / 处理完）的事不再占位
        long t = ready;
        for (long other : at.values()) t = Math.max(t, other + refractory);
        at.put(key, t);
        return t;
    }

    /** admit 比 ready 多等的 tick（没有队列 = 0） */
    public static int extra(AttentionQueue q, String key, long ready) {
        return q == null ? 0 : (int) (q.admit(key, ready) - ready);
    }

    public static void clear(AttentionQueue q, String key) {
        if (q != null) q.at.remove(key);
    }
}
