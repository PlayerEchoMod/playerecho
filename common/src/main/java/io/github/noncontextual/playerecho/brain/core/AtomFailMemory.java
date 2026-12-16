package io.github.noncontextual.playerecho.brain.core;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.EnumMap;

/**
 * 通用失败记忆（atoms_framework §2 失败 / §4 / §7.1 G1）：每兵一份（Brain 持有，经 SkillContext.fails 给技能）。
 * 键 =（原子种类, 目标键）：目标键是方块格（nav.Moves.pack）或实体 id；值 = 到期 tick，到期前同一原子不原样重试同一目标。
 * 寻路的失败边仍在 nav.FailMemory（那是规划概念）；原子失败时两边都写。纯数据，不读 Minecraft。
 * 记录口径（record / odds / worth）= 统一失败记忆（backoff_audit_1207 §6.1）；fail / failed 是旧口径，逐批迁完后删。
 * 作用域 = 持有这一份实例的一方：兵级失败在兵身上，首领级 / 军级的共享失败由那张共享表自己持有一份（§6.9）
 */
public final class AtomFailMemory {
    /** LEGS / CARRIER：推进契约判卡死（x1 §4 第 4 步）时，持有这一资源的技能在这一格连续没有推进（键 = 方块格） */
    public enum Kind { USE, PLACE, DIG, INV, PICKUP, RESTOCK_SITE, LEGS, CARRIER, NAV, UNSTICK, WEB_CUT, SKILL, STEP, PILLAR, EXIT, CLIMB, SIDE, TARGET, MENU, SHARED, BUILD }

    /** backoff_audit_1207 §6.1 */
    public static final double RETRY_COST = 0.5;

    private final EnumMap<Kind, Long2IntOpenHashMap> byKind = new EnumMap<>(Kind.class);

    /** kind 对 key 失败：until 之前 failed 返回 true；已有更晚的到期就保留更晚的 */
    public void fail(Kind kind, long key, int until) {
        Long2IntOpenHashMap m = byKind.computeIfAbsent(kind, k -> new Long2IntOpenHashMap());
        m.put(key, Math.max(until, m.getOrDefault(key, Integer.MIN_VALUE)));
    }

    /** now 时 kind 对 key 还在失败期内；过期的顺手删掉 */
    public boolean failed(Kind kind, long key, int now) {
        Long2IntOpenHashMap m = byKind.get(kind);
        if (m == null || !m.containsKey(key)) return false;
        if (now < m.get(key)) return true;
        m.remove(key);
        return false;
    }

    /** 两种口径合读（C4 FAILONE1212，constraints_audit_1212.md）：旧到期表未到期，或新记录按它自己记下的前提还不值得重试。不知道前提的读者用它，不删记录 */
    public boolean blocked(Kind kind, long key, int now) {
        if (failed(kind, key, now)) return true;
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        Rec r = m == null ? null : m.get(key);
        return r != null && odds(kind, key, r.premise, now, 0) < RETRY_COST;
    }

