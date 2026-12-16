package io.github.noncontextual.playerecho.brain.control.route;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 出水的出口认领（docs/design/water_exit.md §1「认领」）：在出水的兵登记自己选的出口（站点、从哪一格水上去、要放块 / 挖的格、预计到的 tick），
 * 别人找出口时按它算：同一个岸站点按预计到达的先后排队（每人占 SERVICE tick），要放块 / 挖的格只许一个人动（别人的出口也不许把它当上去的水格，
 * 也不许在别人要上去的那格水里放块）。同一军里的兵看得见彼此往哪游、会喊一声「这个台阶我上」（同 ClimbSlotTable 的名额：军队级的协调）。
 * <p>纯数据，只在服务端主线程用（唯一一份归 route/Reservations.exits()，根包 ExitClaims 是入口）。每名兵至多一条认领；TTL tick 不续就失效（死了、断线、换了状态没放掉）。
 * 查询代价：按格的哈希查一两次 + 那一格上的几条认领（一格上的人数就是排队的人数，通常 ≤ 8）
 */
public final class ExitClaimTable {
    /** 没有要改的格（WaterExit.NO 就是它） */
    public static final long NO = Reservations.NO_CELL;
    public static final int TTL = 20;
    /** 一个人从贴着岸到上去、让开站点的 tick（爬上去 ≈ 10、走开一格 ≈ 5，留余量） */
    public static final double SERVICE = 30;

    /**
     * stand / approach / work 为打包的格（work = NO 时没有要改的格）；exclusive = 放块 / 挖：站点也只许这一人用；eta = 预计到 approach 的 tick（绝对）；
     * pos = 在 stand 队里的位次（按它排先后；同一站点重新认领时保留较早的那个，R1126 H9）
     */
    static final class Claim {
        final UUID owner;
        final String world;
        final long stand, approach, work;
        final boolean exclusive;
        final double eta, pos;
        /** 最近一次续上的 tick（出水的兵每 tick 续一次：只改这一个数，不重建） */
        int tick;

        Claim(UUID owner, String world, long stand, long approach, long work, boolean exclusive, double eta, double pos, int tick) {
            this.owner = owner;
            this.world = world;
            this.stand = stand;
            this.approach = approach;
            this.work = work;
            this.exclusive = exclusive;
            this.eta = eta;
            this.pos = pos;
            this.tick = tick;
        }
    }

    private final Map<String, Long2ObjectOpenHashMap<ArrayList<Claim>>> cells = new HashMap<>();
    private final Map<UUID, Claim> mine = new HashMap<>();

    /** 登记 / 换掉 me 的认领（还是同一个站点：位次保留，R1126 H9） */
    public void claim(String world, UUID me, long stand, long approach, long work, boolean exclusive, double eta, int now) {
        Claim old = queued(world, me, stand, now);
        double pos = old == null ? eta : Math.min(old.pos, eta);
        release(me);
        Claim c = new Claim(me, world, stand, approach, work, exclusive, eta, pos, now);
        mine.put(me, c);
        var m = cells.computeIfAbsent(world, k -> new Long2ObjectOpenHashMap<>());
        add(m, stand, c);
        if (approach != stand) add(m, approach, c);
        if (work != NO && work != stand && work != approach) add(m, work, c);
    }

    private static void add(Long2ObjectOpenHashMap<ArrayList<Claim>> m, long cell, Claim c) {
        ArrayList<Claim> l = m.get(cell);
        if (l == null) m.put(cell, l = new ArrayList<>(2));
        l.add(c);
    }

    /** me 在 stand 上还没失效的认领（没有为 null） */
    private Claim queued(String world, UUID me, long stand, int now) {
        Claim c = mine.get(me);
        return c != null && c.stand == stand && c.world.equals(world) && now - c.tick <= TTL ? c : null;
    }

    /** 还在出水、出口没换：续上 */
    public void renew(UUID me, int now) {
        Claim c = mine.get(me);
        if (c != null) c.tick = now;
    }

    public void release(UUID me) {
        Claim c = mine.remove(me);
        if (c == null) return;
        var m = cells.get(c.world);
        if (m == null) return;
        for (long cell : new long[]{c.stand, c.approach, c.work}) {
            ArrayList<Claim> l = m.get(cell);
            if (l == null) continue;
            l.remove(c);
            if (l.isEmpty()) m.remove(cell);
        }
    }

