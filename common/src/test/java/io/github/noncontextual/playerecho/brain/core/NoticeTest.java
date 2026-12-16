package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 0.6.0 视野设置与视锥（docs/SKILLS.md §3.9，AC-VIS-1..3） */
class NoticeTest {
    /** AC-VIS-1：原版视野设置是竖直视角；16:9 屏幕水平半角 = atan(tan(fov/2) × 16/9) */
    @Test
    void verticalFovToHorizontalHalfAngle() {
        assertEquals(51.2, Notice.horizontalHalf(70, Notice.ASPECT), 0.1);
        assertEquals(60.6, Notice.horizontalHalf(90, Notice.ASPECT), 0.1);
        assertEquals(68.5, Notice.horizontalHalf(110, Notice.ASPECT), 0.1);
        assertEquals(45, Notice.verticalHalf(90), 1e-9);
        assertEquals(45, Notice.horizontalHalf(90, 1.0), 1e-9, "1:1 时水平 = 竖直");
    }

    /** AC-VIS-2：透视视锥：正前方在屏幕上，身后不在；水平边缘随视野设置变；竖直按竖直半角；低头时脚下的点进屏幕 */
    @Test
    void frustumUsesBothHalfAngles() {
        Vec3 eye = new Vec3(0, 0, 0);
        double h90 = Notice.horizontalHalf(90, Notice.ASPECT), v90 = 45, h70 = Notice.horizontalHalf(70, Notice.ASPECT), v70 = 35;
        assertTrue(Notice.onScreen(eye, 0f, 0f, new Vec3(0, 0, 5), h90, v90), "正前方（yaw 0 = +z）");
        assertFalse(Notice.onScreen(eye, 0f, 0f, new Vec3(0, 0, -5), h90, v90), "身后");
        // 右前 55°：fov 90（水平半角 60.6°）看得见，fov 70（51°）看不见
        Vec3 side = new Vec3(-5 * Math.sin(Math.toRadians(55)), 0, 5 * Math.cos(Math.toRadians(55)));
        assertTrue(Notice.onScreen(eye, 0f, 0f, side, h90, v90));
        assertFalse(Notice.onScreen(eye, 0f, 0f, side, h70, v70));
        // 正上方仰角 40°：fov 90（竖直半角 45°）在，fov 70（35°）不在
        Vec3 up = new Vec3(0, 5 * Math.sin(Math.toRadians(40)), 5 * Math.cos(Math.toRadians(40)));
        assertTrue(Notice.onScreen(eye, 0f, 0f, up, h90, v90));
        assertFalse(Notice.onScreen(eye, 0f, 0f, up, h70, v70));
        assertFalse(Notice.onScreen(eye, 0f, 0f, new Vec3(0, -4, 2), h90, v90), "平视时脚下近处在屏幕外");
        assertTrue(Notice.onScreen(eye, 0f, 60f, new Vec3(0, -4, 2), h90, v90), "低头 60° 时进屏幕");
        assertTrue(Notice.onScreen(eye, 350f, 0f, new Vec3(1, 0, 5), h90, v90), "跨 ±180 的角度");
    }

    @Test
    void frustumKeepsVisibleBodyWhenEyesLeaveTheScreen() {
        Vec3 eye = new Vec3(0, 1.62, 0);
        double h = Notice.horizontalHalf(70, Notice.ASPECT);
        assertFalse(Notice.onScreen(eye, 0, -1, new Vec3(0, 2.82, 1.1), h, 35));
        assertTrue(Notice.onScreenBox(eye, 0, -1, new Vec3(-0.3, 1.2, 0.8), new Vec3(0.3, 3, 1.4), h, 35));
        assertFalse(Notice.onScreenBox(eye, 0, 0, new Vec3(-0.3, 0, -1.4), new Vec3(0.3, 1.8, -0.8), h, 35));
        assertFalse(Notice.onScreenBox(eye, 0, 0, new Vec3(2, 0, 0.8), new Vec3(2.6, 1.8, 1.4), h, 35));
        assertTrue(Notice.onScreenBox(eye, 0, 0, new Vec3(0.3, 0, -0.1), new Vec3(0.9, 1.8, 0.5), h, 35));
    }

