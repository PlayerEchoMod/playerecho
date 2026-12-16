package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;

/**
 * 开门挂区块票不当场加载（server_lag_audit_1120「其他来源」：StrikeJob 原来调 ServerWorld.setChunkForced，强制时同步 getChunk，
 * 同 Cerise / C2ME 卡死的模式）。远处从没加载过的地方建一个开门任务：建好那一刻区块要已在强制名单里、但还没加载；之后在 loading 阶段自己加载好
 */
public class GateChunkTicketGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_chunk_tickets", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void gateJobForcesChunksWithoutLoadingThemSynchronously(GameTestHelper ctx) {
        var world = ctx.getLevel();
        int cx = -190_000 - (int) (System.nanoTime() & 0x3ff) * 4, cz = 190_000;
        BlockPos center = new BlockPos(cx * 16 + 8, 100, cz * 16 + 8);
        ChunkPos c = new ChunkPos(center);
        ctx.assertTrue(!world.getChunkSource().hasChunk(c.x, c.z), "fixture: the gate chunk starts unloaded");
        StrikeSettings s = new StrikeSettings();
        s.gates = 1; s.layers = 1; s.interval = 1; s.placement = StrikeSettings.Placement.AIR;
        StrikeJob job = StrikeJob.create(world, center, s, null, null, "gametest", Rng.seeded(4242));
        boolean forced = world.getForceLoadedChunks().contains(c.toLong()), loaded = world.getChunkSource().hasChunk(c.x, c.z);
        SoldierGameTests.log("GATE-TICKETS right after create: forced=%s loaded=%s", forced, loaded);
        if (!forced || loaded) {
            job.abort();
            ctx.assertTrue(forced, "the gate job must force its chunks");
            ctx.assertTrue(!loaded, "the gate job loaded its chunk synchronously while forcing it");
        }
        int[] waited = {0};
        ctx.failIfEver(() -> {
            if (waited[0] < 0) return;
            if (!world.getChunkSource().hasChunk(c.x, c.z)) {
                if (++waited[0] > 500) {
                    waited[0] = -1;
                    job.abort();
                    ctx.assertTrue(false, "the forced gate chunk did not load within 500 ticks");
                }
                return;
            }
            waited[0] = -1;
            job.abort();
            ctx.assertTrue(!world.getForceLoadedChunks().contains(c.toLong()), "closing the job releases its forced chunks");
            ctx.succeed();
        });
    }
}
