package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Rng;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** AC-B1-11：AimModel 的确定性、量化、主运动时长与峰值、1 tick 到位率、收敛（docs/SKILLS.md §3.7.3） */
class AimModelTest {
    /** 完全体一 tick 转到位，之后不漂 */
    @org.junit.jupiter.api.Test void thePerfectBodySnapsAndHolds() {
        AimModel m = new AimModel(tier(3, 1, 0.12).perfect(), Rng.seeded(7));
        assertTrue(m.perfect());
        for (float[] to : new float[][]{{170, 80}, {-95, -60}, {-92, -58}, {-92, -58}}) {
            float[] at = m.step(0, 0, to[0], to[1], 3, false);
            assertEquals(to[0], at[0], 0.13);assertEquals(to[1], at[1], 0.13);
        }
    }

    /** aim.json 档 1–3（base：w 10、over 0.06、ouTheta 0.15、trackGain 0.6、throwDeg 10） */
    static AimModel.Params tier(int t, double speed, double quantum) {
        return switch (t) {
            case 1 -> new AimModel.Params(1.2, 2.4, 10, 0.06, 0.18, 0.08, 4.0, 7, 10.0, 0.15, 0.6, 10, speed, quantum);
            case 2 -> new AimModel.Params(1.0, 2.0, 10, 0.06, 0.15, 0.06, 2.5, 4, 8.0, 0.15, 0.6, 10, speed, quantum);
            default -> new AimModel.Params(1.0, 1.7, 10, 0.06, 0.12, 0.05, 1.5, 2, 6.0, 0.15, 0.6, 10, speed, quantum);
        };
    }

    /** 估的「过几 tick 还差几度」和转头模型自己跑出来的对得上；换方向之前已经细瞄了几 tick，下一次视觉修正随时会来 */
    @Test
    void theEstimateOfWhatIsLeftMatchesTheHead() {
        for (int tier = 1; tier <= 3; tier++)
            for (double turn : new double[]{4, 8, 15, 40}) {
                double[] sum = new double[8];
                int runs = 600;
                AimModel known = new AimModel(tier(tier, 1, 0), Rng.seeded(1));
                for (int i = 0; i < runs; i++) {
                    AimModel m = new AimModel(tier(tier, 1, 0), Rng.seeded(100 + i));
                    double way = 2 * Math.PI * i / runs;
                    float yaw = 0, pitch = 0;
                    for (int k = 0; k < 6 + i % 3; k++) {
                        float[] at = m.step(yaw, pitch, 3, 0, 0.2, false);
                        yaw = at[0]; pitch = at[1];
                    }
                    float toYaw = yaw + (float) (turn * Math.cos(way)), toPitch = pitch + (float) (turn * Math.sin(way));
                    for (int k = 0; k < sum.length; k++) {
                        sum[k] += Math.pow(wrap(toYaw - yaw), 2) + Math.pow(toPitch - pitch, 2);
                        float[] at = m.step(yaw, pitch, toYaw, toPitch, 0.2, false);
                        yaw = at[0]; pitch = at[1];
                    }
                }
                for (int k = 0; k < sum.length; k++) {
                    double real = Math.sqrt(sum[k] / runs), guess = known.left(turn, k);
                    assertTrue(Math.abs(real - guess) <= Math.max(0.35 * real, 0.45 * tier(tier, 1, 0).floor() + 0.6),
                            "tier " + tier + " turn " + turn + " after " + k + ": head " + real + ", estimate " + guess);
                }
            }
        assertEquals(0, new AimModel(tier(3, 1, 0).perfect(), Rng.seeded(1)).left(60, 1), 1e-9);
    }

    private static double wrap(double a) {
        return Angles.wrap(a);
    }

