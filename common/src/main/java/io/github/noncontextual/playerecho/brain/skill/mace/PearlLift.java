package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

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
 * ANGLED 只在偏好表强制时用（作者斜扔 n = 1，按 Ballistics.pearlWindPitch 求风弹俯仰）。传送或开始下落即交给下降段。
 */
final class PearlLift {
    enum Out { RUNNING, AIRBORNE, FAILED }

    private final TierTable tiers;
    private boolean angled;
    private int k, settle, count;
    private double yaw, pearlPitch, windPitch, shotYaw, shotPitch;
    private long started, pearlAt, windAt, thrownAt;
    private boolean pearlThrown, windThrown, aiming, shotSet;
    /** 上一 tick 的视角（AC-P2-53：档 3 竖直扔要视角停稳） */
    private double lastYaw = Double.NaN, lastPitch = Double.NaN;
    private int tier;
    /** 档 3 竖直扔珍珠的门：瞄准误差与视角一 tick 的变化（度） */
    static final double T3_ERR = 0.5, T3_STILL = 0.5;
    private Vec3 lastPos = Vec3.ZERO;
    /** 最近一次 FAILED 的原因（只给 [lift] 诊断读，DebugCat.LIFT；BILI1207 B1 取证） */
    private String why = "";

    PearlLift(TierTable tiers) {
        this.tiers = tiers;
    }

    /** 档 3：每 tick 按珍珠的实际轨迹重解风弹朝向，地面、下落、滑翔都能扔 */
    private PearlWindAim.Plan plan;
    private PearlWindAim.Meet meet;
    private double chance;
    /** 每 tick 的视角、该朝的方向、此刻扔的把握（失败那一行日志用） */
    private String trace = "";
    private Vec3 pearlFrom, pearlSpeed, lastMotion = Vec3.ZERO;

    /** 低于这个高度是跑跳，等落地再选招 */
    private static final double HOP = 3;

