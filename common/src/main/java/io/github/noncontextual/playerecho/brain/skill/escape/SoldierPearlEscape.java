package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import io.github.noncontextual.playerecho.brain.core.BurstThreat;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;


/** COMPOSE1227 */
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
        return s.self.hp + s.self.absorption - io.github.noncontextual.playerecho.brain.core.Ballistics.pearlDamage(s) >= SUPPLY_HP_RESERVE;
    }

    @Override
    public String id() {
        return "escape:soldierPearl";
    }

    /** REAL1225 §5 */
    @Override
    protected int rest(SkillContext c) {
        if (c.habit == null) return DONE_REST;
        double[] t = new double[4];
        for (int i = 0; i < 4; i++) t[i] = c.habit.need("escapePearl.restTier." + i);
        return (int) Math.round(io.github.noncontextual.playerecho.brain.skill.TierLerp.num(t, c.habit.required("tier.pearlThrow")));
    }

    // CHOICE1227
    private boolean only(Snapshot s) {
        return comboPending() || s.need == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY;
    }

    @Override
    public double value(SkillContext c) {
        if (c.snap.need == io.github.noncontextual.playerecho.brain.core.Need.SUPPLY) return Double.NaN;
        return inner.proposal(c, only(c.snap)).value(c, c.snap.need);
    }

    /** PEARLROW1227 */
    static final io.github.noncontextual.playerecho.brain.skill.style.Displacement THROW = new io.github.noncontextual.playerecho.brain.skill.style.Displacement(PEARL_EXPOSURE, 14.0, ItemIds.PEARL);

    @Override
    protected io.github.noncontextual.playerecho.brain.skill.style.Displacement movement(SkillContext c) {
        return inner.proposal(c, true);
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
        return possible(c.snap);
    }

    @Override
    protected boolean running() {
        return run != null || holdSince >= 0;
    }

    /** 招式物品（hotbar_v2 §2）：被选中、在扔或防连击待接时，珍珠只在背包主区 → 先取上来（为补给扔完在等时不取） */
    @Override
    public String moveItem(SkillContext c) {
        if (run != null) return null;
        if (!(holdSince < 0 && chosen(c) || comboPending())) return null;
        return inner.missing(c.snap, inner.proposal(c, only(c.snap)));
    }

    /** 载体（已在发生的物理过程）：人在空中、珍珠已出手未传送。地面上还没扔出的不算：需要层换走就放下，不扔 */
    public boolean carrying(Snapshot s) {
        return active && (!s.self.onGround || inner.pearlAway(s.tick));
    }

    /** 防连击借用（反射车道）：申请待接或借用的那一段在跑 */
    public boolean comboBorrow() {
        return comboPending() || active && combo;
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
    public boolean comboRequest(Snapshot s) {
        if (run != null || holdSince >= 0 || !comboReady(s)) return false;
        comboAt = s.tick;
        return true;
    }

    @Override Launch launch() { return active ? inner : null; }

    @Override boolean immediate(SkillContext c) {
        return comboReady(c.snap);
    }

    boolean comboReady(Snapshot s) {
        return !s.self.usingItem && inner.pearlReady(s) && possible(s);
    }

    /** 防连击借用开始后的复查：扔得了，而且现在扔仍比留着挨打剩的血多；转身时出了视野的对手按记忆算 */
    boolean comboHolds(SkillContext c) {
        return !c.snap.self.usingItem && possible(c.snap) && !Double.isNaN(relief(c));
    }

    /** 被选中时这一 tick 能开始：手段成立且没在用物品（在吃的那口被承诺锁放下后，下一 tick 松开右键才开始） */
    boolean trigger(Snapshot s) {
        return !s.self.usingItem && possible(s);
    }

    /** 手段：有珍珠、不冷却、落地扛得住、有知道位置的敌人可躲。多少血、离多近才扔不在这里判，由 value 比 */
    boolean possible(Snapshot s) {
        // 原版珍珠空中照扔，不再要求 onGround（仅风弹起跳在 WindPearlEscape.start 查 onGround）
        return inner.pearlHas(s) && PearlPlan.survivable(s) && !s.locatedEnemies().isEmpty();
    }

    /** 实时俯冲重锤或近处爆炸物构成的高爆发威胁 */
    static boolean imminentBurst(Snapshot s) {
        if (s == null) return false;
        if (!s.blast.list.isEmpty()) return BurstThreat.level(s) >= 0.75;
        for (var t : s.threats) if (t.visible) return BurstThreat.level(s) >= 0.75;
        return false;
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
        // 防连击借用在地上还没扔出：扔不了、不划算了或拖过 COMBO_LIMIT 就放下，不站着瞄
        if (run != null && combo && s.self.onGround && !inner.pearlAway(s.tick)
                && (s.tick - comboStartAt > COMBO_LIMIT || !comboHolds(c))) {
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
            if (fresh && comboReady(s)) {
                ctx = c.child(c.prof, Purpose.ESCAPE, mount.regOrder());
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
        if (!chosen(c) || !feasible(c, s.need) || (forNeed ? s.self.usingItem : !trigger(s))) return Status.RUNNING;
        ctx = c.child(c.prof, Purpose.ESCAPE, mount.regOrder());
        run = inner.pearlOnly(only(s)).start(ctx);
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
