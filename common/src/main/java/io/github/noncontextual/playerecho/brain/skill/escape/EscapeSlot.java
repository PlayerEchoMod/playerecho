package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.Continuation;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TechniqueHost;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/**
 * 逃生挂载（一套大脑 S4，design/one_brain.md §3；v3_contracts §6 M5-A 起是拉开做法的宿主，TechniqueHost）：常驻、ESCAPE band，所有单位挂一份，
 * 资源与门共用 SkillClaims 的 escape 行。装着的做法各自进避险 / 回血的候选集（serves / feasible / preference / tier / tagWeight / fallback 都在做法上）：
 * <ul>
 * <li>两视图：士兵珍珠高抛 {@link SoldierPearlEscape}（自管节拍，含防连击的珍珠申请；R7-4 作者 11-06「照样能珍珠高抛逃生」：可行性只看身上物品，
 * 锤视图里同样是候选，与锤用法同时可行时按偏好 × 档抽）；</li>
 * <li>有锤：风弹珍珠 / 风弹长矛（原 EngageSlot 的逃生入口，4s②、AC-WL-1），开始时还要锤用法的手门 free；</li>
 * <li>两列：鞘翅直飞（DirectFlightEscape，开始时还要 flightFree 门）、疾跑击退 {@link SprintKnockbackGap}（兜底层 1）。</li>
 * </ul>
 * 要不要上只由需要层 + 候选集决定：本挂载只开始被选中的那个（Snapshot.primary），做完把 SUCCESS / FAILURE 回报给做法（歇息 / 失败记忆），交回需要层。
 * 在跑的做法：空中或珍珠在途时续做 = 载体，疾跑击退打出那一下后续做 = 承诺
 */
public final class EscapeSlot implements Skill, TechniqueHost {
    public record Candidate(String key, Skill skill) {}

    private static final Range NONE = new Range(0, 0);
    private final SoldierPearlEscape low;
    private final BooleanSupplier mace;
    private Wrapped escape, escapeLunge, flight;
    private BooleanSupplier free = () -> true, flightFree = () -> false;
    private SprintKnockbackGap knock;
    private GapTechnique hit, web;
    private List<Skill> techniques;
    private GapTechnique cur;
    private SkillRun run;
    private SkillContext ctx;
    private String last = "-";
    private final Map<String, Integer> picks = new LinkedHashMap<>();
    /** 防连击的「要逃」申请 tick（ComboBreak 调 comboRequest 置）；本挂载下一次 tick 在能扔珍珠的做法里按偏好 × 档抽一个开始 */
    private long comboAt = Long.MIN_VALUE;
    /** 当前做法是防连击抽到的：开始的 tick，不是为 Long.MIN_VALUE */
    private long comboRunAt = Long.MIN_VALUE;

    /** mace = 本 tick 背包里有锤（锤战用法的物品门）；low 可为 null（单测只测锤用法） */
    public EscapeSlot(SoldierPearlEscape low, BooleanSupplier mace) {
        this.low = low;
        this.mace = mace;
    }

    /** 锤战用法的两个入口（没有风弹长矛为 null）与宿主的其他门 */
    public EscapeSlot mace(Candidate escape, Candidate escapeLunge, BooleanSupplier free) {
        BooleanSupplier on = this.mace;
        this.escape = new Wrapped(escape.skill(), GapTechnique.WIND_EXPOSURE, ItemIds.WIND, c -> on.getAsBoolean(),
                h -> windUse(h) * (1 - windLungeShare(h)) * (1 - MaceKit.flightShare(h)), h -> Proficiency.optionTier(h, "escape:windPearl"), 0, 1);
        this.escapeLunge = escapeLunge == null ? null : new Wrapped(escapeLunge.skill(), GapTechnique.WIND_EXPOSURE, ItemIds.WIND, c -> on.getAsBoolean(),
                h -> windUse(h) * windLungeShare(h) * (1 - MaceKit.flightShare(h)), h -> Proficiency.optionTier(h, "escape:windLunge"), 0, 1);
        this.free = free;
        techniques = null;
        return this;
    }

    /** 鞘翅直飞（两列）与它的手门 */
    public EscapeSlot flight(Candidate flight, BooleanSupplier free) {
        this.flight = new Wrapped(flight.skill(), GapTechnique.FLIGHT_EXPOSURE, ItemIds.ROCKET, c -> true, MaceKit::flightShare, MaceKit::flightTier, TRAPPED, 0);
        this.flightFree = free;
        techniques = null;
        return this;
    }

