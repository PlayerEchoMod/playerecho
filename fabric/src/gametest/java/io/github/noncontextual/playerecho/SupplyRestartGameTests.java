package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.SupplyJobs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

/** These phases must run in separate JVMs over the same disposable native world. */
public class SupplyRestartGameTests {
    static final String KEY="__supplyRestart";
    private static final String LEADER="gt_supply_save";
    private static long jvm() {return java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime();}
    private static void checkpoint(GameTestHelper ctx,JsonObject fixture,String phase) {
        fixture.addProperty("phase",phase);fixture.addProperty("jvm",jvm());WorldState.root().add(KEY,fixture);
        ctx.assertTrue(WorldState.save(),"actually persist the task and fixture in the existing world file");ctx.getLevel().getServer().getPlayerList().saveAll();
        ModLog.LOG.info("[supply-restart] phase={} jvm={} actor={} life={} task={}",phase,jvm(),fixture.get("name"),fixture.get("life"),fixture.get("task"));
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_restart_prepare",structure="fakesoldiers-gametest:arena_open",maxTicks=600)
    public void prepareActuallyPlacedBoxBeforeCleanShutdown(GameTestHelper ctx) {
        var world=ctx.getLevel();var server=world.getServer();
        for(int x=58;x<=78;x++)for(int z=58;z<=78;z++) {world.setBlockAndUpdate(new BlockPos(x,80,z),Blocks.STONE.defaultBlockState());for(int y=81;y<=84;y++)world.setBlockAndUpdate(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState());}
        CritFixGameTests.spawn(ctx,LEADER,new Vec3(10.5,1,10.5),0);int[] stage={0};boolean[] done={false};
        ctx.failIfEver(()->{
            if(done[0])return;var leader=server.getPlayerList().getPlayerByName(LEADER);if(leader==null||leader.tickCount<2)return;
            if(stage[0]==0) {
                leader.getInventory().clearContent();leader.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,Tokens.issue(server, LeaderArmy.nul()));
                ctx.assertTrue(leader.teleportTo(world,64.5,81,64.5,java.util.Set.of(),0,0,false),"move only fixture deployment to a platform outside later test structure replacement");
                // 场外平台可能已卸载。等首领传送后的区块可用，再创建待命 Bot。
                stage[0]=-1;return;
            }
            if(stage[0]==-1) {
                var chunk=leader.chunkPosition();
                if(world.getChunkSource().getChunkNow(chunk.x,chunk.z)==null)return;
                NullStrike.settings(leader).clearGeneration();NullStrike.settings(leader).setCount(TroopFixture.SOLDIER.bot, 1);LeaderArmy.nul().idlefill=false;TerrainFixture.enabled=true;LeaderArmy.nul().terrain=true;
                String result=GenerationDraft.stage(leader);
                ctx.assertTrue(result.startsWith("已生成 1 名"),"prepare actual original soldier: "+result);stage[0]=1;return;
            }
            var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);if(row==null)return;
            var unit=row.getValue();var actor=server.getPlayerList().getPlayer(unit.id);if(actor==null)return;
            if(stage[0]==1) {ctx.assertTrue(BotSpawning.release(server,row.getKey(),world,new Vec3(68.5,81,68.5),0,null),"actual deployment before autonomous placement");SupplyRecoveryGameTests.seed(actor);stage[0]=2;return;}
            var task=SupplyRecoveryGameTests.active(actor,unit);
            if(task==null||BrainProbe.of(unit).legacy("shadow.restock.phase()",Integer.class)<5||!(world.getBlockEntity(task.site()) instanceof ShulkerBoxBlockEntity box)||!SupplyJobs.matches(box,task))return;
            ctx.assertTrue(actor.getInventory().countItem(Items.BLUE_SHULKER_BOX)==0&&actor.getInventory().countItem(Items.WIND_CHARGE)==0,"save while the only original box is really in the world, before transfer");
            unit.command.hold(true);actor.closeContainer();
            var fixture=new JsonObject();fixture.addProperty("name",actor.getName().getString());fixture.addProperty("actor",actor.getStringUUID());fixture.addProperty("leader",leader.getStringUUID());fixture.addProperty("life",unit.incarnation);fixture.addProperty("task",task.id());
            fixture.addProperty("x",task.site().getX());fixture.addProperty("y",task.site().getY());fixture.addProperty("z",task.site().getZ());
            // 存档恢复生效的完整配置，不重建抽签时的调试记录。
            fixture.add("habits",unit.habits.profile().habitTree());
            checkpoint(ctx,fixture,"placed");done[0]=true;ctx.succeed();
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_supply_restart_resume",structure="fakesoldiers-gametest:arena_open",maxTicks=900)
    public void originalNativeBodyNaturallyRejoinsAndRecovers(GameTestHelper ctx) {resume(ctx,false);}
    @GameTest(environment="fakesoldiers-gametest:ac_supply_restart_verify",structure="fakesoldiers-gametest:arena_open",maxTicks=400)
    public void thirdProcessFindsOneRecoveredBoxAndNoReplayedTask(GameTestHelper ctx) {resume(ctx,true);}
    private static void resume(GameTestHelper ctx,boolean verify) {
        var server=ctx.getLevel().getServer();ctx.assertTrue(WorldState.root().get(KEY) instanceof JsonObject,"require actual prior process data");var fixture=WorldState.root().getAsJsonObject(KEY);
        ctx.assertTrue(fixture.get("jvm").getAsLong()!=jvm()&&fixture.get("phase").getAsString().equals(verify?"recovered":"placed"),"must reopen the preceding different JVM checkpoint");
        var site=new BlockPos(fixture.get("x").getAsInt(),fixture.get("y").getAsInt(),fixture.get("z").getAsInt());String name=fixture.get("name").getAsString();
        spawn(ctx,LEADER,UUID.fromString(fixture.get("leader").getAsString()),64.5,81,64.5);spawn(ctx,name,UUID.fromString(fixture.get("actor").getAsString()),68.5,81,68.5);
        boolean[] done={false},sawSameLife={false};int[] at={-1};
        ctx.failIfEver(()->{
            if(done[0])return;var actor=server.getPlayerList().getPlayerByName(name);if(actor==null||actor.tickCount<5)return;
            var unit=NullArmy.unitOf(actor);
            if(verify) {
                ctx.assertTrue(unit==null,"completed task must not silently recreate a role on another join");
            } else {
                if(unit==null)return;
                ctx.assertTrue(unit.incarnation.equals(fixture.get("life").getAsString())&&TroopFixture.of(unit)==TroopFixture.SOLDIER,"natural rejoin restores exactly the original life and role without Pending generation");
                ctx.assertTrue(unit.habits.profile().habitTree().equals(fixture.get("habits")),"original skill and habit draw must not be rerolled");sawSameLife[0]=true;
                if(!SupplyRecoveryGameTests.finished(ctx,actor,unit,site))return;
            }
            var task=SupplyJobs.get(actor.getStringUUID(),fixture.get("life").getAsString(),fixture.get("task").getAsString());
            var boxes=Kits.snapshotAll(actor).stream().filter(SupplyMarks::box).toList();
            ctx.assertTrue(task==null&&boxes.size()==1&&!SupplyMarks.marked(boxes.get(0))&&actor.getInventory().countItem(Items.WIND_CHARGE)==64&&actor.getInventory().countItem(Items.NETHERITE_SWORD)==1&&actor.getInventory().countItem(Items.COBBLESTONE)==32,"one native recovered box and exactly the saved gear/supplies, no Kit reissuance");
            var data=boxes.get(0).get(DataComponents.CUSTOM_DATA);var items=boxes.get(0).get(DataComponents.CONTAINER).nonEmptyStream().toList();
            ctx.assertTrue(data!=null&&data.copyTag().getIntOr("userFlag",-1)==7&&data.copyTag().keySet().size()==1&&items.size()==1&&items.get(0).is(Items.DIAMOND)&&items.get(0).getCount()==3&&ctx.getLevel().getBlockState(site).isAir(),"native block and inventory persistence agree after recovery");
            if(!verify) {ctx.assertTrue(sawSameLife[0],"the real lifecycle hook must have reattached the actor");unit.command.hold(true);actor.closeContainer();checkpoint(ctx,fixture,"recovered");done[0]=true;ctx.succeed();return;}
            if(at[0]<0)at[0]=(int)ctx.getTick();if(ctx.getTick()-at[0]<60)return;
            WorldState.root().remove(KEY);ctx.assertTrue(WorldState.save(),"cleanup only the disposable restart fixture");CritFixGameTests.kill(ctx,name);CritFixGameTests.kill(ctx,LEADER);done[0]=true;ctx.succeed();
        });
    }
    private static void spawn(GameTestHelper ctx,String name,UUID id,double x,double y,double z) {
        GtBots.spawn(ctx.getLevel().getServer(), name, id, new Vec3(x, y, z), 0, 0, net.minecraft.world.level.Level.OVERWORLD.identifier());
    }
}
