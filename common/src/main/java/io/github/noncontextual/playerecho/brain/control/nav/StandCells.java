package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 跟随站格（docs/design/stand_cells.md，作者 11-14「赶路别挤，闲置别挤」）：一名首领的全部跟随者共用一张格表，每兵独占一格，格两两不同列。
 * 由驻扎站格（HoldCells.flood / pick）推广而来：
 * <ul>
 *   <li>站定（SETTLED）：从首领的站定格起漫水（4 邻、上 1 下 1，半径 RADIUS、格数 ≤ HoldCells.MAX_CELLS），只收过落点检查的格（SAFE）；
 *       会摔的边上（EDGE）只给带方块、自己搭出去的兵（BUILD，作者 10-30「想站出去就得搭方块」）。格不够时排到首领走过的足迹上（QUEUE）。</li>
 *   <li>行军（MARCH）：格就是首领身后的足迹带（足迹点往两侧 LATERAL 步），按离首领的足迹序排，队伍沿路拉开走，不往一个点收。</li>
 *   <li>间距：有地方就隔开（2.0 → 1.41 → 1.0），挤不下才用相邻格，从不两人一格。</li>
 *   <li>归属稳定（站定时）：一名兵的站格只要还在表里、它已经走到跟前、没被它自己判过到不了，就一直是它的——换间距档、有人来有人走都不动它。</li>
 * </ul>
 * 纯 Java、无世界状态：漫水读 BlockGrid，分配只看传进来的成员与候选格。每名首领由宿主按事件重算（换站定点 / 首领踩进新格 / 每 REBUILD tick），
 * 不是每兵每 tick
 */
public final class StandCells {
    /** 站定时漫水的水平半径（300 名兵在平地上按 1.0 间距约需半径 10；格数上限照 HoldCells） */
    public static final int RADIUS = 12;
    /**
     * 行军时足迹带往两侧扩几步（地形窄的地方漫水自己就窄）。11-15 实测平地 40 人：2 步（5 格宽）时队伍挤成一条，走着的兵 28.9% 贴在 0.8 以内，
     * 改前（各兵绕着首领的连续站位）21.4%。AI 助手代定
     */
    public static final int LATERAL = 4;
    /** 间距档（AI 助手代定，同 HoldCells 的放宽顺序）：隔一格错一格、斜邻、相邻 */
    static final double[] TIERS = {2.0, 1.41, 1.0};
    /**
     * 重挑时原来的格让 COST_KEEP 格（AI 助手代定）。旧格只要还在表里、没被原主封掉就留给原主，不论原主走到哪了：11-14 只留「站在格上」的兵时快到的兵每 20 tick 换一次格；
     * 11-15 只留「离格 4 格内」的兵时，远处走过来的兵每 20 tick 换一次格、换一次起步一次，3 人的仪式场里有一名 1400 tick 一直在走（AC-IDLE-CEREMONY）。
     * 远处卡住、真到不了的兵由「到不了」封格（200 tick 没走近），不靠距离
     */
    static final double COST_KEEP = 1.0;
    /** 站定时旧格比偏好距离远出 KEEP_PREF 格以上就重挑（首领挪了站定点、格还在表里但已经离得太远）；挑格时路程的权重。AI 助手代定 */
    static final double KEEP_PREF = 3, PREF_TRAVEL = 0.25;
    /** 兵判到不了的格对它自己封多久；BAN_LIMIT 次之内 BAN_WINDOW tick 封满就整段不给格（回到宿主的旧站位，真到不了的情形由旧规则报） */
    public static final int BAN = 400, BAN_LIMIT = 3, BAN_WINDOW = 600, CELLLESS = 600;
    /**
     * 一名首领身边同时站在 / 走向搭出去的格（BUILD）的兵最多几名（AI 助手代定）：「想站出去的兵自己搭」（作者 10-30）只给偏好最远、带着方块的几名，
     * 不是人人往台外搭——11-14 录像 75 次坠落里 44 次 2 格内 40 tick 内有人放块（审查验证人 fall_build.py），台沿上搭的人越多掉的越多；其余的人站台面、排足迹，台面由 LeaderDeck 拓
     */
    public static final int BUILD_MAX = Integer.getInteger("playerecho.standBuildMax", 4);
    /**
     * 搭出去的格比台面上的格多算 BUILD_COST 格（AI 助手代定）：台面上离偏好差不到这么多的格就站台面，不往外搭——「想站出去」是台面真站不到它想站的远近，
     * 不是台面外的格和台面上的一样好。11-15：不加时 8 × 8 台子上（AC-EDGE-2）、过珍珠缝的场景（AC-TRAIL-PEARL）带方块的兵都往台外搭、站台沿
     */
    static final double BUILD_COST = 1.0;

    public interface Safe {
        boolean test(int x, int feet, int z);
    }

    /**
     * 漫水得到的一格：方块 x、脚高 y、z；key = 排序键（站定 = 离站定点的水平距离，行军 = 足迹序 + 横向步数）；safe = 过落点检查、不是危险格；
     * build = 只给会搭的兵：台沿外放一块就能站的空格（宿主给）；rim = 已经能站、但在会摔的台沿上的格（build 也为 true）：只留给原来就把它当搭出去的格（BUILD）的兵——
     * 它搭的，搭完照旧站；从不新分给谁（台沿、窄桥上不派人去站）
     */
    public record Cand(int x, int y, int z, double key, boolean safe, boolean build, boolean rim) {
        public Cand(int x, int y, int z, double key, boolean safe) {
            this(x, y, z, key, safe, false, false);
        }

