package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.dev.NavTrace;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/**
 * O11 M4 对照的真地形版（docs/research/city_route_compare_1120.md）：作者的 city 图（「The City of Gods」拷贝，x 34560–34943、z −608…−97、y −64…47，
 * tools/replay/city_fixture.py 生成 resources/city/city_gods_1120.bin.gz）原样摆到 (x + 109440, y, z + 144608)，兵用 moveTo 驱动（同 CoarseRouteGameTests）。
 * 只量不判：三种模式（都关 / -Dplayerecho.coarseRoute=true / -Dplayerecho.unboxedSearch=true）各跑一遍，日志行 CITY-ROUTE 记到达数、到达 tick、细搜索节点、粗路线耗时、服务端 ms/tick。
 * 测试期间开 /tick sprint（只为省墙钟；每 tick 的耗时照量）
 */
public class CityRouteGameTests {
    static final int DX = 109440, DZ = 144608;
    /**
     * 整体抬高（-Dplayerecho.gtCityDY，16 的倍数，默认 0 = 原高度，地面 y −60）。抬高时下面填石头。
     * 用途：粗网格最底一层盒子（y −64…−49）要读 y −65，低于世界底 = UNLOADED → 整盒 BLOCKED（CoarseGrid.build），原高度上粗路线锚不上起点；抬 64 格看粗路线本身
     */
    static final int DY = Integer.getInteger("playerecho.gtCityDY", 0);
    /** 录像里的点（真坐标） */
    static final BlockPos JAMATOP = new BlockPos(34793, -60, -589), HILL_TOP = new BlockPos(34806, -11, -118), NORTH_WALL = new BlockPos(34803, -60, -331),
            PIT = new BlockPos(34856, -53, -331), HILL_FOOT = new BlockPos(34790, -45, -134);

    record Group(BlockPos start, BlockPos goal, int n) {}

    // ---------------------------------------------------------------- fixture
    /** W5 L7（W5.md「W5 L7 落地」） */
    static int cx0, cz0, ncx, ncz, sy0, nsec;
    private static BlockState[] pal;
    /** [chunk][section] → 全局编号（长度 1 = 整段同一种）或 4096 个局部编号 + 段调色板 */
    private static int[][][] secPal;
    private static short[][][] secIdx;
    private static byte[][] caps;

