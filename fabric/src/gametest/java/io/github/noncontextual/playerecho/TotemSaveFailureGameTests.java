package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public class TotemSaveFailureGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_totem_write_retry", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void nativeHandoffAndTokenClaimRecoverAfterWritesBecomeAvailable(GameTestHelper ctx) {
        var before = new JsonObject(); Tokens.store(before);
        Runnable[] restoreWrites = {null}; int[] stage = {0}, at = {-1};
        LeaderPanelGameTests.run(ctx, "gt_token_write_a", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            Runnable cleanup = () -> {
                if (restoreWrites[0] != null) { restoreWrites[0].run(); restoreWrites[0] = null; }
                CritFixGameTests.kill(ctx, "gt_token_write_b");
                server.getScoreboard().removePlayerFromTeam("gt_token_write_a"); server.getScoreboard().removePlayerFromTeam("gt_token_write_b");
                Tokens.load(before, BossSummons::ownsToken); WorldState.save(); LeaderNotify.clear();
            };
            try {
                if (tick == 0) CritFixGameTests.spawn(ctx, "gt_token_write_b", new Vec3(13.5, 1, 10.5), 0);
                ServerPlayer next = server.getPlayerList().getPlayerByName("gt_token_write_b");
                if (tick < 3 || next == null || next.tickCount < 2) return false;
                if (stage[0] == 0) {
                    ctx.assertTrue(read(ctx).getAsJsonObject(Tokens.OWNERSHIP).get("holder").getAsString().equals(player.getStringUUID()), "original holder must already be on disk");
                    restoreWrites[0] = LeaderPanelGameTests.blockWorldWrites(ctx);
                    var dropped = player.drop(player.getInventory().removeItemNoUpdate(player.getInventory().getSelectedSlot()), false);
                    dropped.setPickUpDelay(0); dropped.playerTouch(next);
                    ctx.assertTrue(dropped.isRemoved() && Tokens.carries(next, LeaderArmy.ROOT_KEYED), "native dropped-item pickup fixture");
                    stage[0] = 1; at[0] = tick; return false;
                }
                if (tick < at[0] + (stage[0] == 1 ? 35 : 5)) return false;
                if (stage[0] == 1) {
                    ctx.assertTrue(next.getUUID().equals(NullArmy.leader()) && player.getTeam() == null, "real handoff must work during a disk failure");
                    restoreWrites[0].run(); restoreWrites[0] = null;
                    ctx.assertTrue(read(ctx).getAsJsonObject(Tokens.OWNERSHIP).get("holder").getAsString().equals(player.getStringUUID()), "failed writes must really leave the earlier document on disk");
                    stage[0] = 2; at[0] = tick; return false;
                }
                if (stage[0] == 2) {
                    if (tick < at[0] + 50) return false;
                    ctx.assertTrue(read(ctx).getAsJsonObject(Tokens.OWNERSHIP).get("holder").getAsString().equals(next.getStringUUID()), "a failed handoff write must be retried without another handoff or unrelated save");
                    restoreWrites[0] = LeaderPanelGameTests.blockWorldWrites(ctx);
                    // A token in the other player's ender chest is no longer carried. The former holder may claim it again.
                    for (int i = 0; i < next.getInventory().getContainerSize(); i++) if (ArmyFixtures.isValid(next.getInventory().getItem(i)))
                        next.getEnderChestInventory().setItem(0, next.getInventory().removeItemNoUpdate(i));
                    var claim = Tokens.claim(player, LeaderArmy.nul(), false, false);
                    ctx.assertTrue(claim.done() && claim.branch() == Tokens.Branch.TAKEOVER,
                            "the stored token permits an explicit takeover: " + claim.line());
                    player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, claim.token());
                    stage[0] = 3; at[0] = tick; return false;
                }
                if (stage[0] == 3) {
                    ctx.assertTrue(player.getUUID().equals(NullArmy.leader()) && player.getTeam() != null, "explicit token claim must restore the live team even when disk writes fail");
                    restoreWrites[0].run(); restoreWrites[0] = null; stage[0] = 4; at[0] = tick; return false;
                }
                if (stage[0] == 4) {
                    if (tick < at[0] + 50) return false;
                    var saved = read(ctx); var ownership = saved.getAsJsonObject(Tokens.OWNERSHIP);
                    ctx.assertTrue(ownership.get("holder").getAsString().equals(player.getStringUUID()), "retry must persist the latest holder, not the first failed snapshot");
                    Tokens.load(saved, BossSummons::ownsToken);
                    server.getScoreboard().removePlayerFromTeam(player.getScoreboardName()); Tokens.ensureLeaderTeam(server, player, LeaderArmy.nul());
                    ctx.assertTrue(player.getTeam() != null, "the token-unlocked membership must remain unlocked after reading the recovered document");
                    Tokens.ensureLeaderTeam(server, next, LeaderArmy.nul());
                    ctx.assertTrue(next.getTeam() == null && !Tokens.carries(next, LeaderArmy.ROOT_KEYED), "former holder restriction and token invalidation must both survive the recovered save");
                    ctx.assertTrue(ArmyFixtures.isValid(player.getOffhandItem()), "native lethal hit must consume the actual NULL token in the offhand");
                    restoreWrites[0] = LeaderPanelGameTests.blockWorldWrites(ctx);
                    int used = player.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.TOTEM_OF_UNDYING));
                    player.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().generic(), 1000f);
                    ctx.assertTrue(player.isAlive() && !Tokens.carries(player, LeaderArmy.ROOT_KEYED) && player.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)) > used,
                            "original vanilla totem pop and survival must actually occur");
                    stage[0] = 5; at[0] = tick; return false;
                }
                if (stage[0] == 5) {
                    restoreWrites[0].run(); restoreWrites[0] = null;
                    ctx.assertTrue(read(ctx).has("totemId"), "failed consumption save must leave the prior token ID on disk until a retry");
                    stage[0] = 6; at[0] = tick; return false;
                }
                if (tick < at[0] + 50) return false;
                ctx.assertTrue(!read(ctx).has("totemId"), "a consumed NULL token must not become valid again because its first save failed");
                cleanup.run(); return true;
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    private static JsonObject read(GameTestHelper ctx) {
        try {
            return com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(ctx.getLevel().getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve(WorldState.FILE))).getAsJsonObject();
        } catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }
}
