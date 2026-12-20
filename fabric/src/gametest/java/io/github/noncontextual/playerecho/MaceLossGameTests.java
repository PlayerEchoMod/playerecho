package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** The only mid-run intervention is the normal server clear command, never replacement movement or a fake run. */
public class MaceLossGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_mace_loss_recovery",structure="fakesoldiers-gametest:arena_call",maxTicks=1000)
    public void losingTheLastMaceKeepsTheActualAirborneOwnerUntilRealGroundThenReturnsToOrdinaryColumn(GameTestHelper ctx) {
        int[] phase={0},lost={-1},grace={0};String[] name={null},life={null};Vec3[] previous={null};
        boolean[] carriedOwner={false},sawWing={false};
        Long oldSeed=BotUnit.testSeed;
        var oldRng=io.github.noncontextual.playerecho.brain.core.GlobalRng.get();
        BotUnit.testSeed=90331131L;
        io.github.noncontextual.playerecho.brain.core.GlobalRng.set(io.github.noncontextual.playerecho.brain.core.Rng.seeded(90331131L));
        SoldierGameTests.seeded=ctx;// R7-3：自己钉的种子，LeaderPanelGameTests.run 不再按场景名复位
        Runnable restore=()->{BotUnit.testSeed=oldSeed;io.github.noncontextual.playerecho.brain.core.GlobalRng.set(oldRng);};
        LeaderPanelGameTests.run(ctx,"gt_mace_loss",(leader,tick)->{
            try {
            var world=ctx.getLevel();var server=world.getServer();
            if(phase[0]==0){
                if(tick<3)return false;
                SoldierGameTests.arena(ctx,66);
                Vec3 leaderAt=ctx.absoluteVec(new Vec3(173.5,1,40.5));
                leader.teleportTo(world,leaderAt.x,leaderAt.y,leaderAt.z,java.util.Set.of(),90,0,false);
                ctx.assertTrue(Staging.platform(leader)==null,"prepare the real staging platform");
                ctx.assertTrue(GtFixtures.troop(GtStaging.world(leader),GtStaging.cell(leader),-90,
                        TroopFixture.COMMANDER,leader.getUUID(),true,1),"spawn the actual armed commander");
                name[0]=BotSpawning.lastSpawned;phase[0]=1;return false;
            }
            var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
            if(unit==null||actor==null)return false;
            var pack=BrainProbe.of(unit).legacy("shadow.mace",MacePack.class);
            if(phase[0]==1){
                ctx.assertTrue(BrainProbe.of(unit).legacy("command.held()",Boolean.class)&&MacePack.carries(actor),"configure only the real armed staged body");
                for(String skill:new String[]{"glide","firework","armorSwap","maceSmash","spearStab"})unit.habits.profile().override("tier."+skill,3);
                unit.habits.profile().override("recover.minDamage",.1);
                unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                unit.habits.profile().override("travel.windLaunch",0);
                unit.habits.profile().override("idle.style","stand");
                int empty=-1;boolean spear=false;
                for(int slot=0;slot<36;slot++){
                    var item=actor.getInventory().getItem(slot);
                    if(item.isEmpty()&&empty<0)empty=slot;
                    spear|=ItemCaps.spear(item);
                }
                if(!spear)actor.getInventory().setItem(empty<0?35:empty,new ItemStack(Items.NETHERITE_SPEAR));
                life[0]=unit.incarnation;
                SoldierGameTests.log("AC-MACE-LOSS setup seedEpoch=%d uuid=%s life=%s",unit.seedEpoch,actor.getUUID(),life[0]);
                ctx.assertTrue(!ElytraNet.active(actor) && !io.github.noncontextual.playerecho.input.BotInput.of(actor).netActive, "standby must not start flight rescue before deployment");
                ctx.assertTrue(BotSpawning.release(server,name[0],world,ctx.absoluteVec(new Vec3(20.5,60,40.5)),-90,null),"initial native deployment");
                previous[0]=actor.position();phase[0]=2;return false;
            }
            ctx.assertTrue(actor.isAlive()&&unit.incarnation.equals(life[0]),"retain the original living incarnation");
            ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"all post-deployment motion must be native and continuous");
            previous[0]=actor.position();
            ctx.assertTrue(tick<950,"actual disarmed Recovery did not settle and return its column");
            if(phase[0]==2){
                ctx.assertTrue(tick<150,"setup failure: actual mounted Recovery never started");
                if(!BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class)||!pack.recovery.active())return false;
                ctx.assertTrue(!ElytraNet.active(actor),"setup must exercise the real mounted owner rather than a Net lease");
                try{server.getCommands().getDispatcher().execute("clear "+actor.getScoreboardName()+" minecraft:mace",server.createCommandSourceStack().withSuppressedOutput());}
                catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex){throw new IllegalStateException(ex);}
                ctx.assertTrue(!MacePack.carries(actor),"the vanilla command must remove every inventory mace");
                lost[0]=tick;phase[0]=3;return false;
            }
            ctx.assertTrue(!MacePack.carries(actor),"no replacement mace may be conjured during continuation");
            if(phase[0]==3){
                if(pack.recovery.owned()){
                    carriedOwner[0]=true;sawWing[0]|=actor.isFallFlying();
                    ctx.assertTrue(BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class),"the disarmed original owner retains mace observation during recovery");
                }else{
                    ctx.assertTrue(actor.onGround()||actor.isInWater(),"an airborne owner cannot disappear merely because the weapon was removed");
                    ctx.assertTrue(carriedOwner[0]&&sawWing[0],"observe real continuation and actual open-wing physics after losing the last mace");
                    phase[0]=4;
                }
            }
            if(tick%20==0)SoldierGameTests.log("AC-MACE-LOSS t%d lost=%d pos=%s column=%s owner=%s/%s lift=%s wanted=%s slot=%s glide=%s",tick,lost[0],ctx.relativeVec(actor.position()),BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class),pack.recovery.active(),pack.recovery.owned(),pack.lift.state(),pack.snap!=null&&pack.snap.lift.wanted,pack.slot.state(),actor.isFallFlying());
            if(phase[0]!=4)return false;
            String escape=pack.escape.state();
            ctx.assertTrue(!pack.slot.busy()&&!"escape:windPearl".equals(escape)&&!"escape:windLunge".equals(escape),
                    "finishing recovery cannot start an attack or escape macro that requires the lost mace");
            if(BrainProbe.of(unit).legacy("shadow.observesMace()",Boolean.class)){
                grace[0]++;
                return false;
            }
            ctx.assertTrue(grace[0]>0,"observe the actual final owner frame before the ordinary-column snapshot");
            ctx.assertTrue(!MacePack.LIVE.containsKey(actor.getUUID()),"release mace observation after the last physical owner settles");
            SoldierGameTests.log("AC-MACE-LOSS PASS lost=%d graceFrames=%d pos=%s",lost[0],grace[0],ctx.relativeVec(actor.position()));
            restore.run();return true;
            } catch(RuntimeException ex) { restore.run();throw ex; }
        });
    }
}
