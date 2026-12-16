package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-IDLE-1..3 的单元部分（docs/ENGINEERING.md §6 b1fix）：一个简化的运动学兵（原版行走：地面摩擦 0.546、加速到 0.216 格 / tick；
 * 按键按当前朝向量化成八方向，同 BotInput.steer）带 AimModel（档 1，最慢的转头），在阵位附近空闲 20 000 tick，按 replay_2026-10-26d §6 的口径算
 * 每走 1 格的转向、半径 &lt; 3 格的转弯占移动 tick 的比例、站着时 |Δyaw| &gt; 2° 的占比。
 * 对照组照旧 Survival.wander + walkTo 的写法（每 40–100 tick 在阵位 1–3.5 格内取点，每 tick 面朝目标点按 W，0.6 格内算到，视角带跟踪漂移），
 * 它在同一个模拟里不满足这些线（0.4.0 实战每格 23°、急弯 33%、站着环顾 1.9%）。
 */
class IdleTest {
    static final double FRICTION = 0.546, ACCEL = 0.216 * (1 - FRICTION);

    /** 档 1 aim（最慢、漂移最大），灵敏度 0.45 */
    static AimModel aim(long seed) {
        return new AimModel(new AimModel.Params(1.2, 2.4, 10, 0.06, 0.18, 0.08, 4.0, 7, 10.0, 0.15, 0.6, 10, 1, AimModel.quantum(0.45)), Rng.seeded(seed));
    }

    static final class Sim {
        double x, z, vx, vz, yaw, pitch;
        final List<double[]> track = new ArrayList<>();

        /** 本 tick 的按键（前 / 左，−1..1），按当前朝向走一步 */
        void move(int fwd, int left) {
            double r = Math.toRadians(yaw), fx = -Math.sin(r), fz = Math.cos(r);
            double ax = fwd * fx + left * fz, az = fwd * fz - left * fx, len = Math.hypot(ax, az);
            vx *= FRICTION;
            vz *= FRICTION;
            if (len > 0) {
                vx += ACCEL * ax / len;
                vz += ACCEL * az / len;
            }
            x += vx;
            z += vz;
            track.add(new double[]{x, z, yaw});
        }

        /** BotInput.steer 的量化：世界方向按当前朝向量化成八方向按键 */
        int[] steer(double dx, double dz) {
            double len = Math.hypot(dx, dz), r = Math.toRadians(yaw), fx = -Math.sin(r), fz = Math.cos(r);
            double f = (dx * fx + dz * fz) / len, s = (dx * fz - dz * fx) / len;
            return new int[]{f > 0.383 ? 1 : f < -0.383 ? -1 : 0, s > 0.383 ? 1 : s < -0.383 ? -1 : 0};
        }
    }

    record Metrics(double turnPerBlock, double tightShare, double lookStill, int stillTicks, double dist) {}

    /** replay_2026-10-26d §6（idlelib）口径：航向取 2 tick 位移，移动 = 2 tick 平均速度 &gt; 0.05；站着 = 本 tick 位移 &lt; 0.02 */
    static Metrics metrics(List<double[]> tr) {
        double turn = 0, dist = 0;
        int mv = 0, tight = 0, still = 0, look = 0;
        double prevHead = Double.NaN;
        for (int t = 2; t < tr.size(); t++) {
            double[] a = tr.get(t - 2), b = tr.get(t - 1), c = tr.get(t);
            double hx = c[0] - a[0], hz = c[1] - a[1], sp = Math.hypot(hx, hz) / 2;
            double head = Math.toDegrees(Math.atan2(-hx, hz));
            dist += Math.hypot(c[0] - b[0], c[1] - b[1]);
            if (sp > 0.05 && !Double.isNaN(prevHead)) {
                double dh = Math.abs(Angles.wrap(head - prevHead));
                mv++;
                turn += dh;
                if (dh > 1 && sp / Math.toRadians(dh) < 3) tight++;
            }
            prevHead = sp > 0.05 ? head : Double.NaN;
            if (Math.hypot(c[0] - b[0], c[1] - b[1]) < 0.02) {
                still++;
                if (Math.abs(Angles.wrap(c[2] - b[2])) > 2) look++;
            }
        }
        return new Metrics(turn / Math.max(dist, 1e-9), tight / (double) Math.max(1, mv), look / (double) Math.max(1, still), still, dist);
    }