        public Cand(int x, int y, int z, double key, boolean safe, boolean build) {
            this(x, y, z, key, safe, build, false);
        }

        public long pos() {
            return Moves.pack(x, y, z);
        }
    }

    /** STAND = 首领身边的站格；BUILD = 自己搭出去 / 站在台沿上的格（只给会搭的兵）；QUEUE = 站不下时排在足迹上的格；MARCH = 行军带上的格 */
    public enum Kind { STAND, BUILD, QUEUE, MARCH }

    /** 分到的格 */
    public record Slot(int x, int y, int z, Kind kind) {
        public Vec3 centre() {
            return new Vec3(x + 0.5, y, z + 0.5);
        }

        public long pos() {
            return Moves.pack(x, y, z);
        }

        public boolean queue() {
            return kind == Kind.QUEUE;
        }
    }

    /** 跟随者：身份、此刻的位置、习惯的偏好距离（home.base + home.extra）、能不能搭（带方块且许改地形） */
    public record Member(UUID id, double x, double y, double z, double pref, boolean builds) {
        public Member(UUID id, double x, double y, double z, double pref) {
            this(id, x, y, z, pref, false);
        }
    }

    /** (x, y, z) 所在列往上 1、往下 maxFall 内的可站格脚高；没有为 MIN_VALUE */
    public static int feet(BlockGrid g, double x, double y, double z, int maxFall) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), y0 = (int) Math.floor(y + 0.01);
        for (int k = -1; k <= maxFall; k++) if (Moves.standable(g, bx, y0 - k, bz)) return y0 - k;
        return Integer.MIN_VALUE;
    }

    /**
     * 漫水（HoldCells.flood 推广成多源）：seeds = 打包的起点脚格（不可站的跳过），seedKeys = 各起点的键。lateral &lt; 0：半径 radius 内（离起点的水平距离），
     * 键 = 离 (ox, oz) 的水平距离；lateral ≥ 0：离起点最多 lateral 步，键 = 起点键 + 步数。每列只收一格；按键排（同键保持漫水顺序）
     */
    public static List<Cand> flood(BlockGrid g, long[] seeds, double[] seedKeys, double radius, int lateral, double ox, double oz, int maxCells, Safe safe) {
        Map<Long, int[]> seen = new HashMap<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        List<int[]> order = new ArrayList<>();
        for (int i = 0; i < seeds.length; i++) {
            int x = Moves.unpackX(seeds[i]), y = Moves.unpackY(seeds[i]), z = Moves.unpackZ(seeds[i]);
            if (seen.containsKey(col(x, z)) || !Moves.standable(g, x, y, z)) continue;
            int[] c = {x, y, z, i, 0};
            seen.put(col(x, z), c);
            q.add(c);
        }
        int[][] n = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty() && seen.size() < maxCells) {
            int[] c = q.poll();
            order.add(c);
            int sx = Moves.unpackX(seeds[c[3]]), sz = Moves.unpackZ(seeds[c[3]]);
            for (int[] d : n) {
                int nx = c[0] + d[0], nz = c[2] + d[1];
                if (lateral >= 0 ? c[4] + 1 > lateral : (nx - sx) * (nx - sx) + (nz - sz) * (nz - sz) > radius * radius) continue;
                if (seen.containsKey(col(nx, nz))) continue;
                for (int dy : new int[]{0, 1, -1}) {
                    int f = c[1] + dy;
                    // 上一格要头顶有空（起跳），下一格要先走得出去（身体穿过同层那格）
                    if (!Moves.standable(g, nx, f, nz)) continue;
                    if (dy == 1 && !Cell.head(g.cell(c[0], c[1] + 2, c[2]))) continue;
                    if (dy == -1 && !Moves.body(g, nx, c[1], nz)) continue;
                    int[] e = {nx, f, nz, c[3], c[4] + 1};
                    seen.put(col(nx, nz), e);
                    q.add(e);
                    break;
                }
            }
        }
        List<Cand> out = new ArrayList<>(order.size());
        for (int[] c : order) {
            double key = lateral >= 0 ? seedKeys[c[3]] + c[4] : Math.hypot(c[0] + 0.5 - ox, c[2] + 0.5 - oz);
            out.add(new Cand(c[0], c[1], c[2], key, !Moves.danger(g, c[0], c[1], c[2]) && safe.test(c[0], c[1], c[2])));
        }
        out.sort(Comparator.comparingDouble(Cand::key));
        return out;
    }

    // ---------------- 首领在走还是站定（宿主每 tick 喂首领位置） ----------------

    /**
     * 首领的站定点与行军判定（作者「首领小范围走动（&lt; 偏好距离的一半左右）不跟着重新站位」，defaults.json home.status）。
     * 停下 = STOP_T tick 内水平挪动 ≤ STOP_D（走路 0.216 格 / tick、潜行 0.065 都不算停；原地晃、跳、转身算）。
     * SETTLED：站定点不动；首领停下且离它超过 SETTLE_R 或换了一层，才在首领脚下换站定点。首领没停、离站定点超过 MARCH_R（偏好距离中位，兵这时才起步跟）进 MARCH。
     * MARCH：首领停下就在脚下站定。原地挪两步、搭一块、左右晃都不出 SETTLED，不重排全军（审查 11-15：原来 20 tick 挪 1.5 格就进行军、全军按行军带重排）
     */
    public static final class Motion {
        public static final int STOP_T = 10;
        public static final double STOP_D = 0.5, SETTLE_R = 2.6, MARCH_R = 5.2;
        private final double[] hx = new double[STOP_T + 1], hz = new double[STOP_T + 1];
        private int hn;
        private boolean march;
        private long settle = Long.MIN_VALUE;

        public boolean march() {
            return march;
        }

        /** 站定点（打包的方块格，脚高）；还没有为 Long.MIN_VALUE */
        public long settle() {
            return settle;
        }

        public void reset() {
            hn = 0;
            march = false;
            settle = Long.MIN_VALUE;
        }

        /** 首领这一 tick 的水平位置与脚下那一层；footed = 站稳了（着地或脚下可站）。返回这一 tick 是否换了状态或站定点 */
        public boolean step(double x, double z, int floor, boolean footed) {
            int k = hn % hx.length;
            hx[k] = x;
            hz[k] = z;
            hn++;
            int old = (hn - 1 - STOP_T) % hx.length;
            boolean stopped = footed && (hn <= STOP_T || Math.hypot(x - hx[old], z - hz[old]) <= STOP_D);
            long here = Moves.pack((int) Math.floor(x), floor, (int) Math.floor(z));
            if (march) {
                if (!stopped) return false;
                march = false;
                settle = here;
                return true;
            }
            if (settle == Long.MIN_VALUE) {
                if (!footed) return false;
                settle = here;
                return true;
            }
            double d = Math.hypot(Moves.unpackX(settle) + 0.5 - x, Moves.unpackZ(settle) + 0.5 - z);
            if (!stopped && d > MARCH_R) {
                march = true;
                return true;
            }
            if (stopped && (d > SETTLE_R || Moves.unpackY(settle) != floor)) {
                settle = here;
                return true;
            }
            return false;
        }
    }

    // ---------------- 分配 ----------------

    private final Map<UUID, Slot> owned = new HashMap<>();
    private final Map<UUID, Map<Long, Long>> bans = new HashMap<>();
    private final Map<UUID, long[]> banLog = new HashMap<>();
    private final Map<UUID, Long> cellless = new HashMap<>();
    private int fieldSlots, queueSlots, unplaced, bansGiven, keptLast, scans, builders, tight;
    private double spacing = Double.NaN;

    private final Map<UUID, Double> gaps = new HashMap<>();
    /** 当场插进来的兵（join）：它挑格时不知道同一 tick 还有多少人要来，下一次整表分配按全局定档重挑一次（一般刚出门，没走几步），之后照常留格 */
    private final Set<UUID> provisional = new HashSet<>();
    /** 格点的原点（站定时 = 键最小的那一格，即站定点旁边那格；分配开头定）；lattice = 这一次台面紧（开头那一档装得下的不到人数两倍），才偏向格点 */
    private int latticeX, latticeZ;
    private boolean lattice;
    /**
     * 台面够得着的远近 = 人人能站的站格里离站定点最远的那一格（分配开头定）。偏好距离不超过它的兵不往外搭：「想站出去」是台面上根本没有它想站的远近，
     * 不是身边的格被别人占了（11-15：只按代价比时 8 × 8 台子上首领站在角上，偏好近的兵嫌角落挤就往台外搭，AC-EDGE-2 没习惯的兵在台沿潜行 0.20–0.32）
     */
    private double reach;
    /** 离最近的别人的格最多算到多远 */
    public static final double GAP_MAX = 8;

    /** 这名兵的格离最近的别人的格的水平距离（GAP_MAX 以上记 GAP_MAX）；没有格为 NaN */
    public double gap(UUID id) {
        Double g = gaps.get(id);
        return g == null ? Double.NaN : g;
    }

    /** 这名兵现在的格；没有为 null */
    public Slot of(UUID id) {
        return owned.get(id);
    }

    public int owners() {
        return owned.size();
    }

    /** 上一次分配：首领身边（或行军带上）分出的格数、排到足迹上的格数、没分到格的兵数、用的间距档（开头那一档） */
    public int fieldSlots() {
        return fieldSlots;
    }

    public int queueSlots() {
        return queueSlots;
    }

    public int unplaced() {
        return unplaced;
    }

    public double spacing() {
        return spacing;
    }

    /** 诊断：上一次分配原样留下的旧格数；为没留格的兵扫候选格的次数（代价 = scans × 候选格数） */
    public int keptLast() {
        return keptLast;
    }

    public int scans() {
        return scans;
    }

    /** 上一次分配给了几名兵搭出去的格 */
    public int builders() {
        return builders;
    }

    /** 诊断：一共判过几次到不了、此刻整段不给格的兵数 */
    public int bansGiven() {
        return bansGiven;
    }

    public int celllessNow() {
        return cellless.size();
    }

    /**
     * 首领身边站不下：有兵排到了足迹上或没分到格（宿主据此让 LeaderDeck 往外拓台面）。挤在相邻格上不算：11-15 试过算上，8 × 8 台子 20 人（AC-EDGE-2）
     * 一直有人被派去台沿补台面、潜着搭，没习惯的兵在台沿潜行的比例 0.20–0.32（线 ≤ 0.20）；拓不拓台面归 LeaderDeck
     */
    public boolean shortOfRoom() {
        return queueSlots + unplaced > 0;
    }

    /** 上一次分配挤在相邻格（1.0）上的站格数 */
    public int tight() {
        return tight;
    }

    /** 兵离开（不跟这名首领了 / 下线 / 去了别的世界）：它的格空出来 */
    public void leave(UUID id) {
        owned.remove(id);
    }

    /**
     * 这名兵判它的格到不了（寻路放弃、长时间没进展）：这一格对它封 BAN tick，格空出来，下一次分配给它别的格。
     * BAN_WINDOW tick 内封满 BAN_LIMIT 次就 CELLLESS tick 不给格（真到不了任何格时不在格之间来回换）
     */
    public void unreachable(UUID id, long now) {
        Slot s = owned.remove(id);
        if (s == null) return;
        bans.computeIfAbsent(id, k -> new HashMap<>()).put(s.pos(), now + BAN);
        bansGiven++;
        long[] log = banLog.computeIfAbsent(id, k -> new long[BAN_LIMIT]);
        System.arraycopy(log, 0, log, 1, BAN_LIMIT - 1);
        log[0] = now;
        if (log[BAN_LIMIT - 1] > 0 && now - log[BAN_LIMIT - 1] <= BAN_WINDOW) {
            cellless.put(id, now + CELLLESS);
            java.util.Arrays.fill(log, 0);
        }
    }

    /**
     * 一次分配用的格板：field ∪ queue 的每一列一个下标；占用与「8 邻 / 4 邻里有几格被占」用原始数组记，查一格够不够开是 O(1)
     *（间距 2.0 = 8 邻都空，1.41 = 4 邻都空，1.0 = 本列空；同一列不论高低都算撞格）
     */
    private static final class Board {
        final Map<Long, Integer> colIdx = new HashMap<>();
        final int[] fieldCol, queueCol;
        int[][] nb;
        boolean[] taken, isField;
        int[] n8, n4;
        /** 人人能站的站格列（不是 BUILD）里此刻最宽能按 0 / 1 / 2 档给的列数（挑格时开头那一档已经一格不剩就不用为它扫完全表） */
        int[] free = new int[3];

        Board(List<Cand> field, List<Cand> queue) {
            List<long[]> cols = new ArrayList<>();
            fieldCol = index(field, cols);
            queueCol = index(queue, cols);
            int n = cols.size();
            nb = new int[n][];
            taken = new boolean[n];
            isField = new boolean[n];
            for (int k = 0; k < fieldCol.length; k++) if (!field.get(k).build()) isField[fieldCol[k]] = true;
            for (boolean f : isField) if (f) free[0]++;
            n8 = new int[n];
            n4 = new int[n];
            for (int i = 0; i < n; i++) {
                int x = (int) cols.get(i)[0], z = (int) cols.get(i)[1];
                int[] e = new int[8];
                int k = 0;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    Integer j = colIdx.get(col(x + dx, z + dz));
                    // 最低位记「是 4 邻」
                    if (j != null) e[k++] = j << 1 | (dx == 0 || dz == 0 ? 1 : 0);
                }
                nb[i] = java.util.Arrays.copyOf(e, k);
            }
        }

        private int[] index(List<Cand> cs, List<long[]> cols) {
            int[] out = new int[cs.size()];
            for (int i = 0; i < cs.size(); i++) {
                Cand c = cs.get(i);
                Integer j = colIdx.get(col(c.x(), c.z()));
                if (j == null) {
                    j = cols.size();
                    colIdx.put(col(c.x(), c.z()), j);
                    cols.add(new long[]{c.x(), c.z()});
                }
                out[i] = j;
            }
            return out;
        }

        /** 这一列在 s 档间距下空着 */
        boolean clear(int i, double s) {
            return !taken[i] && (s >= 2.0 - 1e-9 ? n8[i] == 0 : s >= 1.41 - 1e-9 ? n4[i] == 0 : true);
        }

        /** 这一列空着时最宽的档：0 = 2.0、1 = 1.41、2 = 1.0；占了为 -1 */
        int level(int i) {
            return taken[i] ? -1 : n8[i] == 0 ? 0 : n4[i] == 0 ? 1 : 2;
        }

        void take(int i) {
            if (isField[i]) free[level(i)]--;
            taken[i] = true;
            for (int e : nb[i]) {
                int j = e >> 1, was = isField[j] ? level(j) : -1;
                n8[j]++;
                if ((e & 1) != 0) n4[j]++;
                if (was >= 0) {
                    free[was]--;
                    free[level(j)]++;
                }
            }
        }

        void untake(int i) {
            for (int e : nb[i]) {
                int j = e >> 1, was = isField[j] ? level(j) : -1;
                n8[j]--;
                if ((e & 1) != 0) n4[j]--;
                if (was >= 0) {
                    free[was]--;
                    free[level(j)]++;
                }
            }
            taken[i] = false;
            if (isField[i]) free[level(i)]++;
        }

        /** 人人能站的站格列里能按 l 档或更宽给的还有几列 */
        int freeUpTo(int l) {
            int n = 0;
            for (int k = 0; k <= l; k++) n += free[k];
            return n;
        }

        Board copy() {
            Board b = new Board(this);
            return b;
        }

        private Board(Board o) {
            fieldCol = o.fieldCol;
            queueCol = o.queueCol;
            nb = o.nb;
            isField = o.isField;
            free = o.free.clone();
            taken = o.taken.clone();
            n8 = o.n8.clone();
            n4 = o.n4.clone();
        }

        /** 按给的顺序逐格挑、s 档间距，最多挑得出几格（不改本板） */
        int capacity(int[] colsInOrder, double s, int enough) {
            Board b = copy();
            int got = 0;
            for (int i : colsInOrder) {
                if (got >= enough) break;
                if (!b.clear(i, s)) continue;
                b.take(i);
                got++;
            }
            return got;
        }
    }

    /**
     * 从宽到窄第一档挑得出 need 格的档的下标；都不够从 1.41 起（斜邻排得最密、又不相邻：11-15 实测 9 × 9 台面 26 人「先按 2.0 铺开再补缝」时
     * 11 人挤进相邻格，比纯 1.41 多一倍）。相邻格（1.0）在足迹之后才用（assign）
     */
    private static int startTier(Board b, int[] cols, int need) {
        if (need <= 0) return 0;
        for (int t = 0; t < TIERS.length - 1; t++) if (b.capacity(cols, TIERS[t], need) >= need) return t;
        return TIERS.length - 2;
    }

    /**
     * 分一次格。march = 行军（不留旧格，按足迹从前往后逐格给最近的兵，队伍跟着首领往前挪）；field = 站定时的站格（过了落点检查；build 标记的只给会搭的兵）/
     * 行军带的格（已按键排好，宿主已去掉首领脚下那格）；queue = 站定时排队用的足迹格（按离首领的足迹序）。只分给这次在 members 里的兵。
     * 代价：站定时留下的旧格 O(1)；没留格的兵各扫一遍候选格（scans × |field|，每格 O(1) 判间距）；排队与行军 O(格 × 兵)
     */
    public void assign(long now, boolean march, List<Cand> field, List<Cand> queue, List<Member> members) {
        assign(now, march, false, field, queue, members);
    }

    /** resettled = 站定点这一次刚换过（首领挪出 SETTLE_R 后停下）：旧格比偏好距离远出 KEEP_PREF 的兵这一次重挑；平时不查（重挑也挑回原格，白扫一遍） */
    public void assign(long now, boolean march, boolean resettled, List<Cand> field, List<Cand> queue, List<Member> members) {
        Set<UUID> present = new HashSet<>();
        for (Member m : members) present.add(m.id());
        owned.keySet().retainAll(present);
        bans.keySet().retainAll(present);
        banLog.keySet().retainAll(present);
        for (Iterator<Map<Long, Long>> it = bans.values().iterator(); it.hasNext(); ) {
            Map<Long, Long> b = it.next();
            b.values().removeIf(until -> until <= now);
            if (b.isEmpty()) it.remove();
        }
        cellless.values().removeIf(until -> until <= now);
        cellless.keySet().retainAll(present);
        List<Member> want = new ArrayList<>();
        for (Member m : members) if (!cellless.containsKey(m.id())) want.add(m);
        for (UUID id : cellless.keySet()) owned.remove(id);
        Map<Long, Integer> fieldAt = new HashMap<>();
        for (int i = 0; i < field.size(); i++) fieldAt.putIfAbsent(field.get(i).pos(), i);
        List<Cand> q = new ArrayList<>();
        for (Cand c : queue) if (!fieldAt.containsKey(c.pos())) q.add(c);
        Board b = new Board(field, q);
        if (!field.isEmpty()) {
            latticeX = field.get(0).x();
            latticeZ = field.get(0).z();
        }
        reach = 0;
        boolean buildable = false;
        for (Cand c : field) {
            if (!c.build()) reach = Math.max(reach, c.key());
            else if (!c.rim()) buildable = true;
        }
        Map<UUID, Slot> next = new HashMap<>();
        keptLast = 0;
        scans = 0;
        builders = 0;
        tight = 0;
        int startT;
        if (march) {
            startT = startTier(b, b.fieldCol, want.size());
            // 行军：格按足迹序从首领往后挑（先按开头那一档，不够再补窄的缝），够人数就停；再按足迹序逐格给离它最近、还没分到的兵——前面的格先给，队伍跟着首领往前挪。
            // 试过没留：按队伍先后一维配对（第 i 格给按位置排第 i 的兵，前后不交叉）——走着的兵贴在 0.8 以内 48.2%，比逐格给最近的 28.9% 还挤（同一格键里左右道混排，横着交叉）
            List<Integer> picked = new ArrayList<>();
            for (int t = startT; t < TIERS.length && picked.size() < want.size(); t++)
                for (int i = 0; i < field.size() && picked.size() < want.size(); i++) {
                    if (field.get(i).build() || !b.clear(b.fieldCol[i], TIERS[t])) continue;
                    b.take(b.fieldCol[i]);
                    picked.add(i);
                }
            picked.sort(Comparator.comparingDouble(i -> field.get(i).key()));
            for (int i : picked) {
                Member m = nearest(want, next, field.get(i), Kind.MARCH);
                if (m != null) next.put(m.id(), slot(field.get(i), Kind.MARCH));
            }
            fieldSlots = next.size();
        } else {
            // 站定：留下的旧格先占位（不论这次用哪一档——换档、有人来有人走都不把站好的兵挤走）。条件：格还在站格表里、没被原主封掉、
            // 站定点刚换过时没比偏好距离远出 KEEP_PREF（搭出去的格 BUILD 同样，且原主还会搭）。排队格、行军格不留（前面空出站格就往前补；行军完了按偏好重挑）
            List<Member> rest = new ArrayList<>();
            List<Member> keptM = new ArrayList<>();
            List<Integer> keptI = new ArrayList<>();
            // 名额先按留得住的搭出去的格算，再看还剩几个名额给想站出去的兵（不然每次分配都有人白重挑一遍）
            int buildSeats = BUILD_MAX;
            for (Member m : want) {
                Slot sl = owned.get(m.id());
                if (sl != null && sl.kind() == Kind.BUILD && fieldAt.containsKey(sl.pos())) buildSeats--;
            }
            for (Member m : want) {
                Slot sl = owned.get(m.id());
                Integer fi = sl == null || sl.kind() != Kind.STAND && sl.kind() != Kind.BUILD ? null : fieldAt.get(sl.pos());
                Cand fc = fi == null ? null : field.get(fi);
                boolean keep = fc != null && !provisional.contains(m.id()) && !banned(m.id(), sl.pos())
                        && (fc.rim() ? sl.kind() == Kind.BUILD : !fc.build() || m.builds() && builders < BUILD_MAX)
                        && !(resettled && fc.key() - m.pref() > KEEP_PREF);
                // 会搭、偏好在台面够不着的远处、台面外现在有搭出去的格（首领站够了）、还有名额：重挑一次——它想站出去（作者 10-30），留着台面里的格就一直站不出去
                if (keep && !fc.build() && m.builds() && m.pref() > reach && buildable && buildSeats > 0) {
                    keep = false;
                    buildSeats--;
                }
                if (keep && fc.build()) builders++;
                if (keep) {
                    keptM.add(m);
                    keptI.add(fi);
                } else {
                    rest.add(m);
                }
            }
            // 挤在相邻格上的：与先留下的人 4 邻的那一名（每一对只动一个）。台面拓开了 / 有人走了、真有斜邻以上的空格时才换出去，有几格换几名，
            // 其余照留（不在没有空格时白白重挑）
            Set<Long> keptCols = new HashSet<>();
            boolean[] squeezed = new boolean[keptM.size()];
            for (int k = 0; k < keptM.size(); k++) {
                Cand fc = field.get(keptI.get(k));
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (keptCols.contains(col(fc.x() + d[0], fc.z() + d[1]))) squeezed[k] = !fc.build();
                keptCols.add(col(fc.x(), fc.z()));
            }
            // 先全部照留，再看台面上还有几格人人能站、斜邻以上的空格：有几格就把几名挤着的换出去
            for (int k = 0; k < keptM.size(); k++) keepCell(keptM.get(k), field.get(keptI.get(k)), b, b.fieldCol[keptI.get(k)], next);
            int room = b.freeUpTo(1);
            for (int k = 0; k < keptM.size(); k++) {
                if (!squeezed[k]) continue;
                if (room > 0) {
                    room--;
                    b.untake(b.fieldCol[keptI.get(k)]);
                    next.remove(keptM.get(k).id());
                    keptLast--;
                    rest.add(keptM.get(k));
                } else {
                    tight++;
                }
            }
            // 没留格的兵按自己的偏好距离挑格（作者 10-27「偏态分布，小于三格的尽量少但存在，中间的多」：习惯只决定挑哪一格），偏好近的先挑。
            // 代价 = |格离站定点 − 偏好距离| + PREF_TRAVEL × 离格的路程 + 2 × 高差。间距一次定档：纯 2.0 够就 2.0、纯 1.41 够就 1.41，
            // 都不够从 2.0 起（先铺开再补缝：11-14 实测 9 × 9 台面 30 人从头挑最里面一团相邻格时，人人要穿过别人走进中间）；挑不到本档的格就退一档。
            // 相邻格（1.0）排在足迹之后：两人隔 1.0 站着，谁偏 0.1 格就贴进 0.8（审查验证人：要 ≥ 0.8 得把人钉在格心 0.1 内），首领身边斜邻都站不下的人先排到后面的路上，
            // 路上也排满了才挤相邻格；从不两人一格
            rest.sort(Comparator.comparingDouble(Member::pref));
            int[] plain = plainCols(field, b);
            startT = startTier(b, plain, rest.size());
            // 台面宽（开头那一档装得下人数两倍以上）时不偏格点：装得下，挑哪格只按偏好和路程（11-15：4 人平地上也偏格点时，AC-IDLE-13 空闲走中起跳 0 次）
            lattice = b.capacity(plain, TIERS[startT], 2 * rest.size()) < 2 * rest.size();
            double[] keys = new double[field.size()];
            for (int i = 0; i < keys.length; i++) keys[i] = field.get(i).key();
            for (Member m : rest) pickField(m, field, keys, b, startT, TIERS.length - 2, next);
            List<Member> left = new ArrayList<>();
            for (Member m : want) if (!next.containsKey(m.id())) left.add(m);
            // 排队格：站格之后剩下的人，按足迹序从首领往后（与站格也要隔开；一次定档，不够再补斜邻的缝），逐格给离它最近、还没分到的兵
            if (!left.isEmpty() && !q.isEmpty()) fillQueue(left, next, q, b, startTier(b, b.queueCol, left.size()), TIERS.length - 2);
            // 路上也站不下：首领身边、足迹上都挤相邻格
            left.removeIf(m -> next.containsKey(m.id()));
            for (Member m : left) pickField(m, field, keys, b, TIERS.length - 1, TIERS.length - 1, next);
            for (Member m : left) if (next.containsKey(m.id())) tight++;
            left.removeIf(m -> next.containsKey(m.id()));
            if (!left.isEmpty() && !q.isEmpty()) fillQueue(left, next, q, b, TIERS.length - 1, TIERS.length - 1);
            fieldSlots = 0;
            for (Slot sl : next.values()) if (sl.kind() != Kind.QUEUE) fieldSlots++;
        }
        provisional.clear();
        spacing = field.isEmpty() ? Double.NaN : TIERS[startT];
        queueSlots = 0;
        for (Slot s : next.values()) if (s.kind() == Kind.QUEUE) queueSlots++;
        owned.clear();
        owned.putAll(next);
        // 每格离最近的别人的格多远（GAP_MAX 封顶；闲逛半径与走回去的半径按它定）。两两比一遍 O(n²)，300 人约 4.5 万次减法，每次分配一次
        gaps.clear();
        List<Map.Entry<UUID, Slot>> es = new ArrayList<>(owned.entrySet());
        double[] gx = new double[es.size()];
        java.util.Arrays.fill(gx, GAP_MAX * GAP_MAX);
        for (int i = 0; i < es.size(); i++) {
            Slot p = es.get(i).getValue();
            for (int j = i + 1; j < es.size(); j++) {
                Slot o = es.get(j).getValue();
                double dx = p.x() - o.x(), dz = p.z() - o.z(), d2 = dx * dx + dz * dz;
                if (d2 < gx[i]) gx[i] = d2;
                if (d2 < gx[j]) gx[j] = d2;
            }
        }
        for (int i = 0; i < es.size(); i++) gaps.put(es.get(i).getKey(), Math.sqrt(gx[i]));
        unplaced = want.size() - owned.size();
    }

    /**
     * 给一名兵挑站格：档 fromL..toL（0 = 2.0、1 = 1.41、2 = 1.0）里先看最宽的档有没有格。从键最接近偏好距离的格往两边扫（格按键排好）：
     * 代价 ≥ |键 − 偏好| − COST_KEEP，开头那一档已经有格且这个下界不比它便宜就停——一般只扫偏好距离附近的一圈
     */
    /**
     * 开头那一档的格点（相对站定格）：2.0 档 = x、z 都是偶数（四格取一，正好互不 8 邻），1.41 档 = x + z 偶数（棋盘格，正好互不 4 邻）。不在格点上的格多算 LATTICE_COST：
     * 各兵按偏好一个个挑时自然落到同一套格点上，台面装得下的人数接近满格（11-15 实测 9 × 9 台面 26 人不加时 9–11 人挤进相邻格）；只是一点偏好，不是硬格子（审查验证人：要软的）。
     * 只在台面紧的时候用（assign 定 lattice）
     */
    static final double LATTICE_COST = 0.3;

    private static boolean onLattice(Cand c, int tier, int ox, int oz) {
        int x = c.x() - ox, z = c.z() - oz;
        return tier == 0 ? (x & 1) == 0 && (z & 1) == 0 : tier == 1 ? ((x + z) & 1) == 0 : true;
    }

    private void pickField(Member m, List<Cand> field, double[] keys, Board b, int fromL, int toL, Map<UUID, Slot> next) {
        scans++;
        // 开头那一档人人能站的格全表已经一格不剩：从下一档起算（否则每人都要扫完全表才知道没有）；会搭的兵还可能有搭出去的格，照扫
        if (!m.builds()) {
            while (fromL < toL && b.freeUpTo(fromL) == 0) fromL++;
            if (b.freeUpTo(toL) == 0) return;
        }
        int ox = latticeX, oz = latticeZ;
        int[] bestI = {-1, -1, -1};
        double[] bestC = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        Slot was = owned.get(m.id());
        Map<Long, Long> mine = bans.get(m.id());
        int hi = java.util.Arrays.binarySearch(keys, m.pref()), lo;
        if (hi < 0) hi = -hi - 1;
        lo = hi - 1;
        while (lo >= 0 || hi < keys.length) {
            int i = hi >= keys.length || lo >= 0 && m.pref() - keys[lo] <= keys[hi] - m.pref() ? lo-- : hi++;
            if (bestI[fromL] >= 0 && Math.abs(keys[i] - m.pref()) - COST_KEEP >= bestC[fromL]) break;
            Cand c = field.get(i);
            int lv = b.level(b.fieldCol[i]);
            if (lv < 0 || lv > toL || c.rim() || c.build() && (!m.builds() || builders >= BUILD_MAX || m.pref() <= reach) || mine != null && mine.containsKey(c.pos())) continue;
            double dx = m.x() - (c.x() + 0.5), dz = m.z() - (c.z() + 0.5);
            double cost = Math.abs(c.key() - m.pref()) + PREF_TRAVEL * Math.sqrt(dx * dx + dz * dz) + 2 * Math.abs(m.y() - c.y()) + (c.build() ? BUILD_COST : 0)
                    + (lattice && !onLattice(c, fromL, ox, oz) ? LATTICE_COST : 0);
            if (was != null && was.pos() == c.pos()) cost -= COST_KEEP;
            for (int l = Math.max(lv, fromL); l <= toL; l++) if (cost < bestC[l]) {
                bestC[l] = cost;
                bestI[l] = i;
            }
        }
        int got = -1;
        for (int l = fromL; l <= toL && got < 0; l++) got = bestI[l];
        if (got < 0) return;
        b.take(b.fieldCol[got]);
        next.put(m.id(), slot(field.get(got), field.get(got).build() ? Kind.BUILD : Kind.STAND));
        if (field.get(got).build()) builders++;
    }

    /** 排队格：档 fromT..toT，按足迹序从首领往后逐格给离它最近、还没分到的兵 */
    private void fillQueue(List<Member> left, Map<UUID, Slot> next, List<Cand> q, Board b, int fromT, int toT) {
        int need = 0;
        for (Member m : left) if (!next.containsKey(m.id())) need++;
        for (int t = fromT; t <= toT && need > 0; t++)
            for (int i = 0; i < q.size() && need > 0; i++) {
                if (!b.clear(b.queueCol[i], TIERS[t])) continue;
                Member m = nearest(left, next, q.get(i), Kind.QUEUE);
                if (m == null) continue;
                b.take(b.queueCol[i]);
                next.put(m.id(), slot(q.get(i), Kind.QUEUE));
                need--;
            }
    }

    /**
     * 新来的一名兵当场插进现有的表（站定时，不重分别人）：别人的格照占，它按偏好挑一格（从最宽的档起），站格没有就排足迹。返回它的格，没有为 null。
     * 宿主在它第一次来要格的那一 tick 调——不然它先朝旧的空闲站位迈一 tick 再改去自己的格（步态按旧站位的远近定了疾跑，AC-GAIT-4 回阵位的短途疾跑 1 tick）。
     * 下一次整表分配照常（它走到跟前前每次重挑，一般挑回这一格）。代价 O(格 + 兵)
     */
    public Slot join(long now, List<Cand> field, List<Cand> queue, Member m) {
        if (owned.containsKey(m.id()) || cellless.containsKey(m.id()) || field.isEmpty() && queue.isEmpty()) return owned.get(m.id());
        Set<Long> fieldPos = new HashSet<>();
        for (Cand c : field) fieldPos.add(c.pos());
        List<Cand> q = new ArrayList<>();
        for (Cand c : queue) if (!fieldPos.contains(c.pos())) q.add(c);
        Board b = new Board(field, q);
        if (!field.isEmpty()) {
            latticeX = field.get(0).x();
            latticeZ = field.get(0).z();
        }
        reach = 0;
        for (Cand c : field) if (!c.build()) reach = Math.max(reach, c.key());
        builders = 0;
        for (Slot sl : owned.values()) {
            Integer i = b.colIdx.get(col(sl.x(), sl.z()));
            if (i != null && !b.taken[i]) b.take(i);
            if (sl.kind() == Kind.BUILD) builders++;
        }
        double[] keys = new double[field.size()];
        for (int i = 0; i < keys.length; i++) keys[i] = field.get(i).key();
        Map<UUID, Slot> got = new HashMap<>();
        pickField(m, field, keys, b, 0, TIERS.length - 2, got);
        if (got.isEmpty() && !q.isEmpty()) fillQueue(List.of(m), got, q, b, 0, TIERS.length - 1);
        if (got.isEmpty()) pickField(m, field, keys, b, TIERS.length - 1, TIERS.length - 1, got);
        Slot mine = got.get(m.id());
        if (mine == null) return null;
        double g = GAP_MAX;
        for (Map.Entry<UUID, Slot> e : owned.entrySet()) {
            double d = Math.hypot(e.getValue().x() - mine.x(), e.getValue().z() - mine.z());
            g = Math.min(g, d);
            if (d < gap(e.getKey())) gaps.put(e.getKey(), d);
        }
        owned.put(m.id(), mine);
        gaps.put(m.id(), g);
        provisional.add(m.id());
        return mine;
    }

    private void keepCell(Member m, Cand fc, Board b, int col, Map<UUID, Slot> next) {
        b.take(col);
        next.put(m.id(), slot(fc, fc.build() ? Kind.BUILD : Kind.STAND));
        keptLast++;
    }

    /**
     * 行军带里去掉首领前面的格（足迹点往两侧漫的几步会漫到首领前头）：(hx, hz) = 首领朝哪走（首领位置减去几个足迹点之前的位置，不用归一）；
     * 在首领前方（投影 &gt; 0.5 格）的格不给——兵不走到首领前面去
     */
    public static List<Cand> behind(List<Cand> cs, double lx, double lz, double hx, double hz) {
        double l = Math.hypot(hx, hz);
        if (l < 1e-6) return cs;
        List<Cand> out = new ArrayList<>(cs.size());
        for (Cand c : cs) if (((c.x() + 0.5 - lx) * hx + (c.z() + 0.5 - lz) * hz) / l <= 0.5) out.add(c);
        return out;
    }

    /** 站格里不是 BUILD 的那些列（定间距档只按人人能站的格数） */
    private static int[] plainCols(List<Cand> field, Board b) {
        int n = 0;
        for (Cand c : field) if (!c.build()) n++;
        int[] out = new int[n];
        n = 0;
        for (int i = 0; i < field.size(); i++) if (!field.get(i).build()) out[n++] = b.fieldCol[i];
        return out;
    }

    /** 这一格给谁：还没分到、没把它封掉的兵里离它最近的（水平 + 2 × 高差；原来就是它的格让 COST_KEEP） */
    private Member nearest(List<Member> ms, Map<UUID, Slot> next, Cand c, Kind k) {
        Member best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (Member m : ms) {
            if (next.containsKey(m.id()) || banned(m.id(), c.pos())) continue;
            double dx = m.x() - (c.x() + 0.5), dz = m.z() - (c.z() + 0.5);
            double cost = Math.sqrt(dx * dx + dz * dz) + 2 * Math.abs(m.y() - c.y());
            Slot was = owned.get(m.id());
            if (was != null && was.pos() == c.pos() && was.kind() == k) cost -= COST_KEEP;
            if (cost < bestCost) {
                bestCost = cost;
                best = m;
            }
        }
        return best;
    }

    private static Slot slot(Cand c, Kind k) {
        return new Slot(c.x(), c.y(), c.z(), k);
    }

    private boolean banned(UUID id, long pos) {
        Map<Long, Long> b = bans.get(id);
        return b != null && b.containsKey(pos);
    }

    static long col(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }
}
