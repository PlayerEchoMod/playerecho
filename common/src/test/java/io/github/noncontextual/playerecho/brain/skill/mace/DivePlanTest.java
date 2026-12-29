package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** DivePlan 闭环：按原版滑翔 / 烟花 / 自由落体推进自己，俯仰每 tick 最多转 10°，照规划转视角、换甲；换甲后看眼睛进不进触及 */
class DivePlanTest {
    final Snapshot s = new Snapshot();
    final Snapshot.EnemyView t = new Snapshot.EnemyView();

    DivePlanTest() {
        t.id = 1;
        t.visible = true;
        t.pos = new Vec3(0, 0, 0);
        t.eye = new Vec3(0, 1.62, 0);
        s.targets.add(t);
        s.mace.groundY = 0;
    }

    /** 返回 {接触 tick（-1 = 没砸到）, 换甲时水平距离, 换甲时高度, 接触时 vy} */
    double[] run(Vec3 pos, Vec3 vel, double pitch, int boost, double fd, Vec3 tv, StringBuilder log) {
        double[] v = {vel.x(), vel.y(), vel.z()};
        double x = pos.x(), y = pos.y(), z = pos.z(), yaw = Ballistics.yawTo(vel.x(), vel.z()), aimFrom = pitch, aimTo = pitch;
        int aimN = 1, aimK = 1;
        t.estVel = tv;
        for (int tick = 0; tick < 120; tick++) {
            s.tick = tick;
            s.self.pos = new Vec3(x, y, z);
            s.self.vel = new Vec3(v[0], v[1], v[2]);
            s.self.eye = s.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
            s.self.pitch = (float) pitch;
            s.self.yaw = (float) yaw;
            s.self.fallDistance = fd;
            s.self.fireworkBoostLeft = boost;
            t.dist = s.self.eye.sub(t.pos).length();
            DivePlan.Result r = DivePlan.plan(s, 2, 0, boost, pitch);
            if (log != null) log.append(String.format("t=%d h=%.1f above=%.1f vh=%.2f vy=%.2f pitch=%.0f ok=%s now=%s cmd=%.0f in=%d%n", tick,
                    Math.hypot(x - t.pos.x(), z - t.pos.z()), y - t.pos.y(), Math.hypot(v[0], v[2]), v[1], pitch, r.ok(), r.swapNow(), r.pitch(), r.swapIn()));
            if (r.ok() && r.swapNow()) {
                double h0 = Math.hypot(x - t.pos.x(), z - t.pos.z()), a0 = y - t.pos.y();
                for (int k = 1; k <= 14; k++) {
                    x += v[0];
                    y += v[1];
                    z += v[2];
                    if (v[1] < 0) fd -= v[1];
                    if (y <= 0) return new double[]{-1, h0, a0, 0};
                    Vec3 at = t.pos.add(tv.scale(k));
                    double dx = Math.max(0, Math.abs(x - at.x()) - 0.3), dz = Math.max(0, Math.abs(z - at.z()) - 0.3), ey = y + Ballistics.EYE;
                    double dy = ey < at.y() ? at.y() - ey : Math.max(0, ey - at.y() - 1.8);
                    if (k >= 2 && Math.sqrt(dx * dx + dy * dy + dz * dz) <= 3 && fd > 1.5 && v[1] < 0) return new double[]{k, h0, a0, v[1]};
                    v[0] *= 0.91;
                    v[2] *= 0.91;
                    v[1] = Ballistics.nextFallVy(v[1]);
                }
                return new double[]{-1, h0, a0, 0};
            }
            if (!r.ok() && tick > 3) return new double[]{-2, 0, 0, 0};
            // AimModel 的主运动：目标偏开计划终点超过 10° 才重新甩
            if (Math.abs(r.pitch() - aimTo) > 10 || aimK >= aimN && Math.abs(r.pitch() - pitch) > 1) {
                aimFrom = pitch;
                aimTo = r.pitch();
                aimN = DivePlan.turnTicks(Math.abs(aimTo - aimFrom));
                aimK = 0;
            } else aimTo = r.pitch();
            aimK++;
            pitch = aimFrom + (aimTo - aimFrom) * DivePlan.minJerk((double) aimK / aimN);
            yaw += Math.max(-12, Math.min(12, Angles.signedDiff(r.yaw(), yaw)));
            Ballistics.glideStep(v, yaw, pitch);
            x += v[0];
            y += v[1];
            z += v[2];
            if (v[1] < 0) fd -= v[1];
            if (v[1] > Ballistics.GLIDE_SAFE_VY && fd > 1) fd = 1;
            if (boost > 0) {
                Ballistics.fireworkStep(v, Ballistics.direction(yaw, pitch));
                boost--;
            }
            t.pos = t.pos.add(tv);
            if (y <= 0) return new double[]{-3, 0, 0, 0};
        }
        return new double[]{-4, 0, 0, 0};
    }

    double[] scenario(String name, Vec3 pos, Vec3 vel, double pitch, int boost, Vec3 tv) {
        t.pos = Vec3.ZERO;
        StringBuilder log = new StringBuilder();
        double[] r = run(pos, vel, pitch, boost, 0, tv, log);
        System.out.println("== " + name + " -> " + java.util.Arrays.toString(r) + System.lineSeparator() + log);
        return r;
    }

