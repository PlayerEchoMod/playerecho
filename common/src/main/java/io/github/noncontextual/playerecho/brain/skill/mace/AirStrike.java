package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;

/**
 * 空中出锤段（docs/MACE.md §4.3 MaceSmash），所有锤连招的空中部分共用：风弹跳、珍珠风弹、鞘翅换胸甲之后、滑翔顺路砸。
 * <ul>
 * <li>跟踪：每 tick 申请 Aim（瞄准点 = 看到的碰撞箱上最近点，档 3 加外推）；档 ≥ 2 空中按 W 朝目标靠（原版空中加速度）。</li>
 * <li>出手：下落中、摔落距离 &gt; 1.5、目标在触及内且准星在它身上、准星下不是自己人、本段下落还没出过手。
 *     每段下落只点一次（反面 A5）；被仲裁拒绝 / 执行时丢弃才重点。</li>
 * <li>切锤：习惯 mace.swapLead——常拿锤 / 离地后第 swapDelay tick 切 / 出手那一 tick 才切；同 tick 切锤出手的概率按 quickSwap 档，
 *     不同 tick 时先切、隔 quickSwap.delay tick 再出手。</li>
 * <li>命中时选锤：快捷栏里另有一把破甲锤、quickSwap ≥ 2 时，按这一下的摔落距离和看得见的护甲算两把锤各打多少，
 *     致密锤带风爆的再算上弹起接着砸的那一下，用多的那把（{@link #chooseMace}）。附魔不从另一把继承。</li>
 * <li>斧破盾接锤（§4.4 StunSlam，0.9.4 F8）：斧 → 锤间隔 g 由 {@link StunSlam} 定（档表 skills/stunSlam.json）；看见对手举盾满 axeBreak.judge tick、
 *     在盾那一侧、第 g tick 仍在空中且够得着：斧左键 → 下一 tick 切锤 → 第 g tick 锤左键（完全体 g = 1）。快捷栏有长矛且会 reachSwap（§4.10）时斧击前一 tick 先拿长矛，斧击的准星按长矛射程（4.5 格）。斧打空 = 本段不再出手。</li>
 * <li>风爆连砸（§4.3.4）：打中后被弹起，新的一段下落；接不接着砸由调用方比（MaceAir.bounced）；chain.use = 0 = 不会连砸，交还调用方。</li>
 * <li>出手方式（每兵 strike.style，作者 10-27「有的人会连点增加命中率」）：timed = 每段下落准星在目标上点一下（打空即结束本段）；
 *     spam = 下落进入目标 5 格内后按自己的点击间隔 strike.spamGap 连点，准星不在目标上也点，打中为止。原版客户端松开左键就清掉
 *     打空的 10 tick 攻击锁（BotInput 同样），所以连点的上限是人的点击频率，不是每 tick 一发。</li>
 * </ul>
 */
public final class AirStrike {
    public static final int UNSEEN_LIMIT = 40;

    public enum Result { RUNNING, LANDED, GIVE_UP }

    static final int LAND_TICKS = 3, AIR_LIMIT = 160;

