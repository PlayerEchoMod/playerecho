package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DecisionRng;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.Footwork;

/**
 * 跳跃卸力的预判模型（docs/SKILLS.md §7.2 J），只写 JUMP。看到受击再按一定晚：击退在受击那一 tick 就进了移动，
 * 所以起跳只能按对手的出手节奏预判。每次受击对应一个手感，受击时就抽好下一次的：
 * 准（P = 档位 pAccurate）、早（未准时按 earlyShare，早 earlyTicks 范围内均匀取整）、晚（不起跳）。
 * 到了那一 tick 跳不跳看 Footwork.compareImpactJump：跳起来比站着挨更够得着下一剑就跳，更够不着就不跳；比不出高下才按习惯 jumpReset.use。
 * 预判的出手 tick = 上次看到挥手 + 看到的挥手间隔的指数平均（快照 swingInterval）；准 = 在那一 tick 的 HEAD 按空格，早 = 提前抽到的 tick 数。
 * 看到的间隔不足 2 个时退回按武器冷却推算：推算冷却下一 tick 到 anticipateFull（准）/ anticipateCooldown（早）时起跳。
 * 只在对手在触及内（maxDist）、朝向我、看得见，且自己着地、在疾跑、面朝对手（自身朝向与指向对手的点积 > selfFaceDot）时尝试：
 * 原版 LivingEntity.jump 只在疾跑时沿自己朝向加 0.2，面朝攻击方才抵消击退（不疾跑的起跳没有卸力效果，做卸力的人都是边冲边跳）。
 * 每次受击（对手在 maxDist 内）或看到对手新挥一次手就抽下一个结果；起跳之后这个结果就用掉了（不管对手那一 tick 打没打）；对手没挥过手（没有节奏可看）不预判。
 * 只用看得见的信息（REALISM §2）：推算冷却与挥手节奏都只由看得见的挥手更新（SnapshotBuilder）。
 * 有看得见的目标就做，不看在做哪个需要（作者 Q4；S2a 前只在旧近战入口跑了的 tick）。状态在实例里（每兵一个实例）。
 * 抽签与起跳经 Listener 报给宿主（AC-C5-5a 按技能自己的触发记录归因）。
 */
public final class JumpReset extends Reflex {
    public enum Outcome { ACCURATE, EARLY, LATE }

    /** 触发记录：每次抽签、每次申请起跳（是否分到通道、执行没有由宿主看） */
    public interface Listener {
        void drawn(Outcome o);

        void triggered(long tick, Outcome o);
    }

    private static final Listener SILENT = new Listener() {
        @Override
        public void drawn(Outcome o) {}

        @Override
        public void triggered(long tick, Outcome o) {}
    };

    private Listener listener = SILENT;
    private record State(Outcome pending, int earlyBy, boolean keen, boolean spent, int lastTarget, float prevEst) {}
    private State state = new State(null, 0, false, false, -1, 1f);

    private record Read(long tick, int id, boolean visible, float est, boolean freshHit, boolean grounded,
                        boolean sprinting, double dist, double facingDot, int intervals, float interval, int ago,
                        float yaw, Vec3 self, Vec3 target) {
        static Read from(SkillContext c) {
            var t = c.target();
            var self = c.self();
            return t == null ? new Read(c.snap.tick, -1, false, 1f, false, false, false, 0, 0, 0, 0, 0, 0, null, null)
                    : new Read(c.snap.tick, t.id, t.visible, t.estCooldown, self.freshHit, self.onGround, self.sprinting,
                    t.dist, t.facingDot, t.swingIntervals, t.swingInterval, t.swingAgo, self.yaw, self.pos, t.pos);
        }
    }

    private record Step(State state, Outcome drawn, Intent intent) {}

    @Override
    public String id() {
        return "jumpReset";
    }

    public JumpReset listener(Listener l) {
        listener = l == null ? SILENT : l;
        return this;
    }

    /** 下一次受击的结果（测试用；还没抽为 null） */
    public Outcome pending() {
        return state.pending;
    }

