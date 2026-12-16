package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.StepAtom;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.AttackAtom;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique;
import io.github.noncontextual.playerecho.brain.skill.escape.SprintKnockbackGap;

import java.util.Set;
import java.util.function.Supplier;

/**
 * 出一手开窗口（11-05 夜 D4，AI 助手代定（11-05 夜，作者授权））：接回旧版「拉开失败 → 出一手（对手受击硬直开窗口）→ 开吃」（first_principles_1104 S2-1 的
 * RetreatGap「拉开失败欠一次出手」），作为回血的一个拉开做法；不动 needs.json 权重。宿主 EscapeSlot（被选中才做，做完回报交回需要层）。
 * <ul>
 * <li>只服务回血（避险要的是距离，不是开吃窗口）；兜底层 3、回血下 4：比步行后撤高一层——后撤可行时不进抽签，后撤失败（失败记忆）或不可行才轮到它。</li>
 * <li>可行（只看手段）：在地上、目标看得见且在触及内、开吃窗口还没出现；服务回血另要直接回血手段（GapTechnique，C5）。</li>
 * <li>做法：看着对手、换到近战武器（有的话），冷却满且准星对上就打一下（AttackAtom 确认打中才算，同 D5）；打中后背离对手退（同 RetreatGap 的方向与视角），
 *   对手受击硬直（hurtTime）期间拉到本兵近门外 = 开吃窗口（Sustain.gap）。</li>
 * <li>成功：窗口出现、对手离开 enemyNear、或目标没了 / 看不见了。失败：出手阶段 STRIKE_TICKS 内没打中、连着两下打空、打中后硬直过去（HURT tick）仍没窗口。</li>
 * <li>准星（R3-11）：出手用 AttackAtom.Basis.SEEN，准星由技能判——同 SprintKnockbackGap.aimed（服务端准星在它身上，或朝向偏差 ≤ 碰撞箱角半径）；
 *   原先冷却满就点，不看朝向，打空算一次 miss。视角按碰撞箱角半径跟（SprintKnockbackGap.look）。</li>
 * </ul>
 * 不抽随机数。实例状态每兵一份
 */
public final class HitGap extends GapTechnique {
    enum Phase { STRIKE, BACK }

    /** 出手的冷却线（同 SprintKnockbackGap.READY） */
    static final float READY = 0.9f;
    /** 出手阶段的兜底（tick），CALIB1212（utility_unify_1211.md）：实测最长 × 2 */
    static final int STRIKE_TICKS = 46;
    /** 原版受击硬直（tick）：打中后这么久还没窗口 = 这一手没打出空档 */
    static final int HURT = 10;
    private static final Range NONE = new Range(0, 0);
    private final Supplier<BlockGrid> grid;
    private final ProfParams eat;
    private final StepAtom step = new StepAtom();
    private final AttackAtom hit = new AttackAtom(null);
    private Phase phase = Phase.STRIKE;
    private long phaseAt, hitAt;
    private int targetId = -1, misses;
    /** 打了一下、还在等它的效果回报 */
    private boolean awaiting;
    /** 本 tick 做了什么（[knock] 诊断行）*/
    private String act = "-";

    /** grid：本 tick 的只读网格，退的方向避开墙 / 悬崖（同 RetreatGap）；null = 直线远离 */
    public HitGap(Supplier<BlockGrid> grid, ProfParams eat) {
        super(WALK_EXPOSURE, null);
        this.grid = grid;
        this.eat = eat;
    }

    @Override
    public String id() {
        return "gap:hit";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of();
    }

    @Override
    public Need serves() {
        return Need.HEAL;
    }

    @Override
    public boolean servesNeed(Need n) {
        return n == Need.HEAL;
    }

    /** 开吃窗口（同 Sustain 开吃的空档 gap） */
    private boolean window(Snapshot.EnemyView t, SkillContext c) {
        return Sustain.gap(t, c.prof != null ? c.prof : eat, c.habit);
    }

