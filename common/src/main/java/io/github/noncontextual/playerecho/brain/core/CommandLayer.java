package io.github.noncontextual.playerecho.brain.core;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 命令层（docs/SKILLS.md §6.7，C7），每兵一份，纯 Java：待命 Hold、追猎 Hunt、阵型的阵位与接近点、游击后撤窗口、
 * 无目标时的跟随与归队（REGROUP）。适配器每 tick 先调 beginTick（目标选择之前，游击窗口），选完目标再调 update 取本 tick 的 Order。
 * 不含战斗逻辑；有目标时不占通道，只给接近点。
 * 归队不由本层判（v3_contracts §7 第 3 条）：需要层换到执行命令时开一段（ReturnCommitment），本层下一 tick 起给 REGROUP（停顿、走回阵位、到了结束）；
 * 本层不再有「交战 → 没目标 → 归队」的状态机
 */
public final class CommandLayer {
    /** ENGAGE / RETREAT = 本 tick 有目标（命令不占通道，无状态）；REGROUP = 需要层开的这一段归队；FOLLOW = 其余 */
    public enum Mode { ENGAGE, RETREAT, REGROUP, FOLLOW }

    /**
     * followRadius：离阵位多远才走过去（现行 2.5）；regroupDelay：需要层开归队后先停多少 tick 再走（每兵抽）；
     * homeArrive：跟去空闲站位时走到离站位这么近才算站定（4h，习惯 home.arrive，每 tick 读）
     */
    /**
     * exactSpot：锚点本身就是站位（驻扎的每兵站格，leader_commands §4.12）：不算空闲站位（不加方位偏移、不站定 / 换方位、不选搭上去格、不往外搭），
     * 离它 &gt; followRadius 就走过去。站格分发时已过落点检查、两两错开；原来按"首领"处理时锚点要先减去站位偏移（cancel），
     * 台子上那个虚拟首领落在半空，搭上去 / 搭出去的逻辑照它搭路下台（AC-HOLD-SPREAD-1 开发记录）
     */
    /**
     * cell：锚点是这名兵独占的跟随站格的格心（StandCells，docs/design/stand_cells.md；不是 null 时）。leader 照旧是真首领（看首领走多快、记首领在哪一层用），
     * 走去的是这一格：同 exactSpot 不算空闲站位；走到离格心 homeArrive 内才算到，
     * 之后离格心超过 followRadius（被挤开、闲着挪了）才走回去；走过去长时间没进展报 cellStalled（宿主换格）。
     * build：这一格是自己搭出去站的（台沿外 / 台沿上，StandCells BUILD）：走过去按「搭上那一格」（Order.exact，同原来的 AC-HOME-3 搭出去）
     */
    public record Params(double followRadius, int regroupDelay, double homeArrive, boolean exactSpot, Vec3 cell, boolean build) {
        public Params(double followRadius, int regroupDelay, double homeArrive, boolean exactSpot) {
            this(followRadius, regroupDelay, homeArrive, exactSpot, null, false);
        }

        /** 锚点是这名兵独占的跟随站格 */
        public boolean inCell() {
            return cell != null;
        }

        public Params(double followRadius, int regroupDelay, double homeArrive) {
            this(followRadius, regroupDelay, homeArrive, false);
        }

        public Params(double followRadius, int regroupDelay) {
            this(followRadius, regroupDelay, 0.3);
        }
    }

    /**
     * 空闲站位（4h，docs/COLLAB.md §10）：radius = 出兵时抽的离首领距离；settleLo / settleHi = 首领离上次站定点超过 radius × U(lo, hi) 才重新跟；
     * rerollAfter = 站定满这么多 tick 后再跟才重抽方位；relocate = 站定时每 tick 自己换个方位走过去的概率（爱走动的兵）
     */
    public record Home(double radius, double settleLo, double settleHi, int rerollAfter, double relocate, double disconnect) {
        /** BF1127 G3：站位与首领站格不相连的罚分（格），每兵抽 home.disconnect；没抽时 */
        public static final double DISCONNECT = 8;

        public Home(double radius, double settleLo, double settleHi, int rerollAfter, double relocate) {
            this(radius, settleLo, settleHi, rerollAfter, relocate, DISCONNECT);
        }
    }

    /** 首领：身份、所在维度、位置、朝向（度，原版 yaw） */
    public record Leader(UUID id, String world, Vec3 pos, float yaw) {}

    /**
     * 本 tick 的命令：mode；dest = 阵位（没有首领信息时为 null）；move = 走过去（Navigator，不改地形），sprint = 疾跑；
     * FOLLOW 且不走、dest 非空 = 在阵位附近闲逛；exact = dest 是首领站立格旁边要搭上去的那一格（首领站位一圈都不安全时，AC-BRIDGE-4），
     * 寻路按精确目标走（不是半径 2 的松目标），格子下面可以是空的（放块后站上去）
     */
    public record Order(Mode mode, Vec3 dest, boolean move, boolean sprint, boolean exact) {
        public Order(Mode mode, Vec3 dest, boolean move, boolean sprint) {
            this(mode, dest, move, sprint, false);
        }

        public boolean wander() {
            return mode == Mode.FOLLOW && !move && dest != null;
        }
    }

    /** 一段归队：开始 tick、停顿结束（开始走）的 tick、到达 tick（未到为 −1） */
    public record Regroup(long start, long moveAt, long arrived) {}

    private static final double TAU_SCALE = 10430.378350470453;
    /** 与原版 MathHelper 同一张 65536 项正弦表，阵位与旧代码逐位相同 */
    private static final float[] SINE = new float[65536];

    static {
        for (int i = 0; i < SINE.length; i++) SINE[i] = (float) Math.sin(i / TAU_SCALE);
    }

    int slot;
    Home home;
    final Rng homeRng;
    /** 站位的方位（世界坐标，弧度）；站定点（首领上次站定的位置，null = 还没有）；在跟过去的路上；站定的 tick；本次站定的重新跟随门槛系数 */
    double homeAngle;
    Vec3 settled;
    String settledWorld;
    boolean homing = true;
    private long settledAt = Long.MIN_VALUE;
    double settleK;
    /** 跟过去时离站位的最近距离与那一 tick（挤不进站位时的到达判定） */
    double homeBest = Double.POSITIVE_INFINITY;
    long homeBestAt;
    private static final int STALL = 20, GIVE_UP = 100;
    /**
     * 离站位超过 FAR_K × followRadius 时不按停滞就地站定（TODO 4z5b / AC-RET-1）：远处击杀后绕路回来，离站位的直线距离先变远后变近，
     * GIVE_UP tick 不缩短是常态，原来就地站定、首领不动就一直站在几十格外。这时只有 FAR_GIVE_UP tick 都没再走近才就地驻扎（并报"回不来"）。
     * 两个值 AI 助手代定
     */
    static final double FAR_K = 3;
    static final int FAR_GIVE_UP = 1200;
    /** 归队失败后的重试 */
    public final ReturnTries returnTries = new ReturnTries(this);
    long retryAt = -1;
    int retryFailures, returnRetries;
    private long flightRetryAt = -1;
    private int flightFailures;
    private Object flightTask;

    /** A changed order can try its own flight; observing the same order never extends its wait. */
    public void flightTask(Object task) {
        if (flightTask == task) return;
        flightTask = task;
        flightRetryAt = -1; flightFailures = 0;
    }

    public long flightRetryAt() { return flightRetryAt; }
    public boolean flightRetryAllowed(long tick) { return flightRetryAt < 0 || tick >= flightRetryAt; }