    static HabitView habit(String style) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return path.equals("idle.style") ? style : fallback;
            }
        };
    }

    /** 新写法：Idle 技能，三种习惯各跑一名兵 */
    static Metrics runIdle(String style, long seed, int ticks) {
        Idle idle = new Idle();
        Snapshot s = new Snapshot();
        Rng rng = Rng.seeded(seed);
        SkillContext c = new SkillContext(s, null, null, habit(style), null, rng);
        SkillRun r = idle.start(c);
        AimModel m = aim(seed + 1000);
        Sim sim = new Sim();
        List<Intent> out = new ArrayList<>();
        IntentSink sink = out::add;
        for (int t = 0; t < ticks; t++) {
            s.tick = t;
            s.idle.on = true;
            s.idle.spot = Vec3.ZERO;
            s.self.pos = new Vec3(sim.x, 0, sim.z);
            s.self.eye = new Vec3(sim.x, 1.62, sim.z);
            s.self.yaw = (float) sim.yaw;
            s.self.pitch = (float) sim.pitch;
            out.clear();
            idle.tick(r, c, sink);
            int[] keys = {0, 0};
            Aim look = null;
            Steer steer = null;
            for (Intent i : out) {
                if (i.has(Channel.LOOK)) look = (Aim) i.get(Channel.LOOK);
                if (i.has(Channel.MOVE_PLANAR)) steer = (Steer) i.get(Channel.MOVE_PLANAR);
            }
            if (look != null) {
                Vec3 d = look.at().sub(s.self.eye);
                double dy = Math.toDegrees(Math.atan2(-d.x(), d.z())), dp = -Math.toDegrees(Math.atan2(d.y(), Math.hypot(d.x(), d.z())));
                float[] o = m.step((float) sim.yaw, (float) sim.pitch, (float) dy, (float) dp, look.tolDeg(), look.steady());
                sim.yaw = o[0];
                sim.pitch = o[1];
            }
            // 输入层：视角先生效，世界方向的移动按新朝向量化（InputWriter）
            if (steer != null) keys = sim.steer(steer.dx(), steer.dz());
            sim.move(keys[0], keys[1]);
        }
        return metrics(sim.track);
    }

    /** 对照：旧 Survival.wander + walkTo（视角按跟踪模式经 AimModel，0.4.0 的写法） */
    static Metrics runLegacy(long seed, int ticks) {
        Rng rng = Rng.seeded(seed);
        AimModel m = aim(seed + 1000);
        Sim sim = new Sim();
        int cooldown = rng.nextInt(60);
        double[] goal = null;
        for (int t = 0; t < ticks; t++) {
            if (--cooldown <= 0) {
                cooldown = 40 + rng.nextInt(60);
                if (rng.nextInt(4) == 0) {
                    goal = null;
                } else {
                    double a = rng.nextDouble() * Math.PI * 2, d = 1 + rng.nextDouble() * 2.5;
                    goal = new double[]{Math.cos(a) * d, Math.sin(a) * d};
                }
            }
            if (goal != null && Math.hypot(sim.x - goal[0], sim.z - goal[1]) < 0.6) goal = null;
            double desYaw = sim.yaw, desPitch = sim.pitch;
            boolean look = false;
            if (rng.nextInt(40) == 0) {
                desYaw = sim.yaw + (rng.nextDouble() - 0.5) * 120;
                desPitch = Math.max(-30, Math.min(30, (rng.nextDouble() - 0.5) * 40));
                look = true;
            }
            if (goal != null) {
                desYaw = Math.toDegrees(Math.atan2(-(goal[0] - sim.x), goal[1] - sim.z));
                desPitch = 0;
                look = true;
            }
            if (look) {
                float[] o = m.step((float) sim.yaw, (float) sim.pitch, (float) desYaw, (float) desPitch);
                sim.yaw = o[0];
                sim.pitch = o[1];
            }
            sim.move(goal != null ? 1 : 0, 0);
        }
        return metrics(sim.track);
    }

    @Test
    void legacyWanderFailsTheIdleLines() {
        Metrics a = runLegacy(3, 20_000);
        System.out.printf("legacy wander: turn/block %.1f tight<3 %.3f lookStill %.3f (still %d, dist %.0f)%n", a.turnPerBlock(), a.tightShare(), a.lookStill(),
                a.stillTicks(), a.dist());
        assertTrue(a.turnPerBlock() > 12 || a.tightShare() > 0.20, "对照组应不满足 AC-IDLE-1/2：" + a);
    }

    @Test
    void idleSteersWideAndLooksAround() {
        double turn = 0, dist = 0, tightW = 0, look = 0, still = 0;
        // 按 styles.json 的 idle.style 份额加权（stand 0.20、lookAround 0.50、walk 0.30）
        String[] styles = {"stand", "lookAround", "walk"};
        double[] share = {0.20, 0.50, 0.30};
        for (int k = 0; k < 3; k++) {
            String style = styles[k];
            for (long seed = 1; seed <= 3; seed++) {
                Metrics a = runIdle(style, seed * 31, 20_000);
                System.out.printf("idle %s/%d: turn/block %.1f tight<3 %.3f lookStill %.3f (still %d, dist %.0f)%n", style, seed, a.turnPerBlock(),
                        a.tightShare(), a.lookStill(), a.stillTicks(), a.dist());
                turn += share[k] * a.turnPerBlock() * a.dist();
                tightW += share[k] * a.tightShare() * a.dist();
                dist += share[k] * a.dist();
                look += share[k] * a.lookStill() * a.stillTicks();
                still += share[k] * a.stillTicks();
            }
        }
        double tpb = turn / dist, tight = tightW / dist, ls = look / still;
        System.out.printf("idle pooled: turn/block %.1f tight<3 %.3f lookStill %.3f%n", tpb, tight, ls);
        assertTrue(dist > 150, "走了路 " + dist);
        assertTrue(tpb <= 12, "AC-IDLE-1 每格转向 " + tpb);
        assertTrue(tight <= 0.20, "AC-IDLE-2 急弯占比 " + tight);
        assertTrue(ls >= 0.10, "AC-IDLE-3 站着环顾 " + ls);
    }

    /** 走路先转再走：朝向偏差超过 WALK_CONE 时不按移动键 */
    @Test
    void turnsBeforeWalking() {
        Idle idle = new Idle();
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, habit("walk"), null, Rng.seeded(5));
        SkillRun r = idle.start(c);
        List<Intent> out = new ArrayList<>();
        s.idle.on = true;
        s.idle.spot = Vec3.ZERO;
        s.self.yaw = 0;
        int checked = 0;
        for (int t = 0; t < 4000 && checked < 50; t++) {
            s.tick = t;
            out.clear();
            idle.tick(r, c, out::add);
            if (idle.activity() != Idle.Activity.WALK) continue;
            for (Intent i : out) {
                if (!i.has(Channel.MOVE_PLANAR)) continue;
                Steer st = (Steer) i.get(Channel.MOVE_PLANAR);
                double dir = Math.toDegrees(Math.atan2(-st.dx(), st.dz()));
                assertTrue(Math.abs(Angles.wrap(dir - s.self.yaw)) <= Idle.WALK_CONE + 1e-6, "朝向偏差 " + Angles.wrap(dir - s.self.yaw));
                checked++;
            }
            // 兵不转（朝向固定 0°）：只有目标点正好在前方锥内时才会走
        }
    }
    /** LOD 降频（每 4 tick 决策一次）时空闲照样推进到环顾 / 走路，不会每次都当成刚进入空闲（审计） */
    @Test
    void progressesUnderLodDecimation() {
        Idle idle = new Idle();
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, habit("lookAround"), null, Rng.seeded(9));
        SkillRun r = idle.start(c);
        s.idle.on = true;
        s.idle.spot = Vec3.ZERO;
        boolean moved = false;
        for (int t = 0; t < 2000 && !moved; t += 4) {
            s.tick = t;
            idle.tick(r, c, i -> {});
            moved = idle.activity() != Idle.Activity.STAND;
        }
        assertTrue(moved, "每 4 tick 一次的决策下也离开了站着");
    }

    /** AC-IDLE-12：站的地方不安全、站位安全时第 1 tick 就走回站位；安全时从不触发；只许看时不走 */
    @Test
    void walksBackWhenStandingSpotIsUnsafe() {
        Vec3 spot = new Vec3(10, 0, 10);
        for (boolean lookOnly : new boolean[]{false, true}) {
            Idle idle = new Idle();
            Snapshot s = new Snapshot();
            SkillContext c = new SkillContext(s, null, null, habit("lookAround"), null, Rng.seeded(3));
            SkillRun r = idle.start(c);
            s.idle.on = true;
            s.idle.spot = spot;
            s.idle.lookOnly = lookOnly;
            s.self.onGround = true;
            // 站位一圈 1.5 格内安全，别处都不安全
            s.idle.spots = (x, y, z) -> Math.hypot(x - spot.x(), z - spot.z()) < 1.5;
            s.self.pos = new Vec3(13, 0, 10);
            s.self.eye = new Vec3(13, 1.62, 10);
            s.tick = 1;
            List<Intent> out = new ArrayList<>();
            idle.tick(r, c, out::add);
            if (lookOnly) {
                assertNotEquals(Idle.Activity.WALK, idle.activity());
                continue;
            }
            assertEquals(Idle.Activity.WALK, idle.activity());
            assertEquals(1, idle.homeWalks);
            // 朝站位转：视角瞄向 −x
            Aim a = null;
            for (Intent i : out) if (i.has(Channel.LOOK)) a = (Aim) i.get(Channel.LOOK);
            assertNotNull(a);
            assertTrue(a.at().x() < s.self.eye.x() - 1, "looks toward the home spot: " + a.at());
        }
        // 当前位置安全：2,000 tick 里从不触发走回站位
        Idle idle = new Idle();
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, habit("stand"), null, Rng.seeded(4));
        SkillRun r = idle.start(c);
        s.idle.on = true;
        s.idle.spot = spot;
        s.self.onGround = true;
        s.idle.spots = (x, y, z) -> true;
        s.self.pos = new Vec3(11, 0, 10);
        for (int t = 0; t < 2000; t++) {
            s.tick = t;
            idle.tick(r, c, i -> {});
        }
        assertEquals(0, idle.homeWalks);
    }
    /**
     * 作者 11-20「边上要潜行是因为士兵有小动作和人挤人，如果小动作不寻到那边的路那就行了」：小动作的落点本身安全、但再往前半格就是边（过不了落点检查）时不去；
     * 闲逛抽出来的落点停下之后往前半格也都过检查（安全区半径 2.0：x 往前到 12.0 为止）
     */
    @Test
    void fidgetGoalNeverHasAnEdgeOneStepPast() {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(10, 0, 10);
        s.idle.spot = new Vec3(10, 0, 10);
        s.idle.spots = (x, y, z) -> Math.hypot(x - 10, z - 10) < 2.0;
        assertTrue(Idle.clearWalk(s, new Vec3(11.2, 0, 10)));
        assertFalse(Idle.clearWalk(s, new Vec3(11.8, 0, 10)), "goal 0.2 inside the safe area, the next half step is past it");
        SkillContext c = new SkillContext(s, null, null, habit("lookAround"), null, Rng.seeded(5));
        Rng rng = Rng.seeded(6);
        for (int k = 0; k < 500; k++) {
            Vec3 g = Idle.walkGoal(s, c, rng);
            if (g == null) continue;
            double len = Math.hypot(g.x() - 10, g.z() - 10);
            if (len < 1e-6) continue;
            double bx = g.x() + (g.x() - 10) / len * 0.5, bz = g.z() + (g.z() - 10) / len * 0.5;
            assertTrue(Math.hypot(bx - 10, bz - 10) < 2.0 + 1e-9, "half a block past the goal " + g + " is off the safe area");
        }
    }
    /** 捶人的击退把对方推出约 2 格（ac_d1_idle_edge t=184）：对方沿被推的方向 KNOCK 格内有边就不捶；离边远照捶 */
    @Test
    void noBanterPunchThatKnocksAMateOffTheEdge() {
        Snapshot s = new Snapshot();
        s.self.pos = new Vec3(10, 0, 10);
        s.idle.spots = (x, y, z) -> z < 13.0;
        Snapshot.IdleView.Mate m = new Snapshot.IdleView.Mate();
        m.eye = new Vec3(10, 1.62, 11.9);
        assertFalse(Idle.knockSafe(s, m), "mate 1.1 from the edge, pushed toward it");
        m.eye = new Vec3(10, 1.62, 8);
        assertTrue(Idle.knockSafe(s, m), "pushed away from the edge");
    }
}
