package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public class TotemHandoffGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_totem_handoff", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void actualPickupRestoresTeamMembershipAndEquipmentKeepsIt(GameTestHelper ctx) { handoff(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_custom_team", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void temporaryStorageAndCustomTeamsSurviveARealHandoff(GameTestHelper ctx) { handoff(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_offline", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void offlinePreviousHolderLeavesTheScoreboardAfterPersistedOwnershipReload(GameTestHelper ctx) { handoff(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:ac_totem_bot_policy", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void taggedSoldierCannotTakeLeadershipButAnExternalPlayerCan(GameTestHelper ctx) { handoff(ctx, 3); }

    private static void handoff(GameTestHelper ctx, int mode) {
        var before = new JsonObject(); Tokens.store(before);
        int[] stage = {0}, changed = {-1}; ItemEntity[] waiting = {null};
        boolean[] customCreated = {false};
        LeaderPanelGameTests.run(ctx, "gt_totem_a", (player, tick) -> {
            var server = ctx.getLevel().getServer(); var scoreboard = server.getScoreboard();
            Runnable cleanup = () -> {
                MessageLog.stop();
                if (waiting[0] != null && !waiting[0].isRemoved()) waiting[0].discard();
                CritFixGameTests.kill(ctx, "gt_totem_b");
                scoreboard.removePlayerFromTeam("gt_totem_a"); scoreboard.removePlayerFromTeam("gt_totem_b");
                if (customCreated[0] && scoreboard.getPlayerTeam("gt_totem_custom") != null) scoreboard.removePlayerTeam(scoreboard.getPlayerTeam("gt_totem_custom"));
                Tokens.load(before, BossSummons::ownsToken); WorldState.save(); LeaderNotify.clear();
            };
            try {
                if (tick == 0) CritFixGameTests.spawn(ctx, "gt_totem_b", new Vec3(13.5, 1, 10.5), 0);
                ServerPlayer next = server.getPlayerList().getPlayerByName("gt_totem_b");
                if (tick < 3 || stage[0] < 3 && (next == null || next.tickCount < 2)) return false;
                if (stage[0] == 0) {
                    ctx.assertTrue(player.getUUID().equals(NullArmy.leader()) && onNullTeam(player), "original holder must really be the NULL leader and team member");
                    MessageLog.track(player.getName().getString());
                    if (mode == 1) {
                        var custom = scoreboard.getPlayerTeam("gt_totem_custom");
                        if (custom == null) { custom = scoreboard.addPlayerTeam("gt_totem_custom"); customCreated[0] = true; }
                        scoreboard.addPlayerToTeam(player.getScoreboardName(), custom);
                        player.getEnderChestInventory().setItem(0, player.getMainHandItem().copy()); player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    } else if (mode == 3) {
                        // 带兵标记的假人捡不起信物（design/army_model.md §2.1 总则 5）：信物留在地上
                        next.addTag(NullArmy.FIGHTER_TAG);
                        waiting[0] = player.drop(token(player), false); waiting[0].setPickUpDelay(0); waiting[0].playerTouch(next);
                        ctx.assertTrue(!waiting[0].isRemoved() && !Tokens.carries(next, LeaderArmy.ROOT_KEYED), "a tagged mod soldier must not be able to pick the token up");
                        waiting[0].setPickUpDelay(200);
                    } else {
                        pickup(ctx, player, next);
                    }
                    stage[0] = 1; changed[0] = tick; return false;
                }
                if (tick < changed[0] + (mode == 1 && stage[0] == 1 ? 20 : 5)) return false;
                if (stage[0] == 1) {
                    if (mode == 1) {
                        ctx.assertTrue(NullArmy.leader() == null && "gt_totem_custom".equals(player.getTeam().getName()), "temporary ender storage must not remove a manual team");
                        player.setItemInHand(InteractionHand.MAIN_HAND, player.getEnderChestInventory().removeItemNoUpdate(0));
                    } else if (mode == 3) {
                        ctx.assertTrue(NullArmy.leader() == null && onNullTeam(player) && !waiting[0].isRemoved(), "a tagged mod soldier walking over the token must not cause a handoff");
                        next.removeTag(NullArmy.FIGHTER_TAG);
                        waiting[0].setPickUpDelay(0); waiting[0].playerTouch(next);
                        ctx.assertTrue(waiting[0].isRemoved() && Tokens.carries(next, LeaderArmy.ROOT_KEYED), "without the tag the same player picks it up");
                    } else {
                        ctx.assertTrue(next.getUUID().equals(NullArmy.leader()) && onNullTeam(next), "eligible external Carpet player must really become the leader");
                        ctx.assertTrue(player.getTeam() == null, "former holder must leave the automatic NULL team after another player takes over");
                        if (mode == 2) {
                            var token = token(next); waiting[0] = next.drop(token, false); waiting[0].setPickUpDelay(200);
                            CritFixGameTests.kill(ctx, next.getName().getString());
                            reload(ctx); stage[0] = 3; changed[0] = tick; return false;
                        }
                        reload(ctx);
                        pickup(ctx, next, player);
                    }
                    stage[0] = 2; changed[0] = tick; return false;
                }
                if (stage[0] == 2) {
                    if (mode == 1) {
                        ctx.assertTrue(player.getUUID().equals(NullArmy.leader()) && "gt_totem_custom".equals(player.getTeam().getName()), "taking one's own token back must preserve the manual team");
                        pickup(ctx, player, next); stage[0] = 4;
                    } else if (mode == 3) {
                        ctx.assertTrue(next.getUUID().equals(NullArmy.leader()) && player.getTeam() == null, "after removing the mod soldier tag the same external player may take over normally");
                        cleanup.run(); return true;
                    } else {
                        // 归属人一律在队里（design/army_model.md §5.2：取消「交出过信物的人要重新领首领 Kit 才回队」）；交出去的那位出队，开门 / 首领的补位入口不把他拉回来
                        ctx.assertTrue(player.getUUID().equals(NullArmy.leader()) && onNullTeam(player) && next.getTeam() == null,
                                "a former holder who takes the token back is the holder again and back on the team; the one who gave it up is out");
                        Tokens.ensureLeaderTeam(server, next, LeaderArmy.nul());
                        ctx.assertTrue(next.getTeam() == null, "control: the portal/leader team helper never enrols someone who is not the holder");
                        String result = ArmyKits.claim(player, Kits.spawnKit(server, "person:JamatoP.null_leader", player.getUUID()));
                        ctx.assertTrue(result == null && Tokens.carries(player, LeaderArmy.ROOT_KEYED)
                                && next.getTeam() == null, "equipment cannot transfer leadership or enrol the former holder");
                        stage[0] = 5;
                    }
                    changed[0] = tick; return false;
                }
                if (stage[0] == 3) {
                    if (tick < changed[0] + 20) return false;
                    ctx.assertTrue(NullArmy.leader() == null && scoreboard.getPlayersTeam("gt_totem_b") != null, "offline absence alone must not remove the previous member");
                    waiting[0].setPickUpDelay(0); waiting[0].playerTouch(player);
                    ctx.assertTrue(waiting[0].isRemoved() && Tokens.carries(player, LeaderArmy.ROOT_KEYED), "remaining player must actually collect the offline holder's item");
                    stage[0] = 6; changed[0] = tick; return false;
                }
                if (stage[0] == 4) {
                    ctx.assertTrue(next.getUUID().equals(NullArmy.leader()) && "gt_totem_custom".equals(player.getTeam().getName()), "real transfer must preserve the former holder's non-NULL manual team");
                    cleanup.run(); return true;
                }
                if (stage[0] == 5) {
                    ctx.assertTrue(onNullTeam(player) && player.getUUID().equals(NullArmy.leader()), "claiming the leader Kit while holding the token keeps the holder on the team");
                    ctx.assertTrue(MessageLog.MSGS.stream().allMatch(MessageLog.Msg::overlay) && MessageLog.MSGS.stream().anyMatch(m -> m.text().contains("NULL 队伍：已退出")), "handoff result must reach the action bar without duplicate chat: " + MessageLog.MSGS);
                    cleanup.run(); return true;
                }
                ctx.assertTrue(player.getUUID().equals(NullArmy.leader()) && scoreboard.getPlayersTeam("gt_totem_b") == null, "persisted last holder must be removed from the scoreboard even while offline");
                cleanup.run(); return true;
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    private static boolean onNullTeam(ServerPlayer player) {
        return player.getTeam() != null && ArmyTeams.TEAM.equals(player.getTeam().getName());
    }

    private static ItemStack token(ServerPlayer player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) if (ArmyFixtures.isValid(player.getInventory().getItem(slot))) return player.getInventory().removeItemNoUpdate(slot);
        throw new IllegalStateException("fixture holder must own a valid token");
    }

    private static void pickup(GameTestHelper ctx, ServerPlayer from, ServerPlayer to) {
        var dropped = from.drop(token(from), false); dropped.setPickUpDelay(0); dropped.playerTouch(to);
        ctx.assertTrue(dropped.isRemoved() && Tokens.carries(to, LeaderArmy.ROOT_KEYED), "the recipient must really pick up the dropped valid item");
    }

    private static void reload(GameTestHelper ctx) {
        try {
            var path = ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE);
            var saved = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(path)).getAsJsonObject();
            ctx.assertTrue(saved.has(Tokens.OWNERSHIP), "ownership must actually be written in the existing world document");
            Tokens.load(saved, BossSummons::ownsToken);
        } catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
}
