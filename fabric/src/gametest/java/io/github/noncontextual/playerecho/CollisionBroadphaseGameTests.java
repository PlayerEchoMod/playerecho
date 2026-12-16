package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Compares the adapter with the original unpruned shape scan, including oversized padding collisions. */
public class CollisionBroadphaseGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_nav_collision_bounds",structure="fakesoldiers-gametest:arena_open",maxTicks=300)
    public void cachedBlockBoundsPreserveTheOriginalShapeOracle(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_collision_bounds",(player,tick)->{
            var world=ctx.getLevel();var at=ctx.absolutePos(new BlockPos(16,6,16));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-2;y<=4;y++)
                world.setBlock(at.offset(x,y,z),Blocks.AIR.defaultBlockState(),Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_CLIENTS);
            var grid=new McBlockGrid(player,pos->false,0);
            java.lang.reflect.Method query;
            try {query=McBlockGrid.class.getDeclaredMethod("collisionClear",double.class,double.class,double.class,double.class,double.class,double.class);query.setAccessible(true);}
            catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
            int states=0,queries=0,oversizedBlocked=0;
            Block[] blocks={Blocks.STONE,Blocks.STONE_SLAB,Blocks.OAK_STAIRS,Blocks.OAK_TRAPDOOR,Blocks.OAK_FENCE,
                    Blocks.COBBLESTONE_WALL,Blocks.IRON_BARS,Blocks.SOUL_SAND,Blocks.SNOW,Blocks.CHEST,Blocks.HOPPER,
                    Blocks.PISTON_HEAD,Blocks.MOVING_PISTON,Blocks.OAK_DOOR,Blocks.OAK_FENCE_GATE,Blocks.LADDER,
                    Blocks.SCAFFOLDING,Blocks.FARMLAND,Blocks.CAULDRON};
            for(Block block:blocks)for(BlockState state:block.getStateDefinition().getPossibleStates()) {
                world.setBlock(at,state,Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_CLIENTS);states++;
                for(double dx:new double[]{-1.2,-.2,.2,1})for(double dy:new double[]{-.2,.6,1.1,1.5})for(double dz:new double[]{-.2,.2,1}) {
                    var body=new AABB(at.getX()+dx,at.getY()+dy,at.getZ()+dz,at.getX()+dx+.6,at.getY()+dy+1.8,at.getZ()+dz+.6);
                    boolean expected=scan(world,body),actual;
                    try {actual=(boolean)query.invoke(grid,body.minX,body.minY,body.minZ,body.maxX,body.maxY,body.maxZ);}
                    catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
                    ctx.assertTrue(actual==expected,"cached collision bound differs from full shape scan: "+state+" body="+body);
                    queries++;
                    if(!expected&&state.hasLargeCollisionShape()&&!new AABB(at).intersects(body))oversizedBlocked++;
                }
            }
            ctx.assertTrue(states>300&&queries>10_000&&oversizedBlocked>0,"must cover partial states and real collisions extending outside the block cube");
            SoldierGameTests.log("AC-NAV-COLLISION-BOUNDS states=%d queries=%d oversizedBlocked=%d originalShapeOracle=true",states,queries,oversizedBlocked);
            return true;
        });
    }

    private static boolean scan(ServerLevel world,AABB body) {
        for(int x=(int)Math.floor(body.minX)-1;x<=Math.floor(body.maxX)+1;x++)
            for(int z=(int)Math.floor(body.minZ)-1;z<=Math.floor(body.maxZ)+1;z++) {
                var chunk=world.getChunkSource().getChunkNow(x>>4,z>>4);
                if(chunk==null)return false;
                for(int y=(int)Math.floor(body.minY)-1;y<=Math.floor(body.maxY);y++) {
                    var pos=new BlockPos(x,y,z);var state=chunk.getBlockState(pos);
                    if(state.isAir())continue;
                    if(state.getBlock() instanceof DoorBlock&&DoorBlock.isWoodenDoor(state))state=state.setValue(DoorBlock.OPEN,true);
                    else if(state.getBlock() instanceof FenceGateBlock)state=state.setValue(FenceGateBlock.OPEN,true);
                    for(AABB shape:state.getCollisionShape(world,pos).toAabbs())if(shape.move(pos).intersects(body))return false;
                }
            }
        return true;
    }
}
