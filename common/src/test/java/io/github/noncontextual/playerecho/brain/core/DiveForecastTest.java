package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.skill.MaceKit;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** 防锤预报（design/mace_defence_drift_design.md A2）：公式、伤害估计、AC-MDEF-1 精度 */
class DiveForecastTest {
    /** 弹道步与锤兵的 MaceKit.physics 同一公式（无地面时逐位相同） */
    @Test
    void ballisticMatchesMaceKitPhysics() {
        Snapshot s = new Snapshot();
        s.mace.groundY = Double.NaN;
        s.predictTier = 3;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.pos = new Vec3(3, 20, -2);
        e.estVel = new Vec3(0.3, 0.4, -0.2);
        e.onGround = false;
        for (int k = 1; k <= 25; k++) {
            Vec3 m = MaceKit.physics(s, e, k);
            DiveForecast.Body b = new DiveForecast.Body(3, 20, -2, 0.3, 0.4, -0.2);
            for (int i = 0; i < k; i++) b = DiveForecast.ballisticStep(b);
            assertEquals(m.x(), b.x(), 1e-12, "x k=" + k);
            assertEquals(m.y(), b.y(), 1e-12, "y k=" + k);
            assertEquals(m.z(), b.z(), 1e-12, "z k=" + k);
        }
    }

    /** 锤加成分段与设计稿 A2 的三个例子（满下界合金 + 保护 IV×4：护甲 20、韧性 12、EPF 16） */
    @Test
    void damageExamplesFromDesign() {
        assertEquals(0, DiveForecast.maceBonus(1.5));
        assertEquals(12, DiveForecast.maceBonus(3), 1e-12);
        assertEquals(22, DiveForecast.maceBonus(8), 1e-12);
        assertEquals(24, DiveForecast.maceBonus(10), 1e-12);
        assertEquals(9.1, DiveForecast.maceDamage(10, 0, 0, 20, 12, 16, -1), 0.05);
        assertEquals(14.7, DiveForecast.maceDamage(20, 0, 0, 20, 12, 16, -1), 0.05);
        assertEquals(40.8, DiveForecast.maceDamage(20, 5, 0, 20, 12, 16, -1), 0.05);
        // 暴击乘在 基础 + 加成 + 密度 之上：无甲时 = 1.5 × (6 + 24 + 25)
        assertEquals(1.5 * (6 + 24 + 25), DiveForecast.maceDamage(10, 5, 0, 0, 0, 0, -1), 1e-9);
        // 破甲 IV 让减伤分数 −0.6；抗性 II −40%
        assertTrue(DiveForecast.maceDamage(10, 0, 4, 20, 12, 0, -1) > DiveForecast.maceDamage(10, 0, 0, 20, 12, 0, -1));
        assertEquals(0.6 * DiveForecast.maceDamage(10, 0, 0, 0, 0, 0, -1), DiveForecast.maceDamage(10, 0, 0, 0, 0, 0, 1), 1e-9);
    }

    /** 自己站着不动、他从正上方掉下来：有接触；他在 8 格外竖直落：没有 */
    @Test
    void contactGeometry() {
        DiveForecast.Body me = new DiveForecast.Body(0, 0, 0, 0, 0, 0);
        DiveForecast.Forecast over = DiveForecast.forecast(new DiveForecast.Body(0.5, 10, 0, 0, 0, 0), false, 0, 0, 0, me, true, 0, true);
        assertTrue(over.threat());
        assertTrue(over.fallAtMin() > DiveForecast.MIN_FALL);
        DiveForecast.Forecast far = DiveForecast.forecast(new DiveForecast.Body(8, 10, 0, 0, 0, 0), false, 0, 0, 0, me, true, 0, true);
        assertFalse(far.threat());
    }

