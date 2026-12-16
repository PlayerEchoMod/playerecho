package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.weapons.TntBombard;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 本军知道的轰炸区（design/blast_defence.md §5）：兵的首领下令的 TNT 矿车轰炸在进行中（或矿车还在飞）时，把目标点、散布、最大威力写进兵的快照。
 * 同一支军队知道自己首领的命令；敌方兵没有这条。每 tick 每名首领读一次 TntBombard（只读入口 dangerZone），兵之间共用
 */
public final class BlastZones {
    private BlastZones() {}

    private static final Map<UUID, TntBombard.DangerZone> CACHE = new HashMap<>();
    private static final TntBombard.DangerZone NONE = new TntBombard.DangerZone(null, null, 0, 0, false);
    private static long cacheTick = Long.MIN_VALUE;
    private static MinecraftServer cacheFor;

    /** leader 的轰炸区（本 tick 缓存）；没有为 null */
    static TntBombard.DangerZone of(Player leader) {
        if (leader == null || !ExplosiveIndex.enabled || !(leader.level() instanceof ServerLevel w)) return null;
        MinecraftServer s = w.getServer();
        if (cacheTick != s.getTickCount() || cacheFor != s) {
            CACHE.clear();
            cacheTick = s.getTickCount();
            cacheFor = s;
        }
        TntBombard.DangerZone z = CACHE.computeIfAbsent(leader.getUUID(), id -> {
            TntBombard.DangerZone d = TntBombard.dangerZone(id, s);
            return d == null ? NONE : d;
        });
        return z == NONE ? null : z;
    }

    /** 兵（在 world 里）的快照：首领有轰炸区且在同一世界时写 zone* */
    static void fill(Snapshot.BlastView v, Player leader, ServerLevel world) {
        v.zone = v.zoneFiring = false;
        TntBombard.DangerZone z = of(leader);
        if (z == null || z.world() != world) return;
        v.zone = true;
        v.zoneFiring = z.firing();
        v.zoneCentre = new Vec3(z.centre().x, z.centre().y, z.centre().z);
        v.zoneScatter = z.scatter();
        v.zonePower = z.power();
    }

    /** 注意力档：兵在本军轰炸区的 散布 + 2P + 8 格内 */
    static boolean near(Player leader, ServerLevel world, double x, double z) {
        TntBombard.DangerZone d = of(leader);
        if (d == null || d.world() != world) return false;
        double r = d.scatter() + 2 * d.power() + 8;
        return Math.hypot(x - d.centre().x, z - d.centre().z) <= r;
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        CACHE.clear();
        cacheTick = Long.MIN_VALUE;
        cacheFor = null;
    }
}