    @Test
    void boxFrustumRotatesWithCameraAndAcceptsCameraInside() {
        Vec3 min = new Vec3(-2, -4, -0.3), max = new Vec3(-1, -3, 0.3);
        assertFalse(Notice.onScreenBox(Vec3.ZERO, 90, 0, min, max, 50, 35));
        assertTrue(Notice.onScreenBox(Vec3.ZERO, 90, 60, min, max, 50, 35));
        assertFalse(Notice.onScreenBox(Vec3.ZERO, -90, 0, min, max, 50, 35));
        assertTrue(Notice.onScreenBox(Vec3.ZERO, 0, 0, new Vec3(-1, -1, -1), Vec3.ZERO, 50, 35));
    }

    /** AC-VIS-3（基准）：50 名兵在 300 × 300 格里各查 144 格半径，160 名敌人 + 50 名兵进网格；建一次 + 50 次查询的耗时（JIT 热身后取中位） */
    @Test
    void spatialGridBenchmark() {
        Rng r = Rng.seeded(1);
        double[][] pos = new double[210][3];
        for (double[] q : pos) {
            q[0] = r.nextDouble() * 300;
            q[1] = 64;
            q[2] = r.nextDouble() * 300;
        }
        SpatialGrid g = new SpatialGrid();
        List<Long> times = new ArrayList<>();
        long found = 0;
        for (int round = 0; round < 400; round++) {
            long t0 = System.nanoTime();
            g.clear();
            for (int i = 0; i < pos.length; i++) g.add(i, pos[i][0], pos[i][1], pos[i][2], null);
            long[] n = {0};
            for (int s = 0; s < 50; s++) g.query(pos[s][0], pos[s][1], pos[s][2], 144, e -> n[0]++);
            times.add(System.nanoTime() - t0);
            found += n[0];
        }
        List<Long> warm = new ArrayList<>(times.subList(200, 400));
        warm.sort(null);
        double med = warm.get(warm.size() / 2) / 1e6;
        System.out.printf("spatial grid: build 210 + 50 queries r=144: median %.3f ms per tick (avg %.0f hits per query)%n", med, found / 400.0 / 50);
        assertTrue(med < 1.0, "网格建 + 查每 tick 应远小于 1 ms：" + med);
    }
    /** AC-5B-8：210 玩家，50 人同一格；同 tick 50 次贴身 + 3 × 3 次软上限。 */
    @Test void crowdQueryBenchmark() {
        SpatialGrid grid = new SpatialGrid();
        Rng rng = Rng.seeded(5);
        for (int i = 0; i < 210; i++) grid.add(i, i < 50 ? 8 + rng.nextDouble() : rng.nextDouble() * 300,
                64, i < 50 ? 8 + rng.nextDouble() : rng.nextDouble() * 300, null);
        long[] times = new long[400];
        long[] hits = {0};
        for (int round = 0; round < 600; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < 50; i++) grid.queryHorizontal(8.5, 64, 8.5, 1, 1.5, e -> hits[0]++);
            for (int i = 0; i < 9; i++) grid.query(8.5, 64, 8.5, 3.3, e -> hits[0]++);
            if (round >= 200) times[round - 200] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        double median = times[200] / 1e6;
        System.out.printf("AC-5B-8 crowd 50 + 9 grid queries: median %.4f ms, hits %d%n", median, hits[0]);
        assertTrue(hits[0] >= 600L * 59 * 50);
        assertTrue(median < 0.3, "5b 单 tick 查询应 < 0.3 ms: " + median);
    }

    @Test void horizontalGridIncludesDiagonalHeightButExcludesOtherFloor() {
        SpatialGrid g = new SpatialGrid();
        g.add(1, 0.8, 1.4, 0, null);
        g.add(2, 0.5, 1.5, 0, null);
        List<Integer> found = new ArrayList<>();
        g.queryHorizontal(0, 0, 0, 1, 1.5, e -> found.add(e.id()));
        assertEquals(List.of(1), found);
    }
}
