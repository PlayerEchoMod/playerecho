package io.github.noncontextual.playerecho.brain.core;

import net.minecraft.util.Mth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-C7-1：习惯钉在现行值（regroup.delay = 0、跟随半径 2.5）、首领在场时，CommandLayer 逐 tick 的输出与旧 BotUnit
 * （8db859b：followPoint / approachPoint / 游击后撤计数 / 无目标跟随分支）的移植完全相同；旧代码的几何用原版 MathHelper 与 Vec3d 原样照抄。
 * 归队（v3_contracts §7）由需要层开：本测试照需要层的规则模拟——失去目标那一 tick 命令要走（执行命令成立）就开一段，命令层下一 tick 接手，
 * 所以 REGROUP 比旧代码晚一 tick；delay 0 时 REGROUP 与 FOLLOW 按键相同
 */
class CommandGoldenTest {
    /** 旧 BotUnit 的阵型部分原样（NullArmy.formation 换成参数） */
    private static final class Legacy {
        final int slot;
        final double scatterAngle, scatterRadius;
        int retreat;

        Legacy(int slot, double scatterAngle, double scatterRadius) {
            this.slot = slot;
            this.scatterAngle = scatterAngle;
            this.scatterRadius = scatterRadius;
        }

        int side() {
            return slot % 2 == 0 ? 1 : -1;
        }

        int row() {
            return slot / 2 + 1;
        }

        void begin(FormationKind formation, boolean engagedPrev, boolean executed, Rng rng) {
            if (engagedPrev && retreat == 0 && formation == FormationKind.SKIRMISH && executed) {
                retreat = 15 + rng.nextInt(15);
            }
            if (retreat > 0) retreat--;
        }

