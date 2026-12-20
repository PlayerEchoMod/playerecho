package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** TODO 4h 空闲站位（docs/COLLAB.md §10）：站位半径的抽样分布、首领站定时的距离分布、小范围走动不重新站位、方位只在重新跟随 / 自己换位时重抽 */
class CommandHomeTest {
    private static final UUID L = new UUID(3, 3);
    private static final String W = "w";
    private static final CommandLayer.Params P = new CommandLayer.Params(2.5, 0);

    /** styles.json 的 home 节点经 GaitDraw 抽出的半径 r = base + extra */
    private static double[] radii(int n) {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null);
        double[] r = new double[n];
        for (int i = 0; i < n; i++) {
            HabitDraw.Result d = GaitDraw.draw(new HabitDraw.Result(legacy.withHabits(legacy.habitTree()), Map.of(), Map.of()), Rng.seeded(7000 + i));
            r[i] = d.profile().num("home.base", -1) + d.drawn().get("home.extra");
        }
        Arrays.sort(r);
        return r;
    }

    private static double frac(double[] sorted, java.util.function.DoublePredicate p) {
        return Arrays.stream(sorted).filter(p).count() / (double) sorted.length;
    }

    /** 4h：P(r &lt; 3) ≈ 1.7%、中位 ≈ 5.2、P(r &gt; 10) ≈ 4.8%（LogNormal(3.2, 0.55) 平移 2 的理论值）；p90 ≈ 8.47 */
    @Test
    void homeRadiusDistributionMatchesSpec() {
        double[] r = radii(6000);
        double below3 = frac(r, x -> x < 3), above10 = frac(r, x -> x > 10), median = r[r.length / 2], p90 = r[(int) (r.length * 0.9)];
        assertEquals(0.0172, below3, 0.006, "P(r < 3)");
        assertEquals(5.2, median, 0.15, "median");
        assertEquals(0.048, above10, 0.009, "P(r > 10)");
        assertEquals(8.47, p90, 0.3, "p90");
        assertTrue(r[0] > 2, "r > 2 always");
    }

    private static CommandLayer layer(double r, long seed) {
        return new CommandLayer(0, new CommandLayer.Home(r, 0.4, 0.6, 60, 0), Rng.seeded(seed));
    }

    private static CommandLayer.Leader at(double x, double z) {
        return new CommandLayer.Leader(L, W, new Vec3(x, 64, z), 0f);
    }

    /** 走一步：命令要走就朝 dest 走 0.25 格（够不着就到位） */
    private static Vec3 step(Vec3 self, CommandLayer.Order o) {
        if (!o.move() || o.dest() == null) return self;
        double dx = o.dest().x() - self.x(), dz = o.dest().z() - self.z(), d = Math.hypot(dx, dz);
        double k = Math.min(1, 0.25 / Math.max(d, 1e-9));
        return new Vec3(self.x() + dx * k, self.y(), self.z() + dz * k);
    }

    /** AC-HOME-1 的总体版：2,000 名兵从首领身边出发，首领站定 400 tick 后离首领的距离中位 ∈ [4, 6]、中位 &lt; 均值；p90 ≈ 抽样分布的 8.5 */
    @Test
    void leaderStillGivesRightSkewedSpread() {
        double[] r = radii(2000);
        double[] d = new double[r.length];
        Rng start = Rng.seeded(11);
        for (int i = 0; i < r.length; i++) {
            CommandLayer c = layer(r[i], 100 + i);
            Vec3 self = new Vec3(start.nextDouble() * 2 - 1, 64, start.nextDouble() * 2 - 1);
            for (long t = 0; t < 400; t++) self = step(self, c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P));
            assertFalse(c.homing(), "settled after 400 ticks");
            d[i] = Math.hypot(self.x(), self.z());
        }
        Arrays.sort(d);
        double median = d[d.length / 2], mean = Arrays.stream(d).average().orElse(0), p90 = d[(int) (d.length * 0.9)];
        assertTrue(median >= 4 && median <= 6, "median " + median);
        assertTrue(median < mean, "right-skewed: median " + median + " mean " + mean);
        assertTrue(frac(d, x -> x < 3) > 0.005 && frac(d, x -> x < 3) < 0.06, "a few close ones " + frac(d, x -> x < 3));
        assertEquals(8.47, p90, 0.5, "p90 follows the radius draw");
        assertTrue(p90 >= 7.5, "AC-HOME-1 p90 >= 7.5: " + p90);
    }

    /** 站定后首领在 r × 0.4 内挪动：站位不动、不走；走出 r × 0.6 才重新跟，站定满 60 tick 后的重新跟随才换方位 */
    @Test
    void smallLeaderMovesDoNotRehome() {
        CommandLayer c = layer(6, 5);
        Vec3 self = new Vec3(0, 64, 0);
        long t = 0;
        for (; t < 200; t++) self = step(self, c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P));
        assertFalse(c.homing());
        double angle = c.homeAngle();
        Vec3 spot = c.update(t++, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P).dest();
        for (int k = 0; k < 40; k++, t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, L, at(2.3 * Math.sin(k * 0.3), 0), W, self, false, P);
            assertEquals(spot, o.dest(), "leader shuffling within 0.4 r: home stays");
            assertFalse(o.move(), "stand-type soldier does not move");
        }
        for (int k = 0; k < 30; k++, t++) c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
        // 首领走远（瞬移 10 格，速度平滑后算"在走"一阵）：重新跟随，站定已久 → 换方位
        CommandLayer.Order o = c.update(t++, FormationKind.ENCIRCLE, L, at(10, 0), W, self, false, P);
        assertTrue(c.homing() && o.move(), "re-follows after the leader moved far");
        assertNotEquals(angle, c.homeAngle(), "angle re-rolled after a long settle");
    }

    /** 一路跟着走（首领一直在走）时不站定、方位不变；首领停下后才站定 */
    @Test
    void followingAMovingLeaderKeepsTheAngle() {
        CommandLayer c = layer(5, 9);
        Vec3 self = new Vec3(0, 64, 0);
        double angle = c.homeAngle();
        long t = 0;
        for (; t < 400; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, L, at(t * 0.2, 0), W, self, false, P);
            self = step(self, o);
            if (t > 20) assertTrue(c.homing(), "leader walking: still following at tick " + t);
        }
        assertEquals(angle, c.homeAngle(), "no side switching while following");
        for (int k = 0; k < 200; k++, t++) self = step(self, c.update(t, FormationKind.ENCIRCLE, L, at(80, 0), W, self, false, P));
        assertFalse(c.homing(), "settles once the leader stops");
        assertEquals(5, Math.hypot(self.x() - 80, self.z()), 1.0);
    }

    /** relocate：爱走动的兵站定时偶尔自己换个方位走过去；relocate 0 的从不 */
    @Test
    void walkersRelocateStandersDoNot() {
        for (double rate : new double[]{0, 0.01}) {
            CommandLayer c = new CommandLayer(0, new CommandLayer.Home(5, 0.4, 0.6, 60, rate), Rng.seeded(3));
            Vec3 self = new Vec3(0, 64, 0);
            int rerolls = 0;
            double angle = c.homeAngle();
            for (long t = 0; t < 3000; t++) {
                self = step(self, c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P));
                if (c.homeAngle() != angle) {
                    rerolls++;
                    angle = c.homeAngle();
                }
            }
            if (rate == 0) assertEquals(0, rerolls);
            else assertTrue(rerolls >= 5, "walker relocations " + rerolls);
        }
    }

    /** rerollAfter 的另一边：站定不到 60 tick 首领又走远，重新跟随时方位不变 */
    @Test
    void quickRefollowKeepsTheAngle() {
        CommandLayer c = layer(6, 21);
        Vec3 self = new Vec3(0, 64, 0);
        long t = 0;
        while (c.homing() && t < 400) self = step(self, c.update(t++, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P));
        assertFalse(c.homing());
        double angle = c.homeAngle();
        for (int k = 0; k < 10; k++) self = step(self, c.update(t++, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P));
        c.update(t++, FormationKind.ENCIRCLE, L, at(10, 0), W, self, false, P);
        assertTrue(c.homing(), "re-follows");
        assertEquals(angle, c.homeAngle(), "settled only ~10 ticks: angle kept");
    }

    /** 站位走不到（水上 / 墙后：兵一直原地不动）：100 tick 没走近就就地站定，命令不再要走，空闲习惯接手（审查 #3） */
    @Test
    void unreachableHomeGivesUpAndSettlesInPlace() {
        CommandLayer c = layer(6, 22);
        Vec3 self = new Vec3(0, 64, 0);
        CommandLayer.Order o = null;
        for (long t = 0; t < 130; t++) o = c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
        assertFalse(c.homing(), "gave up");
        assertFalse(o.move(), "no more walking at the wall");
        assertTrue(o.wander(), "idle habits run");
        assertEquals(0, Math.hypot(o.dest().x() - self.x(), o.dest().z() - self.z()), 1e-9, "settled where it stands");
        // 首领走远：重新跟、去新站位
        c.update(200, FormationKind.ENCIRCLE, L, at(20, 0), W, self, false, P);
        assertTrue(c.homing());
    }

    /**
     * AC-RET-1（TODO 4z5b）：打完一个远处的目标归队，绕路时离站位的直线距离先变远（这里原地不动 = 最坏的停滞），离站位 &gt; FAR_K × followRadius
     * 时不按 GIVE_UP 停滞就地站定，FAR_GIVE_UP tick 都没走近才驻扎并报回不来；首领一挪（重新跟随）就清掉
     */
    @Test
    void farStallDoesNotSettleUntilLongCap() {
        CommandLayer c = layer(5, 42);
        Vec3 self = new Vec3(60, 64, 0);
        c.update(0, FormationKind.ENCIRCLE, L, at(0, 0), W, self, true, P);
        long settled = -1;
        for (long t = 1; t < 2 * CommandLayer.FAR_GIVE_UP && settled < 0; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
            if (!o.move() && o.mode() == CommandLayer.Mode.FOLLOW) settled = t;
        }
        assertTrue(settled > CommandLayer.FAR_GIVE_UP, "far soldier settled by stall at t=" + settled);
        assertTrue(c.returnTries.cantReturn(), "cap reached: holds and reports it cannot return");
        assertNotNull(c.stuckAt());
        for (long t = 0; t < 5; t++) c.update(3000 + t, FormationKind.ENCIRCLE, L, at(20, 0), W, self, false, P);
        assertFalse(c.returnTries.cantReturn(), "leader moved: re-follow clears the hold");
    }

    /** 近处（离站位 ≤ FAR_K × followRadius）走不过去照旧：GIVE_UP（100）tick 没走近就地站定，不报回不来（AC-HOME / AC-BRIDGE 依赖） */
    @Test
    void nearStallStillSettlesAtGiveUp() {
        CommandLayer c = layer(5, 43);
        // 站在首领脚下：离站位正好 5 格（2.5 < 5 ≤ FAR_K × 2.5）
        Vec3 self = new Vec3(0, 64, 0);
        c.update(0, FormationKind.ENCIRCLE, L, at(0, 0), W, self, true, P);
        long settled = -1;
        for (long t = 1; t < 400 && settled < 0; t++) {
            CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
            if (!o.move() && o.mode() == CommandLayer.Mode.FOLLOW) settled = t;
        }
        assertTrue(settled > 0 && settled <= 110, "near stall settles at GIVE_UP, got " + settled);
        assertFalse(c.returnTries.cantReturn());
    }

    /** AC-RET-1 平地的根因：交战前在跟随（homing），追了很久（&gt; FAR_GIVE_UP）跑到远处击杀，失去目标后要进归队去走，不能按交战前的停滞计时当场站定 */
    @Test
    void longChaseThenLostTargetRegroups() {
        CommandLayer c = layer(5, 44);
        Vec3 self = new Vec3(3, 64, 0);
        for (long t = 0; t < 5; t++) c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
        assertTrue(c.homing());
        long t = 5;
        for (; t < 5 + 2 * CommandLayer.FAR_GIVE_UP; t++) {
            self = new Vec3(3 + (t - 5) * 0.04, 64, 0);
            c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, true, P);
        }
        CommandLayer.Order o = c.update(t, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
        assertTrue(o.move(), "the first tick without a target still wants to move (so the need layer can switch to COMMAND)");
        assertNull(c.stuckAt(), "no settle on the first tick without a target");
        // 需要层：打 → 执行命令，开归队（v3_contracts §7）；命令层下一 tick 接手
        c.returns().begin(t, ReturnCommitment.Reason.TARGET_LOST);
        o = c.update(t + 1, FormationKind.ENCIRCLE, L, at(0, 0), W, self, false, P);
        assertEquals(CommandLayer.Mode.REGROUP, o.mode(), "far kill after a long chase starts a regroup");
        assertNull(c.stuckAt(), "no settle on the first regroup tick");
        assertFalse(c.returnTries.cantReturn());
    }

    /**
     * 11-07 作者局的序列（cAKBGOW0WgfN4 06:56:21–29）：到场、走到站位站定，首领以 0.2 格 / tick 走开 40 格。三种空闲站位阵型都要在首领离站定点
     * 超过 r × 0.6 后的下一 tick 重新跟（站位按首领此刻位置重算、开始走），首领停下后回到它身边。那一局里冻住的目的地是卸任后的自由活动点（§4.13），不是这里
     */
    @Test
    void leaderWalkingAwayAfterArrivalRefollows() {
        for (FormationKind f : new FormationKind[]{FormationKind.FREE, FormationKind.ENCIRCLE, FormationKind.SKIRMISH}) {
            CommandLayer c = layer(5, 21);
            Vec3 self = new Vec3(1, 64, 1);
            long t = 0;
            for (; t < 200; t++) self = step(self, c.update(t, f, L, at(0, 0), W, self, false, P));
            assertFalse(c.homing(), f + ": settled at its station");
            long moved = -1;
            for (int k = 1; k <= 200; k++, t++) {
                double lz = k * 0.2;
                CommandLayer.Order o = c.update(t, f, L, at(0, lz), W, self, false, P);
                self = step(self, o);
                if (moved < 0 && o.move()) moved = k;
                if (lz > 5 * 0.6 + 0.2) assertTrue(o.move() && Math.hypot(o.dest().x(), o.dest().z() - lz) <= 5 + 1,
                        f + ": leader " + lz + " away from the settle point, order " + o);
            }
            assertTrue(moved > 0 && moved * 0.2 <= 5 * 0.6 + 0.2, f + ": re-followed after the leader walked " + moved * 0.2);
            for (int k = 0; k < 200; k++, t++) self = step(self, c.update(t, f, L, at(0, 40), W, self, false, P));
            assertTrue(Math.hypot(self.x(), self.z() - 40) <= 5 + P.followRadius(), f + ": back with the leader, at " + self);
        }
    }

    /** BF1127 G3：站位那一侧（x &gt; 0.5）和首领不相连时，各种子都站到相连的一侧 */
    @Test
    void idleSpotPrefersTheLeadersSide() {
        for (long seed = 0; seed < 20; seed++) {
            CommandLayer c = layer(6, 300 + seed);
            c.spots(new Snapshot.IdleView.Spots() {
                @Override
                public boolean safe(double x, double y, double z) {
                    return true;
                }

                @Override
                public boolean spotJoined(double x, double z, double lx, double ly, double lz, int ring) {
                    return x <= 0.5;
                }
            });
            Vec3 self = new Vec3(0.2, 64, 0.3);
            for (long t = 0; t < 400; t++) self = step(self, c.update(t, FormationKind.FREE, L, at(0, 0), W, self, false, P));
            assertTrue(self.x() <= 0.6, "seed " + seed + " settled at " + self);
        }
    }

    /**
     * BF1129 #3（ac_nav_shapes s1）：5 格宽走廊、墙外地面也安全但不相连，半径 7.4、罚分 4：随机 8 个方位常全落在墙外、沿原方位往里收
     * 又超过罚分，原来就留着墙外站位；按等分方位再找一圈后都站进走廊
     */
    @Test
    void narrowCorridorFindsAJoinedSpotAtTheSameRadius() {
        for (long seed = 0; seed < 40; seed++) {
            CommandLayer c = new CommandLayer(0, new CommandLayer.Home(7.4, 0.4, 0.6, 60, 0, 4), Rng.seeded(500 + seed));
            c.spots(new Snapshot.IdleView.Spots() {
                @Override
                public boolean safe(double x, double y, double z) {
                    return true;
                }

                @Override
                public boolean spotJoined(double x, double z, double lx, double ly, double lz, int ring) {
                    return Math.abs(z - lz) <= 2.5;
                }
            });
            Vec3 self = new Vec3(0.2, 64, 0.3);
            for (long t = 0; t < 400; t++) self = step(self, c.update(t, FormationKind.FREE, L, at(0, 0), W, self, false, P));
            assertTrue(Math.abs(self.z()) <= 2.6, "seed " + seed + " settled at " + self);
        }
    }

    /** LW1207：L 形墙（A：z = 30、x 10–30；B：x = 30、z 30–50），4 邻漫水算步数 */
    private static final class LWall implements Snapshot.IdleView.Spots {
        static boolean wall(int x, int z) {
            return z == 30 && x >= 10 && x <= 30 || x == 30 && z >= 30 && z <= 50;
        }

        @Override
        public boolean safe(double x, double y, double z) {
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            return bx >= 0 && bx <= 70 && bz >= 0 && bz <= 70 && !wall(bx, bz);
        }

        @Override
        public boolean spotJoined(double x, double z, double lx, double ly, double lz, int ring) {
            return spotSteps(x, z, lx, ly, lz, ring) >= 0;
        }

        public int spotSteps(double x, double z, double lx, double ly, double lz, int ring) {
            int gx = (int) Math.floor(lx), gz = (int) Math.floor(lz), tx = (int) Math.floor(x), tz = (int) Math.floor(z);
            Map<Long, Integer> seen = new java.util.HashMap<>();
            java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
            seen.put((long) gx << 32 | gz & 0xffffffffL, 0);
            q.add(new int[]{gx, gz, 0});
            while (!q.isEmpty()) {
                int[] c = q.poll();
                if (c[0] == tx && c[1] == tz) return c[2];
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int nx = c[0] + d[0], nz = c[1] + d[1];
                    if (Math.abs(nx - gx) > ring || Math.abs(nz - gz) > ring || !safe(nx + 0.5, 0, nz + 0.5)) continue;
                    if (seen.putIfAbsent((long) nx << 32 | nz & 0xffffffffL, c[2] + 1) == null) q.add(new int[]{nx, nz, c[2] + 1});
                }
            }
            return -1;
        }
    }

    /**
     * LW1207（ac_trail_follow_l_wall 盐 33）：首领从墙 A 南边往东、过了墙 B 往北，朝西方位的兵在墙 A 南边；
     * 站位不落进 L 内侧（绕墙头相连但要绕远），换到邻近的、墙外侧的方位
     */
    @Test
    void lWallWestBearingAvoidsTheFarSide() {
        int tried = 0;
        for (long seed = 0; seed < 400 && tried < 12; seed++) {
            CommandLayer c = new CommandLayer(0, new CommandLayer.Home(8.7, 0.4, 0.6, 60, 0), Rng.seeded(900 + seed));
            if (Math.cos(c.homeAngle()) > -0.9) continue;
            tried++;
            c.spots(new LWall());
            Vec3 self = new Vec3(24.5, 64, 26.5);
            double lx = 25.5, lz = 22.5;
            for (long t = 0; t < 400; t++) {
                if (lx < 37) lx = Math.min(37, lx + 0.28);
                else if (lz < 47) lz = Math.min(47, lz + 0.28);
                CommandLayer.Order o = c.update(t, FormationKind.FREE, L, at(lx, lz), W, self, false, P);
                Vec3 next = step(self, o);
                if (new LWall().safe(next.x(), 64, next.z())) self = next;
                if (lz < 36 || o.dest() == null) continue;
                boolean inside = o.dest().x() < 30 && o.dest().z() > 30;
                assertFalse(inside, "seed " + seed + " t " + t + " leader " + lx + "," + lz + " dest " + o.dest() + " self " + self);
            }
        }
        assertTrue(tried >= 6, "west-bearing seeds " + tried);
    }
}
