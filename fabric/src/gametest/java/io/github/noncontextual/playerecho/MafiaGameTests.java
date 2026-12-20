package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.JamatoBoss;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.trim.TrimMaterials;
import net.minecraft.world.item.equipment.trim.TrimPatterns;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class MafiaGameTests {
    private static java.util.Map<String, Integer> troops(BossSummons.Spec spec) {
        return spec.squad().positions().stream().filter(p -> !p.reserveOnly() && io.github.noncontextual.playerecho.army.TroopFixture.key(p) != null)
                .collect(java.util.stream.Collectors.toMap(p -> io.github.noncontextual.playerecho.army.TroopFixture.key(p), p -> p.count(), Integer::sum));
    }

    private static final List<EquipmentSlot> ARMOUR = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    @GameTest(environment = "fakesoldiers-gametest:ac_mafia", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void theAshswaggSummonHasOnlyTroopsAndTheRodVoidsOnlyTheOwnersMafia(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 112901);
        BotSpawning.JOINS_PER_TICK = Math.max(1, BotSpawning.JOINS_PER_TICK);
        CritFixGameTests.floor(ctx);
        var world = ctx.getLevel();
        var server = world.getServer();
        Vec3 at = ctx.absoluteVec(new Vec3(8.5, 1, 8.5));
        var source = server.createCommandSourceStack().withLevel(world).withPosition(at).withSuppressedOutput();
        ServerPlayer owner = GtBots.spawn(server, "gt_mafia_owner", at, 0, 0, world.dimension().identifier());
        ServerPlayer other = GtBots.spawn(server, "gt_mafia_other", at.add(0, 0, 4), 0, 0, world.dimension().identifier());
        owner.setGameMode(GameType.CREATIVE);
        other.setGameMode(GameType.CREATIVE);
        var boss = JamatoBoss.resolve("Mafia");
        ctx.assertTrue(boss != null, "the summon registry resolves the Mafia alias");
        var spec = BossSummons.spec("ashswagg");
        for (var row : spec.squad().positions()) {
            String tier = io.github.noncontextual.playerecho.army.TroopFixture.key(row);
            var choice = Players.player(null, row.bot()).kit();
            ctx.assertTrue(choice.fixed(), "fixed equipment for " + row.id());
            String id = choice.labels().getFirst();
            var items = Kits.builtinDefault(server, id);
            ctx.assertTrue(items.subList(0, 36).stream().filter(s -> !s.isEmpty()).count() == KitFind.MAX_USED, tier + " reserves five main slots");
            ctx.assertTrue(items.stream().anyMatch(s -> s.is(Items.DARK_OAK_LOG) && s.getCount() == 64), tier + " has a building stack");
            ctx.assertTrue(items.stream().anyMatch(s -> s.is(Items.ELYTRA) && !s.getEnchantments().isEmpty()), tier + " has an enchanted elytra");
            ctx.assertTrue(items.stream().anyMatch(SnapshotBuilder::longInvisibility), tier + " carries a long invisibility splash potion");
            ctx.assertTrue(Kits.builtinEnder(server, id).stream().anyMatch(s -> s.is(Items.SPLASH_POTION)),
                    tier + " stores overflow potions in the ender chest");
            var chest = items.stream().filter(s -> s.is(Items.NETHERITE_CHESTPLATE)).findFirst().orElse(ItemStack.EMPTY);
            assertChestTrim(ctx, tier, chest);
        }
        int expected = troops(spec).values().stream().mapToInt(Integer::intValue).sum();
        var mafia = LeaderArmy.of(spec.army());
        var nul = LeaderArmy.nul();
        var law = LeaderArmy.of("law");
        List<String> replies = new ArrayList<>();
        ServerPlayer[] victim = {null};
        List<ServerPlayer> survivors = new ArrayList<>();
        int[] phase = {-1};
        boolean[] sawBossArrival = {false}, sawTokenArrival = {false};
        BlockPos reserveFloor = new BlockPos(8, 159, 8);
        var reserveWorld = server.getLevel(Staging.standby());
        ctx.assertTrue(reserveWorld != null && reserveWorld != world, "the reserve needs a separate dimension");
        var previousFloor = reserveWorld.getBlockState(reserveFloor);
        long[] voidAt = {0};
        Runnable scenario = () -> {
            ctx.assertTrue(server.getPlayerList().getPlayerByName(spec.name()) == null && !ArmyFixtures.presentSpec(spec.name()),
                    "Ashswagg never joins or waits to join as a Bot");
            ctx.assertTrue(GateBatches.autos(mafia).isEmpty() && GateBatches.manual(owner.getUUID(), mafia).isEmpty(),
                    "Mafia never has a portal batch");
            if (phase[0] == -1) {
                if (Staging.platform(owner) != null) return;
                ctx.assertTrue(boss.summon(source, at, null, replies::add), "the Mafia Boss summon succeeds: " + replies);
                phase[0]++;
                return;
            }
            if (phase[0] == 0) {
                var troops = members(mafia);
                if (troops.size() < expected || troops.stream().anyMatch(u -> u.command.held())) return;
                var bodies = troops.stream().map(unit -> server.getPlayerList().getPlayer(unit.id)).toList();
                if (!sawBossArrival[0]) {
                    for (ServerPlayer body : bodies) {
                        assertInvisibleArrival(ctx, body);
                        ctx.assertTrue(StealthDeployment.hasElytra(body) && armoured(body),
                                "Boss horn troops with elytra arrive fully equipped");
                    }
                    assertNoPortal(ctx, at);
                    sawBossArrival[0] = true;
                    return;
                }
                if (!bodies.stream().allMatch(MafiaGameTests::armoured)) return;
                ctx.assertTrue(bodies.stream().allMatch(body -> body.hasEffect(MobEffects.INVISIBILITY)),
                        "the Boss troops remain invisible after equipping armour");
                ctx.assertTrue(troops.size() == expected && troops.stream().allMatch(u -> GtFixtures.defaultTroop(u, TroopFixture.of(u)))
                        && troops.stream().map(u -> u.incarnation).distinct().count() == expected
                        && troops.stream().map(u -> u.spec.placement().address()).distinct().count() == expected,
                        "the Boss deploys exactly its configured rank units");
                for (var row : spec.squad().positions()) {
                    long filled = troops.stream().map(u -> u.spec.placement()).filter(p -> row.id().equals(p.address().row())
                            && p.matches(row, row.bot(), owner.getUUID(), false)).count();
                    ctx.assertTrue(filled == row.count(), "Mafia row " + row.id() + " filled exactly once per slot");
                }
                var counts = troops.stream().collect(Collectors.groupingBy(u -> TroopFixture.of(u).key, Collectors.summingInt(u -> 1)));
                ctx.assertTrue(counts.equals(troops(spec)), "Boss troop mix matches the roster: " + counts);
                ctx.assertTrue(!Tokens.claim(owner, mafia, true, false).done(), "the active Boss army cannot be claimed");
                ctx.assertTrue(boss.remove(source, replies::add) == expected, "removal sends away exactly the Boss troops: " + replies);
                phase[0]++;
                return;
            }
            if (phase[0] == 1) {
                if (Staging.platform(owner) != null) return;
                var claim = Tokens.claim(owner, mafia, true, false);
                ctx.assertTrue(claim.done(), "claim the Mafia token after removal: " + claim.line());
                owner.setItemInHand(InteractionHand.MAIN_HAND, claim.token());
                List<ItemStack> items = new ArrayList<>();
                var inventory = owner.getInventory();
                for (int i = 0; i < inventory.getContainerSize(); i++) if (!inventory.getItem(i).isEmpty()) items.add(inventory.getItem(i));
                ctx.assertTrue(items.size() == 1 && items.getFirst().is(Items.FISHING_ROD) && mafia.faction.equals(Tokens.validArmy(items.getFirst())),
                        "the explicit claim issues one numbered fishing rod: " + items);
                ItemStack rod = items.getFirst();
                inventory.clearContent();
                owner.setItemInHand(InteractionHand.MAIN_HAND, rod);
                ctx.assertTrue(GtFixtures.troop(world, at.add(4, 0, 0), 0, TroopFixture.byKey(mafia.faction, "untrimmed"),
                        owner.getUUID(), false, -1, mafia), "an active Mafia unit spawns");
                Vec3 reserveAt = new Vec3(8.5, 160, 8.5);
                reserveWorld.getChunk(BlockPos.containing(reserveAt));
                reserveWorld.setBlockAndUpdate(reserveFloor, Blocks.STONE.defaultBlockState());
                ctx.assertTrue(GtFixtures.troop(reserveWorld, reserveAt, 0, TroopFixture.byKey(mafia.faction, "diamond"),
                        owner.getUUID(), true, -1, mafia), "a Mafia reserve spawns in another dimension");
                ctx.assertTrue(GtFixtures.troop(world, at.add(8, 0, 0), 0, TroopFixture.SOLDIER,
                        owner.getUUID(), false, -1, nul), "the same player's NULL unit spawns");
                ctx.assertTrue(GtFixtures.troop(world, at.add(8, 0, 4), 0, TroopFixture.byKey("law", "lawman"),
                        other.getUUID(), false, -1, law), "another player's LAW unit spawns");
                phase[0]++;
                return;
            }
            if (phase[0] == 2) {
                var ours = members(mafia);
                if (ours.size() < 2 || members(nul).isEmpty() || members(law).isEmpty() || !owner.getUUID().equals(mafia.holder())) return;
                for (var unit : ours) {
                    ServerPlayer body = server.getPlayerList().getPlayer(unit.id);
                    ctx.assertTrue(body.getOffhandItem().is(Items.SHIELD) && !body.getOffhandItem().getEnchantments().isEmpty(),
                            "Bot wears the kit's enchanted shield: " + TroopFixture.of(unit).key);
                    for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                        ItemStack armour = body.getItemBySlot(slot);
                        ctx.assertTrue(!armour.getEnchantments().isEmpty(), "Bot armour is enchanted: " + TroopFixture.of(unit).key + " " + armour);
                        if (slot == EquipmentSlot.CHEST) assertChestTrim(ctx, TroopFixture.of(unit).key, armour);
                        else ctx.assertTrue(!armour.has(DataComponents.TRIM), "only Mafia chestplates can have a trim");
                    }
                    ctx.assertTrue(body.getInventory().getNonEquipmentItems().stream().noneMatch(item -> item.is(Items.TOTEM_OF_UNDYING)),
                            "the live kit includes no totems");
                    if (TroopFixture.of(unit).key.equals("untrimmed")) victim[0] = body;
                    else {
                        ctx.assertTrue(unit.command.held() && body.level() != world, "the diamond Bot is a cross-dimension reserve");
                        survivors.add(body);
                    }
                }
                ServerPlayer sameOwner = server.getPlayerList().getPlayer(members(nul).getFirst().id);
                ServerPlayer otherArmy = server.getPlayerList().getPlayer(members(law).getFirst().id);
                survivors.add(sameOwner);
                survivors.add(otherArmy);

                owner.setShiftKeyDown(true);
                ctx.assertTrue(use(owner) == InteractionResult.CONSUME && owner.containerMenu instanceof StrikePanel,
                        "sneak-right-click opens the existing leader panel");
                ctx.assertTrue(NullArmy.strength(mafia) == 2, "opening the menu leaves the army in place");
                owner.closeContainer();
                owner.setShiftKeyDown(false);
                ctx.assertTrue(Hooks.USE_ENTITY.first(handler -> handler.interact(owner, world, InteractionHand.MAIN_HAND, victim[0], null),
                        InteractionResult.PASS) == InteractionResult.PASS, "right-clicking a Mafia unit does not intercept the cast");

                ItemStack rod = owner.getMainHandItem();
                victim[0].teleportTo(at.x + 4, at.y, at.z);
                sameOwner.teleportTo(at.x + 8, at.y, at.z);
                otherArmy.teleportTo(at.x + 8, at.y, at.z + 4);
                other.setItemInHand(InteractionHand.MAIN_HAND, rod.copy());
                assertVanillaPull(ctx, other, victim[0]);
                other.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
                owner.setItemInHand(InteractionHand.OFF_HAND, rod);
                assertVanillaPull(ctx, owner, victim[0]);
                owner.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                owner.setItemInHand(InteractionHand.MAIN_HAND, rod);

                assertVanillaPull(ctx, owner, sameOwner);
                assertVanillaPull(ctx, owner, otherArmy);
                var cow = ctx.spawn(EntityType.COW, new Vec3(16.5, 1, 17.5));
                assertVanillaPull(ctx, owner, cow);
                cow.discard();

                FishingHook hook = cast(ctx, owner);
                ctx.assertTrue(NullArmy.strength(mafia) == 2, "casting alone leaves both Mafia units in place");
                hit(ctx, hook, victim[0]);
                voidAt[0] = ctx.getTick();
                ctx.assertTrue(owner.fishing == null && hook.isRemoved(), "the rod is ready to cast again after voiding its target");
                ctx.assertTrue(NullArmy.strength(mafia) == 1 && NullArmy.unitOf(victim[0]) == null,
                        "only the hooked Mafia unit leaves the army");
                ctx.assertTrue(victim[0].getY() == world.getMinY() - 65 && !victim[0].isSpectator(),
                        "the hooked unit is below its own world's void damage line before reeling");
                phase[0]++;
                return;
            }
            if (phase[0] == 3) {
                if (server.getPlayerList().getPlayer(victim[0].getUUID()) != null) return;
                ctx.assertTrue(ctx.getTick() - voidAt[0] < 80 && victim[0].getLastDamageSource() != null
                                && victim[0].getLastDamageSource().is(DamageTypes.FELL_OUT_OF_WORLD),
                        "the hooked Bot died from vanilla void damage before fallback cleanup");
                ctx.assertTrue(survivors.stream().allMatch(p -> p.isAlive() && NullArmy.unitOf(p) != null)
                                && NullArmy.strength(mafia) == 1 && NullArmy.strength(nul) == 1 && NullArmy.strength(law) == 1,
                        "the Mafia reserve, the same owner's NULL unit, and the other owner's LAW unit remain");
                ctx.assertTrue(mafia.faction.equals(Tokens.validArmy(owner.getMainHandItem())), "the rod remains usable");
                var reserve = survivors.getFirst();
                Dismissal.dismissAll(server, nul);
                Dismissal.dismissAll(server, law);
                ctx.assertTrue(Staging.returnToPlatform(reserve, owner), "the reserve moves to the normal standby site for its launch");
                int squad = mafia.squadOf(reserve.getScoreboardName().toLowerCase(java.util.Locale.ROOT));
                ctx.assertTrue(StealthDeployment.prepareBatch(owner, mafia.faction, Set.of(squad)).startsWith("已分配"), "the Mafia reserve can be assigned");
                owner.setShiftKeyDown(true);
                ctx.assertTrue(use(owner) == InteractionResult.CONSUME, "the token opens the deployment panel");
                owner.setShiftKeyDown(false);
                SummonV2GameTests.clickNamed(ctx, owner, "出兵");
                ctx.assertTrue(StealthDeployment.active(owner), "the token panel launches the same stealth batch");
                phase[0]++;
                return;
            }
            var reserve = survivors.getFirst();
            if (NullArmy.unitOf(reserve).command.held() && !sawTokenArrival[0] && reserve.position().distanceToSqr(at) > 24 * 24) {
                ctx.assertTrue(StealthDeployment.active(owner), "the token batch stays active until arrival");
                return;
            }
            if (!sawTokenArrival[0]) {
                assertInvisibleArrival(ctx, reserve);
                ctx.assertTrue(ARMOUR.stream().allMatch(slot -> reserve.getItemBySlot(slot).isEmpty()),
                        "the player’s ground deployment conceals armour until reveal");
                assertNoPortal(ctx, at);
                sawTokenArrival[0] = true;
                return;
            }
            if (!armoured(reserve)) return;
            Dismissal.dismissAll(server, mafia);
            Dismissal.dismissAll(server, nul);
            Dismissal.dismissAll(server, law);
            reserveWorld.setBlockAndUpdate(reserveFloor, previousFloor);
            io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(owner.getUUID());
            GtBots.kill(server, owner.getScoreboardName());
            GtBots.kill(server, other.getScoreboardName());
            ctx.succeed();
        };
        ctx.failIfEver(() -> {
            try {
                scenario.run();
            } catch (RuntimeException | AssertionError failure) {
                if (phase[0] == 0) boss.remove(source, replies::add);
                throw failure;
            }
        });
    }

    private static boolean armoured(ServerPlayer body) {
        return ARMOUR.stream().allMatch(slot -> !body.getItemBySlot(slot).isEmpty());
    }

    private static void assertInvisibleArrival(GameTestHelper ctx, ServerPlayer body) {
        var invis = body.getEffect(MobEffects.INVISIBILITY);
        ctx.assertTrue(invis != null && invis.getDuration() >= 9000, "Mafia arrive with long invisibility");
    }

    private static void assertNoPortal(GameTestHelper ctx, Vec3 at) {
        BlockPos centre = BlockPos.containing(at);
        ctx.assertTrue(BlockPos.betweenClosedStream(centre.offset(-16, -4, -16), centre.offset(16, 10, 16))
                .noneMatch(pos -> ctx.getLevel().getBlockState(pos).is(Blocks.NETHER_PORTAL)), "no portal block was placed near the Mafia arrival");
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mafia_self_splash", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void untrimmedMafiaBotSplashesLongInvisibilityFromItsDefaultKit(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 113001);
        CritFixGameTests.floor(ctx);
        var world = ctx.getLevel();
        var server = world.getServer();
        var mafia = LeaderArmy.of("mafia");
        Vec3 at = ctx.absoluteVec(new Vec3(12.5, 1, 12.5));
        var owner = GtBots.spawn(server, "gt_mafia_splash", at.add(0, 0, 6), 0, 0, world.dimension().identifier());
        owner.setGameMode(GameType.CREATIVE);
        var rank = TroopFixture.byKey(mafia.faction, "untrimmed");
        var choice = Players.player(owner.getUUID(), io.github.noncontextual.playerecho.army.TroopFixture.bot(mafia.preset(), rank.key)).kit();
        ctx.assertTrue(choice.fixed(), "the untrimmed Bot has fixed equipment");
        var kit = Kits.builtinDefault(server, choice.labels().getFirst());
        long before = kit.stream().filter(SnapshotBuilder::longInvisibility).count();
        ctx.assertTrue(before > 0, "the issued kit supplies long invisibility");
        ctx.assertTrue(GtFixtures.troop(world, at, 0, rank, owner.getUUID(), false, -1, mafia),
                "an untrimmed Mafia Bot spawns with its normal kit and behavior");

        boolean[] threw = {false};
        ctx.failIfEver(() -> {
            var unit = members(mafia).stream().filter(u -> owner.getUUID().equals(u.owner)).findFirst().orElse(null);
            if (unit == null) return;
            var player = server.getPlayerList().getPlayer(unit.id);
            if (player == null) return;
            ctx.assertTrue(GtFixtures.defaultTroop(unit, rank), "actual untrimmed Bot and rank");
            threw[0] |= !world.getEntitiesOfClass(ThrownSplashPotion.class, player.getBoundingBox().inflate(8),
                    potion -> potion.getOwner() == player && SnapshotBuilder.longInvisibility(potion.getItem())).isEmpty();
            var effect = player.getEffect(MobEffects.INVISIBILITY);
            if (effect == null || effect.getDuration() <= 3600) return;
            ctx.assertTrue(threw[0], "the Bot throws its own long invisibility projectile before gaining the effect");
            long remaining = player.getInventory().getNonEquipmentItems().stream().filter(SnapshotBuilder::longInvisibility).count();
            ctx.assertTrue(remaining == before - 1, "one bottle is consumed from the issued kit");
            Dismissal.dismissAll(server, mafia);
            GtBots.kill(server, owner.getScoreboardName());
            ctx.succeed();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mafia_engages", structure = "fakesoldiers-gametest:arena", maxTicks = 800)
    public void leaderlessMafiaPursuesAndHitsAHostileAfterRelease(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 113002);
        CritFixGameTests.floor(ctx);
        var world = ctx.getLevel();
        var server = world.getServer();
        Vec3 at = ctx.absoluteVec(new Vec3(10.5, 1, 6.5));
        var source = server.createCommandSourceStack().withLevel(world).withPosition(at).withRotation(new net.minecraft.world.phys.Vec2(0, 0)).withSuppressedOutput();
        var boss = JamatoBoss.resolve("Mafia");
        var mafia = LeaderArmy.of("mafia");
        var spec = BossSummons.spec("ashswagg");
        int expected = troops(spec).values().stream().mapToInt(Integer::intValue).sum();
        var target = ctx.spawn(EntityType.HUSK, new Vec3(10.5, 1, 12.5));
        target.setNoAi(true);
        List<String> replies = new ArrayList<>();
        long[] arrival = {-1};
        boolean[] summoned = {false};

        ctx.failIfEver(() -> {
            if (!summoned[0]) {
                if (Staging.prepare(world, at.x, at.z) != null) return;
                ctx.assertTrue(boss.summon(source, at, null, replies::add), "the Mafia Boss summon succeeds: " + replies);
                summoned[0] = true;
                return;
            }
            var troops = members(mafia);
            if (arrival[0] < 0) {
                if (troops.size() != expected || troops.stream().anyMatch(u -> u.command.held())) return;
                for (var unit : troops) {
                    var body = server.getPlayerList().getPlayer(unit.id);
                    ctx.assertTrue(body != null && body.level() == world && !body.isSpectator() && body.distanceTo(target) < 16,
                            "each Bot reaches the battlefield and leaves spectator mode");
                }
                arrival[0] = ctx.getTick();
                return;
            }
            long elapsed = ctx.getTick() - arrival[0];
            for (var unit : troops) {
                ctx.assertTrue(unit.orderHeard != null && unit.orderHeard.stance().equals("active") && unit.orderHeard.order().type().equals("free"),
                        "the arriving Boss troop reads active free orders without waiting for a missing leader: " + unit.orderHeard);
            }
            var damage = target.getLastDamageSource();
            if (damage != null && damage.getEntity() instanceof ServerPlayer attacker && troops.contains(NullArmy.unitOf(attacker))) {
                SoldierGameTests.log("MAFIA-ENGAGE: %s hit a hostile %d ticks after release", attacker.getScoreboardName(), elapsed);
                target.discard();
                boss.remove(source, replies::add);
                ctx.succeed();
                return;
            }
            ctx.assertTrue(elapsed < 80, "a released Bot must hit the visible hostile within 80 ticks");
        });
    }

    private static void assertChestTrim(GameTestHelper ctx, String tier, ItemStack chest) {
        var material = switch (tier) {
            case "untrimmed" -> null;
            case "copper" -> TrimMaterials.COPPER;
            case "iron" -> TrimMaterials.IRON;
            case "gold" -> TrimMaterials.GOLD;
            case "diamond" -> TrimMaterials.DIAMOND;
            default -> throw new IllegalArgumentException(tier);
        };
        var trim = chest.get(DataComponents.TRIM);
        ctx.assertTrue(chest.is(Items.NETHERITE_CHESTPLATE) && (material == null ? trim == null
                        : trim != null && trim.pattern().is(TrimPatterns.EYE) && trim.material().is(material)),
                "Mafia chestplate trim matches " + tier + ": " + trim);
    }

    private static List<BotUnit> members(LeaderArmy army) {
        return NullArmy.units().values().stream().filter(u -> !u.standalone() && LeaderArmy.ofUnit(u) == army).toList();
    }

    private static InteractionResult use(ServerPlayer player) {
        return Hooks.USE_ITEM.first(handler -> handler.interact(player, player.level(), InteractionHand.MAIN_HAND), InteractionResult.PASS);
    }

    private static FishingHook cast(GameTestHelper ctx, ServerPlayer player) {
        ctx.assertTrue(use(player) == InteractionResult.PASS && player.fishing == null, "ordinary right-click passes through to vanilla casting");
        ctx.assertTrue(player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()
                && player.fishing != null, "vanilla spawns the bobber");
        return player.fishing;
    }

    private static void hit(GameTestHelper ctx, FishingHook hook, Entity target) {
        Vec3 center = target.getBoundingBox().getCenter();
        hook.setPos(center.x, center.y, center.z - 1);
        hook.setDeltaMovement(0, 0, 1.5);
        hook.tick();
        ctx.assertTrue(hook.getHookedIn() == target, "vanilla collision hooks " + target.getScoreboardName());
    }

    private static void assertVanillaPull(GameTestHelper ctx, ServerPlayer caster, Entity target) {
        FishingHook hook = cast(ctx, caster);
        hit(ctx, hook, target);
        ctx.assertTrue(target.isAlive() && target.getY() >= target.level().getMinY() && caster.fishing == hook,
                "the hook leaves this target in the world");
        Vec3 expected = target.getDeltaMovement().add(caster.position().subtract(hook.position()).scale(0.1));
        ctx.assertTrue(caster.gameMode.useItem(caster, caster.level(), caster.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()
                        && caster.fishing == null && target.getDeltaMovement().distanceToSqr(expected) < 1e-12,
                "reeling applies vanilla pull to " + target.getScoreboardName());
    }
}
