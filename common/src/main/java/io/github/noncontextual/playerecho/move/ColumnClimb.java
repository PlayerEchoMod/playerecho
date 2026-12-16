package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbColumns;
import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 爬回去（docs/design/climb_back.md）：跟随首领、首领比脚高 maxFall 以上、能放块时，一段攀爬按一个整体做——
 * PROBE 先找一次只走路的路（已有的楼梯 / 梯子走得上去、又不比垫上去慢太多就照它走；有时限）；找不到就按身上的块数选一根柱子列（ClimbColumns，选一次、按列认领），
 * 块不够 / 没有一根能用的列 = 做不到（WAIT：走到台下站着等，告诉首领一次，会飞的试飞）；块数够的列都被占着 = 排队（WAIT，隔一阵再选）；
 * APPROACH 走到列脚下；ASCEND 从脚下一块一块垫到台面高度（垫出来的高度就是进展，停住了在自己的柱子上接着垫，不弃柱）；TOP 站上柱顶后交回普通跟随，平走上台面。
 * 不做搜索循环：决定只在进这一段、走不上去、列作废时各做一次。每兵每 tick 只比几个数，选列时每次最多新核 ClimbColumns.VALIDATE_MAX 根
 */
public final class ColumnClimb {
    /** 对照（A/B）：-Dplayerecho.columnClimb=false 回到旧的做法（跟随往高处去也走 N4 名额 + 第二阶段搜索的回退链） */
    public static final boolean ON = !"false".equals(SwitchRegistry.property("playerecho.columnClimb"));
    /**
     * 走向列脚 / 等候点这么多 tick 没走近：这根作废重选；垫柱这么多 tick 没升高：在原柱上重来一遍 / 判头顶被挡。
     * ASCEND_STALL 要小于跟随技能的停滞看门狗（100 tick 没推进硬结束）：先由这里判明白，等头顶让开才算故意等（垫柱间歇最多 8 tick）
     */
    public static final int APPROACH_STALL = 200, ASCEND_STALL = 80;
    /** 做不到时隔多久重看一次（块多了、首领挪远了、有能用的列了）；列都被占着排队时隔多久再选 */
    static final int WAIT_RECHECK = 200, QUEUE_RECHECK = 40;
    /**
     * PROBE 的时限：只走路的搜索这么多 tick 还没给出走得上去的路就去选列；找到了路，按路的耗时 × PROBE_ROUTE_K + PROBE_ROUTE_SLACK 走，
     * 期间脚高又升了就再给 PROBE_RISE_GRACE tick（在爬楼梯）。走不通的路（排着队的窄梯、借来的路）不会让兵一直留在 PROBE（复核 F7）
     */
    static final int PROBE_SEARCH = 200, PROBE_ROUTE_SLACK = 60, PROBE_RISE_GRACE = 100;
    static final double PROBE_ROUTE_K = 2;
    /** 等候点比列脚往台外多站几格（不挡别人的列）；首领离等候点这么远就重选等候点 */
    static final int WAIT_OUT = 2;
    static final double WAIT_ARRIVE = 1.2, WAIT_REPICK = 24, WAIT_DRIFT = 2.5;
    /** 碰撞箱半宽 0.3 + 半格：身体中心离列中心在这之内，脚下还压着柱子 */
    static final double ON_COLUMN = 0.8;
    /** 一段攀爬里最多试几根列（只数没垫起来的：走不到列脚、在列脚下被挤开） */
    static final int MAX_COLUMNS = 4;

    /** YIELD = 头顶被队友块压住、交回普通寻路（挖 / 换列）这一段，WAIT_RECHECK 后重开（BF1129 #2b） */
    public enum Phase { IDLE, PROBE, CHOOSE, APPROACH, ASCEND, TOP, WAIT, YIELD }

    /** 给寻路的指令：OFF = 不归这里管（照旧）；PROBE = 只走路的搜索、走不上去不跑回退链；GO = 去 dest（精确站位，不接足迹）；HOLD = 原地站着等 */
    public enum Mode { OFF, PROBE, GO, HOLD }

