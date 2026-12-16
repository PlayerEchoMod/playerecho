package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.army.ListenerCount;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 整 tick 画像的一段（开到关）：每 tick 记账、每 WINDOW tick 一行（含 JVM 与世界采样）、最慢 tick、收尾写 tickprof_*.csv / .json（tick_profile.md §3）。
 * 全部在服务端线程上跑；采样与记账的耗时计入 self 列。
 */
final class TickProfIo {
    private TickProfIo() {}

    static final String[] SAMPLES = {"soldiers", "real", "fake_other", "e_hostile", "e_mob", "e_proj", "e_item", "e_other", "chunks_loaded", "chunks_ticking",
            "est_view_all", "est_view_real", "est_sim_all", "est_sim_real", "dist_min", "dist_med", "dist_max", "owner_tracked", "heap_used_mb",
            "heap_committed_mb", "heap_max_mb", "gc_count", "cpu_server_ms", "cpu_render_ms", "cpu_jvm_ms", "alloc_jvm_mb", "proc_cores", "sys_load",
            "soldiers_active", "soldiers_dead", "soldiers_with_real", "chunks_ow", "chunks_nether", "chunks_end", "ent_ow", "ent_nether", "ent_end",
            "players_ow", "players_nether", "players_end"};
    /** 采样下标（SAMPLES 的位置） */
    private static final int S_ACTIVE = 28, S_DEAD = 29, S_WITH_REAL = 30, S_CHUNKS_DIM = 31, S_ENT_DIM = 34, S_PLAYERS_DIM = 37;

    private static final com.sun.management.ThreadMXBean TMX = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final List<GarbageCollectorMXBean> PAUSE_GC = new ArrayList<>();
    private static final boolean CPU_OK, ALLOC_OK;

