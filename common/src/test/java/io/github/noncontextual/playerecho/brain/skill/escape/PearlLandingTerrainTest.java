package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * first_principles_1104 S3-2 D3：珍珠落点按逐 tick 线段对方块求交（命中点沿法线退 0.3），候选落点脚、头两格要能容身且脚下有支撑。
 * 场景：墙前 3 格、低天花板的屋子、台阶。旧算法（只对脚下水平面求交 + 一条直线视线）在台阶场景把落点算进方块里、在低天花板里放过穿顶的弧线
 */
class PearlLandingTerrainTest {
    /** 单位立方体方块的地形：slab 法求线段与每个实心格的交 */
    static final class Voxels implements PearlPlan.Terrain {
        final Set<Long> solid = new HashSet<>();
        /** 传送门格：没有碰撞，射线碰到标 portal（BF1128 #1） */
        final Set<Long> portal = new HashSet<>();

        static long key(int x, int y, int z) {
            return ((long) (x + 512) << 40) | ((long) (y + 512) << 20) | (z + 512);
        }

        void fill(int x0, int y0, int z0, int x1, int y1, int z1) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) solid.add(key(x, y, z));
        }

        boolean solidAt(Vec3 p) {
            return solid.contains(key((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())));
        }

        @Override
        public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
            Vec3 d = b.sub(a);
            double bestT = Double.POSITIVE_INFINITY;
            Vec3 bestN = null;
            boolean bestPortal = false;
            int x0 = (int) Math.floor(Math.min(a.x(), b.x())), x1 = (int) Math.floor(Math.max(a.x(), b.x()));
            int y0 = (int) Math.floor(Math.min(a.y(), b.y())), y1 = (int) Math.floor(Math.max(a.y(), b.y()));
            int z0 = (int) Math.floor(Math.min(a.z(), b.z())), z1 = (int) Math.floor(Math.max(a.z(), b.z()));
            for (int x = x0; x <= x1; x++)
                for (int y = y0; y <= y1; y++)
                    for (int z = z0; z <= z1; z++) {
                        if (!solid.contains(key(x, y, z)) && !portal.contains(key(x, y, z))) continue;
                        double tIn = 0, tOut = 1;
                        int axis = -1;
                        double[] o = {a.x(), a.y(), a.z()}, dd = {d.x(), d.y(), d.z()}, lo = {x, y, z};
                        boolean miss = false;
                        for (int k = 0; k < 3 && !miss; k++) {
                            if (Math.abs(dd[k]) < 1e-12) {
                                if (o[k] < lo[k] || o[k] > lo[k] + 1) miss = true;
                                continue;
                            }
                            double t1 = (lo[k] - o[k]) / dd[k], t2 = (lo[k] + 1 - o[k]) / dd[k];
                            double near = Math.min(t1, t2), far = Math.max(t1, t2);
                            if (near > tIn) {
                                tIn = near;
                                axis = k;
                            }
                            tOut = Math.min(tOut, far);
                            if (tIn > tOut) miss = true;
                        }
                        if (miss || axis < 0 || tIn >= bestT) continue;
                        bestT = tIn;
                        bestPortal = portal.contains(key(x, y, z));
                        double s = -Math.signum(dd[axis]);
                        bestN = new Vec3(axis == 0 ? s : 0, axis == 1 ? s : 0, axis == 2 ? s : 0);
                    }
            return bestN == null ? null : new PearlPlan.Hit(a.add(d.scale(bestT)), bestN, bestPortal);
        }

        /** 蛛网格：不挡弹道、不能站 */
        final Set<Long> webs = new HashSet<>();

        @Override
        public boolean web(Vec3 at) {
            return webs.contains(key((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z())));
        }

        @Override
        public boolean standable(Vec3 feet) {
            int x = (int) Math.floor(feet.x()), y = (int) Math.floor(feet.y()), z = (int) Math.floor(feet.z());
            return !solid.contains(key(x, y, z)) && !solid.contains(key(x, y + 1, z)) && solid.contains(key(x, y - 1, z));
        }

        /** 从 eye 按 pick 的朝向扔出去，到落点之前弧线有没有进过实心格（逐 tick 点采样，细分 8 段） */
        boolean arcCrossesSolid(Vec3 eye, PearlPlan.Pick pick) {
            Vec3 dir = io.github.noncontextual.playerecho.brain.core.Ballistics.direction(pick.yaw(), pick.pitch());
            Vec3 p = eye.add(new Vec3(0, -io.github.noncontextual.playerecho.brain.core.Ballistics.PEARL_EYE_DROP, 0));
            Vec3 v = dir.scale(io.github.noncontextual.playerecho.brain.core.Ballistics.PEARL_SPEED);
            for (int k = 0; k < 100; k++) {
                Vec3 n = p.add(v);
                for (int i = 1; i <= 8; i++) {
                    Vec3 q = p.add(v.scale(i / 8.0));
                    if (q.sub(pick.landing()).length() < 0.6) return false;
                    if (solidAt(q)) return true;
                }
                p = n;
                v = new Vec3(v.x() * 0.99, v.y() * 0.99 - 0.03, v.z() * 0.99);
            }
            return false;
        }
    }

    static Snapshot at(Vec3 self, float yaw, Vec3... enemies) {
        Snapshot s = new Snapshot();
        s.self.pos = self;
        s.self.eye = self.add(new Vec3(0, 1.62, 0));
        s.self.onGround = true;
        s.self.yaw = yaw;
        for (Vec3 e : enemies) {
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.pos = e;
            v.eye = e.add(new Vec3(0, 1.62, 0));
            v.dist = e.sub(self).length();
            v.visible = true;
            s.mace.others.add(v);
        }
        return s;
    }

    static Voxels floor() {
        Voxels t = new Voxels();
        t.fill(-40, -1, -40, 40, -1, 40);
        return t;
    }

    /** BF1128 #1：门格挡在 +x 方向：穿门的扔法没有落点（珍珠换维度），挑扔法只给不穿门的方向 */
    @Test
    void portalAheadHasNoLandingAndPicksAvoidIt() {
        Voxels t = floor();
        Vec3 eye = new Vec3(0.5, 1.62, 0.5);
        Vec3 open = PearlPlan.landing(eye, Vec3.ZERO, true, -90, -10, 0, List.of(), t);
        assertNotNull(open, "没门时这一扔有落点（说明场景成立）");
        assertTrue(open.x() > 4, "落点在 x = 4 以外：" + open);
        for (int y = 0; y < 30; y++) for (int z = -40; z <= 40; z++) t.portal.add(Voxels.key(4, y, z));
        assertNull(PearlPlan.landing(eye, Vec3.ZERO, true, -90, -10, 0, List.of(), t), "穿门的扔法没有落点");
        Snapshot s = at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-0.5, 0, 0.5));
        int n = 0;
        for (PearlPlan.Pick p : PearlPlan.bestPerYaw(s, 0, 2, 16, t)) {
            if (p == null) continue;
            n++;
            assertTrue(p.landing().x() < 4, "不挑穿门的落点：" + p);
        }
        assertTrue(n > 0, "不穿门的方向照常有扔法");
    }

    @Test
    void projectileMovementIsSharedByPlanningAndRelease() {
        var s = at(new Vec3(.5, 0, .5), -90, new Vec3(-2, 0, .5));
        var terrain = floor();
        // 此刻自身速度与发射继承速度不同。向身后移动时，水平出手不再能拉开九格。
        s.self.projectileMotion = new Vec3(-1, 0, 0);
        assertFalse(PearlPlan.safeNow(s, 0, PearlPlan.RELEASE_AWAY, terrain));
        s.self.projectileMotion = Vec3.ZERO;
        s.self.vel = new Vec3(-1, 0, 0);
        assertTrue(PearlPlan.safeNow(s, 0, PearlPlan.RELEASE_AWAY, terrain));
        s.self.onGround = false;
        s.self.projectileMotion = new Vec3(-.13, .118, 0);
        var pick = PearlPlan.choose(s, 0, PearlPlan.RELEASE_AWAY, 15, terrain);
        assertNotNull(pick);
        var impact = PearlPlan.travelImpact(s.self.eye, s.self.projectileMotion, false, pick.yaw(), pick.pitch(), s.visibleEnemies(), terrain);
        assertNotNull(impact);
        assertEquals(impact.support(), pick.landing());
    }

    @Test
    void escapeAndTravelUseTheSameArrivalAndCheckRoomBeforeReleasing() {
        var s = at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-2, 0, 0));
        s.self.pitch = 15;
        var floor = floor();
        var impact = PearlPlan.travelImpact(s.self.eye, Vec3.ZERO, true, -90, 15, List.of(), floor);
        assertNotNull(impact);
        assertTrue(floor.standable(impact.support()));
        assertNotEquals(impact.teleport(), impact.support());
        assertTrue(PearlPlan.safeNow(s, 0, 0, floor));
        var cramped = new PearlPlan.Terrain() {
            @Override public PearlPlan.Hit raycast(Vec3 a, Vec3 b) { return floor.raycast(a, b); }
            @Override public boolean standable(Vec3 feet) { return floor.standable(feet); }
            @Override public boolean fits(Vec3 feet, double margin) {
                assertTrue(margin > 0);
                return false;
            }
        };
        assertEquals(impact, PearlPlan.land(s.self.eye, Vec3.ZERO, true, -90, 15, 0, List.of(), cramped));
        assertFalse(PearlPlan.safeNow(s, 0, 0, cramped));
        for (var pick : PearlPlan.bestPerYaw(s, 0, PearlPlan.RELEASE_AWAY, 20, cramped)) assertNull(pick);
    }

    @Test
    void wallThreeAheadStopsThePearlAtTheWallFace() {
        Voxels t = floor();
        t.fill(3, 0, -40, 3, 40, 40);
        Vec3 eye = new Vec3(0.5, 1.62, 0.5);
        // 朝 +x 平扔：旧算法穿墙落到墙后
        Vec3 old = PearlPlan.landing(eye, Vec3.ZERO, true, -90, 0, 0, List.of());
        assertNotNull(old);
        assertTrue(old.x() > 4, "旧落点穿墙（说明场景成立）：" + old);
        Vec3 now = PearlPlan.landing(eye, Vec3.ZERO, true, -90, 0, 0, List.of(), t);
        assertNotNull(now);
        assertEquals(3 - PearlPlan.BACKOFF, now.x(), 1e-6, "停在墙面、沿法线退 0.3: " + now);
        assertFalse(t.standable(now), "撞墙的半空落点不能站人");

        // 挑扔法：敌人在身后 2 格，所有扔向里挑到的落点都能站人、不在墙后
        Snapshot s = at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-1.5, 0, 0.5));
        PearlPlan.Pick[] picks = PearlPlan.bestPerYaw(s, 0, 8, 16, t);
        int n = 0;
        for (PearlPlan.Pick p : picks) {
            if (p == null) continue;
            n++;
            assertTrue(t.standable(p.landing()), "落点能站人：" + p);
            assertTrue(p.landing().x() < 3, "不落到墙后：" + p);
        }
        assertTrue(n > 0, "背离墙的方向仍有扔法");
    }

    @Test
    void lowCeilingRoomRejectsArcsThroughTheRoof() {
        Voxels t = floor();
        // 屋子：内部 x, z ∈ [-8, 8]，高 3 格（天花板 y = 3），四面墙
        t.fill(-9, 3, -9, 9, 3, 9);
        t.fill(-9, 0, -9, -9, 2, 9);
        t.fill(9, 0, -9, 9, 2, 9);
        t.fill(-9, 0, -9, 9, 2, -9);
        t.fill(-9, 0, 9, 9, 2, 9);
        Snapshot s = at(new Vec3(-5.5, 0, 0.5), -90, new Vec3(-6.5, 0, 0.5));
        PearlPlan.Pick pick = PearlPlan.choose(s, 0, 8, 12, t);
        assertNotNull(pick, "屋里朝远处低扔有可用的落点");
        assertTrue(t.standable(pick.landing()), "落点能站人：" + pick);
        assertFalse(t.solidAt(pick.landing()), "落点不在方块里：" + pick);
        assertTrue(pick.landing().y() < 3 && Math.abs(pick.landing().x()) < 9 && Math.abs(pick.landing().z()) < 9, "落在屋里：" + pick);
        assertFalse(t.arcCrossesSolid(s.self.eye, pick), "弧线不穿天花板 / 墙：" + pick);
        for (PearlPlan.Pick p : PearlPlan.bestPerYaw(s, 0, 8, 12, t)) {
            if (p == null) continue;
            assertTrue(t.standable(p.landing()), "每个扔向挑到的落点都能站人：" + p);
            assertFalse(t.arcCrossesSolid(s.self.eye, p), "每个扔向的弧线都不穿顶：" + p);
        }
        // 旧算法的直线视线在这里放过穿顶的弧线（说明场景成立）：-30° 往上扔，直线从眼睛到落点上方 1 格不碰天花板
        Vec3 up = PearlPlan.landing(s.self.eye, Vec3.ZERO, true, -90, -30, 0, List.of());
        Vec3 upNow = PearlPlan.landing(s.self.eye, Vec3.ZERO, true, -90, -30, 0, List.of(), t);
        assertNotNull(upNow);
        assertTrue(up == null || up.x() > upNow.x(), "旧落点越过了天花板命中点");
        assertTrue(upNow.y() < 3, "新落点在天花板下面：" + upNow);
        assertFalse(t.standable(upNow), "贴着天花板的落点头顶没空间");
    }

    @Test
    void stepFaceAndTopAreStandableButNeverInsideTheStep() {
        Voxels t = floor();
        // 台阶：x ≥ 5 高一格
        t.fill(5, 0, -40, 40, 0, 40);
        Vec3 eye = new Vec3(0.5, 1.62, 0.5);
        int insideOld = 0;
        for (double pitch = 0; pitch <= 20; pitch += 2) {
            Vec3 old = PearlPlan.landing(eye, Vec3.ZERO, true, -90, pitch, 0, List.of());
            if (old != null && t.solidAt(old.add(new Vec3(0, 0.01, 0)))) insideOld++;
            Vec3 now = PearlPlan.landing(eye, Vec3.ZERO, true, -90, pitch, 0, List.of(), t);
            assertNotNull(now, "pitch " + pitch);
            assertFalse(t.solidAt(now), "新落点不在方块里：pitch " + pitch + " " + now);
            if (now.x() > 5) assertEquals(1 + PearlPlan.BACKOFF, now.y(), 1e-6, "落在台阶顶上：" + now);
            else assertTrue(t.standable(now), "撞台阶侧面退回后脚下是地面：" + now);
        }
        assertTrue(insideOld > 0, "旧算法把落点算进台阶里（说明场景成立）");
        Snapshot s = at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-1.5, 0, 0.5));
        PearlPlan.Pick pick = PearlPlan.choose(s, 0, 8, 12, t);
        assertNotNull(pick);
        assertTrue(t.standable(pick.landing()) && !t.solidAt(pick.landing()), "挑到的落点能站人：" + pick);
    }

    @Test
    void plainPredicateKeepsTheOldPath() {
        // 不是 Terrain 的 clear（单测 / 旧调用方）照旧：水平面求交 + 直线视线
        Vec3 eye = new Vec3(0.5, 1.62, 0.5);
        Vec3 a = PearlPlan.landing(eye, Vec3.ZERO, true, -90, 10, 0, List.of());
        Vec3 b = PearlPlan.landing(eye, Vec3.ZERO, true, -90, 10, 0, List.of(), null);
        assertEquals(a, b);
        Snapshot s = at(new Vec3(0.5, 0, 0.5), -90, new Vec3(-1.5, 0, 0.5));
        assertNotNull(PearlPlan.choose(s, 0, 8, 16, (x, y) -> true));
    }
}
