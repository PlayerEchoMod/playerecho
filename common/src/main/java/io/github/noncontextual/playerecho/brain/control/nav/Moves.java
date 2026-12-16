package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.core.CellKey;
import io.github.noncontextual.playerecho.brain.data.NavParams;

/**
 * 玩家的移动规则与耗时（docs/NAVIGATION.md §4）：节点 = 脚所在的格，每种移动有合法性检查和以 tick 计的代价。
 * 耗时由原版运动常数推出：疾跑 0.2806 格/tick（REALISM §5）；跳跃 v₀ = 0.42，空中每 tick (v − 0.08) × 0.98；
 * 水中输入 0.02、阻力 0.8 的终速 ≈ 0.098 格/tick。
 */
public final class Moves {
    public enum Kind { START, WALK, ASCEND, DESCEND, SWIM, BREAK, BRIDGE, PILLAR, STAIR, PARKOUR, CLIMB }

    /**
     * 每兵的改地形风格（habits.build，docs/research/baritone_notes.md §2）：只乘在罚分上，物理耗时不变。
     * place = 放块罚分倍率（blockSaving），climb = 带放块的上升移动（垫高、阶梯）罚分倍率（climbBias），dig = 挖块罚分倍率（digVsDetour），
     * parkour = 肯不肯疾跑跳过坑（0–1，4x；&lt; PARKOUR_MIN 不跳，NONE 为 0：没抽习惯的宿主不跳坑），
     * slip = 脚下悬空的一步（搭路、悬空垫高、跳坑）失手掉下去的概率（R1 风险项，{@link #slipForTier}；0 = 不算风险）
     */
    public record Style(double place, double climb, double dig, double parkour, double jitter, long seed, double slip) {
        public static final Style NONE = new Style(1, 1, 1, 0);

        public Style(double place, double climb, double dig, double parkour, double jitter, long seed) {
            this(place, climb, dig, parkour, jitter, seed, 0);
        }

        public Style(double place, double climb, double dig) {
            this(place, climb, dig, 0);
        }

        public Style(double place, double climb, double dig, double parkour) {
            this(place, climb, dig, parkour, 0, 0);
        }

        /**
         * 路线噪声（realism_pass_1 §1 第 2 条）：走进 (x, z) 这一列另加的代价（tick），每兵一个固定的 jitter（格）与种子，同一兵每次一样、
         * 不同兵在同样好的几条路里挑得不一样；只加不减，至多 jitter 格疾跑的耗时
         */
        /**
         * 这名兵搭路时偏好的「道」：−1…1，乘上网格给的道宽就是它相对直线的横向偏移（格）。每兵固定（种子定），所以同一名兵每次都搭在自己那一道上、
         * 不同的兵散开（作者 11-14「各自搭各自的，但是不要人挤人，且有个性」）。没有路线噪声的兵（jitter = 0，测试里钉住的）为 0
         */
        public double lane() {
            if (jitter <= 0) return 0;
            long h = (seed ^ 0x6A09E667F3BCC909L) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 32;
            return ((h >>> 11) * 0x1.0p-53) * 2 - 1;
        }

        public double noise(int x, int z) {
            if (jitter <= 0) return 0;
            long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
            h ^= h >>> 30;
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 27;
            h *= 0x94D049BB133111EBL;
            h ^= h >>> 31;
            return jitter * SPRINT * ((h >>> 11) * 0x1.0p-53);
        }
    }

    /**
     * 跳坑意愿低于它就不规划跳坑。坑底摔下去会掉血的深坑不另设意愿门槛，只在代价里 ×3（11-20：原来要求意愿 ≥ 0.5，习惯分布下约 31% 的兵
     * 永远不跳 2–3 格虚空沟，没方块又没别的路就站在沟边；作者录像里照常跳。意愿低的兵仍偏好绕 / 搭，没别的路时会跳）
     */
    public static final double PARKOUR_MIN = 0.1;
    /** 跳坑的罚分：基础 + (1 − 意愿) × 系数（tick）；坑深（掉下去会受伤）再 × 3 */
    static final double PARKOUR_BASE = 4, PARKOUR_RELUCTANCE = 40;
    /** 4 格坑多加的风险（tick；起跳窗口只有约 0.3 格，比 3 格坑容易失手）：AI 助手 11-20 初值，待 O11 拟合 */
    static final double GAP4_RISK = 30;

    /** R1 风险（同上 2）：失手掉下去摔掉全部当前血量折成的 tick（一次回血来回）。待录像标定 */
    public static final double RISK_TICKS = 200;

    /** 每兵失手概率按 tier.bridge 档（R1 规格 2）：档 3 → 0、档 2 → 0.01、档 1 及以下 → 0.03。待录像标定 */
    public static double slipForTier(double tier) {
        long t = Math.round(tier);
        return t >= 3 ? 0 : t == 2 ? 0.01 : 0.03;
    }

    /** 每放一块的材料代价 M(n) × st.place（垫高、阶梯另乘 st.climb）；n = 开搜时可放块数（倍率见 RouteParams.blockScale）*/
    static double material(BlockGrid g, NavParams p, Style st) {
        // O11 第 2 批由效用 U 的 E·g(n) 取代，暂不合并（docs/design/movement_fit_o11.md §3.2）
        return p.placePenalty() * RouteParams.blockScale(g.blocks()) * st.place();
    }