    private final TierTable tiers;
    // 本次抽好的参数
    private int smashTier, swapTier, axeTier, swapDelay, stunGap, stunJudge;
    private String swapLead;
    private double stunStandoff;
    private boolean chains;
    private boolean pickByFall, reachSwap;
    /** 这次腾空下落手上拿的来源武器（AC-SF-5：长矛 / 剑 / 斧，−1 = 一直拿锤）；spearAt = 这一段从哪个 tick 起切过去 */
    private int fallHold = -1;
    private long spearAt = Long.MAX_VALUE;
    private boolean stunUse, spam, afterGlide;
    private int spamGap;
    private long lastClickAt = Long.MIN_VALUE / 2;
    private ProfParams swapP;
    // 运行状态
    private long holdUntil, landedAt = -1, pendingClickAt = Long.MIN_VALUE, swapReadyAt = Long.MIN_VALUE;
    private StunSlam.Attempt opener;
    private int airTicks, deniedMark, pendingSlot = -1, segments, hits, clicks, stunPhase;
    private int unseenTicks;
    private boolean clickedSeg, hitSeg, missSeg, whiffed, rising, preSpear, bounced, bounceSeg;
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
        lunge.reset();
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
        chains = h.required("chain.use") > 0;
        retryGap = MaceKit.retryGap(h);
        stunStandoff = h.required("stun.standoff");
        stunUse = true;
        MaceView m = c.snap.mace;
        pickByFall = m.mace >= 0 && m.maceBreach >= 0 && swapTier >= 2 && (rng.nextDouble() < h.num("attrSwap.use", .4) || swapTier >= 3);
        // 快捷栏有长矛就默认走长矛射程切斧破盾（作者 10-27：平地斧破盾人也难，有矛时这条是主路；平斧破盾留作低权重的另一条）
        reachSwap = m.spear >= 0 && Arms.openerSlot(c.snap) >= 0 && m.mace >= 0 && swapTier >= 2 && axeTier >= 2
                && (rng.nextDouble() < reachSwapUse(h) || io.github.noncontextual.playerecho.brain.data.Perfect.on(h) || reachSwapUse(h) > 0 && Math.min(swapTier, axeTier) >= 3);
        // STUN1228
        stunGap = Arms.openerSlot(c.snap) >= 0 ? StunSlam.gap(h, axeP, rng) : Math.max(1, MaceKit.drawInt(axeP, "axeBreak.g", rng, 3));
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
        clickedSeg = hitSeg = missSeg = whiffed = rising = preSpear = bounced = bounceSeg = false;
        opener = null;
        chosenId = -1;
        lastMissAt = Long.MIN_VALUE / 2;
        // 抽签放在最后、只剩锤时不抽：原有各项的随机流不变
        fallHold = perfectHold(chooseFallHold(m, swapTier, holdMace, h, rng), m, smashTier, swapTier, holdMace);
        lastSpear = m.spear;
        spearAt = fallHold >= 0 ? c.snap.tick + firstSwap(smashTier, spearDelay(h, "burst", 3, 5, rng)) : Long.MAX_VALUE;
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

    /** 切锤同 tick 出手的概率（长矛 / 剑 / 斧 → 锤，档表 quickSwap.maceSameTick：档 2 = 作者 36 / 37，档 3 = 完美体 1.0） */
    public static double maceSameTick(HabitView h, TierTable tiers) {
        return MaceKit.params(tiers, h, "quickSwap").need("quickSwap.maceSameTick");
    }

    /** 有矛时长矛切斧的使用率：习惯 reachSwap.use 抬到 ≥ 0.85；显式设 0 = 不用 */
    static double reachSwapUse(HabitView h) {
        double u = h.num("reachSwap.use", 0.9);
        return u <= 0 ? 0 : Math.max(0.85, u);
    }

    /** 这一段已经挥过、没打中、又够不着人了 */
    boolean missed(Snapshot s) {
        var t = s.target();
        return whiffed && !hitSeg && (t == null || !t.inReach);
    }

    public int hits() {
        return hits;
    }

    public int clicks() {
        return clicks;
    }
    StunSlam.Attempt followup(Snapshot s) {
        return stunPhase == 2 && pendingClickAt == s.tick - 1 && opener.target == s.report.hitId
                && opener.hit(s) && pendingSlot >= 0 && s.report.selectedSlot == pendingSlot ? opener : null;
    }

    boolean axeHit(Snapshot s) {
        return opener != null && s.tick == opener.at + 1 && opener.hit(s);
    }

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

    // CHOICE1227
    static boolean dropsOnto(Snapshot s, Snapshot.EnemyView e) {
        return dropMiss(s, e) <= 0;
    }

    /** 就这样落下去砸得到人：目标，或落点上的别的敌人 */
    static boolean dropsOntoAny(Snapshot s) {
        if (s.target() != null && dropsOnto(s, s.target())) return true;
        for (var e : s.mace.others) if (e.located() && dropsOnto(s, e)) return true;
        return false;
    }

    static double dropMiss(Snapshot s, Snapshot.EnemyView e) {
        return ContactSearch.current(s, e, 3, true, true).miss();
    }

    /** 这一 tick 砸的是谁（GameTest / 日志）；没选过为 −1 */
    public int chosen() {
        return chosenId;
    }

