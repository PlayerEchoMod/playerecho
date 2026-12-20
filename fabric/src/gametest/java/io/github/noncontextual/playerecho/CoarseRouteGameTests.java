package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * O11 M4 粗路线（docs/design/movement_fit_o11.md §2.5；动机 docs/research/replay_city_boss_lag_1120.md：JamatoP 顶着实心楼南墙 9374 tick）。
 * 场地在测试框外的远处平台：z = 10 一堵 x −80…80、6 格高的黑曜石墙，兵在墙南 (0, 0)、终点在墙北 (0, 20)，绕过墙端约 182 格，
 * 在细搜索盒（±24，放宽一次 ±72）外。兵没有方块和镐，moveTo 不许改地形。
 * 开关开（-Dplayerecho.coarseRoute=true 粗路线，或 -Dplayerecho.unboxedSearch=true Baritone 式不设框搜索，两者对照）：时限内到终点 2 格内；
 * 都关：照现状到不了（800 tick 时仍在墙南）。日志行记细搜索展开节点（总数、每 tick 平均、单 tick 最大）与粗路线的搜索量
 */
public class CoarseRouteGameTests {
    private static final Map<String, Vec3> DRIVES = new ConcurrentHashMap<>();
    private static boolean driverRegistered;

    private static void registerDriver() {
        if (driverRegistered) return;
        driverRegistered = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var d : DRIVES.entrySet()) {
                BotUnit unit = NullArmy.units().get(d.getKey());
                ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (body == null || !body.isAlive()) {
                    DRIVES.remove(d.getKey());
                    continue;
                }
                BotInput.of(body).release(body);
                unit.nav().moveTo(body, unit.st, d.getValue(), true, null, null, false);
            }
        });
    }

    static void fillByCommand(MinecraftServer server, ServerLevel w, BlockPos a, BlockPos b, String block) {
        // fill 一次最多 32768 格：按 x 切片
        for (int x = a.getX(); x <= b.getX(); x += 16) {
            int x1 = Math.min(b.getX(), x + 15);
            SoldierGameTests.command(server, String.format(Locale.ROOT, "execute in %s run fill %d %d %d %d %d %d %s",
                    w.dimension().identifier(), x, a.getY(), a.getZ(), x1, b.getY(), b.getZ(), block));
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena", maxTicks = 2100)
    public void ac_coarse_route_long_wall(GameTestHelper ctx) {
        run(ctx, 11201, "COARSE-WALL", 1, 20, 1500);
    }

    /**
     * 城市楼的缩小版：x −80…80、z 10…109、8 格高的实心黑曜石块，终点在楼北 (0, 120)；绕过去约 265 格（直线 120，2.2 倍，同录像的 2.2–2.6 倍）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena", maxTicks = 2100)
    public void ac_coarse_route_city_block(GameTestHelper ctx) {
        run(ctx, 11202, "COARSE-CITY", 100, 120, 1900);
    }

    /** depth = 墙沿 z 的厚度（z 10 起），goalZ = 终点 z，limit = 开关开时的时限 */
    static void run(GameTestHelper ctx, long seed, String tag, int depth, int goalZ, int onLimit) {
        SoldierGameTests.reset(ctx, seed);
        registerDriver();
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = ctx.getLevel();
        // 两项同批跑时场地不能重叠（城市那项的清空会抹掉长墙）：按 depth 各占一条 z 带
        BlockPos o = new BlockPos(41000 + (ctx.absolutePos(BlockPos.ZERO).getX() & 0x3F0) * 4, 100, 41000 + (depth > 1 ? 400 : 0));
        int cx0 = (o.getX() - 112) >> 4, cx1 = (o.getX() + 112) >> 4, cz0 = (o.getZ() - 32) >> 4, cz1 = (o.getZ() + goalZ + 28) >> 4;
        for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) w.setChunkForced(cx, cz, true);
        for (int z = -25; z <= goalZ + 15; z += 40) {
            int z1 = Math.min(goalZ + 15, z + 39);
            fillByCommand(server, w, o.offset(-105, -1, z), o.offset(105, -1, z1), "minecraft:stone");
            fillByCommand(server, w, o.offset(-105, 0, z), o.offset(105, 9, z1), "minecraft:air");
        }
        for (int z = 10; z < 10 + depth; z += 20) fillByCommand(server, w, o.offset(-80, 0, z), o.offset(80, depth > 1 ? 7 : 5, Math.min(9 + depth, z + 19)), "minecraft:obsidian");
        AABB site = new AABB(o.getX() - 110, o.getY() - 4, o.getZ() - 30, o.getX() + 110, o.getY() + 12, o.getZ() + goalZ + 20);
        LiveTests.claim(ctx, w, site);
        Runnable cleanup = () -> {
            Dismissal.dismissWhere(server, q -> q.level() == w && site.contains(q.position()));
            for (int cx = cx0; cx <= cx1; cx++) for (int cz = cz0; cz <= cz1; cz++) w.setChunkForced(cx, cz, false);
        };
        Vec3 start = Vec3.atBottomCenterOf(o), dest = Vec3.atBottomCenterOf(o.offset(0, 0, goalZ));
        if (!GtFixtures.troop(w, start, 0f, TroopFixture.SOLDIER, null, true)) {
            cleanup.run();
            throw SoldierGameTests.error(ctx, "%s: BotSpawning.spawn refused", tag);
        }
        String name = BotSpawning.lastSpawned;
        boolean on = CoarseLeg.ON || io.github.noncontextual.playerecho.brain.control.nav.PathSearch.UNBOXED;
        String mode = CoarseLeg.ON ? "coarse" : io.github.noncontextual.playerecho.brain.control.nav.PathSearch.UNBOXED ? "unboxed" : "off";
        long[] nodes0 = {0}, maxTick = {0}, last = {0};
        long[] t0 = {-1};
        double[] maxAbsX = {0};
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            BotUnit unit = NullArmy.units().get(name);
            ServerPlayer p = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (t0[0] < 0) {
                // staged standby is a spectator since 081a7b60e (owner 11-29); the driver needs a survival body on the ground
                if (p != null && p.isSpectator()) io.github.noncontextual.playerecho.deploy.Staging.clearProtection(p);
                if (p == null || p.tickCount < 3 || !p.onGround()) return;
                p.getInventory().clearContent();
                unit.nav().gait(null);
                t0[0] = ctx.getTick();
                nodes0[0] = last[0] = io.github.noncontextual.playerecho.brain.control.nav.PathSearch.expandedTotal;
                DRIVES.put(name, dest);
                return;
            }
            long tick = ctx.getTick() - t0[0];
            long nowNodes = io.github.noncontextual.playerecho.brain.control.nav.PathSearch.expandedTotal;
            maxTick[0] = Math.max(maxTick[0], nowNodes - last[0]);
            last[0] = nowNodes;
            if (p == null || !p.isAlive()) {
                done[0] = true;
                DRIVES.remove(name);
                cleanup.run();
                throw SoldierGameTests.error(ctx, "%s: soldier gone at tick %d", tag, tick);
            }
            Vec3 at = p.position();
            maxAbsX[0] = Math.max(maxAbsX[0], Math.abs(at.x - start.x));
            boolean arrived = Math.hypot(at.x - dest.x, at.z - dest.z) <= 2 && Math.abs(at.y - dest.y) <= 1.2;
            int limit = on ? onLimit : 800;
            if (!arrived && tick < limit) return;
            done[0] = true;
            DRIVES.remove(name);
            CoarseRoute r = CoarseRoute.of(w);
            long fine = last[0] - nodes0[0];
            SoldierGameTests.log("%s mode=%s arrived=%s ticks=%d maxAbsX=%.1f end=(%.1f,%.1f) fineNodes=%d fineNodesPerTick=%.1f fineNodesMaxTick=%d splices=%d legPlans=%d legReports=%d coarseSearches=%d coarseExpanded=%d boxes=%d coarseWork=%d",
                    tag, mode, arrived, tick, maxAbsX[0], at.x - start.x, at.z - start.z, fine, fine / (double) Math.max(1, tick), maxTick[0], unit.nav().coarseTrunk.aheadSplices,
                    unit.nav().coarseTrunk.coarse.plans, unit.nav().coarseTrunk.coarse.reports, r.searches(), r.expanded(), r.boxesBuilt(), r.work());
            cleanup.run();
            if (on && !arrived) throw SoldierGameTests.error(ctx, "%s %s: not at the goal after %d ticks (max |dx| %.1f, at %.1f, %.1f)", tag, mode, tick, maxAbsX[0], at.x - start.x, at.z - start.z);
            if (!on && arrived) throw SoldierGameTests.error(ctx, "%s off: reached the goal at tick %d (the baseline was expected to fail)", tag, tick);
            SoldierGameTests.finish(ctx);
        });
    }
}
