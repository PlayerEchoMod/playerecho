package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.ui.BlockPreferencePage;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

public class TeamBlockPreferenceGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_ui",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void terrainLeftClickAndMaterialChoiceRightClickSaveAndRollback(GameTestHelper ctx) {
        reset(ctx,110321);
        LeaderPanelGameTests.run(ctx,"gt_block_ui",(player,tick)->{
            if(tick<3)return false;
            LeaderArmy army=LeaderArmy.nul();
            ctx.assertTrue(army.blockPreference==BlockPreference.END_STONE,"old/default army uses end stone");
            ctx.assertTrue(LeaderArmy.blockPreference(player)==null,"real players do not inherit a bot block preference");
            StrikePanel.open(player);
            // 地形破坏 11-08 起是按编队的流程（同搭路方块）：主面板格进选择页、什么都不改；返回回主面板
            boolean terrain0=army.terrain;
            int terrain=PanelFixtures.slot(StrikePanel.View.MAIN,StrikePanel.Control.ARMY_TERRAIN);
            player.containerMenu.clicked(terrain,1,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel panel&&panel.view()==StrikePanel.View.MAIN&&army.terrain==terrain0,"right click on an entry cell does nothing (rule 2)");
            player.containerMenu.clicked(terrain,0,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof LeaderChoices&&army.terrain==terrain0&&army.squadTerrain.isEmpty(),"left click opens the 地形破坏 choice page without changing anything");
            player.containerMenu.clicked(((LeaderChoices)player.containerMenu).backSlot(),0,ClickType.PICKUP,player);
            int blocks=PanelFixtures.slot(StrikePanel.View.MAIN,StrikePanel.Control.BLOCKS);
            var main=player.containerMenu;
            var button=main.getSlot(blocks).getItem();
            // 守则 16
            ctx.assertTrue(button.getHoverName().getString().equals("搭路方块") && "末地石".equals(LoreAsserts.current(button))
                    && "选择材料，再选编队".equals(LoreAsserts.left(button)),
                    "the button names its material and the choice-first flow: "+LoreAsserts.dump(button));
            for(var action:List.of(ClickType.SWAP,ClickType.QUICK_CRAFT,ClickType.PICKUP_ALL,ClickType.THROW))
                main.clicked(blocks,0,action,player);
            ctx.assertTrue(player.containerMenu==main&&main.getCarried().isEmpty()&&main.getSlot(blocks).getItem().is(Items.END_STONE),
                    "inventory operations must not activate or take the button");
            player.containerMenu.clicked(blocks,1,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu==main,"right click on block preference is inert, like terrain");
            player.containerMenu.clicked(blocks,0,ClickType.PICKUP,player);
            assertChoices(ctx,player,0);
            ctx.assertTrue(army.terrain==terrain0,"opening block choices must not toggle terrain permission");
            // 搭路方块是流程（作者 11-08 晚）：选方块页点一种 = 直接进选编队页（什么都还没改）→ 全选 = 全军 → 应用到编队 → 主面板
            player.containerMenu.clicked(armyCell(BlockPreference.NETHERRACK),0,ClickType.PICKUP,player);
            ctx.assertTrue(army.blockPreference==BlockPreference.END_STONE&&army.squadBlocks.isEmpty(),"picking a block changes nothing yet");
            applyAll(ctx,player);
            ctx.assertTrue(army.blockPreference==BlockPreference.NETHERRACK&&army.terrain==terrain0,"全选 = the whole army: the default for squads without their own setting");
            for(int n:SquadPanel.list(army,SquadOps.roster(army)))ctx.assertTrue(army.squadBlocks.get(n)==BlockPreference.NETHERRACK,"全选 sets every listed squad and pool: "+n);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel panel&&panel.view()==StrikePanel.View.MAIN,"应用到编队 returns to the main panel");
            var saved=army.file.json();
            ctx.assertTrue("netherrack".equals(WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null").get("blockPreference").getAsString()),"selection must update the real saved army document");
            army.blockPreference=BlockPreference.END_STONE;army.file.read(saved);
            ctx.assertTrue(army.blockPreference==BlockPreference.NETHERRACK,"army persistence must roundtrip the saved preference");
            player.containerMenu.clicked(blocks,0,ClickType.PICKUP,player);
            assertChoices(ctx,player,1);
            player.containerMenu.clicked(armyCell(BlockPreference.COBBLESTONE),0,ClickType.PICKUP,player);
            next(ctx,player);
            var picker=(SquadPanel)player.containerMenu;
            picker.clicked(SquadPanel.OWNED_ALL,0,ClickType.PICKUP,player);
            LeaderPanelGameTests.rejectWorldWrites(ctx,()->picker.clicked(SquadPanel.CONFIRM,0,ClickType.PICKUP,player));
            ctx.assertTrue(player.containerMenu==picker,"a failed save stays on the squad picker");
            ctx.assertTrue(army.blockPreference==BlockPreference.NETHERRACK,"failed save must roll back the live preference");
            ctx.assertTrue("netherrack".equals(WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null").get("blockPreference").getAsString()),"failed save must not leave the rejected preference in memory for a later save");
            picker.clicked(SquadPanel.BACK6,0,ClickType.PICKUP,player);
            assertChoices(ctx,player,2);
            player.containerMenu.clicked(((LeaderChoices)player.containerMenu).backSlot(),0,ClickType.PICKUP,player);
            ctx.assertTrue(player.containerMenu instanceof StrikePanel panel&&panel.view()==StrikePanel.View.MAIN,"return (last row first cell, rule 7) must open the main panel");
            log("AC-BLOCK-PREFERENCE native panel terrain entry / 搭路方块 flow four choices / 全选 save / rollback / return passed");
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_end_stone",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void endStoneUsesHotbarThenRealPackSwapThenFallback(GameTestHelper ctx){placement(ctx,BlockPreference.END_STONE,110322);}
    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_netherrack",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void netherrackUsesHotbarThenRealPackSwapThenFallback(GameTestHelper ctx){placement(ctx,BlockPreference.NETHERRACK,110323);}
    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_cobblestone",structure="fakesoldiers-gametest:arena",maxTicks=500)
    public void cobblestoneUsesHotbarThenRealPackSwapThenFallback(GameTestHelper ctx){placement(ctx,BlockPreference.COBBLESTONE,110324);}

    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_scope",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void mapBotsAndStandaloneFightersKeepTheirOriginalSelectionEvenIfListed(GameTestHelper ctx){
        reset(ctx,110325);arena(ctx,6);var server=ctx.getLevel().getServer();
        String mapName="gt_bp_map",fighterName="gt_bp_fighter";
        CritFixGameTests.spawn(ctx,mapName,new Vec3(8.5,1,12.5),0);
        ctx.assertTrue(GtFixtures.fighter(ctx.getLevel(),ctx.absoluteVec(new Vec3(16.5,1,12.5)),fighterName,null,true),"standalone fixture must actually spawn");
        ctx.failIfEver(()->{
            var map=server.getPlayerList().getPlayerByName(mapName);var fighter=server.getPlayerList().getPlayerByName(fighterName);
            if(map==null||fighter==null||NullArmy.unitOf(fighter)==null)return;
            ctx.assertTrue(NullArmy.unitOf(map)==null&&NullArmy.unitOf(fighter).standalone(),"fixtures must be an independent map bot and a real standalone unit");
            var army=LeaderArmy.nul();army.blockPreference=BlockPreference.NETHERRACK;
            for(var player:java.util.List.of(map,fighter)){
                player.getInventory().clearContent();player.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.END_STONE,8));
                player.getInventory().setItem(7,new ItemStack(Items.NETHERRACK,8));
                army.members.put(player.getName().getString().toLowerCase(Locale.ROOT),1);
                ctx.assertTrue(LeaderArmy.blockPreference(player)==null,"only non-standalone registered army bots inherit material preferences");
                ctx.assertTrue(Survival.blockSlot(player)==NullKits.BLOCK_SLOT,"excluded units must keep the legacy home-slot preference");
            }
            CritFixGameTests.kill(ctx,mapName);finish(ctx);
        });
    }

    /** P-83（design/block_preference.md §3–4）：将军领到的 kit 只有黑曜石（封顶 128），偏好按军衔默认 = 黑曜石，真放出来的是黑曜石；全军偏好不压过它 */
    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_general",structure="fakesoldiers-gametest:arena",maxTicks=400)
    public void generalCarriesAndPlacesObsidianByStyleDefault(GameTestHelper ctx){
        reset(ctx,110326);arena(ctx,6);
        // 验证内置默认装备的 128 块上限。
        KitStore.removeOverride(WorldState.root(),"troop:null_general.spoke");WorldState.root().remove(LeaderArmy.PRESET_KEY);
        spawn(ctx,new Vec3(8.5,1,12.5),-90,TroopFixture.GENERAL,null);
        UUID[] actor={null};long[] at={-1};
        BlockPos target=new BlockPos(10,1,12);
        ctx.failIfEver(()->{
            var server=ctx.getLevel().getServer();
            if(actor[0]==null){
                var actors=units(ctx);if(actors.isEmpty())return;var p=actors.getFirst();actor[0]=p.getUUID();
                NullArmy.unitOf(p).command.hold(true);return;
            }
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"general remains online");
            if(!p.connection.hasClientLoaded()||HostFetch.of(p).busy())return;
            var inv=p.getInventory();
            if(at[0]<0){
                ctx.assertTrue(TroopFixture.of(NullArmy.unitOf(p))==TroopFixture.GENERAL,"fixture must be a general");
                ctx.assertTrue(inv.countItem(Items.OBSIDIAN)==128&&inv.countItem(Items.END_STONE)==0,
                        "general kit must carry obsidian capped at 128 and no end stone: obsidian="+inv.countItem(Items.OBSIDIAN)+" end_stone="+inv.countItem(Items.END_STONE));
                var army=LeaderArmy.nul();army.blockPreference=BlockPreference.COBBLESTONE;army.terrain=true;
                inv.setItem(20,new ItemStack(Items.COBBLESTONE,8));
                ctx.assertTrue(LeaderArmy.blockPreference(p)==BlockPreference.OBSIDIAN,"the general's rank default must beat the army preference: "+LeaderArmy.blockPreference(p));
                ctx.assertTrue(inv.getItem(Survival.blockSlot(p)).is(Items.OBSIDIAN),"block slot must hold obsidian");
                at[0]=ctx.getTick();return;
            }
            var input=BotInput.of(p);input.release(p);
            Survival.place(p,ctx.absolutePos(target));
            InputTick.beforeTick(p);InputTick.afterTick(p);input.release(p);
            var state=ctx.getLevel().getBlockState(ctx.absolutePos(target));
            if(!state.isAir()){
                ctx.assertTrue(state.is(net.minecraft.world.level.block.Blocks.OBSIDIAN),"the general placed "+state+" instead of obsidian");
                log("AC-BLOCK-PREFERENCE general placed obsidian %d ticks after the check",ctx.getTick()-at[0]);
                finish(ctx);return;
            }
            ctx.assertTrue(ctx.getTick()-at[0]<120,"the general did not place a block within 120 ticks");
        });
    }

    /**
     * 按编队优先（design/block_preference.md §2、§5；panel_rules 守则 5：先选做什么再选编队）：真点「给编队：黑曜石」→ 选编队页选兵所在的编队 → 确认
     * → 回到搭路方块页（守则 7 补充：子属性确认回上一级）、开头格写这一队黑曜石、存档里有；
     * 这一队的兵真放出黑曜石（全军偏好是末地石），换到别的队就跟随全军；再点「跟随全军」清掉
     */
    @GameTest(environment="fakesoldiers-gametest:ac_block_preference_squad",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void squadPriorityFromRealPanelButtonsMakesThatSquadBuildWithIt(GameTestHelper ctx){
        reset(ctx,110327);
        UUID[] actor={null};int[] stage={0},squad={-1};long[] at={-1};
        BlockPos target=new BlockPos(13,1,10);
        LeaderPanelGameTests.run(ctx,"gt_block_squad",(player,tick)->{
            var server=ctx.getLevel().getServer();
            if(tick==3){spawn(ctx,new Vec3(11.5,1,10.5),-90,TroopFixture.SOLDIER,null);return false;}
            if(tick<4)return false;
            if(actor[0]==null){
                var actors=units(ctx);if(actors.isEmpty())return false;actor[0]=actors.getFirst().getUUID();
                NullArmy.unitOf(actors.getFirst()).command.hold(true);return false;
            }
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"soldier remains online");
            if(!p.connection.hasClientLoaded()||HostFetch.of(p).busy())return false;
            var army=LeaderArmy.nul();String key=p.getName().getString().toLowerCase(Locale.ROOT);
            switch(stage[0]){
                case 0->{
                    ctx.assertTrue(army.members.containsKey(key),"fixture requires actual army membership");
                    squad[0]=army.members.get(key);army.blockPreference=BlockPreference.END_STONE;army.terrain=true;army.squadBlocks.clear();
                    var inv=p.getInventory();inv.clearContent();for(int i=0;i<9;i++)inv.setItem(i,new ItemStack(Items.STICK));
                    inv.setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.END_STONE,8));inv.setItem(7,new ItemStack(Items.OBSIDIAN,4));
                    ctx.assertTrue(LeaderArmy.blockPreference(p)==BlockPreference.END_STONE,"before: the soldier follows the army");
                    // 真面板：左键「搭路方块」→ 黑曜石 → 选编队 → 应用到编队
                    StrikePanel.open(player);
                    player.containerMenu.clicked(PanelFixtures.slot(StrikePanel.View.MAIN,StrikePanel.Control.BLOCKS),0,ClickType.PICKUP,player);
                    ctx.assertTrue(player.containerMenu instanceof LeaderChoices,"the 搭路方块 cell opens the block preference page");
                    player.containerMenu.clicked(armyCell(BlockPreference.OBSIDIAN),0,ClickType.PICKUP,player);
                    pickSquad(ctx,player,squad[0]);
                    ctx.assertTrue(army.squadBlocks.get(squad[0])==BlockPreference.OBSIDIAN,"the squad choice must be set: "+army.squadBlocks);
                    // stance_v3 §10：最后一步「应用到编队」做完回主面板；再进搭路方块页，预选上次应用到这一队的黑曜石
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel sp&&sp.view()==StrikePanel.View.MAIN,"应用到编队 returns to the main panel");
                    BlockPreferencePage.openBlockPreference(player);
                    assertChoices(ctx,player,BlockPreference.OBSIDIAN.ordinal());
                    ctx.assertTrue("obsidian".equals(WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null")
                            .getAsJsonObject(LeaderArmy.SQUAD_BLOCKS).get(String.valueOf(squad[0])).getAsString()),"the squad choice must be in the saved army document");
                    ctx.assertTrue(army.blockPreference==BlockPreference.END_STONE,"the army preference is untouched");
                    ctx.assertTrue(LeaderArmy.blockPreference(p)==BlockPreference.OBSIDIAN&&Survival.blockSlot(p)==7,"the soldier in that squad prefers obsidian");
                    int other=squad[0]==1?2:1;
                    army.members.put(key,other);
                    ctx.assertTrue(LeaderArmy.blockPreference(p)==BlockPreference.END_STONE,"a soldier of another squad still follows the army");
                    army.members.put(key,squad[0]);
                    HostFetch.forget(p.getUUID());stage[0]=1;at[0]=tick;
                }
                case 1->{
                    var input=BotInput.of(p);input.release(p);
                    var bag=HostFetch.of(p);bag.observe(p);
                    Survival.place(p,ctx.absolutePos(target));
                    bag.tick(server.getTickCount());
                    InputTick.beforeTick(p);InputTick.afterTick(p);input.release(p);
                    var state=ctx.getLevel().getBlockState(ctx.absolutePos(target));
                    if(state.isAir()){ctx.assertTrue(tick-at[0]<120,"the soldier did not place a block within 120 ticks");return false;}
                    ctx.assertTrue(state.is(net.minecraft.world.level.block.Blocks.OBSIDIAN),"the squad's soldier placed "+state+" instead of obsidian");
                    ctx.assertTrue(p.getInventory().countItem(Items.OBSIDIAN)==3&&p.getInventory().countItem(Items.END_STONE)==8,"exactly one obsidian consumed");
                    // 左键先明确选末地石，再选编队。
                    StrikePanel.open(player);
                    player.containerMenu.clicked(StrikePanel.BLOCKS_CELL,0,ClickType.PICKUP,player);
                    player.containerMenu.clicked(armyCell(BlockPreference.END_STONE),0,ClickType.PICKUP,player);
                    pickSquad(ctx,player,squad[0]);
                    ctx.assertTrue(army.squadBlocks.get(squad[0])==BlockPreference.END_STONE,"the squad is set to end stone");
                    ctx.assertTrue(player.containerMenu instanceof StrikePanel sp2&&sp2.view()==StrikePanel.View.MAIN,"应用到编队 returns to the main panel");
                    ctx.assertTrue(LeaderArmy.blockPreference(p)==BlockPreference.END_STONE,"after the change the soldier prefers end stone again");
                    log("AC-BLOCK-SQUAD-1 squad %d: panel set obsidian, soldier placed obsidian %d ticks later, set back to end stone",squad[0],tick-at[0]);
                    return true;
                }
                default->{}
            }
            return false;
        });
    }

    /** 选方块页（BlockPreferencePage.openBlockPreference，2 行）：0–3 四种方块单选，点一种直接进选编队页（作者 11-08 晚，没有确认格） */
    static int armyCell(BlockPreference p){return p.ordinal();}

    private static void next(GameTestHelper ctx,ServerPlayer player){
        ctx.assertTrue(player.containerMenu instanceof SquadPanel sp&&PanelFixtures.mode(sp)==SquadPanel.Mode.PICK,"clicking a block opens the squad picker (rule 5)");
    }

    private static void applyAll(GameTestHelper ctx,ServerPlayer player){
        next(ctx,player);
        var picker=(SquadPanel)player.containerMenu;
        picker.clicked(SquadPanel.OWNED_ALL,0,ClickType.PICKUP,player);
        ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.APPLY),"the last step is 应用到编队");
        var confirm=picker.getSlot(SquadPanel.CONFIRM).getItem();var summary=LoreAsserts.dump(confirm);
        ctx.assertTrue(LoreAsserts.kv(confirm,"搭路方块")!=null&&summary.contains("全选同时设置全军默认"),"confirmation shows material and full-army effect: "+summary);
        picker.clicked(SquadPanel.CONFIRM,0,ClickType.PICKUP,player);
    }

    /** 选编队页只选 squad →「应用到编队」（回主面板，stance_v3 §10） */
    private static void pickSquad(GameTestHelper ctx,ServerPlayer player,int squad){
        next(ctx,player);
        var picker=(SquadPanel)player.containerMenu;
        picker.clicked(SquadPanel.CLEAR,0,ClickType.PICKUP,player);
        int at=PanelFixtures.squadCellIndex(picker, squad);
        ctx.assertTrue(at>=0,"squad "+squad+" is listed in the picker");
        picker.clicked(at,0,ClickType.PICKUP,player);
        ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals(PanelFlow.APPLY),"the last step is 应用到编队");
        picker.clicked(SquadPanel.CONFIRM,0,ClickType.PICKUP,player);
    }

    private static void placement(GameTestHelper ctx,BlockPreference preference,long seed){
        reset(ctx,seed);arena(ctx,6);
        spawn(ctx,new Vec3(8.5,1,12.5),-90,TroopFixture.SOLDIER,null);
        UUID[] actor={null};long[] phaseAt={-1},fetchedAt={-1};int[] phase={0};
        Item preferred=item(preference),fallback=preference==BlockPreference.COBBLESTONE?Items.END_STONE:Items.COBBLESTONE;
        BlockPos[] targets={new BlockPos(10,1,12),new BlockPos(10,1,13),new BlockPos(10,1,11)};
        ctx.failIfEver(()->{
            var server=ctx.getLevel().getServer();
            if(actor[0]==null){
                var actors=units(ctx);if(actors.isEmpty())return;var p=actors.getFirst();actor[0]=p.getUUID();
                NullArmy.unitOf(p).command.hold(true);return;
            }
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"registered army bot remains online");
            if(!p.connection.hasClientLoaded())return;
            var inv=p.getInventory();var army=LeaderArmy.nul();String key=p.getName().getString().toLowerCase(Locale.ROOT);
            if(phaseAt[0]<0){
                inv.clearContent();for(int i=0;i<9;i++)inv.setItem(i,new ItemStack(Items.STICK));
                inv.setItem(NullKits.BLOCK_SLOT,new ItemStack(fallback,8));inv.setItem(7,new ItemStack(preferred,2));
                army.blockPreference=preference;army.terrain=true;
                ctx.assertTrue(army.members.containsKey(key),"fixture requires actual army membership");
                Integer squad=army.members.remove(key);
                ctx.assertTrue(LeaderArmy.blockPreference(p)==null&&Survival.blockSlot(p)==NullKits.BLOCK_SLOT,"unassigned bots retain original block selection");
                army.members.put(key,squad);
                ctx.assertTrue(LeaderArmy.blockPreference(p)==preference&&Survival.blockSlot(p)==7,"mixed hotbar must choose the army's material over the legacy home block");
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p)==10,"material preference must not change the total planning budget");
                HostFetch.forget(p.getUUID());phaseAt[0]=ctx.getTick();return;
            }
            var input=BotInput.of(p);input.release(p);
            var bag=HostFetch.of(p);bag.observe(p);
            Survival.place(p,ctx.absolutePos(targets[phase[0]]));
            bag.tick(server.getTickCount());
            // Isolate the production inventory/placement input path from this held actor's brain.
            InputTick.beforeTick(p);InputTick.afterTick(p);input.release(p);
            var state=ctx.getLevel().getBlockState(ctx.absolutePos(targets[phase[0]]));
            if(!state.isAir()){
                Item expected=phase[0]<2?preferred:fallback;
                ctx.assertTrue(state.getBlock().asItem()==expected,"native placement used the wrong material in phase "+phase[0]);
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(p)==9-phase[0],"each native placement must consume exactly one real block");
                if(phase[0]==0){
                    ctx.assertTrue(inv.getItem(7).is(preferred)&&inv.getItem(7).getCount()==1,"first placement must consume the preferred hotbar stack");
                    inv.setItem(20,inv.getItem(7).copy());inv.setItem(7,new ItemStack(Items.STICK));
                    ctx.assertTrue(Survival.blockSlot(p)<0,"fallback in a full hotbar must not bypass a preferred block still present in the main inventory");
                    phase[0]=1;phaseAt[0]=ctx.getTick();fetchedAt[0]=server.getTickCount();return;
                }
                if(phase[0]==1){
                    ctx.assertTrue(inv.countItem(preferred)==0,"the last preferred block must actually be exhausted");
                    // S2-6 起换物是 invTxn 原子，档 3 整个事务 1 tick：提交与完成可在同一 tick（实测 opened=44 swapped=44）；"走真背包事务"由完成回调置 swappedAt 证明
                    ctx.assertTrue(bag.openedAt>=fetchedAt[0]&&bag.swappedAt>=bag.openedAt,"main-inventory preference must use the real backpack SWAP transaction: opened="+bag.openedAt+" swapped="+bag.swappedAt);
                    ctx.assertTrue(inv.countItem(fallback)==8,"fetching the preferred block must preserve the displaced fallback stock");
                    phase[0]=2;phaseAt[0]=ctx.getTick();return;
                }
                ctx.assertTrue(inv.countItem(fallback)==7,"fallback must consume existing inventory after preference exhaustion");
                log("AC-BLOCK-PREFERENCE %s actual three placements consumed 2 preferred + 1 fallback, native pack swap opened=%d swapped=%d",preference.id,bag.openedAt,bag.swappedAt);
                finish(ctx);return;
            }
            ctx.assertTrue(ctx.getTick()-phaseAt[0]<120,"native material placement or pack fetch stalled in phase "+phase[0]+": "+bag.debug());
        });
    }

    private static Item item(BlockPreference preference){return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(preference.id));}

    private static void assertChoices(GameTestHelper ctx,ServerPlayer player,int selected){
        ctx.assertTrue(player.containerMenu instanceof LeaderChoices,"the 搭路方块 page must be open");
        var choices=player.containerMenu;
        for(int i=0;i<BlockPreference.values().length;i++)ctx.assertTrue(choices.getSlot(armyCell(BlockPreference.values()[i])).getItem().is(item(BlockPreference.values()[i]))
                &&choices.getSlot(armyCell(BlockPreference.values()[i])).getItem().hasFoil()==(i==selected),"four materials, the ticked one is the only enchanted choice");

    }
}
