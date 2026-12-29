package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

import java.util.Set;

/**
 * 突进矛追击（docs/MACE.md §4.14；triple_swap §3.2 LungeSwap 的追击用途）：对手在触及外但在突进够得着的距离内时，
 * 朝对手起跳，离地后用长矛左键戳一下（STAB 包），Lunge 沿视线方向叠加水平冲量 0.458 × 等级 × cos(俯仰)；然后按 quickSwap 档的间隔切回主武器。
 * 只在空中戳（COUNTER1218）：地面摩擦 0.546 / tick，同一下在地上只滑出空中的三成。
 * 两种做法：sameTick（档 ≥ 2：切矛与左键同一 tick，满蓄力看切格前那件）与 hold（先拿矛，等长矛满蓄力再戳），每次按习惯
 * lungeSwap.methodPref.sameTick 抽。突进只来自原版附魔效果（没有传送、没有改速度）；饥饿值 ≤ 6、在水里、滑翔时原版不触发，门控先挡掉。
 */
public final class LungeChase implements Opener {
    @Override public boolean airborne() { return false; }
    @Override public boolean watches() { return true; }
    @Override public double preference(io.github.noncontextual.playerecho.brain.data.HabitView h) { return h.num("lunge.use", 0.3); }
    @Override public boolean opening(SkillContext c) { return c.snap.self.onGround && ready(c) && suitability(c) > 0; }
    /** 突进后多少 tick 才按新位置行动：服务端立即生效，真人等 1 个 RTT 收到速度包（triple_swap §3.2 rttTicks，AI 助手代定 1） */
    static final int RTT = LungeInput.RTT;
    private final TierTable tiers;
    private final LungeInput input = new LungeInput();
    private boolean sameTick;
    private long started = Long.MIN_VALUE, airAt;
    private int back, targetId;

    public LungeChase(TierTable tiers) {
        this.tiers = tiers;
    }

    public String phase() {
        return started == Long.MIN_VALUE ? "-" : input.active() ? input.phase() : "aim";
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
        if (m.lunge <= 0) return packed(c);
        return m.spear >= 0 && able(c, m.lunge) && !io.github.noncontextual.playerecho.brain.core.Prof.read("b2:spearRead:lungeReady", m.spearAllyAhead);
    }

    private static boolean able(SkillContext c, int level) {
        Snapshot s = c.snap;
        if (Ballistics.lungeImpulse(s, level) <= 0) return false;
        int tier = MaceKit.tier(c.habit, "spearStab");
        return !s.combatDefendOnly && s.mace.probed && s.mace.fed && (s.self.onGround || tier >= 2)
                && !s.self.usingItem && tier >= 1;
    }

    /** 快捷栏没有矛、背包里有带突进的，而且突进过去比开背包站住那一下值：先取上来 */
    private static boolean packed(SkillContext c) {
        var s = c.snap;
        return LungeInput.packed(s) && s.self.onGround && able(c, s.inv.lungePack);
    }

    @Override
    public String moveItem(SkillContext c) {
        var s = c.snap;
        return !input.active() && s.tick - started <= 60 && s.sightedTarget(targetId)
                && packed(c) && suitability(c) > 0 ? ItemIds.LUNGE : null;
    }

    static final int JUMP_AIR = io.github.noncontextual.playerecho.brain.control.route.Primitives.JUMP;
    /** 停在离对手这么远：正好够出手 */
    private static final double STOP = 2.5;
    /** 疾跑每 tick 走多远；转头、起跳要几 tick */
    private static final double SPRINT = io.github.noncontextual.playerecho.brain.control.route.Primitives.RUN;
    private static final int PREP = 5;
    /** 至少用这么大份额的冲量：低头太深时角度差一点距离就差很多 */
    private static final double LEAST = 0.5;

    /** 突进够得着的距离：触及 3 + 跳起来戳一下在空中滑行的距离 */
    public static double reach(int lunge) {
        return 3.0 + Ballistics.LUNGE_PUSH * lunge * Ballistics.airDrift(JUMP_AIR);
    }

    /** 低头的角度就是油门：冲量随 cos(俯仰) 变小，只走到对手跟前 */
    static double throttle(double dist, int lunge, int k) {
        return Math.toDegrees(Math.acos(Math.max(LEAST, Math.min(1, (dist - STOP) / (Ballistics.LUNGE_PUSH * lunge * Ballistics.airDrift(k))))));
    }

    @Override
    public double suitability(SkillContext c) {
        var s = c.snap;
        if (s.mace.lunge > 0) return fit(c, s.mace.lunge, 0);
        return packed(c) ? Math.max(0, fit(c, s.inv.lungePack, Fetch.ticks(c.habit)) * (1 - Fetch.ticks(c.habit) / io.github.noncontextual.playerecho.brain.skill.style.NeedValue.H)) : 0;
    }

