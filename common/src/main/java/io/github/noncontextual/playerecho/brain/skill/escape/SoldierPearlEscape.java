package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.ItemValue;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;


/**
 * 士兵的珍珠高抛拉开（TODO 4g，docs/AC.md AC-PE-1；v3_contracts §6 M5-A 起是避险 / 回血「拉开再吃」的一个做法）：常驻在逃生挂载里，内含 WindPearlEscape 的士兵用法。
 * 被需要层 + 候选集选中（Snapshot.primary）且手段成立（着地、有珍珠不冷却且落地扛得住、escapePearl.near 内看得见有敌人）就跑一次逃生连招
 * （被围且有风弹时先风弹起跳）；有金苹果时珍珠出手后边飞边吃（AC-PE-6，属这一次的执行），没有就只扔珍珠。做完回报，交回需要层。
 * 偏好 = escapePearl.use（原「每段残血掷一次」的份额，现为候选权重）× (1 − 直飞份额)。防连击的珍珠申请（反射车道借用投掷原子）照旧在这里接
 */
public final class SoldierPearlEscape extends GapTechnique {

    private final WindPearlEscape inner;
    private SkillRun run;
    private SkillContext ctx;
    private boolean active, combo;
    private int starts;
    /** 防连击的珍珠申请（ComboBreak，pvp_skills_0806.md §4）：申请的 tick，没有为 Long.MIN_VALUE；接下的段数 */
    private long comboAt = Long.MIN_VALUE, comboStartAt;
    /** 防连击借用从开始到扔出的上限：要打断的是这一串连击，半秒还没扔出，这串连击已经断了或换了局面 */
    static final int COMBO_LIMIT = 10;
    private int comboStarts;
    /**
     * 为补给扔珍珠（design/movement_and_distance_policy_1209.md §3）：补给盒口子（null = 不服务补给）；这一次是为补给（每次运行只为一个需要）；
     * 出手后等落地、落地后等补给接手的起点（−1 = 不在等）与出手时的传送计数、落地的 tick
     */
    private SupplyGap supply;
    private boolean forSupply;
    private long holdSince = -1, landedAt = -1;
    private int holdTeleports;
    /** 为补给扔珍珠：落地后至少还剩这么多血（含吸收）才扔——不是保命，不拿残血换距离 */
    static final double SUPPLY_HP_RESERVE = 4;
    /** 出手后这么多 tick 还没传送（珍珠被挡、掉进虚空）：这一次失败 */
    static final int PEARL_FLIGHT_LIMIT = 60;

    public SoldierPearlEscape(WindPearlEscape inner) {
        super(PEARL_EXPOSURE, io.github.noncontextual.playerecho.brain.core.ItemIds.PEARL);
        this.inner = inner;
    }

    /** 接上补给盒：此后也进补给的候选集（补给只被近敌挡着时扔珍珠拉开，SoldierHost 装配） */
    public SoldierPearlEscape supply(SupplyGap restock) {
        this.supply = restock;
        return this;
    }

    @Override
    public boolean servesNeed(io.github.noncontextual.playerecho.brain.core.Need n) {
        return super.servesNeed(n) || n == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY && supply != null;
    }

    /** 补给下的兜底层：补给盒 0（可行就先开盒）&lt; 珍珠 1 &lt; 步行后撤 2 */
    @Override
    public int fallback(io.github.noncontextual.playerecho.brain.core.Need n) {
        return n == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY ? 1 : super.fallback(n);
    }

    /** 这一次是为补给（扔出 / 等落地 / 等补给接手）在跑 */
    boolean supplyRun() {
        return forSupply && running();
    }

    /** 落地后等补给接手（单测、日志） */
    public boolean holding() {
        return holdSince >= 0;
    }

    /**
     * 为补给扔珍珠的手段：着地、有珍珠不冷却、落地后至少剩 SUPPLY_HP_RESERVE 血、补给安全距离内有看得见的威胁（要拉开的对象）。
     * 不看残血 / 高爆发（那是避险的门）；补给真缺东西由 {@link SupplyGap#gapWorth} 判
     */
    boolean supplyMeans(Snapshot s) {
        return inner.pearlHas(s) && supplySurvivable(s) && supplyThreat(s) != null;
    }

    static boolean supplySurvivable(Snapshot s) {
        double hurt = io.github.noncontextual.playerecho.brain.core.Ballistics.protect(io.github.noncontextual.playerecho.brain.core.Ballistics.PEARL_DAMAGE, s.mace.column ? s.mace.protection : 0);
        return s.self.hp + s.self.absorption - hurt >= SUPPLY_HP_RESERVE;
    }

    @Override
    public String id() {
        return "escape:soldierPearl";
    }

