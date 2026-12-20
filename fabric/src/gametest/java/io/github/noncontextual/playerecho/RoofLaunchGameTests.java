package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import java.util.Set;
import java.util.UUID;

/** Real FOLLOW, terrain, input, inventory and native motion; never patches snapshots or moves the actor. */
public class RoofLaunchGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_roof_launch_side_exit",structure="fakesoldiers-gametest:arena_escape",maxTicks=1400)
    public void coveredCommanderWalksThroughSideExitBeforeNativeFlight(GameTestHelper ctx) { run(ctx,false); }

    @GameTest(environment="fakesoldiers-gametest:ac_roof_launch_sealed",structure="fakesoldiers-gametest:arena_escape",maxTicks=1000)
    public void sealedCommanderKeepsFollowWithoutRepeatedTakeoffInputsOrRocketWaste(GameTestHelper ctx) { run(ctx,true); }

    private static void run(GameTestHelper ctx,boolean sealed) {
        long birthSeed=sealed?11030462L:11030461L;
        boolean oldTerrain=LeaderArmy.nul().terrain;
        Long oldSeed=BotUnit.testSeed;
        Runnable restore=()->{LeaderArmy.nul().terrain=oldTerrain;BotUnit.testSeed=oldSeed;};
        int[] phase={0},began={0},rocketBase={0},jumpEdges={0},groundFrames={0};
        boolean[] previousJump={false},groundMoved={false},exited={false},glided={false};
        String[] name={null},life={null}; UUID[] expectedId={null};
        net.minecraft.world.phys.Vec3[] previous={null},initial={null}; Object[] issued={null};
        LeaderPanelGameTests.run(ctx,sealed?"gt_roof_sealed":"gt_roof_side_exit",(leader,tick)->{
            try {
                var world=ctx.getLevel();var server=world.getServer();
                net.minecraft.world.phys.Vec3 destination=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(180.5,1,40.5));
                ctx.assertTrue(tick<(sealed?950:1350),"roof fixture exceeded its fixed native action window");
                if(phase[0]==0) {
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new net.minecraft.world.phys.Vec3(1,0,24))&&ctx.getRelativeBounds().contains(new net.minecraft.world.phys.Vec3(210,42,60)),"roof and flight corridor must fit declared structure");
                    for(int x=1;x<=210;x++)for(int z=24;z<=60;z++) {
                        world.setBlock(ctx.absolutePos(new BlockPos(x,0,z)),Blocks.STONE.defaultBlockState(),3);
                        for(int y=1;y<=42;y++)world.setBlock(ctx.absolutePos(new BlockPos(x,y,z)),Blocks.AIR.defaultBlockState(),3);
                    }
                    for(int x=16;x<=32;x++)for(int z=32;z<=48;z++) {
                        world.setBlock(ctx.absolutePos(new BlockPos(x,0,z)),Blocks.BEDROCK.defaultBlockState(),3);
                        world.setBlock(ctx.absolutePos(new BlockPos(x,3,z)),Blocks.BEDROCK.defaultBlockState(),3);
                        if(x==16||x==32||z==48||sealed&&z==32)
                            for(int y=1;y<=2;y++)world.setBlock(ctx.absolutePos(new BlockPos(x,y,z)),Blocks.BEDROCK.defaultBlockState(),3);
                    }
                    leader.teleportTo(world,destination.x,destination.y,destination.z,Set.of(),90,0,false);
                    // Fresh name and UUID must consume exactly these deterministic production draws.
                    var replay=Rng.seeded(birthSeed);
                    String predicted="____"+(char)('A'+replay.nextInt(26))+"____";
                    // The commander preset draws its proficiency pyramid after the letter, before the actor ID.
                    replay.nextLong();
                    expectedId[0]=new UUID(NullIds.PREFIX<<32|(replay.nextLong()&0xffffffffL),replay.nextLong());
                    ctx.assertTrue(server.getPlayerList().getPlayerByName(predicted)==null,"fixed commander name must not collide; do not silently select a different actor/seed");
                    SoldierGameTests.forgetCachedIds(server);
                    LeaderArmy.nul().terrain=true;BotUnit.testSeed=birthSeed;
                    var oldRandom=GlobalRng.get();GlobalRng.set(Rng.seeded(birthSeed));
                    try {
                        ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new net.minecraft.world.phys.Vec3(20.5,1,40.5)),-90,
                                TroopFixture.COMMANDER,leader.getUUID(),false),"spawn real ordinary commander beneath actual roof");
                    } finally {GlobalRng.set(oldRandom);}
                    name[0]=BotSpawning.lastSpawned;
                    ctx.assertTrue(predicted.equalsIgnoreCase(name[0]),"fixed replay must draw the predicted commander");
                    phase[0]=1;return false;
                }
                var unit=NullArmy.units().get(name[0]);var actor=server.getPlayerList().getPlayerByName(name[0]);
                if(phase[0]>1)ctx.assertTrue(unit!=null&&actor!=null,"the native roof actor/unit disappeared after setup");
                if(unit==null||actor==null||actor.tickCount<3)return false;
                if(phase[0]==1) {
                    ctx.assertTrue(actor.getUUID().equals(expectedId[0])&&unit.seedEpoch==birthSeed,"actual UUID and birth seed must match fixed replay identity");
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);
                    actor.getInventory().setItem(0,new ItemStack(Items.NETHERITE_SWORD));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    actor.getInventory().setItem(4,new ItemStack(Items.COOKED_BEEF,64));
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"})unit.habits.profile().override("tier."+atom,3);
                    unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                    unit.habits.profile().override("travel.windLaunch",0);
                    unit.habits.profile().override("idle.style","stand");
                    var receipt=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));
                    ctx.assertTrue(receipt.ok(),"real FOLLOW must be accepted: "+receipt.text());
                    issued[0]=LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(name[0])].state;
                    initial[0]=previous[0]=actor.position();life[0]=unit.incarnation;began[0]=tick;
                    rocketBase[0]=usedRockets(actor);
                    var p=new Vec3(actor.getX(),actor.getY(),actor.getZ());
                    ctx.assertTrue(!FlightRoutes.clear(actor,p,p.add(new Vec3(0,6,0))),"actual starting body must be covered by the roof");
                    SoldierGameTests.log("AC-ROOF identity sealed=%s id=%s birth=%d start=%s goal=%s",sealed,actor.getUUID(),unit.seedEpoch,ctx.relativeVec(actor.position()),ctx.relativeVec(destination));
                    BotUnit.testSeed=oldSeed;phase[0]=2;return false;
                }
                int elapsed=tick-began[0];
                ctx.assertTrue(actor.isAlive()&&life[0].equals(unit.incarnation)&&expectedId[0].equals(actor.getUUID()),"retain actual actor/life");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"all actor movement must be continuous native motion");
                previous[0]=actor.position();
                ctx.assertTrue(!MacePack.carries(actor),"ordinary commander must carry no mace");
                var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                ctx.assertTrue(LeaderArmy.nul().squads[LeaderArmy.nul().squadOf(name[0])].state==issued[0],"no new issued order may replace original FOLLOW");
                if(unit.orderHeard==issued[0])ctx.assertTrue(order!=null&&order.mode()==CommandLayer.Mode.FOLLOW,"current heard command must remain FOLLOW");
                var input=actor.getLastClientInput();
                boolean jump=input.jump();
                if(actor.onGround()&&jump&&!previousJump[0])jumpEdges[0]++;
                previousJump[0]=jump;
                var relative=ctx.relativeVec(actor.position());
                if(actor.onGround()&&!actor.isFallFlying()) {
                    groundFrames[0]++;
                    groundMoved[0]|=actor.position().distanceTo(initial[0])>1&&(input.forward()||input.backward()||input.left()||input.right());
                }
                int rockets=usedRockets(actor)-rocketBase[0];
                if(sealed) {
                    ctx.assertTrue(relative.x>16&&relative.x<33&&relative.z>32&&relative.z<49&&relative.y<3,"sealed actor must not escape solid bedrock by manufactured movement");
                    ctx.assertTrue(!actor.isFallFlying()&&rockets==0&&countRockets(actor)==64,"no native gliding or rocket use in sealed room");
                    var nativeInput=BotInput.of(actor);
                    ctx.assertTrue(!jump||!"followLift".equals(nativeInput.moveBy),"covered room must not grant FollowLift a native takeoff JUMP; ordinary navigation jumps are observed separately");
                    if(elapsed>=800) {
                        ctx.assertTrue(unit.orderHeard==issued[0]&&order!=null&&order.mode()==CommandLayer.Mode.FOLLOW,"sealed actor must actually hear and retain FOLLOW");
                        log(ctx,sealed,elapsed,actor,unit,groundMoved[0],exited[0],rockets,jumpEdges[0]);restore.run();return true;
                    }
                } else {
                    // Position outside the roof footprint plus current full body column, not a manufactured clear flag.
                    var p=new Vec3(actor.getX(),actor.getY(),actor.getZ());
                    boolean outside=relative.x<16||relative.x>=33||relative.z<32||relative.z>=49;
                    if(!exited[0]&&outside&&actor.onGround()&&!actor.isFallFlying()&&FlightRoutes.clear(actor,p,p.add(new Vec3(0,6,0)))) {
                        ctx.assertTrue(groundMoved[0]&&groundFrames[0]>1&&rockets==0,"must first walk natively out of the covered starting region before propulsion");
                        exited[0]=true;
                    }
                    if(!exited[0])ctx.assertTrue(!actor.isFallFlying()&&rockets==0,"roof exit cannot be bypassed by wing launch or rockets");
                    if(actor.isFallFlying()) {ctx.assertTrue(exited[0],"native glide must follow observed supported exit");glided[0]=true;}
                    if(exited[0]&&glided[0]&&rockets>0) {
                        ctx.assertTrue(unit.orderHeard==issued[0]&&order!=null&&order.mode()==CommandLayer.Mode.FOLLOW,"real flight must retain current FOLLOW");
                        log(ctx,sealed,elapsed,actor,unit,groundMoved[0],exited[0],rockets,jumpEdges[0]);restore.run();return true;
                    }
                }
                if(elapsed%40==0)log(ctx,sealed,elapsed,actor,unit,groundMoved[0],exited[0],rockets,jumpEdges[0]);
                return false;
            } catch(RuntimeException|Error failure) {restore.run();throw failure;}
        });
    }
    private static int usedRockets(net.minecraft.server.level.ServerPlayer p) {return p.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));}
    private static int countRockets(net.minecraft.server.level.ServerPlayer p) {int n=0;for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(Items.FIREWORK_ROCKET))n+=p.getInventory().getItem(i).getCount();return n;}
    private static void log(GameTestHelper ctx,boolean sealed,int tick,net.minecraft.server.level.ServerPlayer p,BotUnit u,boolean walked,boolean exited,int rockets,int jumps) {
        var in=BotInput.of(p);SoldierGameTests.log("AC-ROOF sealed=%s t=%d pos=%s vel=%s ground=%s glide=%s walked=%s exited=%s rockets=%d groundJumpEdges=%d keys=%s move=%s look=%s lift=%s nav=%s order=%s",sealed,tick,ctx.relativeVec(p.position()),p.getDeltaMovement(),p.onGround(),p.isFallFlying(),walked,exited,rockets,jumps,p.getLastClientInput(),in.moveBy,in.lookBy,BrainProbe.of(u).legacy("shadow.mace.lift.state()",String.class),u.nav().stepDebug(),BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class));
    }
}