    /** 脚下悬空的一步失手的期望损失（tick）= slip × 在 (x, y, z) 失足的伤害占当前血量 × RISK_TICKS；slip = 0 时不查网格 */
    static double risk(BlockGrid g, NavParams p, Style st, int x, int y, int z) {
        if (st.slip() <= 0) return 0;
        return st.slip() * g.fallLoss(x, y, z, p.maxFall()) * RISK_TICKS;
    }

    /** 这一步要放几块（搭路 / 垫高 / 阶梯）；挖开与普通移动为 0 */
    public static int placed(Kind k, long[] edits) {
        if (k == Kind.PILLAR) return edits == null || edits.length == 0 ? 0 : 1;
        return k == Kind.BRIDGE || k == Kind.STAIR ? edits == null ? 0 : edits.length : 0;
    }

    /** 原语用时的别名：唯一定义在 route/Primitives（O11 M6） */
    public static final double SPRINT = Primitives.SPRINT;
    public static final double DIAGONAL = Primitives.DIAGONAL;
    public static final int JUMP_UP = Primitives.JUMP_UP;
    public static final double SWIM = Primitives.SWIM;
    /** 水里每格的代价：开关开时按这名兵的游法（疾跑游泳 / 漂着划，swimming.md §B），否则 SWIM */
    static double swimTicks(BlockGrid g) {
        Swim.Caps c = g.swim();
        return c == null ? SWIM : c.ticksPerBlock();
    }

    /** 潜行每格（Primitives.SNEAK 的别名） */
    public static final double SNEAK = Primitives.SNEAK;
    /** 蛛网水平移动 ×0.25；灵魂沙、蜂蜜块 ×0.4 */
    public static final double COBWEB = 4, SLOW_FLOOR = 2.5;
    /** 紧挨危险格（火、岩浆、仙人掌……）另加的代价：原版 PathNodeType.DANGER_FIRE / DANGER_OTHER 罚 8 格，折成疾跑 tick */
    static final double DANGER = 8 * SPRINT;
    /** 选方块、对准、右键的耗时（不含罚分；Primitives.PLACE 的别名） */
    public static final double PLACE = Primitives.PLACE;
    /** 垫高的那一列或 4 邻列有别的兵（BlockGrid.crowded）时另加的罚分（tick）：小于第二阶段每格高度的启发值，不让搜索在人堆里铺开；够让兵在两列差不多时选没人的那列 */
    static final double CROWD = 15;
    /** 第二阶段走进别的兵正站着的格（BlockGrid.occupied）另加的罚分（tick）：1 × 1 柱顶之间跳来跳去时撞上人会被挤下去 */
    static final double OCCUPIED = 60;
    /** 垫高的列被别的兵认领着（BlockGrid.claimedPillar）另加的代价（tick）：等那一列空出来的预期，偏大（TR1208 F2） */
    static final double CLAIMED = 120;

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /** 一条边：到 (x, y, z)，代价 cost；edits 是要挖开（BREAK）或放方块（BRIDGE / PILLAR）的格，其余为 null；PILLAR 的 edits[0] 是要垫的格，其后是垫之前要挖开的头顶格 */
    public interface Sink {
        void edge(int x, int y, int z, double cost, Kind kind, long[] edits);
    }

    private Moves() {}

    /** 自由落体 k 格的 tick 数（Primitives.fallTicks） */
    public static int fallTicks(int k) {
        return Primitives.fallTicks(k);
    }

    public static long pack(int x, int y, int z) {
        return CellKey.pack(x, y, z);
    }

    public static int unpackX(long p) {
        return CellKey.unpackX(p);
    }

    public static int unpackY(long p) {
        return CellKey.unpackY(p);
    }

    public static int unpackZ(long p) {
        return CellKey.unpackZ(p);
    }

    /** 节点合法：脚、头可容身，并且有支撑面、水或梯子（含顶端离梯节点）。 */
    public static boolean standable(BlockGrid g, int x, int y, int z) {
        return g.standable(x,y,z);
    }

    /**
     * 上一级节点的实际支撑高差不超过普通跳跃顶点。LOW 只作粗分类：薄雪到高一级半砖仍会超过 1.2522，不能因起点也是 LOW 就放行。
     */
    static boolean stepUp(BlockGrid g, int x, int y, int z, int nx, int nz) {
        return g.standY(nx, y + 1, nz) - g.standY(x, y, z) <= 1.2522 + 1e-6;
    }

    /** 身体能穿过这一格（脚、头两格），不算站得住 */
    public static boolean body(BlockGrid g, int x, int y, int z) {
        int f = g.cell(x, y, z);
        return Cell.feet(f) && !Cell.has(f, Cell.LOW) && Cell.head(g.cell(x, y + 1, z));
    }

    private static boolean corner(BlockGrid g, int x, int y, int z, double surface) {
        return body(g, x, y, z) || standable(g, x, y, z) && g.standY(x, y, z) <= surface + 1e-6;
    }

