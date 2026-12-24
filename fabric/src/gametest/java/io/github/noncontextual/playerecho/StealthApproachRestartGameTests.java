package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Set;

/** Prepare and verify must run in separate JVMs with the same isolated gameTest world. */
public class StealthApproachRestartGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void prepareDuringNativeApproach(GameTestHelper ctx) { prepare(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_follow_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void prepareCompletedFollow(GameTestHelper ctx) { prepare(ctx, true); }

    private static void prepare(GameTestHelper ctx, boolean completedFollow) {
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, "gt_sr_owner", new Vec3(10.5, 1, 10.5), 0);
        CritFixGameTests.spawn(ctx, "gt_sr_target", new Vec3(10.5, 1, 5.5), 0);
        int[] phase = {0}; Vec3[] landing = {null};
        JsonObject fixture = new JsonObject();
        @SuppressWarnings("unchecked") List<ItemStack>[] original = new List[]{null};
        ctx.failIfEver(() -> {
            if (phase[0] == 3) return;
            var server = ctx.getLevel().getServer();
            var owner = server.getPlayerList().getPlayerByName("gt_sr_owner");
            var target = server.getPlayerList().getPlayerByName("gt_sr_target");
            if (owner == null || target == null || owner.tickCount < 3 || target.tickCount < 3) return;
            if (phase[0] == 0) {
                owner.getInventory().clearContent(); owner.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul()));
                LeaderArmy.nul().idlefill = false;
                ctx.assertTrue(Staging.platform(owner) == null && GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0, TroopFixture.SOLDIER, owner.getUUID(), true, 4), "prepare actual staged life");
                phase[0] = 1; return;
            }
            var row = NullArmy.units().entrySet().stream().filter(e -> owner.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if (row == null) return;
            var bot = server.getPlayerList().getPlayer(row.getValue().id);
            if (phase[0] == 1) {
                original[0] = Kits.snapshotAll(bot);
                if (completedFollow) {
                    // 比对下令当时的编队序号。重启后空队的当前命令可能已经变化。
                    fixture.addProperty("orderSeq", LeaderArmy.nul().squads[4].seq);
                    fixture.addProperty("life", row.getValue().incarnation);
                    fixture.addProperty("owner", owner.getStringUUID());
                    fixture.addProperty("targetPlayer", target.getStringUUID());
                }
                var prefs = HornControl.preferences(owner);
                prefs.addProperty("targetKind", "player"); prefs.addProperty("targetPlayer", target.getStringUUID());
                ctx.assertTrue(StealthDeployment.prepareBatch(owner, ContentRegistry.NULL, Set.of(4)).startsWith("已分配")
                        && StealthDeployment.start(owner, ContentRegistry.NULL).startsWith("已开始"), "commit approach with native escrow");
                phase[0] = 2; return;
            }
            if (GtStaging.standing(bot)) return;
            if (landing[0] == null) { landing[0] = bot.position(); return; }
            if (bot.position().distanceToSqr(landing[0]) < 1) return;
            if (completedFollow && EquipmentEscrow.held(bot)) {
                StealthTestClicks.reveal(owner); return;
            }
            ctx.assertTrue(completedFollow ? StealthDeployment.following(bot, row.getValue()) == target
                    : EquipmentEscrow.held(bot) && BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class), "save exact requested phase");
            fixture.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getStartTime());
            fixture.addProperty("name", bot.getName().getString()); fixture.addProperty("uuid", bot.getStringUUID());
            String batch = completedFollow ? WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).entrySet().stream()
                    .filter(e -> e.getValue().isJsonObject() && PearlRecord.text(e.getValue().getAsJsonObject(), "owner").equals(owner.getStringUUID())
                            && PearlRecord.text(e.getValue().getAsJsonObject(), "state").equals("complete"))
                    .map(java.util.Map.Entry::getKey).findFirst().orElseThrow() : EquipmentEscrow.data(bot).task();
            fixture.addProperty("batch", batch);
            fixture.add("before", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(Kits.ops(server), original[0]).getOrThrow());
            if (!completedFollow) fixture.add("gear", EquipmentEscrow.Data.CODEC.encodeStart(Kits.ops(server), EquipmentEscrow.data(bot)).getOrThrow());
            WorldState.root().add("stealthRestartFixture", fixture);
            ctx.assertTrue(WorldState.save(), "save same original restart fixture schema");
            server.getPlayerList().saveAll();
            phase[0] = 3; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_approach_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void verifyNativeRecoveryWithoutReplayingApproach(GameTestHelper ctx) {
        // Includes a new-JVM assertion, corrupt audit, all 41 native slots, idempotence and no ghost unit/protection.
        new StealthRestartGameTests().verify(ctx);
    }
    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_follow_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 80)
    public void verifyCompletedFollowJournalSurvivesWithoutGhostUnit(GameTestHelper ctx) {
        var fixture = WorldState.root().getAsJsonObject("stealthRestartFixture");
        ctx.assertTrue(fixture != null && fixture.get("jvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "new JVM and preserved world required");
        var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(fixture.get("batch").getAsString());
        var member = PearlRecord.members(batch).getFirst();
        int squad = member.get("orderSquad").getAsInt();
        ctx.assertTrue(PearlRecord.text(batch, "state").equals("complete") && PearlRecord.done(member)
                && member.get("follow").getAsBoolean() && PearlRecord.text(member, "life").equals(fixture.get("life").getAsString())
                && PearlRecord.text(batch, "owner").equals(fixture.get("owner").getAsString())
                && PearlRecord.text(batch, "targetPlayer").equals(fixture.get("targetPlayer").getAsString())
                && squad == 4 && member.get("orderSeq").getAsInt() == fixture.get("orderSeq").getAsInt(),
                "completed follow keeps its original life, owner, target, squad and issued command baseline in the original journal");
        ctx.assertTrue(!DeploymentReservations.reserved(PearlRecord.text(member, "name"))
                && NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0 && !DeploymentFixtures.active(),
                "persisted command reserves no deployment slot and must not manufacture a unit or replay transport");
        SoldierGameTests.log("AC-STEALTH-FOLLOW-RESTART: original completed journal/issued seq preserved, no reservation/ghost/replay; ordinary unit auto-reattach is outside current lifecycle");
        ctx.succeed();
    }

}
