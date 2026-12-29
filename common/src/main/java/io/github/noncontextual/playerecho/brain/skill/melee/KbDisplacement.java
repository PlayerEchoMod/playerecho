package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.ItemAttack;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Flick;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;

/**
 * 击退方向偏转（docs/SKILLS.md §4.7 KbDisplacement，techniques #44）：疾跑满蓄力出手的附加击退（knockbackTarget）方向取攻击者上一 tick 末的 yaw，
 * 攻击包不带朝向；基础 0.4 的击退由 LivingEntity.damage 按攻击者位置给，不受朝向影响。所以只在疾跑出手时偏，最后方向约偏 0.7θ。
 * 出手前 wtapTicks tick 起按 W + 疾跑；出手前一 tick 把朝向偏 θ；出手那一 tick 在疾跑就用 Flick 左键（准星按甩回对手的朝向判定），
 * 同捆把视角转回对手。θ 的正负：档 1 随机；档 ≥ 2 让对手被推向自己横移的那一侧（留在正前方）。原版 yaw 增大 = 向右转。
 */
public final class KbDisplacement extends TechniqueSkill implements ChaseUtility.Action {
    private static final String THETA = "theta", DEADLINE = "deadline";
    /** 上一 tick 的偏转算生效的容差上限（度），不超过 |θ| / 2 */
    static final double TOLERANCE = 4;
    /** 到出手时刻后等这么久仍出不了手就放弃；CALIB1212（utility_unify_1211.md）：原 12 被顶满，先翻倍再复量 */
    static final int GIVE_UP = 24;
    /** 出手前按住 W + 疾跑的 tick 数（同 SprintHit 的 共用段 wtapTicks） */
    static final int WTAP = 3;

    public KbDisplacement(ProfParams aim, TierTable tiers, Triggers log, SprintHit sprint) {
        super(aim, tiers, 1, log, sprint);
    }

    @Override
    public String id() {
        return "kbDisplacement";
    }

    @Override
    public boolean ready(SkillContext c) {
        return capable(c) && c.target().inReach && c.target().visible && c.self().canSprint;
    }

    // MELEEBID1228
    @Override
    public double bid(ChaseUtility.Prepared p, SkillContext c) {
        double theta = magnitude(params(c), Rng.Centre.RNG);
        int turn = Math.max(0, p.situation().due() - 1) + ChaseUtility.turn(c, theta);
        int at = Math.max(p.ready(), turn);
        return p.strike(ChaseUtility.Option.SPRINT, at, p.start(), Math.toRadians(theta));
    }

    private static double magnitude(ProfParams p, Rng rng) {
        return p.need("maxDeg") * (0.5 + 0.5 * rng.nextDouble());
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = super.start(c);
        ProfParams p = params(c);
        double mag = magnitude(p, c.rng);
        int side;
        Snapshot.SelfView s = c.self();
        double b = Math.toRadians(Ballistics.yawTo(s.eye, c.target().eye));
        double left = s.vel.x() * Math.cos(b) + s.vel.z() * Math.sin(b);
        if (tier(c) >= 2 && Math.abs(left) > 0.02) side = left > 0 ? -1 : 1;
        else side = c.rng.nextBoolean() ? 1 : -1;
        r.param(THETA, side * mag);
        return r;
    }

    /** 从 from 看向 to 的原版 yaw（度） */
    /** 瞄准点绕自己眼睛的竖轴转 theta 度（水平距离、高度差不变） */
    static Vec3 rotated(Vec3 eye, Vec3 at, double theta) {
        double dx = at.x() - eye.x(), dz = at.z() - eye.z();
        double h = Math.hypot(dx, dz);
        double yaw = Math.toRadians(Ballistics.yawTo(eye, at) + theta);
        return new Vec3(eye.x() - Math.sin(yaw) * h, at.y(), eye.z() + Math.cos(yaw) * h);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        observeAttack(c);
        if (c.target() == null || weapon(c) == null) return Status.FAILURE;
        Snapshot.SelfView s = c.self();
        Snapshot.EnemyView t = c.target();
        Object weapon = weapon(c);
        double theta = r.param(THETA);
        // 档 ≥ 2：横移每 8–20 tick 换向，开始时定的那一侧到出手时常已反过来（vexbot_mpr_1116 §3.3 实测同侧 13 / 22）——出手前每 tick 按此刻的横移重定正负
        if (tier(c) >= 2) {
            double b = Math.toRadians(Ballistics.yawTo(s.eye, t.eye)), left = s.vel.x() * Math.cos(b) + s.vel.z() * Math.sin(b);
            if (Math.abs(left) > 0.02 && Math.signum(theta) != (left > 0 ? -1 : 1)) r.param(THETA, theta = -theta);
        }
        Vec3 aim = aimPoint(c);
        int due = ticksToClick(r, c);
        // 偏的是疾跑附加击退：出手前几 tick 就按住 W + 疾跑
        boolean run = s.canSprint && !s.usingItem && due <= WTAP;
        if (due > 1) {
            hold(r, weapon, out);
            if (run) runKeys(r, out);
            r.plannedAttack = c.snap.tick + due;
            return Status.RUNNING;
        }
        // θ 小时容差跟着缩，免得"没偏"也落在容差里
        boolean displaced = Math.abs(Angles.wrap(s.yaw - Ballistics.yawTo(s.eye, aim)) - theta) <= Math.min(TOLERANCE, Math.abs(theta) / 2);
        if (due == 1 || !displaced || !s.sprinting || s.usingItem || !t.inReach || !t.visible) {
            if (due <= 0) {
                // 出手时刻（第一次 due ≤ 0 的 tick）起等满 GIVE_UP tick，第 GIVE_UP tick 放弃
                if (!r.has(DEADLINE)) r.param(DEADLINE, c.snap.tick + GIVE_UP);
                if (c.snap.tick >= r.param(DEADLINE)) return Status.FAILURE;
            }
            out.submit(Intent.of(r).put(Channel.LOOK, new Aim(rotated(s.eye, aim, theta))));
            hold(r, weapon, out);
            if (run) runKeys(r, out);
            if (s.usingItem) release(r, out);
            r.plannedAttack = c.snap.tick + Math.max(1, due);
            return Status.RUNNING;
        }
        r.plannedAttack = c.snap.tick;
        if (!hit(r, c, weapon, out, new Flick(aim), ItemAttack.Basis.FLICK, 0)) {
            hold(r, weapon, out);
            return Status.RUNNING;
        }
        out.submit(Intent.of(r).put(Channel.LOOK, new Aim(aim)));
        tag("kbDisplacement");
        afterClick(c);
        return Status.SUCCESS;
    }
}
