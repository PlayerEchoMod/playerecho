package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;

/**
 * 侧移（docs/SKILLS.md §4.5、§7.2 T，共用段 = 旧 strafeAround）：触及内绕着目标按 A/D 横移，换向间隔按习惯 strafe.reversalTicks 均匀抽，
 * 近于 keepDistance[0] 退半步、远于 keepDistance[1] 前压。PARALLEL band：出手前压（W + 疾跑）和疾跑尾段会盖过它。
 * 状态在实例里（每兵一个实例）；开局的换向倒计时与方向照旧 20 + U[0, 40) tick、随机一边。
 * 两种近战打法（R4-10，design/v3_fixes_1105.md；Footwork 由宿主分配，null = 改前行为）：击退流控距时只横移、不做径向，6 格内触及外也照常换向
 * （控距的移动由 SprintHit 尾段出，横移方向读这里）；暴击流不按计时换向，换边只在 critTiming 起跳那一 tick 按抽签翻转（AD-tap 照旧）。
 */
public final class Strafe extends ControlSkill {
    private int left = -1;
    private int dir;
    private io.github.noncontextual.playerecho.brain.skill.melee.Footwork footwork;

    public Strafe footwork(io.github.noncontextual.playerecho.brain.skill.melee.Footwork f) {
        this.footwork = f;
        return this;
    }
    /** AD-tap 模式（docs/SKILLS.md §4.7 AD-tap）：在不在、上一次换向的 tick；拟人统计 / 测试：换向次数与间隔 */
    private boolean ad;
    private long lastFlip = Long.MIN_VALUE;
    public int adFlips;
    public final java.util.List<Integer> adIntervals = new java.util.ArrayList<>();

    @Override
    public String id() {
        return "strafe";
    }

    @Override
    public SkillRun start(SkillContext c) {
        return new SkillRun(this, null, Band.PARALLEL, c.regOrder, c.snap.tick, null);
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        int jump = footwork == null ? io.github.noncontextual.playerecho.brain.skill.melee.Footwork.NO_JUMP : footwork.takeJump(s.tick);
        boolean knock = footwork != null && footwork.knock(s.tick), crit = footwork != null && footwork.crit();
        if (s.combatDefendOnly) { left = -1; dir = 0; ad = false; lastFlip = Long.MIN_VALUE; return Status.RUNNING; }
        if (footwork != null && footwork.waitTick() == s.tick) return Status.RUNNING;
        if (!s.fight.engage() && !knock || t == null) return Status.RUNNING;
        if (s.crowd.moving()) {
            lastFlip = Long.MIN_VALUE;
            return Status.RUNNING;
        }
        if (left < 0) {
            left = 20 + c.rng.nextInt(40);
            dir = c.rng.nextBoolean() ? 1 : -1;
        }
        boolean adNow = adTap(c, t);
        if (jump != io.github.noncontextual.playerecho.brain.skill.melee.Footwork.NO_JUMP) {
            footwork.jumps++;
            if (jump == io.github.noncontextual.playerecho.brain.skill.melee.Footwork.SWITCH) {
                dir = -dir;
                footwork.switches++;
            }
        }
        if (--left <= 0) {
            if (adNow || !crit) dir = -dir;
            if (adNow) {
                if (lastFlip != Long.MIN_VALUE) adIntervals.add((int) (s.tick - lastFlip));
                lastFlip = s.tick;
                adFlips++;
                left = adInterval(c);
            } else {
                lastFlip = Long.MIN_VALUE;
                left = (int) new Dist.Uniform(c.habit.required("strafe.reversalTicks.0"), c.habit.required("strafe.reversalTicks.1"), true).sample(c.rng);
            }
        } else if (adNow && left > MAX_AD) {
            // 刚进 AD-tap：把普通侧移剩下的长间隔截成一次短间隔
            left = adInterval(c);
        }
        Vec3 to = t.pos.sub(s.self.pos);
        double h = Math.hypot(to.x(), to.z());
        if (h < 1e-6) return Status.RUNNING;
        double fx = to.x() / h, fz = to.z() / h;
        if (footwork != null) footwork.side(dir);
        double push = knock ? 0 : t.dist < c.habit.required("strafe.keepDistance.0") ? -0.6 : t.dist > c.habit.required("strafe.keepDistance.1") ? 0.4 : 0;
        // AD-tap 时按习惯同时按着 W：直接按本地键 W + A / W + D（不经世界方向量化，转头慢时也确实按着 W），在疾跑就另申请疾跑键；
        // 原版有前进输入就不停疾跑，而不另按疾跑键时 BotInput 会把疾跑中松疾跑键当成松 W（二审 #3）。不按 W 的纯 A / D 会停掉疾跑
        if (adNow && c.habit.required("strafe.adTap.holdW") >= 0.5) {
            out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Move(1, dir)));
            if (s.self.sprinting && s.self.canSprint && !s.self.usingItem) out.submit(Intent.of(r).put(Channel.SPRINT, true));
            return Status.RUNNING;
        }
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR, new Steer(-fz * dir + fx * push, fx * dir + fz * push)));
        return Status.RUNNING;
    }

    /** AD-tap 一次换向间隔的上下限（tick） */
    static final int MIN_AD = 2, MAX_AD = 12;

    /**
     * AD-tap 模式的进出（习惯 strafe.adTap.*，2026-10-26 第 2 轮作者）：只有 use 为 1 的兵会；不在模式里时每 tick 以
     * 0.25 × intensity × logistic((对手看起来的蓄力 − 0.7) / 0.1) 的概率进入（3.5 格外 × 0.2），在模式里每 tick 以 0.08 + 0.2 × (1 − 同一 logistic) 的概率退出：
     * 对手快能出手时多做，刚出过手时少做
     */
    private boolean adTap(SkillContext c, Snapshot.EnemyView t) {
        if (c.habit.required("strafe.adTap.use") < 0.5) {
            ad = false;
            return false;
        }
        double ready = 1 / (1 + Math.exp(-(t.estCooldown - 0.7) / 0.1));
        if (ad) {
            if (c.rng.nextDouble() < 0.08 + 0.2 * (1 - ready)) {
                ad = false;
                // 间隔统计只算模式里连续的换向
                lastFlip = Long.MIN_VALUE;
            }
        } else {
            double p = 0.25 * c.habit.required("strafe.adTap.intensity") * ready * (t.dist <= 3.5 ? 1 : 0.2);
            if (c.rng.nextDouble() < p) ad = true;
        }
        return ad;
    }

    /** AD-tap 换向间隔：LogNormal(本兵 median, 本兵 sigma)，取整截到 [2, 12] tick */
    static int adInterval(SkillContext c) {
        double median = c.habit.required("strafe.adTap.median"), sigma = c.habit.required("strafe.adTap.sigma");
        double x = median * Math.exp(sigma * c.rng.nextGaussian());
        return (int) Math.max(MIN_AD, Math.min(MAX_AD, Math.round(x)));
    }
}
