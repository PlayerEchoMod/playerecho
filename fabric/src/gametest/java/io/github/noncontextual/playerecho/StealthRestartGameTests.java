package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.lang.management.ManagementFactory;
import java.util.Set;
import java.util.UUID;

/** Keep the isolated world between prepare and verify; actual inventory authority stays in playerdata. */
public class StealthRestartGameTests {
    private static final String KEY = "stealthRestartFixture", OWNER = "gt_sr_owner";

    private static void claimArmy(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer owner) {
        owner.getInventory().clearContent();
        var claim = Tokens.claim(owner, LeaderArmy.nul(), true, false);
        ctx.assertTrue(claim.done(), "claim the army for the saved owner");
        owner.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
    }

    private static void spawnSaved(GameTestHelper ctx, String name, String uuid, Vec3 relative) {
        var server = ctx.getLevel().getServer();
        ctx.assertTrue(server.getPlayerList().getPlayerByName(name) == null, "saved actor must not already be online");
        Vec3 at = ctx.absoluteVec(relative);
        GtBots.spawn(ctx.getLevel().getServer(), name, UUID.fromString(uuid), at, 0, 0, ctx.getLevel().dimension().identifier());
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void prepare(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, OWNER, new Vec3(10.5, 1, 10.5), 0);
        int[] phase = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 2) return;
            var server = ctx.getLevel().getServer();
            var owner = server.getPlayerList().getPlayerByName(OWNER);
            if (owner == null || owner.tickCount < 3) return;
            if (phase[0] == 0) {
                claimArmy(ctx, owner);
                LeaderArmy.nul().idlefill = false;
                ctx.assertTrue(Staging.platform(owner) == null, "prepare staging");
                ctx.assertTrue(GtFixtures.troop(GtStaging.world(owner), GtStaging.cell(owner), 0,
                        TroopFixture.SOLDIER, owner.getUUID(), true, 4), "prepare real soldier");
                phase[0] = 1; return;
            }
            var row = NullArmy.units().entrySet().stream().filter(e -> owner.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if (row == null) return;
            ctx.assertTrue(GtFixtures.defaultTroop(row.getValue(), TroopFixture.SOLDIER), "original soldier placement");
            var player = server.getPlayerList().getPlayer(row.getValue().id);
            for (var entry : EquipmentEscrow.snapshot(player)) EquipmentEscrow.get(player, entry.slot()).set(DataComponents.CUSTOM_NAME,
                    net.minecraft.network.chat.Component.literal("escrow-original-" + entry.slot()));
            JsonObject fixture = new JsonObject();
            fixture.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getStartTime());
            fixture.addProperty("name", player.getName().getString()); fixture.addProperty("uuid", player.getStringUUID());
            fixture.add("before", ItemStack.OPTIONAL_CODEC.listOf().encodeStart(Kits.ops(server), Kits.snapshotAll(player)).getOrThrow());
            ctx.assertTrue(StealthDeployment.prepareBatch(owner, ContentRegistry.NULL, Set.of(4)).startsWith("已分配"), "prepare stealth batch");
            ctx.assertTrue(StealthDeployment.start(owner, ContentRegistry.NULL).startsWith("已提交"), "actually hide and teleport");
            ctx.assertTrue(EquipmentEscrow.held(player) && player.getMainHandItem().isEmpty() && BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class), "save while concealed before revealing");
            fixture.addProperty("batch", EquipmentEscrow.data(player).task());
            fixture.add("gear", EquipmentEscrow.Data.CODEC.encodeStart(Kits.ops(server), EquipmentEscrow.data(player)).getOrThrow());
            WorldState.root().add(KEY, fixture);
            ctx.assertTrue(WorldState.save(), "persist journal fixture");
            server.getPlayerList().saveAll();
            phase[0] = 2;
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_replacement", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void newLifeRetainsOldItems(GameTestHelper ctx) {
        ctx.assertTrue(WorldState.root().get(KEY) instanceof JsonObject, "prepare world required");
        var fixture = WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "replacement must cross JVM");
        var server = ctx.getLevel().getServer();
        var oldBatch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(fixture.get("batch").getAsString());
        String ownerId = PearlRecord.text(oldBatch, "owner"), name = fixture.get("name").getAsString();
        server.services().nameToIdCache().add(new NameAndId(UUID.fromString(ownerId), OWNER));
        server.services().nameToIdCache().add(new NameAndId(UUID.fromString(fixture.get("uuid").getAsString()), name));
        CritFixGameTests.floor(ctx);
        spawnSaved(ctx, OWNER, ownerId, new Vec3(10.5, 1, 10.5));
        int[] phase = {0};
        ctx.failIfEver(() -> {
            if (phase[0] == 2) return;
            var owner = server.getPlayerList().getPlayerByName(OWNER);
            if (owner == null || owner.tickCount < 3) return;
            ctx.assertTrue(owner.getStringUUID().equals(ownerId), "must keep original owner's UUID");
            if (phase[0] == 0) {
                claimArmy(ctx, owner);
                ctx.assertTrue(Staging.platform(owner) == null, "prepare new incarnation staging");
                UUID actor = UUID.fromString(fixture.get("uuid").getAsString());
                var replacement = GtBot.select(owner.getUUID(), GtFixtures.SLICEE.bot(), name, null, null, null, 0);
                ctx.assertTrue(replacement.solo(GtStaging.world(owner), GtStaging.cell(owner), 0, true, ignored -> actor),
                        "spawn existing UUID with fresh life and Kit");
                phase[0] = 1; return;
            }
            var unit = NullArmy.units().get(name.toLowerCase(java.util.Locale.ROOT));
            if (unit == null) return;
            var player = server.getPlayerList().getPlayer(unit.id);
            var old = EquipmentEscrow.Data.CODEC.parse(Kits.ops(server), fixture.get("gear")).getOrThrow();
            ctx.assertTrue(player.getStringUUID().equals(fixture.get("uuid").getAsString()) && !unit.incarnation.equals(old.life()), "must reuse UUID with a genuinely new incarnation");
            ctx.assertTrue(unit.standalone() && GtFixtures.SLICEE.bot().equals(unit.spec.bot())
                    && TroopFixture.of(unit) == TroopFixture.COMMANDER, "the replacement is the selected independent Bot");
            ctx.assertTrue(!EquipmentEscrow.held(player) && EquipmentEscrow.recovery(player).size() == 1, "old gear must be archived rather than worn or lost during new Kit initialization");
            var recovered = EquipmentEscrow.recovery(player).getFirst().gear().items();
            ctx.assertTrue(recovered.size() == old.items().size(), "archive must own every old equipment stack");
            for (int i = 0; i < recovered.size(); i++) ctx.assertTrue(recovered.get(i).slot() == old.items().get(i).slot()
                    && ItemStack.matches(recovered.get(i).stack(), old.items().get(i).stack()), "archive must preserve exact old components");
            ctx.assertTrue(Kits.snapshotAll(player).stream().noneMatch(s -> s.getHoverName().getString().startsWith("escrow-original-"))
                    && !player.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY), "new life must not inherit old equipment or stealth effect");
            var nativeSave = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess());
            player.saveWithoutId(nativeSave); ((EquipmentEscrow.Holder) player).playerecho$setRecovery(java.util.List.of());
            player.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess(), nativeSave.buildResult()));
            ctx.assertTrue(EquipmentEscrow.recovery(player).size() == 1, "archive must survive native save/read");
            fixture.addProperty("archiveJvm", ManagementFactory.getRuntimeMXBean().getStartTime());
            player.setInvulnerable(false); player.removeTag(StrikeJob.DEPLOY_TAG);
            ctx.assertTrue(WorldState.save(), "persist unclaimed native archive"); server.getPlayerList().saveAll();
            phase[0] = 2; ctx.succeed();
        });
    }

    private static void verifyRecovery(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer owner,
            net.minecraft.server.level.ServerPlayer player, JsonObject fixture, EquipmentEscrow.Data old) {
        var server = ctx.getLevel().getServer();
        for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
        var full = Kits.snapshotAll(player);
        ctx.assertTrue(EquipmentEscrow.reclaim(owner, player).contains("空间不足") && EquipmentEscrow.recoveryCount(owner) == old.items().size(), "full inventory must reject the whole recovery without deleting archive");
        var afterReject = Kits.snapshotAll(player);
        for (int i = 0; i < full.size(); i++) ctx.assertTrue(ItemStack.matches(full.get(i), afterReject.get(i)), "failed recovery must not edit inventory " + i);
        ctx.assertTrue(EquipmentEscrow.reclaim(player, player).contains("没有可回收"), "unit without leader authority must not reclaim");
        var contents = new java.util.ArrayList<ItemStack>(java.util.Collections.nCopies(27, ItemStack.EMPTY));
        contents.set(0, new ItemStack(Items.DIAMOND, 8));
        ItemStack box = new ItemStack(Items.BLUE_SHULKER_BOX);
        box.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("existing recovery box"));
        box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(contents));
        player.getInventory().setItem(35, box);
        var armorBefore = Kits.snapshotAll(player);
        StrikePanel.openView(owner, StrikePanel.View.DEPLOYMENT);
        owner.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.EQUIPMENT_RECOVERY), 0, net.minecraft.world.inventory.ClickType.PICKUP, owner);
        ctx.assertTrue(owner.containerMenu instanceof LeaderChoices, "recovery control must open actual role choices");
        // stance_v3 §10：点角色只打勾，最后一格「回收」才回收、回主面板
        owner.containerMenu.clicked(GtFixtures.choice(owner, 0), 0, net.minecraft.world.inventory.ClickType.PICKUP, owner);
        owner.containerMenu.clicked(PanelClick.CONFIRM, 0, net.minecraft.world.inventory.ClickType.PICKUP, owner);
        ctx.assertTrue(EquipmentEscrow.recovery(player).isEmpty(), "explicit recovery may fill an existing box without creating one");
        var packed = player.getInventory().getItem(35);
        var actual = SupplyMarks.boxContentsCopy(packed);
        ctx.assertTrue(packed.is(Items.BLUE_SHULKER_BOX) && packed.getHoverName().getString().equals("existing recovery box")
                && ItemStack.matches(actual.get(0), contents.get(0)), "box type, name and original contents must remain unchanged");
        for (int i = 0; i < old.items().size(); i++) ctx.assertTrue(ItemStack.matches(actual.get(i + 1), old.items().get(i).stack()), "old real stack must enter box exactly once");
        var after = Kits.snapshotAll(player);
        for (int i = 36; i < 41; i++) ctx.assertTrue(ItemStack.matches(armorBefore.get(i), after.get(i)), "recovery must not replace current armor or offhand");
        var once = packed.copy();
        ctx.assertTrue(EquipmentEscrow.reclaim(owner, player).contains("没有可回收") && ItemStack.matches(once, player.getInventory().getItem(35)), "repeated confirmation must not duplicate gear");
        fixture.add("reclaimedBox", ItemStack.CODEC.encodeStart(Kits.ops(server), packed).getOrThrow());
        fixture.addProperty("replacementJvm", ManagementFactory.getRuntimeMXBean().getStartTime());
        player.setInvulnerable(false); player.removeTag(StrikeJob.DEPLOY_TAG);
        ctx.assertTrue(WorldState.save(), "persist replacement fixture"); server.getPlayerList().saveAll();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_replacement_reclaim", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void unclaimedArchiveSurvivesRestart(GameTestHelper ctx) {
        var fixture = WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture != null && fixture.get("archiveJvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "unclaimed archive must cross JVM");
        var server = ctx.getLevel().getServer();
        var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(fixture.get("batch").getAsString());
        String name = fixture.get("name").getAsString();
        server.services().nameToIdCache().add(new NameAndId(UUID.fromString(PearlRecord.text(batch, "owner")), OWNER));
        server.services().nameToIdCache().add(new NameAndId(UUID.fromString(fixture.get("uuid").getAsString()), name));
        CritFixGameTests.floor(ctx);
        spawnSaved(ctx, OWNER, PearlRecord.text(batch, "owner"), new Vec3(10.5, 1, 10.5));
        spawnSaved(ctx, name, fixture.get("uuid").getAsString(), new Vec3(8.5, 1, 10.5));
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var owner = server.getPlayerList().getPlayerByName(OWNER);
            var player = server.getPlayerList().getPlayerByName(name);
            if (owner == null || player == null || owner.tickCount < 5 || player.tickCount < 5) return;
            ctx.assertTrue(player.getStringUUID().equals(fixture.get("uuid").getAsString())
                    && owner.getStringUUID().equals(PearlRecord.text(batch, "owner")), "archive check must load original actor and owner files");
            claimArmy(ctx, owner);
            var old = EquipmentEscrow.Data.CODEC.parse(Kits.ops(server), fixture.get("gear")).getOrThrow();
            ctx.assertTrue(!EquipmentEscrow.held(player) && EquipmentEscrow.recovery(player).size() == 1, "native archive must persist without automatic equipment or ghost unit");
            var archived = EquipmentEscrow.recovery(player).getFirst().gear().items();
            ctx.assertTrue(archived.size() == old.items().size(), "all old stacks must survive the archive restart");
            for (int j = 0; j < archived.size(); j++) ctx.assertTrue(ItemStack.matches(archived.get(j).stack(), old.items().get(j).stack()), "archive components after restart");
            verifyRecovery(ctx, owner, player, fixture, old);
            done[0] = true; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_replacement_saved", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void recoveredItemsStayRecovered(GameTestHelper ctx) {
        var fixture = WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture != null && fixture.has("reclaimedBox") && fixture.get("replacementJvm").getAsLong()
                != ManagementFactory.getRuntimeMXBean().getStartTime(), "completed recovery must cross another JVM");
        var server = ctx.getLevel().getServer();
        String name = fixture.get("name").getAsString();
        server.services().nameToIdCache().add(new NameAndId(UUID.fromString(fixture.get("uuid").getAsString()), name));
        CritFixGameTests.floor(ctx); spawnSaved(ctx, name, fixture.get("uuid").getAsString(), new Vec3(10.5, 1, 10.5));
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 5) return;
            ctx.assertTrue(player.getStringUUID().equals(fixture.get("uuid").getAsString()), "must check original recovered inventory UUID");
            var expected = ItemStack.CODEC.parse(Kits.ops(server), fixture.get("reclaimedBox")).getOrThrow();
            ctx.assertTrue(ItemStack.matches(player.getInventory().getItem(35), expected) && EquipmentEscrow.recovery(player).isEmpty()
                    && !EquipmentEscrow.held(player) && NullArmy.unitOf(player) == null, "new JVM must keep the single recovered box and no replayable escrow or ghost unit");
            CritFixGameTests.kill(ctx, name); done[0] = true; ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void verify(GameTestHelper ctx) {
        ctx.assertTrue(WorldState.root().get(KEY) instanceof JsonObject, "same isolated world required");
        var fixture = WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvm").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "must be a new JVM");
        ctx.assertTrue(NullArmy.units().isEmpty() && ArmyFixtures.pending() == 0, "restart must not manufacture units from the audit journal");
        var batch = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(fixture.get("batch").getAsString());
        for (var member : PearlRecord.members(batch)) member.add("equipmentAudit", new JsonObject());
        CritFixGameTests.floor(ctx);
        var server = ctx.getLevel().getServer();
        String name = fixture.get("name").getAsString();
        Vec3 at = ctx.absoluteVec(new Vec3(10.5, 1, 10.5));
        GtBots.spawn(ctx.getLevel().getServer(), name, UUID.fromString(fixture.get("uuid").getAsString()), at, 0, 0, ctx.getLevel().dimension().identifier());
        boolean[] done = {false};
        ctx.failIfEver(() -> {
            if (done[0]) return;
            var player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 5) return;
            ctx.assertTrue(player.getStringUUID().equals(fixture.get("uuid").getAsString()), "must load the original player's native file");
            var expected = ItemStack.OPTIONAL_CODEC.listOf().parse(Kits.ops(server), fixture.get("before")).getOrThrow();
            var actual = Kits.snapshotAll(player);
            for (int i = 0; i < expected.size(); i++) ctx.assertTrue(ItemStack.matches(expected.get(i), actual.get(i)), "restore exact native inventory slot " + i + " without audit materialization");
            ctx.assertTrue(EquipmentEscrow.restore(player) && EquipmentEscrow.restore(player) && !EquipmentEscrow.held(player), "native recovery is idempotent");
            ctx.assertTrue(!player.isInvulnerable() && !player.getTags().contains(StrikeJob.DEPLOY_TAG)
                    && NullArmy.unitOf(player) == null && !DeploymentFixtures.active(), "orphan recovery must not leave an invincible fake, replay deployment or recreate a unit: invulnerable="
                    + player.isInvulnerable() + " tag=" + player.getTags().contains(StrikeJob.DEPLOY_TAG) + " unit=" + (NullArmy.unitOf(player) != null) + " active=" + DeploymentFixtures.active());
            CritFixGameTests.kill(ctx, name);
            done[0] = true;
            SoldierGameTests.log("AC-STEALTH-RESTART: new JVM, native stacks restored exactly once without audit, no ghost unit or deployment replay");
            ctx.succeed();
        });
    }
}
