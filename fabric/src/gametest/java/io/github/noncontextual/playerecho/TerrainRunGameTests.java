package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * O11 阶段 A（docs/design/movement_fit_o11.md §4、§8）：作者录像用的地形在 GameTest 里放一份，兵从起点走到终点，只量不判。
 * 地形来自 tools/replay/terrain_layout.json（-Dplayerecho.terrain.layout，录像存档与解析共用的唯一事实源），放在测试框相对 layout.gametest.offset 处。
 * 兵 staged 生成（不跑大脑的行动），每个服务器 tick 末尾由驱动直接调 nav().moveTo(终点, 疾跑, 本档有方块才许改地形)，物理照常走 Carpet 的玩家 tick（同 SharedRoadGameTests）。
 * 记：用时、疾跑占比、起跳 / 疾跑跳、潜行 tick、放 / 挖块、到过的区域；逐 tick 轨迹按 tools/replay/run.sh 的 jsonl 格式写进 terrain_runs/&lt;测试名&gt;.jsonl（坐标换成录像存档里的世界坐标），
 * tools/replay/terrain_runs.py 直接读它，和作者的录像同一套口径
 */
public class TerrainRunGameTests {
    static final int LIMIT = 1800;
    private static JsonObject layout;
    private static boolean driverRegistered;
    private static final Map<String, Drive> DRIVES = new ConcurrentHashMap<>();

    private record Drive(MinecraftServer server, String name, Vec3 dest, boolean edits) {}

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t01_empty(GameTestHelper ctx) {
        run(ctx, 1101, "ac_terrain_run_t01_empty", 1, "empty");
    }

    /**
     * 平地 50 格、全套、首领站在终点（O11 D 批 1）：作者 1/1 用鞘翅；兵水平 ≥ 40 格时跟随长航线已被请求（longFollow），航线要排得出、真飞起来。
     * 11-20 阶段 C 在 64 格高的测试框里量，地形底在框底上 30 格，FlightRoutes 进场点上方要空 32 格、撞框顶屏障，0/60 起飞
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_fly_t01_full(GameTestHelper ctx) {
        run(ctx, 601427741L, "ac_terrain_fly_t01_full", 1, "full", true, true, r -> {
            if (!"arrived".equals(r.outcome()) || r.glide() < 10)
                throw SoldierGameTests.error(ctx, "terrain #1 full: long follow did not fly (%s)", r);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t02_empty(GameTestHelper ctx) {
        run(ctx, 1120, "ac_terrain_run_t02_empty", 2, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t03_empty(GameTestHelper ctx) {
        run(ctx, 1103, "ac_terrain_run_t03_empty", 3, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t03_full(GameTestHelper ctx) {
        run(ctx, 1104, "ac_terrain_run_t03_full", 3, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t04_empty(GameTestHelper ctx) {
        run(ctx, 1140, "ac_terrain_run_t04_empty", 4, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t05_empty(GameTestHelper ctx) {
        run(ctx, 1105, "ac_terrain_run_t05_empty", 5, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t05_full(GameTestHelper ctx) {
        run(ctx, 1106, "ac_terrain_run_t05_full", 5, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t06_empty(GameTestHelper ctx) {
        run(ctx, 1160, "ac_terrain_run_t06_empty", 6, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t07_empty(GameTestHelper ctx) {
        run(ctx, 1170, "ac_terrain_run_t07_empty", 7, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t08_empty(GameTestHelper ctx) {
        run(ctx, 1180, "ac_terrain_run_t08_empty", 8, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t09_empty(GameTestHelper ctx) {
        run(ctx, 1190, "ac_terrain_run_t09_empty", 9, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t10_empty(GameTestHelper ctx) {
        run(ctx, 1200, "ac_terrain_run_t10_empty", 10, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t10_full(GameTestHelper ctx) {
        run(ctx, 1202, "ac_terrain_run_t10_full", 10, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t11_empty(GameTestHelper ctx) {
        run(ctx, 1114, "ac_terrain_run_t11_empty", 11, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t11_full(GameTestHelper ctx) {
        run(ctx, 1115, "ac_terrain_run_t11_full", 11, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t12_full(GameTestHelper ctx) {
        run(ctx, 1116, "ac_terrain_run_t12_full", 12, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t13_empty(GameTestHelper ctx) {
        run(ctx, 1117, "ac_terrain_run_t13_empty", 13, "empty");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_run", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_run_t13_full(GameTestHelper ctx) {
        run(ctx, 1118, "ac_terrain_run_t13_full", 13, "full");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t01_empty(GameTestHelper ctx) {
        run(ctx, 2110, "ac_terrain_follow_t01_empty", 1, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t02_empty(GameTestHelper ctx) {
        run(ctx, 2120, "ac_terrain_follow_t02_empty", 2, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t03_empty(GameTestHelper ctx) {
        run(ctx, 2130, "ac_terrain_follow_t03_empty", 3, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t03_full(GameTestHelper ctx) {
        run(ctx, 2132, "ac_terrain_follow_t03_full", 3, "full", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t04_empty(GameTestHelper ctx) {
        run(ctx, 2140, "ac_terrain_follow_t04_empty", 4, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t05_empty(GameTestHelper ctx) {
        run(ctx, 2150, "ac_terrain_follow_t05_empty", 5, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t05_full(GameTestHelper ctx) {
        run(ctx, 2152, "ac_terrain_follow_t05_full", 5, "full", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t06_empty(GameTestHelper ctx) {
        run(ctx, 2160, "ac_terrain_follow_t06_empty", 6, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t07_empty(GameTestHelper ctx) {
        run(ctx, 2170, "ac_terrain_follow_t07_empty", 7, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t08_empty(GameTestHelper ctx) {
        run(ctx, 2180, "ac_terrain_follow_t08_empty", 8, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t09_empty(GameTestHelper ctx) {
        run(ctx, 2190, "ac_terrain_follow_t09_empty", 9, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t10_empty(GameTestHelper ctx) {
        run(ctx, 2200, "ac_terrain_follow_t10_empty", 10, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t10_full(GameTestHelper ctx) {
        run(ctx, 2202, "ac_terrain_follow_t10_full", 10, "full", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t11_empty(GameTestHelper ctx) {
        run(ctx, 2114, "ac_terrain_follow_t11_empty", 11, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t12_empty(GameTestHelper ctx) {
        run(ctx, 2116, "ac_terrain_follow_t12_empty", 12, "empty", true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_follow", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_follow_t13_empty(GameTestHelper ctx) {
        run(ctx, 2117, "ac_terrain_follow_t13_empty", 13, "empty", true);
    }

    static synchronized JsonObject layout() {
        if (layout == null) {
            String p = System.getProperty("playerecho.terrain.layout");
            if (p == null) throw new IllegalStateException("-Dplayerecho.terrain.layout not set (build.gradle passes tools/replay/terrain_layout.json)");
            try {
                layout = JsonParser.parseString(Files.readString(Path.of(p), StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (java.io.IOException e) {
                throw new IllegalStateException("cannot read " + p, e);
            }
        }
        return layout;
    }

    static JsonObject terrain(int id) {
        for (var e : layout().getAsJsonArray("terrains")) if (e.getAsJsonObject().get("id").getAsInt() == id) return e.getAsJsonObject();
        throw new IllegalArgumentException("no terrain " + id);
    }

    static int[] ints(JsonArray a) {
        int[] r = new int[a.size()];
        for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsInt();
        return r;
    }

    static double[] dbl(JsonArray a) {
        double[] r = new double[a.size()];
        for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsDouble();
        return r;
    }

    /** 本地坐标 → 测试相对坐标 */
    static BlockPos rel(int[] off, int x, int y, int z) {
        return new BlockPos(off[0] + x, off[1] + y, off[2] + z);
    }

