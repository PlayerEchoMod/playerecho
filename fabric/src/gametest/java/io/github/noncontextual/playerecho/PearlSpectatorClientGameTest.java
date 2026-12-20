package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;

/**
 * 真实客户端下的复现（群 11-14「召唤 NULL、珍珠投送以后游戏未响应」）：单人世界里在末地待命平台生成 N 名兵、等它们进旁观模式、整队珍珠投送，
 * 之后 400 个客户端 tick 逐 tick 量墙钟时间。客户端卡死 = waitTicks 超时或某一 tick 极长。-Dplayerecho.gtPearlN 人数，-Dplayerecho.gtPearlSpectator=false 关旁观对照
 */
public final class PearlSpectatorClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        int n = Integer.getInteger("playerecho.gtPearlN", 80);
        boolean spectator = !"false".equals(System.getProperty("playerecho.gtPearlSpectator"));
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                Staging.SPECTATOR = spectator;
                var player = s.getPlayerList().getPlayers().getFirst();
                player.getInventory().clearContent();
                player.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(s, LeaderArmy.nul()));
                NullStrike.settings(player).clearGeneration();
            });
            context.waitTicks(20);
            String no = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                String problem = Staging.platform(player);
                if (problem != null) return problem;
                for (int i = 0; i < n; i++)
                    if (!BotSpawning.spawn(s.createCommandSourceStack().withSuppressedOutput(), GtStaging.world(player), GtStaging.cell(player), 0,
                            (i % 10 == 0 ? TroopFixture.COMMANDER : TroopFixture.SOLDIER).bot, player.getUUID(), null, true, 3)) return "spawn " + i + " refused";
                return null;
            });
            if (no != null) throw new AssertionError("staging failed: " + no);
            long worst = measure(context, n + 80, "staging");
            int[] counts = server.computeOnServer(s -> {
                int held = 0, spec = 0;
                for (BotUnit u : NullArmy.units().values()) {
                    var p = s.getPlayerList().getPlayer(u.id);
                    if (p == null) continue;
                    if (u.command.held()) held++;
                    if (p.isSpectator()) spec++;
                }
                return new int[]{held, spec};
            });
            System.out.println("[PEARL-CLIENT] staged held=" + counts[0] + " spectators=" + counts[1] + " switch=" + spectator + " worstClientTickMs=" + worst);
            if (counts[0] < n || spectator && counts[1] < n) throw new AssertionError("staging incomplete: held " + counts[0] + ", spectators " + counts[1] + " of " + n);
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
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
                PearlDeployment.use(player, player.getMainHandItem());
            });
            worst = measure(context, 400, "deploy");
            int[] after = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                int here = 0, spec = 0, alive = 0;
                for (BotUnit u : NullArmy.units().values()) {
                    var p = s.getPlayerList().getPlayer(u.id);
                    if (p == null) continue;
                    if (p.isAlive()) alive++;
                    if (p.level() == player.level()) here++;
                    if (p.isSpectator()) spec++;
                }
                return new int[]{alive, here, spec, PearlDeployment.inFlight()};
            });
            System.out.println("[PEARL-CLIENT] after 400 client ticks: alive=" + after[0] + " withLeader=" + after[1] + " spectators=" + after[2] + " inFlight=" + after[3]
                    + " worstClientTickMs=" + worst);
            if (after[2] != 0) throw new AssertionError(after[2] + " soldiers still spectators after deployment");
        }
    }

    /** 逐 tick 等 ticks 个客户端 tick，返回最长的一 tick（毫秒）；每 100 tick 打一行 */
    private static long measure(ClientGameTestContext context, int ticks, String label) {
        long worst = 0, sum = 0, last = System.nanoTime();
        for (int i = 1; i <= ticks; i++) {
            context.waitTicks(1);
            long now = System.nanoTime(), ms = (now - last) / 1_000_000;
            last = now;
            worst = Math.max(worst, ms);
            sum += ms;
            if (i % 100 == 0) System.out.println("[PEARL-CLIENT] " + label + " tick " + i + " worstMs=" + worst + " avgMs=" + sum / i);
        }
        return worst;
    }
}