    /** 走进 (x, y, z) 这一格额外的倍率 / 加时：开门、蛛网、慢速地面 */
    private static double enter(BlockGrid g, NavParams p, int x, int y, int z, double base) {
        int f = g.cell(x, y, z), h = g.cell(x, y + 1, z);
        if (Cell.has(f, Cell.SLOW) || Cell.has(h, Cell.SLOW)) base *= COBWEB;
        else if (!Cell.has(f, Cell.WATER) && Cell.has(g.cell(x, y - 1, z), Cell.SLOW)) base *= SLOW_FLOOR;
        if (Cell.has(f, Cell.DOOR) || Cell.has(h, Cell.DOOR)) base += p.doorTicks();
        if (danger(g, x, y, z)) base += DANGER;
        return base;
    }

    /** 脚、头、脚下三层的四邻格或脚下有 AVOID（传送门不算：门框旁边站着不会受伤） */
    public static boolean danger(BlockGrid g, int x, int y, int z) {
        return g.danger(x, y, z);
    }

    /**
     * 从 (x, y, z) 出发的所有移动；edits = 第二阶段（加挖开、搭路、垫高）。
     * placed = 这个节点脚下是路径前一步要放的方块（搭路 / 垫高的下一步），网格里还没有它。
     */
    public static void expand(BlockGrid g, NavParams p, int x, int y, int z, boolean edits, boolean placed, Sink out) {
        expand(g, p, x, y, z, edits, placed, Style.NONE, out);
    }

    public static void expand(BlockGrid g, NavParams p, int x, int y, int z, boolean edits, boolean placed, Style st, Sink sink) {
        expand(g, p, x, y, z, edits, placed, NO_DIG, st, sink);
    }

    public static final boolean NO_JUMP_ROOM = false;

    /** 没有上一步挖开的格 */
    public static final long NO_DIG = Long.MIN_VALUE;

    /** 上一步（带挖开头顶格的垫高）挖开的格：网格里还是实心，按空算（end_campaign §2.1b ①） */
    public static long dug(Kind k, long[] edits) {
        return k == Kind.PILLAR && edits != null && edits.length > 1 ? edits[edits.length - 1] : NO_DIG;
    }

    /** 最近失败过的边 / 放块格的额外代价（≈ 绕 100 tick 的路也比再试一次划算），AI 助手定 */
    public static final double FAILED = 100;

