package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.WorldState;

import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.UUID;

/** Two distinct JVMs keep the same isolated world; no missing fake player is recreated from saved counts. */
public class PearlRestartGameTests {
    private static final String KEY = "pearlRecoveryRestartFixture", LEADER = "gt_pr_lead";

    private static void bind(GameTestHelper ctx, ServerPlayer player, int slot, int squad) {
        player.getEnderChestInventory().setItem(slot, new ItemStack(Items.FISHING_ROD));
        PearlRodPanel.openRods(player);
        int choice = -1;
        for (int i = 0; i < 45; i++) {
            ItemStack item = player.containerMenu.getSlot(i).getItem();
            var lore = LoreAsserts.raw(item);
            if (item.is(Items.FISHING_ROD) && lore != null && lore.lines().stream().anyMatch(line -> line.getString().contains("末影箱第" + (slot + 1) + "格"))) choice = i;
        }
        ctx.assertTrue(choice >= 0, "rod choice must identify its ender slot");
        player.containerMenu.clicked(choice, 0, ClickType.PICKUP, player);
        var picker = (SquadPanel) player.containerMenu;
        picker.clicked(PanelFixtures.squadCellIndex(picker, squad), 0, ClickType.PICKUP, player);
        picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, player);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void prepare(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, LEADER, new Vec3(10.5, 1, 10.5), 0);
        int[] stage = {0};
        ctx.failIfEver(() -> {
            if (stage[0] == 3) return;
            var server = ctx.getLevel().getServer();
            ServerPlayer leader = server.getPlayerList().getPlayerByName(LEADER);
            if (leader == null || leader.tickCount < 2) return;
            if (stage[0] == 2) {
                JsonObject fixture = WorldState.root().getAsJsonObject(KEY);
                if (server.getTickCount() - fixture.get("issuedAt").getAsInt() < 20) return;
                var sending = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(fixture.get("sending").getAsString());
                ctx.assertTrue(sending.get("cursor").getAsInt() == 2 && sending.get("state").getAsString().equals("consumed"), "token removal must not reissue the single wave");
                ctx.assertTrue(WorldState.save(), "persist completed snapshot"); ctx.getLevel().save(null, true, false); if (!Staging.localSpectator()) GtStaging.world(leader).save(null, true, false);
                stage[0] = 3;
                SoldierGameTests.log("AC-PEARL-RESTART prepare: single wave, cursor=2, no reissue after 20 ticks without token; unused bound rod and malformed records saved");
                ctx.succeed(); return;
            }
            if (stage[0] == 0) {
                leader.getInventory().clearContent(); leader.getEnderChestInventory().clearContent();
                leader.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul()));
                LeaderArmy.nul().idlefill = false;
                ctx.assertTrue(Staging.platform(leader) == null, "prepare staging");
                for (int i = 0; i < 3; i++) ctx.assertTrue(GtFixtures.troop(GtStaging.world(leader), GtStaging.cell(leader), 0, TroopFixture.SOLDIER, leader.getUUID(), true, i == 2 ? 4 : 3), "stage restart roster");
                stage[0] = 1; return;
            }
            if (NullArmy.units().size() != 3) return;
            bind(ctx, leader, 0, 3); bind(ctx, leader, 1, 4);
            ItemStack spent = leader.getEnderChestInventory().getItem(0), copied = spent.copy();
            JsonObject fixture = new JsonObject();
            fixture.addProperty("jvmStarted", ManagementFactory.getRuntimeMXBean().getStartTime());
            fixture.addProperty("sending", DeploymentRod.binding(spent));
            fixture.addProperty("unused", DeploymentRod.binding(leader.getEnderChestInventory().getItem(1)));
            fixture.add("spentRod", ItemStack.CODEC.encodeStart(Kits.ops(server), copied).getOrThrow());
            fixture.add("unusedRod", ItemStack.CODEC.encodeStart(Kits.ops(server), leader.getEnderChestInventory().getItem(1)).getOrThrow());
            leader.closeContainer(); leader.getInventory().setItem(9, leader.getMainHandItem().copy());
            leader.getEnderChestInventory().setItem(0, ItemStack.EMPTY); leader.setItemInHand(InteractionHand.MAIN_HAND, spent);
            // 故意配置分批，让用例同时检查珍珠投送始终为单波。
            var settings = NullStrike.settings(leader); settings.deploy = StrikeSettings.Deploy.BATCH; settings.deployWave = 1; settings.deployGap = 5;
            leader.setYRot(0); leader.setXRot(55); PearlDeployment.use(leader, spent);
            ctx.assertTrue(spent.isEmpty() && PearlDeployment.inFlight() == 2, "single wave must launch both, active=" + PearlDeployment.inFlight());
            var ledger = WorldState.root().getAsJsonObject("pearlDeployment");
            JsonObject sending = ledger.getAsJsonObject(fixture.get("sending").getAsString());
            ctx.assertTrue(sending.get("cursor").getAsInt() == 2 && sending.get("state").getAsString().equals("consumed"), "single wave must persist its completed cursor");
            JsonObject issued = PearlRecord.members(sending).stream().filter(member -> member.has("pearl")).findFirst().orElseThrow();
            fixture.addProperty("oldName", issued.get("name").getAsString());
            fixture.addProperty("oldUuid", NullArmy.units().get(issued.get("name").getAsString()).id.toString());
            fixture.addProperty("oldLife", issued.get("life").getAsString()); fixture.addProperty("oldPearl", issued.get("pearl").getAsString());
            ledger.addProperty("badPrimitive", 42); JsonObject bad = new JsonObject(); bad.add("state", new JsonObject()); ledger.add("badState", bad);
            WorldState.root().add(KEY, fixture); ctx.assertTrue(WorldState.save(), "persist completed deployment fixture");
            ctx.getLevel().save(null, true, false); if (!Staging.localSpectator()) GtStaging.world(leader).save(null, true, false);
            fixture.addProperty("issuedAt", server.getTickCount());
            leader.getEnderChestInventory().setItem(2, leader.getInventory().getItem(9).copy()); leader.getInventory().setItem(9, ItemStack.EMPTY);
            stage[0] = 2;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void verify(GameTestHelper ctx) {
        ctx.assertTrue(WorldState.root().get(KEY) instanceof JsonObject, "same saved world required");
        JsonObject fixture = WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvmStarted").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "must be a distinct JVM");
        CritFixGameTests.floor(ctx);
        String owner = WorldState.root().getAsJsonObject("pearlDeployment").getAsJsonObject(fixture.get("unused").getAsString()).get("owner").getAsString();
        Vec3 at = ctx.absoluteVec(new Vec3(10.5, 1, 10.5));
        GtBots.spawn(ctx.getLevel().getServer(), LEADER, UUID.fromString(owner), at, 0, 0, ctx.getLevel().dimension().identifier());
        int[] stage = {0}, since = {0};
        ctx.failIfEver(() -> {
            if (stage[0] == 3) return;
            var server = ctx.getLevel().getServer();
            var leader = server.getPlayerList().getPlayerByName(LEADER);
            if (leader == null || leader.tickCount < 3) return;
            var ledger = WorldState.root().getAsJsonObject("pearlDeployment");
            if (stage[0] == 0) {
                ctx.assertTrue(NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0 && !DeploymentFixtures.sending(), "restart must not recreate missing units or leave stale sending queue blocking deployment");
                ctx.assertTrue(ledger.getAsJsonObject(fixture.get("sending").getAsString()).get("cursor").getAsInt() == 2, "restart must not advance or replay the persisted issued cursor");
                ctx.assertTrue(ledger.getAsJsonObject("badPrimitive").get("state").getAsString().equals("invalid") && ledger.getAsJsonObject("badState").get("state").getAsString().equals("invalid"), "malformed records must be isolated without crashing server tick");
                leader.getInventory().clearContent(); leader.getEnderChestInventory().clearContent(); leader.getInventory().setItem(9, Tokens.issue(server, LeaderArmy.nul()));
                ItemStack replay = ItemStack.CODEC.parse(Kits.ops(server), fixture.get("spentRod")).getOrThrow(); leader.setItemInHand(InteractionHand.MAIN_HAND, replay); PearlDeployment.use(leader, replay);
                ctx.assertTrue(!replay.isEmpty() && PearlDeployment.inFlight() == 0, "copied spent rod must not replay after restart");
                ItemStack unused = ItemStack.CODEC.parse(Kits.ops(server), fixture.get("unusedRod")).getOrThrow(); leader.getEnderChestInventory().setItem(0, unused);
                PearlRodPanel.openRods(leader); int undo = -1;
                for (int i = 0; i < 45; i++) if (leader.containerMenu.getSlot(i).getItem().is(Items.SHEARS) && leader.containerMenu.getSlot(i).getItem().getHoverName().getString().contains("末影箱")) undo = i;
                ctx.assertTrue(undo >= 0, "stale unconsumed binding must offer unbind"); leader.containerMenu.clicked(undo, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(DeploymentRod.binding(leader.getEnderChestInventory().getItem(0)).isEmpty() && leader.getEnderChestInventory().getItem(0).getDamageValue() == 0, "unused stale binding restores original usable rod");
                leader.closeContainer(); ctx.assertTrue(Staging.platform(leader) == null, "new-life staging");
                String name = fixture.get("oldName").getAsString();
                var replacement = GtBot.select(leader.getUUID(), GtFixtures.SLICEE.bot(), name, null, null, null, 2);
                UUID original = UUID.fromString(fixture.get("oldUuid").getAsString());
                ctx.assertTrue(replacement.solo(GtStaging.world(leader), GtStaging.cell(leader), 0, true, ignored -> original), "respawn same name and UUID with a new incarnation");
                stage[0] = 1; return;
            }
            String name = fixture.get("oldName").getAsString(); BotUnit unit = NullArmy.units().get(name);
            if (unit == null) return;
            var body = server.getPlayerList().getPlayer(unit.id);
            if (stage[0] == 1) {
                ctx.assertTrue(unit.id.toString().equals(fixture.get("oldUuid").getAsString()), "must reuse original UUID: expected " + fixture.get("oldUuid").getAsString() + ", actual " + unit.id);
                ctx.assertTrue(!unit.incarnation.equals(fixture.get("oldLife").getAsString()), "must create a new incarnation: old " + fixture.get("oldLife").getAsString() + ", actual " + unit.incarnation);
                ThrownEnderpearl late = new ThrownEnderpearl(ctx.getLevel(), body, new ItemStack(Items.ENDER_PEARL)); late.setUUID(UUID.fromString(fixture.get("oldPearl").getAsString())); late.setPos(leader.getX(), leader.getY() + 64, leader.getZ()); late.setDeltaMovement(0, -1, 0);
                ctx.getLevel().addFreshEntity(late);
                ctx.assertTrue(late.isRemoved(), "delayed old pearl entity must be discarded even after same-UUID new unit joined");
                ThrownEnderpearl ordinary = new ThrownEnderpearl(ctx.getLevel(), body, new ItemStack(Items.ENDER_PEARL)); ordinary.setPos(leader.getX(), leader.getY() + 64, leader.getZ());
                ctx.getLevel().addFreshEntity(ordinary); ctx.assertTrue(!ordinary.isRemoved(), "ordinary untracked player pearls must remain vanilla"); ordinary.discard();
                ThrownEnderpearl orphan = new ThrownEnderpearl(ctx.getLevel(), body, new ItemStack(Items.ENDER_PEARL)); orphan.addTag("playerecho.pearl_deploy"); orphan.setPos(leader.getX(), leader.getY() + 64, leader.getZ());
                ctx.getLevel().addFreshEntity(orphan); ctx.assertTrue(orphan.isRemoved(), "marked orphan deployment pearl must not teleport a new owner without a valid record");
                since[0] = server.getTickCount(); stage[0] = 2; return;
            }
            if (server.getTickCount() - since[0] < 100) return;
            ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class) && GtStaging.standing(body) && PearlDeployment.inFlight() == 0, "old flight must not teleport or release the replacement soldier");
            Dismissal.dismissFighters(server); leader.getInventory().clearContent(); leader.getEnderChestInventory().clearContent(); CritFixGameTests.kill(ctx, LEADER); WorldState.root().remove(KEY); WorldState.save(); stage[0] = 3;
            SoldierGameTests.log("AC-PEARL-RESTART verified: distinct JVM; no batch replay/ghost spawn; stale unused rod restored; same-name same-UUID replacement immune to delayed old pearl"); ctx.succeed();
        });
    }
}
