package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.PearlRodStorage;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.world.SupplyMarks;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.reflex.*;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

public class TotemReserveGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_totem_reserve_role",structure="fakesoldiers-gametest:arena",maxTicks=650)
    public void defaultUnderscoreActuallyPopsAndReplacesFromMainInventoryWithAFullHotbar(GameTestHelper ctx) {
        var root=WorldState.root();var saved=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
        Runnable restore=()->{if(saved==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,saved.deepCopy());};
        int[] phase={0},at={0},total={0},txns={0};ItemStack[] reserve={null},block={null};boolean[] menu={false},pinned={false};
        LeaderPanelGameTests.run(ctx,"gt_totem_role",(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            try {
                ctx.assertTrue(tick<600,"default totem refill did not complete phase="+phase[0]);
                if(phase[0]==0) {
                    if(tick<3)return false;
                    KitStore.removeOverride(root,GtFixtures.UNDERSCORE.kit());
                    ctx.assertTrue(GtFixtures.spawn(world,ctx.absoluteVec(new Vec3(13.5,1,12.5)),0,
                            GtFixtures.UNDERSCORE,leader.getUUID(),false,4),"spawn actual default dispatched character with normal Brain");
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                // 本测的是「副手常态 = 图腾」的补回：习惯钉 totem（作者 10-26：offhand.default=shield → 盾、totem → 图腾），不随出兵抽到 shield（R6-6）
                if(unit!=null&&!pinned[0]){unit.habits.profile().override("offhand.default","totem");pinned[0]=true;}
                if(actor==null||actor.tickCount<4)return false;
                ctx.assertTrue(actor.isAlive()&&TroopFixture.of(unit)==null
                        &&unit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID(), false)&&!BrainProbe.of(unit).legacy("command.held()",Boolean.class),"normal live role must retain its real Brain lifecycle");
                if(phase[0]==1) {
                    if(tick<80||!actor.connection.hasClientLoaded()||!ItemCaps.totem(actor.getOffhandItem())
                            ||ItemCaps.totem(actor.getMainHandItem())||InventoryInput.inventoryOpen(actor)||HostFetch.of(actor).busy()||BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class))return false;
                    ctx.assertTrue(BotInput.hotbar(actor,ItemCaps::totem)<0,"initial real F must have moved the prepared hotbar totem into offhand");
                    for(int i=0;i<9;i++)ctx.assertTrue(!actor.getInventory().getItem(i).isEmpty(),"default post-F hotbar must be full, not create an easy empty-slot fixture: "+i);
                    int source=-1;for(int i=9;i<36&&source<0;i++)if(ItemCaps.totem(actor.getInventory().getItem(i)))source=i;
                    ctx.assertTrue(source>=9,"actual default reserve totems must already exist in the main inventory");
                    var original=actor.getInventory().getItem(source);var data=original.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
                    data.putString("gt-totem-reserve","preserve-original");original.set(DataComponents.CUSTOM_DATA,CustomData.of(data));reserve[0]=original.copy();
                    int flex=HostFetch.of(actor).flexSlot();ctx.assertTrue(flex>=0&&ItemCaps.block(actor.getInventory().getItem(flex)),"real flex slot starts with the character's original building blocks");
                    var originalBlock=actor.getInventory().getItem(flex);var blockData=originalBlock.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
                    blockData.putString("gt-block-reserve","preserve-displaced");originalBlock.set(DataComponents.CUSTOM_DATA,CustomData.of(blockData));
                    block[0]=originalBlock.copy();total[0]=totems(actor);ctx.assertTrue(total[0]>=2,"real default supplies include a consumable and an existing reserve");
                    // hotbar_v2 §2：背包里的图腾由 TotemSwap 的取物原子直接换进副手（不再由宿主 Backpack 先补进快捷栏再按 F）；真开过背包看兵自己完成的玩家背包事务数
                    txns[0]=BotInput.of(actor).playerTxnsDone;
                    int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                    ctx.assertTrue(actor.hurtServer(world,world.damageSources().generic(),1000f),"native lethal damage must be accepted after login");
                    ctx.assertTrue(actor.isAlive()&&!ItemCaps.totem(actor.getOffhandItem())&&actor.getHealth()==1f&&actor.getAbsorptionAmount()==8f
                            &&actor.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING))==used+1,
                            "actual offhand pop must produce native 1 HP + 8 absorption and increment vanilla consumption");
                    ctx.assertTrue(totems(actor)==total[0]-1,"pop consumes exactly one real existing totem");
                    at[0]=tick;phase[0]=2;return false;
                }
                // S2-6：档 3 背包事务一 tick 开关，tick 末看不到界面；兵自己完成了一笔玩家背包事务（playerTxnsDone 前进）同样是"真开过背包"的证据
                menu[0]|=InventoryInput.inventoryOpen(actor)||BotInput.of(actor).playerTxnsDone>txns[0];
                ctx.assertTrue(totems(actor)==total[0]-1,"inventory transfer/F must never create or destroy any additional reserve totems");
                if(!ItemCaps.totem(actor.getOffhandItem())) {
                    ctx.assertTrue(tick-at[0]<80,"same perceived need must fetch the reserve totem with a full hotbar: "+HostFetch.of(actor).debug());return false;
                }
                ctx.assertTrue(menu[0]&&BotInput.of(actor).playerTxnsDone>txns[0]
                        &&!InventoryInput.inventoryOpen(actor)&&actor.containerMenu.getCarried().isEmpty(),"a real open/SWAP-to-offhand/close must deliver the offhand refill");
                ctx.assertTrue(ItemStack.matches(actor.getOffhandItem(),reserve[0]),"the refill must use the exact original reserve stack/components, never a replacement or direct new kit");
                ctx.assertTrue(contains(actor,block[0]),"the original displaced flex block stack must remain intact in inventory");
                SoldierGameTests.log("AC-TOTEM-RESERVE real default role initial F/pop/9-vitality/full-hotbar reserve→menu SWAP→offhand passed ticks=%d total=%d→%d maxHit=%.2f habitLine=%.2f",tick-at[0],total[0],totems(actor),unit.st.maxHit,unit.habits.profile().num("offhand.totemAt",-1));
                restore.run();return true;
            }catch(RuntimeException failure){restore.run();throw failure;}
        });
    }

    /**
     * B10（群报「下划线副手图腾用掉后不从背包补」）：_________ 连爆两次，每次都由 TotemSwap 从背包主区取原来那一组补进副手（hotbar v2 0a6a199b，TotemSwap.java:13）；
     * 快捷栏一直没有图腾，图腾总数只按爆掉的减。上一项只爆一次。
     * 11-08 作者「背包要留 5 格」（dc73a94b）起备用图腾进备用盒、主包只保住 2 个在手边（快捷栏那个开局 F 进副手，主包剩 1 个）：
     * 第 2 下之前主包没有备用图腾时，等兵自己开盒补给（ShulkerRestock）把图腾取回身上再爆，总数照旧只按爆掉的减
     */
    @GameTest(environment="fakesoldiers-gametest:ac_totem_reserve_underscore",structure="fakesoldiers-gametest:arena",maxTicks=1500)
    public void underscoreRefillsTheOffhandTotemFromTheBackpackAfterEveryPop(GameTestHelper ctx) {
        var root=WorldState.root();var saved=root.has(KitStore.KEY)?root.get(KitStore.KEY).deepCopy():null;
        Runnable restore=()->{if(saved==null)root.remove(KitStore.KEY);else root.add(KitStore.KEY,saved.deepCopy());};
        int[] phase={0},at={0},total={0},txns={0},pops={0},sourceSlot={-1};ItemStack[] reserve={null};boolean[] pinned={false};
        LeaderPanelGameTests.run(ctx,"gt_totem_underscore",(leader,tick)->{
            var world=ctx.getLevel();var server=world.getServer();
            try {
                ctx.assertTrue(tick<1450,"underscore totem refill did not complete phase="+phase[0]+" pops="+pops[0]);
                if(phase[0]==0) {
                    if(tick<3)return false;
                    KitStore.removeOverride(root,GtFixtures.UNDERSCORE.kit());
                    ctx.assertTrue(GtFixtures.spawn(world,ctx.absoluteVec(new Vec3(13.5,1,12.5)),0,
                            GtFixtures.UNDERSCORE,leader.getUUID(),false,4),"spawn the default _________ with its normal Brain");
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(GtFixtures.UNDERSCORE.nick());var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                // 同上一项：测的是「副手常态 = 图腾」的补回，习惯钉 totem，不随出兵抽到 shield（R6-6）
                if(unit!=null&&!pinned[0]){unit.habits.profile().override("offhand.default","totem");pinned[0]=true;}
                if(actor==null||actor.tickCount<4)return false;
                ctx.assertTrue(actor.isAlive()&&TroopFixture.of(unit)==null
                        &&unit.spec.placement().matches(GtFixtures.UNDERSCORE.row(), GtFixtures.UNDERSCORE.bot(), leader.getUUID(), false),"the _________ must survive every pop");
                if(phase[0]==1) {
                    // 爆之前：副手是图腾、背包事务都结束、上一下的无敌帧过了（否则同样 1000 点的第二下被原版吞掉）
                    if(tick<80||!actor.connection.hasClientLoaded()||!ItemCaps.totem(actor.getOffhandItem())||InventoryInput.inventoryOpen(actor)
                            ||HostFetch.of(actor).busy()||!actor.containerMenu.getCarried().isEmpty()||actor.invulnerableTime>0
                            ||BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class))return false;
                    if(pops[0]==0)ctx.assertTrue(BotInput.hotbar(actor,ItemCaps::totem)<0,"no totem on the hotbar: the refill must come from the main inventory");
                    int source=-1;for(int i=pops[0]==0?9:0;i<36&&source<0;i++)if(ItemCaps.totem(actor.getInventory().getItem(i)))source=i;
                    if(pops[0]>0&&(source<0||totems(actor)!=total[0]-pops[0])){
                        ctx.assertTrue(tick-at[0]<600,"pop "+(pops[0]+1)+": no reserve totem left on the body and the _________ did not restock one from its own box (total "+totems(actor)+")");
                        return false;
                    }
                    ctx.assertTrue(source>=9||pops[0]>0&&source>=0,"a reserve totem must be in the main inventory before pop "+(pops[0]+1));
                    sourceSlot[0]=source;var original=actor.getInventory().getItem(source);var data=original.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
                    data.putString("gt-underscore-reserve","pop"+(pops[0]+1));original.set(DataComponents.CUSTOM_DATA,CustomData.of(data));reserve[0]=original.copy();
                    if(pops[0]==0)total[0]=totems(actor);
                    txns[0]=BotInput.of(actor).playerTxnsDone;
                    int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
                    ctx.assertTrue(actor.hurtServer(world,world.damageSources().generic(),1000f),"lethal damage must be accepted, pop "+(pops[0]+1));
                    ctx.assertTrue(actor.isAlive()&&!ItemCaps.totem(actor.getOffhandItem())
                            &&actor.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING))==used+1,"the offhand totem must actually pop, pop "+(pops[0]+1));
                    pops[0]++;at[0]=tick;phase[0]=2;return false;
                }
                ctx.assertTrue(totems(actor)==total[0]-pops[0],"refills must never create or destroy totems: total="+totems(actor)+" expected="+(total[0]-pops[0]));
                if(!ItemCaps.totem(actor.getOffhandItem())) {
                    ctx.assertTrue(tick-at[0]<80,"pop "+pops[0]+": the offhand must be refilled from the backpack: "+HostFetch.of(actor).debug());return false;
                }
                // 盒里取回的图腾落在快捷栏（补给的目标格）：从快捷栏补进副手是 F，不经背包事务；背包主区那一组照旧要兵自己开背包换
                ctx.assertTrue(sourceSlot[0]<9||BotInput.of(actor).playerTxnsDone>txns[0],"pop "+pops[0]+": the refill must be the bot's own inventory transaction");
                ctx.assertTrue(ItemStack.matches(actor.getOffhandItem(),reserve[0]),"pop "+pops[0]+": the refill must be the exact reserve stack from the main inventory");
                SoldierGameTests.log("AC-TOTEM-RESERVE-UNDERSCORE pop %d refilled in %d ticks total=%d",pops[0],tick-at[0],totems(actor));
                if(pops[0]<2){phase[0]=1;return false;}
                restore.run();return true;
            }catch(RuntimeException failure){restore.run();throw failure;}
        });
    }

    /**
     * hotbar_v2 §2 起宿主不再给图腾备货（Backpack 的「平时补一个进快捷栏」与它的危险门一起删了；要图腾时由 TotemSwap 当场取进副手）：
     * 健康、快捷栏满、背包有图腾，宿主取物一侧照样不开背包
     */
    @GameTest(environment="fakesoldiers-gametest:ac_totem_reserve_gate",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void healthyFullHotbarCannotUseEmergencyRefillToBypassTheOrdinaryDangerGate(GameTestHelper ctx) {
        external(ctx,"gt_totem_gate",(player,tick)->{
            var bag=HostFetch.of(player);
            if(tick==0) {
                player.getInventory().clearContent();for(int i=0;i<9;i++)player.getInventory().setItem(i,new ItemStack(Items.STONE,64));
                player.getInventory().setItem(20,new ItemStack(Items.TOTEM_OF_UNDYING));
            }
            bag.observe(player);bag.tick(player.level().getServer().getTickCount());
            ctx.assertTrue(bag.openedAt<0&&!bag.busy()&&!InventoryInput.inventoryOpen(player)&&player.getInventory().getItem(20).is(Items.TOTEM_OF_UNDYING),"healthy non-emergency ITEM stock cannot open a full-bar inventory near an enemy");
            return tick>=10;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_totem_reserve_air",structure="fakesoldiers-gametest:arena",maxTicks=250)
    public void existingHotbarTotemStillReachesOffhandViaNativeInputDuringAnActualJump(GameTestHelper ctx) {
        var skill=new TotemSwap(new OffhandSwap(new Dist.Fixed(0)));var view=new Snapshot();var intents=new ArrayList<Intent>();
        var profile=ContentRegistry.get().skill("totemSwap").shared();
        var run=new SkillRun(skill,null,Band.REFLEX,0,0,null);var random=Rng.of(new java.util.Random(19));
        ItemStack[] original={null};boolean[] airborne={false};
        external(ctx,"gt_totem_air",(player,tick)->{
            var input=BotInput.of(player);input.release(player);
            if(tick==0) {
                player.getInventory().clearContent();player.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                var totem=new ItemStack(Items.TOTEM_OF_UNDYING);var data=new net.minecraft.nbt.CompoundTag();data.putString("gt-air-totem","original");totem.set(DataComponents.CUSTOM_DATA,CustomData.of(data));
                player.getInventory().setItem(2,totem);original[0]=totem.copy();
                ctx.assertTrue(player.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().generic(),15f)&&player.getHealth()==5f,"real nonlethal damage establishes the low-health reflex cue");
                input.jump=true;return false;
            }
            if(ItemCaps.totem(player.getOffhandItem())) {
                ctx.assertTrue(airborne[0]&&!player.onGround()&&ItemStack.matches(player.getOffhandItem(),original[0])&&totems(player)==1,
                        "actual airborne number/F input must preserve the single original hotbar totem");return true;
            }
            ctx.assertTrue(tick<8,"existing airborne hotbar reflex must complete before this ordinary jump lands");
            if(player.onGround())return false;
            airborne[0]=true;view.self.hp=player.getHealth();view.self.absorption=player.getAbsorptionAmount();view.self.maxHit=4;
            view.self.onGround=player.onGround();view.self.gliding=player.isFallFlying();view.inv.selected=player.getInventory().getSelectedSlot();view.inv.cursorEmpty=true;
            view.inv.slots.clear();int slot=BotInput.hotbar(player,ItemCaps::totem);if(slot>=0)view.inv.slots.put(ItemIds.TOTEM,slot);
            intents.clear();skill.tick(run,new SkillContext(view,null,profile,habit(9),null,random),intents::add);
            InputWriter.write(player,input,intents,java.util.Map.of());return false;
        });
    }

    private static HabitView habit(double at){return new HabitView(){public double num(String key,double fallback){return key.equals("offhand.totemAt")?at:fallback;}public String str(String key,String fallback){return fallback;}};}
    private static int totems(ServerPlayer player){int n=0;for(boolean ender:new boolean[]{false,true}){var inv=PearlRodStorage.inventory(player,ender);for(int i=0;i<inv.getContainerSize();i++){var stack=inv.getItem(i);if(ItemCaps.totem(stack))n+=stack.getCount();if(SupplyMarks.box(stack))for(var child:SupplyMarks.boxContentsCopy(stack))if(ItemCaps.totem(child))n+=child.getCount();}}return n;}
    private static boolean contains(ServerPlayer player,ItemStack expected){for(int i=0;i<player.getInventory().getContainerSize();i++)if(ItemStack.matches(player.getInventory().getItem(i),expected))return true;return false;}
    private interface ExternalScenario{boolean tick(ServerPlayer player,int tick);}
    private static void external(GameTestHelper ctx,String name,ExternalScenario scenario){
        CritFixGameTests.floor(ctx);CritFixGameTests.spawn(ctx,name,new Vec3(10.5,1,10.5),0);int[] tick={0};boolean[] done={false};
        ctx.failIfEver(()->{if(done[0])return;var player=ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);if(player==null||player.tickCount<75||!player.connection.hasClientLoaded())return;
            try{if(scenario.tick(player,tick[0]++)){done[0]=true;HostFetch.forget(player.getUUID());CritFixGameTests.kill(ctx,name);ctx.succeed();}}
            catch(RuntimeException failure){done[0]=true;HostFetch.forget(player.getUUID());CritFixGameTests.kill(ctx,name);throw failure;}
        });
    }
}