    /** dug = 前一步挖开、网格里还没变的格（{@link #dug}） */
    public static void expand(BlockGrid g, NavParams p, int x, int y, int z, boolean edits, boolean placed, long dug, Style st, Sink sink) {
        // 这名兵最近失败过的步 / 放不下的格（S3-1 B0）：按失败次数加代价，同一处连败 FailMemory.STRIKES 次才删边（R1126 H10；一次停顿不删：ac_nav_ladder 11-04）
        Sink live = !g.anyFailedEdge() ? sink
                : (nx, ny, nz, cost, kind, e) -> {
                    // 放块格被实体占着：物理上放不进去，到期前不用；走不过的边只加代价
                    // 刚被困过的网格（没剑扔珍珠出来的）：到期前不走进去，免得路又穿回同一张网、再困再扔（#13 no_tools 扔到摔死）
                    if (g.failedEdit(e) || g.avoidedWeb(nx, ny, nz)) return;
                    // R1126 H10
                    double f = g.failPenalty(x, y, z, nx, ny, nz, kind);
                    if (f < Double.POSITIVE_INFINITY) sink.edge(nx, ny, nz, cost + f, kind, e);
                };
        Sink out = !edits ? live : (nx, ny, nz, cost, kind, e) -> live.edge(nx, ny, nz, g.occupied(nx, ny, nz) ? cost + OCCUPIED : cost, kind, e);
        boolean wet = Cell.has(g.cell(x, y, z), Cell.WATER);
        boolean ground = placed || Cell.floor(g.cell(x, y - 1, z));
        boolean headroom = Cell.head(g.cell(x, y + 2, z)) || dug == pack(x, y + 2, z);
        boolean climbing = Cell.has(g.cell(x, y, z), Cell.CLIMB);
        // 挖的时候的姿态（原版：脚不着地 ÷ 5，眼睛在水里 × 水下挖掘速度）：游着、挂在梯子上挖都慢
        Pose pose = new Pose((wet || climbing) && !ground, Cell.has(g.cell(x, y + 1, z), Cell.WATER));
        // 漂在水里（脚下不是地面、不是挂在梯子上）不出挖块边（water_exit.md §1）：原来从水面节点只剩 BREAK 一种往上的改地形，加权的改地形搜索
        // 挖进运河的岸壁（录像 15_22_21：47 名兵对着运河墙挥镐 5908 下，没有一格挖开）。出水由 WaterExit 的子目标管；踩着水底的浅水照旧能挖
        boolean mayDig = edits && !(wet && !ground && !climbing);
        // 潜水者（swimming.md §B）：一格高的平移、潜入 / 上浮进邻列
        if (wet && SwimSurface.diver(g)) SwimMoves.expand(g, p, x, y, z, out);
        if (climbing || Cell.has(g.cell(x, y - 1, z), Cell.CLIMB)) {
            for (int dy = -1; dy <= 1; dy += 2) {
                if ((dy < 0 ? Cell.has(g.cell(x, y - 1, z), Cell.CLIMB) : climbing)
                        && standable(g, x, y + dy, z) && g.climbClear(x, y, z, y + dy))
                    out.edge(x, y + dy, z, dy > 0 ? 5 : 7, Kind.CLIMB, null);
            }
        }
        for (int[] d : DIRS) {
            int nx = x + d[0], nz = z + d[1];
            boolean diag = d[0] != 0 && d[1] != 0;
            double surface = Math.max(g.standY(x, y, z), g.standY(nx, y, nz));
            if (diag && (!corner(g, nx, y, z, surface) || !corner(g, x, y, nz, surface))) continue;
            double flat = diag ? DIAGONAL : SPRINT;
            if (standable(g, nx, y, nz)) {
                if (!g.walkClear(x, y, z, nx, nz)) {
                    double rise = g.standY(nx, y, nz) - g.standY(x, y, z);
                    if (!diag && Math.abs(rise) > 0.6 && g.transitionClear(x, y, z, nx, y, nz)) {
                        if (headroom && rise > 0.6 && rise <= 1.2522 + 1e-6)
                            out.edge(nx, y, nz, enter(g, p, nx, y, nz, JUMP_UP), Kind.ASCEND, null);
                        else if (rise < -0.6 && rise >= -1)
                            out.edge(nx, y, nz, enter(g, p, nx, y, nz, SPRINT), Kind.DESCEND, null);
                    } else if (mayDig && !diag && Math.abs(rise) <= 0.6) {
                        // 中心柱判不出、身体扫掠过不去的薄墙（竖着的活板门、栅栏 / 墙 / 玻璃板的臂……）：第二阶段挖开挡着的那几格
                        sweepDig(g, p, st, pose, x, y, z, nx, nz, flat, out);
                    }
                    continue;
                }
                boolean swim = wet || Cell.has(g.cell(nx, y, nz), Cell.WATER);
                if (!swim && g.cutWebs()) web(g, p, pose, nx, y, nz, flat, out);
                out.edge(nx, y, nz, enter(g, p, nx, y, nz, swim ? flat / SPRINT * swimTicks(g) : flat), swim ? Kind.SWIM : Kind.WALK, null);
                continue;
            }
            if (body(g, nx, y, nz)) {
                // 平着走进放开的门格（站在末地门框顶上时起点格是门框那格）：碰到就传送
                if (g.terminal(nx, y, nz)) {
                    out.edge(nx, y, nz, flat, Kind.WALK, null);
                    continue;
                }
                descend(g, p, nx, y, nz, flat, out);
                if (edits && ground && g.hasBlocks()) {
                    if (!diag) {
                        bridge(g, p, st, y, nx, nz, SNEAK, out);
                        if (headroom) stair(g, p, st, y, nx, nz, out);
                    } else if (Cell.floor(g.cell(nx, y - 1, z)) || Cell.floor(g.cell(x, y - 1, nz))) {
                        // 斜搭：原版只能贴着面放，目标脚下那格得有一个正交邻格是实地（纯虚空斜着搭不出来）
                        bridge(g, p, st, y, nx, nz, SNEAK * Math.sqrt(2), out);
                    }
                }
                continue;
            }
            if (diag) continue;
            if (headroom && standable(g, nx, y + 1, nz) && stepUp(g, x, y, z, nx, nz) && g.transitionClear(x, y, z, nx, y + 1, nz)) {
                out.edge(nx, y + 1, nz, enter(g, p, nx, y + 1, nz, Math.max(SPRINT, JUMP_UP)), Kind.ASCEND, null);
            } else if (mayDig) {
                dig(g, p, st, pose, x, y, z, nx, nz, out);
            }
            // B14：坑盖顶上能站（上 1 格成立）时也要能挖开它落进坑里
            if (mayDig) digDrop(g, p, st, pose, y, nx, nz, out);
        }
        // 刚放完方块站上来的格不起跳（潜行搭过来没速度，跳不远：ac_bridge_stair 搭到对岸前 2 格时跳坑掉下去）
        if (!wet && !placed && Cell.floor(g.cell(x, y - 1, z)) && headroom && st.parkour() >= PARKOUR_MIN) parkour(g, p, st, x, y, z, out);
        if (wet) {
            for (int dy = -1; dy <= 1; dy += 2) {
                if (Cell.has(g.cell(x, y + dy, z), Cell.WATER) && standable(g, x, y + dy, z)) out.edge(x, y + dy, z, SWIM, Kind.SWIM, null);
            }
        } else if (edits && headroom && ground && g.hasBlocks() && Cell.has(g.cell(x, y, z), Cell.OPEN) && !g.noPillar(x, y, z)) {
            // 起跳空间（end_campaign §2.1b）：起跳顶点约 1.25 格 + 身高 1.8，脚上方 3 格内都要空；第 3 格挡着时先挖开（≤ maxBreakTicks），
            // 挖不动不在这一列垫（搜索自然去找头顶空的列，再不行这一步就没有）
            // 风险按站上柱顶后的脚格往下看：第一块垫在地面上时落差 1，为 0；垫在计划方块上（网格里还是空的）才是悬空柱
            // O11 第 2 批由效用 U 的 E·g(n) 取代，暂不合并（docs/design/movement_fit_o11.md §3.2）
            double cost = Primitives.pillarStep(material(g, p, st) * st.climb()) + (g.crowded(x, y, z) ? CROWD : 0) + (g.claimedPillar(x, z) ? CLAIMED : 0) + risk(g, p, st, x, y + 1, z);
            if (Cell.head(g.cell(x, y + 3, z))) {
                out.edge(x, y + 1, z, cost, Kind.PILLAR, new long[]{pack(x, y, z)});
            } else {
                int c = g.cell(x, y + 3, z);
                if (!Cell.hazard(c) && pose.ticks(g, x, y + 3, z) <= p.maxBreakTicks()) {
                    long[] dig = {pack(x, y + 3, z)};
                    out.edge(x, y + 1, z, cost + cost(g, p, st, pose, dig), Kind.PILLAR, new long[]{pack(x, y, z), dig[0]});
                }
            }
        }
    }