    /** 疾跑击退（两列，不耗道具） */
    public EscapeSlot knock(SprintKnockbackGap knock) {
        this.knock = knock;
        techniques = null;
        return this;
    }

    /** 用网拉开（design/web_play.md §5 W-B，兜底层 0；web.WebGap）：排在做法表最后，不改已有做法的次序 */
    public EscapeSlot web(GapTechnique web) {
        this.web = web;
        techniques = null;
        return this;
    }

    /** 出一手开窗口（只服务回血，兜底层 3，D4：步行后撤失败后轮到它；sustain.HitGap） */
    public EscapeSlot hit(GapTechnique hit) {
        this.hit = hit;
        techniques = null;
        return this;
    }

    public SoldierPearlEscape soldier() {
        return low;
    }

    /**
     * 防连击入口（ComboBreak.Pearl）：只记「要逃」，不指定做法（作者 11-06：被连打时风弹珍珠连招与士兵珍珠高抛按偏好 × 档抽）。
     * 珍珠要在快捷栏（正被连打，来不及翻背包）；其余能接的条件沿用士兵珍珠的（着地、有珍珠不冷却、落地扛得住、近处看得见敌人、没在用物品）；有做法在跑时不接
     */
    public boolean comboRequest(Snapshot s, HabitView h) {
        if (run != null || low == null || low.active() || s.inv.where(ItemIds.PEARL).pack() || !low.comboReady(s, h)) return false;
        comboAt = s.tick;
        return true;
    }

    /**
     * 防连击申请选哪招：士兵珍珠与此刻做得了（道具、冷却、几何；不看当前需要，被连打时需要多半还是打）、手门开着、东西都在快捷栏的风弹珍珠 / 风弹长矛，同需要层避险一条规则（WeightedChoice.nearTie，UESC1216）——
     * 期望血量差（暴露 tick × 每 tick 挨的 + 耗材 + 致死）扣掉偏好的使用代价后，比最优低超过近似平手带的去掉，剩下的按偏好 × 档 × 标签抽；档 0 / 标签关掉的不进；都不进时归士兵珍珠
     */
    private GapTechnique comboPick(SkillContext c) {
        Snapshot s = c.snap;
        GapTechnique soldier = null;
        java.util.List<GapTechnique> opts = new ArrayList<>(3);
        for (Skill k : techniques()) {
            if (k instanceof SoldierPearl g) soldier = g;
            else if ((k == escape || k == escapeLunge) && free.getAsBoolean() && ((GapTechnique) k).feasible(c) && k.moveItem(c) == null) opts.add((GapTechnique) k);
        }
        if (soldier != null) opts.add(0, soldier);
        double[] v = new double[opts.size()], w = new double[opts.size()], pref = new double[opts.size()], ref = new double[opts.size()];
        boolean[] in = new boolean[opts.size()];
        for (int i = 0; i < w.length; i++) {
            GapTechnique g = opts.get(i);
            in[i] = g.tier(c.habit) > 0 && g.tagWeight(s.needTags) > 0;
            v[i] = g.value(c);
            w[i] = Skill.weight(g, c.habit, s.needTags);
            pref[i] = g.preference(c.habit);
            ref[i] = g.preference(new io.github.noncontextual.playerecho.brain.data.HabitCentre(c.habit));
        }
        io.github.noncontextual.playerecho.brain.core.WeightedChoice.prefCost(v, in, pref, ref, io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().prefCost());
        int pick = io.github.noncontextual.playerecho.brain.core.WeightedChoice.nearTie(v, w, in, io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().tieBand(), c.rng);
        return pick < 0 ? soldier : opts.get(pick);
    }

    /** 做法列表（建脑时取一次）：士兵珍珠、锤用法两项、直飞、疾跑击退、出一手、用网拉开，缺的不列 */
    @Override
    public List<Skill> techniques() {
        if (techniques == null) {
            List<Skill> out = new ArrayList<>();
            if (low != null) out.add(new SoldierPearl(low));
            for (Skill k : new Skill[]{escape, escapeLunge, flight, knock, hit, web}) if (k != null) out.add(k);
            techniques = List.copyOf(out);
        }
        return techniques;
    }

    @Override
    public String id() {
        return "escape";
    }

