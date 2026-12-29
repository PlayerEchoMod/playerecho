package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.core.Selector;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.ActionPool;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * 一个情境的主技能槽（docs/SKILLS.md §6.4–6.6），挂成常驻技能：active 成立时，没有运行中的主技能就把做得到的各招按这一轮的净生命点比一次
 * （{@link ChaseUtility}，偏好只折成使用代价、相差不到一点血才按它抽），然后 tick 它；FAILURE 时该候选进失败冷却（至少本 tick），同一 tick 立即重抽一次（旧代码跳劈放弃后同一 tick 改走疾跑一击）。
 * 技能交出出手捆返回 SUCCESS 后先不丢：下一 tick 看仲裁与执行回报（§4.4、§5.4、§5.5）——出手捆被拒就按原参数（同一个 k）重试，
 * 连续被拒超过 MAX_DENIED 判 FAILURE；回报 EXECUTED 才算完成，同一 tick 重抽（决策点 E1）；执行时被丢弃（在用物品等）重试一次，再丢 FAILURE。
 * 局面变了（{@link Facts}）就重比一次，在跑的那招明显落后才让出。
 * active 不成立时暂停：运行中的技能保留，不 tick（旧 critPlan 在离开触及时保留）；目标没了或换了人则作废（参数、计数、k 都属于原目标）。
 * 例外（§6.6，1b）：声明 continuesOutsideReach 的技能在 near 成立时（旧近战段在跑、不在游击后撤、目标看得见、OUTSIDE_RANGE 格内）照常 tick。
 * 机会候选（§6.5 E5，1b）：由不可用变为可用且适合度 &gt; 0 的那一 tick 和当前技能（没有就是照常能出的各招）比一次。
 * 出手确认 EXECUTED 时把 Triggers 里的待定标签计数，并记 exec:&lt;候选&gt;。
 * 本挂载的 plannedAttackTick 转发运行中技能的确定出手时刻，仲裁器据此做盾 / 攻 lookahead（§5.5）。
 */
public final class MainSlot implements Skill {
    public record Candidate(String key, Skill skill, ProfParams prof) implements ActionPool.Entry {
        @Override
        public boolean watched() {
            return skill instanceof Answer;
        }

        @Override
        public SkillContext context(SkillContext parent, int order) {
            return parent.child(prof, Purpose.ATTACK, order);
        }
    }

    public interface Defence extends Skill {}
    /** 回应对手此刻动作的招：由做不到变成做得到时重比一次 */
    public interface Answer extends Skill {}

    /** SkillRun 参数：执行时被丢弃后已重试过一次 */
    private static final String RETRIED = "mainSlot.retried";

