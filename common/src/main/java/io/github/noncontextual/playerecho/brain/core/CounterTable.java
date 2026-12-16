package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 军队的反击记录（leader_commands §3；stance_v3 §2「首领先打不算」）：实体 UUID → 到期 tick。来源只有对方伤到本军兵（含自卫）或领袖，
 * 最后一次事件后 600 tick 到期。同一结构也装「首领正在打的」（LeaderArmy.leaderTargets，TTL 100）。不落盘；卸任时清空
 */
public final class CounterTable {
    public static final int TTL = 600;

    private final Map<UUID, Long> until = new HashMap<>();
    private final int ttl;

    public CounterTable() {
        this(TTL);
    }

    public CounterTable(int ttl) {
        this.ttl = ttl;
    }

    public void hit(UUID id, long now) {
        until.put(id, now + ttl);
    }

    public boolean has(UUID id, long now) {
        if (until.isEmpty() || id == null) return false;
        Long t = until.get(id);
        return t != null && t > now;
    }

    /** 到期 tick；没有记录为 Long.MIN_VALUE */
    public long until(UUID id) {
        Long t = until.get(id);
        return t == null ? Long.MIN_VALUE : t;
    }

    /** 把一个人从表里拿掉（他成了自己人：归属人换人，design/army_model.md §2.4） */
    public void forget(UUID id) {
        until.remove(id);
    }

    public void reset() {
        until.clear();
    }

    /** 未到期的条数；顺手删掉到期的 */
    public int size(long now) {
        for (Iterator<Long> it = until.values().iterator(); it.hasNext(); ) if (it.next() <= now) it.remove();
        return until.size();
    }
}
