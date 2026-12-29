package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WeaponProfile;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;


/**
 * 近战卡边距（docs/SKILLS.md §4.7 KeepRange 近战用途，techniques #5），常驻控制器。每个出手周期（自己挥一次手开始）按习惯 keepRange.use 抽一次做不做：
 * WAIT 段把距离保持在本周期的等待距离（对手触及外的边缘），出手剩余 ≤ 进场 tick 后 ADVANCE 进到出手距离并保持，出手由 MainSlot 当前技能完成；
 * 等的时候每 tick 比往外、停、往里各要挨几刀、误多少出手（{@link Exchange}），分不出高下才照本兵的等待距离走。
 * WAIT 在 MAIN、subPriority 1：压过旧接近段与 Strafe，压不过挂载在前的疾跑尾段
 * （试过压过尾段：卡边距的周期不再续疾跑，开发服 20 tick 内不重置率升到 0.41，偏离真人 0.22），
 * 这一段另申请松右键（举盾移动 ×0.2，退不出对手触及；对手出手将满时 ShieldUse 的 REFLEX 举盾照常压过它），
 * ADVANCE 在 PARALLEL、subPriority 1（只压过 Strafe）。出手剩余按自己冷却到 0.9 推算（不读 MainSlot 的 k，§2.3）。状态在实例里（每兵一个实例）。
 */
public final class KeepRange implements Skill {
    /** 径向死区、进场速度估计（格 / tick） */
    static final double DEADBAND = 0.15, ADVANCE_SPEED = 0.22;

    private final TierTable tiers;
    private final Triggers log;
    /** 本周期做不做、是否已计数、是否还在 WAIT、等待距离 */
    private boolean active, counted, waiting;
    private double wait;
    /** 横移方向与换向倒计时 */
    private int dir = 1, dirLeft;
    /** 当前交战的目标；换人或门控失效时上面的状态全部作废 */
    private int targetId = -1;
    /** 本周期 WAIT 段距离的累计 */
    private double waitSum;
    private int waitN;

    public KeepRange(TierTable tiers, Triggers log) {
        this.tiers = tiers;
        this.log = log;
    }

    /** 本兵的近战走位状态（R4-10；null = 改前行为）：击退流控距时卡边距整段让出，距离由 SprintHit 管 */
    private Footwork footwork;

    public KeepRange footwork(Footwork f) {
        this.footwork = f;
        return this;
    }

    @Override
    public String id() {
        return "keepRange";
    }

    private ProfParams params(SkillContext c) {
        int t = (int) c.habit.required("tier.keepRange");
        return t < 1 ? null : io.github.noncontextual.playerecho.brain.skill.TierLerp.at(tiers, c.habit.required("tier.keepRange"));
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        return params(c) != null && t != null && t.visible && s.fight.melee() && !s.fight.retreat() && !s.steeringOnly
                && (!s.self.usingItem || ItemIds.SHIELD.equals(s.self.activeItem))
                && (held(s) != null || Arms.main(s, c.habit) != null);
    }

    private static WeaponProfile held(Snapshot s) {
        if (!Double.isFinite(s.target().reachDist)) return null;
        var held = s.mace.weapon(s.inv.selected);
        return held != null && held.piercing() ? held : null;
    }