    /** 高抛一颗珍珠：出手到落地 12 tick、净拉开 14 格 */
    static final io.github.noncontextual.playerecho.brain.skill.style.Displacement THROW = new io.github.noncontextual.playerecho.brain.skill.style.Displacement(12.0, 14.0, ItemIds.PEARL);

    @Override
    protected io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
        return THROW;
    }

    @Override
    public double suitability(SkillContext c) {
        if (c == null || c.snap == null) return 1;
        double burst = BurstThreat.level(c.snap);
        int pearls = Math.max(1, c.snap.inv.count(ItemIds.PEARL));
        double scarcity = ItemValue.consumeCost(ItemIds.PEARL, pearls);
        double base = imminentBurst(c.snap) ? 1.0 + 0.8 * burst : 1.0;
        double factor = Math.max(0.75, 1.0 - 0.03 * Math.max(0, scarcity - 3.0));
        return base * factor;
    }

    @Override
    public boolean feasible(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) {
        if (n == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY) {
            if (supply == null) return false;
            if (running()) return forSupply;
            return rested(c) && supplyMeans(c.snap) && supply.gapWorth(c);
        }
        // 每次运行只为一个需要：为补给扔的这一次不替避险 / 回血报可行
        if (supplyRun()) return false;
        if (n == io.github.noncontextual.playerecho.brain.core.Need.AVOID && c != null && imminentBurst(c.snap)) return feasible(c);
        return super.feasible(c, n);
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("SoldierPearlEscape is mounted, not started");
    }

    /** 偏好：escapePearl.use × (1 − 直飞份额 airEscape.glide × airEat.glide)；同层的直飞可行时按这两份分 */
    @Override
    public double preference(HabitView h) {
        if (h == null) return 1;
        return Math.max(0, h.required("escapePearl.use")) * (1 - MaceKit.flightShare(h));
    }

    @Override
    protected boolean means(SkillContext c) {
        return possible(c.snap, c.habit);
    }

    @Override
    protected boolean running() {
        return run != null || holdSince >= 0;
    }

    /** 招式物品（hotbar_v2 §2）：被选中、在扔或防连击待接时，珍珠只在背包主区 → 先取上来（为补给扔完在等时不取） */
    @Override
    public String moveItem(SkillContext c) {
        return run != null || holdSince < 0 && chosen(c) || comboPending() ? inner.moveItem(c) : null;
    }

    /** 载体（已在发生的物理过程）：人在空中、珍珠已出手未传送。地面上还没扔出的不算：需要层换走就放下，不扔 */
    public boolean carrying(Snapshot s) {
        return active && (!s.self.onGround || inner.pearlAway(s.tick));
    }

    /** 防连击借用（反射车道）：申请待接或借用的那一段在跑 */
    public boolean comboBorrow() {
        return comboPending() || active && combo;
    }

    /** 出手后边飞边吃（落地后还在吃）：进食承诺锁（Commitment.eat，同 Sustain） */
    @Override
    public double commitment(io.github.noncontextual.playerecho.brain.skill.SkillContext c) {
        return active && inner.eatingApple() ? io.github.noncontextual.playerecho.brain.core.Commitment.eat(c.snap.self, c.habit) : 0;
    }

    /** 本 tick 逃生连招接管（近战段、命令段不跑） */
    public boolean active() {
        return active;
    }

    /** 防连击的申请还没接（下一 tick 由本挂载开始）：逃生挂载据此续做 */
    public boolean comboPending() {
        return comboAt != Long.MIN_VALUE;
    }

    public WindPearlEscape inner() {
        return inner;
    }

    /** 开始过几次连招（GameTest、单元） */
    public int starts() {
        return starts;
    }

    /** 防连击接下后开始过几段只扔珍珠的拉开（单元、GameTest） */
    public int comboStarts() {
        return comboStarts;
    }

    /**
     * 防连击（ComboBreak 被连 ≥ pearlAt 下时调，pvp_skills_0806.md §4「交给现有珍珠逃生扔一发拉开」）：能扔就记下申请、返回 true，
     * 本挂载下一 tick 开始一段只扔珍珠、不风弹不吃的拉开。条件同手段，另要没在用物品；连招已经在跑时不接
     */
    public boolean comboRequest(Snapshot s, HabitView h) {
        if (run != null || holdSince >= 0 || !comboReady(s, h)) return false;
        comboAt = s.tick;
        return true;
    }

    boolean comboReady(Snapshot s, HabitView h) {
        return !s.self.usingItem && possible(s, h);
    }

    /**
     * 防连击借用开始后的复查，不看视锥：转身扔的时候对手会出视野（口径同 WindPearlEscape.surrounded 的记忆兜底）。
     * 没在用物品、珍珠还能扔且落地扛得住、escapePearl.near 内有看得见或记得的敌人
     */
    boolean comboHolds(Snapshot s, HabitView h) {
        if (s.self.usingItem || !inner.pearlHas(s) || !PearlPlan.survivable(s)) return false;
        double near = h.need("escapePearl.near");
        for (var e : s.targets) if ((e.visible || e.remembered) && e.dist <= near) return true;
        for (var e : s.mace.others) if ((e.visible || e.remembered) && e.dist <= near) return true;
        return false;
    }

    /** 被选中时这一 tick 能开始：手段成立且没在用物品（在吃的那口被承诺锁放下后，下一 tick 松开右键才开始） */
    boolean trigger(Snapshot s, HabitView h) {
        return !s.self.usingItem && possible(s, h);
    }

    /**
     * 手段（需要层可行性，不看要不要上、不看在用物品）：血低（{@link #lowHp}：逃逸线或回血线下；作者 11-08「满血不扔，血低才扔」：被连击但血量健康时
     * 不扔珍珠，避险换跳击退 / 后撤）或临近高爆发威胁（{@link #imminentBurst}：俯冲重锤或近处爆炸物，B_burst ≥ 0.75）、着地、有珍珠不冷却且落地扛得住、
     * escapePearl.near（每兵数值习惯，中心 6 格，Q5）内看得见有敌人（高爆发时放宽至任意可见敌人，避免敌人被风弹弹起 10 格后超出近门而被拒）。
     * 有没有金苹果不在这里：没苹果就只扔珍珠
     */
    boolean possible(Snapshot s, HabitView h) {
        boolean burst = imminentBurst(s);
        boolean pinned = cornered(s) && s.self.hitsInRow >= 2 && s.self.hp + s.self.absorption < s.self.maxHp;
        if (!lowHp(s) && !burst && !pinned) return false;
        // 原版珍珠空中照扔，不再要求 onGround（仅风弹起跳在 WindPearlEscape.start 查 onGround）
        if (!inner.pearlHas(s) || !PearlPlan.survivable(s)) return false;
        double near = h.need("escapePearl.near");
        for (var e : s.visibleEnemies()) if (e.dist <= near || burst) return true;
        return false;
    }

    private static boolean walled(Snapshot s) {
        return s != null && (s.walledSides >= 2 || s.self.wallAhead);
    }

    /** 靠墙/逼入角落（至少两侧有墙或面前顶墙）且近处（4.5 格内）有敌人，步行后撤无路可退 */
    static boolean cornered(Snapshot s) {
        if (!walled(s)) return false;
        for (var e : s.visibleEnemies()) if (e.dist <= 4.5) return true;
        return false;
    }

    /** 实时俯冲重锤或近处爆炸物构成的高爆发威胁（不涵盖普通近战连击，保持 11-08「满血不扔连击」约束） */
    static boolean imminentBurst(Snapshot s) {
        if (s == null) return false;
        if (!s.blast.list.isEmpty()) return BurstThreat.level(s) >= 0.75;
        for (var t : s.threats) if (t.visible) return BurstThreat.level(s) >= 0.75;
        return false;
    }

    private static final long LOW = 1L << io.github.noncontextual.playerecho.brain.core.SituationTags.index("lowHp") | 1L << io.github.noncontextual.playerecho.brain.core.SituationTags.index("lowHealth");

    /**
     * 血低（作者 11-08「满血不扔，血低才扔」）：在逃逸线下（escapeLow 滞回桶 / 标签 lowHp，比 health + absorption）或在回血线下（hpLow 滞回桶 /
     * 标签 lowHealth，healAt）——回血的「拉开再吃」照旧能扔（AC-C6-16：血量 7、回血线 8 时扔珍珠拉开再吃）；血量健康时被连击不扔
     */
    static boolean lowHp(Snapshot s) {
        return s.escapeLow || s.hpLow || (s.needTags & LOW) != 0;
    }

    @Override
    public long feasibleAgainAt(SkillContext c) {
        int ticks = c.snap.self.cooldownTicks(ItemIds.PEARL);
        if (ticks > 0) return c.snap.tick + ticks;
        long rest = super.feasibleAgainAt(c);
        return rest > c.snap.tick ? rest : -1;
    }

    /**
     * 门控挂起（不再被放行）：清掉 tick 内维护的 active 与进行中的连招。珍珠扔出后的飞行 / 传送由原版完成，放下连招不留下无人管的身体状态
     * （不清会让 active 卡 true，宿主据此停近战段与命令段，AC-S32-PEARL 门控开时第 2 回合永远等不到，11-04）
     */
    @Override
    public void suspend(SkillRun mount, SkillContext c) {
        active = combo = forSupply = false;
        run = null;
        holdSince = landedAt = -1;
        comboAt = Long.MIN_VALUE;
        dropped();
    }

    /** 为补给的这一次结束（扔失败、等落地超时、落地后交回） */
    private void endSupply(Status st, SkillContext c) {
        holdSince = landedAt = -1;
        forSupply = false;
        done(st, c);
    }

    /**
     * 为补给扔完之后的一 tick：珍珠在途时原地等传送（报 clearing 让 supplyDue 不掉）；落地后补给安全距离内没威胁就原地等补给的安静期与下一次扫描，
     * 补给可行时候选集换它接手（不再被选中 = 成功）；落地后又有威胁、刚挨打或等满 holdTicks 也算这一下成功，交回需要层重选
     */
    private Status holdTick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (!chosen(c) || s.need != io.github.noncontextual.playerecho.brain.core.Need.SUPPLY) {
            endSupply(Status.SUCCESS, c);
            return Status.RUNNING;
        }
        if (s.self.pearlTeleports <= holdTeleports) {
            if (s.tick - holdSince > PEARL_FLIGHT_LIMIT) {
                endSupply(Status.FAILURE, c);
                return Status.RUNNING;
            }
        } else {
            if (landedAt < 0) landedAt = s.tick;
            if (supplyThreat(s) != null || s.self.freshHit || s.tick - landedAt > supply.holdTicks()) {
                endSupply(Status.SUCCESS, c);
                return Status.RUNNING;
            }
        }
        supply.markClearing(s.tick);
        out.submit(io.github.noncontextual.playerecho.brain.core.Intent.of(mount).put(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(0, 0))
                .put(io.github.noncontextual.playerecho.brain.core.Channel.SPRINT, false));
        return Status.RUNNING;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        active = false;
        if (holdSince >= 0) return holdTick(mount, c, out);
        // 防连击借用在地上还没扔出：扔不了、近处没人了或拖过 COMBO_LIMIT 就放下，不站着瞄
        if (run != null && combo && s.self.onGround && !inner.pearlAway(s.tick)
                && (s.tick - comboStartAt > COMBO_LIMIT || !comboHolds(s, c.habit))) {
            run = null;
            combo = false;
            dropped();
        }
        if (run != null) {
            Status st = inner.tick(run, ctx, out);
            if (st == Status.RUNNING) {
                active = true;
                if (forSupply) supply.markClearing(s.tick);
                return Status.RUNNING;
            }
            run = null;
            // 防连击借用的那一段不算这个做法的一次（不歇、不记失败）
            if (combo) dropped();
            else if (forSupply && st == Status.SUCCESS) {
                // 珍珠出手了（只扔珍珠的一段在出手后就收尾）：等落地、等补给接手
                holdSince = s.tick;
                holdTeleports = inner.teleportsAtThrow() >= 0 ? inner.teleportsAtThrow() : s.self.pearlTeleports;
                supply.markClearing(s.tick);
                return Status.RUNNING;
            } else if (forSupply) endSupply(st, c);
            else done(st, c);
            combo = false;
        }
        // 防连击的申请（上一 tick 由排在后面的 ComboBreak 记下）：这一 tick 条件还在就开始只扔珍珠的一段；反射车道借用，不算这个做法的一次
        if (comboAt != Long.MIN_VALUE) {
            boolean fresh = s.tick - comboAt <= 1;
            comboAt = Long.MIN_VALUE;
            if (fresh && comboReady(s, c.habit)) {
                ctx = new SkillContext(s, c.prof, c.habit, Purpose.ESCAPE, c.rng, mount.regOrder(), c.fails);
                run = inner.pearlOnly(true).start(ctx);
                combo = true;
                comboStartAt = s.tick;
                comboStarts++;
                if (inner.tick(run, ctx, out) == Status.RUNNING) active = true;
                else {
                    run = null;
                    combo = false;
                }
                return Status.RUNNING;
            }
        }
        boolean forNeed = s.need == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY;
        if (!chosen(c) || !feasible(c, s.need) || (forNeed ? s.self.usingItem : !trigger(s, c.habit))) return Status.RUNNING;
        ctx = new SkillContext(s, c.prof, c.habit, Purpose.ESCAPE, c.rng, mount.regOrder(), c.fails);
        // 有金苹果：出手后边飞边吃（AC-PE-6）；没有、或为补给扔（不是回血）：只扔珍珠
        run = inner.pearlOnly(forNeed || s.inv.slotOf(ItemIds.HEAL) < 0).start(ctx);
        combo = false;
        forSupply = forNeed;
        if (forSupply) supply.markClearing(s.tick);
        started();
        starts++;
        Status st = inner.tick(run, ctx, out);
        if (st == Status.RUNNING) active = true;
        else {
            run = null;
            if (forSupply) endSupply(st, c);
            else done(st, c);
        }
        return Status.RUNNING;
    }
}