    /** Flight missed: resume the original ground order while independently delaying another launch. */
    public void travelFailed(long tick) {
        resetTravel();
        flightPreferred = false; liftable = false;
        int phase = (int)(homeAngle / (Math.PI*2) * 80);
        flightRetryAt = tick + (100 << Math.min(2, flightFailures)) + phase;
        flightFailures = Math.min(3, flightFailures + 1);
        homeBestAt = highAt = tick;
    }
    /** 自由活动漫步中（FreeRoam 的目的地都在本兵活动半径内）：远处站定规则（FAR_K）不用，走不过去按普通停滞站定，不报"回不来" */
    boolean roaming;

    public void roaming(boolean on) {
        roaming = on;
    }
    /**
     * 高差超过 VERTICAL 不算到站（AC-BRIDGE-4：首领在 20 格柱顶时，正下方水平 2.5 格内的兵原来直接判到站）；这时"没进展"放弃要等 CLIMB_GIVE_UP
     * （垫 / 搭有进展就一直不放弃）。一般站位按首领脚高给、站位那列的地面可以比首领低 maxFall（3）格，所以线是 3.5；站位是首领旁边要搭上去的格（climb）时
     * 要同层（&lt; VERTICAL_CLIMB）。站定后高差超过 REFOLLOW_DY 重新跟（首领原地跳 1.25 格、站位在低 1–3 格的坡上都不触发）
     */
    public static final double VERTICAL = 3.5;
    static final double VERTICAL_CLIMB = 0.6, REFOLLOW_DY = 3.5;
    private static final int CLIMB_GIVE_UP = 400;
    static final double CLIMB_ARRIVE = 0.5;
    /** 本 tick 的站位是首领站立格旁边的搭上去格（exact）；选中的那一格与选它时首领的位置（这一段跟随里一直用它：旁边的柱子垫起来以后
     * 首领站的格会过落点检查，站位不能因此换回松目标，兵会停在首领下一格） */
    private boolean climb;
    /**
     * 本 tick 的站位在平台外、要搭出去站（AC-HOME-3，作者 10-30「士兵想站出去它就得搭方块」）：与 climb 一样当精确目标交给寻路，但不是首领旁的
     * 搭上去格（不排柱子列，climbK = −1）。buildBanned：这一次站定前搭不过去（CLIMB_GIVE_UP tick 没进展），照旧换方位 / 往里收；重新跟随时清掉
     */
    boolean buildOut, buildBanned;
    Vec3 climbSpot, climbFor;
    /** 这一段跟随里换过几次搭上去格（CLIMB_GIVE_UP 没进展就换外圈一格，最多 CLIMB_TRIES 次） */
    int climbTries;
    /** 这一段跟随已经在搭上去（选过搭上去格）：换格、首领被挤得换了格时直接重选，不再看首领是不是站在 1 × 1 柱顶上——旁边的柱子垫起来以后首领那格就不算"四邻都会摔"了 */
    boolean climbEpisode;
    /** 这一段搭上去开始时首领的脚高：首领离开这一层（下来了 / 又上了别处）超过 CLIMB_LEVEL_MOVED 就结束这一段（审计 D6：首领下到平地后还在选搭上去格） */
    private double climbEpisodeY;
    static final double CLIMB_LEVEL_MOVED = 1.5;
    static final int CLIMB_TRIES = 2;
    /** 这一 tick 兵脚下与首领站立格相连（AC-BRIDGE-6 0.8.1；只在搭上去的一段里查，别的时候为真）；站定后连续多少 tick 同层不相连、不在自己的搭上去格上 */
    private boolean joinedNow = true;
    private int apart;
    /** 走不到站位、就地站定的位置（重新跟随时清掉）；null = 站在站位上 */
    Vec3 stuck;
    /** 首领速度的平滑系数与"在走"的门槛（走路 0.216 格 / tick，原地挪一下的平均速度远低于 0.08） */
    static final double LEADER_SMOOTH = 0.2, LEADER_MOVING = 0.08;
    private Vec3 leaderPos;
    private String leaderWorld;
    private long leaderTick;
    private double leaderSpeed;
    boolean hold;
    private UUID hunt;
    private int retreat;
    /** 上一次给出的 Order 的模式（只作 mode() 与 anchor 里「上一 tick」读，不推出下一个模式） */
    Mode mode = Mode.FOLLOW;
    /**
     * 归队（v3_contracts §7）：需要层开的一段（宿主绑这名兵的那一份，FollowCombatScope 与快照读同一份）；regroupOf = 本层已接手的那一段的开始 tick
     * （−1 = 没接手）。停顿按服务端绝对 tick（LOD 降频不拉长）
     */
    private ReturnCommitment ret = new ReturnCommitment();
    private long regroupOf = -1;
    /**
     * 这一段归队的去处不是阵位而是牵引区的区心（v3_contracts §7 作者裁定续：驻扎点 / 巡逻路线上离兵最近的点 / 自由活动的活动点）：宿主每 tick 在 update 前给，
     * 只在驻扎 / 巡逻 / 自由活动出界开的那一段（原因 outOfScope）里有，其余为 null（回阵位，同改前）。到了离它跟随半径内这一段就结束，之后照常回阵位 / 续巡 / 漫步
     */
    private Vec3 returnTo;
    /** 当前首领在各维度最后一次被看到的位置；首领换人时清空 */
    private UUID anchorOf;
    private final Map<String, Leader> lastSeen = new HashMap<>();
    private Regroup lastRegroup;
    private boolean regroupEnded, regroupBegan;
    private StartDelay startDelay;
    private double startTier = 2;
    private boolean startSafe = true, starting;
    private String startWorld;

    public void startDelay(Rng rng, StartDelay.Params params) { startDelay = new StartDelay(rng, params); }

    public void startReaction(double tier, boolean safe) {
        startTier = tier;
        startSafe = safe;
    }

    public boolean starting() { return starting; }

    /** home：ENCIRCLE / SKIRMISH / FREE 跟随时的空闲站位参数；homeRng：站位方位与门槛的随机流（每兵一条） */
    /** GameTest：钉住站位半径等（出兵时按习惯抽好的 Home 在构造时定下，之后覆盖习惯值不起作用） */
    public void homeForTests(Home h) {
        home = h;
    }

    public CommandLayer(int slot, Home home, Rng homeRng) {
        this.slot = slot;
        this.home = home;
        this.homeRng = homeRng;
        this.homeAngle = homeRng.nextDouble() * Math.PI * 2;
        this.settleK = drawSettle();
    }

    // ---------------- Hold / Hunt ----------------

    public boolean held() {
        return hold;
    }

    public void hold(boolean on) {
        hold = on;
        if (on) retryAt = -1;
    }

    public UUID hunt() {
        return hunt;
    }

    public void hunt(UUID target) {
        hunt = target;
    }

    public int slot() {
        return slot;
    }

    /** 阵位编号（4f：宿主按同一首领下活着的兵紧凑分配，死亡 / 下线时只挪最后一名补空位） */
    public void slot(int slot) {
        if (slot < 0) throw new IllegalArgumentException("negative formation slot " + slot);
        this.slot = slot;
    }

    /** 空闲站位的安全检查（宿主每 tick 给，4o②）：站位落在危险格上 / 旁边、边缘、会摔时换个方位 */
    Snapshot.IdleView.Spots spots;

    public void spots(Snapshot.IdleView.Spots s) {
        spots = s;
    }

