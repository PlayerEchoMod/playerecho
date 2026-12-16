package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Attention;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.mt.BrainWorker;
import io.github.noncontextual.playerecho.brain.core.MtGuard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按士兵状态的耗时画像（docs/design/state_profile.md）：每名兵每 tick 的 Brain.tick 耗时累加到它这一 tick 的状态键上，整 tick 的大脑墙钟写成时间序列。
 * 只读快照与 Brain 里已有的时间点，不抽随机数、不改 LOD 与调度。开关、键与表都在服务端线程上读写（MT-0 没有并行段，兵逐个在主线程决策）；
 * 工作线程上记的进按线程分开的表（WORKERS），join 后由 BrainSystem.drain 合并（同 prof）。写文件在 brain 包外（StateProfRecorder 装 {@link #sink}）。
 * -Dplayerecho.stateProf=force：开服第一 tick 起按手动开（GameTest 证不改行为用），=off：不自动开
 */
public final class StateProf {
    public static final int MIN_UNITS = 50, MIN_FIGHTING = 10, ON_TICKS = 20, OFF_TICKS = 200;
    /** 时间序列每这么多 tick 一行 */
    public static final int WINDOW = 5;
    /**
     * 阶段列 = Brain.tick 里常开的 t0..t4 四段（下标同 BrainSystem.PHASES）：t0→t1 host.snapshot + 情境 + 需要层 + 主技能选择，
     * t1→t2 放行集 + 技能 + host.flush，t2→t3 仲裁与授予记账（dev profile 开着时含 prof:observeNeed），t3→t4 host.write 与 restful
     */
    public static final String[] STAGES = {"snapshot_needs", "skills_flush", "arbiter", "write"};
    public static final String[] DIMS = {"lod", "need", "main", "slot", "target", "dist", "motion", "role", "kit", "attn"};
    /**
     * motion（作者 11-11「注意空战和步兵的差别都要记录」）：ground 着地；glide 鞘翅滑翔（self.gliding）；airfight 离地、没在滑翔、锤打法有空战技能在跑
     * （EngageSlot.airSkillRunning：风弹 / 珍珠 / 鞘翅拉升、瞄准、锤击、空中逃生、落地保护、风弹突进）；jump 其余离地（跳、击退、摔落）
     */
    static final String[] TARGET = {"none", "seen", "lost"}, DIST = {"none", "far", "mid", "near", "reach"}, MOTION = {"ground", "jump", "glide", "airfight"};
    private static final Need[] NEEDS = Need.values();
    private static final String MODE = SwitchRegistry.property("playerecho.stateProf", "");

    private StateProf() {}

    /** 记录器开着（= 有一段在记）；只在服务端线程改 */
    public static boolean on;
    private static Session cur;
    private static final Gate GATE = new Gate();
    private static boolean forced;
    private static long lastTick = -1;
    /** 一段收尾时交给它（写文件）；null = 丢弃 */
    public static java.util.function.Consumer<Session> sink;

    // ---- 状态键：各维打包进一个 long，写文件时才解码 ----

    private static final int NAME_BITS = 12, NAME_MAX = (1 << NAME_BITS) - 1;
    private static final Map<String, Integer> NAME_IDS = new HashMap<>();
    private static final List<String> NAMES = new ArrayList<>(List.of("-"));

    static {
        if (NEEDS.length > 8) throw new IllegalStateException("StateProf packs Need into 3 bits");
        // 记录器开着时才用到的类在这里一并加载（开 / 关两种模式在服务端线程上的类加载时机一致）
        Class<?>[] preload = {Session.class, Table.class, MtGuard.class, BrainWorker.class};
    }

    /** 技能 id / 候选键 / kit 类别 → 小编号（null = 0 = "-"；超出 4094 种记 "?"） */
    private static int name(String s) {
        if (s == null) return 0;
        Integer i = NAME_IDS.get(s);
        if (i != null) return i;
        int n = NAMES.size();
        if (n >= NAME_MAX) return NAME_MAX;
        NAMES.add(s);
        NAME_IDS.put(s, n);
        return n;
    }

    private static String nameOf(int i) {
        return i == NAME_MAX ? "?" : NAMES.get(i);
    }

    /** 着地 / 跳 / 滑翔 / 空战，下标同 MOTION */
    public static int motion(Snapshot s, boolean airSkill) {
        return s.self.onGround ? 0 : s.self.gliding ? 2 : airSkill ? 3 : 1;
    }

    /**
     * 状态键：skip = 本 tick 被 LOD 跳过（快照是上次决策的）；slot = 出手槽运行中的候选键（只在交战时给，否则 null）；motion 见 {@link #motion}；
     * role = 宿主报的兵种（BrainHost.role）。dist 按 targets 里最近的看得见的敌人（快照的 targets 实际只有当前目标，AirStrike 可能补一名）
     */
    public static long key(boolean skip, Snapshot s, String slot, int motion, String role) {
        return key(skip, s, slot, motion, role, 0);
    }

    /**
     * 同上，attn = 交战分档的档与原因（Attention.Reason 的 ordinal，0 = 分档没跑；docs/design/engage_tiers.md §10），打包在第 59–63 位。
     * lod 列：决策了 run；现有规则跳过 skip；分档跳过按档 t1skip / t2skip
     */
    public static long key(boolean skip, Snapshot s, String slot, int motion, String role, int attn) {
        MtGuard.check("StateProf.key");
        Snapshot.EnemyView t = s.target();
        int target = t == null ? 0 : t.visible ? 1 : 2;
        Snapshot.EnemyView near = null;
        for (int i = 0, n = s.targets.size(); i < n; i++) {
            Snapshot.EnemyView e = s.targets.get(i);
            if (e.visible && (near == null || e.dist < near.dist)) near = e;
        }
        int dist = near == null ? 0 : near.dist > 16 ? 1 : near.dist > 6 ? 2 : near.inReach ? 4 : 3;
        return (skip ? 1L : 0L) | (long) s.need.ordinal() << 1 | (long) target << 4 | (long) dist << 6 | (long) motion << 9
                | (long) name(s.primary) << 11 | (long) name(slot) << 23 | (long) name(s.self.kitClass) << 35 | (long) name(role) << 47
                | (long) (attn & 31) << 59;
    }

    /** 解码，顺序同 DIMS */
    public static String[] dims(long k) {
        Attention.Reason attn = Attention.Reason.of((int) (k >>> 59 & 31));
        String lod = (k & 1) == 0 ? "run" : attn.tier == 2 ? "t1skip" : attn.tier == 3 ? "t2skip" : "skip";
        return new String[]{lod, NEEDS[(int) (k >>> 1 & 7)].name(), nameOf((int) (k >>> 11 & NAME_MAX)),
                nameOf((int) (k >>> 23 & NAME_MAX)), TARGET[(int) (k >>> 4 & 3)], DIST[(int) (k >>> 6 & 7)], MOTION[(int) (k >>> 9 & 3)],
                nameOf((int) (k >>> 47 & NAME_MAX)), nameOf((int) (k >>> 35 & NAME_MAX)), attn.key};
    }

    // ---- BrainSystem 调 ----

    /** 本 tick 在记的那一段；关着为 null（BrainSystem.tick 开头取一次） */
    static Session session() {
        return cur;
    }

    /**
     * 一名兵本 tick 记一笔：跳过的耗时 0；决策过的取 Brain.stageNs（本 tick 由 Brain.tick 填）。nav = b.tick 期间寻路墙钟（NavBudget 累计的前后差），
     * 是各阶段的一部分、不另加进总数。返回 motion 是不是 glide / airfight（时间序列的空战人数）
     */
    static boolean record(Session s, Brain b, boolean skip, long nav) {
        long t0 = selfTime ? System.nanoTime() : 0;
        int motion = motion(b.snap, !b.snap.self.onGround && !b.snap.self.gliding && b.airSkill());
        long k = key(skip, b.snap, b.snap.need == Need.FIGHT ? b.slotKey() : null, motion, b.host.role(), b.attn.ordinal());
        Table into = Thread.currentThread() instanceof BrainWorker w ? WORKERS.computeIfAbsent(w, x -> new Table()) : s.table;
        if (skip) into.add(k, 0, 0, null);
        else {
            long[] st = b.stageNs;
            long ns = 0;
            for (long v : st) ns += v;
            into.add(k, ns, nav, st);
        }
        if (selfTime) selfNs += System.nanoTime() - t0;
        return motion >= 2;
    }

    /** GameTest 量记录器自身开销（AC-PERF-STATE-3）：开着时 record 前后各读一次时钟，累计进 selfNs */
    public static boolean selfTime;
    public static long selfNs;

    /** MT：工作线程 join 之后把它的表并进本段（主线程调） */
    static void drain(BrainWorker w) {
        Table t = WORKERS.remove(w);
        if (t != null && cur != null) cur.table.merge(t);
    }

    /** 工作线程上记的表（按线程分开写，join 后 drain 并回并丢掉） */
    private static final java.util.Map<BrainWorker, Table> WORKERS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 自动开记另要过的门（宿主接到调试开关，作者 11-13「记录文件只在开调试时写」）：关着时大战不自动开记、不写文件；
     * 正在自动记的一段照滞回收尾。手动 `dev stateprof on` 与 -Dplayerecho.stateprof=force 不受它管。默认恒真（单测）
     */
    public static java.util.function.BooleanSupplier autoGate = () -> true;

    /** BrainSystem.tick 末尾：s 非空时记一行时间序列，再按阈值滞回开 / 关 */
    static void endTick(long tick, Session s, long wallNs, long navNs, int units, int run, int skip, int fighting, int air) {
        lastTick = tick;
        if (s != null) s.tick(tick, wallNs, navNs, units, run, skip, fighting, air);
        if (!forced && "force".equalsIgnoreCase(MODE)) {
            forced = true;
            manualOn();
            return;
        }
        if ("off".equalsIgnoreCase(MODE)) return;
        int g = GATE.update(cur != null, autoGate.getAsBoolean() && units >= MIN_UNITS && fighting >= MIN_FIGHTING);
        if (g > 0) start("auto");
        else if (g < 0) finish("auto");
    }

    // ---- 手动 / 服务器停止 ----

    /** 无视阈值立刻开（下一 tick 起记）；已在记（自动开的）则转为手动，不再按阈值关。返回 true = 新开了一段 */
    public static boolean manualOn() {
        GATE.manual = true;
        if (cur != null) return false;
        start("manual");
        return true;
    }

    /** 立刻收尾写文件；之后条件一直成立也不自动重开，等条件断过一次。返回收尾的那段（没在记为 null） */
    public static Session manualOff() {
        GATE.manual = false;
        GATE.armed = false;
        GATE.run = 0;
        return cur == null ? null : finish("manual");
    }

    /** 服务器停止：在记的收尾写文件，滞回与 force 状态复位（单人游戏换存档 JVM 不重启） */
    public static Session serverStop() {
        Session s = cur == null ? null : finish("serverStop");
        GATE.reset();
        forced = false;
        lastTick = -1;
        return s;
    }

    /** status：在记的那段（可为 null）、手动与否、滞回计数 */
    public static Session current() {
        return cur;
    }

    public static boolean manual() {
        return GATE.manual;
    }

    public static int gateRun() {
        return GATE.run;
    }

    private static void start(String why) {
        cur = new Session(why);
        on = true;
    }

    private static Session finish(String why) {
        Session s = cur;
        cur = null;
        on = false;
        s.close(why);
        var k = sink;
        if (k != null) k.accept(s);
        return s;
    }

    /**
     * 自动开关的滞回（§2.1）：没在记时条件连续 ON_TICKS tick 成立 → 开；自动开的在记时条件连续 OFF_TICKS tick 不成立 → 关。
     * 手动开的只由手动关或服务器停止关；手动关之后要等条件断过一次（armed）才可能再自动开
     */
    static final class Gate {
        int run;
        boolean manual, armed = true;

        /** +1 开，−1 关，0 不变 */
        int update(boolean active, boolean cond) {
            if (!active) {
                if (!cond) {
                    run = 0;
                    armed = true;
                    return 0;
                }
                if (!armed) return 0;
                if (++run < ON_TICKS) return 0;
                run = 0;
                return 1;
            }
            if (manual) return 0;
            if (cond) {
                run = 0;
                return 0;
            }
            if (++run < OFF_TICKS) return 0;
            run = 0;
            return -1;
        }

        void reset() {
            run = 0;
            manual = false;
            armed = true;
        }
    }

    /** 状态键 → {兵·tick, 总 ns, 最大 ns, 寻路 ns, 各阶段 ns}；开放寻址，不装箱 */
    public static final class Table {
        public static final int TICKS = 0, TOTAL = 1, MAX = 2, NAV = 3, STAGE0 = 4, W = 4 + STAGES.length;
        private long[] keys = new long[256];
        private int[] at = new int[256];
        private long[] rowKey = new long[64], rows = new long[64 * W];
        private int size;

        private int row(long key) {
            int mask = keys.length - 1;
            for (int h = Long.hashCode(key * 0x9E3779B97F4A7C15L) & mask; ; h = h + 1 & mask) {
                int r = at[h];
                if (r == 0) {
                    if (size == rowKey.length) {
                        rowKey = Arrays.copyOf(rowKey, size * 2);
                        rows = Arrays.copyOf(rows, size * 2 * W);
                    }
                    rowKey[size] = key;
                    at[h] = ++size;
                    keys[h] = key;
                    if (size * 2 > keys.length) rehash();
                    return size - 1;
                }
                if (keys[h] == key) return r - 1;
            }
        }

        private void rehash() {
            keys = new long[keys.length * 2];
            at = new int[keys.length];
            int mask = keys.length - 1;
            for (int r = 0; r < size; r++) {
                int h = Long.hashCode(rowKey[r] * 0x9E3779B97F4A7C15L) & mask;
                while (at[h] != 0) h = h + 1 & mask;
                keys[h] = rowKey[r];
                at[h] = r + 1;
            }
        }

        /** stage = null：各阶段记 0 */
        public void add(long key, long ns, long nav, long[] stage) {
            int o = row(key) * W;
            rows[o + TICKS]++;
            rows[o + TOTAL] += ns;
            rows[o + NAV] += nav;
            if (ns > rows[o + MAX]) rows[o + MAX] = ns;
            if (stage != null) for (int i = 0; i < STAGES.length; i++) rows[o + STAGE0 + i] += stage[i];
        }

        public void merge(Table t) {
            for (int r = 0; r < t.size; r++) {
                int o = row(t.rowKey[r]) * W, p = r * W;
                rows[o + TICKS] += t.rows[p + TICKS];
                rows[o + TOTAL] += t.rows[p + TOTAL];
                rows[o + NAV] += t.rows[p + NAV];
                rows[o + MAX] = Math.max(rows[o + MAX], t.rows[p + MAX]);
                for (int i = 0; i < STAGES.length; i++) rows[o + STAGE0 + i] += t.rows[p + STAGE0 + i];
            }
        }

        public void clear() {
            Arrays.fill(at, 0);
            size = 0;
            Arrays.fill(rows, 0);
        }

        public int size() {
            return size;
        }

        public long key(int r) {
            return rowKey[r];
        }

        public long get(int r, int col) {
            return rows[r * W + col];
        }

        /** 某键那一行的副本（单测核对）；没有为 null */
        public long[] find(long key) {
            int mask = keys.length - 1;
            for (int h = Long.hashCode(key * 0x9E3779B97F4A7C15L) & mask; at[h] != 0; h = h + 1 & mask)
                if (keys[h] == key) return Arrays.copyOfRange(rows, (at[h] - 1) * W, at[h] * W);
            return null;
        }

        /** 行号按 col 降序 */
        public Integer[] order(int col) {
            Integer[] o = new Integer[size];
            for (int i = 0; i < size; i++) o[i] = i;
            Arrays.sort(o, (a, b) -> Long.compare(get(b, col), get(a, col)));
            return o;
        }
    }

    /**
     * 一段（开到关）：状态键表、每 tick 大脑墙钟、按 WINDOW tick 一行的时间序列
     * {首 tick, tick 数, 墙钟和, 墙钟最大, 兵数最大, 运行兵·tick 和, 跳过兵·tick 和, 交战兵数和, 交战兵数最大, 空战（glide + airfight）兵·tick 和,
     * 空战兵数最大, 寻路墙钟和}；寻路 = BrainSystem.tick 结束前 NavBudget 本 tick 的累计（含 b.tick 之外的寻路）
     */
    public static final class Session {
        public static final int T_TICK = 0, T_N = 1, T_WALL = 2, T_WALL_MAX = 3, T_UNITS_MAX = 4, T_RUN = 5, T_SKIP = 6, T_FIGHT = 7, T_FIGHT_MAX = 8, T_AIR = 9, T_AIR_MAX = 10, T_NAV = 11, TW = 12;
        public final String startReason;
        public String endReason;
        public final long startMillis = System.currentTimeMillis();
        public long endMillis, firstTick = -1, lastTick = -1;
        public int unitsMax;
        public final Table table = new Table();
        private long[] wall = new long[1024];
        private int ticks;
        private long[] series = new long[64 * TW];
        private int windows;
        private final long[] win = new long[TW];

        Session(String why) {
            startReason = why;
        }

        void tick(long tick, long wallNs, long navNs, int units, int run, int skip, int fighting, int air) {
            if (firstTick < 0) firstTick = tick;
            lastTick = tick;
            if (ticks == wall.length) wall = Arrays.copyOf(wall, ticks * 2);
            wall[ticks++] = wallNs;
            unitsMax = Math.max(unitsMax, units);
            if (win[T_N] == 0) win[T_TICK] = tick;
            win[T_N]++;
            win[T_WALL] += wallNs;
            win[T_WALL_MAX] = Math.max(win[T_WALL_MAX], wallNs);
            win[T_UNITS_MAX] = Math.max(win[T_UNITS_MAX], units);
            win[T_RUN] += run;
            win[T_SKIP] += skip;
            win[T_FIGHT] += fighting;
            win[T_FIGHT_MAX] = Math.max(win[T_FIGHT_MAX], fighting);
            win[T_AIR] += air;
            win[T_AIR_MAX] = Math.max(win[T_AIR_MAX], air);
            win[T_NAV] += navNs;
            if (win[T_N] == WINDOW) flush();
        }

        private void flush() {
            if (win[T_N] == 0) return;
            if ((windows + 1) * TW > series.length) series = Arrays.copyOf(series, series.length * 2);
            System.arraycopy(win, 0, series, windows++ * TW, TW);
            Arrays.fill(win, 0);
        }

        void close(String why) {
            flush();
            endReason = why;
            endMillis = System.currentTimeMillis();
        }

        public int ticks() {
            return ticks;
        }

        /** 每 tick 大脑墙钟（ns），按 tick 顺序 */
        public long[] wall() {
            return Arrays.copyOf(wall, ticks);
        }

        public int windows() {
            return windows;
        }

        public long series(int w, int col) {
            return series[w * TW + col];
        }
    }
}
