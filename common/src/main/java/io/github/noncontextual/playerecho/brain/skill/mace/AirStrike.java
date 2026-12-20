package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/**
 * 空中出锤段（docs/MACE.md §4.3 MaceSmash），所有锤连招的空中部分共用：风弹跳、珍珠风弹、鞘翅换胸甲之后、滑翔顺路砸。
 * <ul>
 * <li>跟踪：每 tick 申请 Aim（瞄准点 = 看到的碰撞箱上最近点，档 3 加外推）；档 ≥ 2 空中按 W 朝目标靠（原版空中加速度）。</li>
 * <li>出手：下落中、摔落距离 &gt; max(1.5, 习惯 mace.minFall)、目标在触及内且准星在它身上、准星下不是自己人、本段下落还没出过手。
 *     每段下落只点一次（反面 A5）；被仲裁拒绝 / 执行时丢弃才重点。</li>
 * <li>切锤：习惯 mace.swapLead——常拿锤 / 离地后第 swapDelay tick 切 / 出手那一 tick 才切；同 tick 切锤出手的概率按 quickSwap 档，
 *     不同 tick 时先切、隔 quickSwap.delay tick 再出手。</li>
 * <li>命中时换锤：身上有两把锤（破甲锤在快捷栏或背包主区）、quickSwap ≥ 2、习惯 attrSwap.use 抽中时，切到另一把实际物品；
 *     破甲锤只在背包主区时本段先取物（Fetch，inv.fetchTicks）上快捷栏再切（R6-7）。
 *     附魔在命中时解析，不继承上一把的附魔，也不假定未知敌人的护甲。</li>
 * <li>斧破盾接锤（§4.4 StunSlam，0.9.4 F8）：做不做与斧 → 锤间隔 g 由 {@link StunSlam} 定（档表 skills/stunSlam.json）；看见对手举盾满 axeBreak.judge tick、
 *     在盾那一侧、第 g tick 仍在空中且够得着：斧左键 → 下一 tick 切锤 → 第 g tick 锤左键（完全体 g = 1）。快捷栏有长矛且会 reachSwap（§4.10）时斧击前一 tick 先拿长矛，斧击的准星按长矛射程（4.5 格）。斧打空 = 本段不再出手。</li>
 * <li>风爆连砸（§4.3.4）：打中后被弹起，新的一段下落；每次按习惯 chain.use 决定是否接着砸，否则交还调用方（落地保护）。</li>
 * <li>出手方式（每兵 strike.style，作者 10-27「有的人会连点增加命中率」）：timed = 每段下落准星在目标上点一下（打空即结束本段）；
 *     spam = 下落进入目标 5 格内后按自己的点击间隔 strike.spamGap 连点，准星不在目标上也点，打中为止。原版客户端松开左键就清掉
 *     打空的 10 tick 攻击锁（BotInput 同样），所以连点的上限是人的点击频率，不是每 tick 一发。</li>
 * </ul>
 */
public final class AirStrike {
    public static final int UNSEEN_LIMIT = 40;

    public enum Result { RUNNING, LANDED, GIVE_UP, ESCAPE }

    static final int LAND_TICKS = 3, AIR_LIMIT = 160;

    private final TierTable tiers;
    // 本次抽好的参数
    private int smashTier, swapTier, axeTier, swapDelay, stunGap, stunJudge;
    private String swapLead;
    private double minFall, minHp;
    private double chainProbability, stunStandoff;
    private boolean attrSwap, reachSwap;
    /** 换属性这段切向破甲锤（开始时没拿着它）；false = 拿着破甲锤，切回主锤。格号每 tick 按快照解析（取物后破甲锤换了格） */
    private boolean attrToBreach;
    /** 本段取破甲锤的那笔（R6-7）；tried = 本段已交过一次，没做成就这段只用主锤 */
    private io.github.noncontextual.playerecho.brain.control.Fetch attrFetch;
    private boolean attrFetchTried;
    /** 这次腾空下落手上拿的来源武器（AC-SF-5：长矛 / 剑 / 斧，−1 = 一直拿锤）；spearAt = 这一段从哪个 tick 起切过去 */
    private int fallHold = -1;
    private long spearAt = Long.MAX_VALUE;
    /** 这一段下落切锤的离地高度上限 h_ep（AC-SF-4，每段抽一次；不拿来源武器时 NaN） */
    private double swapHeight = Double.NaN;
    /** AC-SF-4 兜底②的概率（档表 maceSmash.swapLeaveP） */
    private double swapLeaveP;
    private boolean lowHpEscaped;
    private boolean stunUse, spam, afterGlide;
    private int spamGap;
    private long lastClickAt = Long.MIN_VALUE / 2;
    private ProfParams swapP;
    // 运行状态
    private long holdUntil, landedAt = -1, pendingClickAt = Long.MIN_VALUE, swapReadyAt = Long.MIN_VALUE, stunAt;
    private int airTicks, deniedMark, pendingSlot = -1, segments, hits, clicks, stunPhase;
    private int unseenTicks;
    private boolean clickedSeg, hitSeg, missSeg, rising, preSpear, bounced, bounceSeg, stunArmed;
    private int retryGap, chosenId = -1;
    private long lastMissAt = Long.MIN_VALUE / 2;
    private long lastHit = Long.MIN_VALUE;

