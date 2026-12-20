package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import java.util.List;

/**
 * 群 11-14「召唤 NULL、珍珠投送以后游戏未响应」的复现夹具：真实的末地待命平台上生成 N 名兵，等它们进旁观模式（开关开着时），
 * 整队珍珠投送，落地后再看 300 tick。量每 tick 的墙钟时间、落地人数、落地后的模式；`-Dplayerecho.gtPearlN` 改人数（默认 60）
 */
public class PearlSpectatorGameTests {
    private static final int N = Integer.getInteger("playerecho.gtPearlN", 60);

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_spectator", structure = "fakesoldiers-gametest:arena", maxTicks = 2400)
    public void stagedSpectatorsDeployByPearlWithoutStalling(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        long[] last = {0}, worst = {0, 0, 0}, sum = {0, 0, 0};
        int[] ticks = {0, 0, 0};
        boolean[] rule = {true};
        var forcedBefore = new java.util.HashSet<Long>();
        LeaderPanelGameTests.run(ctx, "gt_pearl_spec", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            long now = System.nanoTime();
            int stage = phase[0] <= 1 ? 0 : phase[0] == 2 ? 1 : 2;
            if (last[0] != 0) {
                long ms = (now - last[0]) / 1_000_000;
                worst[stage] = Math.max(worst[stage], ms);
                sum[stage] += ms;
                ticks[stage]++;
            }
            last[0] = now;
            if (phase[0] == 0) {
                if (tick < 3) return false;
                // 旁观玩家不留区块（群友那台机器上待命平台的区块在兵进旁观后卸掉了）：关掉这条游戏规则，覆盖「拆平台时区块不在」
                rule[0] = ctx.getLevel().getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPECTATORS_GENERATE_CHUNKS);
                ctx.getLevel().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPECTATORS_GENERATE_CHUNKS, false, server);
                // The GameTest arena itself has forced chunks in the local staging dimension.
                if (Staging.localSpectator()) forcedBefore.addAll(player.level().getForceLoadedChunks());
                ctx.assertTrue(Staging.platform(player) == null, "prepare staging");
                for (int i = 0; i < N; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(player), GtStaging.cell(player), 0,
                        i % 10 == 0 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER, player.getUUID(), true, 3), "stage");
                at[0] = tick;
                phase[0] = 1;
                return false;
            }
            List<String> held = NullArmy.units().entrySet().stream().filter(e -> LeaderArmy.nul().squadOf(e.getKey()) == 3
                    && BrainProbe.of(e.getValue()).legacy("command.held()", Boolean.class)).map(java.util.Map.Entry::getKey).sorted().toList();
            if (phase[0] == 1) {
                ctx.assertTrue(tick - at[0] < 900, "only " + held.size() + " of " + N + " staged after 900 ticks");
                if (held.size() < N) return false;
                long spectators = held.stream().filter(n -> server.getPlayerList().getPlayer(NullArmy.units().get(n).id).isSpectator()).count();
                if (Staging.SPECTATOR && spectators < N) return false;
                ctx.assertTrue(Staging.SPECTATOR || spectators == 0, "spectators with the switch off: " + spectators);
                if (ArmyFixtures.isValid(player.getMainHandItem())) player.getInventory().setItem(9, player.getMainHandItem().copy());
                player.setItemInHand(InteractionHand.MAIN_HAND, SpokeSupplies.rod());
                PearlRodPanel.openFromHand(player);
                var picker = (SquadPanel) player.containerMenu;
                picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, player);
                picker.clicked(PanelFixtures.squadCellIndex(picker, 3), 0, ClickType.PICKUP, player);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
                NullStrike.settings(player).deploy = StrikeSettings.Deploy.SURGE;
                player.setYRot(0);
                player.setXRot(55);
                ItemStack rod = player.getMainHandItem();
                PearlDeployment.use(player, rod);
                SoldierGameTests.log("PEARL-SPECTATOR staged=%d spectators=%d switch=%s stagingTicks=%d worstMs=%d avgMs=%.1f", held.size(), spectators, Staging.SPECTATOR,
                        tick - at[0], worst[0], sum[0] / (double) Math.max(1, ticks[0]));
                at[0] = tick;
                phase[0] = 2;
                return false;
            }
            if (phase[0] == 2) {
                ctx.assertTrue(tick - at[0] < 900, "pearls still in flight / sending after 900 ticks: inFlight=" + PearlDeployment.inFlight() + " held=" + held.size());
                if (PearlDeployment.inFlight() != 0 || DeploymentFixtures.sending() || !held.isEmpty()) return false;
                SoldierGameTests.log("PEARL-SPECTATOR landed after %d ticks worstMs=%d avgMs=%.1f", tick - at[0], worst[1], sum[1] / (double) Math.max(1, ticks[1]));
                at[0] = tick;
                phase[0] = 3;
                return false;
            }
            if (tick - at[0] < 300) return false;
            int here = 0, spectators = 0, alive = 0;
            for (BotUnit u : NullArmy.units().values()) {
                var p = server.getPlayerList().getPlayer(u.id);
                if (p == null) continue;
                if (p.isAlive()) alive++;
                if (p.level() == ctx.getLevel()) here++;
                if (p.isSpectator()) spectators++;
            }
            SoldierGameTests.log("PEARL-SPECTATOR after 300 ticks: alive=%d inTestWorld=%d spectators=%d worstMs=%d avgMs=%.1f", alive, here, spectators, worst[2],
                    sum[2] / (double) Math.max(1, ticks[2]));
            ctx.getLevel().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.SPECTATORS_GENERATE_CHUNKS, rule[0], server);
            ctx.assertTrue(!GtGates.built(), "the staging platform must be taken down once everyone has left");
            // 11-16 起拆平台后留远处平台那一片的预热票（图腾召回要随时能回平台），平台自己别处的强制加载必须放掉
            long left = GtStaging.world(player).getForceLoadedChunks().longStream()
                    .filter(c -> Staging.localSpectator() ? !forcedBefore.contains(c) : !GtGates.prewarmChunk(c)).count();
            ctx.assertTrue(left == 0, "the platform's forced chunks must be released (outside the prewarm area): " + left);
            ctx.assertTrue(worst[2] < 5000, "a server tick took " + worst[2] + " ms after deployment");
            ctx.assertTrue(spectators == 0, spectators + " soldiers are still in spectator mode after deployment");
            ctx.assertTrue(here >= N * 9 / 10, "only " + here + " of " + N + " arrived");
            return true;
        });
    }
}
