package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.army.PerfNoTrack;

import io.github.noncontextual.playerecho.platform.MixinGate;

import io.github.noncontextual.playerecho.brain.StateProf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 整 tick 画像（docs/design/tick_profile.md）：服务端一整个 tick 连同 tick 之间的空档，按原版阶段、实体类别、tick 回调（本 mod 与别的 mod）分开计时，
 * 每 WINDOW tick 一行；另记最慢的 WORST 个 tick 的整行。JVM（GC、分配、各线程 CPU）与世界（区块、实体、真人离兵距离）每窗口采样一次（TickProfIo）。
 * 开关跟状态画像走（StateProf.on，状态画像开的下一 tick 起记，状态画像写文件时一起写 tickprof_&lt;同一时间戳&gt;）；
 * -Dplayerecho.tickProf=off：不装任何东西（钩子只剩一次静态布尔判断），=force：开服第二个 tick 起记、关服写文件。
 * 钩子在 mixin/tickprof（require = 0：别的 mod 改掉了目标就少那一列，JSON 的 silent 列出整段从没触发的列）。
 * 状态只在服务端线程读写：每个钩子先比线程，其他线程（c2me、大脑工作线程、客户端）直接返回。
 */
public final class TickProf {
    private TickProf() {}

    public static final String MODE = SwitchRegistry.property("playerecho.tickProf", "auto");
    /** tickprof 那组 mixin 加载了（MixinGate：开发环境或显式带了 -Dplayerecho.tickProf）且没关。开发环境读 fabric.development（同 FabricLoader 的来源；单元测试里没有 FabricLoader） */
    public static final boolean ENABLED = !"off".equalsIgnoreCase(MODE)
            && MixinGate.tickProf(Boolean.getBoolean("fabric.development"), SwitchRegistry.property("playerecho.tickProf"));
    static final boolean FORCE = "force".equalsIgnoreCase(MODE);
    public static final int WINDOW = 100, WORST = 20;

    private static final List<String> NAMES = new ArrayList<>();

    private static int col(String n) {
        NAMES.add(n);
        return NAMES.size() - 1;
    }