    // THRUST1228
    @Test void theFirstImpulseChangesSpeedOneTickBeforeDistance() {
        double[][] observed = {
                {5.48570, 12.00248, .98570, .00248},
                {6.45732, 12.00464, 1.32289, .14865},
                {7.75880, 12.15775, 1.48782, .22412},
                {9.22253, 12.38842, 1.56895, .26290},
                {10.76608, 12.65885, 1.60885, .28278},
                {12.34889, 12.94964, 1.62848, .29296},
                {13.95102, 13.25084, 1.63814, .29816},
                {15.56264, 13.55733, 1.64289, .30081},
                {17.17894, 13.86654, 1.64523, .30217}
        };
        Vec3 look = Ballistics.direction(-90, -10);
        double[] pos = {4.5, 12, 12.5}, v = {1, 0, 0};
        for (int k = 1; k <= observed.length; k++) {
            ElytraTiming.glide(pos, v, look, Double.POSITIVE_INFINITY, k, 0, k >= Ballistics.THRUST_DELAY);
            assertArrayEquals(observed[k - 1], new double[]{pos[0], pos[1], v[0], v[1]}, .001);
        }
        double[] at = {6.45732, 12.00464, 12.5}, tail = {1.32289, .14865, 0};
        ElytraTiming.glide(at, tail, look, Double.POSITIVE_INFINITY, 1, 1, false);
        assertArrayEquals(observed[2], new double[]{at[0], at[1], tail[0], tail[1]}, .001);
    }

    @Test void aNewShotCannotBorrowAnAttachedRocketsEarlierImpulse() {
        s.self.gliding = true;
        s.self.pos = new Vec3(0, 2.5, -7);
        s.self.eye = new Vec3(0, 2.9, -7);
        s.self.vel = new Vec3(0, -.9, .5);
        s.self.pitch = 20;
        t.onGround = true;
        int life = Ballistics.fireworkLifeMin(1);
        assertFalse(DivePlan.reachesAfterBoost(s, 2, 0, life, 20));
        assertTrue(DivePlan.reachesAfterBoost(s, 2, 1, life, 20));
        assertTrue(DivePlan.plan(s, 2, 2, life, 20).ok());
    }

    @Test void aSwapCarriesTheLatestSpeedFromTheActualPosition() {
        s.self.gliding = true;
        s.self.pos = new Vec3(5.48570, 12.00248, 12.5);
        s.self.vel = new Vec3(.98570, .00248, 0);
        s.self.yaw = -90;
        s.self.pitch = -10;
        s.self.fireworkBoostLeft = 1;
        double now = ElytraTiming.apex(12.00248, .00248);
        double next = ElytraTiming.apex(12.00464, .14865);
        assertEquals((now + next) / 2, ElytraTiming.apexNearest(s, 0, Double.POSITIVE_INFINITY, new double[3], new double[3]), .001);
    }

    @Test void aRoofCancelsTheMotionBeforeTheAttachedRocketPushesAgain() {
        double[] pos = {0, 10, 0}, v = {1, .7, 0};
        Vec3 look = Ballistics.direction(-90, -45);
        assertEquals(0, ElytraTiming.glide(pos, v, look, 10, 1, 1, false));
        assertEquals(10, pos[1]);
        assertEquals(.85 * look.y(), v[1], 1e-9);
        assertEquals(0, ElytraTiming.glide(pos, v, look, 10, 2, 1, false));
        assertEquals(0, v[1]);
        assertEquals(10, pos[1]);
    }

    @Test
    void dives() {
        double[][] r = {
                scenario("diag 14/10 boost", new Vec3(-14, 10, 0), new Vec3(1.54, 0.66, 0), -20, 12, Vec3.ZERO),
                scenario("diag 8/15 boost", new Vec3(-8, 15, 0), new Vec3(1.56, 0.6, 0), -20, 6, Vec3.ZERO),
                scenario("reopen 5/6", new Vec3(-5, 6, 0), new Vec3(0.3, -0.1, 0), 50, 0, Vec3.ZERO),
                scenario("diag 14/10 strafe", new Vec3(-14, 10, 0), new Vec3(1.54, 0.66, 0), -20, 12, new Vec3(0, 0, 0.2)),
                scenario("glide 18/12", new Vec3(-18, 12, 0), new Vec3(1.0, -0.2, 0), 20, 0, new Vec3(0, 0, -0.2)),
                scenario("far low 25/5", new Vec3(-25, 5, 0), new Vec3(1.0, -0.1, 0), 0, 0, Vec3.ZERO),
        };
        t.pos = Vec3.ZERO;
        t.estVel = Vec3.ZERO;
        for (double h = 6; h >= 1; h -= 0.5) {
            double[] st = {-h, h, 0, 1.06, -1.06, 0, 5, Ballistics.yawTo(1, 0)};
            double[] e = DivePlan.contact(s, st, 0, 2, 45);
            System.out.println("powered h=" + h + " score=" + e[0] + " miss=" + e[1]);
        }
        assertTrue(r[0][0] > 0 && r[2][0] > 0 && r[3][0] > 0 && r[4][0] > 0 && r[5][0] > 0);
        assertEquals(-2, r[1][0], "pushing over above the target cannot reach it");
    }
}