    private final String id;
    private final String prefsKey;
    private final ActionPool<Candidate> actions;
    private final ActionPool<Candidate>.Opportunities opportunities;
    private final Map<String, Double> defence;
    private final ResolvedProfile profile;
    private final Predicate<Snapshot> active;
    private boolean draftSelection;
    private SkillRun run;
    private Candidate cur;
    private SkillContext ctx;
    private SkillContext retryContext;
    private long retryBase;
    private Weights lastWeights;
    private Facts lastFacts;
    /** 完全体的贴身出手；没接为 null */
    private ItemExchange exchange;
    /** 上一 tick 够不着他 */
    private boolean away;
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
    private int chanceTarget = -1;
    private Footwork footwork = new Footwork(null);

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
        this.actions = new ActionPool<>(cands);
        this.opportunities = actions.new Opportunities();
        this.defence = actions.uniform(Defence.class);
        this.profile = profile;
        this.active = active;
        this.log = log;
    }

    /** 本兵的走位状态：这里比出来的各招净生命点，击退流 / 暴击流照着报值 */
    public MainSlot footwork(Footwork f) {
        footwork = f;
        return this;
    }

    public MainSlot exchange(io.github.noncontextual.playerecho.brain.data.ProfParams aim) {
        exchange = new ItemExchange(aim, profile);
        return this;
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
    public boolean ready(SkillContext c) {
        return true;
    }

    @Override
    public SkillRun start(SkillContext c) {
        throw new UnsupportedOperationException("MainSlot is mounted, not started");
    }

    /** 招式物品（hotbar_v2 §2）：运行中的候选报的那件（斧破盾的斧在背包时由 Brain 统一前奏取上来）；没在跑为 null */
    @Override
    public String moveItem(SkillContext c) {
        if (run == null || cur == null || yieldHands(c.snap)) return null;
        return cur.skill().moveItem(cur.context(c, ctx == null ? c.regOrder : ctx.regOrder));
    }

    /** GameTest 探针（AC-PARAM-7⑤）：每个普通决策点（槽 id，选中的候选；空集为 null） */
    public static java.util.function.BiConsumer<String, String> decisionProbe;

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

    private boolean yieldHands(Snapshot s) {
        return s.parallel != null && !handsCommitted();
    }

    public boolean handsCommitted() {
        return run != null && (cur.skill().interruptibility(run) != Interruptibility.ANY || cur.skill().commitment(ctx) > 0);
    }

    public Map<String, Integer> picks() {
        return picks;
    }

    public Selector selector() {
        return opportunities.selector();
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        return tick(r, c, out, null);
    }

    @Override public boolean drafts() { return draftSelection; }

    /** 本兵对各招的偏好与同一偏好在人群中心的值 */
    private record Weights(long revision, boolean defendOnly, Map<String, Double> own, Map<String, Double> centre) {}

    /** 会让各招的后果跳变、而在跑的那招自己不判失败的事实 */
    private record Facts(boolean shield, boolean webbed, boolean canSprint, boolean onGround, boolean falling) {
        static Facts of(Snapshot s) {
            var t = s.target();
            return new Facts(t.blocking || t.raising, t.webFeet || t.webHead, s.self.canSprint, s.self.onGround, s.self.fallDistance > 0);
        }
    }

    private record Selection(Weights weights, ChaseUtility.Prepared chase) {}

    @Override
    public Draft draft(SkillRun r, SkillContext c) {
        if (!draftSelection || decisionProbe != null || exchange != null && exchange.takes(c.snap)) return null;
        Snapshot s = c.snap;
        Snapshot.EnemyView target = s.target();
        if (target == null || !target.inReach && (!target.visible || target.dist > MeleeSkill.OUTSIDE_RANGE)) return null;
        long tick = s.tick;
        long revision = profile.revision();
        ContentRegistry registry = ContentRegistry.get();
        Candidate current = cur;
        Weights weights = weights(s);
        Facts facts = Facts.of(s);
        boolean comparing = run == null || clicked || !facts.equals(lastFacts);
        Selection selection = new Selection(weights, comparing ? ChaseUtility.prepare(c) : null);
        return out -> {
            if (s.tick != tick || s.target() != target || cur != current || decisionProbe != null
                    || profile.revision() != revision || ContentRegistry.get() != registry || !facts.equals(Facts.of(s))
                    || weights.defendOnly != s.combatDefendOnly) {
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
        if (exchange != null && exchange.takes(c.snap)) {
            if (run != null) cancel();
            return exchange.tick(r, c, out);
        }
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
        if (s.combatDefendOnly && cur != null && !defence.containsKey(cur.key())) cancel();
        actions.watch(c);
        if (yieldHands(s)) {
            if (run != null) cancel();
            return Status.RUNNING;
        }
        boolean inReach = active.test(s) && (!s.combatDefendOnly || t != null && t.visible && t.inReach);
        boolean springs = !inReach && engaged(s) && ChaseUtility.springs(c);
        if (t == null || !inReach && !springs && !near(s)) {
            away = true;
            return Status.RUNNING;
        }
        Weights weights = prepared == null ? weights(s) : prepared.weights;
        lastWeights = weights;
        opportunities.bind(c, r.regOrder(), weights.own, weights.centre);
        var chase = prepared == null ? null : prepared.chase;
        if (chase != null) footwork.compared(chase, s);
        Facts facts = Facts.of(s);
        boolean changed = opportunities.answered() | !facts.equals(lastFacts) | away;
        away = !inReach;
        if (inReach) lastFacts = facts;
        if (springs && run == null || (springs || changed && inReach) && run != null && cur.skill().interruptibility(run) == Interruptibility.ANY) {
            if (chase == null) chase = compare(c);
            Candidate best = opportunities.better(run == null ? null : cur, chase);
            if (best != null && (run == null || best != cur)) take(c, best);
        }
        int openings = opportunities.openings(cur, run, clicked, inReach);
        if (openings > 0) {
            if (chase == null) chase = compare(c);
            Candidate pick = opportunities.pick(openings, run == null ? null : cur, inReach, chase);
            if (pick != null && (run == null || pick != cur)) take(c, pick);
        }
        if (!inReach && (run == null || !cur.skill().continuesOutsideReach())) return Status.RUNNING;
        for (int pass = 0; pass < 2; pass++) {
            if (run == null && (!inReach || !select(c, chase))) return Status.RUNNING;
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
        opportunities.reset();
    }

    /** 选择器的失败记忆接入（backoff_audit_1207 §6.7 a8）：前提 = 目标 id、主手物品类、技能自己的字段 */
    private void bind(SkillContext c) {
        Snapshot.EnemyView t = c.snap.target();
        retryBase = AtomFailMemory.sig(t == null ? -1 : t.id, Objects.hashCode(c.snap.self.mainHandClass));
        if (retryContext == c) return;
        retryContext = c;
        selector().bind(new Selector.Retry(c.fails, k -> {
            Candidate candidate = actions.get(k);
            return candidate == null ? retryBase : AtomFailMemory.sig(retryBase, candidate.skill().retryPremise(c));
        }, k -> AtomFailMemory.RETRY_COST));
    }

    private void fail(Snapshot s) {
        if (log != null) {
            log.discard();
            log.count("fail:" + cur.key());
        }
        int cd = run != null && run.has(SkillRun.FAIL_COOLDOWN) ? (int) run.param(SkillRun.FAIL_COOLDOWN) : (int) profile.required("select.failCooldown");
        run = null;
        selector().failed(cur.key(), s.tick, Math.max(1, cd));
    }

    private Weights weights(Snapshot s) {
        long revision = profile.revision();
        Weights last = lastWeights;
        if (last != null && last.revision == revision && last.defendOnly == s.combatDefendOnly) return last;
        return new Weights(revision, s.combatDefendOnly, s.combatDefendOnly ? defence : profile.prefs(prefsKey),
                s.combatDefendOnly ? defence : profile.prefCentre(prefsKey));
    }

    private ChaseUtility.Prepared compare(SkillContext c) {
        var bids = ChaseUtility.prepare(c);
        footwork.compared(bids, c.snap);
        return bids;
    }

    /** 触及外也照看的范围：近战族打法在近战阶段（Snapshot.fight）、不在游击后撤、目标看得见且不远 */
    private static boolean near(Snapshot s) {
        return engaged(s) && s.target().dist <= MeleeSkill.OUTSIDE_RANGE;
    }

    private static boolean engaged(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return !s.combatDefendOnly && t != null && s.fight.melee() && !s.fight.retreat() && t.visible;
    }

    private boolean select(SkillContext c, ChaseUtility.Prepared chase) {
        Candidate pick = opportunities.pick(0, null, true, chase == null ? compare(c) : chase);
        if (pick != null) take(c, pick);
        else if (decisionProbe != null) decisionProbe.accept(id, null);
        return pick != null;
    }

    private void take(SkillContext c, Candidate pick) {
        if (DebugCat.CHASE.on) ModLog.LOG.info("[swing] t{} target={} pick={}", c.snap.tick, c.target().id, pick.key());
        if (!pick.skill().opportunistic()) {
            if (decisionProbe != null) decisionProbe.accept(id, pick.key());
        } else if (log != null) log.count("chance:" + pick.key());
        cur = pick;
        ctx = opportunities.context(pick);
        run = pick.skill().start(ctx);
        clicked = false;
        denials = 0;
        picks.merge(pick.key(), 1, Integer::sum);
    }
}
