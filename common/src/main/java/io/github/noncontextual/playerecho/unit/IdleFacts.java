package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbGeometry;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;
import io.github.noncontextual.playerecho.brain.mech.Lean;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.core.GroundSpot;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** 空闲视图的静态事实（原 BotUnit 静态段）：被自己人捶、落点检查、快捷栏、近处自己人；idleInventory 在快照工作线程上跑，只读玩家与快照 */
public final class IdleFacts {
    private IdleFacts() {}

    /** EAVES1226 */
    private static final int[] DX = {0, 1, -1, 0, 0}, DZ = {0, 0, 0, 1, -1};
    private static int sampleTick, samples;

    private static synchronized boolean sample(int tick) {
        if (sampleTick != tick) {
            sampleTick = tick;
            samples = 0;
        }
        return samples++ < 6;
    }

    public static synchronized void reset() {
        sampleTick = samples = 0;
    }

    private static boolean pass(int cell) {
        return Cell.has(cell, Cell.OPEN) && !Cell.has(cell, Cell.AVOID | Cell.PORTAL | Cell.WATER | Cell.SLOW | Cell.UNLOADED);
    }

    /**
     * 玩家左键攻击实体的入口（PlayerEntityMixin → LeaderSwing.attacked，打没打中都算）：被攻击的是兵、攻击者是自己人 / 首领且空着手时记下来。
     * 军队队伍关着友伤，空手捶自己人没有伤害，兵靠"看见对方对着我挥空手"知道被捶了（Idle 社交层读快照 idle.hitBy）
     */
    public static void poke(Player attacker, Entity target) {
        if (!(target instanceof ServerPlayer victim) || attacker == target) return;
        BotUnit u = BotUnit.directory.id(victim.getUUID());
        if (u == null) return;
        Rel rel = BotUnit.relations.relation(victim, u, attacker);
        boolean leader = rel == Rel.MY_LEADER;
        // 只有自己人（同队）和首领算打闹；中立的陌生人不算（审计 #1）
        if (!rel.friendly()) return;
        if (!attacker.getMainHandItem().isEmpty()) return;
        // 兵得看得见对方对着自己挥手才知道被捶了（友伤关着，没有伤害可感觉；审计 #3）
        if (!io.github.noncontextual.playerecho.brain.perception.LosCache.sees(victim, attacker) || !Notice.inView(new Vec3(victim.getX(), victim.getY(), victim.getZ()), victim.getYHeadRot(),
                new Vec3(attacker.getX(), attacker.getY(), attacker.getZ()), u.noticeFov)) return;
        u.pokedBy = attacker.getId();
        u.pokedAt = victim.level().getServer().getTickCount();
        u.pokedByLeader = leader;
    }

    /** 空闲落点检查（4o②）：每次调用按此刻的方块建一个网格（分类缓存每世界共享，方块变化时按段失效） */
    static Snapshot.IdleView.Spots spots(ServerPlayer p) {
        return new Snapshot.IdleView.Spots() {
            @Override
            public List<GroundSpot> nearby(Vec3 pos) {
                if (!sample(p.level().getServer().getTickCount())) return List.of();
                return spotQuery(p, g -> {
                    var sites = new ArrayList<GroundSpot>(5);
                    int x = (int) Math.floor(pos.x()), y = (int) Math.floor(pos.y() + 0.01), z = (int) Math.floor(pos.z());
                    for (int i = 0; i < 5; i++) {
                        int bx = x + DX[i], bz = z + DZ[i];
                        if (!Cell.floor(g.cell(bx, y - 1, bz)) || !pass(g.cell(bx, y, bz)) || !pass(g.cell(bx, y + 1, bz))) continue;
                        for (int h = 2; h <= 3; h++) {
                            int ceiling = g.cell(bx, y + h, bz);
                            if (Cell.has(ceiling, Cell.UNLOADED)) break;
                            if (Cell.has(ceiling, Cell.SOLID | Cell.LOW)) {
                                sites.add(new GroundSpot(new Vec3(bx + 0.5, y, bz + 0.5), h));
                                break;
                            }
                            if (!Cell.has(ceiling, Cell.OPEN)) break;
                        }
                    }
                    return sites;
                });
            }

            @Override
            public boolean safe(double x, double y, double z) {
                return spotQuery(p, g -> io.github.noncontextual.playerecho.move.NavGeometry.safeSpot(g, x, y, z));
            }

            @Override
            public boolean perched(double x, double y, double z) {
                return spotQuery(p, g -> io.github.noncontextual.playerecho.move.NavGeometry.perched(g, x, y, z));
            }

            @Override
            public Vec3 climb(double x, double y, double z, int k) {
                return spotQuery(p, g -> ClimbGeometry.climbCell(g, x, y, z, k, BotUnit.platformRings(p), net.minecraft.util.Mth.floor(p.getY() + 0.01)));
            }

            @Override
            public Vec3 buildOut(double x, double y, double z) {
                if (!McBlockGrid.placeAllowed.test(p) || io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p) <= 0) return null;
                return spotQuery(p, g -> ClimbGeometry.buildCell(g, x, y, z));
            }

            @Override
            public boolean level(double x, double y, double z) {
                int bx = net.minecraft.util.Mth.floor(x), by = net.minecraft.util.Mth.floor(y + 0.01), bz = net.minecraft.util.Mth.floor(z);
                return spotQuery(p, g -> {
                    for (int k = -1; k <= 1; k++) if (io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g, bx, by - k, bz)) return true;
                    return false;
                });
            }