    public record Directive(Mode mode, Vec3 dest) {
        static final Directive OFF = new Directive(Mode.OFF, null);
        static final Directive HOLD = new Directive(Mode.HOLD, null);
    }

    private final PlanState plan;
    private Phase phase = Phase.IDLE;
    private ClimbColumns.Column col;
    private Path pillar;
    private final HashSet<Long> bad = new HashSet<>();
    private int tried, progressAt, recheckAt, waitBlocks, probeUntil, probeBestY, rise;
    /**
     * 站着等（做不到 / 排队）时下一次重跑只走路搜索的 tick：选列的重看只换列，不会再试走路，开段时没找到（或因 recentMiss 跳过）的步行出路就永远不试（作者 11-20 录像 R95：
     * 峡谷底有 19 步的步行出路，站了 589 tick）。每 WAIT_RECHECK tick 一次只走路搜索，同开段时的 PROBE 一样走寻路额度，不扫方块
     */
    private int probeAgainAt;
    /** 这次 PROBE 是站着等时的重跑：没找到路就照原样回去等（同一等候点、同一排队状态），不重选列、不挪等候点 */
    private boolean reprobe, holdWas, queuedWas;
    private double best, horiz;
    private boolean canPillar, routeOk, blockedAbove;
    private Vec3 waitAt;
    private Object site;
    private String world;
    private UUID me;
    /** 走只走路的搜索没找到完整的路（resolve 告诉这里），或找到的路不值得走 */
    private boolean walkMissed;
    /** GameTest / 诊断：选上列、做不到、垫到顶、列作废、在原柱上重来的次数（各本兵累计） */
    public int chosen, infeasible, tops, abandoned, retries;
    /** 做不到时差几块（0 = 没有能用的列）；最近一次列作废的阶段、原因与当时垫到第几格；诊断 */
    int shortBy;
    String lastAbandon = "-", why = "-";

    public ColumnClimb(PlanState plan) {
        this.plan = plan;
    }

    public Phase phase() {
        return phase;
    }

    /** 在自己的柱子上往上垫：寻路不另起搜索（柱子路就是这一段的计划） */
    public boolean ascending() {
        return phase == Phase.ASCEND;
    }

    /** 选上的列（GameTest：同时在垫的两根列不挨着）；没有为 null */
    public ClimbColumns.Column column() {
        return col;
    }

    /** 在执行一段攀爬（走向列脚、垫柱、排队等列）或在走去等候点：命令层不按「走不近」收工，跟随技能算有推进 */
    boolean active() {
        return phase == Phase.APPROACH || phase == Phase.ASCEND || phase == Phase.CHOOSE || phase == Phase.WAIT && (queued || waitAt != null && !holding);
    }

    /** 在台下站着等（做不到 / 排队等列） */
    public boolean holding() {
        return phase == Phase.WAIT && holding;
    }

    /**
     * 站着等是做不到（报「到不了」），不是排队。做不到以后隔一阵重看（CHOOSE，可能核几 tick）时照旧算做不到，直到真选上一根列：
     * 否则重看那几 tick 里「到不了」掉下去，宿主把还没发出去的提示撤掉，回来时又按同一处丢失不再报（11-15 ac_climb_water 8 名只报了 5 名）
     */
    boolean unreachable() {
        return stuck && (phase == Phase.WAIT && holding || phase == Phase.CHOOSE || phase == Phase.PROBE);
    }

    /** 站着等时重跑的只走路搜索还没给出值得走的路：寻路边搜边站着（不按直线先走：没找到就回原处等，ac_climb_short 改后 9 名来回挪） */
    boolean reprobing() {
        return phase == Phase.PROBE && reprobe && !routeOk;
    }

    /** 排队等列（块数够的列都被别人挨着占着） */
    public boolean queued() {
        return phase == Phase.WAIT && queued;
    }

