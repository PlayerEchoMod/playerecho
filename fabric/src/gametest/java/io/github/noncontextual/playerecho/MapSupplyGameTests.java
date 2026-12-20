package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.world.WorldFixtures;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.ShulkerProbe;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.EnderSupply;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;

/**
 * 补给优先用地图里现成的潜影盒 / 末影箱（restock_gates_auto_1115 §四，作者 11-16）：①附近有现成的末影箱，Bot 身上带着末影箱和精准采集镐也不自己放，
 * 走过去开、取到 kit 数，不放不挖；②地图里的潜影盒里有 Bot 缺的东西，走过去拿，盒子不挖、留在原地
 */
public class MapSupplyGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_map_ender_nearby",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void botOpensANearbyEnderChestInsteadOfPlacingItsOwn(GameTestHelper ctx) { run(ctx,true); }

    @GameTest(environment="fakesoldiers-gametest:ac_map_shulker_nearby",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void botTakesWhatItLacksFromAShulkerBoxOnTheMapWithoutMiningIt(GameTestHelper ctx) { run(ctx,false); }

    private static void run(GameTestHelper ctx,boolean ender) {
        int[] stage={0}, chests={-1}; boolean[] sawMap={false}, opened={false}, reached={false};
        BlockPos[] box={null}; int[][] kitCount={null};
        boolean terrain=TerrainFixture.enabled;
        LeaderPanelGameTests.run(ctx,ender?"gt_map_ender":"gt_map_box",(leader,tick)->{
            var server=ctx.getLevel().getServer(); var world=ctx.getLevel();
            try {
                if(stage[0]==0) {
                    if(tick<3) return false;
                    TerrainFixture.enabled=true;
                    NullStrike.settings(leader).setCount(TroopFixture.SOLDIER.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage one actual unit"); stage[0]=1; return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                if(row==null) return false;
                var u=row.getValue();
                var actor=server.getPlayerList().getPlayer(u.id); if(actor==null) return false;
                if(stage[0]==1) {
                    ctx.assertTrue(BotSpawning.release(server,row.getKey(),world,leader.position().add(3,0,0),0,null),"release actual unit");
                    String id=u.spec.kit();
                    kitCount[0]=ShulkerProbe.kitCounts(server, id, io.github.noncontextual.playerecho.kits.Kits.effective(server, id));
                    var chest=actor.getEnderChestInventory(); chest.clearContent();
                    actor.getInventory().clearContent();
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(1,KitFind.pickaxe(server));
                    BlockPos at=actor.blockPosition().offset(6,0,1);
                    if(ender) {
                        // 身上带着末影箱和精准采集镐（自己放那一路做得了），末影箱库存是自己的那份
                        int k=0;
                        for(int i=0;i<2;i++) chest.setItem(k++,new ItemStack(Items.ENDER_PEARL,16));
                        chest.setItem(k++,new ItemStack(Items.GOLDEN_APPLE,64));
                        for(int i=0;i<4;i++) chest.setItem(k++,new ItemStack(Items.COBBLESTONE,64));
                        int potions=Math.min(kitCount[0][ShulkerProbe.ENDER_POTION],27-k);
                        for(int i=0;i<potions;i++) chest.setItem(k++,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.HEALING));
                        actor.getInventory().setItem(9,new ItemStack(Items.ENDER_CHEST,16));
                        actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                        world.setBlockAndUpdate(at,Blocks.ENDER_CHEST.defaultBlockState());
                    } else {
                        world.setBlockAndUpdate(at,Blocks.SHULKER_BOX.defaultBlockState());
                        var be=(ShulkerBoxBlockEntity)world.getBlockEntity(at);
                        be.setItem(0,new ItemStack(Items.GOLDEN_APPLE,64));
                        be.setItem(1,new ItemStack(Items.ENDER_PEARL,16));
                    }
                    ctx.assertTrue(WorldFixtures.has(world,at),"the placed container is in the table");
                    box[0]=at; chests[0]=actor.getInventory().countItem(Items.ENDER_CHEST);
                    stage[0]=2; return false;
                }
                var skill=BrainProbe.of(u).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                sawMap[0]|=skill!=null && skill.mapTrip();
                opened[0]|=BotInput.of(actor).containerTxnsDone>0;
                reached[0]|=actor.position().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(box[0]))<=Math.pow(actor.blockInteractionRange(),2);
                ctx.assertTrue(actor.getInventory().countItem(Items.ENDER_CHEST)==chests[0],"never places an ender chest of its own: "+actor.getInventory().countItem(Items.ENDER_CHEST)+" of "+chests[0]);
                ctx.assertTrue(world.getBlockState(box[0]).is(ender ? Blocks.ENDER_CHEST : Blocks.SHULKER_BOX),"the map container is never mined");
                ctx.assertTrue(SupplyJobs.tasks(actor.getStringUUID(),u.incarnation).isEmpty(),"no supply record: nothing of its own was placed");
                if(tick%100==0) ModLog.LOG.info("[map-supply] ender={} tick={} phase={} map={} opened={} reached={} pearls={} apples={} dist={} why={}",ender,tick,skill==null?-1:skill.phase(),sawMap[0],opened[0],reached[0],
                        EnderRestockGameTests.have(actor,4),EnderRestockGameTests.have(actor,1),actor.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(box[0])),io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
                if(!sawMap[0]||!opened[0]||skill==null||skill.working()) return false;
                ctx.assertTrue(reached[0],"walked to the container: opened from within reach, not from afar");
                if(ender) {
                    for(int kind:ShulkerProbe.ENDER_KINDS) ctx.assertTrue(!EnderSupply.low(kind,EnderRestockGameTests.have(actor,kind),kitCount[0][kind]),"kind "+kind+" refilled from the map ender chest: have "+EnderRestockGameTests.have(actor,kind)+" of kit "+kitCount[0][kind]);
                } else {
                    ctx.assertTrue(EnderRestockGameTests.have(actor,1)==64 && EnderRestockGameTests.have(actor,4)==16,"golden apples and pearls taken from the box: "+EnderRestockGameTests.have(actor,1)+" / "+EnderRestockGameTests.have(actor,4));
                    var be=(ShulkerBoxBlockEntity)world.getBlockEntity(box[0]);
                    ctx.assertTrue(be.isEmpty(),"the box is left in place, emptied of what was taken");
                    ctx.assertTrue(Kits.snapshotAll(actor).stream().noneMatch(SupplyMarks::box),"no shulker box item: the box was not mined");
                }
                TerrainFixture.enabled=terrain; return true;
            } catch(RuntimeException failure) { TerrainFixture.enabled=terrain; throw failure; }
        });
    }
}
