package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Fixed search work only: no moving bots, asynchronous login or performance pass threshold. */
public class GeometrySearchCostGameTests {
    private static final int WARMUP=12,GROUPS=24,SLICE=200,MAX_QUERY_NODES=8192,MAX_TOTAL_NODES=150_000,MAX_SLICES=64;
    private record Query(String id,BlockPos start,PathSearch.Goal goal,boolean edits,ServerPlayer player,Set<Long> partialCells) {}
    private record Result(String canonical,String hash,long wallNanos,int expanded,boolean complete,PathSearch.Status status,
                          int used,int planned,int steps,double cost) {}

    @GameTest(environment="fakesoldiers-gametest:ac_nav_fixed_search_cost",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void fixedNativeSearchesReportCostWithoutChangingWorldOrMovement(GameTestHelper ctx) {
        NavParams params=NullTuning.get().nav;
        int minX=11-params.marginXZ(),maxX=56+params.marginXZ(),minZ=16-params.marginXZ(),maxZ=40+params.marginXZ();
        int minY=9-params.marginY(),maxY=17+params.marginY();
        int hardStart=140,hardGoal=172,hardMin=hardStart-params.marginXZ(),hardMax=hardGoal+params.marginXZ();
        long volume=(long)(maxX-minX+1)*(maxZ-minZ+1)*(maxY-minY+1)+(long)(hardMax-hardMin+1)*(hardMax-hardMin+1)*5;
        ctx.assertTrue(volume>0&&volume<=250_000,"fixture scene preparation must remain bounded for the production navigation parameters");
        GtFixtures.fillUpdate(ctx, minX, minY, minZ, maxX, maxY, maxZ, Blocks.AIR);
        GtFixtures.fillUpdate(ctx, minX, 0, minZ, maxX, 0, maxZ, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 8, 8, 8, 30, 8, 24, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 18, 9, 13, 18, 12, 19, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 38, 8, 8, 60, 8, 24, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 54, 9, 14, 58, 16, 18, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 8, 8, 38, 30, 8, 42, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, 8, 9, 39, 30, 12, 39, Blocks.STONE);GtFixtures.fillUpdate(ctx, 8, 9, 41, 30, 12, 41, Blocks.STONE);
        Set<Long> slabs=new HashSet<>();
        for(int x=16;x<=21;x++){
            ctx.setBlock(new BlockPos(x,9,40),Blocks.STONE_SLAB);
            slabs.add(ctx.absolutePos(new BlockPos(x,9,40)).asLong());
        }
        // Separate from the first three scenes: more than 4000 reachable flat nodes around an unreachable solid goal.
        GtFixtures.fillUpdate(ctx, hardMin, 8, hardMin, hardMax, 12, hardMax, Blocks.AIR);
        GtFixtures.fillUpdate(ctx, hardMin, 8, hardMin, hardMax, 8, hardMax, Blocks.STONE);
        GtFixtures.fillUpdate(ctx, hardGoal-1, 9, hardGoal-1, hardGoal+1, 12, hardGoal+1, Blocks.STONE);
        var queries=List.of(query(ctx,"wall",new BlockPos(11,9,16),new BlockPos(27,9,16),false,Set.of()),
                query(ctx,"edit_up",new BlockPos(41,9,16),new BlockPos(56,17,16),true,Set.of()),
                query(ctx,"slab",new BlockPos(11,9,40),new BlockPos(27,9,40),false,Set.copyOf(slabs)),
                query(ctx,"blocked_goal",new BlockPos(hardStart,9,hardStart),new BlockPos(hardGoal,9,hardGoal),false,Set.of()));
        McBlockGrid.clear();
        // Let initial chunk/block setup settle; every measured search then runs synchronously without a world tick.
        ctx.runAtTickTime(5,()->measure(ctx,params,queries));
    }

    private static Query query(GameTestHelper ctx,String id,BlockPos relativeStart,BlockPos relativeGoal,boolean edits,Set<Long> partialCells) {
        BlockPos start=ctx.absolutePos(relativeStart),goal=ctx.absolutePos(relativeGoal);
        String name="gt_cost_"+id.substring(0,Math.min(8,id.length()));
        var player=new ServerPlayer(ctx.getLevel().getServer(),ctx.getLevel(),
                new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),name),ClientInformation.createDefault());
        player.snapTo(start.getX()+.5,start.getY(),start.getZ()+.5,0,0);player.setOnGround(true);
        player.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.COBBLESTONE,64));
        return new Query(id,start,new PathSearch.Goal(goal.getX(),goal.getY(),goal.getZ(),0),edits,player,partialCells);
    }
    private static Result run(GameTestHelper ctx,NavParams params,Query query,int[] totalExpanded) {
        long began=System.nanoTime();
        // Fresh grid/search creation and memo allocations are part of the measured production cost.
        var grid=new McBlockGrid(query.player,pos->true,64);
        var start=query.start;
        var search=new PathSearch(grid,params,start.getX(),start.getY(),start.getZ(),query.goal,query.edits,Moves.Style.NONE);
        int slices=0,expanded=0;
        while(search.status()==PathSearch.Status.RUNNING){
            if(++slices>MAX_SLICES)throw SoldierGameTests.error(ctx,"fixed query exceeded its slice safety bound: %s",query.id);
            int n=search.step(SLICE);expanded+=n;totalExpanded[0]+=n;
            if(expanded>MAX_QUERY_NODES||totalExpanded[0]>MAX_TOTAL_NODES)throw SoldierGameTests.error(ctx,"fixed query exceeded its hard fixture expansion bound: %s",query.id);
        }
        long wallNanos=System.nanoTime()-began;
        var path=search.path();int planned=0;boolean partialTouched=false;
        StringBuilder signature=new StringBuilder(query.id).append('|').append(query.start).append('|').append(query.goal).append('|').append(query.edits)
                .append('|').append(search.status()).append('|').append(path.complete())
                .append('|').append(search.expanded()).append('|').append(search.used()).append('|').append(Double.toHexString(search.cost()));
        for(var step:path.steps()){
            signature.append(';').append(step.x()).append(',').append(step.y()).append(',').append(step.z()).append(':').append(step.kind());
            planned+=Moves.placed(step.kind(),step.edits());
            partialTouched|=query.partialCells.contains(BlockPos.asLong(step.x(),step.y(),step.z()));
            signature.append('/').append(step.edits()==null?"null":Integer.toString(step.edits().length));
            if(step.edits()!=null)for(long edit:step.edits())signature.append('/').append(Long.toHexString(edit));
        }
        ctx.assertTrue(expanded==search.expanded()&&expanded>0&&search.used()<=64,"reported expansion/material counts must be actual bounded search work");
        if(query.id.equals("blocked_goal")) {
            boolean accepted=search.status()==PathSearch.Status.PARTIAL&&!path.complete()
                    &&expanded==params.searchNodes()&&slices>1&&expanded>SLICE&&planned==0;
            String detail="";
            if(!accepted) {
                var world=query.player.level();var goal=query.goal;
                // Sample loadedness before getBlockState, whose own chunk lookup may synchronously load a missing chunk.
                boolean startLoaded=world.getChunkSource().getChunkNow(start.getX()>>4,start.getZ()>>4)!=null;
                boolean goalLoaded=world.getChunkSource().getChunkNow(goal.x()>>4,goal.z()>>4)!=null;
                detail=" status="+search.status()+" expanded="+expanded+" cap="+params.searchNodes()+" slices="+slices
                        +" pathComplete="+path.complete()+" planned="+planned+" pathSteps="+path.size()+" start="+start+" goal="+goal
                        +" startChunkLoaded="+startLoaded+" goalChunkLoaded="+goalLoaded
                        +" startFloor="+world.getBlockState(start.below())
                        +" startStandable="+Moves.standable(grid,start.getX(),start.getY(),start.getZ())
                        +" goalStandable="+Moves.standable(grid,goal.x(),goal.y(),goal.z());
            }
            ctx.assertTrue(accepted,"blocked goal must exhaust the original node cap across real step slices and retain an unedited PARTIAL, never claim arrival"+detail);
        }
        else if(query.edits)ctx.assertTrue((search.status()==PathSearch.Status.FOUND||search.status()==PathSearch.Status.PARTIAL)&&planned>0,
                "height query must retain an actual placement plan; PARTIAL is not arrival");
        else ctx.assertTrue(search.status()==PathSearch.Status.FOUND&&path.complete()&&planned==0,"walking fixture must resolve a complete unedited route: "+query.id);
        if(!query.partialCells.isEmpty())ctx.assertTrue(partialTouched,"the partial-block query must actually traverse its lower-slab corridor");
        String canonical=signature.toString();
        return new Result(canonical,hash(canonical),wallNanos,expanded,path.complete(),search.status(),search.used(),planned,path.size(),search.cost());
    }
    private static void measure(GameTestHelper ctx,NavParams params,List<Query> queries) {
        int tick=ctx.getLevel().getServer().getTickCount();int[] budget={0};
        // Far fixture chunks may unload between setup and tick 5; load them before any timed query.
        // The entire warmup/measurement is one callback, so no world tick can unload them again.
        var world=ctx.getLevel();
        for(var query:queries)if(query.id.equals("blocked_goal")) {
            int minX=(Math.min(query.start.getX(),query.goal.x())-params.marginXZ())>>4;
            int maxX=(Math.max(query.start.getX(),query.goal.x())+params.marginXZ())>>4;
            int minZ=(Math.min(query.start.getZ(),query.goal.z())-params.marginXZ())>>4;
            int maxZ=(Math.max(query.start.getZ(),query.goal.z())+params.marginXZ())>>4;
            for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++) {
                var chunk=world.getChunk(x,z,net.minecraft.world.level.chunk.status.ChunkStatus.FULL,true);
                ctx.assertTrue(chunk instanceof net.minecraft.world.level.chunk.LevelChunk&&world.getChunkSource().getChunkNow(x,z)!=null,
                        "hard fixture must have FULL chunks visible to the production grid before timing: "+x+","+z);
            }
        }
        ctx.assertTrue(world.getServer().getTickCount()==tick,"synchronous fixture chunk loading must not advance the world");
        var baseline=new ArrayList<Result>();
        for(int round=0;round<WARMUP;round++)for(int i=0;i<queries.size();i++){
            var result=run(ctx,params,queries.get(i),budget);
            if(round==0)baseline.add(result);
            else ctx.assertTrue(baseline.get(i).canonical.equals(result.canonical),"warmup changed fixed query semantics: "+queries.get(i).id);
        }
        long[] nanos=new long[queries.size()],groupNanos=new long[GROUPS];int[] expanded=new int[queries.size()],complete=new int[queries.size()],partial=new int[queries.size()];
        long[][] samples=new long[queries.size()][GROUPS];
        for(int round=0;round<GROUPS;round++)for(int i=0;i<queries.size();i++){
            var result=run(ctx,params,queries.get(i),budget);var expected=baseline.get(i);
            ctx.assertTrue(expected.canonical.equals(result.canonical),"fixed query path/cost/expanded/material semantics changed: "+queries.get(i).id+" group="+round+" expected="+expected.hash+" got="+result.hash);
            samples[i][round]=result.wallNanos;
            nanos[i]+=result.wallNanos;groupNanos[round]+=result.wallNanos;expanded[i]+=result.expanded;
            if(result.complete)complete[i]++;else partial[i]++;
        }
        ctx.assertTrue(ctx.getLevel().getServer().getTickCount()==tick,"the fixed-query callback must not span world ticks or move bots");
        StringBuilder combined=new StringBuilder(ctx.getLevel().dimension().identifier().toString()).append('|').append(params);long totalNanos=0;int nodes=0,finished=0,unfinished=0;
        for(int i=0;i<queries.size();i++){
            var query=queries.get(i);var result=baseline.get(i);combined.append('|').append(result.canonical);
            totalNanos+=nanos[i];nodes+=expanded[i];finished+=complete[i];unfinished+=partial[i];
            SoldierGameTests.log("AC-NAV-FIXED id=%s runs=%d start=%s goal=%s editing=%s wallNs=%d expanded=%d complete=%d partial=%d status=%s perQueryExpanded=%d used=%d planned=%d pathSteps=%d costHex=%s semanticHash=%s samplesWallNs=%s",
                    query.id,GROUPS,query.start,query.goal,query.edits,nanos[i],expanded[i],complete[i],partial[i],result.status,result.expanded,result.used,result.planned,result.steps,Double.toHexString(result.cost),result.hash,java.util.Arrays.toString(samples[i]));
        }
        SoldierGameTests.log("AC-NAV-FIXED total groups=%d warmupGroupsExcluded=%d queries=%d origin=%s params=%s wallNs=%d expanded=%d complete=%d partial=%d fixtureExpandedIncludingWarmup=%d semanticHash=%s groupWallNs=%s; fixed search cost only, not 20-bot/fps/construction acceptance",
                GROUPS,WARMUP,queries.size(),ctx.absolutePos(BlockPos.ZERO),params,totalNanos,nodes,finished,unfinished,budget[0],hash(combined.toString()),java.util.Arrays.toString(groupNanos));
        ctx.succeed();
    }
    private static String hash(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
