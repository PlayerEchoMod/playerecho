package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Proficiency;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import io.github.noncontextual.playerecho.brain.core.Purpose;

/**
 * 一个情境的主技能槽（docs/SKILLS.md §6.4–6.6），挂成常驻技能：active 成立时，没有运行中的主技能就用选择器在候选里抽一个，
 * 然后 tick 它；FAILURE 时该候选进失败冷却（至少本 tick），同一 tick 立即重抽一次（旧代码跳劈放弃后同一 tick 改走疾跑一击）。
 * 技能交出出手捆返回 SUCCESS 后先不丢：下一 tick 看仲裁与执行回报（§4.4、§5.4、§5.5）——出手捆被拒就按原参数（同一个 k）重试，
 * 连续被拒超过 MAX_DENIED 判 FAILURE；回报 EXECUTED 才算完成，同一 tick 重抽（决策点 E1）；执行时被丢弃（在用物品等）重试一次，再丢 FAILURE。
 * 桶变量变了、当前技能在新桶里权重为 0、而新桶里有可用的正权重候选时让出（E2 的桶版本）。
 * active 不成立时暂停：运行中的技能保留，不 tick（旧 critPlan 在离开触及时保留）；目标没了或换了人则作废（参数、计数、k 都属于原目标）。
 * 例外（§6.6，1b）：声明 continuesOutsideReach 的技能在 near 成立时（旧近战段在跑、不在游击后撤、目标看得见、OUTSIDE_RANGE 格内）照常 tick。
 * 机会候选（§6.5 E5，1b）：由不可用变为可用且适合度 &gt; 0 的那一 tick 抽一次，按选招三步只和同档的当前技能 / 可用候选比（param_layers §4.1）。
 * 出手确认 EXECUTED 时把 Triggers 里的待定标签计数，并记 exec:&lt;候选&gt;。
 * 本挂载的 plannedAttackTick 转发运行中技能的确定出手时刻，仲裁器据此做盾 / 攻 lookahead（§5.5）。
 */
public final class MainSlot implements Skill {
    public record Candidate(String key, Skill skill, ProfParams prof) {}

    private static final Range NONE = new Range(0, 0);
    /** SkillRun 参数：执行时被丢弃后已重试过一次 */
    private static final String RETRIED = "mainSlot.retried";

    private final String id;
    private final String prefsKey;
    private final List<Candidate> cands;
    private final ResolvedProfile profile;
    private final Predicate<Snapshot> active;
    private boolean draftSelection;
    private final Selector selector = new Selector();
    private SkillRun run;
    private Candidate cur;
    private SkillContext ctx;
    /** 上一 tick 运行中技能交了出手捆（返回 SUCCESS），本 tick 确认 */
    private boolean clicked;
    /** 交出手捆时 run.attackDenied 的值；确认时比它大 = 这次被拒 */
    private int deniedMark;
    /** 本次运行出手捆连续被拒的次数 */
    private int denials;
    /** 每个候选抽中的次数（拟人统计用） */
    private final Map<String, Integer> picks = new HashMap<>();
    /** 触发记录（可为 null） */
    private final Triggers log;
    /** 机会候选上一 tick 是否可用（边沿触发）；属于 chanceTarget 这个目标 */
    private final Map<String, Boolean> chance = new HashMap<>();
    private int chanceTarget = -1;

    /**
     * @param prefsKey 偏好表键（"engage"）
     * @param profile  已抽完 perUnit 的档案：prefs、select.*、习惯都读它
     */
    public MainSlot(String id, String prefsKey, List<Candidate> cands, ResolvedProfile profile, Predicate<Snapshot> active) {
        this(id, prefsKey, cands, profile, active, null);
    }

    public MainSlot(String id, String prefsKey, List<Candidate> cands, ResolvedProfile profile, Predicate<Snapshot> active, Triggers log) {
        this.id = id;
        this.prefsKey = prefsKey;
        this.cands = List.copyOf(cands);
        this.profile = profile;
        this.active = active;
        this.log = log;
    }

