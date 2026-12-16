package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.core.Prof;

/**
 * 首领足迹的服务端登记（docs/design/first_principles_1104.md「R2 规格」）：首领（玩家或 NULL 指挥官）按 UUID 一份，所有跟随者只读。
 * 有跟随者来要过才记；PlayerEcho.tick 在兵决策之前每 tick 记一次
 */
public final class LeaderTrails {
    /** 这么多 tick 没人来要就不记了 */
    private static final int FORGET = 200;
    private static final Map<UUID, Entry> TRAILS = new HashMap<>();

    private static final class Entry {
        final LeaderTrail trail;
        String world;
        int askedAt;

        Entry() {
            NullTuning t = NullTuning.get();
            trail = new LeaderTrail(t.trailPoints, t.nav.maxFall(), t.trailGap);
        }
    }

    private LeaderTrails() {}

    /** 跟随者要 leader 的足迹；leader 此刻不是在线玩家（固定点锚点、搜索点）为 null */
    public static LeaderTrail of(MinecraftServer server, UUID leader) {
        if (leader == null || server.getPlayerList().getPlayer(leader) == null) return null;
        Entry e = TRAILS.computeIfAbsent(leader, k -> new Entry());
        e.askedAt = server.getTickCount();
        return e.trail;
    }

    public static void tick(MinecraftServer server) {
        if (TRAILS.isEmpty()) return;
        long t0 = Prof.t0();
        int now = server.getTickCount();
        for (Iterator<Map.Entry<UUID, Entry>> it = TRAILS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Entry> en = it.next();
            Entry e = en.getValue();
            if (now - e.askedAt > FORGET) {
                it.remove();
                continue;
            }
            ServerPlayer p = server.getPlayerList().getPlayer(en.getKey());
            if (p == null || !p.isAlive()) {
                e.trail.cut();
                continue;
            }
            String w = WorldScope.id(p);
            if (!w.equals(e.world)) {
                e.trail.clear();
                e.world = w;
            }
            // 站在边上（脚下那格空着、靠邻格的边撑着）记撑着的那一列：脚下空的格走不上去。撑着的方块离身体所在格超过 1 格是旧值
            // （被传送钉位、没走过路时不更新），用身体所在格：否则足迹一直只有起点一个点（B1，11-05 夜）
            BlockPos s = p.mainSupportingBlockPos.orElse(null);
            int bx = p.getBlockX(), bz = p.getBlockZ();
            boolean edge = s != null && !LeaderTrail.supportStale(s.getX(), s.getZ(), bx, bz);
            int x = edge ? s.getX() : bx, z = edge ? s.getZ() : bz;
            e.trail.record(x, Mth.floor(p.getY() + 0.01), z, p.onGround(), p.getAbilities().flying || p.isFallFlying() || p.isPassenger());
        }
        Prof.lap("nav:trailRec", t0);
    }

    public static void clear() {
        TRAILS.clear();
    }
}
