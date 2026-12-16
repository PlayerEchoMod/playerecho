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
            if (boost > 0) {
                Ballistics.fireworkStep(v, Ballistics.direction(yaw, pitch));
                boost--;
            }
            Ballistics.glideStep(v, yaw, pitch);
            x += v[0];
            y += v[1];
            z += v[2];
            if (v[1] < 0) fd -= v[1];
            if (v[1] > Ballistics.GLIDE_SAFE_VY && fd > 1) fd = 1;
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
