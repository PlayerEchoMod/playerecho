package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ShotReceipt;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;

/**
 * 把珍珠扔到头顶上方，等它把人带上去（docs/MACE.md §4.2 L2）。作者 277/277 次扔在正上方（Wemmbu / LettuceK 同）。
 * 角度和间隔由 PearlWindAim 按局面和准头算，档 3 边瞄边重解，低档按起手时算的那一发扔。截停珍珠的风弹是 {@link PearlCatch} 自己出的，这里只等传送。
 */
final class PearlLift {
    enum Out { RUNNING, AIRBORNE, FAILED }

    private final TierTable tiers;
    private int k, settle, count;
    private double yaw, pearlPitch;
    private long started;
    private boolean aiming;
    private boolean solve;
    private Snapshot.EnemyView intercept;
    private int owner;
    private long arrival;
    private final ShotReceipt.Release pearl = ShotReceipt.PEARL.track();
    /** 最近一次 FAILED 的原因（只给 [lift] 诊断读，DebugCat.LIFT；BILI1207 B1 取证） */
    private String why = "";

    PearlLift(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 档 3：每 tick 按珍珠的实际轨迹重解风弹朝向，地面、下落、滑翔都能扔 */
    private PearlWindAim.Plan plan;
    /** 第一发的实际视角、计划角度和等待时间。 */
    private String trace = "";
    /** 扔珍珠时有几个风弹、上一 tick 的眼和速度、最晚该撞上的 tick（−1 = 风弹还没扔） */
    private int winds, due;
    private Vec3 eye, motion;

    /** 珍珠把人传到天上的 tick；−1 = 还没到 */
    private long arrivedAt = -1;
    /** 刚传到天上时着地标记还是旧的，要下一次移动才更新；最多等这么多 tick，过了就是真落在地上 */
    private static final int GROUND_LAG = 3;

    static boolean available(Snapshot s) {
        return s.self.onGround && !s.self.usingItem && stocked(s);
    }

    /** W4 R2 L6：available 去掉身体此刻的门（着地、没在用物品） */
    static boolean stocked(Snapshot s) {
        MaceView m = s.mace;
        if (!m.probed || m.pearl < 0 || m.wind < 0) return false;
        if (s.self.itemCooldowns.containsKey(ItemIds.PEARL) || s.self.itemCooldowns.containsKey(ItemIds.WIND)) return false;
        // 上一颗珍珠还在天上（上次拉升风弹没撞上）：它落下来会把人拽回去，等它落地（AC-P2-48）
        if (s.self.ownPearls > 0) return false;
        return m.headroom >= HEADROOM;
    }

    private static int gap(SkillContext c, io.github.noncontextual.playerecho.brain.core.Rng rng) {
        return (int) Math.clamp(Math.round(MaceKit.habitDraw(c.habit, "pearlWind.k", rng, 3)), 2, 4);
    }

    private static final int HEADROOM = 14;

    static PearlWindAim.Plan forecast(SkillContext c) {
        int gap = gap(c, io.github.noncontextual.playerecho.brain.core.Rng.Centre.RNG);
        return PearlWindAim.best(c.snap, c.snap.target(), PearlWindAim.control(c.habit), gap, gap);
    }

    void start(SkillContext c) {
        start(c, new AirPressure(0).observe(c));
    }

    void start(SkillContext c, AirPressure pressure) {
        Snapshot s = c.snap;
        var rng = c.rng;
        ProfParams p = MaceKit.params(tiers, c.habit, "pearlThrow");
        k = gap(c, rng);
        int tier = MaceKit.tier(c.habit, "pearlThrow");
        intercept = pressure.aimPoint();
        if (intercept != null) {
            owner = s.target().id;
            arrival = s.target().pearlFlight.arrival();
        }
        solve = pressure.opening() != null || AirPressure.solvedOpener(c.habit) || intercept != null || !s.self.onGround && !s.self.inWater;
        settle = tier >= 2 ? 0 : Math.max(0, MaceKit.drawInt(p, "pearlThrow.settle", rng, 3));
        double sd = p.need("pearlThrow.aimSd");
        Snapshot.EnemyView t = s.target();
        yaw = t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        plan = pressure.opening();
        if (!solve) {
            plan = PearlWindAim.best(s, t, PearlWindAim.control(c.habit), k, k);
            pearlPitch = Math.max(-90, (plan == null ? -90 : plan.pitch()) + sd * rng.nextGaussian());
            yaw += sd * rng.nextGaussian();
        }
        started = s.tick;
        count = 0;
        aiming = true;
        arrivedAt = -1;
        why = "";
        pearl.reset();
        due = -1;
        eye = null;
        trace = "";
    }

    private Out solved(SkillRun r, SkillContext c, IntentSink out, boolean teleported) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        if (aiming) {
            if (now - started > 20) return fail("aimTimeout20");
            if (!io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.survivable(s)) return fail("lethalPearl");
            Snapshot.EnemyView t = s.target();
            if (intercept != null) {
                if (t == null || t.id != owner) return fail("changedTarget");
                if (t.pearlFlight != null && t.pearlFlight.seen() != intercept.pearlFlight.seen()) return fail("newPearl");
                if (now < arrival) t = intercept;
                else {
                    if (!t.visible) return fail("lostLanding");
                    plan = null;
                    intercept = null;
                }
            }
            double toward = t == null ? yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
            double control = PearlWindAim.control(c.habit);
            PearlWindAim.Plan keep = plan == null ? null : PearlWindAim.weigh(s, t, plan.pitch() <= -89 ? plan.yaw() : toward, plan.pitch(), plan.gap(), control);
            PearlWindAim.Plan best = keep != null && (now == started || (now - started) % 4 != 0) ? keep : PearlWindAim.best(s, t, control);
            plan = keep != null && (best == null || keep.score() * 1.2 >= best.score()) ? keep : best;
            if (plan == null) return fail("noPlan");
            // SPAR9
            PearlWindAim.Plan thrown = PearlWindAim.weigh(s, t, s.self.yaw, s.self.pitch, plan.gap(), control);
            if (thrown != null && thrown.score() >= 0.85 * plan.score()) {
                launch(r, s, out, plan.gap());
                trace = String.format(java.util.Locale.ROOT, " pearl %.1f/%.1f plan %.1f/%.1f gap=%d score=%.1f after %d", s.self.yaw, s.self.pitch, plan.yaw(), plan.pitch(), plan.gap(), plan.score(), now - started);
            } else {
                MaceKit.look(r, out, MaceKit.flick(s, plan.yaw(), plan.pitch(), 0.5));
                MaceKit.select(r, out, m.pearl);
            }
            return Out.RUNNING;
        }
        if (teleported) {
            Snapshot.EnemyView t = s.target();
            why = String.format(java.util.Locale.ROOT, "arrived away=%.1f above=%.1f miss=%.1f v=%.2f/%.2f/%.2f", t == null ? -1 : Vec3.horizontalDistance(s.self.pos, t.pos),
                    t == null ? 0 : s.self.pos.y() - t.pos.y(), t == null ? 0 : AirStrike.dropMiss(s, t), s.self.vel.x(), s.self.vel.y(), s.self.vel.z()) + trace;
            return Out.AIRBORNE;
        }
        if (!pearl.confirmed()) {
            if (!pearl.pending()) return fail("pearlNotThrown");
            MaceKit.select(r, out, m.pearl);
            return Out.RUNNING;
        }
        int flown = pearl.flightTicks(now);
        if (due < 0 && s.inv.count(ItemIds.WIND) < winds) {
            var p = s.self.ownPearl;
            var meet = p == null || eye == null ? null : PearlWindAim.meet(p.from(), p.speed(), flown, eye, motion);
            due = (meet == null ? flown : meet.tick()) + MEET_SLACK;
            trace += " windGap=" + flown + " meet=" + (meet == null ? -1 : meet.tick());
        }
        if (due >= 0) {
            int nextSlot = AirLunge.able(s) ? AirLunge.light(s) : MaceKit.airWeapon(m);
            if (s.inv.selected != nextSlot) MaceKit.select(r, out, nextSlot);
            if (s.target() != null) MaceKit.look(r, out, MaceKit.track(s, 0));
            return flown > due ? fail("windMissed" + trace) : Out.RUNNING;
        }
        // CATCH1227
        if (flown + 1 > k + 6) return fail("noMeet" + trace);
        eye = s.self.eye;
        motion = PearlWindAim.motion(s);
        return Out.RUNNING;
    }