    /**
     * 这一段故意不挪腿：PROBE（有时限）、选列没核完（下一 tick 接着核）、在台下站着等 / 排队、在自己的柱子上等头顶让开。
     * 推进契约只认这些（每样都有出口），不认寻路器别的「没路原地等」（复核 F3：那些等是真停滞，看门狗照报）
     */
    public boolean deliberate() {
        return phase == Phase.PROBE || phase == Phase.CHOOSE || phase == Phase.WAIT && (holding || queued) || phase == Phase.ASCEND && blockedAbove;
    }

    private boolean holding, queued, stuck;

    public String debug() {
        return phase + (col == null ? "" : " col=" + col.x() + "," + col.baseY() + "->" + col.topY() + "," + col.z()) + (phase == Phase.WAIT ? " " + why + " short=" + shortBy : "")
                + " chosen=" + chosen + " bad=" + abandoned + (abandoned > 0 ? " last=" + lastAbandon : "") + (retries > 0 ? " retry=" + retries : "");
    }

    /** 寻路告诉这里：PROBE 的只走路搜索没找到完整的路 */
    public void walkMissed() {
        walkMissed = true;
    }

    /**
     * PROBE 的只走路搜索找到了完整的路（已有的楼梯 / 梯子），耗时 ticks：值得走（垫不了，或不比垫上去慢太多）就照走、开始计时，返回 true；
     * 不值得走按没找到算（去选列）
     */
    boolean walkFound(double ticks, int now) {
        if (!ClimbColumns.walkWorth(ticks, horiz, rise, canPillar)) {
            NavProf.note("nav:column:probe:tooLong");
            walkMissed = true;
            return false;
        }
        if (site != null) ClimbSlots.COLUMNS.walkFound(site);
        stuck = false;
        // 第一次找到路才定时限：重找到同一条路（被挤偏、走完一段）不续期
        if (!routeOk) probeUntil = now + (int) (ticks * PROBE_ROUTE_K) + PROBE_ROUTE_SLACK;
        routeOk = true;
        return true;
    }

    public void reset() {
        if (me != null) ClimbSlots.COLUMNS.release(me);
        phase = Phase.IDLE;
        col = null;
        pillar = null;
        bad.clear();
        tried = 0;
        waitAt = null;
        holding = false;
        queued = false;
        walkMissed = false;
        routeOk = false;
        blockedAbove = false;
        stuck = false;
        probeAgainAt = 0;
        reprobe = false;
    }

