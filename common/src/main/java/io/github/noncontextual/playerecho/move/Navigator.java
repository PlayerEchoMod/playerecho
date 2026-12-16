package io.github.noncontextual.playerecho.move;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.InputHazard;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.LedgeGuard;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Prof;

import net.minecraft.world.entity.Entity;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.ClimbGeometry;
import io.github.noncontextual.playerecho.brain.control.route.ClimbSlotTable;
import io.github.noncontextual.playerecho.brain.control.nav.CombatNav;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Gait;
import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.RelayTiers;
import io.github.noncontextual.playerecho.brain.control.nav.Retarget;
import io.github.noncontextual.playerecho.brain.control.nav.Swim;
import io.github.noncontextual.playerecho.brain.control.nav.SwimSurface;
import io.github.noncontextual.playerecho.brain.control.nav.WaterExit;
import io.github.noncontextual.playerecho.brain.control.nav.WalkRejoin;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 每兵一份的走路调度（docs/NAVIGATION.md §3、§5、§6）：直线能走就照旧 walkTo；否则分 tick 跑 A*（第一阶段只走路，
 * 追打目标、开关开着且第一阶段失败才跑带挖 / 搭的第二阶段），把 PathFollow 的结果翻译成按键与 Survival 的挖 / 放；
 * 都找不到就报到不了（M0 GroundIntent），同一目的地 TTL 内不原地重试。
 */
public final class Navigator {
    public interface Trace {
        public boolean enabled();
        public void event(ServerPlayer player, int now, String event);
        public void start(ServerPlayer player, PathSearch search, String why, int x, int y, int z, int now, String context);
        public void end(ServerPlayer player, PathSearch search, int now);
        void snapshot(ServerPlayer player, int now, String navigation);
    }

    public static Trace trace = new Trace() {
        @Override public boolean enabled() { return false; }
        @Override public void event(ServerPlayer player, int now, String event) {}
        @Override public void start(ServerPlayer player, PathSearch search, String why, int x, int y, int z, int now, String context) {}
        @Override public void end(ServerPlayer player, PathSearch search, int now) {}
        @Override public void snapshot(ServerPlayer player, int now, String navigation) {}
    };

    public static void wireTrace(Trace observer) {
        trace = observer;
    }

    public interface Host {
        boolean digAllowed(ServerPlayer player);
        boolean placeAllowed(ServerPlayer player);
        boolean protectsBlock(ServerLevel world, BlockPos pos);
        boolean inFlight(ServerPlayer player);
        boolean enemyOf(ServerPlayer player, Entity other);
        Navigator navigatorOf(ServerPlayer player);
        Object coarseGroup(ServerPlayer player);
        String sharedFaction(ServerPlayer player);
        Integer heightReference(ServerPlayer player);
        RoadWork.Safety roadSafety(ServerPlayer player);

        default boolean terrainAllowed(ServerPlayer player) {
            return digAllowed(player) || placeAllowed(player);
        }
    }

    private final Host host;

    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NullTuning TUNE() {
        return NullTuning.get();
    }
    /** [nav] state 调试行：状态没变的只每 200 tick 打一行（TODO 4zal） */
    private static final Dbg.Gate STATE_LOG = Dbg.Gate.strict(200);
    /** [nav] state / gate 的限频（Dbg.Gate）：N = 100 tick（5 秒；行本来每 20 tick 一采样） */
    static final int NAV_EVERY = 100;
    private static final Dbg.Gate STATE_GATE = new Dbg.Gate(NAV_EVERY), GATE_LOG = new Dbg.Gate(NAV_EVERY);
    /** 本兵的通用失败记忆（atoms_framework §7.1，BotUnit 注入，与大脑同一份）；place / dig 原子失败时写（B 线） */
    public io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails;
    public static void clearSharedRoutes() { SharedRouting.clear(); }

    public int corridorHits() { return shared.corridorHits(); }

    public String exitDebug() { return waterExit.debug(); }

    public int sharedHits() { return shared.hits(); }

    /** 测试钩子（gametest mixin @Shadow 按名绑定）：共享路下次可借的 tick */
    int sharedRetryAt() { return shared.retryAt(); }

    private final int phase;
    /** 错相用的原始相位（directEvery 以外的周期：接足迹） */
    private final int rawPhase;
    /** 诊断：起过几次 A* 规划（续搜、第二阶段、侧路不另算）、接上足迹几次 */
    public int searches, trailJoins;
    /** 规划状态（PLAN，arch_split_0806 §2.4 第 3 步）：改路径只经 plan.adopt / plan.invalidate */
    public final PlanState plan = new PlanState();
    public final OffPathDiag offPath = new OffPathDiag();
    /** = plan.follow（同一对象，读路径用；gametest @Shadow 与反射按名绑定 follow） */
    private final PathFollow follow = plan.follow;
    private final RoadWork roadWork;
    private final WaterExitTakeover waterExit;
    /** R2 首领足迹（TrailFollow）：换路经 plan.adopt；释放垫柱认领、"想下去"作废、接上计数回到本类 */
    /** O11 M0 影子开关（MoveIntentShadow.ON 的本地别名） */
    private static final boolean MI_ON = io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON;
    /** O11 M0 地面决策（GroundIntent）：比价 / 直走卡住 / 没路的「选、守、记失败、报到不了」都归它；每兵一个，第一次 moveTo 时建 */
    final GroundIntent m0 = new GroundIntent();

    private final TrailFollow trails = new TrailFollow(plan, new TrailFollow.Host() {
        @Override
        public void releaseClaim(ServerPlayer p) {
            Navigator.this.releaseClaim(p);
        }

        @Override
        public void joined() {
            descendAt = Integer.MIN_VALUE;
            trailJoins++;
        }
    });
    /** 共享路 / 共享走廊（SharedRouting）：换路经 plan.adopt；侧路在不在跑、步态风格、释放认领与"想下去"回到本类 */
    private final SharedRouting shared;

    private SharedRouting createShared() {
        return new SharedRouting(plan, new SharedRouting.Host() {
            @Override
            public boolean bridging(int now) {
                return Navigator.this.bridging(now);
            }

            @Override
            public boolean sidePending() {
                return side.pending();
            }

            @Override
            public Moves.Style style() {
                return style;
            }

            @Override
            public void releaseClaim(ServerPlayer p) {
                Navigator.this.releaseClaim(p);
            }

            @Override
            public void adopted(ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, Path route, int now) {
                descendAfter(p, sx, sy, sz, want, route, now);
            }
        }, host, () -> atomFails);
    }
    private double directBest = Double.POSITIVE_INFINITY;
    /** 最近一次在做改地形动作（挖 / 搭 / 垫）的 tick：宿主的"目标够不着"计时把它当作进展 */
    private int editTick = Integer.MIN_VALUE / 2;
    /** 最近一次挖（路径上的挖步骤、卡住挖出）的 tick */
    private int mineTick = Integer.MIN_VALUE / 2;
    /** 直走段卡住判据（R4-2）：身体水平位移，目标半径内不计数 */
    private final io.github.noncontextual.playerecho.brain.control.nav.DirectStuck directStuck = new io.github.noncontextual.playerecho.brain.control.nav.DirectStuck();
    /** 路径做完后还没到站位、直线走不近（被扫掠带偏、直线被危险格拦住）：几 tick 没进展就按精确站位重找（AC-IDLE-16） */
    private int doneStall;
    private double doneBest = Double.POSITIVE_INFINITY;
    private boolean forceStrict;
    /** "想下去"（docs/DESCEND.md §3）最近一次置位的 tick 与当时的目的地 */
    private Vec3 descendGoal;
    int descendAt = Integer.MIN_VALUE;
    Vec3 lastDest;
    /** 跳下规则（docs/NAVIGATION.md §3.4）：宿主每 tick 给的紧急信号（a 低血逃跑且敌人在 6 格内、b 站在边上 20 tick 内挨过近战且对方还在触及内）、身上有没有能用的下高处做法 */
    private boolean emergencySignal, descendTool = true;
    private static final io.github.noncontextual.playerecho.brain.data.PerRegistry<com.google.gson.JsonObject> JUMP =
            new io.github.noncontextual.playerecho.brain.data.PerRegistry<>(r -> r.skill("descend").json.getAsJsonObject("jump"));
    private static final io.github.noncontextual.playerecho.brain.data.PerRegistry<io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule> RULE_NOW =
            new io.github.noncontextual.playerecho.brain.data.PerRegistry<>(r -> {
                var j = r.skill("descend").json.getAsJsonObject("jump");
                return new io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule(
                        j.get("damageFrac").getAsDouble(), j.get("emergencyHpAfter").getAsDouble(), j.get("emergencyHpAfterTotem").getAsDouble());
            });

    private static io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule rule() {
        return RULE_NOW.get();
    }

    private static int stuckTicks() {
        return JUMP.get().get("stuckTicks").getAsInt();
    }
    /** 每兵的改地形风格（habits.build，docs/research/baritone_notes.md §2）：放 / 爬 / 挖的罚分倍率、离边多远开始潜行、跳下规则的伤害上限 */
    private Moves.Style style = Moves.Style.NONE;
    private double sneakFrom = 0.8;
    private io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule rule = rule();

    /** 步态 / 追击输入（GAIT 块，arch_split_0806 §2.4 第 2 步） */
    private final GaitControl gaitCtl = new GaitControl();
    private boolean carrot;
    /** 本次 moveTo 是跟随首领（4o①：够不着首领时也可以垫 / 搭 / 挖）；editOk = 本 tick 允许第二阶段与带改地形的路径 */
    private boolean leaderTrip, editOk;
    private int terrainMask = -1;
    /** 跳坑起跳前朝向与起跳方向的最大偏差（度，babel_fixes_1105.md §1） */
    static final double LEAP_ALIGN = 15;
    private static final io.github.noncontextual.playerecho.brain.data.PerRegistry<Gait.Params> GAIT_NOW =
            new io.github.noncontextual.playerecho.brain.data.PerRegistry<>(r -> Gait.Params.parse(r.skill("gait").json));

    /** 步态参数（skills/gait.json），按注册表实例缓存 */
    public static Gait.Params gaitParams() {
        return GAIT_NOW.get();
    }

    /** phase：直走检查的错峰相位（BotUnit 传 Stagger 分配的相位） */
    /** 这一 tick 看路不需要精确朝向（compose 行军，design/compose_4w_design.md §7 第 2 条）：= 服务端 tick 时有效 */
    public int lookFreeAt = Integer.MIN_VALUE;
    /** 档 3：连跳腾空段也算（空中转头不改落点） */
    public boolean lookFreeAir;
    /** 看路不需要精确朝向要的直路长度与离目的地的距离（格） */
    static final double LOOK_FREE_RUN = 3;

    /** R6-8：看路许可要求当前朝向偏离路向不超过这么多度（与 AC-COMP-1 ③a 同阈值：再偏量化后就没有前进键） */
    static final double LOOK_FREE_DEV = 67.5;
    /**
     * 许可上一 tick 刚给过、且路向自身体最后一次对齐（偏离 ≤ LOOK_FREE_DEV）以来转动不超过这么多度时，偏离大也不收回：
     * 那是身体自己转开（R6-4 行军倒走），不是路转了（R6-8 的弩兵松手掉头、首领折返都是路向一下转过 20° 以上）。同 ComposeDrive.TURN_CANCEL
     */
    static final double LOOK_FREE_HOLD = 20;
    /** 身体最后一次对齐时的路向（度） */
    private double freeBearing;

    /**
     * compose 行军（AC-COMP-1）看路不需要精确朝向的判据，路径步骤与直走共用（fix-designs R5-6）：平走（不跳、不潜行、不往下走）、
     * 不在单列 / 窄处、前方直路 ≥ 3 格、在地上（档 3 连跳腾空段也算）、离目的地 > 3 格、当前朝向偏离路向 dev ≤ 67.5°（R6-8）
     */
    public static boolean marchLookFree(boolean flat, boolean narrow, double straight, boolean grounded, boolean airOk, double x, double z, Vec3 dest, double dev) {
        return flat && !narrow && straight >= LOOK_FREE_RUN && (grounded || airOk) && dest != null
                && Math.hypot(dest.x - x, dest.z - z) > LOOK_FREE_RUN && dev <= LOOK_FREE_DEV;
    }

    /** R6-8 的偏离不收回许可的情形（见 LOOK_FREE_HOLD）：上一 tick 给过许可、路向自对齐以来转动 ≤ 20° */
    public static boolean holdLookFree(boolean grantedLastTick, double bearing, double alignedBearing) {
        return grantedLastTick && Math.abs(Mth.wrapDegrees(bearing - alignedBearing)) <= LOOK_FREE_HOLD;
    }

    /** 本 tick 的看路许可（直走与路径步骤共用）：to = 本 tick 走向的点（看路朝向就是朝它），写 lookFreeAt */
    private void grantLookFree(boolean flat, boolean narrow, double straight, ServerPlayer p, Vec3 to, int now) {
        double bearing = Ballistics.yawTo(to.x - p.getX(), to.z - p.getZ());
        double dev = Math.abs(Mth.wrapDegrees(p.getYRot() - bearing));
        boolean hold = holdLookFree(lookFreeAt == now - 1, bearing, freeBearing);
        boolean ok = marchLookFree(flat, narrow, straight, p.onGround(), lookFreeAir, p.getX(), p.getZ(), lastDest, hold ? 0 : dev);
        if (ok && dev <= LOOK_FREE_DEV) freeBearing = bearing;
        lookFreeAt = ok ? now : Integer.MIN_VALUE;
    }