    static {
        boolean cpu = false, alloc = false;
        try {
            cpu = TMX.isCurrentThreadCpuTimeSupported() && TMX.isThreadCpuTimeEnabled();
            alloc = TMX.isThreadAllocatedMemorySupported() && TMX.isThreadAllocatedMemoryEnabled();
        } catch (Throwable ignored) {
        }
        CPU_OK = cpu;
        ALLOC_OK = alloc;
        // 停顿型收集器：并发周期（G1 Concurrent GC、ZGC / Shenandoah 的 Cycles）不算停顿
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans())
            if (!b.getName().contains("Concurrent") && !b.getName().contains("Cycles")) PAUSE_GC.add(b);
    }

    static long gcNanos() {
        long ms = 0;
        for (int i = 0, n = PAUSE_GC.size(); i < n; i++) ms += Math.max(0, PAUSE_GC.get(i).getCollectionTime());
        return ms * 1_000_000L;
    }

    static long cpuNow() {
        return CPU_OK ? TMX.getCurrentThreadCpuTime() : -1;
    }

    static long allocNow() {
        return ALLOC_OK ? TMX.getCurrentThreadAllocatedBytes() : -1;
    }

    // ---- 一段 ----
    private static long[] win, winN, tot, totN;
    private static long[][] worst;
    private static int worstN, winTicks, totTicks;
    private static long winTick0 = -1, firstTick = -1, lastTick = -1, winLoopMax, startMillis, winWall0, gcCount0;
    private static long[] lsn0, lsnN0;
    private static List<String> rows;
    private static JsonObject meta;
    private static final Map<Long, long[]> THREAD_LAST = new HashMap<>();
    private static final Map<String, long[]> THREAD_GROUPS = new HashMap<>();
    private static final Map<Long, String> THREAD_GROUP_OF = new HashMap<>();
    private static String startReason;

    static void start(MinecraftServer s, String why) {
        TickProfEvents.wrapOnce();
        win = new long[TickProf.NC];
        winN = new long[TickProf.NT];
        tot = new long[TickProf.NC];
        totN = new long[TickProf.NT];
        worst = new long[TickProf.WORST][];
        worstN = winTicks = totTicks = 0;
        winTick0 = firstTick = lastTick = -1;
        winLoopMax = 0;
        startMillis = System.currentTimeMillis();
        winWall0 = System.nanoTime();
        gcCount0 = gcCount();
        lsn0 = TickProfEvents.ns.clone();
        lsnN0 = TickProfEvents.calls.clone();
        rows = new ArrayList<>();
        startReason = why;
        THREAD_LAST.clear();
        THREAD_GROUPS.clear();
        THREAD_GROUP_OF.clear();
        sampleThreads(null);
        procCpu0 = procCpu();
        procWall0 = System.nanoTime();
        startSysLoad();
        registerChunkEvents();
        drainChunkEvents(new long[TickProf.NC]);
        // 一对 nanoTime 的代价（自身开销估计用）：三轮各 20000 次取最快的一轮（第一轮可能还没编译）
        double best = Double.MAX_VALUE;
        long x = 0;
        for (int r = 0; r < 3; r++) {
            long t = System.nanoTime();
            for (int i = 0; i < 20000; i++) x += System.nanoTime();
            best = Math.min(best, (System.nanoTime() - t) / 10000.0);
        }
        TickProf.pairNs = best + (x == 42 ? 1 : 0);
        meta = meta(s);
        TickProfLog.install();
        ModLog.LOG.info("[tickprof] on ({})", why);
    }

    private static long procCpu0 = -1, procWall0;
    /**
     * 整机 CPU 占用（0–1，含别的进程：同机的编译、测试服）。getCpuLoad 在 Windows 上第一次要几百毫秒，所以放在一条后台守护线程里每秒读一次，
     * 服务端线程只读这个值；-1 = 还没读到
     */
    private static volatile double sysLoad = -1;
    private static Thread sysThread;

    private static void startSysLoad() {
        if (sysThread != null && sysThread.isAlive()) return;
        sysLoad = -1;
        sysThread = new Thread(() -> {
            try {
                if (!(ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)) return;
                while (TickProf.on || sysLoad < 0) {
                    double l = os.getCpuLoad();
                    if (l >= 0) sysLoad = l;
                    Thread.sleep(1000);
                }
            } catch (InterruptedException ignored) {
            } catch (Throwable e) {
                ModLog.LOG.warn("[tickprof] system load sampler stopped: {}", e.toString());
            }
        }, "playerecho-tickprof-load");
        sysThread.setDaemon(true);
        sysThread.setPriority(Thread.MIN_PRIORITY);
        sysThread.start();
    }

    private static long procCpu() {
        try {
            return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os ? os.getProcessCpuTime() : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    private static long gcCount() {
        long n = 0;
        for (GarbageCollectorMXBean b : PAUSE_GC) n += Math.max(0, b.getCollectionCount());
        return n;
    }

    /** TickProf.loopReturn：一 tick 记完（CUR / CUR_N 是这一 tick 的） */
    public static void endTick(long tick) {
        long t0 = System.nanoTime();
        long[] cur = TickProf.CUR, curN = TickProf.CUR_N;
        if (firstTick < 0) firstTick = tick;
        lastTick = tick;
        if (winTick0 < 0) winTick0 = tick;
        for (int i = 0; i < TickProf.NC; i++) {
            win[i] += cur[i];
            tot[i] += cur[i];
        }
        for (int i = 0; i < TickProf.NT; i++) {
            winN[i] += curN[i];
            totN[i] += curN[i];
        }
        winTicks++;
        totTicks++;
        winLoopMax = Math.max(winLoopMax, cur[TickProf.LOOP]);
        keepWorst(cur, curN, tick);
        if (winTicks >= TickProf.WINDOW) flushWindow(TickProf.server);
        long self = System.nanoTime() - t0;
        win[TickProf.SELF] += self;
        tot[TickProf.SELF] += self;
    }

    private static void keepWorst(long[] cur, long[] curN, long tick) {
        long loop = cur[TickProf.LOOP];
        int at = -1;
        if (worstN < worst.length) at = worstN++;
        else {
            for (int i = 0; i < worstN; i++) if (worst[i][TickProf.LOOP] < loop && (at < 0 || worst[i][TickProf.LOOP] < worst[at][TickProf.LOOP])) at = i;
            if (at < 0) return;
        }
        long[] r = new long[TickProf.NC + TickProf.CALLS.length + 1];
        System.arraycopy(cur, 0, r, 0, TickProf.NC);
        for (int i = 0; i < TickProf.CALLS.length; i++) r[TickProf.NC + i] = curN[TickProf.CALLS[i]];
        r[r.length - 1] = tick;
        worst[at] = r;
    }

    private static void flushWindow(MinecraftServer s) {
        if (winTicks == 0) return;
        double[] smp = s == null ? new double[SAMPLES.length] : sample(s);
        long wall = System.nanoTime() - winWall0;
        winWall0 = System.nanoTime();
        StringBuilder b = new StringBuilder("W,").append(winTick0).append(',').append(winTicks).append(',').append(ms(wall)).append(',')
                .append(ms(winLoopMax));
        for (int i = 0; i < TickProf.NT; i++) b.append(',').append(String.format(Locale.ROOT, "%.3f", win[i] / 1e6 / winTicks));
        for (int c : TickProf.CALLS) b.append(',').append(String.format(Locale.ROOT, "%.2f", (double) winN[c] / winTicks));
        for (int i = TickProf.NT; i < TickProf.NC; i++) b.append(',').append(String.format(Locale.ROOT, "%.2f", (double) win[i] / winTicks));
        for (double v : smp) b.append(',').append(String.format(Locale.ROOT, "%.2f", v));
        rows.add(b.toString());
        Arrays.fill(win, 0);
        Arrays.fill(winN, 0);
        winTicks = 0;
        winTick0 = -1;
        winLoopMax = 0;
    }

    private static String ms(long ns) {
        return String.format(Locale.ROOT, "%.3f", ns / 1e6);
    }

    // ---- 采样（每窗口一次） ----

    private static double[] sample(MinecraftServer s) {
        double[] v = new double[SAMPLES.length];
        try {
            sampleWorld(s, v);
        } catch (RuntimeException e) {
            ModLog.LOG.warn("[tickprof] world sample failed: {}", e.toString());
        }
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        v[18] = heap.getUsed() / 1048576.0;
        v[19] = heap.getCommitted() / 1048576.0;
        v[20] = heap.getMax() / 1048576.0;
        long gc = gcCount();
        v[21] = gc - gcCount0;
        gcCount0 = gc;
        double[] th = sampleThreads(TickProf.thread);
        v[22] = th[0];
        v[23] = th[1];
        v[24] = th[2];
        v[25] = th[3];
        // 进程 CPU（含 GC / JIT 等非 Java 线程）÷ 墙钟 = 平均占用几个核；不用 getCpuLoad / getProcessCpuLoad：Windows 上一次 30–670 ms
        long pc = procCpu(), now = System.nanoTime();
        if (pc >= 0 && procCpu0 >= 0 && now > procWall0) v[26] = (double) (pc - procCpu0) / (now - procWall0);
        procCpu0 = pc;
        procWall0 = now;
        v[27] = sysLoad;
        return v;
    }

    private static void sampleWorld(MinecraftServer s, double[] v) {
        List<ServerPlayer> real = new ArrayList<>(), soldiers = new ArrayList<>(), all = s.getPlayerList().getPlayers();
        for (ServerPlayer p : all) {
            int c = TickProf.category(p);
            if (c == 0) soldiers.add(p);
            else if (c == 2) real.add(p);
            else v[2]++;
        }
        v[0] = soldiers.size();
        v[1] = real.size();
        int[] cat = new int[8];
        long loaded = 0, ticking = 0;
        for (ServerLevel w : s.getAllLevels()) {
            int d = dim(w), n = 0;
            for (Entity e : w.getAllEntities()) {
                cat[TickProf.category(e)]++;
                n++;
            }
            int lc = w.getChunkSource().getLoadedChunksCount();
            loaded += lc;
            ticking += w.getChunkSource().chunkMap.getDistanceManager().getNaturalSpawnChunkCount();
            v[S_CHUNKS_DIM + d] += lc;
            v[S_ENT_DIM + d] += n;
            v[S_PLAYERS_DIM + d] += w.players().size();
        }
        // 兵：输入层 2 tick 内接管过的（在被驱动）、死了还没移除的、与真人同一维度的；其余在别的维度（停兵台等）或待命
        for (ServerPlayer p : soldiers) {
            if (BotInput.active(p) != null) v[S_ACTIVE]++;
            if (!p.isAlive()) v[S_DEAD]++;
            for (ServerPlayer r : real)
                if (WorldScope.same(r, p)) {
                    v[S_WITH_REAL]++;
                    break;
                }
        }
        for (int i = 3; i < 8; i++) v[i] = cat[i];
        v[8] = loaded;
        v[9] = ticking;
        int vd = s.getPlayerList().getViewDistance(), sd = s.getPlayerList().getSimulationDistance();
        v[10] = union(all, vd);
        v[11] = union(real, vd);
        v[12] = union(all, sd);
        v[13] = union(real, sd);
        double[] d = new double[real.size() * soldiers.size()];
        int n = 0;
        long tracked = 0;
        for (ServerPlayer r : real) {
            if (r.connection instanceof ListenerCount.Holder h) tracked += h.playerecho$listening();
            for (ServerPlayer p : soldiers) if (WorldScope.same(p, r)) d[n++] = Math.sqrt(p.distanceToSqr(r));
        }
        Arrays.sort(d, 0, n);
        v[14] = n == 0 ? -1 : d[0];
        v[15] = n == 0 ? -1 : d[n / 2];
        v[16] = n == 0 ? -1 : d[n - 1];
        v[17] = tracked;
    }

    /** 0 主世界（含模组维度）1 下界 2 末地 */
    private static int dim(ServerLevel w) {
        var k = w.dimension();
        return k == net.minecraft.world.level.Level.NETHER ? 1 : k == net.minecraft.world.level.Level.END ? 2 : 0;
    }

    // ---- 区块加载 / 生成 / 卸载次数（Fabric ServerChunkEvents；第一段画像开始时登记一次，画像关着时只多一次布尔判断） ----
    private static final java.util.concurrent.atomic.AtomicLong LOADS = new java.util.concurrent.atomic.AtomicLong(),
            GENS = new java.util.concurrent.atomic.AtomicLong(), UNLOADS = new java.util.concurrent.atomic.AtomicLong();
    private static boolean chunkEvents;

    private static void registerChunkEvents() {
        if (chunkEvents) return;
        chunkEvents = true;
        Hooks.CHUNK_LOAD.register((w, c) -> {
            if (TickProf.on) LOADS.incrementAndGet();
        });
        Hooks.CHUNK_GENERATE.register((w, c) -> {
            if (TickProf.on) GENS.incrementAndGet();
        });
        Hooks.CHUNK_UNLOAD.register((w, c) -> {
            if (TickProf.on) UNLOADS.incrementAndGet();
        });
    }

    static void drainChunkEvents(long[] cur) {
        cur[TickProf.CHUNK_LOADS] += LOADS.getAndSet(0);
        cur[TickProf.CHUNK_GENS] += GENS.getAndSet(0);
        cur[TickProf.CHUNK_UNLOADS] += UNLOADS.getAndSet(0);
    }

    private static boolean[] grid = new boolean[0];

    /**
     * 这些玩家以 r 为半径的正方形区块范围的并集格数（按维度分开算再加总）；r = 视距估「因玩家加载的区块」，r = 模拟距离估「因玩家 tick 的区块」。
     * 原版票的传播按切比雪夫距离，所以用正方形；c2me 等改了票的不在此估计之内，对照实测 chunks_loaded / chunks_ticking。范围大于 2^22 格记 -1
     */
    static long union(List<ServerPlayer> ps, int r) {
        Map<ServerLevel, List<ServerPlayer>> byWorld = new HashMap<>();
        for (ServerPlayer p : ps) byWorld.computeIfAbsent(p.level(), k -> new ArrayList<>()).add(p);
        long total = 0;
        for (List<ServerPlayer> l : byWorld.values()) {
            int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (ServerPlayer p : l) {
                int x = p.chunkPosition().x, z = p.chunkPosition().z;
                x0 = Math.min(x0, x - r);
                z0 = Math.min(z0, z - r);
                x1 = Math.max(x1, x + r);
                z1 = Math.max(z1, z + r);
            }
            long w = x1 - x0 + 1L, h = z1 - z0 + 1L;
            if (w * h > (1 << 22)) return -1;
            int cells = (int) (w * h);
            if (grid.length < cells) grid = new boolean[cells];
            else Arrays.fill(grid, 0, cells, false);
            for (ServerPlayer p : l) {
                int x = p.chunkPosition().x - r - x0, z = p.chunkPosition().z - r - z0;
                for (int dz = 0; dz <= 2 * r; dz++) Arrays.fill(grid, (int) ((z + dz) * w + x), (int) ((z + dz) * w + x + 2 * r + 1), true);
            }
            for (int i = 0; i < cells; i++) if (grid[i]) total++;
        }
        return total;
    }

    /**
     * 本 JVM 全部线程的 CPU 与分配（按线程名把数字换成 # 归组，进 JSON）；返回本窗口 {服务端线程 CPU ms, 渲染线程 CPU ms, 全部线程 CPU ms, 全部分配 MB}。
     * server = null：只记基线
     */
    private static double[] sampleThreads(Thread server) {
        double[] out = new double[4];
        try {
            ThreadGroup g = Thread.currentThread().getThreadGroup();
            while (g.getParent() != null) g = g.getParent();
            Thread[] ts = new Thread[g.activeCount() * 2 + 16];
            int n = g.enumerate(ts, true);
            long[] ids = new long[n];
            for (int i = 0; i < n; i++) ids[i] = ts[i].threadId();
            long[] alloc = ALLOC_OK ? TMX.getThreadAllocatedBytes(ids) : new long[n];
            for (int i = 0; i < n; i++) {
                long cpu = CPU_OK ? TMX.getThreadCpuTime(ids[i]) : -1;
                if (cpu < 0) continue;
                long[] last = THREAD_LAST.get(ids[i]);
                long dc = last == null ? 0 : cpu - last[0], da = last == null || alloc[i] < 0 ? 0 : alloc[i] - last[1];
                if (last == null) THREAD_LAST.put(ids[i], new long[]{cpu, alloc[i]});
                else {
                    last[0] = cpu;
                    last[1] = alloc[i];
                }
                if (server == null) continue;
                String name = ts[i].getName();
                String gname = THREAD_GROUP_OF.computeIfAbsent(ids[i], k -> name.replaceAll("\\d+", "#"));
                long[] grp = THREAD_GROUPS.computeIfAbsent(gname, k -> new long[3]);
                grp[0] += dc;
                grp[1] += da;
                grp[2] = Math.max(grp[2], 1);
                out[2] += dc / 1e6;
                out[3] += da / 1048576.0;
                if (ts[i] == server) out[0] += dc / 1e6;
                else if (name.equals("Render thread")) out[1] += dc / 1e6;
            }
        } catch (Throwable e) {
            ModLog.LOG.warn("[tickprof] thread sample failed: {}", e.toString());
        }
        return out;
    }

    // ---- 收尾写文件 ----

    /** base = 不带扩展名的输出路径（null = bench 目录里按当前时间起名） */
    public static void finish(Path base, String why) {
        if (!TickProf.on) return;
        TickProfLog.uninstall();
        try {
            if (winTicks > 0) flushWindow(TickProf.server);
            if (base == null) {
                Path dir = BenchStats.dir();
                Files.createDirectories(dir);
                base = dir.resolve("tickprof_" + BenchStats.stamp());
            }
            Path csv = base.resolveSibling(base.getFileName() + ".csv");
            for (int i = 2; Files.exists(csv); i++) csv = base.resolveSibling(base.getFileName() + "_" + i + ".csv");
            Files.write(csv, csv(why), StandardCharsets.UTF_8);
            Path json = csv.resolveSibling(csv.getFileName().toString().replaceFirst("\\.csv$", ".json"));
            Files.writeString(json, new GsonBuilder().setPrettyPrinting().create().toJson(summary(why)), StandardCharsets.UTF_8);
            ModLog.LOG.info("[tickprof] wrote {}", csv.toAbsolutePath());
        } catch (Throwable e) {
            ModLog.LOG.warn("[tickprof] write failed", e);
        } finally {
            TickProf.stopped();
        }
    }

    private static List<String> csv(String why) {
        List<String> out = new ArrayList<>(rows.size() + worstN + 4);
        out.add(String.format(Locale.ROOT, "# tickprof start=%d end=%d ticks=%d window=%d startReason=%s endReason=%s integrated=%s view=%s sim=%s cpus=%d debug=%s",
                firstTick, lastTick, totTicks, TickProf.WINDOW, startReason, why, meta.get("integrated"), meta.get("viewDistance"), meta.get("simulationDistance"),
                Runtime.getRuntime().availableProcessors(), InputSession.debug));
        StringBuilder h = new StringBuilder("#W,tick,ticks,wall_ms,loop_max_ms");
        StringBuilder x = new StringBuilder("#X,tick");
        for (int i = 0; i < TickProf.NT; i++) {
            h.append(',').append(TickProf.name(i)).append("_ms");
            x.append(',').append(TickProf.name(i)).append("_ms");
        }
        for (int c : TickProf.CALLS) {
            h.append(",n_").append(TickProf.name(c));
            x.append(",n_").append(TickProf.name(c));
        }
        for (int i = TickProf.NT; i < TickProf.NC; i++) {
            h.append(',').append(TickProf.name(i));
            x.append(',').append(TickProf.name(i));
        }
        for (String smp : SAMPLES) h.append(',').append(smp);
        out.add(h.toString());
        out.addAll(rows);
        out.add(x.toString());
        Integer[] order = new Integer[worstN];
        for (int i = 0; i < worstN; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Long.compare(worst[b][TickProf.LOOP], worst[a][TickProf.LOOP]));
        for (int k : order) {
            long[] r = worst[k];
            StringBuilder b = new StringBuilder("X,").append(r[r.length - 1]);
            for (int i = 0; i < TickProf.NT; i++) b.append(',').append(ms(r[i]));
            for (int i = 0; i < TickProf.CALLS.length; i++) b.append(',').append(r[TickProf.NC + i]);
            for (int i = TickProf.NT; i < TickProf.NC; i++) b.append(',').append(r[i]);
            out.add(b.toString());
        }
        return out;
    }

    private static JsonObject meta(MinecraftServer s) {
        JsonObject m = new JsonObject();
        m.addProperty("integrated", !s.isDedicatedServer());
        m.addProperty("viewDistance", s.getPlayerList().getViewDistance());
        m.addProperty("simulationDistance", s.getPlayerList().getSimulationDistance());
        m.addProperty("cpus", Runtime.getRuntime().availableProcessors());
        m.addProperty("heapMaxMb", Runtime.getRuntime().maxMemory() / 1048576);
        m.addProperty("debug", InputSession.debug);
        m.addProperty("stats", InputSession.stats);
        m.addProperty("threadCpu", CPU_OK);
        m.addProperty("threadAlloc", ALLOC_OK);
        m.addProperty("timerPairNs", Math.round(TickProf.pairNs * 10) / 10.0);
        JsonArray gcs = new JsonArray();
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) gcs.add(b.getName() + (PAUSE_GC.contains(b) ? "" : " (not counted as pause)"));
        m.add("gc", gcs);
        // 只留 -X / -XX 与本 mod 的 -D（启动器可能在 JVM 参数里放别的东西）
        JsonArray args = new JsonArray();
        for (String a : ManagementFactory.getRuntimeMXBean().getInputArguments())
            if (a.startsWith("-X") || a.startsWith("-Dplayerecho.")) args.add(a);
        m.add("jvmArgs", args);
        JsonArray mods = new JsonArray();
        for (Platform.ModInfo c : Platform.I.mods()) mods.add(c.id() + " " + c.version());
        m.add("mods", mods);
        return m;
    }

    private static JsonObject summary(String why) {
        JsonObject o = new JsonObject();
        o.addProperty("startTick", firstTick);
        o.addProperty("endTick", lastTick);
        o.addProperty("ticks", totTicks);
        o.addProperty("seconds", (System.currentTimeMillis() - startMillis) / 1000.0);
        o.addProperty("startReason", startReason);
        o.addProperty("endReason", why);
        o.addProperty("logHook", TickProfLog.installed || tot[TickProf.LOG] > 0 || totN[TickProf.LOG] > 0);
        o.add("meta", meta);
        int t = Math.max(1, totTicks);
        JsonObject mean = new JsonObject();
        JsonArray silent = new JsonArray();
        for (int i = 0; i < TickProf.NT; i++) {
            JsonObject c = new JsonObject();
            c.addProperty("msPerTick", Math.round(tot[i] / 1e3 / t) / 1e3);
            c.addProperty("callsPerTick", Math.round(totN[i] * 100.0 / t) / 100.0);
            mean.add(TickProf.name(i), c);
            if (tot[i] == 0 && totN[i] == 0 && i != TickProf.SELF) silent.add(TickProf.name(i));
        }
        for (int i = TickProf.NT; i < TickProf.NC; i++) mean.addProperty(TickProf.name(i), Math.round(tot[i] * 100.0 / t) / 100.0);
        o.add("perTick", mean);
        o.add("silent", silent);
        // 回调：每 tick 毫秒降序
        long[] ns = TickProfEvents.ns, calls = TickProfEvents.calls;
        Integer[] ord = new Integer[ns.length];
        for (int i = 0; i < ns.length; i++) ord[i] = i;
        Arrays.sort(ord, (a, b) -> Long.compare(ns[b] - at(lsn0, b), ns[a] - at(lsn0, a)));
        JsonArray ls = new JsonArray();
        for (int i : ord) {
            long d = ns[i] - at(lsn0, i), n = calls[i] - at(lsnN0, i);
            if (n == 0) continue;
            JsonObject l = new JsonObject();
            l.addProperty("listener", TickProfEvents.LABELS.get(i));
            l.addProperty("msPerTick", Math.round(d / 1e3 / t) / 1e3);
            l.addProperty("callsPerTick", Math.round(n * 100.0 / t) / 100.0);
            ls.add(l);
        }
        o.add("listeners", ls);
        List<Map.Entry<String, long[]>> th = new ArrayList<>(THREAD_GROUPS.entrySet());
        th.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        JsonArray threads = new JsonArray();
        double secs = Math.max(0.001, (System.currentTimeMillis() - startMillis) / 1000.0);
        for (Map.Entry<String, long[]> e : th) {
            if (e.getValue()[0] < 1_000_000L && e.getValue()[1] < 1048576L) continue;
            JsonObject j = new JsonObject();
            j.addProperty("thread", e.getKey());
            j.addProperty("cpuMs", Math.round(e.getValue()[0] / 1e6));
            j.addProperty("cpuShareOfOneCore", Math.round(e.getValue()[0] / 1e9 / secs * 1000) / 1000.0);
            j.addProperty("allocMb", Math.round(e.getValue()[1] / 1048576.0));
            threads.add(j);
        }
        o.add("threads", threads);
        return o;
    }

    private static long at(long[] a, int i) {
        return i < a.length ? a[i] : 0;
    }
}