    /**
     * 每次 moveTo：scope = 跟随首领（含搭上首领旁边那格）、不追打、许改地形、没在飞、知道首领在哪（首领格或足迹）；place = 许放块；trail / leaderCell = 首领的足迹与此刻站的格。
     * grid 只在要选列时才建
     */
    public Directive drive(ServerPlayer p, Vec3 dest, boolean scope, boolean place, LeaderTrail trail, BlockPos leaderCell, int maxFall,
                           boolean groundPathFailed, Supplier<McBlockGrid> grid, int now) {
        me = p.getUUID();
        int fy = Mth.floor(p.getY() + 0.01), fx = Mth.floor(p.getX()), fz = Mth.floor(p.getZ());
        double height = dest.y - p.getY();
        boolean shallow = phase == Phase.IDLE ? place && groundPathFailed && height <= maxFall : rise <= maxFall;
        double minRise = shallow ? StepExecutor.JUMP_APEX : maxFall;
        int minColumnRise = (int) minRise;
        // 还在自己的柱子上：碰撞箱还压着柱子那一列（垫柱起跳时身体会漂出格中心一点，按脚下格算会误判成被挤下去）
        boolean onCol = col != null && Math.abs(p.getX() - (col.x() + 0.5)) < ON_COLUMN && Math.abs(p.getZ() - (col.z() + 0.5)) < ON_COLUMN;
        // ring 2：站上柱顶后搭过去的那一格（列的最后一步）
        boolean onBridge = col != null && col.ring() > 1 && fy >= col.topY() && Math.abs(p.getX() - (col.bx() + 0.5)) < ON_COLUMN && Math.abs(p.getZ() - (col.bz() + 0.5)) < ON_COLUMN;
        // 走向列脚、垫柱中：一直做到柱顶（最后 maxFall 格不交给普通搜索——那条搜索会先试跳下、再试别的列），除非首领下到了柱顶以下
        boolean committed = (phase == Phase.APPROACH || phase == Phase.ASCEND) && col != null && dest.y >= col.topY() - maxFall;
        if (!scope || height <= minRise && !committed) {
            // 站上柱顶以后还在柱子上：认领留着（旁边的人别贴着它垫），走上台面就放
            if (phase == Phase.TOP && onCol && scope) {
                ClimbSlots.COLUMNS.claim(world, me, col.x(), col.z(), now);
                return Directive.OFF;
            }
            if (phase != Phase.IDLE) reset();
            return Directive.OFF;
        }
        // 泡在深水里不归这里管（出水那一支管，上了岸再开）：半空开的一段（掉下来、跳下去）落进水里就放掉。
        // 只在开段时看不够：出水那一 tick 没接管（刚找过没出口、手上有条去列脚的完整路）时兵照着去列脚的路游（11-15 合并后 canal_far：顺台阶方向游了 200 tick，
        // 没走近列脚作废，换一根列又游回原处垫柱）
        if (phase != Phase.IDLE && p.isInWater() && SwimControl.deep(grid.get(), p)) {
            NavProf.note("nav:column:water");
            reset();
            plan.invalidate(PlanState.Reason.DISENGAGE);
            return Directive.OFF;
        }
        if (phase == Phase.IDLE) {
            // 水里不开一段（水里归游泳那一支管；上了岸再开）：上了岸 = 脚踩着地、不碰水。在半空（落水途中、刚从水里蹦出来的那几 tick）不开
            if (p.isInWater() || !p.onGround()) return Directive.OFF;
            site = trail != null ? trail : leaderCell;
            world = WorldScope.id(p);
            startProbe(p, dest, place, fy, now);
            // 同一首领下别人刚从附近试过走不上去：不再各自试一遍（站着等时照样隔 WAIT_RECHECK 自己试一次，见 waitTick）
            if (shallow || site != null && ClimbSlots.COLUMNS.recentMiss(site, fx, fy, fz, now)) walkMissed = true;
            else return new Directive(Mode.PROBE, dest);
        }
        if (phase == Phase.YIELD) {
            if (now < recheckAt) return Directive.OFF;
            reset();
            return Directive.OFF;
        }
        if (phase == Phase.TOP) {
            // 首领又上了更高处（比柱顶高出 maxFall 以上）：从台面重新开一段
            reset();
            return Directive.OFF;
        }
        if (phase == Phase.PROBE) {
            // 照着走得上去的路在爬（脚高又升了，含借来的路）：时限往后挪
            if (fy > probeBestY) {
                probeBestY = fy;
                probeUntil = Math.max(probeUntil, now + PROBE_RISE_GRACE);
            }
            if (!walkMissed && now >= probeUntil) {
                NavProf.note(routeOk ? "nav:column:probe:routeTimeout" : "nav:column:probe:searchTimeout");
                walkMissed = true;
            }
            if (!walkMissed) return new Directive(Mode.PROBE, dest);
            if (reprobe) {
                reprobe = false;
                if (!routeOk && waitAt != null) {
                    phase = Phase.WAIT;
                    holding = holdWas;
                    queued = queuedWas;
                    probeAgainAt = now + WAIT_RECHECK;
                    return holding ? Directive.HOLD : new Directive(Mode.GO, waitAt);
                }
            }
            if (site != null && !routeOk) ClimbSlots.COLUMNS.miss(site, fx, fy, fz, now);
            // 不许放块（首领关了放方块）：垫不上去，同块不够
            if (!place) return infeasible(p, null, 0, false, "noPlace", now);
            phase = Phase.CHOOSE;
        }
        // 首领中途关了放方块：还没垫上去的这一段做不到（已经站上柱顶的交回普通跟随）
        if (!place && (phase == Phase.CHOOSE || phase == Phase.APPROACH || phase == Phase.ASCEND)) return infeasible(p, null, 0, false, "noPlace", now);
        if (phase == Phase.CHOOSE) return choose(p, dest, trail, leaderCell, fy, minColumnRise, grid, now);
        if (phase == Phase.WAIT) return waitTick(p, dest, trail, leaderCell, place, fy, minColumnRise, grid, now);
        ClimbSlots.COLUMNS.claim(world, me, col.x(), col.z(), now);
        if (phase == Phase.APPROACH) {
            if (fx == col.x() && fz == col.z() && fy >= col.baseY() && fy < col.topY() && p.onGround()) {
                phase = Phase.ASCEND;
                progressAt = now;
                best = fy;
                pillar = null;
                blockedAbove = false;
                plan.invalidate(PlanState.Reason.DISENGAGE);
                NavProf.note("nav:column:ascend");
            } else {
                double d = Math.hypot(col.x() + 0.5 - p.getX(), col.z() + 0.5 - p.getZ()) + Math.abs(fy - col.baseY());
                if (d < best - 0.5) {
                    best = d;
                    progressAt = now;
                }
                // 走不到列脚（没路，或 APPROACH_STALL tick 没走近）：这根列作废
                if (plan.waitingNoPath(now) || now - progressAt >= APPROACH_STALL) return abandon(p, dest, trail, leaderCell, fy, minColumnRise, grid, now, plan.waitingNoPath(now) ? "noPath" : "stall");
                return new Directive(Mode.GO, new Vec3(col.x() + 0.5, col.baseY(), col.z() + 0.5));
            }
        }
        // ASCEND
        if (!onCol && !onBridge) {
            // 被挤下了自己的柱子：这根列已经垫了一截、站不上去了，换一根（掉回地面后从那里选）
            return abandon(p, dest, trail, leaderCell, fy, minColumnRise, grid, now, "offColumn");
        }
        // 到顶：ring 1 站上柱顶；ring 2 站上搭过去的那一格（挨着台面）
        if (fy >= col.topY() && p.onGround() && (col.ring() < 2 || fx == col.bx() && fz == col.bz())) {
            phase = Phase.TOP;
            tops++;
            NavProf.note("nav:column:top");
            plan.invalidate(PlanState.Reason.DISENGAGE);
            return Directive.OFF;
        }
        if (fy > best) {
            best = fy;
            progressAt = now;
            blockedAbove = false;
        }
        if (now - progressAt >= ASCEND_STALL && p.onGround()) {
            // 垫柱停住了，人还在自己的柱子上：不弃柱（弃了只能从半空选地面上的列，走不下去，最后站在孤柱顶上等——复核 F6）。
            // 往上还垫得上去就从脚下这一格重来；头顶被挡着（别人搭过来的块、掉下来的东西）就站在柱顶等它让开，隔 ASCEND_STALL 再看
            progressAt = now;
            pillar = null;
            retries++;
            blockedAbove = fy < col.topY() && !ClimbColumns.clearAbove(grid.get(), col.x(), fy, col.z(), col.topY());
            NavProf.note(blockedAbove ? "nav:column:ascend:blocked" : "nav:column:ascend:retry");
            if (InputSession.debug) ModLog.LOG.info("[nav] {} column {},{} stalled at {} (top {}): {}", p.getName().getString(), col.x(), col.z(), fy, col.topY(), blockedAbove ? "blocked above, wait" : "retry");
            plan.invalidate(PlanState.Reason.DISENGAGE);
        }
        if (blockedAbove && allyAbove(p, fy)) return yieldToSearch(p, fy, now);
        if (blockedAbove) return Directive.HOLD;
        // 垫出来的高度留着：手上没有这根柱子的路（被看门狗丢了、刚到列脚、刚重来）就从脚下这一格接着垫
        if (p.onGround() && onCol && (plan.follow.path() == null || plan.follow.path() != pillar)) {
            pillar = ClimbColumns.pillar(col, fy);
            PathSearch.Goal top = new PathSearch.Goal(col.bx(), col.topY(), col.bz(), 2);
            plan.adopt(pillar, PlanState.Source.COLUMN, top, top, now);
        }
        return new Directive(Mode.GO, new Vec3(col.bx() + 0.5, col.topY(), col.bz() + 0.5));
    }

