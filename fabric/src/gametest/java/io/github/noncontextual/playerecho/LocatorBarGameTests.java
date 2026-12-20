package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.PerfNoTrack;
import io.github.noncontextual.playerecho.gtmixin.WaypointTrackersAccessor;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import java.util.Locale;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** perf_1106 P3b 补漏（作者 11-07：重新认领 NULL 图腾、出兵后真人定位栏出现兵）：队伍变动走公开的 refreshTracking(来源)，兵不能因此成为来源 */
public class LocatorBarGameTests {
    private static final String RX = "gt_wp_rx";

    /**
     * AC-NULL-LOCATOR-2：接收者替身 = 普通 Carpet 假人（未经 BotProfiles 登记，不是本 mod 的兵，和真人一样进 players）。
     * 对照：Tx 开关临时关掉时 refreshTracking(兵) 确实给替身建出 tracker（夹具能复现作者看到的现象）。
     * 开关开着：残留 tracker 在兵入队时清掉；兵离队、入新队、队伍改设置后兵的列都是空的、不在 waypoints；
     * 残留 tracker 也在替身自己 updatePlayerPos 时清掉（三参 refreshTracking 重载）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_null_locator_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_null_locator_2_team_change(GameTestHelper ctx) {
        reset(ctx, 11071);
        MinecraftServer server = ctx.getLevel().getServer();
        kill(server);
        Vec3 at = ctx.absoluteVec(new Vec3(20.5, 1, 20.5));
        GtBots.spawn(server, RX, at, 0, 0, ctx.getLevel().dimension().identifier());
        spawn(ctx, new Vec3(12.5, 1, 12.5), 0f, TroopFixture.SOLDIER, null);
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            ServerPlayer rx = server.getPlayerList().getPlayerByName(RX), bot = unit(ctx);
            if (rx == null || bot == null || rx.tickCount < 3 || bot.tickCount < 3) {
                if (ctx.getTick() > 300) throw error(ctx, "AC-NULL-LOCATOR-2 setup: receiver %s soldier %s", rx, bot);
                return;
            }
            done[0] = true;
            ServerWaypointManager handler = ctx.getLevel().getWaypointManager();
            var trackers = ((WaypointTrackersAccessor) handler).fakesoldiers$trackers();
            ctx.assertTrue(PerfNoTrack.skipWaypointSource(bot) && !PerfNoTrack.skipWaypointReceiver(rx) && !PerfNoTrack.skipWaypointSource(rx),
                    "AC-NULL-LOCATOR-2 setup: soldier must be ours, the receiver stand-in must not");
            ctx.assertTrue(handler.transmitters().contains(rx), "AC-NULL-LOCATOR-2 setup: the receiver stand-in is registered like a real player");
            String step = "after spawn";
            assertNotSource(ctx, handler, trackers, bot, step);

            boolean oldTx = PerfNoTrack.noWaypointTx;
            try {
                PerfNoTrack.noWaypointTx = false;
                handler.remakeConnections(bot);
            } finally {
                PerfNoTrack.noWaypointTx = oldTx;
            }
            ctx.assertTrue(trackers.contains(rx, bot), "AC-NULL-LOCATOR-2 control: with the Tx switch off refreshTracking(soldier) must give the receiver a tracker");

            ServerScoreboard board = server.getScoreboard();
            String name = bot.getScoreboardName();
            PlayerTeam before = board.getPlayersTeam(name);
            String tag = UUID.randomUUID().toString().substring(0, 6);
            PlayerTeam a = board.addPlayerTeam("gt_wpa_" + tag), b = board.addPlayerTeam("gt_wpb_" + tag);
            try {
                board.addPlayerToTeam(name, a);
                assertNotSource(ctx, handler, trackers, bot, step = "stale tracker, then join team");
                board.removePlayerFromTeam(name, a);
                assertNotSource(ctx, handler, trackers, bot, step = "leave team");
                board.addPlayerToTeam(name, b);
                assertNotSource(ctx, handler, trackers, bot, step = "join another team");
                b.setColor(ChatFormatting.RED);
                assertNotSource(ctx, handler, trackers, bot, step = "team setting change");
                board.addPlayerToTeam(rx.getScoreboardName(), b);
                assertNotSource(ctx, handler, trackers, bot, step = "receiver joins the soldier's team");

                try {
                    PerfNoTrack.noWaypointTx = false;
                    handler.remakeConnections(bot);
                } finally {
                    PerfNoTrack.noWaypointTx = oldTx;
                }
                ctx.assertTrue(trackers.contains(rx, bot), "AC-NULL-LOCATOR-2 control 2: stale tracker re-created");
                handler.updatePlayer(rx);
                assertNotSource(ctx, handler, trackers, bot, step = "stale tracker, then receiver moves");
            } finally {
                for (String holder : new String[]{name, rx.getScoreboardName()}) {
                    PlayerTeam t = board.getPlayersTeam(holder);
                    if (t == a || t == b) board.removePlayerFromTeam(holder, t);
                }
                if (before != null) board.addPlayerToTeam(name, before);
                board.removePlayerTeam(a);
                board.removePlayerTeam(b);
            }
            log("AC-NULL-LOCATOR-2: soldier never a waypoint source after team join / leave / rejoin / team change / receiver join; stale trackers removed on refresh and on receiver move");
            kill(server);
            finish(ctx);
        });
    }

    private static void assertNotSource(GameTestHelper ctx, ServerWaypointManager handler,
                                        com.google.common.collect.Table<ServerPlayer, net.minecraft.world.waypoints.WaypointTransmitter, ?> trackers,
                                        ServerPlayer bot, String step) {
        ctx.assertTrue(!handler.transmitters().contains(bot) && !trackers.containsColumn(bot),
                "AC-NULL-LOCATOR-2 " + step + ": soldier is a waypoint source (in waypoints " + handler.transmitters().contains(bot)
                        + ", receivers " + trackers.column(bot).keySet() + ")");
        ctx.assertTrue(!trackers.containsRow(bot), "AC-NULL-LOCATOR-2 " + step + ": soldier is a waypoint receiver");
    }

    private static void kill(MinecraftServer server) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(RX);
        if (p != null) GtBots.kill(server, RX);
    }
}