    @Override
    protected boolean means(SkillContext c) {
        Snapshot.SelfView me = c.snap.self;
        if (!me.onGround || me.inWater || me.climbing || me.vehicle || me.gliding) return false;
        Snapshot.EnemyView t = c.snap.target();
        // 对手脚在网里：击退被网吃掉（design/web_play.md §1.1），出一手开不出窗口
        return t != null && t.visible && t.inReach && !t.webFeet && !window(t, c);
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
    public Interruptibility interruptibility(SkillRun r) {
        return Interruptibility.ANY;
    }

    @Override
    public SkillRun start(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        targetId = t == null ? -1 : t.id;
        phase = Phase.STRIKE;
        phaseAt = s.tick;
        hitAt = -1;
        misses = 0;
        awaiting = false;
        return new SkillRun(this, Purpose.ESCAPE, Band.ESCAPE, c.regOrder, s.tick, s.situation);
    }

    private Snapshot.EnemyView tracked(Snapshot s) {
        for (Snapshot.EnemyView e : s.targets) if (e.id == targetId) return e;
        Snapshot.EnemyView t = s.target();
        return t != null && t.id == targetId ? t : null;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        step.fails(c.fails);
        Phase before = phase;
        act = before == Phase.STRIKE ? "-" : "back";
        Status st = step(r, c, out);
        var d = SprintKnockbackGap.debug;
        // [knock] 诊断行（R3-11）：出手阶段每 tick、换阶段与结束时
        if (d != null && (before == Phase.STRIKE || phase != before || st != Status.RUNNING)) {
            String ph = before.name().toLowerCase(java.util.Locale.ROOT) + (phase != before ? "->" + phase.name().toLowerCase(java.util.Locale.ROOT) : "");
            d.accept(SprintKnockbackGap.line(id(), c.snap, tracked(c.snap), ph, act, hit.result(), misses, st));
        }
        return st;
    }

    private Status step(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        long now = s.tick;
        hit.observe(s);
        Snapshot.EnemyView t = tracked(s);
        if (t == null || !t.located() || t.dist > SituationTags.ENEMY_NEAR || window(t, c)) return Status.SUCCESS;
        switch (phase) {
            case STRIKE -> {
                // 上一下的效果回报了（AttackAtom 两 tick 内结掉）：打中转去退，打空 / 没执行再打一下，第二下也没中算失败
                if (awaiting && !hit.pending()) {
                    awaiting = false;
                    AtomResult res = hit.result();
                    if (res != null && res.done()) {
                        hitAt = now;
                        phase = Phase.BACK;
                        phaseAt = now;
                        RetreatGap.backOff(r, s, c, t, step, grid == null ? null : grid.get(), out);
                        return Status.RUNNING;
                    }
                    if (++misses >= 2) return Status.FAILURE;
                }
                if (now - phaseAt > STRIKE_TICKS) return Status.FAILURE;
                int slot = SprintKnockbackGap.weapon(s);
                Intent look = Intent.of(r).put(Channel.LOOK, SprintKnockbackGap.look(s, t)).put(Channel.MOVE_PLANAR, new Move(0, 0));
                if (slot >= 0 && s.inv.selected != slot) look.put(Channel.HOTBAR, new HotbarSlot(slot));
                out.submit(look);
                // 准星没对上不点（Basis.SEEN 的准星由技能判，AttackAtom 约定）：视角这 tick 继续转，下一 tick 再看
                if (!awaiting && (slot < 0 || s.inv.selected == slot) && t.inReach && s.self.attackProgress >= READY && !s.self.usingItem
                        && SprintKnockbackGap.aimed(s, t)) {
                    Intent click = hit.click(s, r, t, Button.CLICK, AttackAtom.Basis.SEEN);
                    if (click != null) {
                        out.submit(click);
                        awaiting = true;
                        act = "click";
                    }
                }
            }
            case BACK -> {
                if (now - hitAt > HURT) return Status.FAILURE;
                RetreatGap.backOff(r, s, c, t, step, grid == null ? null : grid.get(), out);
            }
        }
        return Status.RUNNING;
    }
}
