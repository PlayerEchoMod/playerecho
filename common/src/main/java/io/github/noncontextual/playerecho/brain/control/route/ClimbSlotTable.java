package io.github.noncontextual.playerecho.brain.control.route;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * N4 搭上去名额表（docs/design/nav_backoff.md §6）：按「世界 + 首领格」分区，同一处（锚点 RADIUS 格内）最多 slots 名兵持有名额。
 * 有空名额时按请求距离由近到远给，距离相同按 UUID 比；持有者 TTL tick 不请求就失效、换到别处就放掉，STALL tick 没进展且有人在等就收回（收回后 STALL tick 内不再给）。
 * 纯数据，只在服务端主线程用（根包 ClimbSlots 持有唯一一份）
 */
public final class ClimbSlotTable {
    public static final int TTL = 20, STALL = 200;
    public static final double RADIUS = 4;

    private static final class Holder {
        int tick, progressAt, bestY, minBlocks;
        double bestDist;
    }

    private record Waiter(double dist, int tick) {}

    private static final class Region {
        final String world;
        final int x, y, z;
        final Map<UUID, Holder> holders = new HashMap<>();
        final Map<UUID, Waiter> waiters = new HashMap<>();
        /** 这一处下一次允许只走路试探的 tick（全处共用一个号：一名等的兵试过没路，同一处的别人这段时间内不再试） */
        int nextProbe = Integer.MIN_VALUE;
        /** 这一处同时要往上搭的兵数出现过的最大值（按人数给名额用） */
        int peak;
        /** 最近一次请求时的名额数（expectedWait 用） */
        int slots = 1;

        Region(String world, int x, int y, int z) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        boolean near(String w, int ax, int ay, int az) {
            double dx = ax - x, dy = ay - y, dz = az - z;
            return world.equals(w) && dx * dx + dy * dy + dz * dz <= RADIUS * RADIUS;
        }

        boolean empty() {
            return holders.isEmpty() && waiters.isEmpty();
        }
    }

    private final List<Region> regions = new ArrayList<>();
    private final Map<UUID, Region> member = new HashMap<>();
    private final Map<UUID, Integer> cooldown = new HashMap<>();
    /** Q1（nav_batch3 §4）：持有者登记的「道」（折线 x0, z0, x1, z1, …）与登记 tick */
    private final Map<UUID, double[]> lanes = new HashMap<>();
    private final Map<UUID, Integer> laneAt = new HashMap<>();
    /** 追查用：每名兵最近一次丢掉名额的原因（stall / yield / ttl / region / release） */
    private final Map<UUID, String> loss = new HashMap<>();

    public String lastLoss(UUID id) {
        return loss.getOrDefault(id, "-");
    }

    /**
     * 这一 tick 需要往上搭：在 (ax, ay, az) 那一处请求 / 续上名额。dist = 到目的地的直线距离（分配先后），y / blocks = 脚高与身上方块数（进展）。
     * 返回这一 tick 是否持有名额
     */
    public boolean request(String world, int ax, int ay, int az, UUID id, double dist, int y, int blocks, int slots, int now) {
        return request(world, ax, ay, az, id, dist, y, blocks, slots, 0, now);
    }

    /**
     * share &gt; 0：名额数按这一处要往上搭的兵数给（作者 11-13「能不能按士兵数量分配搭高格子」）——持有的加在等的一共 n 名，
     * 名额 = max(slots, ⌈share × n⌉)，n 取这一处出现过的最多人数（按当前人数算时，上去一半后名额跟着减半，剩下的人又排起队）；这一处没人了、整处撤掉后重新数
     */
    public boolean request(String world, int ax, int ay, int az, UUID id, double dist, int y, int blocks, int slots, double share, int now) {
        for (Iterator<Region> it = regions.iterator(); it.hasNext(); ) {
            Region c = it.next();
            expire(c, now);
            if (c.empty()) it.remove();
        }
        cooldown.values().removeIf(t -> t <= now);
        Region r = member.get(id);
        if (r != null && !r.near(world, ax, ay, az)) {
            if (r.holders.containsKey(id)) loss.put(id, "region");
            remove(id);
            r = null;
        }
        if (r == null) {
            for (Region c : regions) if (c.near(world, ax, ay, az)) { r = c; break; }
            if (r == null) regions.add(r = new Region(world, ax, ay, az));
            member.put(id, r);
        }
        Holder h = r.holders.get(id);
        if (h != null) {
            h.tick = now;
            if (y > h.bestY || dist <= h.bestDist - 1 || blocks < h.minBlocks) {
                h.bestY = Math.max(h.bestY, y);
                h.bestDist = Math.min(h.bestDist, dist);
                h.minBlocks = Math.min(h.minBlocks, blocks);
                h.progressAt = now;
            }
            if (now - h.progressAt < STALL || r.waiters.isEmpty()) return true;
            r.holders.remove(id);
            loss.put(id, "stall");
            cooldown.put(id, now + STALL);
        }
        r.waiters.put(id, new Waiter(dist, now));
        Integer cd = cooldown.get(id);
        if (cd != null) {
            if (now < cd) return false;
            cooldown.remove(id);
        }
        if (share > 0) {
            r.peak = Math.max(r.peak, r.holders.size() + r.waiters.size());
            slots = Math.max(slots, (int) Math.ceil(share * r.peak));
        }
        r.slots = Math.max(1, slots);
        int free = slots - r.holders.size();
        if (free <= 0) return false;
        int ahead = 0;
        for (Map.Entry<UUID, Waiter> e : r.waiters.entrySet()) {
            UUID o = e.getKey();
            if (o.equals(id)) continue;
            Integer ocd = cooldown.get(o);
            if (ocd != null && now < ocd) continue;
            double od = e.getValue().dist();
            if (od < dist || od == dist && o.compareTo(id) < 0) ahead++;
        }
        if (ahead >= free) return false;
        r.waiters.remove(id);
        Holder n = new Holder();
        n.tick = n.progressAt = now;
        n.bestY = y;
        n.bestDist = dist;
        n.minBlocks = blocks;
        r.holders.put(id, n);
        return true;
    }