    public AirStrike(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 开始一次空中段；holdUntil = 最早能出锤的 tick（鞘翅换胸甲后 T + g，§4.5.3 swap） */
    public void begin(SkillContext c, long holdUntil) {
        begin(c, holdUntil, false);
    }

    /** holdMace：不按 swapLead，从下一 tick 起就拿锤（鞘翅换胸甲后：T 换胸甲、T + 1 切锤、T + g 出锤，作者的节奏） */
    public void begin(SkillContext c, long holdUntil, boolean holdMace) {
        begin(c,holdUntil,holdMace,false);
    }

    public void begin(SkillContext c,long holdUntil,boolean holdMace,boolean firedFirework) {
        lunge.reset();
        riptide = false;
        HabitView h = c.habit;
        var rng = c.rng;
        smashTier = MaceKit.tier(h, "maceSmash");
        swapTier = MaceKit.tier(h, "quickSwap");
        axeTier = MaceKit.tier(h, "axeBreak");
        swapP = MaceKit.params(tiers, h, "quickSwap");
        ProfParams axeP = MaceKit.params(tiers, h, "axeBreak");
        swapLead = holdMace ? "alwaysHeld" : h.str("mace.swapLead", "afterJump");
        // 档 3 鞘翅换胸甲后不先拿锤（AC-CRIT-3）：右键换甲后手上是换下来的鞘翅（非武器，攻击速度 4、5 tick 满蓄力），出手那一 tick 同 tick 切锤，
        // 原版按鞘翅的蓄力判暴击；先拿锤要约 33 tick 才过 0.9，换甲到出手只有几 tick（ac_bench_1 实测锤 0.02–0.26）
        if (holdMace && smashTier >= 3 && swapTier >= 2 && AirSmash.PERFECT_CRIT) swapLead = "atStrike";
        afterGlide = holdMace;
        swapDelay = (int) h.required("mace.swapDelay");
        // 鞘翅换甲后：滑翔里 vy > −0.5 时原版把摔落距离压到 1，换甲后只要过了重锤加成的 1.5 格就出手（作者切甲 → smash 下落中位 2.5 格）
        minFall = holdMace ? Ballistics.SMASH_MIN_FALL + 0.01 : Math.max(Ballistics.SMASH_MIN_FALL + 0.01, h.num("mace.minFall", 3));
        swapLeaveP = swapLeaveP(h, tiers);
        minHp = h.required("windJump.minHp");
        chainProbability = chainChance(h.required("chain.use"), smashTier);
        retryGap = MaceKit.retryGap(h);
        stunStandoff = h.required("stun.standoff");
        boolean elytraChain=firedFirework && MaceKit.tier(h,"glide")>=3 && MaceKit.tier(h,"firework")>=3
                && swapTier>=3 && axeTier>=3 && h.required("elytraStun.use")>0 && rng.nextDouble()<h.required("elytraStun.use");
        // 这次下落做不做斧破盾接锤：唯一判断处 StunSlam（0.9.4 F8，档表 skills/stunSlam.json + 每兵 stunSlam.use；没长矛按档打折）
        double stunP = StunSlam.decide(h, c.snap.mace.spear >= 0);
        stunUse = (!holdMace || elytraChain) && rng.nextDouble() < stunP;
        // 会破盾的档 3 不抽：他朝我举着盾，锤砸上去没有伤害（出不出斧看 stun 里的那几条）；完全体换完甲也破
        boolean perfect = io.github.noncontextual.playerecho.brain.data.Perfect.on(h);
        if (stunP > 0 && Math.min(swapTier, axeTier) >= 3 && (!holdMace || elytraChain || perfect)) stunUse = true;
        MaceView m = c.snap.mace;
        // 可行 = 破甲锤在身上（hotbar_v2 §1）：只在背包主区的用时再取（R6-7）
        densityHighFall = h.required("densityHighFall.use") > 0;
        attrSwap = m.mace >= 0 && (m.maceBreach >= 0 || m.maceBreachInv >= 0) && swapTier >= 2 && rng.nextDouble()<h.num("attrSwap.use",.4);
        attrToBreach = !MaceKit.holding(c.snap,m.maceBreach);
        attrFetch = null;
        attrFetchTried = false;
        // 快捷栏有长矛就默认走长矛射程切斧破盾（作者 10-27：平地斧破盾人也难，有矛时这条是主路；平斧破盾留作低权重的另一条）
        reachSwap = m.spear >= 0 && m.axe >= 0 && m.mace >= 0 && swapTier >= 2 && axeTier >= 2
                && (rng.nextDouble() < reachSwapUse(h) || perfect || reachSwapUse(h) > 0 && Math.min(swapTier, axeTier) >= 3);
        // 出斧时由 StunSlam.gap 重定；这里照旧抽一次只为保持本段随机流的消耗（后面各项的抽值不变）
        stunGap = Math.max(1, MaceKit.drawInt(axeP, "axeBreak.g", rng, 3));
        stunJudge = Math.max(0, MaceKit.drawInt(axeP, "axeBreak.judge", rng, 5));
        spam = "spam".equals(h.str("strike.style", "timed"));
        spamGap = Math.max(2, (int) Math.round(h.required("strike.spamGap")));
        lastClickAt = Long.MIN_VALUE / 2;
        this.holdUntil = holdUntil;
        landedAt = -1;
        pendingClickAt = swapReadyAt = Long.MIN_VALUE;
        lastHit = Long.MIN_VALUE;
        airTicks = segments = hits = clicks = stunPhase = 0;
        unseenTicks = 0;
        pendingSlot = -1;
        clickedSeg = hitSeg = missSeg = rising = preSpear = bounced = bounceSeg = false;
        chosenId = -1;
        lastMissAt = Long.MIN_VALUE / 2;
        lowHpEscaped = false;
        // 抽签放在最后、只剩锤时不抽：原有各项的随机流不变
        int drawnHold = chooseFallHold(m, swapTier, holdMace, h, rng);
        fallHold = perfectHold(drawnHold, m, smashTier, swapTier, holdMace);
        convertedHold = drawnHold < 0 && fallHold >= 0;
        lastSpear = m.spear;
        if (fallHold >= 0) {
            spearAt = c.snap.tick + firstSwap(smashTier, spearDelay(h, "burst", 3, 5, rng));
            swapHeight = drawSwapHeight(h, tiers, rng);
        } else {
            spearAt = Long.MAX_VALUE;
            swapHeight = Double.NaN;
        }
    }

    /**
     * 风爆弹起后接着砸的概率（作者砸后续接 26/34，约 36% 的砸来自连砸）：档 3 = 完全体，弹起就接（显式 chain.use = 0 = 不会这招）；
     * 档 2 照习惯，档 1 减半、档 0 四分之一
     */
    static double chainChance(double use, int tier) {
        if (use <= 0) return 0;
        return tier >= 3 ? 1 : use * (tier == 2 ? 1 : tier == 1 ? 0.5 : 0.25);
    }

    /** WeightedChoice 的四项（AC-SF-5） */
    static final String[] HOLD = {"spear", "sword", "axe", "mace"};
    static final double[] HOLD_BASE = {0.25, 0.25, 0.25, 0.25};

    /**
     * 这段下落手上拿什么（AC-SF-1 / AC-SF-5）：{长矛, 剑, 斧, 锤}，基础权重 spearFall.hold.*（作者可改）。
     * 长矛要快捷栏有矛和锤、quickSwap ≥ 2（同 tick 切格 + 左键，否则是长矛刺击），剑 / 斧要有该武器和锤、quickSwap ≥ 1；鞘翅换甲后的段只剩锤。
     * 每兵习惯（作者 10-29「一个士兵使用的秒切锤武器最好比较固定，但是整体分散分布」）：主武器 = 基础权重累积分布上 spearFall.mainU 处的那项，
     * 主武器可用时按 spearFall.loyalty 用它，否则在其余可用项里按基础权重抽；主武器不可用时在可用项里按基础权重抽（去掉再归一）。
     * 没有这两条习惯（未经 GaitDraw 的档案）时按基础权重逐段抽。只剩锤时不抽签。返回来源武器的快捷栏格，−1 = 拿锤
     */
    public static int chooseFallHold(MaceView m, int swapTier, boolean holdMace, HabitView h, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        int[] slot = {m.spear, m.sword, m.axe, m.mace};
        boolean src = m.mace >= 0 && !holdMace;
        boolean[] ok = {src && m.spear >= 0 && swapTier >= 2, src && m.sword >= 0 && swapTier >= 1, src && m.axe >= 0 && swapTier >= 1, true};
        double[] w = holdWeights(h);
        boolean any = false;
        for (int i = 0; i < 3; i++) if (ok[i] && w[i] > 0) any = true;
        if (!any) return -1;
        int i;
        int main = mainHold(h, w);
        if (main >= 0 && ok[main] && w[main] > 0) {
            boolean[] rest = ok.clone();
            rest[main] = false;
            i = rng.nextDouble() < h.num("spearFall.loyalty", 1) ? main : io.github.noncontextual.playerecho.brain.core.WeightedChoice.pick(w, rest, rng);
            if (i < 0) i = main;
        } else {
            i = io.github.noncontextual.playerecho.brain.core.WeightedChoice.pick(w, ok, rng);
        }
        return i < 0 || i == 3 ? -1 : slot[i];
    }

    static double[] holdWeights(HabitView h) {
        double[] w = new double[4];
        for (int i = 0; i < 4; i++) w[i] = Math.max(0, h.num("spearFall.hold." + HOLD[i], HOLD_BASE[i]));
        return w;
    }

    /** 这名兵的主秒切武器（下标进 HOLD）：基础权重累积分布上 spearFall.mainU 处；没有这条习惯返回 −1 */
    public static int mainHold(HabitView h, double[] w) {
        double u = h.num("spearFall.mainU", Double.NaN);
        if (Double.isNaN(u) || Double.isNaN(h.num("spearFall.loyalty", Double.NaN))) return -1;
        double sum = 0;
        for (double x : w) sum += x;
        if (sum <= 0) return -1;
        double acc = 0;
        int last = -1;
        for (int i = 0; i < w.length; i++) {
            if (w[i] <= 0) continue;
            acc += w[i] / sum;
            last = i;
            if (u < acc) return i;
        }
        return last;
    }

    /**
     * 这一段切锤的离地高度上限 h_ep（AC-SF-4）：LogNormal(spearFall.heightMedian × 每兵 spearFall.heightHabit × 档倍数, 档 σ)，
     * 档按 maceSmash（skills/mace.json maceSmash.swapHeightMul / swapHeightSigma：档 2 = 作者分布，档 3 收窄，档 1 / 0 高而散）
     */
    static double drawSwapHeight(HabitView h, TierTable tiers, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        ProfParams p = MaceKit.params(tiers, h, "maceSmash");
        double median = h.required("spearFall.heightMedian") * h.required("spearFall.heightHabit") * p.need("maceSmash.swapHeightMul");
        return new io.github.noncontextual.playerecho.brain.core.Dist.LogNormal(median, p.need("maceSmash.swapHeightSigma")).sample(rng);
    }

    /** 切长矛的延迟：每段按 U{spearFall.<kind>.lo .. hi} 抽（风弹段 burst 3–5、弹起段 bounce 6–9，作者 p10–p90） */
    static int spearDelay(HabitView h, String kind, int lo, int hi, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        int a = (int) h.num("spearFall." + kind + ".lo", lo), b = Math.max(a, (int) h.num("spearFall." + kind + ".hi", hi));
        return a + (int) Math.floor(rng.nextDouble() * (b - a + 1));
    }

    /**
     * 档 3（maceSmash）完美体：起跳 / 弹起后下一 tick 就切到来源武器（AC-CRIT-3）。来源武器的蓄力从切过去那一 tick 起算（长矛满冷却约 23 tick），
     * 切得越早出锤时越可能已过暴击线 0.9；作者的 3–5 / 6–9 tick 是档 2 的口径。照样抽一次（随机数流不变）
     */
    static int firstSwap(int smashTier, int drawn) {
        return smashTier >= 3 && AirSmash.PERFECT_CRIT ? 0 : drawn;
    }

    /**
     * 档 3（maceSmash）下落段不疾跑（AC-CRIT-3）：原版暴击要求出手时服务端不在疾跑；风弹助跑 / 空中修落点带着的疾跑在空中不会自己停。
     * 下落（vy &lt; 0）后空中 WASD 不再按疾跑（空中加速度 0.026 → 0.02，差 0.006 格 / tick²），还在疾跑就先松一 tick W
     */
    static boolean critFall(int smashTier, Snapshot.SelfView me) {
        return AirSmash.PERFECT_CRIT && AirSmash.CRIT_SPRINT_ON && smashTier >= 3 && me.vel.y() < 0;
    }

    /**
     * 档 3 持来源武器（剑 / 斧 / 长矛，fallHold）下落（AC-SF-8）：照常按疾跑修落点，只在按惯性 3 tick 内会碰到人时松 W（停疾跑下一 tick 起生效，出手时不在疾跑）；
     * 一直拿锤的下落照 critFall 原条件
     */
    static boolean releaseSprint(int smashTier, Snapshot.SelfView me, boolean sourceHeld, java.util.function.BooleanSupplier contactSoon) {
        return critFall(smashTier, me) && (!sourceHeld || contactSoon.getAsBoolean());
    }

    /**
     * 档 3（maceSmash）不一直拿锤下落（AC-CRIT-3）：扔风弹那一下切过风弹格，锤的蓄力从切回来才起算，满冷却约 33 tick，风弹跳的空中段一般 25–30 tick，
     * 到不了暴击线 0.9；同 tick 切锤时原版按来源武器的蓄力算，剑 12.5 / 斧 20 / 长矛约 23 tick 满。抽到"拿锤"时换成快捷栏里蓄力最快的那件
     * （剑 → 斧 → 长矛）。不额外消耗随机数；习惯权重 spearFall.hold.* 不变，档 0–2 照旧
     */
    static int perfectHold(int drawn, MaceView m, int smashTier, int swapTier, boolean holdMace) {
        // 快切档 < 2 时切锤和左键不同 tick（SWAP_ONLY），出手时读的是锤自己刚切上来的蓄力，换手没有用，照原样
        if (drawn >= 0 || smashTier < 3 || swapTier < 2 || m.mace < 0 || !AirSmash.PERFECT_CRIT) return drawn;
        // 鞘翅换甲后（holdMace）：换下来的鞘翅就在快捷栏，非武器 5 tick 满蓄力；砸中弹起后切回它，下一次同 tick 切锤仍是暴击（锤要 33 tick）
        if (holdMace) return m.elytraHotbar >= 0 && swapTier >= 2 ? m.elytraHotbar : drawn;
        if (m.sword >= 0) return m.sword;
        if (m.axe >= 0) return m.axe;
        if (m.spear >= 0) return m.spear;
        return drawn;
    }

    /** 这段下落拿长矛（GameTest / 单元） */
    public boolean spearFall() {
        return fallHold >= 0 && fallHold == lastSpear;
    }

    private int lastSpear = -1;

    /** 这一段的切锤高度上限（AC-SF-4）；不拿来源武器、或这段已砸中时 NaN（AirSmash 不设高度门） */
    /** AC-SF-4 兜底②：目标下一 tick 就出准星时提前切锤的概率，按 tier.maceSmash 查档表 maceSmash.swapLeaveP */
    static double swapLeaveP(HabitView h, TierTable tiers) {
        return MaceKit.params(tiers, h, "maceSmash").need("maceSmash.swapLeaveP");
    }

    /** 切锤同 tick 出手的概率（长矛 / 剑 / 斧 → 锤，档表 quickSwap.maceSameTick：档 2 = 作者 36 / 37，档 3 = 完美体 1.0） */
    public static double maceSameTick(HabitView h, TierTable tiers) {
        return MaceKit.params(tiers, h, "quickSwap").need("quickSwap.maceSameTick");
    }

    public double swapLeaveP() {
        return swapLeaveP;
    }

    public double swapHeight() {
        // perfectHold 换来的来源武器（抽到"拿锤"、档 3 换成剑 / 斧 / 长矛 / 鞘翅）不加切锤高度门：抽到拿锤的兵本来够得着就砸，
        // 换手只为蓄力（暴击），不改出手时机（AC-BENCH-1：加了高度门后 smash 97 → 72，n = 3 场）
        return fallHold >= 0 && !hitSeg && !afterGlide && !convertedHold ? swapHeight : Double.NaN;
    }

    private boolean convertedHold;

    /** 有矛时长矛切斧的使用率：习惯 reachSwap.use 抬到 ≥ 0.85；显式设 0 = 不用 */
    static double reachSwapUse(HabitView h) {
        double u = h.num("reachSwap.use", 0.9);
        return u <= 0 ? 0 : Math.max(0.85, u);
    }

    public int hits() {
        return hits;
    }

    public int clicks() {
        return clicks;
    }
    public boolean stunPlanned(){return stunUse;}

    /** 上一次打中的 tick（没有为 Long.MIN_VALUE） */
    public long lastHit() {
        return lastHit;
    }

    /** 打中后刚被弹起（风爆），调用方可据此改走鞘翅再起飞（§4.5.3 redive）；读一次清零 */
    public boolean takeBounce() {
        boolean b = bounced;
        bounced = false;
        return b;
    }

    /**
     * 砸谁（作者 10-27「砸下面碰得到的任何敌人」）：不锁死选择器的目标，每 tick 在目标和 MaceView.others（看得见的敌人）里
     * 按"照现在这样落下去（加上空中 WASD 能补的）碰不碰得到"挑：预计差得少、准星偏得少、没举盾的优先，上一 tick 选的略加分（不来回跳）。
     * 本次落点只影响俯冲动作，其他技能仍看到选择器的目标。
     */
    public Result tick(SkillRun r, SkillContext c, IntentSink out) {
        return run(r, c, out, choose(c.snap));
    }

    /**
     * 档 3 弹起后（AC-BOUNCE-1，作者 10-29「风爆弹起来以后第二段经常没反应过来没砸到人。理想情况我是能砸到的」）：照现在的弹起轨迹加空中 WASD，
     * 看得见 / 记得的敌人里没有一个落得到（contactMiss &gt; 0.5 格），这一段改穿鞘翅滑过去（作者 20:29 砸后连段）
     */
    public boolean bounceNeedsGlide(Snapshot s) {
        if (smashTier < 3) return false;
        boolean any = false;
        java.util.List<Snapshot.EnemyView> all = new java.util.ArrayList<>(s.mace.others);
        if (s.target() != null) all.add(s.target());
        for (Snapshot.EnemyView e : all) {
            any = true;
            if (contactMiss(s, e) <= 0.5) return false;
        }
        return any;
    }

    /**
     * WIND1218：档 3 照现在的轨迹落下去，落到 e 身高附近时空中 WASD 够不够补上水平差。只看下落段：上升时人就在脚边不算落得到
     */
    static boolean dropsOnto(Snapshot s, Snapshot.EnemyView e) {
        return dropMiss(s, e) <= DROP_MISS;
    }

    /** 就这样落下去砸得到人：目标，或落点上的别的敌人 */
    static boolean dropsOntoAny(Snapshot s) {
        return s.target() != null && dropsOnto(s, s.target()) || s.mace.others.stream().anyMatch(e -> e.located() && dropsOnto(s, e));
    }

    /** 落到 e 身高附近时，空中 WASD 用满以后水平还差多少 */
    static double dropMiss(Snapshot s, Snapshot.EnemyView e) {
        Vec3 p = s.self.pos, v = s.self.vel;
        for (int k = 0; k <= 45; k++) {
            Vec3 at = MaceKit.ahead(s, e, MaceKit.horizon(s, k + Math.max(0, e.viewDelay)));
            if (v.y() < 0 && p.y() <= at.y() + DROP_REACH)
                return Vec3.horizontalDistance(p, at) - Ballistics.airSteer(k, true) - AirLunge.reach(s, k);
            p = p.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
        }
        return Double.POSITIVE_INFINITY;
    }

    /** 落到高出对手脚底这么多时够得着他；水平还差这么多也够得着（触及 3 格，留余量） */
    private static final double DROP_REACH = 3, DROP_MISS = 1.5;

    /** 这一 tick 砸的是谁（GameTest / 日志）；没选过为 −1 */
    public int chosen() {
        return chosenId;
    }

    private Snapshot.EnemyView choose(Snapshot s) {
        Snapshot.EnemyView sel = s.target();
        // 档 3（AC-RNS-2 / AC-BOUNCE-1）：记得的人也在候选里（弹起后目标被打飞 / 死掉、视野里暂时没人时照样挑下一个往他身上落）
        boolean memory = smashTier >= 3 && s.predictTier >= 3;
        if (s.self.onGround || s.mace.others.stream().noneMatch(e -> e.visible || memory)) {
            chosenId = sel == null ? -1 : sel.id;
            return sel;
        }
        Snapshot.EnemyView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        java.util.List<Snapshot.EnemyView> all = new java.util.ArrayList<>(s.mace.others.size() + 1);
        if (sel != null && (sel.visible || memory)) all.add(sel);
        for (Snapshot.EnemyView e : s.mace.others) if (e.visible || memory) all.add(e);
        for (Snapshot.EnemyView e : all) {
            double miss = contactMiss(s, e);
            if (miss > 4) continue;
            Vec3 d = e.nearestPoint(s.self.eye, 0).sub(s.self.eye);
            double off = MaceKit.aimError(s, Ballistics.yawTo(d.x(), d.z()), Ballistics.pitchTo(d.x(), d.y(), d.z()));
            double score = -miss - off / 30 - (e.raising ? 1 : 0) + (e.id == chosenId ? 0.5 : 0) + (e.inReach ? 0.5 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        if (best == null) best = sel;
        chosenId = best == null ? -1 : best.id;
        return best;
    }

    /** 这一刻每个人落不落得到：惯性下落差多少 / 加上突进差多少、他的速度（日志） */
    public String fallTrace(Snapshot s) {
        StringBuilder b = new StringBuilder("chosen " + chosenId);
        java.util.List<Snapshot.EnemyView> all = new java.util.ArrayList<>(s.mace.others);
        if (s.target() != null) all.add(0, s.target());
        for (Snapshot.EnemyView e : all)
            b.append(String.format(java.util.Locale.ROOT, " [%d seen=%b known=%b contact=%.1f lunge=%.1f v=%.2f]", e.id, e.visible, e.located(), contactMiss(s, e), dropMiss(s, e), e.lead().horizontalLength()));
        return b.toString();
    }

    /** 按惯性下落到落地，眼睛到 e 碰撞箱的最近距离超出触及多少（减去空中 WASD 能补的水平位移，档 ≥ 2 全量、档 1 一半） */
    private double contactMiss(Snapshot s, Snapshot.EnemyView e) {
        Vec3 p = s.self.pos, v = s.self.vel;
        double best = Double.POSITIVE_INFINITY;
        double eyeH = Math.max(0.5, e.eye.y() - e.pos.y());
        for (int k = 0; k <= 30; k++) {
            Vec3 at = MaceKit.ahead(s, e, MaceKit.horizon(s, k + Math.max(0, e.viewDelay)));
            double steer = smashTier >= 2 ? Ballistics.airSteer(k, true) : smashTier == 1 ? 0.5 * Ballistics.airSteer(k, false) : 0;
            double hx = Math.max(0, Math.abs(p.x() - at.x()) - 0.3), hz = Math.max(0, Math.abs(p.z() - at.z()) - 0.3);
            double hd = Math.max(0, Math.hypot(hx, hz) - steer);
            double ey = p.y() + Ballistics.EYE;
            double dy = ey < at.y() ? at.y() - ey : Math.max(0, ey - (at.y() + eyeH / 0.9));
            best = Math.min(best, Math.sqrt(hd * hd + dy * dy) - 3);
            double h = s.mace.height(p.y());
            if (k > 0 && (!Double.isNaN(h) && h <= 0 || p.y() < at.y() - 2)) break;
            p = p.add(v);
            v = new Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
        }
        return Math.max(0, best);
    }

    private final AirLunge lunge = new AirLunge();

    /** 这次下落里戳了几下（日志 / GameTest） */
    int lunges() {
        return lunge.count();
    }

    String lungeTrace() {
        return lunge.takeTrace();
    }

    private boolean lungeAcross(SkillRun r, SkillContext c, IntentSink out, Snapshot.EnemyView t) {
        if (t == null) return false;
        Snapshot s = c.snap;
        double above = s.self.pos.y() - t.pos.y();
        if (smashTier < 3 || afterGlide || hitSeg || stunPhase != 0 || t.inReach || above < DROP_REACH) return false;
        // 突过去也落不到他、脚下却有别人砸得到：不突
        if (!dropsOnto(s, t) && s.mace.others.stream().anyMatch(e -> e.id != t.id && e.located() && contactMiss(s, e) <= 0)) return false;
        int k = Math.min(45, Ballistics.ticksToLand(above - DROP_REACH, s.self.vel.y()));
        Vec3 at = MaceKit.ahead(s, t, Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + k);
        double drift = Ballistics.airDrift(k);
        return lunge.tick(r, c, out, at.x() - s.self.pos.x() - s.self.vel.x() * drift, at.z() - s.self.pos.z() - s.self.vel.z() * drift, k);
    }

    private Result run(SkillRun r, SkillContext c, IntentSink out, Snapshot.EnemyView t) {
        Snapshot s = c.snap;
        Snapshot.SelfView me = s.self;
        MaceView m = s.mace;
        if (lungeAcross(r, c, out, t)) return Result.RUNNING;
        long now = s.tick;
        confirm(r, s, t, now);
        if (me.onGround || me.inWater) {
            if (landedAt < 0) landedAt = now;
            MaceKit.keys(r, out, 0, 0, false, false);
            return now - landedAt >= LAND_TICKS ? Result.LANDED : Result.RUNNING;
        }
        if (++airTicks > AIR_LIMIT) return Result.GIVE_UP;
        double vy = me.vel.y();
        // 俯冲未命中后越过地形边缘，仍从首次触地计时。重新上升才算另一段。
        if (!afterGlide || hitSeg || vy > 0) landedAt = -1;
        if (vy > 0.05) {
            if (!rising && hitSeg) {
                // 风爆弹起：新的一段下落（§4.3.4）。弹起这段一直瞄着、拿锤、按 WASD 把身体落到人头上，不做"够不着"判断
                segments++;
                bounced = true;
                bounceSeg = true;
                afterGlide = false;
                clickedSeg = hitSeg = missSeg = false;
                lastMissAt = Long.MIN_VALUE / 2;
                stunPhase = 0;
                preSpear = false;
                rising = true;
                // 残血：用弹起的高度逃（作者 10-27：鞘翅滑走或珍珠，路上吃），交给调用方；它没东西可逃时转落地保护（AC-CHAIN-1，原来接着砸）
                if (me.hp + me.absorption < minHp) {
                    lowHpEscaped = true;
                    return Result.ESCAPE;
                }
                if (c.rng.nextDouble() >= chainProbability) return Result.GIVE_UP;
                // 档 3（AC-BOUNCE-1）：每次弹起是新的一段，空中时长上限从这里重新算（连砸 4 次以上原来会撞 AIR_LIMIT 放弃）
                if (smashTier >= 3) airTicks = 0;
                if (fallHold >= 0) {
                    spearAt = now + firstSwap(smashTier, spearDelay(c.habit, "bounce", 6, 9, c.rng));
                    swapHeight = drawSwapHeight(c.habit, tiers, c.rng);
                }
            }
            rising = true;
        } else if (vy < 0) {
            rising = false;
        }
        // 连砸中途血掉到门槛以下（挨了打）：同弹起时的残血，交空中逃生 / 落地保护（AC-CHAIN-1；作者 11.4 → 2.6 不脱离是失误）
        if (segments > 0 && !lowHpEscaped && me.hp + me.absorption < minHp) {
            lowHpEscaped = true;
            return Result.ESCAPE;
        }
        if (t == null) return Result.GIVE_UP;
        unseenTicks = t.visible ? 0 : unseenTicks + 1;
        if (unseenTicks > UNSEEN_LIMIT) return Result.GIVE_UP;
        if (stunPhase == 3) return Result.GIVE_UP;
        // Reach the near face first so the axe gets its full range window before the follow-up.
        // 下落时预瞄进触及那一刻的方向（档 ≥ 2 连目标速度一起外推；档 1 只推自己；档 0 照常跟当前位置）
        // 鞘翅换甲之后已经在俯冲线上瞄着目标，照常跟踪
        // 档 ≥ 1 快到顶点就开始预瞄（vy < 0.25，转头要几 tick），预瞄看 20 tick 内第一次进触及的方向
        var aim = vy < 0.25 && smashTier >= 1 ? MaceKit.preAim(s, t, smashTier >= 2) : MaceKit.track(s, t, smashTier >= 3 ? 1.5 : 0);
        MaceKit.look(r, out, aim);
        // 落点预测：自己落到目标高度要 k tick；目标按看到的速度外推 k tick（档 3 全量、档 2 一半），自己按空气阻力 0.91 惯性飘
        double above = me.pos.y() - t.pos.y();
        int k = above > 0 && vy < 0.5 ? Math.min(30, Ballistics.ticksToLand(above, vy)) : 8;
        double drift = Ballistics.airDrift(k);
        // 档 3 预判（AC-PRED-1）：看到的那一帧之后 viewDelay − CLIENT_LAG + k tick，腾空的目标按空中阻力 / 重力推
        var landAt = smashTier >= 3 && s.predictTier >= 3 ? MaceKit.ahead(s, t, Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + k)
                : t.pos.add(t.lead().scale(k * (smashTier >= 3 ? 1 : 0.5)));
        if (smashTier >= 2) {
            var frontOffset = stunUse && t.raising ? Ballistics.direction(t.headYaw, 0).scale(stunStandoff)
                    : io.github.noncontextual.playerecho.brain.core.Vec3.ZERO;
            // 鞘翅换甲后水平速度大，按 8 tick 的惯性刹（原写法，AC-P2-25 的标定）；风弹 / 珍珠下落按落点预测
            var aimAt = afterGlide ? t.pos : cluster(s, landAt);
            double brake = afterGlide ? 8 : drift;
            double dx = aimAt.x() + frontOffset.x() - me.pos.x() - me.vel.x() * brake;
            double dz = aimAt.z() + frontOffset.z() - me.pos.z() - me.vel.z() * brake;
            // 档 3 下落段要停疾跑：客户端只有松开 W 才停（shouldStopSprinting 不看疾跑键），这一 tick 松开，下一 tick 起不带疾跑照常修落点
            boolean release = releaseSprint(smashTier, me, fallHold >= 0 && !hitSeg, () -> MaceKit.contact(s, t, 1, 3, 2.9, e -> true) != null);
            if (release && me.sprinting) MaceKit.keys(r, out, 0, 0, false, false);
            else steer(r, out, me, dx, dz, 0.25, !release);
        } else if (smashTier == 1 && t.visible && vy < 0) {
            // 档 1：开始下落了才修，只朝看到的位置（不外推、不算惯性），粗
            steer(r, out, me, t.pos.x() - me.pos.x(), t.pos.z() - me.pos.z(), 0.8, false);
        } else {
            MaceKit.keys(r, out, 0, 0, false, false);
        }
        boolean falling = vy < 0 && me.fallDistance > minFall && now >= holdUntil;
        // 这段下落注定够不着（按惯性与看到的目标速度推到落地，最近也离触及 3 格以上，算上空中 WASD 能补的距离）：
        // 交给调用方的落地保护，不硬吃摔落
        if (!afterGlide && !bounceSeg && !clickedSeg && !hitSeg && vy < -0.3 && airTicks > 3 && t.dist > 6 && hopeless(s, t)) return Result.GIVE_UP;
        // 出锤的左键由常驻的 AirSmash 反射发（mace063 S2：不受这里的阶段影响）；这里只管斧破盾两拍、预瞄、空中 WASD、平时拿什么
        if (stun(r, c, out, falling, t)) return Result.RUNNING;
        // 不出手的 tick：按习惯拿锤（常拿 / 离地后 swapDelay tick）；属性切换 / 快切的兵拿着另一件，等反射同 tick 切锤
        // 换属性要切向的破甲锤只在背包主区（R6-7，作者 11-06「要用时当场拿 1 tick（含战斗中）」，空中同样）：先取上快捷栏，这一 tick 不切格
        if (attrSwap && attrToBreach && !hitSeg && fetchBreach(r, c, out)) return Result.RUNNING;
        int want = "alwaysHeld".equals(swapLead) || "afterJump".equals(swapLead) && airTicks >= swapDelay ? m.mace : -1;
        if(attrSwap && !hitSeg)want=attrToBreach?m.mace:m.maceBreach;
        // 持来源武器下落（AC-SF-1 / AC-SF-5）：延迟到了切过去并一直拿着，出手那一 tick 由 AirSmash 同捆切锤；延迟之前手上的东西不动（风弹 / 刚砸完的锤）
        if (fallHold >= 0 && !hitSeg) want = now >= spearAt ? fallHold : -1;
        if (want >= 0 && !MaceKit.holding(s, want) && stunPhase == 0) MaceKit.select(r, out, want);
        return Result.RUNNING;
    }

    /** 惯性下落到落地之前，眼睛到目标碰撞箱的最近距离是否远超触及（空中 WASD 档 ≥ 2 才算能补的位移） */
    private boolean hopeless(Snapshot s, Snapshot.EnemyView t) {
        MaceView m = s.mace;
        var p = s.self.pos;
        var v = s.self.vel;
        double best = Double.POSITIVE_INFINITY;
        int k = 1;
        for (; k <= 40; k++) {
            p = p.add(v);
            v = new io.github.noncontextual.playerecho.brain.core.Vec3(v.x() * 0.91, Ballistics.nextFallVy(v.y()), v.z() * 0.91);
            // 目标只外推 10 tick：走位的人会变向，推太远会把还够得着的一跳误判成落空
            var at = MaceKit.ahead(s, t, MaceKit.horizon(s, k));
            double dx = Math.max(0, Math.abs(p.x() - at.x()) - 0.3), dz = Math.max(0, Math.abs(p.z() - at.z()) - 0.3);
            double ey = p.y() + Ballistics.EYE, top = at.y() + Math.max(0.5, t.eye.y() - t.pos.y()) / 0.9;
            double dy = ey < at.y() ? at.y() - ey : Math.max(0, ey - top);
            best = Math.min(best, Math.sqrt(dx * dx + dy * dy + dz * dz));
            double h = m.height(p.y());
            if (!Double.isNaN(h) && h <= 0) break;
        }
        double steer = smashTier >= 2 ? Ballistics.airSteer(k, true) : smashTier == 1 ? 0.5 * Ballistics.airSteer(k, false) : 0;
        return best > 3 + steer + 1.5 + AirLunge.reach(s, k);
    }

    /** 上一 tick 的左键（不论谁发的：AirSmash 反射或斧破盾）打中看得见的敌人 → 记打中；自己发的斧击被拒 → 这段还能再来 */
    private void confirm(SkillRun r, Snapshot s, Snapshot.EnemyView t, long now) {
        if (lunge.justStabbed(now)) return;
        if (pendingClickAt != now - 1) {
            if (s.report.attack == Snapshot.Outcome.EXECUTED && s.report.hitEntity && enemy(s, s.report.hitId) && !s.self.onGround) {
                clicks++;
                hits++;
                hitSeg = true;
                missSeg = false;
                lastHit = now - 1;
            } else if (s.report.attack == Snapshot.Outcome.EXECUTED && !s.self.onGround) {
                clicks++;
            }
            return;
        }
        pendingClickAt = Long.MIN_VALUE;
        if (r.attackDenied > deniedMark || s.report.attack != Snapshot.Outcome.EXECUTED) {
            clickedSeg = false;
            return;
        }
        clicks++;
        if (s.report.hitEntity && enemy(s, s.report.hitId)) {
            hits++;
            hitSeg = true;
            missSeg = false;
            lastHit = now - 1;
        } else if (spam) {
            clickedSeg = false;
        } else {
            missSeg = true;
            lastMissAt = now - 1;
        }
    }

    /** 打中的是不是看得见的敌人（选择器的目标、这次砸的那一个或 MaceView.others 里的） */
    private boolean enemy(Snapshot s, int id) {
        if (id == chosenId) return true;
        for (Snapshot.EnemyView e : s.targets) if (e.id == id) return true;
        for (Snapshot.EnemyView e : s.mace.others) if (e.id == id) return true;
        return false;
    }

    /** 破盾后的锤击也重新等客户端准星，不沿用上一拍斧击或近似角度。 */
    static boolean aimed(Snapshot s, Snapshot.EnemyView t) {
        return t != null && t.visible && t.inReach && t.crosshair && !t.allyInCrosshair && !s.self.gliding;
    }

    /**
     * 空中 WASD（原版空中加速度 0.02、疾跑 0.026，Ballistics.airSteer）：朝世界方向 (dx, dz) 交 Steer（输入层在本 tick 视角生效后量化成八方向），
     * 差不到 dead 格就松开（不来回抖）；方向在视线前方 45° 内且 sprint 时按疾跑（加速度大三成）
     */
    private static void steer(SkillRun r, IntentSink out, Snapshot.SelfView me, double dx, double dz, double dead, boolean sprint) {
        if (Math.hypot(dx, dz) < dead) {
            MaceKit.keys(r, out, 0, 0, false, false);
            return;
        }
        boolean ahead = Math.abs(Angles.signedDiff(me.yaw, Ballistics.yawTo(dx, dz))) < 45;
        out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(r)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Steer(dx, dz))
                .put(io.github.noncontextual.playerecho.brain.core.Channel.JUMP, false)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.SPRINT, sprint && ahead && me.canSprint)
                .put(io.github.noncontextual.playerecho.brain.core.Channel.SNEAK, false));
    }

