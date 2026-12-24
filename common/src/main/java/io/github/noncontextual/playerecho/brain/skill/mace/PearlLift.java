package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;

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
 * 拉升方法「珍珠风弹」（docs/MACE.md §4.2 L2）：站定抬头，T 扔珍珠、T + k 扔风弹（k 按每兵 pearlWind.k，作者 2/3/4、众数 3），
 * 珍珠撞上风弹把人传送到珍珠位置（Ballistics.pearlWind）。VERTICAL = 作者 277/277 次的正上方做法（Wemmbu / LettuceK 同）；
 * 各档采用不同的第一发瞄准与等待，出手后统一按轨迹解风弹，确认传送后才交给下降段。
 */
final class PearlLift {
    enum Out { RUNNING, AIRBORNE, FAILED }

    private final TierTable tiers;
    private boolean angled;
    private int k, settle, count;
    private double yaw, pearlPitch;
    private long started, pearlAt, windAt, thrownAt;
    private boolean pearlThrown, windThrown, aiming;
    private boolean solve;
    private Snapshot.EnemyView intercept;
    private int owner;
    private long arrival;
    private int teleportsAtStart;
    /** 最近一次 FAILED 的原因（只给 [lift] 诊断读，DebugCat.LIFT；BILI1207 B1 取证） */
    private String why = "";

    PearlLift(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 档 3：每 tick 按珍珠的实际轨迹重解风弹朝向，地面、下落、滑翔都能扔 */
    private PearlWindAim.Plan plan;
    private PearlWindAim.Meet meet;
    private double chance;
    /** 第一发的实际视角、计划角度和等待时间。 */
    private String trace = "";
    private Vec3 pearlFrom, pearlSpeed;

    /** 珍珠把人传到天上的 tick；−1 = 还没到 */
    private long arrivedAt = -1;
    /** 刚传到天上时着地标记还是旧的，要下一次移动才更新；最多等这么多 tick，过了就是真落在地上 */
    private static final int GROUND_LAG = 3;
    static final double ANGLED_PITCH = -50;

    static boolean available(Snapshot s, boolean angled) {
        return s.self.onGround && !s.self.usingItem && stocked(s, angled);
    }

    /** W4 R2 L6：available 去掉身体此刻的门（着地、没在用物品） */
    static boolean stocked(Snapshot s, boolean angled) {
        MaceView m = s.mace;
        if (!m.probed || m.pearl < 0 || m.wind < 0) return false;
        if (s.self.itemCooldowns.containsKey(ItemIds.PEARL) || s.self.itemCooldowns.containsKey(ItemIds.WIND)) return false;
        // 上一颗珍珠还在天上（上次拉升风弹没撞上）：它落下来会把人拽回去，等它落地（AC-P2-48）
        if (s.self.ownPearls > 0) return false;
        return m.headroom >= (angled ? 14 : 25);
    }

    void start(SkillContext c, boolean angled) {
        start(c, angled, new AirPressure(0).observe(c));
    }

    void start(SkillContext c, boolean angled, AirPressure pressure) {
        this.angled = angled;
        Snapshot s = c.snap;
        var rng = c.rng;
        ProfParams p = MaceKit.params(tiers, c.habit, "pearlThrow");
        k = (int) Math.max(2, Math.min(4, Math.round(MaceKit.habitDraw(c.habit, "pearlWind.k", rng, 3))));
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
        if (!angled) {
            pearlPitch = -89.5 + Math.abs(sd * rng.nextGaussian());
        } else {
            pearlPitch = ANGLED_PITCH + sd * rng.nextGaussian();
            yaw += sd * rng.nextGaussian();
        }
        started = s.tick;
        count = 0;
        pearlThrown = windThrown = false;
        thrownAt = Long.MIN_VALUE;
        aiming = true;
        arrivedAt = -1;
        pearlAt = windAt = Long.MAX_VALUE;
        why = "";
        teleportsAtStart = s.self.pearlTeleports;
        plan = pressure.opening();
        meet = null;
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
            if (s.smashDue >= now && LiftReach.pearlUtility(s, plan) <= 0) return fail("counterRisk");
            // SPAR9
            PearlWindAim.Plan thrown = PearlWindAim.weigh(s, t, s.self.yaw, s.self.pitch, plan.gap(), control);
            if (thrown != null && thrown.score() >= 0.85 * plan.score()
                    && (s.smashDue < now || LiftReach.pearlUtility(s, thrown) > 0)) {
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
        int age = (int) (now - pearlAt);
        if (!pearlThrown) {
            pearlThrown = s.self.ownPearls > 0 || s.self.itemCooldowns.containsKey(ItemIds.PEARL) || ItemIds.PEARL.equals(s.report.consumed);
            if (!pearlThrown) {
                if (age > 2) return fail("pearlNotThrown");
                MaceKit.select(r, out, m.pearl);
                return Out.RUNNING;
            }
        }
        if (thrownAt > pearlAt && (s.self.itemCooldowns.containsKey(ItemIds.WIND) || ItemIds.WIND.equals(s.report.consumed))) windThrown = true;
        if (windThrown) {
            int nextSlot = AirLunge.able(s) ? AirLunge.light(s) : MaceKit.airWeapon(m);
            if (s.inv.selected != nextSlot) MaceKit.select(r, out, nextSlot);
            if (s.target() != null) MaceKit.look(r, out, MaceKit.track(s, 0));
            if (now > pearlAt + meet.tick() + MEET_SLACK) return fail(String.format(java.util.Locale.ROOT, "windMissed gap=%d meet=%d sure=%.2f%s", thrownAt - pearlAt, meet.tick(), chance, trace));
            return Out.RUNNING;
        }
        if (now > windAt + 6) return fail("noMeet" + trace);
        pearlSpeed = PearlWindAim.refine(pearlFrom, pearlSpeed, s.self.seenOwnPearl, age);
        Vec3 v = PearlWindAim.motion(s);
        var at = PearlWindAim.meet(pearlFrom, pearlSpeed, age, s.self.eye, v);
        // MC1223
        int wait = (int) Math.max(1, windAt - now);
        Vec3 eye = s.self.eye;
        for (int i = 0; i < wait; i++) {
            eye = eye.add(v);
            v = PearlWindAim.after(s, v, s.self.yaw, s.self.pitch);
        }
        var next = PearlWindAim.meet(pearlFrom, pearlSpeed, age + wait, eye, v);
        if (at == null && next == null) {
            if (now > windAt + 1) return fail("noMeet" + trace);
            MaceKit.select(r, out, m.wind);
            return Out.RUNNING;
        }
        double sure = at == null ? 0 : PearlWindAim.hit(at, age, MaceKit.aimError(s, at.yaw(), at.pitch()));
        double later = PearlWindAim.hit(next, age + wait, PearlWindAim.AIM_TOL);
        double cost = NeedValue.cost(s, ItemIds.WIND);
        double fire = windValue(s, at, age, sure) - cost;
        double waitValue = now < windAt + 6 ? windValue(s, next, age, later) - cost : 0;
        if (at != null && fire > 0 && fire >= waitValue) {
            meet = at;
            chance = sure;
            thrownAt = now;
            trace += String.format(java.util.Locale.ROOT, " windGap=%d meet=%d sure=%.2f seen=%b", age, at.tick(), sure, s.self.seenOwnPearl != null);
            MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2));
            MaceKit.use(r, out, m.wind);
        } else {
            var aim = next == null ? at : next;
            MaceKit.look(r, out, MaceKit.flick(s, aim.yaw(), aim.pitch(), 0.2));
            MaceKit.select(r, out, m.wind);
        }
        return Out.RUNNING;
    }

