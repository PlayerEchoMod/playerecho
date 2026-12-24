package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.data.NullTuning;

import java.util.EnumMap;
import java.util.Map;

/**
 * 移动代价的唯一来源（O11 M1，docs/design/movement_fit_o11.md §2.7）：可调值读 skills/pursue.json 的 共用段（经 NullTuning 读一次），
 * 原版运动耗时在 Primitives（M6），疾跑跳距离在 nav/SprintJump；同一个量多处用时都从这里取，不在调用处另写数。
 * 几处口径不一的（docs/research/o11_change_inventory_1120.md §3.3）照各处现行行为分成几个具名值 / 函数并列在这里，等 O11 拟合时合并。
 * 依赖只朝一个方向：nav 读这里，这里不引 nav 的类型（11-20 拆 M1 ↔ nav 环）。
 *
 * @param placePenalty 每放一块的材料罚分 m0（tick 量纲，待录像标定；搜索里 NavParams.placePenalty 是同一个 json 值）
 * @param breakPenalty 每挖一块的固定开销（tick），另乘每兵 build.digVsDetour
 * @param webCutTicks  砍一个网格的用时（pursue.json webCutTicks；Primitives 的 WEB_CUT 原语读它）
 */
public record RouteParams(double placePenalty, double breakPenalty, int webCutTicks) {
    private static final io.github.noncontextual.playerecho.brain.data.PerRegistry<RouteParams> INSTANCE = new io.github.noncontextual.playerecho.brain.data.PerRegistry<>(reg -> {
            NullTuning t = NullTuning.get(reg);
            return new RouteParams(t.nav.placePenalty(), t.nav.breakPenalty(), t.webCutTicks);
        });

    /** 运行时的参数（skills/pursue.json 共用段）；按注册表实例缓存 */
    public static RouteParams get() {
        return INSTANCE.get();
    }

    // ---------------- 方块稀缺（两套同时生效，inventory §3.3 第 1 行） ----------------

    /** 开搜时可放块数 ≥ BLOCK_REF 按 1 计，少了按 BLOCK_REF / n 放大 */
    public static final double BLOCK_REF = 64;
    /** 沿路已用块数占预算的比例 frac：每块另加 base × SCARCITY × frac² */
    public static final double SCARCITY = 2;

    /** 材料罚分随开搜时块数 n 的倍率 max(1, BLOCK_REF / n)；n = Integer.MAX_VALUE（不限块）为 1 */
    public static double blockScale(int n) {
        return n == Integer.MAX_VALUE ? 1 : Math.max(1, BLOCK_REF / Math.max(n, 1));
    }

    /** 沿路用块占预算 frac 时，基础放块罚分 base 之外再加的 base × SCARCITY × frac² */
    public static double budgetSurcharge(double base, double frac) {
        return base * SCARCITY * frac * frac;
    }

    // ---------------- 绕远比（三处三个量，inventory §3.3 第 3 行） ----------------

    /** 想下去（DESCEND.md §3 第 2 条）：路步数 > DESCEND_DETOUR × 水平距离（格）+ DESCEND_DETOUR_SLACK */
    public static final double DESCEND_DETOUR = 3, DESCEND_DETOUR_SLACK = 20;
    /** 接力（relay_follow.md §2 第 1 条）：直接路步数 > RELAY_DETOUR × 直线距离 */
    public static final double RELAY_DETOUR = 3;
    /** 借走廊（SharedCorridors）：每格进展代价不超过来源路的 CORRIDOR_COST_GROWTH 倍、也不超过 CORRIDOR_MAX_STRETCH × 疾跑一格 */
    public static final double CORRIDOR_COST_GROWTH = 1.25, CORRIDOR_MAX_STRETCH = 2;

    /** 路（steps 步）比水平距离 horizontal 绕得多到该想下去 */
    public static boolean descendDetour(int steps, double horizontal) {
        return steps > DESCEND_DETOUR * horizontal + DESCEND_DETOUR_SLACK;
    }

    /** 换计划的 U 门槛（tick 当量）：新做法比现做法高出这么多才换。M0 换计划（MoveIntent）与追敌赶路从战斗技能手里接身体（FollowLift.chaseCarries，follow_combat_1208）同读 */
    public static final double SWITCH_DU = 20;

    // ---------------- 非步行手段的几何门 ----------------