    /**
     * 诊断（E4，PathSearch.explainStart）：起点格的分类、地面 / 起跳空间 / 块数，每个方向目标列脚、头、脚下、脚上第 2 格的分类位与挖掘 tick
     *（NO_BREAK 记 X）。只在调试日志里用
     */
    static String explain(BlockGrid g, NavParams p, int x, int y, int z, boolean edits) {
        StringBuilder sb = new StringBuilder();
        sb.append(" here[feet=").append(g.cell(x, y, z)).append(" head=").append(g.cell(x, y + 1, z)).append(" below=").append(g.cell(x, y - 1, z))
                .append(" up2=").append(g.cell(x, y + 2, z)).append(" standable=").append(standable(g, x, y, z)).append(" blocks=").append(g.blocks()).append(']');
        for (int[] d : DIRS) {
            int nx = x + d[0], nz = z + d[1];
            sb.append(" (").append(d[0]).append(',').append(d[1]).append(")[");
            for (int dy = -1; dy <= 2; dy++) {
                int c = g.cell(nx, y + dy, nz), t = g.breakTicks(nx, y + dy, nz);
                sb.append(dy == -1 ? "b" : dy == 0 ? " f" : dy == 1 ? " h" : " u").append('=').append(c).append('/').append(t == BlockGrid.NO_BREAK ? "X" : t > p.maxBreakTicks() ? t + "!" : String.valueOf(t));
            }
            sb.append(" st=").append(standable(g, nx, y, nz)).append(" body=").append(body(g, nx, y, nz));
            if (standable(g, nx, y, nz)) sb.append(" walkClear=").append(g.walkClear(x, y, z, nx, nz));
            sb.append(']');
        }
        return sb.toString();
    }

    /** 走下边缘落到下面第一个可站格：最多看 maxFallWater 格，算不算数由 BlockGrid.fallOk 定（≤ maxFall、落水、按落点与跳下规则） */
    private static void descend(BlockGrid g, NavParams p, int nx, int y, int nz, double flat, Sink out) {
        int k = dropTo(g, p, nx, y, nz);
        if (k != 0) out.edge(nx, y - Math.abs(k), nz, flat + fallTicks(Math.abs(k)), Kind.DESCEND, null);
    }

    /**
     * 从身体能过的 (nx, y, nz) 往下找落点（descend 与 B14 挖开下落共用）：落差 k &gt; 0 = 第一个可站格且 BlockGrid.fallOk 放行；
     * −k = 落进获准的门格（碰到就传送，portal_follow_2 §3.2）；0 = 没有（中途挡身、落点不放行）
     */
    static int dropTo(BlockGrid g, NavParams p, int nx, int y, int nz) {
        // 悬空段：第 2 到 air − 1 格是纯空气、上下也是纯空气，不是门格、不可站、身体能过，逐格判只会继续往下；第 1 格照旧判（它的头顶格是 y，不一定是纯空气）
        int air = g.airBelow(nx, y, nz, p.maxFallWater());
        for (int k = 1; k <= p.maxFallWater(); k++) {
            if (k == 2 && air >= 3) k = air;
            if (g.terminal(nx, y - k, nz)) return -k;
            if (standable(g, nx, y - k, nz)) return g.fallOk(nx, y - k, nz, k, p.maxFall()) ? k : 0;
            if (!body(g, nx, y - k, nz)) return 0;
        }
        return 0;
    }

    /**
     * B14 挖开平走 + 下落的落点（NAVIGATION §8.2）：(nx, y, nz) 的脚、头挖掉 cut 之后往下落的落差，没有落点或落进门格返回 0。
     * 规划（dig）、卡住兜底（Unstick.towardExit）只经这一处判
     */
    public static int dropAfterDig(BlockGrid g, NavParams p, int nx, int y, int nz, long[] cut) {
        return Math.max(0, g.afterBreaking(cut, () -> body(g, nx, y, nz) ? dropTo(g, p, nx, y, nz) : 0));
    }

