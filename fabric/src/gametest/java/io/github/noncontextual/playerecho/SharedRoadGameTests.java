package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.SharedRouteValidation;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Real-world cache scopes and a normal-army route borrowing scenario. */
public class SharedRoadGameTests {
    private static final class ScopeFailure extends RuntimeException {}
    private static boolean driverRegistered;
    private static RouteDriver activeDriver;

    private static final class RouteDriver {
        final MinecraftServer server;
        final java.util.UUID owner;
        final String[] names;
        final boolean[] configured,arrived;
        final Vec3 destination;
        Vec3[] destinations;
        final int began;
        RuntimeException failure;
        RouteDriver(MinecraftServer server,java.util.UUID owner,String[] names,boolean[] configured,boolean[] arrived,Vec3 destination) {
            this.server=server;this.owner=owner;this.names=names;this.configured=configured;this.arrived=arrived;this.destination=destination;
            began=server.getTickCount();
        }
    }

    private static void registerRouteDriver() {
        if(driverRegistered)return;
        driverRegistered=true;
        // Registered when the fixture runs, after the production Brain/held lifecycle listeners.
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var driver=activeDriver;
            if(driver==null || driver.server!=server)return;
            try {
                var owner=server.getPlayerList().getPlayer(driver.owner);
                if(owner==null || !owner.isAlive() || server.getTickCount()-driver.began>=1450)
                    throw new IllegalStateException("shared-route fixture lost its owner or exceeded its driver lifetime");
                for(int i=0;i<driver.names.length;i++) {
                    if(driver.names[i]==null || driver.arrived[i])continue;
                    var unit=NullArmy.units().get(driver.names[i]);
                    var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(!driver.configured[i]) {
                        if(body!=null) GtStaging.enablePhysics(body);
                        continue;
                    }
                    if(body==null || !body.isAlive() || body.level()!=owner.level()
                            || !BrainProbe.of(unit).legacy("command.held()",Boolean.class) || !driver.owner.equals(unit.owner))
                        throw new IllegalStateException("shared-route fixture actor changed: "+driver.names[i]);
                    if(body.isSpectator())throw new IllegalStateException("shared-route actor must walk in survival: "+driver.names[i]);
                    BotInput.of(body).release(body);
                    unit.nav().moveTo(body,unit.st,driver.destinations==null?driver.destination:driver.destinations[i],false,null,null,false);
                    // The next native player tick applies these movement inputs.
                }
            } catch(RuntimeException failure) {
                driver.failure=failure;activeDriver=null;
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{
            if(activeDriver!=null && activeDriver.server==server)activeDriver=null;
        });
    }


    private static int cell(McBlockGrid grid, BlockPos pos) {
        return grid.cell(pos.getX(),pos.getY(),pos.getZ());
    }

