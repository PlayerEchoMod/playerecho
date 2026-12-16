package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.ShadowHost;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.RelayTiers;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 接力跟随（docs/design/relay_follow.md §2 第 1、3、4 条 + §2b）：远处的兵直接搜不出像样的路时，先去前一层中继人路径上离自己最近的点，
 * 到了再朝中继人的站位（Navigator 的共享路 borrow 接上中继人发布的剩余路径），再回到自己的站位。只换跟随首领时 moveTo 的目的地，
 * 不改搜索器、搭路、排队。RelayTiers.ENABLED 为假时宿主不调用这里。
 */
public final class RelayFollow {
    /** 视距代用：同世界且直线距离不超过这么多格算看得见中继人（没有现成的"本兵看得见 q"判定） */
    static final double SIGHT = 64;
    /** 跟随移动分支最近这么多 tick 内走过才算未到站 */
    private static final int MOVING = 5;

    private static final class State {
        UUID leader, relay;
        String world;
        Vec3 home;
        int moveAt, tier, since;
        /** 0 = 直接朝站位；1 = 去中继人路径上的点；2 = 接中继人剩余路径去它的站位 */
        int phase;
        Vec3 via;
        String logged;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private RelayFollow() {}

    public static void clear() {
        summaryAt = Integer.MIN_VALUE / 2;
        STATES.clear();
    }

    /** 宿主跟随首领移动（FOLLOW、无目标、非追猎）时每次 moveTo 前：返回这一次的目的地（不接力时就是 home） */
    static Vec3 dest(BotUnit u, ServerPlayer p, UUID leader, Vec3 home, int now) {
        State s = STATES.computeIfAbsent(u.id, k -> new State());
        s.leader = leader;
        s.world = WorldScope.id(p);
        s.home = home;
        s.moveAt = now;
        Navigator nav = u.nav();
        double dist = p.position().distanceTo(home);
        // 足迹优先（§2 第 4 条）；离站位不远了不接力（§2b 第 4 条）
        if (s.tier < 2 || s.relay == null || nav.onTrail() || dist <= RelayTiers.RELAY_FAR) return drop(s, p, home);
        ServerPlayer q = p.level().getServer().getPlayerList().getPlayer(s.relay);
        State qs = STATES.get(s.relay);
        if (s.phase == 0) {
            // §2 第 1 条：最近 RELAY_RANK tick 内直接搜索没进展 / 路太长才接力；撤销之前的那次不算
            if (now - nav.relayMissAt() > RelayTiers.RELAY_RANK || nav.relayMissAt() <= s.since) return drop(s, p, home);
            Vec3 via = via(p, q, qs, dist, now);
            if (via == null) return drop(s, p, home);
            s.phase = 1;
            s.via = via;
            s.since = now;
            if (io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON)
                ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.RELAY_FOLLOW,
                        io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "relay");
        } else if (s.phase == 1) {
            if (nav.relayMissAt() > s.since || !valid(p, q, qs, dist, now)) return drop(s, p, home);
            if (p.position().distanceTo(s.via) <= RelayTiers.RELAY_REACH) {
                if (qs == null || qs.home == null) return drop(s, p, home);
                // 目的地取 q 的站位（与 q 发布的整路同一终点），Navigator.sharedRoute 的 borrow 才认得出 q 的剩余路径
                s.phase = 2;
                s.via = qs.home;
                s.since = now;
            }
        } else if (nav.relayMissAt() > s.since || p.position().distanceTo(s.via) <= RelayTiers.RELAY_REACH) return drop(s, p, home);
        log(s, p, q);
        return s.via;
    }