    // ---- 时间列（纳秒累计；文件里是每 tick 毫秒）。顺序 = 报表里的树（tools/perf/tickprof.py 的 TREE） ----
    public static final int PERIOD = col("period"), BETWEEN = col("between"), WAIT = col("wait"), TASKS = col("tasks"), CHUNKTASKS = col("chunktasks"),
            LOOP = col("loop"), PACKETS = col("packets"), TICK = col("tick"), START_CB = col("start_cb"), WORLDS = col("worlds"), FUNCTIONS = col("functions"),
            WORLD = col("world"), W_OVERWORLD = col("w_overworld"), W_NETHER = col("w_nether"), W_END = col("w_end"), W_OTHER = col("w_other"),
            SCHED = col("sched"), CMDBLOCK = col("cmdblock"), CHUNKMGR = col("chunkmgr"), TICKETS = col("tickets"), HOLDERS = col("holders"),
            TICKCHUNKS = col("tickchunks"), SPAWNSETUP = col("spawnsetup"), RANDOMTICK = col("randomtick"), SPAWNERS = col("spawners"),
            BROADCAST = col("broadcast"), TRACKING = col("tracking"), WATCH = col("watch"), TRK_SOLDIER = col("trk_soldier"), TRK_OTHER = col("trk_other"),
            CHUNKUNLOAD = col("chunkunload"), BLOCKEVENTS = col("blockevents"), WORLD_CB = col("world_cb"), ENTITIES = col("entities"),
            ENT0 = col("ent_soldier"), ENT_FAKE = col("ent_fake"), ENT_REAL = col("ent_real"), ENT_HOSTILE = col("ent_hostile"), ENT_MOB = col("ent_mob"),
            ENT_PROJ = col("ent_proj"), ENT_ITEM = col("ent_item"), ENT_OTHER = col("ent_other"),
            S_PLAYERTICK = col("s_playertick"), S_IN_HEAD = col("s_input_head"), S_IN_TAIL = col("s_input_tail"), S_MOVE = col("s_move"),
            S_CRAM = col("s_cramming"), S_EQUIP = col("s_equipment"), S_SCREEN = col("s_screen"), S_INV = col("s_inventory"), CARPET_ACTION = col("carpet_action"),
            // §15 B / E：输入层分项（头：反射 ElytraNet、后果检查 InputGuard、靠边 / 前方危险 / 身体扫掠 / 挤柱顶、推出方块 ClientPush、物理审计头；
            // 尾：移动包结算 ClientMotion.send、物理审计尾）与待命兵（没有要按的键与动作的兵）的头 + 尾
            IN_ELYTRA = col("in_elytra"), IN_GUARD = col("in_guard"), IN_EDGE = col("in_edge"), IN_PUSH = col("in_push"), IN_AUDIT = col("in_audit"),
            IN_SEND = col("in_send"), S_IN_IDLE = col("s_input_idle"),
            BLOCKENTITIES = col("blockentities"), ENTITYMGR = col("entitymgr"), NETIO = col("netio"), NET_REAL = col("net_real"), NET_FAKE = col("net_fake"),
            R_PLAYERTICK = col("r_playertick"), CHUNKSEND_S = col("chunksend_soldier"), CHUNKSEND_R = col("chunksend_real"), END_CB = col("end_cb"),
            BRAIN = col("brain"), CARPET_TICK = col("carpet_tick"), SELECTOR = col("selector"), WAYPOINT = col("waypoint"), POS_S = col("pos_soldier"), POS_R = col("pos_real"), LOG = col("log"), GC = col("gc"),
            CPU = col("cpu"), SELF = col("self");
    public static final int NT = NAMES.size();
    // ---- 次数列（不计时） ----
    public static final int PUSH_SS = col("push_ss"), PUSH_S = col("push_s"), PUSH_O = col("push_o"), CHUNKPKT_S = col("chunkpkt_soldier"),
            CHUNKPKT_R = col("chunkpkt_real"), ALLOC = col("alloc_kb"),
            CHUNK_LOADS = col("chunk_loads"), CHUNK_GENS = col("chunk_gens"), CHUNK_UNLOADS = col("chunk_unloads"),
            // §15 A：限频压掉的调试行（Dbg.Gate）
            DBG_QUIET = col("dbg_quiet"),
            // §15 B：兵挪动时从追踪器观察者里拿掉的玩家数、跳过的 listeners.remove 数、计数已坏（ListenerCount.broken，每 tick 1）
            TRK_FILTERED = col("trk_filtered"), TRK_NOREMOVE = col("trk_noremove"), LC_BROKEN = col("lc_broken");
    public static final int NC = NAMES.size();
    /** 文件里同时写每 tick 调用次数的时间列（按对象调用的那些） */
    static final int[] CALLS = {WATCH, TRK_SOLDIER, TRK_OTHER, ENT0, ENT_FAKE, ENT_REAL, ENT_HOSTILE, ENT_MOB, ENT_PROJ, ENT_ITEM, ENT_OTHER, S_MOVE,
            NET_REAL, NET_FAKE, CHUNKSEND_S, CHUNKSEND_R, POS_S, POS_R, LOG, GC, TICKCHUNKS, CMDBLOCK, SELECTOR, WAYPOINT, S_IN_IDLE, IN_SEND};

    /**
     * 抽样计时（自身开销，tick_profile.md §5）：高频列每 2^k 次调用只计一次、耗时 × 2^k，次数照全记；抽哪一次每 tick 随机起点（同一批实体每 tick
     * 顺序相同，固定起点会总抽到同一批）。兵自己的整段、playerTick、输入层、移动与真人一律全计
     */
    public static final int[] SHIFT = new int[NAMES.size()];