        net.minecraft.world.phys.Vec3 followPoint(FormationKind formation, net.minecraft.world.phys.Vec3 c, float masterYaw) {
            float yaw = masterYaw * Mth.DEG_TO_RAD;
            net.minecraft.world.phys.Vec3 fwd = new net.minecraft.world.phys.Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw));
            net.minecraft.world.phys.Vec3 right = new net.minecraft.world.phys.Vec3(-fwd.z, 0, fwd.x);
            return switch (formation) {
                case WEDGE -> c.add(fwd.scale(-1.6 * row())).add(right.scale(side() * 1.6 * row()));
                case ENCIRCLE -> {
                    double a = slot * 2.39996;
                    yield c.add(Math.cos(a) * 3.5, 0, Math.sin(a) * 3.5);
                }
                case PINCER -> c.add(right.scale(side() * 3.5)).add(fwd.scale(-1.2 * row()));
                case SKIRMISH, FREE -> c.add(Math.cos(scatterAngle) * scatterRadius, 0, Math.sin(scatterAngle) * scatterRadius);
            };
        }

        net.minecraft.world.phys.Vec3 approachPoint(FormationKind formation, net.minecraft.world.phys.Vec3 self, net.minecraft.world.phys.Vec3 t) {
            net.minecraft.world.phys.Vec3 to = t.subtract(self);
            double d = Math.sqrt(to.x * to.x + to.z * to.z);
            if (d < 1e-3) return t;
            net.minecraft.world.phys.Vec3 dir = new net.minecraft.world.phys.Vec3(to.x / d, 0, to.z / d);
            net.minecraft.world.phys.Vec3 right = new net.minecraft.world.phys.Vec3(-dir.z, 0, dir.x);
            return switch (formation) {
                case ENCIRCLE -> {
                    double a = slot * 2.39996;
                    yield t.add(Math.cos(a) * 2.5, 0, Math.sin(a) * 2.5);
                }
                case PINCER -> d > 6 ? t.add(right.scale(side() * 6)) : t;
                case WEDGE -> t.add(right.scale(side() * Math.min(1.0, d / 12) * 1.5 * row()));
                case SKIRMISH -> t.add(right.scale(side() * 2.5));
                case FREE -> t;
            };
        }
    }

    private static final java.util.UUID LID = new java.util.UUID(7, 7);

    private static void same(net.minecraft.world.phys.Vec3 exp, Vec3 act, String where) {
        assertNotNull(act, where);
        if (exp.x != act.x() || exp.y != act.y() || exp.z != act.z()) fail(where + " exp=" + exp + " act=" + act);
    }

    @Test
    void sineTableMatchesMathHelper() {
        Rng r = Rng.seeded(1);
        for (int i = 0; i < 200000; i++) {
            double v = (r.nextDouble() - 0.5) * 40;
            assertEquals(Mth.sin(v), CommandLayer.sin(v), "sin " + v);
            assertEquals(Mth.cos(v), CommandLayer.cos(v), "cos " + v);
        }
    }

    @Test
    void legacyDefaultParity() {
        CommandLayer.Params params = new CommandLayer.Params(2.5, 0);
        int scenarios = 0, diffTicks = 0, moves = 0, wanders = 0, retreats = 0, approaches = 0;
        int[] modes = new int[CommandLayer.Mode.values().length];
        for (FormationKind f : FormationKind.values()) {
            for (int sc = 0; sc < 200; sc++) {
                Rng world = Rng.seeded(f.ordinal() * 1000L + sc);
                int slot = world.nextInt(40);
                double sa = world.nextDouble() * Math.PI * 2, sr = 2 + world.nextDouble() * 3;
                Legacy old = new Legacy(slot, sa, sr);
                CommandLayer now = new CommandLayer(slot, new CommandLayer.Home(sr, 0.5, 0.5, 60, 0), Rng.seeded(sc));
                long seed = world.nextLong();
                Rng ra = Rng.seeded(seed), rb = Rng.seeded(seed);
                double lx = world.nextDouble() * 40 - 20, lz = world.nextDouble() * 40 - 20, ly = 64;
                float yaw = (float) (world.nextDouble() * 720 - 360);
                double sx = lx + world.nextDouble() * 20 - 10, sz = lz + world.nextDouble() * 20 - 10;
                double tx = 0, tz = 0;
                boolean hasTarget = false, hadTarget = false, regroup = false, pending = false;
                for (long t = 0; t < 600; t++) {
                    // 首领随机走动转身；兵随机走（偶尔被送远，触发归队）；目标随机出现 / 消失 / 移动；随机交战与出手
                    lx += (world.nextDouble() - 0.5) * 0.6;
                    lz += (world.nextDouble() - 0.5) * 0.6;
                    if (world.nextDouble() < 0.05) yaw += (float) ((world.nextDouble() - 0.5) * 180);
                    sx += (world.nextDouble() - 0.5) * 0.8;
                    sz += (world.nextDouble() - 0.5) * 0.8;
                    if (world.nextDouble() < 0.01) {
                        sx = lx + (world.nextDouble() - 0.5) * 60;
                        sz = lz + (world.nextDouble() - 0.5) * 60;
                    }
                    if (world.nextDouble() < 0.02) {
                        hasTarget = !hasTarget;
                        tx = sx + (world.nextDouble() - 0.5) * 30;
                        tz = sz + (world.nextDouble() - 0.5) * 30;
                    }
                    tx += (world.nextDouble() - 0.5) * 0.5;
                    tz += (world.nextDouble() - 0.5) * 0.5;
                    boolean engagedPrev = hasTarget && world.nextDouble() < 0.5, executed = world.nextDouble() < 0.3;
                    old.begin(f, engagedPrev, executed, ra);
                    now.beginTick(f, engagedPrev, executed, rb);
                    String at = f + " scenario " + sc + " tick " + t;
                    if (old.retreat > 0 != now.retreating()) {
                        diffTicks++;
                        fail(at + " retreat");
                    }
                    net.minecraft.world.phys.Vec3 self = new net.minecraft.world.phys.Vec3(sx, ly, sz), leader = new net.minecraft.world.phys.Vec3(lx, ly, lz);
                    CommandLayer.Order o = now.update(t, f, LID, new CommandLayer.Leader(LID, "w", new Vec3(lx, ly, lz), yaw), "w", new Vec3(sx, ly, sz), hasTarget, params);
                    // 需要层：打 → 执行命令（这一 tick 丢了目标、命令要走）时开归队
                    boolean returns = hadTarget && !hasTarget && o.move();
                    if (returns) now.returns().begin(t, ReturnCommitment.Reason.TARGET_LOST);
                    if (CommandLayer.homeFormation(f)) {
                        modes[o.mode().ordinal()]++;
                        // 0.6.2 起 ENCIRCLE / SKIRMISH / FREE 跟随用每兵空闲站位（4h，CommandHomeTest）：只对照有目标时的模式与接近点
                        if (hasTarget) {
                            assertEquals(old.retreat > 0 ? CommandLayer.Mode.RETREAT : CommandLayer.Mode.ENGAGE, o.mode(), at + " mode");
                            same(old.approachPoint(f, new net.minecraft.world.phys.Vec3(sx, ly, sz), new net.minecraft.world.phys.Vec3(tx, ly, tz)), now.approachPoint(f, new Vec3(sx, ly, sz), new Vec3(tx, ly, tz)), at + " approach");
                            approaches++;
                            if (old.retreat > 0) retreats++;
                        }
                        hadTarget = hasTarget;
                        continue;
                    }
                    // 模式：有目标 ENGAGE / RETREAT（旧 retreat > 0）；需要层开归队的下一 tick 离阵位 > 2.5 起 REGROUP，到阵位半径内转 FOLLOW（delay 0 时两者按键相同）
                    CommandLayer.Mode want;
                    if (hasTarget) {
                        want = old.retreat > 0 ? CommandLayer.Mode.RETREAT : CommandLayer.Mode.ENGAGE;
                        regroup = pending = false;
                    } else {
                        net.minecraft.world.phys.Vec3 spot0 = old.followPoint(f, leader, yaw);
                        double d0 = Math.hypot(self.x - spot0.x, self.z - spot0.z);
                        if (pending) regroup = d0 > 2.5;
                        else if (regroup && d0 <= 2.5) regroup = false;
                        pending = false;
                        want = regroup ? CommandLayer.Mode.REGROUP : CommandLayer.Mode.FOLLOW;
                    }
                    if (returns) pending = true;
                    hadTarget = hasTarget;
                    assertEquals(want, o.mode(), at + " mode");
                    modes[o.mode().ordinal()]++;
                    if (hasTarget) {
                        net.minecraft.world.phys.Vec3 target = new net.minecraft.world.phys.Vec3(tx, ly, tz);
                        same(old.approachPoint(f, self, target), now.approachPoint(f, new Vec3(sx, ly, sz), new Vec3(tx, ly, tz)), at + " approach");
                        approaches++;
                        assertFalse(o.move(), at + " 有目标时命令不移动");
                        if (old.retreat > 0) retreats++;
                    } else {
                        // 旧：spot = followPoint；离 spot > 2.5 疾跑走过去，否则在 spot 附近闲逛
                        net.minecraft.world.phys.Vec3 spot = old.followPoint(f, leader, yaw);
                        double dx = self.x - spot.x, dz = self.z - spot.z;
                        boolean go = Math.sqrt(dx * dx + dz * dz) > 2.5;
                        same(spot, o.dest(), at + " slot");
                        assertEquals(go, o.move(), at + " move");
                        assertEquals(go, o.sprint(), at + " sprint");
                        assertEquals(!go, o.wander(), at + " wander");
                        if (go) {
                            moves++;
                            // 兵照命令疾跑去阵位（0.28 格/tick），这样阵位附近闲逛的 tick 也覆盖得到
                            double k = Math.min(1, 0.28 / Math.sqrt(dx * dx + dz * dz));
                            sx -= dx * k;
                            sz -= dz * k;
                        } else {
                            wanders++;
                        }
                    }
                }
                assertEquals(ra.nextLong(), rb.nextLong(), f + " scenario " + sc + " 随机源调用序列");
                scenarios++;
            }
        }
        assertEquals(1000, scenarios);
        assertEquals(0, diffTicks);
        assertTrue(moves > 10000 && wanders > 5000 && retreats > 1000 && approaches > 10000,
                "覆盖：moves " + moves + " wanders " + wanders + " retreats " + retreats + " approaches " + approaches);
        for (CommandLayer.Mode m : CommandLayer.Mode.values()) assertTrue(modes[m.ordinal()] > 1000, "模式覆盖 " + m + " " + modes[m.ordinal()]);
    }
}