    private double windValue(Snapshot s, PearlWindAim.Meet hit, int age, double chance) {
        if (hit == null) return 0;
        var target = intercept != null && s.tick < arrival ? intercept : s.target();
        int flight = Math.max(1, hit.tick() - age);
        var drop = target == null ? null : LiftReach.drop(s, target, hit.at(), PearlWindAim.motion(s), flight);
        double height = hit.at().y() - (drop == null ? s.self.pos.y() : drop.targetY());
        double damage = Ballistics.MACE_ATTACK + Ballistics.maceBonus(Math.max(0, height), s.mace.density);
        if (drop == null) return chance * damage;
        return chance * drop.sure() * damage * NeedValue.H / (flight + drop.fall());
    }

    private void launch(SkillRun r, Snapshot s, IntentSink out, int gap) {
        pearlAt = s.tick;
        windAt = pearlAt + gap;
        pearlFrom = PearlWindAim.origin(s.self.eye);
        pearlSpeed = PearlWindAim.launch(s, s.self.yaw, s.self.pitch);
        MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2));
        MaceKit.use(r, out, s.mace.pearl);
        aiming = false;
    }

    boolean committed() {
        return !aiming && !windThrown && arrivedAt < 0;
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
        if (!aiming && arrivedAt < 0 && s.self.pearlTeleports > teleportsAtStart) arrivedAt = now;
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
        // MC1223
        boolean ok = err < 4 || angled && err < 12 && now - started > 10;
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