    /** 这一格上别人的、还没失效的认领（顺手清掉失效的） */
    private ArrayList<Claim> at(String world, long cell, int now) {
        var m = cells.get(world);
        ArrayList<Claim> l = m == null ? null : m.get(cell);
        if (l == null) return null;
        for (int i = l.size() - 1; i >= 0; i--) {
            Claim c = l.get(i);
            if (now - c.tick > TTL) {
                l.remove(i);
                if (mine.get(c.owner) == c) mine.remove(c.owner);
                // 它登记的别的格一起清：只清这一格的话，失效的认领还挂在上去的水格上（workFree 也查那一格）
                for (long other : new long[]{c.stand, c.approach, c.work}) {
                    if (other == cell) continue;
                    ArrayList<Claim> o = m.get(other);
                    if (o != null && o.remove(c) && o.isEmpty()) m.remove(other);
                }
            }
        }
        if (l.isEmpty()) {
            m.remove(cell);
            return null;
        }
        return l;
    }

    /**
     * 从 approach 上 stand 这个岸站点、在 arrive（绝对 tick）到：要排多久。有人要在 stand 放块 / 挖、或要在 approach 这格水里放块 → +∞。
     * 其余按位次排（比我位次早的、同位次的按 UUID；我已在这个站点认领过就按我的位次，不因重找排到队尾）：前面的人一个接一个各占 SERVICE tick，我等到最后一个让开。
     * 我已到 approach（arrive ≤ now）时，预计早该办完（eta + SERVICE ≤ now）还没办完的认领不算在我前面（它不在门口；R1126 H9）
     */
    public double bankWait(String world, UUID me, long stand, long approach, double arrive, int now) {
        ArrayList<Claim> w = at(world, approach, now);
        if (w != null) for (Claim c : w) if (!c.owner.equals(me) && c.work == approach) return Double.POSITIVE_INFINITY;
        ArrayList<Claim> l = at(world, stand, now);
        if (l == null) return 0;
        Claim own = queued(world, me, stand, now);
        double at = own == null ? arrive : Math.min(own.pos, arrive);
        boolean here = arrive <= now;
        double[] ahead = new double[l.size()];
        int n = 0;
        for (Claim c : l) {
            if (c.owner.equals(me)) continue;
            if (c.exclusive && (c.stand == stand || c.work == stand)) return Double.POSITIVE_INFINITY;
            if (c.stand != stand) continue;
            if (here && c.eta + SERVICE <= now) continue;
            if (c.pos < at || c.pos == at && c.owner.compareTo(me) < 0) ahead[n++] = c.eta;
        }
        if (n == 0) return 0;
        java.util.Arrays.sort(ahead, 0, n);
        double free = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) free = Math.max(free, ahead[i]) + SERVICE;
        return Math.max(0, free - arrive);
    }

    /**
     * 要改动 work（放块 / 挖）、站 stand、贴着 approach 那格水动手：work、stand 两格都没有别人的认领（别人上岸的站点、上去的水格、要改的格都算）；
     * approach 不是别人要改的格，也不是别人放块 / 挖时贴着的那格水——一格水只容一个人贴着动手（11-15 canal_far：两名兵的放块出口在墙边隔一格，
     * 共用中间那格水，各自的身子挡在对方要放块的格里，漂了 700 tick 谁也没放下）
     */
    public boolean workFree(String world, UUID me, long work, long stand, long approach, int now) {
        for (long cell : new long[]{work, stand}) {
            ArrayList<Claim> l = at(world, cell, now);
            if (l != null) for (Claim c : l) if (!c.owner.equals(me)) return false;
        }
        ArrayList<Claim> l = at(world, approach, now);
        if (l != null) for (Claim c : l) if (!c.owner.equals(me) && (c.work == approach || c.exclusive && c.approach == approach)) return false;
        return true;
    }

    /** 单测 / GameTest：现在登记着几条 */
    public int size() {
        return mine.size();
    }

    public void clear() {
        cells.clear();
        mine.clear();
    }
}
