package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Locale;

import static io.github.noncontextual.playerecho.brain.skill.mace.ElytraTiming.*;

/**
 * 鞘翅这一路（docs/MACE.md §4.2 L3、§4.3 D2）：拉升段的鞘翅起飞与烟花爬升，瞄准段的滑翔 / 俯冲，以及砸后切回鞘翅再起飞。
 * 由 {@link MaceAir} 驱动；换上胸甲（交给锤击段）或需要落地保护时把控制权交回。
 * <ul>
 * <li>起飞：习惯 dive.takeoff——ground：地面选鞘翅右键穿上，T 跳 / T+1 松 / T+2 再按空格展开；wind：正下方风弹跳，离地后穿鞘翅、
 *     glide.openDelay 后空格展开。鞘翅只在背包里时先在地面整理一次（开背包 → 点鞘翅 → 点空格 → 关）。</li>
 * <li>爬升（展开后按距离抽变体，每兵 elytra.steepScale × 作者 P(两段式 | 距离)；滑翔档 3 不抽，两段式够得着就选，见 tier3TwoStage）：
 *     STEEP 陡升放烟花，自由上抛顶点够高或推进到头时切胸甲（滑翔停、靠惯性继续升），AimModel 猛回头向下对准目标，进顶点区后切回鞘翅、
 *     空格展开俯冲（档 ≥ 2 按状态切换、不按 tick 数，烟花时长 1 / 2 / 3 同一套，AC-ELY-6；作者两段式 n = 36：烟花 → 切胸甲 2 tick，停 11 tick，
 *     切回时俯仰中位 62°，净转身 147°）；
 *     DIAG 斜飞赶路（爬升俯仰每兵 firework.climbPitch，作者斜飞 −18°），到目标上方的视线角够陡才推杆；离得近又不够高时改 STEEP；
 *     FLAT 低档平飞补速；NONE 起跳高度够就直接滑向目标（作者风弹起飞 86% 不放烟花）。</li>
 * <li>俯冲：AimModel 跟目标外推位置上方 dive.aimAbove 格（Wemmbu / LettuceK 看目标上方 3.5 格）；按每兵 dive.boost.use 在俯冲中放烟花加速
 *     （作者下冲放烟花 24%）；目标比瞄点高或滑不到就再放烟花拉升；离目标 ≤ dive.swapDist 且换甲后的抛物线进入触及、或正在越过目标时换胸甲；
 *     贴地还够不着就交落地保护（拉起）。</li>
 * </ul>
 * 只用真物品与按键：鞘翅穿脱是右键换装，展开是空格边沿，烟花只在滑翔中右键才生效。
 */
final class ElytraFlight {
    enum Phase { WALK, PREP, EQUIP, JUMP, WIND, OPEN, CLIMB, TOGGLE, DIVE, SWAP, REDIVE }

    enum Variant { STEEP, DIAG, FLAT, NONE }

    enum Out { RUNNING, SWAPPED, RECOVER, LANDED, FAILED }


    private final TierTable tiers;
    private final WindLift wind;
    private ElytraListener listener = ElytraListener.SILENT;
    private Phase phase = Phase.DIVE;
    private Variant variant = Variant.NONE;
    /** PREP 的背包事务（invTxn，S2-6）；结果出来前每 tick 重交 */
    private InvTxn prepTxn;
    private int glideTier, fireworkTier, step, openDelay, g, loops, presses, stall, boosts, invFrom, invTo, hopeless;
    private long minGlideUntil = Long.MIN_VALUE;
    private long seenAt = Long.MIN_VALUE, phaseAt, mark, nextFirework = Long.MIN_VALUE, swapAt, rocketAt = Long.MIN_VALUE, toggleAt = Long.MAX_VALUE, rediveAt;
    private double cruiseAbove, swapDist, climbPitch, steepPitch, diveAngle, aimAbove, lastPitch;
    private boolean holdChest, jumpHeld, wasBoosting, fromGlide, twoStage, toggleOpening, rediveEquipped, boostUse, firedFirework, nearSteep;
    /**
     * 两段式按状态切换（AC-ELY-6，作者 10-29「推进变长真的要重新规划吗，没有万能策略吗」）：放出的那发烟花的平均推进寿命（按物品飞行时长）、
     * 这一趟要的顶点高度（高出预判目标脚下）、切回鞘翅时的 vy 门、上一 tick 的 vy、这一趟看到过推进
     */
    private double rocketLife = Ballistics.fireworkLifeMean(1), needApex, redeployVy, lastVy;
    private boolean sawBoost;
    private FireworkRequest fireworkRequest=new FireworkRequest();
    private String pendingFirework;
    private Phase pendingPhase;
    /**
     * 第二段竖直俯冲（owner_elytra_demo_1029 §3.3，AC-P2-40 / AC-P2-43 0.8.0 part 5）：两段式切回鞘翅后、砸后再起飞展开后，俯冲视线压到 diveFloor 以上、
     * 在目标头顶（水平 ≤ terminalR）、下落够快（vy ≤ terminalVy）、高出目标脚下到切甲高度时切胸甲，T + 1 由 AirSmash 切锤出手
     */
    private boolean steepDive, chainDown, missChest, steepDrawn;
    private double diveFloor, terminalR, terminalVy, terminalH;
    private long missAt = Long.MIN_VALUE / 2;
    private int swapTier;
    private String takeoff = "ground";
    private Vec3 lastGoal;

    interface ElytraListener {
        void event(String what, Snapshot s);

        ElytraListener SILENT = (w, s) -> {};
    }

    ElytraFlight(TierTable tiers) {
        this.tiers = tiers;
        this.wind = new WindLift(tiers);
    }

    void listener(ElytraListener l) {
        listener = l == null ? ElytraListener.SILENT : l;
    }

    String phase() {
        return phase.name().toLowerCase(Locale.ROOT);
    }

    Variant variant() {
        return variant;
    }

    boolean firedFirework() {
        return firedFirework;
    }

    long swapAt() {
        return swapAt;
    }

    int g() {
        return g;
    }

    boolean striking() { return phase == Phase.DIVE || phase == Phase.TOGGLE || phase == Phase.SWAP; }

    /** 拉升段（爬升、两段式回头之前）还是瞄准段 */
    boolean lifting() {
        return phase.ordinal() <= Phase.CLIMB.ordinal() || phase == Phase.REDIVE;
    }

    /**
     * 俯冲线的终点在可站地面上（end_campaign §2.0 鞘翅）：锤砸的终点是目标，砸完从那里落下——看到的目标位置往下（MaceProbe 64 格）要有可站面；
     * 目标悬在虚空上（末影龙、虚空上空的玩家）就不选鞘翅俯冲（滑翔顺路锤砸、砸后再俯冲；起飞 11-01 起不看这一条，§4.4.9）
     */
    /** 大型目标（龙）俯冲前至少高出 LARGE_ABOVE 格（MACE §4.4.9，作者 11-01「烟花最好拉到敌人更高的地方」，锤伤随下落高度涨；值 AI 助手代定）；玩家照每兵 dive.cruiseAbove */
    static final double LARGE_ABOVE = 20;

    private double cruise(Snapshot.EnemyView t) {
        return t != null && t.large ? Math.max(cruiseAbove, LARGE_ABOVE) : cruiseAbove;
    }

    static boolean diveLands(Snapshot s) {
        return s.target() != null && !Double.isNaN(s.mace.targetGroundY);
    }

    static boolean takeoffPossible(Snapshot s, SkillContext c) {
        return s.self.onGround && !s.self.usingItem && takeoffStocked(s, c.habit);
    }

    /** wemmbu_1207 §6：脚下这一格起飞爬得到 rise（撞顶但到得了算代价不算门，C1；唯一判据，C4） */
    static boolean takeoffClear(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double room = Primitives.feetRoom(s.mace.headroom);
        return room == Double.POSITIVE_INFINITY || Primitives.takeoffCost(rise(s, h), flight(s, h), room).reaches();
    }

    /** W4 R2 L6：takeoffPossible 去掉身体此刻的门（着地、没在用物品） */
    static boolean takeoffStocked(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        MaceView m = s.mace;
        if (!m.probed || m.mace < 0 || !m.elytraReachable()) return false;
        if (MaceKit.tier(h, "glide") < 1 || MaceKit.tier(h, "armorSwap") < 1) return false;
        if (m.chestHotbar < 0 && m.wearingElytra) return false;
        boolean w = WindLift.stocked(s);
        // 目标悬在虚空上（龙）也起飞（MACE §4.4.9，作者 11-01「烟花适用任何空战」）；diveLands 只留给砸后再俯冲与滑翔顺路锤砸
        return (w || groundOk(s, h)) && site(s, h).ok();
    }

    // 只对锤战隐藏烟花槽，赶路和逃生仍读实际库存，已在推进的烟花照常观测。
    private static int rocketSlot(Snapshot s, HabitView h) {
        return h.required("firework.mace") > 0 ? s.mace.firework : -1;
    }

    private static boolean groundOk(Snapshot s, HabitView h) {
        return rocketSlot(s, h) >= 0 && MaceKit.tier(h, "firework") >= 2 && MaceKit.tier(h, "glide") >= 2;
    }

    /** wemmbu_1207 §6：起飞爬升用的烟花级；只能风弹起飞为 −1 */
    static int flight(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return groundOk(s, h) ? s.mace.fireworkFlight : -1;
    }