    /** 有做法在跑，或任一做法此刻做得了（Brain 按做法逐个问，这里只给未接候选集的调用方） */
    @Override
    public boolean ready(SkillContext c) {
        if (run != null || low != null && low.active()) return true;
        for (Skill k : techniques()) if (k.feasible(c)) return true;
        return false;
    }

    /**
     * 招式物品（hotbar_v2 §2）：在跑的做法的；没在跑时士兵珍珠（被选中 / 在扔 / 防连击待接）的，或被选中的宿主做法的。Brain 的统一前奏据此先取物、
     * 这一 tick 不跑宿主
     */
    @Override
    public String moveItem(SkillContext c) {
        if (run != null) return cur.moveItem(ctx);
        if (low != null) {
            String m = low.moveItem(c);
            if (m != null || low.active()) return m;
        }
        for (Skill k : techniques()) if (k instanceof GapTechnique g && !(k instanceof SoldierPearl) && g.chosen(c)) return g.moveItem(c);
        return null;
    }

    /** 各做法报的「何时再可行」里最早的一个（珍珠冷却、做完后的歇息）；都没报为 -1 */
    @Override
    public long feasibleAgainAt(SkillContext c) {
        long best = -1;
        for (Skill k : techniques()) {
            long at = k.feasibleAgainAt(c);
            if (at > c.snap.tick && (best < 0 || at < best)) best = at;
        }
        return best;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("EscapeSlot is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return run == null ? Interruptibility.ANY : cur.interruptibility(run);
    }

    /** 宿主挂载的做法在跑（锤用法 / 直飞 / 疾跑击退；宿主据此停 Engage、Sustain 等，同原 EngageSlot.busy） */
    public boolean busy() {
        return run != null;
    }

    public boolean windLaunching() {
        return run != null && cur == escape && escape.inner() instanceof WindPearlEscape wind && wind.launching();
    }

    /** 士兵用法的连招接管（近战段、命令段不跑） */
    public boolean active() {
        return low != null && low.active();
    }

    /** 当前做法（日志、GameTest；没有在跑为 null） */
    public String state() {
        return run == null ? null : cur.id();
    }

    public String last() {
        return last;
    }

    public Map<String, Integer> picks() {
        return picks;
    }

    /** 做法在跑且人不在地上、或士兵珍珠在载体段（SoldierPearlEscape.carrying）：落地由逃生负责，门控不得半空跳过（brain_model §10 第 2 条） */
    @Override
    public boolean ownsCarrier(SkillContext c) {
        return run != null && !c.snap.self.onGround || low != null && low.carrying(c.snap);
    }

    /** 在跑的做法报的承诺（疾跑击退打出那一下之后）；士兵珍珠出手后还在吃的那一口 */
    @Override
    public double commitment(SkillContext c) {
        return run != null ? cur.commitment(ctx) : low != null ? low.commitment(c) : 0;
    }

    /**
     * 续做（v3.1 §2.6）：空中 / 珍珠在途 = 载体；做法报了承诺 = 承诺；防连击的申请待接、借用的那一段在跑 = 反射借用（任何需要下都接得住）；
     * 否则不续做（换了主技能就放下）
     */
    @Override
    public Continuation continues(SkillContext c) {
        if (ownsCarrier(c)) return Continuation.CARRIER;
        if (commitment(c) > 0) return Continuation.COMMITMENT;
        if (comboAt != Long.MIN_VALUE && c.snap.tick - comboAt <= 1 || comboRun(c.snap) || low != null && low.comboBorrow()) return Continuation.REFLEX;
        return Continuation.NONE;
    }

    /** 防连击抽到的宿主做法（风弹珍珠 / 风弹长矛）在跑，且还在 SoldierPearlEscape.COMBO_LIMIT 内 */
    private boolean comboRun(Snapshot s) {
        return run != null && comboRunAt != Long.MIN_VALUE && (s.tick - comboRunAt <= SoldierPearlEscape.COMBO_LIMIT
                || cur == escape && escape.inner() instanceof WindPearlEscape wind && wind.launched());
    }

    /** 门控挂起（不再被放行）：士兵珍珠清 active / 连招，宿主的做法放下 */
    @Override
    public void suspend(SkillRun mount, SkillContext c) {
        if (low != null) low.suspend(mount, c);
        abort();
    }

    /** 推进契约判卡死（x1 §4 第 4 步）：士兵用法的连招清掉，再中止（中止里正在跑的做法放下自己的接续） */
    @Override
    public void forceEnd(Snapshot s) {
        if (low != null) low.suspend(null, null);
        abort();
    }

    /**
     * 中止宿主挂载的做法（虚空自救接管 AC-END-5、换了主技能又不续做、门控挂起）：不算成功也不记失败。做法按它的 forceEnd 放下自己持有的东西
     * （直飞逃生：出自它的飞行接续，DirectFlightEscape.forceEnd）——只丢 run 不放接续，接续成了没人 tick 的孤儿、载体永远不落（x1carrier 落地失败，11-06）
     */
    public void abort() {
        if (run == null) return;
        last = cur.id() + ":aborted";
        cur.forceEnd(ctx.snap);
        cur.dropped();
        run = null;
    }

    @Override
    public Status tick(SkillRun mount, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        if (run != null) {
            // 换了主技能、又不续做（没在空中、没报承诺）：放下，交回需要层
            if (!cur.chosen(c) && continues(c) == Continuation.NONE) abort();
            else {
                Status st = cur.tick(run, ctx, out);
                if (st != Status.RUNNING) finish(st);
                return Status.RUNNING;
            }
        }
        // 防连击申请：抽到风弹做法就当场开始；抽到士兵珍珠交给它自己的节拍（下面 low.tick 接）
        if (comboAt != Long.MIN_VALUE && s.tick - comboAt <= 1) {
            comboAt = Long.MIN_VALUE;
            GapTechnique pick = comboPick(c);
            if (pick instanceof SoldierPearl) low.comboRequest(s, c.habit);
            else if (pick != null) {
                begin(mount, c, pick);
                comboRunAt = s.tick;
                Status st = cur.tick(run, ctx, out);
                if (st != Status.RUNNING) finish(st);
                return Status.RUNNING;
            }
        } else comboAt = Long.MIN_VALUE;
        // 士兵珍珠照它自己的节拍：在跑的续跑、防连击的申请、被选中才开始（R7-4 起锤视图同样跑）
        if (low != null) {
            low.tick(mount, c, out);
            if (low.active()) return Status.RUNNING;
        }
        GapTechnique want = null;
        for (Skill k : techniques()) if (k instanceof GapTechnique g && !(k instanceof SoldierPearl) && g.chosen(c)) want = g;
        if (want == null || !want.feasible(c, s.need)) return Status.RUNNING;
        // 开始还要各自的手门（锤用法 free、直飞 flightFree）：关着就等，不算失败
        if ((want == escape || want == escapeLunge) && !free.getAsBoolean() || want == flight && !flightFree.getAsBoolean()) return Status.RUNNING;
        begin(mount, c, want);
        Status st = cur.tick(run, ctx, out);
        if (st != Status.RUNNING) finish(st);
        return Status.RUNNING;
    }

    private void begin(SkillRun mount, SkillContext c, GapTechnique pick) {
        comboRunAt = Long.MIN_VALUE;
        cur = pick;
        ctx = new SkillContext(c.snap, c.prof, c.habit, Purpose.ESCAPE, c.rng, mount.regOrder(), c.fails);
        run = pick.start(ctx);
        pick.started();
        picks.merge(pick.id(), 1, Integer::sum);
    }

    private void finish(Status st) {
        last = cur.id() + ":" + st.name().toLowerCase(java.util.Locale.ROOT);
        cur.done(st, ctx);
        run = null;
    }

    private static double windUse(HabitView h) {
        return Math.max(0, h.required("windJump.escapeUse"));
    }

    private static double windLungeShare(HabitView h) {
        return Math.max(0, Math.min(1, h.num("escape.windLunge", 0)));
    }

    /** 情境修正用的标签位：被连击（围着打）时风弹起跳加权；被困（网 / 被墙围住）时不直飞 */
    private static final long TRAPPED = GapTechnique.bit("trapped");

    /**
     * 宿主里一个现成技能的拉开声明（锤用法的风弹珍珠 / 风弹长矛、鞘翅直飞）：执行照旧是被包的技能（start / tick / forceEnd），
     * 手段 = 它的 ready ∧ 适合度 &gt; 0（原 EscapeSlot.pick 的可用判定）∧ 视图条件
     */
    static final class Wrapped extends GapTechnique {
        private final Skill inner;
        private final Predicate<SkillContext> view;
        private final ToDoubleFunction<HabitView> pref;
        private final ToIntFunction<HabitView> tier;
        private final long tag;
        /** 标签成立时权重的倍数（0 = 那种局面里不选） */
        private final double tagFactor;

        Wrapped(Skill inner, double exposure, String item, Predicate<SkillContext> view, ToDoubleFunction<HabitView> pref, ToIntFunction<HabitView> tier, long tag, double tagFactor) {
            super(exposure, item);
            this.inner = inner;
            this.view = view;
            this.pref = pref;
            this.tier = tier;
            this.tag = tag;
            this.tagFactor = tagFactor;
        }

        Skill inner() {
            return inner;
        }

        @Override
        protected boolean means(SkillContext c) {
            return view.test(c) && inner.ready(c) && inner.suitability(c) > 0;
        }

        /** 风弹珍珠按这次实际会用到的估值（没风弹时只扔珍珠）；风弹长矛照构造时的暴露与耗材 */
        @Override
        protected io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
            return inner instanceof WindPearlEscape w ? w.displacement(s) : super.displacement(s);
        }

        @Override
        public String moveItem(SkillContext c) {
            return inner.moveItem(c);
        }

        @Override
        public double preference(HabitView h) {
            return h == null ? 1 : pref.applyAsDouble(h);
        }

        @Override
        public int tier(HabitView h) {
            return h == null ? 3 : tier.applyAsInt(h);
        }

        @Override
        public double tagWeight(long tags) {
            return tag != 0 && (tags & tag) != 0 ? tagFactor : 1;
        }

        @Override
        public String id() {
            return inner.id();
        }

        @Override
        public Set<Purpose> purposes() {
            return inner.purposes();
        }

        @Override
        public double suitability(SkillContext c) {
            return inner.suitability(c);
        }

        @Override
        public SkillRun start(SkillContext c) {
            return inner.start(c);
        }

        @Override
        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            return inner.tick(r, c, out);
        }