            @Override
            public boolean platform(double x, double y, double z) {
                return spotQuery(p, g -> ClimbGeometry.platformAround(g, x, y, z, 3, 9));
            }

            @Override
            public boolean splashInReach(boolean up, long tick, Vec3 pos) { return SplashImpact.canPlan(p, up, tick, pos); }

            @Override
            public Vec3 splashStep(double x, double y, double z, double dx, double dz) {
                int by = net.minecraft.util.Mth.floor(y + 0.01);
                return spotQuery(p, g -> io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.splashStep(g, x, by, z, dx, dz));
            }

            @Override
            public boolean joined(double x, double y, double z, double lx, double ly, double lz) {
                return spotQuery(p, g -> ClimbGeometry.joinedToLeader(g, NullTuning.get().nav, x, y, z, lx, ly, lz, Math.max(ClimbGeometry.JOIN_R, BotUnit.platformRings(p) + 2)));
            }

            @Override
            public boolean spotJoined(double x, double z, double lx, double ly, double lz, int ring) {
                return spotQuery(p, g -> ClimbGeometry.spotJoined(g, NullTuning.get().nav, x, ly, z, lx, lz, ring));
            }

            @Override
            public int spotSteps(double x, double z, double lx, double ly, double lz, int ring) {
                return spotQuery(p, g -> ClimbGeometry.spotSteps(g, NullTuning.get().nav, x, ly, z, lx, lz, ring));
            }
        };
    }

    /**
     * 命令层站位查询（安全格、平台、相连……）在只读切片里跑：走每世界共享的几何缓存，不再每次现场算碰撞（11-04 JFR：
     * CommandLayer.anchor / spotOk 每兵每 tick 现算 standable / bodyClear，占快照构建约五分之一）
     */
    private static <T> T spotQuery(ServerPlayer p, java.util.function.Function<io.github.noncontextual.playerecho.brain.mech.McBlockGrid, T> q) {
        var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
        return g.readOnly(() -> q.apply(g));
    }

    /** 不是 NULL 军队里的兵（slicee 锤兵）也能建的那部分：快捷栏、落点检查、附近看得见的自己人 */
    static final int IDLE_MATE_LOS_TTL = 10;

    static void idleInventory(ServerPlayer p, Snapshot.IdleView v) {
        v.reset();
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (!inv.getItem(i).isEmpty()) v.hotbarUsed |= 1 << i;
            else if (v.emptySlot < 0) v.emptySlot = i;
        }
    }

    /** scan：记下本次的近处自己人、距离与视线结果给 mateNear 重放（S3）；null = 不记 */
    static void idleViewFor(ServerPlayer p, Snapshot.IdleView v, boolean hasTarget, boolean enemyNear,
                                    Player master, UUID owner, IdleScan scan, boolean inventoryPrepared) {
        long it = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (scan != null) scan.clear();
        if (!inventoryPrepared) idleInventory(p, v);
        v.spots = spots(p);
        v.enemyNear = enemyNear;
        it = io.github.noncontextual.playerecho.brain.core.Prof.lap2("idle:base", it);
        if (hasTarget) return;
        BotUnit.directory.observeGreeting(p, v);
        it = io.github.noncontextual.playerecho.brain.core.Prof.lap2("idle:greet", it);
        // 自己人 = 同队或首领；中立的陌生人不算（审计 #1）
        // 下面只收 8 格内的：用每 tick 共享的玩家索引，不再每兵各扫一次实体分区
        List<Player> near = new ArrayList<>();
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), 8.5, le -> {
            if (le instanceof Player e && mate(p, e, master, owner)) near.add(e);
        });
        it = io.github.noncontextual.playerecho.brain.core.Prof.lap2("query:index", it);
        // 由近到远的次序：S2 开时距离只算一遍、按下标稳定排序（与 List.sort(comparingDouble(distanceTo)) 同一次序，TimSort 也稳定）；near 本身留在索引次序给 S3
        int n = near.size();
        double[] dist = scan != null ? scan.dist(n) : new double[n];
        int[] order = IdleScan.order(p, near, dist, IdleScan.SORT);
        it = io.github.noncontextual.playerecho.brain.core.Prof.lap2("query:sort", it);
        it = io.github.noncontextual.playerecho.brain.core.Prof.lap2("idle:query", it);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("idle:near", n);
        if (scan != null) scan.done(p, near, p.level().getServer().getTickCount());
        // S2：准星一兵一次（同一快照内朝向、手持物、方块与实体位置都没变；第一次之后对录像带的登记都是空操作，见 snapshot_on_demand.md S2）
        net.minecraft.world.phys.HitResult xh = null;
        boolean xhDone = false;
        for (int k = 0; k < n; k++) {
            if (v.mates.size() >= 4) break;
            int idx = order[k];
            Player e = near.get(idx);
            double d = IdleScan.SORT ? dist[idx] : p.distanceTo(e);
            long mt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("mates:visit", 1);
            // 待机看队友：视线走共享的 LosCache（10 tick 有效），一群兵挤着待机时不再每兵每 tick 对每名队友打射线
            boolean losOk = d <= 8 && io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(p, e, IDLE_MATE_LOS_TTL, false);
            if (scan != null && d <= 8) scan.los(idx, losOk);
            mt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mates:los", mt);
            if (!losOk) continue;
            Snapshot.IdleView.Mate m = new Snapshot.IdleView.Mate();
            m.id = e.getId();
            m.eye = BotUnit.vec(e.getEyePosition());
            m.dist = d;
            m.leader = master != null && e == master || e.getUUID().equals(owner);
            // 看起来闲着：只用看得见的——几乎没动（这 tick 的位移）、没在挥手、没在用物品、没在挨打（不读别的兵的内部状态）
            m.idle = Math.hypot(e.getX() - e.xo, e.getZ() - e.zo) < 0.15 && !e.swinging && !e.isUsingItem() && e.hurtTime == 0;
            m.noFriendlyFire = TeamCache.teammate(p, e) && p.getTeam() != null && !p.getTeam().isAllowFriendlyFire();
            mt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mates:fields", mt);
            m.inReach = Sight.inReachSeen(p, e, Range.MELEE_REACH);
            mt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("mates:reach", mt);
            if (m.inReach && IdleScan.SORT) {
                if (!xhDone) {
                    xh = Sight.crosshair(p);
                    xhDone = true;
                }
                m.crosshair = xh instanceof net.minecraft.world.phys.EntityHitResult eh && Crosshair.hitOwner(eh.getEntity()) == e;
                if (InvPrint.VERIFY) InvPrint.check("idleCrosshair", m.crosshair == Sight.aimsAt(p, e), e.getName().getString());
            } else m.crosshair = m.inReach && Sight.aimsAt(p, e);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("mates:aim", mt);
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile && m.inReach) io.github.noncontextual.playerecho.brain.core.Prof.count("mates:aimCalls", 1);
            v.mates.add(m);
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("idle:mates", it);
    }

    static boolean mate(ServerPlayer p, Player e, Player master, UUID owner) {
        if (Lean.BRAIN) return e != p && e.isAlive() && !e.isSpectator()
                && notEnemyMember(p, e, BotUnit.relations.friendly(p, master, owner, e));
        return e != p && e.isAlive() && !e.isSpectator() && !CalloutAnswer.enemyOf(p, e) && BotUnit.relations.friendly(p, master, owner, e);
    }

    /**
     * tick_profile.md §15 C：「自己人」= 是本队 / 首领 / 归属人且不是敌人；先看身份，不是的不做完整敌我判定（Stance：姿态门、Stance.active 的名字与
     * 实体类型字符串）。唯一的副作用在站定的兵身上：Stance.reachable → inReachSeen → seenBox 会登记录像带，这时照旧做一遍、结果不用（逐位相同）
     */
    static boolean notEnemyMember(ServerPlayer p, Entity e, boolean member) {
        if (member) return !CalloutAnswer.enemyOf(p, e);
        BotUnit u = BotUnit.directory.player(p);
        if (u != null && u.holdSpot.standing()) CalloutAnswer.enemyOf(p, e);
        return false;
    }
}