    public MainSlot draftSelection() {
        draftSelection = true;
        return this;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public double suitability(SkillContext c) {
        return 1;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return NONE;
    }

    @Override
    public boolean countsForNear() {
        return false;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("MainSlot is mounted, not started");
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    /** 招式物品（hotbar_v2 §2）：运行中的候选报的那件（斧破盾的斧在背包时由 Brain 统一前奏取上来）；没在跑为 null */
    @Override
    public String moveItem(SkillContext c) {
        if (run == null || cur == null) return null;
        return cur.skill().moveItem(new SkillContext(c.snap, cur.prof(), c.habit, Purpose.ATTACK, c.rng, ctx == null ? c.regOrder : ctx.regOrder, c.fails));
    }

    /** GameTest 探针（AC-PARAM-7⑤）：每个普通决策点（槽 id，选中的候选；空集为 null） */
    public static java.util.function.BiConsumer<String, String> decisionProbe;

    /** GameTest 探针（AC-DRIFT-1）：每个决策点漂移前 / 后的权重表 */
    public static java.util.function.BiConsumer<Map<String, Double>, Map<String, Double>> driftProbe;

    /** 运行中的主技能实例（没有为 null） */
    public SkillRun current() {
        return run;
    }

    /** 运行中的候选键（没有为 null） */
    public String currentKey() {
        return run == null ? null : cur.key();
    }

    /** 本 tick 交了出手捆、下一 tick 确认（clicked） */
    public boolean pendingConfirm() {
        return clicked;
    }

    public Map<String, Integer> picks() {
        return picks;
    }

    public Selector selector() {
        return selector;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        return tick(r, c, out, null);
    }

    @Override public boolean drafts() { return draftSelection; }

    private record Weights(Map<String, Double> base, Map<String, Double> adjusted) {}
    private record Score(boolean ready, double suitability) {}
    private record Selection(Weights weights, int[] tiers, Score[] scores, Selector.Params params,
                             ChaseUtility.Prepared chase) {}

    @Override
    public Draft draft(SkillRun r, SkillContext c) {
        if (!draftSelection || decisionProbe != null || driftProbe != null) return null;
        bind(c);
        Snapshot s = c.snap;
        Snapshot.EnemyView target = s.target();
        if (target == null || !target.inReach && (!target.visible || target.dist > MeleeSkill.OUTSIDE_RANGE)) return null;
        long tick = s.tick;
        long revision = profile.revision();
        ContentRegistry registry = ContentRegistry.get();
        Candidate current = cur;
        Inputs input = inputs(c);
        Weights weights = weights(input);
        boolean picking = run == null || clicked || weights.adjusted.getOrDefault(current.key(), 0.0) == 0;
        int[] tiers = null;
        Score[] scores = null;
        Selector.Params params = null;
        ChaseUtility.Prepared chase = null;
        if (picking) {
            tiers = new int[cands.size()];
            scores = new Score[cands.size()];
            for (int i = 0; i < cands.size(); i++) {
                Candidate candidate = cands.get(i);
                tiers[i] = Proficiency.optionTier(c.habit, candidate.key());
                Skill skill = candidate.skill();
                if (skill instanceof CritTiming || skill instanceof PlainHit || skill instanceof SprintHit)
                    scores[i] = score(candidate, context(candidate, c, r));
            }
            params = selectorParams();
            chase = ChaseUtility.prepare(c);
        }
        Selection selection = new Selection(weights, tiers, scores, params, chase);
        return out -> {
            if (s.tick != tick || s.target() != target || cur != current || decisionProbe != null || driftProbe != null
                    || profile.revision() != revision || ContentRegistry.get() != registry || !input.equals(inputs(c))) {
                if (Prof.profile) Prof.count("engage:draftConflict", 1);
                return false;
            }
            long start = Prof.t0();
            tick(r, c, out, selection);
            Prof.lap("skill:engageDraftApply", start);
            if (Prof.profile) Prof.count("engage:draftCommit", 1);
            return true;
        };
    }

    private Status tick(SkillRun r, SkillContext c, IntentSink out, Selection prepared) {
        bind(c);
        r.plannedAttack = IntentOwner.NO_PLAN;
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        int tid = t == null ? -1 : t.id;
        if (tid != chanceTarget) {
            // 目标没了或换了人：原目标上的运行、待确认的出手、待定标签、机会边沿一起作废（§6.6 I4）
            cancel();
            chanceTarget = tid;
        }
        if (run != null && clicked) confirm(s);
        if (cur != null) cur.skill().afterStrike(c, out);
        if (s.combatDefendOnly && cur != null && !cur.key().equals("plainHit")) cancel();
        for (Candidate k : cands) k.skill().watch(c);
        boolean inReach = active.test(s) && (!s.combatDefendOnly || t != null && t.visible && t.inReach);
        if (t == null || !inReach && !near(s)) return Status.RUNNING;
        // 选招三步（param_layers §4.1）：档位不乘进权重，最高档筛选在 select / chances 里做
        Weights weights = prepared == null ? weights(inputs(c)) : prepared.weights;
        Map<String, Double> w = weights.adjusted;
        if (driftProbe != null) driftProbe.accept(weights.base, w);
        if (inReach && run != null && w.getOrDefault(cur.key(), 0.0) == 0 && cur.skill().interruptibility(run) == Interruptibility.ANY && anyBetter(w, c, r)) {
            run = null;
        }
        chances(w, c, r, inReach);
        if (!inReach && (run == null || !cur.skill().continuesOutsideReach())) return Status.RUNNING;
        for (int pass = 0; pass < 2; pass++) {
            if (run == null && (!inReach || !select(w, c, r, prepared))) return Status.RUNNING;
            Status st = cur.skill().tick(run, ctx, out);
            r.plannedAttack = run.plannedAttack;
            // 拟人统计：到了出手时刻却因准星不在目标上没出手的 tick
            if (st == Status.RUNNING && log != null && run.plannedAttack == s.tick) log.count((t.crosshair ? "dwait:" : "xwait:") + cur.key());
            if (st == Status.RUNNING) return Status.RUNNING;
            r.plannedAttack = IntentOwner.NO_PLAN;
            if (st == Status.SUCCESS) {
                clicked = true;
                deniedMark = run.attackDenied;
                return Status.RUNNING;
            }
            fail(s);
        }
        return Status.RUNNING;
    }

    /** 上一 tick 交了出手捆：被拒 → 原参数重试（连续超过 MAX_DENIED 失败）；EXECUTED → 完成；被丢弃 → 重试一次，再丢失败 */
    private void confirm(Snapshot s) {
        clicked = false;
        if (run.attackDenied > deniedMark) {
            if (++denials > SkillRun.MAX_DENIED) fail(s);
            return;
        }
        denials = 0;
        if (s.report.attack == Snapshot.Outcome.EXECUTED) {
            if (log != null) {
                log.commit();
                log.count("exec:" + cur.key());
            }
            run = null;
        } else if (run.has(RETRIED)) {
            fail(s);
        } else {
            run.param(RETRIED, 1);
        }
    }

    /** 中止（不是失败，不进失败冷却）：运行、出手确认、待定标签、机会边沿全部作废 */
    private void cancel() {
        run = null;
        clicked = false;
        denials = 0;
        if (log != null) log.discard();
        chance.clear();
    }

    private boolean raised(Snapshot.EnemyView t) {
        for (Candidate c : cands) if (c.skill() instanceof AxeBreak a) return a.raised(t, profile);
        return t.raising;
    }

    /** 选择器的失败记忆接入（backoff_audit_1207 §6.7 a8）：前提 = 目标 id、主手物品类、技能自己的字段 */
    private void bind(SkillContext c) {
        Snapshot.EnemyView t = c.snap.target();
        long base = AtomFailMemory.sig(t == null ? -1 : t.id, java.util.Objects.hashCode(c.snap.self.mainHandClass));
        selector.bind(new Selector.Retry(c.fails, k -> {
            for (Candidate x : cands) if (x.key().equals(k)) return AtomFailMemory.sig(base, x.skill().retryPremise(c));
            return base;
        }, k -> AtomFailMemory.RETRY_COST));
    }

    private void fail(Snapshot s) {
        if (log != null) {
            log.discard();
            log.count("fail:" + cur.key());
        }
        int cd = run != null && run.has(SkillRun.FAIL_COOLDOWN) ? (int) run.param(SkillRun.FAIL_COOLDOWN) : (int) profile.required("select.failCooldown");
        run = null;
        selector.failed(cur.key(), s.tick, Math.max(1, cd));
    }

    private record Inputs(boolean defendOnly, double drift, Buckets buckets) {}

    private record Buckets(boolean targetBlocking, boolean airborne, boolean targetWebbed,
                           String weapon, boolean offhandShield, Snapshot.AttackKind prevAttack, boolean justPopped,
                           boolean chaseCrit, boolean cutOffFront, boolean encircleOut) {
        Map<String, Object> values() {
            Map<String, Object> b = new HashMap<>();
            b.put("targetBlocking", targetBlocking);
            b.put("airborne", airborne);
            b.put("targetWebbed", targetWebbed);
            b.put("weapon", weapon != null ? weapon : "hand");
            b.put("offhandShield", offhandShield);
            b.put("prevAttack", prevAttack.name().toLowerCase());
            b.put("justPopped", justPopped);
            b.put("chaseCrit", chaseCrit);
            b.put("cutOffFront", cutOffFront);
            b.put("encircleOut", encircleOut);
            return b;
        }
    }

    /** §8.2 桶变量里快照能直接给出的部分（hpBand、distBand 由情境层给，C6 接入） */
    private Inputs inputs(SkillContext c) {
        Snapshot s = c.snap;
        double drift = s.driftK * s.driftS;
        String hand = cur == null ? null : cur.skill().handClass(c);
        if (s.combatDefendOnly) return new Inputs(true, drift, null);
        Snapshot.EnemyView t = s.target();
        return new Inputs(false, drift, new Buckets(t != null && (t.blocking || raised(t)),
                !s.self.onGround, t != null && t.visible && t.webFeet,
                hand != null ? hand : s.self.mainHandClass, ItemIds.SHIELD.equals(s.inv.offhand),
                s.self.prevAttack, s.self.justPopped, s.host.chaseCrit, s.encircle.cutOffFront, s.encircle.encircleOut));
    }

    private Weights weights(Inputs inputs) {
        Map<String, Double> base = inputs.defendOnly ? Map.of("plainHit", 1.0) : profile.prefs(prefsKey, inputs.buckets.values());
        return new Weights(base, io.github.noncontextual.playerecho.brain.core.StyleDrift.weigh(base, inputs.drift, profile, prefsKey));
    }

    /** 触及外也照看的范围：近战族打法在近战阶段（Snapshot.fight）、不在游击后撤、目标看得见且不远 */
    private static boolean near(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return !s.combatDefendOnly && t != null && s.fight.melee() && !s.fight.retreat() && t.visible && t.dist <= MeleeSkill.OUTSIDE_RANGE;
    }

    /**
     * E5：机会候选由不可用变为可用（且适合度 &gt; 0）的那一 tick 抽一次，候选集合 = 机会招 + 当前可用的其他 ①类选项（有运行中的技能时就是它），
     * 也走选招三步（param_layers §4.1，10-31 审计 #4）：机会招低于集合里的最高整数档时不启动；同档时换的概率 = w_机会 / (w_机会 + 同档其余权重和)；
     * 独占最高档且当前技能可让出时必换。当前技能不可让出、或本次已交出手捆时不换。触及外只考虑能在触及外运行的机会候选。
     * 几个机会候选按 cands 的顺序问，先抽中的开始；边沿先全部更新，同 tick 出现、没轮到的机会算用掉（下一 tick 不再抢刚开始的那个）
     */
    private void chances(Map<String, Double> w, SkillContext c, SkillRun mount, boolean inReach) {
        List<Candidate> edges = null;
        List<SkillContext> edgeCtx = null;
        for (Candidate k : cands) {
            if (!k.skill().opportunistic()) continue;
            SkillContext kc = context(k, c, mount);
            boolean now = k.skill().ready(kc) && !selector.cooling(k.key(), c.snap.tick) && k.skill().suitability(kc) > 0;
            boolean before = chance.getOrDefault(k.key(), false);
            chance.put(k.key(), now);
            if (!now || before) continue;
            if (edges == null) {
                edges = new ArrayList<>(2);
                edgeCtx = new ArrayList<>(2);
            }
            edges.add(k);
            edgeCtx.add(kc);
        }
        if (edges == null) return;
        for (int e = 0; e < edges.size(); e++) {
            Candidate k = edges.get(e);
            SkillContext kc = edgeCtx.get(e);
            if (run != null && (cur == k || k.skill().defersTo(cur.skill()))) continue;
            if (!inReach && !k.skill().continuesOutsideReach()) continue;
            double wk = w.getOrDefault(k.key(), 0.0);
            if (wk <= 0) continue;
            int tk = Proficiency.optionTier(c.habit, k.key());
            double rest = 0;
            boolean higher = false;
            if (run != null) {
                if (clicked || cur.skill().interruptibility(run) != Interruptibility.ANY) continue;
                double wc = w.getOrDefault(cur.key(), 0.0);
                int tc = Proficiency.optionTier(c.habit, cur.key());
                if (wc > 0 && tc > tk) higher = true;
                else if (wc > 0 && tc == tk) rest = wc;
            } else {
                for (Candidate o : cands) {
                    if (o == k || o.skill().opportunistic()) continue;
                    double wo = w.getOrDefault(o.key(), 0.0);
                    if (wo <= 0) continue;
                    SkillContext oc = context(o, c, mount);
                    if (!o.skill().ready(oc) || selector.cooling(o.key(), c.snap.tick) || o.skill().suitability(oc) <= 0) continue;
                    int to = Proficiency.optionTier(c.habit, o.key());
                    if (to > tk) higher = true;
                    else if (to == tk) rest += wo;
                }
            }
            if (higher) continue;
            if (c.rng.nextDouble() >= wk / (wk + rest)) continue;
            cur = k;
            ctx = kc;
            run = k.skill().start(kc);
            clicked = false;
            denials = 0;
            picks.merge(k.key(), 1, Integer::sum);
            if (log != null) log.count("chance:" + k.key());
            return;
        }
    }

    private boolean anyBetter(Map<String, Double> w, SkillContext c, SkillRun mount) {
        for (Candidate k : cands) {
            if (!k.skill().opportunistic() && w.getOrDefault(k.key(), 0.0) > 0 && k.skill().ready(context(k, c, mount)) && !selector.cooling(k.key(), c.snap.tick)) return true;
        }
        return false;
    }

    private SkillContext context(Candidate k, SkillContext c, SkillRun mount) {
        return new SkillContext(c.snap, k.prof(), c.habit, Purpose.ATTACK, c.rng, mount.regOrder(), c.fails);
    }

    /** CH1129（design/chase_utility.md §3）：追打那一格的疾跑一击 / 地面一击 / 跳劈只留 ChaseUtility.choose 选中的那个，其余候选照常 */
    private void chaseUtility(List<Selector.Candidate> sc, SkillContext c, ChaseUtility.Prepared prepared) {
        Map<String, Integer> at = new HashMap<>();
        for (int i = 0; i < sc.size(); i++) {
            String k = sc.get(i).key();
            if (k.equals("sprintHit") || k.equals("plainHit") || k.equals("critTiming")) at.put(k, i);
        }
        if (at.size() < 2) return;
        String keep = ChaseUtility.choose(c, k -> {
            Integer i = at.get(k);
            if (i == null) return false;
            Selector.Candidate x = sc.get(i);
            return x.ready() && !selector.cooling(k, c.snap.tick) && x.suitability() > 0 && x.weight() > 0;
        }, prepared);
        if (keep == null) return;
        for (var e : at.entrySet()) {
            if (e.getKey().equals(keep)) continue;
            Selector.Candidate x = sc.get(e.getValue());
            sc.set(e.getValue(), new Selector.Candidate(x.key(), x.group(), x.ready(), 0, x.weight(), x.comboUse(), x.tier()));
        }
    }

    private static Score score(Candidate k, SkillContext c) {
        boolean ready = !k.skill().opportunistic() && k.skill().ready(c);
        return new Score(ready, ready ? k.skill().suitability(c) : 0);
    }

    private Selector.Params selectorParams() {
        return new Selector.Params(profile.required("select.cutFrac"), profile.required("select.commitment"),
                (int) profile.required("select.failCooldown"), profile.renorm(prefsKey), Proficiency.k(profile));
    }

    private boolean select(Map<String, Double> w, SkillContext c, SkillRun mount, Selection prepared) {
        List<Selector.Candidate> sc = new ArrayList<>(cands.size());
        List<SkillContext> ctxs = new ArrayList<>(cands.size());
        for (int i = 0; i < cands.size(); i++) {
            Candidate k = cands.get(i);
            SkillContext kc = context(k, c, mount);
            ctxs.add(kc);
            Score score = prepared == null || prepared.scores == null ? null : prepared.scores[i];
            if (score == null) score = score(k, kc);
            int tier = prepared == null || prepared.tiers == null ? Proficiency.optionTier(c.habit, k.key()) : prepared.tiers[i];
            sc.add(Selector.Candidate.of(k.key(), score.ready, score.suitability, w.getOrDefault(k.key(), 0.0), tier));
        }
        chaseUtility(sc, c, prepared == null ? null : prepared.chase);
        Selector.Params p = prepared == null || prepared.params == null ? selectorParams() : prepared.params;
        Selector.Candidate pick = selector.select(c.snap.tick, sc, p, null, c.rng);
        if (decisionProbe != null) decisionProbe.accept(id, pick == null ? null : pick.key());
        if (pick == null) return false;
        int i = 0;
        while (!cands.get(i).key().equals(pick.key())) i++;
        cur = cands.get(i);
        ctx = ctxs.get(i);
        run = cur.skill().start(ctx);
        clicked = false;
        denials = 0;
        picks.merge(cur.key(), 1, Integer::sum);
        return true;
    }
}
