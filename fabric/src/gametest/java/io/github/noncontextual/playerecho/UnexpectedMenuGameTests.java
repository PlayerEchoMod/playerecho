package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.SpecialItemsPanel;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Real controlled actors and packet-driven native closing; no direct cursor clear or inventory restitution. */
public class UnexpectedMenuGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_menu_crafting",structure="fakesoldiers-gametest:arena_open",maxTicks=260)
    public void craftingTableClosesAtNextHeadWithoutLosingCursorOrCraftingInputs(GameTestHelper ctx){controlled(ctx,false,false,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_menu_anvil",structure="fakesoldiers-gametest:arena_open",maxTicks=260)
    public void anvilClosesAtNextHeadWithoutExecutingUnownedClicks(GameTestHelper ctx){controlled(ctx,true,false,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_menu_crafting_full",structure="fakesoldiers-gametest:arena_open",maxTicks=260)
    public void fullInventoryCraftingCloseConservesInventoryPlusNativeDrops(GameTestHelper ctx){controlled(ctx,false,true,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_menu_anvil_full",structure="fakesoldiers-gametest:arena_open",maxTicks=260)
    public void fullInventoryAnvilCloseConservesInventoryPlusNativeDrops(GameTestHelper ctx){controlled(ctx,true,true,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_menu_player_inventory",structure="fakesoldiers-gametest:arena_open",maxTicks=260)
    public void controlledBotKeepsItsOwnPlayerInventoryOpenAndCanUseNativeClicks(GameTestHelper ctx){controlled(ctx,false,false,true);}

    private static void controlled(GameTestHelper ctx,boolean anvil,boolean full,boolean backpack) {
        SoldierGameTests.reset(ctx,110360);
        String tag=backpack?"bag":(anvil?"a":"c")+(full?"f":"n");
        String[] name={null};int[] phase={0},opened={-1},unknownClicks={0};
        Vec3[] beforeMove={null};Husk[] enemy={null};
        LeaderPanelGameTests.run(ctx,"gt_menu_"+tag,(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
                ctx.assertTrue(tick<240,"menu recovery fixture timed out phase="+phase[0]);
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
                    if(HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor)||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null)return false;
                    // Freeze only autonomous decisions; retain the actual unit registry and native input hook.
                    // 隔离输入时一并松开服务端潜行：潜行 + 手持物品时原版跳过方块交互，菜单打不开（与本测试的"满背包关菜单"无关；11-04 门控开时因靠边潜行碰上）
                    BrainSystem.remove(actor.getUUID());input.release(actor);actor.setShiftKeyDown(false);actor.getInventory().clearContent();
                    ctx.assertTrue(NullArmy.unitOf(actor)==unit,"membership must remain real after isolating input");
                    if(backpack){
                        actor.getInventory().setItem(9,new ItemStack(Items.DIAMOND,7));
                        InventoryInput.openInventory(actor);phase[0]=4;opened[0]=tick;return false;
                    }
                    if(full)for(int slot=0;slot<36;slot++)actor.getInventory().setItem(slot,new ItemStack(Items.COBBLESTONE,64));
                    var block=actor.blockPosition().east();ctx.getLevel().setBlockAndUpdate(block,anvil?Blocks.ANVIL.defaultBlockState():Blocks.CRAFTING_TABLE.defaultBlockState());
                    actor.gameMode.useItemOn(actor,ctx.getLevel(),actor.getMainHandItem(),InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(block),Direction.UP,block,false));
                    ctx.assertTrue(anvil?actor.containerMenu instanceof AnvilMenu:actor.containerMenu instanceof CraftingMenu,"actual block use must open its native menu (sneaking="+actor.isShiftKeyDown()+" input.sneak="+input.sneak+" need="+BrainProbe.of(unit).need()+")");
                    int first=anvil?0:1,second=anvil?1:2;
                    actor.containerMenu.getSlot(first).setByPlayer(new ItemStack(Items.COBBLESTONE,3));
                    actor.containerMenu.getSlot(second).setByPlayer(new ItemStack(Items.DIAMOND,7));
                    pickup(actor,second);
                    ctx.assertTrue(actor.containerMenu.getCarried().is(Items.DIAMOND)&&actor.containerMenu.getCarried().getCount()==7,"place a real clicked stack on the native cursor");
                    input.act(BotInput.Kind.INVENTORY,p->{unknownClicks[0]++;pickup(p,first);});
                    input.useHeld=true;BotInput.useOnBlock(actor);opened[0]=tick;phase[0]=2;return false;
                }
                if(phase[0]==2){
                    ctx.assertTrue(tick==opened[0]+1,"assert the immediately following native input frame");
                    ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&!InventoryInput.inventoryOpen(actor),"unowned world menu must close at next HEAD");
                    ctx.assertTrue(unknownClicks[0]==0,"no queued inventory action may touch the unowned menu");
                    ctx.assertTrue(!input.useHeld,"the stale right click must not reopen the menu");
                    ctx.assertTrue(actor.containerMenu.getCarried().isEmpty(),"vanilla close must settle its cursor");
                    int[] amounts=resources(actor);
                    ctx.assertTrue(amounts[0]==(full?36*64:0)+3&&amounts[1]==7,"native inventory plus dropped-item totals must exactly conserve inputs and cursor: cobble="+amounts[0]+" diamond="+amounts[1]);
                    SoldierGameTests.log("AC-MENU kind=%s full=%s nativeDroppedStacks=%d",anvil?"anvil":"crafting",full,amounts[2]);
                    actor.getInventory().clearContent();actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.setYRot(0);actor.setYHeadRot(0);actor.setXRot(0);beforeMove[0]=actor.position();
                    enemy[0]=ctx.spawn(EntityType.HUSK,actor.position().subtract(ctx.absoluteVec(Vec3.ZERO)).add(0,0,2.4));
                    enemy[0].setNoAi(true);enemy[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    opened[0]=tick;phase[0]=3;
                }
                if(phase[0]==3){
                    if(enemy[0].getHealth()<enemy[0].getMaxHealth()&&actor.position().distanceTo(beforeMove[0])>.05){enemy[0].discard();return true;}
                    ctx.assertTrue(tick-opened[0]<80,"movement and real attacks did not resume after native close");
                    input.release(actor);input.forward=1;BotInput.attack(actor);return false;
                }
                if(phase[0]==4){
                    ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&InventoryInput.inventoryOpen(actor),"controlled actor's player inventory must remain open");
                    input.release(actor);
                    if(tick==opened[0]+1)InventoryInput.clickSlot(actor,9,0,ClickType.PICKUP);
                    if(tick==opened[0]+2){
                        ctx.assertTrue(actor.containerMenu.getCarried().is(Items.DIAMOND),"a legitimate player inventory click must execute");
                        InventoryInput.closeInventory(actor);phase[0]=5;
                    }
                    return false;
                }
                if(phase[0]==5){
                    ctx.assertTrue(!InventoryInput.inventoryOpen(actor)&&actor.containerMenu.getCarried().isEmpty()&&actor.getInventory().countItem(Items.DIAMOND)==7,"ordinary player inventory must close with its original stack intact");
                    return true;
                }
                return false;
            }catch(RuntimeException failure){if(enemy[0]!=null)enemy[0].discard();throw failure;}
        });
    }

    private static void pickup(ServerPlayer player,int slot){
        var menu=player.containerMenu;
        // Generic ClientInventory intentionally does not predict workbench/anvil menus.
        // Exercise the actual server click and native reconciliation, never set the cursor.
        player.connection.handleContainerClick(new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(menu.containerId,menu.getStateId(),(short)slot,(byte)0,
                ClickType.PICKUP,new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(),net.minecraft.network.HashedStack.EMPTY));
    }

    private static int[] resources(ServerPlayer actor){
        int cobble=actor.getInventory().countItem(Items.COBBLESTONE),diamonds=actor.getInventory().countItem(Items.DIAMOND),drops=0;
        for(ItemEntity item:actor.level().getEntitiesOfClass(ItemEntity.class,actor.getBoundingBox().inflate(4),e->true)){
            var stack=item.getItem();if(stack.is(Items.COBBLESTONE))cobble+=stack.getCount();if(stack.is(Items.DIAMOND))diamonds+=stack.getCount();drops++;
        }
        return new int[]{cobble,diamonds,drops};
    }

    @GameTest(environment="fakesoldiers-gametest:ac_menu_real_player",structure="fakesoldiers-gametest:arena_open",maxTicks=90)
    public void unregisteredPlayerKeepsNativeMenusAndCanClaimSpecialKitItems(GameTestHelper ctx){
        int[] phase={0};
        var operators=ctx.getLevel().getServer().getPlayerList();
        LeaderPanelGameTests.run(ctx,"gt_menu_player",(player,tick)->{
            // 特殊物品只有管理员能领（作者 11-06 夜）：本夹具在领取前设为 op，结束或失败时撤销
            var entry=new net.minecraft.server.players.NameAndId(player.getGameProfile());
            try{
            ctx.assertTrue(tick<70,"player menu preservation timed out");
            ctx.assertTrue(NullArmy.unitOf(player)==null,"real-player control must not be an army actor");
            var input=BotInput.of(player);input.release(player);
            if(phase[0]==0){
                operators.op(entry,java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER),java.util.Optional.empty());
                ctx.assertTrue(Perm.op(player),"fixture: player is an operator after addToOperators");
                player.getInventory().clearContent();var block=player.blockPosition().east();ctx.getLevel().setBlockAndUpdate(block,Blocks.CRAFTING_TABLE.defaultBlockState());
                player.gameMode.useItemOn(player,ctx.getLevel(),ItemStack.EMPTY,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(block),Direction.UP,block,false));
                phase[0]=1;return false;
            }
            if(phase[0]==1){ctx.assertTrue(player.containerMenu instanceof CraftingMenu,"BotInput existence alone must not close a player's world menu");KitPanel.open(player);phase[0]=2;return false;}
            if(phase[0]==2){ctx.assertTrue(player.containerMenu instanceof KitPanel,"real Kit panel must remain open");player.containerMenu.clicked(KitPanel.SPECIAL,0,ClickType.PICKUP,player);phase[0]=3;return false;}
            if(phase[0]==3){ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel,"special-item panel must remain open");player.containerMenu.clicked(SpecialSlots.orbital(),0,ClickType.PICKUP,player);phase[0]=4;return false;}
            operators.deop(entry);
            ctx.assertTrue(player.containerMenu instanceof SpecialItemsPanel&&player.getInventory().countItem(Items.FISHING_ROD)==1,"actual special-item claim must still work after native input frames");return true;
            }catch(RuntimeException failure){operators.deop(entry);throw failure;}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_hopper_follow_restart",structure="fakesoldiers-gametest:arena_open",maxTicks=500)
    public void liveFollowingBrainRecoversAfterActualHopperUse(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx,110361);
        int[] phase={0},ready={-1},opened={-1},unknownClicks={0},resourcesBefore={0,0},wake={-1};
        String[] name={null};Vec3[] before={null},closedAt={null};Object[] sameBrain={null};BotUnit[] sameUnit={null};
        boolean[] orderMoved={false};net.minecraft.core.BlockPos[] openedBlock={null};
        LeaderPanelGameTests.run(ctx,"gt_menu_follow",(leader,tick)->{
            var server=ctx.getLevel().getServer();var world=ctx.getLevel();
            ctx.assertTrue(tick<460,"live-follow menu setup timed out phase="+phase[0]);
            Vec3 leaderStart=ctx.absoluteVec(new Vec3(30.5,1,12.5));
            if(phase[0]==0) {
                if(tick<3)return false;
                SoldierGameTests.arena(ctx,6);leader.snapTo(leaderStart);
                ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(10.5,1,12.5)),-90,
                        TroopFixture.SOLDIER,leader.getUUID(),false,4),"spawn complete brain-controlled following soldier");
                name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
            }
            var unit=NullArmy.units().get(name[0]);var actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
            if(actor==null||BrainProbe.of(unit).legacy("shadow",Soldier.class)==null||actor.tickCount<5)return false;
            var input=BotInput.of(actor);
            if(ready[0]<0){ready[0]=tick;before[0]=actor.position();sameUnit[0]=unit;sameBrain[0]=BrainProbe.of(unit).legacy("shadow",Soldier.class);}
            ctx.assertTrue(unit==sameUnit[0]&&BrainProbe.of(unit).legacy("shadow",Soldier.class)==sameBrain[0],"menu round trip must retain the same unit and brain");
            if(phase[0]==1) {
                ctx.assertTrue(tick-ready[0]<100,"setup: original FOLLOW must actually move before menu interference");
                if(BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class)==null||!BrainProbe.of(unit).legacy("order().move()",Boolean.class)||actor.position().distanceTo(before[0])<.5||HostFetch.of(actor).busy()||InventoryInput.inventoryOpen(actor))return false;
                int[] original=resources(actor);resourcesBefore[0]=original[0];resourcesBefore[1]=original[1];
                var table=actor.blockPosition().east();openedBlock[0]=table;world.setBlockAndUpdate(table,Blocks.HOPPER.defaultBlockState());
                actor.gameMode.useItemOn(actor,world,actor.getMainHandItem(),InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(table),Direction.UP,table,false));
                ctx.assertTrue(actor.containerMenu instanceof net.minecraft.world.inventory.HopperMenu,"native right click must open the real hopper handler while Brain remains registered");
                actor.containerMenu.getSlot(0).setByPlayer(new ItemStack(Items.COBBLESTONE,3));
                actor.containerMenu.getSlot(1).setByPlayer(new ItemStack(Items.DIAMOND,7));pickup(actor,1);
                ctx.assertTrue(actor.containerMenu.getCarried().getCount()==7,"native clicked cursor stack");
                input.act(BotInput.Kind.INVENTORY,p->{unknownClicks[0]++;pickup(p,0);});
                input.useHeld=true;BotInput.useOnBlock(actor);opened[0]=tick;phase[0]=2;
                SoldierGameTests.log("MENU-FOLLOW open tick=%d order=%s owner=%s why=%s",tick,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),input.moveBy,BrainSystem.why(unit.id));
                return false;
            }
            if(phase[0]==2) {
                ctx.assertTrue(tick==opened[0]+1,"check next actual HEAD, not a later timeout");
                ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&!InventoryInput.inventoryOpen(actor),"next HEAD must close unexpected hopper handler with live Brain");
                ctx.assertTrue(unknownClicks[0]==0&&!input.useHeld&&actor.containerMenu.getCarried().isEmpty(),"no unowned click or held-use replay may touch/reopen menu");
                int[] amounts=resources(actor);
                var hopper=(net.minecraft.world.Container)world.getBlockEntity(openedBlock[0]);
                for(int slot=0;slot<hopper.getContainerSize();slot++){var stack=hopper.getItem(slot);if(stack.is(Items.COBBLESTONE))amounts[0]+=stack.getCount();if(stack.is(Items.DIAMOND))amounts[1]+=stack.getCount();}
                ctx.assertTrue(amounts[0]==resourcesBefore[0]+3&&amounts[1]==resourcesBefore[1]+7,"native bot plus hopper plus drops must conserve cursor and stored contents");
                closedAt[0]=actor.position();opened[0]=tick;phase[0]=3;
                SoldierGameTests.log("MENU-FOLLOW closed tick=%d nextHead=true sameBrain=true resources=%s",tick,java.util.Arrays.toString(amounts));
            }
            int elapsed=tick-opened[0];leader.snapTo(leaderStart.add(0,0,Math.min(15,elapsed*FollowCmdGameTests.WALK)));
            var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);orderMoved[0]|=order!=null&&order.move();
            if(orderMoved[0]&&Math.hypot(actor.getX()-closedAt[0].x,actor.getZ()-closedAt[0].z)>=.3&&wake[0]<0)wake[0]=elapsed;
            if(elapsed%5==0)SoldierGameTests.log("MENU-FOLLOW restart t=%d server=%d snapshot=%s held=%s starting=%s homing=%s escrow=%s order=%s pos=%s velocity=%s moveOwner=%s lookOwner=%s keys=%d,%d branch=%s branchTick=%d sustain=%s restock=%s why=%s",
                    elapsed,server.getTickCount(),BrainProbe.of(unit).legacy("shadow.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class)==null?null:BrainProbe.of(unit).legacy("shadow.snap.tick",Long.class),BrainProbe.of(unit).legacy("command.held()",Boolean.class),BrainProbe.of(unit).legacy("command.starting()",Boolean.class),BrainProbe.of(unit).legacy("command.homing()",Boolean.class),EquipmentEscrow.held(actor),order,ctx.relativeVec(actor.position()),actor.getDeltaMovement(),input.moveBy,input.lookBy,input.forward,input.strafe,unit.followBranch,unit.followBranchTick,BrainProbe.of(unit).legacy("shadow.sustain.active()",Boolean.class),BrainProbe.of(unit).legacy("shadow.restock.active()",Boolean.class),BrainSystem.why(unit.id));
            if(elapsed<100)return false;
            ctx.assertTrue(wake[0]>=0,"same-brain native follow movement must resume within original100tick restart gate");
            ctx.assertTrue(actor.containerMenu==actor.inventoryMenu&&unknownClicks[0]==0,"closed hopper must not reopen or receive stale inventory actions");
            SoldierGameTests.log("MENU-FOLLOW PASS originalFollow=true nextHeadClosed=true sameBrain=true restartWake=%d",wake[0]);return true;
        });
    }
}