    /** 同上，知道前提的读者：有新记录只按它在 premise 下够不够 cost（FAILONE1212b），没有才看旧到期表 */
    public boolean blocked(Kind kind, long key, long premise, int now, double half, double cost) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        if (m != null && m.containsKey(key)) return !worth(kind, key, premise, now, half, cost);
        return failed(kind, key, now);
    }

    /** 未到期条数（诊断） */
    public int size(Kind kind, int now) {
        Long2IntOpenHashMap m = byKind.get(kind);
        if (m == null) return 0;
        m.long2IntEntrySet().removeIf(e -> now >= e.getIntValue());
        return m.size();
    }

    private static final class Rec {
        long premise;
        int at, strikes;
        double half;
    }

    private final EnumMap<Kind, Long2ObjectOpenHashMap<Rec>> recs = new EnumMap<>(Kind.class);

    /** kind 对 key 在前提 premise 下失败一次（§6.1）：同前提累加次数，前提不同从 1 重数 */
    public void record(Kind kind, long key, long premise, int now) {
        record(kind, key, premise, now, 0);
    }

    /** 同上，记下这次失败的半衰期（§6.7）：之后 odds / worth 不给 half 时用它 */
    public void record(Kind kind, long key, long premise, int now, double half) {
        Rec r = recs.computeIfAbsent(kind, k -> new Long2ObjectOpenHashMap<>()).computeIfAbsent(key, k -> new Rec());
        r.strikes = r.strikes > 0 && r.premise == premise ? r.strikes + 1 : 1;
        r.premise = premise;
        r.at = now;
        r.half = half;
    }

    /** 用记录时的半衰期（§6.7） */
    public double odds(Kind kind, long key, long premise, int now) {
        return odds(kind, key, premise, now, 0);
    }

    public boolean worth(Kind kind, long key, long premise, int now, double cost) {
        return odds(kind, key, premise, now, 0) >= cost;
    }

    /** 明确的事件让这条失败作废（§6.7，如被那名目标打中） */
    public void forget(Kind kind, long key) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        if (m != null) m.remove(key);
    }

    /** 名字的稳定键（§6.7 SKILL）：String.hashCode 跨 JVM 稳定 */
    public static long key(String name) {
        return name.hashCode();
    }

    /** 重试能成的把握（§6.1）：没记录 / 前提变了 = 1（记录删掉）；同前提 = 1 − 2^(−Δt / (half × strikes))；half ≤ 0 用记录时的 */
    public double odds(Kind kind, long key, long premise, int now, double half) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        Rec r = m == null ? null : m.get(key);
        if (r == null) return 1;
        double span = Math.max(1, half > 0 ? half : r.half) * r.strikes;
        int dt = Math.max(0, now - r.at);
        if (r.premise != premise || dt > 8 * span) {
            m.remove(key);
            return 1;
        }
        return 1 - Math.pow(2, -dt / span);
    }

    /** 值得重试（§6.1）：把握 ≥ cost；cost = cost(u) */
    public boolean worth(Kind kind, long key, long premise, int now, double half, double cost) {
        return odds(kind, key, premise, now, half) >= cost;
    }

    /** 尝试代价 ÷ 成功价值（§6.1）：RETRY_COST × 紧迫系数 u（剩余血量 / 空气比例，1 = 没有压力） */
    public static double cost(double u) {
        return RETRY_COST * Math.max(0, Math.min(1, u));
    }

    /** 同前提下 worth 转真的等待（tick，§6.1）：Δt* = half × strikes × log2(1 / (1 − cost)) */
    public static int retryIn(int strikes, double half, double cost) {
        double c = Math.max(0, Math.min(0.999, cost));
        return (int) Math.ceil(Math.max(1, half) * Math.max(1, strikes) * Math.log(1 / (1 - c)) / Math.log(2));
    }

    /** key 在同一前提下连续失败几次（0 = 没记录；诊断、测试） */
    public int strikes(Kind kind, long key) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        Rec r = m == null ? null : m.get(key);
        return r == null ? 0 : r.strikes;
    }

    /** 前提签名：字段按序折成一个 long */
    public static long sig(long... fields) {
        long h = 1125899906842597L;
        for (long f : fields) h = 31 * h + f;
        return h;
    }

    /** 邻域查询（§6.9）：kind 的记录里键满足 where、在前提 premise 下不值得重试的有一条就为真。遍历整类，只用在条数有上限的表上 */
    public boolean near(Kind kind, java.util.function.LongPredicate where, long premise, int now, double cost) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        if (m == null || m.isEmpty()) return false;
        for (long k : m.keySet().toLongArray()) if (where.test(k) && odds(kind, k, premise, now, 0) < cost) return true;
        return false;
    }

    /** 只清一类记录（换了情境：目标表重置） */
    public void clear(Kind kind) {
        Long2ObjectOpenHashMap<Rec> m = recs.get(kind);
        if (m != null) m.clear();
    }

    public void clear() {
        byKind.clear();
        recs.clear();
    }

    public static long cell(Vec3 p) {
        return sig((long) Math.floor(p.x()), (long) Math.floor(p.y()), (long) Math.floor(p.z()));
    }
}