    /** wemmbu_1207 §6：起飞要爬到脚上方多高：目标脚下 + 巡航高（每兵 dive.cruiseAbove，大型目标至少 LARGE_ABOVE），至少够出锤 */
    static double rise(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Snapshot.EnemyView t = s.target();
        double above = h.required("dive.cruiseAbove");
        if (t == null) return above;
        if (t.large) above = Math.max(above, LARGE_ABOVE);
        return Math.max(Ballistics.SMASH_MIN_FALL, t.pos.y() - s.self.pos.y() + above);
    }

    /** wemmbu_1207 §6：起飞格搜索半径（算力上限，C2；远处的格靠 walkKeep 自然出局，不是规则） */
    static final int SITE_REACH = 8;

    /** wemmbu_1207 §6：在哪起飞。walk = 先走过去的格（null = 就地）；ticks = 比露天多花的 tick（走路或撞顶） */
    record Site(boolean ok, Vec3 walk, double ticks) {
        static final Site HERE = new Site(true, null, 0), NONE = new Site(false, null, Double.POSITIVE_INFINITY);
    }

    /** wemmbu_1207 §6：就地（撞顶的代价）与附近起飞格（走路的代价）取便宜的；都不行 = 物理上起不来 */
    static Site site(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        MaceView m = s.mace;
        double room = Primitives.feetRoom(m.headroom);
        if (room == Double.POSITIVE_INFINITY) return Site.HERE;
        double rise = rise(s, h);
        int flight = flight(s, h);
        double need = Primitives.takeoffNeed(rise, flight);
        if (room >= need) return Site.HERE;
        var here = Primitives.takeoffCost(rise, flight, room);
        double stay = here.reaches() ? here.extraTicks() : Double.POSITIVE_INFINITY;
        MaceView.Spot spot = m.sites == null ? null : m.sites.near(need, SITE_REACH);
        double walk = spot == null ? Double.POSITIVE_INFINITY : walkTicks(s, spot.feet());
        if (walk < stay) return new Site(true, spot.feet(), walk);
        return stay < Double.POSITIVE_INFINITY ? new Site(true, null, stay) : Site.NONE;
    }

    /** 疾跑直走过去的 tick */
    static double walkTicks(Snapshot s, Vec3 to) {
        return Vec3.horizontalDistance(s.self.pos, to) * Primitives.SPRINT;
    }

    /** wemmbu_1207 §6：比露天多花的时间折进选择权重：T / (T + 多花的 tick)；走路时的挨打风险另由 OpenRisk 按走路 tick 算 */
    static double siteKeep(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Site site = site(s, h);
        return site.ok() ? Primitives.ELYTRA_DIVE_TICKS / (Primitives.ELYTRA_DIVE_TICKS + site.ticks()) : 0;
    }

    /** wemmbu_1207 §6：走去起飞格要站着挨打的 tick（OpenRisk 的窗口）；就地起飞为 0 */
    static int siteExposure(Snapshot s, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        Site site = site(s, h);
        return site.walk() == null ? 0 : (int) Math.ceil(site.ticks());
    }

    private void draw(SkillContext c) {
        var h = c.habit;
        var rng = c.rng;
        glideTier = MaceKit.tier(h, "glide");
        fireworkTier = MaceKit.tier(h, "firework");
        ProfParams gp = MaceKit.params(tiers, h, "glide"), sp = MaceKit.params(tiers, h, "armorSwap");
        openDelay = Math.max(0, MaceKit.drawInt(gp, "glide.openDelay", rng, 3));
        // 背包点击节奏已归输入层的 inv.stepGap（S2-6）；这一抽照留，删了会挪动这条随机流上后面各项的抽值
        MaceKit.drawInt(sp, "armorSwap.clickGap", rng, 3);
        g = critLead(Math.max(1, MaceKit.drawInt(sp, "armorSwap.g", rng, 2)), MaceKit.tier(h, "maceSmash"), MaceKit.tier(h, "quickSwap"));
        cruiseAbove = h.required("dive.cruiseAbove");
        swapDist = h.required("dive.swapDist");
        climbPitch = h.required("firework.climbPitch");
        steepPitch = h.required("firework.steepPitch");
        diveAngle = h.required("dive.angle");
        aimAbove = h.required("dive.aimAbove");
        holdChest = rng.nextDouble() < h.required("elytra.holdChest");
        boostUse = fireworkTier >= 2 && glideTier >= 2 && rng.nextDouble() < h.required("dive.boost.use");
        loops = presses = boosts = 0;
        seenAt = Long.MIN_VALUE;
        lastGoal = null;
        minGlideUntil = Long.MIN_VALUE;
        nextFirework = Long.MIN_VALUE;
        fireworkRequest.reset();pendingFirework=null;
        rocketAt = Long.MIN_VALUE;
        toggleAt = Long.MAX_VALUE;
        jumpHeld = wasBoosting = toggleOpening = false;
        firedFirework = nearSteep = false;
        sawBoost = false;
        needApex = Double.NaN;
        steepDive = chainDown = missChest = steepDrawn = recon = false;
        missAt = Long.MIN_VALUE / 2;
        swapTier = MaceKit.tier(h, "armorSwap");
    }

    /**
     * 砸后再起飞直接俯冲要的高度（高出目标脚下，格）：档 3 = 几何下限 8.1（烟花沿 80° 视线推，vy 从 0 到 −1.5 约 4.5 格，再加切甲窗口上沿 3.6）；
     * 档 0–2 = 每兵 chainDive.directH（LogNormal 中位 8、σ 0.2，作者砸后序列里能不能分出这个阈值没量，AI 助手代定）
     */
    private double directDiveHeight(SkillContext c) {
        return MaceKit.tier(c.habit, "glide") >= 3 ? 8.1 : c.habit.required("chainDive.directH");
    }

    private boolean forceSteep, recon;

    /** 失视高空索敌：强制烟花陡升 → 顶点切甲向下 360° 扫视，发现目标即无缝转入下砸，未发现安全交回 Recovery。 */
    void beginRecon(SkillContext c) {
        begin(c);
        recon = true;
        forceSteep = true;
    }

    /** 第二段的每段抽值（档表 armorSwap.terminal* / glide.diveFloor* / firework.chainDown，按 glide / armorSwap / firework 原子的档插值） */
    private void drawSteep(SkillContext c, boolean afterSmash) {
        var h = c.habit;
        var rng = c.rng;
        ProfParams gp = MaceKit.params(tiers, h, "glide"), sp = MaceKit.params(tiers, h, "armorSwap"), fp = MaceKit.params(tiers, h, "firework");
        steepDive = true;
        steepDrawn = true;
        diveFloor = Math.max(45, Math.min(88, gp.need("glide.diveFloorMean") + gp.need("glide.diveFloorSd") * rng.nextGaussian()));
        terminalR = sp.need("armorSwap.terminalR");
        terminalVy = sp.need("armorSwap.terminalVy");
        double med = sp.need("armorSwap.terminalHeightMedian"), sig = sp.need("armorSwap.terminalHeightSigma");
        terminalH = sig <= 0 ? med : Math.max(0.8, Math.min(5.5, med * Math.exp(sig * rng.nextGaussian())));
        double miss = MaceKit.mistakeScale(h) * sp.need("armorSwap.missChest");
        missChest = miss > 0 && rng.nextDouble() < Math.min(1, miss);
        // 作者 11-14「烟花主要用来逃生」：沿用此招的参数键，打法覆盖可将向下推进权重置零。
        double down = h.num("firework.chainDown", fp.need("firework.chainDown"));
        chainDown = afterSmash && fireworkTier >= 1 && (down >= 1 || down > 0 && rng.nextDouble() < down);
    }

    void begin(SkillContext c) {
        Snapshot s = c.snap;
        draw(c);
        fromGlide = false;
        // wemmbu_1207 §6：选招时算过的起飞格（同一 tick、同一缓存）
        walkTo = site(s, c.habit).walk();
        if (walkTo != null) {
            walkLimit = (long) Math.ceil(walkTicks(s, walkTo) * WALK_SLACK) + WALK_EXTRA;
            enter(Phase.WALK, s);
            listener.event(String.format(Locale.ROOT, "walk to takeoff d=%.1f", Vec3.horizontalDistance(s.self.pos, walkTo)), s);
            return;
        }
        takeoffStart(c);
    }

    /** wemmbu_1207 §6：走去起飞格的时限 = 直走用时 × WALK_SLACK + WALK_EXTRA（绕一点、起步；AI 助手代定） */
    static final double WALK_SLACK = 2;
    static final int WALK_EXTRA = 20;
    /** 走到起飞格这么近（水平）就起飞：起飞格验过 LiftProbe.TAKEOFF_SLACK 0.3 的余量 */
    static final double WALK_REACHED = 0.25;
    private Vec3 walkTo;
    private long walkLimit;