    /** 柱子这一列脚上方到柱顶头格之间有别的兵放的块（AllyBlocks 记着的） */
    private boolean allyAbove(ServerPlayer p, int fy) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = fy + 1; y <= col.topY() + 1; y++)
            if (AllyBlocks.byOther(p, m.set(col.x(), y, col.z()))) return true;
        return false;
    }

    /** BF1129 #2b：头顶被队友块压住不再一直等，这根列作废，交回普通寻路（带挖 / 换列），WAIT_RECHECK 后重开一段 */
    private Directive yieldToSearch(ServerPlayer p, int fy, int now) {
        NavProf.note("nav:column:ascend:allyAbove");
        if (InputSession.debug) ModLog.LOG.info("[nav] {} column {},{} ally block above {} (top {}): hand back to search", p.getName().getString(), col.x(), col.z(), fy, col.topY());
        bad.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(col.x(), col.z()));
        ClimbSlots.COLUMNS.release(me);
        col = null;
        pillar = null;
        blockedAbove = false;
        phase = Phase.YIELD;
        recheckAt = now + WAIT_RECHECK;
        plan.invalidate(PlanState.Reason.DISENGAGE);
        return Directive.OFF;
    }

    private void startProbe(ServerPlayer p, Vec3 dest, boolean place, int fy, int now) {
        // BF1130（docs/design/climb_back.md §2）
        if (plan.follow.path() != null || plan.search != null) {
            NavProf.note("nav:column:dropPriorPlan");
            plan.invalidate(PlanState.Reason.DISENGAGE);
            plan.brokenAt = now;
        }
        walkMissed = false;
        routeOk = false;
        phase = Phase.PROBE;
        rise = (int) Math.ceil(dest.y - p.getY());
        horiz = Math.hypot(dest.x - p.getX(), dest.z - p.getZ());
        canPillar = place && io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p) >= rise;
        probeUntil = now + PROBE_SEARCH;
        probeBestY = fy;
    }

    /** 列作废（走不到列脚、被挤下柱子）：这根这一段不再选，从此刻的位置重选；试满 MAX_COLUMNS 根 = 做不到 */
    private Directive abandon(ServerPlayer p, Vec3 dest, LeaderTrail trail, BlockPos leaderCell, int fy, int minRise, Supplier<McBlockGrid> grid, int now, String why) {
        abandoned++;
        lastAbandon = phase + ":" + why + "@" + (fy - col.baseY()) + "/" + col.need();
        NavProf.note("nav:column:abandon:" + phase + ":" + why);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} column {},{} abandoned {}", p.getName().getString(), col.x(), col.z(), lastAbandon);
        bad.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(col.x(), col.z()));
        ClimbSlots.COLUMNS.release(me);
        col = null;
        pillar = null;
        plan.invalidate(PlanState.Reason.DISENGAGE);
        if (tried >= MAX_COLUMNS) return infeasible(p, null, 0, false, "tried", now);
        phase = Phase.CHOOSE;
        return choose(p, dest, trail, leaderCell, fy, minRise, grid, now);
    }

    /** BF1129 #2a：列顶 ty..ty+2 有一格在别的兵计划要搭的桥上的候选不选（Reservations BRIDGE_PLAN，按换路事件写） */
    private long[] withoutBridgeTops(long[] cands) {
        var r = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
        if (!r.anyBridgePlan(world)) return cands;
        long[] out = new long[cands.length];
        int n = 0;
        for (long c : cands) {
            int x = Moves.unpackX(c), ty = Moves.unpackY(c), z = Moves.unpackZ(c);
            boolean hit = false;
            for (int dy = 0; dy <= 2 && !hit; dy++) hit = r.bridgePlannedByOther(world, x, ty + dy, z, me);
            if (!hit) out[n++] = c;
        }
        if (n < cands.length) NavProf.note("nav:column:bridgePlanSkip");
        return n == cands.length ? cands : java.util.Arrays.copyOf(out, n);
    }

    private Directive choose(ServerPlayer p, Vec3 dest, LeaderTrail trail, BlockPos leaderCell, int fy, int minRise, Supplier<McBlockGrid> grid, int now) {
        McBlockGrid g = grid.get();
        long lc = leaderCell == null ? Long.MIN_VALUE : Moves.pack(leaderCell.getX(), leaderCell.getY(), leaderCell.getZ());
        long dc = Moves.pack(Mth.floor(dest.x), Mth.floor(dest.y + 0.01), Mth.floor(dest.z));
        Object key = site == null ? me : site;
        long[] cands = withoutBridgeTops(ClimbSlots.COLUMNS.candidates(g, key, trail, lc, dc, now));
        int blocks = io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p);
        ClimbColumns.Choice c = ClimbSlots.COLUMNS.choose(g, key, world, me, cands, p.getX(), fy, p.getZ(), minRise, blocks, bad::contains, now);
        switch (c.status()) {
            // 这次新核的列用满了：站着，下一 tick 接着核（核过的按首领记着，不重核）
            case PENDING -> {
                phase = Phase.CHOOSE;
                return Directive.HOLD;
            }
            case BUSY -> {
                return infeasible(p, c.nearest(), 0, true, "queued", now);
            }
            case SHORT -> {
                return infeasible(p, c.nearest(), c.shortBy(), false, "blocks", now);
            }
            // 台面旁边一根能用的列都没有（列过水、碰到不能放块的格、没有台面）：做不到，报首领、会飞的试飞——不当排队（复核 F1：原来按排队，兵站到首领走远都没人知道）
            case NONE -> {
                return infeasible(p, null, 0, false, "noColumn", now);
            }
            case FOUND -> {}
        }
        stuck = false;
        col = c.column();
        tried++;
        chosen++;
        phase = Phase.APPROACH;
        best = Double.POSITIVE_INFINITY;
        progressAt = now;
        plan.invalidate(PlanState.Reason.DISENGAGE);
        NavProf.note("nav:column:chosen");
        if (InputSession.debug) ModLog.LOG.info("[nav] {} column {},{} base {} top {} (need {}, blocks {})", p.getName().getString(), col.x(), col.z(), col.baseY(), col.topY(),
                col.need(), blocks);
        return new Directive(Mode.GO, new Vec3(col.x() + 0.5, col.baseY(), col.z() + 0.5));
    }

    /**
     * 做不到（块不够 / 没有能用的列 / 列都试过了 / 不许放块）或排队（busy）：走到最近那根列的脚下、往台外让 WAIT_OUT 格站着等（不挡别人的列；没有列就原地），
     * 不来回走、不挖。做不到时寻路报「到不了」，宿主给首领发一次提示，会飞的试飞
     */
    private Directive infeasible(ServerPlayer p, ClimbColumns.Column near, int shortBy, boolean busy, String why, int now) {
        queued = busy;
        stuck = !busy;
        if (!busy) infeasible++;
        this.shortBy = shortBy;
        this.why = why;
        NavProf.note("nav:column:" + (busy ? "queued" : "infeasible:" + why));
        if (InputSession.debug) ModLog.LOG.info("[nav] {} climb {}: short {} blocks (have {})", p.getName().getString(), why, shortBy, io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p));
        phase = Phase.WAIT;
        col = null;
        pillar = null;
        ClimbSlots.COLUMNS.release(me);
        plan.invalidate(PlanState.Reason.DISENGAGE);
        waitAt = near == null ? p.position() : waitSpot(p, near);
        holding = p.position().distanceToSqr(waitAt.x, p.getY(), waitAt.z) <= WAIT_ARRIVE * WAIT_ARRIVE;
        recheckAt = now + (busy ? QUEUE_RECHECK : WAIT_RECHECK);
        // 排队每 QUEUE_RECHECK 重进这里：只在没有待跑的那次时定时，不往后推
        if (probeAgainAt <= now) probeAgainAt = now + WAIT_RECHECK;
        waitBlocks = io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p);
        progressAt = now;
        best = Double.POSITIVE_INFINITY;
        return holding ? Directive.HOLD : new Directive(Mode.GO, waitAt);
    }

    /** 列脚往台外 WAIT_OUT 格（列与它旁边台面格的反方向）那一列的地面；找不到就列脚本身 */
    private static Vec3 waitSpot(ServerPlayer p, ClimbColumns.Column c) {
        int ox = Integer.signum(c.x() - c.deckX()), oz = Integer.signum(c.z() - c.deckZ());
        int wx = c.x() + ox * WAIT_OUT, wz = c.z() + oz * WAIT_OUT;
        net.minecraft.world.level.Level w = p.level();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int y = c.baseY() + 2; y >= c.baseY() - 3; y--) {
            m.set(wx, y - 1, wz);
            if (w.getBlockState(m).getCollisionShape(w, m).isEmpty() || !w.getFluidState(m).isEmpty()) continue;
            m.set(wx, y, wz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty() || !w.getFluidState(m).isEmpty()) continue;
            m.set(wx, y + 1, wz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            return new Vec3(wx + 0.5, y, wz + 0.5);
        }
        return new Vec3(c.x() + 0.5, c.baseY(), c.z() + 0.5);
    }

    private Directive waitTick(ServerPlayer p, Vec3 dest, LeaderTrail trail, BlockPos leaderCell, boolean place, int fy, int minRise, Supplier<McBlockGrid> grid, int now) {
        // 隔 WAIT_RECHECK 重跑一次只走路搜索（不看 recentMiss）：找到值得走的路就离开等候照它走（walkFound），没找到照旧回到选列 / 等
        if (now >= probeAgainAt && p.onGround()) {
            NavProf.note("nav:column:wait:reprobe");
            reprobe = true;
            holdWas = holding;
            queuedWas = queued;
            holding = false;
            queued = false;
            startProbe(p, dest, place, fy, now);
            return new Directive(Mode.PROBE, dest);
        }
        // 隔一阵重看：排队的到点就看；做不到的看身上的块多了（捡到了）、首领走远了（等候点离首领太远）、原来没有能用的列（方块变了）。不许放块时不看（垫不了）
        boolean far = leaderCell != null && Math.hypot(leaderCell.getX() + 0.5 - waitAt.x, leaderCell.getZ() + 0.5 - waitAt.z) > WAIT_REPICK;
        if (place && now >= recheckAt && (queued || far || shortBy == 0 || io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p) > waitBlocks) && p.onGround()) {
            recheckAt = now + WAIT_RECHECK;
            bad.clear();
            tried = 0;
            Vec3 was = waitAt;
            Directive d = choose(p, dest, trail, leaderCell, fy, minRise, grid, now);
            // 还是做不到、等候点没变：照旧站着（不因重看起步）
            if (phase == Phase.WAIT && was != null && waitAt.distanceToSqr(was) < 4) {
                waitAt = was;
                holding = holdingWas(p);
                return holding ? Directive.HOLD : new Directive(Mode.GO, waitAt);
            }
            return d;
        }
        // 站着等时被挤开 / 闲逛走开了 WAIT_DRIFT 格以上：走回等候点
        if (holding && !queued && Math.hypot(waitAt.x - p.getX(), waitAt.z - p.getZ()) > WAIT_DRIFT) {
            holding = false;
            best = Double.POSITIVE_INFINITY;
            progressAt = now;
        }
        if (!holding) {
            double d = Math.hypot(waitAt.x - p.getX(), waitAt.z - p.getZ());
            if (d <= WAIT_ARRIVE && p.onGround()) holding = true;
            else {
                if (d < best - 0.5) {
                    best = d;
                    progressAt = now;
                }
                // 走不到等候点：就地等
                if (plan.waitingNoPath(now) || now - progressAt >= APPROACH_STALL) {
                    waitAt = p.position();
                    holding = true;
                }
            }
        }
        return holding ? Directive.HOLD : new Directive(Mode.GO, waitAt);
    }

    private boolean holdingWas(ServerPlayer p) {
        return Math.hypot(waitAt.x - p.getX(), waitAt.z - p.getZ()) <= WAIT_ARRIVE;
    }
}
