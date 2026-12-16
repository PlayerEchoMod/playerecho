package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;

public class DangerSliceGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_nav_danger_slice",structure="fakesoldiers-gametest:arena_open",maxTicks=200)
    public void hazardMemoRespectsFreshCellsVirtualDigAndScopeExit(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx,"gt_danger_slice",(player,tick)->{
            var world=ctx.getLevel();var feet=ctx.absolutePos(new BlockPos(12,3,12));var hazard=feet.east().below();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-1;y<=1;y++)
                world.setBlock(feet.offset(x,y,z),Blocks.AIR.defaultBlockState(),2);
            McBlockGrid.clear();var grid=new McBlockGrid(player,pos->false,0);
            int x=feet.getX(),y=feet.getY(),z=feet.getZ();
            grid.readOnly(()->{for(int i=0;i<20;i++)ctx.assertTrue(!Moves.danger(grid,x,y,z)&&!Moves.standable(grid,x,y,z),"initial neighborhood is safe but unsupported");return null;});
            world.setBlock(hazard,Blocks.MAGMA_BLOCK.defaultBlockState(),2);
            world.setBlock(feet.below(),Blocks.STONE.defaultBlockState(),2);
            grid.readOnly(()->{
                // P4（first_principles_1104，11-04）：缓存由 WorldChunk.setBlockState 钩子按区块段失效，不再等 forget——普通视图当 tick 就见到编辑
                // （旧断言"普通视图仍是旧分类"证明的是旧的 forget 契约；新契约更严：没有过期窗口）
                ctx.assertTrue(Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"ordinary cell view must see same-tick edits (section invalidation)");
                grid.freshCells(()->{ctx.assertTrue(Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"fresh view must see new magma and physical support");return null;});
                ctx.assertTrue(Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"fresh view must leave the ordinary view consistent");return null;
            });
            McBlockGrid.forget(world,hazard);McBlockGrid.forget(world,feet.below());
            var marker=new IllegalStateException("danger-scope-marker");
            try {
                grid.readOnly(()->{
                    ctx.assertTrue(Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"new scope must recognize magma and support independently");
                    grid.afterBreaking(new long[]{hazard.asLong(),feet.below().asLong()},()->{ctx.assertTrue(!Moves.danger(grid,x,y,z)&&!Moves.standable(grid,x,y,z),"virtual removal must not reuse live hazard/support results");return null;});
                    ctx.assertTrue(Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"virtual view must restore both live predicates");
                    throw marker;
                });
            }catch(IllegalStateException failure){if(failure!=marker)throw failure;}
            ctx.assertTrue(world.getBlockState(hazard).is(Blocks.MAGMA_BLOCK),"planning must not remove the physical hazard");
            world.setBlock(hazard,Blocks.AIR.defaultBlockState(),2);McBlockGrid.forget(world,hazard);
            grid.readOnly(()->{ctx.assertTrue(!Moves.danger(grid,x,y,z)&&Moves.standable(grid,x,y,z),"exception exit must retire danger while retaining actual support");return null;});
            var square=ctx.absolutePos(new BlockPos(18,3,18));
            for(int dx=0;dx<=1;dx++)for(int dz=0;dz<=1;dz++) {
                world.setBlock(square.offset(dx,-1,dz),Blocks.STONE.defaultBlockState(),2);
                for(int dy=0;dy<=3;dy++)world.setBlock(square.offset(dx,dy,dz),Blocks.AIR.defaultBlockState(),2);
            }
            var slab=Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM);
            world.setBlock(square,slab,2);world.setBlock(square.offset(1,0,1),slab,2);
            int sx=square.getX(),sy=square.getY(),sz=square.getZ();
            grid.readOnly(()->{
                for(int i=0;i<5;i++) {
                    ctx.assertTrue(Moves.standable(grid,sx,sy,sz)&&!Moves.danger(grid,sx,sy,sz),"node predicates must coexist with edge flags");
                    ctx.assertTrue(grid.walkClear(sx,sy,sz,sx+1,sz+1)&&grid.walkClear(sx+1,sy,sz+1,sx,sz),"high diagonal must clear both ways");
                    ctx.assertTrue(!grid.walkClear(sx+1,sy,sz,sx,sz+1)&&!grid.walkClear(sx,sy,sz+1,sx+1,sz),"crossed low diagonal must retain its different collision result");
                    ctx.assertTrue(grid.walkClear(sx,sy,sz,sx+1,sz)&&grid.walkClear(sx,sy,sz,sx,sz+1),"cardinal edges must keep independent flags");
                }
                return null;
            });
            world.setBlock(square.offset(1,0,1),Blocks.STONE.defaultBlockState(),2);
            grid.readOnly(()->{ctx.assertTrue(!grid.walkClear(sx,sy,sz,sx+1,sz+1),"new scope must invalidate the earlier clear edge after a real obstruction");return null;});
            SoldierGameTests.log("AC-NAV-DANGER-SLICE physical changes, fresh/ordinary view separation, virtual dig and exception cleanup passed");
            return true;
        });
    }
}
