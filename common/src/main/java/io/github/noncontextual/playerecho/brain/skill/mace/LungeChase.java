package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Range;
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
 * 突进矛追击（docs/MACE.md §4.14；triple_swap §3.2 LungeSwap 的追击用途）：对手在走开、在触及外但在突进够得着的距离内时，
 * 朝对手、平视，用长矛左键戳一下（STAB 包），Lunge 沿视线方向叠加水平冲量 0.458 × 等级 × cos(俯仰)；然后按 quickSwap 档的间隔切回主武器。
 * 两种做法：sameTick（档 ≥ 2：切矛与左键同一 tick，满蓄力看切格前那件）与 hold（先拿矛，等长矛满蓄力再戳），每次按习惯
 * lungeSwap.methodPref.sameTick 抽。突进只来自原版附魔效果（没有传送、没有改速度）；饥饿值 ≤ 6、在水里、滑翔时原版不触发，门控先挡掉。
 */
public final class LungeChase implements Skill {
    private static final Range RANGE = new Range(3.5, 7);
    /** 突进后多少 tick 才按新位置行动：服务端立即生效，真人等 1 个 RTT 收到速度包（triple_swap §3.2 rttTicks，AI 助手代定 1） */
    static final int RTT = 1;

    enum Phase { AIM, DASH, MISTAKE }

    private final TierTable tiers;
    private Phase phase;
    private boolean sameTick, confirmed;
    private long started, clickAt, backAt, mistakeAt;
    private int back, targetId;

    public LungeChase(TierTable tiers) {
        this.tiers = tiers;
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
        return !s.combatDefendOnly && m.probed && m.spear >= 0 && m.lunge > 0 && m.fed && !io.github.noncontextual.playerecho.brain.core.Prof.read("b2:spearRead:lungeReady", m.spearAllyAhead) && (s.self.onGround || MaceKit.tier(c.habit,"spearStab")>=2) && !s.self.inWater && !s.self.gliding && !s.self.vehicle
                && !s.self.usingItem && MaceKit.tier(c.habit, "spearStab") >= 1;
    }

    /** 突进够得着的距离：触及 3 + 冲量在地面摩擦下滑行的距离（约 v / (1 − 0.546)），对手在走开（看到的径向速度 &gt; 0.05） */
    public static double reach(int lunge) {
        return 3.0 + 0.458 * lunge / (1 - 0.546);
    }

    @Override
    public double suitability(SkillContext c) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return 0;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
        if (d < 3.2 || d > reach(s.mace.lunge) + 0.5) return 0;
        Vec3 dir = new Vec3(t.pos.x() - s.self.pos.x(), 0, t.pos.z() - s.self.pos.z());
        double len = Math.max(1e-6, dir.horizontalLength());
        double radial = (t.estVel.x() * dir.x() + t.estVel.z() * dir.z()) / len;
        // 放宽对站桩 / 横移 / 拉弓目标的突进压近：只要不是正迎面冲脸（radial >= -0.05）即可用突进拉近距离，逃跑目标仍拿最高加成
        if (radial < -0.05) return 0;
        double rawBias = c.habit == null ? Double.NaN : c.habit.num("mace.spearBias", Double.NaN);
        double bias = Double.isNaN(rawBias) ? 1.0 : Math.max(0.2, rawBias);
        double speedGain = radial > 0.05 ? Math.min(1.4, 0.85 + radial * 1.5) : 0.75;
        return speedGain * bias;
    }

    @Override
    public Range effectiveRange(SkillContext c) {
        return RANGE;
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
        started = c.snap.tick;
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
        MaceKit.look(r, out, Aim.steady(MaceKit.along(s, yaw, 0)));
        MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
        boolean aimed = Math.abs(Angles.signedDiff(s.self.yaw, yaw)) < 8 && Math.abs(s.self.pitch) < 20;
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
     * 档 3 突进的方位（AC-PRED-2）：冲量 0.458 × 等级沿视线、地面摩擦 0.546 / tick，逐 tick 推到眼睛离目标 ≤ 3 格的 k，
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
                v *= 0.546;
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
