package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 地面绕背（docs/SKILLS.md §4.7 Backstab，techniques #23）：对手举盾时，看向他背后一点 W + 疾跑跑过去，
 * 进入背后半平面（攻击者相对格挡者头朝向的水平夹角 &gt; 90° + margin；原版盾只挡 ≤ 90°）后转回对手，准星在目标上且出手时刻到就出手。
 * 对手放下盾 → FAILURE（交回常规出手）；超过 MAX_TICKS → FAILURE。
 * 0.9.3 F5c（design/shield_axe_093.md）：对手一直转身跟着我时背后那一点跟着转，绕背就成了转圈的发动机——开始后对手朝向与「它 → 我」的夹角
 * 连续 &lt; TRACK_DEG 超过 ABANDON_TICKS tick 就放弃（失败记忆半衰期 ABANDON_COOLDOWN，对手不再跟转即可重选）；它跟得越久，绕到背后的把握越小（{@link #slips}）。
 */
public final class Backstab extends TechniqueSkill implements ChaseUtility.Action, MainSlot.Answer {
    private static final String SIDE = "side", MARGIN = "margin";
    static final int MAX_TICKS = 40;
    /** 背后那一点：离对手的距离、向一侧转的角度 */
    static final double BEHIND_DIST = 1.8, SIDE_DEG = 30;
    /** F5c：算「跟着我」的夹角上限、开始后跟满多少 tick 放弃、放弃后的失败冷却 */
    static final double TRACK_DEG = 60;
    static final int ABANDON_TICKS = 15, ABANDON_COOLDOWN = 100;
    /** F5c：对手朝向与「它 → 我」夹角连续 &lt; TRACK_DEG 的 tick 数（每 tick 由 MainSlot 的 watch 记，中间断一 tick 或换目标从头数） */
    private int tracked, trackTarget = -1;
    private long trackTick = Long.MIN_VALUE;

    public Backstab(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 2, log, sprint);
    }

    @Override
    public String id() {
        return "backstab";
    }

    @Override
    public boolean ready(SkillContext c) {
        return capable(c) && c.target().blocking && c.target().visible;
    }

    // MELEEBID1228
    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        watch(c);
        var skill = params(c);
        double margin = skill.need(MARGIN);
        if (behindAngle(c) > ShieldFront.BLOCK_ANGLE + margin) return p.ground();
        Vec3 left = behindPoint(c.target(), 1), right = behindPoint(c.target(), -1);
        if ("shorterSide".equals(skill.method()))
            return flank(p.situation(), c, sq(left, c.self().pos) <= sq(right, c.self().pos) ? left : right, margin);
        return (flank(p.situation(), c, left, margin) + flank(p.situation(), c, right, margin)) / 2;
    }

    private static double crossed(Vec3 from, Vec3 to, double yaw) {
        Vec3 n = Ballistics.direction(yaw, 0);
        double a = from.x() * n.x() + from.z() * n.z(), b = to.x() * n.x() + to.z() * n.z();
        return a <= 0 ? 0 : a / (a - b);
    }

    /** 走 ticks 这么久能不能甩开他的转身：他已经跟着我转了 tracked tick */
    private double slips(int ticks) {
        return ticks <= 0 ? 1 : (double) ticks / (ticks + tracked);
    }

    private double flank(ChaseUtility.Situation s, SkillContext c, Vec3 aim, double margin) {
        var t = c.target();
        Vec3 me = c.self().pos, from = me.sub(t.pos), to = aim.sub(t.pos);
        double fraction = Math.max(crossed(from, to, t.headYaw + margin), crossed(from, to, t.headYaw - margin));
        Vec3 at = me.add(aim.sub(me).scale(fraction));
        double speed = c.self().canSprint && !c.self().usingItem ? Primitives.RUN : 1 / Primitives.WALK;
        double yaw = Ballistics.yawTo(me, aim);
        int around = Math.max(ChaseUtility.turn(c, yaw - c.self().yaw), (int) Math.ceil(Vec3.horizontalDistance(me, at) / speed));
        int strike = Math.max(s.due(), around + ChaseUtility.turn(c, Ballistics.yawTo(at, t.pos) - yaw));
        return slips(around) * Math.min(1, s.remaining()) - (double) strike / Math.max(1, s.cooldown())
                - Exchange.risk(around - s.answerAt(), s.spread()) * s.counter();
    }

    @Override
    public void watch(SkillContext c) {
        long now = c.snap.tick;
        if (now == trackTick) return;
        Snapshot.EnemyView t = c.target();
        boolean cont = t != null && t.id == trackTarget && trackTick == now - 1;
        tracked = t != null && behindAngle(c) < TRACK_DEG ? (cont ? tracked + 1 : 1) : 0;
        trackTarget = t == null ? -1 : t.id;
        trackTick = now;
    }

    /** 对手此刻在跟着我转：不再跟转 = 放弃时的前提变了，立即可重选（backoff_audit_1207 §6.7 a11） */
    @Override
    public long retryPremise(SkillContext c) {
        watch(c);
        return tracked > 0 ? 1 : 0;
    }

    /** 开始后对手连续跟着我的 tick 数（开始前的不算） */
    int trackedSince(SkillRun r, SkillContext c) {
        return (int) Math.min(tracked, c.snap.tick - r.startTick + 1);
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        ProfParams p = params(c);
        int side;
        if ("shorterSide".equals(p.method())) {
            // 两侧各算一个背后点，取离我近的那一侧（直接比两条路，不靠转向符号约定）
            Snapshot.EnemyView t = c.target();
            Vec3 me = c.self().pos;
            side = sq(behindPoint(t, 1), me) <= sq(behindPoint(t, -1), me) ? 1 : -1;
        } else {
            side = c.rng.nextBoolean() ? 1 : -1;
        }
        r.param(SIDE, side);
        r.param(MARGIN, p.need(MARGIN));
        count("backstab:start");
        return r;
    }

    private static double sq(Vec3 a, Vec3 b) {
        double dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    /** 背后那一点：对手位置 − BEHIND_DIST × 头朝向，再绕对手向 side 转 SIDE_DEG */
    static Vec3 behindPoint(Snapshot.EnemyView t, int side) {
        double yaw = Math.toRadians(t.headYaw + side * SIDE_DEG);
        return new Vec3(t.pos.x() + Math.sin(yaw) * BEHIND_DIST, t.pos.y(), t.pos.z() - Math.cos(yaw) * BEHIND_DIST);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (!ready(c)) return Status.FAILURE;
        if (c.snap.tick - r.startTick > MAX_TICKS) return Status.FAILURE;
        watch(c);
        if (trackedSince(r, c) > ABANDON_TICKS) {
            r.param(SkillRun.FAIL_COOLDOWN, ABANDON_COOLDOWN);
            count("backstab:abandon");
            return Status.FAILURE;
        }
        Snapshot.EnemyView t = c.target();
        Object weapon = weapon(c);
        // 不在背后（或被对手转身甩出来）就跑向背后那一点
        if (behindAngle(c) <= ShieldFront.BLOCK_ANGLE + r.param(MARGIN)) {
            Vec3 p = behindPoint(t, (int) r.param(SIDE));
            out.submit(Intent.of(r).put(Channel.LOOK, new Aim(new Vec3(p.x(), c.self().eye.y(), p.z()))));
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Move(1, 0)).put(Channel.SPRINT, c.self().canSprint && !c.self().usingItem));
            hold(r, weapon, out);
            r.plannedAttack = IntentOwner.NO_PLAN;
            return Status.RUNNING;
        }
        // 到了背后：转回对手，下一 tick 准星生效再出手
        int due = ticksToClick(r, c);
        if (due > 0 || !aimed(r, c)) {
            out.submit(Intent.of(r).put(Channel.LOOK, io.github.noncontextual.playerecho.brain.skill.melee.AimTrack.track(c, aimPoint(c), aim.need("leadTicks"))));
            hold(r, weapon, out);
            r.plannedAttack = due > 0 ? c.snap.tick + due : IntentOwner.NO_PLAN;
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        trackTarget(r, c, out);
        if (c.self().usingItem) {
            hold(r, weapon, out);
            release(r, out);
            return Status.RUNNING;
        }
        strike(r, c, weapon, out);
        tag("backstab");
        afterClick(c);
        return Status.SUCCESS;
    }
}
