package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeLayouts;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import java.util.ArrayList;
import java.util.List;

/**
 * AC-GATE-DENSITY-1（design/tnt_minecart.md §1）：圆形 8 座贴地表门，四档密度各开一次。
 * 标准档的门位 = 布局表偏移（与改前逐位相同）；水平包围盒 稀疏 > 标准 > 密集 > 贴紧；任何两座门的框体不相交。
 * 另一项：8 座 × 3 层悬空随机，密集与贴紧都开满 24 座、框体不相交。每项独立 environment
 */
public class GateDensityGameTests {
    /** 圆形 8 门的布局表（nullstrike_layouts.json circle/8）：水平半宽 12 */
    private static final int NORMAL_HALF = 12;

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_density_sparse", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_density_sparse(GameTestHelper ctx) {
        ring(ctx, StrikeSettings.Density.SPARSE, 4301, w -> w >= 16 && w <= 22, "sparse half-width in [16, 22] (12 × 1.5 = 18)");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_density_normal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_density_normal(GameTestHelper ctx) {
        ring(ctx, StrikeSettings.Density.NORMAL, 4302, w -> w == NORMAL_HALF, "normal half-width = 12 (the layout table)");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_density_dense", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_density_dense(GameTestHelper ctx) {
        ring(ctx, StrikeSettings.Density.DENSE, 4303, w -> w >= 5 && w <= 9, "dense half-width in [5, 9] (12 × 0.6 ≈ 7)");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_density_packed", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void ac_gate_density_packed(GameTestHelper ctx) {
        ring(ctx, StrikeSettings.Density.PACKED, 4304, w -> w <= 6, "packed half-width ≤ 6 (8 gates, stands ≥ 4 apart)");
    }

    /** 多层随机门（作者 11-11「多层随机门喷出 TNT 矿车」）：密集、贴紧都开满，框体不相交 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_density_layers", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_gate_density_layers(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 4305);
        SoldierGameTests.arena(ctx, 40);
        ServerLevel w = ctx.getLevel();
        BlockPos c = ctx.absolutePos(new BlockPos(40, 1, 40));
        StrikeSettings.Density[] levels = {StrikeSettings.Density.DENSE, StrikeSettings.Density.PACKED};
        StrikeJob[] job = {null};
        int[] at = {0};
        ctx.failIfEver(() -> {
            if (job[0] == null) {
                StrikeSettings s = new StrikeSettings();
                s.shape = java.util.Arrays.asList(StrikeLayouts.SHAPES).indexOf("random");
                s.gates = 8; s.layers = 3; s.interval = 1; s.placement = StrikeSettings.Placement.AIR; s.density = levels[at[0]];
                job[0] = StrikeJob.create(w, c, s, null, null, "gametest", Rng.seeded(7700 + at[0]));
            }
            StrikeJob j = job[0];
            j.tick(w.getServer());
            if (!j.all && !j.finished) return;
            int clashes = clashes(j);
            SoldierGameTests.log("AC-GATE-DENSITY-1 layers %s: opened %d / 24, frame clashes %d, stands %s", levels[at[0]], j.opened, clashes, j.stands());
            ctx.assertTrue(j.opened == 24, levels[at[0]] + ": 8 × 3 gates in open air should all open, opened " + j.opened);
            ctx.assertTrue(clashes == 0, levels[at[0]] + ": " + clashes + " pairs of gate frames intersect");
            if (!j.finished) j.abort();
            job[0] = null;
            if (++at[0] < levels.length) return;
            SoldierGameTests.finish(ctx);
        });
    }

    private interface Check { boolean ok(int halfWidth); }

    private static void ring(GameTestHelper ctx, StrikeSettings.Density density, long seed, Check width, String what) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 20);
        ServerLevel w = ctx.getLevel();
        BlockPos c = ctx.absolutePos(new BlockPos(40, 1, 40));
        StrikeSettings s = new StrikeSettings();
        s.shape = java.util.Arrays.asList(StrikeLayouts.SHAPES).indexOf("circle");
        s.gates = 8; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.SURFACE; s.density = density;
        StrikeJob job = StrikeJob.create(w, c, s, null, null, "gametest", Rng.seeded(seed));
        ctx.failIfEver(() -> {
            job.tick(w.getServer());
            if (!job.all && !job.finished) return;
            int half = 0;
            List<String> offsets = new ArrayList<>();
            for (BlockPos st : job.stands()) {
                int dx = st.getX() - c.getX(), dz = st.getZ() - c.getZ();
                half = Math.max(half, Math.max(Math.abs(dx), Math.abs(dz)));
                offsets.add(dx + "," + dz);
            }
            int clashes = clashes(job);
            SoldierGameTests.log("AC-GATE-DENSITY-1 %s: opened %d, half-width %d, clashes %d, offsets %s", density, job.opened, half, clashes, offsets);
            ctx.assertTrue(job.opened == 8, density + ": expected 8 gates on flat ground, opened " + job.opened);
            ctx.assertTrue(width.ok(half), density + ": " + what + ", got " + half);
            ctx.assertTrue(clashes == 0, density + ": " + clashes + " pairs of gate frames intersect");
            if (density == StrikeSettings.Density.NORMAL) {
                // 标准档 = 改前：贴地表底层不错开，门位就是布局表的偏移，顺序也相同
                List<String> want = new ArrayList<>();
                for (StrikeLayouts.Site site : StrikeLayouts.get("circle", 8, Rng.seeded(0)).sites()) want.add(site.dx() + "," + site.dz());
                ctx.assertTrue(offsets.equals(want), "normal density must equal the layout table bit for bit: " + offsets + " vs " + want);
            }
            if (!job.finished) job.abort();
            SoldierGameTests.finish(ctx);
        });
    }

    /** 门框（4 宽 × 5 高，在站格朝 face 方向 2 格处，同 StrikeJob.createGate）两两相交的对数 */
    static int clashes(StrikeJob job) {
        List<AABB> frames = new ArrayList<>();
        List<BlockPos> stands = job.stands();
        List<Integer> faces = GtGates.faces(job);
        for (int i = 0; i < stands.size(); i++) {
            BlockPos st = stands.get(i);
            int face = faces.get(i);
            BlockPos o = switch (face) {
                case 1 -> st.north(2);
                case 3 -> st.south(2);
                case 2 -> st.east(2);
                default -> st.west(2);
            };
            boolean alongX = face == 1 || face == 3;
            frames.add(alongX ? new AABB(o.getX() - 2, o.getY(), o.getZ(), o.getX() + 2, o.getY() + 5, o.getZ() + 1)
                    : new AABB(o.getX(), o.getY(), o.getZ() - 2, o.getX() + 1, o.getY() + 5, o.getZ() + 2));
        }
        int n = 0;
        for (int i = 0; i < frames.size(); i++) for (int k = i + 1; k < frames.size(); k++) if (frames.get(i).intersects(frames.get(k))) n++;
        return n;
    }
}