    private void launch(SkillRun r, Snapshot s, IntentSink out, int gap) {
        k = gap;
        winds = s.inv.count(ItemIds.WIND);
        MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2));
        pearl.submit(s, MaceKit.use(r, out, s.mace.pearl));
        aiming = false;
    }

    boolean committed() {
        return !aiming && due < 0 && arrivedAt < 0;
    }

    boolean aiming() {
        return aiming;
    }

    /** 弹道算出的相撞 tick 再留几 tick 传输延迟。 */
    static final int MEET_SLACK = 5;

    String why() {
        return why;
    }

    private Out fail(String w) {
        why = w;
        return Out.FAILED;
    }

    Out tick(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s = c.snap;
        MaceView m = s.mace;
        long now = s.tick;
        pearl.observe(s);
        if (!aiming && arrivedAt < 0 && pearl.landed(s)) arrivedAt = now;
        boolean teleported = arrivedAt >= 0 && (!s.self.onGround || now - arrivedAt >= GROUND_LAG);
        MaceKit.keys(r, out, 0, 0, false, false);
        if (arrivedAt >= 0 && !teleported) {
            if (s.target() != null) MaceKit.look(r, out, MaceKit.track(s, 0));
            return Out.RUNNING;
        }
        if (teleported && s.self.onGround) return fail("landedOnGround");
        if (solve || !aiming) return solved(r, c, out, teleported);
        if (now - started > 30) return fail("aimTimeout30");
        if (!io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.survivable(s)) return fail("lethalPearl");
        // 瞄珍珠时被打离地面（4y）：不在空中接着扔珍珠 + 风弹
        if (!s.self.onGround && !s.self.inWater) return fail("offGroundAim");
        double err = MaceKit.aimError(s, yaw, pearlPitch);
        if (plan == null) return fail("noPlan");
        // MC1223
        boolean ok = err < 4 || plan.pitch() > -80 && err < 12 && now - started > 10;
        count = ok ? count + 1 : 0;
        if (count > settle) {
            launch(r, s, out, k);
        } else {
            MaceKit.look(r, out, MaceKit.flick(s, yaw, pearlPitch, 3));
            MaceKit.select(r, out, m.pearl);
        }
        return Out.RUNNING;
    }
}