    static Outcome draw(double pAccurate, double earlyShare, Rng rng) {
        if (rng.nextDouble() < pAccurate) return Outcome.ACCURATE;
        return rng.nextDouble() < earlyShare ? Outcome.EARLY : Outcome.LATE;
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        Read read = Read.from(c);
        commit(c, step(state, read, r, c, c.rng), out);
        return Status.RUNNING;
    }

    @Override public boolean drafts() { return true; }

    @Override public Draft draft(SkillRun r, SkillContext c) {
        if (!(c.rng instanceof DecisionRng live)) return null;
        State before = state;
        Read read = Read.from(c);
        DecisionRng rng = live.fork();
        Step work = step(before, read, r, c, rng);
        return out -> {
            if (state != before || !read.equals(Read.from(c)) || !live.commit(rng)) return false;
            commit(c, work, out);
            return true;
        };
    }

    private Step step(State before, Read read, SkillRun r, SkillContext c, Rng rng) {
        float prev = read.id == before.lastTarget ? before.prevEst : 1f;
        Outcome pending = before.pending;
        int earlyBy = before.earlyBy;
        boolean keen = before.keen, spent = before.spent;
        if (!read.visible) return new Step(new State(pending, earlyBy, keen, spent, read.id, read.est), null, null);
        Outcome drawn = null;
        boolean near = read.dist < num(c.prof, id(), "maxDist");
        // 受击或看到对手新挥一次手（推算冷却变小）就抽下一次的结果；不看受击时着地：受击 tick 的 END 着不着地取决于攻击方在兵之前还是之后更新
        if (pending == null || read.freshHit && near || read.est < prev) {
            keen = rng.nextDouble() < c.habit.required("jumpReset.use");
            pending = drawn = draw(num(c.prof, id(), "pAccurate"), num(c.prof, id(), "earlyShare"), rng);
            if (pending == Outcome.EARLY) {
                int lo = (int) num(c.prof, id(), "earlyTicksMin"), hi = (int) num(c.prof, id(), "earlyTicksMax");
                earlyBy = lo + rng.nextInt(hi - lo + 1);
            }
            spent = false;
        }
        boolean fire = !(drawn != null && read.freshHit) && !spent && (pending == Outcome.ACCURATE || pending == Outcome.EARLY)
                && near && read.grounded && !(read.facingDot <= num(c.prof, id(), "anticipateFaceDot"))
                && read.sprinting && !(facing(read.yaw, read.self, read.target) <= num(c.prof, id(), "selfFaceDot"))
                && timeToJump(read, c, pending, earlyBy, prev);
        return new Step(new State(pending, earlyBy, keen, spent || fire, read.id, read.est), drawn,
                fire ? Intent.of(r).motor(Intent.Motor.IMPACT_JUMP).put(Channel.JUMP, true) : null);
    }

    private boolean timeToJump(Read read, SkillContext c, Outcome pending, int earlyBy, float prev) {
        if (read.intervals >= 2) {
            // 下一 tick HEAD 按空格：那一 tick 距上次看到的挥手 swingAgo + 1
            int at = Math.round(read.interval) - (pending == Outcome.EARLY ? earlyBy : 0);
            return read.ago + 1 == at;
        }
        float at = (float) num(c.prof, id(), pending == Outcome.ACCURATE ? "anticipateFull" : "anticipateCooldown");
        // 推算冷却每 tick 涨多少看相邻两 tick；对手没挥过手（一直是 1）或刚挥手（变小）时不外推
        float rate = read.est > prev ? read.est - prev : 0;
        return rate > 0 && read.est < at && read.est + rate >= at;
    }

    private void commit(SkillContext c, Step work, IntentSink out) {
        state = work.state;
        if (work.drawn != null) listener.drawn(work.drawn);
        if (work.intent != null) {
            // RESETSTEP1228
            int better = Footwork.compareImpactJump(c);
            if (better < 0 || better == 0 && !state.keen) return;
            out.submit(work.intent);
            listener.triggered(c.snap.tick, state.pending);
        }
    }

    private static double facing(float yaw, Vec3 self, Vec3 target) {
        double dx = target.x() - self.x(), dz = target.z() - self.z(), len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return 1;
        double radians = Math.toRadians(yaw);
        return (-Math.sin(radians) * dx + Math.cos(radians) * dz) / len;
    }
}