    /** 每 RELAY_RANK tick：按（首领, 世界）分组重排层号、给 L2–L4 选中继人 */
    public static void rank(MinecraftServer server, Iterable<BotUnit> registered) {
        int now = server.getTickCount();
        java.util.Set<UUID> alive = new java.util.HashSet<>();
        for (BotUnit u : registered) alive.add(u.id);
        STATES.entrySet().removeIf(e -> now - e.getValue().moveAt > RelayTiers.RELAY_RANK * 2 || !alive.contains(e.getKey()));
        Map<String, List<UUID>> groups = new HashMap<>();
        Map<UUID, ServerPlayer> players = new HashMap<>();
        Map<UUID, Double> dists = new HashMap<>();
        for (var e : STATES.entrySet()) {
            State s = e.getValue();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null || s.leader == null || now - s.moveAt > MOVING || !Objects.equals(WorldScope.id(p), s.world)) {
                s.tier = 0;
                continue;
            }
            players.put(e.getKey(), p);
            dists.put(e.getKey(), p.position().distanceTo(s.home));
            groups.computeIfAbsent(s.leader + "|" + s.world, k -> new ArrayList<>()).add(e.getKey());
        }
        int moving = 0, relayed = 0;
        for (List<UUID> g : groups.values()) {
            List<RelayTiers.Unit> units = new ArrayList<>(g.size());
            for (UUID id : g) units.add(new RelayTiers.Unit(id, dists.get(id), STATES.get(id).tier));
            Map<UUID, Integer> tiers = RelayTiers.tiers(units);
            for (UUID id : g) STATES.get(id).tier = tiers.get(id);
            for (UUID id : g) {
                State s = STATES.get(id);
                UUID relay = null;
                if (s.tier >= 2 && RelayTiers.enabled(g.size(), dists.get(id))) {
                    ServerPlayer p = players.get(id);
                    List<RelayTiers.Candidate> cands = new ArrayList<>();
                    for (UUID qid : g) {
                        if (qid.equals(id)) continue;
                        ServerPlayer q = players.get(qid);
                        cands.add(new RelayTiers.Candidate(qid, STATES.get(qid).tier, p.position().distanceTo(q.position()),
                                valid(p, q, STATES.get(qid), dists.get(id), now)));
                    }
                    relay = RelayTiers.pickRelay(s.tier, cands);
                }
                if (!Objects.equals(relay, s.relay)) {
                    s.relay = relay;
                    s.phase = 0;
                    s.via = null;
                }
                if (s.relay != null) relayed++;
            }
            moving += g.size();
        }
        // A/B 核对用的一行汇总（不开 debug 也打，每 RELAY_SUMMARY tick 一次）：分组数、在跟随移动的人数、本轮有中继的人数
        if (now - summaryAt >= RELAY_SUMMARY) {
            summaryAt = now;
            ModLog.LOG.info("[relay] t={} groups={} moving={} relayed={}", now, groups.size(), moving, relayed);
        }
    }
    private static final int RELAY_SUMMARY = 200;
    private static int summaryAt = Integer.MIN_VALUE / 2;

    /** q 当前已接受、正在走的路；q 不在跟随移动中为 null */
    private static Path route(ServerPlayer q, State qs, int now) {
        if (q == null || qs == null || qs.home == null || now - qs.moveAt > MOVING) return null;
        BotUnit qu = BotUnit.directory.player(q);
        return qu == null ? null : qu.nav().relayRoute(now);
    }

    /** §2 第 3 条 / §2b 第 2 条：q 在线、同世界、看得见（代用 SIGHT）、有路在走、离它的站位比本兵离自己站位近 */
    private static boolean valid(ServerPlayer p, ServerPlayer q, State qs, double dist, int now) {
        return q != null && WorldScope.same(q, p) && p.position().distanceTo(q.position()) <= SIGHT
                && route(q, qs, now) != null && q.position().distanceTo(qs.home) < dist;
    }

    /** §2b 第 2 条：中继人路径上、它前方、离本兵最近的点；不合格返回 null */
    private static Vec3 via(ServerPlayer p, ServerPlayer q, State qs, double dist, int now) {
        if (!valid(p, q, qs, dist, now)) return null;
        Path r = route(q, qs, now);
        Path.Step best = null;
        double bd = Double.POSITIVE_INFINITY;
        for (int i = Math.max(0, BotUnit.directory.player(q).nav().relayIndex()); i < r.size(); i++) {
            Path.Step st = r.get(i);
            double d = p.position().distanceToSqr(st.x() + 0.5, st.y(), st.z() + 0.5);
            if (d < bd) {
                bd = d;
                best = st;
            }
        }
        return best == null ? null : new Vec3(best.x() + 0.5, best.y(), best.z() + 0.5);
    }

    private static Vec3 drop(State s, ServerPlayer p, Vec3 home) {
        if (s.phase != 0) {
            s.phase = 0;
            s.via = null;
            s.since = p.level().getServer().getTickCount();
        }
        log(s, p, null);
        return home;
    }

    private static void log(State s, ServerPlayer p, ServerPlayer q) {
        if (!InputSession.debug) return;
        Vec3 d = s.phase == 0 ? s.home : s.via;
        String key = s.tier + "|" + (s.phase == 0 ? "-" : s.relay);
        if (key.equals(s.logged)) return;
        s.logged = key;
        ModLog.LOG.info("[relay] {} tier={} relay={} dest={},{},{}", p.getName().getString(), s.tier,
                s.phase == 0 ? "-" : q != null ? q.getName().getString() : s.relay.toString(), (int) Math.floor(d.x), (int) Math.floor(d.y), (int) Math.floor(d.z));
    }
}
