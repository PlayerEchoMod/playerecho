package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import io.github.noncontextual.playerecho.boss.SummonStaging;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.EntryFixtures;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.BotPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.boss.CustomFactions;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

public final class SummonV2GameTests {
    private static final String MAFIA = "preset:troop:mafia_untrimmed.ashswagg";
    private static final String WEMMBU = "preset:person:Wemmbu.kingdoms";
    private static final String JAMATO = "preset:person:JamatoP.null_leader";

    @GameTest(environment = "fakesoldiers-gametest:ac_custom_faction", structure = "fakesoldiers-gametest:arena", maxTicks = 450)
    public void customFactionSummonsItsOwnHostileArmy(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_summon_custom";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(12.5, 1, 12.5), 0);
        List<String> members = List.of(WEMMBU, MAFIA);
        boolean[] submitted = {false};
        boolean[] submittedOwn = {false};
        String[] enemyId = {null};
        ctx.failIfEver(() -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            try {
                if (!submitted[0]) {
                    CommandGameTests.op(player, true);
                    player.setInvulnerable(true);
                    CommandGameTests.run(player.createCommandSourceStack(), "pecho summon");
                    var squadDraft = FactionTemplateLoader.emptySquad();
                    for (String ref : members) squadDraft = squadDraft.update(Position.bot(ref, 1));
                    var template = fixture(UUID.randomUUID(), "混编测试", 1, JAMATO);
                    template = template.withSquad(0, squadDraft.update(template.squads().getFirst().commander()));
                    ctx.assertTrue(CustomFactions.save(player.getUUID(), null, template), "save the mixed roster");
                    clickNamed(ctx, player, "管理军队");
                    clickNamed(ctx, player, template.name());
                    clickNamed(ctx, player, "阵营技能");
                    clickNamed(ctx, player, "生物轨道炮");
                    clickNamed(ctx, player, "返回");
                    clickNamed(ctx, player, "保存");
                    var faction = CustomFactions.list(player.getUUID()).getFirst();
                    enemyId[0] = faction.army();
                    var squad = faction.squads().getFirst();
                    ctx.assertTrue(squad.positions().stream().filter(row -> !row.leads()).map(row -> row.value().bot()).toList().equals(members)
                            && JAMATO.equals(squad.commander().value().bot()) && squad.size() == 3,
                            "save the two ordered Bot rows and their leader");
                    io.github.noncontextual.playerecho.ui.SummonPanel.open(player);
                    clickNamed(ctx, player, template.name());
                    Slot summon = named(player, "在面前召唤");
                    ctx.assertTrue(summon != null && summon.getItem().is(Items.ENDER_EYE), "new enemy army action");
                    player.containerMenu.clicked(summon.index, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(player.containerMenu != player.inventoryMenu, "summon keeps the page open (STAYOPEN1212)");
                    ctx.assertTrue(LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID())) == null, "custom summon never creates a personal army");
                    submitted[0] = true;
                    return;
                }
                LeaderArmy army = LeaderArmy.byId(enemyId[0]);
                List<ServerPlayer> bots = deployedBots(server, army);
                if (bots.size() < 3) return;
                ctx.assertTrue(bots.size() == 3 && NullArmy.strength(army) == 3, "exactly three active bots share one army");
                ctx.assertTrue(!army.ledBy(player.getUUID()), "the summoner does not control the enemy army");
                ctx.assertTrue(army.token().allows("mobOrbital") && army.token().allows(io.github.noncontextual.playerecho.kits.Abilities.MOB_ORBITAL),
                        "selected skill must be available to the army");
                ctx.assertTrue(!army.skillReady("tntMinecart", server.getTickCount()) && !army.token().allows("witherCannon"),
                        "unselected skills cannot enter the automatic fallback");
                ServerPlayer leader = bots.stream().filter(bot -> bot.getUUID().equals(army.leader)).findFirst().orElse(null);
                ctx.assertTrue(leader != null && JAMATO.equals(NullArmy.unitOf(leader).spec.bot())
                                && NullArmy.unitOf(leader).spec.placement().leader(),
                        "the selected Bot leads the enemy army");
                ctx.assertTrue(bots.stream().allMatch(bot -> MaceKit.isEnemy(bot, player) && !Relations.friendly(bot, player)),
                        "all three Bots treat the summoner as an enemy");
                assertRoster(ctx, player, CustomFactions.list(player.getUUID()).getFirst(),
                        bots.stream().map(NullArmy::unitOf).toList(), 3);
                ctx.assertTrue(Set.copyOf(bots.stream().map(p -> NullArmy.unitOf(p).spec.kit()).toList())
                        .equals(Set.of("person:Wemmbu.kingdoms", "troop:mafia_untrimmed.ashswagg", "person:JamatoP.null_leader")), "each selected Bot receives its equipment");
                if (!submittedOwn[0]) {
                    assertInstantArrival(ctx, bots);
                    claimDev(ctx, player);
                    rightClickNamed(ctx, player, "生成");
                    clickNamed(ctx, player, "添加卡");
                    pickBot(ctx, player, GtFixtures.SLICEE.bot());
                    clickNamed(ctx, player, "生成 1 名");
                    submittedOwn[0] = true;
                    return;
                }
                LeaderArmy personal = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
                ServerPlayer own = stagedBot(server, personal);
                if (own == null) return;
                assertCard(ctx, player, NullArmy.unitOf(own), GtFixtures.SLICEE.bot());
                ctx.assertTrue(BotSpawning.release(server, own.getScoreboardName(), ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 12.5)), 0, null),
                        "the Dev army deploys separately");
                ctx.assertTrue(!own.isAlliedTo(leader) && MaceKit.isEnemy(own, leader) && MaceKit.isEnemy(leader, own),
                        "the enemy army and the summoner's separately created army are mutual enemies");
                removeArmy(server, enemyId[0]);
                cleanup(server, player);
                CritFixGameTests.kill(ctx, name);
                ctx.succeed();
            } catch (RuntimeException failure) {
                removeArmy(server, enemyId[0]);
                cleanup(server, player);
                CritFixGameTests.kill(ctx, name);
                throw failure;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_role_skills", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void roleplayUsesTheSameSkillsAsTheBotLeader(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var template = fixture(UUID.randomUUID(), "技能验收", 1, JAMATO).withFactionSkills(List.of("mobOrbital"));
        LeaderPanelGameTests.run(ctx, "gt_role_skills", (player, tick) -> {
            if (tick == 0) {
                CommandGameTests.op(player, true);
                ctx.assertTrue(CustomFactions.save(player.getUUID(), null, template), "save the restricted template");
                io.github.noncontextual.playerecho.ui.SummonPanel.open(player);
                clickNamed(ctx, player, template.name());
                clickNamed(ctx, player, "亲自担任首领");
                return false;
            }
            var army = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
            ctx.assertTrue(army != null && Tokens.carries(player, army.faction), "roleplay grants the personal token");
            var sub = commanded(army).stream().filter(a -> a != army).findFirst().orElse(null);
            if (sub == null || sub.holder() == null) return false;
            int token = findToken(player, army.faction);
            ctx.assertTrue(token >= 0, "roleplay token in hotbar");
            player.getInventory().setSelectedSlot(token);
            ctx.assertTrue(army.faction.equals(Tokens.handArmy(player)), "select the role even with another token in inventory");
            for (var key : FactionTemplate.FACTION_SKILLS) {
                boolean expected = key.equals("mobOrbital");
                ctx.assertTrue(army.token().allows(key) == expected && sub.token().allows(key) == expected,
                        "the player and Bot leader share the template permission for " + key);
                ctx.assertTrue(LeaderArmy.offers(Tokens.handArmy(player), key) == expected,
                        "held token exposes only its own army's skill " + key);
            }
            cleanup(server, player);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_dev_totem_armies", structure = "fakesoldiers-gametest:arena", maxTicks = 450)
    public void twoDevTotemsOwnHostileArmies(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String first = "gt_dev_one", second = "gt_dev_two";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, first, new Vec3(10.5, 1, 8.5), 0);
        CritFixGameTests.spawn(ctx, second, new Vec3(24.5, 1, 8.5), 0);
        boolean[] submitted = {false};
        boolean[] cleaned = {false};
        int[] customSlot = {-1};
        String[] customRef = {null};
        int[] botNo = {0};
        ctx.failIfEver(() -> {
            if (cleaned[0]) return;
            ServerPlayer a = server.getPlayerList().getPlayerByName(first), b = server.getPlayerList().getPlayerByName(second);
            if (a == null || b == null || a.tickCount < 2 || b.tickCount < 2) return;
            try {
                String aId = FactionDefs.personalArmy(a.getUUID()), bId = FactionDefs.personalArmy(b.getUUID());
                if (!submitted[0]) {
                    ctx.assertTrue(!Tokens.claimDev(a), "a non-admin cannot claim the Dev totem");
                    for (ServerPlayer player : List.of(a, b)) {
                        CommandGameTests.op(player, true);
                        claimDev(ctx, player);
                        String armyId = FactionDefs.personalArmy(player.getUUID());
                        int token = findToken(player, armyId);
                        ctx.assertTrue(token >= 0, "a claimed token with this player's army was delivered");
                        var inventory = player.getInventory();
                        ctx.assertTrue(inventory.getItem(token).getHoverName().getString().equals("The Totem of " + player.getScoreboardName()),
                                "the item was named on claim");
                        inventory.setSelectedSlot(token);
                        SquadPanel.openAssign(player); // DEVICON1213
                        ctx.assertTrue(player.containerMenu instanceof SquadPanel, "the Dev army's squad list opens: " + player.containerMenu);
                        player.closeContainer();
                        StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
                        var army = LeaderArmy.byId(armyId);
                        ctx.assertTrue(player.containerMenu instanceof StrikePanel && StrikePanel.mainTitle(army).equals("The Totem of " + player.getScoreboardName()),
                                "the Dev panel title contains only the holder's totem name: " + player.containerMenu + " / " + StrikePanel.mainTitle(army));
                        ctx.assertTrue(player.containerMenu.slots.stream().filter(slot -> slot.container instanceof net.minecraft.world.SimpleContainer)
                                        .map(Slot::getItem).filter(stack -> stack.isEmpty() || stack.is(Items.BLACK_STAINED_GLASS_PANE))
                                        .noneMatch(stack -> stack.hasFoil()),
                                "no empty Dev panel cell has a highlight");
                        ctx.assertTrue(army.preset().id().equals("dev") && army.preset().troops().isEmpty()
                                        && army.preset().persons().isEmpty() && army.preset().leaderKits().isEmpty(),
                                "the personal army has its own era and roster");
                        ctx.assertTrue(Roster.of(army, player).unrestricted(), "the matching totem unlocks the full Bot roster");
                        ctx.assertTrue(!Roster.of(army, player == a ? b : a).unrestricted(), "another player cannot use this roster");
                        for (String feature : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER)
                            ctx.assertTrue(army.token().allows(feature), "the Dev army exposes " + feature);
                        ctx.assertTrue(inventory.getNonEquipmentItems().stream().noneMatch(ArmyToolItem::isTool), "claiming the Dev totem gives only the totem (G3.1)");
                    }
                    customSlot[0] = GtFixtures.newKit(server, a.getUUID());
                    ctx.assertTrue(customSlot[0] >= 0 && KitDrafts.set(server, a.getUUID(), customSlot[0], List.of(new ItemStack(Items.DIAMOND_SWORD)))
                            && KitIcons.rename(server, a.getUUID(), customSlot[0], "Dev 自建测试"), "create a saved custom kit");
                    customRef[0] = Kits.spawnRef(Kits.list(server, a.getUUID()).get(customSlot[0]));
                    botNo[0] = EntryFixtures.add(a.getUUID(), EntryStore.BOTS, new BotEntries.Bot("Dev 自建测试", null, "preset:alnum",
                            new com.google.gson.JsonPrimitive(customRef[0]), new com.google.gson.JsonPrimitive("preset:null"), "preset:neutral", "preset:troop:null_commander"));
                    ctx.assertTrue(botNo[0] > 0, "create a saved custom Bot");
                    rightClickNamed(ctx, a, "生成");
                    clickNamed(ctx, a, "添加卡");
                    GtFixtures.chooseBot(ctx, a, "Dev 自建测试");
                    int tokenSlot = findToken(a, aId);
                    ItemStack token = a.getInventory().removeItemNoUpdate(tokenSlot);
                    try {
                        clickNamed(ctx, a, "生成 1 名");
                        ctx.assertTrue(a.containerMenu == a.inventoryMenu, "losing the Dev token closes the open generation page");
                    } finally {
                        a.getInventory().setItem(tokenSlot, token);
                    }
                    StrikeInteractions.onUseItem(a, ctx.getLevel(), InteractionHand.MAIN_HAND);
                    rightClickNamed(ctx, a, "生成");
                    clickNamed(ctx, a, "清空本次");
                    clickNamed(ctx, a, "添加卡");
                    GtFixtures.chooseBot(ctx, a, "Dev 自建测试");
                    clickNamed(ctx, a, "生成 1 名");
                    rightClickNamed(ctx, b, "生成");
                    clickNamed(ctx, b, "添加卡");
                    pickBot(ctx, b, GtFixtures.SLICEE.bot());
                    clickNamed(ctx, b, "生成 1 名");
                    submitted[0] = true;
                    return;
                }
                LeaderArmy armyA = LeaderArmy.byId(aId), armyB = LeaderArmy.byId(bId);
                List<ServerPlayer> botsA = deployedBots(server, armyA), botsB = deployedBots(server, armyB);
                ServerPlayer botA = stagedBot(server, armyA), botB = stagedBot(server, armyB);
                if (botA == null || botB == null) return;
                ctx.assertTrue(a.getUUID().equals(armyA.holder()) && b.getUUID().equals(armyB.holder()),
                        "both holders are registered after the token scan");
                assertCard(ctx, a, NullArmy.unitOf(botA), "custom:" + botNo[0]);
                assertCard(ctx, b, NullArmy.unitOf(botB), GtFixtures.SLICEE.bot());
                ctx.assertTrue(customRef[0].equals(NullArmy.unitOf(botA).spec.kit())
                                && botA.getInventory().getNonEquipmentItems().stream().anyMatch(item -> item.is(Items.DIAMOND_SWORD)),
                        "the Dev picker equips the saved custom kit in staging");
                ctx.assertTrue(GtFixtures.SLICEE.kit().equals(NullArmy.unitOf(botB).spec.kit()), "the selected Bot receives its kit");
                ctx.assertTrue(BotSpawning.release(server, botA.getScoreboardName(), ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 11.5)), 0, null)
                        && BotSpawning.release(server, botB.getScoreboardName(), ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5, 1, 11.5)), 0, null),
                        "both personal armies can deploy their staged Bots");
                ctx.assertTrue(a.getUUID().equals(armyA.leader) && b.getUUID().equals(armyB.leader), "each owner leads their own army");
                ctx.assertTrue(!aId.equals(bId) && !armyA.sameHolder(armyB), "distinct armies belong to distinct players");
                ctx.assertTrue(!botA.isAlliedTo(botB) && MaceKit.isEnemy(botA, botB) && MaceKit.isEnemy(botB, botA),
                        "bots in the two armies are mutual enemies");
                ctx.assertTrue(!MaceKit.isEnemy(botA, a) && !MaceKit.isEnemy(botB, b), "each bot respects its own leader");
                ctx.assertTrue(stageDraft(a, armyA, "custom:" + botNo[0], 1) == 1, "queue another custom Bot before cleanup");
                io.github.noncontextual.playerecho.deploy.NullStrike.settings(a, armyA).clearGeneration();
                ctx.assertTrue(io.github.noncontextual.playerecho.deploy.NullStrike.saveArmySettings(a, armyA),
                        "release the saved draft's reference to the test Bot");
                cleanup(server, a);
                cleanup(server, b);
                ctx.assertTrue(EntryFixtures.delete(a.getUUID(), EntryStore.BOTS, botNo[0]) == 0,
                        "delete the test Bot after cancelling generation " + EntryStore.usage(a.getUUID(), EntryStore.BOTS, botNo[0]));
                botNo[0] = 0;
                ctx.assertTrue(KitDrafts.delete(server, a.getUUID(), customSlot[0]), "delete the custom Kit after cancelling pending generation");
                CritFixGameTests.kill(ctx, first);
                CritFixGameTests.kill(ctx, second);
                cleaned[0] = true;
                ctx.runAfterDelay(4, () -> {
                    ctx.assertTrue(NullArmy.strength(armyA) == 0, "the cancelled batch cannot spawn a Bot after its Kit is deleted");
                    ctx.succeed();
                });
            } catch (RuntimeException failure) {
                cleanup(server, a);
                cleanup(server, b);
                if (botNo[0] > 0) EntryFixtures.delete(a.getUUID(), EntryStore.BOTS, botNo[0]);
                if (customSlot[0] >= 0) KitDrafts.delete(server, a.getUUID(), customSlot[0]);
                CritFixGameTests.kill(ctx, first);
                CritFixGameTests.kill(ctx, second);
                throw failure;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_dev_totem_catalog", structure = "fakesoldiers-gametest:arena", maxTicks = 250)
    public void devGenerationUsesTheBotCatalogOrder(GameTestHelper ctx) {
        String name = "gt_dev_catalog";
        var server = ctx.getLevel().getServer();
        CritFixGameTests.spawn(ctx, name, new Vec3(12.5, 1, 12.5), 0);
        ctx.failIfEver(() -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            CommandGameTests.op(player, true);
            try {
                // 总览里同一 XXX 的多条折成一格，占第一条的位置（PanelList.listed）
                var entries = PresetCatalog.catalog(player.getUUID(), EntryStore.BOTS);
                var seen = new java.util.HashSet<String>();
                var expected = entries.stream().filter(e -> seen.add(e.family())).map(e -> e.key().id()).toList();
                claimDev(ctx, player);
                rightClickNamed(ctx, player, "生成");
                clickNamed(ctx, player, "添加卡");
                var picker = (BotPanel) player.containerMenu;
                var shown = catalogCards(picker);
                ctx.assertTrue(!shown.isEmpty() && shown.equals(expected.subList(0, shown.size())),
                        "generation starts with the Bot catalog in order");
                ctx.assertTrue(picker.slots.stream().noneMatch(slot -> LoreAsserts.lines(slot.getItem()).stream()
                                .anyMatch(line -> line.startsWith("本次可生成："))) && named(player, "军队预设") != null,
                        "the Bot tab has navigation to the faction presets and no preset cards");
                var catalog = new java.util.ArrayList<String>();
                do {
                    catalog.addAll(catalogCards(picker));
                    ctx.assertTrue(catalog.size() <= expected.size(), "Bot catalog must wrap after the last page");
                    clickNamed(ctx, player, io.github.noncontextual.playerecho.ui.PanelClick.nextLabel().getString());
                } while (picker.page() != 0);
                int diff = 0;
                while (diff < Math.min(catalog.size(), expected.size()) && catalog.get(diff).equals(expected.get(diff))) diff++;
                ctx.assertTrue(catalog.equals(expected), "all pages follow the Bot definitions, including Wraith variants: shown " + catalog.size() + " expected " + expected.size()
                        + " first difference at " + diff + ": " + catalog.subList(diff, Math.min(catalog.size(), diff + 3)) + " vs " + expected.subList(diff, Math.min(expected.size(), diff + 3)));
                ctx.succeed();
            } finally {
                cleanup(server, player);
                CritFixGameTests.kill(ctx, name);
            }
        });
    }

    private static List<String> catalogCards(BotPanel panel) {
        return java.util.stream.IntStream.range(0, PanelClick.LIST).mapToObj(slot -> io.github.noncontextual.playerecho.ui.PanelFixtures.shownRef(panel, slot))
                .filter(java.util.Objects::nonNull).toList();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_custom_faction_ally", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void aCustomArmyCanJoinTheSummonersNull(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_summon_ally";
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(12.5, 1, 12.5), 0);
        String[] ids = new String[2];
        ctx.failIfEver(() -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            try {
                if (!Tokens.carries(player, "null")) {
                    CommandGameTests.op(player, true);
                    player.setInvulnerable(true);
                    ctx.assertTrue(GtFixtures.claim(player, "null", "spoke", "person:SpokeIsHere.null_leader") == null, "lead NULL");
                    return;
                }
                if (!LeaderArmy.nul().ledBy(player.getUUID()) || player.tickCount < 30) return;
                if (ids[0] == null) {
                    ctx.assertTrue(io.github.noncontextual.playerecho.army.GtBot.select(null, TroopFixture.SOLDIER.bot, null, null, null, null, 3)
                            .member(ctx.getLevel(), ctx.absoluteVec(new Vec3(4.5, 1, 4.5)), 0, Position.bot(TroopFixture.SOLDIER.bot, 1), false), "one NULL soldier");
                    UUID id = UUID.randomUUID();
                    var template = new FactionTemplate(id.toString(), "同盟测试", FactionDefs.customArmy(id), List.of(),
                            List.of(FactionTemplateLoader.emptySquad().update(Position.bot("preset:person:Agyl.base", 1))), new com.google.gson.JsonObject(), null);
                    ctx.assertTrue(CustomFactions.save(player.getUUID(), null, template), "save the one-Bot army");
                    var saved = CustomFactions.list(player.getUUID()).getFirst();
                    var receipt = SummonRequests.summonCustom(player, saved.id());
                    ctx.assertTrue(receipt == null, "summon: " + receipt);
                    ids[0] = saved.army();
                    ids[1] = saved.id();
                    return;
                }
                var guests = deployedBots(server, LeaderArmy.byId(ids[0]));
                var own = deployedBots(server, LeaderArmy.nul());
                if (guests.isEmpty() || own.isEmpty() || player.tickCount < 80) return;
                ServerPlayer agyl = guests.getFirst(), soldier = own.getFirst();
                var seen = new java.util.LinkedHashMap<String, String>();
                var groups = BossSummons.Alliance.values();
                for (var pair : List.of(new BossSummons.Alliance[]{groups[0], groups[0]}, new BossSummons.Alliance[]{groups[1], groups[0]},
                        new BossSummons.Alliance[]{groups[2], groups[2]}, new BossSummons.Alliance[]{groups[2], groups[3]})) {
                    BossSummons.setAlliance(ids[1], pair[0]);
                    BossSummons.setAlliance("spokeishere", pair[1]);
                    seen.put(pair[0] + "/" + pair[1], (MaceKit.isEnemy(agyl, player) ? "1" : "0") + (MaceKit.isEnemy(agyl, soldier) ? "1" : "0")
                            + (MaceKit.isEnemy(soldier, agyl) ? "1" : "0") + (Relations.of(LeaderArmy.byId(ids[0]), player).hostile() ? "1" : "0")
                            + (Relations.of(player, agyl).hostile() ? "1" : "0"));
                }
                ctx.assertTrue(seen.toString().equals("{FFA/FFA=11111, PLAYER/FFA=00000, RED/RED=00000, RED/BLUE=11111}"),
                        "hostile flags agyl>player agyl>soldier soldier>agyl army>player player>agyl: " + seen);
                clearAlly(server, player, ids);
                CritFixGameTests.kill(ctx, name);
                ctx.succeed();
            } catch (RuntimeException failure) {
                clearAlly(server, player, ids);
                CritFixGameTests.kill(ctx, name);
                throw failure;
            }
        });
    }

    private static void clearAlly(MinecraftServer server, ServerPlayer player, String[] ids) {
        if (ids[1] != null) BossSummons.setAlliance(ids[1], BossSummons.Alliance.FFA);
        BossSummons.setAlliance("spokeishere", BossSummons.Alliance.FFA);
        removeArmy(server, ids[0]);
        Dismissal.disband(server, LeaderArmy.nul());
        cleanup(server, player);
    }

    private static FactionTemplate fixture(UUID id, String label, int n, String ref) {
        var squad = FactionTemplateLoader.emptySquad().update(Position.bot(MAFIA, n))
                .update(Position.leader("lead", ref, null, null));
        return new FactionTemplate(id.toString(), label, FactionDefs.customArmy(id), List.of(), List.of(squad), new com.google.gson.JsonObject(), null);
    }


    @GameTest(environment = "fakesoldiers-gametest:ac_dev_totem_presets", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void devPresetsDeployToTheHoldersArmy(GameTestHelper ctx) {
        String name = "gt_dev_presets";
        var server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(12.5, 1, 12.5), 0);
        var spoke = FactionTemplateLoader.builtin("spokeishere");
        var custom = fixture(UUID.randomUUID(), "自定义友军", 2, WEMMBU);
        int[] phase = {0};
        int originalCap = io.github.noncontextual.playerecho.unit.UnitCap.get();
        ctx.failIfEver(() -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            LeaderArmy army = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
            try {
                if (phase[0] == 0) {
                    CommandGameTests.op(player, true);
                    player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                    ctx.assertTrue(CustomFactions.save(player.getUUID(), null, custom), "custom faction saved for the holder");
                    claimDev(ctx, player);
                    rightClickNamed(ctx, player, "生成");
                    clickNamed(ctx, player, "添加卡");
                    clickNamed(ctx, player, "军队预设");
                    Slot card = named(player, spoke.name());
                    ctx.assertTrue(card != null && LoreAsserts.lines(card.getItem()).contains("编队数量：" + spoke.squads().size()),
                            "the Spoke preset shows its squad count");
                    clickNamed(ctx, player, spoke.name());
                    Slot formation = named(player, spoke.name());
                    ctx.assertTrue(formation != null && LoreAsserts.lines(formation.getItem()).contains("类别：编成"),
                            "the faction preset is one 编成 row on the generation page");
                    confirmGeneration(ctx, player);
                    phase[0]++;
                    return;
                }
                // generation_1206 G2.4：带首领的那一队进各自的从属军，按总指挥军加它的从属军数
                var commanded = commanded(army);
                List<ServerPlayer> bots = commanded.stream().flatMap(a -> deployedBots(server, a).stream()).toList();
                // protocols_1217 §2：预备 = count − field，生成时在场的是各行 field；待命按 ontology §9.4 公式（行里写了 staged 的照写的）
                int reserve = spoke.squads().stream().flatMap(s -> s.positions().stream()).mapToInt(row -> row.count() - row.field()).sum();
                int standby = spoke.squads().stream().flatMap(s -> s.positions().stream()).mapToInt(SummonV2GameTests::standby).sum();
                int members = spoke.size() - reserve + standby;
                int staged = commanded.stream().mapToInt(StagedBots::stagedCount).sum(), pending = commanded.stream().mapToInt(a -> StagedBots.stagedPending(a, null)).sum();
                if (server.getTickCount() % 100 == 0)
                    SoldierGameTests.log("dev presets phase %d: field %d of %d, staged %d of %d, pending %d", phase[0], bots.size(), spoke.size() - reserve, staged, standby, pending);
                if (bots.size() < spoke.size() - reserve + (phase[0] == 2 ? 2 : 0)) return;
                if (staged != standby || pending != 0) return;
                ctx.assertTrue(player.getUUID().equals(army.leader) && bots.stream()
                        .allMatch(bot -> Relations.friendly(bot, player) && !MaceKit.isEnemy(bot, player)),
                        "all deployed presets belong to the holder and treat the holder as friendly");
                var roster = NullArmy.units().values().stream().filter(u -> !u.standalone() && commanded.contains(LeaderArmy.ofUnit(u))).toList();
                var original = roster.stream().filter(u -> spoke.id().equals(u.spec.placement().address().template())).toList();
                assertRoster(ctx, player, spoke, original, members);
                if (phase[0] == 1) {
                    ctx.assertTrue(roster.size() == members, "the Spoke template fills exactly its own rows: " + roster.size() + " of " + members);
                    ctx.assertTrue(!BossSummons.isActive("spokeishere"), "the Spoke preset did not summon a hostile Boss");
                    io.github.noncontextual.playerecho.unit.UnitCap.set(NullArmy.count() + 2);
                    rightClickNamed(ctx, player, "生成");
                    clickNamed(ctx, player, "清空本次");
                    clickNamed(ctx, player, "添加卡");
                    clickNamed(ctx, player, "军队预设");
                    clickNamed(ctx, player, custom.name());
                    confirmGeneration(ctx, player);
                    phase[0]++;
                    return;
                }
                var added = roster.stream().filter(u -> custom.id().equals(u.spec.placement().address().template())).toList();
                ctx.assertTrue(roster.size() == members + 2, "the second template stops at UnitCap: " + roster.size() + " of " + (members + 2));
                assertRoster(ctx, player, custom, added, 2);
                ctx.assertTrue(added.stream().anyMatch(u -> u.spec.placement().leader() && WEMMBU.equals(u.spec.bot()))
                        && added.stream().anyMatch(u -> MAFIA.equals(u.spec.bot()) && u.spec.placement().address().index() == 0),
                        "reserve the leader and admit the first member");
                assertInstantArrival(ctx, bots.stream().filter(p -> added.contains(NullArmy.unitOf(p))).toList());
                finishPresetTest(ctx, server, player, name, originalCap);
                ctx.succeed();
            } catch (RuntimeException failure) {
                finishPresetTest(ctx, server, player, name, originalCap);
                throw failure;
            }
        });
    }

    /** ontology §9.4 的维持待命数：min(剩余 − 在场, ⌈1.5 × 维持在场⌉ − 在场)，下限 0；行里写了 staged 用写的 */
    private static int standby(Position row) {
        if (row.leads()) return 0;
        if (row.value().staged() != null) return row.value().staged();
        return Math.max(0, Math.min(row.count() - row.field(), (int) Math.ceil(1.5 * row.field()) - row.field()));
    }

    private static boolean longInvisibility(ItemStack stack) {
        var contents = stack.get(net.minecraft.core.component.DataComponents.POTION_CONTENTS);
        if (stack.getItem() instanceof net.minecraft.world.item.PotionItem && contents != null)
            for (var effect : contents.getAllEffects())
                if (effect.getEffect().equals(MobEffects.INVISIBILITY) && effect.getDuration() >= 9000) return true;
        return false;
    }

    private static void assertInstantArrival(GameTestHelper ctx, List<ServerPlayer> bots) {
        for (var bot : bots) {
            var effect = bot.getEffect(MobEffects.INVISIBILITY);
            // Instant entry grants no concealment. A style can still spend a carried potion on arrival.
            var unit = NullArmy.unitOf(bot);
            var habits = unit.habits.profile();
            var kit = Kits.spawnKit(bot.level().getServer(), unit.spec.kit(), unit.owner);
            int stock = kit.items().stream().filter(SummonV2GameTests::longInvisibility).mapToInt(ItemStack::getCount).sum();
            boolean drinks = stock > 0 && habits.required("arrival.buffs") > 0 && habits.required("invisibility.renew") > 0;
            ctx.assertTrue((effect != null && effect.getDuration() >= 9000) == drinks
                            && SoldierGameTests.count(bot, SummonV2GameTests::longInvisibility) == stock - (drinks ? 1 : 0),
                    "instant arrival grants no free invisibility to " + bot.getScoreboardName());
        }
    }

    /** generation_1206 G5d：Dev 生成页 = NULL 生成页：加卡、改数量、编成行、九格存当前草稿 / 载入、右下角生成、主面板左键按已保存的草稿再生成 */
    @GameTest(environment = "fakesoldiers-gametest:ac_dev_totem_repeat", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void devGenerationPageIsTheNullOne(GameTestHelper ctx) {
        String name = "gt_dev_repeat";
        var server = ctx.getLevel().getServer();
        CritFixGameTests.floor(ctx);
        CritFixGameTests.spawn(ctx, name, new Vec3(12.5, 1, 12.5), 0);
        var spoke = FactionTemplateLoader.builtin("spokeishere");
        int[] phase = {0};
        ctx.failIfEver(() -> {
            ServerPlayer player = server.getPlayerList().getPlayerByName(name);
            if (player == null || player.tickCount < 2) return;
            LeaderArmy army = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
            String soldier = Players.bot(player.getUUID(), Players.DEFAULT_BOT).name();
            try {
                if (phase[0] == 0) {
                    CommandGameTests.op(player, true);
                    claimDev(ctx, player);
                    var lines = LoreAsserts.lines(named(player, "生成").getItem());
                    ctx.assertTrue(!lines.isEmpty() && lines.getFirst().startsWith("不可用："), "without saved cards the first line says why left click does nothing: " + lines);
                    var panel = player.containerMenu;
                    clickNamed(ctx, player, "生成");
                    ctx.assertTrue(player.containerMenu == panel && NullArmy.strength(LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()))) == 0,
                            "left click without saved cards neither opens a page nor generates");
                    rightClickNamed(ctx, player, "生成");
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel page && page.view() == StrikePanel.View.ARMY, "right click opens the NULL generation page");
                    clickNamed(ctx, player, "添加卡");
                    GtFixtures.chooseBotRef(ctx, player, Players.DEFAULT_BOT);
                    ctx.assertTrue(named(player, soldier) != null && "1 名".equals(drafted(named(player, soldier).getItem())), "the picked Bot is a card with one Bot: "
                            + soldier + " " + (named(player, soldier) == null ? "no cell on " + player.containerMenu.getClass().getSimpleName() + " "
                            + player.containerMenu.slots.stream().limit(54).map(sl -> sl.getItem().getHoverName().getString()).filter(n -> !n.equals("Air")).distinct().toList()
                            : LoreAsserts.lines(named(player, soldier).getItem())));
                    clickNamed(ctx, player, soldier);
                    ctx.assertTrue("2 名".equals(drafted(named(player, soldier).getItem())), "left click adds one");
                    rightClickNamed(ctx, player, soldier);
                    ctx.assertTrue("1 名".equals(drafted(named(player, soldier).getItem())), "right click removes one");
                    clickNamed(ctx, player, "添加卡");
                    clickNamed(ctx, player, "军队预设");
                    clickNamed(ctx, player, spoke.name());
                    ctx.assertTrue(named(player, spoke.name()) != null, "a faction preset is an 编成 row");
                    rightClickNamed(ctx, player, spoke.name());
                    ctx.assertTrue(named(player, spoke.name()) == null, "right click takes the 编成 row out");
                    rightClickNamed(ctx, player, "预设 1");
                    ctx.assertTrue(LoreAsserts.lines(named(player, "预设 1").getItem()).contains(soldier + "：1 名"),
                            "right click saves the page's current draft into the preset cell");
                    clickNamed(ctx, player, "清空本次");
                    ctx.assertTrue(named(player, soldier) == null, "clearing empties the cards");
                    clickNamed(ctx, player, "预设 1");
                    ctx.assertTrue(named(player, "✔ 预设 1") != null && named(player, soldier) != null, "left click loads the preset and ticks it");
                    clickNamed(ctx, player, "生成 1 名");
                    phase[0]++;
                    return;
                }
                if (StagedBots.stagedCount(army) < phase[0]) return;
                if (phase[0] == 1) {
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel, "confirming the generation returns to the leader panel");
                    StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
                    var lines = LoreAsserts.lines(named(player, "生成").getItem());
                    ctx.assertTrue(lines.stream().noneMatch(line -> line.startsWith("不可用：")) && lines.contains(soldier + "：1 名"),
                            "the cell lists the saved cards: " + lines);
                    clickNamed(ctx, player, "生成");
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel, "left click generates without opening a page");
                    phase[0]++;
                    return;
                }
                var staged = NullArmy.units().values().stream().filter(u -> LeaderArmy.ofUnit(u) == army).toList();
                ctx.assertTrue(StagedBots.stagedCount(army) == 2 && staged.size() == 2
                        && staged.stream().map(u -> u.incarnation).distinct().count() == 2
                        && staged.stream().map(u -> u.spec.placement().address().instance()).distinct().count() == 2,
                        "repeat generation creates two independent lives in separate submissions");
                for (var unit : staged) assertCard(ctx, player, unit, Players.DEFAULT_BOT);
                cleanup(server, player);
                CritFixGameTests.kill(ctx, name);
                ctx.succeed();
            } catch (RuntimeException failure) {
                cleanup(server, player);
                CritFixGameTests.kill(ctx, name);
                throw failure;
            }
        });
    }

    /** 生成页右下角「生成 N 名」 */
    private static void confirmGeneration(GameTestHelper ctx, ServerPlayer player) {
        Slot confirm = player.containerMenu.slots.stream().filter(slot -> slot.getItem().getHoverName().getString().matches("生成 [1-9][0-9]* 名")).findFirst().orElse(null);
        ctx.assertTrue(confirm != null, "the generation page has a confirm cell with a count");
        player.containerMenu.clicked(confirm.index, 0, ClickType.PICKUP, player);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_template_multi_boss", structure = "fakesoldiers-gametest:arena", maxTicks = 1100)
    public void aSavedTemplateDeploysTwoBossSquadsInOneHostileArmy(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var first = fixture(UUID.randomUUID(), "双首领", 1, "preset:person:Wemmbu.kingdoms");
        var second = fixture(UUID.randomUUID(), "另一编队", 1, "preset:person:FlameFrags.law_war");
        var template = first.withSquads(List.of(first.squads().getFirst(), second.squads().getFirst()));
        LeaderPanelGameTests.run(ctx, "gt_two_bosses", (summoner, tick) -> {
            if (tick == 0) {
                CommandGameTests.op(summoner, true);
                summoner.setInvulnerable(true);
                ctx.assertTrue(CustomFactions.save(summoner.getUUID(), null, template), "save the two squads");
                String reason = SummonRequests.summonCustom(summoner, template.id());
                ctx.assertTrue(reason == null, "the template submits both squads: " + reason);
                return false;
            }
            var army = LeaderArmy.byId(template.army());
            var wemmbu = server.getPlayerList().getPlayerByName("Wemmbu");
            var flame = server.getPlayerList().getPlayerByName("FlameFrags");
            var arrived = deployedBots(server, army);
            if (wemmbu == null || flame == null || arrived.size() != 4) return false;
            var a = NullArmy.unitOf(wemmbu);
            var b = NullArmy.unitOf(flame);
            if (!a.hasLeaderSkills() || !b.hasLeaderSkills()) return false;
            assertRoster(ctx, summoner, template, arrived.stream().map(NullArmy::unitOf).toList(), 4);
            ctx.assertTrue(Relations.friendly(wemmbu, flame), "the two Bosses are allies");
            ctx.assertTrue(MaceKit.isEnemy(wemmbu, summoner) && MaceKit.isEnemy(flame, summoner), "both squads oppose the summoner");
            ctx.assertTrue(army.squadOf("wemmbu") != army.squadOf("flamefrags"), "the two leaders have distinct squads");
            ctx.assertTrue(CustomFactions.save(summoner.getUUID(), template, null), "clean up the saved test template");
            BossSummons.removeAll(server);
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_template_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 350)
    public void templatePanelsUseRoleCardsConfirmRemovalAndEditInPlace(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        LeaderPanelGameTests.run(ctx, "gt_ftpl_panel", (player, tick) -> {
            if (tick > 0) {
                if (tick < 12) return false;
                var army = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
                ctx.assertTrue(NullArmy.strength(army) == 0, "disbanding also cancels Bots still in the summon queue");
                return true;
            }
            CommandGameTests.op(player, true);
            player.getInventory().clearContent();
            CommandGameTests.run(player.createCommandSourceStack(), "pecho summon");
            var panel = player.containerMenu;
            ctx.assertTrue(panel instanceof io.github.noncontextual.playerecho.ui.SummonPanel && panel.getType() == net.minecraft.world.inventory.MenuType.GENERIC_9x6
                    && named(player, io.github.noncontextual.playerecho.ui.PanelClick.nextLabel().getString()) != null,
                    "/pecho summon opens the six-row summon catalog with standard navigation");
            ctx.assertTrue(FactionTemplateLoader.builtins().stream().allMatch(t -> named(player, t.name()) != null), "all preset templates are visible");
            var law = named(player, "LettuceK");
            ctx.assertTrue(law != null && law.getItem().is(Items.PLAYER_HEAD), "the template card uses a head");
            var lore = LoreAsserts.lines(law.getItem());
            for (String key : List.of("summon.source", "position.main", "position.reserve", "summon.fielded", "summon.remnant", "summon.added"))
                ctx.assertTrue(lore.stream().anyMatch(line -> line.startsWith(tr(key))), "the template card shows " + key);
            int initialCap = io.github.noncontextual.playerecho.unit.UnitCap.get();
            try {
                io.github.noncontextual.playerecho.unit.UnitCap.set(NullArmy.count() + 2);
                io.github.noncontextual.playerecho.ui.SummonPanel.open(player);
                ctx.assertTrue(LoreAsserts.lines(named(player, "LettuceK").getItem()).contains(tr("hint.field", tr("summon.added"), tr("summon.people", 2))),
                        "the template card discloses the trimmed capacity");
            } finally {
                io.github.noncontextual.playerecho.unit.UnitCap.set(initialCap);
            }
            CommandGameTests.op(player, false);
            panel = player.containerMenu;
            panel.clicked(named(player, "LettuceK").index, 0, ClickType.PICKUP, player);
            ctx.assertTrue(player.containerMenu == panel, "a non-op click on a template card is refused");
            CommandGameTests.op(player, true);
            CommandGameTests.run(player.createCommandSourceStack(), "pecho summon Mafia");
            ctx.assertTrue(BossSummons.isActive("ashswagg"), "fixture: an active summon to remove");
            io.github.noncontextual.playerecho.ui.SummonPanel.open(player);
            player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.PanelList.TAIL, 0, ClickType.PICKUP, player);
            ctx.assertTrue(BossSummons.isActive("ashswagg") && player.containerMenu instanceof io.github.noncontextual.playerecho.ui.SummonActions.Confirm,
                    "the first click only opens the range confirmation");
            player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.SummonActions.Confirm.CANCEL, 0, ClickType.PICKUP, player);
            ctx.assertTrue(BossSummons.isActive("ashswagg") && player.containerMenu instanceof io.github.noncontextual.playerecho.ui.SummonPanel,
                    "going back leaves the summon and returns to the catalog");
            player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.PanelList.TAIL, 0, ClickType.PICKUP, player);
            player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.SummonActions.Confirm.OK, 0, ClickType.PICKUP, player);
            ctx.assertTrue(!BossSummons.isActive("ashswagg") && player.containerMenu instanceof io.github.noncontextual.playerecho.ui.SummonPanel,
                    "confirmation removes the summon and returns to the catalog");
            var template = fixture(UUID.randomUUID(), "面板验收", 2, "preset:person:JamatoP.null_leader");
            ctx.assertTrue(CustomFactions.save(player.getUUID(), null, template), "fixture: saved template with a leader and a member Bot");
            player.containerMenu.clicked(io.github.noncontextual.playerecho.ui.PanelList.CREATE, 0, ClickType.PICKUP, player);
            clickNamed(ctx, player, template.name());
            clickNamed(ctx, player, tr("faction.squad", 1));
            var member = named(player, "黑手党 无纹饰");
            ctx.assertTrue(member != null && named(player, tr("position.entrance")) != null && named(player, tr("position.after")) != null
                    && named(player, tr("faction.leader")) != null, "the position list has its squad controls and one cell per row");
            player.containerMenu.clicked(member.index, 0, ClickType.PICKUP, player);
            var detail = player.containerMenu;
            clickNamed(ctx, player, tr("position.count"));
            clickNamed(ctx, player, tr("position.count"));
            rightClickNamed(ctx, player, tr("position.count"));
            ctx.assertTrue(detail == player.containerMenu && CustomFactions.list(player.getUUID()).getFirst().equals(template),
                    "count clicks stay in the same menu and only change the draft");
            clickNamed(ctx, player, tr("nav.ok"));
            clickNamed(ctx, player, tr("position.entrance"));
            clickNamed(ctx, player, tr("position.after"));
            clickNamed(ctx, player, tr("nav.ok"));
            clickNamed(ctx, player, tr("nav.save"));
            var edited = CustomFactions.list(player.getUUID()).getFirst();
            var squad = edited.squads().getFirst();
            ctx.assertTrue(squad.positions().stream().filter(p -> !p.leads()).findFirst().orElseThrow().count() == 3
                    && squad.entrance().mode() != template.squads().getFirst().entrance().mode()
                    && squad.after() != template.squads().getFirst().after()
                    && squad.commander().id().equals("lead"), "nested pages save once with stable row ids");
            clickNamed(ctx, player, template.name());
            clickNamed(ctx, player, tr("faction.squad", 1));
            clickNamed(ctx, player, tr("faction.leader"));
            clickNamed(ctx, player, Players.bot(player.getUUID(), "preset:person:JamatoP.null_leader").name());
            ctx.assertTrue(player.containerMenu instanceof io.github.noncontextual.playerecho.ui.BotPanel, "the leader uses the same Bot picker");
            ctx.assertTrue(CustomFactions.save(player.getUUID(), edited, null), "remove the test template");
            ctx.assertTrue(Tokens.claimDev(player), "fixture: claim the personal-army totem");
            var army = LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID()));
            ctx.assertTrue(stageDraft(player, army, "preset:troop:mafia_untrimmed.ashswagg", 4) == 4, "fixture: queue four Bots for the personal army");
            Dismissal.disband(server, army);
            return false;
        });
    }

    private static void finishPresetTest(GameTestHelper ctx, MinecraftServer server, ServerPlayer player, String name, int cap) {
        if (io.github.noncontextual.playerecho.unit.UnitCap.get() != cap) io.github.noncontextual.playerecho.unit.UnitCap.set(cap);
        cleanup(server, player);
        CritFixGameTests.kill(ctx, name);
    }

    /** 草稿里的数量：未确认的改动显示「原值 → 新值」（守则 2、4、16），取新值 */
    private static int stageDraft(ServerPlayer player, LeaderArmy army, String ref, int count) {
        var draft = new io.github.noncontextual.playerecho.deploy.StrikeSettings();
        draft.positions.add(Position.bot(ref, count));
        return io.github.noncontextual.playerecho.army.GenerationDraft.generate(player, draft, army).generated();
    }

    private static String drafted(net.minecraft.world.item.ItemStack s) {
        String v = LoreAsserts.current(s);
        return v == null ? null : v.substring(v.lastIndexOf('→') + 1).trim();
    }

    private static void pickBot(GameTestHelper ctx, ServerPlayer player, String ref) {
        GtFixtures.chooseBotRef(ctx, player, ref);
    }

    private static void assertCard(GameTestHelper ctx, ServerPlayer owner, BotUnit unit, String ref) {
        var seat = unit.spec.placement();
        ctx.assertTrue(seat.matches(Position.bot(ref, 1), ref, owner.getUUID(), false) && owner.getUUID().equals(seat.partition())
                && seat.address() != null && seat.address().instance() != null && ref.equals(seat.address().row())
                && unit.command.held(), "staged Bot card " + ref);
    }

    private static void assertRoster(GameTestHelper ctx, ServerPlayer owner, FactionTemplate template,
                                     List<BotUnit> units, int expected) {
        var lives = new java.util.HashSet<String>();
        var instances = new java.util.HashMap<Integer, UUID>();
        var slots = new java.util.HashSet<Placement.Address>();
        ctx.assertTrue(units.size() == expected, template.name() + " size " + units.size());
        for (var unit : units) {
            var seat = unit.spec.placement();
            var at = seat.address();
            ctx.assertTrue(at != null && template.id().equals(at.template()) && at.instance() != null
                    && at.squad() > 0 && at.squad() <= template.squads().size(), "template address " + at);
            var group = template.squads().get(at.squad() - 1);
            var row = group.positions().stream().filter(p -> Position.baseId(at.row()).equals(p.id())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("no template row " + at.row()));
            var ref = row.bot();
            ctx.assertTrue(at.index() < row.count() && slots.add(at) && unit.incarnation != null && lives.add(unit.incarnation)
                    && at.instance().equals(instances.computeIfAbsent(at.squad(), ignored -> at.instance())),
                    "each life occupies one slot in its squad's summon " + at);
            // 召唤运行时把一行拆成在场行与预备行（id + RESERVE）：预备行的人是待命的 standby
            boolean reserve = at.row().endsWith(Position.RESERVE);
            ctx.assertTrue(seat.matches(row, ref, owner.getUUID(), reserve) && TroopFixture.of(unit) == TroopFixture.execution(unit.origin.faction(), seat)
                    && unit.command.held() == reserve, "Bot, treatment, rank and reserve for " + at + " seat " + seat + " held " + unit.command.held());
            var equipment = Players.player(owner.getUUID(), ref).kit();
            ctx.assertTrue(equipment.labels().contains(unit.spec.kit()), "equipment from the selected Bot for " + at);
        }
        ctx.assertTrue(Set.copyOf(instances.values()).size() == template.squads().size(), "distinct summon per squad");
    }

    private static void claimDev(GameTestHelper ctx, ServerPlayer player) {
        if (findToken(player, FactionDefs.personalArmy(player.getUUID())) >= 0) return;
        String label = Tokens.devName(null);
        CommandGameTests.run(player.createCommandSourceStack(), "pecho summon");
        ctx.assertTrue(named(player, label) == null, "the summon home never offers the Dev totem");
        CommandGameTests.run(player.createCommandSourceStack(), "pecho dev");
        ctx.assertTrue(player.containerMenu instanceof StrikePanel panel && panel.view() == StrikePanel.View.DEV,
                "pecho dev opens the developer tools");
        Slot offer = named(player, label);
        ctx.assertTrue(offer != null && offer.getItem().is(Items.TOTEM_OF_UNDYING), "the developer tools offer the Dev totem");
        player.containerMenu.clicked(offer.index, 1, ClickType.PICKUP, player);
        ctx.assertTrue(findToken(player, FactionDefs.personalArmy(player.getUUID())) < 0, "right click does not claim the totem");
        clickNamed(ctx, player, label);
        int token = findToken(player, FactionDefs.personalArmy(player.getUUID()));
        ctx.assertTrue(token >= 0, "left click claims a Dev totem");
        player.getInventory().setSelectedSlot(token);
        StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
    }

    static void clickNamed(GameTestHelper ctx, ServerPlayer player, String label) {
        Slot slot = named(player, label);
        ctx.assertTrue(slot != null, "visible named cell: " + label);
        player.containerMenu.clicked(slot.index, 0, ClickType.PICKUP, player);
    }

    static void rightClickNamed(GameTestHelper ctx, ServerPlayer player, String label) {
        Slot slot = named(player, label);
        ctx.assertTrue(slot != null, "visible named cell: " + label);
        player.containerMenu.clicked(slot.index, 1, ClickType.PICKUP, player);
    }

    private static Slot named(ServerPlayer player, String text) {
        return player.containerMenu.slots.stream().filter(slot -> slot.getItem().getHoverName().getString().equals(text)).findFirst().orElse(null);
    }

    private static int findToken(ServerPlayer player, String army) {
        for (int slot = 0; slot < 9; slot++) if (army.equals(Tokens.validArmy(player.getInventory().getItem(slot)))) return slot;
        return -1;
    }

    private static List<ServerPlayer> deployedBots(MinecraftServer server, LeaderArmy army) {
        if (army == null) return List.of();
        return server.getPlayerList().getPlayers().stream().filter(player -> {
            BotUnit unit = NullArmy.unitOf(player);
            return unit != null && LeaderArmy.ofUnit(unit) == army && !unit.command.held();
        }).toList();
    }

    private static List<LeaderArmy> commanded(LeaderArmy army) {
        return army == null ? List.of() : LeaderArmy.all().stream().filter(a -> a.root() == army).toList();
    }

    private static void cleanup(MinecraftServer server, ServerPlayer player) {
        for (var faction : CustomFactions.list(player.getUUID())) CustomFactions.save(player.getUUID(), faction, null);
        for (var sub : LeaderArmy.all()) if (EquipmentFixtures.subordinateOwner(sub.faction, player.getUUID())) removeArmy(server, sub.faction);
        removeArmy(server, FactionDefs.personalArmy(player.getUUID()));
        CommandGameTests.op(player, false);
    }

    private static ServerPlayer stagedBot(MinecraftServer server, LeaderArmy army) {
        return server.getPlayerList().getPlayers().stream().filter(player -> {
            BotUnit unit = NullArmy.unitOf(player);
            return unit != null && LeaderArmy.ofUnit(unit) == army && unit.command.held();
        }).findFirst().orElse(null);
    }

    private static void removeArmy(MinecraftServer server, String id) {
        if (id == null) return;
        LeaderArmy army = LeaderArmy.byId(id);
        if (army != null) {
            SummonStaging.cancelArmy(army);
            Dismissal.disband(server, army);
            io.github.noncontextual.playerecho.army.GtArmies.forget(id);
        }
    }
}
