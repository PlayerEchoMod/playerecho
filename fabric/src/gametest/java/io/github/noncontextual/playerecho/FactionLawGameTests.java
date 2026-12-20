package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.RosterFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.ui.PanelTitle;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.StrikeDrafts;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 兵种数据化与 LAW 阵营（design/army_model.md S5）：兵种是阵营文件 roster 里的行、池按 roster 生成；LAW 的四个兵种、八名人物、盾信物、
 * 沉思号角（落点分散、到位后自己穿甲）、打法表的阵营层、小动作 ×0.1。
 * 每个测试里的对照组 = 同一场景里只差一个条件的另一组（设计 §7 的规矩，不留运行时开关）
 */
public class FactionLawGameTests {
    private static final String LAW = "law";

    private static void end(GameTestHelper ctx, List<String> armies, String... players) {
        MinecraftServer server = ctx.getLevel().getServer();
        if (NullStrike.job != null) DeploymentFixtures.abort();
        for (String id : armies) {
            LeaderArmy a = LeaderArmy.byId(id);
            if (a != null) StealthDeployment.disbanded(server, a.faction);
        }
        StealthDeployment.disbanded(server, LeaderArmy.nul().faction);
        for (String id : armies) {
            LeaderArmy a = LeaderArmy.byId(id);
            if (a != null) Dismissal.dismissAll(server, a);
        }
        for (String p : players) {
            var q = server.getPlayerList().getPlayerByName(p);
            if (q != null) io.github.noncontextual.playerecho.army.GtArmies.releaseHolder(q.getUUID());
            CritFixGameTests.kill(ctx, p);
        }
        for (String id : armies) io.github.noncontextual.playerecho.army.GtArmies.forget(id);
    }

    private static List<BotUnit> unitsOf(LeaderArmy army) {
        List<BotUnit> out = new ArrayList<>();
        for (BotUnit u : NullArmy.units().values()) if (!u.standalone() && LeaderArmy.ofUnit(u) == army) out.add(u);
        return out;
    }

    private static ServerPlayer body(MinecraftServer server, BotUnit u) {
        return server.getPlayerList().getPlayer(u.id);
    }