    private static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    @Test
    void zeroAmplitudeFeedbackKeepsBothAxesFiniteAndCanTurnAgain() {
        for (double quantum : new double[]{0, 0.12}) {
            for (float[] goal : new float[][]{{90, 0}, {0, 30}, {90, 30}}) {
                AimModel.Params quiet = new AimModel.Params(1, 1.7, 10, 0, 0, 0, 0, 1, 0, 0.15, 0.6, 10, 1, quantum);
                AimModel m = new AimModel(quiet, Rng.seeded(4));
                var outside = new io.github.noncontextual.playerecho.brain.core.Aim.Box(1, 2, 1, 2);
                float yaw = 0, pitch = 0;
                for (int t = 0; t < 8; t++) {
                    float[] at = m.step(yaw, pitch, 0, 0, 1, false, outside);
                    assertArrayEquals(new float[]{0, 0}, at, "no directional error for a zero-amplitude correction");
                    assertTrue(Double.isFinite(m.errorYaw()), "zero-amplitude feedback must not poison yaw error");
                    yaw = at[0]; pitch = at[1];
                }
                for (int t = 0; t < 80; t++) {
                    float[] at = m.step(yaw, pitch, goal[0], goal[1], 0, true);
                    assertTrue(Float.isFinite(at[0]) && Float.isFinite(at[1]));
                    yaw = at[0]; pitch = at[1];
                }
                assertEquals(goal[0], yaw, 0.2, "new yaw request after zero-amplitude feedback");
                assertEquals(goal[1], pitch, 0.2, "new pitch request after zero-amplitude feedback");
            }
        }
    }

    @Test
    void zeroAmplitudeFeedbackWithHabitNoiseRemainsFinite() {
        AimModel m = new AimModel(tier(3, 1, 0.12), Rng.seeded(4));
        var outside = new io.github.noncontextual.playerecho.brain.core.Aim.Box(1, 2, 1, 2);
        float yaw = 0, pitch = 0;
        for (int t = 0; t < 200; t++) {
            float[] at = m.step(yaw, pitch, yaw, pitch, 1, false, outside);
            assertTrue(Float.isFinite(at[0]) && Float.isFinite(at[1]));
            assertTrue(Double.isFinite(m.errorYaw()));
            yaw = at[0]; pitch = at[1];
        }
    }

    @Test
    void sameSeedSameOutput() {
        AimModel a = new AimModel(tier(2, 1, 0.12), Rng.seeded(4)), b = new AimModel(tier(2, 1, 0.12), Rng.seeded(4));
        float ya = 0, pa = 0, yb = 0, pb = 0;
        for (int t = 0; t < 200; t++) {
            float dy = (float) (Math.sin(t * 0.1) * 120), dp = (float) (Math.cos(t * 0.07) * 20);
            float[] ra = a.step(ya, pa, dy, dp), rb = b.step(yb, pb, dy, dp);
            assertArrayEquals(ra, rb);
            ya = ra[0];
            pa = ra[1];
            yb = rb[0];
            pb = rb[1];
        }
    }

    @Test
    void turnsAreWholeQuantumSteps() {
        double q = AimModel.quantum(0.44);
        assertEquals(0.1203, q, 1e-3, "作者录像格点 0.120° ≈ s 0.44");
        AimModel m = new AimModel(tier(3, 1, q), Rng.seeded(2));
        double yaw = 0, pitch = 0;
        for (int t = 0; t < 300; t++) {
            float[] r = m.step((float) yaw, (float) pitch, (float) (t % 60 < 30 ? 70 : -40), 10f);
            double dy = r[0] - yaw, dp = r[1] - pitch;
            assertEquals(0, Math.abs(dy / q - Math.rint(dy / q)), 2e-3, "yaw 步长 " + dy);
            assertEquals(0, Math.abs(dp / q - Math.rint(dp / q)), 2e-3, "pitch 步长 " + dp);
            yaw = r[0];
            pitch = r[1];
        }
    }

    @Test
    void ninetyDegreeTurnTakesSeveralTicksWithHumanPeak() {
        for (int tier = 1; tier <= 3; tier++) {
            for (long seed = 0; seed < 50; seed++) {
                // 只看主运动与修正：OU 漂移置 0（漂移本身由下一条测试覆盖）
                AimModel.Params q = tier(tier, 1, 0.1);
                q = new AimModel.Params(q.a(), q.b(), q.w(), q.over(), q.sdAlong(), q.sdCross(), q.floor(), q.tau(), 0, q.ouTheta(), q.trackGain(),
                        q.throwDeg(), q.speed(), q.quantum());
                AimModel m = new AimModel(q, Rng.seeded(seed));
                double yaw = 0, peak = 0;
                int reach = -1;
                for (int t = 1; t <= 30; t++) {
                    float[] r = m.step((float) yaw, 0f, 90f, 0f);
                    peak = Math.max(peak, Math.abs(r[0] - yaw));
                    yaw = r[0];
                    if (reach < 0 && Math.abs(wrap(90 - yaw)) <= 15) reach = t;
                }
                assertTrue(reach >= 2 && reach <= 12, "档 " + tier + " 到 15° 内用时 " + reach);
                assertTrue(peak >= 10 && peak <= 45, "档 " + tier + " 单 tick 峰值 " + peak);
            }
        }
    }

