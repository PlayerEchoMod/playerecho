package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.world.SupplyMarks;

import io.github.noncontextual.playerecho.world.MapSupplies;

import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import java.util.List;

public class SupplyRecoveryGameTests {
    interface Scenario {boolean tick(ServerPlayer leader,ServerPlayer actor,BotUnit unit,int tick);}
    static ItemStack supplies() {
        var box=new ItemStack(Items.BLUE_SHULKER_BOX);box.set(DataComponents.CUSTOM_NAME,Component.literal("恢复备用盒").withStyle(s->s.withItalic(false)));
        box.set(DataComponents.CONTAINER,ItemContainerContents.fromItems(List.of(new ItemStack(Items.WIND_CHARGE,64),new ItemStack(Items.DIAMOND,3))));
        var data=new CompoundTag();data.putInt("userFlag",7);box.set(DataComponents.CUSTOM_DATA,CustomData.of(data));return box;
    }
    static void seed(ServerPlayer actor) {
        actor.getInventory().clearContent();actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));actor.getInventory().setItem(1,new ItemStack(Items.NETHERITE_PICKAXE));
        actor.getInventory().setItem(4,new ItemStack(Items.COBBLESTONE,32));actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));actor.getInventory().setItem(9,supplies());
    }
    private static void unit(GameTestHelper ctx,String name,Scenario scenario) {
        int[] stage={0},since={0};boolean terrain=TerrainFixture.enabled,armyTerrain=LeaderArmy.nul().terrain;
        LeaderPanelGameTests.run(ctx,name,(leader,tick)->{
            try {
                var server=ctx.getLevel().getServer();
                if(stage[0]==0) {
                    if(tick<3)return false;
                    TerrainFixture.enabled=true;LeaderArmy.nul().terrain=true;
                    ctx.assertTrue(Staging.platform(leader)==null,"prepare recovery staging");
                    ctx.assertTrue(GtFixtures.troop(Staging.world(leader.level()),Staging.nextCell(leader),0,
                            TroopFixture.SOLDIER,leader.getUUID(),true),"stage one recovery actor");
                    stage[0]=1;return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                if(row==null)return false;var actor=server.getPlayerList().getPlayer(row.getValue().id);if(actor==null)return false;
                if(stage[0]==1) {
                    ctx.assertTrue(GtFixtures.defaultTroop(row.getValue(),TroopFixture.SOLDIER),"original recovery actor");
                    ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release recovery actor");seed(actor);
                    if(System.getenv("SUPPLY_RECOVERY_TRACE")!=null) SoldierGameTests.log("AC-SUPPLY-SEED actor=%s uuid=%s seedEpoch=%d origin=%s",actor.getName().getString(),actor.getUUID(),row.getValue().seedEpoch,ctx.absolutePos(BlockPos.ZERO));
                    stage[0]=2;since[0]=tick;return false;}
                if(!scenario.tick(leader,actor,row.getValue(),tick-since[0]))return false;
                TerrainFixture.enabled=terrain;LeaderArmy.nul().terrain=armyTerrain;return true;
            } catch(RuntimeException failure) {TerrainFixture.enabled=terrain;LeaderArmy.nul().terrain=armyTerrain;throw failure;}
        });
    }
    static SupplyJobs.Task active(ServerPlayer actor,BotUnit unit) {return SupplyJobs.tasks(actor.getStringUUID(),unit.incarnation).stream().filter(SupplyJobs.Task::active).findFirst().orElse(null);}
    static boolean finished(GameTestHelper ctx,ServerPlayer actor,BotUnit unit,BlockPos site) {
        if(site==null||actor.getInventory().countItem(Items.WIND_CHARGE)!=64||BrainProbe.of(unit).legacy("shadow.restock.working()",Boolean.class))return false;
        var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
        ctx.assertTrue(boxes.size()==1&&boxes.get(0).getHoverName().getString().equals("恢复备用盒"),"exactly the actual original named box returns");
        var box=boxes.get(0);var data=box.get(DataComponents.CUSTOM_DATA);
        ctx.assertTrue(!SupplyMarks.marked(box)&&data!=null&&data.copyTag().getIntOr("userFlag",-1)==7&&data.copyTag().keySet().size()==1,"remove only the completed task marker and keep original user data");
        var items=box.get(DataComponents.CONTAINER).nonEmptyStream().toList();
        ctx.assertTrue(items.size()==1&&items.get(0).is(Items.DIAMOND)&&items.get(0).getCount()==3&&actor.getInventory().countItem(Items.COBBLESTONE)==32,"one real supply transfer preserves everything else");
        ctx.assertTrue(active(actor,unit)==null&&ctx.getLevel().getBlockState(site).isAir()&&actor.containerMenu.getCarried().isEmpty(),"durable job closes after real pickup without leaving a block or cursor item");return true;
    }

    @GameTest(environment="fakesoldiers-gametest:ac_supply_reload",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void nativeBlockEntityReloadKeepsOnlyTheRealBoxIdentity(GameTestHelper ctx) {replacement(ctx,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_supply_foreign",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void identicalUnmarkedReplacementIsNotMined(GameTestHelper ctx) {replacement(ctx,true);}
    private static void replacement(GameTestHelper ctx,boolean foreign) {
        int[] phase={0},at={0,0};BlockPos[] site={null};CompoundTag[] saved={null};BlockEntity[] other={null};
        unit(ctx,foreign?"gt_supply_other":"gt_supply_read",(leader,actor,unit,tick)->{
            var task=active(actor,unit);
            if (foreign && System.getenv("SUPPLY_RECOVERY_TRACE")!=null && tick%100==0)
                SoldierGameTests.log("AC-SUPPLY-FOREIGN t=%d fixture=%d restock=%d working=%s position=%s task=%s wind=%d boxes=%d screen=%s",
                        tick,phase[0],BrainProbe.of(unit).legacy("shadow.restock.phase()",Integer.class),BrainProbe.of(unit).legacy("shadow.restock.working()",Boolean.class),ctx.relativeVec(actor.position()),
                        task==null?"-":task.id()+"@"+ctx.relativePos(task.site()),actor.getInventory().countItem(Items.WIND_CHARGE),
                        Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).count(),actor.containerMenu.getClass().getSimpleName());
            if(phase[0]==0) {
                if(task==null||BrainProbe.of(unit).legacy("shadow.restock.phase()",Integer.class)<5||!(ctx.getLevel().getBlockEntity(task.site()) instanceof ShulkerBoxBlockEntity box))return false;
                site[0]=task.site();saved[0]=box.saveWithFullMetadata(ctx.getLevel().registryAccess());actor.closeContainer();
                var clone=BlockEntity.loadStatic(site[0],ctx.getLevel().getBlockState(site[0]),saved[0],ctx.getLevel().registryAccess());
                ctx.assertTrue(clone instanceof ShulkerBoxBlockEntity,"native decoding must produce a real box");
                if(foreign) {var stack=new ItemStack(Items.BLUE_SHULKER_BOX);stack.applyComponents(box.collectComponents());clone.applyComponentsFromItemStack(SupplyMarks.clean(stack));}
                ctx.getLevel().removeBlockEntity(site[0]);ctx.getLevel().setBlockEntity(clone);other[0]=clone;
                ctx.assertTrue(ctx.getLevel().getBlockEntity(site[0])==clone&&clone!=box,"replace the actual world instance, not only an unused decoded copy");
                phase[0]=foreign?1:2;at[0]=tick;return false;
            }
            if(phase[0]==1) {
                // 作者 11-16「地图里任何潜影盒都能拿（含作者放的），里面有缺的才去，拿完不挖」（docs/TODO.md 6ad36768「四、等作者」，现行 restock_gates_auto_1115.md §四）：
                // 没标记的同款盒 = 地图里别人的盒，Bot 缺风弹可以拿走，但不挖、盒子留在原地；-Dplayerecho.mapSupply=false 时照旧不碰
                ctx.assertTrue(ctx.getLevel().getBlockEntity(site[0])==other[0]&&actor.getInventory().getItem(1).getDamageValue()==0,"an unmarked box is never mined: it stays in place");
                var box=(ShulkerBoxBlockEntity)other[0];int inBox=0;for(int i=0;i<box.getContainerSize();i++)if(box.getItem(i).is(Items.WIND_CHARGE))inBox+=box.getItem(i).getCount();
                int taken=actor.getInventory().countItem(Items.WIND_CHARGE)+actor.containerMenu.getCarried().getCount();
                ctx.assertTrue(inBox+taken==64&&(MapSupplies.ON||taken==0),"map shulker: only moves what is there"+(MapSupplies.ON?"":", and with map supply off it is not touched")+" box="+inBox+" taken="+taken);
                ctx.assertTrue(task!=null,"foreign replacement must not erase the original recovery record");
                if(MapSupplies.ON&&taken==0){ctx.assertTrue(tick-at[0]<300,"bot lacks wind charges and the map box has them: it should take them");return false;}
                if(MapSupplies.ON&&at[1]==0)at[1]=tick;
                if(tick-(MapSupplies.ON?at[1]:at[0])<100)return false;
                // 原盒放回、拿到的风弹清掉（当作用完了），原来那趟补给照旧要做完
                var original=BlockEntity.loadStatic(site[0],ctx.getLevel().getBlockState(site[0]),saved[0],ctx.getLevel().registryAccess());
                actor.closeContainer();ctx.getLevel().removeBlockEntity(site[0]);ctx.getLevel().setBlockEntity(original);
                for(int i=0;i<actor.getInventory().getContainerSize();i++)if(actor.getInventory().getItem(i).is(Items.WIND_CHARGE))actor.getInventory().setItem(i,ItemStack.EMPTY);
                phase[0]=2;return false;
            }
            return finished(ctx,actor,unit,site[0]);
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_write_gate",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void rejectedPreparationWriteLeavesTheActualBoxUntouched(GameTestHelper ctx) {
        Runnable[] unblock={null};int[] phase={0},at={0};BlockPos[] site={null};
        unit(ctx,"gt_supply_write",(leader,actor,unit,tick)->{
            try {
                if(phase[0]==0) {
                    WorldState.root().addProperty("supplyFutureFixture","keep");ctx.assertTrue(WorldState.save(),"persist an unrelated extension field");
                    unblock[0]=LeaderPanelGameTests.blockWorldWrites(ctx);phase[0]=1;at[0]=tick;
                    ctx.runAtTickTime(ctx.getTick()+200,()->{if(unblock[0]!=null){unblock[0].run();unblock[0]=null;}});return false;
                }
                if(phase[0]==1) {
                    ctx.assertTrue(actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==1&&actor.getInventory().countItem(Items.WIND_CHARGE)==0&&Kits.snapshotAll(actor).stream().noneMatch(SupplyMarks::marked)&&active(actor,unit)==null,"failed durable preparation cannot annotate, place, or open the source box");
                    if(tick-at[0]<80)return false;
                    unblock[0].run();unblock[0]=null;phase[0]=2;return false;
                }
                var task=active(actor,unit);if(task!=null)site[0]=task.site();
                if(!finished(ctx,actor,unit,site[0]))return false;
                ctx.assertTrue("keep".equals(WorldState.root().get("supplyFutureFixture").getAsString()),"save retries preserve unrelated extension data");WorldState.root().remove("supplyFutureFixture");return true;
            }catch(RuntimeException failure){if(unblock[0]!=null){unblock[0].run();unblock[0]=null;}throw failure;}
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_kit_identity",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void kitCopiesLoseIdentityButTheOriginalBoxAndRetiredRecordRemain(GameTestHelper ctx) {
        boolean[] changed={false};String[] id={null};int[] at={0};
        unit(ctx,"gt_supply_kit",(leader,actor,unit,tick)->{
            if(!changed[0]) {
                var box=Kits.snapshotAll(actor).stream().filter(SupplyMarks::marked).findFirst().orElse(null);if(box==null)return false;
                var task=active(actor,unit);ctx.assertTrue(task!=null,"identity must follow a durable job");id[0]=task.id();unit.command.hold(true);
                int kit=GtFixtures.newKit(ctx.getLevel().getServer(), actor.getUUID());ctx.assertTrue(kit>=0&&KitDrafts.set(ctx.getLevel().getServer(), actor.getUUID(),kit,Kits.snapshotAll(actor)),"save a real Kit through its normal sanitizer");
                var saved=Kits.list(ctx.getLevel().getServer(), actor.getUUID()).get(kit).items().stream().filter(SupplyMarks::box).findFirst().orElseThrow();
                ctx.assertTrue(!SupplyMarks.marked(saved)&&SupplyMarks.marked(box)&&saved.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("userFlag",-1)==7,"only the Kit copy loses the live identity; user data and the actual source remain");
                KitIssue.apply(leader,Kits.snapshotAll(actor),null);
                ctx.assertTrue(Kits.snapshotAll(leader).stream().filter(SupplyMarks::box).allMatch(it->!SupplyMarks.marked(it)),"issuing an unsanitized Kit source also cannot clone task identity");
                ctx.assertTrue(KitDrafts.delete(ctx.getLevel().getServer(), actor.getUUID(),kit),"remove only the disposable fixture Kit");
                KitIssue.apply(actor,Kits.empty(),null);changed[0]=true;at[0]=tick;return false;
            }
            var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();var task=SupplyJobs.get(actor.getStringUUID(),unit.incarnation,id[0]);
            // 作者 11-13「只保留领袖物品如图腾」「null 士兵的补给盒没理由保留啊」：换 kit 时补给盒不再保留（原来放回原格、挤走 kit 物品），旧的补给任务照旧作废
            ctx.assertTrue(boxes.isEmpty()&&task!=null&&!task.active()&&SupplyJobs.bodyLife(actor).isEmpty(),"new Kit clears the old supply box and retires its old operation");
            ctx.assertTrue(actor.getInventory().countItem(Items.WIND_CHARGE)==0,"old pending inputs must not generate or transfer supplies after a Kit change");
            return tick-at[0]>=60;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_death",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void realDeathRetiresTheJobAndDropsExactlyThePhysicalBox(GameTestHelper ctx) {
        boolean[] died={false};
        unit(ctx,"gt_supply_death",(leader,actor,unit,tick)->{
            if(died[0])return false;
            var task=active(actor,unit);if(task==null||Kits.snapshotAll(actor).stream().noneMatch(SupplyMarks::marked))return false;
            unit.command.hold(true);if(actor.tickCount<80)return false;
            for(int slot=0;slot<actor.getInventory().getContainerSize();slot++)if(actor.getInventory().getItem(slot).is(Items.TOTEM_OF_UNDYING))actor.getInventory().setItem(slot,ItemStack.EMPTY);
            actor.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);actor.setInvulnerable(false);
            boolean hurt=actor.hurtServer(ctx.getLevel(),ctx.getLevel().damageSources().generic(),1000);
            // Carpet restores health after super.onDeath and schedules disconnect; isAlive is not a death witness.
            ctx.assertTrue(hurt,"the real lethal hit must be accepted");
            var retired=SupplyJobs.get(task.actor(),task.life(),task.id());
            ctx.assertTrue(retired!=null&&!retired.active()&&SupplyJobs.bodyLife(actor).isEmpty(),"the original record survives but cannot resume as an active life");
            var drops=ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,actor.getBoundingBox().inflate(4),it->SupplyJobs.matches(it.getItem(),task));
            ctx.assertTrue(drops.size()==1&&drops.get(0).getItem().getCount()==1&&drops.get(0).getItem().get(DataComponents.CONTAINER).nonEmptyStream().mapToInt(ItemStack::getCount).sum()==67,"native death drops one real box with its original contents, not a regenerated copy");
            died[0]=true;
            ctx.runAtTickTime(ctx.getTick()+5,()->{
                ctx.assertTrue(ctx.getLevel().getServer().getPlayerList().getPlayer(actor.getUUID())==null,"Carpet must actually disconnect the dead actor");ctx.succeed();
            });return false;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_dismiss",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void explicitDismissalRetiresTheJobWithoutDestroyingItsPhysicalBox(GameTestHelper ctx) {
        boolean[] dismissed={false};
        unit(ctx,"gt_supply_dismiss",(leader,actor,unit,tick)->{
            if(dismissed[0])return false;
            var task=active(actor,unit);if(task==null||Kits.snapshotAll(actor).stream().noneMatch(SupplyMarks::marked))return false;
            unit.command.hold(true);dismissed[0]=true;
            Dismissal.dismissWhere(ctx.getLevel().getServer(),p->p.getUUID().equals(actor.getUUID()));
            var retired=SupplyJobs.get(task.actor(),task.life(),task.id());
            var boxes=Kits.snapshotAll(actor).stream().filter(it->SupplyJobs.matches(it,task)).toList();
            ctx.assertTrue(retired!=null&&!retired.active()&&SupplyJobs.bodyLife(actor).isEmpty()&&boxes.size()==1
                    &&boxes.get(0).get(DataComponents.CONTAINER).nonEmptyStream().mapToInt(ItemStack::getCount).sum()==67,
                    "intentional dismissal retires the operation and retains the original carried box and contents");
            ctx.runAtTickTime(ctx.getTick()+5,()->{
                ctx.assertTrue(ctx.getLevel().getServer().getPlayerList().getPlayer(actor.getUUID())==null&&!NullArmy.present(actor.getName().getString()),"dismissed actor must actually leave without automatic role resurrection");ctx.succeed();
            });return false;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_new_life",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void freshPendingLifeDoesNotResumeThePreviousBodyOperation(GameTestHelper ctx) {
        String[] oldLife={null},id={null};java.util.UUID[] actorId={null};int[] at={-1};
        unit(ctx,"gt_supply_life",(leader,actor,unit,tick)->{
            var server=ctx.getLevel().getServer();
            if(oldLife[0]==null) {
                var task=active(actor,unit);if(task==null||Kits.snapshotAll(actor).stream().noneMatch(SupplyMarks::marked))return false;
                oldLife[0]=unit.incarnation;id[0]=task.id();actorId[0]=actor.getUUID();String name=actor.getName().getString();unit.command.hold(true);
                GtBots.kill(ctx.getLevel().getServer(), name);
                ctx.runAtTickTime(ctx.getTick()+5,()->{
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(name)==null&&!NullArmy.present(name),"the preceding real actor must actually leave first");
                    var next=GtBot.select(leader.getUUID(),GtFixtures.SLICEE.bot(),name,null,null,null,0);
                    ctx.assertTrue(next.solo(ctx.getLevel(),leader.position().add(3,0,0),0,false,ignored->actorId[0]),
                            "issue a real new Pending life using the same native player data");
                });return false;
            }
            if(oldLife[0].equals(unit.incarnation))return false;
            ctx.assertTrue(actor.getUUID().equals(actorId[0])&&unit.standalone()&&TroopFixture.of(unit)==null
                    &&GtFixtures.SLICEE.bot().equals(unit.spec.bot()),"same UUID is now the newly generated fighter, not an old-role reattachment");
            var old=SupplyJobs.get(actor.getStringUUID(),oldLife[0],id[0]);
            var boxes=Kits.snapshotAll(actor).stream().filter(it->{var marker=SupplyMarks.marker(it);return marker!=null&&marker.id().equals(id[0]);}).toList();
            // 作者 11-13：换 kit 时补给盒不保留；新的一条命不接手旧任务这一点不变
            ctx.assertTrue(old!=null&&!old.active()&&boxes.isEmpty()&&!oldLife[0].equals(SupplyJobs.bodyLife(actor)),"new Kit clears the old marked box and never adopts its retired life");
            if(at[0]<0)at[0]=tick;if(tick-at[0]<60)return false;
            Dismissal.dismissWhere(server,p->p.getUUID().equals(actorId[0]));return true;
        });
    }
}
