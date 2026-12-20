package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.MenuGuard;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/**
 * first_principles_1104 S2-6（invTxn 原子，atoms_framework §2）验收：真兵、真原生输入。
 * 档 3（最好的兵，inv.stepGap = 0）补隐身取药、补给盒开→取→关都在一 tick 内开关，tick 末从来看不到界面；
 * 低档 stepGap &gt; 0 时相邻两步按抽样间隔；误开别人的界面当 tick 关掉，被挡的右键下一 tick 潜行接上。
 * 每个测试用自己的 test_environment（同环境的测试会同批并行、互相干扰）。
 */
public class InvTxnGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_invtxn_splash",structure="fakesoldiers-gametest:arena",maxTicks=600)
    public void tierThreeWraithFetchesInvisibilityWithinOneTick(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx,110380);SoldierGameTests.bestBot();
        int[] phase={0},baseline={0},openSeen={0},doneBase={0};long[] since={0};
        LeaderPanelGameTests.run(ctx,"gt_txn_splash",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            if(phase[0]==0){
                if(tick<3)return false;
                NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage Wraith");
                phase[0]=1;return false;
            }
            var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
            if(row==null)return false;
            var unit=row.getValue();var player=server.getPlayerList().getPlayer(unit.id);
            if(player==null)return false;
            var input=BotInput.of(player);
            int used=player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
            if(phase[0]==1){
                ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release Wraith");
                ctx.assertTrue(unit.habits.profile().num("inv.stepGap",-1)==0,"tier 3 draws stepGap 0");
                for(int slot=0;slot<36;slot++)if(player.getInventory().getItem(slot).is(Items.SPLASH_POTION))player.getInventory().setItem(slot,ItemStack.EMPTY);
                player.getInventory().setItem(16,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.LONG_INVISIBILITY));
                player.removeEffect(MobEffects.INVISIBILITY);
                player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,150));
                baseline[0]=used;doneBase[0]=input.playerTxnsDone;since[0]=tick;phase[0]=2;return false;
            }
            if(InventoryInput.inventoryOpen(player))openSeen[0]++;
            ctx.assertTrue(openSeen[0]==0,"tier-3 inventory transaction must open and close inside one tick: open at tick end t="+(tick-since[0]));
            var effect=player.getEffect(MobEffects.INVISIBILITY);
            if(used>baseline[0]&&effect!=null&&effect.getDuration()>200){
                ctx.assertTrue(input.playerTxnsDone>doneBase[0],"the potion came out of the backpack through a completed transaction");
                ctx.assertTrue(player.containerMenu.getCarried().isEmpty(),"transaction ends with an empty cursor");
                SoldierGameTests.log("S2-6 splash renewed at t=%d txnsDone=%d txnTicks=%d",tick-since[0],input.playerTxnsDone-doneBase[0],input.txnTicks);
                return true;
            }
            ctx.assertTrue(tick-since[0]<400,"renewal did not finish: why="+BrainProbe.of(unit).legacy("shadow.invisibility.blockedBy()",String.class));
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_invtxn_box",structure="fakesoldiers-gametest:arena_open",maxTicks=800)
    public void tierThreeSupplyBoxOpenTakeCloseWithinOneTick(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx,110381);SoldierGameTests.bestBot();
        int[] stage={0},boxSeen={0};
        boolean terrain=TerrainFixture.enabled;
        LeaderPanelGameTests.run(ctx,"gt_txn_box",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                if(stage[0]==0){
                    if(tick<3)return false;
                    TerrainFixture.enabled=true;
                    NullStrike.settings(leader).setCount(TroopFixture.SOLDIER.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage one actual unit");stage[0]=1;return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                if(row==null)return false;
                var actor=server.getPlayerList().getPlayer(row.getValue().id);if(actor==null)return false;
                if(stage[0]==1){
                    ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release actual unit");
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
                    actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));
                    actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    ItemStack box=new ItemStack(Items.BLUE_SHULKER_BOX);
                    box.set(DataComponents.CUSTOM_NAME,Component.literal("实际备用盒").withStyle(st->st.withItalic(false)));
                    box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64),new ItemStack(Items.DIAMOND,3))));
                    actor.getInventory().setItem(9,box);stage[0]=2;return false;
                }
                var input=BotInput.of(actor);
                if(actor.containerMenu instanceof ShulkerBoxMenu)boxSeen[0]++;
                ctx.assertTrue(boxSeen[0]==0,"tier-3 open-take-close must not leave the box menu open at any tick end");
                if(input.containerTxnsDone>0&&actor.getInventory().countItem(Items.WIND_CHARGE)==64){
                    ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&actor.containerMenu.getCarried().isEmpty(),"closed with an empty cursor in the same tick");
                    SoldierGameTests.log("S2-6 box taken in one tick at t=%d txnTicks=%d",tick,input.txnTicks);
                    TerrainFixture.enabled=terrain;return true;
                }
                ctx.assertTrue(tick<700,"supply box transfer did not happen: phase="+(BrainProbe.of(row.getValue()).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class)==null?-1:BrainProbe.of(row.getValue()).legacy("shadow.restock.phase()",Integer.class)));
                return false;
            } catch(RuntimeException failure){TerrainFixture.enabled=terrain;throw failure;}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_invtxn_gap",structure="fakesoldiers-gametest:arena_open",maxTicks=300)
    public void lowTierStepGapSpacesEveryStep(GameTestHelper ctx) {
        final int gap=2;
        InvTxn[] txn={null};int[] openAt={-1},pickAt={-1},placeAt={-1},closeAt={-1};
        isolated(ctx,"gap",110382,a->{
            a.getInventory().setItem(9,new ItemStack(Items.GOLDEN_CARROT,7));
            NullArmy.unitOf(a).habits.profile().override("inv.stepGap",gap);
        },(a,in,t)->{
            if(txn[0]==null)txn[0]=InvTxn.player(InvOp.pickup(9),InvOp.pickup(36+3),InvOp.pickup(9));
            if(openAt[0]<0&&InventoryInput.inventoryOpen(a))openAt[0]=t;
            if(pickAt[0]<0&&a.containerMenu.getCarried().is(Items.GOLDEN_CARROT))pickAt[0]=t;
            if(placeAt[0]<0&&a.getInventory().getItem(3).is(Items.GOLDEN_CARROT))placeAt[0]=t;
            if(closeAt[0]<0&&txn[0].finished())closeAt[0]=t;
            if(closeAt[0]>=0){
                ctx.assertTrue(txn[0].result().done(),"low-tier transaction completes: "+txn[0].result());
                ctx.assertTrue(pickAt[0]-openAt[0]==gap&&placeAt[0]-pickAt[0]==gap,"each step waits stepGap ticks: open="+openAt[0]+" pick="+pickAt[0]+" place="+placeAt[0]);
                ctx.assertTrue(closeAt[0]>placeAt[0]&&!InventoryInput.inventoryOpen(a)&&a.containerMenu.getCarried().isEmpty(),"closed afterwards with an empty cursor");
                ctx.assertTrue(a.getInventory().getItem(9).isEmpty()&&a.getInventory().getItem(3).getCount()==7,"the stack moved from slot 9 to hotbar 3");
                SoldierGameTests.log("S2-6 gap=%d open=%d pick=%d place=%d close=%d",gap,openAt[0],pickAt[0],placeAt[0],closeAt[0]);
                return true;
            }
            ctx.assertTrue(t<60,"low-tier transaction never finished");
            InventoryInput.submitTxn(a,txn[0]);
            return false;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_invtxn_misclick",structure="fakesoldiers-gametest:arena_open",maxTicks=400)
    public void misclickedHopperClosesTheSameTickAndTheAppleContinuesSneaking(GameTestHelper ctx) {
        int[] base={-1},menus={0},strayAt={-1},eatAt={-1};BlockPos[] at={null};
        var previous=MenuGuard.unknownForTests;
        isolated(ctx,"misclick",110383,a->{
            // 守卫认不出的方块（模组容器之类）才会被误开：让守卫把漏斗当成普通方块；测试结束（成败）都还原
            MenuGuard.unknownForTests=st->st.is(Blocks.HOPPER);
            a.getInventory().setItem(0,new ItemStack(Items.GOLDEN_APPLE,4));a.getInventory().setSelectedSlot(0);a.setHealth(8);
            at[0]=a.blockPosition().east();ctx.getLevel().setBlockAndUpdate(at[0],Blocks.HOPPER.defaultBlockState());
            ctx.getLevel().setBlockAndUpdate(at[0].above(),Blocks.AIR.defaultBlockState());
        },(a,in,t)->{
            try {
                int used=a.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE));
                if(base[0]<0)base[0]=used;
                if(a.containerMenu instanceof HopperMenu)menus[0]++;
                ctx.assertTrue(menus[0]==0,"the misclicked hopper must be closed in the tick it opened t="+t+" strays="+in.strayCloses);
                if(strayAt[0]<0&&in.strayCloses>0)strayAt[0]=t;
                if(eatAt[0]<0&&a.isUsingItem()&&a.getUseItem().is(Items.GOLDEN_APPLE))eatAt[0]=t;
                if(used>base[0]){
                    ctx.assertTrue(strayAt[0]>=0,"the fixture really misclicked the hopper once");
                    ctx.assertTrue(in.strayCloses==1,"after the ban the guard sneaks: no second misclick, strays="+in.strayCloses);
                    ctx.assertTrue(eatAt[0]>=strayAt[0]&&eatAt[0]-strayAt[0]<=2,"the blocked right click is re-sent with sneak at once: stray="+strayAt[0]+" eat="+eatAt[0]);
                    ctx.assertTrue(MenuGuard.banned(a,at[0],a.level().getServer().getTickCount()),"the hopper is in the failure memory");
                    SoldierGameTests.log("S2-6 misclick stray=%d eat=%d ate=%d sneaks=%d",strayAt[0],eatAt[0],t,in.menuSneaks);
                    MenuGuard.unknownForTests=previous;
                    return true;
                }
                ctx.assertTrue(t<200,"golden apple was never eaten: using="+a.isUsingItem()+" sneaking="+a.isShiftKeyDown()+" strays="+in.strayCloses);
                MenuGuardGameTests.aimAt(a,Vec3.atCenterOf(at[0]));BotInput.holdUse(a);
                return false;
            } catch(RuntimeException failure){MenuGuard.unknownForTests=previous;throw failure;}
        });
    }

    interface Body { boolean tick(net.minecraft.server.level.ServerPlayer actor, BotInput input, int t); }

    /** 真兵、真输入层，大脑摘掉（同 MenuGuardGameTests.isolated） */
    private static void isolated(GameTestHelper ctx,String tag,long seed,java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> kit,Body body) {
        SoldierGameTests.reset(ctx,seed);
        String[] name={null};int[] phase={0},start={-1};
        LeaderPanelGameTests.run(ctx,"gt_txn_"+tag,(leader,tick)->{
            var server=ctx.getLevel().getServer();
            ctx.assertTrue(start[0]<0?tick<150:tick-start[0]<=260,tag+" fixture timed out phase="+phase[0]);
            if(phase[0]==0){
                if(tick<3)return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),ctx.absoluteVec(new Vec3(10.5,1,12.5)),0,
                        TroopFixture.SOLDIER,leader.getUUID(),false,4),"spawn a real controlled army actor");
                name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
            }
            var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
            if(actor==null||actor.tickCount<5)return false;
            var input=BotInput.of(actor);
            if(phase[0]==1){
                if(HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor)||InventoryInput.inventoryBusy(actor)||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||!actor.onGround())return false;
                BrainSystem.remove(actor.getUUID());input.release(actor);actor.getInventory().clearContent();
                kit.accept(actor);
                start[0]=tick;phase[0]=2;return false;
            }
            input.release(actor);
            return body.tick(actor,input,tick-start[0]-1);
        });
    }
}