    private Snapshot.EnemyView choose(Snapshot s) {
        Snapshot.EnemyView sel = s.target();
        // 档 3（AC-RNS-2 / AC-BOUNCE-1）：记得的人也在候选里（弹起后目标被打飞 / 死掉、视野里暂时没人时照样挑下一个往他身上落）
        boolean memory = smashTier >= 3 && s.predictTier >= 3;
        var others = s.mace.others;
        if (s.self.onGround || others.isEmpty()) {
            chosenId = sel == null ? -1 : sel.id;
            return sel;
        }
        Snapshot.EnemyView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i = -1; i < others.size(); i++) {
            var e = i < 0 ? sel : others.get(i);
            if (e == null || !(e.visible || memory && e.remembered)) continue;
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
        return ContactSearch.current(s, e, smashTier, false, false).miss();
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
        if (smashTier < 3 || afterGlide || hitSeg || stunPhase != 0 || t.inReach || !AirLunge.able(s)) return false;
        var assisted = ContactSearch.current(s, t, smashTier, true, true);
        if (assisted.miss() > 0 || ContactSearch.current(s, t, smashTier, true, false).miss() <= 0) return false;
        int k = assisted.tick();
        Vec3 at = MaceKit.ahead(s, t, MaceKit.horizon(s, k + Math.max(0, t.viewDelay)));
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
                // 风爆弹起：新的一段下落（§4.3.4）。弹起这段一直瞄着、拿锤、按 WASD 把身体落到人头上
                segments++;
                bounced = true;
                bounceSeg = true;
                afterGlide = false;
                clickedSeg = hitSeg = missSeg = whiffed = false;
                lastMissAt = Long.MIN_VALUE / 2;
                stunPhase = 0;
                opener = null;
                preSpear = false;
                rising = true;
                if (!chains) return Result.GIVE_UP;
                airTicks = 0;
                if (fallHold >= 0) spearAt = now + firstSwap(smashTier, spearDelay(c.habit, "bounce", 6, 9, c.rng));
            }
            rising = true;
        } else if (vy < 0) {
            rising = false;
        }
        if (t == null) return Result.GIVE_UP;
        unseenTicks = t.visible ? 0 : unseenTicks + 1;
        if (unseenTicks > UNSEEN_LIMIT) return Result.GIVE_UP;
        if (stunPhase == 3) return Result.GIVE_UP;
        // SPAR9
        if (!clickedSeg && !hitSeg && vy < 0 && !t.inReach && hopeless(s, t)
                && s.mace.others.stream().noneMatch(e -> e.visible && (e.inReach || !hopeless(s, e)))) return Result.GIVE_UP;
        boolean predict = vy < 0.25 && smashTier >= 1;
        var contact = predict ? MaceKit.preAim(s, t, smashTier >= 2) : null;
        double lead = smashTier >= 3 || predict && smashTier >= 2 ? 1.5 : 0;
        MaceKit.look(r, out, contact == null ? MaceKit.track(s, t, lead) : contact.aim(s));
        double above = me.pos.y() - t.pos.y();
        int k = contact != null && !t.onGround ? Math.max(1, contact.k())
                : above > 0 && vy < 0.5 ? Math.min(30, Ballistics.ticksToLand(above, vy)) : 8;
        double drift = Ballistics.airDrift(k);
        // 档 3 预判（AC-PRED-1）：看到的那一帧之后 viewDelay − CLIENT_LAG + k tick，腾空的目标按空中阻力 / 重力推
        var landAt = smashTier >= 3 && s.predictTier >= 3 ? MaceKit.ahead(s, t, t.displayDelay() + k)
                : t.pos.add(t.lead().scale(k * (smashTier >= 3 ? 1 : 0.5)));
        if (smashTier >= 2) {
            var frontOffset = stunUse && t.raising ? Ballistics.direction(t.headYaw, 0).scale(stunStandoff)
                    : io.github.noncontextual.playerecho.brain.core.Vec3.ZERO;
            // 鞘翅换甲后水平速度大，按 8 tick 的惯性刹（原写法，AC-P2-25 的标定）；风弹 / 珍珠下落按落点预测
            boolean groundPass = afterGlide && t.onGround;
            var aimAt = groundPass ? t.pos : cluster(s, landAt);
            double brake = groundPass ? 8 : drift;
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
        // 出锤的左键由常驻的 AirSmash 反射发（mace063 S2：不受这里的阶段影响）；这里只管斧破盾两拍、预瞄、空中 WASD、平时拿什么
        if (stun(r, c, out, t)) return Result.RUNNING;
        // 不出手的 tick：按习惯拿锤（常拿 / 离地后 swapDelay tick）；快切的兵拿着另一件，等反射同 tick 切锤
        int want = "alwaysHeld".equals(swapLead) || "afterJump".equals(swapLead) && airTicks >= swapDelay ? m.mace : -1;
        // 持来源武器下落（AC-SF-1 / AC-SF-5）：延迟到了切过去并一直拿着，出手那一 tick 由 AirSmash 同捆切锤；延迟之前手上的东西不动（风弹 / 刚砸完的锤）
        if (fallHold >= 0 && !hitSeg) want = now >= spearAt ? fallHold : -1;
        if (want >= 0 && !MaceKit.holding(s, want) && stunPhase == 0) MaceKit.select(r, out, want);
        return Result.RUNNING;
    }

    /** 惯性下落到落地之前，眼睛到目标碰撞箱的最近距离是否远超触及（空中 WASD 档 ≥ 2 才算能补的位移） */
    private boolean hopeless(Snapshot s, Snapshot.EnemyView t) {
        return ContactSearch.closest(s, t, s.self.pos, s.self.vel, s.self.fallDistance, 0,
                smashTier, false, true, 40).miss() > 1.5;
    }

    /** 上一 tick 的左键（不论谁发的：AirSmash 反射或斧破盾）打中看得见的敌人 → 记打中；自己发的斧击被拒 → 这段还能再来 */
    private void confirm(SkillRun r, Snapshot s, Snapshot.EnemyView t, long now) {
        if (lunge.observe(s)) return;
        if (stunPhase == 1) {
            opener.observe(s);
            if (now == opener.at + 1 && opener.hit(s)) return;
        }
        if (pendingClickAt != now - 1) {
            if (s.report.attack == Snapshot.Outcome.EXECUTED && s.report.hitEntity && enemy(s, s.report.hitId) && !s.self.onGround) {
                clicks++;
                hits++;
                hitSeg = true;
                missSeg = false;
                lastHit = now - 1;
            } else if (s.report.attack == Snapshot.Outcome.EXECUTED && !s.self.onGround) {
                clicks++;
                whiffed = true;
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
            whiffed = true;
        } else {
            missSeg = whiffed = true;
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
        pendingSlot = slot;
    }

    // STUN1228
    public boolean stunBusy(Snapshot s) {
        var t = s.target();
        if (t == null || !t.visible || t.allyInCrosshair || s.self.onGround || s.self.inWater || s.self.gliding) return false;
        if (stunPhase == 1) return t.id == opener.target && opener.hit(s);
        return stunPhase == 0 && !clickedSeg && axeAim(s, t) && canOpen(s, t, Arms.openerSlot(s)) && followupTick(s, t) >= 0;
    }

    private boolean canOpen(Snapshot s, Snapshot.EnemyView t, int axe) {
        return stunUse && !s.self.usingItem && !t.allyInCrosshair && t.raiseTicks >= stunJudge
                && axe >= 0 && s.mace.mace >= 0 && StunSlam.guarded(s, t);
    }

    private static boolean axeAim(Snapshot s, Snapshot.EnemyView t) {
        return t.crosshair || t == s.target() && MaceKit.holding(s, s.mace.spear) && s.mace.spearCrosshair;
    }

    private int followupTick(Snapshot s, Snapshot.EnemyView t) {
        var me = s.self;
        int end = axeTier >= 3 ? stunGap + 6 : stunGap;
        if (holdUntil > s.tick + end) return -1;
        int first = holdUntil <= s.tick + stunGap ? stunGap : (int) (holdUntil - s.tick);
        var contact = ContactSearch.closest(s, t, me.pos, me.vel, me.fallDistance, 0, 0, true, false, first, end);
        return contact.miss() <= 0 ? contact.tick() : -1;
    }

    /** AirSmash 这一下用哪把锤 */
    public int strikeMace(Snapshot s) {
        return chooseMace(s);
    }

    // WINDOW1227
    private int chooseMace(Snapshot s) {
        return pickByFall ? s.mace.strikeSlot(s.target(), s.self.fallDistance, chains ? Skill.tierFactor(smashTier) : 0) : s.mace.mace;
    }

    /**
     * 破盾接锤（§4.4）：用快捷栏里让盾冷却最久的那件（Arms.opener），下面叫它斧；返回 true = 这一 tick 的按键已由破盾段交出。阶段：0 未开始 → 1 斧击已出、等切锤与出锤 → 2 锤已出 → 3 斧打空（本段结束）
     */
    private String stunTrace = "-";

    /** 出斧的条件此刻各是什么（日志） */
    public String stunTrace() {
        return stunTrace;
    }

    private boolean stun(SkillRun r, SkillContext c, IntentSink out, Snapshot.EnemyView t) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (stunPhase == 1) {
            if (now == opener.at + 1 && s.report.attack == Snapshot.Outcome.EXECUTED && !s.report.hitEntity) {
                // 斧打空：客户端 10 tick 攻击锁，这段下落不再出手（triple_swap §3.3）
                stunPhase = 3;
                clickedSeg = true;
                return true;
            }
            if (!opener.hit(s) || t.id != opener.target) {
                preSpear = stunUse = false;
                stunPhase = 0;
                return false;
            }
            if (now >= holdUntil && now >= opener.at + stunGap && s.self.vel.y() < 0 && s.self.fallDistance > Ballistics.SMASH_MIN_FALL && aimed(s, t)) {
                click(r, out, chooseMace(s), now);
                stunPhase = 2;
            } else {
                MaceKit.select(r, out, chooseMace(s));
            }
            return true;
        }
        if (stunPhase != 0 || clickedSeg) return false;
        boolean front = io.github.noncontextual.playerecho.brain.core.ShieldFront.inFront(t, s.self.pos);
        var arm = Arms.opener(s);
        int axe = arm == null || arm.slot() > 8 ? -1 : arm.slot();
        boolean can = canOpen(s, t, axe);
        stunTrace = String.format(java.util.Locale.ROOT, "use=%s raise=%s/%d>=%d axe=%d front=%s d=%.1f cross=%s/%s spearHeld=%s fall=%.1f", stunUse, t.raising, t.raiseTicks, stunJudge, axe, front, t.dist,
                t.crosshair, m.spearCrosshair, MaceKit.holding(s, m.spear), s.self.fallDistance);
        if (!can) return false;
        // 长矛射程切斧：斧击前一 tick 先拿长矛，斧击那一 tick 的准星按长矛射程（这一 tick 开头手上那件，MACE.md §4.10）
        if (reachSwap && !preSpear && !t.crosshair && !MaceKit.holding(s, m.spear) && t.dist > 2.8 && t.dist <= m.spearReach + 2 + Math.max(0, -s.self.vel.y())) {
            MaceKit.select(r, out, m.spear);
            preSpear = true;
            return true;
        }
        if (!axeAim(s, t)) {
            if (preSpear && MaceKit.holding(s, m.spear)) MaceKit.select(r, out, m.spear);
            return preSpear;
        }
        int hit = followupTick(s, t);
        if (hit < 0) return false;
        // STUNCHOICE1228
        if (t == s.target() && holdUntil <= now + 1 && (swapTier >= 2 || MaceKit.holding(s, chooseMace(s)))
                && MaceKit.weighs(c.habit) && StunSlam.keepCharge(s, t, hit, arm.disable())) return true;
        // 长矛射程切斧同 tick 出手（档表 quickSwap.axeReachSameTick：档 2 = 作者 172 / 189，档 3 = 完美体 1.0）；没同 tick 就是先切到斧、
        // 下一 tick 准星按斧的 3.0 再判（长矛射程丢了）
        if (MaceKit.holding(s, m.spear) && c.rng.nextDouble() >= swapP.need("quickSwap.axeReachSameTick")) {
            MaceKit.select(r, out, axe);
            preSpear = false;
            return true;
        }
        opener = new StunSlam.Attempt(now, t.id, arm, MaceKit.attack(r, out, axe));
        stunPhase = 1;
        return true;
    }
}
