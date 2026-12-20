package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

import java.util.Set;

/**
 * 突进矛追击（docs/MACE.md §4.14；triple_swap §3.2 LungeSwap 的追击用途）：对手在触及外但在突进够得着的距离内时，
 * 朝对手起跳，离地后用长矛左键戳一下（STAB 包），Lunge 沿视线方向叠加水平冲量 0.458 × 等级 × cos(俯仰)；然后按 quickSwap 档的间隔切回主武器。
 * 只在空中戳（COUNTER1218）：地面摩擦 0.546 / tick，同一下在地上只滑出空中的三成。
 * 两种做法：sameTick（档 ≥ 2：切矛与左键同一 tick，满蓄力看切格前那件）与 hold（先拿矛，等长矛满蓄力再戳），每次按习惯
 * lungeSwap.methodPref.sameTick 抽。突进只来自原版附魔效果（没有传送、没有改速度）；饥饿值 ≤ 6、在水里、滑翔时原版不触发，门控先挡掉。
 */
public final class LungeChase implements Skill {
    /** 突进后多少 tick 才按新位置行动：服务端立即生效，真人等 1 个 RTT 收到速度包（triple_swap §3.2 rttTicks，AI 助手代定 1） */
    static final int RTT = 1;

    enum Phase { AIM, DASH, MISTAKE }

    private final TierTable tiers;
    private Phase phase;
    private boolean sameTick, confirmed;
    private long started, clickAt, backAt, mistakeAt, airAt;
    private int back, targetId;

    public LungeChase(TierTable tiers) {
        this.tiers = tiers;
    }

    public String phase() {
        return phase == null ? "-" : phase.name().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    public String id() {
        return "lungeChase";
    }

    @Override
    public Set<Purpose> purposes() {
        return Set.of(Purpose.CHASE);
    }

    @Override
    public boolean ready(SkillContext c) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        // P4-0：ready 次数与走到 spearAllyAhead 的次数（B2 按需算能省多少）
        if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("b2:lungeReady", 1);
        return m.spear >= 0 && m.lunge > 0 && able(c) && !io.github.noncontextual.playerecho.brain.core.Prof.read("b2:spearRead:lungeReady", m.spearAllyAhead);
    }

    private static boolean able(SkillContext c) {
        Snapshot s = c.snap;
        int tier = MaceKit.tier(c.habit, "spearStab");
        return !s.combatDefendOnly && s.mace.probed && s.mace.fed && (s.self.onGround || tier >= 2) && !s.self.inWater && !s.self.gliding && !s.self.vehicle
                && !s.self.usingItem && tier >= 1;
    }

    /** 快捷栏没有矛、背包里有带突进的，而且突进过去比开背包站住那一下值：先取上来 */
    @Override
    public String moveItem(SkillContext c) {
        MaceView m = c.snap.mace;
        return m.spear < 0 && m.lungeInv > 0 && able(c) && value(c, m.lungeInv) > io.github.noncontextual.playerecho.brain.control.Fetch.standCost(c.snap)
                ? io.github.noncontextual.playerecho.brain.control.Fetch.need(c.snap, io.github.noncontextual.playerecho.brain.core.ItemIds.SPEAR) : null;
    }

    /** 平地起跳后还在空中的 tick */
    static final int JUMP_AIR = io.github.noncontextual.playerecho.brain.control.route.Primitives.JUMP;
    /** 停在离对手这么远：正好够出手 */
    private static final double STOP = 2.5;
    /** 疾跑每 tick 走多远；转头、起跳要几 tick */
    private static final double SPRINT = 0.28;
    private static final int PREP = 5;
    /** 先拿矛再戳时等长矛蓄满要几 tick */
    private static final int CHARGE = 20;
    /** 至少用这么大份额的冲量：低头太深时角度差一点距离就差很多 */
    private static final double LEAST = 0.5;

    /** 突进够得着的距离：触及 3 + 跳起来戳一下在空中滑行的距离 */
    public static double reach(int lunge) {
        return 3.0 + 0.458 * lunge * Ballistics.airDrift(JUMP_AIR);
    }

