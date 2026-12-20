package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * 0.9.7 待命平台从下界搬到末地（作者 11-17：下界 200 万格的岩浆海随机刻让 ~105 名在线时空转 243 ms/tick）。
 * 开服预热只给末地挂票。
 */
public class StagingEndGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_staging_end", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void standbyPrewarmIsInTheEnd(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var end = server.getLevel(Level.END);
        var nether = server.getLevel(Level.NETHER);
        ctx.assertTrue(end != null && nether != null, "both dimensions exist");
        ChunkPos remote = new ChunkPos(2_000_000 >> 4, 2_000_000 >> 4);
        ctx.assertTrue(GtGates.prewarmChunk(remote.toLong()), "fixture: the remote chunk is in the prewarm area");
        ctx.assertTrue(end.getForceLoadedChunks().contains(remote.toLong()), "startup prewarm must hold the remote End chunks");
        ctx.assertTrue(nether.getForceLoadedChunks().longStream().noneMatch(GtGates::prewarmChunk), "nothing may hold the equivalent Nether area");
        ctx.succeed();
    }
    /**
     * 一兵复现（server_lag_audit_1120 追加节）：待命兵是旁观者，原版照样按视距给它挂区块票，首次待命在末地生成约 1300 个新区块。
     * 改后待命兵不挂票（Staging.noChunkTickets）：上线、挂标签、进旁观、再等 100 tick，末地已加载区块数比平台就绪时多不过一小撮
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_staging_chunks", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void stagedSpectatorLoadsNoEndChunksBeyondThePlatform(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, base = {0};
        LeaderPanelGameTests.run(ctx, "gt_stage_chunks", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                String why = Staging.platform(player);
                if (why != null) {
                    ctx.assertTrue(tick < 600, "platform not ready after 600 ticks: " + why);
                    return false;
                }
                base[0] = Staging.world().getChunkSource().getLoadedChunksCount();
                ctx.assertTrue(GtFixtures.troop(Staging.world(), Staging.nextCell(), 0, TroopFixture.SOLDIER,
                        player.getUUID(), true, 3), "stage");
                at[0] = tick;
                phase[0] = 1;
                return false;
            }
            var unit = NullArmy.units().values().stream().findFirst().orElse(null);
            var p = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
            if (phase[0] == 1) {
                ctx.assertTrue(tick - at[0] < 400, "the soldier is not standing by in spectator mode after 400 ticks");
                if (p == null || !p.getTags().contains(StrikeJob.DEPLOY_TAG) || Staging.SPECTATOR && !p.isSpectator()) return false;
                at[0] = tick;
                phase[0] = 2;
                return false;
            }
            if (tick - at[0] < 100) return false;
            int now = Staging.world().getChunkSource().getLoadedChunksCount();
            SoldierGameTests.log("STAGE-CHUNKS loaded End chunks: platform ready %d, 100 ticks after the staged soldier went spectator %d", base[0], now);
            ctx.assertTrue(now - base[0] <= 40, "a staged soldier made the End load " + (now - base[0]) + " chunks beyond the platform (" + base[0] + " -> " + now + ")");
            return true;
        });
    }
}