    /** 按布局的 ops 原样执行 fill / setblock（和录像存档的数据包同一串参数）；只放本地 x 在 [x0, x0 + 63] 的部分（比测试框长的地形，如 #12） */
    static void build(GameTestHelper ctx, JsonObject t, int[] off, int x0) {
        int x1 = x0 + 63;
        MinecraftServer server = ctx.getLevel().getServer();
        String in = "execute in " + ctx.getLevel().dimension().identifier() + " run ";
        for (var e : t.getAsJsonArray("ops")) {
            JsonArray op = e.getAsJsonArray();
            if (op.get(0).getAsString().equals("fill")) {
                int ax = Math.max(x0, op.get(1).getAsInt()), bx = Math.min(x1, op.get(4).getAsInt());
                if (ax > bx) continue;
                BlockPos a = ctx.absolutePos(rel(off, ax, op.get(2).getAsInt(), op.get(3).getAsInt()));
                BlockPos b = ctx.absolutePos(rel(off, bx, op.get(5).getAsInt(), op.get(6).getAsInt()));
                SoldierGameTests.command(server, String.format(Locale.ROOT, "%sfill %d %d %d %d %d %d %s", in, a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ(), op.get(7).getAsString()));
            } else {
                if (op.get(1).getAsInt() < x0 || op.get(1).getAsInt() > x1) continue;
                BlockPos a = ctx.absolutePos(rel(off, op.get(1).getAsInt(), op.get(2).getAsInt(), op.get(3).getAsInt()));
                SoldierGameTests.command(server, String.format(Locale.ROOT, "%ssetblock %d %d %d %s", in, a.getX(), a.getY(), a.getZ(), op.get(4).getAsString()));
            }
        }
    }

