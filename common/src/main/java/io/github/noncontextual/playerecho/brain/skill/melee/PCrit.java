package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 借力暴击 / 落地时机（docs/SKILLS.md §4.7 PCrit，techniques #25），机会候选（§6.5 E5），离开触及也继续（被打飞时对手常追上来）。
 * borrow（档 ≥ 2）：站在地上挨打被弹起（地面受击 vy = min(0.4, vy/2 + 0.4)），下落段、蓄力 ≥ 0.9、准星在目标上出手，不起跳也是暴击；
 * 原版暴击要求服务端非疾跑，所以先松 W 和疾跑键（无前进输入即停疾跑，tick 末发 STOP）。
 * counter（档 3）：我打飞的对手落地那一 tick 出手（只有地面受击才有竖直击退）；对手一直在空中、我蓄满够得着准星在，连续 counter.maxHold tick 就不再等落地。
 * 观察状态（离地前最后的着地高度、何时挨打）存在实例里（每兵一个实例），每次被问到时按快照更新。
 */
public final class PCrit extends TechniqueSkill implements ChaseUtility.Action {
    private static final String MODE = "mode", REACT = "react", READY_AT = "readyAt", LANDED = "landed", HELD = "held";
    private static final int BORROW = 0, COUNTER = 1;
    /** 挨打到判定机会的最长间隔 */
    static final int LAUNCH_WINDOW = 12;

    private long seen = Long.MIN_VALUE, groundTick = Long.MIN_VALUE, launchTick = Long.MIN_VALUE;
    private double groundY;
    private boolean targetAir;
    private long targetLand = Long.MIN_VALUE;
    private int targetId = -1;