    /** 坑至少这么宽才用珍珠 / 鞘翅跳过（PearlCrossing 的坑宽、FlightRoutes 搭路改飞的最短航线） */
    public static final int GAP_MIN = 4;
    // SPAR15
    public static final int SHORT_FLIGHT = 16;
    /** 风弹跳的门：落点比脚高 ≤ WIND_DY、水平 ≤ WIND_XZ（锤兵 FollowLift 选风弹跳、M2 WindJump 提候选同一门） */
    public static final double WIND_DY = 7, WIND_XZ = 4;
    /** W3-4：洞口从脚下那一格沿四个水平方向最远找几格；出口下的落差最多往下数几格 */
    public static final int MOUTH_REACH = 6, MOUTH_DROP_SCAN = 32;
    /** W3 R4 cave：挖往洞口时离口子比此前最近还近这么多格算有进展，失败时限从此刻重计 FAIL_TTL */
    public static final double MOUTH_PROGRESS = 0.5;
    /** W3-8 I7：航线净空走廊的最大水平半宽（格）、计划有效期（tick） */
    public static final double FLIGHT_CORRIDOR_MAX = 3;
    public static final int FLIGHT_PLAN_TTL = 200;
    /** W3 R3 L3：出了走廊（或没有计划）时的存活前视（站立体沿 5 tick 速度）全服每 tick 至多几次；没轮到的兵沿用上一次的结果 */
    public static final int FLIGHT_PROBES_PER_TICK = 8;
    /** W3 R3 L3：提前滑向落点的直线要高出走廊地面剖面几格（推演与实飞的下沉差） */
    public static final double LANDING_GLIDE_MARGIN = 1;
    /** W3 R3 L3：短程跳的碰撞缓存（FlightSpace）沿航线水平半宽、落点以下 / 航点以上留的格数 */
    public static final int HOP_SPACE_LATERAL = 6, HOP_SPACE_BELOW = 6, HOP_SPACE_ABOVE = 10;
    /** W3 R3 L3：战斗俯冲线（自己 → 目标）重排的事件门：目标挪了 > DIVE_REPLAN_MOVE 格，或朝向变了 > DIVE_REPLAN_YAW 度；最长 DIVE_PLAN_TTL tick */
    public static final double DIVE_REPLAN_MOVE = 4, DIVE_REPLAN_YAW = 30;
    public static final int DIVE_PLAN_TTL = 40;

    /** W4-E：FollowLift 竖直爬升的目标在落点上方 CLIMB_ABOVE_MIN + [0, CLIMB_ABOVE_SPAN) 格；落地段长时烟花比一级多出的余劲超过 CLIMB_OVERSHOOT 格就放平绕圈 */
    public static final double CLIMB_ABOVE_MIN = 1.5, CLIMB_ABOVE_SPAN = 1.5, CLIMB_OVERSHOOT = 10;
    /** W4-E：顶下爬升多烧掉的一发烟花折多少 tick（进 Features.keep；AI 助手代定，待拟合） */
    public static final double WASTED_ROCKET_TICKS = 20;

    /**
     * W5-0 粗路线（waves/W5.md r4 / r5，AI 助手代定）：一次粗搜索的展开上限逐级放大，撞上限 = 未评估，COARSE_RETRY tick 后升一级接着算；
     * 最后一级仍撞 = 粗层不参与这个终点 COARSE_GIVE_UP tick；每军同时在算 ≤ COARSE_ARMY_SEARCHES 个；每军缓存 COARSE_ARMY_LRU 个终点；
     * 兵比价后拒掉的终点 COARSE_REJECT_TTL tick 内不再要粗路线（= 路线缓存过期）
     */
    public static final int[] COARSE_NODES = {8000, 16000, 40000};
    public static final int COARSE_RETRY = 100, COARSE_GIVE_UP = 400, COARSE_ARMY_SEARCHES = 4, COARSE_ARMY_LRU = 64, COARSE_REJECT_TTL = 400;

    /** 战斗放手后旧计划还能续用的偏离（格）：当前位置到旧计划剩余段的距离（作者 11-20 统一口径，movement_fit_o11 §2.7 M5 修订 / §2.8） */
    public static final double RESUME_SLACK = 2;

    /** B3-2（o11_batch3_interfaces §B3-2，movement_fit_o11 §9-6）；珍珠另有每兵系数（Tuning.weight，design/pearl_cost_1210.md） */
    private static final EnumMap<Situation, Double> KEEP_WEIGHT = new EnumMap<>(Map.of(
            Situation.DISENGAGE, 0.0, Situation.CHASE, 0.5, Situation.FOLLOW, 1.0, Situation.TRAVEL, 1.0));

    /** 追敌珍珠：对手身边这么多格内有别的敌人就不扔 */
    public static final double CHASE_PEARL_MATES = 8;

    /** 追敌时扔不扔珍珠（P1217b）：看得见的主目标在吃东西，它 CHASE_PEARL_MATES 格内没有别的看得见的敌人 */
    public static boolean chasePearl(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        var t = s.target();
        if (t == null || !t.visible || !t.eating) return false;
        for (var e : s.visibleEnemies())
            if (e.id != t.id && e.pos.sub(t.pos).length() <= CHASE_PEARL_MATES) return false;
        return true;
    }

    /** B3-2：用途 → 道具「留作脱身」的保留权重（乘 routeScore.json keep.pearl） */
    public static double keepWeight(Situation purpose) {
        return KEEP_WEIGHT.get(purpose);
    }

    /**
     * 珍珠扔了会不会死（作者 11-20「能不能扔取决于扔了会不会死」）：血量（含吸收）大于落地伤害才可行。赶路珍珠唯一的血量判定——
     * 选路（Pearl / WindPearl.available）与执行层（TravelPearl.hasPearl）都只调它；留多少血归选路风险项（Pearl.landingHurt）
     */
    public static boolean pearlSurvives(double hp, double damage) {
        return hp - damage > 0;
    }
}