    /**
     * AC-MDEF-1：弹道 100 段、滑翔转弹道 100 段（视图延迟 2 tick）。威胁首次成立 + r（= 2）的那一 tick：
     * 弹道段 |看到的帧 + ETA_min − 真实接触帧| ≤ 1 的比例 ≥ 0.90；滑翔段真实接触落在 [ETA_min − 1, ETA_max + 1] 的比例 ≥ 0.90；
     * 全程可见时 |fallEst − 真值| ≤ 0.5 的比例 ≥ 0.95；中途才可见的段 fallEst ≤ 真值的比例 = 1
     */
    @Test
    void ac_mdef_1_forecastAccuracy() {
        Random rnd = new Random(1029);
        int ballOk = 0, glideOk = 0, fallOk = 0, fallN = 0, midOk = 0, midN = 0;
        int ball = 0, glide = 0;
        while (ball < 100) {
            double dist = 2 + rnd.nextDouble() * 8, ang = rnd.nextDouble() * 2 * Math.PI;
            double vh = 0.05 + rnd.nextDouble() * 0.45, vy = 0.9 + rnd.nextDouble() * 0.9;
            DiveSim sim = DiveSim.ballistic(dist * Math.cos(ang), dist * Math.sin(ang), -vh * Math.cos(ang), vy, -vh * Math.sin(ang));
            if (sim.contact < 0) continue;
            ball++;
            int[] r = measure(sim, false);
            ballOk += r[0];
            fallOk += r[1];
            fallN += r[2];
            DiveSim mid = DiveSim.ballistic(dist * Math.cos(ang), dist * Math.sin(ang), -vh * Math.cos(ang), vy, -vh * Math.sin(ang));
            int apex = 0;
            for (int k = 1; k < mid.frames(); k++) if (mid.states.get(k).y() > mid.states.get(apex).y()) apex = k;
            mid.visibleFrom = Math.min(mid.frames() - 1, apex + 2);
            int[] m = midFall(mid);
            midOk += m[0];
            midN += m[1];
        }
        while (glide < 100) {
            double dist = 6 + rnd.nextDouble() * 10, ang = rnd.nextDouble() * 2 * Math.PI;
            double h = 14 + rnd.nextDouble() * 14, sp = 0.5 + rnd.nextDouble() * 0.6;
            double yaw = Math.toDegrees(Math.atan2(Math.cos(ang), -Math.sin(ang)));
            // 朝我飞：look = (−sin yaw, cos yaw) 指向 (−cos ang, −sin ang)
            double pitch = 15 + rnd.nextDouble() * 35;
            DiveForecast.Body start = new DiveForecast.Body(dist * Math.cos(ang), h, dist * Math.sin(ang), -sp * Math.cos(ang), -0.3, -sp * Math.sin(ang));
            DiveSim sim = DiveSim.glide(start, yaw, pitch, 2 + rnd.nextInt(14));
            if (sim.contact < 0) continue;
            glide++;
            glideOk += measure(sim, true)[0];
        }
        System.out.printf("AC-MDEF-1 ballistic %d/100 glide %d/100 fallEst %d/%d mid %d/%d%n", ballOk, glideOk, fallOk, fallN, midOk, midN);
        assertTrue(ballOk >= 90, "ballistic ETA within 1 tick " + ballOk + "/100");
        assertTrue(glideOk >= 90, "glide contact within [ETA_min - 1, ETA_max + 1] " + glideOk + "/100");
        assertTrue(fallOk >= 0.95 * fallN, "fallEst within 0.5 " + fallOk + "/" + fallN);
        assertEquals(midN, midOk, "mid-air first sight fallEst <= true");
    }

    /** {ETA 命中, fallEst 命中, fallEst 样本数} */
    private static int[] measure(DiveSim sim, boolean glideCase) {
        MaceWatch w = new MaceWatch(sim.id);
        Integer firstThreat = null;
        for (int t = sim.delay; t - sim.delay < sim.frames(); t++) {
            Snapshot.ThreatView v = sim.view(t);
            w.update(v, t, true);
            if (!w.airborne() || v.pos.y() < 3) continue;
            DiveForecast.Forecast f = forecast(w, v);
            if (firstThreat == null && f.threat()) firstThreat = t;
            if (firstThreat != null && t == firstThreat + 2) {
                int fr = (int) v.frame;
                boolean ok = glideCase ? f.threat() && sim.contact >= fr + f.etaMin() - 1 && sim.contact <= fr + f.etaMax() + 1
                        : f.threat() && Math.abs(fr + f.etaMin() - sim.contact) <= 1;
                boolean fallGood = Math.abs(w.fallEst() - sim.fall.get(fr)) <= 0.5;
                return new int[]{ok ? 1 : 0, glideCase ? 0 : fallGood ? 1 : 0, glideCase ? 0 : 1};
            }
        }
        return new int[]{0, 0, glideCase ? 0 : 1};
    }

    private static int[] midFall(DiveSim sim) {
        MaceWatch w = new MaceWatch(sim.id);
        int ok = 0, n = 0;
        for (int t = sim.delay; t - sim.delay < sim.frames(); t++) {
            Snapshot.ThreatView v = sim.view(t);
            w.update(v, t, true);
            if (!v.visible || !w.airborne()) continue;
            n++;
            if (w.fallEst() <= sim.fall.get((int) v.frame) + 1e-9) ok++;
        }
        return new int[]{ok == n ? 1 : 0, 1};
    }

    static DiveForecast.Forecast forecast(MaceWatch w, Snapshot.ThreatView v) {
        Vec3 vel = MaceWatch.velocity(v);
        DiveForecast.Body diver = DiveForecast.observed(v.pos.x(), v.pos.y(), v.pos.z(), vel.x(), vel.y(), vel.z(), v.gliding);
        return DiveForecast.forecast(diver, v.gliding, v.yaw, v.pitch, w.fallEst(), new DiveForecast.Body(0, 0, 0, 0, 0, 0), true, 0, true);
    }
}