    /**
     * 疾跑跳过 1–4 格宽的坑（4x，作者 10-28：真人跨 2–4 格坑几乎都跑跳；O11 D1：作者 11-20 录像 #5 空手跳过 4 格沟）：4 向，坑里每列在 y、y+1、y+2（跳的弧线）都空、y−1 不是地面；
     * 落点在高 1 格（≤ 3 格坑）、同高或低 1 格且可站、不紧挨危险格。距离见 SprintJump：平地疾跑起跳最宽 3 格，4 格要先垫一跳带着速度再跳；
     * 坑底摔下去会受伤（往下 maxFall 格内没有可站处）时代价 ×3。
     * 助跑与落点高差（k ≤ 3）：BF1127 G2（SprintJump.reach、LeapOdds）；4 格要 SprintJump.RUN_UP4 格，且垫跳飞过的格头顶第 2 格空着
     */
    private static void parkour(BlockGrid g, NavParams p, Style st, int x, int y, int z, Sink out) {
        // 不能疾跑（饱食度 ≤ 6、失明）不规划 3 格坑（TODO 4zbh G3）。按原版运动学（空中 0.91 阻力、输入 0.02 / 疾跑 0.026）落回同高约 12 tick：
        // 起跳点离边 0.2、落点要踩进 0.3，坑 k 格要飞 k − 0.1 格；走路速度 0.216 起跳飞约 2.6 格（够 2 格坑），疾跑约 3 格以上（3 格坑要疾跑），原地起跳约 1.1 格（只够 1 格）
        // 11-13：不能疾跑时只规划 1 格坑。2 格坑按走路满速 0.216 起跳才够（要飞 1.9 格），实测执行层起跳时只有 0.16 格 / tick、飞 1.9 格压线，
        // 撞在对面方块的侧面掉进坑（AC-PARKOUR-HUNGRY-1 ②，基线同红）。执行层保证不了满速助跑之前不赌这一跳（等 / 搭过去）
        int maxGap = g.canSprint() ? SprintJump.MAX_GAP : SprintJump.MAX_GAP_WALK;
        for (int[] d : DIRS) {
            if (d[0] != 0 && d[1] != 0) continue;
            int runUp = 0;
            while (runUp < SprintJump.RUN_UP4 && standable(g, x - d[0] * (runUp + 1), y, z - d[1] * (runUp + 1))) runUp++;
            boolean deep = false;
            double fallRisk = -1;
            for (int k = 1; k <= maxGap; k++) {
                int cx = x + d[0] * k, cz = z + d[1] * k;
                if (!body(g, cx, y, cz) || !Cell.head(g.cell(cx, y + 2, cz)) || Cell.floor(g.cell(cx, y - 1, cz))) break;
                if (Cell.hazard(g.cell(cx, y - 1, cz))) deep = true;
                if (!deep) {
                    boolean shallow = false;
                    for (int f = 1; f <= p.maxFall() && !shallow; f++) shallow = standable(g, cx, y - f, cz);
                    deep = !shallow;
                }
                if (k < 2 && !deep) continue;   // 1 格浅沟：走下去再上来就行，不算跳坑
                boolean four = k > SprintJump.MAX_GAP_RUN;
                if (four && (runUp < SprintJump.RUN_UP4 || !hopRoom(g, x, y, z, d))) break;
                int lx = x + d[0] * (k + 1), lz = z + d[1] * (k + 1);
                // BF1127 G2
                for (int dy = four ? 0 : 1; dy >= -1; dy--) {
                    if (!standable(g, lx, y + dy, lz) || danger(g, lx, y + dy, lz)) continue;
                    if (!four && (!LeapOdds.live(k, runUp) || SprintJump.reach(runUp, k, dy) < 0 || dy > 0 && !upRoom(g, x, y, z, d, k))) break;
                    // 风险按坑的第一列算（每个方向只查一次）
                    if (fallRisk < 0) fallRisk = risk(g, p, st, x + d[0], y, z + d[1]);
                    double miss = four ? GAP4_RISK : (1 - LeapOdds.p(dy, k, runUp)) * g.fallLoss(x + d[0], y, z + d[1], p.maxFall()) * RISK_TICKS;
                    double pen = (PARKOUR_BASE + (1 - st.parkour()) * PARKOUR_RELUCTANCE) * (deep ? 3 : 1) + fallRisk + miss;
                    out.edge(lx, y + dy, lz, Primitives.time(Primitives.Prim.SPRINT_JUMP, k + 1, null) + pen, Kind.PARKOUR, null);
                    break;
                }
            }
        }
    }

    /** BF1127 G2：跳上高 1 格时头顶过 y + 3（起跳格、坑里各列、落点列） */
    private static boolean upRoom(BlockGrid g, int x, int y, int z, int[] d, int k) {
        for (int i = 0; i <= k + 1; i++) if (!Cell.head(g.cell(x + d[0] * i, y + 3, z + d[1] * i))) return false;
        return true;
    }

    /** 4 格坑的垫跳飞过的助跑格（起跳格后 1–3 格）头顶第 2 格空着 */
    private static boolean hopRoom(BlockGrid g, int x, int y, int z, int[] d) {
        for (int i = 1; i < SprintJump.RUN_UP4; i++) if (!Cell.head(g.cell(x - d[0] * i, y + 2, z - d[1] * i))) return false;
        return true;
    }

    /** 这一格能放进方块：空着（可替换），不是危险格 / 水 / 传送门，也不是火把 / 花 / 蛛网这类不可替换格（S3-1 B1） */
    static boolean placeable(int cell) {
        return Cell.has(cell, Cell.OPEN) && !Cell.hazard(cell) && !Cell.has(cell, Cell.WATER | Cell.UNLOADED | Cell.DOOR | Cell.FIXED);
    }

