package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.ui.StrikeDeploymentPage;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Set;

/** 作者 11-14「无 Wraith 和 _slicee」「取消珍珠炮，生物轨道炮，tnt 矿车投送」。 */
public class EraGameTests {
    /** rc.4 的时期换成 NULL 军的领袖（ontology §1.1）：spoke → spokeishere，jamato → jamatop */
    private static void era(String id) {
        LeaderArmy.nul().changePreset(WorldState.server(), id.equals("jamato") ? "jamatop" : "spokeishere");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_era_jamato", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void jamatoChangesTroopDefaultsButKeepsExplicitBotsAndHorn(GameTestHelper ctx) {
        int[] phase = {0}; String[] staged = {null};
        var root = WorldState.root(); var old = root.has(LeaderArmy.PRESET_KEY) ? root.get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        var oldBatches = root.has(DeploymentClaims.BATCH_KEY) ? root.get(DeploymentClaims.BATCH_KEY).deepCopy() : null;
        LeaderPanelGameTests.run(ctx, "gt_era_jamato", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                era("spoke");
                ctx.assertTrue(Staging.platform(leader) == null && GtFixtures.troop(Staging.world(leader.level()), Staging.nextCell(leader), 0,
                        TroopFixture.SOLDIER, leader.getUUID(), true, 4), "stage real horn soldier");
                staged[0] = BotSpawning.lastSpawned; phase[0] = 1; return false;
            }
            var soldier = NullArmy.units().get(staged[0]);
            var body = soldier == null ? null : server.getPlayerList().getPlayer(soldier.id);
            if (body == null) return false;
            var oldPearls = root.has(DeploymentClaims.PEARL_KEY) ? root.get(DeploymentClaims.PEARL_KEY).deepCopy() : null;
            try {
                era("spoke");
                var bindings = oldPearls instanceof com.google.gson.JsonObject o ? o.deepCopy() : new com.google.gson.JsonObject();
                var pending = new com.google.gson.JsonObject(); pending.addProperty("state", "sending"); pending.addProperty("owner", leader.getStringUUID());
                var members = new com.google.gson.JsonArray(); var unsent = new com.google.gson.JsonObject(); unsent.addProperty("name", "gt_era_unsent"); members.add(unsent);
                pending.add("members", members); bindings.add("era-switch-fixture", pending); root.add(DeploymentClaims.PEARL_KEY, bindings);
                ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, Set.of(4)).startsWith("已分配"), "prepare horn assignment before switching");
                var batches = root.getAsJsonObject(DeploymentClaims.BATCH_KEY);
                String assignment = StealthDeployment.binding(leader, ContentRegistry.NULL);
                String binding = assignment.split(":")[0];
                var assigned = batches.getAsJsonObject(binding).deepCopy();
                var source = body.position();
                ctx.assertTrue(GtFixtures.claim(leader, "null", "jamatop", "person:JamatoP.null_leader") == null, "explicit era and equipment change");
                ctx.assertTrue(Kits.snapshotAll(leader).stream().noneMatch(SpokeSupplies::markedHorn), "Jamato leader kit issues no horn");
                ctx.assertTrue(batches.getAsJsonObject(binding).equals(assigned)
                        && StealthDeployment.binding(leader, ContentRegistry.NULL).equals(assignment) && StealthDeployment.ready(leader, ContentRegistry.NULL) == 1
                        && !DeploymentReservations.reserved(staged[0]) && soldier.command.held() && body.position().equals(source), "era switch preserves prepared horn assignment");
                ctx.assertTrue(LeaderArmy.nullPreset().id().equals("jamatop"), "explicit era change selects JamatoP");
                ctx.assertTrue(!DeploymentFixtures.sending() && PearlRecord.done(unsent), "era switch cancels unsent pearl batch and frees gate deployment");
                var pos = ctx.absoluteVec(new Vec3(20.5, 1, 20.5));
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), pos, 0, GtFixtures.SLICEE, leader.getUUID(), true, -1), "an explicit Bot remains available after switching era");
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), pos.add(4, 0, 0), 0, GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "underscore remains available");
                leader.getInventory().setItem(leader.getInventory().getSelectedSlot(), SpokeSupplies.rod());
                String pearl = PearlRodPanel.bindMainHand(leader, Set.of(0));
                ctx.assertTrue(pearl != null && pearl.contains("JamatoP"), "pearl command gives era refusal");
                var payload = new MobOrbitalConfig(); payload.adjust("minecraft:chicken", 1);
                var mob = MobOrbital.rod(); MobOrbital.write(mob, payload); leader.getInventory().setItem(leader.getInventory().getSelectedSlot(), mob);
                var before = mob.copy();
                io.github.noncontextual.playerecho.ui.MobOrbitalPanel.beginHeld(leader);
                ctx.assertTrue(!(leader.containerMenu instanceof io.github.noncontextual.playerecho.ui.LeaderChoices)
                        && ItemStack.matches(before, mob), "this era cannot edit a loaded rod");
                ctx.assertTrue(!LeaderArmy.nul().skillReady("mobOrbital", server.getTickCount()), "this era cannot assemble a payload");
                ctx.assertTrue(TntDeployment.blockedReason(leader, LeaderArmy.nul()).contains("JamatoP") && !TntDeployment.fire(leader, LeaderArmy.nul()).ok(), "TNT fire rejected");
                var horn = SpokeSupplies.horn(); leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, horn);
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "prepared assignment remains selected");
                hornAllowed(ctx, leader, horn);
                StealthDeployment.disbanded(server, "null");
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("call"), "unassigned horn is in call mode");
                hornAllowed(ctx, leader, horn);
                ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, Set.of(4)).startsWith("已分配"), "Jamato permits a new assignment");
                var unassigned = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "unassign"));
                ctx.assertTrue(unassigned.ok() && StealthDeployment.ready(leader, ContentRegistry.NULL) == 0, "the command frees the assigned soldiers: " + unassigned.text());
                ctx.assertTrue(!LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "unassign")).ok(), "nothing left to free");
                var transport = NullStrike.settings(leader).transport;
                var hornCommand = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "army", "set", "transport", "stealth"));
                ctx.assertTrue(hornCommand.ok() && NullStrike.settings(leader).transport == StrikeSettings.Transport.STEALTH, "transport command enables stealth");
                ctx.assertTrue(StrikeDeploymentPage.itemDeployHint(StrikeSettings.Transport.PEARL, LeaderArmy.nul().token()).contains("JamatoP")
                        && !StrikeDeploymentPage.itemDeployHint(StrikeSettings.Transport.STEALTH, LeaderArmy.nul().token()).contains("JamatoP"), "only pearl dispatch is disabled");
                NullStrike.settings(leader).transport = StrikeSettings.Transport.STEALTH;
                try {
                    StrikePanel.openView(leader, StrikePanel.View.DEPLOYMENT);
                    var hornCell = leader.containerMenu.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_ROD)).getItem();
                    ctx.assertTrue(!hornCell.is(Items.GRAY_STAINED_GLASS_PANE) && !hornCell.isEmpty(), "horn assignment is enabled");
                    leader.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT), 0, net.minecraft.world.inventory.ClickType.PICKUP, leader);
                    ctx.assertTrue(StrikeDrafts.draftSettings(leader).transport == StrikeSettings.Transport.GATE, "transport cycle skips the disabled pearl choice");
                } finally { NullStrike.settings(leader).transport = transport; }
                var command = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "faction", "tnt", "fire"));
                ctx.assertTrue(!command.ok() && command.text().contains("JamatoP"), "leader TNT command gives clear refusal");
                StrikePanel.open(leader);
                var panel = leader.containerMenu;
                ctx.assertTrue(panel.getSlot(StrikePanel.TNT_CELL).getItem().is(Items.GRAY_STAINED_GLASS_PANE), "TNT panel disabled");
                ctx.assertTrue(panel.getSlot(StrikePanel.MOB_ORBITAL_CELL).getItem().is(Items.GRAY_STAINED_GLASS_PANE), "mob orbital panel disabled");
                var kit = Kits.builtinDefault(server, "troop:null_general.jamato");
                ctx.assertTrue(kit.stream().anyMatch(s -> s.is(Items.OBSIDIAN)) && kit.stream().noneMatch(s -> s.is(Items.NETHERRACK)), "general carries obsidian");
                for (String id : List.of("troop:null_soldier.jamato", "troop:null_general.jamato", "troop:null_commander.jamato", "person:JamatoP.null_leader")) {
                    var items = Kits.builtinDefault(server, id);
                    long used = items.subList(0, 36).stream().filter(s -> !s.isEmpty()).count();
                    ctx.assertTrue(used >= 27 && used <= KitFind.MAX_USED, id + " occupies " + used + " slots");
                    ctx.assertTrue(legalStacks(items), id + " vanilla stacks, including reserves");
                    ctx.assertTrue(items.stream().noneMatch(s -> DeploymentRod.marked(s) || MobOrbital.isRod(s) || SpokeSupplies.markedHorn(s)), id + " no forbidden tools");
                    ModLog.LOG.info("[era-kit] {} used={} main={} reserves={}", id, used, counts(items.subList(0, 36)), reserves(items));
                }
                var prohibited = Kits.empty(); prohibited.set(0, SpokeSupplies.rod()); prohibited.set(1, MobOrbital.rod()); prohibited.set(2, SpokeSupplies.horn()); prohibited.set(3, new ItemStack(Items.GOAT_HORN));
                var box = new ItemStack(Items.BLUE_SHULKER_BOX);
                box.set(net.minecraft.core.component.DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(SpokeSupplies.rod(), MobOrbital.rod(), SpokeSupplies.horn())));
                prohibited.set(9, box); KitIssue.apply(leader, prohibited, null);
                var issued = Kits.snapshotAll(leader);
                ctx.assertTrue(issued.stream().anyMatch(DeploymentRod::marked) && issued.stream().anyMatch(MobOrbital::isRod) && issued.stream().anyMatch(SpokeSupplies::markedHorn)
                        && SupplyMarks.boxContentsCopy(issued.get(9)).stream().anyMatch(SpokeSupplies::markedHorn), "kit issue is not era-gated: tools reach the player");
                ctx.assertTrue(issued.get(3).is(Items.GOAT_HORN) && !SpokeSupplies.markedHorn(issued.get(3)), "ordinary vanilla horn is preserved");
                var issuedHorn = issued.stream().filter(SpokeSupplies::markedHorn).findFirst().orElseThrow();
                leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, issuedHorn);
                hornAllowed(ctx, leader, issuedHorn);
                SpecialItemsPanel.open(leader);
                GtFixtures.specialItemSlot(ctx, leader, DeploymentRod::marked);
                GtFixtures.specialItemSlot(ctx, leader, MobOrbital::isRod);
                int hornSlot = GtFixtures.specialItemSlot(ctx, leader, item -> SpokeSupplies.markedHorn(item) && LeaderArmy.ROOT_KEYED.equals(ArmyToolItem.army(item)));
                var op = new net.minecraft.server.players.NameAndId(leader.getGameProfile());
                try {
                    server.getPlayerList().op(op, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                    for (int i = 0; i < 36; i++) if (SpokeSupplies.markedHorn(leader.getInventory().getItem(i))) leader.getInventory().setItem(i, ItemStack.EMPTY);
                    GtFixtures.click(leader, hornSlot);
                    ctx.assertTrue(Kits.snapshotAll(leader).stream().anyMatch(SpokeSupplies::markedHorn), "catalog click issues the horn in JamatoP too");
                } finally { server.getPlayerList().deop(op); }
                return true;
            } finally {
                if (old == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, old);
                if (oldPearls == null) root.remove(DeploymentClaims.PEARL_KEY); else root.add(DeploymentClaims.PEARL_KEY, oldPearls);
                if (oldBatches == null) root.remove(DeploymentClaims.BATCH_KEY); else root.add(DeploymentClaims.BATCH_KEY, oldBatches);
                DeploymentReservations.invalidate(); WorldState.save();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_repertoire", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void repertoirePanelCommandAndPersistenceStayIndependentOfDifficulty(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_repertoire", (leader, tick) -> {
            var server = ctx.getLevel().getServer(); var root = WorldState.root();
            var old = root.has(UxSettings.KEY) ? root.get(UxSettings.KEY).deepCopy() : null;
            var oldChoice = io.github.noncontextual.playerecho.brain.assign.Repertoire.stored();
            var oldLevel = io.github.noncontextual.playerecho.brain.data.Difficulty.current();
            var op = new net.minecraft.server.players.NameAndId(leader.getGameProfile());
            try {
                server.getPlayerList().op(op, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                UxSettings.setRepertoire(io.github.noncontextual.playerecho.brain.assign.Repertoire.of("canon"));
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.PERFECT);
                var next = io.github.noncontextual.playerecho.brain.assign.Repertoire.next();
                StrikePanel.openDev(leader);
                var panel = (StrikePanel) leader.containerMenu;
                int slot = PanelFixtures.slot(panel.view(), StrikePanel.Control.REPERTOIRE);
                ctx.assertTrue(panel.getSlot(slot).getItem().getHoverName().getString().contains("打法"), "separate repertoire cell");
                panel.clicked(slot, 0, net.minecraft.world.inventory.ClickType.PICKUP, leader);
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.assign.Repertoire.stored().equals(next), "panel switches only repertoire");
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.PERFECT, "perfect remains selected");
                var saved = root.deepCopy();
                io.github.noncontextual.playerecho.brain.assign.Repertoire.set(null); UxSettings.load(saved);
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.assign.Repertoire.stored().equals(next), "world round trip");
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> UxSettings.setRepertoire(io.github.noncontextual.playerecho.brain.assign.Repertoire.OPTIONS.stream().filter(o -> !o.equals(next)).findFirst().orElseThrow()));
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.assign.Repertoire.stored().equals(next), "failed save rolls back");
                for (String id : List.of("full", "canon")) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "playerecho config repertoire " + id);
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.assign.Repertoire.stored().id().equals(id), "command selects " + id);
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.data.Difficulty.current() == io.github.noncontextual.playerecho.brain.data.Difficulty.Preset.PERFECT, "command preserves level");
                }
                return true;
            } finally {
                server.getPlayerList().deop(op);
                io.github.noncontextual.playerecho.brain.assign.Repertoire.set(oldChoice);
                io.github.noncontextual.playerecho.brain.data.Difficulty.set(oldLevel);
                if (old == null) root.remove(UxSettings.KEY); else root.add(UxSettings.KEY, old);
                WorldState.save();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_era_spoke", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void spokeGeneratesBothRolesAndSwitchKeepsExistingBodies(GameTestHelper ctx) {
        String[] names = new String[4], lives = new String[4]; int[] phase = {0};
        var root = WorldState.root(); var old = root.has(LeaderArmy.PRESET_KEY) ? root.get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        LeaderPanelGameTests.run(ctx, "gt_era_spoke", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    era("spoke");
                    for (String feature : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER) ctx.assertTrue(LeaderArmy.nul().token().refusal(feature) == null, feature + " available");
                    var pos = ctx.absoluteVec(new Vec3(20.5, 1, 20.5));
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), pos, 0, TroopFixture.WRAITH, leader.getUUID(), true), "Spoke Wraith spawn");
                    names[0] = BotSpawning.lastSpawned;
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), pos.add(4, 0, 0), 0, GtFixtures.SLICEE, leader.getUUID(), true, -1), "Spoke slicee spawn");
                    names[1] = BotSpawning.lastSpawned;
                    ctx.assertTrue(Staging.platform(leader) == null && GtFixtures.troop(GtStaging.world(leader), GtStaging.cell(leader), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), true, 4), "Spoke staged horn soldier");
                    names[2] = BotSpawning.lastSpawned;
                    ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(60.5, 1, 20.5)),
                            0, GtFixtures.UNDERSCORE, leader.getUUID(), true, -1), "Spoke existing role for horn recall");
                    names[3] = BotSpawning.lastSpawned; phase[0] = 1; return false;
                }
                if (java.util.Arrays.stream(names).anyMatch(n -> server.getPlayerList().getPlayerByName(n) == null || NullArmy.units().get(n) == null)) return false;
                var soldier = NullArmy.units().get(names[2]); var body = server.getPlayerList().getPlayer(soldier.id);
                if (phase[0] == 1) {
                    for (int i = 0; i < names.length; i++) lives[i] = StagedBots.life(names[i]);
                    ctx.assertTrue(GtFixtures.defaultTroop(NullArmy.units().get(names[0]), TroopFixture.WRAITH)
                            && GtFixtures.defaultTroop(soldier, TroopFixture.SOLDIER), "Spoke troop defaults");
                    var source = body.position(); var gear = EquipmentEscrow.snapshot(body);
                    var horn = SpokeSupplies.horn(); leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                    leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, horn);
                    ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, Set.of(4)).startsWith("已分配"), "Spoke horn binds soldier");
                    ctx.assertTrue(leader.gameMode.useItem(leader, ctx.getLevel(), horn, net.minecraft.world.InteractionHand.MAIN_HAND).consumesAction()
                            && DeploymentFixtures.active() && EquipmentEscrow.held(body), "Spoke native horn blow starts real stealth warmup");
                    era("jamato");
                    ctx.assertTrue(DeploymentFixtures.active() && EquipmentEscrow.held(body)
                            && body.position().equals(source) && GtStaging.standing(body), "era switch preserves warming deployment");
                    StealthDeployment.disbanded(server, "null");
                    ctx.assertTrue(!DeploymentFixtures.active() && !EquipmentEscrow.held(body) && soldier.command.held(), "explicit cancellation frees escrow");
                    for (var item : gear) ctx.assertTrue(ItemStack.matches(EquipmentEscrow.get(body, item.slot()), item.stack()), "warmup cancellation restores actual gear");
                    era("spoke");
                    ctx.assertTrue(StealthDeployment.prepareBatch(leader, ContentRegistry.NULL, Set.of(4)).startsWith("已分配")
                            && StealthDeployment.start(leader, ContentRegistry.NULL).startsWith("已开始"), "switch back permits a fresh horn batch");
                    phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    if (GtStaging.standing(body)) return false;
                    ctx.assertTrue(DeploymentFixtures.active() && EquipmentEscrow.held(body), "real horn batch reached destination");
                    var caller = server.getPlayerList().getPlayerByName(names[3]);
                    caller.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                    caller.getInventory().setItem(1, new ItemStack(Items.FIREWORK_ROCKET, 64));
                    ctx.assertTrue(GlideCall.start(leader, ContentRegistry.NULL).startsWith("已召来") && GlideCall.any(), "Spoke horn call accepts existing role");
                    era("jamato"); phase[0] = 3; return false;
                }
                ctx.assertTrue(body.level() == ctx.getLevel() && DeploymentFixtures.active() && EquipmentEscrow.held(body), "already deployed stealth continues after era switch");
                ctx.assertTrue(GlideCall.any(), "already accepted horn call continues after era switch");
                era("spoke");
                var payload = new MobOrbitalConfig(); payload.adjust("minecraft:chicken", 1);
                ctx.assertTrue(LeaderArmy.nul().token().allows("mobOrbital")
                        && MobOrbital.drop(ctx.getLevel(), ctx.absoluteVec(new Vec3(28.5, 1, 28.5)), payload, null) == 1, "Spoke mob drop still works");
                era("jamato");
                for (int i = 0; i < names.length; i++)
                    ctx.assertTrue(lives[i].equals(StagedBots.life(names[i])), "era changes preserve life " + names[i]);
                ctx.assertTrue(TroopFixture.WRAITH.bot.equals(NullArmy.units().get(names[0]).spec.bot())
                        && GtFixtures.SLICEE.bot().equals(NullArmy.units().get(names[1]).spec.bot())
                        && GtFixtures.UNDERSCORE.bot().equals(NullArmy.units().get(names[3]).spec.bot()),
                        "the existing roster keeps its original Bots");
                for (String name : List.of(names[0], names[1])) {
                    var existing = server.getPlayerList().getPlayerByName(name);
                    ctx.assertTrue(existing != null && existing.isAlive(), "switch keeps existing " + name);
                    ctx.assertTrue(BotSpawning.release(server, name, ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5, 1, 24.5)), 0, null), "a change of defaults cannot ground an existing member");
                }
                if (old == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, old);
                WorldState.save(); return true;
            } catch (RuntimeException failure) {
                if (old == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, old);
                WorldState.save(); throw failure;
            }
        });
    }

    private static void hornAllowed(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer leader, ItemStack horn) {
        ctx.assertTrue(HornControl.beforeUse(leader, net.minecraft.world.InteractionHand.MAIN_HAND, horn)
                == net.minecraft.world.InteractionResult.PASS, "native horn use stays available");
    }

    private static boolean legalStacks(List<ItemStack> items) {
        for (var stack : items) {
            if (stack.getCount() > stack.getMaxStackSize()) return false;
            if (SupplyMarks.box(stack) && !legalStacks(SupplyMarks.boxContentsCopy(stack))) return false;
        }
        return true;
    }

    private static java.util.Map<String, Integer> counts(List<ItemStack> items) {
        var counts = new java.util.TreeMap<String, Integer>();
        for (var stack : items) if (!stack.isEmpty()) counts.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        return counts;
    }

    private static java.util.Map<String, Integer> reserves(List<ItemStack> items) {
        var contents = new java.util.ArrayList<ItemStack>();
        for (var stack : items) if (SupplyMarks.box(stack)) contents.addAll(SupplyMarks.boxContentsCopy(stack));
        return counts(contents);
    }

}