    /** 不再需要往上搭（到了、走得上去、换了目标 / 需要）：放掉名额与排队 */
    /**
     * N5：持有者往上搭的搜索没到终点：当场让出名额，STALL tick 内不再拿，转成等的人（没人在等也一样）。不是持有者返回 false
     */
    public boolean yieldSlot(UUID id, int now) {
        Region r = member.get(id);
        Holder h = r == null ? null : r.holders.remove(id);
        if (h == null) return false;
        loss.put(id, "yield");
        cooldown.put(id, now + STALL);
        r.waiters.put(id, new Waiter(h.bestDist, now));
        return true;
    }

    public void release(UUID id) {
        remove(id);
    }

    /**
     * 等的兵想试一次只走路的路：这一处轮到试探就返回 true，并把下一次往后推 every tick。一名兵试过没路，同一处的别人从环上出发答案也一样，
     * 不必 90 名兵各自每 60 tick 展开 1024 个节点（N4 第一跑：试探占节点 43%）
     */
    public boolean probeTurn(UUID id, int now, int every) {
        Region r = member.get(id);
        if (r == null || now < r.nextProbe) return false;
        r.nextProbe = now + every;
        return true;
    }

    /** 有人试到了走得上去的路（持名额的兵搭好了楼梯 / 桥）：同一处的别人马上也试 */
    public void probeHit(UUID id, int now) {
        Region r = member.get(id);
        if (r != null) r.nextProbe = now;
    }

    /** 同一处除 id 以外有没有还在等、不在冷却里的人 */
    public boolean othersWaiting(UUID id, int now) {
        Region r = member.get(id);
        if (r == null) return false;
        for (Map.Entry<UUID, Waiter> e : r.waiters.entrySet()) {
            if (e.getKey().equals(id) || now - e.getValue().tick() > TTL) continue;
            Integer cd = cooldown.get(e.getKey());
            if (cd == null || now >= cd) return true;
        }
        return false;
    }

    public boolean holds(UUID id) {
        Region r = member.get(id);
        return r != null && r.holders.containsKey(id);
    }

    /** (ax, ay, az) 那一处现在的持有人数（单测 / GameTest） */
    public int holders(String world, int ax, int ay, int az) {
        for (Region r : regions) if (r.near(world, ax, ay, az)) return r.holders.size();
        return 0;
    }

    /**
     * M7 expectedWait（Reservations）：(ax, ay, az) 那一处还要等多久才轮到 asker（tick）。持有者为 0；没有这一处为 0；
     * 否则 ⌈(排在前面的人数 − 空名额 + 1) / 名额⌉ × service（排在前面 = 距离更近的等待者，asker 不在队里时全部等待者都算）
     */
    public double expectedWait(String world, int ax, int ay, int az, UUID asker, int service, int now) {
        Region r = null;
        for (Region c : regions) if (c.near(world, ax, ay, az)) { r = c; break; }
        if (r == null || asker != null && r.holders.containsKey(asker)) return 0;
        Waiter mine = asker == null ? null : r.waiters.get(asker);
        int ahead = 0;
        for (Map.Entry<UUID, Waiter> e : r.waiters.entrySet()) {
            if (e.getKey().equals(asker) || now - e.getValue().tick() > TTL) continue;
            if (mine == null || e.getValue().dist() < mine.dist() || e.getValue().dist() == mine.dist() && e.getKey().compareTo(asker) < 0) ahead++;
        }
        int live = 0;
        for (Holder h : r.holders.values()) if (now - h.tick <= TTL) live++;
        int free = r.slots - live;
        if (ahead < free) return 0;
        return Math.ceil((ahead - free + 1) / (double) r.slots) * service;
    }

