package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

/**
 * 持续瞄准（BASELINE），按延迟视图和 leadTicks 外推碰撞箱。
 * 出手阶段由 MAIN 的视角申请覆盖。
 */
public final class AimTrack extends ControlSkill {
    @Override
    public String id() {
        return "aimTrack";
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.BASELINE, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        boolean track = t != null && (t.visible && (s.fight.engage() || s.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT)
                || s.fight.phase == Snapshot.FightView.Phase.APPROACH);
        if (!track) return Status.RUNNING;
        Aim aim = s.frameAim;
        if (aim == null) aim = freeze(c).compute();
        out.submit(Intent.of(r).put(Channel.LOOK, loose(c, t, aim)));
        return Status.RUNNING;
    }

    private boolean chasing = true;

    /** REAL1225 §6 */
    private Aim loose(SkillContext c, Snapshot.EnemyView t, Aim aim) {
        var self = c.snap.self;
        double far = Math.max(0, Math.min(1, (t.dist - 6) / 4));
        double slack = c.habit == null || far == 0 || !self.onGround ? 0 : c.habit.need("aim.farSlack") * far
                * Math.max(0, Math.min(1, 3 - c.habit.required("tier.aim")));
        if (slack <= 0) {
            chasing = true;
            return aim;
        }
        Vec3 d = aim.at().sub(self.eye);
        double off = Math.hypot(Angles.wrap(self.yaw - Ballistics.yawTo(d.x(), d.z())), self.pitch - Ballistics.pitchTo(d.x(), d.y(), d.z()));
        chasing = off > slack * (chasing ? 0.3 : 1);
        return chasing ? aim : Aim.steady(self.eye.add(Ballistics.direction(self.yaw, self.pitch).scale(8)));
    }

    /** docs/design/perf_parallel_decide.md §1.2 */
    public static Frame freeze(SkillContext c) {
        var t = c.target();
        if (t == null) return null;
        return new Frame(c.snap.self.eye, selfShift(c), t.pos, t.lead(),
                t.viewDelay, c.prof.need("leadTicks"), physics(c), t.onGround, t.gliding,
                c.snap.mace.groundY, t.height(), t.webFeet, t.webHead, t.exposed);
    }

    public record Frame(Vec3 selfEye, Vec3 shift, Vec3 targetFeet, Vec3 velocity, int delay,
                        double lead, boolean physics, boolean grounded, boolean gliding,
                        double groundY, double height, boolean webFeet, boolean webHead, int exposed) {
        public Aim compute() {
            var feet = project(targetFeet, velocity, delay, lead, physics, grounded, gliding, groundY);
            var eye = shift == Vec3.ZERO ? selfEye : selfEye.add(shift);
            var at = exposed != Snapshot.EnemyView.BODY_NONE ? Snapshot.EnemyView.bodyPoint(eye, feet, height, exposed)
                    : Snapshot.EnemyView.boxPoint(eye, feet, height, webFeet, webHead);
            if (shift != Vec3.ZERO) at = at.sub(shift);
            return tracking(selfEye, targetFeet, at, feet.sub(shift), height);
        }
    }

    /**
     * 跟着当前目标瞄 at（F6c）：tolDeg 照旧取碰撞箱半宽在中心水平距离处的角半径（决定 AimModel 的跟踪漂移大小，不变），
     * 视觉修正的"准星在目标外"按外推后的碰撞箱（predictedFeet，含 F6b 的自身前置平移）在屏幕上的范围判
     */
    public static Aim track(SkillContext c, Vec3 at, double lead) {
        return track(c, c.snap.target(), at, lead);
    }

    /** 同上，瞄指定的敌人 */
    public static Aim track(SkillContext c, Snapshot.EnemyView t, Vec3 at, double lead) {
        Snapshot s = c.snap;
        Vec3 feet = predictedFeet(c, t, lead).sub(selfShift(c));
        return tracking(s.self.eye, t.pos, at, feet, t.height());
    }

    private static Aim tracking(Vec3 eye, Vec3 target, Vec3 at, Vec3 feet, double height) {
        double tol = Aim.angularRadius(0.3, Math.hypot(target.x() - eye.x(), target.z() - eye.z()));
        return Aim.track(at, tol, Aim.boxAround(eye, at, feet, 0.3, height));
    }

