package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.kits.NullKits;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** Interrupt an already claimed optional worksite before its first native placement. */
public class RoadBoundaryGameTests {
    private enum Change { PERMISSION, WORLD, GOAL, HOLD }

    @GameTest(environment="fakesoldiers-gametest:ac_road_permission",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void permission(GameTestHelper ctx){run(ctx,Change.PERMISSION);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_world",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void world(GameTestHelper ctx){run(ctx,Change.WORLD);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_goal",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void goal(GameTestHelper ctx){run(ctx,Change.GOAL);}
    @GameTest(environment="fakesoldiers-gametest:ac_road_hold",structure="fakesoldiers-gametest:arena_open",maxTicks=700)
    public void hold(GameTestHelper ctx){run(ctx,Change.HOLD);}

    private static void run(GameTestHelper ctx,Change change) {
        reset(ctx,110308);arena(ctx,16);NullArmy.formation=Formation.FREE;
        for(int x=18;x<=55;x++)ctx.setBlock(new BlockPos(x,8,40),Blocks.STONE);
        for(int x=52;x<=55;x++)for(int z=41;z<=43;z++)ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
        String name="gt_rb_"+change.name().toLowerCase(Locale.ROOT);
        var server=ctx.getLevel().getServer();CritFixGameTests.spawn(ctx,name,new Vec3(53.1,9,42.1),0);
        boolean[] spawned={false};UUID[] actor={null};long[] interrupted={-1};
        BridgeQueue.Claim[] claim={null};String[] oldWorld={null};BlockPos[] site={null};
        Vec3[] stoppedAt={null};UUID observer=new UUID(0,110308);
        ctx.failIfEver(()->{
            var master=server.getPlayerList().getPlayerByName(name);if(master==null)return;
            if(!spawned[0]){spawn(ctx,new Vec3(22.5,9,40.5),270,TroopFixture.SOLDIER,master.getUUID());spawned[0]=true;return;}
            if(actor[0]==null){
                var us=units(ctx);if(us.isEmpty())return;var p=us.getFirst();actor[0]=p.getUUID();
                var h=habits(p);h.override("bridge.link",0);h.override("bridge.widen",1);h.override("bridge.extra",0);
                h.override("idle.shieldLove",0);h.override("idle.social.punchRate",0);
                p.getInventory().clearContent();p.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.COBBLESTONE,64));return;
            }
            var p=server.getPlayerList().getPlayer(actor[0]);ctx.assertTrue(p!=null,"road worker must remain online");
            var u=NullArmy.unitOf(p);var nav=u.nav();int now=server.getTickCount();
            if(interrupted[0]<0){
                // A claim proves the actual AI entered road work; no artificial placement or navigation ticks.
                var active=BridgeQueue.blocker(WorldScope.id(p),observer,p.getBlockX(),p.getBlockY(),p.getBlockZ(),now);
                if(nav.roadDebug().startsWith("work=Work[")&&active!=null&&active.owner().equals(p.getUUID())
                        &&nav.roadDebug().contains("presses=0 ")&&p.getInventory().countItem(Items.COBBLESTONE)==64){
                    claim[0]=active;oldWorld[0]=WorldScope.id(p);
                    site[0]=new BlockPos(io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackX(active.at()),
                            io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackY(active.at()),
                            io.github.noncontextual.playerecho.brain.control.nav.Moves.unpackZ(active.at()));
                    ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).isAir(),"interrupt a still-unbuilt road candidate");
                    switch(change){
                        case PERMISSION->{var army=LeaderArmy.of("gt_road_permission");army.join(p.getName().getString().toLowerCase(Locale.ROOT),0);army.terrain=false;
                            ctx.assertTrue(!OrderFixtures.terrainAllowed(p),"revoke the actual army permission");}
                        case GOAL->master.snapTo(ctx.absoluteVec(new Vec3(18.5,9,40.5)));
                        case HOLD->u.command.hold(true);
                        case WORLD->{
                            var nether=server.getLevel(net.minecraft.world.level.Level.NETHER);ctx.assertTrue(nether!=null,"nether must exist");
                            for(int x=78;x<=82;x++)for(int z=78;z<=82;z++)for(int y=159;y<=163;y++)
                                nether.setBlock(new BlockPos(x,y,z),(y==159||y==163||x==78||x==82||z==78||z==82?Blocks.BEDROCK:Blocks.AIR).defaultBlockState(),3);
                            ctx.assertTrue(p.teleportTo(nether,80.5,160,80.5,Set.of(),0,0,false),"road worker must actually change dimension");
                        }
                    }
                    interrupted[0]=ctx.getTick();stoppedAt[0]=p.position();
                    log("AC-ROAD-BOUNDARY %s interrupted active work at %s before first click",change,site[0]);return;
                }
                if(ctx.getTick()>500)throw error(ctx,"no active unclicked road worksite observed: %s",nav.roadDebug());
                return;
            }
            long elapsed=ctx.getTick()-interrupted[0];
            ctx.assertTrue(p.getInventory().countItem(Items.COBBLESTONE)==64,"interrupted optional work must not consume material");
            ctx.assertTrue(ctx.getLevel().getBlockState(site[0]).isAir(),"interrupted work must not place at the old site");
            if(elapsed>=3){
                ctx.assertTrue(nav.roadDebug().startsWith("work=null "),"interrupted road work must be canceled: "+nav.roadDebug()+" formation="+NullArmy.formation+" cell="+u.holdSpot.standCell+" dest="+(u.order()==null?null:u.order().dest())+" stats="+LeaderStands.stats(master.getUUID()));
                // At tick three, the original ten-tick claim has not expired by itself.
                ctx.assertTrue(!BridgeQueue.stillBlocking(oldWorld[0],claim[0],now),"cancel must release the old claim before TTL expiry");
            }
            if(change==Change.HOLD&&elapsed>=3)ctx.assertTrue(p.position().distanceToSqr(stoppedAt[0])<.25,"held soldier must stop instead of continuing the edge approach");
            if(change==Change.WORLD)ctx.assertTrue(p.level()!=ctx.getLevel(),"worker must remain in the destination dimension during observation");
            if(elapsed>=24){
                log("AC-ROAD-BOUNDARY %s canceled within 3 ticks; no stale block, material consumption or claim",change);
                Dismissal.dismissWhere(server,q->q.getUUID().equals(actor[0]));CritFixGameTests.kill(ctx,name);finish(ctx);
            }
        });
    }
}
