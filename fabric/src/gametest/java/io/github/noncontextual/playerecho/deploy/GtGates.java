package io.github.noncontextual.playerecho.deploy;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import static io.github.noncontextual.playerecho.deploy.StrikeJob.*;
import static io.github.noncontextual.playerecho.deploy.Staging.*;

public final class GtGates {
    private GtGates() {}

    public static void current(StrikeJob job) {
        var previous = GateBatches.of(NullStrike.job);
        if (previous != null && previous.job != job) GateBatches.OPEN.remove(previous);
        NullStrike.job = job;
        if (job != null && GateBatches.of(job) == null)
            GateBatches.addManual(job.world.getServer(), job, job.owner(), job.owner() == null ? 1 : 0);
    }

    public static List<Integer> faces(StrikeJob job) { return job.gates.stream().map(StrikeJob.Gate::face).toList(); }
    public static BlockPos spawnOf(StrikeJob job, int i) {
        return job.gates.get(i).spawn();
    }

    /** 第 i 座门的门方块位置（测试用） */
    public static List<BlockPos> portalBlocks(StrikeJob job, int i) {
        List<BlockPos> out = new ArrayList<>();
        for (Placed b : job.gates.get(i).blocks()) if (b.placed().is(Blocks.NETHER_PORTAL)) out.add(b.pos());
        return out;
    }
    public static List<BlockPos> frameBlocks(StrikeJob job, int i, boolean important) {
        List<BlockPos> out = new ArrayList<>();
        List<Placed> blocks = job.gates.get(i).blocks();
        int k = 0;
        // 同 createGate 的顺序：along −2..1、up 0..4，跳过内框（along −1..0、up 1..3）
        for (int along = -2; along <= 1; along++)
            for (int up = 0; up <= 4; up++) {
                if (along >= -1 && along <= 0 && up >= 1 && up <= 3) continue;
                if (k < blocks.size() && (!important || DeploymentFixtures.importantFrameCell(along, up))) out.add(blocks.get(k).pos());
                k++;
            }
        return out;
    }
    public static BlockPos pairSpawn(StrikeJob job, int i, int col) {
        return column(job.gates.get(i).spawn(), job.gates.get(i).face(), col);
    }

    public static Vec3 pairStep(StrikeJob job, int i, int col) {
        return job.deploying.stepPoint(job.gates.get(i), col, job.army.gateRules().pairStep());
    }
    public static boolean built() {
        return !PLATFORM.isEmpty();
    }
    public static boolean prewarmChunk(long chunk) {
        int r = MAX_RING + 1, x = net.minecraft.world.level.ChunkPos.getX(chunk), z = net.minecraft.world.level.ChunkPos.getZ(chunk);
        return x >= (REMOTE.getX() - r) >> 4 && x <= (REMOTE.getX() + r) >> 4 && z >= (REMOTE.getZ() - r) >> 4 && z <= (REMOTE.getZ() + r) >> 4;
    }
}