    /** 落点挑在人堆上（作者 10-27）：落点 2.5 格内还有看得见的敌人时，往它们和落点的平均处偏 */
    private static Vec3 cluster(Snapshot s, Vec3 landAt) {
        double x = landAt.x(), z = landAt.z();
        int n = 1;
        for (Snapshot.EnemyView e : s.mace.others) {
            if (!e.visible || Math.hypot(e.pos.x() - landAt.x(), e.pos.z() - landAt.z()) > 2.5) continue;
            x += e.pos.x();
            z += e.pos.z();
            n++;
        }
        return n == 1 ? landAt : new Vec3(x / n, landAt.y(), z / n);
    }

    private void click(SkillRun r, IntentSink out, int slot, long now) {
        MaceKit.attack(r, out, slot);
        clickedSeg = true;
        lastClickAt = now;
        pendingClickAt = now;
        deniedMark = r.attackDenied;
        pendingSlot = -1;
    }

    /** 这段下落出锤要过的摔落（习惯 mace.minFall，鞘翅换甲后 1.5 格） */
    public double minFall() {
        return minFall;
    }

    /** 斧破盾两拍进行中（这一 tick 的左键归它，AirSmash 让开） */
    public boolean stunBusy() {
        return stunPhase == 1 || stunPhase == 0 && (stunUse && preSpear || stunArmed);
    }

