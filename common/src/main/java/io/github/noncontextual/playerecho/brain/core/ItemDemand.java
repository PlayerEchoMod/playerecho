package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;

/** 每样东西最近被要用它的那一招估了多少血，隔久了慢慢降（design/item_categories.md §10） */
public final class ItemDemand {
    /** 隔多少 tick 剩一半；这么近记过就不重算 */
    private static final double HALF_LIFE = 400;
    private static final int REFRESH = 10;

    private static final class Bid {
        double hp, current;
        long at = Long.MIN_VALUE, quoted = Long.MIN_VALUE, episode = Long.MIN_VALUE, requested = Long.MIN_VALUE;

        double memory(long now) {
            return at == Long.MIN_VALUE ? 0 : hp * Math.pow(0.5, Math.max(0, now - at) / HALF_LIFE);
        }
    }

    private long checked = Long.MIN_VALUE, urgent = Long.MIN_VALUE;
    private double early;

    private final Map<String, Bid> bids = new HashMap<>();

    public void want(String id, double hp, long now) {
        if (id == null || !(hp > 0)) return;
        Bid b = bids.computeIfAbsent(id, key -> new Bid());
        b.hp = Math.max(hp, b.memory(now));
        b.at = now;
    }

    /** SHIELDPACK1228 本拍的机会单列，不延长长期需求。同一段机会只提前检查一次，手忙未查时下拍仍须重新报价。 */
    public void offer(String id, double hp, long now, long episode, boolean packed) {
        if (id == null || !(hp > 0)) return;
        Bid b = bids.computeIfAbsent(id, key -> new Bid());
        b.current = b.quoted == now ? Math.max(b.current, hp) : hp;
        b.quoted = now;
        if (!packed) return;
        if (b.episode != episode) {
            b.episode = episode;
            b.requested = now;
        }
        if (b.requested <= checked) return;
        early = urgent == now ? Math.max(early, hp) : hp;
        urgent = now;
    }

    public double early(long now) {
        return urgent == now && checked < now ? early : 0;
    }

    public void checked(long now) {
        checked = now;
    }

    public double hp(String id, long now) {
        return score(id, now, 0, false);
    }

    /** HANDY1228 */
    public double score(String id, long now, double start, boolean ready) {
        Bid b = bids.get(id);
        if (b == null) return start;
        double loss = b.quoted == now ? b.current : 0;
        return Math.max(b.memory(now), ready ? start + loss : Math.max(start, loss));
    }

    public boolean fresh(String id, long now) {
        Bid b = bids.get(id);
        return b != null && b.at != Long.MIN_VALUE && now - b.at < REFRESH;
    }
}
