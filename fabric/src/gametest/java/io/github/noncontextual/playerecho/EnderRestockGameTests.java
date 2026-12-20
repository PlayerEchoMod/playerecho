package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.EnderSupply;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 末影箱补给（restock_gates_auto_1115 §一，作者 11-15）：药水、附魔金苹果、珍珠、方块四类都低于 kit 数的 1/4、不在交战的真兵，把自己的末影箱放在脚边、
 * 打开、一次取够、关上、用精准采集的镐敲回来；第二例放下后被敌人卷进交战（超过一趟的交互截止），末影箱留在原地、记录不放弃，脱战后回去开、敲回。
 * 第三例（作者 11-17「1. ok」）：指挥官身上的烟花、风弹清空（低于 1/4），末影箱里各多放一组，取回到 kit 数、多的那组留在箱里
 */
public class EnderRestockGameTests {
    static final int[] KINDS = ShulkerProbe.ENDER_KINDS;

    @GameTest(environment="fakesoldiers-gametest:ac_ender_restock",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void soldierRefillsFromItsOwnEnderChestAndMinesItBack(GameTestHelper ctx) { cycle(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_ender_restock_combat",structure="fakesoldiers-gametest:arena_open",maxTicks=2200)
    public void enderChestLeftDuringCombatIsMinedBackAfterwards(GameTestHelper ctx) { cycle(ctx,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_ender_restock_rockets",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void commanderTakesRocketsAndWindChargesBackToTheKitAmount(GameTestHelper ctx) { cycle(ctx,false,true); }

    /**
     * 作者 11-20 录像 M：选好放箱格以后兵停下来正好压在格里，原版拒绝放置，右键空按到推进契约 100 tick 硬结束。这里在 PLACE 一开始把兵挪进放箱格、
     * 只要还对着这一格放就按住：40 tick 内要换一格（自己站在格里放不下去，记失败重选），整趟照常放、开、取、敲回
     */
    @GameTest(environment="fakesoldiers-gametest:ac_ender_restock_body",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void enderChestSiteUnderTheSoldierIsPickedAgain(GameTestHelper ctx) { cycle(ctx,false,false,true); }

    /** 本兵 kit 里这一类多少件（ShulkerProbe.kitCounts 同一份：36 格 + 副手 + enderSupply） */
    static int kit(BotUnit u,net.minecraft.server.MinecraftServer server,int kind) {
        String id=u.spec.kit();
        return ShulkerProbe.kitCounts(server, id, io.github.noncontextual.playerecho.kits.Kits.effective(server, id))[kind];
    }

    static int have(net.minecraft.server.level.ServerPlayer p,int kind) {
        int n=ShulkerProbe.matches(kind,p.getOffhandItem()) ? p.getOffhandItem().getCount() : 0;
        for(int i=0;i<36;i++) if(ShulkerProbe.matches(kind,p.getInventory().getItem(i))) n+=p.getInventory().getItem(i).getCount();
        return n;
    }

    private static void cycle(GameTestHelper ctx,boolean combat) { cycle(ctx,combat,false); }

    private static void cycle(GameTestHelper ctx,boolean combat,boolean rockets) { cycle(ctx,combat,rockets,false); }

    private static void cycle(GameTestHelper ctx,boolean combat,boolean rockets,boolean body) {
        BlockPos[] pin={null}; int[] pinAt={-1}; boolean[] pinDone={false};
        int[] stage={0}, threatAt={-1}, gen={-1}, chestCount={16}; boolean[] placed={false}, opened={false}, mined={false}, leftDuringCombat={false};
        BlockPos[] site={null}; net.minecraft.world.entity.monster.zombie.Husk[] enemy={null}; int[][] kitCount={null};
        boolean terrain=TerrainFixture.enabled;
        var root=WorldState.root();
        var savedKits=root.has(KitStore.KEY) ? root.get(KitStore.KEY).deepCopy() : null;
        Runnable restoreKits=()->{
            if(savedKits==null) root.remove(KitStore.KEY);
            else root.add(KitStore.KEY,savedKits.deepCopy());
        };
        LeaderPanelGameTests.run(ctx,combat?"gt_ender_war":rockets?"gt_ender_rk":body?"gt_ender_body":"gt_ender",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    if(rockets) KitStore.removeOverride(root,"troop:null_commander.spoke");
                    var settings=NullStrike.settings(leader);
                    if(rockets) {settings.setCount(TroopFixture.SOLDIER.bot, 0);settings.setCount(TroopFixture.COMMANDER.bot, 1);} else settings.setCount(TroopFixture.SOLDIER.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage one actual unit"); stage[0]=1; return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                if(row==null) return false;
                var u=row.getValue();
                var actor=server.getPlayerList().getPlayer(u.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    kitCount[0]=new int[ShulkerProbe.KINDS];
                    for(int kind:KINDS) kitCount[0][kind]=kit(u,server,kind);
                    if(rockets) {
                        int rk=kitCount[0][EnderSupply.FIREWORK], wind=kitCount[0][EnderSupply.WIND_CHARGE];
                        ctx.assertTrue(rk>0 && wind>0,"the commander kit carries rockets and wind charges: "+java.util.Arrays.toString(kitCount[0]));
                        ctx.assertTrue(ShulkerProbe.silkPick(actor)>=0 && actor.getInventory().countItem(Items.ENDER_CHEST)>0,"the commander carries a silk touch pickaxe and ender chests");
                        // 末影箱里烟花、风弹各比 kit 数多一组；身上两样清空 = 低于 1/4，别的不动
                        var chest=actor.getEnderChestInventory(); chest.clearContent(); int at=0;
                        for(int k=0;k<(rk+63)/64+1;k++) chest.setItem(at++,new ItemStack(Items.FIREWORK_ROCKET,64));
                        for(int k=0;k<(wind+63)/64+1;k++) chest.setItem(at++,new ItemStack(Items.WIND_CHARGE,64));
                        for(int i=0;i<36;i++) {var st=actor.getInventory().getItem(i);if(ItemCaps.firework(st)||ItemCaps.windCharge(st)) actor.getInventory().setItem(i,ItemStack.EMPTY);}
                        var off=actor.getOffhandItem(); if(ItemCaps.firework(off)||ItemCaps.windCharge(off)) actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,ItemStack.EMPTY);
                        chestCount[0]=actor.getInventory().countItem(Items.ENDER_CHEST);
                        stage[0]=2; return false;
                    }
                    ctx.assertTrue(kitCount[0][4]>0 && kitCount[0][7]>0,"the soldier kit carries pearls and blocks: "+java.util.Arrays.toString(kitCount[0]));
                    // 末影箱先放好（领 kit 时 KitIssue.apply 只在 kit 设了末影箱时整箱替换；这里是自己的末影箱库存），再改背包：四类都清空 = 都低于 1/4
                    var chest=actor.getEnderChestInventory(); chest.clearContent(); int at=0;
                    for(int k=0;k<2;k++) chest.setItem(at++,new ItemStack(Items.ENDER_PEARL,16));
                    chest.setItem(at++,new ItemStack(Items.ENCHANTED_GOLDEN_APPLE,64));
                    chest.setItem(at++,new ItemStack(Items.GOLDEN_APPLE,64));
                    for(int k=0;k<4;k++) chest.setItem(at++,new ItemStack(Items.COBBLESTONE,64));
                    int potions=Math.min(kitCount[0][ShulkerProbe.ENDER_POTION],27-at);
                    for(int k=0;k<potions;k++) chest.setItem(at++,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.HEALING));
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,KitFind.pickaxe(server));
                    actor.getInventory().setItem(9,new ItemStack(Items.ENDER_CHEST,16));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(u).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                if(skill!=null && skill.site()!=null) {
                    var at=skill.site(); site[0]=BlockPos.containing(at.x(),at.y(),at.z());
                    placed[0]|=ctx.getLevel().getBlockState(site[0]).is(Blocks.ENDER_CHEST);
                    if(gen[0]<0 && skill.working()) gen[0]=skill.generation();
                }
                if(body && !pinDone[0] && skill!=null) {
                    boolean placing=skill.working() && skill.phase()==4 && site[0]!=null && ctx.getLevel().getBlockState(site[0]).isAir();
                    if(pin[0]==null && placing) { pin[0]=site[0]; pinAt[0]=tick; ModLog.LOG.info("[ender-body] pin into site {} at tick {}",pin[0],tick); }
                    if(pin[0]!=null) {
                        ctx.assertTrue(!ctx.getLevel().getBlockState(pin[0]).is(Blocks.ENDER_CHEST),"nothing can be placed into the cell the soldier stands in");
                        if(placing && pin[0].equals(site[0])) {
                            ctx.assertTrue(tick-pinAt[0]<=40,"still trying to place into its own cell "+(tick-pinAt[0])+" ticks after stepping into it (phase "+skill.phase()+")");
                            actor.snapTo(pin[0].getX()+.5,pin[0].getY(),pin[0].getZ()+.5);
                            return false;
                        }
                        pinDone[0]=true; placed[0]=false;
                        ModLog.LOG.info("[ender-body] left site {} after {} ticks: now phase {} site {}",pin[0],tick-pinAt[0],skill.phase(),skill.site());
                    }
                }
                opened[0]|=actor.containerMenu instanceof net.minecraft.world.inventory.ChestMenu||BotInput.of(actor).containerTxnsDone>0;
                mined[0]|=Kits.snapshotAll(actor).stream().anyMatch(it->it.is(Items.NETHERITE_PICKAXE)&&it.getDamageValue()>0);
                if(combat && threatAt[0]<0 && placed[0] && site[0]!=null && ctx.getLevel().getBlockState(site[0]).is(Blocks.ENDER_CHEST)) {
                    enemy[0]=SoldierGameTests.dummy(ctx,ctx.relativeVec(actor.position().add(10,0,0)));
                    enemy[0].setInvulnerable(true); threatAt[0]=tick; return false;
                }
                if(combat && enemy[0]!=null) {
                    // 交战拉得比一趟的交互截止（ShulkerRestock.DEADLINE 600 tick）还长：末影箱留在原地，本趟记录一直是 active（不放弃）
                    var task=SupplyJobs.tasks(actor.getStringUUID(),u.incarnation).stream().filter(t->t.site().equals(site[0])).findFirst().orElse(null);
                    ctx.assertTrue(task!=null && task.active(),"the placed ender chest's record stays active during combat");
                    leftDuringCombat[0]|=ctx.getLevel().getBlockState(site[0]).is(Blocks.ENDER_CHEST);
                    if(tick-threatAt[0]<700) return false;
                    ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).is(Blocks.ENDER_CHEST),"the ender chest is still where it was placed after a fight longer than the deadline");
                    var here=actor.position();
                    var hold=LeaderOrderGameTests.say(leader,String.format(java.util.Locale.ROOT,"playerecho army order area %.3f %.3f %.3f @all",here.x,here.y,here.z));
                    ctx.assertTrue(hold.result()==1,"hold at the post-combat location so ordinary follow cannot substitute for supply recovery");
                    enemy[0].discard(); enemy[0]=null;
                    return false;
                }
                if(tick%100==0) ModLog.LOG.info("[ender-cycle] combat={} rockets={} tick={} phase={} site={} placed={} opened={} mined={} pearls={} apples={} potions={} blocks={} fireworks={} wind={} chests={} why={}",combat,rockets,tick,skill==null?-1:skill.phase(),site[0],placed[0],opened[0],mined[0],
                        have(actor,4),have(actor,ShulkerProbe.ENDER_GAPPLE),have(actor,ShulkerProbe.ENDER_POTION),have(actor,7),have(actor,EnderSupply.FIREWORK),have(actor,EnderSupply.WIND_CHARGE),actor.getInventory().countItem(Items.ENDER_CHEST),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
                // 敲回来了 = 末影箱回到原来的数、原地是空的（不看镐的耐久：耐久 III 敲一下 3/4 不掉耐久，改前这一条让交战那一例 2200 tick 等不到）
                if(!placed[0]||!opened[0]||skill==null||skill.working()||combat&&threatAt[0]<0||body&&!pinDone[0]) return false;
                if(site[0]==null||!ctx.getLevel().getBlockState(site[0]).isAir()||actor.getInventory().countItem(Items.ENDER_CHEST)!=chestCount[0]) return false;
                if(rockets) for(int kind:new int[]{EnderSupply.FIREWORK,EnderSupply.WIND_CHARGE}) {
                    ctx.assertTrue(!EnderSupply.low(kind,have(actor,kind),kitCount[0][kind]),"kind "+kind+" refilled from the ender chest: have "+have(actor,kind)+" of kit "+kitCount[0][kind]);
                    ctx.assertTrue(have(actor,kind)<kitCount[0][kind]+64,"kind "+kind+" taken back to the kit amount, at most one stack over: have "+have(actor,kind)+" of kit "+kitCount[0][kind]);
                    int left=0; var chest=actor.getEnderChestInventory();
                    for(int i=0;i<chest.getContainerSize();i++) if(ShulkerProbe.matches(kind,chest.getItem(i))) left+=chest.getItem(i).getCount();
                    ctx.assertTrue(left>0,"kind "+kind+": what is beyond the kit amount stays in the ender chest");
                }
                else for(int kind:KINDS) ctx.assertTrue(!EnderSupply.low(kind,have(actor,kind),kitCount[0][kind]),"kind "+kind+" refilled from the ender chest: have "+have(actor,kind)+" of kit "+kitCount[0][kind]);
                var chests=Kits.snapshotAll(actor).stream().filter(it->it.is(Items.ENDER_CHEST)).toList();
                ctx.assertTrue(chests.size()==1 && !SupplyMarks.marked(chests.get(0)),"the mined-back ender chest stacks into the original stack and the trip marker is cleaned");
                ctx.assertTrue(actor.getInventory().countItem(Items.OBSIDIAN)==0,"silk touch: the chest came back, not obsidian");
                ctx.assertTrue(SupplyJobs.tasks(actor.getStringUUID(),u.incarnation).stream().noneMatch(SupplyJobs.Task::active),"no active supply record is left behind");
                ctx.assertTrue(!combat || leftDuringCombat[0],"the chest stayed placed through the fight");
                TerrainFixture.enabled=terrain; restoreKits.run(); return true;
            } catch(RuntimeException failure) { if(enemy[0]!=null) enemy[0].discard(); TerrainFixture.enabled=terrain; restoreKits.run(); throw failure; }
        });
    }
}