    /** 外推后的碰撞箱在屏幕上相对"看向 at"的范围（F6c）；眼睛在箱子水平投影内时为 null */
    public static Aim.Box box(SkillContext c, Vec3 at, double lead) {
        return box(c, c.snap.target(), at, lead);
    }

    private static Aim.Box box(SkillContext c, Snapshot.EnemyView t, Vec3 at, double lead) {
        Snapshot s = c.snap;
        Vec3 feet = predictedFeet(c, t, lead).sub(selfShift(c));
        return Aim.boxAround(s.self.eye, at, feet, 0.3, t.height());
    }

    /** 当前朝向的准星落在外推后的碰撞箱上（兵自己看到的；F6c 出手门的容差路）；眼睛在箱子水平投影内时为 true */
    public static boolean onBox(SkillContext c, Vec3 at, double lead) {
        return onBox(c, c.snap.target(), at, lead);
    }

    public static boolean onBox(SkillContext c, Snapshot.EnemyView t, Vec3 at, double lead) {
        Aim.Box b = box(c, t, at, lead);
        if (b == null) return true;
        Snapshot.SelfView me = c.snap.self;
        Vec3 d = at.sub(me.eye);
        double yaw = Ballistics.yawTo(d.x(), d.z()), pitch = Ballistics.pitchTo(d.x(), d.y(), d.z());
        return b.contains(Angles.wrap(me.yaw - yaw), me.pitch - pitch);
    }

    /**
     * 碰撞箱上离自己最近的点，箱子外推 viewDelay − CLIENT_LAG + lead tick（AC-PRED-2）：aim 档 3 按原版物理（腾空目标有阻力与重力），
     * 档 0–2 匀速（原写法 nearestPoint，逐位不变）。
     * F6b 自身移动前置：转头下一 tick 才生效，那时自己已按上一 tick 的水平位移又走了一步；瞄点按那时的眼睛 e' = e + d 取，再平移 −d
     * 交给输入层（输入层从当前眼睛换算朝向，平移后得到的朝向 = 从 e' 看真瞄点的朝向）。d = selfLead × SelfView.lastMove，selfLead 按 tier.aim
     * 取 aim 档表（档 3 1.0、档 2 0.5、档 1 0）；d = 0 时与改前逐位相同
     */
    public static Vec3 predictedPoint(SkillContext c, Snapshot.EnemyView t, double lead) {
        Snapshot s = c.snap;
        Vec3 d = selfShift(c);
        Vec3 eye = d == Vec3.ZERO ? s.self.eye : s.self.eye.add(d);
        Vec3 at = t.boxPoint(eye, predictedFeet(c, t, lead));
        return d == Vec3.ZERO ? at : at.sub(d);
    }

    /** predictedPoint 外推到的碰撞箱脚下位置（档 3 物理、档 0–2 匀速，同 nearestPoint 的外推） */
    public static Vec3 predictedFeet(SkillContext c, Snapshot.EnemyView t, double lead) {
        return project(t.pos, t.lead(), t.viewDelay, lead, physics(c), t.onGround, t.gliding, c.snap.mace.groundY);
    }

    private static boolean physics(SkillContext c) {
        return c.habit != null && !(c.habit.required("tier.aim") < 3);
    }

    private static Vec3 project(Vec3 feet, Vec3 velocity, int delay, double lead, boolean physics, boolean grounded,
                                boolean gliding, double groundY) {
        double k = Math.max(0, delay - Snapshot.EnemyView.CLIENT_LAG + lead);
        return physics ? MaceKit.physics(feet, velocity, grounded, gliding, groundY, k) : feet.add(velocity.scale(k));
    }

    /** F6b：本兵按 tier.aim 前置自己移动的位移（没有习惯、没有该档或没在动为 Vec3.ZERO） */
    public static Vec3 selfShift(SkillContext c) {
        Vec3 m = c.snap.self.lastMove;
        if (c.habit == null || m == null || m.x() == 0 && m.z() == 0) return Vec3.ZERO;
        var aim = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("aim");
        var p = io.github.noncontextual.playerecho.brain.skill.TierLerp.of(q -> aim.tier(String.valueOf(q)), c.habit, "aim", 2, aim.maxTier);
        double f = p == null ? 0 : p.need("selfLead");
        return f <= 0 ? Vec3.ZERO : m.scale(f);
    }
}