    public Navigator(int phase, Host host) {
        this.host = host;
        roadWork = new RoadWork(host);
        waterExit = new WaterExitTakeover(plan, host, swim, new WaterExitTakeover.Actions() {
            @Override
            public io.github.noncontextual.playerecho.brain.core.PlaceAtom placeAtom(BlockPos at, ServerPlayer p) {
                return Navigator.this.placeAtom(at, p);
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.AtomFailMemory digFailures() {
                return atomFails;
            }

            @Override
            public void swimTo(McBlockGrid grid, ServerPlayer p, Vec3 aim) {
                Navigator.this.swimTo(grid, p, aim);
            }

            @Override
            public void clearLook() {
                lookFreeAt = Integer.MIN_VALUE;
            }
        });
        shared = createShared();
        queue = createQueue();
        side = new SideRoute(plan, queue, host, () -> atomFails);
        steps = createSteps();
        webCutter = new WebCutter(now -> editTick = mineTick = now, host, () -> atomFails);
        unsticker = createUnsticker();
        plan.ground = m0;
        this.phase = Math.floorMod(phase, P().directEvery());
        this.rawPhase = phase;
    }

    public Navigator gait(Gait g) {
        gaitCtl.gait(g);
        return this;
    }

    public Gait gait() {
        return gaitCtl.gait();
    }

    /** 每兵改地形习惯：罚分倍率、搭路时离边多远开始潜行（格，下限 0.4 防摔）、跳下规则平时伤害上限的倍率 */
    public Navigator build(Moves.Style s, double sneakFrom, double fallRisk) {
        // 跳坑意愿在 Style 里（PathSearch 第一阶段也用：跳坑是走路类移动，不是改地形）
        style = s;
        this.sneakFrom = Math.max(0.4, sneakFrom);
        rule = new io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule(rule().frac() * fallRisk, rule().hpAfter(), rule().hpAfterTotem());
        return this;
    }

    public Moves.Style style() {
        return style;
    }

    /** 宿主每次 moveTo 前：追打目标时目标离我而去的速度（格 / tick，按看到的位置）与水平距离；不追打时不调 */
    public void chaseInput(double radialSpeed, double targetDist) {
        gaitCtl.chaseInput(radialSpeed, targetDist);
    }

    /** 宿主近战段每 tick：true = 这一 tick 不判追击留暴击（4i 超车途中，那一跳打不到，松疾跑只会掉速） */
    public void suppressCrit(boolean on) {
        gaitCtl.suppressCrit(on);
    }

    /** 宿主跟随首领（无目标）时每次 moveTo 前：看到的首领水平速度（格 / tick），步态按首领还要走的路程判近远（4f）；只管这一次 moveTo */
    public void travelInput(double leaderSpeed) {
        gaitCtl.travelInput(leaderSpeed);
    }

    /**
     * 宿主每次 moveTo 前：这一次的目的地是跟着我转的绕行点（4l 包围的圆弧中间点，离我一直约同样远），直线走时不按"没走近"判卡住；
     * 只管这一次 moveTo
     */
    public void carrot() {
        carrot = true;
    }

    /** 宿主跟随首领（无目标）时每次 moveTo 前：首领的足迹（R2，直线走不通时沿它走）；null = 首领不是在线玩家。只管这一次 moveTo */
    public void trail(LeaderTrail t) {
        trails.offer(t);
    }

    /**
     * 卡住兜底（D，作者 11-08，NAVIGATION §6）：在往目的地走（追打目标或按命令赶路）却找不到路 / 没有进展满每兵的延迟（habits build.stuckDigTicks，
     * 3–5 秒）就朝目的地挖开一步（Unstick.digToward）。锤兵交战中也做（第二阶段不改地形的那条规矩只管规划），「地形破坏」关着不做
     */
    private final io.github.noncontextual.playerecho.brain.control.nav.StuckWatch stuckWatch = new io.github.noncontextual.playerecho.brain.control.nav.StuckWatch(80);
    /** 宿主这一次 moveTo 允许卡住兜底（BotUnit.move：不在门边站位里、没被托管装备）；只管这一次 */
    private boolean stuckDigOk;
    /** 挖开一步走进去以后，给寻路这么多 tick 从新开的口找路，还没走开就接着挖 */
    public static final int STUCK_DIG_CHAIN = 20;
    /** 兜底上一步结束时的 editTick（W5-4）：卡住判据的「在改地形」不算这一步自己挖的 */
    private int stuckEdit = Integer.MIN_VALUE;
    /** 上一次规划追空中目标时投到兵那一层的终点（W5 P1-4）；没投影为 null */
    private PathSearch.Goal airAsked;

    /** 卡住兜底量进展、朝哪挖（W5 P1-4）：导航在追的点 = 空中目标的投影点，否则目的地 */
    public static Vec3 stuckAim(Vec3 dest, PathSearch.Goal airAsked) {
        return airAsked == null ? dest : new Vec3(airAsked.x() + 0.5, airAsked.y(), airAsked.z() + 0.5);
    }

    public Navigator stuckDigTicks(int ticks) {
        stuckWatch.delay(ticks);
        return this;
    }

    public int stuckDigTicks() {
        return stuckWatch.delay();
    }

    public void stuckDig(boolean ok) {
        stuckDigOk = ok;
    }

    /** 宿主跟随首领时每次 moveTo 前：这一次允许改地形（4o①，作者 10-27「难以抵达首领时搭路」）；只管这一次 moveTo */
    // replay_fix_1121 A4
    public boolean exactTrip() {
        leaderTrip(true, null, -1);
        return true;
    }

    public void leaderTrip(boolean exact, BlockPos leaderCell, int climbK) {
        leaderTrip = true;
        exactTrip = exact;
        this.leaderCell = leaderCell;
        this.climbK = climbK;
    }

    /**
     * 宿主把这一次的目的地换成了门边站位（end_campaign §2.6）：前面给的"搭上首领旁边那格"作废；drop = 连跟随首领的改地形许可也作废
     * （已在站立面上，走位不改地形）
     */
    public void retarget(boolean drop) {
        exactTrip = false;
        leaderCell = null;
        climbK = -1;
        if (drop) leaderTrip = false;
    }

    private boolean constructionInput;

    /** 仅新领的固定施工格弃旧活；普通精确跟随仍用原目标迟滞与调度。 */
    public void fixedConstructionGoal(BlockPos cell, int now) {
        constructionInput = true;
        if (plan.fixedGoal(new PathSearch.Goal(cell.getX(), cell.getY(), cell.getZ(), 0), now)) {
            NavBudget.cancel(budgetOwner);
            shared.stopWaiting();
            side.drop();
        }
    }

    /** 高度代价的范围：离返回门水平这么远内（格） */
    /** 窄桥上躲龙：龙离自己多近算（格）、龙过去后再站多久（tick） */
    static final double DRAGON_HOLD_R = 24;
    static final int DRAGON_HOLD_AFTER = 10;
    public static final boolean NO_DRAGON_HOLD = System.getenv("NO_DRAGON_HOLD") != null;
    /** GameTest 改前 / 改后对照用 */
    public static volatile boolean DRAGON_HOLD = !NO_DRAGON_HOLD;
    private int dragonHoldUntil = Integer.MIN_VALUE / 2;

    /**
     * 窄桥上躲龙（end_campaign §2.7 第 1 条）：站在窄地上（BridgeQueue.narrowAny）时，龙在冲撞 / 扫射、离自己 &lt; DRAGON_HOLD_R 且正朝自己来（BowlProbe.coming），
     * 停下、潜行、挪到脚下这格中心（桥中线），看着龙；龙不再来后再站 DRAGON_HOLD_AFTER tick。返回 true = 这一 tick 不走路
     */
    private boolean dragonHold(McBlockGrid g, ServerPlayer p, int now) {
        if (!DRAGON_HOLD || !p.onGround() || p.isInWater()) return false;
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        if (!BridgeQueue.narrowUpTo2(g, P().maxFall(), x, y, z)) return false;
        var d = io.github.noncontextual.playerecho.brain.mech.BowlProbe.dragon(p.level());
        if (d != null && io.github.noncontextual.playerecho.brain.mech.BowlProbe.PHASES.contains(d.getPhaseManager().getCurrentPhase().getPhase())
                && p.distanceTo(d) < DRAGON_HOLD_R && io.github.noncontextual.playerecho.brain.mech.BowlProbe.coming(d, p)) dragonHoldUntil = now + DRAGON_HOLD_AFTER;
        if (now > dragonHoldUntil) return false;
        BotInput in = BotInput.of(p);
        if (d != null) BotInput.proposeFace(p, "nav", d.getBoundingBox().getCenter());
        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "dragonHold");
        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "dragonHold");
        double cx = x + 0.5 - p.getX(), cz = z + 0.5 - p.getZ();
        if (Math.hypot(cx, cz) > 0.12) BotInput.proposeSteer(p, "nav", new Vec3(cx, 0, cz));
        dragonHolds++;
        return true;
    }

    /** 测量用：躲龙站住的 tick 数 */
    public int dragonHolds;

    /** 本次 moveTo 的搭上去计划编号    /** 本次 moveTo 的搭上去计划编号（命令层 climbK；−1 = 没有） */
    private int climbK = -1;

    /** 本次 moveTo 的首领脚格（exact 时寻路把它当墙：从首领的 1 × 1 柱顶上走过去会把首领挤下去、自己也被挤下去） */
    private BlockPos leaderCell;

    /** 本次 moveTo 的目的地是首领旁边要搭上去的格（命令层 Order.exact，AC-BRIDGE-4）：精确目标，格子下面可以是空的 */
    private boolean exactTrip;

    /** 追击时松了疾跑、还在空中等着暴击（快照门 host.chaseCrit，NAVIGATION.md §5.1） */
    public boolean critSetup(ServerPlayer p) {
        return gaitCtl.critSetup(p);
    }

    /** 宿主每 tick 开头：着地就结束这次腾空的留暴击（交战中不走路径跟随时也要清，审计 #7） */
    public void observe(ServerPlayer p) {
        gaitCtl.observe(p);
    }

    /** 飞行交接（DESC 的飞行部分，arch_split_0806 §2.4 第 2 步） */
    private final DescendHandoff flightHandoff = new DescendHandoff();

    public boolean flightFallback(int now) {
        // 爬回去做不到（块不够 / 不许放块）：会飞的照样试飞上去
        return returnBlocked(now) || climbInfeasible(now);
    }

    /** Reuse actual exhausted-ground-route evidence for return retries as well as flight admission. */
    public boolean returnBlocked(int now) {
        return !queued(now) && !climbing(now) && (unreachable(now) || plan.stuckSince != Integer.MIN_VALUE
                && now - plan.stuckSince >= 240 && plan.waitPos != null && plan.search == null);
    }

    public java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> flight(ServerPlayer player,
            io.github.noncontextual.playerecho.brain.core.Vec3 target, long tick, boolean wanted, boolean active, int maxLeg, int minLeg, boolean rockets,
            boolean follow, boolean track, boolean airborneLeader) {
        return flight(player, target, tick, wanted, active, maxLeg, minLeg, rockets, follow, track, airborneLeader, false);
    }

    public java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> flight(ServerPlayer player,
            io.github.noncontextual.playerecho.brain.core.Vec3 target, long tick, boolean wanted, boolean active, int maxLeg, int minLeg, boolean rockets,
            boolean follow, boolean track, boolean airborneLeader, boolean offPlan) {
        return flightHandoff.flight(player, target, tick, wanted, active, maxLeg, minLeg, rockets, follow, track, airborneLeader, offPlan);
    }

    /** W3 I7：当前航线的计划（DescendHandoff 存）；没有为 null */
    public io.github.noncontextual.playerecho.brain.core.FlightPlan flightPlan() {
        return flightHandoff.plan();
    }

    /**
     * 地面没有路去跟随目标（作者 2026-11-17 Case B 10_41_13：站在 1 格宽的台沿、东边虚空，stall 日志 follow held / search=false / waiting after give-up）：
     * 没有已接受的路、没在搜，且在放弃后的等待里或已判走不回来（returnBlocked）。搭路改飞（BridgeFlight）把它和「路要放块」一样当起飞理由
     */
    public boolean noRoad(int now) {
        return follow.path() == null && plan.search == null && (now < plan.giveUpUntil || returnBlocked(now));
    }

    /** 调试：上一次规划航线为什么是空的（FlightRoutes.plan 的拒绝原因；有航线为 "ok"，关调试时 "-"） */
    public String flightPlanWhy() {
        return flightHandoff.planWhy();
    }

    /** 当前地面路径剩下的部分要游泳（群 N21：偏好飞行的兵过河先飞） */
    public boolean pathSwims() {
        return SwimControl.swims(follow.path(), follow.index());
    }

    /**
     * 当前地面路剩下的部分要放块（搭路 / 垫高 / 阶梯，Moves.placed &gt; 0），或正在连续倒退搭路（作者 2026-11-17 搭路改飞，design/role_travel.md「搭路改飞」）。
     * 只看已接受的路，不另起搜索；和 pathSwims 一样每 tick 扫剩下的步
     */
    public boolean pathBuilds(int now) {
        return bridging(now) || !plan.direct && builds(follow.path(), follow.index());
    }

    public static boolean builds(Path path, int from) {
        if (path == null) return false;
        for (int i = Math.max(0, from); i < path.size(); i++) {
            Path.Step st = path.get(i);
            if (Moves.placed(st.kind(), st.edits()) > 0) return true;
        }
        return false;
    }

    public void prepareFlight(io.github.noncontextual.playerecho.brain.core.Vec3 target, java.util.List<io.github.noncontextual.playerecho.brain.core.Vec3> route, long tick) {
        disengage("flight"); flightHandoff.prepare(target, route, tick);
    }

    public Object flightEntryToken(long entered) {
        return flightHandoff.entryToken(entered);
    }

    /** I3 */
    public void lift(io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift l) {
        m0.lift = l;
    }

    public void flightDone() {
        flightHandoff.done();
        disengage("flightDone");
    }

    /**
     * 追击留暴击的判定也在落进触及的那一 tick 做（那一 tick 近战段不再走路，stride 不会被调；审计 #6）：
     * 宿主在近战段分支之前调，按上一次的步态情境与本 tick 的追打信息
     */
    public void critTick(ServerPlayer p) {
        gaitCtl.critTick(p, lastDest);
    }

    /** 脱离交战（目标没了）：丢掉追击时的搜索、路径（可能带挖 / 搭步骤）和"找不到路原地等"，归队从头规划 */
    public void disengage() {
        disengage("other");
    }

    /** why：P4-0b 计数 nav:drop:disengage:&lt;why&gt; 的调用方标签（只在剖析开着、丢掉了在跑的主搜索时记） */
    public void disengage(String why) {
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.control.nav.NavProf.drop(plan.search, "disengage:" + why);
        if (whyOn()) directEnd = 0;
        NavBudget.cancel(budgetOwner);
        shared.stopWaiting();
        roadWork.cancel();
        side.drop();
        descendAt = Integer.MIN_VALUE;
        // stuckSince 不清：困住按"站在同一处"算（离开等候位置 > 2 格才清），目标被判不可达而丢掉、再获取时照样累计
        plan.invalidate(PlanState.Reason.DISENGAGE);
    }

    public void retryFollow() {
        disengage("retryFollow");
        plan.invalidate(PlanState.Reason.RETRY);
    }

    /** PlanState.hasEdits（gametest ReplanConstructionMixin @Shadow 按名绑定本方法） */
    private static boolean hasEdits(Path path) {
        return PlanState.hasEdits(path);
    }

    /** 当前有在跟随的路径（调试用） */
    public boolean following() {
        return follow.path() != null && !plan.direct;
    }

    public boolean ladderControl(ServerPlayer player){
        Path path=follow.path();if(path==null||plan.direct)return false;
        int i=Math.min(follow.index(),path.size()-1);Path.Step here=path.get(i),next=path.get(Math.min(i+1,path.size()-1));
        if(here.kind()!=Moves.Kind.CLIMB&&next.kind()!=Moves.Kind.CLIMB)return false;
        return Math.hypot(player.getX()-next.x()-.5,player.getZ()-next.z()-.5)<=2;
    }

    /** 正在跟随的那条路（同一条路同一个对象，换路就换对象；直线走或没路为 null，AC-UNR-1） */
    public Object pathId() {
        return plan.direct ? null : follow.path();
    }

    /** 正在跟随的路剩下几格（AC-UNR-1） */
    public int pathRemaining() {
        return follow.remaining();
    }

    public String stepDebug() { return NavDebug.step(this); }

    // 测试钩子（gametest mixin @Shadow 按名绑定，arch_split_0806 §2.3）：规划字段移进 PlanState 后的同名只读转发
    public PathSearch search() { return plan.search; }

    public PathSearch.Goal goal() { return plan.goal; }

    public PathSearch.Goal asked() { return plan.asked; }

    public PathSearch.Goal reuseGoal() { return reuseGoal; }

    public PlanState.Source adoptedSource() { return plan.adoptedSource; }

    boolean replan() { return plan.replan; }

    int replanWhy() { return plan.replanWhy; }

    int lastSearch() { return plan.lastSearch; }

    boolean searchWide() { return plan.searchWide; }

    boolean searchEmergency() { return plan.searchEmergency; }

    int searchFall() { return plan.searchFall; }

    int stuckSince() { return plan.stuckSince; }

    int giveUpUntil() { return plan.giveUpUntil; }

    Vec3 waitPos() { return plan.waitPos; }

    /**
     * 走向 dest。target 非空表示正在追打它，targetAt 是兵以为它在哪（看得见时是看到的位置，4c 起看不见时是记忆的估计位置；
     * 寻路的精确终点、原地等时的朝向都按它，不读实体的真实位置）；edits = 这名兵允许改地形（仍要「改地形」开关开着、第一阶段失败）。
     * 挖方块只写持续左键，输入层维护进度与松键取消（docs/INPUT.md）。
     */
    /** 本次 moveTo 的 targetAt（tick / resolve 读） */
    private Vec3 targetAt;
    /** F2：寻路额度的 owner（主搜索 / 侧路 / 共享路 / 飞行中借路共用）与它所在的世界；换世界先撤掉旧的排队 */
    private UUID budgetOwner;
    private ServerLevel budgetWorld;

    private int draftMovedAt = Integer.MIN_VALUE;
    private NavDraft navDraft;
    private McBlockGrid previousSearchGrid;

    private record StartBody(double x, double z, int bx, int y, int bz, BlockPos support) {
        private static StartBody of(ServerPlayer p) {
            return new StartBody(p.getX(), p.getZ(), p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ(),
                    p.onGround() ? p.mainSupportingBlockPos.orElse(null) : null);
        }
    }

    private record StartDraft(long cell, boolean surfaceLift) {}

    private record BridgePlanDraft(Path path, long[] cells) {}

    private record NavDraft(int tick, long blocks, ServerLevel world, Swim.Caps swim, StartBody body, StartDraft start,
                            GoalDraft goal, GoalDraft previousGoal, PathFollow.Draft follow, BridgeQueue.Draft bridge,
                            BridgePlanDraft bridgePlan, AllyBlocks.PlacementDraft allyPlaces, SearchDraft expansion, DirectDraft direct,
                            GaitControl.JumpGeometry jump) {
        private boolean valid(int now, McBlockGrid live) {
            return tick == now && blocks == Mt.blocks && live.acceptsDraft(world, swim);
        }
    }

    private record GoalDraft(BlockPos cell, PathSearch.Goal projected) {
        PathSearch.Goal project(boolean strict) {
            return strict || !projected.strict() ? projected : new PathSearch.Goal(projected.x(), projected.y(), projected.z(), 2);
        }

        private static GoalDraft compute(McBlockGrid grid, BlockPos cell) {
            if (cell == null) return null;
            try {
                return new GoalDraft(cell, goal(grid, cell, true));
            } catch (MtAbort unavailable) {
                if (Prof.profile) Prof.count("nav:draftUnavailable:goal", 1);
                return null;
            }
        }
    }

    private record DirectDraft(Vec3 dest, int fromY, int toY, boolean clear) {}

    private record SearchInput(PathSearch source, McBlockGrid grid, int budget, Moves.Style style) {}
    private record SearchDraft(McBlockGrid grid, PathSearch.Expansion expansion) {}

    private SearchInput prepareSearch(ServerPlayer p, McBlockGrid grid, NavParams params, int now) {
        PathSearch source = plan.search;
        if (source != null && (source.edits() || source.status() != PathSearch.Status.RUNNING)) return null;
        if (source == null && (now < plan.giveUpUntil || plan.direct && directStuck.count() + 1 < params.stuckTicks())) return null;
        McBlockGrid live = source == null ? previousSearchGrid : (McBlockGrid) source.grid();
        if (live == null) return null;
        var frozen = grid.freezeExpansion(live, p);
        if (frozen == null) return null;
        int budget = NavBudget.prepareExpansion(now, params);
        return budget == 0 ? null : new SearchInput(source, frozen, budget, style);
    }

    public Runnable prepareDraft(ServerPlayer p, LivingEntity target, java.util.function.Supplier<Vec3> fightDestination) {
        if (!Mt.frame || Mt.on || Mt.threads == 0) return null;
        int now = p.level().getServer().getTickCount();
        navDraft = null;
        if (draftMovedAt != now - 1 && follow.path() == null) return null;
        long time = Prof.t0();
        try {
            var world = p.level();
            var caps = swim.caps(p);
            var grid = McBlockGrid.prepareDraft(p, caps);
            if (grid == null) return null;
            grid.publishDraftChunks(p.getBlockX(), p.getBlockZ(), 3);
            StartBody body = StartBody.of(p);
            PathFollow.Body following = follow.path() == null ? null : followBody(p, now);
            Path path = follow.path();
            int index = follow.index();
            boolean publishBridgePlan = path != bridgePlanned;
            ChunkView allyChunks = AllyBlocks.ON && path != null && !plan.direct && hasEdits(path) ? ChunkView.of(world) : null;
            if (following != null) {
                for (int i = Math.max(0, index - 3); i <= Math.min(path.size() - 1, index + 5); i++) {
                    Path.Step step = path.get(i);
                    grid.publishDraftChunks(step.x(), step.z(), 2);
                }
            }
            BlockPos goalCell = lastDest == null ? null : goalCell(lastDest);
            if (goalCell != null) grid.publishDraftChunks(goalCell.getX(), goalCell.getZ(), 1);
            if (target != null) grid.publishDraftChunks(target.getBlockX(), target.getBlockZ(), 8);
            NavParams params = P();
            long blocks = Mt.blocks;
            var search = prepareSearch(p, grid, params, now);
            var gaitBody = GaitControl.Body.read(p);
            int ahead = gaitParams().aheadBlocks();
            boolean checkDirect = now >= plan.noDirectUntil && !m0.directBlocked(now)
                    && ((now + phase) % params.directEvery() == 0 || !plan.direct && path == null && plan.search == null);
            boolean directLane = plan.direct || checkDirect;
            return () -> computeDraft(now, blocks, world, caps, grid, params, body, goalCell, fightDestination.get(), following,
                    path, index, publishBridgePlan, allyChunks, search, gaitBody, ahead, checkDirect, directLane);
        } finally {
            Prof.lap("nav:draftPublish", time);
        }
    }

    private void computeDraft(int now, long blocks, ServerLevel world, Swim.Caps caps, McBlockGrid grid, NavParams params, StartBody body,
                              BlockPos goalCell, Vec3 fightDestination, PathFollow.Body following, Path path, int index,
                              boolean publishBridgePlan, ChunkView allyChunks, SearchInput search, GaitControl.Body gaitBody, int ahead,
                              boolean checkDirect, boolean directLane) {
        long time = Prof.t0();
        grid.memoOpen();
        try {
            StartDraft start = null;
            PathFollow.Draft cursor = null;
            BridgeQueue.Draft bridge = null;
            try {
                start = projectStart(grid, body);
            } catch (MtAbort unavailable) {
                if (Prof.profile) Prof.count("nav:draftUnavailable:start", 1);
            }
            BlockPos fightCell = fightDestination == null ? null : goalCell(fightDestination);
            GoalDraft goal = GoalDraft.compute(grid, fightCell);
            GoalDraft previous = !java.util.Objects.equals(fightCell, goalCell) ? GoalDraft.compute(grid, goalCell) : null;
            if (following != null) {
                try {
                    cursor = follow.draft(grid, params, following);
                } catch (MtAbort unavailable) {
                    if (Prof.profile) Prof.count("nav:draftUnavailable:cursor", 1);
                }
                if (NAV_QUEUE) {
                    try {
                        bridge = BridgeQueue.draft(grid, path, index, body.y, QueueGate.QUEUE_LOOK, params.maxFall());
                    } catch (MtAbort unavailable) {
                        if (Prof.profile) Prof.count("nav:draftUnavailable:bridge", 1);
                    }
                }
            }
            var plannedBridge = publishBridgePlan ? new BridgePlanDraft(path, bridgeCells(path)) : null;
            var allyPlaces = allyChunks == null ? null : AllyBlocks.PlacementDraft.compute(path, index, allyChunks, blocks);
            var expansion = expandDraft(search, params, start, fightCell == null ? previous : goal, fightCell != null);
            DirectDraft direct = null;
            GaitControl.JumpGeometry jump = null;
            if (fightDestination != null && (checkDirect || directLane && gaitBody.step())) {
                try {
                    if (checkDirect && start != null && goal != null) {
                        int sy = Moves.unpackY(start.cell), gy = goal.projected.y();
                        direct = new DirectDraft(fightDestination, sy, gy,
                                PathSearch.directBody(grid, params, body.x, sy, body.z, fightDestination.x, gy, fightDestination.z));
                    }
                    if (directLane && gaitBody.step()) jump = GaitControl.JumpGeometry.compute(grid, gaitBody, fightDestination, ahead);
                } catch (MtAbort unavailable) {
                    if (Prof.profile) Prof.count("nav:draftUnavailable:direct", 1);
                }
            }
            navDraft = new NavDraft(now, blocks, world, caps, body, start, goal, previous, cursor, bridge, plannedBridge,
                    allyPlaces, expansion, direct, jump);
        } finally {
            grid.memoClose();
            Prof.lap("workers:navDraft", time);
        }
    }

    private static SearchDraft expandDraft(SearchInput input, NavParams params, StartDraft start, GoalDraft goal, boolean strict) {
        if (input == null || input.source == null && (start == null || goal == null)) return null;
        long time = Prof.t0();
        try {
            long cell = start == null ? 0 : start.cell;
            var expansion = PathSearch.draftExpansion(input.source, input.grid, params,
                    Moves.unpackX(cell), Moves.unpackY(cell), Moves.unpackZ(cell),
                    goal == null ? null : goal.project(strict), input.style, input.budget);
            return new SearchDraft(input.grid, expansion);
        } catch (MtAbort unavailable) {
            if (Prof.profile) Prof.count("nav:draftUnavailable:search", 1);
            return null;
        } finally {
            Prof.lap("workers:navExpansion", time);
        }
    }

    private static PathFollow.Body followBody(ServerPlayer p, int now) {
        Vec3 velocity = p.getDeltaMovement();
        return new PathFollow.Body(p.getX(), p.getY(), p.getZ(), p.onGround(), p.isInWater(), p.horizontalCollision,
                velocity.x, velocity.z, BotInput.clientSprinting(p), now - BotInput.of(p).alignHold <= 1);
    }

    public void moveTo(ServerPlayer p, Survival.State st, Vec3 dest, boolean sprint, LivingEntity target, Vec3 targetAt, boolean edits) {
        try {
            move(p, st, dest, sprint, target, targetAt, edits);
        } finally {
            handSignal(p);
        }
    }

    /** R1126 I1：寻路占手输入写进 BotInput（只抄本对象已有状态，不读世界） */
    private void handSignal(ServerPlayer p) {
        BotInput in = BotInput.of(p);
        in.navHandAt = p.level().getServer().getTickCount();
        in.navExitWork = waterExit.handWork();
        in.navDigging = unsticker.digging();
        in.navEdits = !plan.direct && BotInput.editsAfter(follow.path(), follow.index());
    }

    private void move(ServerPlayer p, Survival.State st, Vec3 dest, boolean sprint, LivingEntity target, Vec3 targetAt, boolean edits) {
        if (!constructionInput) plan.leaveConstruction();
        constructionInput = false;
        this.targetAt = targetAt;
        if (!WorldScope.same(p, budgetWorld)) { NavBudget.cancel(budgetOwner); shared.stopWaiting(); }
        budgetOwner = p.getUUID();
        budgetWorld = p.level();
        long t0 = System.nanoTime();
        int now = p.level().getServer().getTickCount();
        if (Mt.frame && !Mt.on && Mt.threads > 0) draftMovedAt = now;
        plan.tickNow = now;
        if (trace.enabled()) {
            plan.traceP = p;
            traceEnt = target;
        }
        else if (InputSession.debug) plan.traceP = p;   // BF1127 G5
        // O11 M0 影子（debug 类别 m0，默认关）：只记，不改行为
        if (MI_ON) {
            plan.intentP = p;
            ShadowHost.heartbeat(p);
        }
        m0.name(p.getName().getString());
        NavBudget.begin(now, P());
        if (trace.enabled()) traceCaller(p, dest, edits, now);
        // 泡在岩浆里：岩浆格是危险格，寻路从这里起不了步（四邻也是岩浆），以前就原地站到死 / 站到超时（群友 11-13「null 泡岩浆里会卡住」）。
        // 先自己游出去：朝最近的岸按住前进和跳（岸太高贴岸垫一块，LavaShore.escape），出了岩浆再照常寻路
        if (p.isInLava() && lavaShore.escape(p, now)) {
            NavBudget.finish(budgetOwner);
            return;
        }
        // 在水里、要去的地方在岸上：先出水（water_exit.md），上了岸再照常规划；出水期间不占搭上去的名额、不起寻路
        if (waterExit.takeOver(p, dest, target != null, now)) {
            NavBudget.finish(budgetOwner);
            return;
        }
        try {
            climbWaiting = false;
            // 爬回去（docs/design/climb_back.md）：跟随首领往高处去的一段由 ColumnClimb 整体管（先找走得上去的路，没有就选一根列垫上去 / 做不到就在台下等），
            // 不进 N4 名额与第二阶段的回退链
            // 只管知道首领在哪的跟随（首领格或足迹）：进门 / 搭环 / 等龙这类只给目的地的行程没有台面可言，照旧走 N4 与回退链（复核 F5）
            boolean colScope = ColumnClimb.ON && target == null && leaderTrip && edits && (leaderCell != null ? leaderOnDeck(p) : trails.peek() != null)
                    && host.terrainAllowed(p) && !host.inFlight(p);
            ColumnClimb.Directive cd = column.drive(p, dest, colScope, host.placeAllowed(p), trails.peek(), leaderCell, P().maxFall(),
                    colScope && plan.waitingOnMoveHold(m0, now) && m0.holding(dest, now),
                    () -> new McBlockGrid(p, pos -> host.protectsBlock(p.level(), pos), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)), now);
            columnMode = cd.mode();
            if (columnMode != ColumnClimb.Mode.OFF) columnAt = now;
            Vec3 use = dest;
            if (columnMode == ColumnClimb.Mode.OFF) {
                use = NAV_CLIMB_SLOTS ? climbGate(p, dest, target, edits, now) : dest;
                // 跟随 / 等候 / 阵位的目的地不落在水里（goal invariant）：投到最近的干地；列脚由 ColumnClimb 自己验过是干地
                if (target == null) use = waterExit.dryGoal(p, use, now);
            }
            if (columnMode != ColumnClimb.Mode.OFF) {
                leaveClimb(p.getUUID());
                // 首领旁边那格（命令层的精确站位）要等站上台面那一层再按它走：爬的这一段按台面找路 / 去列脚 / 垫柱
                exactTrip = false;
                if (columnMode == ColumnClimb.Mode.PROBE && column.reprobing()) plan.noDirectUntil = now + 20;
                if (columnMode == ColumnClimb.Mode.GO) {
                    use = cd.dest();
                    // 走向列脚 / 垫柱：命令层不按「走不近」收工、不按卡住挖；柱子上不判直线（直线判定在柱顶差一格时成立，会丢掉垫柱的路）
                    if (column.active()) climbingAt = now;
                    plan.noDirectUntil = now + 20;
                }
            }
            if (columnMode == ColumnClimb.Mode.HOLD) {
                // 做不到 / 排队等列：站着等，朝首领看。命令层按「在排队」不收工、不换去闲逛（站在台下等得看得出来）；做不到时宿主给首领发一次提示，会飞的试飞
                if (plan.search != null || follow.path() != null) plan.invalidate(PlanState.Reason.DISENGAGE);
                BotInput.proposeFace(p, "nav", dest.add(0, 1.0, 0));
            } else tick(p, st, use, sprint, target, edits && !climbWaiting, now);
            if (trace.enabled()) {
                traceMoveAt = now;
                traceTarget = target != null;
            }
        } finally {
            // 没有在跑的规划（主搜索、侧路、等轮到的共享路）：把本 tick 没花完的预留还给队列
            if (plan.search == null && !side.pending() && !shared.waiting()) NavBudget.finish(budgetOwner);
            else if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.control.nav.NavProf.touch(plan.search, now);
            NavBudget.time(System.nanoTime() - t0);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:moveTo", t0);
        }
    }

    /** 首领脚下有实心面才有「台面」可爬；首领悬停 / 在飞时没有台面，列爬会判做不到而原地等（11-15 全套：AC-LEADER-SETTLE 两条 300 tick 没人搭），照旧走 N4 与回退链 */
    private boolean leaderOnDeck(ServerPlayer p) {
        BlockPos under = leaderCell.below();
        // leaderCell 可能是还没走到的锚点：区块没加载就不读（同步加载），当没有台面
        if (!p.level().hasChunkAt(under)) return false;
        return !p.level().getBlockState(under).getCollisionShape(p.level(), under).isEmpty();
    }

    public final LavaShore lavaShore = new LavaShore();

    private void tick(ServerPlayer p, Survival.State st, Vec3 dest, boolean sprint, LivingEntity target, boolean edits, int now) {
        // A rejected shared hint and its private fallback are one logical searcher in this call.
        shared.newTick();
        ServerLevel w = p.level();
        lastDest = dest;
        // 跳坑起跳后、落地前：不论这一 tick 有没有路（重找中路径为空时走直线兜底），空中的悬崖判定都按跳坑放行（AC-BRIDGE-13）
        steps.carryLeap(p);
        gaitCtl.newTick(p, dest, target != null, now);
        boolean carrotNow = carrot;
        carrot = false;
        boolean mayEdit = target != null || leaderTrip;
        boolean exactNow = leaderTrip && exactTrip;
        LeaderTrail trail = trails.take(target == null && !exactNow && !climbWaiting && columnMode != ColumnClimb.Mode.GO && !(columnMode == ColumnClimb.Mode.PROBE && column.reprobing()));
        queue.climbTrip(exactNow);
        leaderTrip = false;
        exactTrip = false;
        // 连续倒退搭路进行中目标短暂丢了（看不见、换目标）也接着搭完这一段：半路丢掉带搭路的路会转身走下桥头
        int permissions = NavGeometry.permissions(host.digAllowed(p), host.placeAllowed(p));
        if (terrainMask != -1 && terrainMask != permissions) plan.invalidate(PlanState.Reason.TERRAIN_PERMISSIONS, now);
        terrainMask = permissions;
        // W5 r5 只走路：粗层在算 / 被限额挡下 / 未评估时这名兵不改地形、不卡住兜底挖（同一个条件，两处用）
        boolean walkOnly = columnMode == ColumnClimb.Mode.PROBE || CoarseLeg.ON && coarse.walkOnly();
        // W5 P0-3：editAllowed = 权限 / 场合允许改地形；walkOnly 只挡改地形的搜索（editOk），已采用的改地形路照走
        boolean editAllowed = NavGeometry.editAllowed(edits, permissions, mayEdit || runner.running(now));
        editOk = !walkOnly && editAllowed;
        if (target == null) {
            gaitCtl.noTarget();
            airAsked = null;
        }
        if (emergencySignal && !descendTool && now < plan.giveUpUntil) {
            // 原地等时挨了连招 / 低血被追（紧急 a、b）：马上重找，按紧急规则看能不能跳下（真人挨打会立刻反应）
            plan.invalidate(PlanState.Reason.EMERGENCY, now);
        }
        if (plan.waitPos != null && p.position().distanceToSqr(plan.waitPos) > 4) {
            // 原地等期间离开了等候位置（跳下去了、被珍珠传送）：不等了，"想下去"也作废，马上重新规划
            descendAt = Integer.MIN_VALUE;
            plan.invalidate(PlanState.Reason.LEFT_WAIT, now);
        }
        // 不追打目标、也不是跟随首领时（归队、闲逛）不改地形：带挖 / 搭步骤的旧搜索和旧路径一律作废
        if (!editOk && plan.search != null && plan.search.edits()) plan.invalidate(PlanState.Reason.EDIT_SEARCH, now);
        if (!editAllowed) {
            if (follow.path() != null && hasEdits(follow.path())) {
                if (InputSession.debug) ModLog.LOG.info("[nav] {} drop edit path: edits not allowed this tick (target={})", p.getName().getString(), target != null);
                plan.invalidate(PlanState.Reason.EDIT_PATH, now);
            }
        }
        trackPlaced(p, w, now);
        // 普通搜索也按这名兵此刻的伤害模型判每一步下落（平时规则，二审 #2）；D1：队友刚垫 / 搭的块不挖
        final Vec3 bridgeToward = dest;
        McBlockGrid g = new McBlockGrid(p, AllyBlocks.guard(host, p, pos -> host.protectsBlock(w, pos), now, "nav:keepAlly:plan"), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p))
                .jumpRule(fallModel(p), rule, p.getHealth(), false, totem(p))
                .failedEdges(plan.fails, now).cutWebs(editOk)
                .failedDigs(c -> atomFails != null && atomFails.blocked(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.DIG, c, now))
                .swim(swim.caps(p)).straightOverVoid(() -> !mateBuildingNear(p, bridgeToward, now)).laneSpread(LANE_BASE * crowd);
        if (stuckDig(g, p, dest, (target != null || mayEdit) && !walkOnly, now)) return;
        boolean roadAllowed=editOk && target==null && !exactNow && !bridging(now);
        if (road(p,dest,roadAllowed,false,now)) return;
        if (exactNow) BotInput.of(p).climbTrip = true;
        if (exactNow && leaderCell != null) {
            g.wall(leaderCell.getX(), leaderCell.getY(), leaderCell.getZ());
            // 只在自己那一列垫（奇数格，各兵不同列、两两不共边），目标格在旁边就从柱顶搭过去
            int[] cols = climbK < 0 ? null : ClimbGeometry.climbPlan(g, leaderCell.getX(), leaderCell.getY(), leaderCell.getZ(), climbK, platformR, Mth.floor(p.getY() + 0.01));
            // 柱子列只在它的目标格就是这次的目的地时才钉死：命令层选格那一 tick 与这一 tick 首领的格 / 可用格不同时（LOD 隔几 tick 才更新命令层），
            // 钉着别的计划的柱子列会让目的地不可达（审计 D4），改按奇偶格垫
            if (cols != null && (cols[2] != Mth.floor(dest.x) || cols[3] != Mth.floor(dest.z))) cols = null;
            if (cols != null) g.onlyPillar(cols[0], cols[1]);
            else g.pillarParity(leaderCell.getX(), leaderCell.getZ());
        }
        if (plan.pillarBanned(atomFails, p.level(), badPillar, now)) g.noPillar(badPillar.asLong());
        // 垫柱点认领（AI 助手 11-01，AC-BRIDGE-14；TR1208 F2）：要垫柱、能改地形时别人认领的列加代价；自己认领了就只在那一列垫（认领后不换）
        boolean climbTrip = columnMode == ColumnClimb.Mode.OFF && !exactNow && editOk && host.placeAllowed(p) && PillarClaims.trip(follow.path(), dest.y - p.getY());
        UUID meId = p.getUUID();
        String claimWorld = WorldScope.id(p);
        if (!climbTrip) {
            if (pillarClaim != Long.MIN_VALUE) {
                PillarClaims.release(meId);
                pillarClaim = Long.MIN_VALUE;
            }
        } else {
            if (now >= ignoreClaimsUntil) g.othersPillars(col -> PillarClaims.takenByOther(claimWorld, meId, col, now));
            if (pillarClaim != Long.MIN_VALUE) {
                PillarClaims.claim(claimWorld, meId, pillarClaim, now);
                g.onlyPillar((int) (pillarClaim >> 32), (int) pillarClaim);
            }
        }
        // BF1130（docs/design/climb_back.md §2）
        if (columnMode == ColumnClimb.Mode.GO && !column.ascending()) {
            var claimed = column.column();
            if (claimed == null) g.claimedColumns(ignored -> true);
            else g.onlyPillar(claimed.x(), claimed.z());
        }
        // 末地龙战（end_campaign §2.7）：返回门附近按参考高度加代价，路线尽早下到门的高度
        Integer height = host.heightReference(p);
        if (height != null) g.heightRef(height);
        if (dragonHold(g, p, now) || swim.chase(g, p, dest, now)) return;
        if (InputSession.debug && now % 20 == 0 && (Dbg.FULL || STATE_GATE.pass(p, Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(0, now < plan.giveUpUntil),
                plan.direct), directStuck.count()), follow.path() == null ? -1 : follow.path().size()), plan.search != null), roadWork.active()), now))) {
            // giveUpUntil 的「没在放弃」是 Integer.MIN_VALUE，int 相减溢出成 ~2.1e9（0.8.9 实机 99.7% 的 state 行，TODO 4zal）：没在放弃不打这一项；
            // 限频（tick_profile.md §15 A）：先过签名门（放弃中、直走、直走卡住次数、路径长度、在搜、修路活），没变的最多每 NAV_EVERY tick 一行，
            // 过了门才拼这一行（改前每 20 tick 拼完再按全文去重，best / next 每次都变，实机 1.8 行 / tick）
            String state = (now < plan.giveUpUntil ? "giveUp=" + ((long) plan.giveUpUntil - now) + " " : "") + "direct=" + plan.direct + " directStuck=" + directStuck.count()
                    + " best=" + String.format(java.util.Locale.ROOT, "%.1f", directBest) + " path=" + (follow.path() == null ? "-" : follow.index() + "/" + follow.path().size())
                    + " search=" + (plan.search != null) + " road=" + roadWork.debug();
            String suffix = !Dbg.FULL ? STATE_GATE.suffix() : STATE_LOG.line(p.getUUID(), state.replaceFirst("^giveUp=\\d+ ", "giveUp "), now);
            if (suffix != null) ModLog.LOG.info("[nav] {} state {}{}", p.getName().getString(), state, suffix);
        }
        plan.releaseHolds(m0, p, dest, atomFails, now);
        if (now < plan.giveUpUntil) {
            // 在水里放弃不再在这里找岸：要去岸上的兵在 moveTo 里先走出水子目标（water_exit.md，取代 shore() 的 16 格 / 上次干地）
            BotInput.proposeFace(p, "nav", target != null && targetAt != null ? targetAt.add(0, target.getEyeHeight(), 0) : dest.add(0, 1.0, 0));
            return;
        }
        NavDraft draft = navDraft;
        boolean validDraft = draft != null && draft.valid(now, g);
        if (Mt.frame && !Mt.on && Mt.threads > 0) previousSearchGrid = g;
        long start = draftedStart(g, p, draft, validDraft);
        int sx = Moves.unpackX(start), sy = Moves.unpackY(start), sz = Moves.unpackZ(start);
        if (trace.enabled()) traceStartOk = Moves.standable(g, sx, sy, sz);
        boolean strict = target != null && targetAt != null && dest.distanceToSqr(targetAt) < 2.25 || columnMode == ColumnClimb.Mode.GO;
        PathSearch.Goal base = exactNow ? climbGoal(g, dest) : draftedGoal(g, dest, strict || forceStrict, draft, validDraft);
        CombatNav.AirProjection projection = target != null && !exactNow
                ? CombatNav.projectAirGoal(g, base, sx, sy, sz, P().maxFall()) : CombatNav.AirProjection.NONE;
        PathSearch.Goal airWant = projection.goal();
        boolean airUnreach = projection.unreachable();
        if (projection.idle()) NavProf.note("nav:combat:airIdle");
        boolean airGoal = airWant != null;
        airAsked = airWant;
        PathSearch.Goal asked = airGoal ? airWant : base;
        // O11 M4 粗路线（W5-1 默认开，-Dplayerecho.coarseRoute=false 回退）：要不要只由 CoarseLeg.engage 定（W5-5a 追击同样接入）；路线到手先比价（W5-0b），跟路线时细搜索去沿线往前的路标
        int[] coarseAt = CoarseLeg.ON ? coarse.steer(sx, sy, sz, asked.x(), asked.y(), asked.z(), !exactNow ? CoarseRoute.of(p.level()) : null, host.coarseGroup(p),
                target != null, g, now) : null;
        if (CoarseLeg.ON && coarse.fresh()) coarseAt = coarseVerdict(g, p, sx, sy, sz, mayEdit && edits, coarseAt, now);
        if (MI_ON && coarseAt != null) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COARSE_LEG, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "steer");
        PathSearch.Goal want = coarseAt != null ? new PathSearch.Goal(coarseAt[0], coarseAt[1], coarseAt[2], 2) : asked;
        if (airGoal) io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:combat:airGoal");
        // 站位挪了：精确重找只对上一个站位有效
        if (forceStrict && plan.asked != null && NavGeometry.far(plan.asked, want)) forceStrict = false;

        // 连续倒退搭路进行中不判直线：身体中心越过边缘、最后一块还没放上时，起点格在桥头外侧，直线判成可走就清掉路、转身朝目标走（0.8.0 part 9，
        // AC-BRIDGE-5 最后一块夹角 118–129°、站住 29 tick）
        if (bridging(now)) {
            if (whyOn() && plan.direct) directEnd = 3;
            plan.direct = false;
        }
        else if (now >= plan.noDirectUntil && !m0.directBlocked(now) && ((now + phase) % P().directEvery() == 0 || !plan.direct && follow.path() == null && plan.search == null)) {
            boolean was = plan.direct;
            long tD = System.nanoTime();
            var direct = validDraft ? draft.direct : null;
            boolean prepared = direct != null && direct.dest.equals(dest) && direct.fromY == sy && direct.toY == want.y()
                    && draft.body.x == p.getX() && draft.body.z == p.getZ() && !g.anyFailedEdge();
            plan.direct = prepared ? direct.clear : g.readOnly(() -> PathSearch.directBody(g, P(), p.getX(), sy, p.getZ(), dest.x, want.y(), dest.z));
            if (Prof.profile && direct != null) Prof.count(prepared ? "nav:draftCommit:direct" : "nav:draftConflict:direct", 1);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:direct", tD);
            if (plan.direct && !was) {
                directBest = Double.POSITIVE_INFINITY;
                directStuck.reset();
                if (MI_ON) {
                    ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "direct");
                    io.github.noncontextual.playerecho.brain.core.Vec3 to = new io.github.noncontextual.playerecho.brain.core.Vec3(dest.x, want.y(), dest.z);
                    ShadowHost.chose(p, io.github.noncontextual.playerecho.brain.control.route.MeansFamily.WALK, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR,
                            io.github.noncontextual.playerecho.brain.control.route.Primitives.walk(new io.github.noncontextual.playerecho.brain.core.Vec3(p.getX(), p.getY(), p.getZ()), to, null),
                            to, Math.max(1.5, want.radius() + 1), false, "direct");
                }
            }
            if (whyOn()) directEnd = plan.direct ? 0 : was ? 2 : directEnd;
        }
        if (plan.direct) {
            double d = Math.hypot(dest.x - p.getX(), dest.z - p.getZ());
            directBest = Math.min(directBest, d);
            // 直线走不动（实体、没建模的碰撞）：这一段改用 A*。卡住看身体水平位移、目标半径内不计数（R4-2：原先看离目的地的距离，
            // 半径内站着、追同速移动的站位时距离不降，误判卡住起微 A*）
            if (!carrotNow && directStuck.tick(p.getX(), p.getZ(), d, d <= want.radius() && !wantJoined(g, sx, sy, sz, want) ? -1 : want.radius(), P().stuckTicks(), TUNE().stuckMove)) {   // BF1127 G2 c
                plan.direct = false;
                m0.directStuck(now, 2 * P().stuckTicks());
                if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "directStuck");
                if (whyOn()) directEnd = 1;
                if (io.github.noncontextual.playerecho.brain.core.Prof.profile) {
                    io.github.noncontextual.playerecho.brain.control.nav.NavProf.contactBlocked(target != null, target != null && targetAt != null && Math.hypot(targetAt.x - p.getX(), targetAt.z - p.getZ()) <= 3);
                }
            }
            if (plan.direct) {
                side.drop();
                plan.invalidate(PlanState.Reason.DIRECT, now);
                if (road(p,dest,roadAllowed,true,now)) return;
                if (NAV_QUEUE && queue.singleFile(g, p, dest.x - p.getX(), dest.z - p.getZ(), null, 0, now)) return;
                boolean file = queue.narrow();
                grantLookFree(true, file, Math.min(d, 8), p, dest, now);
                // 最后一跳不起（red_ledger §10.2，AI 助手代定）：没有战斗目标、直线走向不动的站位时，离站位不到一跳的落点距离就不再起跳，疾跑照旧
                //（疾跑跳落地前约 0.36 格 / tick、空中只有 0.91 的阻力，一跳飞出约 7.5 × 起跳速度；离站位不到这么远还跳，就冲过去十几格再折回，
                // 停滞满了就地驻扎在站位外）。不动疾跑键：按固定距离松疾跑试过，5 格拖慢驻扎、3 格收不住（§9.5）
                if (directDest == null || Math.hypot(dest.x - directDest.x, dest.z - directDest.z) > 0.1) {
                    directDest = dest;
                    directDestAt = now;
                }
                double hop = 7.5 * Math.max(0.28, Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z)) + want.radius();
                boolean lastHop = NAV_NO_LAST_HOP && target == null && now - directDestAt >= DIRECT_STILL && d < hop;
                // 前方一级台阶：撞上之前起跳（StepUp；原先撞上正面才由撞墙就跳兜底，原版撞墙停疾跑、速度清零）
                Vec3 v = p.getDeltaMovement();
                double ux = (dest.x - p.getX()) / Math.max(1e-6, d), uz = (dest.z - p.getZ()) / Math.max(1e-6, d);
                var jump = validDraft ? draft.jump : null;
                if (jump != null && (!jump.toward().equals(dest) || !jump.body().equals(GaitControl.Body.read(p)))) jump = null;
                boolean step = jump != null ? jump.step() : p.onGround() && !p.isInWater() && !p.horizontalCollision
                        && io.github.noncontextual.playerecho.brain.control.nav.StepUp.jumpNow(g, p.getX(), p.getY(), p.getZ(), ux, uz, v.x * ux + v.z * uz, BotInput.clientSprinting(p), d);
                // 窄地只在身边有自己人时不疾跑（同跟路步 StepExecutor 的 narrowCrowded；11-21 o11/reds：直走过 1 格宽虚空路的独行兵整段不疾跑，
                // ac_d1_narrow_sprint 盐 6 疾跑 0.15，作者录像 #6 是 0.99）
                boolean crowded = file && queue.narrowCrowded();
                if (crowded && sprint) BotInput.of(p).sprintOffWhy = 7;
                stride(g, p, dest, sprint && !crowded, step, d >= 1 && !file && !lastHop ? dest : null, Math.min(d, 8), jump);
                return;
            }
        }

        if (follow.path() != null && follow.path().last().y() > sy && hasEdits(follow.path())) climbingAt = now;
        boolean moved = plan.goal == null || NavGeometry.far(plan.asked != null ? plan.asked : plan.goal, want) && (coarseAt == null || NavGeometry.far(plan.asked != null ? plan.asked : plan.goal, asked));
        // 往高处去（目标比脚高 maxFall 以上）时站位在同一层里换格（首领台面上的站位换方位）不算挪了：还没上去，具体落在哪一格无关紧要，
        // 每次都重找第二阶段会让兵在台下反复起新搜索、按半截路来回走（AC-BRIDGE-14：最慢的兵 t 360 还没开始垫）
        PathSearch.Goal was = plan.asked != null ? plan.asked : plan.goal;
        if (was != null && was.y() == want.y() && want.y() - sy > P().maxFall() && Math.hypot(was.x() - want.x(), was.z() - want.z()) <= CLIMB_GOAL_SLACK) moved = false;
        // C2 迟滞：目标在空中挪动，投影点挪得不远就不算挪了（手上的路 / 在跑的搜索照用）
        if (airGoal && moved && was != null && (follow.path() != null || plan.search != null) && CombatNav.airHold(was.x(), was.z(), want.x(), want.z(), sx, sz)) {
            moved = false;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:combat:airHold");
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COMBAT_NAV, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "airHold");
        }
        // O11 对照（baritone_study_1120 §1.2，-Dplayerecho.unboxedSearch）：只走路的半截路剩不到 UNBOXED_AHEAD 步（≈ 150 tick 疾跑）时，从这段终点起搜下一段，搜完接在后面，不走到头再停下来搜
        Path.Step aheadEnd = PathSearch.UNBOXED && plan.search == null && aheadSearch == null && follow.path() != null && !follow.path().complete()
                && !hasEdits(follow.path()) && follow.remaining() > 3 && follow.remaining() <= UNBOXED_AHEAD && now - plan.lastSearch >= P().repathEvery()
                ? follow.path().steps().get(follow.path().size() - 1) : null;
        boolean partialEnd = follow.path() != null && !follow.path().complete() && follow.remaining() <= 3 && now - plan.lastSearch >= P().repathEvery() || aheadEnd != null;
        // 垫高 / 搭路跳在半空时不换路：起点格按半空投影，新路径接不上正在做的这一步，换了会从柱顶走下去
        // 连续倒退搭路进行中也不换路（背对前进方向、潜行在边上，换成走路 / 跳坑的路会直接从桥头掉下去）
        boolean midEdit = follow.path() != null && hasEdits(follow.path()) && (!p.onGround() || runner.running(now));
        long tT = System.nanoTime();
        boolean trailWait = trail != null && !midEdit && trails.step(g, p, trail, sx, sy, sz, want, moved, bridging(now), rawPhase, now);
        if (trail != null) io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:trail", tT);
        // R2：追敌、跟随首领时目标挪了不按固定间隔重找，旧路（不改地形的）走完一半再换
        boolean lazy = follow.path() != null && CombatNav.lazyKeep(target != null, trail != null, hasEdits(follow.path()), follow.index(), follow.path().size());
        if (MI_ON && lazy && moved) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COMBAT_NAV, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "lazyKeep");
        if (digRecheck(g, p, sx, sy, sz, want, now)) {
            plan.replan = true;
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "digRecheck");
        }
        // 限频（tick_profile.md §15 A）：门上各项（等 trail、改地形中、在搜、有无路径、要重找、懒保留、直走、有 trail、在搭路）没变的最多每 NAV_EVERY tick 一行
        if (InputSession.debug && now % 20 == 0 && GATE_LOG.pass(p, Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(0, trailWait), midEdit),
                plan.search != null), follow.path() == null), plan.replan), lazy), plan.direct), trail != null), bridging(now)), now))
            ModLog.LOG.info("[nav] {} gate trailWait={} midEdit={} search={} path={} replan={} moved={} lazy={} direct={} trail={} missAgo={} bridging={} onGround={}{}",
                p.getName().getString(), trailWait, midEdit, plan.search != null, follow.path() == null ? "-" : follow.index() + "/" + follow.path().size(), plan.replan, moved, lazy, plan.direct,
                trail != null, now - trails.missAt(), bridging(now), p.onGround(), GATE_LOG.suffix());
        if (whyOn() && follow.path() != null) directEnd = 0;
        // 只按身份记在跑的那一个：搜索换了 / 被丢了就放掉引用（不拖住旧搜索的节点表）
        if (tickBuilt != plan.search) tickBuilt = null;
        if (altered != plan.search) altered = null;
        // navfix（Retarget）：在跑的搜索遇到目标挪动——开关关 / 不追敌时 = 旧规则（挪出 goalMoved 且满 repathEvery 就换）
        Retarget.Action act = plan.search == null || midEdit || trailWait ? Retarget.Action.NONE
                : Retarget.decide(Retarget.on, target != null, moved, plan.search.goal(), plan.search == tickBuilt && plan.search.expanded() == 0, want, now - plan.lastSearch, sx, sy, sz, P().repathEvery(), P().goalMoved());
        // W5-7：在算搜索的起点过期（身体位移走路解释不了，或已不在它要接的路上）→ 按当前位置重起
        if (plan.search != searchBorn) {
            searchBorn = plan.search;
            searchBornAt = now;
            searchBornX = p.getX();
            searchBornZ = p.getZ();
        }
        if (act != Retarget.Action.RETARGET && plan.search != null && !midEdit && !trailWait && plan.search.status() == PathSearch.Status.RUNNING
                && PathSearch.staleStart(Math.hypot(p.getX() - searchBornX, p.getZ() - searchBornZ), now - searchBornAt, plan.search == aheadSearch && follow.path() != aheadOf)) {
            act = Retarget.Action.REPLACE;
            if (trace.enabled()) trace.event(p, now, "X staleStart " + plan.search.expanded());
        }
        if (act == Retarget.Action.KEEP) {
            altered = plan.search;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.kept(plan.search);
        }
        boolean movedStart = moved && !lazy && now - plan.lastSearch >= P().repathEvery() && (target != null || repathTurn(now));
        // R1 c（nav_batch3 §1）：没有战斗目标、手上是有用的半截走路路（终点比起点离目的地近 ≥ 8 格）：目的地挪动不按间隔重找，走到头（partialEnd）再找
        boolean r1 = WalkRejoin.ON && target == null && !emergencySignal && WalkRejoin.level(want, sy, P().maxFall());
        if (r1 && movedStart && plan.search == null && !plan.replan && !partialEnd && !midEdit && !trailWait && follow.path() != null
                && !hasEdits(follow.path()) && WalkRejoin.useful(follow.path(), want)) {
            movedStart = false;
            walkKeeps++;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:walkRejoin:keepPartial");
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.WALK_REJOIN, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "keepPartial");
        }
        // 爬回去垫柱中（ColumnClimb.ASCEND）：柱子路就是计划，路丢了由 ColumnClimb 从脚下接着垫，不起往柱顶的第二阶段搜索
        boolean startNow = !midEdit && !trailWait && !(columnMode == ColumnClimb.Mode.GO && column.ascending())
                && (plan.search == null ? follow.path() == null || plan.replan || partialEnd || movedStart
                : act == Retarget.Action.REPLACE || act == Retarget.Action.RETARGET);

        // N3（nav_backoff.md §3）：没有战斗目标时，被挤离了带改地形的完整路就接回去，不从头再搜
        if (startNow && plan.search == null && target == null && !emergencySignal && NAV_REUSE && columnMode == ColumnClimb.Mode.OFF && reuse(g, p, sx, sy, sz, want, now)) {
            startNow = false;
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.WALK_REJOIN, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "reuse");
        }
        // R1 a：没有战斗目标时，被挤离了走路路（完整或半截）就从脚下接回原路前面最近的一格
        if (startNow && plan.search == null && target == null && !emergencySignal && WalkRejoin.ON && walkRejoin(g, p, sx, sy, sz, want, asked, now)) {
            startNow = false;
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.WALK_REJOIN, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "rejoin");
        }
        // R1 b：同一处的搜索刚以半截路收场（20 tick 内、目标 4 格内、起点 8 格内）：不起整条搜索，照手上的半截路（没有就照直线）走
        if (startNow && plan.search == null && r1 && WalkRejoin.throttled(capGoal, capX, capY, capZ, capAt, want, sx, sy, sz, now)) {
            startNow = false;
            walkThrottles++;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:walkRejoin:throttle");
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.WALK_REJOIN, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "throttle");
        }
        // C3（combat_nav.md §2）：兵在半空、起点格不可站：这一 tick 不起搜索（从空中起的搜索只展开起点就穷尽，回退链再跑三遍），落地再找
        // C2b：空中目标现在走不到（正下方是沟 / 虚空、自己那一层容差内没有可站格）：不搜，照直线走到走不动为止（stride 不下崖）
        if (startNow && airUnreach) {
            startNow = false;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:combat:airUnreach");
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COMBAT_NAV, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "airUnreach");
        }
        // C4（combat_nav.md §6）：追敌的完整路刚到手就被挤离路头 / 路头已过时：从兵脚下接回原路前面最近的一格，不整条重搜
        if (startNow && plan.search == null && target != null && !emergencySignal && CombatNav.CHASE_REJOIN && chaseRejoin(g, p, sx, sy, sz, want, now)) {
            startNow = false;
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COMBAT_NAV, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "chaseRejoin");
        }
        if (startNow && CombatNav.airStart(p.onGround(), p.isInWater(), p.isPassenger(), p.onClimbable(), Moves.standable(g, sx, sy, sz))) {
            startNow = false;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:combat:airStart");
            if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COMBAT_NAV, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.KEEP, "airStart");
        }
        // W5-7：严格终点在挖不动的封闭格里（PathSearch.sealed）：不搜，按到不了处理
        if (startNow && want.strict() && PathSearch.sealed(g, want.x(), want.y(), want.z(), sx, sy, sz)) {
            startNow = false;
            plan.search = null;
            noPath(p, want, sy, now);
        }
        if (startNow && borrowed(NAV_SHARED && shared.borrow(g, p, sx, sy, sz, asked, target, exactNow, now))) startNow = false;
        // w5r/l2：复用（reuse / walkRejoin / shared.borrow）先于粗路线主干路
        if (startNow && plan.search == null && target == null && CoarseLeg.ON && CoarseLeg.TRUNK && coarseTrunk(g, p, sx, sy, sz, want, asked, now)) startNow = false;

        if (startNow) startSearch(g, p, sx, sy, sz, want, target, editOk, exactNow, act, aheadEnd, partialEnd, now);
        advanceSearch(g, p, sx, sy, sz, want, target, exactNow, edits, now);
        followRoute(g, p, st, w, dest, sprint, target, exactNow, editOk, roadAllowed, want, sy, trail, now);
    }

    private void startSearch(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, LivingEntity target,
                             boolean editOk, boolean exactNow, Retarget.Action act, Path.Step aheadEnd, boolean partialEnd, int now) {
        // 高处目的地也让已有道路、梯子与搭挖同时竞选，避免每次先穷尽两轮走路搜索才开始搭路。
        boolean editFirst = editOk && host.terrainAllowed(p)
                && (want.y()-sy>P().maxFall() || exactNow&&!Moves.standable(g,want.x(),want.y(),want.z()));
        // 往高处去的这一趟已经找到过完整的垫柱路：之后重找直接跑第二阶段，不再接受只走路的部分路（AC-BRIDGE-14：被挤偏一次就落回部分路，台下来回走）
        if (plan.climbEditFor != null && (plan.climbEditFor.y() != want.y() || Math.hypot(plan.climbEditFor.x() - want.x(), plan.climbEditFor.z() - want.z()) > CLIMB_GOAL_SLACK)) plan.climbEditFor = null;
        if (plan.climbEditFor != null && editOk && host.terrainAllowed(p) && want.y() - sy > P().maxFall()) editFirst = true;
        // F1：刚比过、走路更便宜的同一个往上去的目的地：先跑只走路的（走路的完整路照常进 digCompare 比价）
        if (editFirst && m0.upWalkWon(want, now)) editFirst = false;
        // 朝目标的直线大半悬空、差不多同高（站在悬空门 / 楼顶上往对面去）：直接起带搭路的搜索，不先跑两轮只走路 / 跳下去的搜索。
        // 那两轮会把脚下几十格的地面、屋顶全展开一遍才认输（每兵几千个节点），73 个兵排着队做这件事，前 10 秒全站在门上（作者 11-13）
        if (!editFirst && target == null && editOk && g.hasBlocks() && host.terrainAllowed(p) && PathSearch.voidAhead(g, sx, sy, sz, want, P().maxFallWater())) editFirst = true;
        // 搭上首领旁边那格时只走 ≤ 1 格的下落：柱林里往低 2–3 格的别人柱顶上跳会撞人掉下去（AC-EDGE-1）
        String startWhy = null;
        PathSearch unstarted = act == Retarget.Action.RETARGET ? plan.search : null;
        if (trace.enabled() && unstarted == null && plan.search != null && plan.search.status() == PathSearch.Status.RUNNING)
            trace.event(p, now, "X targetMoved " + plan.search.expanded());
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile && unstarted == null) io.github.noncontextual.playerecho.brain.control.nav.NavProf.drop(plan.search, "targetMoved");
        if (whyOn() && unstarted == null) startWhy = startWhy(target, partialEnd);
        // 爬回去的 PROBE：一次放宽的只走路搜索（大盒子、4 倍节点，原 mixedWide 的那一条），远处已有的梯子 / 楼梯也找得到
        boolean ahead = aheadEnd != null && unstarted == null && !plan.replan;
        plan.search = ahead ? new PathSearch(g, P(), aheadEnd.x(), aheadEnd.y(), aheadEnd.z(), want, false, style)
                : new PathSearch(g, exactNow ? P().withMaxFall(1) : columnMode == ColumnClimb.Mode.PROBE ? P().detour() : P(), sx, sy, sz, want, editFirst, style);
        aheadSearch = ahead ? plan.search : null;
        aheadOf = ahead ? follow.path() : null;
        tickBuilt = plan.search;
        if (unstarted != null) {
            altered = plan.search;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.retarget(unstarted, plan.search);
        }
        else if (startWhy != null) io.github.noncontextual.playerecho.brain.control.nav.NavProf.start(plan.search, startWhy, now);
        if (trace.enabled()) trace.start(p, plan.search, unstarted != null ? "retarget" : startWhy == null ? "?" : startWhy, sx, sy, sz, now, traceCtx(p));
        plan.mixedFirst = editFirst && want.y()-sy>P().maxFall();
        trig(follow.path() == null ? 0 : plan.replan ? 10 + plan.replanWhy : partialEnd ? 5 : 6);
        if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, (follow.path() == null ? io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.START : io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH), "search:" + (unstarted != null ? "retarget" : ahead ? "ahead" : follow.path() == null ? "none" : plan.replan ? "replan" + plan.replanWhy : partialEnd ? "partialEnd" : "moved"));
        searches++;
        plan.replanWhy = 0;
        plan.asked = want;
        plan.searchWide = columnMode == ColumnClimb.Mode.PROBE;
        plan.searchFall = 0;
        plan.lastSearch = now;
        plan.replan = false;
    }

    private void advanceSearch(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, LivingEntity target,
                               boolean exactNow, boolean edits, int now) {
        // 连续倒退搭路进行中：已经在跑的搜索先停着（目的地从靶子换成接近点时会起新搜索，搜完换掉正在搭的路，兵从桥头走下去）
        if (plan.search != null && !runner.running(now)) tryInFlightCorridor(g,p,sx,sy,sz,want,target,exactNow,now);
        if (plan.search != null && !runner.running(now)) {
            int grant = NavBudget.resume(p.getUUID(), P(), shared.takeGrant());
            long tS = System.nanoTime();
            int spent = -1;
            var draft = navDraft;
            if (draft != null && draft.expansion != null) {
                if (grant > 0 && !NavBudget.capOn && draft.valid(now, g) && plan.search.grid() instanceof McBlockGrid searchGrid
                        && searchGrid.acceptsExpansion(draft.expansion.grid)) spent = plan.search.commitExpansion(draft.expansion.expansion, grant);
                if (Prof.profile) Prof.count(spent < 0 ? "nav:draftConflict:search" : "nav:draftCommit:search", 1);
            }
            if (spent < 0) {
                long serial = Prof.t0();
                spent = plan.search.step(grant);
                Prof.lap("nav:searchSerial", serial);
            }
            NavBudget.spend(p.getUUID(), spent);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:search", tS);
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) {
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.navStep(grant, plan.search.status(), plan.search.status() == PathSearch.Status.RUNNING);
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.step(plan.search, grant, now);
            }
            if (plan.search.status() != PathSearch.Status.RUNNING) {
                long tR = System.nanoTime();
                resolve(g, p, sx, sy, sz, target, edits, now);
                io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:resolve", tR);
            }
        }
    }

    private void followRoute(McBlockGrid g, ServerPlayer p, Survival.State st, ServerLevel w, Vec3 dest, boolean sprint,
                             LivingEntity target, boolean exactNow, boolean editOk, boolean roadAllowed, PathSearch.Goal want, int sy, LeaderTrail trail, int now) {
        long tSide = System.nanoTime();
        side.step(g, p, want, target, lastDest, bridging(now), editOk, now);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:sideRoute", tSide);
        if (follow.path() == null) {
            // 还没有路、新的搜索在跑：照直线方向先走（§6）；但上一轮刚找不到路（困在台子上之类）就站着看，不朝目标瞎走——
            // 瞎走撞上台边的人 / 生物会被推下去（AC-JUMP：3×3 平台上走向村民，被挤下 6 格，违反跳下规则）
            // 搭上首领旁边那格的路还在找：站着等（边找边走会走出 2 格，路一到手起点就对不上、马上又重找）
            if (now >= plan.giveUpUntil && plan.stuckSince == Integer.MIN_VALUE && !justEdited(p, dest, now) && !exactNow
                    && !(columnMode == ColumnClimb.Mode.PROBE && column.reprobing())) stride(g, p, dest, sprint, false, null, 0);
            else BotInput.proposeFace(p, "nav", target != null && targetAt != null ? targetAt.add(0, target.getEyeHeight(), 0) : dest.add(0, 1.0, 0));
            return;
        }
        if (road(p,dest,roadAllowed,true,now)) return;
        NavDraft draft = navDraft;
        boolean validDraft = draft != null && draft.valid(now, g);
        BridgeQueue.Draft bridge = validDraft ? draft.bridge : null;
        if (NAV_QUEUE && draft != null && draft.bridge != null && !validDraft && Prof.profile)
            Prof.count("nav:draftConflict:bridge", 1);
        if (NAV_QUEUE && queue.bridgeQueue(g, p, follow.path(), follow.index(), now, bridge)) return;
        // 上一 tick 跟路 WALK 步只在转头（BotInput §2）：这一 tick 没走近不算卡住
        PathFollow.Body body = followBody(p, now);
        PathFollow.Drive d = null;
        if (draft != null && draft.follow != null) {
            if (validDraft) d = draft.follow.commit(body);
            if (Prof.profile) Prof.count(d != null ? "nav:draftCommit:cursor" : "nav:draftConflict:cursor", 1);
        }
        long cursorTime = Prof.t0();
        d = follow.advance(g, P(), body, d);
        Prof.lap("nav:cursorSerial", cursorTime);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) { Path fp0 = follow.path(); Path.Step a0 = fp0 == null ? null : fp0.get(follow.index()), b0 = fp0 == null ? null : fp0.get(Math.min(fp0.size() - 1, follow.index() + 1));
            ModLog.LOG.info("[r3l5] {} t{} act={} done={} why={} idx={} pos={},{} here={} next={} sel={} digFace?", p.getName().getString(), now, d.action, d.done, d.why, follow.index(), String.format("%.2f", p.getX()), String.format("%.2f", p.getZ()), a0, b0, p.getInventory().getSelectedSlot()); }
        if (io.github.noncontextual.playerecho.brain.control.route.ExecLog.ON) io.github.noncontextual.playerecho.brain.control.route.ExecLog.follow(follow.exec, p.getName().getString(), follow.path(), follow.index(), d.done, now,
                g.swim() == null ? io.github.noncontextual.playerecho.brain.control.route.Primitives.SWIM : g.swim().ticksPerBlock());
        if (d.replan) {
            // 垫高看门狗要求重找（40 tick 脚高没升，AC-STUCK-3）：这一格 PILLAR_BAN tick 内不再垫、换一条路，同一处记一次垫柱失败（end_campaign §2.1b）
            boolean pillarStuck = d.action == PathFollow.Action.PILLAR;
            Path stuckPath = follow.path();
            if (d.why == 1) {
                devPath = stuckPath;
                devIdx = follow.index();
                devAt = now;
            }
            if (InputSession.debug) {
                Path fp = follow.path();
                Path.Step a = fp.get(follow.index()), b = fp.get(Math.min(fp.size() - 1, follow.index() + 1));
                ModLog.LOG.info("[nav] {} follow asks to replan at index {} why={} pos={},{},{} here={},{},{} {} next={},{},{} {}{}", p.getName().getString(), follow.index(), d.why,
                        String.format(java.util.Locale.ROOT, "%.2f", p.getX()), String.format(java.util.Locale.ROOT, "%.2f", p.getY()), String.format(java.util.Locale.ROOT, "%.2f", p.getZ()),
                        a.x(), a.y(), a.z(), a.kind(), b.x(), b.y(), b.z(), b.kind(), d.why == 1 ? offPath.text(p, b) : "");
            }
            if (trace.enabled()) {
                Path.Step a = stuckPath.get(follow.index()), b = stuckPath.get(Math.min(stuckPath.size() - 1, follow.index() + 1));
                trace.event(p, now, String.format(java.util.Locale.ROOT, "R %d %d/%d %.2f,%.2f,%.2f here=%d,%d,%d next=%s@%d,%d,%d act=%s", d.why, follow.index(), stuckPath.size(),
                        p.getX(), p.getY(), p.getZ(), a.x(), a.y(), a.z(), b.kind(), b.x(), b.y(), b.z(), d.action));
            }
            Path.Step failHere = stuckPath == null ? null : stuckPath.get(Math.min(stuckPath.size() - 1, follow.index()));
            Path.Step failNext = stuckPath == null ? null : stuckPath.get(Math.min(stuckPath.size() - 1, follow.index() + 1));
            // W1 计数（nav_batch3 §2）：看门狗丢路按原因、下一步是不是水路步骤（开关开关都记，A/B 直接比）
            if (d.why > 0 && d.why < drops.length) {
                drops[d.why]++;
                if (failNext != null && failNext.kind() == Moves.Kind.SWIM) {
                    swimDrops[d.why]++;
                    io.github.noncontextual.playerecho.brain.control.nav.NavProf.note(WATER_DROP_KEYS[d.why]);
                }
            }
            // Q1 c（nav_batch3 §4）：持名额者在前 LANE_STEPS 步内被挤开（N3 接回；名额的进展计时不因此重置）
            if (d.why == 1 && follow.index() <= LANE_STEPS && ClimbSlots.TABLE.holds(p.getUUID())) {
                holderShoves++;
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:holderShove");
            }
            // 足迹上这一步走不通（不是被挤偏）：下次直接起 A*，不再接同一段足迹
            trails.watchdog(stuckPath, d.why, now);
            plan.invalidate(PlanState.Reason.WATCHDOG, now, d.why);
            if (pillarStuck) pillarFailed(p, new BlockPos(d.ax, d.ay, d.az), false, now);
            else {
                // 搭路看门狗（放不下：有人 / 盔甲架站着、不可替换格）：放掉桥头认领，后面的兵不再等这个桥头（S3-1 B1）
                if (d.why == 3 && d.action == PathFollow.Action.BRIDGE) {
                    BridgeQueue.release(p.getUUID());
                    // 看门狗就是放块原子的外部耐心：(PLACE, 格) 与失败格（placeCellFailed）两边都写
                    placeAtom(new BlockPos(d.ax, d.ay, d.az), p).fail("stuck", now);
                    // 连续搭路时卡住的可能是后面一步的块：失败边记在要放 (ax, ay, az) 的那一步上
                    int k = editStep(stuckPath, follow.index(), Moves.pack(d.ax, d.ay, d.az));
                    if (k > 0) {
                        failHere = stuckPath.get(k - 1);
                        failNext = stuckPath.get(k);
                    }
                }
                // 偏离（被推开）不是这一步走不通，不记失败边，只计数
                stepFailed(p, d.why == 1 ? null : failHere, failNext, now);
            }
            if (justEdited(p, dest, now)) BotInput.proposeFace(p, "nav", dest.add(0, 1.0, 0));
            else stride(g, p, dest, sprint, false, null, 0);
            return;
        }
        if (d.done && BRIDGE_RUN && bridging(now) && runner.at() != null && p.onGround() && (runner.ux() != 0 || runner.uz() != 0)
                && p.level().getBlockState(runner.at()).canBeReplaced() && Math.abs(p.getBlockY() - runner.at().getY() - 1) <= 0
                && Math.hypot(runner.at().getX() + 0.5 - p.getX(), runner.at().getZ() + 0.5 - p.getZ()) < 1.3) {
            // 路径的最后一步是还没放上的搭路块：身体中心一越过边缘 PathFollow 就算走到了，连续搭路得接着把这一块放完（0.8.0 part 9：
            // 开环瞄准下越边后才点上，最后一块原来会落到逐块执行、转身去放，AC-BRIDGE-5 夹角 118° / 站住 29 tick）
            runner.run(p, runner.ux(), runner.uz(), runner.at(), now);
            return;
        }
        if (d.done && trail != null && trails.wantsExtend(trail)) {
            // 走到足迹的尽头、首领又往前走了：接着往后拼；拼不上（断点、跳坑）就起 A*
            if (!trails.extend(g, trail, now)) {
                trails.miss(now);
                plan.invalidate(PlanState.Reason.TRAIL_END, now);
            }
            stride(g, p, dest, sprint, false, null, 0);
            return;
        }
        if (d.done) {
            double off = Math.hypot(dest.x - p.getX(), dest.z - p.getZ());
            // W5 P0-2：到达也看高差（起点格在终点那一层 ±1 以内），正上方 / 正下方十几格不算到
            boolean near = off <= want.radius() + 1 && want.level(sy);
            if (follow.path().complete() && near) m0.arrived(now);
            if (!follow.path().complete()) {
                plan.invalidate(PlanState.Reason.DONE_PARTIAL, now);
            }
            // 路径到头后又被带出目标半径（转头慢时身体扫掠把 W 换成斜走）：重找，不只朝站位直线走（直线可能穿过营火被拦下、一直不按键）
            else if (!near && now - plan.lastSearch >= P().repathEvery()) {
                plan.invalidate(PlanState.Reason.DONE_DRIFT, now);
            }
            else if (off > 0.5) {
                if (off < doneBest - 0.05) {
                    doneBest = off;
                    doneStall = 0;
                } else if (++doneStall >= P().stuckTicks() && !forceStrict) {
                    // 在目标半径内但直线走不近：改按精确站位找一条绕开危险格的路
                    forceStrict = true;
                    plan.invalidate(PlanState.Reason.DONE_STALL, now);
                }
            }
            if (justEdited(p, dest, now)) BotInput.proposeFace(p, "nav", dest.add(0, 1.0, 0));
            // 上面的卡住分支可能刚 follow.clear()（路径为 null，原来 NPE 让兵整个出错被移除）
            else if (off < 1.0 && follow.path() != null && hasEdits(follow.path())) Walk.walk(p, dest, false, false, true);   // 垫 / 搭上来以后在格里对中：潜行着挪，不冲过头（原版潜行不走下边缘）
            else stride(g, p, dest, sprint, false, null, 0);
            return;
        }
        doneStall = 0;
        doneBest = Double.POSITIVE_INFINITY;
        BotInput in = BotInput.of(p);
        // 血量按当前算：路上挨了打、吸收没了、前一跳已经摔过，后面的落差就不再放行（PathFollow 卡住后会重找）
        in.fallLimit = plan.pathFall > 0 ? Math.min(plan.pathFall, jumpLimit(p, plan.pathEmergency)) : 0;
        boolean df0 = digFace(p, now);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-df] {} t{} digFace={}", p.getName().getString(), now, df0);
        if (!df0) return;
        try {
            pathStride = true;
            steps.execute(g, p, st, w, d, sprint, now);
        } finally {
            pathStride = false;
            // 下一 tick HEAD 按实际朝向复查危险时沿用这一 tick 放行的落差（B1b，BotInput.head）。只给声明了离开的那一步（ledge_guard §2）：
            // 原来跳下搜索出的路整条每 tick 都带着 pathFall，路上一处下落让整段路的靠边保护都关掉
            in.approvedFall = in.lastApprovedFall = in.leg == LedgeGuard.Leg.LEAVE ? in.fallLimit : 0;
            in.fallLimit = 0;
        }
    }

    /** 路上有只有潜水者走得了的水路步骤（一格高、或换不了气）：不共享给别的兵（swimming.md §B） */
    private static boolean diverOnly(McBlockGrid g, Path path) {
        if (!io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.diver(g)) return false;
        for (Path.Step st : path.steps())
            if (st.kind() == Moves.Kind.SWIM && (!io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.waterBody(g, st.x(), st.y(), st.z())
                    || io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.covered(g, st.x(), st.y(), st.z()))) return true;
        return false;
    }

    /** 采纳一条路时的游泳计数（剖析开时）：水里的搜索次数与节点数、带水下段的路、被气挡掉的边 */
    private static void swimPlanned(McBlockGrid g, PathSearch s, Path path) {
        if (!io.github.noncontextual.playerecho.brain.core.Prof.profile || g.swim() == null) return;
        boolean wet = false, dive = false;
        for (Path.Step st : path.steps()) {
            if (st.kind() != Moves.Kind.SWIM) continue;
            wet = true;
            if (io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.covered(g, st.x(), st.y(), st.z())) dive = true;
        }
        if (!wet) return;
        io.github.noncontextual.playerecho.brain.core.Prof.count("nav:swim:search", 1);
        io.github.noncontextual.playerecho.brain.core.Prof.count("nav:swim:nodes", s.expanded());
        if (s.airRefused() > 0) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:swim:airRefused", s.airRefused());
        if (dive) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:swim:divePlanned", 1);
    }

    /** 共享路的阵营（SharedRouting.faction；gametest mixin @Shadow 按名绑定本方法） */
    private String sharedFaction(ServerPlayer player) {
        return host.sharedFaction(player);
    }

    /** 飞行中借走廊（SharedRouting.inFlight；gametest SharedPublicationNavigatorMixin 注入本方法 HEAD / RETURN） */
    private boolean tryInFlightCorridor(McBlockGrid grid,ServerPlayer player,int sx,int sy,int sz,
                                        PathSearch.Goal want,LivingEntity target,boolean exact,int now) {
        return NAV_SHARED && shared.inFlight(grid,player,sx,sy,sz,want,target,exact,now);
    }

    /** 采用一条共享路后"想下去"（DESCEND.md §3 第 2 条）：目标低于直接跳下的上限、路步数 > 3 × 水平距离 + 20 就想下去，否则之前的"想下去"作废 */
    private void descendAfter(ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, Path route, int now) {
        double horizontal = Math.hypot(want.x() - sx, want.z() - sz);
        // O11 第 2 批由 M0 移动意图的候选比较取代，暂不合并（docs/design/movement_fit_o11.md §2.7 M0）
        if (want.y() < sy - Math.max(P().maxFall(), jumpLimit(p, false)) && io.github.noncontextual.playerecho.brain.control.route.RouteParams.descendDetour(route.size(), horizontal)) wantDescend(p, now);
        else descendAt = Integer.MIN_VALUE;
    }

    /**
     * 搜索结束：找到 / 有进展的部分路径就跟随；否则依次试改朝目标格、困住时跳下（按跳下规则，NAVIGATION.md §3.4）、第二阶段（挖 / 搭）；
     * 都不行就原地等。跳下排在挖 / 搭之前：挖是最后手段
     */
    private void resolve(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, LivingEntity target, boolean edits, int now) {
        PathSearch s = plan.search;
        plan.search = null;
        if (tickBuilt == s) tickBuilt = null;
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.end(s);
        trace.end(p, s, now);
        boolean initialMixed=plan.mixedFirst;plan.mixedFirst=false;
        if (InputSession.debug) log(p, s);
        // E4：第二阶段穷尽却只展开了起点（0.8.9 实机 733 / 754 次）：列出起点的每条边与被丢的原因、没有边时各方向的格子分类
        if (InputSession.debug && s.edits() && s.status() == PathSearch.Status.EXHAUSTED && s.expanded() <= 1)
            ModLog.LOG.info("[nav] {} phase2 start-only: pos={} onGround={} {}", p.getName().getString(), p.position(), p.onGround(), s.explainStart());
        if (InputSession.debug) ModLog.LOG.info("[nav] {} resolve now={} runTick={} path={} edits={}", p.getName().getString(), now, runner.lastTick(), follow.path() != null, follow.path() != null && hasEdits(follow.path()));
        if (s == aheadSearch) {
            // 提前规划的下一段：当前路没换过、下一段有进展就接在当前路后面；否则丢掉（走到头时照常再搜）
            aheadSearch = null;
            Path cur = follow.path(), next = s.path();
            if (cur != null && cur == aheadOf && s.progressed() && !hasEdits(next) && next.size() > 1) {
                java.util.List<Path.Step> steps = new java.util.ArrayList<>(cur.steps().subList(follow.index(), cur.size()));
                steps.addAll(next.steps().subList(1, next.size()));
                plan.adopt(new Path(steps, next.complete()), PlanState.Source.RESOLVE, s.goal(), null, now);
                aheadSplices++;
            }
            aheadOf = null;
            return;
        }
        Path result = s.path();
        boolean compared = false;
        if (s == cmpSearch) {
            // 比价的第二阶段搜索跑完：完整且比走路的路便宜才用挖 / 搭的路，否则用走路的
            boolean dig = m0.digVerdict(cmpWalk, s, result, now);
            if (io.github.noncontextual.playerecho.brain.control.route.RouteScorer.SHADOW)
                ShadowHost.navCompare(p, "nav.digCompare", dig, cmpWalkPath, remainingWalk(cmpWalkPath, 0),
                        result, remainingWalk(result, 0), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p));
            if (InputSession.debug) ModLog.LOG.info("[nav] {} dig compare: walk {} steps cost={} vs edit {} {} cost={} -> {}", p.getName().getString(),
                    cmpWalkPath.size(), String.format(java.util.Locale.ROOT, "%.1f", cmpWalk.cost()), s.status(), result.size(),
                    String.format(java.util.Locale.ROOT, "%.1f", s.cost()), dig ? "dig" : "walk");
            if (!dig) {
                s = cmpWalk;
                result = cmpWalkPath;
            }
            compared = true;
        }
        cmpSearch = cmpWalk = null;
        cmpWalkPath = null;
        if (s == upWalk) {
            // F1 反向比价跑完：M0 裁决（只走路的路完整且代价更低就走，否则用存着的改地形路；输家进失败记忆，同一处 TTL 内不再比）
            boolean walk = m0.upVerdict(upEdit, upEditPath, s, result, now);
            if (io.github.noncontextual.playerecho.brain.control.route.RouteScorer.SHADOW)
                ShadowHost.navCompare(p, "nav.upCompare", !walk, result, remainingWalk(result, 0),
                        upEditPath, remainingWalk(upEditPath, 0), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p));
            if (InputSession.debug) ModLog.LOG.info("[nav] {} up compare: edit {} steps cost={} vs walk {} {} cost={} -> {}", p.getName().getString(),
                    upEditPath.size(), String.format(java.util.Locale.ROOT, "%.1f", upEdit.cost()), s.status(), result.size(),
                    String.format(java.util.Locale.ROOT, "%.1f", s.cost()), walk ? "walk" : "edit");
            if (walk) plan.climbEditFor = null;
            else {
                s = upEdit;
                result = upEditPath;
            }
            compared = true;
        }
        upWalk = upEdit = null;
        upEditPath = null;
        if (!compared && initialMixed && upCompare(g, p, s, result, sx, sy, sz, now)) return;
        // 爬回去的 PROBE（ColumnClimb）：只认完整的走路路（已有的楼梯 / 梯子 / 藤蔓）；没找到就交回 ColumnClimb 选列，不跑回退链、不比挖路
        if (columnMode == ColumnClimb.Mode.PROBE && target == null && !s.edits()) {
            // 找到的路比垫上去慢太多（远处的梯子 / 楼梯）按没找到算：照样交回选列
            if (!result.complete() || !column.walkFound(s.cost(), now)) {
                column.walkMissed();
                if (trace.enabled()) trace.event(p, now, "C column walkMissed " + s.status() + " complete=" + result.complete());
                return;
            }
            compared = true;
        }
        // R1 b（nav_batch3 §1）：没有战斗目标的搜索撞节点上限只到半截：记下这一处（目标、起点、tick），20 tick 内同一处不再起整条搜索
        if (target == null && s.status() == PathSearch.Status.PARTIAL) markCap(s, result, now);
        // 快速合并规划没到终点时仍找远路；缺方块不能把远处已有的梯子 / 楼梯当作不存在。
        boolean holder = NAV_CLIMB_SLOTS && target == null && climbMode == ClimbMode.NONE && ClimbSlots.TABLE.holds(p.getUUID());
        // AI 助手代定（red_ledger §7，AC-CLIMB-LANE-1）：持有者从等候圈出发、第一条往上搭的搜索撞节点上限，半截路已经朝柱子走近 ≥ CLIMB_PARTIAL_GAIN 格：
        // 不是「搭不上去」，照半截路走近了再找（不让名额、不跑放宽搜索、不计 N5 的失败）；没走近的半截路与没路照 N5
        boolean approach = holder && initialMixed && s.status() == PathSearch.Status.PARTIAL && !result.complete()
                && Math.hypot(sx - s.goal().x(), sz - s.goal().z()) - Math.hypot(result.last().x() - s.goal().x(), result.last().z() - s.goal().z()) >= CLIMB_PARTIAL_GAIN;
        if (approach) {
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:partialApproach");
            if (trace.enabled()) trace.event(p, now, "C partialApproach");
        }
        if(initialMixed&&!result.complete()&&!approach){
            // N5（nav_backoff.md §8）：持搭上去名额的兵往上搭的搜索没到终点（撞上限 / 没路）：让出名额、转等，不跑放宽搜索
            // 没人在等时第一次照旧（同一处偶尔一次没到不改行为，≤ climbSlots 的一组和改前一样，AC-CLIMB-SLOTS-2），连着第二次才让
            if (holder) failedClimbChains++;
            // AI 助手代定（red_ledger §8，AC-CLIMB-LANE-1）：持有者已在柱子 CLIMB_DEEP_NEAR 格内、往上搭的搜索是撞节点上限（不是没路）、这是头一次：
            // 不让名额，原地用 4 倍节点再找一次带改地形的路（六根柱子挤在一起时 4000 个节点常差一点：同一圈别的兵 18–3367 个找到）。只这一次，再不成照 N5 让
            if (holder && failedClimbChains == 1 && s.status() == PathSearch.Status.PARTIAL && editOk && host.terrainAllowed(p)
                    && Math.hypot(sx - s.goal().x(), sz - s.goal().z()) <= CLIMB_DEEP_NEAR) {
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:holderDeep");
                if (trace.enabled()) trace.event(p, now, "C holderDeep");
                plan.searchWide = true; plan.searchFall = 0; plan.searchEmergency = false;
                plan.search = new PathSearch(g, P().detour(), sx, sy, sz, s.goal(), true, style);
                started(p, "fallback:holderDeep", sx, sy, sz, now);
                return;
            }
            if (holder && (failedClimbChains >= 2 || ClimbSlots.TABLE.othersWaiting(p.getUUID(), now)) && ClimbSlots.TABLE.yieldSlot(p.getUUID(), now)) {
                climbYields++;
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:yieldChain");
                if (trace.enabled()) trace.event(p, now, "C yieldChain " + s.status());
                return;
            }
            wideFallbacks++;
            plan.searchWide=true;plan.searchFall=0;plan.searchEmergency=false;
            plan.search=new PathSearch(g,P().detour(),sx,sy,sz,s.goal(),false,style);
            started(p, "fallback:mixedWide", sx, sy, sz, now);
            return;
        }
        // 第二阶段的部分路径把块用光了还没到：照着走只会在半路断粮，当作没路（安全地停下等，或换别的路）
        boolean starved = s.edits() && !result.complete() && g.blocks() != Integer.MAX_VALUE && s.used() >= g.blocks();
        // 已经走到高台脚下：只走路的部分路不升高、水平也走不出 SHORT_PARTIAL 格，不算进展，能改地形就直接跑第二阶段
        //（AC-BRIDGE-14：台脚下按一两格长的部分路来回走 10 段、重找 10 次，300 tick 才开始垫；AI 助手 11-01 与垫柱点认领一起恢复）
        if (!s.edits() && plan.searchFall == 0 && !result.complete() && s.goal().y() - sy > P().maxFall() && result.last().y() <= sy
                && Math.hypot(result.last().x() - sx, result.last().z() - sz) <= SHORT_PARTIAL && editOk && host.terrainAllowed(p)) {
            trig(9);
            plan.search = new PathSearch(g, P(), sx, sy, sz, s.goal(), true, style);
            started(p, "fallback:shortPartialEdit", sx, sy, sz, now);
            return;
        }
        Path.Step firstPillar = s.progressed() && !starved && s.edits() && pillarClaim == Long.MIN_VALUE ? PillarClaims.firstPillar(result) : null;
        if (firstPillar != null && !PillarClaims.takenByOther(WorldScope.id(p), p.getUUID(), PillarClaims.column(firstPillar.x(), firstPillar.z()), now)) {
            // 第一条带垫柱的路：认领它第一个垫柱步所在的列（TR1208 F2：不再要求目标高出 maxFall）
            pillarClaim = PillarClaims.column(firstPillar.x(), firstPillar.z());
            PillarClaims.claim(WorldScope.id(p), p.getUUID(), pillarClaim, now);
        }
        if (plan.searchFall == 0 && !plan.searchWide && s.needsDetour()) {
            plan.searchWide = true;
            plan.search = new PathSearch(g, P().detour(), sx, sy, sz, s.goal(), false, style);
            started(p, "fallback:detour", sx, sy, sz, now);
            return;
        }
        // 允许跳下的搜索只给出半截路、且终点比目标低出正常下落上限以上：跨沟时这是"往沟底靠近"，下去就上不来，不接受，
        // 转下面的搭路阶段（BRIDGE-13：人群里等桥的兵照半截路跳进 8 格深的沟，11-05）
        boolean pitPartial = plan.searchFall > 0 && result != null && !result.complete() && result.last().y() < s.goal().y() - P().maxFall();
        // 同层过沟：只走路的部分路停在离起点 SHORT_PARTIAL 格内、不升高 = 已经站在沟边，不算进展，走下面的回退链（跳下 → 搭路）；
        // 否则每 1–2 tick 接受一条 1–2 步的半截路、永远进不了搭路阶段（BRIDGE-13 diag3：同一兵 phase1 EXHAUSTED 738 节点反复，11-05）
        boolean edgePartial = !s.edits() && !result.complete() && (plan.searchFall == 0 ? result.last().y() <= sy : result.last().y() >= sy && editOk && host.terrainAllowed(p)) // SUITE1207 回归修复 D1
                && Math.hypot(result.last().x() - sx, result.last().z() - sz) <= SHORT_PARTIAL || s.enclosed() && editOk && host.terrainAllowed(p); // TR1208 F1
        // 搜完了整片能到的地方、半截路停在水里（N21 repro：对岸上不去）：照走只会游到对岸墙下泡着，不接受（不下水，等 / 换别的做法，例如飞）
        // 穿过比搜索盒长的水下通道、停在盒外出口的那一段（swimming.md §3）不是「只通到水里」：走到那里接着搜
        boolean wetEnd = SwimControl.wetDeadEnd(result, s.status()) && !s.outside(result.last().x(), result.last().y(), result.last().z());
        if (!compared && digCompare(g, p, s, result, sx, sy, sz, now)) return;
        if (s.progressed() && !starved && !pitPartial && !edgePartial && !wetEnd) {
            // 第一阶段的路也可能带砍网（S3-1 D2）：带改地形步骤的路不共享
            if (NAV_SHARED && target == null && plan.searchFall == 0 && !s.edits() && !hasEdits(result) && !diverOnly(g, result)) shared.publish(p, s, result, now);
            swimPlanned(g, s, result);
            boolean climb = s.edits() && result.complete() && s.goal().y() - sy > P().maxFall();
            trig(result.complete() ? (s.edits() ? 17 : 18) : 19);
            if (trace.enabled()) trace.event(p, now, "A " + (result.complete() ? (s.edits() ? 17 : 18) : 19));
            Path adopted = result;
            // navfix：Retarget 留下 / 重起过的追敌搜索跑完时兵多半已经不在路头（等额度期间照直线走了）：脚下正好是路上一格就从那里接上，
            // 免得下一 tick 判偏离、把刚到手的路丢掉重找（trig 11）。别的搜索照原样采用；剖析开着时开关开 / 关都记 staleHead 供 A/B
            // W5 P0-1：接头对所有搜索结果都做（原先只做 Retarget 改过生命周期的追敌搜索）
            boolean profiled = io.github.noncontextual.playerecho.brain.core.Prof.profile;
            if (Retarget.on || profiled && target != null) {
                boolean stale = Retarget.staleHead(g, result, p.getX(), p.getY(), p.getZ(), p.onGround(), P().deviation());
                Path joined = stale && Retarget.on && Moves.standable(g, sx, sy, sz) ? Retarget.joinHead(result, sx, sy, sz) : null;
                // W5R-S3
                if (joined == null && stale && Retarget.on && Moves.standable(g, sx, sy, sz)) joined = Retarget.bridgeHead(g, P(), result, sx, sy, sz);
                if (joined != null) adopted = joined;
                if (target != null) io.github.noncontextual.playerecho.brain.control.nav.NavProf.adopt(stale, joined != null);
            }
            altered = null;
            // 台上的半截路（B1）：照着走，但"想下去"保留、困住照计时——改前采纳任何半截路都把"想下去"作废、清掉困住计时，
            // 兵在台边反复拿到通向台边的半截路，Descend 与紧急跳下都等不到（0.8.9 实机 y=90 → 73，research/idle_ring_1107 §2.1）
            boolean ledge = PlanState.ledgePartial(result.complete(), result.last().y(), sy, s.goal().y(), P().maxFall());
            int stuckWas = plan.stuckSince;
            Vec3 stuckPosWas = plan.stuckPos;
            plan.adopt(adopted, climb ? PlanState.Source.RESOLVE_CLIMB : PlanState.Source.RESOLVE, s.goal(), null, now);
            if (target != null && result.complete()) {
                chasePath = adopted;
                chaseGoal = s.goal();
                chaseAt = now;
            }
            if (target == null && result.complete() && hasEdits(result)) {
                failedClimbChains = 0;
                reusePath = adopted;
                reuseGoal = plan.asked != null ? plan.asked : s.goal();
                reuseAt = now;
            }
            // R1：没有战斗目标的走路路（完整或半截）记下来，被挤开时接回；半截路同时记一处限流
            if (target == null && !hasEdits(adopted)) {
                walkPath = adopted;
                walkGoal = s.goal();
                walkAsked = plan.asked != null ? plan.asked : s.goal();
                walkAt = now;
                if (!result.complete()) markCap(s, result, now);
            }
            if (ledge) plan.holdStuck(now, p.position(), stuckWas, stuckPosWas);
            // 绕远路下山：目标低于直接跳下的上限、路径步数 > 3 × 水平距离 + 20（DESCEND.md §3 第 2 条）
            double h = Math.hypot(s.goal().x() - sx, s.goal().z() - sz);
            // O11 第 2 批由 M0 移动意图的候选比较取代，暂不合并（docs/design/movement_fit_o11.md §2.7 M0）
            if (target == null && result.complete() && result.size() > io.github.noncontextual.playerecho.brain.control.route.RouteParams.RELAY_DETOUR * h) relayMissAt = now;
            if (ledge || s.goal().y() < sy - Math.max(P().maxFall(), jumpLimit(p, false)) && io.github.noncontextual.playerecho.brain.control.route.RouteParams.descendDetour(result.size(), h)) wantDescend(p, now);
            // 找到了安全的路（完整的，或把高差缩进正常下落的半截路，不是绕远路）：之前的"想下去"作废
            else descendAt = Integer.MIN_VALUE;
            return;
        }
        if (target == null) relayMissAt = now;
        // O11 M4：只走路的细搜索放宽到 ±72 之后仍没找到能用的路（或往粗路线路标的搜索失败）：不原地重试，要粗路线、改搜沿线的下一个路标；往路标也失败 = 报告这一段走不通、换路（§2.5）
        int[] coarseAt = CoarseLeg.ON && plan.searchFall == 0 && !s.edits() && coarse.active() ? coarse.failed(CoarseRoute.of(p.level()), host.coarseGroup(p), sx, sy, sz, g, now) : null;
        if (coarseAt != null) {
            plan.search = new PathSearch(g, P(), sx, sy, sz, new PathSearch.Goal(coarseAt[0], coarseAt[1], coarseAt[2], 2), false, style);
            plan.searchWide = false;
            started(p, "fallback:coarse", sx, sy, sz, now);
            return;
        }
        PathSearch.Goal exact = target == null || targetAt == null || s.goal().strict() ? null : goal(g, targetAt, true);
        // 跳下规则：平时伤害 < 10% 当前血量；紧急（a、b，或困住 ≥ stuckTicks）且没有能用的下高处做法时，落地后留够血就行（NAVIGATION.md §3.4）
        boolean emergency = !descendTool && (emergencySignal || plan.stuckSince != Integer.MIN_VALUE && now - plan.stuckSince >= stuckTicks());
        int fall = s.edits() || plan.searchFall > 0 ? 0 : jumpLimit(p, emergency);
        if (exact != null && exact.strict()) {
            plan.search = new PathSearch(plan.searchFall > 0 ? jumpGrid(p, plan.searchEmergency) : g, plan.searchFall > 0 ? P().withMaxFall(plan.searchFall) : P(), sx, sy, sz, exact, false, style);
            started(p, "fallback:exactTarget", sx, sy, sz, now);
        } else if (!s.edits() && plan.searchFall == 0 && (fall > P().maxFall() || emergency)) {
            // 每一步下落再按落点（干草、床……）与规则判
            if (InputSession.debug) ModLog.LOG.info("[nav] {} jump search limit={} emergency={} (signal={} stuck={} tool={})", p.getName().getString(), fall,
                    emergency, emergencySignal, plan.stuckSince == Integer.MIN_VALUE ? -1 : now - plan.stuckSince, descendTool);
            plan.search = new PathSearch(jumpGrid(p, emergency), P().withMaxFall(Math.max(fall, P().maxFall())), sx, sy, sz, s.goal(), false, style);
            plan.searchFall = Math.max(fall, P().maxFall() + 1);
            plan.searchEmergency = emergency;
            started(p, "fallback:jump", sx, sy, sz, now);
        } else if (editOk && !s.edits() && host.terrainAllowed(p)) {
            plan.search = new PathSearch(g, P(), sx, sy, sz, s.goal(), true, style);
            plan.searchFall = 0;
            started(p, "fallback:edit", sx, sy, sz, now);
        } else if (CoarseLeg.ON && coarse.walkOnly()) {
            // W5 r4：粗层还没出确定结果（在算 / 被限额挡下 / 未评估）：只走路的回退链走完不报到不了、不原地等，下一 tick 接着（粗层结果出来再定挖不挖）
            plan.replan = true;
        } else {
            if (InputSession.debug) ModLog.LOG.info("[nav] {} fallback end: editOk={} searchEdits={} terrain={} searchFall={} leaderTrip={}", p.getName().getString(),
                    editOk, s.edits(), host.terrainAllowed(p), plan.searchFall, leaderTrip);
            noPath(p, s.goal(), sy, now);
        }
    }

    /** 没路：报到不了、原地等（回退链走完，或 W5-7 终点封死） */
    private void noPath(ServerPlayer p, PathSearch.Goal goal, int sy, int now) {
        plan.invalidate(PlanState.Reason.NO_PATH, now, p.position(), goal);
        // M0 #26：报到不了，同一目的地 TTL 内不原地同框重试（取代 giveUpTicks 后重找）
        m0.unreachable(lastDest, now);
        m0.holdUntil = plan.giveUpUntil;
        if (trace.enabled()) trace.event(p, now, "W nopath");
        // 目标在下方超过 maxFall：想下去（DESCEND.md §3 第 1 条）
        if (goal.y() < sy - P().maxFall()) wantDescend(p, now);
        releaseClaim(p);
        noPathClimb(p, goal, sy, now);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} no path, wait {} ticks", p.getName().getString(), GroundIntent.holdTicks());
    }

    /** 卡住兜底（D）：返回 true = 这一 tick 在朝目的地挖 / 走进挖开的格（不再寻路、走路） */
    private boolean stuckDig(McBlockGrid g, ServerPlayer p, Vec3 dest, boolean going, int now) {
        boolean ok = stuckDigOk && going && host.digAllowed(p);
        stuckDigOk = false;
        if (unsticker.forcedActive()) {
            // 兜底起的这一步还在做：命令技能 / 打法这一 tick 没先调 unstick 时由这里接着做
            if (!ok) return false;
            return unsticker.ranThisTick(now) || unsticker.unstick(p, stuckAim(dest, airAsked));
        }
        Vec3 aim = stuckAim(dest, airAsked);
        double dx = aim.x - p.getX(), dy = aim.y - p.getY(), dz = aim.z - p.getZ(), dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (unsticker.takeForcedEnd()) stuckEdit = stepOpened(m0, stuckWatch, p.getX(), p.getZ(), dist, now, editTick);
        // 在往还没到的目的地走：着地、离目的地 3 格以外（近战触及），不在改地形（兜底自己这一步不算）/ 倒退搭路 / 排队 / 爬梯
        boolean active = ok && p.onGround() && !p.isPassenger() && dist > 3 && !editingElse(now, editTick, stuckEdit) && !bridging(now) && !queued(now) && !climbing(now);
        if (!stuckWatch.tick(p.getX(), p.getZ(), dist, active, now)) return false;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} stuck {} ticks (dist {}), dig toward {}", p.getName().getString(), stuckWatch.delay(),
                String.format(java.util.Locale.ROOT, "%.1f", dist), aim);
        boolean dug = unsticker.digToward(p, g, aim, now);
        // 挖不开（四面都是硬名单 / 没有要挖的）：从现在重新计时，不每 tick 再找
        stuckWatch.anchor(p.getX(), p.getZ(), dist, now);
        if (dug) plan.invalidate(PlanState.Reason.UNSTICK);
        return dug;
    }

    /** 兜底挖开的一步刚结束（W5-4，W5.md「W5 L2b 落地」）：到不了的记忆作废、STUCK_DIG_CHAIN tick 后接着挖；返回这一步的 editTick */
    public static int stepOpened(GroundIntent m0, io.github.noncontextual.playerecho.brain.control.nav.StuckWatch w, double x, double z, double dist, int now, int editTick) {
        m0.release();
        w.rearm(x, z, dist, now, STUCK_DIG_CHAIN);
        return editTick;
    }

    /** 卡住判据的「40 tick 内改过地形」，兜底自己上一步的挖掘（ownEdit）不算（W5-4） */
    public static boolean editingElse(int now, int editTick, int ownEdit) {
        return now - editTick <= 40 && editTick != ownEdit;
    }

    /**
     * 挖 / 绕比价的复查（A，11-08 GameTest：出兵当 tick 第一次规划时镐还没到手，挖直线估价是 +∞，走路的路采用后追敌的"旧路走完一半再换"一直不重找，
     * 兵照着绕 20 格的路走向缺口）：跟着一条只走路的完整路时每 CMP_RECHECK tick（按兵错峰）算一次从脚下起的挖直线估价，
     * 比剩下这段路的走路耗时（Navigator.remainingWalk，只计疾跑 / 斜走 / 跳上，偏低）还便宜就要求重找，重找的走路结果照常进比价。
     * 同一目标（2 格内）比输过（M0 失败记忆）不复查
     */
    private boolean digRecheck(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, int now) {
        Path fp = follow.path();
        if (fp == null || !fp.complete() || hasEdits(fp) || plan.search != null || plan.replan || !editOk || !host.terrainAllowed(p)) return false;
        if ((now + phase) % CMP_RECHECK != 0) return false;
        if (m0.digQuiet(want, P().goalMoved(), now)) return false;
        double rest = remainingWalk(fp, follow.index());
        double est = g.readOnly(() -> PathSearch.digLine(g, P(), style, sx, sy, sz, want));
        if (!m0.digWorth(want, rest, est, now)) return false;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} dig recheck: rest of walk {} > dig line {}, replan", p.getName().getString(),
                String.format(java.util.Locale.ROOT, "%.1f", rest), String.format(java.util.Locale.ROOT, "%.1f", est));
        return true;
    }

    static final int CMP_RECHECK = 10;

    /** 路径从第 index 步到终点的走路耗时下界：平走疾跑、斜走 √2 倍、上 1 格按起跳 */
    static double remainingWalk(Path path, int index) {
        return io.github.noncontextual.playerecho.brain.control.route.Primitives.walkTicks(path, index);
    }

    /** 走路的完整路比挖直线的估价贵：存起来、起比价的第二阶段搜索（返回 true，这次 resolve 结束）。改地形不允许、在跳下搜索里、刚比输过同一处时不比 */
    private boolean digCompare(McBlockGrid g, ServerPlayer p, PathSearch s, Path result, int sx, int sy, int sz, int now) {
        if (s.edits() || !result.complete() || plan.searchFall > 0 || !editOk || !host.terrainAllowed(p)) return false;
        if (m0.digQuiet(s.goal(), P().goalMoved(), now)) return false;
        PathSearch.Goal goal = s.goal();
        double est = g.readOnly(() -> PathSearch.digLine(g, P(), style, sx, sy, sz, goal));
        if (!m0.digWorth(goal, s.cost(), est, now)) return false;
        cmpWalk = s;
        cmpWalkPath = result;
        cmpSearch = plan.search = new PathSearch(g, P(), sx, sy, sz, goal, true, style);
        plan.searchFall = 0;
        started(p, "fallback:digCompare", sx, sy, sz, now);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} dig compare start: walk {} steps cost={} > dig line {}", p.getName().getString(), result.size(),
                String.format(java.util.Locale.ROOT, "%.1f", s.cost()), String.format(java.util.Locale.ROOT, "%.1f", est));
        return true;
    }

    /**
     * F1（docs/research/replay_city_hill_1120.md §4.1，作者 11-20「阶梯式挖穿山……不合理」）：目标高出 maxFall、第一条就是改地形搜索（editFirst）
     * 且拿到了带挖 / 放的完整路时，存起来、再起一条只走路的搜索（同一份节点额度），跑完按同一 s.cost() 取便宜的。
     * 改地形搜索的启发 × 13.5 近似贪心，找到的路可以比走路贵几倍（city 录像：挖台阶 1693 对走坡 492），原来只有「先有走路」时才比
     */
    private boolean upCompare(McBlockGrid g, ServerPlayer p, PathSearch s, Path result, int sx, int sy, int sz, int now) {
        // 精确目标（搭上首领旁边那格，exactNow 用 maxFall 1）不比：只走路的那条按 maxFall 3 会往别人柱顶上跳（AC-EDGE-1）
        if (!s.edits() || s.goal().strict() || !result.complete() || !hasEdits(result) || s.goal().y() - sy <= P().maxFall()) return false;
        if (m0.upQuiet(s.goal(), now)) return false;
        upEdit = s;
        upEditPath = result;
        upWalk = plan.search = new PathSearch(g, P(), sx, sy, sz, s.goal(), false, style);
        plan.searchFall = 0;
        started(p, "fallback:upCompare", sx, sy, sz, now);
        return true;
    }

    private void wantDescend(ServerPlayer p, int now) {
        descendAt = now;
        if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.NAVIGATOR, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.GIVE_UP, "descendWanted");
        descendGoal = lastDest;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} wants to descend to {}", p.getName().getString(),
                descendGoal == null ? "-" : descendGoal.toString());
    }

    /** 寻路器想下去（找不到安全的路、目标在下方；或绕远路下山）且还在原处：给 Descend（docs/DESCEND.md §3） */
    public boolean descendWanted(int now, ServerPlayer p) {
        // 现在要去的地方也还在下方（首领回到同一高度、目标上来了就不下去，审计 #7）
        if (lastDest == null || lastDest.y >= p.getY() - P().maxFall()) return false;
        // 目标在脚下 DEEP_BELOW 格以外、路还在找：不等搜索跑完就让 Descend 去（作者 11-15 录像回放：离地 150 格的台面上 50 名兵共用搜索额度，一次搜索几千 tick 跑不完，
        // 搜完之前没人"想下去"，全站着等；真人看一眼脚下就扔珍珠了）。搜出能走的路时 descendAt 照旧作废、Descend 不再开始
        if (plan.search != null && lastDest.y < p.getY() - DEEP_BELOW) return true;
        // 「想下去」在没路的等待期间一直有效（等待长度由 M0 定；原来 giveUpTicks 后重找会再记一次）
        return descendAt != Integer.MIN_VALUE && now - descendAt <= GroundIntent.holdTicks() + 40;
    }

    static final double DEEP_BELOW = 24;

    public String descendDebug(int now) { return NavDebug.descend(this, now); }

    /** "想下去"时的目的地：现在要去的地方 */
    public Vec3 descendGoal() {
        return lastDest != null ? lastDest : descendGoal;
    }

    /** 宿主每 tick：紧急信号（a / b）与身上有没有能用的下高处做法（Descend 最近一次选做法的结果） */
    public void dropSignals(boolean emergency, boolean descendTool) {
        this.emergencySignal = emergency;
        this.descendTool = descendTool;
    }

    /** 这名兵此刻的摔落伤害模型：属性取实际值（含装备修饰），附魔保护点数取实际装备，抗性提升取当前效果 */
    public static io.github.noncontextual.playerecho.brain.core.FallModel fallModel(ServerPlayer p) {
        ServerLevel w = p.level();
        var res = p.getEffect(net.minecraft.world.effect.MobEffects.RESISTANCE);
        return new io.github.noncontextual.playerecho.brain.core.FallModel(p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SAFE_FALL_DISTANCE),
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FALL_DAMAGE_MULTIPLIER),
                net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall()), res == null ? 0 : res.getAmplifier() + 1);
    }

    /** 副手能挡一次致命摔落：判类只经 ItemCaps（信物不算，D-T6） */
    public static boolean totem(ServerPlayer p) {
        return ItemCaps.totem(p.getOffhandItem());
    }

    /** 普通落点上按跳下规则肯跳的最大高度（血量 = 当前血量，不算吸收），最多 riskFall 格 */
    int jumpLimit(ServerPlayer p, boolean emergency) {
        return fallModel(p).maxDistance(rule.budget(p.getHealth(), emergency, totem(p)), P().riskFall());
    }

    /** 困住时的跳下搜索用的网格：每一步下落按落点与跳下规则判 */
    private McBlockGrid jumpGrid(ServerPlayer p, boolean emergency) {
        ServerLevel w = p.level();
        return new McBlockGrid(p, AllyBlocks.guard(host, p, pos -> host.protectsBlock(w, pos), w.getServer().getTickCount(), "nav:keepAlly:plan"), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p))
                .jumpRule(fallModel(p), rule, p.getHealth(), emergency, totem(p))
                .failedEdges(plan.fails, w.getServer().getTickCount());
    }

    private static void log(ServerPlayer p, PathSearch s) {
        Path path = s.path();
        int edits = 0;
        for (Path.Step st : path.steps()) if (st.edits() != null) edits += st.edits().length;
        ModLog.LOG.info("[nav] {} {} phase={} fall={} from={} goal={},{},{}r{} expanded={} steps={} edits={} last={},{},{}", p.getName().getString(),
                s.status(), s.edits() ? 2 : 1, s.fall(), p.blockPosition().toShortString(), s.goal().x(), s.goal().y(), s.goal().z(), s.goal().radius(),
                s.expanded(), path.size(), edits, path.last().x(), path.last().y(), path.last().z());
        if (edits > 0 && path.size() <= 40) {
            StringBuilder sb = new StringBuilder();
            for (Path.Step st : path.steps()) sb.append(' ').append(st.kind()).append('@').append(st.x()).append(',').append(st.y()).append(',').append(st.z());
            ModLog.LOG.info("[nav] {} steps:{}", p.getName().getString(), sb);
        }
    }

    /**
     * 刚垫 / 搭过（20 tick 内）、新路还没接上（换路、路走完、在找路）：不朝目的地直走，只转头（AC-EDGE-1：0.7.8 垫完一格就朝站位按 W，
     * 从柱顶走下去）；目的地就在脚下这一列（离中心 &lt; 1 格）时照走，用来站到格中间
     */
    private boolean justEdited(ServerPlayer p, Vec3 dest, int now) {
        return now - editTick <= 20 && Math.hypot(dest.x - p.getX(), dest.z - p.getZ()) >= 1.0;
    }

    /** within tick 内还在挖 / 搭 / 垫（路径上的改地形步骤）：追的人没靠近，但在往那边开路 */
    public boolean editing(int now, int within) {
        return now - editTick <= within;
    }

    /** 轻档排除（perf_1106 P2）：沿路径走、倒退搭路、20 tick 内改过地形（挖 / 搭 / 垫）、修路、脱困计时或挖出中 */
    public boolean busy(int now) {
        return following() || bridging(now) || editing(now, 20) || roadWork.active() || unsticker.busy();
    }

    /** within tick 内还在挖（朝目标挖墙 / 栏杆、卡住挖出） */
    public boolean mining(int now, int within) {
        return now - mineTick <= within;
    }

    /** 最近垫高失败的格（McBlockGrid.noPillar；失败记忆见 PlanState.pillarBanned） */
    private BlockPos badPillar;
    static final int PILLAR_BAN = 100;
    /** 往高处去时站位在同一层里挪动这么多格以内不重找（格） */
    static final double CLIMB_GOAL_SLACK = 8;
    /** 高台脚下"不算进展"的部分路：终点离起点水平不超过这么多格 */
    static final double SHORT_PARTIAL = 3;
    /**
     * 挖 / 绕比价（A，作者 11-08「绕路远时便宜的挖路要能赢」，NAVIGATION §3.2）：走路搜索找到完整的路、但它比挖直线的估价（PathSearch.digLine）贵时，
     * 先不采用，起一次第二阶段搜索；跑完时它完整且代价更低就用挖的路，否则用存着的走路的路
     */
    private PathSearch cmpSearch, cmpWalk;
    private Path cmpWalkPath;
    /** F1 反向比价（upCompare）：在跑的只走路搜索、存着的改地形搜索与路；上次比的目的地、到期 tick、走路赢没赢（赢了期内往那里去不先跑改地形） */
    private PathSearch upWalk, upEdit;
    private Path upEditPath;
    /** 自己认领的垫柱列（PillarClaims.column）；Long.MIN_VALUE = 没有 */
    private long pillarClaim = Long.MIN_VALUE;

    /**
     * 往高处去时连第二阶段都找不到路（自己那一列头顶被别人搭的块盖住、旁边的列都被认领）：下一次搜索 NO_PATH_IGNORE tick 内不避开别人认领的列；
     * 同一格连续 PILLAR_GIVE_UP 次找不到路就按"到不了"交给命令层（AC-BRIDGE-14 G1：兵在 y 14 的柱顶上每 40 tick 找一次都没路，站到超时）
     */
    private void noPathClimb(ServerPlayer p, PathSearch.Goal gl, int sy, int now) {
        if (gl.y() - sy <= P().maxFall() || !editOk || !host.placeAllowed(p)) return;
        ignoreClaimsUntil = now + NO_PATH_IGNORE;
        BlockPos here = p.blockPosition();
        if (noPathAt != null && noPathAt.equals(here)) noPathN++;
        else {
            noPathAt = here.immutable();
            noPathN = 1;
        }
        if (noPathN < PILLAR_GIVE_UP) return;
        noPathN = 0;
        noPathAt = null;
        unreachableAt = now;
    }

    private int ignoreClaimsUntil = Integer.MIN_VALUE;
    private BlockPos noPathAt;
    private int noPathN;
    static final int NO_PATH_IGNORE = 100;

    /** 放掉垫柱点认领：这一列垫不了（起跳空间、看门狗）或这一列找不到路 */
    private void releaseClaim(ServerPlayer p) {
        if (pillarClaim == Long.MIN_VALUE) return;
        PillarClaims.release(p.getUUID());
        pillarClaim = Long.MIN_VALUE;
    }

    private void banPillar(BlockPos at, int now) {
        badPillar = at.immutable();
        plan.pillarPending = now;
    }

    /** 垫柱失败计数（end_campaign §2.1b）：同一处（水平 1.5 格内、同一脚高）几次失败就交给命令层"到不了" */
    static final int PILLAR_GIVE_UP = 3;
    BlockPos pillarFailAt;
    int pillarFails;
    /** 最近一次放弃垫柱、交给命令层"到不了"的 tick（宿主每 tick 转给命令层） */
    int unreachableAt = Integer.MIN_VALUE / 2;

    /**
     * 一次垫柱失败（起跳空间不够、看门狗 40 tick 没升高）：这一格 PILLAR_BAN 内不再垫、重找；同一处累计 PILLAR_GIVE_UP 次，或 Survival 报
     * 连续 3 跳没放下（jumps），就放弃这次垫柱（③）：原地站着，命令层按"到不了"驻扎并提示
     */
    private void pillarFailed(ServerPlayer p, BlockPos at, boolean jumps, int now) {
        BlockPos here = p.blockPosition();
        if (pillarFailAt != null && pillarFailAt.getY() == here.getY()
                && Math.hypot(pillarFailAt.getX() - here.getX(), pillarFailAt.getZ() - here.getZ()) <= 1.5) pillarFails++;
        else {
            pillarFailAt = here.immutable();
            pillarFails = 1;
        }
        banPillar(at, now);
        releaseClaim(p);
        plan.invalidate(PlanState.Reason.PILLAR_FAILED, now);
        if (jumps || pillarFails >= PILLAR_GIVE_UP) {
            if (InputSession.debug) ModLog.LOG.info("[nav] {} pillar given up at {} (fails {}, jumps {}): can't reach", p.getName().getString(), here.toShortString(), pillarFails, jumps);
            pillarFails = 0;
            pillarFailAt = null;
            unreachableAt = now;
            plan.invalidate(PlanState.Reason.GIVE_UP, now, p.position(), null);
        }
    }

    /** 诊断：新搜索的触发次数（0 没路、5 部分路走到头、6 目标挪了；10 + 原因：11 偏离、12 下一步不成立、13 动作看门狗、14 走不近、15 路走完但不完整、16 走完又被带出半径、其余 10 别处）与第二阶段 / 部分路接受次数（9 台脚短部分路改跑第二阶段、17 完整改地形路、18 完整走路、19 部分路） */
    public final int[] trig = new int[20];
    /** P4-0：触发原因直方图的计数器键（剖析开着时与 trig 同步记，全服合计） */
    private static final String[] TRIG_KEYS = new String[20];
    static {
        for (int i = 0; i < TRIG_KEYS.length; i++) TRIG_KEYS[i] = String.format(java.util.Locale.ROOT, "nav:trig:%02d", i);
    }

    /** GameTest / 诊断：跟路看门狗丢路的次数，按原因（下标 = PathFollow.Drive.why：1 偏离、2 下一步不成立、3 动作、4 走不近）；swimDrops 只计下一步是 SWIM 的（W1） */
    public final int[] drops = new int[5], swimDrops = new int[5];
    private static final String[] WATER_DROP_KEYS = {"nav:water:drop:0", "nav:water:drop:1", "nav:water:drop:2", "nav:water:drop:3", "nav:water:drop:4"};

    private void trig(int i) {
        trig[i]++;
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count(TRIG_KEYS[i], 1);
    }

    /** navfix：起搜索那一处起的最近一次（第一阶段）搜索；Retarget 改过生命周期（RETARGET / KEEP）的搜索——resolve 采用时只对它做路头接上（按对象身份比） */
    private PathSearch tickBuilt, altered;

    /** P4-0b：直线模式最近一次是怎么结束的（剖析开着才写）：0 没结束 / 已用掉 / 之后有了路，1 DirectStuck，2 directLine 判不通，3 倒退搭路中 */
    private int directEnd;

    /** P4-0b：起搜索的条件成立、但借到了共享路（没起搜索）时记一次；原样返回 */
    private static boolean borrowed(boolean hit) {
        if (hit) io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:start:avoidedByBorrow");
        return hit;
    }

    /** 回退链起了一次新搜索（plan.search）：剖析计数与逐兵追查 */
    /** O11 对照：提前规划下一段的搜索与它要接的那条路；接上的次数（测试读） */
    private PathSearch aheadSearch;
    private Path aheadOf;
    public int aheadSplices;
    static final int UNBOXED_AHEAD = 42;

    /** O11 M4 粗路线（每兵一份路标进度；路线本身按军共享在 CoarseRoute 里） */
    public final CoarseLeg coarse = new CoarseLeg();

    public void clearCoarse() {
        coarse.clear();
    }

    /** W5-7：在跑的细搜索是哪一个、第一次看到它的 tick 与身体位置（起点过期判定） */
    private PathSearch searchBorn;
    private int searchBornAt;
    private double searchBornX, searchBornZ;

    /** W5-0b：挖直线估价找工具用时时，从兵脚下沿直线最多看几步找第一块要挖的格 */
    static final int VERDICT_PROBE = 64;

    /**
     * W5-0b 比价（宿主调 M3，粗层不引 M3）：粗路线剩余步行 tick 对挖直线估计 tick（盒摘要：直线步行 + 估计格数 ×（工具 tick + breakPenalty × style.dig），
     * 直线经过挖不动的格 / 这名兵不许挖 = +∞）。选挖 = 不跟粗路线（返回 null，细搜索去原终点、可改地形），否则照 steer 给的路标。
     * 工具 tick 取直线上第一块要挖的格的 breakTicks（事件：每条路线到手一次，≤ 2 × VERDICT_PROBE 次读格）
     */
    private int[] coarseVerdict(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, boolean mayDig, int[] at, int now) {
        int gx = coarse.goalX(), gy = coarse.goalY(), gz = coarse.goalZ();
        double digCost = Double.POSITIVE_INFINITY;
        if (mayDig && host.digAllowed(p) && host.terrainAllowed(p)) {
            CoarseRoute.DigLine d = CoarseRoute.of(p.level()).digLine(g, sx, sy, sz, gx, gy, gz);
            int tool = d.hard() ? io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK : firstDigTicks(g, sx, sy, sz, gx, gy, gz);
            if (tool != io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK) digCost = d.length() * Moves.SPRINT + d.solid() * (tool + P().breakPenalty() * style.dig());
        }
        CoarseCall c = coarseCall(coarse, digCost, now);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} coarse verdict {} walk={} dig={}", p.getName().getString(), c.dig() ? "dig" : "detour",
                String.format(java.util.Locale.ROOT, "%.0f", c.walk()), String.format(java.util.Locale.ROOT, "%.0f", digCost));
        return c.dig() ? null : at;
    }

    public record CoarseCall(boolean dig, double walk) {}

    /** 比价并交给 CoarseLeg；walk 在 verdict 之前读（选挖时 verdict 清掉路标，之后再读恒为 +∞） */
    public static CoarseCall coarseCall(CoarseLeg coarse, double digCost, int now) {
        double walk = coarse.walkCost();
        boolean dig = io.github.noncontextual.playerecho.brain.control.route.RouteScorer.detourOrDig(walk, digCost);
        coarse.verdict(dig, now);
        return new CoarseCall(dig, walk);
    }

    /** 从脚下沿直线（脚、头两格）第一块挡身体的格的挖掘 tick；VERDICT_PROBE 步内没有 = 0（近处不用挖）；挖不动 = NO_BREAK */
    private static int firstDigTicks(McBlockGrid g, int sx, int sy, int sz, int gx, int gy, int gz) {
        int n = Math.max(Math.abs(gx - sx), Math.abs(gz - sz));
        for (int i = 1; i <= Math.min(n, VERDICT_PROBE); i++) {
            int x = sx + Math.round((float) (gx - sx) * i / n), z = sz + Math.round((float) (gz - sz) * i / n), y = sy + Math.round((float) (gy - sy) * i / n);
            for (int yy = y; yy <= y + 1; yy++)
                if (!Cell.head(g.cell(x, yy, z)) && !Cell.feet(g.cell(x, yy, z))) return g.breakTicks(x, yy, z);
        }
        return 0;
    }

    /** 接上主干路的次数（测试读） */
    public int trunkJoins;

    /**
     * O11 M4 主干路（§2.4，-Dplayerecho.coarseRoute）：手上有粗路线、要起新搜索时先接按军共享的细主干路（CoarseLeg.trunk）；
     * true = 采用了（或主干路 / 接驳在算，这一 tick 不起自己的搜索）
     */
    private boolean coarseTrunk(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, PathSearch.Goal asked, int now) {
        CoarseLeg.Join j = coarse.trunk(CoarseRoute.of(p.level()), host.coarseGroup(p), g, P(), p.getUUID(), style, sx, sy, sz, p.getX(), p.getZ(), now);
        if (j == null) return false;
        if (j.path() == null) return true;
        plan.searchFall = 0;
        plan.searchEmergency = false;
        plan.adopt(j.path(), PlanState.Source.RESOLVE, want, null, now);
        plan.asked = want;
        plan.replan = false;
        plan.replanWhy = 0;
        plan.searchWide = false;
        plan.lastSearch = now;
        trunkJoins++;
        if (!hasEdits(j.path())) { walkPath = j.path(); walkGoal = want; walkAsked = asked; walkAt = now; }
        if (MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COARSE_LEG, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "trunk");
        if (trace.enabled()) trace.event(p, now, "T trunk " + j.path().size());
        return true;
    }

    private void started(ServerPlayer p, String why, int sx, int sy, int sz, int now) {
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.start(plan.search, why, now);
        if (trace.enabled()) trace.start(p, plan.search, why, sx, sy, sz, now, traceCtx(p));
    }

    /** 逐兵追查：宿主给的情境（SoldierHost.traceCtx：需要、主技能、兵种、目标状态）；没设为 null */
    public java.util.function.Supplier<String> traceHost;
    /** 逐兵追查：这一次 moveTo 的战斗目标；这一 tick 的起点格可不可站 */
    private LivingEntity traceEnt;
    private boolean traceStartOk;

    /** 起搜索时的情境（combat_nav.md §1）：宿主那一段 + 目标编号、离目标（兵以为的位置）3D / 水平、目标离地、目的地离目标、兵着地 / 滑翔 */
    private String traceCtx(ServerPlayer p) {
        StringBuilder b = new StringBuilder(traceHost == null ? "host=-" : traceHost.get());
        LivingEntity t = traceEnt;
        b.append(" og=").append(p.onGround() ? 1 : 0).append(" gl=").append(p.isFallFlying() ? 1 : 0).append(" wet=").append(p.isInWater() ? 1 : 0)
                .append(" clb=").append(p.onClimbable() ? 1 : 0).append(" veh=").append(p.isPassenger() ? 1 : 0).append(" ss=").append(traceStartOk ? 1 : 0);
        if (t == null || targetAt == null) return b.append(" tid=-").toString();
        Vec3 at = targetAt;
        return b.append(String.format(java.util.Locale.ROOT, " tid=%d td=%.1f tdh=%.1f tdy=%.1f tair=%d dgt=%.1f",
                t.getId(), at.distanceTo(p.position()), Math.hypot(at.x - p.getX(), at.z - p.getZ()), at.y - p.getY(), t.onGround() ? 0 : 1,
                lastDest == null ? -1.0 : lastDest.distanceTo(at))).toString();
    }

    /** 对照（A/B）：-Dplayerecho.navReuse=false 关掉 N3 接回原路（docs/design/nav_backoff.md） */
    public static boolean NAV_REUSE = !"false".equals(SwitchRegistry.property("playerecho.navReuse"));
    /** N3：原路到手后多久内被挤开还接回去；兵离原路的入口格（第一个改地形步骤的前一格）水平 / 竖直多远以内才接；接头的小搜索最多展开几个节点 */
    static final int REUSE_TTL = 200, REUSE_R = 24, REUSE_NODES = 256;

    /** N3：最近采纳的那条带改地形的完整路、当时要去的目标格与 tick；路本身走不通（下一步不成立、动作看门狗、走不近、垫 / 放 / 挖失败）时清掉 */
    private Path reusePath;
    private PathSearch.Goal reuseGoal;
    private int reuseAt;

    // ---------------- D1 不挖队友刚垫 / 搭的块（docs/design/nav_batch3.md §3） ----------------

    /** D1：上一次看到的路（换了对象就换编号）、这名兵的路编号、下一次换路是接回原路（N3 / C4 / R1 拼出来的，同一条路不换编号） */
    private Path serialPath;
    /** BF1129 #2：上一次登记搭路计划格时的路 */
    private Path bridgePlanned;
    private int pathSerial;
    private boolean continuing;

    /**
     * D1：换路时更新「在跑的路」编号（接回原路不换）；跟着带放块步骤的路时，当前一步前后 3 步里计划要放的格在世界里已经是实心的，登记为本兵所放
     * （StepExecutor / BridgeRun 放块的结果，不论哪条执行路径放的）
     */
    /** 路上 BRIDGE 步要放的格（BF1129 #2）；没有为 null */
    static long[] bridgeCells(Path fp) {
        if (fp == null) return null;
        it.unimi.dsi.fastutil.longs.LongArrayList out = null;
        for (int i = 0; i < fp.size(); i++) {
            Path.Step st = fp.get(i);
            if (st.kind() != Moves.Kind.BRIDGE) continue;
            int n = Moves.placed(st.kind(), st.edits());
            for (int k = 0; k < n; k++) {
                if (out == null) out = new it.unimi.dsi.fastutil.longs.LongArrayList();
                out.add(st.edits()[k]);
            }
        }
        return out == null ? null : out.toLongArray();
    }

    private void trackPlaced(ServerPlayer p, ServerLevel w, int now) {
        Path fp = follow.path();
        NavDraft draft = navDraft;
        boolean current = draft != null && draft.tick == now && draft.world == w;
        if (fp != bridgePlanned) {
            bridgePlanned = fp;
            BridgePlanDraft planned = current ? draft.bridgePlan : null;
            boolean use = planned != null && planned.path == fp;
            if (planned != null && Prof.profile) Prof.count(use ? "nav:draftCommit:bridgePlan" : "nav:draftConflict:bridgePlan", 1);
            io.github.noncontextual.playerecho.brain.control.route.Reservations.get().planBridge(p.getUUID(), WorldScope.id(p), use ? planned.cells : bridgeCells(fp));
        }
        if (!AllyBlocks.ON) return;
        if (fp != serialPath) {
            if (fp != null && !continuing) pathSerial++;
            if (fp != null) continuing = false;
            serialPath = fp;
            AllyBlocks.active(p.getUUID(), fp == null ? io.github.noncontextual.playerecho.brain.control.route.AllyBlockTable.NO_PATH : pathSerial);
        }
        if (fp == null || plan.direct || !hasEdits(fp)) return;
        if (current && draft.allyPlaces != null && draft.allyPlaces.commit(host, p, fp, follow.index(), pathSerial, now)) return;
        AllyBlocks.recordPath(host, p, fp, follow.index(), pathSerial, now);
    }

    /** 本兵的寻路随机流（BotUnit 造时给，排在已有各流之后）：N4 等待方位与重试抖动；单测 / 没设时用固定种子 */
    private Rng navRng = Rng.of(new java.util.SplittableRandom(0x5EA2CL));

    public Navigator navRng(Rng rng) {
        navRng = rng;
        return this;
    }

    // ---------------- N4 搭上去名额（docs/design/nav_backoff.md §6） ----------------

    /** 对照（A/B）：-Dplayerecho.navClimbSlots=false 关掉 N4 */
    /** 爬回去（ColumnClimb）管的那一段不进 N4（moveTo 里列模式不是 OFF 就不调 climbGate）；N4 只管它管不到的往上：追打、水里起步、只给目的地的行程 */
    public static boolean NAV_CLIMB_SLOTS = !"false".equals(SwitchRegistry.property("playerecho.navClimbSlots"));
    /** 桥头排队 / 单列过窄道（QueueGate）、借别人的路与走廊（SharedRoutes）：0.8.0 没有，直白模式（PlainNav）关掉；默认开 */
    public static boolean NAV_QUEUE = !"false".equals(SwitchRegistry.property("playerecho.navQueue")), NAV_SHARED = !"false".equals(SwitchRegistry.property("playerecho.navShared"));
    /** 等的兵站的那一圈：离首领格 RING_R 格；已经在 RING_MIN–RING_MAX 之间就原地站着；只走路的试探最多展开 WALK_TRY_NODES 个节点 */
    static final double RING_R = 7, RING_MIN = 6, RING_MAX = 10;
    /** 等候圈按人数放大（brain.core.Crowd，作者 11-13）：宿主每 tick 给倍数 */
    private double crowd = 1;
    private int platformR = io.github.noncontextual.playerecho.brain.core.Crowd.PLATFORM_MIN;

    public Navigator crowd(double scale, int platformRadius) {
        crowd = scale;
        platformR = platformRadius;
        return this;
    }

    public int platformR() { return platformR; }

    private double ringR() { return RING_R * crowd; }
    private double ringMin() { return RING_MIN * crowd; }
    private double ringMax() { return RING_MAX * crowd; }
    static final int WALK_TRY_NODES = 1024;
    /** GameTest：这名兵跑过几次 mixedWide 放宽搜索、因搭不上去让出过几次名额（N5） */
    public int wideFallbacks, climbYields;
    /** N5：持名额时连着几轮往上搭的搜索没到终点（采纳完整的带改地形路清零） */
    private int failedClimbChains;
    /** 持有者到了：目的地比脚高不超过这么多格 */
    static final double CLIMB_ARRIVE_DY = 1.5;
    /** 持有者撞上限的半截路朝目标水平走近至少这么多格就照着走（red_ledger §7，AI 助手代定） */
    /** 直线走向不动的站位时最后一跳不起：还没验证，默认关（-Dplayerecho.navNoLastHop=true 开）；站位连着 DIRECT_STILL tick 没挪才算不动 */
    static final boolean NAV_NO_LAST_HOP = "true".equalsIgnoreCase(SwitchRegistry.property("playerecho.navNoLastHop"));
    static final int DIRECT_STILL = 20;
    private Vec3 directDest;
    private int directDestAt;
    static final double CLIMB_PARTIAL_GAIN = 2;
    /** 持有者离目的地水平这么近、往上搭的搜索撞上限时，原地加深再找一次（red_ledger §8，AI 助手代定） */
    static final double CLIMB_DEEP_NEAR = 5;
    /** 同一处两次只走路试探至少隔几 tick（全处共用，见 ClimbSlotTable.probeTurn） */
    static final int PROBE_EVERY = 20;

    enum ClimbMode { NONE, WAIT, WALK }

    ClimbMode climbMode = ClimbMode.NONE;
    /** 本 tick 没名额：不许改地形、不跟首领足迹（moveTo 每 tick 先清） */
    private boolean climbWaiting;
    Vec3 waitAt;
    private double waitCx, waitCz, waitTurn;

    /** GameTest：这名兵现在持有搭上去名额 */
    public boolean climbSlotHeld() {
        return budgetOwner != null && ClimbSlots.TABLE.holds(budgetOwner);
    }

    /** GameTest：这名兵没名额（站圈上等，或照只走路的路走） */
    public boolean climbWaitingNow() {
        return climbMode != ClimbMode.NONE;
    }

    /**
     * N4：往高处去、要改地形时先要名额；拿到了照原样（返回 dest）；没拿到不改地形（climbWaiting），每 climbRetry tick 试一次只走路的路，
     * 找到就照它走（WALK），否则返回首领格周围一圈上的等候点
     */
    private Vec3 climbGate(ServerPlayer p, Vec3 dest, LivingEntity target, boolean edits, int now) {
        UUID me = p.getUUID();
        // 持有者到了（离目的地高差 ≤ CLIMB_ARRIVE_DY）才放：柱顶差一两格、还在垫 / 搭最后几块时不放（否则那几块成了没名额的改地形路，AC-CLIMB-SLOTS-1 第一跑同时 14 条）
        double rise = dest.y - p.getY();
        boolean need = target == null && leaderTrip && edits && host.terrainAllowed(p) && !host.inFlight(p)
                && (rise > TUNE().climbSlotMinRise || rise > CLIMB_ARRIVE_DY && ClimbSlots.TABLE.holds(me));
        if (!need) {
            if (trace.enabled() && ClimbSlots.TABLE.holds(me)) trace.event(p, now, String.format(java.util.Locale.ROOT, "C release rise=%.1f target=%s trip=%s edits=%s", rise, target != null, leaderTrip, edits));
            leaveClimb(me);
            return dest;
        }
        Path fp = follow.path();
        // 走得上去的完整路要真的通到这个目的地的高度：首领刚站上高处时，手上还是去原先地面站位的完整走路路，按它放掉名额，
        // 没名额的兵照样起带改地形的搜索、跑放宽搜索（red_ledger §7 AC-CLIMB-SLOTS-3：没方块的兵第一次 mixedWide 时不是持有者，N5 不计数）
        boolean walkPath = fp != null && fp.complete() && !hasEdits(fp) && fp.last().y() >= dest.y - CLIMB_ARRIVE_DY;
        if (climbMode == ClimbMode.WALK) {
            if (walkPath || plan.search != null && !plan.search.edits()) {
                climbWaiting = true;
                return dest;
            }
            // 只走路的路丢了：回去等，不起整条搜索
            plan.invalidate(PlanState.Reason.DISENGAGE);
            climbMode = ClimbMode.WAIT;
            plan.climbReset(atomFails, dest, now);
        }
        // 手上是走得上去的完整路：不需要名额，照原样走
        if (climbMode == ClimbMode.NONE && walkPath) {
            ClimbSlots.TABLE.release(me);
            return dest;
        }
        double cx = leaderCell != null ? leaderCell.getX() + 0.5 : dest.x, cz = leaderCell != null ? leaderCell.getZ() + 0.5 : dest.z;
        int ay = leaderCell != null ? leaderCell.getY() : Mth.floor(dest.y);
        boolean heldBefore = trace.enabled() && ClimbSlots.TABLE.holds(me);
        boolean held = ClimbSlots.TABLE.request(WorldScope.id(p), Mth.floor(cx), ay, Mth.floor(cz), me, p.position().distanceTo(dest),
                Mth.floor(p.getY() + 0.01), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p), TUNE().climbSlots, TUNE().climbSlotShare, now);
        if (trace.enabled() && heldBefore && !held) trace.event(p, now, "C lost " + ClimbSlots.TABLE.lastLoss(me));
        if (trace.enabled() && !heldBefore && !held && climbMode == ClimbMode.NONE && ClimbSlots.TABLE.lastLoss(me).equals("ttl")) trace.event(p, now, "C lost ttl");
        if (held) {
            if (climbMode != ClimbMode.NONE) {
                climbMode = ClimbMode.NONE;
                waitAt = null;
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:granted");
                if (trace.enabled()) trace.event(p, now, "C granted");
            }
            // Q1 b（nav_batch3 §4）：登记自己的道（路头到柱子列，最多 LANE_STEPS 步；还没路时是兵到首领格的直线），等的兵让开
            if (NAV_WAITER_LANE) ClimbSlots.TABLE.lane(me, laneOf(p, cx, cz), now);
            return dest;
        }
        if (climbMode != ClimbMode.WAIT) {
            // 刚开始等：手上的改地形路 / 搜索作废，马上试一次只走路的路
            plan.invalidate(PlanState.Reason.DISENGAGE);
            climbMode = ClimbMode.WAIT;
            waitAt = null;
            waitTurn = (navRng.nextDouble() - 0.5) * Math.PI / 2;
            plan.climbReset(atomFails, dest, now);
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:wait");
        }
        // 试探不经 grant、一次用完 WALK_TRY_NODES：本 tick 预算剩的不够整次就等下一 tick（不占这一处的试探轮次）
        if (plan.climbProbe(atomFails, leaderCell, dest, now) && NavBudget.remaining() >= WALK_TRY_NODES && ClimbSlots.TABLE.probeTurn(me, now, PROBE_EVERY)) {
            if (plan.climbTried(atomFails, leaderCell, dest, now, TUNE().climbRetry, walkTry(p, dest, now))) {
                ClimbSlots.TABLE.probeHit(me, now);
                climbMode = ClimbMode.WALK;
                climbWaiting = true;
                return dest;
            }
        }
        double ddx = p.getX() - cx, ddz = p.getZ() - cz, dHere = Math.hypot(ddx, ddz);
        // 按 tick 数，不按调用次数：交战分档 / LOD 下兵几 tick 才决策一次，原来「连着 20 次决策」在自动驾驶档要 80 tick，
        // 等的兵在 5 格内站满 20 tick 还没重选（red_ledger 第二轮 AC-CLIMB-LANE-1：4.1 格站 21 tick）
        if (dHere < WAIT_MIN_R && p.onGround()) {
            waiterInside++;
            if (insideFrom == Integer.MIN_VALUE) insideFrom = now;
            insideRun = now - insideFrom + 1;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:waiterInside5");
        } else {
            insideRun = 0;
            insideFrom = Integer.MIN_VALUE;
        }
        // Q1 a：等的兵连着 INSIDE_REPICK tick 还在 5 格内（被人堆推进来、走不回原来那一点）：重选等候点，从里往外；留出走出 5 格的时间（判据 20 tick）
        boolean pushedIn = NAV_WAITER_LANE && waitAt != null && insideRun >= INSIDE_REPICK;
        if (pushedIn) {
            insideRun = 0;
            insideFrom = now;
        }
        if (waitAt == null || pushedIn || Math.hypot(cx - waitCx, cz - waitCz) > ClimbSlotTable.RADIUS) {
            waitCx = cx;
            waitCz = cz;
            double d = dHere;
            if (d >= ringMin() && d <= ringMax()) waitAt = p.position();
            else {
                // 在 RING_MIN 内开始等的兵沿径向直着往外走（不加随机转角）：加了转角（±45°）的等候点在圈的另一侧，往外的那一段大半是横着走，
                // 3.8 格处开始等的兵 25 tick 后才出 5 格（red_ledger 第二轮 AC-CLIMB-LANE-1，导航追查 641–682 tick）
                double a = (d < 0.5 ? Math.floorMod(me.getLeastSignificantBits(), 360) * Math.PI / 180 : Math.atan2(ddz, ddx)) + (d < ringMin() ? 0 : waitTurn);
                // Q1 a：在 6 格内开始等的兵去 RING_R + 2 那一点（从里往外走、按半径 2 的目标「到了」时停在 7 格以外，不在 5 格边上停）
                double r = NAV_WAITER_LANE && d < ringMin() ? ringR() + WAIT_OUT : ringR();
                double wx = cx + r * Math.cos(a), wz = cz + r * Math.sin(a);
                // Q1 b：新选的圈上等候点避开持有者的道（按 15° 一步左右交替转，兵 UUID 定先往哪边，最多 LANE_TURNS 步）
                if (NAV_WAITER_LANE) {
                    double sign = (me.getLeastSignificantBits() & 1) == 0 ? 1 : -1;
                    for (int j = 1; j <= LANE_TURNS && ClimbSlots.TABLE.laneNear(me, wx, wz, ClimbSlotTable.LANE_HALF, now) != null; j++) {
                        double turn = sign * ((j + 1) / 2) * (j % 2 == 1 ? 1 : -1) * Math.PI / 12;
                        wx = cx + r * Math.cos(a + turn);
                        wz = cz + r * Math.sin(a + turn);
                        laneRings++;
                        io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:laneRing");
                    }
                }
                // 站在地面上（被收回名额时可能在半截柱子上：按脚高算等候点会落在半空，走路搜索够不着，N4 第一跑 detour 占节点 34%）
                waitAt = new Vec3(wx, waitGround(p, wx, wz), wz);
            }
        }
        // Q1 b：兵或等候点在持有者的道上（离道 ≤ LANE_HALF）：等候点挪到垂直于那一段、离道 LANE_HALF + 1 格处，不进 RING_MIN 格内
        if (NAV_WAITER_LANE) {
            ClimbSlotTable.LaneHit hit = ClimbSlots.TABLE.laneNear(me, p.getX(), p.getZ(), ClimbSlotTable.LANE_HALF, now);
            double fx = p.getX(), fz = p.getZ();
            if (hit == null) {
                hit = ClimbSlots.TABLE.laneNear(me, waitAt.x, waitAt.z, ClimbSlotTable.LANE_HALF, now);
                fx = waitAt.x;
                fz = waitAt.z;
            }
            if (hit != null) {
                double[] to = ClimbSlotTable.aside(hit, fx, fz, ClimbSlotTable.LANE_HALF + 1, (me.getLeastSignificantBits() & 1) == 0);
                double ox = to[0] - cx, oz = to[1] - cz, od = Math.hypot(ox, oz);
                if (od < ringMin()) {
                    double k = od < 1e-3 ? 0 : (ringMin() + 0.5) / od;
                    to = k == 0 ? new double[]{cx + ringMin() + 0.5, cz} : new double[]{cx + ox * k, cz + oz * k};
                }
                if (Math.hypot(to[0] - waitAt.x, to[1] - waitAt.z) > 0.5) {
                    waitAt = new Vec3(to[0], waitGround(p, to[0], to[1]), to[1]);
                    laneAsides++;
                    io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:climb:laneAside");
                }
            }
        }
        leaderTrip = false;
        exactTrip = false;
        climbWaiting = true;
        climbWaitAt = now;
        return waitAt;
    }

    private int climbWaitAt = Integer.MIN_VALUE / 2;

    /** 等候点地面向上 / 向下最多找几格 */
    static final int WAIT_GROUND_UP = 2, WAIT_GROUND_DOWN = 24;

    /**
     * 等候点那一列的地面高度：从兵脚下高度往上 WAIT_GROUND_UP 格起往下找第一格能站的（脚下方块有碰撞、脚与头两格没有），找不到用兵脚下高度。
     * 原来取高度图的顶（MOTION_BLOCKING_NO_LEAVES）：头顶有东西的地方——下界顶的基岩、屋檐 / 洞顶、GameTest 场地顶的屏障——等候点落到头顶上，
     * 走路搜索够不着（EXHAUSTED → 「no path, wait 40 ticks」），等的兵就站在原地、留在柱子跟前 5 格内（red_ledger 第二轮 AC-CLIMB-SLOTS-1：waitAt y = 7，地面 −57）
     */
    static int waitGround(ServerPlayer p, double x, double z) {
        net.minecraft.world.level.Level w = p.level();
        int fx = Mth.floor(x), fz = Mth.floor(z), base = Mth.floor(p.getY() + 0.01);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        if (!w.hasChunk(fx >> 4, fz >> 4)) return base;
        for (int y = base + WAIT_GROUND_UP; y >= base - WAIT_GROUND_DOWN; y--) {
            // 水不是等的地方（water_exit.md §4）：往下碰到水就停在水面那格，由 dryGoal 投到最近的干地（原来按碰撞形状穿过水落到河底）
            if (w.getFluidState(m.set(fx, y, fz)).is(net.minecraft.tags.FluidTags.WATER)) return y;
            m.set(fx, y - 1, fz);
            if (!w.hasChunkAt(m)) break;
            if (w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            m.set(fx, y, fz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            m.set(fx, y + 1, fz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) continue;
            return y;
        }
        return base;
    }

    // ---------------- Q1 等候圈让道（docs/design/nav_batch3.md §4） ----------------

    /** 对照（A/B）：-Dplayerecho.navWaiterLane=false 回到 N4 原来的等候点、不让道 */
    static final boolean NAV_WAITER_LANE = !"false".equals(SwitchRegistry.property("playerecho.navWaiterLane"));
    /** 等的兵离首领格水平这么近算「在柱子跟前」（AC-CLIMB-SLOTS-1 的 5 格）；在 6 格内开始等的兵多走出去几格；道取路头往前几步；选圈上点时最多转几步 */
    static final double WAIT_MIN_R = 5, WAIT_OUT = 2;
    static final int LANE_STEPS = 8, LANE_TURNS = 12, INSIDE_REPICK = 10;
    private int insideRun, insideFrom = Integer.MIN_VALUE;
    /** GameTest / 诊断：等的兵在 5 格内的 tick 数、让道改等候点、选圈上点避道转过、持名额者前几步被挤开（各本兵累计） */
    public int waiterInside, laneAsides, laneRings, holderShoves;

    /** GameTest：在圈上等名额（不含照只走路的路走的 WALK） */
    public boolean climbWaitingOnRing() {
        return climbMode == ClimbMode.WAIT;
    }

    public String climbDebug() { return NavDebug.climb(this); }

    /**
     * Q1 b：持有者的道（x0, z0, x1, z1, …）：兵的位置起，手上的路从当前这一步往前最多 LANE_STEPS 步、到第一个改地形步骤（柱子列 / 桥头）为止；
     * 没有路时是兵到首领格 (cx, cz) 的直线
     */
    private double[] laneOf(ServerPlayer p, double cx, double cz) {
        Path fp = follow.path();
        if (fp == null || plan.direct) return new double[]{p.getX(), p.getZ(), cx, cz};
        int entry = io.github.noncontextual.playerecho.brain.control.nav.PathReuse.entry(fp);
        int last = Math.min(fp.size() - 1, follow.index() + LANE_STEPS);
        if (entry >= follow.index()) last = Math.min(last, entry);
        int n = Math.max(1, last - follow.index());
        double[] xz = new double[2 * (n + 1)];
        xz[0] = p.getX();
        xz[1] = p.getZ();
        for (int k = 1; k <= n; k++) {
            Path.Step st = fp.get(Math.min(fp.size() - 1, follow.index() + k));
            xz[2 * k] = st.x() + 0.5;
            xz[2 * k + 1] = st.z() + 0.5;
        }
        return xz;
    }

    /**
     * 在等搭上去名额（最近 40 tick 内调过寻路且在等；降频的兵几 tick 才决策一次）：宿主按「在排队」转给命令层，命令层不按「走不近就地站定」收工（AC-CLIMB-SLOTS-1 第二跑：等的兵在圈上站满停滞时限后
     * 不再跟、不再请求，名额空着，每 300 tick 才随命令层重试来一波）
     */
    public boolean climbQueued(int now) {
        return climbMode == ClimbMode.WAIT && now - climbWaitAt <= 40 || (column.active() || column.holding()) && now - columnAt <= 40;
    }

    /** 爬回去做不到、在台下站着等（宿主据此给首领发一次「路径丢失」，会飞的试飞） */
    public boolean climbInfeasible(int now) {
        return column.unreachable() && now - columnAt <= 40;
    }

    // ---------------- 爬回去（docs/design/climb_back.md） ----------------

    /** 一段往高处去的攀爬（找走得上去的路 → 选列 → 走到列脚 → 垫上去；做不到在台下等） */
    final ColumnClimb column = new ColumnClimb(plan);
    /** 本 tick ColumnClimb 给寻路的指令（moveTo 每 tick 先写） */
    private ColumnClimb.Mode columnMode = ColumnClimb.Mode.OFF;
    private int columnAt = Integer.MIN_VALUE / 2;

    /** GameTest / 诊断：爬回去的阶段、选上的列与计数 */
    public String followDebug() { return NavDebug.follow(this); }

    public String columnDebug() {
        return column.debug();
    }

    public String idleDebug(int now) { return NavDebug.idle(this, now); }

    public ColumnClimb columnClimb() {
        return column;
    }

    /**
     * 爬回去这一段故意站着（推进契约算有推进，跟随技能不被看门狗硬结束）：PROBE（有时限）、选列没核完、在台下等 / 排队、在自己柱子上等头顶让开。
     * 别的「没路原地等」「新搜索在跑」不算：那是真没进展，看门狗照报 [stall]（复核 F3：算进来会把淹在睡莲下的兵的停滞藏掉）
     */
    public boolean deliberateWait(int now) {
        return column.deliberate() && now - columnAt <= 40;
    }

    private void leaveClimb(UUID me) {
        ClimbSlots.TABLE.release(me);
        if (climbMode == ClimbMode.NONE) return;
        climbMode = ClimbMode.NONE;
        waitAt = null;
    }

    /** 没名额的兵试一次只走路的路（≤ WALK_TRY_NODES 节点）到原目的地：找到完整的就采纳 */
    private boolean walkTry(ServerPlayer p, Vec3 dest, int now) {
        ServerLevel w = p.level();
        McBlockGrid g = new McBlockGrid(p, pos -> host.protectsBlock(w, pos), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p))
                .jumpRule(fallModel(p), rule, p.getHealth(), false, totem(p)).failedEdges(plan.fails, now);
        boolean exactNow = leaderTrip && exactTrip;
        PathSearch.Goal want = exactNow ? climbGoal(g, dest) : goal(g, dest, false);
        long start = start(g, p);
        PathSearch s = new PathSearch(g, exactNow ? P().withMaxFall(1) : P(), Moves.unpackX(start), Moves.unpackY(start), Moves.unpackZ(start), want, false, style);
        int n = s.step(WALK_TRY_NODES);
        NavBudget.spend(p.getUUID(), n);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:climb:walkTryNodes", n);
        boolean ok = s.status() == PathSearch.Status.FOUND && s.path().complete();
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.note(ok ? "nav:climb:walkFound" : "nav:climb:walkMiss");
        if (trace.enabled()) trace.event(p, now, "C walkTry " + (ok ? "found" : s.status()) + " " + n);
        if (!ok) return false;
        plan.searchFall = 0;
        plan.searchEmergency = false;
        plan.adopt(s.path(), PlanState.Source.RESOLVE, want, null, now);
        plan.asked = want;
        plan.replan = false;
        plan.replanWhy = 0;
        plan.searchWide = false;
        plan.lastSearch = now;
        return true;
    }

    /**
     * N3：被挤离（或因直线 / 换目的地丢掉）的带改地形完整路，目标没变、到手不久、兵离它的入口格不远：从脚下到入口格跑一次只走路的小搜索，
     * 拼上原路其余部分采纳，返回 true（这一 tick 不起整条搜索）；接不上返回 false，照常搜索
     */
    private boolean reuse(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, int now) {
        // 这一小段搜索不经 grant、一次用完 REUSE_NODES：本 tick 预算剩的不够就不接（照常起整条搜索，由预算排队），不让一 tick 的展开数超出 nodesPerTick
        if (NavBudget.remaining() < REUSE_NODES) return false;
        Path old = reusePath;
        if (old == null) return false;
        if (!plan.reuseMatchesConstruction(reuseGoal, want)) return false;
        int entry = io.github.noncontextual.playerecho.brain.control.nav.PathReuse.entry(old);
        Path.Step at = entry < 0 ? null : old.get(entry);
        String no = now - reuseAt > REUSE_TTL ? "ttl" : plan.brokenAt >= reuseAt ? "broken" : !editOk || !host.terrainAllowed(p) ? "noEdits"
                : reuseGoal.y() != want.y() || NavGeometry.far(reuseGoal, want) ? "goal" : at == null ? "noEntry"
                : Math.abs(at.y() - sy) > 1 || Math.max(Math.abs(at.x() - sx), Math.abs(at.z() - sz)) > REUSE_R ? "far" : null;
        if (no != null) {
            if (trace.enabled()) trace.event(p, now, "U no " + no);
            return false;
        }
        PathSearch head = new PathSearch(g, P(), sx, sy, sz, new PathSearch.Goal(at.x(), at.y(), at.z(), 0), false, style);
        int n = head.step(REUSE_NODES);
        NavBudget.spend(p.getUUID(), n);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:reuse:nodes", n);
        if (head.status() != PathSearch.Status.FOUND) {
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:reuse:miss");
            if (trace.enabled()) trace.event(p, now, "U miss " + head.status() + " " + n);
            return false;
        }
        Path joined = io.github.noncontextual.playerecho.brain.control.nav.PathReuse.splice(head.path(), old, entry);
        continuing = true;
        plan.searchFall = 0;
        plan.searchEmergency = false;
        plan.adopt(joined, PlanState.Source.RESOLVE_CLIMB, reuseGoal, null, now);
        plan.asked = want;
        plan.replan = false;
        plan.replanWhy = 0;
        plan.searchWide = false;
        plan.lastSearch = now;
        reusePath = joined;
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:reuse:joined");
        if (trace.enabled()) trace.event(p, now, "U joined " + n + " " + head.path().size() + "+" + (old.size() - entry - 1));
        return true;
    }

    /** C4：最近采纳的追敌完整路、它的目标与 tick；最近一次「偏离」丢掉的路、丢时走到第几步、tick */
    private Path chasePath, devPath;
    private PathSearch.Goal chaseGoal;
    private int chaseAt = Integer.MIN_VALUE / 2, devIdx, devAt = Integer.MIN_VALUE / 2;

    /**
     * C4：上一 tick 刚因偏离丢掉的就是最近采纳的追敌完整路（REJOIN_TTL 内、在前 REJOIN_FIRST 步、路没坏、目标没挪、改地形许可没变）时，
     * 取原路丢处往前 REJOIN_SPAN 步里离兵最近的一格（PathReuse.nearestAhead），从兵脚下跑一次只走路、最多 REUSE_NODES 节点的小搜索接上去
     */
    private boolean chaseRejoin(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, int now) {
        // 这一小段搜索不经 grant、一次用完 REUSE_NODES：本 tick 预算剩的不够就不接（照常起整条搜索，由预算排队），不让一 tick 的展开数超出 nodesPerTick
        if (NavBudget.remaining() < REUSE_NODES) return false;
        Path old = chasePath;
        if (old == null || devPath != old || now - devAt > 2) return false;
        String no = now - chaseAt > CombatNav.REJOIN_TTL ? "ttl" : devIdx > CombatNav.REJOIN_FIRST ? "late" : plan.brokenAt >= chaseAt ? "broken"
                : NavGeometry.far(chaseGoal, want) ? "goal" : hasEdits(old) && !editOk ? "noEdits" : null;
        int k = no != null ? -1 : io.github.noncontextual.playerecho.brain.control.nav.PathReuse.nearestAhead(old, devIdx, CombatNav.REJOIN_SPAN, p.getX(), p.getZ(), sy, CombatNav.REJOIN_R);
        if (no == null && k < 0) no = "noStep";
        if (no != null) {
            if (trace.enabled()) trace.event(p, now, "U chase no " + no);
            return false;
        }
        Path.Step at = old.get(k);
        PathSearch head = new PathSearch(g, P(), sx, sy, sz, new PathSearch.Goal(at.x(), at.y(), at.z(), 0), false, style);
        int n = head.step(REUSE_NODES);
        NavBudget.spend(p.getUUID(), n);
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:chaseRejoin:nodes", n);
        Path hp = head.path();
        if (head.status() != PathSearch.Status.FOUND || !hp.complete() || hp.last().x() != at.x() || hp.last().y() != at.y() || hp.last().z() != at.z()) {
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:chaseRejoin:miss");
            if (trace.enabled()) trace.event(p, now, "U chase miss " + head.status() + " " + n);
            return false;
        }
        Path joined = io.github.noncontextual.playerecho.brain.control.nav.PathReuse.splice(hp, old, k);
        continuing = true;
        plan.searchFall = 0;
        plan.searchEmergency = false;
        plan.adopt(joined, PlanState.Source.RESOLVE, chaseGoal, null, now);
        plan.asked = want;
        plan.replan = false;
        plan.replanWhy = 0;
        plan.searchWide = false;
        plan.lastSearch = now;
        chasePath = joined;
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:chaseRejoin:joined");
        if (trace.enabled()) trace.event(p, now, "U chase joined " + n + " " + hp.size() + "+" + (old.size() - k - 1));
        return true;
    }

    // ---------------- R1 走路路接回 / 限流 / 半截路走到头（docs/design/nav_batch3.md §1） ----------------

    /** R1：最近采纳的没有战斗目标的走路路、它的目标（采纳时 / 起搜时要去的）与 tick；最近一次以半截路收场的那一处（目标、起点、tick） */
    private Path walkPath;
    private PathSearch.Goal walkGoal, walkAsked, capGoal;
    private int walkAt = Integer.MIN_VALUE / 2, capX, capY, capZ, capAt = Integer.MIN_VALUE / 2;
    /** GameTest / 诊断：R1 接回成功、限流挡住、半截路留着的次数 */
    public int walkRejoins, walkThrottles, walkKeeps;

    private void markCap(PathSearch s, Path result, int now) {
        capGoal = plan.asked != null ? plan.asked : s.goal();
        Path.Step o = result.get(0);
        capX = o.x();
        capY = o.y();
        capZ = o.z();
        capAt = now;
    }

    /**
     * R1 a：上一 tick 刚因偏离丢掉的就是最近采纳的走路路（TTL 内、路没坏、目标没挪出 4 格）：取原路丢处往前 SPAN 步里离兵最近的一格
     * （PathReuse.nearestAhead），从兵脚下跑一次只走路、最多 REUSE_NODES 节点的小搜索接上去，拼上原路其余部分采纳
     */
    private boolean walkRejoin(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, PathSearch.Goal asked, int now) {
        // 这一小段搜索不经 grant、一次用完 REUSE_NODES：本 tick 预算剩的不够就不接（照常起整条搜索，由预算排队），不让一 tick 的展开数超出 nodesPerTick
        if (NavBudget.remaining() < REUSE_NODES) return false;
        Path old = walkPath;
        if (old == null || devPath != old || now - devAt > 2) return false;
        PathSearch.Goal match = plan.reuseMatchesConstruction(walkGoal, asked) && WalkRejoin.sameGoal(walkAsked, asked) ? asked : want;
        if (!plan.reuseMatchesConstruction(walkGoal, match)) return false;
        long t0 = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        try {
            String no = WalkRejoin.refuse(now, walkAt, plan.brokenAt, walkAsked, match);
            int k = no != null ? -1 : io.github.noncontextual.playerecho.brain.control.nav.PathReuse.nearestAhead(old, devIdx, WalkRejoin.SPAN, p.getX(), p.getZ(), sy, WalkRejoin.REJOIN_R);
            if (no == null && k < 0) no = "noStep";
            if (no != null) {
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:walkRejoin:no:" + no);
                if (trace.enabled()) trace.event(p, now, "U walk no " + no);
                return false;
            }
            Path.Step at = old.get(k);
            PathSearch head = new PathSearch(g, P(), sx, sy, sz, new PathSearch.Goal(at.x(), at.y(), at.z(), 0), false, style);
            int n = head.step(REUSE_NODES);
            NavBudget.spend(p.getUUID(), n);
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("nav:walkRejoin:nodes", n);
            Path hp = head.path();
            if (head.status() != PathSearch.Status.FOUND || !hp.complete() || hp.last().x() != at.x() || hp.last().y() != at.y() || hp.last().z() != at.z()) {
                io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:walkRejoin:miss");
                if (trace.enabled()) trace.event(p, now, "U walk miss " + head.status() + " " + n);
                return false;
            }
            Path joined = io.github.noncontextual.playerecho.brain.control.nav.PathReuse.splice(hp, old, k);
            continuing = true;
            plan.searchFall = 0;
            plan.searchEmergency = false;
            plan.adopt(joined, PlanState.Source.RESOLVE, walkGoal, null, now);
            plan.asked = want;
            plan.replan = false;
            plan.replanWhy = 0;
            plan.searchWide = false;
            plan.lastSearch = now;
            walkPath = joined;
            walkRejoins++;
            io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:walkRejoin:joined");
            if (trace.enabled()) trace.event(p, now, "U walk joined " + n + " " + hp.size() + "+" + (old.size() - k - 1));
            return true;
        } finally {
            io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:walkRejoin", t0);
        }
    }

    private int traceSnapAt = Integer.MIN_VALUE / 2, traceMoveAt = Integer.MIN_VALUE / 2;
    private String traceWho;
    /** 逐兵追查：最近一次经 NavService 调寻路的技能（类名；NavTrace 开着才写） */
    public String traceOwner = "-";

    /** 逐兵追查：这一次 moveTo 的调用方（栈上第一个不是 Navigator 的帧）与改地形 / 首领行程标记换了就记一行（目的地来回换的归因） */
    private void traceCaller(ServerPlayer p, Vec3 dest, boolean edits, int now) {
        String who = (edits ? "E" : "e") + (leaderTrip ? "T" : "t") + (exactTrip ? "X" : "x") + " " + traceOwner.substring(traceOwner.lastIndexOf('.') + 1) + " " + StackWalker.getInstance().walk(s -> s
                .filter(f -> !f.getClassName().endsWith(".Navigator")).limit(2).map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName() + ":" + f.getLineNumber())
                .collect(java.util.stream.Collectors.joining("<")));
        if (who.equals(traceWho)) return;
        traceWho = who;
        trace.event(p, now, String.format(java.util.Locale.ROOT, "M %s dest=%.1f,%.1f,%.1f", who, dest.x, dest.y, dest.z));
    }
    private boolean traceTarget;

    /** 逐兵追查的位置快照（宿主每次决策调；约每 20 tick 一行，不论这一 tick 有没有寻路）：nav = 最近 5 tick 内调过 moveTo */
    public void traceSnap(ServerPlayer p, int now) {
        if (!trace.enabled() || now - traceSnapAt < 20) return;
        traceSnapAt = now;
        Path fp = follow.path();
        trace.snapshot(p, now, "nav=" + (now - traceMoveAt <= 5) + " " + pathKind() + " " + (fp == null ? "-" : follow.index() + "/" + fp.size())
                + " wait=" + Math.max(0, (long) plan.giveUpUntil - now) + " queued=" + queued(now) + " target=" + traceTarget
                + " dest=" + (lastDest == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", lastDest.x, lastDest.y, lastDest.z)));
    }

    private static boolean whyOn() {   // 记不记 startWhy / directEnd：剖析、navTrace 或 debug 类别 route 开着（brawl_matrix_1207「trig 为什么是 ?」）
        return io.github.noncontextual.playerecho.brain.core.Prof.profile || trace.enabled() || io.github.noncontextual.playerecho.brain.core.DebugCat.ROUTE.on;
    }

    /** P4-0b：主搜索为什么起（tick 里起搜索那一处的析取项；whyOn 时才调，在 replan / replanWhy 复位之前） */
    private String startWhy(LivingEntity target, boolean partialEnd) {
        if (plan.search != null) return "targetMoved";
        if (follow.path() == null) {
            int d = directEnd;
            directEnd = 0;
            if (d == 1) return target != null ? "directStuck:target" : "directStuck:noTarget";
            if (d == 2) return "directLineFail";
            if (d == 3) return "directBridging";
            if (plan.replan) return "noPath:replan" + (10 + plan.replanWhy);
            return plan.goal == null ? "first" : "noPath:other";
        }
        if (plan.replan) return "replan" + (10 + plan.replanWhy);
        if (partialEnd) return "partialEnd";
        return target != null ? "moved:target" : "moved:follow";
    }

    /** GameTest 失败归因：现在跟的路的类型（- 没路、direct 直线、walk 完整走路、edit 完整改地形、partial 部分路、partialEdit 部分改地形）与目标格 */
    public String pathKind() {
        if (plan.direct) return "direct";
        Path fp = follow.path();
        if (fp == null) return plan.search != null ? "searching" : "-";
        boolean e = hasEdits(fp);
        return fp.complete() ? (e ? "edit" : "walk") : (e ? "partialEdit" : "partial");
    }

    public String goalDebug() { return NavDebug.goal(this); }

    public String trigDebug() { return NavDebug.trig(this); }

    public String pillarDebug(int now) { return NavDebug.pillar(this, now); }

    /** replay_fix_1121 A1 */
    static final int DIG_FACE_LOOK = 6, DIG_FACE_TTL = 20, DIG_FACE_PATIENCE = 60;
    private int digWaitAt = Integer.MIN_VALUE / 2, digWaitSince = Integer.MIN_VALUE / 2;

    /** replay_fix_1121 A1 */
    private boolean digFace(ServerPlayer p, int now) {
        var r = io.github.noncontextual.playerecho.brain.control.route.Reservations.get();
        Path fp = follow.path();
        if (fp != null) for (int i = follow.index() + 1, end = Math.min(fp.size(), i + DIG_FACE_LOOK); i < end; i++) {
            Path.Step s = fp.get(i);
            if (s.kind() != Moves.Kind.BREAK || s.edits() == null || s.edits().length == 0) continue;
            long e = s.edits()[0];
            var face = io.github.noncontextual.playerecho.brain.control.route.Reservations.Resource.of(io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.DIG_FACE,
                    WorldScope.id(p.level()), Moves.unpackX(e), 0, Moves.unpackZ(e));
            if (r.reserve(face, p.getUUID(), now, DIG_FACE_TTL)) return true;
            if (now - digWaitAt > 1) digWaitSince = now;
            digWaitAt = now;
            if (now - digWaitSince >= DIG_FACE_PATIENCE) plan.invalidate(PlanState.Reason.DIG_FACE, now);
            return false;
        }
        r.release(p.getUUID(), io.github.noncontextual.playerecho.brain.control.route.Reservations.Kind.DIG_FACE);
        return true;
    }

    /** 放块原子的耐心（被实体占着 / 点了没出方块的 tick 数）：同 PathFollow.BRIDGE_WATCH，看门狗通常同时到 */
    static final int PLACE_PATIENCE = 60;
    /** 当前的放块 / 挖掘原子（atoms_framework §7.3）：一格一个，换格或已结束就新开 */
    private io.github.noncontextual.playerecho.brain.core.PlaceAtom placeAtom;

    private io.github.noncontextual.playerecho.brain.core.PlaceAtom placeAtom(BlockPos at, ServerPlayer p) {
        long cell = Moves.pack(at.getX(), at.getY(), at.getZ());
        if (placeAtom == null || placeAtom.cell() != cell || placeAtom.finished()) {
            int x = at.getX(), y = at.getY(), z = at.getZ();
            placeAtom = new io.github.noncontextual.playerecho.brain.core.PlaceAtom(cell, PLACE_PATIENCE, atomFails, TUNE().failEdgeTicks, t -> placeCellFailed(p, x, y, z, t), null);
        }
        return placeAtom;
    }

    /** 放块原子的观察：目标格有不可替换的方块、身上有方块、别的活体碰撞箱占着这一格（掉落物 / 箭不挡放块） */
    static io.github.noncontextual.playerecho.brain.core.PlaceAtom.View placeView(ServerPlayer p, BlockPos at) {
        ServerLevel w = p.level();
        BlockState s = w.getBlockState(at);
        boolean occupied = !w.getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(at), e -> e != p && e.isAlive() && !e.isSpectator()).isEmpty();
        return new io.github.noncontextual.playerecho.brain.core.PlaceAtom.View(!s.isAir() && !s.canBeReplaced(), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p) > 0, occupied);
    }

    /**
     * 往 (x, y, z) 放块失败的寻路一侧（S3-1 B1）：放不下的是这一格本身（盔甲架 / 人站着）：从哪个方向来都放不下，整格记失败；
     * 占着它的实体碰撞箱盖到的格一起记（盔甲架高 1.975：垫高一格从上面搭也放不下）
     */
    private void placeCellFailed(ServerPlayer p, int x, int y, int z, int now) {
        plan.fails.failCell(Moves.pack(x, y, z), now + TUNE().failEdgeTicks);
        var cellBox = new net.minecraft.world.phys.AABB(x, y, z, x + 1, y + 1, z + 1);
        for (var e : p.level().getEntities(p, cellBox, e -> !e.isSpectator() && e.isAlive())) {
            var b = e.getBoundingBox();
            for (int bx = Mth.floor(b.minX); bx <= Mth.floor(b.maxX - 1e-7); bx++)
                for (int by = Mth.floor(b.minY); by <= Mth.floor(b.maxY - 1e-7); by++)
                    for (int bz = Mth.floor(b.minZ); bz <= Mth.floor(b.maxZ - 1e-7); bz++)
                        plan.fails.failCell(Moves.pack(bx, by, bz), now + TUNE().failEdgeTicks);
        }
    }

    /** path 里 from 之后第一个要改 cell 这一格的步的下标；没有 -1 */
    private static int editStep(Path path, int from, long cell) {
        for (int k = from + 1; path != null && k < path.size(); k++) {
            long[] e = path.get(k).edits();
            if (e != null && java.util.Arrays.stream(e).anyMatch(v -> v == cell)) return k;
        }
        return -1;
    }

    /**
     * 放块原子自己判定失败（耐心到了，失败格已由原子写好）：同搭路看门狗的处理——放掉桥头认领、失败边记在要放这一格的那一步上、重找
     */
    private void placeGaveUp(ServerPlayer p, BlockPos at, int now) {
        if (InputSession.debug) ModLog.LOG.info("[nav] {} place {} failed: {}", p.getName().getString(), at.toShortString(), placeAtom == null ? "-" : placeAtom.result());
        BridgeQueue.release(p.getUUID());
        Path fp = follow.path();
        Path.Step here = null, next = null;
        if (fp != null) {
            int i = follow.index();
            here = fp.get(Math.min(fp.size() - 1, i));
            next = fp.get(Math.min(fp.size() - 1, i + 1));
            int k = editStep(fp, i, Moves.pack(at.getX(), at.getY(), at.getZ()));
            if (k > 0) {
                here = fp.get(k - 1);
                next = fp.get(k);
            }
        }
        plan.invalidate(PlanState.Reason.PLACE_GAVE_UP, now);
        stepFailed(p, here, next, now);
    }

    /**
     * 放块原子前提报"刚失败过"（通用失败记忆还没到期，可能是别处写的）：失败格也记一份让规划知道，重找；不计失败次数
     */
    private void placeRecentlyFailed(BlockPos at, int now) {
        plan.fails.failCell(Moves.pack(at.getX(), at.getY(), at.getZ()), now + TUNE().failEdgeTicks);
        plan.invalidate(PlanState.Reason.PLACE_RECENT, now);
    }

    /** 放块原子这一 tick 的结局要寻路处理（失败 / 刚失败过）：处理完返回 true，调用方这一 tick 不再做别的 */
    private boolean placeEnded(ServerPlayer p, BlockPos at, io.github.noncontextual.playerecho.brain.core.PlaceAtom a, int now) {
        var r = a.result();
        if (r == null || r.done()) return false;
        if (r.kind() == io.github.noncontextual.playerecho.brain.core.AtomResult.Kind.FAILED) {
            placeGaveUp(p, at, now);
            return true;
        }
        if ("failedRecently".equals(r.reason())) {
            placeRecentlyFailed(at, now);
            return true;
        }
        return false;
    }

    /** 寻路 MINE 的挖掘原子失败的寻路一侧（S3-1 B2）：现在跟的路上 here → next 这一步记失败边并计一次失败 */
    private void mineFailed(ServerPlayer p, int now) {
        Path fp = follow.path();
        if (fp == null) {
            stepFailed(p, null, null, now);
            return;
        }
        stepFailed(p, fp.get(follow.index()), fp.get(Math.min(fp.size() - 1, follow.index() + 1)), now);
    }

    /** GameTest：正在挖的格（寻路 MINE 的挖掘原子未结束），没有为 Long.MIN_VALUE */
    public long digging() {
        return steps.digging();
    }

    /** GameTest：现在跟的路里有没有要改 cell 这一格的步 */
    public boolean pathEdits(long cell) {
        return editStep(follow.path(), follow.index() - 1, cell) >= 0;
    }

    /**
     * 一次寻路失败（first_principles_1104 S3-1 B0，取代原来只对上行的 climbStuck）：here → next 这一步记失败边（failEdgeTicks 内规划不用；
     * here 为 null = 只计数）；同一（脚格, 目标）累计 failLimit 次就交给命令层"到不了"（命令层按已有 100/200/400 重试）。上行 / 平地 / 下行一视同仁；
     * 垫柱失败另走 pillarFailed（badPillar / PillarClaims 不变）
     */
    private void stepFailed(ServerPlayer p, Path.Step here, Path.Step next, int now) {
        plan.failEdge(here, next, now + TUNE().failEdgeTicks);
        PathSearch.Goal gl = plan.asked != null ? plan.asked : plan.goal;
        if (gl == null) return;
        long at = Moves.pack(p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ());
        if (!plan.fails.count(at, gl.x(), gl.y(), gl.z(), P().goalMoved(), TUNE().failLimit)) return;
        // 上报"到不了"只对往上去的目标（同旧 climbStuck）：命令层收到后原地等首领，平地 / 往下（梯子口贴梯子慢）这样等会永远站着（ac_nav_ladder 11-04）
        if (gl.y() - p.getY() <= 1.5) return;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} failed {} times at {} toward {},{},{}: can't reach", p.getName().getString(), TUNE().failLimit,
                p.blockPosition().toShortString(), gl.x(), gl.y(), gl.z());
        unreachableAt = now;
        plan.invalidate(PlanState.Reason.GIVE_UP, now, p.position(), null);
    }

    /**
     * 目标挪动引起的重找按本兵相位轮到才起（P1 Stagger 相位，周期 repathEvery）：首领一转向全队目标同 tick 挪动，按"上次搜索满 repathEvery"
     * 会让全队同 tick 起搜、之后一直同步（11-04 逐 tick 归因：A* 按 tick%4 0.8 vs 4.1 ms）。最多晚 repathEvery − 1 tick；只用于跟随，追敌照旧
     */
    private boolean repathTurn(int now) {
        return Math.floorMod(now + rawPhase, P().repathEvery()) == 0;
    }

    /** 最近一次跟着一条往上、带改地形步骤的路的 tick（宿主转给命令层：还在往上垫 / 搭，不按"低 3.5 格内算同层"站定） */
    private int climbingAt = Integer.MIN_VALUE / 2;

    public boolean climbing(int now) {
        return now - climbingAt <= 5;
    }

    /** 接力跟随（relay_follow.md §2 第 1 条）：最近一次无目标的直接搜索没进展（没路 / 不算进展的半截路）或路长 > RouteParams.RELAY_DETOUR × 直线距离 */
    private int relayMissAt = Integer.MIN_VALUE / 2;

    public int relayMissAt() {
        return relayMissAt;
    }

    /** 接力跟随：当前跟的是首领足迹（足迹优先，不接力） */
    public boolean onTrail() {
        return trails.on();
    }

    /** 接力跟随 §2b 第 2 条：已接受、正在走的路（不卡住、不原地等、不排队），否则 null */
    public Path relayRoute(int now) {
        Path fp = follow.path();
        return fp == null || plan.stuckSince != Integer.MIN_VALUE || plan.waitPos != null || now < plan.giveUpUntil || waiting(now) ? null : fp;
    }

    public int relayIndex() {
        return follow.index();
    }

    /** 这几 tick 刚放弃了垫柱（end_campaign §2.1b ③）：宿主转给命令层按"到不了"处理 */
    public boolean unreachable(int now) {
        return now - unreachableAt <= 2;
    }

    // ---------------- 桥头排队、窄地单列过（end_campaign §2.1；QueueGate / SideRoute，arch_split_0806 §2.4 第 4 步） ----------------

    /** 测试钩子：FileQueueCreditTest 按此名读（值在 QueueGate） */
    public static final int QUEUE_CREDIT = QueueGate.QUEUE_CREDIT;
    /** 排队：读本 tick 的目的地、追打目标位置、连续搭路，超额侧路经 trySideRoute 回到本类 */
    final QueueGate queue;

    private QueueGate createQueue() {
        return new QueueGate(new QueueGate.Host() {
            @Override
            public Vec3 lastDest() {
                return lastDest;
            }

            @Override
            public Vec3 targetAt() {
                return targetAt;
            }

            @Override
            public boolean bridging(int now) {
                return Navigator.this.bridging(now);
            }

            @Override
            public BlockPos runAt() {
                return runner.at();
            }

            @Override
            public void trySideRoute(ServerPlayer p, Path path, int entrance, int hit, int now) {
                Navigator.this.trySideRoute(p, path, entrance, hit, now);
            }
        }, host);
    }
    /** 排队超额侧路（SideRoute）：换路经 plan.adopt，采用后清排队计数经 queue */
    final SideRoute side;

    public void holdCell(boolean on) {
        queue.holdCell(on);
    }

    /** 桥头排队 / 窄地单列 / 排队计数（QueueGate） */
    public boolean queued(int now) {
        return queue.queued(now);
    }

    public boolean waiting(int now) {
        return queue.waiting(now) || now - digWaitAt <= 1;  // replay_fix_1121 A1
    }

    /** 找不到路原地等（PlanState.waitingNoPath）：推进契约算寻路器在等（BotUnit.navWorking） */
    public boolean waitingNoPath(int now) {
        return plan.waitingNoPath(now);
    }

    public Navigator filing(double stillSpeed, int stillPatience) {
        queue.filing(stillSpeed, stillPatience);
        return this;
    }

    public Navigator roads(io.github.noncontextual.playerecho.brain.data.HabitView habits,Rng rng) {
        roadWork.configure(habits,rng);return this;
    }
    public int[] roadCounts() { return roadWork.completed.clone(); }
    public void cancelRoadWork() { roadWork.cancel(); }
    public String roadDebug() { return roadWork.debug(); }
    private boolean road(ServerPlayer p,Vec3 dest,boolean allowed,boolean start,int now) {
        if(!roadWork.active() && (!start || !allowed || !roadWork.due(now)))return false;
        var needed=new java.util.HashSet<Long>();
        // 长路的远端在规划后可能已卸：没加载的格不读（同步加载），不算要补
        if(follow.path()!=null)for(var step:follow.path().steps())if(step.edits()!=null)for(long at:step.edits())
            if(p.level().hasChunk(Moves.unpackX(at)>>4,Moves.unpackZ(at)>>4)&&p.level().getBlockState(new BlockPos(Moves.unpackX(at),Moves.unpackY(at),Moves.unpackZ(at))).isAir())needed.add(at);
        boolean busy=roadWork.tick(p,dest,allowed,Math.max(8,needed.size()+2),start,now);
        if(roadWork.changed()){plan.invalidate(PlanState.Reason.ROAD,now);return true;}
        if(busy)editTick=now;
        return busy;
    }

    public Navigator building(double patience, double gap, int rest) {
        queue.building(patience, gap);
        steps.cadence(rest);
        return this;
    }

    public int pillarPauses() { return steps.pillarPauses(); }
    public int leapAborts() { return steps.leapAborts(); }

    public int sideAttempts() { return side.attempts(); }

    public int queueWaits() { return queue.queueWaits(); }

    public String queueDebug() { return NavDebug.queue(this); }

    public boolean sidePending() {
        return side.pending();
    }

    /**
     * 排队超额起侧路（SideRoute.prepare / started）：PathSearch 在这里构造（gametest ReplanConstructionMixin 注入本方法里的构造调用）
     */
    private void trySideRoute(ServerPlayer p, Path path, int entrance, int hit, int now) {
        var s = side.prepare(p, path, entrance, hit, rule, now);
        if (s == null) return;
        side.started(new PathSearch(s.grid(),P(),s.x(),s.y(),s.z(),plan.goal,
                editOk&&host.terrainAllowed(p),style), s, p, lastDest, now);
        io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:start:side");
    }

    /** 连续倒退搭路开关（AC-BRIDGE-5；GameTest 量改前速率时关掉） */
    public static boolean BRIDGE_RUN = true;
    /** 连续倒退搭路的每兵状态与执行（RUN 块，arch_split_0806 §2.4 第 2 步）；放块原子与失败回写仍在本类 */
    private final BridgeRun runner = new BridgeRun(new BridgeRun.Placing() {
        @Override
        public io.github.noncontextual.playerecho.brain.core.PlaceAtom atom(BlockPos at, ServerPlayer p) {
            return placeAtom(at, p);
        }

        @Override
        public boolean ended(ServerPlayer p, BlockPos at, io.github.noncontextual.playerecho.brain.core.PlaceAtom a, int now) {
            return placeEnded(p, at, a, now);
        }
    });

    /** 路径步骤执行（StepExecutor）：改地形进度时间戳、看路许可、步态走位、放块原子与垫柱 / 挖掘失败的规划一侧回到本类 */
    private final StepExecutor steps;

    private StepExecutor createSteps() {
        return new StepExecutor(plan, queue, runner, new StepExecutor.Host() {
            @Override
            public void markEdit(int now) {
                editTick = now;
            }

            @Override
            public void markMine(int now) {
                mineTick = now;
            }

            @Override
            public Vec3 lastDest() {
                return lastDest;
            }

            @Override
            public void lookFree(boolean flat, boolean narrow, double straight, ServerPlayer p, Vec3 to, int now) {
                grantLookFree(flat, narrow, straight, p, to, now);
            }

            @Override
            public void stride(McBlockGrid g, ServerPlayer p, Vec3 to, boolean sprint, boolean jump, Vec3 jumpToward, double straight) {
                Navigator.this.stride(g, p, to, sprint, jump, jumpToward, straight);
            }

            @Override
            public double sneakFrom() {
                return sneakFrom;
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails() {
                return atomFails;
            }

            @Override
            public void mineFailed(ServerPlayer p, int now) {
                Navigator.this.mineFailed(p, now);
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.PlaceAtom placeAtom(BlockPos at, ServerPlayer p) {
                return Navigator.this.placeAtom(at, p);
            }

            @Override
            public boolean placeEnded(ServerPlayer p, BlockPos at, io.github.noncontextual.playerecho.brain.core.PlaceAtom a, int now) {
                return Navigator.this.placeEnded(p, at, a, now);
            }

            @Override
            public void banPillar(BlockPos at, int now) {
                Navigator.this.banPillar(at, now);
            }

            @Override
            public void releaseClaim(ServerPlayer p) {
                Navigator.this.releaseClaim(p);
            }

            @Override
            public void pillarFailed(ServerPlayer p, BlockPos at, boolean jumps, int now) {
                Navigator.this.pillarFailed(p, at, jumps, now);
            }
        }, host);
    }

    /** 测试钩子：这一段按下的 tick（NavGameTests AC-BRIDGE-9 照报） */
    public java.util.List<Integer> runPressTicks() {
        return runner.runPressTicks;
    }

    /** 测试钩子：按住右键档这一段右键没按住的 tick（NavGameTests AC-BRIDGE-9：跨过松开的间隔不按 4 的倍数判） */
    public java.util.List<Integer> runReleaseTicks() {
        return runner.runReleaseTicks;
    }

    /** 测试钩子：这一段打空的拍子数（NavGameTests AC-BRIDGE-9 照报） */
    public int runEmptyBeats() {
        return runner.runEmptyBeats;
    }

    public Navigator bridgeHabit(io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.Params params, io.github.noncontextual.playerecho.brain.core.Dist judge,
                          io.github.noncontextual.playerecho.brain.core.Rng rng) {
        runner.habit(params, judge, rng);
        return this;
    }

    /** 正在连续倒退搭路（2 tick 内执行过）：宿主丢了目标也先不丢路（背对目标倒退时看不见它，忘了再想起来会换成走路的路、从桥头走下去） */
    public boolean bridging(int now) {
        return runner.running(now);
    }

    /** 悬空直线搭过去时道往一侧散开的格数（≤ 30 名兵时；人多按 Crowd.scale 放大：100 名约 11 格、350 名约 20 格）。-Dplayerecho.navLane=0 关 */
    static final double LANE_BASE = Double.parseDouble(SwitchRegistry.property("playerecho.navLane", "6"));
    static final double MATE_BUILD_R = 3, MATE_AHEAD = 0.5, MATE_LANE = 1.2;
    static final int MATE_BUILD_WITHIN = 40;

    /**
     * 正前方有别的兵正在搭 / 垫：朝目的地方向 MATE_BUILD_R 格内、偏离自己这条直线不到 MATE_LANE 格的兵，连续搭路在跑或 MATE_BUILD_WITHIN tick 内动过方块。
     * 这时不另起直线（跟在它后面排队 / 走侧路）；它在旁边搭的不算——各搭各的一道。
     * 11-14 收窄：原来是「身边 5 格内任何人在搭，或者自己在排队 / 等」都算——出地狱门的平台上一百多个兵互相都在 5 格内，只有头几个搭，
     * 其余蹲在台边等（作者 11-14 录像：头 400 tick 142 名里约 36 名蹲着不动，最长蹲了 1,869 tick；作者「要过好久才搭」），
     * 而且排上队以后这一条恒为真、出不来。作者 11-13 要的是「同时搭过来」
     */
    private boolean mateBuildingNear(ServerPlayer p, Vec3 dest, int now) {
        double dx = dest.x - p.getX(), dz = dest.z - p.getZ(), len = Math.hypot(dx, dz);
        if (len < 1e-3) return false;
        dx /= len;
        dz /= len;
        for (var e : p.level().getEntities(p, p.getBoundingBox().inflate(MATE_BUILD_R), q -> q instanceof ServerPlayer)) {
            double vx = e.getX() - p.getX(), vz = e.getZ() - p.getZ();
            if (vx * dx + vz * dz < MATE_AHEAD || Math.abs(vx * dz - vz * dx) > MATE_LANE) continue;
            Navigator other = host.navigatorOf((ServerPlayer) e);
            if (other != null && (other.bridging(now) || other.editing(now, MATE_BUILD_WITHIN))) return true;
        }
        return false;
    }

    /** 垫高起跳前碰撞箱中心离这一列中心的容差（格）：0.2 = 碰撞箱整个在这一列里 */
    static final double PILLAR_CENTER = 0.2;

    /** 被网住先砍网（WEB 块，arch_split_0806 §2.4 第 2 步）：砍的那一 tick 记改地形 / 挖的进度时间戳 */
    private final WebCutter webCutter;
    /** 卡住脱困（DIG 的 digOut / 脱困部分，arch_split_0806 §2.4 第 2 步）：作废路径、写进度时间戳、砍网与失败记忆经 Host 回到本类 */
    private final Unstick unsticker;

    private Unstick createUnsticker() {
        return new Unstick(new Unstick.Host() {
            @Override
            public boolean cutWeb(ServerPlayer p, McBlockGrid g, int now) {
                return Navigator.this.cutWeb(p, g, now);
            }

            @Override
            public boolean clearAbsentWeb(int now) {
                return webCutter.clearAbsent(now);
            }

            @Override
            public void abandonPath() {
                plan.invalidate(PlanState.Reason.UNSTICK);
            }

            @Override
            public void edited(int now) {
                editTick = mineTick = now;
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails() {
                return Navigator.this.atomFails;
            }
        }, host);
    }

    /**
     * 卡住脱困（AC-STUCK-2，Unstick.unstick）：碰撞箱卡进方块超过 WALL_TICKS 挖掉重叠的方块；四面封死超过 BOX_TICKS 朝 toward 挖开再走进去。
     * 返回 true = 这一 tick 在脱困（调用方不再走路）
     */
    public boolean unstick(ServerPlayer p, Vec3 toward) {
        return unsticker.unstick(p, toward);
    }

    public boolean commitClearUnstick(ServerPlayer p) {
        return unsticker.commitClear(p);
    }

    public boolean trapped(ServerPlayer p) {
        return unsticker.trapped(p);
    }

    /** 被网困住三选一 WebEscape 经 Navigator.webCut 调用：本 tick 在砍网（WebCutter.webCut） */
    public boolean webCut(ServerPlayer p) {
        return webCutter.webCut(p);
    }

    /**
     * 被网困住（宿主 WebProbe：脚格或头格是网）：脚、头两格记进失败记忆，failEdgeTicks 内规划不走进去（只在那一格还是网时算，砍掉 / 冲掉的不管）。
     * 没剑的兵扔珍珠出网后，路又穿回同一张网、再困再扔，直到摔死（#13 no_tools，fix/d1-air 报告）。新记上时丢掉接回用的旧路，下一次重找绕开
     */
    public void webTrapped(ServerPlayer p, int now) {
        BlockPos b = p.blockPosition();
        int until = now + TUNE().failEdgeTicks;
        boolean fresh = plan.fails.avoidCell(Moves.pack(b.getX(), b.getY(), b.getZ()), until);
        fresh |= plan.fails.avoidCell(Moves.pack(b.getX(), b.getY() + 1, b.getZ()), until);
        if (!fresh) return;
        walkPath = reusePath = chasePath = null;
        plan.replan = true;
        if (trace.enabled()) trace.event(p, now, "W webTrapped");
    }

    private boolean cutWeb(ServerPlayer p, McBlockGrid g, int now) {
        return webCutter.cut(p, g, now);
    }

    /**
     * 身体碰到传送门方块（刚从门里出来、被击退进去）就先走出来：往 2 格内离身体中心最近、脚头都不在传送门里的可站格走。
     * 可站格可以低一格：贴地表的门框底在地面上一格，站在门里时门前门后的地面比脚低 1（07_24、07_49、08_11 录像里出不了门的兵都是这种门）。
     * 返回 true 表示这一 tick 在出门（调用方不再做别的移动）。
     */
    public boolean leavePortal(ServerPlayer p) {
        McBlockGrid g = new McBlockGrid(p, pos -> false, false);
        int x = p.getBlockX(), y = Mth.floor(p.getY() + 0.01), z = p.getBlockZ();
        if (!InputHazard.inPortal(g, p)) return false;
        double best = Double.POSITIVE_INFINITY;
        Vec3 to = null;
        for (int dy = 0; dy >= -1; dy--) {
            int cy = y + dy;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int cx = x + dx, cz = z + dz;
                    if (!Moves.standable(g, cx, cy, cz) || Cell.has(g.cell(cx, cy, cz) | g.cell(cx, cy + 1, cz), Cell.PORTAL)) continue;
                    // 低一格的出口：先在现在的高度走进那一列再落下去，那一列在现在脚、头的高度也要让身体过得去
                    if (dy < 0 && !(Cell.feet(g.cell(cx, y, cz)) && !Cell.has(g.cell(cx, y, cz), Cell.LOW) && Cell.head(g.cell(cx, y + 1, cz)))) continue;
                    double d = Math.hypot(cx + 0.5 - p.getX(), cz + 0.5 - p.getZ());
                    if (d < best) {
                        best = d;
                        to = new Vec3(cx + 0.5, cy, cz + 0.5);
                    }
                }
            }
        }
        if (to == null) return false;
        plan.invalidate(PlanState.Reason.PORTAL);
        Walk.walk(p, to, false, false, false);
        return true;
    }

    /** 步态走位（GaitControl.stride），按本 tick 的目的地 */
    private void stride(McBlockGrid g, ServerPlayer p, Vec3 to, boolean sprint, boolean jump, Vec3 jumpToward, double straight) {
        stride(g, p, to, sprint, jump, jumpToward, straight, null);
    }

    private void stride(McBlockGrid g, ServerPlayer p, Vec3 to, boolean sprint, boolean jump, Vec3 jumpToward, double straight,
                        GaitControl.JumpGeometry geometry) {
        if (swimTo(g, p, to)) return;
        gaitCtl.stride(g, p, to, sprint, jump, jumpToward, straight, lastDest, geometry);
        swim.released(p);
    }

    /** 游泳驾驶（docs/design/swimming.md §A）：每兵一份 */
    public final SwimControl swim = new SwimControl();
    /** 这一 tick 正在按路径步骤走（StepExecutor 调 stride 时）：游泳驾驶从路上往前看 */
    private boolean pathStride;

    private boolean swimTo(McBlockGrid g, ServerPlayer p, Vec3 to) {
        if (!swim.follow(g, p, to, follow.path(), pathStride ? follow.index() : -1)) return false;
        lookFreeAt = Integer.MIN_VALUE;
        return true;
    }

    /**
     * 起点格：脚所在列往下 3 格内第一个可站格（跳在半空时）；脚所在列整列都不可站（贴着玻璃板、铁栏杆这类薄方块站时，
     * 身体中心会落在它的格里）就取相邻列里离身体中心最近的
     */
    static long start(McBlockGrid g, ServerPlayer p) {
        return consumeStart(projectStart(g, StartBody.of(p)));
    }

    private static long draftedStart(McBlockGrid g, ServerPlayer p, NavDraft draft, boolean valid) {
        long time = Prof.t0();
        StartDraft result = null;
        if (draft != null && draft.start != null) {
            if (valid && draft.body.equals(StartBody.of(p))) result = draft.start;
            if (Prof.profile) Prof.count(result != null ? "nav:draftCommit:start" : "nav:draftConflict:start", 1);
        }
        long start = result == null ? start(g, p) : consumeStart(result);
        Prof.lap("nav:startSlot", time);
        return start;
    }

    private static long consumeStart(StartDraft result) {
        if (result.surfaceLift) io.github.noncontextual.playerecho.brain.control.nav.NavProf.note("nav:water:startLift");
        return result.cell;
    }

    private static StartDraft projectStart(McBlockGrid g, StartBody body) {
        int x = body.bx, z = body.bz, y = body.y;
        // BF1130（docs/design/climb_back.md §2）
        BlockPos support = body.support;
        int preferredX = x, preferredZ = z;
        if (support != null && support.getY() == y - 1
                && Math.abs(support.getX() - x) <= 1 && Math.abs(support.getZ() - z) <= 1) {
            preferredX = support.getX();
            preferredZ = support.getZ();
        }
        long best = Moves.pack(x, y, z);
        double bestD = Double.POSITIVE_INFINITY;
        boolean surfaceLift = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                double d = x + dx == preferredX && z + dz == preferredZ ? -1
                        : Math.hypot(x + dx + 0.5 - body.x, z + dz + 0.5 - body.z);
                if (d >= bestD) continue;
                // W1（nav_batch3 §2）：脚在水下（浮着时脚常在水面格下一格，被打下水更深）：起点取这一列往上的水面节点
                int lift = SwimSurface.ON ? SwimSurface.surfaceAbove(g, x + dx, y, z + dz) : SwimSurface.NONE;
                if (lift != SwimSurface.NONE && lift > y) {
                    bestD = d;
                    best = Moves.pack(x + dx, lift, z + dz);
                    if (dx == 0 && dz == 0) surfaceLift = true;
                    continue;
                }
                for (int k = 0; k <= PathFollow.START_DROP; k++) {
                    if (Moves.standable(g, x + dx, y - k, z + dz)) {
                        bestD = d;
                        best = Moves.pack(x + dx, y - k, z + dz);
                        break;
                    }
                }
            }
        }
        return new StartDraft(best, surfaceLift);
    }

    /** dest 往下投影到可站格；strict 且投影成功才是精确目标，否则是半径 2 的松目标；放开的门格是精确目标 */
    private static PathSearch.Goal goal(McBlockGrid g, Vec3 dest, boolean strict) {
        return goal(g, goalCell(dest), strict);
    }

    private static BlockPos goalCell(Vec3 dest) {
        return new BlockPos(Mth.floor(dest.x), Mth.floor(dest.y + 0.01), Mth.floor(dest.z));
    }

    private static PathSearch.Goal draftedGoal(McBlockGrid g, Vec3 dest, boolean strict, NavDraft draft, boolean valid) {
        long time = Prof.t0();
        BlockPos cell = goalCell(dest);
        PathSearch.Goal result = null;
        if (draft != null && (draft.goal != null || draft.previousGoal != null)) {
            var candidate = draft.goal != null && cell.equals(draft.goal.cell) ? draft.goal : draft.previousGoal;
            if (valid && candidate != null && cell.equals(candidate.cell)) {
                result = candidate.project(strict);
            }
            if (Prof.profile) Prof.count(result != null ? "nav:draftCommit:goal" : "nav:draftConflict:goal", 1);
        }
        if (result == null) result = goal(g, cell, strict);
        Prof.lap("nav:goalSlot", time);
        return result;
    }

    private static PathSearch.Goal goal(McBlockGrid g, BlockPos cell, boolean strict) {
        int x = cell.getX(), z = cell.getZ(), y = cell.getY();
        // 跟首领过门：分到的门格本身是终点（末地门格下面没有落脚处，投影不到可站格）
        if (g.terminal(x, y, z)) return new PathSearch.Goal(x, y, z, 0);
        // 游泳（swimming.md §B）：潜水者的目的地在水下（池底、水下的敌人）：目标取这一串游泳格的顶（那一列的节点），到了由游泳驾驶潜下去
        if (io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.diver(g) && io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.swimCell(g, x, y, z)) {
            int top = io.github.noncontextual.playerecho.brain.control.nav.SwimSurface.runTop(g, x, y, z);
            if (top - y <= io.github.noncontextual.playerecho.brain.control.nav.CombatNav.SWIM_COLUMN_MAX && Moves.standable(g, x, top, z))
                return new PathSearch.Goal(x, top, z, strict && top == y ? 0 : 2);
        }
        for (int k = -1; k <= 4; k++) {
            if (Moves.standable(g, x, y - k, z)) return new PathSearch.Goal(x, y - k, z, strict ? 0 : 2);
        }
        return new PathSearch.Goal(x, y, z, 2);
    }

    /** BF1127 G2 c：按脚下格与目标格缓存 */
    private long joinedFrom = Long.MIN_VALUE, joinedTo = Long.MIN_VALUE;
    private boolean joinedHit;

    private boolean wantJoined(McBlockGrid g, int sx, int sy, int sz, PathSearch.Goal want) {
        long from = io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(sx, sy, sz), to = io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(want.x(), want.y(), want.z());
        if (from != joinedFrom || to != joinedTo) {
            joinedFrom = from;
            joinedTo = to;
            joinedHit = want.strict() || !g.readOnly(() -> io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g, want.x(), want.y(), want.z()))
                    || g.readOnly(() -> PathSearch.joined(g, P(), sx, sy, sz, want.x(), want.y(), want.z(), (int) Math.ceil(want.radius()), 1));
        }
        return joinedHit;
    }

    /** 首领旁边要搭上去的格：就是这一格（脚高 = dest 所在格），已经站得住或下面要放块都一样，精确目标（AC-BRIDGE-4） */
    private static PathSearch.Goal climbGoal(McBlockGrid g, Vec3 dest) {
        return new PathSearch.Goal(Mth.floor(dest.x), Mth.floor(dest.y + 0.01), Mth.floor(dest.z), 0);
    }
}
