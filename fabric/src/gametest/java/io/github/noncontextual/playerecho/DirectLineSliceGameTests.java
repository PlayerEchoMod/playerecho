package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Actual adapter/terrain queries; no synthetic grid, route or actor state is injected. */
public class DirectLineSliceGameTests {
    private static final NavParams P=new NavParams(2000,200,4000,16,8,1.5,3,16,6,60,100,60,6,32,4,10,2,2,20,2,40,20);
    private record Result(boolean clear,DirectLineSliceProbe.Counts work) {}
    private static boolean direct(McBlockGrid grid,BlockPos start,BlockPos end) {
        return PathSearch.directLine(grid,P,start.getX()+.5,start.getY(),start.getZ()+.5,end.getX()+.5,end.getY(),end.getZ()+.5);
    }
    private static Result query(McBlockGrid grid,BlockPos start,BlockPos end,boolean scoped) {
        DirectLineSliceProbe.begin(grid);boolean clear;DirectLineSliceProbe.Counts work;
        try {clear=scoped?grid.readOnly(()->direct(grid,start,end)):direct(grid,start,end);}
        finally {work=DirectLineSliceProbe.end();}
        return new Result(clear,work);
    }
    private static void floor(GameTestHelper ctx) {
        for(int x=2;x<=25;x++)for(int z=5;z<=11;z++) {
            ctx.setBlock(new BlockPos(x,1,z),Blocks.STONE);
            for(int y=2;y<=5;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_direct_slice_shapes",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void directLineRetainsActualShapeDecisionsAndReusesSupportReads(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_direct_shapes",(player,tick)->{
            var start=ctx.absolutePos(new BlockPos(4,2,8));var end=ctx.absolutePos(new BlockPos(22,2,8));
            var obstacle=ctx.absolutePos(new BlockPos(12,2,8));
            floor(ctx);McBlockGrid.clear();var grid=new McBlockGrid(player,pos->false,0);
            var live=query(grid,start,end,false);var scoped=query(grid,start,end,true);
            ctx.assertTrue(live.clear&&scoped.clear,"positive control must actually accept the flat18-step corridor");
            ctx.assertTrue(live.work.heights()>=5*18&&scoped.work.heights()==19,
                    "single directLine must reuse actual endpoint support reads: live="+live.work+" scoped="+scoped.work);
            ctx.assertTrue(live.work.collisions()>0&&scoped.work.collisions()>0,"native collision observer must see both actual query paths");
            BlockState[] shapes={Blocks.STONE_SLAB.defaultBlockState(),Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.TOP),
                    Blocks.OAK_FENCE.defaultBlockState(),Blocks.OAK_TRAPDOOR.defaultBlockState(),Blocks.STONE.defaultBlockState()};
            for(BlockState shape:shapes) {
                floor(ctx);ctx.getLevel().setBlock(obstacle,shape,2);McBlockGrid.forget(ctx.getLevel(),obstacle);
                var a=query(grid,start,end,false);var b=query(grid,start,end,true);
                ctx.assertTrue(a.clear==b.clear,"scope changed actual directLine decision for "+shape+": "+a+" / "+b);
            }
            SoldierGameTests.log("AC-NAV-DIRECT-SLICE flatLive=%s flatScoped=%s realShapes=%d",live,scoped,shapes.length);
            return true;
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_nav_direct_slice_fresh",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void nextDirectLineSeesSameTickEditsAndNeverCreatesUnknownChunks(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_direct_fresh",(player,tick)->{
            var world=ctx.getLevel();var manager=world.getChunkSource();
            var start=ctx.absolutePos(new BlockPos(4,2,8));var end=ctx.absolutePos(new BlockPos(22,2,8));
            var obstruction=ctx.absolutePos(new BlockPos(12,2,8));floor(ctx);McBlockGrid.clear();var grid=new McBlockGrid(player,pos->false,0);
            int now=world.getServer().getTickCount();
            var first=query(grid,start,end,true);var again=query(grid,start,end,true);
            // P4：跨调用复用按区块段失效的几何（不再每次重读）；新鲜度由下面同 tick 加墙 / 拆墙两条验证
            ctx.assertTrue(first.clear&&again.clear&&again.work.heights()<=first.work.heights(),
                    "repeated directLine must agree and may reuse section-invalidated geometry: "+first.work+" / "+again.work);
            for(int y=0;y<3;y++){world.setBlock(obstruction.above(y),Blocks.STONE.defaultBlockState(),2);McBlockGrid.forget(world,obstruction.above(y));}
            ctx.assertTrue(!query(grid,start,end,true).clear,"same-tick real wall must reject the next directLine");
            for(int y=0;y<3;y++){world.setBlock(obstruction.above(y),Blocks.AIR.defaultBlockState(),2);McBlockGrid.forget(world,obstruction.above(y));}
            ctx.assertTrue(query(grid,start,end,true).clear,"same-tick removal must restore the accepted corridor");
            ctx.assertTrue(world.getServer().getTickCount()==now,"edit controls must run without a world tick/cache expiry");
            int cx=(start.getX()>>4)+1536,cz=(start.getZ()>>4)+1536;
            var unknown=new BlockPos(cx*16+8,start.getY(),cz*16+8);
            ctx.assertTrue(manager.getChunkNow(cx,cz)==null,"remote negative control must actually be unloaded");
            LoadedBreakProbe.begin(manager);int positive;
            try {manager.getChunk(start.getX()>>4,start.getZ()>>4,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);}
            finally {positive=LoadedBreakProbe.end();}
            ctx.assertTrue(positive>0,"create=true observer positive control must work");
            LoadedBreakProbe.begin(manager);int requests;
            try {ctx.assertTrue(!query(grid,unknown,unknown.east(4),true).clear,"unknown terrain cannot be a direct route");}
            finally {requests=LoadedBreakProbe.end();}
            ctx.assertTrue(requests==0&&manager.getChunkNow(cx,cz)==null,"directLine must not issue create=true or load the missing chunk");
            SoldierGameTests.log("AC-NAV-DIRECT-FRESH repeated=%s wallReject=true repaired=true queryCreate=%d",again.work,requests);
            return true;
        });
    }
}
