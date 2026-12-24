package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelPresets;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.netty.buffer.Unpooled;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public class AuxiliaryRecruitmentGameTests {

    // B 站 12-12：选 Swight 的另一套（BanditCart）Bot 生成后，出兵范围里要有他那一队、出兵要放他走
    @GameTest(environment="fakesoldiers-gametest:ac_auxiliary_era_deploy",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void otherEraAuxiliaryIsDeployable(GameTestHelper ctx) {
        var spec = Auxiliaries.byBot("preset:person:Swight.banditcart");
        var server = ctx.getLevel().getServer();
        var army = LeaderArmy.nul();
        LeaderPanelGameTests.run(ctx, "gt_aux_era_deploy", (leader, tick) -> {
            if (tick == 0) {
                ctx.assertTrue(spec != null && spec.name().equals("Swight"), "Swight's BanditCart era is an auxiliary choice");
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(12.5, 1, 10.5)),
                        0, new GtFixtures.Account(spec.placement().account(), spec.bot()), leader.getUUID(), true, Squad.auxiliaryPool(spec.name())), "the auxiliary spawns staged");
                return false;
            }
            var bot = BotProfiles.online(server, spec.name());
            if (bot == null || bot.tickCount < 3) return false;
            var unit = NullArmy.unitOf(bot);
            // 外援待遇（借 NULL 指挥官那行兵种）已取消（ontology §1.3、§3）：只核这名兵就是所选的 Swight Bot，不是兵种
            ctx.assertTrue(unit != null && unit.spec.placement().matches(Positions.auxiliary(spec.bot()), spec.bot(), leader.getUUID(), false)
                    && TroopFixture.of(unit) == null, "the selected Swight Bot spawns as itself, not as a troop: " + (unit == null ? null : unit.spec));
            int pool = Squad.auxiliaryPool(spec.name());
            var pickable = io.github.noncontextual.playerecho.ui.SquadPanel.list(army, SquadOps.roster(army));
            ctx.assertTrue(army.squadOf("swight") == pool && pickable.contains(pool), "the deploy-scope picker lists Swight's squad " + pool + ": " + pickable + " member at " + army.squadOf("swight"));
            ctx.assertTrue(io.github.noncontextual.playerecho.deploy.GateDeploy.eligible(bot, army, Set.of(pool)),
                    "a gate deploying only that squad takes Swight: tag " + bot.getTags() + " refusal " + NullArmy.unitRefusal(NullArmy.unitOf(bot)));
            return true;
        });
    }

    // B 站 12-12 截图（AUXUUID1212）：名字缓存里有真人 UUID 的外援从生成页生成，出兵范围的选编队页没有他那一队
    @GameTest(environment="fakesoldiers-gametest:ac_auxiliary_generate_deploy",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void generatedAuxiliaryIsOffered(GameTestHelper ctx) {
        var spec = Auxiliaries.byBot("preset:person:Swight.diamondkit");
        var server = ctx.getLevel().getServer();
        LeaderPanelGameTests.run(ctx, "gt_aux_gen_deploy", (leader, tick) -> {
            var army = StrikePanel.army(leader);
            if (tick < 3) return false;
            if (tick == 3) {
                army.setPreset("spokeishere");
                server.services().nameToIdCache().add(new net.minecraft.server.players.NameAndId(java.util.UUID.fromString("ebd7af32-759e-41e2-b227-9eeb8576d609"), spec.name()));
                var s = NullStrike.settings(leader, army);
                s.clearGeneration();
                s.toggle(Positions.auxiliary(spec.bot()), true);
                String said = io.github.noncontextual.playerecho.army.GenerationDraft.stageNew(leader, s, s, army).text();
                ctx.assertTrue(said.contains("已生成 1 名"), "the generation page stages Swight: " + said + " leader " + army.preset().id());
                return false;
            }
            var bot = BotProfiles.online(server, spec.name());
            if (bot == null || bot.tickCount < 3) return false;
            var unit = NullArmy.unitOf(bot);
            // 外援待遇（借 NULL 指挥官那行兵种）已取消（ontology §1.3、§3）：只核这名兵就是所选的 Swight Bot，不是兵种
            ctx.assertTrue(unit != null && unit.spec.placement().matches(Positions.auxiliary(spec.bot()), spec.bot(), leader.getUUID(), false)
                    && TroopFixture.of(unit) == null, "the selected Swight Bot spawns as itself, not as a troop: " + (unit == null ? null : unit.spec));
            int pool = Squad.auxiliaryPool(spec.name());
            var pickable = io.github.noncontextual.playerecho.ui.SquadPanel.list(army, SquadOps.roster(army));
            ctx.assertTrue(pickable.contains(pool), "the deploy-scope picker lists Swight's squad " + pool + ": " + pickable + " members " + army.squadOf("swight")
                    + " unit army " + LeaderArmy.ofUnit(NullArmy.unitOf(bot)).faction + " panel army " + army.faction + " leader " + army.preset().id());
            return true;
        });
    }

    // AG1128 R12
    @GameTest(environment="fakesoldiers-gametest:ac_auxiliary_profile_alias",structure="fakesoldiers-gametest:arena",maxTicks=150)
    public void longAuxiliaryNameEncodes(GameTestHelper ctx) {
        var spec = Auxiliaries.byBot("preset:person:spongsandwillsion.base");
        var world = ctx.getLevel();
        var server = world.getServer();
        var army = LeaderArmy.nul();
        String familyKey = spec.name().toLowerCase(Locale.ROOT);
        LeaderPanelGameTests.run(ctx, "gt_long_aux", (leader, tick) -> {
            if (tick == 0) {
                ctx.assertTrue(GtFixtures.spawn(world, ctx.absoluteVec(new Vec3(12.5, 1, 10.5)),
                        0, new GtFixtures.Account(spec.placement().account(), spec.bot()), leader.getUUID(), false, Squad.auxiliaryPool(spec.name())), "long-name auxiliary must spawn");
                return false;
            }
            var bot = BotProfiles.online(server, spec.name());
            if (bot == null || !NullArmy.units().containsKey(familyKey)) return false;
            ctx.assertTrue(bot.getUUID().equals(UUIDUtil.createOfflinePlayerUUID(spec.name())) && bot.getDisplayName().getString().equals(spec.name()),
                    "the auxiliary keeps its offline UUID and display name");
            ctx.assertTrue(army.squadOf(familyKey) == Squad.auxiliaryPool(spec.name())
                    && army.squadOf(bot.getScoreboardName().toLowerCase(Locale.ROOT)) == 0, "the roster keeps the original family key");

            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
            try {
                var joining = ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(bot));
                ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.encode(buf, joining);
                var entry = ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(buf).entries().getFirst();
                ctx.assertTrue(entry.profile().name().equals(spec.name().substring(0, 16)) && entry.displayName().getString().equals(spec.name()),
                        "the initializing packet carries the alias and the original display name");

                buf.clear();
                var head = KitIcons.builtinIcon(server, spec.kit());
                var contents = new ClientboundContainerSetContentPacket(1, 0, List.of(head), ItemStack.EMPTY);
                ClientboundContainerSetContentPacket.STREAM_CODEC.encode(buf, contents);
                var profile = ClientboundContainerSetContentPacket.STREAM_CODEC.decode(buf).items().getFirst().get(DataComponents.PROFILE);
                ctx.assertTrue(profile.partialProfile().name().equals(spec.name().substring(0, 16)), "the kit head uses the same encodable alias");
            } finally {
                buf.release();
            }
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_auxiliary_recruitment",structure="fakesoldiers-gametest:arena",maxTicks=350)
    public void selectRecruitStageAndReturnToExternalPool(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"Boosfer",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            var army=LeaderArmy.nul();
            var other=LeaderArmy.of("law");
            var choices=Auxiliaries.choices();
            var spec=choices.stream().filter(s -> s.bot().equals("preset:person:Marlowww.mafia")).findFirst().orElseThrow();
            var imported=choices.stream().filter(s -> s.bot().equals("preset:person:truoriginal.base")).findFirst().orElseThrow();
            var expected=Set.of(spec.bot(),imported.bot());
            // 账号槽单列，外援页按 Bot 引用选择。
            var names=new java.util.HashSet<String>();
            var shown=choices.stream().filter(s -> Auxiliaries.visible(s, army.preset()) && names.add(s.name().toLowerCase(Locale.ROOT))).toList();
            int specSlot=shown.indexOf(spec);
            ctx.assertTrue(specSlot>=0,"the auxiliary is listed");
            String key=spec.name().toLowerCase(Locale.ROOT);
            if(tick==0) {
                ctx.assertTrue(choices.stream().map(s -> Squad.auxiliaryPool(s.name())).distinct().count() == choices.stream().map(s -> s.name().toLowerCase(Locale.ROOT)).distinct().count()
                        && choices.stream().allMatch(s -> Squad.isAuxiliaryPool(Squad.auxiliaryPool(s.name()))),
                        "all eligible accounts have independent persisted squad slots");
                var online=choices.stream().filter(s -> s.name().equals("Boosfer")).findFirst().orElseThrow();
                ctx.assertTrue(BotSpawning.personRefusal(server,online,army)!=null,"online player already reserves the account");
                ctx.assertTrue(choices.stream().anyMatch(s->s.bot().equals("preset:person:JamatoP.null_leader")),"the leader is a catalog Bot");
                ctx.assertTrue(shown.stream().anyMatch(s->s.bot().equals("preset:person:SpokeIsHere.null_leader"))
                        && shown.stream().noneMatch(s->SquadPersons.byName(s.name())!=null),"the roster has its own rows");
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                openAuxiliaries(leader);
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices,"external characters have a separate page");
                ctx.assertTrue(leader.containerMenu.getSlot(PanelClick.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.SUB_OK),
                        "the external selection page visibly offers confirm and return");
                GtFixtures.chooseBot(ctx, leader, spec.name());
                GtFixtures.click(leader, PanelClick.BACK);
                GtFixtures.click(leader, PanelClick.CONFIRM);
                ctx.assertTrue(Auxiliaries.selected(NullStrike.settings(leader,army)).isEmpty(), "back discards the unchecked-in choice");

                // 同一人的几套只占一格：左键选，右键换下一套并保持选中
                var swight=choices.stream().filter(s -> s.name().equals("Swight")).toList();
                int swightAt=shown.indexOf(swight.getFirst()), swightCell=PanelClick.cell(swightAt%PanelClick.GRID);
                ctx.assertTrue(swight.size()==3, "Swight has three kits");
                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                openAuxiliaries(leader);
                for(int page=0;page<swightAt/PanelClick.GRID;page++) GtFixtures.click(leader,PanelClick.NEXT);
                GtFixtures.click(leader, swightCell);
                GtFixtures.click(leader, swightCell, 1);
                ctx.assertTrue(leader.containerMenu.getSlot(swightCell).getItem().getHoverName().getString().contains("✔"), "switching the kit keeps him selected");
                GtFixtures.click(leader, PanelClick.CONFIRM);
                GtFixtures.click(leader, StrikePanel.GEN_PRESET_ROW + 1, 1);
                ctx.assertTrue(selectedBots(StrikeStore.fromJson(PanelPresets.read(leader.getUUID(),army.faction,"generation",2))).equals(Set.of(swight.get(1).bot())),
                        "right click picks his next kit");
                leader.closeContainer();

                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                openAuxiliaries(leader);
                GtFixtures.chooseBot(ctx, leader, spec.name());
                leader.closeContainer();
                StrikePanel.openView(leader, StrikePanel.View.ARMY);
                GtFixtures.click(leader, PanelClick.CONFIRM);
                ctx.assertTrue(Auxiliaries.selected(NullStrike.settings(leader,army)).isEmpty(), "closing the subpage discards its edit");

                StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                openAuxiliaries(leader);
                GtFixtures.chooseBot(ctx, leader, spec.name());
                GtFixtures.click(leader, PanelClick.CONFIRM);
                ctx.assertTrue(Auxiliaries.selected(NullStrike.settings(leader,army)).isEmpty(), "subpage confirm changes only its parent draft");
                openAuxiliaries(leader);
                for(int page=0;page<specSlot/PanelClick.GRID;page++) GtFixtures.click(leader,PanelClick.NEXT);
                ctx.assertTrue(leader.containerMenu.getSlot(PanelClick.cell(specSlot%PanelClick.GRID)).getItem().getHoverName().getString().contains("✔"),
                        "reopening reflects the confirmed parent selection");
                int importedIndex=shown.indexOf(imported);
                ctx.assertTrue(importedIndex>=PanelClick.GRID,"the new auxiliary is on a later page");
                for(int page=specSlot/PanelClick.GRID;page<importedIndex/PanelClick.GRID;page++) GtFixtures.click(leader,PanelClick.NEXT);
                int importedSlot=PanelClick.cell(importedIndex%PanelClick.GRID);
                ctx.assertTrue(leader.containerMenu.getSlot(importedSlot).getItem().getHoverName().getString().equals(imported.name()),
                        "flipping pages shows the imported auxiliary");
                GtFixtures.click(leader,importedSlot);
                ctx.assertTrue(leader.containerMenu.getSlot(importedSlot).getItem().getHoverName().getString().contains("✔"),
                        "clicking selects this Bot");
                ctx.assertTrue(leader.containerMenu instanceof LeaderChoices list && list.page()==importedIndex/PanelClick.GRID,
                        "selecting a Bot stays on the original auxiliary page");
                GtFixtures.click(leader,PanelClick.CONFIRM);
                leader.containerMenu.clicked(StrikePanel.GEN_PRESET_ROW,1,ClickType.PICKUP,leader);
                var savedPreset=PanelPresets.read(leader.getUUID(),army.faction,"generation",1);
                ctx.assertTrue(savedPreset!=null && selectedBots(StrikeStore.fromJson(savedPreset)).equals(expected)
                        && PanelPresets.read(leader.getUUID(),other.faction,"generation",1)==null && !NullArmy.present(key),
                        "the generation preset keeps the specific auxiliary Bot in its own army without spawning");
                var presetStack=leader.containerMenu.getSlot(StrikePanel.GEN_PRESET_ROW).getItem();
                ctx.assertTrue(LoreAsserts.text(presetStack).contains("Marlowww：1 名"),
                        "the preset tooltip identifies the selected Bot and quantity");
                GtFixtures.click(leader, PanelClick.CONFIRM);
                var settings=NullStrike.settings(leader,army);
                ctx.assertTrue(selectedBots(settings).equals(expected),"real panel saved selections across pages");
                ctx.assertTrue(selectedBots(StrikeStore.fromJson(StrikeStore.toJson(settings))).equals(expected)
                        && Auxiliaries.selected(NullStrike.settings(leader,other)).isEmpty(),"selection round trips in its own army only");
                ctx.assertTrue(NullArmy.present(key) && BotSpawning.nameTaken(server,key.toUpperCase(Locale.ROOT))
                        && BotSpawning.personRefusal(server,spec,other)!=null,
                        "global case-insensitive reservation prevents a second army from staging the name");
                return false;
            }
            var unit=NullArmy.units().get(key);
            var importedUnit=NullArmy.units().get(imported.name());
            if(unit==null || importedUnit==null) return false;
            ctx.assertTrue(importedUnit.spec.placement().matches(Positions.auxiliary(imported.bot()), imported.bot(), leader.getUUID(), false) && LeaderArmy.ofUnit(importedUnit)==army && army.squadOf(imported.name())==156,
                    "the imported era stages in its appended squad slot");
            ctx.assertTrue(unit.spec.placement().matches(Positions.auxiliary(spec.bot()), spec.bot(), leader.getUUID(), false) && LeaderArmy.ofUnit(unit)==army && !unit.standalone()
                    && unit.command.held() && army.squadOf(key)==Squad.auxiliaryPool(key),"selected Bot, owner and external staging pool");
            var pickable=io.github.noncontextual.playerecho.ui.SquadPanel.list(army,SquadOps.roster(army));
            ctx.assertTrue(pickable.contains(Squad.auxiliaryPool(key)) && pickable.contains(156),
                    "the deploy-scope squad picker lists both staged auxiliary pools: "+pickable);
            ctx.assertTrue(SquadOps.assign(army,key,7).ok() && army.squadOf(key)==7
                    && SquadOps.roster(army).members(7)==1,"member counts once in a regular squad");
            ctx.assertTrue(!SquadOps.assign(other,key,2).ok(),"second army cannot transfer this player");
            ctx.assertTrue(SquadOps.assign(army,key,0).ok() && army.squadOf(key)==Squad.auxiliaryPool(key),
                    "return from numbered squad restores external pool");
            return true;
        });
    }

    private static void openAuxiliaries(net.minecraft.server.level.ServerPlayer leader) {
        GtFixtures.click(leader, 8);
    }

    private static Set<String> selectedBots(io.github.noncontextual.playerecho.deploy.StrikeSettings settings) {
        return Auxiliaries.selected(settings).stream().map(s -> s.bot()).collect(java.util.stream.Collectors.toSet());
    }

    private static Map<String, ItemStack> auxiliaryCards(ServerPlayer player) {
        var out = new LinkedHashMap<String, ItemStack>();
        var panel = (LeaderChoices) player.containerMenu;
        do {
            for (int slot = 0; slot < PanelClick.LIST; slot++) {
                ItemStack card = panel.getSlot(slot).getItem();
                if (!card.isEmpty()) out.putIfAbsent(card.getHoverName().getString().replace("✔ ", ""), card.copy());
            }
            GtFixtures.click(player, PanelClick.NEXT);
        } while (panel.page() != 0);
        return out;
    }

    /** 作者 11-20「人物 vs 外援」：阵营账号槽独立列出，切时期不移除显式 Bot。 */
    @GameTest(environment="fakesoldiers-gametest:ac_faction_persons",structure="fakesoldiers-gametest:arena",maxTicks=200)
    public void factionPersonsAreNotAuxiliaries(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_fpersons",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            var army=LeaderArmy.nul();
            var law=LeaderArmy.of("law");
            String before=army.preset().id();
            try {
                for (String era : new String[]{"spoke", "jamato"}) {
                    io.github.noncontextual.playerecho.army.TroopFixture.setEra(army, era);
                    StrikePanel.openFeature(leader, StrikePanel.View.ARMY);
                    for (var account : List.of(GtFixtures.SLICEE, GtFixtures.UNDERSCORE)) {
                        var bot = Players.bot(leader.getUUID(), account.bot());
                        var card = GtFixtures.menuItem(leader, bot.name());
                        ctx.assertTrue(card.is(net.minecraft.world.item.Items.PLAYER_HEAD)
                                && LoreAsserts.kv(card, "生成数量") != null, era + " named position " + account.slot());
                    }
                    openAuxiliaries(leader);
                    var cards = auxiliaryCards(leader);
                    var aux = cards.keySet();
                    for (String n : new String[]{"Leow0ok", "Lomedy", "Mapicc", "Marlowww", "LettuceK"})
                        ctx.assertTrue(aux.contains(n), era + " auxiliary page lacks " + n + ": " + aux);
                    ctx.assertTrue(aux.contains("SpokeIsHere") && aux.contains("JamatoP"),
                            era + " offers both leader Bots as auxiliaries");
                    for (String n : new String[]{"_slicee", "_________", "SargeLAW", "Purpled", "OrionCat", "Morr0w", "Deputy_Ace", "TheG0DofWar",
                            "SargeRaxby", "the_Oroboros", "FerreMC", "Mugm_", "4Blaze", "EmberRat", "TorrinTheTitan"})
                        ctx.assertTrue(!aux.contains(n), era + " auxiliary page lists faction person " + n);
                    for (String name : List.of("Leow0ok", "LettuceK", "Marlowww", "Mapicc")) {
                        var card = cards.get(name);
                        ctx.assertTrue(card.is(net.minecraft.world.item.Items.PLAYER_HEAD)
                                && LoreAsserts.lines(card).stream().noneMatch(l -> l.startsWith("分类：") || l.startsWith("所属势力：")),
                                era + " auxiliary uses a Bot head and no obsolete category: " + name);
                    }
                    leader.closeContainer();
                }
                for (String id : new String[]{"SargeLAW", "Purpled", "OrionCat", "Morr0w", "Deputy_Ace", "TheG0DofWar"}) {
                    var p = SquadPersons.byId(id);
                    ctx.assertTrue(p != null && SquadPersons.of(law.faction).contains(p) && !SquadPersons.of(army.faction).contains(p)
                            && BotSpawning.personRefusal(server, p.spec(), law) == null
                            && BotSpawning.personRefusal(server, p.spec(), army) == null, "LAW owns the slot, the free Bot remains selectable: " + id);
                }
            } finally {
                army.setPreset(before);
            }
            return true;
        });
    }
}