    @Override
    public double suitability(SkillContext c) {
        return ready(c) ? 1 : 0;
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.MAIN, c.regOrder, c.snap.tick, null);
    }

    /** 本周期是否在卡边距（测试 / 统计） */
    public boolean active() {
        return active;
    }

    /** 周期边界（自己挥手）：结算上一周期，抽本周期 */
    private void newCycle(SkillContext c, ProfParams p) {
        endCycle();
        active = c.rng.nextDouble() < c.habit.required("keepRange.use");
        counted = false;
        waiting = true;
        wait = c.habit.num("keepRange.waitDistance", 3.6) + c.rng.nextGaussian() * p.need("waitSd");
        if (log != null) log.flag("keepRange", active);
    }

    private void endCycle() {
        if (counted && waitN > 0 && log != null) log.sample("keepRange.waitDistance", waitSum / waitN);
        waitSum = 0;
        waitN = 0;
    }

    /** 换目标或门控失效：周期、统计标志一起作废，不带进下一次交战 */
    private void reset() {
        endCycle();
        active = counted = waiting = false;
        if (log != null) log.flag("keepRange", false);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        int tid = t == null ? -1 : t.id;
        // 4l：绕向包围方位时不卡边距（卡边距会让绕的兵停在它身后 3.6 格）
        // 朝目标挖路时（挖栏杆 / 墙）不卡边距：等待段的左右横移会把挖路的兵带着沿栏杆走（TODO 4x，AC-KIT-2）
        boolean ok = ready(c) && !s.encircle.encircling && !s.host.opening && !(footwork != null && footwork.knock(s.tick));
        if (!ok || tid != targetId) {
            if (active || counted) reset();
            targetId = tid;
            if (!ok) return Status.RUNNING;
        }
        ProfParams p = params(c);
        if (s.report.swung) newCycle(c, p);
        if (--dirLeft <= 0) {
            dir = c.rng.nextBoolean() ? 1 : -1;
            // 换向间隔：每兵 keepRange.flipMid（中位 14 = 原来 8–20 的中点）± 6 tick
            int mid = (int) Math.round(c.habit.required("keepRange.flipMid"));
            dirLeft = Math.max(2, mid - 6) + c.rng.nextInt(13);
        }
        var weapon = held(s);
        int due = weapon == null ? TechniqueSkill.ticksTo09(s.self) : Exchange.due(c, weapon);
        if (weapon == null && (!active || footwork != null && footwork.waitTick() == s.tick)) return Status.RUNNING;
        double dist = weapon == null ? t.dist : t.reachDist;
        double hit = weapon == null ? c.habit.required("spacing.hitDistance") : Exchange.edge(weapon);
        double goalWait = weapon == null ? wait : Math.max(Exchange.circle(c, weapon), wait + t.maxReach() - Range.MELEE_REACH);
        int advance = (int) Math.ceil(Math.max(0, dist - hit) / ADVANCE_SPEED) + 1;
        if (waiting && due <= advance) waiting = false;
        Vec3 to = t.pos.sub(s.self.pos);
        double h = Math.hypot(to.x(), to.z());
        if (h < 1e-6) return Status.RUNNING;
        double fx = to.x() / h, fz = to.z() / h;
        double goal = waiting && active ? goalWait : hit;
        int radial = dist < goal - DEADBAND ? -1 : dist > goal + DEADBAND ? 1 : 0;
        if (weapon != null) {
            radial = Exchange.step(c, weapon, due, radial);
            if (radial > 0 && !t.inReach) return Status.RUNNING;
        } else if (waiting && s.self.onGround && Double.isFinite(t.reachDist)) {
            radial = Exchange.step(s, due, hit, goalWait, radial);
        }
        double lateral = radial == 0 ? 1 : 0.4;
        Steer st = Footwork.lane(c, fx, fz, radial, dir * lateral, due, false);
        if (waiting || weapon != null) {
            if (!counted) {
                counted = true;
                if (log != null) log.count("keepRange");
            }
            waitSum += t.dist;
            waitN++;
            out.submit(Intent.of(r).subPriority(1).put(Channel.MOVE_PLANAR, st).put(Channel.SPRINT, false));
            if (weapon == null || ItemIds.SHIELD.equals(s.self.activeItem)) lowerShield(r, s, out);
        } else {
            // 进场只走不疾跑：跳劈出手时服务端要非疾跑；疾跑一击自己会在出手前 3 tick 续疾跑（MAIN，压过这里）
            out.submit(Intent.of(r).band(Band.PARALLEL).subPriority(1).put(Channel.MOVE_PLANAR, st).put(Channel.SPRINT, false));
        }
        return Status.RUNNING;
    }

    /**
     * 另一捆松右键（每 tick 都申请，压住 ShieldUse 的常态举盾，免得一 tick 举一 tick 放）：与移动分开，REFLEX 举盾拿走右键时移动照样生效
     */
    private static void lowerShield(SkillRun r, Snapshot s, IntentSink out) {
        if (s.host.fightPath != null) return;
        if (s.parallel == null || ItemIds.SHIELD.equals(s.self.activeItem))
            out.submit(io.github.noncontextual.playerecho.brain.core.UseAtom.release(r).subPriority(1));
    }
}
