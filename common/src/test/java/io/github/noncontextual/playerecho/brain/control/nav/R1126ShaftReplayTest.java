package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R1126 H11 复现（录像 13:40 份 01:05–02:25，录像解析器导出到 PLAYERECHO_DATA 或仓库根下 build/replay/20261126_replay_1334_1340/deep，地形 Y −64..80；没有数据时跳过）：
 * 井边水面上的兵寻路到井壁洞里的敌人 (−80, 31, 269)。洞只贴着 30 多格深的水池（x −77..−71、z 270），从水面下不去
 */
class R1126ShaftReplayTest {
    static final String BASE = "20261126_replay_1334_1340/deep/timelines/2026-11-26T13_40_36";
    static final int X0 = -112, X1 = -28, Z0 = 236, Z1 = 302, Y0 = 16, Y1 = 78;
    static final NavParams LIVE = new NavParams(2000, 200, 4000, 24, 8, 1.5, 3, 64, 64, 60, 20, 60, 6, 32, 4,
            10, 2.0, 2.0, 20, 2.0, 40, 20);

    static final Set<String> NO_COLLISION = Set.of(("air cave_air void_air water lava short_grass tall_grass grass fern large_fern dead_bush seagrass "
            + "tall_seagrass kelp kelp_plant glow_lichen vine rail redstone_wire torch wall_torch snow dandelion poppy sugar_cane lever ladder bubble_column "
            + "fire soul_fire cobweb sweet_berry_bush pink_petals leaf_litter bush firefly_bush short_dry_grass tall_dry_grass light").split(" "));

    static PathSearchTest.Grid load() throws IOException {
        Path root = Path.of(System.getenv().getOrDefault("PLAYERECHO_DATA", "build/replay"));
        Path pal = root.resolve(BASE + ".palette.txt"), bin = root.resolve(BASE + ".terrain.bin");
        Assumptions.assumeTrue(Files.exists(pal) || Files.exists(bin), "optional 11-26 terrain absent under " + root);
        List<String> names = List.of(Files.readString(pal, StandardCharsets.UTF_8).split("\n", -1));
        int[] cls = new int[names.size()];
        for (int i = 0; i < cls.length; i++) cls[i] = classify(names.get(i));
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(bin)))) {
            int y0 = in.readInt(), y1 = in.readInt(), n = in.readInt(), h = y1 - y0;
            for (int i = 0; i < n; i++) {
                int cx = in.readInt(), cz = in.readInt();
                boolean want = cx * 16 + 15 >= X0 && cx * 16 <= X1 && cz * 16 + 15 >= Z0 && cz * 16 <= Z1;
                for (int yi = 0; yi < h; yi++) for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
                    int p = in.readShort();
                    int x = cx * 16 + lx, z = cz * 16 + lz, y = y0 + yi;
                    if (want && x >= X0 && x <= X1 && z >= Z0 && z <= Z1 && y >= Y0 && y <= Y1)
                        g.set(x, y, z, p >= 0 && p < cls.length ? cls[p] : Cell.SOLID);
                }
            }
        }
        return g;
    }

    static int classify(String name) {
        String b = name.strip().split("\\[")[0].replace("minecraft:", "");
        if (b.equals("water") || b.equals("bubble_column")) return Cell.WATER | Cell.OPEN;
        if (b.equals("lava")) return Cell.AVOID;
        if (b.equals("air") || b.equals("cave_air") || b.equals("void_air")) return Cell.OPEN;
        if (NO_COLLISION.contains(b) || b.endsWith("_sign") || b.endsWith("_banner") || b.endsWith("_button") || b.endsWith("_pressure_plate")
                || b.endsWith("_torch") || b.endsWith("_sapling") || b.endsWith("_flower") || b.endsWith("_rail") || b.endsWith("_coral") || b.endsWith("_fan"))
            return Cell.OPEN | Cell.FIXED;
        if (b.endsWith("_carpet")) return Cell.LOW;
        return Cell.SOLID;
    }

    static PathSearch run(PathSearchTest.Grid g, int sx, int sy, int sz, Goal goal) {
        PathSearch s = new PathSearch(g, LIVE, sx, sy, sz, goal, false);
        while (s.status() == Status.RUNNING) s.step(1000);
        return s;
    }

    @Test
    void diverOnThePoolReachesTheCaveInTheShaftWall() throws IOException {
        PathSearchTest.Grid g = load();
        Goal goal = new Goal(-80, 31, 269, 0);
        assertEquals(Cell.SOLID, g.cell(-80, 30, 269) & Cell.SOLID, "data check: the enemy's floor");
        PathSearch floater = run(g, -72, 62, 270, goal);
        assertNotEquals(Status.FOUND, floater.status(), "surface swimming alone cannot reach the cave");
        g.swim(SwimTest.DIVER);
        PathSearch diver = run(g, -72, 62, 270, goal);
        assertEquals(Status.FOUND, diver.status(), "dive down the pool and step out into the cave");
        assertTrue(diver.path().steps().stream().anyMatch(step -> step.kind() == Moves.Kind.SWIM && step.y() < 62),
                () -> "expected a submerged swim step: " + diver.path().steps());
    }
}