    /**
     * 砍网走过去（S3-1 D2）：平走进 (nx, y, nz) 时脚格 / 头格有蛛网，每格都 ≤ maxBreakTicks（有剑 / 剪刀）就另给一条 BREAK 边，
     * 代价 = 平走 + 各格 breakTicks（不加挖块罚分），与穿网（× COBWEB）竞争；头格先砍
     */
    private static void web(BlockGrid g, NavParams p, Pose pose, int nx, int y, int nz, double flat, Sink out) {
        long[] cut = new long[2];
        int n = 0;
        double ticks = 0;
        for (int dy = 1; dy >= 0; dy--) {
            if (!Cell.has(g.cell(nx, y + dy, nz), Cell.WEB)) continue;
            int t = pose.ticks(g, nx, y + dy, nz);
            if (t > p.maxBreakTicks()) return;
            ticks += t;
            cut[n++] = pack(nx, y + dy, nz);
        }
        if (n == 0) return;
        out.edge(nx, y, nz, flat + ticks + (danger(g, nx, y, nz) ? DANGER : 0), Kind.BREAK, java.util.Arrays.copyOf(cut, n));
    }

    /** 搭路：目标格身体能过但脚下是空的，站在实心地面上、潜行到边缘，右键放在目标格下方（贴着自己脚下那块的侧面） */
    private static void bridge(BlockGrid g, NavParams p, Style st, int y, int nx, int nz, double move, Sink out) {
        if (!placeable(g.cell(nx, y - 1, nz))) return;
        out.edge(nx, y, nz, move + PLACE + material(g, p, st) + risk(g, p, st, nx, y, nz), Kind.BRIDGE, new long[]{pack(nx, y - 1, nz)});
    }

    /**
     * 阶梯搭路（上 1 格）：前方脚下那格放一块（贴自己脚下那块的侧面），再在它上面放一块，跳上去。
     * 需要：前方 y、y−1 两格都能放，落脚后脚、头能容身（y+1、y+2），起跳空间（当前格头顶上方）由调用方查
     */
    private static void stair(BlockGrid g, NavParams p, Style st, int y, int nx, int nz, Sink out) {
        if (!placeable(g.cell(nx, y - 1, nz)) || !placeable(g.cell(nx, y, nz))) return;
        if (!body(g, nx, y + 1, nz)) return;
        out.edge(nx, y + 1, nz, SNEAK + JUMP_UP + 2 * PLACE + 2 * material(g, p, st) * st.climb(), Kind.STAIR,
                new long[]{pack(nx, y - 1, nz), pack(nx, y, nz)});
    }

    /** 挖开平走时挡住身体扫掠的格（BlockGrid.sweepBlockers）：每格 ≤ maxBreakTicks、不是危险格才有这条边，代价同挖开 */
    private static void sweepDig(BlockGrid g, NavParams p, Style st, Pose pose, int x, int y, int z, int nx, int nz, double flat, Sink out) {
        long[] b = g.sweepBlockers(x, y, z, nx, nz);
        if (b == null || b.length == 0) return;
        for (long e : b) {
            int bx = unpackX(e), by = unpackY(e), bz = unpackZ(e);
            if (Cell.hazard(g.cell(bx, by, bz)) || pose.ticks(g, bx, by, bz) > p.maxBreakTicks()) return;
        }
        out.edge(nx, y, nz, flat + cost(g, p, st, pose, b), Kind.BREAK, b);
    }

    /** 挖的时候的姿态：afloat = 脚不着地，submerged = 眼睛在水里（BlockGrid.breakTicks 的两个参数） */
    record Pose(boolean afloat, boolean submerged) {
        static final Pose GROUND = new Pose(false, false);

        int ticks(BlockGrid g, int x, int y, int z) {
            if (g.digFailed(pack(x, y, z))) return BlockGrid.NO_BREAK;
            return g.breakTicks(x, y, z, afloat, submerged);
        }
    }

    /** 挖开：平走（目标格脚、头）或上 1 格（头顶上方、目标格脚、头）被挡住，挡住的每格都 ≤ maxBreakTicks */
    private static void dig(BlockGrid g, NavParams p, Style st, Pose pose, int x, int y, int z, int nx, int nz, Sink out) {
        for (int up = 0; up <= 1; up++) {
            long[] e = digCells(g, p, pose, x, y, z, nx, nz, up == 1);
            if (e != null && e.length > 0) out.edge(nx, y + up, nz, (up == 1 ? Math.max(SPRINT, JUMP_UP) + embedded(g, e, nx - x, nz - z) : SPRINT)
                    + cost(g, p, st, pose, e), Kind.BREAK, e);
        }
    }

    /** B14 挖开平走 + 下落（NAVIGATION §8.2） */
    private static void digDrop(BlockGrid g, NavParams p, Style st, Pose pose, int y, int nx, int nz, Sink out) {
        long[] e = digDropCells(g, p, pose, y, nx, nz);
        int k = e == null ? 0 : dropAfterDig(g, p, nx, y, nz, e);
        if (k > 0) out.edge(nx, y - k, nz, SPRINT + cost(g, p, st, pose, e) + fallTicks(k), Kind.BREAK, e);
    }

