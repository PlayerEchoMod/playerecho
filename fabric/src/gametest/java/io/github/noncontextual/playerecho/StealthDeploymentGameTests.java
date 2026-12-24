package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.ui.StrikeDeploymentPage;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelSpec;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.PostureCommands;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.RevealReaction;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.EntryRides;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class StealthDeploymentGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_horn_ground", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void bossHornGroundPosture(GameTestHelper ctx) { bossHornPosture(ctx, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_horn_air", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void bossHornAirPosture(GameTestHelper ctx) { bossHornPosture(ctx, true); }

    // BUFFALL1212
    @GameTest(environment = "fakesoldiers-gametest:ac_entry_buffs_all", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void entryTakesEveryCarriedBuff(GameTestHelper ctx) {
        boolean[] spawned = {false};
        LeaderPanelGameTests.run(ctx, "gt_entry_buffs", (leader, tick) -> {
            if (!spawned[0]) {
                spawn(ctx, leader, 4);
                spawned[0] = true;
                return false;
            }
            var roster = units(leader);
            if (roster.isEmpty()) return false;
            var bot = ctx.getLevel().getServer().getPlayerList().getPlayer(roster.getFirst().getValue().id);
            if (bot == null || bot.tickCount < 3) return false;
            bot.getInventory().clearContent();
            bot.removeAllEffects();
            var inv = bot.getInventory();
            ItemStack strength = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.STRONG_STRENGTH);
            ItemStack regen = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION, net.minecraft.world.item.alchemy.Potions.LONG_REGENERATION);
            ItemStack invis = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.INVISIBILITY);
            ItemStack turtle = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.TURTLE_MASTER);
            ItemStack notch = new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 2), gold = new ItemStack(Items.GOLDEN_APPLE, 5);
            for (ItemStack st : java.util.List.of(strength, regen, invis, turtle, notch, gold)) inv.setItem(inv.getFreeSlot(), st); // add() 会 copyAndClear
            io.github.noncontextual.playerecho.deploy.EntryActions.applyCarriedBuffs(bot);
            ctx.assertTrue(bot.hasEffect(MobEffects.STRENGTH) && bot.getEffect(MobEffects.STRENGTH).getAmplifier() == 1 && bot.hasEffect(MobEffects.REGENERATION), "strength II and regeneration taken");
            ctx.assertTrue(!bot.hasEffect(MobEffects.INVISIBILITY) && invis.getCount() == 1, "invisibility stays for the entry concealment");
            ctx.assertTrue(turtle.getCount() == 1, "a potion with a harmful effect (turtle master slowness) is not drunk");
            ctx.assertTrue(strength.isEmpty() && regen.isEmpty(), "each used potion is consumed");
            ctx.assertTrue(bot.hasEffect(MobEffects.ABSORPTION) && bot.getEffect(MobEffects.ABSORPTION).getAmplifier() == 3 && bot.hasEffect(MobEffects.RESISTANCE)
                    && notch.getCount() == 1 && gold.getCount() == 5, "one enchanted golden apple eaten, plain ones kept");
            return true;
        });
    }

    // HORNELY1212
    @GameTest(environment = "fakesoldiers-gametest:ac_boss_horn_elytra", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void bossHornElytraEntersDressed(GameTestHelper ctx) {
        boolean[] spawned = {false};
        var slots = List.of(net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET);
        var gear = List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
        LeaderPanelGameTests.run(ctx, "gt_horn_elytra", (leader, tick) -> {
            if (!spawned[0]) {
                spawn(ctx, leader, 4);
                spawned[0] = true;
                return false;
            }
            var roster = units(leader);
            if (roster.isEmpty()) return false;
            var unit = roster.getFirst().getValue();
            var bot = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            if (bot == null || bot.tickCount < 3) return false;
            bot.getInventory().clearContent();
            bot.getInventory().setItem(9, new ItemStack(Items.ELYTRA));
            for (int i = 0; i < slots.size(); i++) bot.setItemSlot(slots.get(i), new ItemStack(gear.get(i)));
            bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            var site = leader.position().add(2, 36, 2);
            ctx.assertTrue(StealthDeployment.arriveFromStaging(bot, unit, ctx.getLevel(), site, 0, 0, FactionDefs.horn("cinder").invisibilityTicks()), "transport");
            ctx.assertTrue(!EquipmentEscrow.held(bot), "nothing held in escrow");
            ctx.assertTrue(slots.stream().allMatch(slot -> !bot.getItemBySlot(slot).isEmpty()) && bot.getMainHandItem().is(Items.IRON_SWORD),
                    "an elytra holder arrives armoured and armed");
            return true;
        });
    }

    /** 骑快乐恶魂入场：途中坐在恶魂上、穿着甲、不决策；到落点附近下来，恶魂随后消失 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ghast_entry", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ghastCarriesTheRiderIn(GameTestHelper ctx) {
        boolean[] spawned = {false};
        int[] rode = {0}, landed = {-1};
        net.minecraft.world.entity.Entity[] ghast = {null};
        Vec3[] site = {null};
        double[] far = {0};
        LeaderPanelGameTests.run(ctx, "gt_ghast", (leader, tick) -> {
            if (!spawned[0]) {
                spawn(ctx, leader, 4);
                spawned[0] = true;
                return false;
            }
            var roster = units(leader);
            if (roster.isEmpty()) return false;
            var unit = roster.getFirst().getValue();
            var bot = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            if (bot == null || bot.tickCount < 3) return false;
            if (site[0] == null) {
                bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                site[0] = leader.position().add(2, 0, 2);
                ctx.assertTrue(EntryRides.send(ctx.getLevel(), site[0].add(0, 0, 1), List.of(new EntryRides.Rider(bot, unit, site[0])),
                        FactionDefs.horn("soul").ride()) == 1, "one rider sent");
                ghast[0] = bot.getVehicle();
                ctx.assertTrue(EntryRides.riding(bot), "the rider sits on a happy ghast");
                far[0] = ghast[0].position().distanceTo(site[0]);
                return false;
            }
            if (EntryRides.riding(bot)) {
                rode[0]++;
                ctx.assertTrue(!unit.command.held() && !bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty(), "dressed and out of standby in flight");
                return false;
            }
            if (landed[0] < 0) {
                landed[0] = tick;
                io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[ghast] start {} blocks away, rode {} ticks, off at {} from {}", far[0], rode[0], bot.position(), site[0]);
                ctx.assertTrue(rode[0] > 20 && bot.position().distanceTo(site[0]) < 10, "dropped near the site after a flight");
            }
            ctx.assertTrue(bot.isAlive() && bot.getHealth() > bot.getMaxHealth() - 1, "no fall damage");
            return ghast[0].isRemoved() && tick - landed[0] > 60;
        });
    }

    private static void bossHornPosture(GameTestHelper ctx, boolean air) {
        boolean[] spawned = {false}, wearing = {false};
        int[] arrived = {-1}, previous = {0};
        var slots = List.of(net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET);
        var gear = List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
        LeaderPanelGameTests.run(ctx, air ? "gt_horn_air" : "gt_horn_ground", (leader, tick) -> {
            if (!spawned[0]) {
                spawn(ctx, leader, 4);
                spawned[0] = true;
                return false;
            }
            var roster = units(leader);
            if (roster.isEmpty()) return false;
            var unit = roster.getFirst().getValue();
            var bot = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            if (bot == null || bot.tickCount < 3) return false;
            if (arrived[0] < 0) {
                bot.getInventory().clearContent();
                if (!air) for (int i = 0; i < 36; i++) bot.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE));
                for (int i = 0; i < slots.size(); i++) bot.setItemSlot(slots.get(i), new ItemStack(gear.get(i)));
                bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                bot.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                var site = leader.position().add(2, air ? 36 : 0, 2);
                int slowFallTicks = air ? FactionDefs.horn("cinder").slowFallTicks() : 0;
                ctx.assertTrue(StealthDeployment.arriveFromStaging(bot, unit, ctx.getLevel(), site, 0, slowFallTicks, air ? FactionDefs.horn("cinder").invisibilityTicks() : FactionDefs.DREAM.invisibilityTicks()), "transport");
                var invis = bot.getEffect(MobEffects.INVISIBILITY);
                ctx.assertTrue(invis != null && invis.getDuration() == (air ? 200 : 9600), "the configured invisibility at entry");
                ctx.assertTrue(slots.stream().allMatch(slot -> bot.getItemBySlot(slot).isEmpty())
                        && bot.getMainHandItem().isEmpty() && bot.getOffhandItem().isEmpty(), "all six visible slots empty");
                ctx.assertTrue(bot.hasEffect(MobEffects.SLOW_FALLING) == air, "airdrop slow falling");
                arrived[0] = tick;
                return false;
            }
            wearing[0] |= unit.wearingArmour();
            int worn = (int) slots.stream().filter(slot -> !bot.getItemBySlot(slot).isEmpty()).count();
            ctx.assertTrue(worn <= previous[0] + 1, "only one piece at a time");
            if (worn > 0 && previous[0] == 0 && air) ctx.assertTrue(!bot.onGround(), "first piece while descending");
            previous[0] = worn;
            if (worn < 4) return false;
            ctx.assertTrue(wearing[0], "used the shared posture channel");
            if (!air) {
                int filler = 0;
                for (int i = 0; i < 36; i++) if (bot.getInventory().getItem(i).is(Items.COBBLESTONE)) filler++;
                for (var row : EquipmentEscrow.recovery(bot)) for (var entry : row.gear().items())
                    if (entry.stack().is(Items.COBBLESTONE)) filler++;
                ctx.assertTrue(filler == 35, "full-pack supplies conserved");
            }
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_escrow_multiple", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void multipleLivesAndPartialCapacity(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_arc_multi", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            player.getInventory().clearContent();
            for (var slot : new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                    net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET, net.minecraft.world.entity.EquipmentSlot.OFFHAND}) player.setItemSlot(slot, ItemStack.EMPTY);
            var first = new ItemStack(Items.NETHERITE_HELMET); first.setDamageValue(7);
            var second = new ItemStack(Items.DIAMOND_HELMET); second.setDamageValue(11);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, first);
            EquipmentEscrow.hide(player, "first-life", unit.incarnation);
            String next = java.util.UUID.randomUUID().toString(); EquipmentEscrow.archiveBeforeRekit(player, next);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, second);
            EquipmentEscrow.hide(player, "second-life", next);
            EquipmentEscrow.archiveBeforeRekit(player, java.util.UUID.randomUUID().toString());
            ctx.assertTrue(!EquipmentEscrow.held(player) && EquipmentEscrow.recovery(player).size() == 2, "second life must not overwrite prior native recovery");
            var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess());
            player.saveWithoutId(saved); ((EquipmentEscrow.Holder) player).playerecho$setRecovery(java.util.List.of());
            player.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess(), saved.buildResult()));
            ctx.assertTrue(EquipmentEscrow.recovery(player).size() == 2, "both owned sets must survive native serialization");
            for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
            var contents = new java.util.ArrayList<ItemStack>();
            for (int i = 0; i < 27; i++) contents.add(new ItemStack(Items.STONE, 64));
            contents.set(1, ItemStack.EMPTY);
            var box = new ItemStack(Items.BLUE_SHULKER_BOX);
            box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(contents));
            player.getInventory().setItem(35, box);
            var before = box.copy();
            ctx.assertTrue(EquipmentEscrow.reclaim(leader, player).contains("放不下") && ItemStack.matches(player.getInventory().getItem(35), before)
                    && EquipmentEscrow.recovery(player).size() == 2, "failure after planning one item must not partially edit container or lose either original");
            contents.set(2, ItemStack.EMPTY); box.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(contents));
            ctx.assertTrue(EquipmentEscrow.reclaim(leader, player).startsWith("已回收 2") && EquipmentEscrow.recovery(player).isEmpty(), "both actual old items may be recovered when capacity exists");
            var actual = SupplyMarks.boxContentsCopy(player.getInventory().getItem(35));
            ctx.assertTrue(ItemStack.matches(actual.get(1), first) && ItemStack.matches(actual.get(2), second)
                    && ItemStack.matches(actual.get(0), contents.get(0)), "retain both lifetimes' distinct components and preexisting box contents");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_escrow_authority", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void leadershipAdoptsArmyButNotPrivateFighters(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_arc_auth", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                ctx.assertTrue(Staging.platform(leader) == null, "prepare actual staging platform");
                var stage = Staging.world(leader.level());
                ctx.assertTrue(GtFixtures.troop(stage, Staging.nextCell(leader), 0,
                        TroopFixture.SOLDIER, leader.getUUID(), true, 4), "spawn actual staged unit");
                ctx.assertTrue(GtFixtures.fighter(stage, Staging.nextCell(leader),
                        "gt_arc_solo", leader.getUUID(), true), "prepare private fighter");
                CritFixGameTests.spawn(ctx, "gt_arc_next", new Vec3(14.5, 1, 10.5), 0);
                phase[0] = 1; return false;
            }
            var successor = server.getPlayerList().getPlayerByName("gt_arc_next");
            var roster = units(leader);
            if (roster.size() != 2 || successor == null || successor.tickCount < 3) return false;
            if (phase[0] == 1) {
                for (var row : roster) {
                    var player = server.getPlayerList().getPlayer(row.getValue().id);
                    EquipmentEscrow.hide(player, "authority-fixture", row.getValue().incarnation);
                    EquipmentEscrow.archiveBeforeRekit(player, java.util.UUID.randomUUID().toString());
                    for (int slot = 9; slot < 15; slot++) player.getInventory().setItem(slot, ItemStack.EMPTY);
                }
                successor.getInventory().clearContent();
                var claim = Tokens.claim(successor, LeaderArmy.nul(), false, true);
                ctx.assertTrue(claim.done() && claim.branch() == Tokens.Branch.TAKEOVER, "explicit takeover by successor");
                successor.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
                phase[0] = 2; return false;
            }
            ctx.assertTrue(successor.getUUID().equals(NullArmy.leader()), "successor must actually control NULL army");
            var member = roster.stream().filter(row -> !row.getValue().standalone()).findFirst().orElseThrow().getValue();
            var privateUnit = roster.stream().filter(row -> row.getValue().standalone()).findFirst().orElseThrow().getValue();
            var memberBody = server.getPlayerList().getPlayer(member.id);
            var privateBody = server.getPlayerList().getPlayer(privateUnit.id);
            ctx.assertTrue(EquipmentEscrow.reclaim(leader, memberBody).contains("没有可回收"), "prior leader without current token must not reclaim");
            ctx.assertTrue(EquipmentEscrow.reclaim(successor, privateBody).contains("没有可回收") && !EquipmentEscrow.recovery(privateBody).isEmpty(), "army leadership must not take another owner's private fighter gear");
            StrikeDeploymentPage.openRecovery(successor);
            ctx.assertTrue(successor.containerMenu.getSlot(GtFixtures.choice(successor, 0)).getItem().getHoverName().getString().contains(memberBody.getName().getString())
                    && !successor.containerMenu.getSlot(GtFixtures.choice(successor, 1)).getItem().getHoverName().getString().contains("gt_arc_solo"), "successor recovery menu must list army member but not another owner's private fighter");
            // stance_v3 §10：点角色只打勾，最后一格「回收」才回收
            successor.containerMenu.clicked(GtFixtures.choice(successor, 0), 0, ClickType.PICKUP, successor);
            ctx.assertTrue(!EquipmentEscrow.recovery(memberBody).isEmpty() && successor.containerMenu.getSlot(PanelClick.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.RECOVER),
                    "ticking a role recovers nothing until 回收");
            successor.containerMenu.clicked(PanelClick.CONFIRM, 0, ClickType.PICKUP, successor);
            ctx.assertTrue(EquipmentEscrow.recovery(memberBody).isEmpty(), "new valid leader may reclaim controlled army member's original gear through the actual menu");
            var reclaim = Tokens.claim(leader, LeaderArmy.nul(), false, true);
            ctx.assertTrue(reclaim.done() && reclaim.branch() == Tokens.Branch.TAKEOVER, "original owner takes back command");
            leader.setItemInHand(InteractionHand.MAIN_HAND, reclaim.token());
            ctx.assertTrue(EquipmentEscrow.reclaim(leader, privateBody).startsWith("已回收"), "private owner's recovery stays available after regaining authority");
            Dismissal.dismissFighters(server); CritFixGameTests.kill(ctx, "gt_arc_next");
            return true;
        });
    }

    private static boolean sameInventory(ServerPlayer player, List<ItemStack> expected) {
        var actual = Kits.snapshotAll(player);
        return java.util.stream.IntStream.range(0, expected.size()).allMatch(i -> ItemStack.matches(expected.get(i), actual.get(i)));
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_escrow_death_transfer", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void deathCopyKeepsOldGearRecoverable(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_st_respawn", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var server = ctx.getLevel().getServer();
            var player = server.getPlayerList().getPlayer(unit.id);
            player.getInventory().clearContent();
            for (var slot : new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                    net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET, net.minecraft.world.entity.EquipmentSlot.OFFHAND}) player.setItemSlot(slot, ItemStack.EMPTY);
            var original = new ItemStack(Items.NETHERITE_HELMET);
            original.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("old-life-original")); original.setDamageValue(5);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, original);
            EquipmentEscrow.hide(player, "death-fixture", unit.incarnation);
            var foreign = new ItemStack(Items.DIAMOND_HELMET);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, foreign);
            ctx.assertTrue(!EquipmentEscrow.restore(player), "death precondition must retain old helmet behind a conflicting slot");
            var replacement = new ServerPlayer(server, player.level(), player.getGameProfile(),
                    net.minecraft.server.level.ClientInformation.createDefault());
            replacement.connection = player.connection;
            replacement.restoreFrom(player, false);
            ctx.assertTrue(!EquipmentEscrow.held(player) && !EquipmentEscrow.held(replacement) && EquipmentEscrow.recovery(player).isEmpty()
                    && EquipmentEscrow.recovery(replacement).size() == 1, "native death copy must move the sole physical owner into recovery");
            ctx.assertTrue(!ItemStack.matches(replacement.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD), original), "death copy must not automatically equip old-life gear onto respawn");
            ctx.assertTrue(ItemStack.matches(EquipmentEscrow.recovery(replacement).getFirst().gear().items().getFirst().stack(), original), "copyFrom must retain original components");
            EquipmentEscrow.transfer(replacement, player, true);
            ctx.assertTrue(EquipmentEscrow.recovery(replacement).isEmpty() && EquipmentEscrow.recovery(player).size() == 1, "subsequent ownership transfer must clear the old object's archive");
            ctx.assertTrue(EquipmentEscrow.reclaim(leader, player).startsWith("已回收") && ItemStack.matches(player.getInventory().getItem(9), original)
                    && player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD) == foreign, "manual recovery must preserve foreign armor and return old helmet to the bag once");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_abort", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void abortAfterHideAndOwnerLoss(GameTestHelper ctx) {
        int[] phase = {0}, launched = {0};
        List<ItemStack>[] original = new List[]{null};
        Vec3[] source = {null}, returnStandby = {null};
        ItemStack[] token = {null};
        LeaderPanelGameTests.run(ctx, "gt_st_abort", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            if (phase[0] == 1) {
                original[0] = Kits.snapshotAll(player); source[0] = player.position();
                ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配"), "prepare transient write failure");
                StealthSaveFault.arm(2);
                try {
                    String result = StealthTrace.start(leader);
                    ctx.assertTrue(result.contains("保存失败") && sameInventory(player, original[0]) && !EquipmentEscrow.held(player)
                            && player.position().equals(source[0]) && !DeploymentFixtures.active(), "failure after real hide must restore actual original gear and source position");
                } finally { StealthSaveFault.arm(0); }
                ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配"), "interrupted record must not block a fresh batch");
                ctx.assertTrue(StealthTrace.start(leader).startsWith("已开始"), "start owner-loss transaction");
                token[0] = leader.getMainHandItem(); leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                // 没有在线首领不满 600 tick：批次只是暂停（design/army_model.md S3.6）；把「最后一次有首领」拨到 600 tick 之前，下一 tick 才中断
                ctx.assertTrue(EquipmentEscrow.held(player) && DeploymentFixtures.active(), "a batch whose leader just lost the token is paused, not aborted");
                LeaderArmy.nul().lastHeld -= LeaderArmy.GRACE;
                phase[0] = 20; return false;
            }
            if (phase[0] == 20) {
                ctx.assertTrue(sameInventory(player, original[0]) && !EquipmentEscrow.held(player) && player.position().equals(source[0])
                        && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !DeploymentFixtures.active(), "600 ticks without a leader must restore equipment and staged position without executing orders");
                leader.setItemInHand(InteractionHand.MAIN_HAND, token[0]);
                ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配") && StealthTrace.start(leader).startsWith("已开始"), "prepare owner loss after actual arrival");
                launched[0] = tick; phase[0] = 3; return false;
            }
            if (phase[0] == 3) {
                if (tick - launched[0] <= StealthDeployment.WARMUP_TICKS) return false;
                ctx.assertTrue(player.level() == ctx.getLevel() && !player.position().equals(source[0])
                        && EquipmentEscrow.held(player) && BrainProbe.of(unit).legacy("command.held()",Boolean.class),
                        "second authority-loss case must reach its actual destination before equipment reveal");
                leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                phase[0] = 4; return false;
            }
            if (phase[0] == 4) {
                ctx.assertTrue(EquipmentEscrow.held(player) && player.level() == ctx.getLevel() && DeploymentFixtures.active(), "after arrival too: paused, not aborted");
                // Without a leader, local standby uses the Bot's current column. End standby restores the recorded source.
                returnStandby[0] = Staging.localSpectator() ? Staging.nextCell(player) : source[0];
                LeaderArmy.nul().lastHeld -= LeaderArmy.GRACE;
                phase[0] = 40; return false;
            }
            if (phase[0] == 40) {
                ctx.assertTrue(sameInventory(player, original[0]) && !EquipmentEscrow.held(player) && player.level() == Staging.world(leader.level())
                        && player.position().equals(returnStandby[0]) && (!Staging.localSpectator() || player.isSpectator())
                        && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !DeploymentFixtures.active(),
                        "authority lost after arrival must return actual equipment and body to staging without executing orders");
                source[0] = player.position();
                leader.setItemInHand(InteractionHand.MAIN_HAND, token[0]);
                ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配") && StealthTrace.start(leader).startsWith("已开始"), "prepare malformed-journal recovery");
                phase[0] = 5; return false;
            }
            if (phase[0] == 5) {
                if (player.position().equals(source[0])) return false;
                ctx.assertTrue(EquipmentEscrow.held(player) && player.level() == ctx.getLevel(), "arrival before corrupting reveal progress");
                String id = EquipmentEscrow.data(player).task();
                StealthTestClicks.reveal(leader);
                var record = WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(id);
                var member = PearlRecord.members(record).getFirst();
                ctx.assertTrue(record.has("revealRequested") && member.has("manualDelay"), "a real request started the reaction clock");
                member.addProperty("manualDelay", "broken-delay");
                if (Staging.localSpectator()) source[0] = Staging.nextCell(leader);
                phase[0] = 6; return false;
            }
            ctx.assertTrue(!EquipmentEscrow.held(player) && sameInventory(player, original[0]) && player.position().equals(source[0])
                    && BrainProbe.of(unit).legacy("command.held()",Boolean.class) && !DeploymentFixtures.active(), "malformed progress must release cache and recover real gear instead of freezing escrow forever");
            return true;
        });
    }

    /**
     * 显装那一 tick（每兵托管刚清空时）验：ceremony_v2 11-07「显装：托管的东西全部回兵自己的背包（手照原格、盔甲放背包空格），不当场穿上」，
     * stance_v3 §4 隐身投送装备层（隐身期间 脱甲 + 空手，隐身没了才走穿甲那一段）。盔甲每件不在身上、在背包主区 / 快捷栏；全身 41 格与 expected
     * 是同一批东西（只比内容不比格位，手上的东西随后可能被空手收进背包），不丢不重。原「显装当场原格穿回」只剩中止 / 遣散 / 崩服恢复（EquipmentEscrow.restore），
     * 那几项测试照旧按原格验
     */
    static void assertRevealedIntoPack(GameTestHelper ctx, ServerPlayer player, List<ItemStack> expected, List<ItemStack> armour, String who) {
        var worn = new java.util.ArrayList<ItemStack>();
        for (var slot : new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET}) worn.add(player.getItemBySlot(slot));
        for (var piece : armour) {
            if (piece.isEmpty()) continue;
            ctx.assertTrue(worn.stream().noneMatch(w -> ItemStack.matches(w, piece)), "revealed: escrowed armour is not worn on the spot: " + who + " " + id(piece));
            boolean inPack = false;
            for (int i = 0; i < 36; i++) inPack |= ItemStack.matches(player.getInventory().getItem(i), piece);
            ctx.assertTrue(inPack, "revealed: the escrowed armour came back into the soldier's own pack: " + who + " " + id(piece));
        }
        var left = new java.util.ArrayList<ItemStack>();
        for (var stack : Kits.snapshotAll(player)) if (!stack.isEmpty()) left.add(stack);
        var missing = new java.util.ArrayList<String>();
        for (var want : expected) {
            if (want.isEmpty()) continue;
            int at = -1;
            for (int i = 0; i < left.size() && at < 0; i++) if (ItemStack.matches(left.get(i), want)) at = i;
            if (at < 0) missing.add(id(want) + "x" + want.getCount()); else left.remove(at);
        }
        ctx.assertTrue(missing.isEmpty() && left.isEmpty(), "revealed: the same items as before departure, nothing lost or duplicated: " + who
                + " missing=" + missing + " extra=" + left.stream().map(x -> id(x) + "x" + x.getCount()).toList());
    }

    private static String id(ItemStack stack) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static void spawn(GameTestHelper ctx, ServerPlayer owner, int squad) {
        String refusal = Staging.platform(owner);
        ctx.assertTrue(refusal == null, "prepare standby: " + refusal);
        ctx.assertTrue(GtFixtures.troop(Staging.world(owner.level()), Staging.nextCell(owner), 0,
                TroopFixture.SOLDIER, owner.getUUID(), true, squad), "spawn actual staged unit");
    }

    private static List<Map.Entry<String, BotUnit>> units(ServerPlayer owner) {
        return NullArmy.units().entrySet().stream().filter(row -> owner.getUUID().equals(row.getValue().owner))
                .sorted(Map.Entry.comparingByKey()).toList();
    }

    private static ItemStack nullLeaderHorn(GameTestHelper ctx) {
        return Kits.builtinDefault(ctx.getLevel().getServer(), "person:SpokeIsHere.null_leader").stream()
                .filter(stack -> SpokeSupplies.markedHorn(stack) && LeaderArmy.ROOT_KEYED.equals(ArmyToolItem.army(stack)))
                .findFirst().orElseThrow(() -> new AssertionError("missing NULL horn in the standard Spoke kit")).copy();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_deploy", structure = "fakesoldiers-gametest:arena", maxTicks = 1400)
    public void concealedStandThenEquip(GameTestHelper ctx) {
        int[] phase = {0}, launched = {0}, landed = {-1}, requested = {-1};
        Map<String, Vec3> sources = new HashMap<>(), stands = new HashMap<>();
        Map<String, net.minecraft.server.level.ServerLevel> sourceWorlds = new HashMap<>();
        Map<String, List<EquipmentEscrow.Entry>> gear = new HashMap<>();
        Set<String> checked = new java.util.HashSet<>();
        Map<String, Long> revealedAt = new HashMap<>(), woreAt = new HashMap<>();
        LeaderPanelGameTests.run(ctx, "gt_stealth", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) StealthApproachGameTests.clearResidue(ctx);
                if (tick < 3) return false;
                spawn(ctx, leader, 3); spawn(ctx, leader, 4); spawn(ctx, leader, 4);
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), leader.position().add(2, 0, 0),
                        0, GtFixtures.UNDERSCORE, leader.getUUID(), false, -1), "spawn an existing nearby role for automatic stealth dispatch");
                phase[0] = 1; return false;
            }
            if (phase[0] == 1) {
                if (units(leader).size() != 4) return false;
                ctx.assertTrue(NullStrike.job == null, "stealth assignment fixture must not open a portal");
                var previousTransport = NullStrike.settings(leader).transport;
                try {
                    NullStrike.settings(leader).transport = StrikeSettings.Transport.STEALTH;
                    // 出兵页是设置 + 确认页（panel_rules 守则 3）：草稿从真实设置读入，确认格隐身方式下 = 下一步选编队
                    StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                    var panel = (StrikePanel) leader.containerMenu;
                    ctx.assertTrue(PanelFixtures.hint(StrikePanel.Control.DEPLOY_RUN, new PanelSpec.Ctx(leader, 0, panel)).equals("▶ 左键点击 - 保存参数，不出兵或绑定"),
                            "editor only saves deployment parameters");
                    panel.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_RUN), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof StrikePanel saved && saved.view() == StrikePanel.View.MAIN, "save does not assign a batch");
                    // 11-11 起隐身方式没有出兵范围（灰格），号角的范围只来自「分配号角投送」
                    StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                    var stealthPage = (StrikePanel) leader.containerMenu;
                    stealthPage.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE), 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu == stealthPage, "stealth scope cell is blocked and opens no picker");
                    leader.closeContainer();
                } finally { NullStrike.settings(leader).transport = previousTransport; }
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("call"), "nearby role without a bound batch still defaults to recall");
                leader.getEnderChestInventory().setItem(0, new ItemStack(Items.FISHING_ROD));
                PearlRodPanel.openRods(leader);
                leader.containerMenu.clicked(GtFixtures.choice(leader, 0), 0, ClickType.PICKUP, leader);
                var picker = (SquadPanel) leader.containerMenu;
                picker.clicked(PanelFixtures.squadCellIndex(picker, 3), 0, ClickType.PICKUP, leader);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                // v2 珍珠绑定只记编队号、绑定时不占兵（pearl_crew §2）：原「与竿批次重叠拒绝」改为绑定后第 3 队不被占用
                ctx.assertTrue(StagedBots.stagedIn(LeaderArmy.nul(), Set.of(3)).stream().noneMatch(DeploymentReservations::reserved), "a bound v2 rod must not reserve squad 3 before launch");
                var storedHorn = nullLeaderHorn(ctx);
                var instrument = storedHorn.get(DataComponents.INSTRUMENT);
                var marker = storedHorn.get(DataComponents.CUSTOM_DATA).copyTag();
                marker.remove("playerecho_item_lore");
                leader.getEnderChestInventory().setItem(26, storedHorn);
                // 真路径（AC-DEPLOY-SAVED-1 号角手动路径）：隐身方式出兵页「分配号角投送」格 → 隐身选编队页
                var transportBeforeHorn = NullStrike.settings(leader).transport;
                try {
                    NullStrike.settings(leader).transport = StrikeSettings.Transport.STEALTH;
                    StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                    var deployPage = (StrikePanel) leader.containerMenu;
                    int hornCell = PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_ROD);
                    ctx.assertTrue(deployPage.getSlot(hornCell).getItem().is(Items.GOAT_HORN), "stealth deployment page offers the horn assignment entry");
                    deployPage.clicked(hornCell, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu instanceof SquadPanel && SquadPanel.ui(leader).pending.kind().equals("stealth"),
                            "horn assignment entry opens the stealth squad pick: " + leader.containerMenu.getClass().getSimpleName());
                } finally { NullStrike.settings(leader).transport = transportBeforeHorn; }
                var stealthPicker = (SquadPanel) leader.containerMenu;
                stealthPicker.clicked(PanelFixtures.squadCellIndex(stealthPicker, 4), 0, ClickType.PICKUP, leader);
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> {
                    stealthPicker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                    ctx.assertTrue(leader.containerMenu == stealthPicker && StealthDeployment.ready(leader, ContentRegistry.NULL) == 0,
                            "failed horn binding must retain the picker and not claim a prepared batch");
                });
                stealthPicker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                // 守则 7：做完动作回主面板（原来关界面）
                ctx.assertTrue(StealthDeployment.ready(leader, ContentRegistry.NULL) == 2 && leader.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN,
                        "disjoint horn binding must succeed and return to the main panel: ready=" + StealthDeployment.ready(leader, ContentRegistry.NULL) + " screen=" + leader.containerMenu.getClass().getSimpleName());
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "assigned batch switches the horn to stealth deployment");
                var hornLore = LoreAsserts.raw(storedHorn).lines();
                ctx.assertTrue(hornLore.size() <= 3 && hornLore.getFirst().getString().contains("2 名"), "binding must immediately refresh the real stored horn without requiring a blow");
                var updatedMarker=storedHorn.get(DataComponents.CUSTOM_DATA).copyTag();
                updatedMarker.remove("playerecho_item_lore");
                ctx.assertTrue(java.util.Objects.equals(storedHorn.get(DataComponents.INSTRUMENT), instrument)
                        && updatedMarker.equals(marker), "status refresh may update owned description provenance, but must preserve instrument and every other custom field");
                var role = server.getPlayerList().getPlayerByName(GtFixtures.UNDERSCORE.nick());
                var roleUnit = NullArmy.unitOf(role);
                // 人物借 NULL 指挥官兵种的待遇已取消（ontology §1.3、§5.1）：只核这名兵是下划线 Bot 本身
                ctx.assertTrue(roleUnit != null && TroopFixture.of(roleUnit) == null
                        && roleUnit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID(), false),
                        "the nearby caller is the selected Bot in the underscore slot: " + (roleUnit == null ? null : roleUnit.spec));
                var home = leader.position();
                role.teleportTo(ctx.getLevel(), home.x + 8.01, home.y, home.z, Set.of(), 0, 0, false);
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "a bound stealth batch takes priority regardless of role distance");
                role.teleportTo(ctx.getLevel(), home.x + 8, home.y, home.z, Set.of(), 0, 0, false);
                ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "role proximity must not change the bound batch priority");
                role.teleportTo(ctx.getLevel(), home.x + 2, home.y, home.z, Set.of(), 0, 0, false);
                NullStrike.settings(leader).switchTransport(StrikeSettings.Transport.STEALTH);
                StrikePanel.openView(leader, StrikePanel.View.DEPLOYMENT);
                // 11-11 起隐身方式的出兵范围是灰格「出兵范围」（范围 = 号角分配），仍占同一格
                ctx.assertTrue(leader.containerMenu.getSlot(GtFixtures.choice(leader, 5)).getItem().getHoverName().getString().startsWith("出兵范围")
                        && java.util.Arrays.stream(PanelFixtures.layout(StrikePanel.View.DEPLOYMENT)).filter(java.util.Objects::nonNull).noneMatch(c -> c.name().contains("REVEAL")),
                        "the new scope control must not bring back automatic reveal duration");
                var horn = nullLeaderHorn(ctx);
                ctx.assertTrue(SpokeSupplies.markedHorn(horn), "special Dream horn must carry a server-recognized marker");
                leader.getInventory().setItem(9, leader.getMainHandItem().copy());
                leader.setItemInHand(InteractionHand.MAIN_HAND, horn);
                for (var row : units(leader)) {
                    if (LeaderArmy.nul().squadOf(row.getKey()) != 4) continue;
                    var player = server.getPlayerList().getPlayer(row.getValue().id);
                    ctx.assertTrue(player.level() == Staging.world(leader.level()) && (!Staging.localSpectator() || player.isSpectator()),
                            "the assigned unit starts in standby");
                    sources.put(row.getKey(), player.position());
                    sourceWorlds.put(row.getKey(), player.level());
                }
                var result = leader.gameMode.useItem(leader, ctx.getLevel(), horn, InteractionHand.MAIN_HAND);
                ctx.assertTrue(result.consumesAction() && DeploymentFixtures.active() && leader.getCooldowns().isOnCooldown(horn), "vanilla horn acceptance must start stealth deployment and its instrument cooldown");
                HornControl.afterBlow(leader, InteractionHand.MAIN_HAND, horn);
                ctx.assertTrue(horn.getCount() == 1, "horn is reusable and duplicate same-tick callbacks do not consume it");
                for (var row : units(leader)) {
                    if (!sources.containsKey(row.getKey())) continue;
                    var player = server.getPlayerList().getPlayer(row.getValue().id);
                    ctx.assertTrue(player.level() == sourceWorlds.get(row.getKey()) && player.position().equals(sources.get(row.getKey()))
                            && player.hasEffect(MobEffects.INVISIBILITY)
                            && BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class) && EquipmentEscrow.held(player), "unit must first become invisible and held in its original world without immediate teleport");
                    var escrow = EquipmentEscrow.data(player);
                    gear.put(row.getKey(), escrow.items().stream().map(e -> new EquipmentEscrow.Entry(e.slot(), e.stack().copy())).toList());
                    for (var entry : escrow.items()) ctx.assertTrue(EquipmentEscrow.get(player, entry.slot()).isEmpty(), "hidden equipment slot must actually be empty");
                }
                launched[0] = tick; phase[0] = 2; return false;
            }
            int elapsed = tick - launched[0];
            for (var row : units(leader)) {
                if (GtFixtures.UNDERSCORE.slot().equals(row.getValue().spec.placement().account())) continue;
                if (!sources.containsKey(row.getKey())) {
                    ctx.assertTrue(BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class), "pearl-reserved unit must remain staged"); continue;
                }
                var player = server.getPlayerList().getPlayer(row.getValue().id);
                if (elapsed < StealthDeployment.WARMUP_TICKS) {
                    ctx.assertTrue(player.level() == sourceWorlds.get(row.getKey())
                            && player.position().distanceToSqr(sources.get(row.getKey())) < .001
                            && player.hasEffect(MobEffects.INVISIBILITY) && BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class)
                            && EquipmentEscrow.held(player) && player.getDeltaMovement().horizontalDistanceSqr() < .001,
                            "all first 100 ticks must remain invisible, unarmed and motionless in the original world");
                } else if (landed[0] < 0 && player.level() == ctx.getLevel()
                        && player.position().distanceToSqr(sources.get(row.getKey())) > .001) {
                    landed[0] = tick;
                    for (var arriving : units(leader)) if (gear.containsKey(arriving.getKey())) {
                        var body = server.getPlayerList().getPlayer(arriving.getValue().id);
                        ctx.assertTrue(body.level() == ctx.getLevel() && body.position().distanceToSqr(sources.get(arriving.getKey())) > .001
                                && BrainProbe.of(arriving.getValue()).legacy("command.held()",Boolean.class)
                                && EquipmentEscrow.held(body), "actual arrival must precede any reveal or command execution");
                        stands.put(arriving.getKey(), body.position());
                    }
                }
                if (landed[0] >= 0 && requested[0] < 0)
                    ctx.assertTrue(player.position().distanceToSqr(stands.get(row.getKey())) < .001
                            && BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class) && EquipmentEscrow.held(player),
                            "manual batches keep equipment in escrow during the wait for a horn left-click");
            }
            if (landed[0] < 0 || tick-landed[0] < 300) return false;
            if (requested[0] < 0) { StealthTestClicks.reveal(leader); requested[0] = tick; return false; }
            // 显装（作者 11-08：号角左键 = 回出发前的编队仪态）：东西回背包、不当场穿；出发时那一层 脱甲 + 空手 当场去掉，隐身还在就按穿甲那一段一件一件穿回
            for (var row : units(leader)) if (gear.containsKey(row.getKey()) && !checked.contains(row.getKey())) {
                var player = server.getPlayerList().getPlayer(row.getValue().id);
                if (EquipmentEscrow.held(player)) continue;
                for (var entry : gear.get(row.getKey())) if (entry.slot() >= 36 && entry.slot() <= 39) {
                    ctx.assertTrue(EquipmentEscrow.get(player, entry.slot()).isEmpty(), "revealed: armour is not put on in the same tick: " + row.getKey());
                    boolean inPack = false;
                    for (int i = 0; i < 36; i++) inPack |= ItemStack.matches(player.getInventory().getItem(i), entry.stack());
                    ctx.assertTrue(inPack, "the escrowed armour came back into the soldier's own pack: " + row.getKey());
                }
                ctx.assertTrue(!row.getValue().inStealthStance() && player.hasEffect(MobEffects.INVISIBILITY),
                        "horn reveal replaces the departure 仪态 while still invisible: " + row.getKey());
                checked.add(row.getKey());
                revealedAt.put(row.getKey(), (long) tick);
            }
            // 从第一次显装就逐 tick 采样，等最后一人反应完再看会把已穿上的几件记在同一 tick。
            boolean all = true;
            for (var row : units(leader)) if (gear.containsKey(row.getKey())) {
                var player = server.getPlayerList().getPlayer(row.getValue().id);
                for (var entry : gear.get(row.getKey())) if (entry.slot() >= 36 && entry.slot() <= 39) {
                    boolean on = ItemStack.matches(EquipmentEscrow.get(player, entry.slot()), entry.stack());
                    String key = row.getKey() + "#" + entry.slot();
                    if (on && !woreAt.containsKey(key)) {
                        woreAt.put(key, (long) tick);
                        ctx.assertTrue(player.hasEffect(MobEffects.INVISIBILITY), "armour goes back on while still invisible: " + key);
                    }
                    all &= on;
                }
            }
            if (tick - requested[0] <= RevealReaction.MAX_TICKS + 1) return false;
            for (var row : units(leader)) if (gear.containsKey(row.getKey())) {
                var player = server.getPlayerList().getPlayer(row.getValue().id);
                ctx.assertTrue(!BrainProbe.of(row.getValue()).legacy("command.held()",Boolean.class) && !EquipmentEscrow.held(player), "only equipped units may resume original orders");
                ctx.assertTrue(checked.contains(row.getKey()), "every unit must be seen restored once at its reveal tick: " + row.getKey());
            }
            if (!all) {
                ctx.assertTrue(tick - requested[0] < RevealReaction.MAX_TICKS + 400, "after the horn reveal the armour goes back on through the 穿甲 path");
                return false;
            }
            for (var row : units(leader)) if (gear.containsKey(row.getKey())) {
                java.util.List<Long> at = new java.util.ArrayList<>();
                for (var entry : gear.get(row.getKey())) if (entry.slot() >= 36 && entry.slot() <= 39) at.add(woreAt.get(row.getKey() + "#" + entry.slot()));
                long from = revealedAt.get(row.getKey());
                ctx.assertTrue(at.stream().allMatch(t -> t > from + 1), "a random start delay before the first piece: " + at + " revealed at " + from);
                ctx.assertTrue(new java.util.HashSet<>(at).size() == at.size(), "one piece at a time: " + row.getKey() + " " + at);
            }
            ctx.assertTrue(!DeploymentFixtures.active(), "completed batch must release scheduling lock");
            return true;
        });
    }

    /**
     * AC-LAYER-STEALTH-1 ②（作者 11-08）：隐身投送落地、还没吹号角，首领给这一队下仪态 照常（同面板仪态页确认发的 `ceremony posture`）→ 当场显装、出发时那一层去掉，
     * 隐身还在就按穿甲那一段一件一件穿回
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_posture", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void squadPostureReplacesTheDepartureStance(GameTestHelper ctx) {
        int[] phase = {0}, started = {0}, applied = {0}, revealed = {-1};
        Vec3[] source = {null};
        @SuppressWarnings("unchecked") List<ItemStack>[] armour = new List[]{null};
        Map<Integer, Long> woreAt = new HashMap<>();
        LeaderPanelGameTests.run(ctx, "gt_stealth_posture", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick == 0) StealthApproachGameTests.clearResidue(ctx);
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var player = server.getPlayerList().getPlayer(unit.id);
            if (phase[0] == 1) {
                source[0] = player.position();
                armour[0] = new java.util.ArrayList<>();
                for (int slot = 36; slot <= 39; slot++) armour[0].add(EquipmentEscrow.get(player, slot).copy());
                ctx.assertTrue(armour[0].stream().filter(x -> !x.isEmpty()).count() >= 2, "fixture: the soldier wears armour");
                ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配") && StealthTrace.start(leader).startsWith("已开始"), "begin a real stealth deployment");
                ctx.assertTrue(unit.inStealthStance() && EquipmentEscrow.held(player), "departure puts the 仪态 脱甲 + 空手 on");
                started[0] = tick; phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                if (player.level() != ctx.getLevel() || player.position().equals(source[0])
                        || tick - started[0] < StealthDeployment.WARMUP_TICKS + 20) {
                    ctx.assertTrue(tick - started[0] < StealthDeployment.WARMUP_TICKS + 100, "fixture: the batch lands");
                    return false;
                }
                ctx.assertTrue(EquipmentEscrow.held(player) && unit.inStealthStance(), "landed and not revealed: still escrowed, still 脱甲 + 空手");
                var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "ceremony",
                        PostureCommands.postureArgs("posture", SquadScope.of(4), List.of("armor", "on")).toArray(String[]::new)));
                ctx.assertTrue(r.ok(), "the squad 仪态 照常 is accepted: " + r.text());
                applied[0] = tick; phase[0] = 3; return false;
            }
            if (revealed[0] < 0) {
                if (EquipmentEscrow.held(player)) {
                    ctx.assertTrue(tick - applied[0] <= 3, "a new squad 仪态 reveals the escrowed soldier at once, no horn click needed");
                    return false;
                }
                ctx.assertTrue(!unit.inStealthStance() && player.hasEffect(MobEffects.INVISIBILITY), "the departure 仪态 is replaced while still invisible");
                for (var piece : armour[0]) if (!piece.isEmpty()) {
                    boolean inPack = false;
                    for (int i = 0; i < 36; i++) inPack |= ItemStack.matches(player.getInventory().getItem(i), piece);
                    ctx.assertTrue(inPack, "revealed: armour back in the pack, not put on in the same tick");
                }
                revealed[0] = tick; return false;
            }
            boolean all = true;
            for (int i = 0; i < 4; i++) {
                if (armour[0].get(i).isEmpty()) continue;
                boolean on = ItemStack.matches(EquipmentEscrow.get(player, 36 + i), armour[0].get(i));
                if (on && !woreAt.containsKey(i)) {
                    woreAt.put(i, (long) tick);
                    ctx.assertTrue(player.hasEffect(MobEffects.INVISIBILITY), "armour goes back on while still invisible");
                }
                all &= on;
            }
            if (!all) {
                ctx.assertTrue(tick - revealed[0] < 400, "after the squad 仪态 照常 the armour goes back on through the 穿甲 path: worn " + woreAt);
                return false;
            }
            ctx.assertTrue(woreAt.values().stream().allMatch(t -> t > revealed[0] + 1), "a random start delay before the first piece: " + woreAt);
            ctx.assertTrue(new java.util.HashSet<>(woreAt.values()).size() == woreAt.size(), "one piece at a time: " + woreAt);
            SoldierGameTests.log("AC-LAYER-STEALTH-1 ② pass: squad 仪态 revealed at +%d, armour worn at %s", revealed[0] - applied[0], woreAt);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_warmup", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void warmupRevalidatesLandingAndNeverReplaysAfterRestart(GameTestHelper ctx) {
        int[] phase = {0}, started = {0};
        Vec3[] source = {null};
        net.minecraft.core.BlockPos[] obstruction = {null};
        net.minecraft.world.level.block.state.BlockState[] prior = {null};
        @SuppressWarnings("unchecked") List<ItemStack>[] original = new List[]{null};
        LeaderPanelGameTests.run(ctx, "gt_stealth_warm", (leader,tick) -> {
            var server=ctx.getLevel().getServer();
            if(phase[0]==0) {
                if(tick<3)return false;
                spawn(ctx,leader,4);phase[0]=1;return false;
            }
            if(units(leader).size()!=1)return false;
            var unit=units(leader).getFirst().getValue();
            var player=server.getPlayerList().getPlayer(unit.id);
            if(phase[0]==1) {
                source[0]=player.position();original[0]=Kits.snapshotAll(player);
                ctx.assertTrue(StealthTrace.prep(leader,Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(leader).startsWith("已开始"),"begin real warmup transaction");
                var batch=WorldState.root().getAsJsonObject(DeploymentClaims.BATCH_KEY).getAsJsonObject(EquipmentEscrow.data(player).task());
                var site=PearlRecord.members(batch).getFirst().getAsJsonObject("landing");
                obstruction[0]=net.minecraft.core.BlockPos.containing(site.get("x").getAsDouble(),site.get("y").getAsDouble(),site.get("z").getAsDouble());
                prior[0]=ctx.getLevel().getBlockState(obstruction[0]);
                ctx.getLevel().setBlock(obstruction[0],net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(),3);
                started[0]=tick;phase[0]=2;return false;
            }
            if(phase[0]==2) {
                if(tick-started[0]<StealthDeployment.WARMUP_TICKS) {
                    ctx.assertTrue(player.level()==Staging.world(leader.level()) && player.position().equals(source[0]) && EquipmentEscrow.held(player)
                            && BrainProbe.of(unit).legacy("command.held()",Boolean.class),"obstructing a saved landing must not trigger any early transport");return false;
                }
                if(tick-started[0]<StealthDeployment.WARMUP_TICKS+2)return false;
                ctx.assertTrue(!DeploymentFixtures.active() && !EquipmentEscrow.held(player) && sameInventory(player,original[0])
                        && player.level()==Staging.world(leader.level()) && player.position().equals(source[0]) && BrainProbe.of(unit).legacy("command.held()",Boolean.class),
                        "blocked committed landing must roll back actual gear at source instead of choosing a new uncommitted site");
                ctx.getLevel().setBlock(obstruction[0],prior[0],3);
                ctx.assertTrue(StealthTrace.prep(leader,Set.of(4)).startsWith("已分配")
                        && StealthTrace.start(leader).startsWith("已开始"),"prepare another committed warmup");
                try {
                    var field=StealthDeployment.class.getDeclaredField("STARTED");field.setAccessible(true);
                    ((Map<?,?>)field.get(null)).clear();
                } catch(ReflectiveOperationException failure) {throw new RuntimeException(failure);}
                phase[0]=3;return false;
            }
            ctx.assertTrue(!DeploymentFixtures.active() && !EquipmentEscrow.held(player) && sameInventory(player,original[0])
                    && player.level()==Staging.world(leader.level()) && player.position().equals(source[0]) && BrainProbe.of(unit).legacy("command.held()",Boolean.class),
                    "missing process-local clock must recover durable warming state, never replay transport or compare old absolute ticks");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_escrow_native", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void nativeOwnershipAndConflict(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_escrow", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            var original = EquipmentEscrow.snapshot(player);
            ctx.assertTrue(original.size() == 6, "fixture must have actual armor and both hands");
            EquipmentEscrow.hide(player, "fixture", unit.incarnation);
            var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess());
            player.saveWithoutId(saved);
            ((EquipmentEscrow.Holder) player).playerecho$setEscrow(null);
            player.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, ctx.getLevel().registryAccess(), saved.buildResult()));
            ctx.assertTrue(EquipmentEscrow.held(player) && player.getMainHandItem().isEmpty(), "native save must keep escrow and empty inventory atomically");
            var foreign = new ItemStack(Items.DIAMOND_HELMET);
            foreign.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("foreign"));
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, foreign);
            ctx.assertTrue(!EquipmentEscrow.restore(player) && player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD) == foreign,
                    "conflicting new helmet must not be overwritten");
            var blockedWithdraw = Dismissal.withdraw(ctx.getLevel().getServer(), LeaderArmy.nul(), Set.of(4));
            ctx.assertTrue(EquipmentEscrow.data(player).items().size() == 1 && !blockedWithdraw.ok() && blockedWithdraw.text().contains("冲突"),
                    "only conflicting original stays escrowed; dismissal cannot delete it");
            player.getInventory().setItem(34, foreign);
            player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, ItemStack.EMPTY);
            ctx.assertTrue(EquipmentEscrow.restore(player) && EquipmentEscrow.restore(player) && !EquipmentEscrow.held(player), "restoration must be idempotent");
            for (var entry : original) ctx.assertTrue(ItemStack.matches(EquipmentEscrow.get(player, entry.slot()), entry.stack()), "all original stacks must survive native roundtrip and conflicts");
            ctx.assertTrue(player.getInventory().getItem(34) == foreign, "foreign stack must remain independently owned");
            return true;
        });
    }

    /** 作者 11-11「界面和珍珠投送差不多…失败后不要撤掉，手动解绑」：出兵页分配号角 → 号角走隐身；出兵页「解除分配」手动解绑 → 号角回召来，兵原样待命 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_unbind", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void hornAssignAndManualUnbindThroughThePanel(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_stealth_unbind", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var row = units(leader).getFirst();
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(row.getValue().id);
            Vec3 source = player.position();
            var settings = NullStrike.settings(leader);
            var previousTransport = settings.transport;
            try {
                settings.transport = StrikeSettings.Transport.STEALTH;
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                var page = (StrikePanel) leader.containerMenu;
                page.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_ROD), 0, ClickType.PICKUP, leader);
                var picker = (SquadPanel) leader.containerMenu;
                ctx.assertTrue(SquadPanel.ui(leader).pending.kind().equals("stealth"), "horn entry opens the stealth squad pick");
                picker.clicked(PanelFixtures.squadCellIndex(picker, 4), 0, ClickType.PICKUP, leader);
                ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().is(Items.GOAT_HORN), "assign confirm shows the horn it binds to");
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
                ctx.assertTrue(StealthDeployment.ready(leader, ContentRegistry.NULL) == 1 && HornControl.mode(leader, LeaderArmy.nul()).equals("stealth") && !DeploymentReservations.reserved(row.getKey()),
                        "UI assignment binds the horn without locking the soldier (deploy_1206 裁决 5): ready=" + StealthDeployment.ready(leader, ContentRegistry.NULL) + " mode=" + HornControl.mode(leader, LeaderArmy.nul()));
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                page = (StrikePanel) leader.containerMenu;
                var count = page.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.STEALTH_COUNT)).getItem();
                ctx.assertTrue(count.is(Items.NAME_TAG) && count.getHoverName().getString().equals("已分配") && "1 名".equals(LoreAsserts.current(count)), "assigned count is a distinct read-only cell: " + LoreAsserts.dump(count));
                page.clicked(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.STEALTH_CANCEL), 0, ClickType.PICKUP, leader);
                var release = (LeaderChoices) leader.containerMenu;
                ctx.assertTrue(release.getSlot(release.confirmSlot()).getItem().is(Items.SHEARS)
                        && LoreAsserts.text(release.getSlot(release.confirmSlot()).getItem()).contains("号角恢复召来"), "release page states the horn falls back to recall");
                release.clicked(release.confirmSlot(), 0, ClickType.PICKUP, leader);
            } finally { settings.transport = previousTransport; }
            var unit = NullArmy.units().get(row.getKey());
            ctx.assertTrue(StealthDeployment.ready(leader, ContentRegistry.NULL) == 0 && !HornControl.mode(leader, LeaderArmy.nul()).equals("stealth"), "manual unbind clears the horn batch: mode=" + HornControl.mode(leader, LeaderArmy.nul()));
            ctx.assertTrue(unit != null && unit.command.held() && !DeploymentReservations.reserved(row.getKey()) && !EquipmentEscrow.held(player)
                    && player.position().equals(source) && player.level() == Staging.world(leader.level()), "the unbound soldier stays staged as before assignment");
            ctx.assertTrue(leader.containerMenu instanceof StrikePanel sp && sp.view() == StrikePanel.View.MAIN, "unbind returns to the main panel (rule 7)");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stealth_failure", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void rejectUnsafeAndFailedSave(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_stealth_bad", (leader, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                spawn(ctx, leader, 4); phase[0] = 1; return false;
            }
            if (units(leader).size() != 1) return false;
            var unit = units(leader).getFirst().getValue();
            var player = ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
            var before = Kits.snapshotAll(player);
            Vec3 source = player.position(), center = leader.position();
            ctx.assertTrue(StealthTrace.prep(leader, Set.of(4)).startsWith("已分配"), "prepare one unit");
            leader.teleportTo(ctx.getLevel(), center.x, center.y + 30, center.z, Set.of(), 0, 0, false);
            String unsafe = StealthTrace.start(leader);
            leader.teleportTo(ctx.getLevel(), center.x, center.y, center.z, Set.of(), 0, 0, false);
            ctx.assertTrue(unsafe.contains("安全站位不足") && player.position().equals(source) && !EquipmentEscrow.held(player), "unsafe target must refuse whole batch without touching unit");
            LeaderPanelGameTests.rejectWorldWrites(ctx, () -> {
                ctx.assertTrue(StealthTrace.start(leader).contains("保存失败"), "write-ahead failure must reject");
                var after = Kits.snapshotAll(player);
                ctx.assertTrue(player.position().equals(source) && java.util.stream.IntStream.range(0, before.size()).allMatch(i -> ItemStack.matches(before.get(i), after.get(i)))
                        && !EquipmentEscrow.held(player), "failed journal save must leave real equipment and position untouched");
                ctx.assertTrue(StealthDeployment.cancelPrepared(leader, ContentRegistry.NULL).contains("保存失败") && StealthDeployment.ready(leader, ContentRegistry.NULL) == 1, "failed cancellation must retain original reservation");
            });
            ctx.assertTrue(StealthDeployment.cancelPrepared(leader, ContentRegistry.NULL).startsWith("已解除") && !DeploymentReservations.reserved(player.getName().getString()), "successful cancel releases claim");
            ItemStack ordinary = new ItemStack(Items.GOAT_HORN);
            ctx.assertTrue(!SpokeSupplies.markedHorn(ordinary), "ordinary horn must never gain deployment powers");
            var horn = nullLeaderHorn(ctx);
            var sameTone = horn.copy(); sameTone.remove(DataComponents.CUSTOM_DATA);
            ctx.assertTrue(!SpokeSupplies.markedHorn(sameTone), "same Dream instrument alone must not grant ability");
            var token = leader.getMainHandItem().copy();
            leader.getInventory().clearContent(); leader.setItemInHand(InteractionHand.MAIN_HAND, horn); leader.setShiftKeyDown(true);
            HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, horn);
            ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("call"), "no role must default to recall even without a token");
            leader.getInventory().setItem(9, token);
            var beforePreferences = HornControl.preferences(leader).deepCopy();
            ctx.assertTrue(HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, horn) == net.minecraft.world.InteractionResult.PASS,
                    "sneaking must allow the native blow instead of switching modes");
            ctx.assertTrue(HornControl.preferences(leader).equals(beforePreferences) && !leader.getCooldowns().isOnCooldown(horn), "automatic purpose must not write settings or install a cooldown");
            var description = LoreAsserts.raw(horn).lines();
            ctx.assertTrue(description.stream().map(net.minecraft.network.chat.Component::getString).toList().equals(List.of(
                    "右键 召来 _________", "左键 穿甲｜隐身投送：未分配", "出兵设置 可分配待命编队"))
                    && description.stream().noneMatch(line -> line.getStyle().isItalic()),
                    "unassigned horn must describe its actual automatic purpose in three non-italic lines");
            HornControl.beforeUse(leader, InteractionHand.OFF_HAND, horn);
            ctx.assertTrue(HornControl.mode(leader, LeaderArmy.nul()).equals("call"), "offhand must not switch ability");
            HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, horn);
            leader.setShiftKeyDown(false);
            return true;
        });
    }
}