    public void clear() {
        lanes.clear();
        laneAt.clear();
        loss.clear();
        regions.clear();
        member.clear();
        cooldown.clear();
    }

    private void remove(UUID id) {
        lanes.remove(id);
        laneAt.remove(id);
        Region r = member.remove(id);
        if (r == null) return;
        r.holders.remove(id);
        r.waiters.remove(id);
        if (r.empty()) regions.remove(r);
    }

    // ---------------- Q1 让道（docs/design/nav_batch3.md §4） ----------------

    /** 等的兵离道多近算挡道（格） */
    public static final double LANE_HALF = 1.5;

    /** 持有者 id 这一 tick 的道：从兵到柱子列的折线（至少两个点）；不是持有者不记 */
    public void lane(UUID id, double[] xz, int now) {
        if (!holds(id) || xz == null || xz.length < 4) return;
        lanes.put(id, xz);
        laneAt.put(id, now);
    }

    /** 离 (px, pz) 最近的一条道上的点：最近点 (cx, cz)、那一段的方向 (dx, dz)（单位向量）、距离 */
    public record LaneHit(double cx, double cz, double dx, double dz, double dist) {}

    /**
     * me 所在那一处、别的持有者 TTL 内登记的道里离 (px, pz) 不超过 half 的最近一条；没有为 null。持有者按 UUID 顺序看（同距离取 UUID 小的）
     */
    public LaneHit laneNear(UUID me, double px, double pz, double half, int now) {
        Region r = member.get(me);
        if (r == null) return null;
        LaneHit best = null;
        java.util.List<UUID> ids = new ArrayList<>(r.holders.keySet());
        java.util.Collections.sort(ids);
        for (UUID o : ids) {
            if (o.equals(me)) continue;
            double[] xz = lanes.get(o);
            Integer at = laneAt.get(o);
            if (xz == null || at == null || now - at > TTL) continue;
            LaneHit h = closest(xz, px, pz);
            if (h != null && h.dist() <= half && (best == null || h.dist() < best.dist())) best = h;
        }
        return best;
    }

    /** 折线 xz 上离 (px, pz) 最近的点；退化（所有点重合）为 null */
    public static LaneHit closest(double[] xz, double px, double pz) {
        LaneHit best = null;
        for (int i = 0; i + 3 < xz.length; i += 2) {
            double ax = xz[i], az = xz[i + 1], bx = xz[i + 2], bz = xz[i + 3], ux = bx - ax, uz = bz - az, len2 = ux * ux + uz * uz;
            if (len2 < 1e-9) continue;
            double f = Math.max(0, Math.min(1, ((px - ax) * ux + (pz - az) * uz) / len2)), cx = ax + f * ux, cz = az + f * uz, len = Math.sqrt(len2);
            double d = Math.hypot(px - cx, pz - cz);
            if (best == null || d < best.dist()) best = new LaneHit(cx, cz, ux / len, uz / len, d);
        }
        return best;
    }

    /**
     * 让道的去处：从道上最近点沿垂直于那一段的方向离开 away 格，往 (px, pz) 所在的一侧；正在道中线上（离道 < 1e-3）时 left 定往左（逆时针）还是往右。
     * 返回 {x, z}
     */
    public static double[] aside(LaneHit h, double px, double pz, double away, boolean left) {
        double nx = px - h.cx(), nz = pz - h.cz(), n = Math.hypot(nx, nz);
        if (n < 1e-3) {
            nx = left ? -h.dz() : h.dz();
            nz = left ? h.dx() : -h.dx();
        } else {
            nx /= n;
            nz /= n;
        }
        return new double[]{h.cx() + nx * away, h.cz() + nz * away};
    }

    private void expire(Region r, int now) {
        for (Iterator<Map.Entry<UUID, Holder>> it = r.holders.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Holder> e = it.next();
            if (now - e.getValue().tick <= TTL) continue;
            loss.put(e.getKey(), "ttl");
            lanes.remove(e.getKey());
            laneAt.remove(e.getKey());
            it.remove();
            member.remove(e.getKey());
        }
        for (Iterator<Map.Entry<UUID, Waiter>> it = r.waiters.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Waiter> e = it.next();
            if (now - e.getValue().tick() <= TTL) continue;
            it.remove();
            member.remove(e.getKey());
        }
    }
}