    /** AirSmash 这一下用哪把锤：属性切换抽中时用另一把实际物品 */
    public int strikeMace(Snapshot s) {
        return chooseMace(s);
    }

    private boolean densityHighFall;
    private boolean riptide;

    void beginRiptide(SkillContext c) {
        begin(c, c.snap.tick);
        riptide = true;
    }

    /** 空中下砸优先致密锤（破甲锤留给地面 BreachSwap 剑切跳劈）；无致密锤时才按偏好/备选切破甲锤。 */
    private int chooseMace(Snapshot s) {
        MaceView m = s.mace;
        if (m.mace >= 0 && m.density > 0) return m.mace;
        if (!attrSwap || m.maceBreach < 0) return m.mace;
        return attrToBreach ? m.maceBreach : m.mace;
    }

    /**
     * 破甲锤从背包主区取上快捷栏（Fetch.toHotbar，目标格 LoadoutPlan.target）：在取 / 刚交出返回 true（这一 tick 的按键交给取物）。
     * 已在快捷栏、身上没有、或本段取过一次没做成（背包事务忙）返回 false——没做成时 strikeMace 找不到破甲锤格，这段用主锤
     */
    private boolean fetchBreach(SkillRun r, SkillContext c, IntentSink out) {
        MaceView m = c.snap.mace;
        if (attrFetch != null) {
            if (!attrFetch.finished()) {
                out.submit(attrFetch.intent(r));
                return true;
            }
            attrFetch = null;
        }
        if (m.maceBreach >= 0 || m.maceBreachInv < 0 || attrFetchTried) return false;
        attrFetchTried = true;
        attrFetch = io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(c.snap, m.maceBreachInv, "attrSwap", c.habit, null);
        if (attrFetch == null) return false;
        out.submit(attrFetch.intent(r));
        return true;
    }