    private static void registerDriver() {
        if (driverRegistered) return;
        driverRegistered = true;
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (Drive d : DRIVES.values()) {
                if (d.server != server) continue;
                BotUnit unit = NullArmy.units().get(d.name);
                ServerPlayer body = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (body == null || !body.isAlive()) {
                    DRIVES.remove(d.name);
                    continue;
                }
                BotInput.of(body).release(body);
                // 改地形只在追敌或跟随首领的这一趟里放行（Navigator.editOk = edits && (target != null || leaderTrip)）：不标首领行程时 edits=true 也搭不了路，
                // b64 档在 4 格虚空沟前只轮流跑「走路 → 绕远 → 往下跳」三轮搜索（11-20 navtrace_t05：fallback:edit 0 次）。照跟随首领的调用方式标一次
                if (d.edits) unit.nav().leaderTrip(false, null, -1);
                unit.nav().moveTo(body, unit.st, d.dest, true, null, null, d.edits);
            }
        });
    }

    /** 本档有方块（圆石 / 石头）才许改地形 */
    static boolean hasBlocks(JsonArray items) {
        for (var it : items) if (it.getAsJsonArray().get(1).getAsString().matches("minecraft:(stone|cobblestone)")) return true;
        return false;
    }

    private static String path(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
    }

    /** 本测试的兵按随机档抽：同批别的测试的「最好的兵」开关不带到它身上（BotSpawning.Pending.best 取登记那一刻的值；11-21 o11/reds ac_web_pearl_no_loop 的复刻兵在 r1 被抽成了最好的兵） */
    private static void drawn(Runnable spawn) {
        boolean best = io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests;
        io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = false;
        try {
            spawn.run();
        } finally {
            io.github.noncontextual.playerecho.brain.assign.UnitDraw.bestBotForTests = best;
        }
    }

    private static void run(GameTestHelper ctx, long seed, String test, int tid, String tier) {
        run(ctx, seed, test, tid, tier, false);
    }

    static void run(GameTestHelper ctx, long seed, String test, int tid, String tier, boolean follow) {
        run(ctx, seed, test, tid, tier, follow, false);
    }

    /** 首领路线（本地 xz 折线）：作者大概会走的路；有坡且空手走坡，有方块走直线（垫 / 搭由首领瞬移代替） */
    static List<double[]> leaderRoute(GameTestHelper ctx, int[] off, JsonObject t, int tid, boolean edits) {
        double[] s = dbl(t.getAsJsonArray("start")), e = dbl(t.getAsJsonArray("end"));
        List<double[]> r = new ArrayList<>();
        r.add(new double[]{s[0], s[2]});
        switch (tid) {
            case 3 -> { if (!edits) { r.add(new double[]{20, 23}); r.add(new double[]{24, 23}); r.add(new double[]{31.5, 23}); } }
            case 4 -> { r.add(new double[]{17, 23}); r.add(new double[]{29.5, 23}); }
            case 6 -> { r.add(new double[]{29.5, 10.5}); r.add(new double[]{35, 10.5}); r.add(new double[]{37.5, 4.5}); r.add(new double[]{41.5, 4.5}); }
            case 7 -> { r.clear(); r.addAll(gridRoute(ctx, off, t, s, e)); }
            case 9 -> { r.add(new double[]{24, 3}); r.add(new double[]{24, 16}); r.add(new double[]{7, 16}); r.add(new double[]{7, 30}); r.add(new double[]{34, 30}); }
            case 10 -> { if (!edits) { r.add(new double[]{10.5, 5.5}); r.add(new double[]{29.5, 5.5}); r.add(new double[]{32, 5.5}); } }
            default -> { }
        }
        if (tid != 7) r.add(new double[]{e[0], e[2]});
        return r;
    }

    /** 密林：脚下一层（y 11、12 都没有碰撞箱）的 8 连通 BFS，绕开树干；斜走要两边都通 */
    static List<double[]> gridRoute(GameTestHelper ctx, int[] off, JsonObject t, double[] s, double[] e) {
        int[] size = ints(t.getAsJsonArray("size"));
        int W = size[0], D = size[2], fy = (int) Math.floor(s[1]);
        boolean[][] free = new boolean[W][D];
        for (int x = 0; x < W; x++) for (int z = 0; z < D; z++) {
            boolean ok = true;
            for (int y = fy; y <= fy + 1; y++) {
                BlockPos a = ctx.absolutePos(rel(off, x, y, z));
                if (!ctx.getLevel().getBlockState(a).getCollisionShape(ctx.getLevel(), a).isEmpty()) ok = false;
            }
            free[x][z] = ok;
        }
        int sx = (int) s[0], sz = (int) s[2], ex = (int) e[0], ez = (int) e[2];
        int[][] from = new int[W][D];
        for (int[] row : from) java.util.Arrays.fill(row, -1);
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        q.add(new int[]{sx, sz});
        from[sx][sz] = sx * D + sz;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            if (c[0] == ex && c[1] == ez) break;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                int nx = c[0] + dx, nz = c[1] + dz;
                if ((dx == 0 && dz == 0) || nx < 0 || nz < 0 || nx >= W || nz >= D || !free[nx][nz] || from[nx][nz] >= 0) continue;
                if (dx != 0 && dz != 0 && (!free[c[0] + dx][c[1]] || !free[c[0]][c[1] + dz])) continue;
                from[nx][nz] = c[0] * D + c[1];
                q.add(new int[]{nx, nz});
            }
        }
        List<double[]> r = new ArrayList<>();
        if (from[ex][ez] < 0) { r.add(new double[]{s[0], s[2]}); r.add(new double[]{e[0], e[2]}); return r; }
        for (int c = ex * D + ez; ; c = from[c / D][c % D]) {
            r.add(0, new double[]{c / D + 0.5, c % D + 0.5});
            if (c == sx * D + sz) break;
        }
        r.set(0, new double[]{s[0], s[2]});
        r.set(r.size() - 1, new double[]{e[0], e[2]});
        return r;
    }

    /** 折线上走了 d 格处的 xz 与朝向；走完时多带一位 */
    static double[] along(List<double[]> r, double d) {
        for (int i = 1; i < r.size(); i++) {
            double[] a = r.get(i - 1), b = r.get(i);
            double l = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (l < 1e-6) continue;
            if (d <= l) return new double[]{a[0] + (b[0] - a[0]) * d / l, a[1] + (b[1] - a[1]) * d / l, Math.atan2(b[1] - a[1], b[0] - a[0])};
            d -= l;
        }
        double[] a = r.get(r.size() - 2), b = r.get(r.size() - 1);
        return new double[]{b[0], b[1], Math.atan2(b[1] - a[1], b[0] - a[0]), 1};
    }

    /** 首领脚高：从现在脚高 +1.5 往下找 3 格内的碰撞箱顶（上坡 / 垫柱一 tick 最多抬 1 格）；找不到（沟、坑、虚空）保持原高度，悬着过去 */
    static double surface(GameTestHelper ctx, int[] off, double x, double z, double cur) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int y = (int) Math.floor(cur + 1.5); y >= (int) Math.floor(cur - 3); y--) {
            BlockPos a = ctx.absolutePos(rel(off, bx, y, bz));
            var shape = ctx.getLevel().getBlockState(a).getCollisionShape(ctx.getLevel(), a);
            if (!shape.isEmpty()) return Math.min(y + shape.max(net.minecraft.core.Direction.Axis.Y), cur + 1);
        }
        return cur;
    }

    static boolean solid(GameTestHelper ctx, int[] off, double x, int y, double z) {
        BlockPos a = ctx.absolutePos(rel(off, (int) Math.floor(x), y, (int) Math.floor(z)));
        return !ctx.getLevel().getBlockState(a).getCollisionShape(ctx.getLevel(), a).isEmpty();
    }

    /** 首领放一块圆石（本地坐标），快照同步更新：兵身边的放 / 挖计数只比对兵自己改的 */
    static void leaderPlace(GameTestHelper ctx, int[] off, int[] size, BlockState[] snap, BlockPos base, double[] at, int y) {
        int x = (int) Math.floor(at[0]), z = (int) Math.floor(at[1]);
        BlockPos a = ctx.absolutePos(rel(off, x, y, z));
        if (!ctx.getLevel().getBlockState(a).canBeReplaced()) return;
        ctx.getLevel().setBlockAndUpdate(a, net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState());
        if (x >= 0 && y >= 0 && z >= 0 && x < size[0] && y < size[1] && z < size[2]) snap[(x * size[1] + y) * size[2] + z] = ctx.getLevel().getBlockState(base.offset(x, y, z));
    }

    /**
     * atEnd（O11 阶段 C，TerrainKnockoutGameTests）：跟随驱动，但首领一开始就站在终点上不动、不放块——兵用自己的大脑（含鞘翅 / 珍珠 / 风弹 / 下高处）
     * 从起点去首领那里，路线不受首领足迹带偏，和作者「从起点去终点」同一道题
     */
    static void run(GameTestHelper ctx, long seed, String test, int tid, String tier, boolean follow, boolean atEnd) {
        run(ctx, seed, test, tid, tier, follow, atEnd, null);
    }

    /**
     * O11 M0 两项零行为改动的测量（movement_fit_o11 §2.7 修订「顺序」）：TERRAIN-INTENT = 每 100 tick 窗口里不同发起者的个数与成对；
     * TERRAIN-TPRED = 每段选定时的预测 T 与实测 T（按手段族）。环形记录导出到 dump 目录 &lt;test&gt;.intent.txt（server tick，与 jsonl 的 t 差一个常数 t0）
     */
    private static void intentReport(String test, int tid, String tier, java.util.UUID id, long now, String outcome, Path dir) {
        var mi = io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.of(id);
        var ws = new MoveWindows();
        ws.add(mi.windows(now));
        mi.finish(now, "open:" + outcome);
        List<String> sum = new ArrayList<>();
        sum.add(String.format(Locale.ROOT, "TERRAIN-INTENT %s terrain=%d tier=%s outcome=%s windows=%d active=%d multi=%d multiNoKeep=%d pairs=%s pairsNoKeep=%s",
                test, tid, tier, outcome, ws.windows, ws.active, ws.multi, ws.multiNoKeep, ws.pairs, ws.pairsNoKeep));
        for (var c : mi.closed()) sum.add(String.format(Locale.ROOT, "TERRAIN-TPRED %s terrain=%d tier=%s %s", test, tid, tier, c.line()));
        for (String l : sum) SoldierGameTests.log("%s", l);
        try {
            Files.createDirectories(dir);
            Files.write(dir.resolve(test + ".m0.txt"), sum, StandardCharsets.UTF_8);
            Files.write(dir.resolve(test + ".intent.txt"), mi.export(), StandardCharsets.UTF_8);
        } catch (java.io.IOException ignored) {
        }
        io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.clear(id);
    }

    /** 一趟的结果（判定用）：outcome = arrived / fell / died / timeout，glide = 滑翔的 tick 数，placed / mined = 放 / 挖的格数 */
    record Result(String outcome, int ticks, int glide, int placed, int mined, int projectiles) {}

    /** check 不为 null：跑完这一趟后判定（抛 GameTest 错 = 红），只量不判的格子不给 */
    static void run(GameTestHelper ctx, long seed, String test, int tid, String tier, boolean follow, boolean atEnd, java.util.function.Consumer<Result> check) {
        run(ctx, seed, null, test, tid, tier, follow, atEnd, null, check);
    }

    /** nameSeed 不为 null：兵名种子直接用它（复现某一次加盐跑出的那名兵：= salted(测试名.hashCode())），不按 test 算 */
    static void run(GameTestHelper ctx, long seed, Long nameSeed, String test, int tid, String tier, boolean follow, boolean atEnd, String onlyItem, java.util.function.Consumer<Result> check) {
        SoldierGameTests.reset(ctx, seed);
        registerDriver();
        MinecraftServer server = ctx.getLevel().getServer();
        JsonObject t = terrain(tid);
        int[] off = ints(layout().getAsJsonObject("gametest").getAsJsonArray("offset"));
        int[] size = ints(t.getAsJsonArray("size"));
        double[] start = dbl(t.getAsJsonArray("start"));
        // 比测试框（80 格）长的地形（#12 远距离 164 格）：只放默认起点前 4 格到终点这一段，整体往 -x 挪进框
        int clipX = off[0] + size[0] > 72 ? (int) Math.floor(start[0]) - 4 : 0;
        off[0] -= clipX;
        double[] end = dbl(t.getAsJsonArray("end"));
        int[] e0 = ints(t.getAsJsonArray("end_box").get(0).getAsJsonArray()), e1 = ints(t.getAsJsonArray("end_box").get(1).getAsJsonArray());
        int[] mapO = ints(t.getAsJsonArray("map_origin"));
        int mapX = mapO[0];
        JsonArray items = layout().getAsJsonObject("tiers").getAsJsonObject(tier).getAsJsonArray("items");
        boolean edits = hasBlocks(items);
        build(ctx, t, off, clipX);
        Vec3 startRel = new Vec3(off[0] + start[0], off[1] + start[1], off[2] + start[2]);
        Vec3 dest = ctx.absoluteVec(new Vec3(off[0] + end[0], off[1] + end[1], off[2] + end[2]));
        // 跟随：首领先出在起点前 1 格，在线着地后再出兵（兵认首领的 uuid）
        String leader = follow ? String.format(Locale.ROOT, "tf%02d%s", tid, tier) : null;
        List<double[]> route = follow ? atEnd ? List.of(new double[]{end[0], end[2]}, new double[]{end[0], end[2]}) : leaderRoute(ctx, off, t, tid, edits) : null;
        double[] lead = {atEnd ? 1e9 : 0, atEnd ? end[1] : start[1]};  // 首领沿折线走过的距离、脚高
        long[] leaderDone = {-1};
        String[] nameBox = {null};
        if (follow) {
            // 兵名（= 习惯抽取）按测试名定，不随同批前面出过几名兵变（同一格的两次跑才能比）
            if (nameSeed != null) SoldierGameTests.nameSeedRaw(ctx, nameSeed);
            else SoldierGameTests.nameSeed(ctx, test);
            Vec3 l0 = atEnd ? ctx.absoluteVec(new Vec3(off[0] + end[0], off[1] + end[1], off[2] + end[2]))
                    : ctx.absoluteVec(new Vec3(off[0] + start[0] + 1, off[1] + start[1], off[2] + start[2]));
            GtBots.spawn(server, leader, l0, -90f, 0, ctx.getLevel().dimension().identifier());
        } else {
            boolean[] spawnedOk = {false};
            drawn(() -> spawnedOk[0] = GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(startRel), -90f, TroopFixture.SOLDIER, null, true));
            if (!spawnedOk[0])
                throw SoldierGameTests.error(ctx, "BotSpawning.spawn refused");
            nameBox[0] = BotSpawning.lastSpawned;
        }
        // 地形快照（本地坐标，测试框里放好的样子），之后每 tick 只比对兵身边 6 格内的格子
        BlockPos base = ctx.absolutePos(rel(off, 0, 0, 0));
        BlockState[] snap = new BlockState[size[0] * size[1] * size[2]];
        List<String> out = new ArrayList<>();
        Set<Integer> seenProj = new HashSet<>();
        Set<String> regionsHit = new TreeSet<>();
        Map<String, JsonArray> regions = new java.util.HashMap<>();
        for (var r : t.getAsJsonObject("regions").entrySet()) regions.put(r.getKey(), r.getValue().getAsJsonArray());
        long[] t0 = {-1};
        int[] n = new int[9]; // 0 moving, 1 sprintMoving, 2 jumps, 3 sprintJumps, 4 sneak, 5 placed, 6 mined, 7 projectiles, 8 gliding
        // 诊断（O11 D1）：不疾跑的移动 tick 按 BotInput.sprintOffWhy 分；潜行 tick 按 edgeSneakBy（0 其他 / 1 靠边习惯 / 2 起跳闸姿态）分
        int[] noSprintWhy = new int[16], sneakBy = new int[3];
        double[] pathLen = {0};
        Vec3[] prev = {null};
        boolean[] prevGround = {true}, prevSneak = {false}, prevSprint = {false}, prevGlide = {false}, done = {false};
        String[] hotbar = new String[10];
        AirTally tally = new AirTally();
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer m = follow ? server.getPlayerList().getPlayerByName(leader) : null;
            if (follow && nameBox[0] == null) {
                if (m == null || !m.onGround()) return;
                long ns = nameSeed != null ? nameSeed : SoldierGameTests.salted(test.hashCode());
                BotUnit.testSeed = SoldierGameTests.salted(seed);
                io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.of(new java.util.Random(ns)));
                drawn(() -> SoldierGameTests.spawn(ctx, startRel, -90f, TroopFixture.SOLDIER, m.getUUID()));
                nameBox[0] = BotSpawning.lastSpawned;
                return;
            }
            String name = nameBox[0];
            BotUnit unit = NullArmy.units().get(name);
            ServerPlayer p = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (t0[0] < 0) {
                // atEnd：兵出生就在走向首领，等 3 tick 会先走出 3 格才发道具、开始计时
                // staged standby is a spectator above the spawn point since 081a7b60e (owner 11-29); the driver needs a survival body on the ground
                if (p != null && p.isSpectator()) io.github.noncontextual.playerecho.deploy.Staging.clearProtection(p);
                if (p == null || p.tickCount < (atEnd ? 1 : 3) || !p.onGround()) return;
                // research/airborne：-Dplayerecho.terrain.style=<步态风格> 时钉住风格；否则 moveTo 驱动关掉步态、跟随驱动照常
                String style = System.getProperty("playerecho.terrain.style");
                if (style != null) SoldierGameTests.habits(p).override("gait.style", style);
                else if (!follow) unit.nav().gait(null);
                p.setInvulnerable(false);
                // 同录像存档的起点压力板：清背包和盔甲，按档把道具放进固定格（鞘翅穿上）、最后一格放档标记纸
                p.getInventory().clearContent();
                for (String slot : new String[]{"armor.head", "armor.chest", "armor.legs", "armor.feet", "weapon.offhand"})
                    SoldierGameTests.command(server, "item replace entity " + p.getStringUUID() + " " + slot + " with minecraft:air");
                for (var it : items) {
                    JsonArray a = it.getAsJsonArray();
                    if (onlyItem != null && !onlyItem.equals(a.get(1).getAsString())) continue;
                    SoldierGameTests.command(server, String.format(Locale.ROOT, "item replace entity %s %s with %s %d", p.getStringUUID(),
                            a.get(0).getAsString(), a.get(1).getAsString(), a.get(2).getAsInt()));
                }
                for (int x = clipX; x < size[0]; x++) for (int y = 0; y < size[1]; y++) for (int z = 0; z < size[2]; z++)
                    snap[(x * size[1] + y) * size[2] + z] = ctx.getLevel().getBlockState(base.offset(x, y, z));
                t0[0] = ctx.getTick();
                // O11 M0 测量（-Dplayerecho.moveIntent）：发起者窗口从发完道具这一 tick 起算
                if (io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON) {
                    io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.clear(p.getUUID());
                    io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.of(p.getUUID()).startWindows(server.getTickCount());
                }
                for (int i = 0; i < 9; i++) {
                    ItemStack s = p.getInventory().getItem(i);
                    out.add(String.format(Locale.ROOT, "{\"t\":0,\"ev\":\"hotbar\",\"slot\":%d,\"item\":\"%s\",\"n\":%d}", i, BuiltInRegistries.ITEM.getKey(s.getItem()), s.getCount()));
                }
                for (int i = 0; i < 9; i++) {
                    ItemStack s = p.getInventory().getItem(i);
                    hotbar[i] = BuiltInRegistries.ITEM.getKey(s.getItem()) + " " + s.getCount();
                }
                var h = SoldierGameTests.habits(p);
                SoldierGameTests.log("TERRAIN-HABITS %s unit=%s glide=%.0f firework=%.0f preferFlight=%.2f blockSaving=%.2f climbBias=%.2f digVsDetour=%.2f parkour=%.2f",
                        test, name, h.num("tier.glide", 0), h.num("tier.firework", 0), h.num("travel.preferFlight", 0), h.num("build.blockSaving", 1),
                        h.num("build.climbBias", 1), h.num("build.digVsDetour", 1), h.num("build.parkour", 0));
                if (!follow) DRIVES.put(name, new Drive(server, name, dest, edits));
                return;
            }
            long tick = ctx.getTick() - t0[0];
            if (follow && m != null) {
                // 前 20 tick 首领原地站着（兵先认上首领），之后每 tick 0.28 格（疾跑）。有方块的档首领像作者一样动手：
                // 前面是 2 格以上的墙就原地垫高（每 6 tick 一块），脚下没地（沟 / 虚空）就往脚下搭一块；放的块记进快照，不算兵放的
                int fy = (int) Math.floor(lead[1] + 1e-6);
                boolean moving = tick > 20 && leaderDone[0] < 0;
                if (moving) {
                    double[] nx = along(route, lead[0] + 0.28);
                    if (edits && !atEnd && solid(ctx, off, nx[0], fy + 1, nx[1])) {
                        moving = false;
                        if (tick % 6 == 0) leaderPlace(ctx, off, size, snap, base, along(route, lead[0]), fy);
                    } else lead[0] += 0.28;
                }
                double[] at = along(route, lead[0]);
                if (at.length > 3 && leaderDone[0] < 0) leaderDone[0] = tick;
                if (edits && !atEnd && !solid(ctx, off, at[0], fy - 1, at[1]) && !solid(ctx, off, at[0], fy - 2, at[1]) && !solid(ctx, off, at[0], fy - 3, at[1]))
                    leaderPlace(ctx, off, size, snap, base, at, fy - 1);
                lead[1] = surface(ctx, off, at[0], at[1], lead[1]);
                m.setSprinting(moving);
                float yaw = (float) Math.toDegrees(at[2]) - 90f;
                m.snapTo(ctx.absoluteVec(new Vec3(off[0] + at[0], off[1] + lead[1], off[2] + at[1])));
                m.setDeltaMovement(Vec3.ZERO);
                m.setYRot(yaw);
                m.setYHeadRot(yaw);
                m.setYBodyRot(yaw);
                m.setOnGround(true);
            }
            boolean alive = p != null && p.isAlive();
            Vec3 loc = alive ? ctx.relativeVec(p.position()).subtract(off[0], off[1], off[2]) : prev[0];
            if (alive) {
                tally.sample(p);
                boolean og = p.onGround(), sprint = p.isSprinting(), sneak = p.isShiftKeyDown();
                out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"pos\",\"id\":1,\"n\":\"%s\",\"self\":true,\"x\":%.4f,\"y\":%.4f,\"z\":%.4f,\"yaw\":%.3f,\"pitch\":%.3f,\"og\":%s}",
                        tick, name, mapX + loc.x, mapO[1] + loc.y, mapO[2] + loc.z, p.getYRot(), p.getXRot(), og));
                boolean glide = p.isFallFlying();
                if (glide) n[8]++;
                if (tick == 1 || sprint != prevSprint[0] || sneak != prevSneak[0] || glide != prevGlide[0])
                    out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"meta\",\"id\":1,\"self\":true,\"sneak\":%s,\"sprint\":%s,\"glide\":%s}", tick, sneak, sprint, glide));
                prevGlide[0] = glide;
                // 快捷栏变化与手持（terrain_runs.py 用它算消耗数和挖块时的手持），同录像解析的 hotbar / held 事件
                for (int i = 0; i < 9; i++) {
                    ItemStack s = p.getInventory().getItem(i);
                    String k = BuiltInRegistries.ITEM.getKey(s.getItem()) + " " + s.getCount();
                    if (k.equals(hotbar[i])) continue;
                    hotbar[i] = k;
                    out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"hotbar\",\"slot\":%d,\"item\":\"%s\",\"n\":%d}", tick, i, BuiltInRegistries.ITEM.getKey(s.getItem()), s.getCount()));
                }
                String held = BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString();
                if (!held.equals(hotbar[9])) {
                    hotbar[9] = held;
                    out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"held\",\"item\":\"%s\"}", tick, held));
                }
                if (prev[0] != null) {
                    double h = Math.hypot(loc.x - prev[0].x, loc.z - prev[0].z);
                    pathLen[0] += h;
                    if (h > 0.03) {
                        n[0]++;
                        if (sprint) n[1]++;
                        else noSprintWhy[BotInput.of(p).sprintDiag >> 10 & 15]++;
                    }
                    if (prevGround[0] && !og && loc.y - prev[0].y > 0.1) {
                        n[2]++;
                        if (sprint) n[3]++;
                    }
                }
                if (sneak) {
                    n[4]++;
                    sneakBy[Math.min(2, Math.max(0, BotInput.of(p).edgeSneakBy))]++;
                }
                prevGround[0] = og;
                prevSprint[0] = sprint;
                prevSneak[0] = sneak;
                for (var r : regions.entrySet()) {
                    JsonArray a = r.getValue().get(0).getAsJsonArray(), b = r.getValue().get(1).getAsJsonArray();
                    if (loc.x >= a.get(0).getAsInt() && loc.x < b.get(0).getAsInt() + 1 && loc.y >= a.get(1).getAsInt() && loc.y < b.get(1).getAsInt() + 1
                            && loc.z >= a.get(2).getAsInt() && loc.z < b.get(2).getAsInt() + 1) regionsHit.add(r.getKey());
                }
                // 放 / 挖：兵身边 6 格内和快照比
                int cx = (int) Math.floor(loc.x), cy = (int) Math.floor(loc.y), cz = (int) Math.floor(loc.z);
                for (int x = Math.max(clipX, cx - 6); x <= Math.min(size[0] - 1, cx + 6); x++)
                    for (int y = Math.max(0, cy - 6); y <= Math.min(size[1] - 1, cy + 6); y++)
                        for (int z = Math.max(0, cz - 6); z <= Math.min(size[2] - 1, cz + 6); z++) {
                            int i = (x * size[1] + y) * size[2] + z;
                            BlockState now = ctx.getLevel().getBlockState(base.offset(x, y, z));
                            if (now == snap[i]) continue;
                            if (now.isAir() && !snap[i].isAir()) n[6]++;
                            else if (!now.isAir() && (snap[i].isAir() || snap[i].canBeReplaced())) {
                                n[5]++;
                                // 谁放的（O11 D 批 1：平地脚边的圆石）：放下那一 tick 的仲裁结果与手 / 视角的持有者
                                BotInput in = BotInput.of(p);
                                SoldierGameTests.log("TERRAIN-PLACE %s t=%d at=(%d,%d,%d) self=(%.2f,%.2f,%.2f) block=%s why=%s holdBy=%s selectBy=%s lookBy=%s moveBy=%s primary=%s path=%s",
                                        test, tick, x, y, z, loc.x, loc.y, loc.z, path(now), io.github.noncontextual.playerecho.brain.BrainSystem.why(unit.id), in.holdBy, in.selectBy, in.lookBy, in.moveBy,
                                        unit.shadow == null || unit.shadow.snap == null ? "-" : unit.shadow.snap.primary, unit.nav().pathKind());
                            }
                            snap[i] = now;
                            out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"block\",\"x\":%d,\"y\":%d,\"z\":%d,\"b\":\"%s\"}", tick, mapX + x, mapO[1] + y, mapO[2] + z, path(now)));
                        }
                for (Entity e : ctx.getLevel().getEntities(p, new AABB(p.blockPosition()).inflate(48),
                        e -> (e instanceof ThrownEnderpearl || e instanceof WindCharge) && ((net.minecraft.world.entity.projectile.Projectile) e).getOwner() == p)) {
                    if (!seenProj.add(e.getId())) continue;
                    n[7]++;
                    Vec3 l = ctx.relativeVec(e.position()).subtract(off[0], off[1], off[2]);
                    out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"spawn\",\"id\":%d,\"type\":\"%s\",\"owner\":1,\"x\":%.3f,\"y\":%.3f,\"z\":%.3f}", tick, e.getId(),
                            BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()), mapX + l.x, mapO[1] + l.y, mapO[2] + l.z));
                }
                prev[0] = loc;
            }
            // 跟随：兵停在首领身边自己的偏好距离上（home.base + home.extra，对数正态，中位 5.2、p90 约 8.5），不进终点框；
            // 首领到了以后兵在终点 max(7, 偏好 + 2.5) 格内、同一层、着地即算到
            double homeR = follow && unit != null ? unit.command.homePreferred() : 0;
            boolean arrived = follow ? alive && leaderDone[0] >= 0 && p.onGround() && Math.abs(loc.y - end[1]) <= 1.2
                    && Math.hypot(loc.x - end[0], loc.z - end[2]) <= Math.max(7, homeR + 2.5)
                    : alive && loc.x >= e0[0] && loc.x < e1[0] + 1 && loc.z >= e0[2] && loc.z < e1[2] + 1 && loc.y >= e0[1] - 0.5 && loc.y < e1[1] + 1;
            boolean fell = !alive || loc.y < -4;
            if (!arrived && !fell && tick < LIMIT) return;
            done[0] = true;
            DRIVES.remove(name);
            if (follow) GtBots.kill(server, leader);
            String outcome = arrived ? "arrived" : fell ? (alive ? "fell" : "died") : "timeout";
            if (!alive) out.add(String.format(Locale.ROOT, "{\"t\":%d,\"ev\":\"respawn\",\"dim\":\"minecraft:overworld\"}", tick));
            Path dir = Path.of(System.getProperty("playerecho.terrain.dump", "terrain_runs")).toAbsolutePath();
            Path file = dir.resolve(test + ".jsonl");
            try {
                Files.createDirectories(dir);
                Files.write(file, out, StandardCharsets.UTF_8);
            } catch (java.io.IOException ex) {
                file = null;
            }
            tally.report(test + " style=" + System.getProperty("playerecho.terrain.style", "off"));
            if (io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON && unit != null) intentReport(test, tid, tier, unit.id, server.getTickCount(), outcome, dir);
            StringBuilder why = new StringBuilder();
            for (int i = 0; i < noSprintWhy.length; i++) if (noSprintWhy[i] > 0) why.append(i < BotInput.WHY_NAMES.length ? BotInput.WHY_NAMES[i] : "?" + i).append(':').append(noSprintWhy[i]).append(' ');
            SoldierGameTests.log("TERRAIN-WHY %s noSprintWhy=[%s] sneakBy other/habit/guard=%d/%d/%d", test, why.toString().trim(), sneakBy[0], sneakBy[1], sneakBy[2]);
            SoldierGameTests.log("TERRAIN-RUN %s unit=%s homeR=%.1f leaderDone=%d terrain=%d tier=%s outcome=%s ticks=%d path=%.1f moving=%d sprintShare=%.2f jumps=%d sprintJumps=%d sneakTicks=%d placed=%d mined=%d projectiles=%d regions=%s end=%s dump=%s",
                    test, name, homeR, leaderDone[0], tid, tier, outcome, tick, pathLen[0], n[0], n[0] == 0 ? 0 : n[1] / (double) n[0], n[2], n[3], n[4], n[5], n[6], n[7], regionsHit,
                    prev[0] == null ? "-" : String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)", prev[0].x, prev[0].y, prev[0].z), file);
            if (check != null) check.accept(new Result(outcome, (int) tick, n[8], n[5], n[6], n[7]));
            SoldierGameTests.finish(ctx);
        });
    }
}