    static {
        SHIFT[TRK_SOLDIER] = SHIFT[TRK_OTHER] = SHIFT[WATCH] = 2;
        SHIFT[ENT_FAKE] = SHIFT[ENT_HOSTILE] = SHIFT[ENT_MOB] = SHIFT[ENT_PROJ] = SHIFT[ENT_ITEM] = SHIFT[ENT_OTHER] = 2;
        SHIFT[S_CRAM] = SHIFT[S_EQUIP] = SHIFT[S_SCREEN] = SHIFT[S_INV] = 1;
        SHIFT[CMDBLOCK] = SHIFT[SELECTOR] = 3;
        SHIFT[WAYPOINT] = 2;
    }

    private static final int[] SEQ = new int[NAMES.size()];
    private static long rnd = 0x9E3779B97F4A7C15L;

    static String name(int c) {
        return NAMES.get(c);
    }

    // ---- 热路径状态（服务端线程） ----
    /** 有一段在记；mixin 的钩子先看它 */
    public static volatile boolean on;
    public static Thread thread;
    public static MinecraftServer server;
    private static final long[] T0 = new long[NT];
    public static final long[] CUR = new long[NC], CUR_N = new long[NT];
    private static boolean inLoop, ticked, skipFirst;
    private static long loopStart, lastEnd, cpuHead, allocHead, brainHead, gcHead, gcLastEnd;
    private static int depth, entCat = -1, trkCat = -1, sendCat = -1, ptCat = -1;
    private static Entity ent;
    private static boolean soldierCtx;
    /** 每 tick 计时调用对数（自身开销估计 = 对数 × PAIR_NS） */
    public static long pairs;
    static double pairNs;

    public static boolean here() {
        return Thread.currentThread() == thread;
    }

    public static void begin(int p) {
        if (Thread.currentThread() == thread) start(p);
    }

    /** 抽样跳过的调用只记次数（T0 留 0，end 不计时） */
    private static void start(int p) {
        int k = SHIFT[p];
        if (k != 0 && (SEQ[p]++ & (1 << k) - 1) != 0) {
            CUR_N[p]++;
            return;
        }
        T0[p] = System.nanoTime();
    }

    public static void end(int p) {
        if (Thread.currentThread() != thread) return;
        long s = T0[p];
        if (s == 0) return;
        T0[p] = 0;
        CUR[p] += System.nanoTime() - s << SHIFT[p];
        CUR_N[p]++;
        pairs++;
    }

    /** 可能嵌套的阶段（实体选择器）：已在计的不重开，内层的 end 由 depth 吞掉 */
    private static int selDepth;

    public static void beginSelector() {
        if (Thread.currentThread() == thread && selDepth++ == 0) start(SELECTOR);
    }

    public static void endSelector() {
        if (Thread.currentThread() == thread && selDepth > 0 && --selDepth == 0) end(SELECTOR);
    }

    /** 大脑整段墙钟（PlayerEcho 包 BrainSystem.tick 的那个 END 监听；PerfTicks.brainNanos 在 dev ticktimes 开着时每 tick 清零，不能拿来做差） */
    public static void brain(long ns) {
        if (on && Thread.currentThread() == thread) {
            CUR[BRAIN] += ns;
            CUR_N[BRAIN]++;
        }
    }

    /** 调用方自己取的起点（t0 = 0 表示当时没在记） */
    public static void add(int p, long t0) {
        if (t0 == 0 || Thread.currentThread() != thread) return;
        CUR[p] += System.nanoTime() - t0;
        CUR_N[p]++;
        pairs++;
    }

    /** 同 add，只加时间不加次数（同一次调用的第二段） */
    public static void addTime(int p, long t0) {
        if (t0 == 0 || Thread.currentThread() != thread) return;
        CUR[p] += System.nanoTime() - t0;
        pairs++;
    }

    /** 画像开着时的起点（关着为 0，配 add 用；输入层分项） */
    public static long t0() {
        return on ? System.nanoTime() : 0;
    }

    /** 次数列 +1（服务端线程、画像开着时） */
    public static void count(int c) {
        if (on && Thread.currentThread() == thread) CUR[c]++;
    }

    /** tick 之间才计（任务、区块主线程任务）：在 loop 里的不计，归各自的阶段 */
    public static void beginBetween(int p) {
        if (!inLoop) begin(p);
    }

    public static void endBetween(int p) {
        if (!inLoop) end(p);
        else T0[p] = 0;
    }