    /** 本 tick 脚着地（宿主每 tick 给）；搭上首领旁边那格时只在着地时算到站（垫高跳到最高点离首领脚高不到 0.6，不能当作上来了） */
    boolean grounded = true;

    public void grounded(boolean g) {
        grounded = g;
    }

    /**
     * 寻路器这一 tick 的两个事实（宿主每 tick 给，end_campaign §2.1 / §2.1b）：queued = 在排队等前面的兵（桥头有人在搭、窄地上前一名太近），
     * 算有进展、不按停滞就地站定；unreachable = 寻路器放弃了垫柱，按"到不了"就地驻扎并提示（leader_commands §4.10）
     */
    boolean navQueued, navUnreachable, navClimbing;
    /** 宿主这一 tick 会不会改地形（锤兵不垫柱不搭路，MACE.md MF #10）；不会时首领在上面够不着就报"到不了"，不站着等 CLIMB_GIVE_UP */
    private boolean edits = true;

    /** climbing = 寻路器正跟着一条往上、带垫 / 搭步骤的路（还没垫到） */
    public void nav(boolean queued, boolean unreachable, boolean climbing) {
        navQueued = queued;
        navUnreachable = unreachable;
        navClimbing = climbing;
    }

    /** 最近一次 anchor 时首领的位置（arrived 判相连用） */
    private Vec3 lastLeader;
    /** 站定后连续多少 tick 在首领下面、与首领那一层不相连 */
    private int belowFor;

    /** 本 tick 首领站在平台上：站位要在首领那一层（spotOk） */
    private boolean levelOnly;

    /** 站位过落点检查，首领在平台上时还要在首领那一层 */
    boolean spotOk(double x, double y, double z) {
        return spots.safe(x, y, z) && (!levelOnly || spots.level(x, y, z));
    }

    private boolean flightPreferred;

    /** The host supplies the existing long-distance preference only after a usable route exists. */
    public void flightPreference(boolean preferred, boolean equipped, boolean routed, boolean canTry) {
        flightPreferred = preferred && equipped && routed && canTry;
    }

    /** S2c §2.8 */
    public boolean groundEdits() {
        return !flightPreferred;
    }

    public void edits(boolean e) {
        edits = e;
    }

    /** 站位不安全时换方位最多试几次 */
    static final int HOME_TRIES = 8;

    public double homeRadius() {
        return hr();
    }

    /** 这名兵习惯的离首领偏好距离（home.base + home.extra，出兵时抽好；不按人数放大）：跟随站格按它挑格（StandCells） */
    public double homePreferred() {
        return home.radius();
    }

    /** 站位半径按人数放大（Crowd）：只放大 home.base 以外抽出来的那一段；宿主每 tick 给倍数 */
    private double crowd = 1, homeBase = 2;

    public void crowd(double scale, double base) {
        crowd = scale;
        homeBase = base;
    }

    double hr() {
        return crowd == 1 ? home.radius() : homeBase + Math.max(0, home.radius() - homeBase) * crowd;
    }

    public double homeAngle() {
        return homeAngle;
    }

    /** 站定点（首领上次站定的位置，没有为 null）与本次站定的重新跟随门槛系数（首领离站定点 &gt; homeRadius × settleK 才重新跟）；诊断用 */
    /** 诊断（[cmd] 日志）：搭出去站位的状态 out = 本段在搭出去、banned = 这一次站定前不再搭 */
    public String buildState() {
        return (buildOut ? "out" : "-") + (buildBanned ? "/banned" : "");
    }

    public Vec3 settled() {
        return settled;
    }

    public double settleK() {
        return settleK;
    }

    /** 正在跟过去（还没到站位）；站定后为 false。锚点是跟随站格时 = 还没走到自己的格 / 被挤开了在走回去 */
    public boolean homing() {
        return cellMode ? cellHome.cellHome : homing;
    }

    /** 上一次 update 的锚点是跟随站格 */
    private boolean cellMode;

    /** ENCIRCLE / SKIRMISH / FREE 跟随时用每兵的空闲站位（4h）；WEDGE / PINCER 是首领朝向下的队形，照阵位几何 */
    public static boolean homeFormation(FormationKind f) {
        return f == FormationKind.ENCIRCLE || f == FormationKind.SKIRMISH || f == FormationKind.FREE;
    }

    public Mode mode() {
        return mode;
    }

    /** 宿主绑这名兵的归队（与 FollowCombatScope、快照同一份）；单测用本层自带的一份 */
    public void returns(ReturnCommitment r) {
        ret = r;
    }

    public ReturnCommitment returns() {
        return ret;
    }

    /** 本 tick 归队回牵引区的区心（宿主给，null = 回阵位） */
    public void returnTo(Vec3 at) {
        returnTo = at;
    }

    /** 本层这一 tick 接手了需要层开的一段归队（离阵位够远、开始 REGROUP） */
    public boolean regroupBegan() {
        return regroupBegan;
    }

    /** 上一段归队（没有为 null）；regroupEnded() 在它刚结束（到达或被目标打断）的那个 update 之后为真 */
    public Regroup lastRegroup() {
        return lastRegroup;
    }

    public boolean regroupEnded() {
        return regroupEnded;
    }

    // ---------------- 每 tick ----------------

    /**
     * 目标选择之前：游击（SKIRMISH）时上一 tick 在触及内交战、本 tick HEAD 左键执行了、窗口为 0 → 后撤 15 + nextInt(15) tick；窗口当 tick 起每 tick 减 1。
     * 随机数只在开窗时抽一次（与旧 BotUnit.begin 同位置、同调用）
     */
    public void beginTick(FormationKind f, boolean engagedPrev, boolean attackExecuted, Rng rng) {
        if (engagedPrev && retreat == 0 && f == FormationKind.SKIRMISH && attackExecuted) retreat = 15 + rng.nextInt(15);
        if (retreat > 0) retreat--;
    }

    /** 归队停顿中：开始走的绝对 tick（适配器在这一 tick 把降频的兵叫醒）；不在停顿中为 −1 */
    public long wakeAt() {
        long regroup = ret.active() && ret.delay() > 0 ? ret.moveAt() : -1;
        long wake = retryAt < 0 ? regroup : regroup < 0 ? retryAt : Math.min(regroup,retryAt);
        if (flightRetryAt >= 0) wake = wake < 0 ? flightRetryAt : Math.min(wake, flightRetryAt);
        long start = starting && startDelay != null ? startDelay.wakeAt() : -1;
        return start < 0 ? wake : wake < 0 ? start : Math.min(wake, start);
    }

    public long retryAt() { return retryAt; }

    public int returnRetries() { return returnRetries; }

    /** 游击后撤窗口内（有目标时 RETREAT） */
    public boolean retreating() {
        return retreat > 0;
    }

    /**
     * 目标选择之后。leaderId = 现在该跟的首领（没有为 null）；leader = 它在线且与自己同维度时的位置，否则 null；world = 自己所在维度；
     * hasTarget = 本 tick 有目标。首领不在时阵位按这名首领在本维度最后一次出现的位置和朝向算（按首领身份、维度分开记，首领换人清空）；
     * 没见过就 dest = null（原地不动）。需要层开了归队（ReturnCommitment）时下一 tick 起给 REGROUP
     */
    /** 本 tick 在水里浮着或没顶（宿主在 update 之前给）：不按「到了跟随半径」站定 */
    public boolean wet;

    public Order update(long tick, FormationKind f, UUID leaderId, Leader leader, String world, Vec3 self, boolean hasTarget, Params p) {
        return update(tick, f, leaderId, leader, world, self, hasTarget, p, false);
    }