    /** 低头的角度就是油门：冲量随 cos(俯仰) 变小，只走到对手跟前 */
    static double throttle(double dist, int lunge, int k) {
        return Math.toDegrees(Math.acos(Math.max(LEAST, Math.min(1, (dist - STOP) / (0.458 * lunge * Ballistics.airDrift(k))))));
    }

    @Override
    public double suitability(SkillContext c) {
        return value(c, c.snap.mace.lunge);
    }

    private static double value(SkillContext c, int lunge) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return 0;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        if (d < 3.2 || d > reach(lunge) + 0.5) return 0;
        Vec3 dir = new Vec3(t.pos.x() - s.self.pos.x(), 0, t.pos.z() - s.self.pos.z());
        double len = Math.max(1e-6, dir.horizontalLength());
        double radial = (t.estVel.x() * dir.x() + t.estVel.z() * dir.z()) / len;
        // 正迎面冲脸的不用；别的按比疾跑过去早到几 tick 算，近处走两步就到，不值得
        if (radial < -0.05) return 0;
        double run = (d - STOP) / Math.max(0.02, SPRINT - radial), same = MaceKit.tier(c.habit, "quickSwap") >= 2 ? c.habit.required("lungeSwap.methodPref.sameTick") : 0;
        double saved = run - PREP - (1 - same) * CHARGE - (d - STOP) / (0.458 * lunge);
        if (saved <= 0) return 0;
        double rawBias = c.habit == null ? Double.NaN : c.habit.num("mace.spearBias", Double.NaN);
        double bias = Double.isNaN(rawBias) ? 1.0 : Math.max(0.2, rawBias);
        return Math.min(1.4, saved / 10) * bias;
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, Purpose.CHASE, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
        int tier = MaceKit.tier(c.habit, "spearStab");
        sameTick = tier >= 2 && MaceKit.tier(c.habit,"quickSwap")>=2 && c.rng.nextDouble() < c.habit.required("lungeSwap.methodPref.sameTick");
        ProfParams sp = MaceKit.params(tiers, c.habit, "quickSwap");
        back = Math.max(1, MaceKit.drawInt(sp, "quickSwap.delay", c.rng, 2));
        targetId = c.target() == null ? -1 : c.target().id;
        phase = Phase.AIM;
        started = airAt = c.snap.tick;
        confirmed = false;
        return r;
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return phase == Phase.AIM ? Interruptibility.ANY : Interruptibility.AT_STEP_END;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        Snapshot.EnemyView t = s.target();
        long now = s.tick;
        if (s.combatDefendOnly) {
            MaceKit.select(r, out, MaceKit.airWeapon(m));
            return Status.FAILURE;
        }
        if (phase == Phase.MISTAKE) {
            // clickEarly（AC-FSK-4）：T + 1 只切矛，再过 quickSwap.delay tick 切回主武器，这次不戳
            MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
            if (now == mistakeAt + 1) {
                MaceKit.select(r, out, m.spear);
                return Status.RUNNING;
            }
            if (now >= mistakeAt + 1 + back) {
                MaceKit.select(r, out, MaceKit.airWeapon(m));
                return Status.FAILURE;
            }
            return Status.RUNNING;
        }
        if (phase == Phase.DASH) {
            if(!confirmed && now>clickAt){
                confirmed=s.report.lungeImpulse>0;
                if(!confirmed){MaceKit.select(r,out,m.mace>=0?m.mace:m.axe);return Status.FAILURE;}
            }
            MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
            if (s.sightedTarget(targetId)) MaceKit.look(r, out, Aim.track(t.eye, Aim.angularRadius(0.3, t.dist)));
            if (now >= backAt) {
                int main = MaceKit.airWeapon(m);
                MaceKit.select(r, out, main);
                return Status.SUCCESS;
            }
            return Status.RUNNING;
        }
        if (!s.sightedTarget(targetId) || now - started > 60) return Status.FAILURE;
        if(!m.fed || s.self.inWater || s.self.gliding || s.self.vehicle)return Status.FAILURE;
        // 平视朝对手（冲量 ∝ cos(俯仰)），边追边等：疾跑按 W。档 3 朝突进滑到触及边缘时它会在的位置（AC-PRED-2）
        Vec3 aimAt = MaceKit.tier(c.habit, "spearStab") >= 3 ? intercept(s, t, m.lunge) : t.pos;
        double yaw = Ballistics.yawTo(aimAt.x() - s.self.pos.x(), aimAt.z() - s.self.pos.z());
        double dist = Vec3.horizontalDistance(s.self.pos, aimAt);
        if (s.self.onGround) {
            if (dist < 3) return Status.FAILURE;
            airAt = now;
        }
        double pitch = MaceKit.tier(c.habit, "spearStab") >= 3 ? throttle(dist, m.lunge, (int) Math.max(2, JUMP_AIR - (now - airAt))) : 0;
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, pitch)));
        boolean aimed = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 8 && Math.abs(s.self.pitch - pitch) < (pitch > 0 ? 12 : 20);
        boolean held = sameTick || MaceKit.holding(s, m.spear);
        if (s.self.onGround) {
            MaceKit.keys(r, out, 1, 0, aimed && held && m.attackCharge >= 1 && !m.spearAllyAhead, s.self.canSprint);
            if (!held) MaceKit.select(r, out, m.spear);
            return Status.RUNNING;
        }
        MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
        if(io.github.noncontextual.playerecho.brain.core.Prof.read("b2:spearRead:lungeTick", m.spearAllyAhead))return Status.RUNNING;
        // 满蓄力：同 tick 做法看切格前那件（客户端 n = 0 的门槛，不靠服务端宽容），hold 做法拿矛等长矛满蓄力
        boolean charged = m.attackCharge >= 1;
        if (sameTick) {
            if (aimed && charged && clickEarlyRoll(c)) {
                MaceKit.click(r, out);
                mistakeAt = now;
                phase = Phase.MISTAKE;
                return Status.RUNNING;
            }
            if (aimed && charged) return click(r, out, m, now);
        } else if (!MaceKit.holding(s, m.spear)) {
            MaceKit.select(r, out, m.spear);
        } else if (aimed && charged) {
            return click(r, out, m, now);
        }
        return Status.RUNNING;
    }

    /**
     * 档 3 突进的方位（AC-PRED-2）：冲量 0.458 × 等级沿视线、空中每 tick × 0.91，逐 tick 推到眼睛离目标 ≤ 3 格的 k，
     * 目标按 MaceKit.physics 推 lag + RTT + k；用推出的位置再算一次 k（迭代两次）。8 tick 内到不了按 8 算
     */
    static Vec3 intercept(Snapshot s, Snapshot.EnemyView t, int lunge) {
        double lag = Math.max(0, t.viewDelay - Snapshot.EnemyView.CLIENT_LAG) + RTT;
        Vec3 at = t.pos;
        for (int it = 0; it < 2; it++) {
            double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, at), v = 0.458 * Math.max(1, lunge), x = 0;
            int k = 0;
            while (k < 8 && d - x > 3) {
                x += v;
                v *= Ballistics.AIR_DRAG;
                k++;
            }
            at = MaceKit.physics(s, t, lag + k);
        }
        return at;
    }

    /** 同 tick 切矛 + 左键时左键早了 1 tick 的失误（失误率 0 时不抽随机数） */
    private boolean clickEarlyRoll(SkillContext c) {
        double p = MaceKit.clickEarly(tiers, c.habit, "quickSwap.lungeClickEarly");
        return p > 0 && (p >= 1 || c.rng.nextDouble() < p);
    }

    private Status click(SkillRun r, IntentSink out, MaceView m, long now) {
        MaceKit.attack(r, out, m.spear);
        confirmed = false;
        clickAt = now;
        backAt = now + RTT + back;
        phase = Phase.DASH;
        return Status.RUNNING;
    }
}
