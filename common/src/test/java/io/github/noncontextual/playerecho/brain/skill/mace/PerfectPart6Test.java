package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 0.8.0 part 6：AC-ELY-4（停滑时长 / 切回时刻）、AC-ELY-5（爬升 / 停滑按预判）、AC-PRED-2（长矛突进与地面近战的预判） */
class PerfectPart6Test {
    static HabitView habit(double aimTier, double spearTier) {
        return new HabitView() {
            public double num(String path, double fallback) {
                return switch (path) {
                    case "tier.aim" -> aimTier;
                    case "tier.spearStab" -> spearTier;
                    default -> fallback;
                };
            }

            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    static Snapshot.EnemyView lateral(Snapshot s, double x, double vz) {
        var e = new Snapshot.EnemyView();
        e.pos = new Vec3(x, 0, 0);
        e.eye = new Vec3(x, 1.62, 0);
        e.estVel = new Vec3(0, 0, vz);
        e.onGround = true;
        e.viewDelay = 3;
        s.targets.add(e);
        return e;
    }

    /** AC-ELY-4：档 2 停留按作者 20:29 成功分布，p10 / p50 / p90 = 8 / 9 / 11 */
    @Test void acEly4StallDraw() {
        Rng rng = Rng.seeded(11);
        int n = 10_000;
        int[] d = new int[n];
        for (int i = 0; i < n; i++) d[i] = ElytraTiming.stallTicksOwner(rng);
        Arrays.sort(d);
        assertEquals(8, d[n / 10]);
        assertEquals(9, d[n / 2]);
        assertEquals(11, d[n * 9 / 10]);
        assertTrue(d[0] >= 8 && d[n - 1] <= 12);
    }

    /** AC-ELY-4：档 3 在"自由下落 OPEN_TICKS tick 后 vy ≤ 0"的那一 tick 切回（展开落在顶点）；烟花剩余不够 ROCKET_LEG 时提前 */
    @Test void acEly4Tier3ApexTiming() {
        double vy = 1.25;
        int k = 0;
        while (!ElytraTiming.apexRedeploy(vy, 99)) {
            vy = Ballistics.nextFallVy(vy);
            k++;
        }
        assertEquals(k, ElytraTiming.ticksToApexOpen(1.25, 99));
        double v = vy;
        for (int i = 0; i < ElytraTiming.OPEN_TICKS; i++) v = Ballistics.nextFallVy(v);
        assertTrue(v <= 0 && v >= -0.1, "vy at the glide tick " + v);
        assertTrue(ElytraTiming.apexRedeploy(1.25, ElytraTiming.ROCKET_LEG), "rocket running out: open now");
        assertEquals(3, ElytraTiming.ticksToApexOpen(1.25, ElytraTiming.ROCKET_LEG + 3));
    }

    /** AC-ELY-5：档 2 / 3 的爬升目标是预判位置（横移 0.2 格 / tick、8 格外：偏航差 ≥ 10°）；档 2 截 15 tick */
    @Test void acEly5ClimbAimsAhead() {
        Snapshot s = new Snapshot();
        var e = lateral(s, 8, 0.2);
        s.predictTier = 2;
        Vec3 p2 = ElytraTiming.predicted(s, ElytraFlight.CLIMB_AHEAD);
        assertEquals(new Vec3(8, 0, 0.2 * 15), p2, "tier 2: lag 0 + min(15, 24)");
        double yawNow = Ballistics.yawTo(e.pos.x(), e.pos.z()), yaw2 = Ballistics.yawTo(p2.x(), p2.z());
        assertTrue(Math.abs(Angles.signedDiff(yaw2, yawNow)) >= 10);
        s.predictTier = 3;
        Vec3 p3 = ElytraTiming.predicted(s, ElytraFlight.CLIMB_AHEAD);
        assertEquals(0.2 * 15, p3.z(), 1e-9, "tier 3 ground target: ahead caps at 15");
    }

    /** AC-ELY-5：档 3 停滑时把 n tick 后的落点修到预判点上方（Steer 指向它）；已在上方 0.3 格内不按 */
    @Test void acEly5StallSteer() {
        Snapshot s = new Snapshot();
        lateral(s, 3, 0.2);
        s.predictTier = 3;
        s.self.pos = new Vec3(0, 10, 0);
        s.self.vel = new Vec3(0.1, 0.5, 0);
        List<Intent> got = new ArrayList<>();
        SkillRun r = new SkillRun(new LungeChase(t -> null), Purpose.ATTACK, Band.MAIN, 0, 0, null);
        ElytraTiming.stallSteer(r, got::add, s, 8);
        assertEquals(1, got.size());
        Steer st = (Steer) got.get(0).get(Channel.MOVE_PLANAR);
        Vec3 at = ElytraTiming.predicted(s, 8 + ElytraTiming.ROCKET_LEG), p = ElytraTiming.drifted(s, 8);
        assertEquals(at.x() - p.x(), st.dx(), 1e-9);
        assertEquals(at.z() - p.z(), st.dz(), 1e-9);
        assertTrue(got.get(0).subPriority() > r.subPriority(), "outranks the idle keys bundle");
        got.clear();
        s.self.pos = new Vec3(at.x() - (p.x() - s.self.pos.x()), 10, at.z());
        ElytraTiming.stallSteer(r, got::add, s, 8);
        assertTrue(got.isEmpty());
    }

    /** AC-PRED-2：档 3 长矛突进朝"滑到触及边缘时"的预判位置（偏向运动方向），离得越远提前越多 */
    @Test void acPred2LungeLeads() {
        Snapshot s = new Snapshot();
        var e = lateral(s, 4.5, 0.25);
        Vec3 at = LungeChase.intercept(s, e, 2);
        assertEquals(4.5, at.x(), 1e-9);
        assertTrue(at.z() > 0.25 * 2, "leads by more than lag + RTT alone: " + at.z());
        Snapshot far = new Snapshot();
        var e2 = lateral(far, 4.9, 0.25);
        assertTrue(LungeChase.intercept(far, e2, 2).z() >= at.z());
    }

    /** AC-PRED-2：近战瞄点——aim 档 3 对腾空目标按重力推（瞄点比匀速低），档 2 与 nearestPoint 逐位相同 */
    @Test void acPred2MeleeAirborne() {
        Snapshot s = new Snapshot();
        s.mace.groundY = 0;
        s.self.pos = new Vec3(0, 0, 0);
        s.self.eye = new Vec3(0, 1.62, 0);
        var e = new Snapshot.EnemyView();
        e.pos = new Vec3(2.5, 1.5, 0);
        e.eye = new Vec3(2.5, 3.12, 0);
        e.estVel = new Vec3(0, 0.1, 0);
        e.onGround = false;
        e.viewDelay = 6;
        s.targets.add(e);
        var c2 = new SkillContext(s, null, null, habit(2, 0), null, Rng.seeded(1));
        assertEquals(e.nearestPoint(s.self.eye, 1.5), AimTrack.predictedPoint(c2, e, 1.5));
        var c3 = new SkillContext(s, null, null, habit(3, 0), null, Rng.seeded(1));
        Vec3 p3 = AimTrack.predictedPoint(c3, e, 1.5), p2 = e.nearestPoint(s.self.eye, 1.5);
        assertEquals(e.boxPoint(s.self.eye, MaceKit.physics(s, e, 4.5)), p3);
        assertTrue(p3.y() < p2.y(), "gravity pulls the predicted box down: " + p3.y() + " vs " + p2.y());
    }

    /** AC-SF-8：档 3 持来源武器下落照常疾跑修落点，3 tick 内碰到才松；一直拿锤照 critFall；档 2 不松 */
    @Test void acSf8SprintUntilContact() {
        Snapshot.SelfView me = new Snapshot().self;
        me.vel = new Vec3(0.1, -0.6, 0);
        assertEquals(AirStrike.critFall(3, me), AirStrike.releaseSprint(3, me, false, () -> false), "mace-held fall unchanged");
        assertFalse(AirStrike.releaseSprint(3, me, true, () -> false), "axe held, no contact within 3 ticks: keep sprint");
        assertEquals(AirStrike.critFall(3, me), AirStrike.releaseSprint(3, me, true, () -> true), "contact soon: release");
        assertFalse(AirStrike.releaseSprint(2, me, true, () -> true), "tier 2 never releases here");
    }
}