    public PCrit(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 2, log, sprint);
    }

    @Override
    public String id() {
        return "pCrit";
    }

    @Override
    public boolean opportunistic() {
        return true;
    }

    @Override
    public boolean continuesOutsideReach() {
        return true;
    }

    /** 时机看这一跳，不等点击节奏 */
    @Override
    protected double usualClick(SkillContext c) {
        return 0;
    }

    /** 每 tick 至多一次：记着地高度、"着地时挨打"的 tick、对手落地的 tick */
    private void observe(SkillContext c) {
        Snapshot s = c.snap;
        if (s.tick == seen) return;
        boolean wasGround = groundTick >= s.tick - 1;
        seen = s.tick;
        if (s.self.freshHit && (s.self.onGround || wasGround)) launchTick = s.tick;
        if (s.self.onGround) {
            groundTick = s.tick;
            groundY = s.self.pos.y();
        }
        Snapshot.EnemyView t = s.target();
        if (t == null) {
            targetId = -1;
            return;
        }
        if (t.id != targetId) {
            targetId = t.id;
            targetAir = false;
        }
        if (targetAir && t.onGround) targetLand = s.tick;
        targetAir = !t.onGround;
    }

    /** 被弹起、还在空中、挨打不久、着地高度可信 */
    private boolean launched(SkillContext c) {
        Snapshot.SelfView s = c.self();
        long now = c.snap.tick;
        return !s.onGround && now - launchTick <= LAUNCH_WINDOW && launchTick >= groundTick - 1 && now - groundTick <= 20 && critCapable(s);
    }

    /** 落地前还剩几 tick：从离地高度与当前 vy 按原版空中运动（先移动，再 (v − 0.08) × 0.98）推算 */
    static int airLeft(double height, double vy) {
        double y = height, v = vy;
        for (int t = 1; t <= 40; t++) {
            y += v;
            v = io.github.noncontextual.playerecho.brain.core.Ballistics.nextFallVy(v);
            if (y <= 0) return t;
        }
        return 40;
    }

    /** 他落地那一 tick 我蓄满了、也够得着（HUM1223）：他按空中阻力漂，我在地上按疾跑追、在空中按空中阻力漂 */
    private boolean landsInReach(Snapshot.SelfView s, Snapshot.EnemyView t) {
        int land = airLeft(Math.max(0, t.pos.y() - groundY), t.estVel.y());
        double drift = io.github.noncontextual.playerecho.brain.core.Ballistics.airDrift(land), own = s.onGround ? 0 : drift;
        double gap = Math.hypot(t.pos.x() + t.estVel.x() * drift - s.pos.x() - s.vel.x() * own, t.pos.z() + t.estVel.z() * drift - s.pos.z() - s.vel.z() * own);
        if (s.onGround) gap -= RUN * land;
        return land + 1 >= ticksTo09(s) && gap <= io.github.noncontextual.playerecho.brain.core.Range.MELEE_REACH + HALF_BODY;
    }

    /** 原版疾跑每 tick 走的格数；玩家碰撞箱半宽 */
    static final double RUN = 0.28, HALF_BODY = 0.3;

    private boolean counterChance(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        return tier(c) >= 3 && !t.onGround && t.hurtTime > 0 && t.visible;
    }

    @Override
    public boolean ready(SkillContext c) {
        if (!capable(c)) return false;
        observe(c);
        return launched(c) || counterChance(c);
    }

    @Override
    public double suitability(SkillContext c) {
        if (!ready(c)) return 0;
        if (launched(c)) {
            Snapshot.SelfView s = c.self();
            int left = airLeft(Math.max(0, s.pos.y() - groundY), s.vel.y());
            int ready = ticksTo09(s);
            if (ready >= left) return 0;
            // MELEEBID1228
            if (!Double.isFinite(c.target().reachDist)) return 1;
            int fall = Math.max(Mechanics.ticksToFall(s.vel.y(), s.fallDistance), s.sprinting || s.usingItem ? 1 : 0);
            var edge = SprintHit.edgeView(c);
            double approach = Math.max(Primitives.RUN, edge.approach());
            double gap = Math.min(edge.ahead(), Vec3.horizontalDistance(s.pos, c.target().pos) - HALF_BODY);
            for (int i = Math.max(ready, fall); i < left; i++)
                if (gap - approach * i - edge.inward() * Ballistics.airDrift(i) <= Range.MELEE_REACH) return 1;
            return 0;
        }
        return landsInReach(c.self(), c.target()) ? 1 : 0;
    }

    // OPEN1228
    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        var me = c.self();
        var skill = params(c);
        if (skill == null) return Double.NaN;
        int react = (int) Math.max(0, Math.round(skill.dist(REACT).sample(Rng.Centre.RNG)));
        if (launched(c)) {
            int fall = Math.max(Mechanics.ticksToFall(me.vel.y(), me.fallDistance), me.sprinting || me.usingItem ? 1 : 0);
            int at = Math.max(p.ready(), fall) + react;
            if (fall > 0 && react == 0 && ChaseUtility.timing(c, 0) == ChaseUtility.Timing.STRIKE)
                return me.sprinting ? p.sprint() : p.ground();
            if (at >= airLeft(Math.max(0, me.pos.y() - groundY), me.vel.y())) return -(double) at / Math.max(1, p.situation().cooldown());
            return p.strike(ChaseUtility.Option.CRIT, at, p.start(), 0);
        }
        if (!counterChance(c)) return Double.NaN;
        var t = c.target();
        int land = airLeft(Math.max(0, t.pos.y() - groundY), t.estVel.y());
        int limit = (int) skill.need("counter.maxHold");
        int at = land + react;
        if (onTarget(c)) {
            at = Math.min(at, p.ready() + limit);
            if (react == 0 && ChaseUtility.timing(c, Math.min(land, limit)) == ChaseUtility.Timing.STRIKE) at = 0;
        }
        at = Math.max(at, Math.max(p.ready(), me.usingItem ? 1 : 0));
        var hit = ChaseUtility.atContact(me, c.snap.mace.height(me.pos.y()), at, false);
        return p.strike(hit, at, p.start(), 0);
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        observe(c);
        r.param(MODE, launched(c) ? BORROW : COUNTER);
        r.param(REACT, Math.max(0, Math.round(params(c).dist(REACT).sample(c.rng))));
        return r;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (c.target() == null || weapon(c) == null) return Status.FAILURE;
        observe(c);
        return r.param(MODE) == BORROW ? borrow(r, c, out) : counter(r, c, out);
    }

    private Status borrow(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot.SelfView s = c.self();
        if (s.onGround || !critCapable(s)) return Status.FAILURE;
        // 松 W、松疾跑（压过疾跑尾段按回和旧接近段的走路）：服务端疾跑时出手不是暴击
        out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.SPRINT, false));
        // 盾举着：下一 tick 就进窗口时报计划，仲裁器提前一 tick 松盾（HUM1223）
        r.plannedAttack = s.usingItem && s.vel.y() <= 0.08 && s.attackProgress + s.attackPerTick >= 0.9f ? c.snap.tick + 1 : IntentOwner.NO_PLAN;
        boolean window = s.fallDistance > 0 && !s.sprinting && s.attackProgress >= 0.9f;
        if (!window && r.param(REACT) == 0 && ChaseUtility.timing(c, 0) == ChaseUtility.Timing.STRIKE)
            return strike(r, c, out, "pCrit:borrow");
        if (window && !r.has(READY_AT)) r.param(READY_AT, c.snap.tick);
        if (!window || c.snap.tick < r.param(READY_AT) + r.param(REACT) || !aimed(r, c)) {
            hold(r, weapon(c), out);
            return Status.RUNNING;
        }
        return strike(r, c, out, "pCrit:borrow");
    }

    private Status counter(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot.EnemyView t = c.target();
        r.plannedAttack = c.self().usingItem && !t.onGround && airLeft(Math.max(0, t.pos.y() - groundY), t.estVel.y()) <= 1 ? c.snap.tick + 1 : IntentOwner.NO_PLAN;
        if (!t.onGround) {
            if (t.hurtTime == 0 && c.snap.tick - r.startTick > 30) return Status.FAILURE;
            // sword_092 D3：等的是落地那一下，对手一直在空中时不压住满蓄力的出手——蓄满、够得着、准星对上连续 counter.maxHold tick 就直接出手
            int held = c.self().attackProgress >= 0.9f && t.inReach && onTarget(c) ? (r.has(HELD) ? (int) r.param(HELD) : 0) + 1 : 0;
            r.param(HELD, held);
            int left = (int) params(c).need("counter.maxHold") + 1 - held;
            if (left <= 0 || held > 0 && r.param(REACT) == 0 && ChaseUtility.timing(c,
                    Math.min(left, airLeft(Math.max(0, t.pos.y() - groundY), t.estVel.y()))) == ChaseUtility.Timing.STRIKE)
                return strike(r, c, out, "pCrit:counterNow");
            hold(r, weapon(c), out);
            return Status.RUNNING;
        }
        if (!r.has(LANDED)) r.param(LANDED, targetLand == c.snap.tick ? c.snap.tick : c.snap.tick - 1);
        // 落地后 2 tick 内出手：END 决策在下一 tick HEAD 执行，所以最晚在 LANDED + 1 决策
        if (c.snap.tick - r.param(LANDED) > 1) return Status.FAILURE;
        if (c.self().attackProgress < 0.9f || c.snap.tick < r.param(LANDED) + r.param(REACT) || !aimed(r, c)) {
            hold(r, weapon(c), out);
            return Status.RUNNING;
        }
        return strike(r, c, out, "pCrit:counter");
    }

    /** 准星此刻对上（不动 aimed 的耐心计数：落地那一下照旧按 aimed 等） */
    private boolean onTarget(SkillContext c) {
        Snapshot.EnemyView t = c.target();
        if (io.github.noncontextual.playerecho.brain.core.ItemAttack.aimed(t)) return true;
        // F6f：同 MeleeSkill.aimed 的容差路（F6c），按外推后的碰撞箱判，不再用以贴边瞄点为圆心的圆
        return !t.allyInCrosshair
                && io.github.noncontextual.playerecho.brain.skill.melee.AimTrack.onBox(c, aimPoint(c), aim.need("leadTicks"));
    }

    private Status strike(SkillRun r, SkillContext c, IntentSink out, String tag) {
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (c.self().usingItem) {
            hold(r, weapon(c), out);
            release(r, out);
            return Status.RUNNING;
        }
        // subPriority 1：被打飞到触及外时旧接近段每 tick 写选格，同为 MAIN、0 时它的挂载在前、会把出手捆整捆挤掉
        if (!hit(r, c, weapon(c), out, io.github.noncontextual.playerecho.brain.core.Button.CLICK, ItemAttack.Basis.SEEN, 1)) {
            hold(r, weapon(c), out);
            return Status.RUNNING;
        }
        tag(tag);
        afterClick(c);
        return Status.SUCCESS;
    }
}