    /** 人在半空时能不能起手 */
    static boolean airReady(Snapshot s) {
        return !s.self.onGround && !s.self.usingItem && stocked(s, true) && s.target() != null
                && (s.self.inWater || s.mace.height(s.self.pos.y()) > HOP && s.target().visible && PearlWindAim.best(s, s.target()) != null);
    }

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
        this.angled = angled;
        Snapshot s = c.snap;
        var rng = c.rng;
        ProfParams p = MaceKit.params(tiers, c.habit, "pearlThrow");
        k = (int) Math.max(2, Math.min(4, Math.round(MaceKit.habitDraw(c.habit, "pearlWind.k", rng, 3))));
        tier = MaceKit.tier(c.habit, "pearlThrow");
        settle = tier >= 2 ? 0 : Math.max(0, MaceKit.drawInt(p, "pearlThrow.settle", rng, 3));
        double sd = p.need("pearlThrow.aimSd");
        Snapshot.EnemyView t = s.target();
        yaw = t == null ? s.self.yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
        if (!angled) {
            pearlPitch = -89.5 + Math.abs(sd * rng.nextGaussian());
            windPitch = -89.5 + Math.abs(sd * rng.nextGaussian());
        } else {
            double d = t == null ? 8 : io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(s.self.pos, t.pos);
            pearlPitch = -50 + sd * rng.nextGaussian();
            double q = Ballistics.pearlWindPitch(pearlPitch, k, Math.max(0, d - 2));
            windPitch = (Double.isNaN(q) ? pearlPitch + 5 : q) + sd * rng.nextGaussian();
            yaw += sd * rng.nextGaussian();
        }
        started = s.tick;
        count = 0;
        pearlThrown = windThrown = shotSet = false;
        lastYaw = lastPitch = Double.NaN;
        aiming = true;
        pearlAt = windAt = Long.MAX_VALUE;
        why = "";
        lastPos = s.self.pos;
        lastMotion = s.self.projectileMotion;
        plan = null;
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
            double toward = t == null ? yaw : Ballistics.yawTo(t.pos.x() - s.self.pos.x(), t.pos.z() - s.self.pos.z());
            PearlWindAim.Plan keep = plan == null ? null : PearlWindAim.weigh(s, t, plan.pitch() <= -89 ? plan.yaw() : toward, plan.pitch(), plan.gap());
            PearlWindAim.Plan best = keep != null && (now - started) % 4 != 0 ? keep : PearlWindAim.best(s, t);
            plan = keep != null && keep.score() * 1.2 >= best.score() ? keep : best;
            if (plan == null) return fail("noPlan");
            double moved = Double.isNaN(lastPitch) ? 999 : Math.hypot(Angles.signedDiff(s.self.yaw, lastYaw) * Math.cos(Math.toRadians(s.self.pitch)), s.self.pitch - lastPitch);
            lastYaw = s.self.yaw;
            lastPitch = s.self.pitch;
            // 头停稳再扔：甩着头扔出去，后面几 tick 视角还在回摆，风弹对不上
            PearlWindAim.Plan thrown = moved < T3_STILL ? PearlWindAim.weigh(s, t, s.self.yaw, s.self.pitch, plan.gap()) : null;
            if (thrown != null && thrown.score() >= 0.85 * plan.score()) {
                pearlAt = now;
                windAt = now + plan.gap();
                pearlFrom = PearlWindAim.origin(s.self.eye);
                pearlSpeed = PearlWindAim.launch(s, s.self.yaw, s.self.pitch);
                MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2));
                MaceKit.use(r, out, m.pearl);
                aiming = false;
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
        if (!pearlThrown && (s.self.itemCooldowns.containsKey(ItemIds.PEARL) || ItemIds.PEARL.equals(s.report.consumed))) pearlThrown = true;
        if (!pearlThrown && now > pearlAt + 2) return fail("pearlNotThrown");
        int age = (int) (now - pearlAt);
        if (!windThrown && thrownAt > pearlAt && (s.self.itemCooldowns.containsKey(ItemIds.WIND) || ItemIds.WIND.equals(s.report.consumed))) windThrown = true;
        if (windThrown) {
            MaceKit.select(r, out, AirLunge.able(s) ? AirLunge.light(s) : MaceKit.airWeapon(m));
            if (s.target() != null) MaceKit.look(r, out, MaceKit.track(s, 0));
            if (now > pearlAt + meet.tick() + MEET_SLACK) return fail(String.format(java.util.Locale.ROOT, "windMissed gap=%d meet=%d sure=%.2f%s", thrownAt - pearlAt, meet.tick(), chance, trace));
            return Out.RUNNING;
        }
        Vec3 v = PearlWindAim.motion(s);
        PearlWindAim.Meet at = PearlWindAim.meet(pearlFrom, pearlSpeed, age, s.self.eye, v);
        PearlWindAim.Meet next = PearlWindAim.meet(pearlFrom, pearlSpeed, age + 1, s.self.eye.add(v), PearlWindAim.after(s, v, s.self.yaw, s.self.pitch));
        if (at == null || age > plan.gap() + 6) return fail("noMeet" + trace);
        double sure = PearlWindAim.hit(at, age, MaceKit.aimError(s, at.yaw(), at.pitch()));
        trace += String.format(java.util.Locale.ROOT, " %d:%.1f/%.1f>%.1f/%.1f=%.2f", age, s.self.yaw, s.self.pitch, at.yaw(), at.pitch(), sure);
        // 再等一 tick 也不会更准就扔：越等撞上的地方越远
        if (now >= windAt && sure >= 0.9 * PearlWindAim.hit(next, age + 1, PearlWindAim.AIM_TOL)) {
            meet = at;
            chance = sure;
            thrownAt = now;
            MaceKit.look(r, out, MaceKit.flick(s, s.self.yaw, s.self.pitch, 1));
            MaceKit.use(r, out, m.wind);
        } else {
            PearlWindAim.Meet aim = next == null ? at : next;
            boolean hold = PearlWindAim.hit(aim, age + 1, MaceKit.aimError(s, aim.yaw(), aim.pitch())) >= 0.9 * PearlWindAim.hit(aim, age + 1, PearlWindAim.AIM_TOL);
            MaceKit.look(r, out, hold ? MaceKit.flick(s, s.self.yaw, s.self.pitch, 0.2) : MaceKit.flick(s, aim.yaw(), aim.pitch(), 0.2));
            MaceKit.select(r, out, m.wind);
        }
        return Out.RUNNING;
    }

    boolean aiming() {
        return aiming;
    }

    /** 弹道算出的相撞 tick 再留几 tick 传输延迟；这两个角度本来就撞不上时按竖直扔的算 */
    static final int MEET_SLACK = 5;

    private long meetBy() {
        int gap = (int) Math.max(1, thrownAt - pearlAt);
        Ballistics.PearlWind hit = Ballistics.pearlWind(angled ? pearlPitch : -90, angled ? windPitch : -90, gap);
        if (hit == null) hit = Ballistics.pearlWind(-90, -90, gap);
        return pearlAt + (hit == null ? 20 : hit.tick()) + MEET_SLACK;
    }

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
        boolean teleported = s.self.pos.sub(lastPos).sub(lastMotion).length() > 2;
        lastPos = s.self.pos;
        lastMotion = s.self.projectileMotion;
        MaceKit.keys(r, out, 0, 0, false, false);
        if (tier >= 3) return solved(r, c, out, teleported);
        if (aiming) {
            // 转不到位 30 tick 就放弃、回规则表（0.6.1 是 60）；转头时手上拿武器，不拿着珍珠站着
            if (now - started > 30) return fail("aimTimeout30");
            if (!io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.survivable(s)) return fail("lethalPearl");
            // 瞄珍珠时被打离地面（4y）：不在空中接着扔珍珠 + 风弹
            if (!s.self.onGround && !s.self.inWater) return fail("offGroundAim");
            double err = MaceKit.aimError(s, yaw, pearlPitch);
            double moved = Double.isNaN(lastPitch) ? 999 : Math.hypot(Angles.signedDiff(s.self.yaw, lastYaw) * Math.cos(Math.toRadians(s.self.pitch)), s.self.pitch - lastPitch);
            lastYaw = s.self.yaw;
            lastPitch = s.self.pitch;
            // 竖直扔不放宽：珍珠偏离竖直 6–10° 时紧跟着扔的风弹撞不上它（ac_m3_ground_fight：−83° 扔珍珠、−79° 扔风弹，没传送，白等 30 tick，
            // 仰头期间看不见身边的敌人）；斜扔照旧等 10 tick 后放宽到 12°。档 3 竖直扔要停稳（AC-P2-53：两发夹角 ≤ 1.5° 才撞得上，
            // 误差第一次进 4° 时头还在以约 20° / tick 转）
            boolean ok = !angled && tier >= 3 ? err <= T3_ERR && moved < T3_STILL : err < 4 || angled && err < 12 && now - started > 10;
            if (ok) count++;
            if (count > settle) {
                pearlAt = now;
                windAt = now + k;
                // 出手方向 = 这一 tick 的视角，这一 tick 不再转头（AC-P2-53：原来看到冷却的下一 tick 才记，记下的是已转过去的视角）
                shotYaw = s.self.yaw;
                shotPitch = s.self.pitch;
                shotSet = true;
                MaceKit.look(r, out, MaceKit.flick(s, shotYaw, shotPitch, 3));
                MaceKit.use(r, out, m.pearl);
                aiming = false;
            } else {
                // 档 3 竖直扔按 0.5° 的容差瞄（AimModel 的跟踪抖动按目标角半径收，Fitts）：按 3° 瞄时每 tick 的漂移常 > 0.3°，停不稳
                MaceKit.look(r, out, MaceKit.flick(s, yaw, pearlPitch, !angled && tier >= 3 ? T3_ERR : 3));
                MaceKit.select(r, out, m.pearl);
            }
            return Out.RUNNING;
        }
        if (!pearlThrown && (s.self.itemCooldowns.containsKey(ItemIds.PEARL) || ItemIds.PEARL.equals(s.report.consumed))) {
            pearlThrown = true;
            // 竖直扔：珍珠实际飞出去的方向（扔那一 tick 的视角，AC-P2-50 / 53），风弹照这个方向扔；出手那一 tick 已记下
            if (!shotSet) {
                shotYaw = s.self.yaw;
                shotPitch = s.self.pitch;
            }
        }
        if (!pearlThrown && now > pearlAt + 2) return fail("pearlNotThrown");
        if (!windThrown && (s.self.itemCooldowns.containsKey(ItemIds.WIND) || ItemIds.WIND.equals(s.report.consumed)) && now > windAt) {
            windThrown = true;
            thrownAt = now - 1;
        }
        // 竖直扔：两发要差 ≲ 1° 才撞得上（18 格高、两个碰撞箱半宽和约 0.28 格）。风弹对着珍珠实际的方向，视角还没稳在 1.5° 内就多等 ≤ 3 tick
        // （风弹比珍珠快、珍珠在减速，晚几 tick 仍追得上）；原来到 T + k 就扔，视角正在晃时 −90° 的珍珠配 −83° 的风弹（0.7.6 整套第 1 回合）
        boolean vertical = !angled && pearlThrown;
        double wy = vertical ? shotYaw : yaw, wp = vertical ? shotPitch : windPitch;
        MaceKit.look(r, out, MaceKit.flick(s, wy, now >= pearlAt + 1 ? wp : pearlPitch, vertical ? 1 : 3));
        boolean steady = !vertical || MaceKit.aimError(s, wy, wp) < 1.5 || now >= windAt + 3;
        if (!windThrown && now >= windAt && steady) MaceKit.use(r, out, m.wind);
        else if (!windThrown) MaceKit.select(r, out, m.wind);
        else MaceKit.select(r, out, MaceKit.airWeapon(s.mace));
        if (teleported) return Out.AIRBORNE;
        // 风弹扔出去、过了弹道算出的相撞时刻还没传送 = 风弹没撞上珍珠（扔完挨了一下被击退、准星偏了）：真人看得见没成，回规则表；
        // 原来要等珍珠自己落回来（最多 80 tick），被围着时一直仰头站着（ac_m3_ground_fight 每轮约 1/6 卡在 lift.pearl）
        if (windThrown && now > meetBy()) return fail("windMissed");
        if (now - pearlAt > 80) return fail("pearl80");
        return Out.RUNNING;
    }
}