    /** 1000 次随机甩动（45°–180°，目标同时在动），按 replay 口径：最后一个 ≥ 45° 的 tick 到第一个 ≤ 15° 的 tick */
    @Test
    void oneTickArrivalsAreRareAndErrorConverges() {
        Rng world = Rng.seeded(99);
        int eps = 0, one = 0, over = 0;
        List<Double> peaks = new ArrayList<>(), late = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            int tier = 1 + world.nextInt(3);
            AimModel m = new AimModel(tier(tier, Math.exp(0.2 * world.nextGaussian()), 0.1), Rng.seeded(1000 + i));
            double target = 45 + world.nextDouble() * 135, drift = (world.nextDouble() - 0.5) * 8, yaw = 0;
            int last = 0, reach = -1;
            double peak = 0, maxOver = 0;
            double sign = -1;
            double err = 0;
            for (int t = 0; t < 40; t++) {
                double tg = target + drift * t;
                err = wrap(yaw - tg);
                if (Math.abs(err) >= 45) last = t;
                if (reach < 0 && t > last && Math.abs(err) <= 15) reach = t - last;
                if (t > last) maxOver = Math.max(maxOver, -sign * err);
                float[] r = m.step((float) yaw, 0f, (float) (tg + drift), 0f);
                peak = Math.max(peak, Math.abs(r[0] - yaw));
                yaw = r[0];
            }
            eps++;
            if (reach == 1) one++;
            peaks.add(peak);
            if (maxOver >= 10) over++;
            late.add(Math.abs(err));
        }
        System.out.printf("AimModel sim: 1-tick %d/%d, peak median %.1f, overshoot>=10 %.2f, err@40 median %.2f%n",
                one, eps, median(peaks), over / (double) eps, median(late));
        assertTrue(one / (double) eps <= 0.05, "1 tick 到位 " + one + "/" + eps);
        assertTrue(median(late) < 8, "收敛后误差中位 " + median(late));
    }

    @Test
    void retargetMidTurnReplansInsteadOfSnapping() {
        AimModel m = new AimModel(tier(2, 1, 0.1), Rng.seeded(5));
        double yaw = 0, peak = 0;
        for (int t = 0; t < 3; t++) yaw = m.step((float) yaw, 0f, 30f, 0f)[0];
        for (int t = 0; t < 20; t++) {
            float[] r = m.step((float) yaw, 0f, -150f, 0f);
            peak = Math.max(peak, Math.abs(wrap(r[0] - yaw)));
            yaw = r[0];
        }
        assertTrue(peak <= 50, "目标换到身后后重新计划，峰值 " + peak);
        assertTrue(Math.abs(wrap(yaw + 150)) < 15, "最终到位 " + yaw);
    }

    /** 量化余数累计：步长 1°、目标每 tick 只挪 0.3°，没有余数累计时每步四舍五入成 0、永远不动 */
    @Test
    void subQuantumTrackingAccumulates() {
        AimModel.Params q = new AimModel.Params(1, 1.7, 10, 0, 0, 0, 0, 2, 0, 0.15, 0.6, 10, 1, 1.0);
        AimModel m = new AimModel(q, Rng.seeded(1));
        double yaw = 0;
        for (int t = 1; t <= 60; t++) yaw = m.step((float) yaw, 0f, (float) (0.3 * t), 0f)[0];
        assertEquals(18, yaw, 2.0, "跟住了慢慢挪的目标");
    }
    /**
     * b1fix 视觉修正（AC-B1-19）：对着 2.5 格外不动的对手（碰撞箱角半径约 6.8°）跟 400 tick，各档 50 名兵合计，
     * 准星在碰撞箱内的 tick 占比 ≥ 0.80；不给容差（B1b 原写法：漂移按档位 ouDeg、不到 throwDeg 10° 不修）时同一批兵至少低 0.15（实测约 0.67）。
     * 0.4.0 实战剑出手间隔中位 29 tick 的一半原因是准星漂在目标外、出手技能一直等（replay_2026-10-26d §1、b1fix 开发服 xwait 计数）
     */
    @Test
    void visualCorrectionKeepsCrosshairOnTarget() {
        double tol = Math.toDegrees(Math.atan2(0.3, 2.5));
        double with = onTargetShare(tol), without = onTargetShare(0);
        System.out.printf("on-target share: with correction %.3f, without %.3f (tol %.1f)%n", with, without, tol);
        assertTrue(with >= 0.80, "视觉修正后准星在目标上的占比 " + with);
        assertTrue(without < with - 0.15, "不修正时的占比（对照）" + without);
    }

    private static double onTargetShare(double tol) {
        int on = 0, n = 0;
        for (int tier = 1; tier <= 3; tier++) {
            for (long seed = 0; seed < 50; seed++) {
                AimModel m = new AimModel(tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed * 7 + tier));
                double yaw = 60;
                for (int t = 0; t < 400; t++) {
                    yaw = m.step((float) yaw, 0f, 0f, 0f, tol, false)[0];
                    if (t >= 40) {
                        n++;
                        if (Math.abs(wrap(yaw)) <= Math.toDegrees(Math.atan2(0.3, 2.5))) on++;
                    }
                }
            }
        }
        return on / (double) n;
    }

    /** steady（看路、环顾，没有要跟的目标）：转到位后视角不再抖，每 tick |Δyaw| &gt; 2° 的占比 &lt; 0.01；跟踪模式（对照）明显更多 */
    @Test
    void steadyLookHasNoTrackingDrift() {
        double steady = jitter(true), track = jitter(false);
        System.out.printf("per-tick |dyaw|>2 share: steady %.4f, track %.4f%n", steady, track);
        assertTrue(steady < 0.01, "steady 抖动占比 " + steady);
        assertTrue(track > 0.05, "跟踪模式抖动占比（对照）" + track);
    }

    private static double jitter(boolean steady) {
        int big = 0, n = 0;
        for (long seed = 0; seed < 30; seed++) {
            AimModel m = new AimModel(tier(1, 1, AimModel.quantum(0.45)), Rng.seeded(seed));
            double yaw = 40;
            for (int t = 0; t < 300; t++) {
                double y = m.step((float) yaw, 0f, 0f, 0f, 0, steady)[0];
                if (t >= 40) {
                    n++;
                    if (Math.abs(y - yaw) > 2) big++;
                }
                yaw = y;
            }
        }
        return big / (double) n;
    }

    /**
     * AC-B1-3 重述（0.6.0，ENGINEERING §6 B1）的单元部分：不动的对手在 2.5 格外（碰撞箱水平角半宽 atan(0.3/2.5) = 6.84°），
     * 按 aim.json 档 1–3、每兵速度系数 LogNormal(1, 0.2) 与灵敏度 U(0.30, 0.60) 抽 300 名兵，每兵跟 600 tick，冷却到（每 12 tick）且准星
     * 在碰撞箱内才算一次命中，记命中时的水平偏差。每兵的命中误差中位落在 [2.0°, 7.0°]，总体中位在带内，各兵之间有离散（p10 与 p90 至少差 0.5°）
     */
    @Test
    void stationaryHitErrorSpreadAcrossSoldiers() {
        Rng draw = Rng.seeded(77);
        double tol = Math.toDegrees(Math.atan(0.3 / 2.5));
        List<Double> perSoldier = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            double u = draw.nextDouble();
            int t = u < 0.55 ? 1 : u < 0.90 ? 2 : 3;
            double speed = Math.exp(0.2 * draw.nextGaussian()), sens = 0.30 + 0.30 * draw.nextDouble();
            AimModel m = new AimModel(tier(t, speed, AimModel.quantum(sens)), Rng.seeded(1000 + i));
            double yaw = 30 * (draw.nextDouble() - 0.5);
            List<Double> hits = new ArrayList<>();
            int since = 0;
            for (int k = 0; k < 600; k++) {
                yaw = m.step((float) yaw, 0f, 0f, 0f, tol, false)[0];
                since++;
                double e = Math.abs(wrap(yaw));
                if (since >= 12 && e <= tol) {
                    hits.add(e);
                    since = 0;
                }
            }
            if (hits.size() >= 10) perSoldier.add(median(hits));
        }
        Collections.sort(perSoldier);
        double p10 = perSoldier.get(perSoldier.size() / 10), p50 = median(perSoldier), p90 = perSoldier.get(perSoldier.size() * 9 / 10);
        System.out.printf("stationary hit error per soldier (n=%d): p10 %.2f°, median %.2f°, p90 %.2f°; box half-width %.2f°%n",
                perSoldier.size(), p10, p50, p90, tol);
        assertTrue(p50 >= 2.0 && p50 <= 7.0, "总体中位 " + p50);
        assertTrue(p10 >= 1.0 && p90 <= tol, "每兵中位 p10 " + p10 + " / p90 " + p90);
        assertTrue(p90 - p10 >= 0.5, "各兵之间应有离散：p10 " + p10 + "，p90 " + p90);
    }

    /** F6a：tier(t) 加上 aim.json 的 pursuitGain（档 1 0.6、档 2 0.65、档 3 0.7） */
    static AimModel.Params pursuit(int t, double speed, double quantum) {
        AimModel.Params q = tier(t, speed, quantum);
        return new AimModel.Params(q.a(), q.b(), q.w(), q.over(), q.sdAlong(), q.sdCross(), q.floor(), q.tau(), q.ouDeg(), q.ouTheta(), q.trackGain(),
                q.throwDeg(), q.speed(), q.quantum(), q.fbDelay(), t == 1 ? 0.6 : t == 2 ? 0.65 : 0.7);
    }

    /** F6a（AC-AIM-TRACK-1 ①）：申请的方向不动时（静止目标、大角度甩到静止目标、带容差、steady），开不开平滑追踪逐位相同 */
    @Test
    void pursuitLeavesStaticTargetsBitIdentical() {
        for (int tier = 1; tier <= 3; tier++) {
            for (long seed = 0; seed < 20; seed++) {
                for (int mode = 0; mode < 3; mode++) {
                    AimModel a = new AimModel(tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed)),
                            b = new AimModel(pursuit(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed));
                    float ya = 0, pa = 0, yb = 0, pb = 0;
                    double tol = mode == 1 ? 6.8 : 0;
                    boolean steady = mode == 2;
                    for (int t = 0; t < 200; t++) {
                        // 静止目标，中途一次换到另一个静止目标（换的那一 tick 挪 120°，超出追踪门槛）
                        float dy = t < 100 ? 90f : -30f, dp = t < 100 ? 10f : -5f;
                        float[] ra = a.step(ya, pa, dy, dp, tol, steady), rb = b.step(yb, pb, dy, dp, tol, steady);
                        assertArrayEquals(ra, rb, "档 " + tier + " 种子 " + seed + " 模式 " + mode + " 第 " + t + " tick");
                        ya = ra[0];
                        pa = ra[1];
                        yb = rb[0];
                        pb = rb[1];
                    }
                }
            }
        }
    }

    /**
     * F6a（AC-AIM-TRACK-1 ②）：对 2.5 格外以 8° / tick 匀速绕的目标（疾跑绕圈量级）跟 300 tick，各档 50 名兵，准星在碰撞箱角半宽内的占比：
     * 开平滑追踪后每档至少高 0.15；1 tick 到位率与收敛（oneTickArrivals 同口径、目标同时在动）照旧
     */
    @Test
    void pursuitKeepsUpWithSteadilyTurningTarget() {
        double tol = Math.toDegrees(Math.atan2(0.3, 2.5));
        for (int tier = 1; tier <= 3; tier++) {
            double off = turningShare(tier, false, tol), on = turningShare(tier, true, tol);
            System.out.printf("tier %d 8 deg/tick on-box share: without pursuit %.3f, with %.3f%n", tier, off, on);
            assertTrue(on >= off + 0.15, "档 " + tier + "：平滑追踪 " + on + " 对照 " + off);
        }
        Rng world = Rng.seeded(99);
        int one = 0;
        List<Double> late = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            int tier = 1 + world.nextInt(3);
            AimModel m = new AimModel(pursuit(tier, Math.exp(0.2 * world.nextGaussian()), 0.1), Rng.seeded(1000 + i));
            double target = 45 + world.nextDouble() * 135, drift = (world.nextDouble() - 0.5) * 8, yaw = 0, err = 0;
            int last = 0, reach = -1;
            for (int t = 0; t < 40; t++) {
                double tg = target + drift * t;
                err = wrap(yaw - tg);
                if (Math.abs(err) >= 45) last = t;
                if (reach < 0 && t > last && Math.abs(err) <= 15) reach = t - last;
                yaw = m.step((float) yaw, 0f, (float) (tg + drift), 0f, tol, false)[0];
            }
            if (reach == 1) one++;
            late.add(Math.abs(err));
        }
        assertTrue(one <= 50, "1 tick 到位 " + one + "/1000");
        assertTrue(median(late) < 8, "收敛后误差中位 " + median(late));
    }

    private static double turningShare(int tier, boolean pursuit, double tol) {
        int on = 0, n = 0;
        for (long seed = 0; seed < 50; seed++) {
            AimModel m = new AimModel(pursuit ? pursuit(tier, 1, AimModel.quantum(0.45)) : tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed * 3 + tier));
            double yaw = 0;
            for (int t = 0; t < 300; t++) {
                double target = 8.0 * t, next = target + 8.0;
                yaw = m.step((float) yaw, 0f, (float) next, 0f, tol, false)[0];
                if (t >= 40) {
                    n++;
                    if (Math.abs(wrap(yaw - next)) <= tol) on++;
                }
            }
        }
        return on / (double) n;
    }

    /**
     * F6c（AC-AIM-TRACK-1 ④）：瞄点贴着箱子一侧（箱子相对瞄点的偏航范围 [−1.5°, +12°]，角半径 6.8°）时，视觉修正按箱子判的兵准星在箱子上的
     * 占比高于按圆判的（圆一侧伸出箱子外 5° 多，漂到那边不修）；不给 box 时与 6 参数 step 逐位相同
     */
    @Test
    void boxToleranceCorrectsDriftOffTheNearEdge() {
        io.github.noncontextual.playerecho.brain.core.Aim.Box box = new io.github.noncontextual.playerecho.brain.core.Aim.Box(-1.5, 12, -20, 20);
        double tol = Math.toDegrees(Math.atan2(0.3, 2.5));
        int[] circle = {0, 0}, boxed = {0, 0};
        for (int tier = 1; tier <= 3; tier++)
            for (long seed = 0; seed < 50; seed++) {
                AimModel a = new AimModel(tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed)), b = new AimModel(tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed)),
                        n = new AimModel(tier(tier, 1, AimModel.quantum(0.45)), Rng.seeded(seed));
                double ya = 20, yb = 20, yn = 20;
                for (int t = 0; t < 400; t++) {
                    float[] ra = a.step((float) ya, 0f, 0f, 0f, tol, false), rn = n.step((float) yn, 0f, 0f, 0f, tol, false, null);
                    assertArrayEquals(ra, rn, "box = null 与 6 参数 step 相同");
                    ya = ra[0];
                    yn = rn[0];
                    yb = b.step((float) yb, 0f, 0f, 0f, tol, false, box)[0];
                    if (t >= 40) {
                        circle[1]++;
                        boxed[1]++;
                        if (box.contains(wrap(ya), 0)) circle[0]++;
                        if (box.contains(wrap(yb), 0)) boxed[0]++;
                    }
                }
            }
        double c = circle[0] / (double) circle[1], bx = boxed[0] / (double) boxed[1];
        System.out.printf("edge aim point on-box share: circle %.3f, box %.3f%n", c, bx);
        assertTrue(bx >= c + 0.05, "按箱子修正 " + bx + "，按圆 " + c);
    }
}