    static synchronized void loadFixture() {
        if (pal != null) return;
        var raw = CityRouteGameTests.class.getResourceAsStream("/city/city_gods_1120.bin.gz");
        if (raw == null) throw new IllegalStateException("City terrain fixture is excluded from public source distributions");
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(raw)))) {
            if (in.readInt() != 0x43495459) throw new IOException("bad magic");
            cx0 = in.readInt(); cz0 = in.readInt(); ncx = in.readInt(); ncz = in.readInt(); sy0 = in.readInt(); nsec = in.readInt();
            BlockState[] p = new BlockState[in.readInt()];
            for (int i = 0; i < p.length; i++) {
                byte[] b = new byte[in.readUnsignedShort()];
                in.readFully(b);
                String s = new String(b, java.nio.charset.StandardCharsets.UTF_8);
                try {
                    p[i] = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, s, false).blockState();
                } catch (Exception e) {
                    throw new IOException("palette " + s, e);
                }
            }
            int nc = ncx * ncz;
            secPal = new int[nc][nsec][];
            secIdx = new short[nc][nsec][];
            for (int c = 0; c < nc; c++) for (int s = 0; s < nsec; s++) {
                int[] ids = new int[in.readUnsignedShort()];
                for (int k = 0; k < ids.length; k++) ids[k] = in.readUnsignedShort();
                secPal[c][s] = ids;
                if (ids.length > 1) {
                    short[] idx = new short[4096];
                    for (int k = 0; k < 4096; k++) idx[k] = in.readShort();
                    secIdx[c][s] = idx;
                }
            }
            caps = new byte[nc][32];
            for (int c = 0; c < nc; c++) in.readFully(caps[c]);
            pal = p;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /** 第 c 个区块（z 外 x 内）写进世界：直接写段（不发方块更新、不算光照），之后刷高度图。返回该区块是否写完 */
    static void placeChunk(ServerLevel w, int c) {
        int cx = cx0 + c % ncx + (DX >> 4), cz = cz0 + c / ncx + (DZ >> 4);
        LevelChunk ch = w.getChunk(cx, cz);
        for (int s = 0; s < nsec; s++) {
            LevelChunkSection sec = ch.getSection(ch.getSectionIndexFromSectionY(sy0 + (DY >> 4) + s));
            int[] ids = secPal[c][s];
            short[] idx = secIdx[c][s];
            int k = 0;
            for (int ly = 0; ly < 16; ly++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++, k++)
                sec.setBlockState(lx, ly, lz, pal[ids[idx == null ? 0 : idx[k]]], false);
        }
        // 上面被截断的楼：y 48–51 堆屏障，免得截出一片能走的假屋顶；再往上清空
        for (int s = w.getMinY() >> 4; s < sy0 + (DY >> 4); s++) {
            LevelChunkSection sec = ch.getSection(ch.getSectionIndexFromSectionY(s));
            for (int ly = 0; ly < 16; ly++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) sec.setBlockState(lx, ly, lz, Blocks.STONE.defaultBlockState(), false);
        }
        int top = (sy0 + nsec) * 16 + DY;
        for (int s = sy0 + nsec + (DY >> 4); s <= (w.getMaxY() >> 4); s++) {
            LevelChunkSection sec = ch.getSection(ch.getSectionIndexFromSectionY(s));
            if (sec.hasOnlyAir() && s > sy0 + nsec + (DY >> 4)) continue;
            for (int ly = 0; ly < 16; ly++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                int y = (s << 4) + ly, bit = lz * 16 + lx;
                boolean cap = y < top + 4 && (caps[c][bit >> 3] & (0x80 >> (bit & 7))) != 0;
                sec.setBlockState(lx, ly, lz, cap ? Blocks.BARRIER.defaultBlockState() : Blocks.AIR.defaultBlockState(), false);
            }
        }
        Heightmap.primeHeightmaps(ch, EnumSet.allOf(Heightmap.Types.class));
        ch.markUnsaved();
    }

    static BlockPos at(BlockPos real) {
        return real.offset(DX, DY, DZ);
    }

    static boolean standable(ServerLevel w, BlockPos p) {
        BlockPos b = p.below();
        return !w.getBlockState(b).getCollisionShape(w, b).isEmpty() && w.getBlockState(p).getCollisionShape(w, p).isEmpty()
                && w.getBlockState(p.above()).getCollisionShape(w, p.above()).isEmpty() && w.getFluidState(p).isEmpty();
    }

    /** 从 start 起按走路连通（4 向、上下 1 格）找最近的 n 个可站格，生成点用 */
    static List<BlockPos> cells(ServerLevel w, BlockPos start, int n) {
        List<BlockPos> out = new ArrayList<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        q.add(start);
        seen.add(start);
        while (!q.isEmpty() && out.size() < n) {
            BlockPos c = q.poll();
            out.add(c);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                for (int dy : new int[]{0, 1, -1}) {
                    BlockPos m = c.offset(d[0], dy, d[1]);
                    if (seen.contains(m) || !standable(w, m)) continue;
                    seen.add(m);
                    q.add(m);
                    break;
                }
        }
        return out;
    }

    // ---------------------------------------------------------------- driver and tick clock
    private static final Map<String, Vec3> DRIVES = new ConcurrentHashMap<>();
    /** 逐 tick 追查（-Dplayerecho.gtCityTrace=N：第 0 组前 N 名兵；-Dplayerecho.gtCityTraceTo=T：只记前 T tick） */
    static final int TRACE_N = Integer.getInteger("playerecho.gtCityTrace", 0), TRACE_TO = Integer.getInteger("playerecho.gtCityTraceTo", 600);
    private static final Set<String> TRACED = ConcurrentHashMap.newKeySet();
    private static int traceFrom;
    private static final Set<String> EDITS = ConcurrentHashMap.newKeySet();
    private static long tickStart;
    private static long[] tickMs;
    private static int tickN;

    /** 驱动这一 tick 写键时兵自己的大脑这一 tick 还没跑过（大脑在驱动之后 release，驱动写的键到不了输入头）的次数；驱动跑过的 tick 数（测试读） */
    static int driverBeforeBrain, driverTicks;

    static {
        TickClock.start(s -> {
            tickStart = System.nanoTime();
            for (String nm : TRACED) {
                BotUnit u = NullArmy.units().get(nm);
                ServerPlayer p = u == null ? null : s.getPlayerList().getPlayer(u.id);
                if (p != null && s.getTickCount() - traceFrom <= TRACE_TO) {
                    BotInput in = BotInput.of(p);
                    NavTrace.event(p, s.getTickCount(), "H fwd=" + in.forward + " moveBy=" + in.moveBy + " stamp=" + (s.getTickCount() - in.stamp()));
                }
            }
        });
        // 驱动排在默认阶段之后（本模组 NullArmy / BrainSystem 的 tick 监听都在默认阶段）：Fabric 开发环境打乱模组初始化次序，这个静态块可能早于本模组注册，
        // 直接 register 时待命兵的大脑在驱动之后 release，驱动写的键整局到不了输入头（trunk-freeze 11-20：B 例 0/30、负载 0/300 原地不动，按次随机）
        net.minecraft.resources.Identifier afterBrains = net.minecraft.resources.Identifier.fromNamespaceAndPath("fakesoldiers-gametest", "city_driver");
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, afterBrains);
        ServerTickEvents.END_SERVER_TICK.register(afterBrains, server -> {
            for (var d : DRIVES.entrySet()) {
                BotUnit unit = NullArmy.units().get(d.getKey());
                ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (body == null || !body.isAlive()) {
                    DRIVES.remove(d.getKey());
                    continue;
                }
                // 兵的大脑（NullArmy 准备阶段）每 tick 先 release；它这一 tick 跑过了，戳就是这一 tick
                driverTicks++;
                if (BotInput.of(body).stamp() != server.getTickCount()) driverBeforeBrain++;
                BotInput.of(body).release(body);
                unit.nav().moveTo(body, unit.st, d.getValue(), true, null, null, EDITS.contains(d.getKey()));
                if (TRACED.contains(d.getKey())) trace(server, body, unit);
            }
            if (tickMs != null && tickN < tickMs.length) tickMs[tickN++] = System.nanoTime() - tickStart;
        });
    }

    /** 逐 tick 追查（-Dplayerecho.gtCityTrace=N：第 0 组前 N 名兵；-Dplayerecho.gtCityTraceTo=T：只记前 T tick）：跟路状态、按键、上一 tick 输入头的疾跑事实 */

    static void trace(MinecraftServer server, ServerPlayer p, BotUnit u) {
        int now = server.getTickCount();
        if (now - traceFrom > TRACE_TO) return;
        BotInput in = BotInput.of(p);
        Navigator nav = u.nav();
        int sd = in.sprintDiag;
        NavTrace.event(p, now, String.format(Locale.ROOT, "K t=%d %s pos=%.2f,%.2f,%.2f v=%.3f,%.3f og=%b hc=%b yaw=%.0f %s step=%s kind=%s search=%b queued=%b joins=%d/%d fwd=%d str=%d jump=%b/%s sneak=%b/%s sprint=%b/%s moveBy=%s"
                        + " prevHead[cut=%s fwd=%b spr=%b] applied=%d alignAge=%d walkStop=%b keysNow=%b age=%d spec=%b entTick=%b chunkTick=%b held=%b removed=%b",
                now - traceFrom, p.getName().getString(), p.getX() - DX, p.getY() - DY, p.getZ() - DZ, p.getDeltaMovement().x, p.getDeltaMovement().z, p.onGround(), p.horizontalCollision, p.getYRot(),
                nav.followDebug(), nav.stepDebug(), nav.pathKind(), nav.search() != null, nav.queued(now), nav.coarseTrunk.trunkJoins, nav.coarseTrunk.coarse.joins,
                in.forward, in.strafe, in.jump, in.jumpBy, in.sneak, in.arb.by(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK), in.sprint, in.arb.by(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT), in.moveBy,
                BotInput.CUT_NAMES[Math.min(sd & 15, BotInput.CUT_NAMES.length - 1)], (sd & 32) != 0, (sd & 16) != 0, in.appliedForward, Math.min(999, now - in.alignHold), in.walkStop, in.keysNow, p.tickCount, p.isSpectator(),
                p.level().isPositionEntityTicking(p.blockPosition()), p.level().anyPlayerCloseEnoughForSpawning(p.chunkPosition()), u.command.held(), p.isRemoved()));
    }

    /**
     * 驱动的执行次序（trunk-freeze 11-20）：驱动必须排在兵自己的大脑之后，否则待命兵的大脑在驱动之后 release，驱动写的 W 到不了输入头，兵原地不动。
     * Fabric 开发环境每次随机打乱模组初始化次序，这个测试类的静态块可能早于本模组注册 tick 监听；-Dfabric.debug.loadLate=playerecho 固定成坏的次序。
     * 一名待命兵、往东 8 格：40 tick 内驱动每 tick 都在大脑之后，兵走出 ≥ 2 格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_city_order", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void city_route_b_driver_order(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11215);
        MinecraftServer server = ctx.getLevel().getServer();
        SoldierGameTests.spawnHeld(ctx, new Vec3(12.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        String nm = BotSpawning.lastSpawned;
        Vec3 dest = ctx.absoluteVec(new Vec3(20.5, 1, 12.5));
        int[] t = {0};
        double[] x0 = {Double.NaN};
        ctx.failIfEver(() -> {
            BotUnit u = NullArmy.units().get(nm);
            ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
            if (p == null) return;
            if (Double.isNaN(x0[0])) {
                if (p.isSpectator()) io.github.noncontextual.playerecho.deploy.Staging.clearProtection(p);
                if (p.tickCount < 3 || !p.onGround()) return;
                x0[0] = p.getX();
                driverBeforeBrain = driverTicks = 0;
                DRIVES.put(nm, dest);
                return;
            }
            if (++t[0] < 40) return;
            DRIVES.remove(nm);
            double moved = Math.abs(p.getX() - x0[0]);
            int bad = driverBeforeBrain, ticks = driverTicks;
            SoldierGameTests.log("CITY-DRIVER-ORDER driverBeforeBrain=%d/%d moved=%.2f", bad, ticks, moved);
            Dismissal.dismissWhere(server, q -> q == p);
            if (bad > 0 || moved < 2) throw SoldierGameTests.error(ctx, "driver ran before the brain on %d/%d ticks, moved %.2f", bad, ticks, moved);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * 负载测试计时钩子的次序（同上一个坑，11-20）：AirCombatPerf / AirEscapeLoad / CombatLoad / LandingLoad 的 ms/tick 由 TickClock 的 END 钩子收尾，
     * 它必须在兵的大脑之后跑，否则量出的 ms/tick 不含兵决策。一名待命兵在场 40 tick：经 TickClock 注册的 END 钩子每次都在大脑之后（这几个类各一个，≥ 4 × 39 次）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_city_order", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void city_route_b_timer_order(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11216);
        MinecraftServer server = ctx.getLevel().getServer();
        SoldierGameTests.spawnHeld(ctx, new Vec3(12.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        String nm = BotSpawning.lastSpawned;
        int[] t = {-1};
        ctx.failIfEver(() -> {
            BotUnit u = NullArmy.units().get(nm);
            ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
            if (p == null) return;
            if (t[0] < 0) {
                if (p.tickCount < 3) return;
                t[0] = 0;
                TickClock.endBeforeBrain = TickClock.endCalls = 0;
                return;
            }
            if (++t[0] < 40) return;
            int bad = TickClock.endBeforeBrain, calls = TickClock.endCalls;
            SoldierGameTests.log("CITY-TIMER-ORDER endBeforeBrain=%d/%d", bad, calls);
            Dismissal.dismissWhere(server, q -> q == p);
            if (bad > 0 || calls < 4 * 39) throw SoldierGameTests.error(ctx, "timer END ran before the brain on %d/%d calls", bad, calls);
            SoldierGameTests.finish(ctx);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_city_a", structure = "fakesoldiers-gametest:arena", maxTicks = 9000, required = false)
    public void city_route_a_jamatop_to_hill(GameTestHelper ctx) {
        run(ctx, 11211, "A-jamatop-hill", List.of(new Group(JAMATOP, HILL_TOP, 1)), false, 8000);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_city_b", structure = "fakesoldiers-gametest:arena", maxTicks = 7000, required = false)
    public void city_route_b_north_wall_30(GameTestHelper ctx) {
        run(ctx, 11212, "B-northwall-30", List.of(new Group(NORTH_WALL, JAMATOP, 30)), false, 6000);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_city_c", structure = "fakesoldiers-gametest:arena", maxTicks = 7000, required = false)
    public void city_route_c_pit(GameTestHelper ctx) {
        run(ctx, 11213, "C-pit", List.of(new Group(PIT, JAMATOP, 1)), true, 6000);
    }

    /** 300 名、5 组 × 60（同一军、终点各不同 = 粗路线缓存按终点分 5 份，等同 5 支军各一个目标）；第 5 组是对照：±24 盒内就有路 */
    @GameTest(environment = "fakesoldiers-gametest:ac_city_load", structure = "fakesoldiers-gametest:arena", maxTicks = 6500, required = false)
    public void city_route_load_300(GameTestHelper ctx) {
        int n = Integer.getInteger("playerecho.gtCityN", 60);
        run(ctx, 11214, "LOAD-300", List.of(new Group(NORTH_WALL, JAMATOP, n), new Group(JAMATOP, HILL_FOOT, n),
                new Group(new BlockPos(34905, -60, -589), new BlockPos(34910, -60, -313), n), new Group(new BlockPos(34769, -60, -252), new BlockPos(34850, -60, -591), n),
                new Group(new BlockPos(34596, -60, -450), new BlockPos(34905, -60, -589), n)), false, Integer.getInteger("playerecho.gtCityLoadTicks", 5000));
    }

    /**
     * 作者 11-20「如果各个编队的目标是不同的呢？比如玩家操控的情况下？」：同一军 3 个编队 × 10 名从北墙同一处出发，去城里 3 个不同终点
     * （JamatoP 要西绕、山脚往北、东南角）。粗路线与主干路按军共享、按终点分路线：CITY-TRUNK 记建了几段主干路、几段被不止一个编队用到
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_city_m", structure = "fakesoldiers-gametest:arena", maxTicks = 7000, required = false)
    public void city_route_m_three_squads(GameTestHelper ctx) {
        int n = Integer.getInteger("playerecho.gtCityN", 10);
        run(ctx, 11217, "M-3squads", List.of(new Group(NORTH_WALL, JAMATOP, n), new Group(NORTH_WALL, HILL_FOOT, n), new Group(NORTH_WALL, new BlockPos(34905, -60, -589), n)),
                false, Integer.getInteger("playerecho.gtCityLoadTicks", 6000));
    }

    /** 兵手上粗路线的各段主干路键（段首节点 > 段尾节点），与 CoarseTrunk.get 的键一致（军键全军同一个，不计入） */
    static void trunkKeys(Navigator nav, Set<String> out) {
        try {
            CoarseLeg leg = nav.coarseTrunk.coarse;
            java.lang.reflect.Field f = CoarseLeg.class.getDeclaredField("wps");
            f.setAccessible(true);
            @SuppressWarnings("unchecked") List<CoarseRoute.Waypoint> wps = (List<CoarseRoute.Waypoint>) f.get(leg);
            if (wps == null || wps.isEmpty()) return;
            java.lang.reflect.Method span = CoarseLeg.class.getDeclaredMethod("span", int.class);
            span.setAccessible(true);
            for (int sg = wps.get(0).seg(); sg <= wps.get(wps.size() - 1).seg(); sg++) {
                @SuppressWarnings("unchecked") List<CoarseRoute.Waypoint> sp = (List<CoarseRoute.Waypoint>) span.invoke(leg, sg);
                if (sp != null && !sp.isEmpty()) out.add(sp.get(0).node() + ">" + sp.get(sp.size() - 1).node());
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void run(GameTestHelper ctx, long seed, String tag, List<Group> groups, boolean edits, int limit) {
        SoldierGameTests.reset(ctx, seed);
        loadFixture();
        MinecraftServer server = ctx.getLevel().getServer();
        ServerLevel w = ctx.getLevel();
        int nc = ncx * ncz;
        int fcx0 = cx0 + (DX >> 4), fcz0 = cz0 + (DZ >> 4);
        AABB site = new AABB((fcx0 << 4) - 8, -70, (fcz0 << 4) - 8, ((fcx0 + ncx) << 4) + 8, 80 + DY, ((fcz0 + ncz) << 4) + 8);
        LiveTests.claim(ctx, w, site);
        Runnable cleanup = () -> {
            DRIVES.clear();
            EDITS.clear();
            TRACED.clear();
            tickMs = null;
            server.tickRateManager().stopSprinting();
            Dismissal.dismissWhere(server, q -> q.level() == w && site.contains(q.position()));
            for (int c = 0; c < nc; c++) w.setChunkForced(fcx0 + c % ncx, fcz0 + c / ncx, false);
        };
        String mode = (CoarseLeg.ON ? "coarse" : PathSearch.UNBOXED ? "unboxed" : "off") + (DY != 0 ? "+dy" + DY : "");
        int total = groups.stream().mapToInt(Group::n).sum();
        int[] placed = {0}, phase = {0};
        long[] placeNs = {0};
        List<String> names = new ArrayList<>();
        Map<String, Integer> groupOf = new HashMap<>();
        List<BlockPos[]> spawnQ = new ArrayList<>();
        long[] t0 = {-1}, nodes0 = {0}, last = {0}, maxNodesTick = {0}, coarse0 = new long[4], trunk0 = new long[3];
        List<Set<String>> segsOf = new ArrayList<>();
        for (int gi = 0; gi < groups.size(); gi++) segsOf.add(new HashSet<>());
        Map<String, Long> arrivedAt = new HashMap<>();
        Map<String, Double> best = new HashMap<>();
        int[] spawnTick = {0};
        long[] waitStart = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 0) {
                // 摆地形：每 tick 48 个区块
                long a = System.nanoTime();
                for (int k = 0; k < 48 && placed[0] < nc; k++, placed[0]++) {
                    int c = placed[0];
                    w.setChunkForced(fcx0 + c % ncx, fcz0 + c / ncx, true);
                    placeChunk(w, c);
                }
                placeNs[0] += System.nanoTime() - a;
                if (placed[0] < nc) return;
                McBlockGrid.clear();
                CoarseRoute.clearAll();
                // 同一出发点的几组分同一片格子（按组依次往下取），不重叠
                Map<BlockPos, Integer> need = new HashMap<>(), used = new HashMap<>();
                Map<BlockPos, List<BlockPos>> pool = new HashMap<>();
                for (Group g : groups) need.merge(g.start, g.n, Integer::sum);
                for (int gi = 0; gi < groups.size(); gi++) {
                    Group g = groups.get(gi);
                    List<BlockPos> all = pool.computeIfAbsent(g.start, s0 -> cells(w, at(s0), need.get(s0)));
                    int from = used.getOrDefault(g.start, 0);
                    if (all.size() < from + g.n) {
                        cleanup.run();
                        throw SoldierGameTests.error(ctx, "%s: only %d standable cells near %s", tag, all.size(), g.start);
                    }
                    used.put(g.start, from + g.n);
                    for (BlockPos p : all.subList(from, from + g.n)) spawnQ.add(new BlockPos[]{p, at(g.goal), new BlockPos(gi, 0, 0)});
                }
                server.tickRateManager().requestGameToSprint(20000);
                phase[0] = 1;
                return;
            }
            if (phase[0] == 1) {
                for (int k = 0; k < 30 && spawnTick[0] < spawnQ.size(); k++, spawnTick[0]++) {
                    BlockPos[] s = spawnQ.get(spawnTick[0]);
                    if (!GtFixtures.troop(w, Vec3.atBottomCenterOf(s[0]), 0f, TroopFixture.SOLDIER, null, true)) {
                        cleanup.run();
                        throw SoldierGameTests.error(ctx, "%s: BotSpawning.spawn refused at %d", tag, spawnTick[0]);
                    }
                    names.add(BotSpawning.lastSpawned);
                    groupOf.put(BotSpawning.lastSpawned, s[2].getX());
                }
                if (spawnTick[0] < spawnQ.size()) return;
                phase[0] = 2;
                waitStart[0] = ctx.getTick();
                return;
            }
            if (phase[0] == 2) {
                int ready = 0;
                for (String nm : names) {
                    BotUnit u = NullArmy.units().get(nm);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p != null && p.tickCount >= 3 && p.onGround()) ready++;
                }
                if (ready < total && ctx.getTick() - waitStart[0] < 400) return;
                for (int i = 0; i < names.size(); i++) {
                    String nm = names.get(i);
                    BotUnit u = NullArmy.units().get(nm);
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p == null) continue;
                    p.getInventory().clearContent();
                    if (edits) {
                        p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
                        p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 64));
                        EDITS.add(nm);
                    }
                    u.nav().gait(null);
                    styleOverride(u.nav());
                    if (names.size() <= 2) SoldierGameTests.log("CITY-STYLE %s %s %s", tag, nm, u.nav().style());
                    DRIVES.put(nm, Vec3.atBottomCenterOf(spawnQ.get(i)[1]));
                    if (i < TRACE_N) TRACED.add(nm);
                }
                traceFrom = server.getTickCount();
                CoarseRoute r = CoarseRoute.of(w);
                coarse0[0] = r.searches(); coarse0[1] = r.expanded(); coarse0[2] = r.work(); coarse0[3] = r.boxesBuilt();
                trunk0[0] = r.trunk.searches; trunk0[1] = r.trunk.expanded; trunk0[2] = r.trunk.failures;
                nodes0[0] = last[0] = PathSearch.expandedTotal;
                t0[0] = ctx.getTick();
                tickMs = new long[limit + 10];
                tickN = 0;
                if (PROFILE) {
                    io.github.noncontextual.playerecho.brain.core.Prof.PROF.clear();
                    io.github.noncontextual.playerecho.brain.core.Prof.COUNTS.clear();
                    io.github.noncontextual.playerecho.brain.core.Prof.profile = true;
                }
                phase[0] = 3;
                SoldierGameTests.log("CITY-ROUTE %s mode=%s fixture placed in %.0f ms (%d chunks), %d of %d soldiers on the ground", tag, mode, placeNs[0] / 1e6, nc, ready, total);
                return;
            }
            if (phase[0] != 3) return;
            long tick = ctx.getTick() - t0[0];
            long now = PathSearch.expandedTotal;
            maxNodesTick[0] = Math.max(maxNodesTick[0], now - last[0]);
            last[0] = now;
            for (int i = 0; i < names.size(); i++) {
                String nm = names.get(i);
                if (arrivedAt.containsKey(nm)) continue;
                BotUnit u = NullArmy.units().get(nm);
                ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (p == null || !p.isAlive()) continue;
                Vec3 dest = Vec3.atBottomCenterOf(spawnQ.get(i)[1]), q = p.position();
                double h = Math.hypot(q.x - dest.x, q.z - dest.z);
                best.merge(nm, h, Math::min);
                if (h <= 2 && Math.abs(q.y - dest.y) <= 1.2) {
                    arrivedAt.put(nm, tick);
                    DRIVES.remove(nm);
                }
            }
            if (CoarseLeg.ON && tick % 50 == 0)
                for (int i = 0; i < names.size(); i++) {
                    BotUnit u = NullArmy.units().get(names.get(i));
                    if (u != null) trunkKeys(u.nav(), segsOf.get(groupOf.get(names.get(i))));
                }
            if (tick % 500 == 0) {
                StringBuilder tr = new StringBuilder();
                Set<Integer> seenG = new HashSet<>();
                for (int i = 0; i < names.size(); i++) {
                    if (!seenG.add(groupOf.get(names.get(i)))) continue;
                    BotUnit u = NullArmy.units().get(names.get(i));
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p != null) tr.append(String.format(Locale.ROOT, " g%d=(%.0f,%.0f,%.0f)", groupOf.get(names.get(i)), p.getX() - DX, p.getY() - DY, p.getZ() - DZ));
                }
                SoldierGameTests.log("CITY-TRACK %s mode=%s t=%d nodesSoFar=%d%s", tag, mode, tick, now - nodes0[0], tr);
            }
            if (arrivedAt.size() < names.size() && tick < limit) return;
            if (CoarseLeg.ON) {
                CoarseRoute r = CoarseRoute.of(w);
                Map<String, Integer> squadsOf = new HashMap<>();
                for (Set<String> ks : segsOf) for (String k : ks) squadsOf.merge(k, 1, Integer::sum);
                StringBuilder per = new StringBuilder();
                for (int gi = 0; gi < groups.size(); gi++) {
                    int joins = 0;
                    for (String nm : names) {
                        BotUnit u = NullArmy.units().get(nm);
                        if (u != null && groupOf.get(nm) == gi) joins += u.nav().coarseTrunk.trunkJoins;
                    }
                    Set<String> ks = segsOf.get(gi);
                    per.append(String.format(Locale.ROOT, " | g%d segs=%d sharedWithOthers=%d joins=%d", gi, ks.size(), ks.stream().filter(k -> squadsOf.get(k) > 1).count(), joins));
                }
                SoldierGameTests.log("CITY-TRUNK %s mode=%s built=%d expanded=%d failures=%d distinctSegs=%d sharedSegs=%d%s", tag, mode, r.trunk.searches - trunk0[0],
                        r.trunk.expanded - trunk0[1], r.trunk.failures - trunk0[2], squadsOf.size(), squadsOf.values().stream().filter(v -> v > 1).count(), per);
            }
            report(ctx, w, tag, mode, groups, names, groupOf, spawnQ, arrivedAt, best, tick, now - nodes0[0], maxNodesTick[0], coarse0);
            cleanup.run();
            SoldierGameTests.finish(ctx);
        });
    }

    static final boolean PROFILE = Boolean.getBoolean("playerecho.gtCityProf");

    /** 种子敏感度（待确认 4）：-Dplayerecho.gtCityStyle=nojitter / noparkour / none 把兵的走路习惯某一项换成中性值，看走法跟哪一项 */
    static void styleOverride(Navigator nav) {
        String o = System.getProperty("playerecho.gtCityStyle", "");
        if (o.isEmpty()) return;
        io.github.noncontextual.playerecho.brain.control.nav.Moves.Style s = nav.style();
        io.github.noncontextual.playerecho.brain.control.nav.Moves.Style t = switch (o) {
            case "nojitter" -> new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(s.place(), s.climb(), s.dig(), s.parkour(), 0, s.seed(), s.slip());
            case "noparkour" -> new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(s.place(), s.climb(), s.dig(), 0, s.jitter(), s.seed(), s.slip());
            case "none" -> io.github.noncontextual.playerecho.brain.control.nav.Moves.Style.NONE;
            default -> s;
        };
        try {
            java.lang.reflect.Field f = Navigator.class.getDeclaredField("style");
            f.setAccessible(true);
            f.set(nav, t);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 粗网格漏掉的连通（city_route_compare_1120 待确认 3）：从 from 做细网格只走路 BFS（Moves.expand，不改地形、Style.NONE），
     * 与粗网格只走路能到的节点集比；列出细边 a → b 里 a 的节点粗网格到得了、b 的节点到不了（或 b 不是粗可站格）的前几条
     */
    static String diagnose(CoarseRoute r, McBlockGrid g, BlockPos from, BlockPos to) {
        io.github.noncontextual.playerecho.brain.data.NavParams P = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        long s = io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.anchor(r, g, from.getX(), from.getY(), from.getZ());
        long goalNode = io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.anchor(r, g, to.getX(), to.getY(), to.getZ());
        var reach = io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.reach(r, g, s, 400000);
        it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap dist = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue q = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
        long f0 = io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(from.getX(), from.getY(), from.getZ());
        dist.put(f0, 0);
        q.enqueue(f0);
        StringBuilder miss = new StringBuilder();
        int[] found = {-1}, missN = {0};
        Set<Long> missNodes = new LinkedHashSet<>();
        while (!q.isEmpty() && dist.size() < 600000) {
            long c = q.dequeueLong();
            int x = io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackX(c), y = io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackY(c), z = io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackZ(c);
            int d = dist.get(c);
            if (Math.abs(x - to.getX()) <= 1 && Math.abs(z - to.getZ()) <= 1 && Math.abs(y - to.getY()) <= 1 && found[0] < 0) found[0] = d;
            long na = io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.nodeAt(r, g, x, y, z);
            boolean inA = na >= 0 && reach.contains(na);
            io.github.noncontextual.playerecho.brain.control.nav.Moves.expand(g, P, x, y, z, false, false, io.github.noncontextual.playerecho.brain.control.nav.Moves.Style.NONE, (nx, ny, nz, cost, kind, e) -> {
                long k = io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(nx, ny, nz);
                if (dist.containsKey(k)) return;
                dist.put(k, d + 1);
                q.enqueue(k);
                long nb = io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.nodeAt(r, g, nx, ny, nz);
                if (inA && (nb < 0 || !reach.contains(nb))) {
                    missN[0]++;
                    if (missNodes.add(nb) && missNodes.size() <= 8) {
                        SoldierGameTests.log("CITY-DIAG-X %s", String.format(Locale.ROOT, "%d,%d,%d -> %d,%d,%d %s step%d to=%s %s", x - DX, y - DY, z - DZ, nx - DX, ny - DY, nz - DZ, kind, d + 1,
                                io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.node(nb),
                                io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.explain(g, nx, ny, nz)));
                        SoldierGameTests.log("CITY-DIAG-X   from %s", io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.explain(g, x, y, z));
                    }
                }
            });
        }
        return String.format(Locale.ROOT, "start=%s goal=%s coarseReach=%d goalInReach=%s fineCells=%d fineToGoal=%d crossings=%d distinctTargets=%d%s",
                io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.node(s), io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseProbe.node(goalNode),
                reach.size(), reach.contains(goalNode), dist.size(), found[0], missN[0], missNodes.size(), miss);
    }

    static void report(GameTestHelper ctx, ServerLevel w, String tag, String mode, List<Group> groups, List<String> names, Map<String, Integer> groupOf, List<BlockPos[]> spawnQ,
                       Map<String, Long> arrivedAt, Map<String, Double> best, long ticks, long fine, long maxNodesTick, long[] coarse0) {
        MinecraftServer server = w.getServer();
        CoarseRoute r = CoarseRoute.of(w);
        int n = Math.min(tickN, tickMs.length);
        long[] t = Arrays.copyOf(tickMs, n);
        double mean = Arrays.stream(t).average().orElse(0) / 1e6;
        Arrays.sort(t);
        double p95 = n == 0 ? 0 : t[(int) Math.min(n - 1, n * .95)] / 1e6, max = n == 0 ? 0 : t[n - 1] / 1e6;
        int plans = 0, reports = 0, splices = 0, joins = 0;
        Set<Object> armies = new HashSet<>();
        for (String nm : names) {
            BotUnit u = NullArmy.units().get(nm);
            if (u == null) continue;
            plans += u.nav().coarseTrunk.coarse.plans;
            reports += u.nav().coarseTrunk.coarse.reports;
            splices += u.nav().coarseTrunk.aheadSplices;
            joins += u.nav().coarseTrunk.trunkJoins;
            ServerPlayer body = server.getPlayerList().getPlayer(u.id);
            if (body != null) armies.add(SoldierNavHost.coarseRouteGroup(body));
        }
        StringBuilder per = new StringBuilder();
        for (int gi = 0; gi < groups.size(); gi++) {
            List<Long> at = new ArrayList<>();
            List<Double> left = new ArrayList<>();
            int cnt = 0;
            for (int i = 0; i < names.size(); i++) {
                if (groupOf.get(names.get(i)) != gi) continue;
                cnt++;
                Long a = arrivedAt.get(names.get(i));
                if (a != null) at.add(a);
                else {
                    BotUnit u = NullArmy.units().get(names.get(i));
                    ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                    if (p != null) {
                        Vec3 d = Vec3.atBottomCenterOf(spawnQ.get(i)[1]);
                        left.add(Math.hypot(p.getX() - d.x, p.getZ() - d.z));
                    }
                }
            }
            Collections.sort(at);
            Collections.sort(left);
            List<Double> bests = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) if (groupOf.get(names.get(i)) == gi && best.containsKey(names.get(i))) bests.add(best.get(names.get(i)));
            Collections.sort(bests);
            SoldierGameTests.log("CITY-GROUP %s mode=%s g%d %s->%s arrived=%d/%d ticksMed=%s ticksMax=%s leftMed=%s closestMed=%s", tag, mode,
                    gi, groups.get(gi).start.toShortString(), groups.get(gi).goal.toShortString(), at.size(), cnt,
                    at.isEmpty() ? "-" : at.get(at.size() / 2), at.isEmpty() ? "-" : at.get(at.size() - 1), left.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f", left.get(left.size() / 2)),
                    bests.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f", bests.get(bests.size() / 2)));
            per.append(String.format(Locale.ROOT, " | g%d %s->%s arrived=%d/%d ticksMed=%s ticksMax=%s leftMed=%s closestMed=%s",
                    gi, groups.get(gi).start.toShortString(), groups.get(gi).goal.toShortString(), at.size(), cnt,
                    at.isEmpty() ? "-" : at.get(at.size() / 2), at.isEmpty() ? "-" : at.get(at.size() - 1), left.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f", left.get(left.size() / 2)),
                    bests.isEmpty() ? "-" : String.format(Locale.ROOT, "%.0f", bests.get(bests.size() / 2))));
        }
        SoldierGameTests.log("CITY-ROUTE %s mode=%s n=%d ticks=%d arrived=%d fineNodes=%d nodesPerTick=%.1f nodesMaxTick=%d msTick mean=%.2f p95=%.2f max=%.1f (%d ticks)"
                        + " coarse searches=%d expanded=%d planWork=%.0f boxes=%d legPlans=%d legReports=%d splices=%d trunk searches=%d expanded=%d failures=%d joins=%d armyKeys=%d%s",
                tag, mode, names.size(), ticks, arrivedAt.size(), fine, fine / (double) Math.max(1, ticks), maxNodesTick, mean, p95, max, n,
                r.searches() - coarse0[0], r.expanded() - coarse0[1], (double) (r.work() - coarse0[2]), r.boxesBuilt() - coarse0[3], plans, reports, splices,
                r.trunk.searches, r.trunk.expanded, r.trunk.failures, joins, armies.size(), per);
        // 粗路线直接探针（测完再跑，不影响上面的计数）：每组第一名兵脚下 → 终点，新军键冷算到出结果；再报兵手上记的 unreachable
        StringBuilder probe = new StringBuilder();
        Set<Integer> seenG = new HashSet<>();
        for (int i = 0; i < names.size(); i++) {
            int gi = groupOf.get(names.get(i));
            if (!seenG.add(gi)) continue;
            BotUnit u = NullArmy.units().get(names.get(i));
            ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
            if (p == null) continue;
            CoarseRoute.Plan un = u.nav().coarseTrunk.coarse.unreachable;
            McBlockGrid g = new McBlockGrid(p, pos -> false, false);
            BlockPos from = spawnQ.get(i)[0], to = spawnQ.get(i)[1];
            long b0 = r.boxesBuilt(), e0 = r.expanded(), t0 = System.nanoTime();
            Object key = new Object();
            CoarseRoute.Plan pl = null;
            int calls = 0, now = server.getTickCount() + 100000;
            while (calls < 5000) {
                calls++;
                pl = r.plan(key, from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(), g, now + calls);
                if (pl.status() != CoarseRoute.Status.PENDING) break;
            }
            StringBuilder tail = new StringBuilder();
            List<CoarseRoute.Waypoint> wl = pl.waypoints();
            for (int k = Math.max(0, wl.size() - 4); k < wl.size(); k++)
                tail.append(String.format(Locale.ROOT, " (%d,%d,%d)", wl.get(k).x() - DX, wl.get(k).y() - DY, wl.get(k).z() - DZ));
            SoldierGameTests.log("CITY-PROBE-G %s g%d probe=%s reason=%s wps=%d last=%s", tag, gi, pl.status(), pl.reason(), pl.waypoints().size(), tail);
            probe.append(String.format(Locale.ROOT, " | g%d probe=%s reason=%s wps=%d calls=%d wallMs=%.1f boxesNew=%d expanded=%d soldierUnreachable=%s last=%s",
                    gi, pl.status(), pl.reason(), pl.waypoints().size(), calls, (System.nanoTime() - t0) / 1e6, r.boxesBuilt() - b0, r.expanded() - e0,
                    un == null ? "-" : un.reason(), tail));
        }
        SoldierGameTests.log("CITY-COARSE-PROBE %s mode=%s%s", tag, mode, probe);
        if (Boolean.getBoolean("playerecho.gtCityDiag")) {
            seenG.clear();
            for (int i = 0; i < names.size(); i++) {
                int gi = groupOf.get(names.get(i));
                if (!seenG.add(gi)) continue;
                BotUnit u = NullArmy.units().get(names.get(i));
                ServerPlayer p = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (p != null) SoldierGameTests.log("CITY-DIAG %s g%d %s", tag, gi, diagnose(new CoarseRoute(CoarseRoute.Params.DEFAULT), new McBlockGrid(p, pos -> false, false),
                        spawnQ.get(i)[0], spawnQ.get(i)[1]));
            }
        }
        if (PROFILE) {
            io.github.noncontextual.playerecho.brain.core.Prof.profile = false;
            List<Map.Entry<String, long[]>> rows = new ArrayList<>(io.github.noncontextual.playerecho.brain.core.Prof.COUNTS.entrySet());
            rows.removeIf(e -> !e.getKey().startsWith("nav:"));
            rows.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            StringBuilder c = new StringBuilder();
            for (var e : rows.subList(0, Math.min(40, rows.size()))) c.append(' ').append(e.getKey()).append('=').append(e.getValue()[0]);
            SoldierGameTests.log("CITY-NAVCOUNT %s mode=%s%s", tag, mode, c);
            SoldierGameTests.log("CITY-PROF %s mode=%s%s", tag, mode, LandingLoadGameTests.top(io.github.noncontextual.playerecho.brain.core.Prof.PROF, (int) Math.max(1, ticks), 25));
        }
    }
}
