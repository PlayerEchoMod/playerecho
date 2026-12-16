package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * D1 keepAllyBlocks（docs/design/nav_batch3.md §3）：谁在路上放了哪一格（垫柱、搭路、阶梯的块）。世界 + 格 → 放的兵、阵营键、方块种类、放时那条路的编号、tick。
 * 别的同阵营兵放下不到 TTL tick、或放它的那条路还在跑：别人不能挖；自己放的：那条路还在跑时不能挖。纯数据，只在服务端主线程用（唯一一份归 route/Reservations.allyBlocks()，根包 AllyBlocks 是入口）
 */
public final class AllyBlockTable {
    public static final int TTL = 200, SWEEP_EVERY = 100;
    /** 兵没有在跑的路 */
    public static final int NO_PATH = -1;

    public enum Verdict { FREE, ALLY, OWN }

    private record Entry(UUID owner, String side, Object block, int serial, int tick) {}

    private final Map<String, Map<Long, Entry>> worlds = new HashMap<>();
    /** 每名兵在跑的路的编号（没有路时不在表里） */
    private final Map<UUID, Integer> active = new HashMap<>();
    private int sweptAt = Integer.MIN_VALUE / 2, size;

    /** 登记一格；同一格已有同种方块的记录不覆盖（先放的算）。返回是否新记了一条 */
    public boolean record(String world, long pos, UUID owner, String side, Object block, int serial, int now) {
        MtGuard.check("AllyBlockTable.record");
        Map<Long, Entry> m = worlds.computeIfAbsent(world, k -> new HashMap<>());
        Entry e = m.get(pos);
        if (e != null && e.block().equals(block)) return false;
        if (e == null) size++;
        m.put(pos, new Entry(owner, side, block, serial, now));
        if (now - sweptAt >= SWEEP_EVERY) sweep(now);
        return true;
    }

    /** 这名兵现在在跑的路的编号；NO_PATH = 没有 */
    public void active(UUID owner, int serial) {
        MtGuard.check("AllyBlockTable.active");
        if (serial == NO_PATH) active.remove(owner);
        else active.put(owner, serial);
    }

    /** 记下的方块种类；没有记录为 null */
    public Object block(String world, long pos) {
        Map<Long, Entry> m = worlds.get(world);
        Entry e = m == null ? null : m.get(pos);
        return e == null ? null : e.block();
    }

    /** 放的兵；没有记录为 null（GameTest 归属用） */
    public UUID owner(String world, long pos) {
        Map<Long, Entry> m = worlds.get(world);
        Entry e = m == null ? null : m.get(pos);
        return e == null ? null : e.owner();
    }

    public void drop(String world, long pos) {
        MtGuard.check("AllyBlockTable.drop");
        Map<Long, Entry> m = worlds.get(world);
        if (m != null && m.remove(pos) != null) size--;
    }

    /** me（阵营键 mySide）现在能不能挖这一格：FREE 能；ALLY = 别的同阵营兵的块还在保护期；OWN = 自己的、放它的路还在跑 */
    public Verdict verdict(String world, long pos, UUID me, String mySide, int now) {
        Map<Long, Entry> m = worlds.get(world);
        Entry e = m == null ? null : m.get(pos);
        if (e == null) return Verdict.FREE;
        Integer cur = active.get(e.owner());
        boolean placing = cur != null && cur == e.serial();
        if (e.owner().equals(me)) return placing ? Verdict.OWN : Verdict.FREE;
        if (!Objects.equals(e.side(), mySide)) return Verdict.FREE;
        return placing || now - e.tick() <= TTL ? Verdict.ALLY : Verdict.FREE;
    }

    /** 清掉过了保护期、放它的路也不在跑的记录 */
    public void sweep(int now) {
        MtGuard.check("AllyBlockTable.sweep");
        sweptAt = now;
        for (Iterator<Map<Long, Entry>> wi = worlds.values().iterator(); wi.hasNext(); ) {
            Map<Long, Entry> m = wi.next();
            for (Iterator<Entry> it = m.values().iterator(); it.hasNext(); ) {
                Entry e = it.next();
                Integer cur = active.get(e.owner());
                if (now - e.tick() > TTL && (cur == null || cur != e.serial())) {
                    it.remove();
                    size--;
                }
            }
            if (m.isEmpty()) wi.remove();
        }
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public int size() {
        return size;
    }

    public void clear() {
        MtGuard.check("AllyBlockTable.clear");
        worlds.clear();
        active.clear();
        size = 0;
        sweptAt = Integer.MIN_VALUE / 2;
    }
}
