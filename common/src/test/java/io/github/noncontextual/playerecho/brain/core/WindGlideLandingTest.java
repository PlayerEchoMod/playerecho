package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * W5R-G1（docs/waves/W5.md；数据在本机 data/20261123_w5_play4）：风弹起跳纯滑翔的短程落地。实机 Dusk 12 / 12 次升到落点上方约 20 格、水平 7–10 格，
 * 俯冲 45–51° 到离地 2.5 格才压俯仰，触地 vy −0.67…−0.73，摔落距离 12.6–18.5。闭环照 FollowLift.hopFly 的纯滑翔分支：每 tick GlideHop.decide，
 * 上升段 riseShort、下降段 pullUpDue 锁存后按 Ballistics.flarePitch；俯仰每 tick 至多转 Ballistics.PITCH_RATE。平地在落点那一层，原版滑翔摔落规则。
 */
class WindGlideLandingTest {
    static final double GROUND = 64, YAW = Ballistics.yawTo(1, 0);
    static final GlideHop.Clear FLAT = (a, b, m) -> Math.min(a.y(), b.y()) - m >= GROUND || Math.min(a.y(), b.y()) >= GROUND;

    record Landing(double x, double vy, double fallDistance, double apex, double minVyLast5) {
        boolean hurt() { return fallDistance > 3; }
    }

    /** fixed = false：照改前（W5R-G1 之前）飞，只用来确认这套闭环复现了实机的摔伤 */
    static Landing fly(double above, double vy0, double pitch0, double dist, boolean windRise, boolean fixed) {
        Vec3 goal = new Vec3(dist, GROUND, 0), pos = new Vec3(0, GROUND + above, 0);
        double[] v = {0, vy0, 0};
        double pitch = pitch0, fd = 0, apex = pos.y(), reach = Double.NaN;
        double[] recent = new double[5];
        boolean rising = windRise, flared = false;
        for (int t = 0; t < 400; t++) {
            Vec3 vel = new Vec3(v[0], v[1], v[2]);
            double h = pos.y() - GROUND, hv = Math.hypot(v[0], v[2]), remain = Math.abs(goal.x() - pos.x());
            if (rising && v[1] > 0 && fixed) rising = GlideHop.riseShort(h, hv, v[1], fd, pitch, remain);
            double want;
            if (rising && v[1] > 0) want = GlideHop.WIND_RISE_PITCH;
            else {
                if (t % 4 == 0) reach = GlideHop.reachPitch(pos, vel, YAW, goal, FLAT);
                boolean reaches = !Double.isNaN(reach);
                want = GlideHop.decide(pos, vel, YAW, pitch, true, 0, false, 0, reaches ? reach : Double.NaN, reaches, goal, GROUND + 3, Double.NaN, false, FLAT).pitch();
                if (fixed && !flared) flared = GlideHop.pullUpDue(h, hv, v[1], fd, pitch, want);
                if (flared) want = Ballistics.flarePitch(v[1]);
            }
            pitch += Math.clamp(want - pitch, -Ballistics.PITCH_RATE, Ballistics.PITCH_RATE);
            Ballistics.glideStep(v, YAW, pitch);
            if (v[1] > Ballistics.GLIDE_SAFE_VY && fd > 1) fd = 1;
            System.arraycopy(recent, 1, recent, 0, 4);
            recent[4] = v[1];
            double ny = pos.y() + v[1];
            if (ny <= GROUND) {
                fd += pos.y() - GROUND;
                double min = 0;
                for (double r : recent) min = Math.min(min, r);
                return new Landing(pos.x() + v[0], v[1], fd, apex - GROUND, min);
            }
            if (v[1] < 0) fd -= v[1];
            pos = new Vec3(pos.x() + v[0], ny, pos.z() + v[2]);
            apex = Math.max(apex, pos.y());
        }
        fail("no landing within 400 ticks");
        return null;
    }

    @Test
    void theOldControlReproducesTheReplayFall() {
        Landing old = fly(20, -0.06, 0, 7.1, false, false);
        assertTrue(old.hurt(), "replay: fall 16.4 at dxz 7.1, above 20; sim " + old);
        assertTrue(old.vy() < Ballistics.GLIDE_SAFE_VY, String.valueOf(old));
    }

    /** 7–10 格水平、15–20 格落差：从滑翔顶点（水平速度≈0）起落地，触地前竖直速度拉回安全范围、摔落距离 ≤ 3（不掉血） */
    @Test
    void shortWindGlidesFromHighAboveLandWithoutFallDamage() {
        for (double dist = 7; dist <= 10; dist += 1)
            for (double drop = 15; drop <= 20; drop += 2.5) {
                Landing l = fly(drop, -0.06, 0, dist, false, true);
                String at = "dist " + dist + " drop " + drop + ": " + l;
                assertFalse(l.hurt(), at);
                assertTrue(l.vy() > Ballistics.GLIDE_SAFE_VY, at);
            }
    }

    /** 整趟风弹起跳（档 3 开翼状态：脚离起跳面 1.89、vy 1.36、俯仰 86）：短程不再一路抬头升到 20 格，落地不摔；远程照旧升满 */
    @Test
    void windLaunchStopsClimbingOnceTheNearestSafeLandingReachesTheGoal() {
        for (double dist = 7; dist <= 10; dist += 0.5) {
            Landing fixed = fly(1.89, 1.36, 86, dist, true, true), old = fly(1.89, 1.36, 86, dist, true, false);
            String at = "dist " + dist + ": " + fixed + " vs old " + old;
            assertFalse(fixed.hurt(), at);
            assertTrue(fixed.apex() <= old.apex(), at);
        }
        Landing far = fly(1.89, 1.36, 86, 30, true, true), farOld = fly(1.89, 1.36, 86, 30, true, false);
        assertFalse(far.hurt(), String.valueOf(far));
        assertEquals(farOld.apex(), far.apex(), 1e-9, "a 30-block glide climbs as before");
    }
}