    /** 一个世界的 tick 另记进它的维度列（主世界 / 下界 / 末地 / 其他） */
    public static int dimCol(net.minecraft.server.level.ServerLevel w) {
        var k = w.dimension();
        return k == net.minecraft.world.level.Level.OVERWORLD ? W_OVERWORLD : k == net.minecraft.world.level.Level.NETHER ? W_NETHER
                : k == net.minecraft.world.level.Level.END ? W_END : W_OTHER;
    }

    // ---- 实体 ----

    /** 0 本 mod 的兵 1 别的假人 2 真人 3 敌对生物 4 其他生物 5 弹射物 6 掉落物 / 经验球 7 其他 */
    public static int category(Entity e) {
        if (e instanceof ServerPlayer p) return p.getClass() == ServerPlayer.class ? 2 : PerfNoTrack.ourSoldier(p) ? 0 : 1;
        if (e instanceof Enemy) return 3;
        if (e instanceof Mob) return 4;
        if (e instanceof Projectile) return 5;
        if (e instanceof ItemEntity || e instanceof ExperienceOrb) return 6;
        return 7;
    }

    public static boolean soldier(Entity e) {
        return e instanceof ServerPlayer p && p.getClass() != ServerPlayer.class && PerfNoTrack.ourSoldier(p);
    }

    public static void beginEntity(Entity e) {
        if (Thread.currentThread() != thread || depth++ > 0) return;
        ent = e;
        entCat = ENT0 + category(e);
        soldierCtx = entCat == ENT0;
        start(entCat);
    }

    public static void endEntity() {
        if (Thread.currentThread() != thread || depth == 0 || --depth > 0) return;
        if (entCat >= 0) end(entCat);
        ent = null;
        entCat = -1;
        soldierCtx = false;
    }

    /** 兵分项（移动、推挤、装备同步……）：只算正在 tick 的那名兵自己的调用 */
    public static boolean self(Object e) {
        return soldierCtx && e == ent;
    }

    public static void beginPlayerTick(ServerPlayer p) {
        if (Thread.currentThread() != thread) return;
        int c = category(p);
        ptCat = c == 0 ? S_PLAYERTICK : c == 2 ? R_PLAYERTICK : -1;
        if (ptCat >= 0) T0[ptCat] = System.nanoTime();
    }

    public static void endPlayerTick() {
        if (ptCat >= 0) end(ptCat);
        ptCat = -1;
    }

    public static void beginTrack(Entity e) {
        if (Thread.currentThread() != thread) return;
        trkCat = soldier(e) ? TRK_SOLDIER : TRK_OTHER;
        start(trkCat);
    }

    public static void endTrack() {
        if (trkCat >= 0) end(trkCat);
        trkCat = -1;
    }

    /** 按玩家分兵 / 真人的阶段（区块发送、位置更新、网络处理器 tick）；别的假人不计 */
    public static int playerCol(ServerPlayer p, int soldierCol, int realCol) {
        int c = category(p);
        return c == 0 ? soldierCol : c == 2 ? realCol : -1;
    }

    public static void beginSend(ServerPlayer p) {
        if (Thread.currentThread() != thread) return;
        sendCat = playerCol(p, CHUNKSEND_S, CHUNKSEND_R);
        if (sendCat >= 0) T0[sendCat] = System.nanoTime();
    }

    public static void endSend() {
        if (sendCat >= 0) end(sendCat);
        sendCat = -1;
    }

    public static void chunkPacket() {
        if (Thread.currentThread() == thread && sendCat >= 0) CUR[sendCat == CHUNKSEND_S ? CHUNKPKT_S : CHUNKPKT_R]++;
    }

    public static void push(Entity a, Entity b) {
        if (Thread.currentThread() != thread) return;
        boolean sa = soldier(a), sb = soldier(b);
        CUR[sa && sb ? PUSH_SS : sa || sb ? PUSH_S : PUSH_O]++;
    }

    // ---- 服务端主循环（TpServerMixin）：processPacketsAndTick 前后 ----