    @Override
    public double value(SkillContext c, double chance) {
        var s = c.snap;
        double early = s.mace.lunge > 0 ? saved(c, s.mace.lunge, 0) : packed(c) ? saved(c, s.inv.lungePack, Fetch.ticks(c.habit)) : 0;
        return early <= 0 ? Double.NaN : chance * NeedValue.sooner(s, early);
    }

    private static double fit(SkillContext c, int lunge, int fetch) {
        double saved = saved(c, lunge, fetch);
        if (saved <= 0) return 0;
        double rawBias = c.habit == null ? Double.NaN : c.habit.num("mace.spearBias", Double.NaN);
        return Math.min(1.4, saved / 10) * (Double.isNaN(rawBias) ? 1.0 : Math.max(0.2, rawBias));
    }

    /** 比走过去早几 tick 够到他 */
    private static double saved(SkillContext c, int lunge, int fetch) {
        Snapshot s = c.snap;
        Snapshot.EnemyView t = s.target();
        if (t == null || !t.visible) return 0;
        if (t.inReach || lunge <= 0) return 0;
        double d = Vec3.horizontalDistance(s.self.pos, t.pos);
        double radial = LiftReach.fleeing(s, t);
        double speed = s.self.canSprint ? SPRINT : 1 / io.github.noncontextual.playerecho.brain.control.route.Primitives.WALK;
        double gap = d - STOP;
        double run = Math.min(NeedValue.H, gap / Math.max(0.02, speed - radial));
        double same = MaceKit.tier(c.habit, "quickSwap") >= 2 && MaceKit.tier(c.habit, "spearStab") >= 2
                ? c.habit.required("lungeSwap.methodPref.sameTick") : 0;
        var weapon = s.mace.weapon(s.mace.spear);
        boolean held = s.mace.spear >= 0 && s.inv.selected == s.mace.spear && s.mace.lunge > 0;
        float period = s.mace.lunge <= 0 ? s.inv.lungePeriod : weapon == null ? 0 : (float) weapon.cooldown();
        if (period <= 0) period = Mechanics.attackCooldownTicks("spear");
        int current = Mechanics.ticksToReady(s.mace.attackCharge, s.self.attackPerTick, 1);
        int swap = Mechanics.ticksToReady(held ? s.mace.attackCharge : 0, period, 1);
        double prep = same * Math.max(fetch + PREP, current) + (1 - same) * (fetch + Math.max(PREP, swap));
        if (run <= prep || gap + radial * prep <= 0) return 0;
        int k = Ballistics.interceptTicks(gap + radial * prep, radial - speed, Ballistics.lungeImpulse(s, lunge), JUMP_AIR);
        if (k > JUMP_AIR) return 0;
        return Math.max(0, run - prep - k);
    }

    @Override
    public SkillRun start(SkillContext c) {
        SkillRun r = new SkillRun(this, Purpose.CHASE, Band.MAIN, c.regOrder, c.snap.tick, c.snap.situation);
        int tier = MaceKit.tier(c.habit, "spearStab");
        sameTick = tier >= 2 && MaceKit.tier(c.habit,"quickSwap")>=2 && c.rng.nextDouble() < c.habit.required("lungeSwap.methodPref.sameTick");
        ProfParams sp = MaceKit.params(tiers, c.habit, "quickSwap");
        back = Math.max(1, MaceKit.drawInt(sp, "quickSwap.delay", c.rng, 2));
        targetId = c.target() == null ? -1 : c.target().id;
        input.reset();
        started = airAt = c.snap.tick;
        return r;
    }

    @Override
    public Interruptibility interruptibility(SkillRun r) {
        return !input.active() ? Interruptibility.ANY : Interruptibility.AT_STEP_END;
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
        if (input.active()) {
            MaceKit.keys(r, out, 1, 0, false, s.self.canSprint);
            if (!input.early() && s.sightedTarget(targetId)) MaceKit.look(r, out, Aim.track(t.eye, Aim.angularRadius(0.3, t.dist)));
            return input.finish(r, s, out, back, MaceKit.airWeapon(m));
        }
        if (!s.sightedTarget(targetId) || now - started > 60) return Status.FAILURE;
        if (m.spear < 0 || m.lunge <= 0) return now == started && moveItem(c) != null ? Status.RUNNING : Status.FAILURE;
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
        input.press(r, c, out, tiers, sameTick, aimed);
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
            double d = Vec3.horizontalDistance(s.self.pos, at);
            int k = Math.min(8, Ballistics.interceptTicks(d - 3, 0, Ballistics.LUNGE_PUSH * Math.max(1, lunge), 8));
            at = MaceKit.physics(s, t, lag + k);
        }
        return at;
    }

    /** 同 tick 切矛 + 左键时左键早了 1 tick 的失误（失误率 0 时不抽随机数） */

}
