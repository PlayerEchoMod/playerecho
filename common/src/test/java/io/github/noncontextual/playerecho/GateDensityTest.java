package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.deploy.GateDensity;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.GateLimits;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 地狱门分布的密度（design/tnt_minecart.md §1，AC-GATE-DENSITY-1 的几何部分） */
class GateDensityTest {
    private static final StrikeSettings.Density S = StrikeSettings.Density.SPARSE, N = StrikeSettings.Density.NORMAL,
            D = StrikeSettings.Density.DENSE, P = StrikeSettings.Density.PACKED;

    /** 标准档原样返回（开出来的门与改前逐位相同的前提） */
    @Test void normalIsIdentity() {
        for (int v = -200; v <= 200; v++) assertEquals(v, GateDensity.scale(v, N));
        for (int b : new int[]{8, 32, 64, 133}) assertEquals(b, GateDensity.bound(b, N, 8));
    }

    @Test void scaleIsSymmetricAndOrdered() {
        for (int v = 1; v <= 64; v++) {
            for (StrikeSettings.Density d : List.of(S, D)) assertEquals(-GateDensity.scale(v, d), GateDensity.scale(-v, d), d + " symmetric at " + v);
            assertTrue(GateDensity.scale(v, S) >= v && v >= GateDensity.scale(v, D), "sparse ≥ normal ≥ dense at " + v);
        }
        assertEquals(18, GateDensity.scale(12, S));
        assertEquals(7, GateDensity.scale(12, D));
        assertEquals(-5, GateDensity.scale(-8, D));
        assertEquals(0, GateDensity.scale(0, S));
    }

    /** 同形状同门数下（以布局表 circle 8 为例）水平包围盒稀疏 > 标准 > 密集；贴紧的候选半径更小 */
    @Test void boundingBoxShrinksSparseToPacked() {
        int[][] circle8 = {{0, -12}, {8, -8}, {12, 0}, {8, 8}, {0, 12}, {-8, 8}, {-12, 0}, {-8, -8}};
        int prev = Integer.MAX_VALUE;
        for (StrikeSettings.Density d : List.of(S, N, D)) {
            int w = 0;
            for (int[] p : circle8) w = Math.max(w, Math.max(Math.abs(GateDensity.scale(p[0], d)), Math.abs(GateDensity.scale(p[1], d))));
            assertTrue(w < prev, d + " half-width " + w + " not below " + prev);
            prev = w;
        }
        // 贴紧：8 座门在站格间隔 4 的方阵里，前 8 个互不相邻（±3 外）的候选都在半径 prev 内
        List<int[]> cand = GateDensity.outward(GateDensity.packedRadius(8, GateDensity.SPACING));
        List<int[]> taken = new java.util.ArrayList<>();
        for (int[] c : cand) {
            if (taken.size() == 8) break;
            if (taken.stream().anyMatch(t -> Math.abs(t[0] - c[0]) <= 3 && Math.abs(t[1] - c[1]) <= 3)) continue;
            taken.add(c);
        }
        assertEquals(8, taken.size());
        int w = 0;
        for (int[] t : taken) w = Math.max(w, Math.max(Math.abs(t[0]), Math.abs(t[1])));
        assertTrue(w < prev, "packed half-width " + w + " not below dense " + prev);
    }

    @Test void outwardIsSortedByDistanceAndComplete() {
        List<int[]> l = GateDensity.outward(6);
        assertArrayEquals(new int[]{0, 0}, l.getFirst());
        Set<String> seen = new HashSet<>();
        int last = -1;
        for (int[] p : l) {
            int r2 = p[0] * p[0] + p[1] * p[1];
            assertTrue(r2 >= last && r2 <= 36);
            last = r2;
            assertTrue(seen.add(p[0] + "," + p[1]));
        }
        int n = 0;
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) if (x * x + z * z <= 36) n++;
        assertEquals(n, l.size());
    }

    /** 128 座门的上限：贴紧一层 128 座时候选够用（候选数 ≥ 门数 × 16，站格间隔 4 的方阵每座门占 16 格） */
    @Test void packedRadiusFitsTheCap() {
        for (int g = 1; g <= GateLimits.MAX_TOTAL; g++) {
            int r = GateDensity.packedRadius(g, GateDensity.SPACING);
            assertTrue(GateDensity.outward(r).size() >= g * 16, g + " gates, radius " + r);
            assertTrue(GateDensity.bound(32, P, g) >= r + 4, "chunks cover the frames");
        }
        assertArrayEquals(new int[]{2, 2}, GateDensity.layerShift(1));
        assertArrayEquals(new int[]{0, 0}, GateDensity.layerShift(2));
    }

    @Test void packedFacesPutTheFrameOutside() {
        assertEquals(2, GateDensity.packedFaces(5, 1)[0], "east of centre: frame further east, soldiers walk west toward the centre");
        assertEquals(4, GateDensity.packedFaces(-5, 0)[0]);
        assertEquals(1, GateDensity.packedFaces(0, -5)[0]);
        assertEquals(3, GateDensity.packedFaces(1, 5)[0]);
        assertEquals(Set.of(1, 2, 3, 4), new HashSet<>(List.of(java.util.Arrays.stream(GateDensity.packedFaces(0, 0)).boxed().toArray(Integer[]::new))));
    }

    /** 存档：未设 density = 标准；四档往返；坏值回标准 */
    @Test void densityPersists() {
        UUID me = UUID.randomUUID();
        JsonObject rootWithoutDensity = new JsonObject();
        JsonObject mine = new JsonObject();
        mine.addProperty("shape", "circle");
        rootWithoutDensity.add(StrikeStore.KEY, new JsonObject());
        rootWithoutDensity.getAsJsonObject(StrikeStore.KEY).add(me.toString(), mine);
        assertEquals(N, StrikeStore.read(rootWithoutDensity, me, ContentRegistry.NULL).density, "missing density defaults to normal");
        for (StrikeSettings.Density d : StrikeSettings.Density.values()) {
            StrikeSettings s = new StrikeSettings();
            s.density = d;
            JsonObject root = new JsonObject();
            StrikeStore.write(root, me, ContentRegistry.NULL, s);
            assertEquals(d, StrikeStore.read(root, me, ContentRegistry.NULL).density);
            assertEquals(d.name(), root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(me.toString()).get("density").getAsString());
        }
        mine.addProperty("density", "nonsense");
        assertEquals(N, StrikeStore.read(rootWithoutDensity, me, ContentRegistry.NULL).density);
    }
}