    private static ItemStack find(ServerPlayer p, Item item) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(item)) return inv.getItem(i);
        return ItemStack.EMPTY;
    }

    private static int level(MinecraftServer server, ItemStack stack, ResourceKey<net.minecraft.world.item.enchantment.Enchantment> key) {
        return stack.getEnchantments().getLevel(server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key));
    }

    /** 盾上的旗帜：底色 + 第一层图案的名字与颜色，如 black/flower/yellow；不是带旗的盾为 "" */
    private static String banner(ItemStack shield) {
        DyeColor base = shield.get(DataComponents.BASE_COLOR);
        var layers = shield.get(DataComponents.BANNER_PATTERNS);
        if (!shield.is(Items.SHIELD) || base == null || layers == null || layers.layers().isEmpty()) return "";
        var first = layers.layers().get(0);
        return base.getSerializedName() + "/" + first.pattern().unwrapKey().map(k -> k.identifier().getPath()).orElse("?") + "/" + first.color().getSerializedName();
    }

    private static String trim(ItemStack armour) {
        var t = armour.get(DataComponents.TRIM);
        return t == null ? "" : t.pattern().unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
    }

    private static boolean yellowFlowerShield(ItemStack shield, DyeColor base) {
        var patterns = shield.get(DataComponents.BANNER_PATTERNS);
        return shield.is(Items.SHIELD) && shield.get(DataComponents.BASE_COLOR) == base && patterns != null
                && patterns.layers().stream().anyMatch(layer -> layer.color() == DyeColor.YELLOW
                && layer.pattern().unwrapKey().map(k -> k.identifier().getPath().equals("flower")).orElse(false));
    }

    private static boolean hotbarHas(ServerPlayer p, Item item) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getItem(i).is(item)) return true;
        return false;
    }

    private static int armourWorn(ServerPlayer p) {
        int n = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) if (!p.getItemBySlot(slot).isEmpty()) n++;
        return n;
    }

    private static JsonObject batchOf(String army, String state) {
        if (!(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof JsonObject all)) return null;
        for (var row : all.entrySet())
            if (row.getValue() instanceof JsonObject record && PearlRecord.text(record, "kind").equals("stealth")
                    && army.equals(StealthDeployment.army(record)) && (state == null || state.equals(PearlRecord.text(record, "state")))) return record;
        return null;
    }

    private static String batchIdOf(String army, String state) {
        if (!(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof JsonObject all)) return null;
        for (var row : all.entrySet())
            if (row.getValue() instanceof JsonObject record && PearlRecord.text(record, "kind").equals("stealth")
                    && army.equals(StealthDeployment.army(record)) && (state == null || state.equals(PearlRecord.text(record, "state")))) return row.getKey();
        return null;
    }

    private static JsonObject batchById(String id) {
        if (id == null || !(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof JsonObject all)) return null;
        return all.get(id) instanceof JsonObject record ? record : null;
    }

    /** 这一批各成员落点之间最小的水平距离 */
    private static double minGap(JsonObject record) {
        List<double[]> at = new ArrayList<>();
        for (JsonObject member : PearlRecord.members(record)) {
            JsonObject l = member.getAsJsonObject("landing");
            at.add(new double[]{l.get("x").getAsDouble(), l.get("z").getAsDouble()});
        }
        double min = Double.MAX_VALUE;
        for (int i = 0; i < at.size(); i++) for (int j = 0; j < i; j++)
            min = Math.min(min, Math.hypot(at.get(i)[0] - at.get(j)[0], at.get(i)[1] - at.get(j)[1]));
        return min;
    }

    private static boolean filler(StrikePanel panel, int slot) {
        return panel.getSlot(slot).getItem().is(Items.BLACK_STAINED_GLASS_PANE);
    }

    private static boolean grey(StrikePanel panel, int slot) {
        return panel.getSlot(slot).getItem().is(Items.GRAY_STAINED_GLASS_PANE);
    }

    private static String name(StrikePanel panel, int slot) {
        return panel.getSlot(slot).getItem().getHoverName().getString();
    }

    private static int count(StrikePanel panel, StrikePanel.Control c) {
        return (int) Arrays.stream(PanelFixtures.cells(panel)).filter(x -> x == c).count();
    }

    /**
     * S5.4：领 LAW 的首领 kit（数据里的 leaderKit）后是 LAW 军的首领，身上原有的 NULL 图腾还在、仍是 NULL 军的首领；kit 里的沉思号角带 LAW 的标记。
     * 生成四个兵种各一名加八名人物：校验 kit_eras §1.5 的装备，各在自己的池里，人物名字唯一、第二次生成被拒。
     */
    /** 身上（含护甲、副手）不是信物的不死图腾件数 */
    static int plainTotems(ServerPlayer p) {
        int n = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING) && !Tokens.isToken(s)) n += s.getCount();
        }
        return n;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_faction_law_ranks", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void theLawArmyGeneratesItsFiveRanksAndPersons(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        LeaderPanelGameTests.run(ctx, "gt_law_ranks", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                TroopFixture[] roster = TroopFixture.roster(LAW);
                if (phase[0] == 0) {
                    String no = GtFixtures.claim(leader, "law", "lettuce", "person:LettuceK.law_leader");
                    ctx.assertTrue(no == null, "explicit LAW token claim and equipment issue succeed: " + no);
                    ctx.assertTrue(plainTotems(leader) == 0, "P-117: the player's law:LettuceK has no plain totem (only the Boss template adds two): " + plainTotems(leader));
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leader.getUUID().equals(law.leader) && leader.getUUID().equals(a.leader) && Tokens.carries(leader, LAW) && Tokens.carries(leader, "null"),
                            "he leads the LAW army and still leads the NULL army: " + law.leader + " / " + a.leader);
                    ctx.assertTrue(LAW.equals(Tokens.validArmy(leader.getOffhandItem())) && banner(leader.getOffhandItem()).equals("black/flower/yellow"),
                            "the LAW token went to the off hand: " + leader.getOffhandItem() + " " + banner(leader.getOffhandItem()));
                    ItemStack horn = ItemStack.EMPTY;
                    for (int i = 0; i < 36; i++) if (SpokeSupplies.markedHorn(leader.getInventory().getItem(i))) horn = leader.getInventory().getItem(i);
                    ctx.assertTrue(!horn.isEmpty() && LAW.equals(ArmyToolItem.army(horn)) && "ponder".equals(EquipmentFixtures.hornVariant(horn))
                            && SpokeSupplies.sameInstrument(horn, SpokeSupplies.horn(LAW)) && !SpokeSupplies.sameInstrument(horn, SpokeSupplies.horn()),
                            "the kit's horn is the Ponder horn tagged for the LAW army: " + horn);
                    ctx.assertTrue(law.preset().id().equals("lettuce") && Arrays.stream(roster).map(r -> r.key).toList().equals(List.of("grunt", "lawman", "elite", "elytramacer"))
                            && Staging.platform(leader) == null, "fixture: one era, four ranks, a staging platform");
                    StrikeSettings s = NullStrike.settings(leader, law);
                    s.clearGeneration();
                    for (TroopFixture r : roster) s.setCount(r.bot, 1);
                    for (SquadPersons.Person person : SquadPersons.of(LAW)) s.toggle(Positions.named(person.id()), true);
                    ctx.assertTrue(SquadPersons.of(LAW).size() == 8 && GenerationDraft.requested(s) == 12 && s.count(TroopFixture.SOLDIER.bot) == 0 && s.count(TroopFixture.COMMANDER.bot) == 0,
                            "twelve requested: four ranks and eight persons, none in the NULL fields");
                    String said = GenerationDraft.stageNew(leader, s, s, law).text();
                    ctx.assertTrue(said.contains("已生成 12 名"), "the LAW army stages twelve: " + said);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    List<BotUnit> units = unitsOf(law);
                    if (units.size() < 12 || BotSpawning.joining() > 0 || units.stream().anyMatch(u -> body(server, u) == null || body(server, u).tickCount < 10)) {
                        ctx.assertTrue(tick - at[0] < 400, "the LAW soldiers never came online: " + units.size());
                        return false;
                    }
                    ctx.assertTrue(unitsOf(a).isEmpty(), "none of them joined the NULL army");
                    for (TroopFixture r : roster) {
                        var of = units.stream().filter(u -> GtFixtures.defaultTroop(u, r)).toList();
                        ctx.assertTrue(of.size() == 1 && Integer.valueOf(TroopFixture.pool(r)).equals(law.members.get(body(server, of.get(0)).getName().getString().toLowerCase(Locale.ROOT))),
                                "one " + r.key + " in its own pool " + TroopFixture.pool(r) + ": " + of.size());
                        ServerPlayer p = body(server, of.get(0));
                        ItemStack head = p.getItemBySlot(EquipmentSlot.HEAD), shield = find(p, Items.SHIELD);
                        String what = r.key + ": head " + head + " shield " + banner(shield);
                        switch (r.key) {
                            case "grunt" -> ctx.assertTrue(head.is(Items.GOLDEN_HELMET) && !find(p, Items.IRON_SWORD).isEmpty()
                                    && yellowFlowerShield(shield, DyeColor.WHITE), what);
                            case "lawman" -> ctx.assertTrue(head.is(Items.DIAMOND_HELMET) && level(server, head, Enchantments.PROTECTION) == 2
                                    && level(server, find(p, Items.DIAMOND_SWORD), Enchantments.SHARPNESS) == 2 && yellowFlowerShield(shield, DyeColor.WHITE), what);
                            case "elite" -> ctx.assertTrue(head.is(Items.NETHERITE_HELMET) && level(server, head, Enchantments.PROTECTION) == 4
                                    && level(server, find(p, Items.NETHERITE_SWORD), Enchantments.SHARPNESS) == 5 && yellowFlowerShield(shield, DyeColor.BLACK), what);
                            case "elytramacer" -> ctx.assertTrue(head.is(Items.NETHERITE_HELMET) && !find(p, Items.ELYTRA).isEmpty() && level(server, find(p, Items.MACE), Enchantments.DENSITY) == 5
                                    && level(server, find(p, Items.MACE), Enchantments.WIND_BURST) == 2 && !find(p, Items.NETHERITE_SPEAR).isEmpty(), what);
                            default -> throw ctx.assertionException(net.minecraft.network.chat.Component.literal("unexpected LAW rank " + r.key));
                        }
                    }
                    for (SquadPersons.Person person : SquadPersons.of(LAW)) {
                        var of = units.stream().filter(u -> u.spec != null && person.id().equals(u.spec.placement().account())).toList();
                        int home = Squad.personPool(person.id());
                        ctx.assertTrue(of.size() == 1 && body(server, of.get(0)).getName().getString().equals(person.name()) && TroopFixture.of(of.get(0)) == TroopFixture.byKey(LAW, "elite")
                                && person.spec().profile().equals(of.get(0).spec.profile())
                                && person.spec().proficiency().equals(of.get(0).spec.proficiency())
                                && Positions.named(person.id()).value().bot().equals(of.get(0).spec.bot())
                                && TroopFixture.of(of.get(0)) == TroopFixture.execution(LAW, of.get(0).spec.placement())
                                && Integer.valueOf(home).equals(law.members.get(RosterFixtures.key(person))) && Squad.poolPerson(home).equals(person)
                                && law.members.values().stream().filter(n -> n == home).count() == 1,
                                "person " + person.name() + " has their own one-member squad and uses the selected Bot's style and proficiency: " + of.size());
                        ItemStack expected = Kits.builtinDefault(server, person.spec().kit()).get(36);
                        ItemStack issued = body(server, of.get(0)).getItemBySlot(EquipmentSlot.HEAD);
                        ctx.assertTrue(issued.is(expected.getItem()) && trim(issued).equals(trim(expected)),
                                person.name() + " wears its own kit helmet: " + issued + " instead of " + expected);
                        ctx.assertTrue("已在场或待上线".equals(BotSpawning.personRefusal(server, person.spec(), law)), person.name() + " is unique: a second one is refused");
                    }
                    ctx.assertTrue(!BotSpawning.nameTaken(server, GtFixtures.SLICEE.nick()) && BotSpawning.personRefusal(server, SquadPersons.byId("Deputy_Ace").spec(), a) != null,
                            "a free Bot can change armies, a fixed name present in LAW cannot be used again in NULL");
                    end(ctx, List.of(LAW));
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                end(ctx, List.of(LAW));
                throw failed;
            }
        });
    }

    /**
     * S5.4：沉思号角。12 名 LAW 兵：任意两名的落点水平相距 ≥ 4 格；首领不点左键，到位后每名兵自己把盔甲穿回、手上拿回东西，隐身效果还在，
     * 不再待命（开始听编队命令）。对照：想象号角送同样 12 名 NULL 兵，落点相邻（最小间距 1），不点左键 120 tick 后仍然没有盔甲、装备还在托管里
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_law_ponder", structure = "fakesoldiers-gametest:arena", maxTicks = 2400)
    public void thePonderHornLandsApartAndGearsUpByItself(GameTestHelper ctx) {
        int[] phase = {0}, at = {0}, landed = {0}, armourAt = {0};
        String[] dreamBatch = {null};
        var root = WorldState.root();
        var oldBatches = root.has(DeploymentClaims.BATCH_KEY) ? root.get(DeploymentClaims.BATCH_KEY).deepCopy() : null;
        root.remove(DeploymentClaims.BATCH_KEY);
        DeploymentReservations.invalidate();
        Runnable restoreBatches = () -> {
            if (oldBatches == null) root.remove(DeploymentClaims.BATCH_KEY);
            else root.add(DeploymentClaims.BATCH_KEY, oldBatches.deepCopy());
            DeploymentReservations.invalidate();
            WorldState.save();
        };
        int n = 12;
        LeaderPanelGameTests.run(ctx, "gt_law_ponder", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var inv = leader.getInventory();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                ItemStack ponder = SpokeSupplies.horn(LAW), dream = SpokeSupplies.horn();
                if (phase[0] == 0) {
                    inv.setItem(9, Tokens.claim(leader, law, true, false).token());
                    // 夹具把 NULL 图腾放在主手：挪进背包，主手留给号角
                    inv.setItem(10, leader.getMainHandItem().copy());
                    leader.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(leader.getUUID().equals(a.leader) && leader.getUUID().equals(law.leader), "fixture: he leads both armies");
                    FactionDefs.HornDef def = FactionDefs.horn(LAW);
                    ctx.assertTrue(def.spacing() == 6 && def.auto() && !def.call() && FactionDefs.horn("null") == FactionDefs.DREAM && FactionDefs.DREAM.spacing() == 1 && !FactionDefs.DREAM.auto(),
                            "the two horns differ in two parameters: spacing and what happens on arrival: " + def);
                    ctx.assertTrue(Staging.platform(leader) == null, "fixture: the staging platform is ready");
                    for (int i = 0; i < n; i++) {
                        ctx.assertTrue(GtFixtures.troop(Staging.world(leader.level()), Staging.nextCell(leader), 0, TroopFixture.byKey(LAW, "lawman"), leader.getUUID(), true, 4, law), "fixture: LAW soldier " + i);
                        ctx.assertTrue(GtFixtures.troop(Staging.world(leader.level()), Staging.nextCell(leader), 0, TroopFixture.SOLDIER, leader.getUUID(), true, 4, a), "fixture: NULL soldier " + i);
                    }
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                List<BotUnit> lawUnits = unitsOf(law), nullUnits = unitsOf(a);
                if (phase[0] == 2) {
                    if (lawUnits.size() < n || nullUnits.size() < n || BotSpawning.joining() > 0
                            || lawUnits.stream().anyMatch(u -> body(server, u) == null || body(server, u).tickCount < 20) || nullUnits.stream().anyMatch(u -> body(server, u) == null || body(server, u).tickCount < 20)) {
                        ctx.assertTrue(tick - at[0] < 500, "fixture: the staged soldiers never came online: " + lawUnits.size() + " / " + nullUnits.size());
                        return false;
                    }
                    String sl = StealthDeployment.prepareBatch(leader, law.faction, Set.of(4)), sn = StealthDeployment.prepareBatch(leader, a.faction, Set.of(4));
                    ctx.assertTrue(sl.startsWith("已分配") && sn.startsWith("已分配") && StealthDeployment.ready(leader, law.faction) == n && StealthDeployment.ready(leader, a.faction) == n,
                            "fixture: each army has its own prepared batch of twelve: " + sl + " / " + sn);
                    leader.setItemInHand(InteractionHand.MAIN_HAND, ponder.copy());
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    InteractionResult allowed = HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    HornControl.afterBlow(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    ctx.assertTrue(allowed == InteractionResult.PASS && batchOf(LAW, "warming") != null && batchOf("null", "prepared") != null,
                            "blowing the Ponder horn sends the LAW batch only: " + allowed + " " + LeaderNotify.pending(leader));
                    ctx.assertTrue(batchOf(LAW, "warming").has(StealthDeployment.AUTO_GEAR) && minGap(batchOf(LAW, "warming")) >= 4 - 1e-6,
                            "its landing sites are at least four blocks apart: " + minGap(batchOf(LAW, "warming")));
                    for (BotUnit u : lawUnits) ctx.assertTrue(body(server, u).hasEffect(MobEffects.INVISIBILITY) && armourWorn(body(server, u)) == 0 && EquipmentEscrow.held(body(server, u)),
                            "they leave invisible with their gear held, like the Dream horn's batch");
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    // 首领这一段什么都不做（主手一直是号角，没有左键）
                    JsonObject record = batchOf(LAW, null);
                    String state = record == null ? "" : PearlRecord.text(record, "state");
                    if (landed[0] == 0 && (state.equals("landed") || state.equals("revealing") || state.equals("complete"))) landed[0] = tick;
                    // 先量盔甲：四件都穿回、不再待命；再量手：副手的盾和快捷栏里的剑都回到身上能用的位置（盾在副手，剑在快捷栏）
                    boolean armoured = landed[0] > 0 && lawUnits.stream().allMatch(u -> armourWorn(body(server, u)) == 4 && !u.command.held() && !EquipmentEscrow.held(body(server, u)));
                    if (armoured && armourAt[0] == 0) {
                        armourAt[0] = tick;
                        ModLog.LOG.info("AC-LAW-PONDER: all {} wear four pieces {} ticks after landing", n, tick - landed[0]);
                    }
                    boolean handed = armoured && lawUnits.stream().allMatch(u -> body(server, u).getOffhandItem().is(Items.SHIELD) && hotbarHas(body(server, u), Items.DIAMOND_SWORD));
                    if (!handed) {
                        ctx.assertTrue(tick - at[0] < 1200 && !state.equals("interrupted"), "the LAW batch never geared up by itself: state " + state + ", landed " + (landed[0] - at[0]) + ", armour at "
                                + (armourAt[0] == 0 ? -1 : armourAt[0] - landed[0]) + ", per soldier worn/held/main/off/sword-in-hotbar "
                                + lawUnits.stream().map(u -> armourWorn(body(server, u)) + "/" + u.command.held() + "/" + body(server, u).getMainHandItem().getItem() + "/" + body(server, u).getOffhandItem().getItem()
                                        + "/" + hotbarHas(body(server, u), Items.DIAMOND_SWORD)).toList() + " " + LeaderNotify.pending(leader));
                        return false;
                    }
                    ModLog.LOG.info("AC-LAW-PONDER: all {} have shield and sword back {} ticks after landing; main hands {}", n, tick - landed[0],
                            lawUnits.stream().map(u -> body(server, u).getMainHandItem().getItem().toString()).distinct().toList());
                    ctx.assertTrue(armourAt[0] - landed[0] <= 400, "they wear their armour within 400 ticks of landing without a left click: " + (armourAt[0] - landed[0]));
                    for (BotUnit u : lawUnits) {
                        ServerPlayer p = body(server, u);
                        ctx.assertTrue(p.hasEffect(MobEffects.INVISIBILITY) && p.level() == ctx.getLevel(), "still invisible, on the target ground: " + p.getName().getString());
                    }
                    ctx.assertTrue(batchOf("null", "prepared") != null && nullUnits.stream().allMatch(u -> u.command.held()), "the NULL batch has not moved");
                    // 对照：想象号角送同样人数。先把 LAW 的十二名送走：它们已经在首领身边自由走动，站在想象号角紧挨着首领的那一圈落点上时，
                    // 那一批会按现有规则（落点被占）整批中断，对照就量不到了
                    Dismissal.dismissAll(server, law);
                    leader.setItemInHand(InteractionHand.MAIN_HAND, dream.copy());
                    landed[0] = 0;
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (DeploymentFixtures.active() || tick - at[0] < 10 || !lawUnits.isEmpty()) {
                        ctx.assertTrue(tick - at[0] < 200, "the LAW batch never finished, or its soldiers never left: " + lawUnits.size());
                        return false;
                    }
                    InteractionResult allowed = HornControl.beforeUse(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    HornControl.afterBlow(leader, InteractionHand.MAIN_HAND, leader.getMainHandItem());
                    JsonObject warming = batchOf("null", "warming");
                    ctx.assertTrue(allowed == InteractionResult.PASS && warming != null, "control: the Dream horn sends the NULL batch: " + allowed + " " + LeaderNotify.pending(leader));
                    ctx.assertTrue(!warming.has(StealthDeployment.AUTO_GEAR) && minGap(warming) < 1.5,
                            "control: the Dream horn's landing sites are adjacent: " + minGap(warming));
                    dreamBatch[0] = batchIdOf("null", "warming");
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    JsonObject record = dreamBatch[0] != null ? batchById(dreamBatch[0]) : batchOf("null", null);
                    String state = record == null ? "" : PearlRecord.text(record, "state");
                    // 落地后这一批停在 landed / revealing（等左键）：记录上没有「已下令穿甲」
                    if (landed[0] == 0 && (state.equals("landed") || state.equals("revealing"))) landed[0] = tick;
                    if (landed[0] == 0 || tick - landed[0] < 120) {
                        ctx.assertTrue(tick - at[0] < 500, "control: the Dream batch never landed: " + state);
                        return false;
                    }
                    ctx.assertTrue((state.equals("landed") || state.equals("revealing")) && !record.has("revealRequested") && nullUnits.stream().allMatch(u -> armourWorn(body(server, u)) == 0 && EquipmentEscrow.held(body(server, u))
                                    && body(server, u).getMainHandItem().isEmpty()),
                            "control: without a left click the Dream horn's batch still has no armour 120 ticks after landing: state " + state + " requested " + record.has("revealRequested")
                                    + " worn " + nullUnits.stream().map(u -> String.valueOf(armourWorn(body(server, u)))).toList());
                    end(ctx, List.of(LAW));
                    restoreBatches.run();
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                end(ctx, List.of(LAW));
                restoreBatches.run();
                throw failed;
            }
        });
    }

    /**
     * S5.4：LAW 的信物是一面盾：黑底、黄色花朵、不会坏，主手潜行 + 右键才开面板。LAW 首领副手拿着它受致命伤：人死了（盾不是不死图腾），
     * 盾掉在地上，LAW 的兵数不变、没有人能下令；NULL 军不受影响。对照：同一个人副手换成 NULL 图腾受同样的伤 → 人活着，NULL 军坠入虚空
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_law_token", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void theLawTokenIsAShieldThatDoesNotSaveItsLeader(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_law_tok_b";
        java.util.UUID[] bId = {null};
        List<String> names = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_law_tok_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            var world = ctx.getLevel();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                if (phase[0] == 0) {
                    CritFixGameTests.spawn(ctx, other, new Vec3(15.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (phase[0] < 4 && (b == null || b.tickCount < 5)) return false;
                if (phase[0] == 1) {
                    ItemStack token = Tokens.claim(b, law, true, false).token();
                    FactionDefs.TokenDef def = FactionDefs.token(LAW);
                    ctx.assertTrue(token.is(Items.SHIELD) && banner(token).equals("black/flower/yellow") && token.has(DataComponents.UNBREAKABLE)
                            && !token.has(DataComponents.CUSTOM_NAME) && !def.voidOnPop() && def.open().equals("sneakUse"),
                            "the LAW token is an unbreakable, unnamed shield (owner 11-15 evening), black with a yellow flower: " + token + " " + banner(token));
                    ctx.assertTrue(!Tokens.opensPanel(token, false) && Tokens.opensPanel(token, true), "it opens the panel only when sneaking");
                    // 第二名真人：副手 LAW 盾；NULL 图腾留在夹具首领手上
                    bId[0] = b.getUUID();
                    b.getInventory().clearContent();
                    b.setItemSlot(EquipmentSlot.OFFHAND, token);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (tick - at[0] < 3) return false;
                    ctx.assertTrue(b.getUUID().equals(law.leader) && leader.getUUID().equals(a.leader), "fixture: the second player leads the LAW army, the first the NULL army");
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(15.5, 1, 14.5)), 0, TroopFixture.byKey(LAW, "lawman"), b.getUUID(), false, 4, law), "fixture: a lawman");
                    names.add(BotSpawning.lastSpawned);
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(5.5, 1, 14.5)), 0, TroopFixture.SOLDIER, leader.getUUID(), false, 4, a), "fixture: a NULL soldier");
                    names.add(BotSpawning.lastSpawned);
                    at[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                var lawman = server.getPlayerList().getPlayerByName(names.get(0));
                var soldier = server.getPlayerList().getPlayerByName(names.get(1));
                if (phase[0] == 3) {
                    if (lawman == null || soldier == null || NullArmy.unitOf(lawman) == null || NullArmy.unitOf(soldier) == null || lawman.tickCount < 10) return false;
                    // 刚上线的玩家有 60 tick 的出生保护，打不死
                    if (b.tickCount < 70) return false;
                    ctx.assertTrue(unitsOf(law).size() == 1 && unitsOf(a).size() == 1, "fixture: one soldier in each army");
                    b.hurtServer(world, world.damageSources().generic(), 1000f);
                    at[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (tick - at[0] < 5) return false;
                    var dropped = world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(8), e -> LAW.equals(Tokens.validArmy(e.getItem())));
                    // 外部假人死后被移出服务器：查不到 = 死了
                    ctx.assertTrue(b == null || b.isDeadOrDying() || b.getHealth() <= 0, "the shield is not a totem: its leader dies");
                    ctx.assertTrue(dropped.size() == 1 && banner(dropped.get(0).getItem()).equals("black/flower/yellow"), "the shield lies on the ground as an item: " + dropped.size());
                    ctx.assertTrue(unitsOf(law).size() == 1 && !lawman.isRemoved() && law.leader == null && bId[0].equals(law.holder()),
                            "the LAW soldier stays, nobody leads, he is still the holder on record: " + unitsOf(law).size() + " leader " + law.leader);
                    ctx.assertTrue(unitsOf(a).size() == 1 && leader.getUUID().equals(a.leader), "the NULL army is not affected");
                    // 对照：NULL 图腾在副手受同样的伤 → 人活着，NULL 军坠入虚空
                    ItemStack totem = ItemStack.EMPTY;
                    for (int i = 0; i < leader.getInventory().getContainerSize(); i++) if ("null".equals(Tokens.validArmy(leader.getInventory().getItem(i)))) totem = leader.getInventory().removeItemNoUpdate(i);
                    ctx.assertTrue(!totem.isEmpty(), "fixture: the first player's NULL totem");
                    leader.setItemSlot(EquipmentSlot.OFFHAND, totem);
                    at[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    if (leader.tickCount < 70 || tick - at[0] < 3) return false;
                    leader.hurtServer(world, world.damageSources().generic(), 1000f);
                    at[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    if (tick - at[0] < 10) return false;
                    ctx.assertTrue(leader.isAlive() && unitsOf(a).isEmpty() && !WorldState.root().has("totemId"), "control: the NULL totem pops, its holder lives and the NULL army is voided: " + unitsOf(a).size());
                    ctx.assertTrue(unitsOf(law).size() == 1, "and the LAW army is still there");
                    for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                    end(ctx, List.of(LAW), other);
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                for (ItemEntity e : world.getEntitiesOfClass(ItemEntity.class, ctx.getBounds().inflate(16), e -> true)) e.discard();
                end(ctx, List.of(LAW), other);
                throw failed;
            }
        });
    }

    /**
     * S5.4：LAW 的面板。主面板第 2 行是空的，没有光效、音效，整张面板没有灰格，标题不写时期；出兵页只有号角那几格（没有投送方式、出兵节奏、
     * 每批人数、批次间隔、出兵范围）；生成页分别显示兵种与人物。对照：同一个人的 NULL 面板第 2 行有能力格、出兵页有投送方式
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_law_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void theLawPanelShowsOnlyWhatLawHas(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        LeaderPanelGameTests.run(ctx, "gt_law_panel", LeaderPanelGameTests.singleArmy((leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                if (phase[0] == 0) {
                    leader.getInventory().setItem(9, Tokens.claim(leader, law, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (tick - at[0] < 5) return false;
                ctx.assertTrue(leader.getUUID().equals(law.leader) && leader.getUUID().equals(a.leader), "fixture: he leads both armies");
                StrikePanel.open(leader, law);
                StrikePanel p = GtFixtures.panel(ctx, leader, "LAW");
                ctx.assertTrue(p.army() == law && StrikePanel.mainTitle(law).equals("LAW " + PanelTitle.LEADER), "the LAW panel's title names the faction and no era: " + StrikePanel.mainTitle(law));
                for (int i = 9; i < 18; i++) ctx.assertTrue(PanelFixtures.cells(p)[i] == null && filler(p, i), "row 2 of the LAW main panel is empty: cell " + i + " " + PanelFixtures.cells(p)[i] + " " + name(p, i));
                for (int i = 0; i < 54; i++) ctx.assertTrue(!grey(p, i), "no grey cell on the LAW main panel: cell " + i + " " + name(p, i));
                ctx.assertTrue(count(p, StrikePanel.Control.SPOKE) == 0 && count(p, StrikePanel.Control.SOUND) == 0 && count(p, StrikePanel.Control.PATROL_PARTICLES) == 1
                        && count(p, StrikePanel.Control.STAGE) == 1 && count(p, StrikePanel.Control.DEPLOY) == 1, "no light / sound cells; patrol particles, generate and deploy are there");
                // 出兵页
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                StrikePanel d = GtFixtures.panel(ctx, leader, "LAW deployment");
                ctx.assertTrue(NullStrike.settings(leader, law).transport == StrikeSettings.Transport.STEALTH, "the LAW army's only transport is the horn");
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.TRANSPORT, StrikePanel.Control.DEPLOY_MODE, StrikePanel.Control.DEPLOY_WAVE, StrikePanel.Control.DEPLOY_GAP,
                        StrikePanel.Control.DEPLOY_SCOPE})
                    ctx.assertTrue(filler(d, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)), "the LAW deployment page does not draw " + c + ": " + name(d, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)));
                for (StrikePanel.Control c : new StrikePanel.Control[]{StrikePanel.Control.STEALTH_TARGET, StrikePanel.Control.DEPLOY_ROD, StrikePanel.Control.STEALTH_CANCEL, StrikePanel.Control.STEALTH_COUNT})
                    ctx.assertTrue(!filler(d, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)) && !grey(d, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, c)), "it draws the horn's cell " + c);
                var lore = LoreAsserts.raw(d.getSlot(PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.STEALTH_COUNT)).getItem());
                String text = lore == null ? "" : lore.lines().stream().map(net.minecraft.network.chat.Component::getString).reduce("", (x, y) -> x + "|" + y);
                ctx.assertTrue(text.contains("沉思号角") && text.contains("自己穿甲") && !text.contains("想象号角") && !text.contains("错峰穿甲"), "the horn cell names the Ponder horn and no left-click gearing: " + text);
                // 生成页
                StrikePanel.open(leader, law);
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                StrikePanel g = GtFixtures.panel(ctx, leader, "LAW generation");
                TroopFixture[] roster = TroopFixture.roster(LAW);
                ctx.assertTrue(count(g, StrikePanel.Control.RANK) == 4 && roster.length == 4, "LAW generation offers four rank cells");
                for (int i = 0; i < roster.length; i++) ctx.assertTrue(PanelFixtures.cells(g)[StrikePanel.RANK_ROW + i] == StrikePanel.Control.RANK && name(g, StrikePanel.RANK_ROW + i).startsWith(roster[i].label),
                        "generation row 1 cell " + i + " is " + roster[i].label + ": " + name(g, StrikePanel.RANK_ROW + i));
                var persons = SquadPersons.of(LAW);
                ctx.assertTrue(count(g, StrikePanel.Control.POSITION) == persons.size(), "LAW generation offers every named person");
                for (int i = 0; i < persons.size(); i++) {
                    int cell = StrikePanel.POSITION_ROW + i;
                    var bot = Players.bot(leader.getUUID(), persons.get(i).spec().bot());
                    ctx.assertTrue(PanelFixtures.cells(g)[cell] == StrikePanel.Control.POSITION && name(g, cell).contains(bot.name()),
                            "generation row 2 cell " + i + " is " + bot.name() + ": " + name(g, cell));
                }
                ctx.assertTrue(count(g, StrikePanel.Control.SOLDIERS) + count(g, StrikePanel.Control.WRAITHS) == 0 && GtFixtures.menuSlot(leader, "_slicee") < 0 && GtFixtures.menuSlot(leader, "_________") < 0,
                        "no NULL rank or person cell on the LAW generation page");
                // 点第 4 格（elytramacer）和第一名人物：改的是草稿里 LAW 自己的数量
                leader.containerMenu.clicked(StrikePanel.RANK_ROW + 3, 0, ClickType.PICKUP, leader);
                leader.containerMenu.clicked(StrikePanel.POSITION_ROW, 0, ClickType.PICKUP, leader);
                StrikeSettings draft = StrikeDrafts.draftSettings(leader);
                ctx.assertTrue(draft.count(roster[3].bot) == 1 && draft.positions.contains(Positions.named(persons.getFirst().id())) && draft.count(TroopFixture.COMMANDER.bot) == 0 && GenerationDraft.requested(draft) == 2,
                        "the clicks change the draft's LAW counts: " + draft.positions);
                // 对照：NULL 面板
                StrikePanel.open(leader, a);
                StrikePanel n = GtFixtures.panel(ctx, leader, "NULL");
                ctx.assertTrue(PanelFixtures.cells(n)[StrikePanel.GATE_CELL] == StrikePanel.Control.GATE && count(n, StrikePanel.Control.TNT) == 1,
                        "control: the NULL main panel has its ability row (light / sound are on the dev panel since 11-15)");
                StrikePanel.openFeature(leader, StrikePanel.View.DEPLOYMENT);
                ctx.assertTrue(!filler(GtFixtures.panel(ctx, leader, "NULL deployment"), PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT)), "control: the NULL deployment page has the transport cell");
                leader.closeContainer();
                phase[0] = 2;
                end(ctx, List.of(LAW));
                return true;
            } catch (RuntimeException failed) {
                end(ctx, List.of(LAW));
                throw failed;
            }
        }));
    }

    /**
     * S5.3 + S5.4：默认 Bot 的打法与小动作。「原剧」打法下 LAW 的 elytramacer 保留烟花锤的那几项习惯（俯冲加速、陡飞、烟花连段不为 0），
     * 同一刻生成的 NULL 指挥官这几项是 0；LAW 兵的小动作速率参数是 0.1，同一刻生成的 NULL 士兵是 1
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_faction_law_repertoire", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void theLawElytramacerKeepsTheFireworkMaceInTheCanonRepertoire(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        List<String> names = new ArrayList<>();
        var old = io.github.noncontextual.playerecho.brain.assign.Repertoire.stored();
        LeaderPanelGameTests.run(ctx, "gt_law_rep", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                if (phase[0] == 0) {
                    leader.getInventory().setItem(9, Tokens.claim(leader, law, true, false).token());
                    io.github.noncontextual.playerecho.brain.assign.Repertoire.set(io.github.noncontextual.playerecho.brain.assign.Repertoire.of("canon"));
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.assign.Repertoire.current().id().equals("canon"), "fixture: the canon repertoire is selected");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(6.5, 1, 6.5)), 0, TroopFixture.byKey(LAW, "elytramacer"), leader.getUUID(), false, 4, law), "fixture: a LAW elytramacer");
                    names.add(BotSpawning.lastSpawned);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5, 1, 6.5)), 0, TroopFixture.COMMANDER, leader.getUUID(), false, 4, a), "fixture: a NULL commander");
                    names.add(BotSpawning.lastSpawned);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                var macer = server.getPlayerList().getPlayerByName(names.get(0));
                var commander = server.getPlayerList().getPlayerByName(names.get(1));
                if (macer == null || commander == null || NullArmy.unitOf(macer) == null || NullArmy.unitOf(commander) == null) {
                    ctx.assertTrue(tick - at[0] < 300, "fixture: the two never came online");
                    return false;
                }
                var hm = SoldierGameTests.habits(macer);
                var hc = SoldierGameTests.habits(commander);
                ctx.assertTrue(LeaderArmy.ofUnit(NullArmy.unitOf(macer)) == law && GtFixtures.defaultTroop(NullArmy.unitOf(macer), TroopFixture.byKey(LAW, "elytramacer"))
                        && GtFixtures.defaultTroop(NullArmy.unitOf(commander), TroopFixture.COMMANDER), "fixture: a LAW elytramacer and the NULL commander");
                ctx.assertTrue(hc.num("dive.boost.use", -1) == 0 && hc.num("mace.opener.pearlWind", -1) == 0,
                        "control: the NULL commander has no firework mace in the canon repertoire: dive.boost.use " + hc.num("dive.boost.use", -1));
                ctx.assertTrue(hm.num("dive.boost.use", 0) > 0, "the LAW elytramacer keeps the firework mace in the canon repertoire: dive.boost.use " + hm.num("dive.boost.use", 0));
                ctx.assertTrue(hm.num("idle.fidgetScale", -1) == 0.1, "the LAW faction layer scales idle fidgets to a tenth: " + hm.num("idle.fidgetScale", -1));
                io.github.noncontextual.playerecho.brain.assign.Repertoire.set(old);
                end(ctx, List.of(LAW));
                return true;
            } catch (RuntimeException failed) {
                io.github.noncontextual.playerecho.brain.assign.Repertoire.set(old);
                end(ctx, List.of(LAW));
                throw failed;
            }
        });
    }

    /** S5.4：LAW 12 名兵的小动作速率参数是 Spoke 时期的十分之一（所选打法的 prefs.idleFidget ×0.1）。对照：同一刻生成的 NULL 士兵（Spoke 时期）是 1 */
    @GameTest(environment = "fakesoldiers-gametest:ac_idle_fidgets_law", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void lawSoldiersFidgetATenthAsOften(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        LeaderPanelGameTests.run(ctx, "gt_law_idle", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            try {
                LeaderArmy a = LeaderArmy.nul(), law = LeaderArmy.of(LAW);
                if (phase[0] == 0) {
                    leader.getInventory().setItem(9, Tokens.claim(leader, law, true, false).token());
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (tick - at[0] < 5) return false;
                    ctx.assertTrue("spokeishere".equals(a.preset().id()), "fixture: the NULL army is in the Spoke era");
                    TroopFixture[] roster = TroopFixture.roster(LAW);
                    for (int i = 0; i < 12; i++)
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(3.5 + i % 4 * 2, 1, 3.5 + i / 4 * 2)), 0, roster[i % 3], leader.getUUID(), false, 4, law), "fixture: LAW soldier " + i);
                    for (int i = 0; i < 3; i++)
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(13.5 + i * 2, 1, 15.5)), 0, TroopFixture.SOLDIER, leader.getUUID(), false, 4, a), "fixture: NULL soldier " + i);
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                List<BotUnit> lawUnits = unitsOf(law), nullUnits = unitsOf(a);
                if (lawUnits.size() < 12 || nullUnits.size() < 3 || BotSpawning.joining() > 0) {
                    ctx.assertTrue(tick - at[0] < 300, "fixture: the soldiers never came online: " + lawUnits.size() + " / " + nullUnits.size());
                    return false;
                }
                for (BotUnit u : lawUnits) ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.of(u)) && u.habits.profile().num("idle.fidgetScale", -1) == 0.1, "a LAW " + TroopFixture.of(u).key + " fidgets at a tenth: " + u.habits.profile().num("idle.fidgetScale", -1));
                for (BotUnit u : nullUnits) ctx.assertTrue(GtFixtures.defaultTroop(u, TroopFixture.SOLDIER) && u.habits.profile().num("idle.fidgetScale", -1) == 1, "control: a NULL soldier of the Spoke era fidgets at 1: " + u.habits.profile().num("idle.fidgetScale", -1));
                end(ctx, List.of(LAW));
                return true;
            } catch (RuntimeException failed) {
                end(ctx, List.of(LAW));
                throw failed;
            }
        });
    }
}