    private void takeoffStart(SkillContext c) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        boolean w = WindLift.available(s);
        boolean groundOk = groundOk(s, c.habit);
        takeoff = c.habit.str("dive.takeoff", "ground");
        if (takeoff.equals("ground") && !groundOk) takeoff = "wind";
        if (takeoff.equals("wind") && !w) takeoff = "ground";
        if (!m.wearingElytra && m.elytraHotbar < 0) enter(Phase.PREP, s);
        else if (takeoff.equals("ground")) enter(m.wearingElytra ? Phase.JUMP : Phase.EQUIP, s);
        else startWind(c);
        listener.event("start takeoff=" + takeoff, s);
    }

    /** 滑翔顺路锤砸（§4.6）：Descend 让出、鞘翅在身上，从俯冲接手 */
    void beginFromGlide(SkillContext c) {
        draw(c);
        fromGlide = true;
        enter(Phase.DIVE, c.snap);
        listener.event("glideSmash", c.snap);
    }

    /** 别的拉升（珍珠风弹）之后在空中换鞘翅：穿上 → 展开 → 视距离直接俯冲或补烟花 */
    void beginAirborne(SkillContext c) {
        draw(c);
        fromGlide = false;
        takeoff = "air";
        enter(Phase.OPEN, c.snap);
        mark = c.snap.tick;
    }

    /** 砸中被风爆弹起：rediveDelay 后切回鞘翅、空格展开（作者砸 → 切回鞘翅 3/6/18 tick，96% 会切回） */
    void beginRedive(SkillContext c, long hitAt) {
        draw(c);
        fromGlide = false;
        rediveEquipped = false;
        rediveAt = hitAt + Math.max(3, Math.round(c.habit.required("dive.rediveDelay")));
        enter(Phase.REDIVE, c.snap);
    }

    private void enter(Phase p, Snapshot s) {
        if(phase!=p)releaseFireworkReservation(false);
        phase = p;
        phaseAt = s.tick;
        step = 0;
        prepTxn = null;
        mark = s.tick;
        hopeless = 0;
        lastPitch = s.self.pitch;
        listener.event(p.name().toLowerCase(Locale.ROOT), s);
    }

    private void startWind(SkillContext c) {
        wind.start(c, WindLift.Use.ELYTRA);
        enter(Phase.WIND, c.snap);
    }

    Out tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        boolean pending=fireworkRequest.pending();
        boolean confirmed=fireworkRequest.observe(s.tick,s.mace.rocketStock,ItemIds.ROCKET.equals(s.report.consumed),s.self.fireworkBoostLeft>0);
        if(ItemIds.ROCKET.equals(s.report.consumed)||confirmed){
            if(!firedFirework){firedFirework=true;listener.event("rocket confirmed",s);}
            rocketAt=s.tick;
        }
        if(pending&&!fireworkRequest.pending()){
            pendingFirework=null;
            if(s.self.fireworkBoostLeft>0)wasBoosting=true;
        }
        if(fireworkRequest.expired(s.tick)){
            releaseFireworkReservation(true);fireworkRequest.reset();nextFirework=s.tick;
            listener.event("firework request expired; reevaluate current demand",s);
        }
        if (MaceAir.DEBUG && s.target() != null && !s.self.onGround) {
            Snapshot.EnemyView t = s.target();
            listener.event(String.format(Locale.ROOT, "el %s/%s hd=%.1f above=%.1f vy=%.2f vh=%.2f yaw=%.0f pitch=%.1f dist=%.1f fd=%.1f boost=%d", phase, variant,
                    io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos), s.self.pos.y() - t.pos.y(), s.self.vel.y(), s.self.vel.horizontalLength(), s.self.yaw, s.self.pitch, t.dist, s.self.fallDistance, s.self.fireworkBoostLeft), s);
        }
        // 出锤反射在爬升 / 俯冲里看到快落到人身上，替这一趟换了胸甲（AirSmash.anticipate）：照换过甲接锤击段
        if ((phase == Phase.CLIMB || phase == Phase.DIVE) && !s.mace.wearingElytra && !s.self.gliding && !s.self.onGround && s.tick > phaseAt) {
            swapAt = s.tick - 1;
            listener.event("swap reflex", s);
            listener.event("swap", s);
            listener.event("chest on", s);
            cancelFirework();return Out.SWAPPED;
        }
        if (s.self.onGround && (phase == Phase.PREP || phase == Phase.EQUIP || phase == Phase.JUMP || phase == Phase.WIND) && !takeoffClear(s, c.habit)) {
            cancelFirework();
            return Out.FAILED;
        }
        Out result=switch (phase) {
            case WALK -> walk(r, c, out);
            case PREP -> prep(r, c, out);
            case EQUIP -> equip(r, c, out);
            case JUMP -> jump(r, c, out);
            case WIND -> windTakeoff(r, c, out);
            case OPEN -> open(r, c, out);
            case CLIMB -> climb(r, c, out);
            case TOGGLE -> toggle(r, c, out);
            case DIVE -> dive(r, c, out);
            case SWAP -> swap(c);
            case REDIVE -> redive(r, c, out);
        };
        if(result!=Out.RUNNING)cancelFirework();
        return result;
    }

    /** wemmbu_1207 §6：疾跑直走到起飞格，到了照常起飞；超时 = 这一趟失败（EngageSlot 的失败冷却） */
    private Out walk(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (s.self.onGround && Vec3.horizontalDistance(s.self.pos, walkTo) <= WALK_REACHED) {
            listener.event("takeoff site reached ticks=" + (s.tick - phaseAt), s);
            takeoffStart(c);
            return Out.RUNNING;
        }
        if (s.tick - phaseAt > walkLimit) {
            listener.event("takeoff walk timeout ticks=" + (s.tick - phaseAt), s);
            return Out.FAILED;
        }
        lookToward(r, out, s, walkTo, 0);
        MaceKit.keys(r, out, 1, 0, false, Vec3.horizontalDistance(s.self.pos, walkTo) > 1.5);
        return Out.RUNNING;
    }

    private void releaseFireworkReservation(boolean retry){
        if(pendingFirework==null)return;
        if(!fireworkRequest.possiblyConsumed()){
            if(pendingFirework.equals("boost"))boosts=Math.max(0,boosts-1);
            if(retry&&pendingPhase==phase&&pendingFirework.equals("firework chain down"))chainDown=true;
        }
        pendingFirework=null;
    }

    FireworkRequest fireworkRequest() { return fireworkRequest; }
    void fireworkRequest(FireworkRequest request) { fireworkRequest = request; }

    /** Stop the old phase's native reservation without erasing the unresolved consumption ledger lent to Recovery. */
    void stopFireworkRequests(){releaseFireworkReservation(false);nextFirework=Long.MIN_VALUE;}

    void cancelFirework(){
        releaseFireworkReservation(false);fireworkRequest.reset();nextFirework=Long.MIN_VALUE;
    }

    private static void inv(SkillRun r, IntentSink out, Object op) {
        out.submit(Intent.of(r).put(Channel.HOTBAR, op).put(Channel.MOUSE_R, Button.RELEASE));
    }

    /** 背包整理：取物原子（hotbar_v2 §2）把背包主区的鞘翅换进快捷栏空格（开 → 换 → 关，inv.fetchTicks tick） */
    private Out prep(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (now - phaseAt > 120) return Out.FAILED;
        MaceKit.keys(r, out, 0, 0, false, false);
        if (prepTxn != null) {
            AtomResult res = prepTxn.result();
            if (res == null) {
                inv(r, out, prepTxn);
                return Out.RUNNING;
            }
            prepTxn = null;
            if (!res.done()) return Out.RUNNING;
            listener.event("prep done", s);
        }
        if (m.elytraHotbar >= 0) {
            afterPrep(c);
            return Out.RUNNING;
        }
        if (s.descend.screenOpen) {
            inv(r, out, InvOp.CLOSE);
            return Out.RUNNING;
        }
        if (m.elytraInv < 0 || m.emptySlot < 0) return Out.FAILED;
        invTo = m.emptySlot;
        invFrom = m.elytraInv;
        prepTxn = io.github.noncontextual.playerecho.brain.control.Fetch.of(invFrom, invTo, io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit), "elytra", null).borrow().txn();
        inv(r, out, prepTxn);
        return Out.RUNNING;
    }

    private void afterPrep(SkillContext c) {
        if (takeoff.equals("ground")) enter(Phase.EQUIP, c.snap);
        else startWind(c);
    }

    /** 地面穿鞘翅：选鞘翅格右键（胸甲换到这一格） */
    private Out equip(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        MaceKit.keys(r, out, 0, 0, false, false);
        lookAtTarget(r, out, s, 0);
        if (m.wearingElytra) {
            enter(Phase.JUMP, s);
            return Out.RUNNING;
        }
        if (now - phaseAt > 20 || m.elytraHotbar < 0 || overheadDiver(s)) return Out.FAILED;
        if ((now - phaseAt) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
        return Out.RUNNING;
    }

    /** 仅在头顶临近致死俯冲（<6t 砸脸窗口）时暂缓脱胸甲穿鞘翅（F26） */
    private static boolean overheadDiver(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets) {
            if (!e.visible || !"mace".equals(e.mainHandClass)) continue;
            double dy = e.pos.y() - s.self.pos.y();
            if (dy > 4.0 && e.estVel.y() < -0.55 && Vec3.horizontalDistance(s.self.pos, e.pos) < 6.0) return true;
        }
        return false;
    }

    /** 地面烟花起飞：T 按空格起跳、T+1 松、T+2 再按（空中边沿 → 展开） */
    private Out jump(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long k = s.tick - phaseAt;
        lookAtTarget(r, out, s, -20);
        if (s.self.gliding) {
            listener.event("takeoff ground", s);
            startClimb(c, true);
            return climb(r, c, out);
        }
        if (k > 20) return Out.FAILED;
        boolean press = k <= 1 || k >= 3 && !s.self.onGround && !jumpHeld && (k == 3 || k % 3 == 0);
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        if (holdChest && s.mace.chestHotbar >= 0) MaceKit.select(r, out, s.mace.chestHotbar);
        else MaceKit.select(r, out, rocketSlot(s, c.habit));
        return Out.RUNNING;
    }

    /** 风弹起飞：正下方风弹跳（WindLift.ELYTRA），离地后穿鞘翅 → open */
    private Out windTakeoff(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        WindLift.Out w = wind.tick(r, c, out);
        if (w == WindLift.Out.FAILED) return Out.FAILED;
        if (w == WindLift.Out.AIRBORNE) {
            listener.event("takeoff wind", s);
            enter(Phase.OPEN, s);
        }
        return Out.RUNNING;
    }

    /** 空中穿鞘翅（选格右键）→ openDelay tick 后空格边沿展开，3 tick 没展开再按 */
    private Out open(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (s.self.gliding) {
            if (toggleOpening) {
                toggleOpening = false;
                // 切回鞘翅后先滑一段再换胸甲（作者两段式：切回鞘翅 → 最后切胸甲 7.5 / 9.5 / 22 tick）；这里只是下限，实际换甲点由 DivePlan 按几何定
                minGlideUntil = now + 4 + c.rng.nextInt(4);
                if (glideTier >= 2 && !steepDrawn) drawSteep(c, false);
                listener.event("toggle elytra", s);
                enter(Phase.DIVE, s);
                return dive(r, c, out);
            }
            startClimb(c, false);
            return climb(r, c, out);
        }
        if (s.self.onGround && now - phaseAt > 3) return landed(s);
        if (now - phaseAt > 40) return Out.RECOVER;
        if (toggleOpening && s.target() != null) MaceKit.look(r, out, MaceKit.track(s, 1.5));
        else lookAtTarget(r, out, s, -20);
        if (!m.wearingElytra) {
            MaceKit.keys(r, out, 0, 0, false, false);
            if (m.elytraHotbar >= 0 && (now - phaseAt) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
            mark = now;
            return Out.RUNNING;
        }
        boolean press = now - mark >= (toggleOpening ? 1 : openDelay) && !jumpHeld && (presses == 0 || (now - mark - openDelay) % 3 == 0);
        if (press) presses++;
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        return Out.RUNNING;
    }

    /** 展开后选爬升变体（按距离的概率习惯，不是硬阈值） */
    private void startClimb(SkillContext c, boolean ground) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        double hd = t == null ? 20 : io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos), above = t == null ? 0 : s.self.pos.y() - t.pos.y();
        double steepScale = c.habit.required("elytra.steepScale");
        boolean rockets = rocketSlot(s, c.habit) >= 0 && fireworkTier >= 1;
        if (recon && rockets && m.chestHotbar >= 0) {
            variant = Variant.STEEP;
            twoStage = true;
            forceSteep = false;
            listener.event("climb recon", s);
            enter(Phase.CLIMB, s);
            return;
        }
        if (!rockets) variant = Variant.NONE;
        else if (fireworkTier < 2 || glideTier < 2) variant = Variant.FLAT;
        else if (!forceSteep && !ground && above >= 5 && hd <= 3.5 * above && c.rng.nextDouble() >= c.habit.required("firework.afterLift")) variant = Variant.NONE;
        else {
            // 一趟只抽一次做不做两段式（作者份额，档位不抬）；抽中但太远时先斜飞赶路，近了（DIAG 里的 steep(near)）再陡升。
            // 两段式只放 2–3 tick 烟花、靠惯性滑过去，够不着 STEEP_REACH 以外的目标
            // 档 3 不抽：够得着就两段式，够不着先斜飞、斜飞中近了（steep(near)）一律转两段式
            boolean t3 = glideTier >= 3 && !forceSteep && steepScale > 0;
            boolean reach3 = t3 && tier3TwoStage(s);
            nearSteep = steepScale > 0 && (forceSteep || t3 || drawTwoStage(c.rng, steepScale, hd));
            forceSteep = false;
            variant = nearSteep ? Variant.STEEP : Variant.DIAG;
            if (t3 ? !reach3 : variant == Variant.STEEP && hd > STEEP_REACH && glideTier >= 2) variant = Variant.DIAG;
        }
        twoStage = variant == Variant.STEEP && m.chestHotbar >= 0;
        listener.event("climb " + variant.name().toLowerCase(Locale.ROOT), s);
        enter(variant == Variant.NONE ? Phase.DIVE : Phase.CLIMB, s);
    }

    /** 烟花：上一发推进结束（或还没放过）再等 firework.gap tick */
    private boolean rocketDue(SkillContext c, long now) {
        int boost = c.snap.self.fireworkBoostLeft;
        if(fireworkRequest.pending())return false;
        if (boost > 0) {
            wasBoosting = true;
            return false;
        }
        if (wasBoosting || nextFirework == Long.MIN_VALUE) {
            wasBoosting = false;
            nextFirework = now + Math.max(0, MaceKit.drawInt(MaceKit.params(tiers, c.habit, "firework"), "firework.gap", c.rng, 2));
        }
        return now >= nextFirework && rocketSlot(c.snap, c.habit) >= 0;
    }

    /** 烟花还推几 tick：快照只知道推进有没有在（看得见尾焰），剩余按放出的那发的平均寿命估（飞行时长写在物品上，时长 1 = 25.5、3 = 45.5） */
    private int boostLeft(Snapshot s) {
        return s.self.fireworkBoostLeft == 0 ? 0 : (int) Math.max(1, Math.min(rocketLife + 5.5, rocketAt + rocketLife - s.tick));
    }

    /** n tick 后同一发烟花估计还剩的推进；看到过推进、现在已经看不见了为 0 */
    private int leftAt(Snapshot s, int n) {
        if (rocketAt == Long.MIN_VALUE || sawBoost && s.self.fireworkBoostLeft == 0) return 0;
        return (int) Math.max(0, rocketAt + rocketLife - s.tick - n);
    }

    private boolean fire(SkillRun r, IntentSink out, SkillContext c, String what) {
        Snapshot s = c.snap;
        int slot = rocketSlot(s, c.habit);
        if (fireworkRequest.pending() || slot < 0 || s.self.glideStalled) return false;
        MaceKit.use(r, out, slot);
        fireworkRequest.submit(s.tick,s.mace.rocketStock,s.mace.fireworkFlight,s.self.fireworkBoostLeft>0);
        pendingFirework=what;pendingPhase=phase;
        rocketLife = Ballistics.fireworkLifeMean(s.mace.fireworkFlight);
        sawBoost = false;
        nextFirework = Long.MAX_VALUE;
        listener.event(what, s);return true;
    }

    /**
     * I1/I3 (first_principles_1104 A5): a dive only makes sense against someone we can see. While the target is unseen its
     * position is an estimate (SnapshotBuilder), the swap needs visibility, and a re-climb would circle that estimate; so once
     * the target has been out of sight longer than AirStrike's limit the premise is gone and the flight hands back to recovery.
     */
    private boolean lostSight(Snapshot.EnemyView t, long now) {
        return lostSight(t, now, AirStrike.UNSEEN_LIMIT);
    }

    private boolean lostSight(Snapshot.EnemyView t, long now, int limit) {
        if (t != null && t.visible || seenAt == Long.MIN_VALUE) seenAt = now;
        return now - seenAt > limit;
    }

    private Out climb(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        if (t != null) lastGoal = t.pos;
        if (s.self.onGround) return landed(s);
        if (!s.self.gliding) return now - phaseAt > 2 ? Out.RECOVER : Out.RUNNING;
        int sightLimit = variant == Variant.STEEP ? Math.max(AirStrike.UNSEEN_LIMIT, 45) : AirStrike.UNSEEN_LIMIT;
        // 风弹起飞时从低头 90° 开始抬头，转到爬升角前目标就可能离开视野。
        boolean blindSteep = t == null && variant == Variant.STEEP && lastGoal != null
                && (now - phaseAt < 25 || s.self.pitch < -30);
        if ((t == null && !blindSteep) || now - phaseAt > 240 || lostSight(t, now, sightLimit)) return Out.RECOVER;
        MaceKit.keys(r, out, 0, 0, false, false);
        Vec3 tPos = t != null ? t.pos : lastGoal;
        double above = s.self.pos.y() - tPos.y(), hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, tPos);
        double cruiseH = t != null ? cruise(t) : cruiseAbove;
        switch (variant) {
            case FLAT -> {
                if (rocketSlot(s, c.habit) >= 0 && above > 3 && hd > swapDist + 4 && now - phaseAt < 120) {
                    lookToward(r, out, s, tPos, 0);
                    if (rocketDue(c, now) && s.self.vel.horizontalLength() < .8 && Math.abs(s.self.pitch) < 8) fire(r, out, c, "firework flat");
                    else if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
                    return Out.RUNNING;
                }
                enter(Phase.DIVE, s);
                return dive(r, c, out);
            }
            case STEEP -> {
                // 陡升：离得越近越竖直（只往上不往前，回头时目标在斜下方 40–60°，作者切回鞘翅时俯仰中位 62°）。
                // 档 ≥ 2 按剩下的水平距离定：切胸甲后惯性滑 ~11 tick（水平 × 0.91/tick，约 7.2 × 水平速度），切回鞘翅时离目标还有 ~5 格
                // 档 ≥ 2 对预判位置爬（AC-ELY-5）：停滑转身切回、第二段到终切还要约 24 tick，横移的人会走开 3–5 格
                Vec3 goal = t != null && glideTier >= 2 ? predicted(s, CLIMB_AHEAD) : tPos;
                double hg = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, goal);
                double pitch = hg < 6 ? Math.min(steepPitch, -80) : steepPitch;
                if (glideTier >= 2 && twoStage) {
                    double vh = Math.max(0, hg - 5) / 7.2;
                    double want = -Math.toDegrees(Math.acos(Math.min(1, vh / 1.2)));
                    // 档 3 不受每兵 steepPitch 限制：远处放平到 −50° 换水平速度，切回时才在目标 5 格内（AC-P2-45 part 10）
                    pitch = glideTier >= 3 ? Math.min(T3_CLIMB_FLAT, want) : Math.min(steepPitch, want);
                }
                pitch = Math.max(-88, pitch);
                lookToward(r, out, s, goal, pitch);
                boolean boosting = s.self.fireworkBoostLeft > 0;
                double vy = s.self.vel.y(), prevVy = lastVy;
                lastVy = vy;
                // "看到推进" = 推进在、而且确实把我往上加速了（放出后头一 tick 推进还没起作用，vy 会先掉：ac_ely_6 首跑在那一 tick 就判成"到头"、整趟放弃两段式）
                if (boosting && rocketAt != Long.MIN_VALUE && vy - prevVy >= PLATEAU_DVY) sawBoost = true;
                // 档 3 两段式先抬头到 ≤ −70° 再放（AC-ELY-6）：推进从第一 tick 就竖直，烟花后 4 tick 内顶点就够 13 格（AC-P2-33 的 ≤ 4 tick 与切回高度同时满足）；
                // 抬头途中就放（作者 −27°，档 2 照作者）头两 tick 推进多是水平的，要 6 tick 才够高（ac_ely_6 10-29）
                boolean upFirst = glideTier >= 3 && twoStage && rocketAt == Long.MIN_VALUE && s.self.pitch > (pitch > -65 ? pitch + 5 : -70);
                if (!upFirst && (rocketAt == Long.MIN_VALUE || !boosting && vy < 0.3 && above < cruiseH)) {
                    // 烟花在玩家滑翔的每一 tick 按当时的视线加速（javap FireworkRocketEntity.tick 51–174：shooter.isGliding 时
                    // v += rot × 0.1 + (rot × 1.5 − v) × 0.5，rot = getRotationVector），不按右键那一刻的方向；所以不用等抬到爬升角再放：
                    // 作者抬头途中（俯仰 −27 度）就右键，1–2 tick 后到 −80 ~ −90 度（owner_elytra_demo_1029 §3.2）
                    if (rocketDue(c, now)) {
                        fire(r, out, c, "firework");
                        needApex = drawNeedApex(glideTier, c.rng);
                        return Out.RUNNING;
                    }
                }
                // 两段式按状态切胸甲（AC-ELY-6，stallDue）：自由上抛顶点够高（高出预判目标脚下 needApex），或推进到头（看不见了 / vy 不再涨）。
                // 作者"烟花 → 2 tick 停滑"在录像里是两个客户端动作的间隔；作者停滑那一 tick vy +1.03、高出 2.99，自由上抛只到约 9.2 格，录到的顶点却是 13.2，
                // 服务端还多推了几 tick。兵没有这段延迟，按"顶点够高"直接停，等价于作者实际生效的停滑点
                if (twoStage && rocketAt != Long.MIN_VALUE && stallDue(vy, prevVy, sawBoost, boosting, apexNearest(s.self.pos.y(), vy, prevVy, boosting, s.self.pitch) - goal.y(), needApex)) {
                    MaceKit.use(r, out, m.chestHotbar);
                    stall = glideTier >= 2 ? 0 : stallTicks(c.rng);
                    redeployVy = glideTier >= 2 ? redeployVyOwner(c.rng) : 0;
                    if (glideTier >= 2) drawSteep(c, false);
                    listener.event(String.format(Locale.ROOT, "toggle chest vy=%.2f apex=%.1f need=%.1f boost=%s", vy, apexNearest(s.self.pos.y(), vy, prevVy, boosting, s.self.pitch) - goal.y(), needApex, boosting), s);
                    listener.event("toggle chest", s);
                    enter(Phase.TOGGLE, s);
                    return Out.RUNNING;
                }
                // 推进看到过、已到头，还没往上冲到 0.6：这一趟不做两段式（原 toggleAt + 6 兜底）
                if (twoStage && sawBoost && vy < 0.6 && (!boosting || vy - prevVy < PLATEAU_DVY)) twoStage = false;
                if (!twoStage && rocketAt != Long.MIN_VALUE && s.self.fireworkBoostLeft == 0 && above >= 6) {
                    enter(Phase.DIVE, s);
                    return dive(r, c, out);
                }
                if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
                return Out.RUNNING;
            }
            default -> {
                // DIAG：斜飞赶路；到目标上方的视线角够陡、且够高才推杆，防越过目标
                Vec3 to = (t != null ? aimPoint(s) : tPos.add(new Vec3(0, aimAbove, 0))).sub(s.self.eye);
                double line = Math.toDegrees(Math.atan2(-to.y(), Math.hypot(to.x(), to.z())));
                Vec3 v = s.self.vel;
                boolean passing = v.horizontalLength() > 0.3 && (v.x() * (tPos.x() - s.self.pos.x()) + v.z() * (tPos.z() - s.self.pos.z())) < 0;
                // 推杆要够高（作者峰 − 目标 p10 10.5 格；每兵 dive.cruiseAbove − 2）且视线角够陡；正在越过目标时只要有 6 格就推
                double need = Math.max(6, cruiseH - 2);
                // 斜飞的俯仰：习惯值，但剩下的水平距离不够时抬陡一些：离目标还有 ~14 格时到 min(推杆高度, 12)——烟花还推着、转头要 4–6 tick，
                // 再近才推杆就从头顶飞过去；更高的推杆高度留给后半段（到目标上方时正好够高）
                double first = Math.min(need, 12);
                double req = above < first ? -Math.toDegrees(Math.atan2(first - above, Math.max(1, hd - 14)))
                        : -Math.toDegrees(Math.atan2(Math.max(0, need - above), Math.max(1, hd - 6)));
                double climbCmd = Math.max(-65, Math.min(climbPitch, req));
                // 档 ≥ 2 按推演：现在推杆砸得到才推；推杆高度定得高（> 10 格）的兵再爬 3 tick 就来不及时提前推（烟花还在推，晚推会从头顶飞过去）
                boolean push = t != null && (glideTier >= 2
                        ? above >= 6 && passing || above >= Math.min(need, 10) && DivePlan.plan(s, g, 0, boostLeft(s), s.self.pitch).ok()
                        && (above >= need || !DivePlan.planAfter(s, 3, climbCmd, boostLeft(s), g).ok())
                        : above >= need && line >= diveAngle || above >= 6 && (passing || line >= 60));
                if (push) {
                    enter(Phase.DIVE, s);
                    return dive(r, c, out);
                }
                if (nearSteep && hd < 10 && above < 6 && m.chestHotbar >= 0 && glideTier >= 2) {
                    variant = Variant.STEEP;
                    twoStage = true;
                    rocketAt = Long.MIN_VALUE;
                    toggleAt = Long.MAX_VALUE;
                    listener.event("climb steep(near)", s);
                    return Out.RUNNING;
                }
                boolean high = above >= cruiseH;
                lookToward(r, out, s, tPos, high ? (s.self.vel.y() < -0.3 ? -10 : 2) : climbCmd);
                boolean want = !high || s.self.vel.horizontalLength() < 0.8;
                if (want && rocketDue(c, now)) fire(r, out, c, "firework");
                else if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
                if (rocketSlot(s, c.habit) < 0 && s.self.fireworkBoostLeft == 0 && !high && above >= 3) enter(Phase.DIVE, s);
                return Out.RUNNING;
            }
        }
    }

    /** 两段式：胸甲已右键（滑翔停），AimModel 猛回头向下对准目标，停 stall tick 后切回鞘翅展开 */
    private Out toggle(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        MaceKit.keys(r, out, 0, 0, false, false);
        Snapshot.EnemyView t = s.target();
        if (s.self.onGround) return landed(s);
        if (t != null && t.located()) {
            recon = false;
            MaceKit.look(r, out, MaceKit.trackPoint(s, aimPoint(s), 0.5));
        }
        if (m.wearingElytra) {
            if ((now - phaseAt) % 4 == 0 && now > phaseAt) MaceKit.use(r, out, m.chestHotbar);
            if (now - phaseAt > 12) return Out.RECOVER;
            return Out.RUNNING;
        }
        long held = now - phaseAt;
        if (t == null || !t.located()) {
            // 顶点切甲失视：向下 46° 环视四周找目标，不盲目重开鞘翅往地面傻滑；接近落地或超时安全交回 Recovery
            if (held >= 22 || s.self.vel.y() < -0.55 || m.height(s.self.pos.y()) < 8) return Out.RECOVER;
            MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw + 42, 46, 8));
            return Out.RUNNING;
        }
        // 停滑里胸甲自由落下去几 tick 内就落进它的触及（近距两段式的顶点已经在它头上）：不切回鞘翅，直接接锤击段
        if (t != null && held >= 2 && s.self.vel.y() < 0 && MaceKit.contact(s, 1, 8, 2.9, e -> e.id == t.id) != null) {
            swapAt = phaseAt;
            listener.event("stall strike", s);
            return Out.SWAPPED;
        }
        boolean aimed = t != null && MaceKit.aimError(s, Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z()),
                Math.toDegrees(Math.atan2(-(aimPoint(s).y() - s.self.eye.y()), Math.max(0.1, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos))))) < 30;
        if (glideTier >= 2 && t != null) {
            // 档 ≥ 2：切回鞘翅要 2–3 tick 才展开，按"现在切回再滑过去砸得到"决定：砸得到且停够了 / 已开始往下掉 / 快到头顶就切；18 tick 兜底
            // 同一发烟花走两段（作者「就是用同一个烟花走了两段方向」）：烟花挂在人身上、只在滑翔时推，停滑时寿命照走；
            // 切回鞘翅、展开要 ~3 tick，展开后还剩的推进按"放出后平均寿命 25 tick"估（剩余寿命看不见，按平均算），推演把它算进去。
            // 剩余推进要留够 ROCKET_LEG tick 给第二段（往目标冲），到点就切回
            // 作者录像（owner_struct，38 场真人局）：停多久是每人的时长习惯（各录像 p50 8–13、p90 13–28 tick），不看顶点、不看烟花状态；
            // 切回时烟花还在的 0.917，剩余寿命 7/25/36 tick。所以按抽到的时长切回、朝目标滑，推演只用来提早（已在往下掉 / 快到头顶）
            // 时长到了（或已在往下掉 / 快到头顶）且推演（算上同一发烟花剩下的推进）说现在切回滑得过去才切；18 tick 兜底。
            // 推演不行还硬切回去，展开时已经贴地，只能交落地保护（mace063 曾试过不看推演，近距两段式 0/6）
            int leftAtOpen = leftAt(s, OPEN_TICKS);
            // 第二段用得上（展开时预判目标在斜下方够陡）：按状态门切回（AC-ELY-6，redeployDue：档 3 展开落在顶点、档 2 右键时 vy 进顶点区，
            // 烟花剩余不够第二段时提前），不看推演门、不因"水平 < 4.5 格"提早（AC-ELY-4）。档 3 停滑中按 WASD 把落点修到预判位置上方（AC-ELY-5）
            int toOpen = ticksToRedeploy(glideTier, s.self.vel.y(), leftAtOpen, redeployVy);
            if (steepOk(s, toOpen + OPEN_TICKS)) {
                if (glideTier >= 3) stallSteer(r, out, s, toOpen + OPEN_TICKS);
                // 切回时视线要已经朝下（作者切回俯仰 20:29 成功 60 / 69 / 78）：还仰着就展开，同一发烟花把人往上 / 往前推走（twostage 第 3、5 回合）。
                // 已在往下掉（vy < −0.3）照切；不再按停了几 tick 设门 / 兜底
                boolean due = redeployDue(glideTier, s.self.vel.y(), leftAtOpen, redeployVy) && s.self.pitch >= REOPEN_PITCH;
                if (!due && s.self.vel.y() >= -0.3) return Out.RUNNING;
            } else {
                // 第二段用不上（目标在旁边）：推演门照旧，切回时刻同样按状态（顶点区或已在往下掉 / 快到头顶）；推演一直不行时下落到 vy < −0.6 照切（原 18 tick 兜底）
                boolean ok = DivePlan.plan(s, g, 6, leftAtOpen, s.self.pitch).ok();
                boolean late = s.self.vel.y() < -0.3 || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos) < 4.5;
                if (!(ok && (redeployDue(glideTier, s.self.vel.y(), leftAtOpen, redeployVy) || late)) && s.self.vel.y() >= -0.6) return Out.RUNNING;
            }
        } else if (held < stall || !aimed && held < 18) return Out.RUNNING;
        if (m.elytraHotbar < 0) return Out.RECOVER;
        MaceKit.use(r, out, m.elytraHotbar);
        toggleOpening = true;
        presses = 0;
        enter(Phase.OPEN, s);
        return Out.RUNNING;
    }

    /** 爬升时到终切的估计 tick 数：烟花 → 停滑 2、停 9、切回展开 3、第二段 9（作者 20:29 中位） */
    static final double CLIMB_AHEAD = 24;

    /** n tick 后展开时，预判目标（展开后再 ROCKET_LEG tick 的位置）在斜下方的视线角是否够第二段（≥ diveFloor − 10，同 steep 的交回线） */
    private boolean steepOk(Snapshot s, int n) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return false;
        Vec3 at = predicted(s, n + ROCKET_LEG), p = drifted(s, n);
        double y = s.self.pos.y(), vy = s.self.vel.y();
        for (int i = 0; i < n; i++) {
            y += vy;
            vy = Ballistics.nextFallVy(vy);
        }
        return Math.toDegrees(Math.atan2(y + Ballistics.EYE - at.y(), Math.max(0.05, io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(p, at)))) >= diveFloor - 10;
    }

    /** 俯冲瞄点：目标外推位置上方 aimAbove 格（Wemmbu / LettuceK 的 ~3.5 格）；glide ≥ 2 按距离 / 速度外推 */
    private Vec3 aimPoint(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (t == null) return s.self.eye;
        double speed = Math.max(0.8, s.self.vel.length());
        double lead = glideTier >= 2 ? Math.min(15, t.dist / speed) : 0;
        lead += Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG);
        // 远处瞄目标上方 aimAbove 格（滑行线落在头顶），进到换甲距离附近渐渐改瞄上半身：换甲那一刻准星已经压在人身上
        // （作者换甲前 5 tick 平均俯仰中位 44°，比瞄头顶 3.5 格陡、比瞄身体缓）
        double blend = Math.max(0, Math.min(1, (t.dist - swapDist) / 6));
        double eyeH = Math.max(0.5, t.eye.y() - t.pos.y());
        return MaceKit.ahead(s, t, lead).add(new Vec3(0, eyeH * 0.8 + (aimAbove - eyeH * 0.8) * blend, 0));
    }

    /** 作者 11-14：接近可以用烟花，零俯冲推进权重时须先等尾焰结束再推杆，不把赶路变成烟花锤。 */
    static boolean boostedDiveAllowed(io.github.noncontextual.playerecho.brain.data.HabitView habit, int boostLeft) {
        return boostLeft <= 0 || habit.required("dive.boost.use") > 0;
    }

    private Out dive(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        if (t != null) lastGoal = t.pos;
        if (s.self.onGround) return landed(s);
        if (now - phaseAt > 200 || lostSight(t, now)) return Out.RECOVER;
        if (t == null) {
            if (lastGoal == null) return Out.RECOVER;
            MaceKit.keys(r, out, 0, 0, false, false);
            MaceKit.look(r, out, MaceKit.trackPoint(s, lastGoal, 0.5));
            return Out.RUNNING;
        }
        if (!s.self.gliding && !fromGlide && now - phaseAt > 2) return Out.RECOVER;
        if (!boostedDiveAllowed(c.habit, c.snap.self.fireworkBoostLeft)) {
            MaceKit.keys(r, out, 0, 0, false, false);
            lookAtTarget(r, out, c.snap, 0);
            return Out.RUNNING;
        }
        MaceKit.keys(r, out, 0, 0, false, false);
        // W4-F
        switch (WallRisk.choose(s, c.habit, rocketSlot(s, c.habit) >= 0 && fireworkTier >= 1 && loops < 2)) {
            case OVER -> {
                loops++;
                variant = Variant.DIAG;
                rocketAt = Long.MIN_VALUE;
                listener.event("wall over", s);
                enter(Phase.CLIMB, s);
                return Out.RUNNING;
            }
            case ABORT -> {
                listener.event("wall abort", s);
                return Out.RECOVER;
            }
            case CONTINUE -> {}
        }
        if (steepDive && glideTier >= 2) return steep(r, c, out);
        if (glideTier >= 2) return planned(r, c, out);
        Vec3 point = aimPoint(s);
        // 俯冲视角：跟着目标（档 ≥ 2 带外推）；离得还远时俯冲角至少 dive.angle（原写法，AC-P2-25 标定过的进场角），但只在目标本来就在
        // 这条线附近时才压——目标远到视线角比 dive.angle 缓 15° 以上时照目标看，不再钳着角度扎进地里（replay_2026-10-27_mace P5）
        // 档 ≥ 2 按接触时间（距离 / 自身速度，≤ 15 tick）外推目标——横移的人要瞄到他会去的地方
        Aim aim = glideTier >= 2 ? MaceKit.trackPoint(s, MaceKit.ahead(s, t, Math.min(15, t.dist / Math.max(0.8, s.self.vel.length()))
                + Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG)).add(new Vec3(0, Math.max(0.5, t.eye.y() - t.pos.y()) * 0.55, 0)), 0.3)
                : MaceKit.track(s, 0);
        if (glideTier >= 2 && t.dist > swapDist + 2) {
            Vec3 direction = aim.at().sub(s.self.eye);
            double pitch = Math.toDegrees(Math.atan2(-direction.y(), Math.hypot(direction.x(), direction.z())));
            if (pitch >= diveAngle - 15) aim = Aim.steady(MaceKit.along(s, Ballistics.yawTo(direction.x(), direction.z()), Math.max(diveAngle, pitch)));
        }
        MaceKit.look(r, out, aim);
        double hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        Vec3 to = t.pos.sub(s.self.pos);
        double closing = (s.self.vel.x() * to.x() + s.self.vel.z() * to.z()) / Math.max(0.1, hd);
        // 高度优势不足或目标更高：主动放烟花拉升抢制空权（Wemmbu：不再等比目标低或 2 轮就认输落地）
        if ((s.self.eye.y() < point.y() - 1 || s.self.pos.y() < t.pos.y() + 4.0) && t.dist > swapDist) {
            if (rocketSlot(s, c.habit) >= 0 && fireworkTier >= 1 && ++loops <= 8) {
                variant = fireworkTier >= 2 && glideTier >= 2 ? Variant.DIAG : Variant.FLAT;
                rocketAt = Long.MIN_VALUE;
                enter(Phase.CLIMB, s);
                return Out.RUNNING;
            }
            return Out.RECOVER;
        }
        // 俯冲中放烟花加速 / 修线（每兵 dive.boost.use；作者下冲放烟花 24%，放时视角向下中位 39°）
        if (boostUse && boosts < 2 && s.self.gliding && hd > swapDist + 6 && s.self.vel.length() < 1.8 && s.self.pitch > 5 && rocketDue(c, now)) {
            if(fire(r, out, c, "boost")){boosts++;return Out.RUNNING;}
        }
        // 贴地还够不着：交落地保护拉起，不扎进地里
        double h = m.height(s.self.pos.y());
        if (!Double.isNaN(h) && s.self.vel.y() < -0.3 && h / -s.self.vel.y() < 5 && hd > swapDist) return Out.RECOVER;
        if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
        boolean passing = t.dist < swapDist + 3 && closing < 0.1 && hd > 1.5 && s.self.pos.y() > t.pos.y() + 1;
        if (t.visible && m.chestHotbar >= 0 && (now >= minGlideUntil && swapNow(s) || passing)) {
            swapAt = now;
            MaceKit.use(r, out, m.chestHotbar);
            listener.event(String.format(Locale.ROOT, "swap dist=%.1f vy=%.2f fall=%.1f g=%d", t.dist, s.self.vel.y(), s.self.fallDistance, g), s);
            listener.event("swap", s);
            enter(Phase.SWAP, s);
        }
        return Out.RUNNING;
    }

    /**
     * 第二段竖直俯冲（owner_elytra_demo_1029 §3.3 / §7 第 1–2 条）：烟花每 tick 沿当时的视线推（javap FireworkRocketEntity.tick 51–174），所以俯冲视线压到
     * diveFloor 以上、对着目标脚下，水平速度留在 0.1–0.5、vy 到 −1.7。切胸甲：水平 ≤ terminalR、vy ≤ terminalVy、高出目标脚下到切甲高度：
     * 档 3 = T + 1 离目标脚 ∈ [0.5, 1.5] 的那一 tick（作者最佳 15 次切甲中位 2.14 格、切锤 tick 0.62 格），档 0–2 = 抽到的切甲高度（档 2 = 作者 20:29 成功 n = 21）。
     * 高度窗口错过（偏位 / 太慢）时照"换甲后几 tick 内碰到"兜底。目标不在陡的斜下方（俯冲线比 diveFloor 缓 10° 以上）交回 DivePlan
     */

    private Out steep(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        if (missAt == now - 1) {
            // 漏切胸甲（档 2 作者 4 / 33、档 1 8 / 23）：该切甲那一 tick 没右键，T + 1 照常切锤左键，还在滑翔，打出的是普通攻击
            Intent it = Intent.of(r).put(Channel.HOTBAR, new HotbarSlot(m.mace)).put(Channel.MOUSE_L, Button.CLICK);
            it.put(Channel.LOOK, MaceKit.trackPoint(s, t.pos.add(new Vec3(0, Math.max(0.5, t.eye.y() - t.pos.y()) * 0.6, 0)), 0.3));
            out.submit(it);
            listener.event("missed chest", s);
            return Out.RUNNING;
        }
        if (missAt > Long.MIN_VALUE / 2) return Out.RECOVER;
        double above = s.self.pos.y() - t.pos.y(), vy = s.self.vel.y();
        // 档 3：第二段有烟花推进时 vy 几 tick 内就到 ~−1.7（作者终切 vy 中位 −1.67），按现在的 vy（切回时 ~−0.8）估到达时间会多估一倍，
        // 横移靶的预判点被推到 5–9 格外、俯冲线不够陡而交回 DivePlan（part 10 单跑 8 / 16 这样落空）
        double vyEta = glideTier >= 3 && s.self.fireworkBoostLeft > 0 ? Math.min(vy, -1.5) : vy;
        int k = vyEta < -0.2 ? (int) Math.min(15, Math.max(1, above / -vyEta)) : 8;
        Vec3 at = MaceKit.ahead(s, t, Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + k);
        double hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, at);
        double line = Math.toDegrees(Math.atan2(s.self.eye.y() - at.y(), Math.max(0.05, hd)));
        // 目标不在陡的斜下方（俯冲线比 diveFloor 缓 10° 以上，切回时偏在旁边 / 太低）：竖直俯冲到不了头顶，交回 DivePlan（原写法）
        if (line < diveFloor - 10) {
            steepDive = false;
            return planned(r, c, out);
        }
        double pitch = Math.max(0, Math.min(88, Math.max(diveFloor, line)));
        double yaw = hd < 0.15 ? s.self.yaw : Ballistics.yawTo(at.x() - s.self.pos.x(), at.z() - s.self.pos.z());
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
        if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
        // 砸后连段：展开后朝正下方放一发烟花（作者 20:29 砸后 17 / 39 放烟花，俯仰 >= 60 度的 7 次命中 4）
        if (chainDown && s.self.gliding && s.self.fireworkBoostLeft == 0 && s.self.pitch >= 60 && above >= 8 && rocketDue(c, now)) {
            if(fire(r, out, c, "firework chain down")){chainDown=false;return Out.RUNNING;}
        }
        // 第二段不看"切回后最少再滑几 tick"（minGlideUntil，DivePlan 用）：切回时已经低于作者（12.9 格）时，几何窗口来得早（ac_p2_air_elytra_twostage 10-29：切回 8.5 格，第 5 tick 就到 2 格）
        if (!t.visible || m.chestHotbar < 0) return Out.RUNNING;
        double v1 = Ballistics.nextFallVy(vy), above2 = above + vy + v1, above3 = above2 + Ballistics.nextFallVy(v1);
        boolean window = terminalSwap(swapTier, above, hd, vy, terminalR, terminalVy, terminalH);
        // 兜底：高度要错过了（下一 tick 再切，出锤那一 tick 已经着地），或照现在的水平速度落地前到不了头顶（切回时偏在 3–4 格外）：照原来的"换甲距离内、换甲后几 tick 内碰到"
        int toLand = vy < -0.2 ? (int) Math.max(1, above / -vy) : 20;
        boolean offline = hd - s.self.vel.horizontalLength() * toLand > terminalR;
        // 档 3 最后一次机会（下一 tick 再切出锤时已着地）只要目标在换甲距离内就切：不切必空，切了还有触及内一击（横移靶预判错时 part 10 首跑 8 / 16 一直不切直到落地）
        boolean lastChance = swapTier >= 3 && above2 > 0.05 && above3 < 0.5 && t.dist <= swapDist;
        boolean late = !window && (lastChance || above2 > 0.05 && (above3 < 0.5 || offline && t.dist <= swapDist) && contactAfterSwap(s));
        if (!window && !late) return Out.RUNNING;
        swapAt = now;
        if (missChest) {
            missAt = now;
            return Out.RUNNING;
        }
        MaceKit.use(r, out, m.chestHotbar);
        listener.event(String.format(Locale.ROOT, "swap steep%s above=%.2f hd=%.2f vy=%.2f pitch=%.0f", late ? " late" : "", above, hd, vy, s.self.pitch), s);
        listener.event("swap", s);
        enter(Phase.SWAP, s);
        return Out.RUNNING;
    }

    /**
     * 档 ≥ 2 的俯冲（DivePlan 模型预测）：每 tick 推演各俯仰滑过去再换胸甲能不能砸到，照最好的方案转视角；现在换就是最好的方案时换甲。
     * 砸得到才俯冲：推杆 4 tick 后连着 4 tick 推演都砸不到（太低太远 / 已越过），有烟花就放一发重新拉升（DIAG 回头对准），没有就交落地保护。
     * 下冲放烟花（每兵 dive.boost.use，作者 24%，放时俯仰中位 +39°）只在带上这发推进也砸得到时放。
     */
    private Out planned(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        int minSwap = minGlideUntil <= now ? 0 : (int) Math.min(40, minGlideUntil - now);
        // 对手举着盾、本兵会鞘翅破盾接锤：偏好触及窗口够斧 → 切锤 → 锤三拍的方案
        int want = t.raising && c.habit.required("elytraStun.use") > 0 && m.axe >= 0 ? 4 : 1;
        DivePlan.Result plan = DivePlan.plan(s, g, minSwap, boostLeft(s), lastPitch, want);
        double hd = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        // 下冲加速可以接在起飞那发还没烧完的时候放（一趟只有一发起飞烟花，30 格内它烧到接近目标）
        if (boostUse && boosts < 1 && s.self.gliding && s.self.pitch > 5 && s.self.vel.y() < 0 && hd > 6 && rocketSlot(s, c.habit) >= 0
                && (s.self.fireworkBoostLeft > 0 || rocketDue(c, now))) {
            DivePlan.Result boosted = DivePlan.plan(s, g, Math.max(1, minSwap), Ballistics.fireworkLifeMin(m.fireworkFlight), lastPitch);
            if (boosted.ok()) {
                if(fire(r, out, c, "boost")){boosts++;return Out.RUNNING;}
            }
        }
        if (MaceAir.DEBUG) listener.event(String.format(Locale.ROOT, "plan ok=%s now=%s pitch=%.0f in=%d score=%.2f nowScore=%.2f miss=%.1f beyond=%s",
                plan.ok(), plan.swapNow(), plan.pitch(), plan.swapIn(), plan.score(), plan.nowScore(), plan.miss(), plan.beyond()), s);
        if (plan.ok()) {
            hopeless = 0;
            // 换甲触发 = "照现在这样换甲落下去，接下来几 tick 就碰到"（swapNow：换甲后自由落体 g..g+5 tick 内眼睛进碰撞箱 3 格、摔落过 1.5）。
            // 推演还想再等一个"更好的"换甲点时也换：横移的人、带着烟花推进 1.4 格/tick 冲过去时，"更好的点"会一直往后退，最后从头顶飞过
            // （mace063：单烟花两段 10 次里 9 次贴到 1–2 格没换甲）
            boolean soon = t.located() && m.chestHotbar >= 0 && now >= minGlideUntil && swapNow(s);
            if ((plan.swapNow() && t.dist <= swapDist + 2 || soon) && t.located() && m.chestHotbar >= 0) {
                swapAt = now;
                MaceKit.use(r, out, m.chestHotbar);
                listener.event(String.format(Locale.ROOT, "swap dist=%.1f vy=%.2f fall=%.1f g=%d", t.dist, s.self.vel.y(), s.self.fallDistance, g), s);
                listener.event("swap", s);
                enter(Phase.SWAP, s);
                return Out.RUNNING;
            }
        } else {
            // 推演砸不到但已在换甲距离内、按惯性外推换甲后能进触及：照旧换（推演的转头 / 目标模型偏保守时不白白放走）
            if (t.located() && m.chestHotbar >= 0 && now >= minGlideUntil && swapNow(s)) {
                swapAt = now;
                MaceKit.use(r, out, m.chestHotbar);
                listener.event(String.format(Locale.ROOT, "swap dist=%.1f vy=%.2f fall=%.1f g=%d", t.dist, s.self.vel.y(), s.self.fallDistance, g), s);
                listener.event("swap", s);
                enter(Phase.SWAP, s);
                return Out.RUNNING;
            }
            // 推杆后头几 tick 视角还在转，推演会暂时砸不到：不算
            if (now - phaseAt >= 4) hopeless++;
        }
        double h = m.height(s.self.pos.y());
        boolean ground = !Double.isNaN(h) && s.self.vel.y() < -0.3 && h / -s.self.vel.y() < 5;
        double hSpd = s.self.vel.horizontalLength();
        double velYaw = hSpd > 0.25 ? Ballistics.yawTo(s.self.vel.x(), s.self.vel.z()) : s.self.yaw;
        double turnDiff = io.github.noncontextual.playerecho.brain.core.Angles.wrap(plan.yaw() - velYaw);
        boolean bankTurn = !plan.ok() && s.self.gliding && (plan.beyond() || Math.abs(turnDiff) > 75) && (Double.isNaN(h) || h > 8) && hopeless < 20;
        if (bankTurn) {
            double bankYaw = velYaw + Math.copySign(Math.min(65.0, Math.abs(turnDiff)), turnDiff);
            lastPitch = -10;
            MaceKit.look(r, out, MaceKit.flick(s, bankYaw, -10, 2));
        } else {
            lastPitch = plan.pitch();
            boolean near = t.dist < 8 && s.self.pos.y() > t.pos.y();
            MaceKit.look(r, out, !plan.ok() && near ? MaceKit.track(s, 1.5) : MaceKit.flick(s, plan.yaw(), plan.pitch(), 2));
        }
        if (holdChest && m.chestHotbar >= 0) MaceKit.select(r, out, m.chestHotbar);
        if (!bankTurn && hopeless >= 4 || !plan.ok() && ground) {
            if (t.located() && m.chestHotbar >= 0 && contactAfterSwap(s)) {
                swapAt = now;
                MaceKit.use(r, out, m.chestHotbar);
                listener.event(String.format(Locale.ROOT, "swap late dist=%.1f vy=%.2f fall=%.1f g=%d", t.dist, s.self.vel.y(), s.self.fallDistance, g), s);
                listener.event("swap", s);
                enter(Phase.SWAP, s);
                return Out.RUNNING;
            }
            // 再拉升要够高：烟花把下坠扳平要几 tick（每 tick 约掉 |vy| 格），贴地放只会一头撞地，交落地保护
            boolean room = Double.isNaN(h) || h > 3 + 3 * Math.max(0, -s.self.vel.y());
            if (rocketSlot(s, c.habit) >= 0 && fireworkTier >= 1 && room && ++loops <= 2) {
                listener.event(plan.beyond() ? "relift beyond" : "relift short", s);
                variant = fireworkTier >= 2 ? Variant.DIAG : Variant.FLAT;
                rocketAt = Long.MIN_VALUE;
                toggleAt = Long.MAX_VALUE;
                enter(Phase.CLIMB, s);
                return Out.RUNNING;
            }
            return Out.RECOVER;
        }
        return Out.RUNNING;
    }

    /**
     * 换胸甲的时机：离目标 ≤ dive.swapDist，且按当前速度外推 g..g+5 tick（换完是普通重力 / 阻力）眼睛到目标碰撞箱 ≤ 3 格；
     * 自由落体段短，准星在滑翔里就已压在人身上（作者切甲 → smash 中位 4 tick）
     */
    private boolean swapNow(Snapshot s) {
        return s.target().dist <= swapDist && contactAfterSwap(s);
    }

    /** 照现在换胸甲（之后是普通重力 / 阻力），g..g+5 tick 内眼睛进目标碰撞箱 3 格且摔落过 1.5（不看换甲距离习惯） */
    private boolean contactAfterSwap(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        if (s.self.vel.y() >= 0.1) return false;
        Vec3 v = s.self.vel, tv = t.lead();
        Vec3 feet = s.self.pos;
        double fall = s.self.fallDistance;
        for (int k = 1; k <= g + 5; k++) {
            if (v.y() < 0) fall -= v.y();
            feet = feet.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            if (k < g) continue;
            Vec3 eye = feet.add(new Vec3(0, Ballistics.EYE, 0));
            Vec3 at = t.pos.add(tv.scale(k + Math.max(0, t.viewDelay)));
            double dx = Math.max(0, Math.abs(eye.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(eye.z() - at.z()) - 0.3);
            double hh = Math.max(0.5, t.eye.y() - t.pos.y()) / 0.9;
            double dy = eye.y() < at.y() ? at.y() - eye.y() : Math.max(0, eye.y() - (at.y() + hh));
            // 接触时摔落要过重锤加成的 1.5 格，否则砸了也只是普通一击
            if (dx * dx + dy * dy + dz * dz <= 9 && fall > Ballistics.SMASH_MIN_FALL + 0.1) return true;
        }
        return false;
    }

    /** 换胸甲后：确认胸甲已穿上（滑翔停止）就交给锤击段；3 tick 没生效回俯冲重来 */
    private Out swap(SkillContext c) {
        Snapshot s = c.snap;
        if (!s.mace.wearingElytra) {
            listener.event("chest on", s);
            return Out.SWAPPED;
        }
        if (s.tick - swapAt > 3) enter(Phase.DIVE, s);
        return Out.RUNNING;
    }

    /** 再起飞：选鞘翅格右键穿回，下一 tick 起空格边沿展开，展开后视距离俯冲或补烟花 */
    private Out redive(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (s.self.gliding) {
            listener.event("regliding", s);
            nextFirework = Long.MIN_VALUE;
            loops = 0;
            Snapshot.EnemyView t = s.target();
            // 砸后连段（owner_elytra_demo_1029 §5.2）：顶点穿回鞘翅、朝正下方放烟花、竖直俯冲后照第二段切甲。目标在斜下方够陡（俯冲线 >= 45 度）时直接走第二段
            // 作者 10-29「烟花的话太矮的话可能会向上拉升做二段式，高的话会俯冲」：够高（高出目标 ≥ 直接俯冲高度、俯冲线 ≥ 45°）直接第二段；
            // 太矮、有烟花：走地面两段式同一条路（STEEP 爬升 → 切胸甲停滑 → 切回鞘翅），见 startClimb(forceSteep)
            double directH = directDiveHeight(c);
            boolean high = s.self.pos.y() - (t == null ? s.self.pos.y() : t.pos.y()) >= directH;
            if (glideTier >= 2 && t != null && !high && rocketSlot(s, c.habit) >= 0 && fireworkTier >= 2 && m.chestHotbar >= 0) {
                listener.event(String.format(Locale.ROOT, "chain low climb directH=%.1f", directH), s);
                forceSteep = true;
                startClimb(c, false);
                return Out.RUNNING;
            }
            if (glideTier >= 2 && t != null && high
                    && Math.toDegrees(Math.atan2(s.self.pos.y() - t.pos.y(), io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos))) >= 45) {
                drawSteep(c, true);
                minGlideUntil = now + 2;
                listener.event("chain steep down=" + chainDown, s);
                enter(Phase.DIVE, s);
                return dive(r, c, out);
            }
            startClimb(c, false);
            return Out.RUNNING;
        }
        if (s.self.onGround) return landed(s);
        if (now - phaseAt > 30) return Out.RECOVER;
        lookAtTarget(r, out, s, 20);
        if (now < rediveAt) {
            MaceKit.keys(r, out, 0, 0, false, false);
            return Out.RUNNING;
        }
        if (!m.wearingElytra) {
            MaceKit.keys(r, out, 0, 0, false, false);
            if (m.elytraHotbar < 0) return Out.RECOVER;
            if ((now - rediveAt) % 3 == 0) MaceKit.use(r, out, m.elytraHotbar);
            return Out.RUNNING;
        }
        if (!rediveEquipped) {
            rediveEquipped = true;
            listener.event("elytra back", s);
        }
        boolean press = !jumpHeld;
        jumpHeld = press;
        MaceKit.keys(r, out, 0, 0, press, false);
        return Out.RUNNING;
    }

    private Out landed(Snapshot s) {
        if (s.mace.wearingElytra) return Out.RECOVER;
        listener.event("landed", s);
        return Out.LANDED;
    }

    private static void lookToward(SkillRun r, IntentSink out, Snapshot s, Vec3 at, double pitch) {
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, Ballistics.yawTo(at.x() - s.self.pos.x(), at.z() - s.self.pos.z()), pitch)));
    }

    private static void lookAtTarget(SkillRun r, IntentSink out, Snapshot s, double pitch) {
        Snapshot.EnemyView t = s.target();
        double yaw = t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
    }
}