    /** Writes the chunk section directly, bypassing WorldChunk.setBlockState: an un-notified change keeps the shared cache stale (P4). */
    private static void silentSet(net.minecraft.server.level.ServerLevel world, BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        var chunk=world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX()&15,pos.getY()&15,pos.getZ()&15,state);
    }

    @GameTest(environment="fakesoldiers-gametest:ac_shared_route_fresh",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void freshWorldValidationAndNestedScopeRestoration(GameTestHelper ctx) {
        var world=ctx.getLevel();
        var player=ctx.makeMockServerPlayerInLevel();
        int tick=world.getServer().getTickCount();
        try {
            BlockPos first=ctx.absolutePos(new BlockPos(10,8,10));
            BlockPos next=first.east(), probe=first.south(4);
            // Use actual world blocks, then keep every cache experiment within this same server tick.
            for(int dx=-2;dx<=3;dx++)for(int dz=-2;dz<=6;dz++)for(int dy=0;dy<=4;dy++)
                world.setBlock(first.offset(dx,dy,dz),Blocks.AIR.defaultBlockState(),3);
            world.setBlock(first,Blocks.STONE.defaultBlockState(),3);
            world.setBlock(next,Blocks.STONE.defaultBlockState(),3);
            world.setBlock(probe,Blocks.STONE.defaultBlockState(),3);
            var from=first.above();var to=next.above();
            player.snapTo(new Vec3(from.getX()+.5,from.getY(),from.getZ()+.5));
            McBlockGrid.clear();
            var grid=new McBlockGrid(player,pos->false,false);
            var path=new Path(List.of(new Path.Step(from.getX(),from.getY(),from.getZ(),Moves.Kind.START,null),
                    new Path.Step(to.getX(),to.getY(),to.getZ(),Moves.Kind.WALK,null)),true);
            var params=NullTuning.get().nav;
            var initial=SharedRouteValidation.validate(grid,params,Moves.Style.NONE,path);
            ctx.assertTrue(initial.valid() && initial.expanded()==1,"actual two-block floor must initially validate one saved walking edge");
            int oldSupport=cell(grid,next);
            ctx.assertTrue(Cell.floor(oldSupport),"warm the ordinary shared classification with actual stone");
            silentSet(world,next,Blocks.AIR.defaultBlockState());
            ctx.assertTrue(world.getBlockState(next).isAir() && cell(grid,next)==oldSupport,
                    "an un-notified removal must leave the ordinary shared classification observably stale");
            var broken=grid.freshCells(()->SharedRouteValidation.validate(grid,params,Moves.Style.NONE,path));
            ctx.assertTrue(!broken.valid() && broken.expanded()<=1,"a fresh native query must reject the removed support with at most one edge expansion");
            ctx.assertTrue(cell(grid,next)==oldSupport,"fresh rejection must neither clear nor overwrite ordinary shared classification");
            silentSet(world,next,Blocks.STONE.defaultBlockState());
            var repaired=grid.freshCells(()->SharedRouteValidation.validate(grid,params,Moves.Style.NONE,path));
            ctx.assertTrue(repaired.valid() && repaired.expanded()==1,"a new scope must see repaired real support instead of retaining the prior scope's air");

            int oldProbe=cell(grid,probe);
            ctx.assertTrue(Cell.floor(oldProbe),"prepare independent ordinary-cache probe");
            silentSet(world,probe,Blocks.AIR.defaultBlockState());
            ctx.assertTrue(cell(grid,probe)==oldProbe,"independent probe must also retain its old ordinary classification");
            var other=new McBlockGrid(player,pos->false,false);
            ctx.assertTrue(cell(other,probe)==oldProbe,"another ordinary grid must share the original stale stone classification");
            var expected=new ScopeFailure();
            String returned=grid.freshCells(()->{
                ctx.assertTrue(Cell.has(cell(grid,probe),Cell.OPEN),"outer fresh scope must read the real air");
                String nested=grid.freshCells(()->{
                    ctx.assertTrue(Cell.has(cell(grid,probe),Cell.OPEN),"nested scope must read the same unchanged real world");
                    return "nested";
                });
                ctx.assertTrue(nested.equals("nested") && Cell.has(cell(grid,probe),Cell.OPEN),
                        "normal nested return must preserve the outer fresh classification and propagate its result");
                boolean caught=false;
                try {
                    grid.freshCells(()->{
                        ctx.assertTrue(Cell.has(cell(grid,probe),Cell.OPEN),"throwing nested scope must still query the real world");
                        throw expected;
                    });
                } catch(ScopeFailure failure) {
                    ctx.assertTrue(failure==expected,"fresh query must propagate the original exception");
                    caught=true;
                }
                ctx.assertTrue(caught && Cell.has(cell(grid,probe),Cell.OPEN),
                        "exceptional nested exit must preserve the outer fresh classification rather than resume stale ordinary queries");
                return "outer";
            });
            ctx.assertTrue(returned.equals("outer") && cell(grid,probe)==oldProbe && cell(other,probe)==oldProbe,
                    "outer return must restore ordinary stale classifications on both grids and propagate its result");
            boolean caught=false;
            try {
                grid.freshCells(()->{
                    ctx.assertTrue(Cell.has(cell(grid,probe),Cell.OPEN),"throwing outer query must read real air");
                    throw expected;
                });
            } catch(ScopeFailure failure) {
                ctx.assertTrue(failure==expected,"outer query must propagate the original exception");
                caught=true;
            }
            ctx.assertTrue(caught && cell(grid,probe)==oldProbe && cell(other,probe)==oldProbe,
                    "exceptional outer exit must restore both this grid and the unchanged world-shared cache");
            int oldFirst=cell(grid,first);
            world.setBlock(first,Blocks.AIR.defaultBlockState(),3);
            ctx.assertTrue(Cell.floor(oldFirst) && Cell.has(cell(other,first),Cell.OPEN),
                    "a notified world change must invalidate the shared classification for every grid");
            ctx.assertTrue(world.getServer().getTickCount()==tick,"all removal, repair and scope checks must occur synchronously in one tick");
        } finally {
            world.getServer().getPlayerList().remove(player);
        }
        ctx.succeed();
    }

    @GameTest(environment="fakesoldiers-gametest:ac_shared_route_bots",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void armyBotBorrowsPublishedDetourAndActuallyArrives(GameTestHelper ctx) {
        registerRouteDriver();
        ctx.assertTrue(activeDriver==null,"shared-route movement fixtures must not overlap");
        Vec3 start=ctx.absoluteVec(new Vec3(22.5,9,30.5)), destination=ctx.absoluteVec(new Vec3(38.5,9,30.5));
        // A complete existing floor around a solid wall requires a genuine search, with no construction.
        for(int x=18;x<=44;x++)for(int z=20;z<=40;z++) {
            ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
            for(int y=9;y<=13;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)ctx.setBlock(new BlockPos(27,y,z),Blocks.STONE);
        McBlockGrid.clear();Navigator.clearSharedRoutes();
        String[] names={null,null};
        int[] materials={-1,-1}, searchBefore={0,0}, hitsBefore={0,0};
        boolean[] configured={false,false}, arrived={false,false};
        int[] published={-1};
        RouteDriver[] driver={null};
        LeaderPanelGameTests.run(ctx,"gt_shared_route",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try {
            if(driver[0]!=null && driver[0].failure!=null)throw new IllegalStateException("shared-route END driver failed",driver[0].failure);
            ctx.assertTrue(tick<1400,"actual shared-route movement did not finish within the fixture observation window");
            if(names[0]==null) {
                if(tick<3)return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                        TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn real generic leading army bot");
                names[0]=BotSpawning.lastSpawned;
                driver[0]=new RouteDriver(server,leader.getUUID(),names,configured,arrived,destination);
                activeDriver=driver[0];return false;
            }
            var leading=NullArmy.units().get(names[0]);
            var first=leading==null?null:server.getPlayerList().getPlayer(leading.id);
            if(configured[0])ctx.assertTrue(first!=null,"leading bot must remain registered and online throughout the real walk");
            if(first==null || first.tickCount<3 || !first.onGround() && !configured[0])return false;
            for(int i=0;i<names.length;i++) {
                if(names[i]==null)continue;
                var unit=NullArmy.units().get(names[i]);
                var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                if(configured[i])ctx.assertTrue(body!=null,"configured army bot must remain registered and online");
                if(body==null || body.tickCount<3 || !body.onGround() && !configured[i])continue;
                if(!configured[i]) {
                    ctx.assertTrue(unit.spec.placement().troop() && TroopFixture.of(unit)==TroopFixture.SOLDIER && BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                            && leader.getUUID().equals(unit.owner) && LeaderArmy.nul().squadOf(names[i])==4,
                            "both actual generic bots must be held members of the same army and squad");
                    ctx.assertTrue(body.position().distanceToSqr(start)<.01,"each fresh life must request navigation from the same actual starting cell");
                    unit.nav().gait(null);
                    body.setInvulnerable(false);
                    materials[i]=io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body);
                    searchBefore[i]=unit.nav().trig[0];hitsBefore[i]=unit.nav().sharedHits();
                    configured[i]=true;
                }
                ctx.assertTrue(body.isAlive() && body.level()==ctx.getLevel() && body.getY()>=start.y-.1,
                        "ordinary detour must not leave its dimension or fall below the supported floor");
                ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body)==materials[i],"published and borrowed walking routes must consume no building materials");
                if(!arrived[i])arrived[i]=Math.hypot(body.getX()-destination.x,body.getZ()-destination.z)<1
                        && Math.abs(body.getY()-destination.y)<.1;
            }
            if(published[0]<0 && leading.nav().trig[18]>0) {
                published[0]=tick;
                ctx.assertTrue(leading.nav().trig[0]>searchBefore[0],"leading bot must have initiated and resolved its own real complete A* route");
            }
            if(names[1]==null && published[0]>=0 && first.position().distanceToSqr(start)>4) {
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                        TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn second real bot after the leading bot naturally clears the saved origin");
                names[1]=BotSpawning.lastSpawned;
            }
            var following=names[1]==null?null:NullArmy.units().get(names[1]);
            if(tick%100==0)SoldierGameTests.log("AC-SHARED-BOTS t=%d first=%s searched=%d resolved=%d hits=%d second=%s searched=%s hits=%s arrived=%s/%s",
                    tick,ctx.relativeVec(first.position()),leading.nav().trig[0]-searchBefore[0],leading.nav().trig[18],leading.nav().sharedHits()-hitsBefore[0],
                    following==null?"not spawned":ctx.relativeVec(server.getPlayerList().getPlayer(following.id).position()),
                    following==null?"-":following.nav().trig[0]-searchBefore[1],following==null?"-":following.nav().sharedHits()-hitsBefore[1],arrived[0],arrived[1]);
            if(!arrived[0] || !arrived[1] || following==null)return false;
            int borrowed=following.nav().sharedHits()-hitsBefore[1], ownSearch=following.nav().trig[0]-searchBefore[1];
            ctx.assertTrue(borrowed>0 && ownSearch==0,"following bot must really borrow the naturally published detour and arrive without initiating a separate initial A* search");
            for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)
                ctx.assertTrue(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(27,y,z))).is(Blocks.STONE),"neither bot may mine the fixture wall");
            SoldierGameTests.log("AC-SHARED-BOTS pass firstSearches=%d firstResolved=%d borrowerHits=%d borrowerOwnSearches=%d bothArrived=true materialsUsed=0; node cost not measured",
                    leading.nav().trig[0]-searchBefore[0],leading.nav().trig[18],borrowed,ownSearch);
            if(activeDriver==driver[0])activeDriver=null;
            return true;
            } catch(RuntimeException failure) {
                if(activeDriver==driver[0])activeDriver=null;
                throw failure;
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_shared_route_blocked",structure="fakesoldiers-gametest:arena_open",maxTicks=1500)
    public void armyBotRejectsABlockedPublishedRouteAndActuallyWalksTheOtherSide(GameTestHelper ctx) {
        registerRouteDriver();
        ctx.assertTrue(activeDriver==null,"shared-route movement fixtures must not overlap");
        Vec3 start=ctx.absoluteVec(new Vec3(22.5,9,30.5)),destination=ctx.absoluteVec(new Vec3(34.5,9,30.5));
        for(int x=14;x<=44;x++)for(int z=20;z<=40;z++){
            ctx.setBlock(new BlockPos(x,8,z),x>=18&&x<=40&&z>=24&&z<=36?Blocks.STONE:Blocks.AIR);
            for(int y=9;y<=13;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        for(int z=28;z<=32;z++)for(int y=9;y<=12;y++)ctx.setBlock(new BlockPos(27,y,z),Blocks.STONE);
        McBlockGrid.clear();Navigator.clearSharedRoutes();
        String[] names={null,null};int[] materials={-1,-1},searchBefore={0,0},hitsBefore={0,0},crossed={-1,-1};
        int[] publishedAt={-1},closedSide={-1},changedAt={-1};
        boolean[] configured={false,false},arrived={false,false};RouteDriver[] driver={null};
        LeaderPanelGameTests.run(ctx,"gt_shared_bad",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try{
                if(driver[0]!=null&&driver[0].failure!=null)throw new IllegalStateException("blocked shared-route END driver failed",driver[0].failure);
                ctx.assertTrue(tick<1400,"blocked-route follower did not finish its real independent detour");
                if(names[0]==null){
                    if(tick<3)return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual leading army bot");
                    names[0]=BotSpawning.lastSpawned;
                    driver[0]=new RouteDriver(server,leader.getUUID(),names,configured,arrived,destination);activeDriver=driver[0];return false;
                }
                var leading=NullArmy.units().get(names[0]);
                var first=leading==null?null:server.getPlayerList().getPlayer(leading.id);
                if(configured[0])ctx.assertTrue(first!=null,"leading bot must stay online after naturally finishing its route");
                if(first==null||first.tickCount<3||!first.onGround()&&!configured[0])return false;
                for(int i=0;i<names.length;i++){
                    if(names[i]==null)continue;
                    var unit=NullArmy.units().get(names[i]);var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(configured[i])ctx.assertTrue(body!=null,"configured bot must stay registered and online");
                    if(body==null||body.tickCount<3||!body.onGround()&&!configured[i])continue;
                    if(!configured[i]){
                        ctx.assertTrue(unit.spec.placement().troop()&&TroopFixture.of(unit)==TroopFixture.SOLDIER&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                                &&leader.getUUID().equals(unit.owner)&&LeaderArmy.nul().squadOf(names[i])==4,"actual bots must belong to the same army and squad");
                        ctx.assertTrue(body.position().distanceToSqr(start)<.01&&unit.nav().pathKind().equals("-"),"fresh follower must request its first route from the exact published origin");
                        if(i==1)ctx.assertTrue(publishedAt[0]>=0&&server.getTickCount()-publishedAt[0]<180,"the old hint must still be live when the fresh follower first requests navigation");
                        unit.nav().gait(null);body.setInvulnerable(false);
                        materials[i]=io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body);searchBefore[i]=unit.nav().trig[0];hitsBefore[i]=unit.nav().sharedHits();configured[i]=true;
                    }
                    ctx.assertTrue(body.isAlive()&&body.level()==ctx.getLevel()&&body.getY()>=start.y-.1,"the independent detour must not fall or change dimension");
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body)==materials[i],"neither walking route may consume construction material");
                    Vec3 relative=ctx.relativeVec(body.position());
                    if(relative.x>=27&&relative.x<28){
                        ctx.assertTrue(relative.z<28||relative.z>=33,"the real bot must walk around the original four-high wall");
                        crossed[i]=relative.z<28?0:1;
                        if(i==1)ctx.assertTrue(closedSide[0]>=0&&crossed[1]!=closedSide[0],"follower must physically cross the opposite open side, not the blocked saved route");
                    }
                    if(!arrived[i])arrived[i]=Math.hypot(body.getX()-destination.x,body.getZ()-destination.z)<1&&Math.abs(body.getY()-destination.y)<.1;
                    if(i==1)ctx.assertTrue(unit.nav().sharedHits()==hitsBefore[i],"host must never adopt the invalid published suffix before or after replanning");
                }
                if(publishedAt[0]<0&&leading.nav().trig[18]>0){
                    publishedAt[0]=server.getTickCount();
                    ctx.assertTrue(leading.nav().trig[0]>searchBefore[0],"leading bot must complete its own actual A* search before publishing");
                }
                if(names[1]==null&&arrived[0]){
                    ctx.assertTrue(publishedAt[0]>=0&&crossed[0]>=0&&leading.nav().trig[18]==1,"one natural complete route must remain published from the original start, without a replacement hint");
                    ctx.assertTrue(server.getTickCount()-publishedAt[0]<170,"leading bot must finish while the original hint has enough TTL for the later requester");
                    closedSide[0]=crossed[0];int low=closedSide[0]==0?24:33,high=closedSide[0]==0?27:36;
                    BlockPos oldPass=ctx.absolutePos(new BlockPos(27,9,closedSide[0]==0?27:33));
                    var warm=new McBlockGrid(first,pos->false,false);int before=cell(warm,oldPass);
                    ctx.assertTrue(Cell.has(before,Cell.OPEN),"the actually used side must initially be open");
                    for(int z=low;z<=high;z++)for(int y=9;y<=12;y++)silentSet(ctx.getLevel(),ctx.absolutePos(new BlockPos(27,y,z)),Blocks.STONE.defaultBlockState()); // P4：通知过的改块会让缓存即时失效，用未通知写入保留"同 tick 分类仍旧"的场景
                    changedAt[0]=server.getTickCount();
                    ctx.assertTrue(ctx.getLevel().getBlockState(oldPass).is(Blocks.STONE)&&cell(warm,oldPass)==before,"real obstruction must exist while the ordinary same-tick classification is still stale");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual later same-army bot after closing the old route");
                    names[1]=BotSpawning.lastSpawned;return false;
                }
                if(names[1]!=null)ctx.assertTrue(leading.nav().trig[18]==1,"arrived leading bot must not replace the invalidated original hint");
                var following=names[1]==null?null:NullArmy.units().get(names[1]);
                if(tick%100==0)SoldierGameTests.log("AC-SHARED-BLOCKED t=%d first=%s published=%d changed=%d closed=%d firstCross=%d followerCross=%d followerSearches=%s hits=%s arrived=%s/%s",
                        tick,ctx.relativeVec(first.position()),publishedAt[0],changedAt[0],closedSide[0],crossed[0],crossed[1],
                        following==null?"-":following.nav().trig[0]-searchBefore[1],following==null?"-":following.nav().sharedHits()-hitsBefore[1],arrived[0],arrived[1]);
                if(!arrived[0]||!arrived[1]||following==null)return false;
                int hits=following.nav().sharedHits()-hitsBefore[1],searches=following.nav().trig[0]-searchBefore[1];
                ctx.assertTrue(hits==0&&searches>0&&following.nav().trig[18]>0&&crossed[1]>=0&&crossed[1]!=closedSide[0],"fresh host must reject the invalid hint, resolve its own complete A* and physically take the surviving route");
                int low=closedSide[0]==0?24:28,high=closedSide[0]==0?32:36;
                for(int z=low;z<=high;z++)for(int y=9;y<=12;y++)ctx.assertTrue(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(27,y,z))).is(Blocks.STONE),"old and newly closed wall sections must not be mined");
                SoldierGameTests.log("AC-SHARED-BLOCKED pass originalPublished=1 firstArrived=true followerArrived=true closed=%d followerCross=%d followerHits=%d ownInitialSearches=%d ownCompleteResolutions=%d materialsUsed=0",
                        closedSide[0],crossed[1],hits,searches,following.nav().trig[18]);
                if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();return true;
            }catch(RuntimeException failure){if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();throw failure;}
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_shared_route_partial",structure="fakesoldiers-gametest:arena_escape",maxTicks=1500)
    public void armyBotBorrowsAFarTaskSegmentThenReallyContinuesToTheSameGoal(GameTestHelper ctx) {
        registerRouteDriver();
        ctx.assertTrue(activeDriver==null,"shared-route movement fixtures must not overlap");
        SoldierGameTests.reset(ctx,11030331L);
        Vec3 start=ctx.absoluteVec(new Vec3(22.5,9,30.5)),destination=ctx.absoluteVec(new Vec3(138.5,9,30.5));
        for(int x=18;x<=146;x++)for(int z=20;z<=40;z++){
            ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
            for(int y=9;y<=13;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)ctx.setBlock(new BlockPos(27,y,z),Blocks.STONE);
        McBlockGrid.clear();Navigator.clearSharedRoutes();
        String[] names={null,null};
        boolean[] configured={false,false},arrived={false,false},borrowedPartial={false};
        int[] materials={-1,-1},searchBefore={0,0},hitsBefore={0,0},partialBefore={0,0},publishedAt={-1};
        Vec3[] joinedAt={null},borrowedEnd={null};
        RouteDriver[] driver={null};
        LeaderPanelGameTests.run(ctx,"gt_shared_partial",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try{
                if(driver[0]!=null&&driver[0].failure!=null)throw new IllegalStateException("partial-route END driver failed",driver[0].failure);
                ctx.assertTrue(tick<1400,"far shared segment must physically reach the final goal within the original driver lifetime");
                if(names[0]==null){
                    if(tick<3)return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual leading generic soldier");
                    names[0]=BotSpawning.lastSpawned;
                    driver[0]=new RouteDriver(server,leader.getUUID(),names,configured,arrived,destination);activeDriver=driver[0];return false;
                }
                var leading=NullArmy.units().get(names[0]);
                var first=leading==null?null:server.getPlayerList().getPlayer(leading.id);
                for(int i=0;i<names.length;i++){
                    if(names[i]==null)continue;
                    var unit=NullArmy.units().get(names[i]);var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(configured[i])ctx.assertTrue(body!=null&&body.isAlive(),"both actual lives must survive and remain online");
                    if(body==null||body.tickCount<3||!configured[i]&&!body.onGround())continue;
                    if(!configured[i]){
                        ctx.assertTrue(unit.spec.placement().troop()&&TroopFixture.of(unit)==TroopFixture.SOLDIER&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                                &&leader.getUUID().equals(unit.owner)&&LeaderArmy.nul().squadOf(names[i])==4,"same actual army and explicit test cohort");
                        ctx.assertTrue(body.position().distanceToSqr(start)<.01,"request from actual exact saved origin, without moving an existing bot");
                        // This is a same-profile capability test, not a claim that differing formation goals/habits can all borrow.
                        unit.nav().gait(null).build(Moves.Style.NONE,.6,1);
                        body.setInvulnerable(false);materials[i]=io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body);
                        searchBefore[i]=unit.nav().trig[0];hitsBefore[i]=unit.nav().sharedHits();partialBefore[i]=unit.nav().trig[19];configured[i]=true;
                    }
                    ctx.assertTrue(body.level()==ctx.getLevel()&&body.getY()>=start.y-.1,"real segment walk must not fall below the floor or leave the world");
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body)==materials[i],"partial hints must not mine or consume construction material");
                    if(i==1&&!borrowedPartial[0]&&unit.nav().sharedHits()>hitsBefore[i]){
                        ctx.assertTrue(unit.nav().trig[0]==searchBefore[i]&&unit.nav().pathKind().equals("partial"),"first request must actually adopt an incomplete segment without launching its own initial A*");
                        ctx.assertTrue(body.position().distanceToSqr(destination)>40*40,"segment adoption must not pretend to have reached the far goal");
                        borrowedPartial[0]=true;joinedAt[0]=body.position();
                        var adopted=BrainProbe.of(unit).legacy("nav().follow",io.github.noncontextual.playerecho.brain.control.nav.PathFollow.class).path();
                        ctx.assertTrue(adopted!=null&&!adopted.complete()&&adopted.size()<=64,"observe the actual bounded incomplete segment");
                        var end=adopted.last();borrowedEnd[0]=new Vec3(end.x()+.5,end.y(),end.z()+.5);
                        SoldierGameTests.log("AC-SHARED-PARTIAL adopted t=%d path=%s task=%s ownInitialSearches=0 seed=11030331",tick,unit.nav().pathKind(),unit.nav().goalDebug());
                    }
                    if(!arrived[i])arrived[i]=Math.hypot(body.getX()-destination.x,body.getZ()-destination.z)<1&&Math.abs(body.getY()-destination.y)<.1;
                }
                if(!configured[0])return false;
                if(publishedAt[0]<0&&leading.nav().trig[19]>partialBefore[0]){
                    ctx.assertTrue(leading.nav().trig[0]>searchBefore[0],"leading bot must genuinely search and resolve a partial far-task route");
                    publishedAt[0]=server.getTickCount();
                }
                if(names[1]==null&&publishedAt[0]>=0&&first.position().distanceToSqr(start)>4){
                    ctx.assertTrue(server.getTickCount()-publishedAt[0]<180,"fresh later life must request the still-live saved segment");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual later soldier after origin is naturally clear");
                    names[1]=BotSpawning.lastSpawned;return false;
                }
                var following=names[1]==null?null:NullArmy.units().get(names[1]);
                if(tick%100==0)SoldierGameTests.log("AC-SHARED-PARTIAL t=%d first=%s firstPartial=%d second=%s hits=%s ownSearches=%s partialAdopted=%s arrived=%s/%s",
                        tick,ctx.relativeVec(first.position()),leading.nav().trig[19]-partialBefore[0],
                        following==null?"not spawned":ctx.relativeVec(server.getPlayerList().getPlayer(following.id).position()),
                        following==null?"-":following.nav().sharedHits()-hitsBefore[1],following==null?"-":following.nav().trig[0]-searchBefore[1],borrowedPartial[0],arrived[0],arrived[1]);
                if(!arrived[0]||!arrived[1]||following==null)return false;
                ctx.assertTrue(borrowedPartial[0]&&joinedAt[0]!=null,"actual shared partial route must be observed before final arrival");
                ctx.assertTrue(borrowedEnd[0]!=null&&server.getPlayerList().getPlayer(following.id).position().distanceTo(borrowedEnd[0])>16,"actual original-goal arrival must be beyond the first shared prefix; direct travel and later safe borrowing remain valid continuations");
                for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)ctx.assertTrue(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(27,y,z))).is(Blocks.STONE),"original wall remains intact");
                SoldierGameTests.log("AC-SHARED-PARTIAL pass seed=11030331 exactOrigin=true sameProfile=true sameGoal=true firstSearches=%d firstPartial=%d borrowerHits=%d borrowerLaterSearches=%d bothActuallyArrived=true materialsUsed=0; offset/profile/formation eligibility and node/performance gain not measured",
                        leading.nav().trig[0]-searchBefore[0],leading.nav().trig[19]-partialBefore[0],following.nav().sharedHits()-hitsBefore[1],following.nav().trig[0]-searchBefore[1]);
                if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();return true;
            }catch(RuntimeException failure){if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();throw failure;}
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_shared_corridor",structure="fakesoldiers-gametest:arena_escape",maxTicks=1500)
    public void differentProfilesAndNearbyGoalsBorrowGeometryThenReachTheirOwnFinalGoals(GameTestHelper ctx) {
        registerRouteDriver();
        ctx.assertTrue(activeDriver==null,"shared-route movement fixtures must not overlap");
        SoldierGameTests.reset(ctx,11030341L);
        Vec3 start=ctx.absoluteVec(new Vec3(22.5,9,30.5)),destination=ctx.absoluteVec(new Vec3(138.5,9,30.5));
        Vec3[] destinations={destination,destination.add(0,0,2)};
        for(int x=18;x<=146;x++)for(int z=20;z<=40;z++){
            ctx.setBlock(new BlockPos(x,8,z),Blocks.STONE);
            for(int y=9;y<=13;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)ctx.setBlock(new BlockPos(27,y,z),Blocks.STONE);
        McBlockGrid.clear();Navigator.clearSharedRoutes();
        String[] names={null,null};
        boolean[] configured={false,false},arrived={false,false},borrowedPartial={false};
        int[] materials={-1,-1},searchBefore={0,0},hitsBefore={0,0},partialBefore={0,0},publishedAt={-1};
        Vec3[] joinedAt={null},borrowedEnd={null};
        RouteDriver[] driver={null};
        LeaderPanelGameTests.run(ctx,"gt_shared_corridor",(leader,tick)->{
            var server=ctx.getLevel().getServer();
            try{
                if(driver[0]!=null&&driver[0].failure!=null)throw new IllegalStateException("partial-route END driver failed",driver[0].failure);
                ctx.assertTrue(tick<1400,"far shared segment must physically reach the final goal within the original driver lifetime");
                if(names[0]==null){
                    if(tick<3)return false;
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual leading generic soldier");
                    names[0]=BotSpawning.lastSpawned;
                    driver[0]=new RouteDriver(server,leader.getUUID(),names,configured,arrived,destination);driver[0].destinations=destinations;activeDriver=driver[0];return false;
                }
                var leading=NullArmy.units().get(names[0]);
                var first=leading==null?null:server.getPlayerList().getPlayer(leading.id);
                for(int i=0;i<names.length;i++){
                    if(names[i]==null)continue;
                    var unit=NullArmy.units().get(names[i]);var body=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(configured[i])ctx.assertTrue(body!=null&&body.isAlive(),"both actual lives must survive and remain online");
                    if(body==null||body.tickCount<3||!configured[i]&&!body.onGround())continue;
                    if(!configured[i]){
                        ctx.assertTrue(unit.spec.placement().troop()&&TroopFixture.of(unit)==TroopFixture.SOLDIER&&BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                                &&leader.getUUID().equals(unit.owner)&&LeaderArmy.nul().squadOf(names[i])==4,"same actual army and explicit test cohort");
                        ctx.assertTrue(body.position().distanceToSqr(start)<.01,"request from actual exact saved origin, without moving an existing bot");
                        // Different stable route noise and final goals must miss the strict partial-profile cache.
                        unit.nav().gait(null).build(new Moves.Style(.8+i*.2,1,1,.3,.25,123+i),.6,1);
                        body.setInvulnerable(false);materials[i]=io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body);
                        searchBefore[i]=unit.nav().trig[0];hitsBefore[i]=unit.nav().sharedHits();partialBefore[i]=unit.nav().trig[19];configured[i]=true;
                    }
                    ctx.assertTrue(body.level()==ctx.getLevel()&&body.getY()>=start.y-.1,"real segment walk must not fall below the floor or leave the world");
                    ctx.assertTrue(io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(body)==materials[i],"partial hints must not mine or consume construction material");
                    if(i==1&&!borrowedPartial[0]&&unit.nav().corridorHits()>0){
                        ctx.assertTrue(unit.nav().trig[0]==searchBefore[i]&&unit.nav().pathKind().equals("partial"),"first request must actually adopt an incomplete segment without launching its own initial A*");
                        ctx.assertTrue(body.position().distanceToSqr(destinations[i])>40*40,"segment adoption must not pretend to have reached the far goal");
                        borrowedPartial[0]=true;joinedAt[0]=body.position();
                        var adopted=BrainProbe.of(unit).legacy("nav().follow",io.github.noncontextual.playerecho.brain.control.nav.PathFollow.class).path();
                        ctx.assertTrue(adopted!=null&&!adopted.complete()&&adopted.size()<=64,"observe the actual bounded incomplete segment");
                        var end=adopted.last();borrowedEnd[0]=new Vec3(end.x()+.5,end.y(),end.z()+.5);
                        SoldierGameTests.log("AC-SHARED-CORRIDOR adopted t=%d path=%s task=%s ownInitialSearches=0 seed=11030341",tick,unit.nav().pathKind(),unit.nav().goalDebug());
                    }
                    if(!arrived[i])arrived[i]=Math.hypot(body.getX()-destinations[i].x,body.getZ()-destinations[i].z)<1&&Math.abs(body.getY()-destinations[i].y)<.1;
                }
                if(!configured[0])return false;
                if(publishedAt[0]<0&&leading.nav().trig[19]>partialBefore[0]){
                    ctx.assertTrue(leading.nav().trig[0]>searchBefore[0],"leading bot must genuinely search and resolve a partial far-task route");
                    publishedAt[0]=server.getTickCount();
                }
                if(names[1]==null&&publishedAt[0]>=0&&first.position().distanceToSqr(start)>4){
                    ctx.assertTrue(server.getTickCount()-publishedAt[0]<180,"fresh later life must request the still-live saved segment");
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),start,0,
                            TroopFixture.SOLDIER,leader.getUUID(),true,4),"spawn actual later soldier after origin is naturally clear");
                    names[1]=BotSpawning.lastSpawned;return false;
                }
                var following=names[1]==null?null:NullArmy.units().get(names[1]);
                if(tick%100==0)SoldierGameTests.log("AC-SHARED-CORRIDOR t=%d first=%s firstPartial=%d second=%s hits=%s ownSearches=%s partialAdopted=%s arrived=%s/%s",
                        tick,ctx.relativeVec(first.position()),leading.nav().trig[19]-partialBefore[0],
                        following==null?"not spawned":ctx.relativeVec(server.getPlayerList().getPlayer(following.id).position()),
                        following==null?"-":following.nav().sharedHits()-hitsBefore[1],following==null?"-":following.nav().trig[0]-searchBefore[1],borrowedPartial[0],arrived[0],arrived[1]);
                if(!arrived[0]||!arrived[1]||following==null)return false;
                ctx.assertTrue(following.nav().corridorHits()>0,"cross-profile corridor API must actually be used");
                ctx.assertTrue(borrowedPartial[0]&&joinedAt[0]!=null,"actual shared partial route must be observed before final arrival");
                ctx.assertTrue(borrowedEnd[0]!=null&&server.getPlayerList().getPlayer(following.id).position().distanceTo(borrowedEnd[0])>16,"actual original-goal arrival must be beyond the first shared prefix; direct travel and later safe borrowing remain valid continuations");
                for(int z=25;z<=35;z++)for(int y=9;y<=12;y++)ctx.assertTrue(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(27,y,z))).is(Blocks.STONE),"original wall remains intact");
                SoldierGameTests.log("AC-SHARED-CORRIDOR pass seed=11030341 exactOrigin=true sameProfile=false sameGoal=false goalOffset=2 firstSearches=%d firstPartial=%d borrowerHits=%d borrowerLaterSearches=%d bothActuallyArrived=true materialsUsed=0; entryOffset and large-cohort CPU gain not measured",
                        leading.nav().trig[0]-searchBefore[0],leading.nav().trig[19]-partialBefore[0],following.nav().sharedHits()-hitsBefore[1],following.nav().trig[0]-searchBefore[1]);
                if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();return true;
            }catch(RuntimeException failure){if(activeDriver==driver[0])activeDriver=null;Navigator.clearSharedRoutes();throw failure;}
        });
    }
    @GameTest(environment="fakesoldiers-gametest:ac_shared_corridor_inflight",structure="fakesoldiers-gametest:arena_escape",maxTicks=2000)
    public void runningPrivateSearchAdoptsNewPublishedRouteAndKeepsItsTask(GameTestHelper ctx){
        NavigationLoadGameTests.runFarInFlightAdoption20(ctx);
    }
}