        @Override
        public Interruptibility interruptibility(SkillRun r) {
            return inner.interruptibility(r);
        }

        @Override
        public double commitment(SkillContext c) {
            return inner.commitment(c);
        }

        @Override
        public void forceEnd(Snapshot s) {
            inner.forceEnd(s);
        }
    }

    /**
     * 士兵珍珠在候选集里的样子：声明全是 SoldierPearlEscape 的（原 SoldierOnly 的「有锤视图不进候选」R7-4 删掉：作者 11-06「照样能珍珠高抛逃生」，
     * 道具作手段只进可行性）。执行仍是 SoldierPearlEscape 自己（本挂载每 tick 调它的 tick，两视图都调），所以 chosen 按它的 id
     */
    static final class SoldierPearl extends GapTechnique {
        private final SoldierPearlEscape low;

        SoldierPearl(SoldierPearlEscape low) {
            super(PEARL_EXPOSURE, ItemIds.PEARL);
            this.low = low;
        }

        @Override
        protected boolean means(SkillContext c) {
            return low.means(c);
        }

        @Override
        public String moveItem(SkillContext c) {
            return low.moveItem(c);
        }

        @Override
        protected boolean running() {
            return low.running();
        }

        @Override
        public boolean feasible(SkillContext c) {
            return low.feasible(c);
        }

        @Override
        public boolean feasible(SkillContext c, io.github.noncontextual.playerecho.brain.core.Need n) {
            return low.feasible(c, n);
        }

        @Override
        public boolean servesNeed(io.github.noncontextual.playerecho.brain.core.Need n) {
            return low.servesNeed(n);
        }

        @Override
        public int fallback(io.github.noncontextual.playerecho.brain.core.Need n) {
            return low.fallback(n);
        }

        @Override
        public long feasibleAgainAt(SkillContext c) {
            return low.feasibleAgainAt(c);
        }

        @Override
        public double preference(HabitView h) {
            return low.preference(h);
        }

        @Override
        public int tier(HabitView h) {
            return low.tier(h);
        }

        @Override
        public String id() {
            return low.id();
        }

        @Override
        public Set<Purpose> purposes() {
            return low.purposes();
        }

        @Override
        protected io.github.noncontextual.playerecho.brain.skill.style.Displacement displacement(Snapshot s) {
            return low.displacement(s);
        }

        @Override
        public double suitability(SkillContext c) {
            return low.suitability(c);
        }

        @Override
        public SkillRun start(SkillContext c) {
            throw new UnsupportedOperationException("SoldierPearlEscape is mounted, not started");
        }

        @Override
        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            return low.tick(r, c, out);
        }
    }
}