    public static final double PATROL_REACH = 1;

    public static boolean patrolReached(Vec3 self, Vec3 anchor) {
        double dx = self.x() - anchor.x(), dy = self.y() - anchor.y(), dz = self.z() - anchor.z();
        return dx * dx + dy * dy + dz * dz <= PATROL_REACH * PATROL_REACH;
    }

    public Order update(long tick, FormationKind f, UUID leaderId, Leader leader, String world, Vec3 self, boolean hasTarget, Params p, boolean patrol) {
        regroupEnded = false;
        regroupBegan = false;
        starting = false;
        cellHome.cellStalled = false;
        // 这一 tick 没格了（分不到 / 封满 / 首领换到别处）而上一 tick 还按格走：空闲站位从头站（站定点按首领此刻的位置重取、重新走过去）。
        // 按格走的那段时间 anchor() 没跑，它记的站定点、停滞、卡住点都是格之前的（11-15 AC-ROAD 首领传走以后兵的目的地还停在旧台子边，路活不取消）
        if (cellMode && !p.inCell()) {
            settled = null;
            homing = true;
            homeBest = Double.POSITIVE_INFINITY;
            homeBestAt = tick;
            stuck = null;
        }
        cellMode = p.inCell();
        ret.delay(p.regroupDelay());
        if (flightRetryAt >= 0 && tick >= flightRetryAt) flightRetryAt = -1;
        if (startDelay != null && (!java.util.Objects.equals(startWorld, world) || !java.util.Objects.equals(anchorOf, leaderId))) {
            startDelay.waiting(tick, false, true, startTier);
            startWorld = world;
        }
        climb = false;
        buildOut = false;
        if (leaderId == null || !leaderId.equals(anchorOf)) {
            retryAt = -1;
            retryFailures = 0;
            lastSeen.clear();
            anchorOf = leaderId;
            settled = null;
        }
        if (leader != null && leader.id().equals(leaderId)) {
            lastSeen.put(leader.world(), leader);
            observeLeader(tick, leader);
        } else {
            leaderSpeed = 0;
            leaderPos = null;
        }
        Leader at = leaderId == null ? null : lastSeen.get(world);
        returnTries.retryReturn(tick, at, hasTarget);
        if (retryAt >= 0 && at != null) return homeSpot.out(new Order(Mode.FOLLOW, wet ? at.pos() : new Vec3(self.x(),at.pos().y(),self.z()),false,false));
        // 跟随站格：去的是格心；首领照旧按真位置记（leaderSpeed、lastSeen）——原来宿主把首领换成格心传进来，格一换「首领」就瞬移，
        // 看到的首领速度跳到 2 格 / tick，步态按「首领还要走很远」定了疾跑（AC-GAIT-4 回阵位第 1 tick 疾跑）
        Vec3 anchor = at == null ? null : p.inCell() ? p.cell() : p.exactSpot() ? at.pos() : anchor(tick, f, at, world, self, hasTarget, p);
        if (hasTarget) {
            if (startDelay != null) startDelay.skip();
            // 交战打断这一段归队（需要层换回打；再丢目标时由需要层重开）
            if (ret.active()) endRegroup(-1);
            // 交战期间不算"往站位走有没有进展"：不清的话打完第一个没目标的 tick 按交战前的最近距离与 tick 判停滞，
            // 当场 stuck = self、锚点变成脚下、连归队都不进（AC-RET-1 平地：追 80 格击杀后第 2 tick 就地站定）
            homeBest = Double.POSITIVE_INFINITY;
            return homeSpot.out(new Order(retreat > 0 ? Mode.RETREAT : Mode.ENGAGE, anchor, false, false));
        }
        // 牵引区出界的那一段回区心，其余回阵位
        Vec3 back = returnTo != null ? returnTo : anchor;
        if (ret.active() && regroupOf != ret.since()) {
            // 需要层开了一段归队（v3_contracts §7，上一 tick 换到执行命令）：离阵位（区心）够远才接手，否则这一段当场结束、照常跟随
            regroupOf = ret.since();
            if (back != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, back) > p.followRadius()) {
                regroupBegan = true;
                // 打完回来 = 重新归队：走到自己的站位再站定（不在跟随半径边上就停）
                homing = true;
                homeBest = Double.POSITIVE_INFINITY;
                stuck = null;
                returnTries.cantReturn = false;
            } else {
                ret.end();
            }
        }
        if (ret.active()) {
            if (startDelay != null) startDelay.skip();
            if (back == null) {
                endRegroup(-1);
            } else if (returnTo != null ? io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, back) <= p.followRadius()
                    : homing && homeFormation(f) && !p.exactSpot() ? arrived(tick, self, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, anchor), Math.abs(self.y() - anchor.y()), p) : !homeSpot.away(self, anchor, p)) {
                endRegroup(tick);
                // 回到区心不是站定在阵位上：照旧 homing，接着走回阵位 / 续巡 / 漫步
                if (returnTo == null && homing && homeFormation(f)) {
                    homing = false;
                    settledAt = tick;
                    if (stuck != null) anchor = new Vec3(stuck.x(), anchor.y(), stuck.z());
                }
            } else if (ret.paused(tick)) {
                return homeSpot.out(new Order(Mode.REGROUP, back, false, false));
            } else {
                return homeSpot.out(new Order(Mode.REGROUP, back, true, true, returnTo == null && climb));
            }
        }
        // 在水里不站到卡住点（卡住点就在水里）：照样朝锚点要路，走不通由 Navigator 游回岸（out() 的 wet 规则）
        if (unreachable(tick, self, anchor)) return homeSpot.out(new Order(Mode.FOLLOW, wet ? anchor : new Vec3(stuck.x(), anchor.y(), stuck.z()), false, false));
        // 搭出去的格：已经到了同一层、离格 CELL_BUILD_NEAR 格内才按「搭上那一格」走（Order.exact：寻路搭到格脚下）；远处照普通赶路，
        // 过窄桥照排单列（exact 时 QueueGate 不管，原来整趟 exact 时 AC-BRIDGE-15 桥上挤 0.284）
        if (p.inCell()) climb = p.build() && anchor != null && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, anchor) <= CellHome.CELL_BUILD_NEAR && Math.abs(self.y() - anchor.y()) < VERTICAL_CLIMB;
        boolean go = anchor != null && (patrol ? !patrolReached(self, anchor)
                : p.inCell() ? cellHome.cellGo(tick, self, anchor, p) : homing && homeFormation(f) && !p.exactSpot() || homeSpot.away(self, anchor, p));
        if (startDelay != null) starting = startDelay.waiting(tick, go, startSafe && grounded && !hold, startTier);
        if (starting) return homeSpot.out(new Order(Mode.FOLLOW, anchor, false, false, climb));
        // 站格就在跟前时不疾跑（疾跑停下要滑出去半格多，冲进邻格）
        return homeSpot.out(new Order(Mode.FOLLOW, anchor, go, go && (!p.inCell() || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, anchor) > CellHome.CELL_SPRINT), go && climb));
    }

    // ---------------- 跟随站格（StandCells） ----------------

    /** 站格回位：走没走到、卡住放弃 */
    public final CellHome cellHome = new CellHome(this);

    /** BF1127 G3：站位检查的相连集合圈数（站位离首领至多约 1.6 × r，r ≤ 12） */
    static final int HOME_RING = 20;

    /** 归队落点：绕开、换位、占用 */
    final HomeSpot homeSpot = new HomeSpot(this);

    /** BF1129 #3 */
    static final int SWEEP = 32;

    static long homeKey(Vec3 v) {
        return CellKey.pack((int) Math.floor(v.x()), (int) Math.floor(v.y() + 0.01), (int) Math.floor(v.z()));
    }

    /** exactSpot 站格算到了的着地高差上限：站上一格高的方块（1.0）仍算到了 */
    static final double EXACT_DY = 1.5;

    /**
     * 跟随阵位。ENCIRCLE / SKIRMISH / FREE = 空闲站位（4h）：站定点 + radius 沿 homeAngle。站定点在跟过去的路上随首领走；走到离站位 homeArrive 内算站定，
     * 之后站定点不动——首领在站定点 radius × settleK 内走动不重新站位（兵照空闲习惯行事，爱站着的不挪）；首领走得更远才重新跟，
     * 站定满 rerollAfter tick 后的重新跟随才重抽方位（一路跟着走时方位不变，不来回换边）；站定时按 relocate 偶尔自己换方位走过去。有目标时不改站位状态
     */
    private Vec3 anchor(long tick, FormationKind f, Leader at, String world, Vec3 self, boolean hasTarget, Params p) {
        if (!homeFormation(f)) return followPoint(f, at.pos(), at.yaw(), slot, 0, 0);
        if (settled == null || !world.equals(settledWorld)) {
            settled = at.pos();
            settledWorld = world;
            homing = true;
            homeBest = Double.POSITIVE_INFINITY;
            stuck = null;
            returnTries.cantReturn = false;
            // 换了维度 / 首领：上一个站位"搭不过去"的禁令不带过来（buildOut 每 tick 在 update 开头清）
            buildBanned = false;
        }
        boolean joinChecked = climbEpisode && spots != null;
        joinedNow = !joinChecked || spots.joined(self.x(), self.y(), self.z(), at.pos().x(), at.pos().y(), at.pos().z());
        // 搭上去站定后脚下和首领那一层不相连：连续 STALL tick 就重新跟。仍在到站半径内也可能站在孤柱上，不能因此跳过恢复
        boolean pushedOff = !homing && climbEpisode && stuck == null && grounded && climbSpot != null && Math.abs(self.y() - at.pos().y()) < VERTICAL_CLIMB
                && !joinedNow;
        apart = pushedOff ? apart + 1 : 0;
        // 首领站在平台上、自己站定后在首领下面 1–3.5 格、脚下和首领那一层不相连（站在台边别人的柱顶上、从台上滑下了一两格）：连续 STALL tick 就重新跟
        //（AC-BRIDGE-14：兵在自己柱顶比台面低 1 格时按同层站定，之后滑到邻柱低 2 格，站定状态下没人再管，站到超时）
        boolean below = !homing && !climbEpisode && stuck == null && grounded && spots != null && Math.abs(self.y() - at.pos().y()) >= VERTICAL_CLIMB
                && Math.abs(self.y() - at.pos().y()) <= VERTICAL && spots.platform(at.pos().x(), at.pos().y(), at.pos().z())
                && !spots.joined(self.x(), self.y(), self.z(), at.pos().x(), at.pos().y(), at.pos().z());
        belowFor = below ? belowFor + 1 : 0;
        if (!hasTarget) {
            if (homing) {
                settled = at.pos();
            } else if (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(at.pos(), settled) > hr() * settleK) {
                if (tick - settledAt >= home.rerollAfter()) homeAngle = homeRng.nextDouble() * Math.PI * 2;
                returnTries.refollow(at);
            } else if (stuck == null && Math.abs(self.y() - at.pos().y()) > REFOLLOW_DY) {
                // 站定后首领上了高处（或自己掉下去了）：重新跟，到站要高差 ≤ VERTICAL（AC-BRIDGE-4）
                returnTries.refollow(at);
            } else if (climbEpisode && stuck == null && grounded && Math.abs(self.y() - at.pos().y()) >= VERTICAL_CLIMB) {
                // 搭上去以后又掉下了首领那一层（被挤、走下去）：接着搭，不按一般站位的 3.5 格线就地站着
                homing = true;
                homeBest = Double.POSITIVE_INFINITY;
            } else if (belowFor >= STALL) {
                homing = true;
                homeBest = Double.POSITIVE_INFINITY;
                belowFor = 0;
            } else if (pushedOff && apart >= STALL) {
                homing = true;
                homeBest = Double.POSITIVE_INFINITY;
                apart = 0;
            } else if (home.relocate() > 0 && mode == Mode.FOLLOW && !climbEpisode && homeRng.nextDouble() < home.relocate()) {
                // 搭上去的一段里不换方位（AC-BRIDGE-6 0.8.1）：1 格宽的柱顶平台上照一般站位横穿过去会挤进别人的搭上去格
                homeAngle = homeRng.nextDouble() * Math.PI * 2;
                returnTries.refollow(at);
            }
        }
        Vec3 spot = followPoint(f, settled, at.yaw(), slot, homeAngle, hr()), out0;
        if (climbEpisode && Math.abs(at.pos().y() - climbEpisodeY) > CLIMB_LEVEL_MOVED) {
            climbEpisode = false;
            climbSpot = null;
            climbTries = 0;
        }
        // 首领换了站的格才重选（首领被挤得晃一下不算：在柱顶上被旁边垫高的兵推，位置每 tick 都在变）
        if (climbSpot != null && (Math.floor(climbFor.x()) != Math.floor(at.pos().x()) || Math.floor(climbFor.z()) != Math.floor(at.pos().z())
                || Math.abs(climbFor.y() - at.pos().y()) > 0.5 || hasTarget)) climbSpot = null;
        if (climbSpot == null && !hasTarget && homing && spots != null && (climbEpisode || spots.perched(at.pos().x(), at.pos().y(), at.pos().z()))) {
            // 首领站在 1 × 1 柱顶上（四邻都会摔）：直接选旁边的搭上去格。不等"站位一圈都不安全"——别人的柱子垫到首领下面 1–3 格时
            // 站位会过落点检查，兵就去站别人的柱顶、停在首领下面（AC-BRIDGE-4）
            // 按首领此刻站的格选（宿主 Navigator 按同一格排柱子列，审计 D4）
            Vec3 c = spots.climb(at.pos().x(), at.pos().y(), at.pos().z(), slot + 24 * climbTries);
            if (c != null) {
                climbSpot = c;
                climbFor = at.pos();
                if (!climbEpisode) climbEpisodeY = at.pos().y();
                climbEpisode = true;
            }
        }
        // 首领站在平台上时站位只取首领那一层的台面（站位那列往下 1 格内能站）：台边外的站位不落到低 2 格的别人柱顶上（AC-BRIDGE-14：
        // 兵到了台上又走下 2 格站到邻柱顶，到超时都不在首领那一层）
        levelOnly = spots != null && spots.platform(at.pos().x(), at.pos().y(), at.pos().z());
        lastLeader = at.pos();
        if (climbSpot != null) {
            spot = climbSpot;
            climb = true;
        } else if (!hasTarget && spots != null && !spotOk(spot.x(), at.pos().y(), spot.z())
                && !buildBanned && !climbEpisode && Math.abs(self.y() - at.pos().y()) < VERTICAL_CLIMB
                && spots.joined(self.x(), self.y(), self.z(), at.pos().x(), at.pos().y(), at.pos().z()) && spots.platform(at.pos().x(), at.pos().y(), at.pos().z())
                && (out0 = spots.buildOut(spot.x(), at.pos().y(), spot.z())) != null) {
            // 站位在平台外、带着方块、改地形开着、搭得出去（AC-HOME-3）：不换方位也不往里收，搭到站位脚下再站上去。
            // 只在首领站在平台上（相连的可站格 3 格内 ≥ 9）、自己已和首领同层且脚下相连时；首领在柱顶（含几根柱子连成的一小簇）/ 搭上去的一段里不用（那里由首领旁的搭上去格管：从柱顶往外搭站位会让兵不去连首领，AC-BRIDGE-4 / 6 回归 12 / 20、apart 1）
            spot = out0;
            climb = true;
            buildOut = true;
        } else if (!hasTarget && spots != null && !spotOk(spot.x(), at.pos().y(), spot.z())) {
            // 站位落在危险格上 / 旁边、边缘、会摔：换个方位（4o②）；都不安全就照旧（寻路本来不走进危险格）
            boolean found = false;
            // BF1127 G3
            double fbA = Double.NaN;
            Vec3 fb = null;
            for (int k = 0; k < HOME_TRIES && !found; k++) {
                double a = homeRng.nextDouble() * Math.PI * 2;
                Vec3 alt = followPoint(f, settled, at.yaw(), slot, a, hr());
                if (spotOk(alt.x(), at.pos().y(), alt.z())) {
                    if (homeSpot.spotJoined(alt, at.pos())) {
                        homeAngle = a;
                        spot = alt;
                        found = true;
                    } else if (fb == null) {
                        fb = alt;
                        fbA = a;
                    }
                }
            }
            if (!found && !Double.isNaN(homeSpot.joinedAngle(f, at))) {
                spot = followPoint(f, settled, at.yaw(), slot, homeAngle, hr());
                found = true;
            }
            // 这一圈到处是危险格：沿原方位往首领那边收（首领站的地方总站得住），找到第一个安全的点
            for (double r = hr() - 1; !found && r > -1; r -= 1) {
                // 最后一步收到 0（就站在首领的站定点上），原来步长 1 收不到 0，半径不是整数时停在 0.x 格，那一圈也可能全不安全
                Vec3 alt = followPoint(f, settled, at.yaw(), slot, homeAngle, Math.max(0, r));
                if (spotOk(alt.x(), at.pos().y(), alt.z())) {
                    if (fb != null && hr() - Math.max(0, r) >= home.disconnect()) break;
                    if (fb == null || homeSpot.spotJoined(alt, at.pos())) {
                        spot = alt;
                        found = true;
                    }
                }
            }
            if (!found && fb != null) {
                homeAngle = fbA;
                spot = fb;
                found = true;
            }
            if (!found) {
                // 连首领站的格都过不了落点检查（1 × 1 柱顶、窄台）：原来照旧用半空的站位，寻路变成半径 2 的松目标，兵在站位正下方垫到
                // 首领下面一格就算到了（AC-BRIDGE-4）。改为首领站立格旁边、放块后能站的格（按阵位编号从里往外排，各兵不撞格），精确目标
                // 首领此刻站的格（站定后 settled 是旧位置，原来按它选格、Navigator 按首领现在的格排柱子列，首领挪一格目标就对不上，审计 D4）
                Vec3 c = spots.climb(at.pos().x(), at.pos().y(), at.pos().z(), slot);
                if (c != null) {
                    spot = c;
                    climb = true;
                    climbSpot = c;
                    climbFor = at.pos();
                }
            }
        } else if (!hasTarget && spots != null && !climbEpisode && !homeSpot.baseJoined(spot, at.pos())) {
            spot = homeSpot.reSpot(f, at, spot);
        } else if (!hasTarget && spots != null && !climbEpisode) {
            spot = homeSpot.nearSpot(tick, f, at, self, spot);
        }
        // 首次选中搭上去格发生在入口连通检查之后；到站前补查，普通跟随不增加连通扫描
        if (climb && !joinChecked && spots != null) joinedNow = spots.joined(self.x(), self.y(), self.z(), at.pos().x(), at.pos().y(), at.pos().z());
        Vec3 out = new Vec3(spot.x(), at.pos().y(), spot.z());
        if (!hasTarget && homing && mode != Mode.REGROUP && arrived(tick, self, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, out), Math.abs(self.y() - out.y()), p)) {
            homing = false;
            settledAt = tick;
        }
        // 挤不进站位、就地站定的点（stuck）也要过落点检查：不安全就照旧朝站位（4o②：挤在危险格旁边站着）
        if (!homing && stuck != null && spots != null && !spots.safe(stuck.x(), at.pos().y(), stuck.z())) stuck = null;
        return !homing && stuck != null ? new Vec3(stuck.x(), at.pos().y(), stuck.z()) : out;
    }

    /** 看到的首领水平速度（格 / tick，位置差分的指数平滑；LOD 隔几 tick 才调也按 tick 差折算） */
    private void observeLeader(long tick, Leader l) {
        if (leaderPos != null && l.world().equals(leaderWorld) && tick > leaderTick) {
            double v = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(l.pos(), leaderPos) / (tick - leaderTick);
            leaderSpeed += (1 - Math.pow(1 - LEADER_SMOOTH, tick - leaderTick)) * (Math.min(v, 2) - leaderSpeed);
        }
        leaderPos = l.pos();
        leaderWorld = l.world();
        leaderTick = tick;
    }

    /** 看到的首领水平速度（格 / tick，平滑后）；首领不在为 0 */
    /** 本 tick 的搭上去计划编号（阵位编号 + 24 × 换格次数，宿主给 Navigator 找自己的柱子列）；不在搭上去为 −1 */
    public int climbK() {
        return climb && !buildOut ? slot + 24 * climbTries : -1;
    }

    /** 调试：搭上去格的状态 */
    public String climbDebug() {
        return "climbSpot=" + climbSpot + " tries=" + climbTries + " stuck=" + stuck + " settledAt=" + settledAt;
    }

    /** 不改地形的兵够不着高处、就地驻扎中（unreachable；诊断，[cmd] 行） */
    public boolean highStuck() {
        return highStuck;
    }

    /** 就地站定的点（走不到站位时，见 stuck）；站在站位上为 null（GameTest 照报，AC-RET-1） */
    public Vec3 stuckAt() {
        return stuck;
    }

    public double leaderSpeed() {
        return leaderSpeed;
    }

    /** 首领在走（平滑速度超过 LEADER_MOVING）时跟着的兵不站定，跟到首领停下再站 */
    public boolean leaderMoving() {
        return leaderSpeed > LEADER_MOVING;
    }

    /**
     * 到了：离站位 homeArrive 内；或已在跟随半径内、STALL tick 没再走近（站位被别人占着、挤不进去）；或在任何距离 GIVE_UP tick 没再走近
     * （站位在水上 / 虚空 / 墙后、走不过去）——这时就地站定（站位改成此处，见 stuck），让空闲习惯接手；离站位超过 FAR_K × followRadius 时
     * 停滞不算到（绕路回来），FAR_GIVE_UP tick 没走近才就地驻扎（AC-RET-1）
     */
    private boolean arrived(long tick, Vec3 self, double d, double dy, Params p) {
        if (leaderMoving()) {
            homeBest = Double.POSITIVE_INFINITY;
            return false;
        }
        boolean level = climb ? dy < VERTICAL_CLIMB && grounded : dy <= VERTICAL;
        // 垫到半路（寻路器还在跟往上垫 / 搭的路，或站在过不了落点检查的柱顶 / 边上）、比站位低 1.5 格以上：不按"低 3.5 格内算同层"到站（AC-BRIDGE-14：首领在 5 × 7 高台上，兵在台边自己的柱顶上
        // 差 2 格时停滞 20 tick 就站定，寻路器跟着停，600 tick 时还在柱顶上）；照没到同层的规则接着垫（CLIMB_GIVE_UP）
        if (!climb && level && grounded && dy > EXACT_DY && (navClimbing || spots != null && !spots.safe(self.x(), self.y(), self.z()))) level = false;
        // 首领在平台上：低于首领 0.6 格以上、脚下与首领那一层不相连的不算同层（站在台边自己 / 别人的柱顶上，差一步没上台）
        if (!climb && level && grounded && dy >= VERTICAL_CLIMB && levelOnly && spots != null && lastLeader != null
                && !spots.joined(self.x(), self.y(), self.z(), lastLeader.x(), lastLeader.y(), lastLeader.z())) level = false;
        if (navUnreachable && !(level && d <= p.followRadius())) {
            stuck = self;
            returnTries.cantReturn = true;
            return settle("navUnreachable", d, dy, 0);
        }
        if (navQueued) {
            homeBestAt = tick;
            return false;
        }
        // 搭上首领旁边那格：已相连且离格中心 ≤ 0.5 就算到，不为最后 0.1 格冲过柱顶；半径内的孤柱仍须搭完连接
        if (level && (!climb || joinedNow) && d <= (climb ? CLIMB_ARRIVE : p.homeArrive())) return settle("home", d, dy, 0);
        // 进展按水平 + 高差算：垫方块爬高时水平距离不变，只看水平会在 GIVE_UP 后判"走不过去"、就地站定（4o①）
        double prog = d + dy;
        if (prog < homeBest - 0.05) {
            homeBest = prog;
            homeBestAt = tick;
            return false;
        }
        long stalled = tick - homeBestAt;
        // 搭上去时同层但还没站进那一格（站在自己那列柱顶上、与首领站立格不相连，搭过去的最后一块没放）：不按"停滞 20 tick 就算到"收工，
        // 否则 homing 关掉、寻路停下，兵就停在首领同层的孤柱上（AC-BRIDGE-6 第 900 tick apart = 1 的根因，0.8.0 part 5 逐兵日志）。
        // 继续让寻路搭完；GIVE_UP tick 仍不进格才换外圈的一格
        boolean offCell = climb && (d > CLIMB_ARRIVE || !joinedNow);
        // 搭出去的站位（AC-HOME-3）GIVE_UP tick 没进展（搭不过去）：这一次站定前不再搭，下一 tick 照旧换方位 / 往里收
        if (buildOut && stalled >= GIVE_UP) {
            buildBanned = true;
            homeBest = Double.POSITIVE_INFINITY;
            return false;
        }
        // 搭的途中不按停滞就地站定（同层站在台边、还没站进站位格时进展会停一阵：转身、放块）；到站只认进了站位格（上面的 CLIMB_ARRIVE）
        if (buildOut) return false;
        if (level && !offCell && d <= p.followRadius() && stalled >= STALL) return settle("stallNear", d, dy, stalled);
        // 同层但脚下和首领不相连（AC-BRIDGE-6 0.8.1）：不就地站定，一直换下一格搭上去格（不受 CLIMB_TRIES 上限）
        if (climb && level && offCell && stalled >= GIVE_UP && (climbTries < CLIMB_TRIES || !joinedNow)) {
            climbTries++;
            climbSpot = null;
            homeBest = Double.POSITIVE_INFINITY;
            return false;
        }
        if (climb && !level && stalled >= CLIMB_GIVE_UP && climbTries < CLIMB_TRIES) {
            // 搭不上这一格（放块总被挡、路找不到）：换外圈的一格再试（按阵位编号错开，外圈每圈 24 格），不就地站在首领下面
            climbTries++;
            climbSpot = null;
            homeBest = Double.POSITIVE_INFINITY;
            return false;
        }
        if (!roaming && d > FAR_K * p.followRadius()) {
            // 远处：寻路器照着路绕（直线距离不缩短），不站定；FAR_GIVE_UP tick 都没再走近才驻扎
            if (stalled < FAR_GIVE_UP) return false;
            stuck = self;
            returnTries.cantReturn = true;
            return settle("farGiveUp", d, dy, stalled);
        }
        if (stalled >= (level ? GIVE_UP : CLIMB_GIVE_UP)) {
            if (d > p.followRadius() || !level) stuck = self;
            return settle("giveUp", d, dy, stalled);
        }
        return false;
    }

    /** BF1127 G5：最近一次站定走的分支（宿主在 debug 下取走记一行） */
    private String settleWhy;

    private boolean settle(String why, double d, double dy, long stalled) {
        settleWhy = String.format(java.util.Locale.ROOT, "%s d=%.2f dy=%.2f stalled=%d", why, d, dy, stalled);
        return true;
    }

    public String takeSettle() {
        String w = settleWhy;
        settleWhy = null;
        return w;
    }

    /** 诊断（BF1129 #3）：reSpot 每次重算的结果，宿主在通用 debug 下记 [respot] */
    String respotWhy;

    public String takeRespot() {
        String w = respotWhy;
        respotWhy = null;
        return w;
    }

    static final int FLY_STALL = 40;
    public static boolean FLY_FIRST = true;
    double highBest = Double.POSITIVE_INFINITY;
    long highAt;
    boolean highStuck;

    /**
     * 不改地形的兵（锤兵）走到够不着的高处下面：锚点高出 VERTICAL 以上、STALL tick 没再走近就地驻扎并报"到不了"（AC-HOTBAR-1：锤兵指挥官停在
     * 25 格高台下 600 tick 既没上去也没报；锤兵不垫柱，MACE.md MF #10）。锚点回到 VERTICAL 内就解除
     */
    private boolean unreachable(long tick, Vec3 self, Vec3 anchor) {
        double dy = anchor == null ? 0 : Math.abs(self.y() - anchor.y());
        // 能改地形的兵照旧不归这里管（它垫柱子上去）——除非它能飞（作者 11-14「先飞，飞不成再搭」）：带鞘翅 + 烟花 / 风弹的锤兵遇到高处先飞，
        // 连续落空到宿主报「不能飞了」（liftable 变 false）才回到垫柱子。之前能改地形就从不进这里，飞上去这条路不触发，6 名锤指挥官全在垫柱子（AC-HOTBAR-1 ②）
        boolean flyFirst = edits && liftable && FLY_FIRST;
        if (edits && !flyFirst || anchor == null || dy <= VERTICAL) {
            if (highStuck) {
                highStuck = false;
                stuck = null;
                returnTries.cantReturn = false;
                homing = true;
            }
            highBest = Double.POSITIVE_INFINITY;
            return false;
        }
        if (highStuck) {
            if (stuck == null) stuck = self;
            returnTries.cantReturn = !liftable;
            homing = false;
            return true;
        }
        if (!grounded) return false;
        double prog = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, anchor) + dy;
        // 能飞的、头顶敞着（宿主给的 liftClear：头顶到落点上方那一柱没有方块）就当场起飞，不用站满 STALL tick 才认「够不着」。
        // 头顶被挡着（已经走到台子 / 屋檐底下）时不认：在那里起飞是白白落空一次（11-14 实测 4 / 6 名走到台下 5 格内才认，头顶是台底，
        // 起飞当场被判落空、冷却 130 tick 后再来），照常往前走 / 垫柱子
        boolean flyNow = flyFirst && liftClear;
        if (!flyNow && prog < highBest - 0.05) {
            highBest = prog;
            highAt = tick;
            return false;
        }
        if (!flyNow && tick - highAt < (flyFirst ? FLY_STALL : STALL)) return false;
        highStuck = true;
        stuck = self;
        returnTries.cantReturn = !liftable;
        homing = false;
        settledAt = tick;
        return true;
    }

    /** 宿主每 tick 给：这名兵现在能飞上去（MACE.md §4.11b：鞘翅 + 烟花或风弹跳可用、连续落空不到 3 次）；能飞时够不着高处不报"到不了" */
    private boolean liftable;

    public void lift(boolean can) {
        liftable = can;
    }

    /** 宿主每 tick 给：有落点、头顶到落点上方那一柱是空的（起飞不会撞到东西） */
    private boolean liftClear;

    public void liftClear(boolean clear) {
        liftClear = clear;
    }

    /** 站位在够不着的高处、在等飞上去（宿主据此给锤战包的 FollowLift） */
    public boolean wantsLift() {
        return highStuck && liftable;
    }

    /** A real flight changed the position; retry the original order instead of its failed local substitute. */
    public void travelArrived() {
        flightRetryAt = -1; flightFailures = 0;
        resetTravel();
    }

    private void resetTravel() {
        stuck = null; returnTries.cantReturn = false; highStuck = false;
        retryAt = -1; retryFailures = 0;
        highBest = homeBest = Double.POSITIVE_INFINITY;
        homing = true;
    }

    /** 最近看到的首领脚底（没有为 null） */
    public Vec3 leader() {
        return leaderPos;
    }

    public Vec3 rememberedLeader(String world) {
        var known = lastSeen.get(world);
        return known == null ? null : known.pos();
    }

    double drawSettle() {
        return home.settleLo() + homeRng.nextDouble() * (home.settleHi() - home.settleLo());
    }

    /** 这一段归队结束（arrived = 到达 tick，被交战打断 / 没有阵位为 −1）；只自卫承诺不在这里解除（FollowCombatScope.arrived） */
    private void endRegroup(long arrived) {
        if (regroupOf == ret.since()) {
            lastRegroup = new Regroup(ret.since(), ret.moveAt(), arrived);
            regroupEnded = true;
        }
        ret.end();
    }

    // ---------------- 指令参数（v3_contracts §1.3，M4：COMMAND 需要的来源） ----------------

    /**
     * 本 tick 的指令参数（宿主写进 Snapshot.command，取代 C0 适配器；v3_contracts §7 第 3 条）。mode：需要层开的归队 = REGROUP；跟随类按锚点种类分——
     * 要走过去（或起步延迟中）时领袖 = FOLLOW、巡逻路点 = PATROL、固定点 / 追猎搜索点 = MOVE_TO；站定不走时驻扎 / 集合点（阵型站位）= HOLD，
     * 其余（首领身边、自由活动、追猎到点）= WANDER。有目标的 tick 命令照旧在、站着不走（HOLD / WANDER）：交战是打的需要的事，不再给 ATTACK。
     * anchor = 阵位（没有为 null）；radius = 离阵位多远才走回去；starting = 起步延迟中；
     * paused = 腿该站住：听到喊话（callout，宿主已除去只自卫的情形）或归队前的停顿
     */
    public CommandParams params(Order o, OrderView.Anchor kind, OrderView.Station station, boolean hunting, boolean callout, FormationKind f, double radius) {
        if (o == null) return CommandParams.NONE;
        CommandMode m = switch (o.mode()) {
            case ENGAGE, RETREAT -> stationMode(kind, station, hunting);
            case REGROUP -> CommandMode.REGROUP;
            case FOLLOW -> o.move() || starting ? travelMode(kind, hunting) : stationMode(kind, station, hunting);
        };
        boolean paused = callout || o.mode() == Mode.REGROUP && !o.move();
        return new CommandParams(m, o.dest(), radius, f.name().toLowerCase(java.util.Locale.ROOT), starting, paused);
    }

    static CommandMode travelMode(OrderView.Anchor kind, boolean hunting) {
        if (hunting) return CommandMode.MOVE_TO;
        return switch (kind) {
            case ROUTE -> CommandMode.PATROL;
            case POINT, SELF, LOCAL, SEARCH -> CommandMode.MOVE_TO;
            case LEADER, NONE -> CommandMode.FOLLOW;
        };
    }

    static CommandMode stationMode(OrderView.Anchor kind, OrderView.Station station, boolean hunting) {
        if (hunting || station == OrderView.Station.WANDER) return CommandMode.WANDER;
        return kind == OrderView.Anchor.POINT || kind == OrderView.Anchor.SELF || kind == OrderView.Anchor.LOCAL ? CommandMode.HOLD : CommandMode.WANDER;
    }

    /** 接近点（有目标时）：各阵型从不同方向靠近；调用方在离目标 ≤ 4 格时直接走向目标（远程将军不论距离都用接近点） */
    public Vec3 approachPoint(FormationKind f, Vec3 self, Vec3 target) {
        return approachPoint(f, self, target, slot);
    }

    // ---------------- 几何（旧 BotUnit.followPoint / approachPoint，逐位相同） ----------------

    static int side(int slot) {
        return slot % 2 == 0 ? 1 : -1;
    }

    static int row(int slot) {
        return slot / 2 + 1;
    }

    /** 跟随阵位：以首领为原点、首领朝向为前；ENCIRCLE / SKIRMISH / FREE 是 c 沿 angle 方向 radius 格（空闲站位，4h） */
    public static Vec3 followPoint(FormationKind f, Vec3 c, float yawDeg, int slot, double angle, double radius) {
        float yaw = yawDeg * 0.017453292f;
        Vec3 fwd = new Vec3(-sin(yaw), 0, cos(yaw));
        Vec3 right = new Vec3(-fwd.z(), 0, fwd.x());
        return switch (f) {
            case WEDGE -> c.add(fwd.scale(-1.6 * row(slot))).add(right.scale(side(slot) * 1.6 * row(slot)));
            case PINCER -> c.add(right.scale(side(slot) * 3.5)).add(fwd.scale(-1.2 * row(slot)));
            case ENCIRCLE, SKIRMISH, FREE -> new Vec3(c.x() + Math.cos(angle) * radius, c.y() + 0, c.z() + Math.sin(angle) * radius);
        };
    }

    public static Vec3 approachPoint(FormationKind f, Vec3 self, Vec3 t, int slot) {
        Vec3 to = t.sub(self);
        double d = Math.sqrt(to.x() * to.x() + to.z() * to.z());
        if (d < 1e-3) return t;
        Vec3 dir = new Vec3(to.x() / d, 0, to.z() / d);
        Vec3 right = new Vec3(-dir.z(), 0, dir.x());
        return switch (f) {
            case ENCIRCLE -> {
                double a = slot * 2.39996;
                yield new Vec3(t.x() + Math.cos(a) * 2.5, t.y() + 0, t.z() + Math.sin(a) * 2.5);
            }
            case PINCER -> d > 6 ? t.add(right.scale(side(slot) * 6)) : t;
            case WEDGE -> t.add(right.scale(side(slot) * Math.min(1.0, d / 12) * 1.5 * row(slot)));
            case SKIRMISH -> t.add(right.scale(side(slot) * 2.5));
            case FREE -> t;
        };
    }

    /** 原版 MathHelper.sin（查表） */
    public static float sin(double v) {
        return SINE[(int) ((long) (v * TAU_SCALE) & 65535L)];
    }

    public static float cos(double v) {
        return SINE[(int) ((long) (v * TAU_SCALE + 16384.0) & 65535L)];
    }
}
