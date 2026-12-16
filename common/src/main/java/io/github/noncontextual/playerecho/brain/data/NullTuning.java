package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Dist;

/**
 * NULL 阵营层的习惯常数与各技能共用段（shared）里不分档的常数。BotUnit 的
 * 可调常数从这里读；原版机制常数（盾生效 5 tick、锤下落门槛 1.5 格）和 P2 要删的速度参数留在代码里。
 * 缺字段直接抛错，不回落默认值。
 */
public final class NullTuning {
    private static final PerRegistry<NullTuning> INSTANCE = new PerRegistry<>(NullTuning::new);

    // BotUnit 触及外的近战（C5 起触及内的出手 / 侧移 / 举盾由技能直接读档位表和习惯）
    public final float cooldownTarget;
    public final double aimLeadTicks;
    // 将军弩
    public final int volleyCooldown;
    public final double closeEnter, closeExit, rangedApproachBeyond, rangedBackOffWithin, rangedShootWithin;
    /** 齐射误伤习惯（habits.volley）：每兵抽一次的容忍度、弹道两侧算"在险"的距离、不射后横移的 tick 数 */
    public final Dist volleyAllyRisk;
    public final double volleyLineClearance;
    public final int volleyHoldTicks;
    /** docs/NAVIGATION.md §7 */
    public static final boolean SEARCH_CAP = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.perfSearchCap"));

    // 寻路（docs/NAVIGATION.md）
    public final NavParams nav;
    /**
     * 寻路失败记忆（first_principles_1104 S3-1，skills/pursue.json 共用段）：失败边多久到期、同一处失败几次上报到不了、
     * 卡住挖出全败 / 砍网超时后交回寻路多久、被网住先砍网的时限（tick）。读不到用代码默认（S3 通用约定）
     */
    public final int failEdgeTicks, failLimit, webCutTicks;
    /** N4 搭上去名额（docs/design/nav_backoff.md §6，skills/pursue.json 共用段）：同一处最多几名兵同时往上搭、目的地高出几格才算往上搭、没名额的兵多久试一次只走路的路（tick） */
    public final int climbSlots, climbSlotMinRise, climbRetry;
    /** 名额按人数给的比例（ClimbSlotTable.request 的 share）；0 = 固定 climbSlots */
    public final double climbSlotShare;
    /**
     * 直走卡住判据（fix-designs R4-2，DirectStuck）：每 tick 至少的平均水平位移（格）；stuckTicks（NavParams）内水平位移不到 stuckMove × stuckTicks 才算没动。
     * 0.05 沿用原先"离目的地 0.05 内没变小"的步长
     */
    public final double stuckMove;
    /**
     * R2 首领足迹（first_principles_1104「R2 规格」）：每名首领记多少个点、接足迹时最多看几个点、几 tick 找一次接入点（按兵错相）、
     * 两点水平相距多远算跳变（珍珠 / 传送，记断点）
     */
    public final int trailPoints, trailScan, trailEvery;
    public final double trailGap;

    public NullTuning(ContentRegistry reg) {
        ResolvedProfile p = reg.unit(ContentRegistry.NULL, null);
        cooldownTarget = (float) habit(p, "cooldownTarget");
        aimLeadTicks = num(shared(reg, "aim"), "aim", "leadTicks");

        ProfParams bow = shared(reg, "crossbowVolley");
        volleyCooldown = integer(bow, "crossbowVolley", "cooldown");
        closeEnter = num(bow, "crossbowVolley", "closeEnter");
        closeExit = num(bow, "crossbowVolley", "closeExit");
        rangedApproachBeyond = num(bow, "crossbowVolley", "approachBeyond");
        rangedBackOffWithin = num(bow, "crossbowVolley", "backOffWithin");
        rangedShootWithin = num(bow, "crossbowVolley", "shootWithin");
        if (p.habit("volley.allyRisk") == null) throw new IllegalStateException("profile " + p.id + ": missing habit volley.allyRisk");
        volleyAllyRisk = DistJson.parse(p.habit("volley.allyRisk"));
        volleyLineClearance = habit(p, "volley.lineClearance");
        volleyHoldTicks = (int) habit(p, "volley.holdTicks");

        ProfParams nav = shared(reg, "pursue");
        this.nav = new NavParams(integer(nav, "pursue", "nodesPerTick"), integer(nav, "pursue", "minGrant"),
                integer(nav, "pursue", "searchNodes"), integer(nav, "pursue", "marginXZ"), integer(nav, "pursue", "marginY"),
                num(nav, "pursue", "heuristicWeight"), integer(nav, "pursue", "maxFall"), integer(nav, "pursue", "maxFallWater"), integer(nav, "pursue", "riskFall"),
                integer(nav, "pursue", "maxBreakTicks"), num(nav, "pursue", "breakPenalty"), num(nav, "pursue", "placePenalty"),
                num(nav, "pursue", "doorTicks"), integer(nav, "pursue", "directMax"), integer(nav, "pursue", "directEvery"),
                integer(nav, "pursue", "repathEvery"), num(nav, "pursue", "goalMoved"), num(nav, "pursue", "deviation"),
                integer(nav, "pursue", "stuckTicks"), num(nav, "pursue", "progressMin"), integer(nav, "pursue", "giveUpTicks"),
                integer(nav, "pursue", "reservedWait"), SEARCH_CAP ? integer(nav, "pursue", "tickNanos") : 0);
        failEdgeTicks = (int) nav.need("failEdgeTicks");
        failLimit = (int) nav.need("failLimit");
        webCutTicks = (int) nav.need("webCutTicks");
        climbSlots = (int) nav.need("climbSlots");
        climbSlotShare = nav.need("climbSlotShare");
        climbSlotMinRise = (int) nav.need("climbSlotMinRise");
        climbRetry = (int) nav.need("climbRetry");
        stuckMove = nav.need("stuckMove");
        trailPoints = (int) nav.need("trailPoints");
        trailScan = (int) nav.need("trailScan");
        trailEvery = (int) nav.need("trailEvery");
        trailGap = nav.need("trailGap");
    }

    /** 当前注册表的一份（reload 后下一次取就是新的，AG1128 R6） */
    public static NullTuning get() {
        return INSTANCE.get();
    }

    public static NullTuning get(ContentRegistry registry) {
        return INSTANCE.get(registry);
    }

    private static double habit(ResolvedProfile p, String path) {
        double v = p.num(path, Double.NaN);
        if (Double.isNaN(v)) throw new IllegalStateException("profile " + p.id + ": missing habit " + path);
        return v;
    }

    private static ProfParams shared(ContentRegistry reg, String skill) {
        return reg.skill(skill).shared();
    }

    private static double num(ProfParams t, String skill, String key) {
        double v = t.num(key, Double.NaN);
        if (Double.isNaN(v)) throw new IllegalStateException("skills/" + skill + ".json: missing shared." + key);
        return v;
    }

    private static int integer(ProfParams t, String skill, String key) {
        double v = num(t, skill, key);
        if (v != Math.rint(v)) throw new IllegalStateException("skills/" + skill + ".json: shared." + key + " must be an integer");
        return (int) v;
    }
}