    /** B14：(nx, nz) 脚下不是地面时要挖开的脚、头格（上面先挖）；脚下是地面、两格都空、或有一格挡路又挖不动返回 null */
    static long[] digDropCells(BlockGrid g, NavParams p, Pose pose, int y, int nx, int nz) {
        if (Cell.floor(g.cell(nx, y - 1, nz))) return null;
        long[] e = clear(g, p, pose, new int[][]{{nx, y + 1, nz}, {nx, y, nz}});
        return e == null || e.length == 0 ? null : e;
    }

    /**
     * 埋着挖（F2，docs/research/replay_city_hill_1120.md §2.2，作者 11-20「阶梯式挖穿山……把两格 / 三格高差搭到一个高差更合理」）：
     * 往上挖的一步里，挖掉的格沿前进方向再往前一格还是实心 = 在山体里凿台阶，不是削掉一个台沿 / 一堵薄墙。每块另加 EMBED_DIG。
     * 只看挖掉的格前面一格，每块一次网格读取；砍网不算。平挖只在目标还在上方时算（PathSearch.relax：往山里横着掏洞再往上挖），
     * 同高的穿墙、挖门洞不加（作者 11-08「绕路远时便宜的挖路要能赢」照旧）
     */
    static double embedded(BlockGrid g, long[] cut, int dx, int dz) {
        double c = 0;
        for (long e : cut) {
            int x = unpackX(e), y = unpackY(e), z = unpackZ(e);
            if (!Cell.has(g.cell(x, y, z), Cell.WEB) && Cell.has(g.cell(x + dx, y, z + dz), Cell.SOLID)) c += EMBED_DIG;
        }
        return c;
    }

    /**
     * 埋着挖每块另加的代价（tick），AI 助手 11-20 初值，待 O11 拟合（E_dig 区分「削台沿」与「埋着挖」）。不乘每兵 digVsDetour：
     * 改地形搜索启发 × 13.5，挖上 1 格的节点比垫一块的节点水平近 1 格（启发少 ≈ 48），2–3 格高差要先展开垫的那条，须
     * 9 + 破坏 tick + 20 × digVsDetour + EMBED_DIG − 48 > 19 + 60 × blockSaving × climbBias。乘 digVsDetour 时 0.55 的兵照挖（GameTest AC-HILL-2）；
     * 不乘、取 200 时，挖泥 15 tick、digVsDetour 0.3 也要 blockSaving × climbBias > 2.7 才挖（按两项对数正态 σ 0.4 / 0.35 约 3% 的兵）。
     * 代价是在别处一块埋着挖 ≈ 绕 55 格疾跑。-Dplayerecho.embedDig=0 回到原样（A/B）
     */
    static final double EMBED_DIG = Double.parseDouble(SwitchRegistry.property("playerecho.embedDig", "200"));

    /**
     * 从 (x, y, z) 进相邻列 (nx, nz) 要挖开的格：up = false 平走（目标格脚下要有地面，不挖脚下；挖目标格头、脚），up = true 上 1 格
     * （目标格要是地面；挖自己头顶上方、目标格头顶上方、目标格头）。不成立或有一格既挡路又挖不动返回 null，不用挖返回空数组
     */
    static long[] digCells(BlockGrid g, NavParams p, Pose pose, int x, int y, int z, int nx, int nz, boolean up) {
        if (!up) return Cell.floor(g.cell(nx, y - 1, nz)) ? clear(g, p, pose, new int[][]{{nx, y + 1, nz}, {nx, y, nz}}) : null;
        return Cell.floor(g.cell(nx, y, nz)) ? clear(g, p, pose, new int[][]{{x, y + 2, z}, {nx, y + 2, nz}, {nx, y + 1, nz}}) : null;
    }

    /** 按顺序列出要挖的格（上面的先挖）；有一格既挡路又挖不动就返回 null。cells 的最后一格是脚格，其余是头格 */
    private static long[] clear(BlockGrid g, NavParams p, Pose pose, int[][] cells) {
        long[] out = new long[cells.length];
        int n = 0;
        for (int i = 0; i < cells.length; i++) {
            int[] c = cells[i];
            int cell = g.cell(c[0], c[1], c[2]);
            boolean ok = i == cells.length - 1 ? Cell.feet(cell) && !Cell.has(cell, Cell.LOW) : Cell.head(cell);
            if (ok) continue;
            if (Cell.hazard(cell) || pose.ticks(g, c[0], c[1], c[2]) > p.maxBreakTicks()) return null;
            out[n++] = pack(c[0], c[1], c[2]);
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * 挖开 edits 的代价（A，11-08 作者）：每块 = 实际会用的那件工具的原版破坏 tick（BlockGrid.breakTicks：背包里最快的、快捷栏外的另加取物时长）
     * + 每块的固定开销 breakPenalty（tick，pursue.json；6 = 原版每挖完一块的 5 tick 挖掘冷却 + 1 tick 把准星挪到下一块）× 每兵 digVsDetour。
     * 原来是固定 + 100 × digVsDetour，好镐挖石头（2 tick）也按 102 tick（≈ 绕 29 格）算
     */
    static double cost(BlockGrid g, NavParams p, Style st, Pose pose, long[] edits) {
        double c = 0;
        for (long e : edits) c += pose.ticks(g, unpackX(e), unpackY(e), unpackZ(e)) + p.breakPenalty() * st.dig();
        return c;
    }
}