    public static void loopHead(MinecraftServer s) {
        boolean want = FORCE || StateProf.on;
        if (want && !on) start(s);
        else if (!want && on) TickProfIo.finish(null, "stateprofOff");
        if (!on || Thread.currentThread() != thread) return;
        long now = System.nanoTime();
        inLoop = true;
        ticked = false;
        depth = selDepth = 0;
        rnd ^= rnd << 13;
        rnd ^= rnd >>> 7;
        rnd ^= rnd << 17;
        for (int i = 0; i < SEQ.length; i++) SEQ[i] = (int) (rnd >>> i % 32);
        ent = null;
        entCat = trkCat = sendCat = ptCat = -1;
        soldierCtx = false;
        CUR[BETWEEN] += lastEnd == 0 ? 0 : now - lastEnd;
        long gc = TickProfIo.gcNanos();
        CUR[GC] += gcLastEnd < 0 ? 0 : gc - gcLastEnd;
        gcHead = gc;
        cpuHead = TickProfIo.cpuNow();
        allocHead = TickProfIo.allocNow();
        loopStart = System.nanoTime();
    }

    /** MinecraftServer.tick 真的跑了（单人暂停时 processPacketsAndTick 照转但不 tick） */
    public static void ticked() {
        if (Thread.currentThread() == thread) ticked = true;
    }

    public static void loopReturn() {
        if (!on || Thread.currentThread() != thread || !inLoop) return;
        long now = System.nanoTime();
        inLoop = false;
        if (!ticked || skipFirst) {
            skipFirst = false;
            clearTick();
            lastEnd = System.nanoTime();
            gcLastEnd = TickProfIo.gcNanos();
            return;
        }
        CUR[LOOP] = now - loopStart;
        CUR_N[LOOP] = 1;
        long gc = TickProfIo.gcNanos();
        CUR[GC] += gc - gcHead;
        long cpu = TickProfIo.cpuNow();
        CUR[CPU] = cpu < 0 ? 0 : cpu - cpuHead;
        long alloc = TickProfIo.allocNow();
        CUR[ALLOC] = alloc < 0 ? 0 : (alloc - allocHead) / 1024;
        CUR[LOG] += TickProfLog.drain();
        TickProfIo.drainChunkEvents(CUR);
        CUR_N[LOG] += TickProfLog.drainCount();
        CUR[PERIOD] = CUR[BETWEEN] + CUR[LOOP];
        CUR[SELF] = (long) (pairs * pairNs);
        TickProfIo.endTick(server == null ? -1 : server.getTickCount());
        clearTick();
        // 记账（含窗口采样）之后才算下一段空档的起点；记账时间算进 self（TickProfIo.endTick 加）
        lastEnd = System.nanoTime();
        gcLastEnd = TickProfIo.gcNanos();
    }

    private static void clearTick() {
        Arrays.fill(CUR, 0);
        Arrays.fill(CUR_N, 0);
        Arrays.fill(T0, 0);
        pairs = 0;
    }

    private static void start(MinecraftServer s) {
        thread = Thread.currentThread();
        server = s;
        clearTick();
        lastEnd = 0;
        gcLastEnd = -1;
        skipFirst = true;
        TickProfIo.start(s, FORCE ? "force" : "stateprof");
        on = true;
    }

    /** 收尾（TickProfIo.finish 调） */
    public static void stopped() {
        on = false;
        inLoop = false;
        clearTick();
        lastEnd = 0;
    }

    /** 状态画像收尾写文件时（StateProfRecorder.write）：base = stateprof 的文件名去掉扩展名 */
    static void stateProfWritten(java.nio.file.Path stateCsv) {
        if (!on) return;
        String n = stateCsv.getFileName().toString().replaceFirst("^stateprof_", "tickprof_").replaceFirst("\\.csv$", "");
        TickProfIo.finish(stateCsv.resolveSibling(n), "stateprof");
    }

    /** 服务器停止：force 模式自己写；auto 模式由状态画像的收尾带着写，这里只兜底 */
    public static void serverStopped() {
        if (on) TickProfIo.finish(null, "serverStop");
        server = null;
    }
}
