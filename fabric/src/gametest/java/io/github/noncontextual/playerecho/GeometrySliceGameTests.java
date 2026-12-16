package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import java.util.List;

public class GeometrySliceGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_void_far_loaded",structure="fakesoldiers-gametest:arena_escape",maxTicks=200)
    public void exhaustedGlideFindsLoadedDistantGroundWithoutLoadingUnknownColumns(GameTestHelper ctx){
        LeaderPanelGameTests.run(ctx,"gt_void_far_loaded",(player,tick)->{
            if(tick>0)return false;
            var world=ctx.getLevel();var manager=world.getChunkSource();
            var at=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(110.5,25,110.5));
            player.snapTo(at.x,at.y,at.z,0,0);
            ctx.setBlock(new BlockPos(135,0,110),Blocks.STONE);
            var view=new io.github.noncontextual.playerecho.brain.core.DescendView();view.fireworkFlight=1;
            try{
                var method=io.github.noncontextual.playerecho.brain.mech.DescendProbe.class.getDeclaredMethod("farGlideAlternative",
                        io.github.noncontextual.playerecho.brain.core.DescendView.class,McBlockGrid.class,net.minecraft.server.level.ServerPlayer.class,double.class);
                method.setAccessible(true);
                LoadedBreakProbe.begin(manager);int requests;io.github.noncontextual.playerecho.brain.core.Vec3 found;
                try{found=(io.github.noncontextual.playerecho.brain.core.Vec3)method.invoke(null,view,new McBlockGrid(player,pos->false,0),player,(double)world.getMinY());}
                finally{requests=LoadedBreakProbe.end();}
                ctx.assertTrue(found!=null,"a currently loaded lower surface beyond the dense scan must be available");
                double distance=Math.hypot(found.x()-at.x,found.z()-at.z);
                ctx.assertTrue(distance>24&&distance<65&&found.y()<player.getY(),"distant rescue candidate must remain bounded and below the body");
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.core.Ballistics.glideReach(distance,found.y()+1-player.getY(),0,1),"existing unpowered reach gate must still hold");
                ctx.assertTrue(requests==0,"loaded-surface query must not issue create=true requests: "+requests);
                ctx.assertTrue(player.position().distanceToSqr(at)==0,"landing query must not move the actor");
                int cx=(player.getBlockX()>>4)+1536,cz=(player.getBlockZ()>>4)+1536;
                player.snapTo(cx*16+8,at.y,cz*16+8,0,0);
                ctx.assertTrue(manager.getChunkNow(cx,cz)==null,"remote query control must actually be unknown");
                LoadedBreakProbe.begin(manager);
                try{ctx.assertTrue(method.invoke(null,view,new McBlockGrid(player,pos->false,0),player,(double)world.getMinY())==null,"unknown columns are not landing candidates");}
                finally{requests=LoadedBreakProbe.end();}
                ctx.assertTrue(requests==0&&manager.getChunkNow(cx,cz)==null,"remote rescue lookup must not request or create chunks");
                SoldierGameTests.log("AC-VOID-FAR-LOADED candidate=%s distance=%.2f queryCreate=%d unknownCreate=0",found,distance,requests);
                return true;
            }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_unknown_refresh",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void retainedUnknownCellSeesRealLoadedChunkAfterCacheRotation(GameTestHelper ctx) {
        McBlockGrid[] grids=new McBlockGrid[2];
        int[] started={0};
        LeaderPanelGameTests.run(ctx,"gt_unknown_refresh",(player,tick)->{
            var world=ctx.getLevel();var manager=world.getChunkSource();var origin=ctx.absolutePos(BlockPos.ZERO);
            int cx=(origin.getX()>>4)+1536,cz=(origin.getZ()>>4)+1536;
            int x=cx*16+8,z=cz*16+8,solidY=world.getMinY()+1,airY=world.getMaxY()-8;
            int unknown=io.github.noncontextual.playerecho.brain.control.nav.Cell.UNLOADED;
            if(tick==0){
                started[0]=world.getServer().getTickCount();
                ctx.assertTrue(manager.getChunkNow(cx,cz)==null,"dedicated remote chunk must really be unknown");
                grids[0]=new McBlockGrid(player,pos->false,0);
                LoadedBreakProbe.begin(manager);int requests;
                try {
                    ctx.assertTrue(grids[0].cell(x,solidY,z)==unknown&&grids[0].cell(x,airY,z)==unknown,"old grid must record both actual misses");
                } finally {requests=LoadedBreakProbe.end();}
                ctx.assertTrue(requests==0&&manager.getChunkNow(cx,cz)==null,"negative reads must not request loading");
                return false;
            }
            if(world.getServer().getTickCount()-started[0]<12)return false;
            ctx.assertTrue(manager.getChunkNow(cx,cz)==null,"remote chunk must remain absent throughout the real tick wait");
            grids[1]=new McBlockGrid(player,pos->false,0);
            ctx.assertTrue(grids[1].cell(x,solidY,z)==unknown&&grids[1].cell(x,airY,z)==unknown,"newly registered map must also observe actual absence");
            // Test setup alone requests FULL. No remote edits, fake null chunk, bot teleport, or ticket is used.
            LoadedBreakProbe.begin(manager);int setupRequests;
            try {world.getChunk(cx,cz,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);}
            finally {setupRequests=LoadedBreakProbe.end();}
            ctx.assertTrue(setupRequests>0&&manager.getChunkNow(cx,cz)!=null,"observer positive control and actual FULL readiness are required");
            int[] expected=new int[2];LoadedBreakProbe.begin(manager);int queries;
            try {
                grids[1].freshCells(()->{expected[0]=grids[1].cell(x,solidY,z);expected[1]=grids[1].cell(x,airY,z);return null;});
                ctx.assertTrue(expected[0]!=unknown&&expected[1]!=unknown,"fresh authority must recognize actual loaded terrain");
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.control.nav.Cell.floor(expected[0])&&io.github.noncontextual.playerecho.brain.control.nav.Cell.head(expected[1]),"natural flat fixture must contain both solid ground and clear high air");
                for(McBlockGrid grid:grids){
                    ctx.assertTrue(grid.readinessChanged()&&!grid.readinessChanged(),"each retained grid must report actual FULL readiness once");
                    ctx.assertTrue(grid.cell(x,solidY,z)==expected[0]&&grid.cell(x,airY,z)==expected[1],"retained and newly registered negative maps must match current loaded authority");
                    ctx.assertTrue(grid.cell(x,solidY,z)==expected[0]&&grid.cell(x,airY,z)==expected[1],"positive repeat must remain stable");
                }
            } finally {queries=LoadedBreakProbe.end();}
            ctx.assertTrue(queries==0,"all refresh/fresh/repeat reads must be loaded-only");
            ctx.assertTrue(!world.getForceLoadedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(cx,cz)),"read-only fixture must not leave explicit force tickets");
            SoldierGameTests.log("AC-NAV-UNKNOWN-REFRESH elapsed=%d setupCreate=%d queryCreate=%d solid=%d air=%d retainedGrid=true",world.getServer().getTickCount()-started[0],setupRequests,queries,expected[0],expected[1]);
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_nav_break_loaded_only",structure="fakesoldiers-gametest:arena_open",maxTicks=300)
    public void excavationNeverRequestsAnUnknownTargetOrHorizontalFluidNeighbor(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_break_unknown",(player,tick)->{
            var world=ctx.getLevel();var manager=world.getChunkSource();var origin=ctx.absolutePos(BlockPos.ZERO);
            // GameTest force-loads every declared structure chunk. This remote setup only requests one FULL chunk;
            // it never edits a block beyond the declared arena and does not pretend a loaded chunk is absent.
            int cx=(origin.getX()>>4)+1024,cz=(origin.getZ()>>4)+1024;
            int ux=cx+128,uz=cz+128,y=world.getMinY()+1;
            ctx.assertTrue(manager.getChunkNow(ux,uz)==null,"read-only unknown-target control must actually be absent");
            var grid=new McBlockGrid(player,pos->false,64);LoadedBreakProbe.begin(manager);int result,requests;
            try {result=grid.breakTicks(ux*16+8,y,uz*16+8);} finally {requests=LoadedBreakProbe.end();}
            ctx.assertTrue(result==io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK&&requests==0&&manager.getChunkNow(ux,uz)==null,
                    "unknown target must return NO_BREAK without create=true or a new WorldChunk");
            ctx.assertTrue(manager.getChunkNow(cx,cz)==null,"remote target must be new fixture territory");
            world.getChunk(cx,cz,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);
            var chunk=manager.getChunkNow(cx,cz);ctx.assertTrue(chunk!=null,"one explicitly requested target chunk must be FULL");
            for(Direction direction:new Direction[]{Direction.EAST,Direction.WEST,Direction.NORTH,Direction.SOUTH}){
                int nx=cx+direction.getStepX(),nz=cz+direction.getStepZ();
                ctx.assertTrue(manager.getChunkNow(nx,nz)==null,"remote target setup must leave the actual "+direction+" neighbor unknown");
                int bx=cx*16+(direction==Direction.EAST?15:direction==Direction.WEST?0:8);
                int bz=cz*16+(direction==Direction.SOUTH?15:direction==Direction.NORTH?0:8);
                BlockPos at=null;
                for(int by=world.getMinY()+1;by<=Math.min(world.getMaxY()-1,world.getMinY()+32);by++){
                    var candidate=new BlockPos(bx,by,bz);var state=chunk.getBlockState(candidate);
                    if((state.is(Blocks.DIRT)||state.is(Blocks.GRASS_BLOCK)||state.is(Blocks.STONE))
                            &&!(chunk.getBlockState(candidate.above()).getBlock() instanceof net.minecraft.world.level.block.FallingBlock)){
                        at=candidate;break;
                    }
                }
                ctx.assertTrue(at!=null,"remote natural flat target needs existing dirt/grass/stone with no falling block above; no outside edits allowed");
                LoadedBreakProbe.begin(manager);int positive;
                try {manager.getChunk(cx,cz,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);} finally {positive=LoadedBreakProbe.end();}
                ctx.assertTrue(positive>0,"request observer must detect a real create=true positive control before trusting zero");
                LoadedBreakProbe.begin(manager);
                try {result=grid.breakTicks(at.getX(),at.getY(),at.getZ());} finally {requests=LoadedBreakProbe.end();}
                ctx.assertTrue(result==io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK&&requests==0&&manager.getChunkNow(nx,nz)==null,
                        "loaded target/unknown "+direction+" fluid neighbor must reject without create request or new WorldChunk");
                ctx.assertTrue(!world.getForceLoadedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(nx,nz)),"unknown neighbor must not acquire an explicit force ticket");
                SoldierGameTests.log("AC-NAV-BREAK-LOADED direction=%s target=%s state=%s unknownChunk=%d,%d createRequests=%d result=%d remoteReadOnly=true",direction,at,chunk.getBlockState(at),nx,nz,requests,result);
            }
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_break_loaded_lava",structure="fakesoldiers-gametest:arena_escape",maxTicks=200)
    public void loadedExcavationRetainsAllSixLavaChecksAndFallingBlockRefusal(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_break_lava",(player,tick)->{
            var world=ctx.getLevel();var at=ctx.absolutePos(new BlockPos(24,6,24));
            for(Direction d:Direction.values()){
                var next=at.relative(d);ctx.assertTrue(ctx.getBounds().contains(next.getX()+.5,next.getY()+.5,next.getZ()+.5),"lava fixture must stay inside its declared arena");
                world.setBlock(next,Blocks.AIR.defaultBlockState(),2);
            }
            world.setBlock(at,Blocks.DIRT.defaultBlockState(),2);McBlockGrid.clear();var grid=new McBlockGrid(player,pos->false,64);
            int baseline=grid.breakTicks(at.getX(),at.getY(),at.getZ());
            ctx.assertTrue(baseline>0&&baseline<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK,"loaded dry dig cost must stay available");
            for(Direction d:Direction.values()){
                world.setBlock(at.relative(d),Blocks.LAVA.defaultBlockState(),2);
                ctx.assertTrue(grid.breakTicks(at.getX(),at.getY(),at.getZ())==io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK,"loaded lava must forbid digging from "+d);
                world.setBlock(at.relative(d),Blocks.AIR.defaultBlockState(),2);
                ctx.assertTrue(grid.breakTicks(at.getX(),at.getY(),at.getZ())==baseline,"clearing real lava restores the original mining cost for "+d);
            }
            world.setBlock(at.above(),Blocks.SAND.defaultBlockState(),2);
            ctx.assertTrue(grid.breakTicks(at.getX(),at.getY(),at.getZ())==io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK,"loaded falling block above must still forbid excavation");
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_section_authority",structure="fakesoldiers-gametest:arena_escape",maxTicks=200)
    public void rawSectionReadsKeepNegativeHeightChunkBoundariesAndReplacementCurrent(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_section_current",(player,tick)->{
            var world=ctx.getLevel();var origin=ctx.absolutePos(new BlockPos(8,2,8));
            int x=Math.floorDiv(origin.getX()+15,16)*16,z=origin.getZ(),y=Math.floorDiv(origin.getY()+15,16)*16;
            var box=ctx.getBounds();
            ctx.assertTrue(box.minX<x-3&&box.maxX>x+3&&box.minZ<z-3&&box.maxZ>z+3&&box.minY<y-2&&box.maxY>y+4&&y<0,
                    "negative section boundary and both neighboring chunks must stay inside the declared fixture");
            for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){
                world.setBlock(new BlockPos(x+dx,y-1,z+dz),Blocks.STONE.defaultBlockState(),2);
                for(int dy=0;dy<=4;dy++)world.setBlock(new BlockPos(x+dx,y+dy,z+dz),Blocks.AIR.defaultBlockState(),2);
            }
            McBlockGrid.clear();var grid=new McBlockGrid(player,pos->false,64);int now=world.getServer().getTickCount();
            ctx.assertTrue(grid.bodyClear(x-1,y,z)&&grid.walkClear(x-1,y,z,x,z),"negative-Y section/chunk boundary must allow the actual clear floor");
            var ceiling=new BlockPos(x,y+1,z);world.setBlock(ceiling,Blocks.STONE.defaultBlockState(),2);
            ctx.assertTrue(!grid.bodyClear(x,y,z),"same-tick empty-section to occupied update must be read live");
            grid.afterBreaking(new long[]{ceiling.asLong()},()->{ctx.assertTrue(grid.bodyClear(x,y,z),"section-backed state reads must still honor plannedAir");return null;});
            world.setBlock(ceiling,Blocks.AIR.defaultBlockState(),2);
            ctx.assertTrue(grid.bodyClear(x,y,z)&&grid.freshCells(()->grid.bodyClear(x,y,z)),"same-tick removal/fresh scope must not retain a section result");
            var chunk=world.getChunkSource().getChunkNow(x>>4,z>>4);ctx.assertTrue(chunk!=null,"fixture chunk must already be loaded");
            int index=chunk.getSectionIndex(y);var sections=chunk.getSections();var original=sections[index];
            var replacement=original.copy();replacement.setBlockState(x&15,(y+1)&15,z&15,Blocks.STONE.defaultBlockState());
            try {
                sections[index]=replacement;
                ctx.assertTrue(world.getBlockState(ceiling).is(Blocks.STONE)&&!grid.bodyClear(x,y,z),"a replacement section object must be read in the very next raw query");
            } finally {sections[index]=original;}
            ctx.assertTrue(grid.bodyClear(x,y,z),"restoring the original section must immediately restore its actual air");
            ctx.assertTrue(grid.bodyClear(x,world.getMinY()-4,z)&&grid.bodyClear(x,world.getMaxY()+4,z),"loaded out-of-height reads preserve original authoritative AIR semantics");
            int farX=x+1_000_000;
            ctx.assertTrue(world.getChunkSource().getChunkNow(farX>>4,z>>4)==null,"unloaded control must be genuinely absent");
            ctx.assertTrue(!grid.bodyClear(farX,y,z)&&world.getChunkSource().getChunkNow(farX>>4,z>>4)==null,"unknown chunk stays blocked and must not be force-loaded");
            ctx.assertTrue(world.getServer().getTickCount()==now,"all state/replacement checks must occur within the same real server tick");
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_section_authority_debug",structure="fakesoldiers-gametest:arena_escape",maxTicks=200)
    public void debugWorldUsesAuthoritativeSyntheticBarrierRatherThanEmptySections(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_section_debug",(player,tick)->{
            var world=ctx.getLevel();var at=ctx.absolutePos(new BlockPos(24,2,24));int x=at.getX(),z=at.getZ();
            var bounds=ctx.getBounds();
            ctx.assertTrue(bounds.minY<=48&&bounds.maxY>=64&&bounds.minX<=(x&~15)&&bounds.maxX>=(x&~15)+16&&bounds.minZ<=(z&~15)&&bounds.maxZ>=(z&~15)+16,"the whole temporary section replacement must fit the declared fixture");
            var chunk=world.getChunkSource().getChunkNow(x>>4,z>>4);ctx.assertTrue(chunk!=null,"fixture chunk must already be loaded");
            var sections=chunk.getSections();int index=chunk.getSectionIndex(60);var original=sections[index];var empty=original.copy();
            for(int ax=0;ax<16;ax++)for(int ay=0;ay<16;ay++)for(int az=0;az<16;az++)empty.setBlockState(ax,ay,az,Blocks.AIR.defaultBlockState());
            ctx.assertTrue(empty.hasOnlyAir(),"test must use a genuinely empty replacement section");
            var flags=(io.github.noncontextual.playerecho.gtmixin.GeometryDebugWorldAccessor)world;boolean old=flags.playerecho$getDebugWorld();
            try {
                sections[index]=empty;flags.playerecho$setDebugWorld(true);McBlockGrid.clear();
                ctx.assertTrue(world.isDebug(),"the actual debug flag must remain enabled throughout the collision checks");
                boolean lithium=net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("lithium");
                var authoritative=chunk.getBlockState(new BlockPos(x,60,z));
                if(!lithium)ctx.assertTrue(authoritative.is(Blocks.BARRIER),"vanilla WorldChunk debug branch must synthesize its barrier despite empty section");
                var body=new net.minecraft.world.phys.AABB(x+.2,60.00001,z+.2,x+.8,61.8,z+.8);
                boolean expected=world.noCollision(player,body);
                var grid=new McBlockGrid(player,pos->false,false);
                ctx.assertTrue(grid.standY(x,60,z)==60,"the compared body must retain the exact original feet/support height");
                boolean actual=grid.bodyClear(x,60,z),fresh=grid.freshCells(()->grid.bodyClear(x,60,z));
                SoldierGameTests.log("AC-NAV-DEBUG-AUTHORITY lithium=%s debug=%s sectionEmpty=%s state=%s engineClear=%s rawClear=%s freshClear=%s body=%s; current modded authoritative collision, no forced vanilla answer",lithium,world.isDebug(),empty.hasOnlyAir(),authoritative,expected,actual,fresh,body);
                ctx.assertTrue(actual==expected&&fresh==expected,"debug normal/fresh queries must match the current authoritative world collision for the same exact body");
            } finally {flags.playerecho$setDebugWorld(old);sections[index]=original;McBlockGrid.clear();}
            ctx.assertTrue(world.isDebug()==old&&sections[index]==original,"test must restore debug flag and section before another world tick");
            return true;
        });
    }
    private record Sample(double stand,boolean body,boolean walk,boolean transition,boolean climb) {}
    private static Sample sample(McBlockGrid grid,BlockPos at) {
        int x=at.getX(),y=at.getY(),z=at.getZ();
        return new Sample(grid.standY(x,y,z),grid.bodyClear(x,y,z),grid.walkClear(x,y,z,x+1,z),
                grid.transitionClear(x,y,z,x+1,y+1,z),grid.climbClear(x,y,z,y+1));
    }
    private static void clear(GameTestHelper ctx,BlockPos feet) {
        var world=ctx.getLevel();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            world.setBlock(feet.offset(dx,-1,dz),Blocks.STONE.defaultBlockState(),2);
            for(int dy=0;dy<=4;dy++)world.setBlock(feet.offset(dx,dy,dz),Blocks.AIR.defaultBlockState(),2);
        }
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_slice_geometry",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void scopedQueriesMatchLivePartialShapesAndLoadedChunkRejection(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_geo_shapes",(player,tick)->{
            var world=ctx.getLevel();var feet=ctx.absolutePos(new BlockPos(5,2,5));
            var grid=new McBlockGrid(player,pos->false,false);
            var shapes=List.of(Blocks.AIR.defaultBlockState(),Blocks.STONE_SLAB.defaultBlockState(),
                    Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.TOP),Blocks.OAK_FENCE.defaultBlockState(),
                    Blocks.OAK_TRAPDOOR.defaultBlockState(),Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN,true),
                    Blocks.OAK_FENCE_GATE.defaultBlockState(),Blocks.OAK_DOOR.defaultBlockState(),
                    Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,Direction.WEST));
            for(BlockState shape:shapes){
                clear(ctx,feet);
                if(shape.is(Blocks.LADDER))world.setBlock(feet.east(),Blocks.STONE.defaultBlockState(),2);
                world.setBlock(feet,shape,2);
                if(shape.getBlock() instanceof DoorBlock)world.setBlock(feet.above(),shape.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),2);
                ctx.assertTrue(world.getBlockState(feet).getBlock()==shape.getBlock(),"fixture must retain the actual requested block: "+shape);
                var expected=sample(grid,feet);
                grid.readOnly(()->{
                    for(int i=0;i<32;i++)ctx.assertTrue(expected.equals(sample(grid,feet)),"cached geometry differs from live baseline for "+shape);
                    return grid.readOnly(()->{ctx.assertTrue(expected.equals(sample(grid,feet)),"nested scope changed partial-block geometry");return null;});
                });
                ctx.assertTrue(expected.equals(sample(grid,feet)),"scope exit changed the same live geometry");
            }
            int x=29_999_000,z=29_999_000;
            ctx.assertTrue(world.getChunkSource().getChunkNow(x>>4,z>>4)==null,"unloaded fixture column must stay unloaded");
            ctx.assertTrue(!grid.bodyClear(x,64,z)&&grid.readOnly(()->!grid.bodyClear(x,64,z)),"memo must preserve unloaded-neighbor rejection");
            ctx.assertTrue(world.getChunkSource().getChunkNow(x>>4,z>>4)==null,"geometry reads must not load a missing chunk");
            SoldierGameTests.log("AC-NAV-SLICE partial shapes, virtual doors/gates, ladder and unloaded geometry match uncached live results");
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_slice_geometry",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void sameTickChangesAndExceptionalNestedScopesAlwaysReadFreshGeometryNextTime(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_geo_changes",(player,tick)->{
            var world=ctx.getLevel();var feet=ctx.absolutePos(new BlockPos(5,2,5));clear(ctx,feet);
            int now=world.getServer().getTickCount();var grid=new McBlockGrid(player,pos->false,false);
            ctx.assertTrue(grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"initial standing column must be clear");
            world.setBlock(feet.above(),Blocks.STONE.defaultBlockState(),2);
            ctx.assertTrue(!grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"same-tick ceiling construction must invalidate the previous slice result");
            world.setBlock(feet.above(),Blocks.AIR.defaultBlockState(),2);
            ctx.assertTrue(grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"same-tick ceiling removal must be seen in the next slice");
            world.setBlock(feet,Blocks.STONE_SLAB.defaultBlockState(),2);
            ctx.assertTrue(Math.abs(grid.readOnly(()->grid.standY(feet.getX(),feet.getY(),feet.getZ()))-feet.getY()-.5)<1e-9,"new slab support height must be read live");
            world.setBlock(feet,Blocks.AIR.defaultBlockState(),2);
            ctx.assertTrue(grid.readOnly(()->grid.standY(feet.getX(),feet.getY(),feet.getZ()))==feet.getY(),"removed slab must not leave its cached standing height");
            boolean caught=false;
            try{
                grid.readOnly(()->{
                    var expected=sample(grid,feet);
                    grid.readOnly(()->{ctx.assertTrue(expected.equals(sample(grid,feet)),"inner slice must share unchanged outer geometry");return null;});
                    throw new IllegalStateException("scope fixture");
                });
            }catch(IllegalStateException expected){if(!"scope fixture".equals(expected.getMessage()))throw expected;caught=true;}
            ctx.assertTrue(caught,"fixture must actually leave the scope exceptionally");
            world.setBlock(feet.above(),Blocks.STONE.defaultBlockState(),2);
            ctx.assertTrue(!grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())&&!grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"exception cleanup must not retain collision results inside or outside the next slice");
            ctx.assertTrue(world.getServer().getTickCount()==now,"all world changes must occur within the same server tick");
            SoldierGameTests.log("AC-NAV-SLICE same-tick slab/ceiling edits are fresh after return, nested return and exception");
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_slice_geometry",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void overlappingRawReadsPreservePartialShapesAfterSameTickEditsAndException(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_raw_states",(player,tick)->{
            var world=ctx.getLevel();var feet=ctx.absolutePos(new BlockPos(5,2,5));clear(ctx,feet);
            int now=world.getServer().getTickCount();var grid=new McBlockGrid(player,pos->false,false);
            var other=new McBlockGrid(player,pos->false,false);
            var probes=List.of(feet,feet.east(),feet.north());
            var supports=List.of(Blocks.STONE_SLAB.defaultBlockState(),
                    Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.TOP),Blocks.AIR.defaultBlockState());
            for(BlockState support:supports){
                world.setBlock(feet,support,2);
                var expected=probes.stream().map(at->sample(grid,at)).toList();
                grid.readOnly(()->{
                    // Different support/sweep geometries overlap many raw positions before whole-query memo hits.
                    for(int i=0;i<probes.size();i++)ctx.assertTrue(expected.get(i).equals(sample(grid,probes.get(i))),"overlapping state memo changed live partial geometry: "+support);
                    return grid.readOnly(()->{
                        for(int i=probes.size()-1;i>=0;i--)ctx.assertTrue(expected.get(i).equals(sample(grid,probes.get(i))),"nested raw reads changed partial geometry");
                        return null;
                    });
                });
                boolean top=!support.isAir()&&support.getValue(SlabBlock.TYPE)==SlabType.TOP;
                // Full-height support belongs to the node above it, not inside its occupied block cell.
                BlockPos standing=top?feet.above():feet;
                double height=support.isAir()?feet.getY():feet.getY()+(top?1:.5);
                double actual=grid.readOnly(()->grid.standY(standing.getX(),standing.getY(),standing.getZ()));
                ctx.assertTrue(actual==height,"new scope must see actual bottom/top/removed slab height in the same tick: state="
                        +world.getBlockState(feet)+" query="+standing+" expected="+height+" actual="+actual);
                ctx.assertTrue(grid.readOnly(()->grid.bodyClear(standing.getX(),standing.getY(),standing.getZ())),
                        "body must fit above the actual slab/floor surface: state="+world.getBlockState(feet)+" query="+standing+" height="+actual);
                ctx.assertTrue(other.readOnly(()->sample(other,feet)).equals(expected.getFirst()),"a different grid must not inherit another grid's old raw observations");
            }
            var failure=new IllegalStateException("raw-state scope fixture");boolean caught=false;
            try{grid.readOnly(()->{sample(grid,feet);throw failure;});}
            catch(IllegalStateException actual){if(actual!=failure)throw actual;caught=true;}
            ctx.assertTrue(caught,"fixture must actually leave raw state scope exceptionally");
            world.setBlock(feet.above(),Blocks.STONE.defaultBlockState(),2);
            ctx.assertTrue(!grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"exceptional exit must release old air before same-tick solid ceiling reads");
            world.setBlock(feet.above(),Blocks.AIR.defaultBlockState(),2);
            ctx.assertTrue(grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())&&grid.readOnly(()->grid.bodyClear(feet.getX(),feet.getY(),feet.getZ())),"normal follow and next search must both see the repaired real ceiling");
            ctx.assertTrue(world.getServer().getTickCount()==now,"raw state invalidation must not depend on waiting for another tick");
            SoldierGameTests.log("AC-NAV-RAW-STATES overlapping partial geometry, same-tick slab/ceiling edits, per-grid and exceptional cleanup match live; no timing claim");
            return true;
        });
    }

    // Characterizes the existing commit boundary; this is not an arrival/fall correctness gate.
    @GameTest(environment="fakesoldiers-gametest:ac_nav_pending_pillar",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void pendingRealSearchCanReplaceAirbornePillarPath(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_pending_pillar",(player,tick)->{
            var feet=ctx.absolutePos(new BlockPos(12,2,12));
            for(int dx=-2;dx<=9;dx++)for(int dz=-2;dz<=2;dz++){
                ctx.getLevel().setBlock(feet.offset(dx,-1,dz),Blocks.STONE.defaultBlockState(),2);
                for(int dy=0;dy<=4;dy++)ctx.getLevel().setBlock(feet.offset(dx,dy,dz),Blocks.AIR.defaultBlockState(),2);
            }
            int x=feet.getX(),y=feet.getY(),z=feet.getZ();
            var params=io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
            var grid=new McBlockGrid(player,pos->false,64);
            var goal=new io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal(x+6,y,z,0);
            var pending=new io.github.noncontextual.playerecho.brain.control.nav.PathSearch(grid,params,x,y,z,goal,false);
            pending.step(1);
            ctx.assertTrue(pending.status()==io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.RUNNING,
                    "precondition: actual search must still be running, not a pre-computed path");
            var old=new io.github.noncontextual.playerecho.brain.control.nav.Path(List.of(
                    new io.github.noncontextual.playerecho.brain.control.nav.Path.Step(x,y,z,io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind.START,null),
                    new io.github.noncontextual.playerecho.brain.control.nav.Path.Step(x,y+1,z,io.github.noncontextual.playerecho.brain.control.nav.Moves.Kind.PILLAR,
                            new long[]{io.github.noncontextual.playerecho.brain.control.nav.Moves.pack(x,y,z)})),false);
            var nav=new Navigator(0, SoldierNavHost.NAVIGATION);
            try {
                var field=Navigator.class.getDeclaredField("follow");field.setAccessible(true);
                ((io.github.noncontextual.playerecho.brain.control.nav.PathFollow)field.get(nav)).set(old);
                field=PlanState.class.getDeclaredField("search");field.setAccessible(true);field.set(nav.plan,pending);
                field=PlanState.class.getDeclaredField("noDirectUntil");field.setAccessible(true);field.setInt(nav.plan,Integer.MAX_VALUE);
                field=PlanState.class.getDeclaredField("lastSearch");field.setAccessible(true);field.setInt(nav.plan,ctx.getLevel().getServer().getTickCount());
            } catch(ReflectiveOperationException e) {throw new IllegalStateException(e);}
            // Deliberately arrange the handoff state; no claim that this fixture organically reproduces BUILD20.
            player.snapTo(x+.5,y+.42,z+.5,0,0);
            player.setOnGround(false);
            player.getInventory().setItem(4,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.END_STONE,64));
            ctx.assertTrue(nav.pathId()==old && !player.onGround(),"precondition: old edit path and airborne player");
            nav.leaderTrip(false,null,-1);
            nav.moveTo(player,new Survival.State(),new net.minecraft.world.phys.Vec3(x+6.5,y,z+.5),false,null,null,true);
            ctx.assertTrue(pending.status()==io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.FOUND,
                    "pending real search did not finish inside actual Navigator.moveTo");
            ctx.assertTrue(nav.trig[18]==1 && nav.pathId()!=old && !player.onGround(),
                    "current boundary did not resolve and replace the airborne edit path");
            SoldierGameTests.log("AC-NAV-PENDING-PILLAR actual pending search resolved=%s walkCommits=%d oldPathReplaced=%s airborne=%s newStep=%s; injected handoff state, not organic tail or fall proof",
                    pending.status(),nav.trig[18],nav.pathId()!=old,!player.onGround(),nav.stepDebug());
            return true;
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_nav_break_overlay",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void plannedBreakGeometryIsLocalAndRestoresAfterException(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_break_overlay",(player,tick)->{
            var feet=ctx.absolutePos(new BlockPos(5,2,5));clear(ctx,feet);
            var world=ctx.getLevel();world.setBlock(feet,Blocks.DIRT.defaultBlockState(),2);
            world.setBlock(feet.above(),Blocks.DIRT.defaultBlockState(),2);
            world.setBlock(feet.north(),Blocks.STONE.defaultBlockState(),2);
            var grid=new McBlockGrid(player,pos->false,64);int x=feet.getX(),y=feet.getY(),z=feet.getZ();
            long[] removed={feet.asLong(),feet.above().asLong()};
            grid.readOnly(()->{
                double before=grid.standY(x,y,z);boolean blocked=grid.walkClear(x,y,z,x+1,z);
                ctx.assertTrue(before==y && !grid.bodyClear(x,y,z) && !blocked,
                        "precondition: unmined full dirt blocks the source body without raising the standing surface");
                grid.afterBreaking(removed,()->{
                    ctx.assertTrue(grid.cell(x,y,z)==io.github.noncontextual.playerecho.brain.control.nav.Cell.OPEN && grid.standY(x,y,z)==y,
                            "future BREAK node must use the planned post-dig support");
                    ctx.assertTrue(grid.bodyClear(x,y,z) && grid.walkClear(x,y,z,x+1,z),"planned source can exit to actual clear destination");
                    ctx.assertTrue(!grid.walkClear(x,y,z,x,z-1),"unplanned adjacent solid must still block the swept body");
                    return null;
                });
                ctx.assertTrue(grid.standY(x,y,z)==before && grid.walkClear(x,y,z,x+1,z)==blocked,
                        "virtual geometry must not contaminate the live read-only memo");
                var marker=new IllegalStateException("planned-break-marker");
                try {grid.afterBreaking(removed,()->{throw marker;});throw new AssertionError("expected scope exception");}
                catch(IllegalStateException failure) {if(failure!=marker)throw failure;}
                ctx.assertTrue(grid.standY(x,y,z)==before && !grid.walkClear(x,y,z,x+1,z)
                                && grid.cell(x,y,z)!=io.github.noncontextual.playerecho.brain.control.nav.Cell.OPEN,
                        "exception must restore real classifications and shape scope");
                return null;
            });
            ctx.assertTrue(world.getBlockState(feet).is(Blocks.DIRT)&&world.getBlockState(feet.above()).is(Blocks.DIRT)
                            &&world.getBlockState(feet.north()).is(Blocks.STONE),"planning never changes real blocks");
            var slab=ctx.absolutePos(new BlockPos(11,2,5));clear(ctx,slab);
            world.setBlock(slab,Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM),2);
            world.setBlock(slab.north(),Blocks.STONE.defaultBlockState(),2);
            McBlockGrid.forget(world,slab);McBlockGrid.forget(world,slab.north());
            var slabGrid=new McBlockGrid(player,pos->false,64);int sx=slab.getX(),sy=slab.getY(),sz=slab.getZ();
            slabGrid.readOnly(()->{
                ctx.assertTrue(slabGrid.standY(sx,sy,sz)==sy+.5,"real bottom slab must raise support by half a block");
                slabGrid.afterBreaking(new long[]{slab.asLong()},()->{
                    ctx.assertTrue(slabGrid.standY(sx,sy,sz)==sy && slabGrid.walkClear(sx,sy,sz,sx+1,sz),
                            "masked slab must expose its unchanged supporting floor");
                    ctx.assertTrue(!slabGrid.walkClear(sx,sy,sz,sx,sz-1),"unmasked neighboring solid still blocks slab-overlay sweep");
                    return null;
                });
                ctx.assertTrue(slabGrid.standY(sx,sy,sz)==sy+.5,"slab height must restore after virtual expansion");
                return null;
            });
            ctx.assertTrue(world.getBlockState(slab).is(Blocks.STONE_SLAB)&&world.getBlockState(slab.north()).is(Blocks.STONE),
                    "slab overlay must leave all real blocks unchanged");
            SoldierGameTests.log("AC-NAV-BREAK-OVERLAY full-cube body sweep, partial-slab height, unmasked obstruction and live/slice/exception restoration passed");
            return true;
        });
    }
}