    /**
     * 斧破盾接锤（§4.4）；返回 true = 这一 tick 的按键已由破盾段交出。阶段：0 未开始 → 1 斧击已出、等切锤与出锤 → 2 锤已出 → 3 斧打空（本段结束）
     */
    private String stunTrace = "-";

    /** 出斧的条件此刻各是什么（日志） */
    public String stunTrace() {
        return stunTrace;
    }

    private boolean stun(SkillRun r, SkillContext c, IntentSink out, boolean falling, Snapshot.EnemyView t) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (stunPhase == 1) {
            if (now == stunAt + 1 && s.report.attack == Snapshot.Outcome.EXECUTED && !s.report.hitEntity) {
                // 斧打空：客户端 10 tick 攻击锁，这段下落不再出手（triple_swap §3.3）
                stunPhase = 3;
                clickedSeg = true;
                return true;
            }
            if (now >= stunAt + stunGap && s.self.vel.y() < 0 && s.self.fallDistance > Ballistics.SMASH_MIN_FALL && aimed(s, t)) {
                click(r, out, chooseMace(s), now);
                stunPhase = 2;
            } else {
                MaceKit.select(r, out, chooseMace(s));
            }
            return true;
        }
        stunArmed = false;
        if (stunPhase != 0 || clickedSeg) return false;
        boolean front = Math.abs(Angles.signedDiff(t.headYaw, io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(s.self.pos.x() - t.pos.x(),
                s.self.pos.z() - t.pos.z()))) < 90;
        // 档门（档 0–1 不会）与做不做都在 StunSlam（begin 时已掷进 stunUse）
        boolean can = stunUse && t.raising && t.raiseTicks >= stunJudge && m.axe >= 0 && m.mace >= 0 && front;
        // 斧破盾打算出手：AirSmash 这时别先用锤砸在盾上（mace063 回退：AC-P2-7 2/6 → 0/6，锤先砸盾、这段就"打中了"不再出斧）
        stunArmed = can;
        stunTrace = String.format(java.util.Locale.ROOT, "use=%s raise=%s/%d>=%d axe=%d front=%s d=%.1f cross=%s/%s spearHeld=%s fall=%.1f", stunUse, t.raising, t.raiseTicks, stunJudge, m.axe, front, t.dist,
                t.crosshair, m.spearCrosshair, MaceKit.holding(s, m.spear), s.self.fallDistance);
        if (!can) return false;
        // 长矛射程切斧：斧击前一 tick 先拿长矛，斧击那一 tick 的准星按长矛射程（这一 tick 开头手上那件，MACE.md §4.10）
        if (reachSwap && !preSpear && !MaceKit.holding(s, m.spear) && t.dist > 2.8 && t.dist <= m.spearReach + 2 + Math.max(0, -s.self.vel.y())) {
            MaceKit.select(r, out, m.spear);
            preSpear = true;
            return true;
        }
        boolean axeAim = t.crosshair || MaceKit.holding(s, m.spear) && m.spearCrosshair;
        if (!axeAim || s.self.vel.y() >= 0 || s.self.fallDistance <= Ballistics.SMASH_MIN_FALL) {
            if (preSpear && MaceKit.holding(s, m.spear)) MaceKit.select(r, out, m.spear);
            return preSpear;
        }
        // 0.9.4 F8：间隔由 StunSlam 定（完全体 / 掷中 nextTick = 下一 tick，否则 axeBreak.g 至少 2）；按自己的自由下落与看到的目标推，
        // 第 gap tick 还在空中、摔落 > 1.5、眼睛到它的碰撞箱 ≤ 3 才出斧——两下都落不进去就不做，这段照普通锤击（AirSmash）
        int gap = StunSlam.gap(c.habit, MaceKit.params(tiers, c.habit, "axeBreak"), c.rng);
        if (MaceKit.contact(s, t, gap, gap, io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH, e -> e.id == t.id) == null) {
            // 还早：矛尖已经对上，锤要再落一两 tick 才够得着
            if (axeTier >= 3 && MaceKit.contact(s, t, gap, gap + 6, io.github.noncontextual.playerecho.brain.core.DiveForecast.REACH, e -> e.id == t.id) != null) {
                MaceKit.select(r, out, MaceKit.holding(s, m.spear) ? m.spear : m.axe);
                return true;
            }
            stunUse = false;
            stunArmed = false;
            return false;
        }
        stunGap = gap;
        // 长矛射程切斧同 tick 出手（档表 quickSwap.axeReachSameTick：档 2 = 作者 172 / 189，档 3 = 完美体 1.0）；没同 tick 就是先切到斧、
        // 下一 tick 准星按斧的 3.0 再判（长矛射程丢了）
        if (MaceKit.holding(s, m.spear) && c.rng.nextDouble() >= swapP.need("quickSwap.axeReachSameTick")) {
            MaceKit.select(r, out, m.axe);
            preSpear = false;
            return true;
        }
        MaceKit.attack(r, out, m.axe);
        stunAt = now;
        stunPhase = 1;
        return true;
    }
}
