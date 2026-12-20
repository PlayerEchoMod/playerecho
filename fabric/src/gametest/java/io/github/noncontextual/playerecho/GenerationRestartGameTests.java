package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.GenerationCommit;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.UUID;

/** Two JVMs reuse one disposable world, including actual saved preferences and an unfinished submission. */
public class GenerationRestartGameTests {
    private static final String KEY = "generationRestartFixture", LEADER = "gt_gc_lead";

    @GameTest(environment = "fakesoldiers-gametest:ac_generation_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void prepare(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, LEADER, new Vec3(10.5, 1, 10.5), 0);
        int[] phase = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 2) return;
            var server = ctx.getLevel().getServer();
            var leader = server.getPlayerList().getPlayerByName(LEADER);
            if (leader == null || leader.tickCount < 3) return;
            var settings = NullStrike.settings(leader);
            var root = WorldState.root();
            if (phase[0] == 0) {
                leader.getInventory().clearContent();
                leader.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul()));
                var army = LeaderArmy.nul();
                army.idlefill = false;
                var template = new SquadTemplates.Template("重启", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2)));
                ctx.assertTrue(SquadTemplates.put(leader.getUUID(), "null", template) == null, "persistable custom template fixture");
                army.squads[1].template = new Squad.Binding(leader.getUUID(), template);
                settings.clearGeneration();
                settings.transport = StrikeSettings.Transport.GATE;
                settings.deploy = StrikeSettings.Deploy.BATCH; settings.deployWave = 3; settings.deployGap = 20;
                settings.switchTransport(StrikeSettings.Transport.PEARL);
                settings.deploy = StrikeSettings.Deploy.SURGE; settings.deployWave = 4; settings.deployGap = 30;
                settings.setCount(TroopFixture.SOLDIER.bot, 1);
                NullStrike.saveSettings(leader);
                root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(leader.getStringUUID()).addProperty("futureInputFlag", true);
                root.addProperty("futureGenerationFixture", "keep");
                String result = GenerationDraft.stage(leader);
                ctx.assertTrue(result.startsWith("已生成 1 名") && settings.count(TroopFixture.SOLDIER.bot) == 1, "prepare actual successful generation keeps its setup: " + result);
                phase[0] = 1; return;
            }
            if (NullArmy.units().size() != 1 || ArmyFixtures.pending() != 0) return;
            GenerationDraft.prepare(leader, LeaderArmy.nul(), NullStrike.settings(leader), 1);
            NullStrike.saveSettings(leader);
            ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 1 && settings.fillScope == 1, "prepare a real unexecuted shortage draft");
            UUID unusedOwner = UUID.randomUUID();
            StrikeStore.write(root, unusedOwner, ContentRegistry.NULL, settings);
            root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(unusedOwner.toString()).addProperty("futureInputFlag", true);
            String target = settings.fillTargets.get(1);
            // An interrupted submission leaves the input consumed on disk (cleared before the operation runs).
            settings.clearGeneration(); NullStrike.saveSettings(leader);
            var record = root.getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(leader.getStringUUID());
            ctx.assertTrue(record.get("state").getAsString().equals("complete") && record.getAsJsonArray("members").size() == 1, "accepted exact generation must be recorded");
            // Persist the unfinished-completion state. The separate write-failure test proves this state can reach disk.
            record.addProperty("state", "submitted");
            root.getAsJsonObject(GenerationCommit.KEY).addProperty("badForeignRow", 42);
            JsonObject fixture = new JsonObject();
            fixture.addProperty("jvmStarted", ManagementFactory.getRuntimeMXBean().getStartTime());
            fixture.addProperty("owner", leader.getStringUUID()); fixture.addProperty("unusedOwner", unusedOwner.toString());
            fixture.addProperty("submission", record.get("id").getAsString()); fixture.addProperty("fillTarget", target);
            fixture.addProperty("squadIdentity", LeaderArmy.nul().squads[1].identity);
            root.add(KEY, fixture);
            ctx.assertTrue(WorldState.save(), "flush unfinished commit and preference fixture");
            var level = ctx.getLevel();
            var standby = GtStaging.world(leader);
            level.save(null, true, false);
            if (standby != level) standby.save(null, true, false);
            phase[0] = 2; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_generation_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void verify(GameTestHelper ctx) {
        var root = WorldState.root();
        ctx.assertTrue(root.get(KEY) instanceof JsonObject, "same prepared world required");
        var fixture = root.getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvmStarted").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "a different JVM must load the saved world");
        UUID owner = UUID.fromString(fixture.get("owner").getAsString());
        var record = root.getAsJsonObject(GenerationCommit.KEY).getAsJsonObject(owner.toString());
        ctx.assertTrue(record.get("state").getAsString().equals("interrupted") && record.get("id").getAsString().equals(fixture.get("submission").getAsString())
                && StrikeStore.fromJson(record.get("draft")).count(TroopFixture.SOLDIER.bot) == 1 && record.getAsJsonArray("members").size() == 1,
                "recovery must retain the submission identity/audit without restoring consumed input");
        ctx.assertTrue(NullArmy.count() == 0 && ArmyFixtures.pending() == 0, "startup must not replay spawn requests or manufacture missing soldiers");
        ctx.assertTrue(root.get("futureGenerationFixture").getAsString().equals("keep")
                && root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(owner.toString()).get("futureInputFlag").getAsBoolean()
                && root.getAsJsonObject(GenerationCommit.KEY).get("badForeignRow").getAsInt() == 42, "unknown data and malformed unrelated row survive restart");
        var unused = StrikeStore.read(root, UUID.fromString(fixture.get("unusedOwner").getAsString()), ContentRegistry.NULL);
        ctx.assertTrue(unused.count(TroopFixture.SOLDIER.bot) == 1 && unused.fillScope == 1 && fixture.get("fillTarget").getAsString().equals(unused.fillTargets.get(1)), "unconfirmed shortage draft must retain exact quantities and target identity privately");
        var squad = LeaderArmy.nul().squads[1];
        ctx.assertTrue(squad.template != null && squad.template.tpl().count(io.github.noncontextual.playerecho.army.TroopFixture.SOLDIER.bot) == 2 && SquadTemplates.find(owner, "null", "重启") != null && fixture.get("squadIdentity").getAsString().equals(squad.identity), "template and stable squad identity must remain");
        CritFixGameTests.floor(ctx);
        var server = ctx.getLevel().getServer();
        Vec3 at = ctx.absoluteVec(new Vec3(10.5, 1, 10.5));
        GtBots.spawn(ctx.getLevel().getServer(), LEADER, owner, at, 0, 0, ctx.getLevel().dimension().identifier());
        int[] start = {-1};
        boolean[] finished = {false};
        ctx.failIfEver(() -> {
            if (finished[0]) return;
            var player = server.getPlayerList().getPlayerByName(LEADER);
            if (player == null || player.tickCount < 3) return;
            if (start[0] < 0) {
                var settings = NullStrike.settings(player);
                ctx.assertTrue(settings.count(TroopFixture.SOLDIER.bot) == 0 && settings.fillScope == -1 && settings.transport == StrikeSettings.Transport.PEARL
                        && settings.deploy == StrikeSettings.Deploy.SURGE && settings.deployWave == 4 && settings.deployGap == 30,
                        "returning owner must receive consumed input and remembered pearl settings");
                ctx.assertTrue(GenerationDraft.stage(player).contains("先设置") && NullArmy.count() == 0, "confirming after restart must not reuse consumed quantities");
                // 出兵页是设置 + 确认页（panel_rules 守则 3）：方式切换改的是草稿（草稿同样按方式换回各自记住的节奏）；投送方式三档，右键 = 上一个（守则 2）
                StrikePanel.openFeature(player, StrikePanel.View.DEPLOYMENT);
                var draft = StrikeDrafts.draftSettings(player);
                int transport = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT);
                player.containerMenu.clicked(transport, 1, ClickType.PICKUP, player);
                ctx.assertTrue(draft.transport == StrikeSettings.Transport.GATE && draft.deploy == StrikeSettings.Deploy.BATCH && draft.deployWave == 3 && draft.deployGap == 20, "mode switch after restart must restore independent gate settings");
                ctx.assertTrue(settings.transport == StrikeSettings.Transport.PEARL, "the real transport stays until 确认");
                player.containerMenu.clicked(transport, 0, ClickType.PICKUP, player);
                ctx.assertTrue(draft.transport == StrikeSettings.Transport.PEARL && draft.deploy == StrikeSettings.Deploy.SURGE && draft.deployWave == 4 && draft.deployGap == 30, "switching back must restore independent pearl settings");
                start[0] = server.getTickCount(); return;
            }
            if (server.getTickCount() - start[0] < 80) return;
            ctx.assertTrue(NullArmy.count() == 0 && ArmyFixtures.pending() == 0, "no delayed restart replay");
            player.closeContainer(); player.getInventory().clearContent(); CritFixGameTests.kill(ctx, LEADER);
            root.remove(KEY); ctx.assertTrue(WorldState.save(), "save verified fixture cleanup");
            finished[0] = true; ctx.succeed();
        });
    }
}
