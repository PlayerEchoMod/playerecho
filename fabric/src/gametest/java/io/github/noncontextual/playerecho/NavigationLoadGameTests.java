package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.world.MsptGuard;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** Server-only load observation, not an FPS test or a performance acceptance threshold. */
public class NavigationLoadGameTests {
    private static final int COUNT=20, SAMPLE_TICKS=500;
    private static boolean hooks;
    private static Measurement active;

    private static Map<String,long[]> profileCopy() {
        var copy=new HashMap<String,long[]>();
        Prof.PROF.forEach((key,value)->copy.put(key,value.clone()));
        return copy;
    }

    private static final class Measurement {
        final MinecraftServer server;
        final Runnable release;
        final boolean oldProfile=Prof.profile;
        final Map<String,long[]> oldData=profileCopy();
        final long[] samples;
        long cpuStarted,cpuNanos;
        final SharedNavigationProbe.Work work=new SharedNavigationProbe.Work();
        Map<String,long[]> hotspots=Map.of();
        long started;
        int count, guardedTicks;
        boolean released, changedProfile, complete;
        RuntimeException failure;
        Measurement(MinecraftServer server,Runnable release) {this(server,release,SAMPLE_TICKS);}
        Measurement(MinecraftServer server,Runnable release,int ticks) {this.server=server;this.release=release;samples=new long[ticks];}
    }

    private static void stop(Measurement measurement,boolean complete) {
        if(measurement==null)return;
        if(active==measurement)active=null;
        measurement.complete=complete;
        if(SharedNavigationProbe.active==measurement.work)SharedNavigationProbe.active=null;
        if(measurement.changedProfile) {
            measurement.hotspots=profileCopy();
            Prof.profile=measurement.oldProfile;
            Prof.PROF.clear();
            measurement.oldData.forEach((key,value)->Prof.PROF.put(key,value.clone()));
            measurement.changedProfile=false;
        }
    }

    private static void hooks() {
        if(hooks)return;
        hooks=true;
        ServerTickEvents.START_SERVER_TICK.register(server->{
            var m=active;
            if(m==null || m.server!=server)return;
            try {
                m.started=System.nanoTime();
                m.cpuStarted=SharedNavigationProbe.cpuTime();
                m.work.tickSpent=0;
                SharedNavigationProbe.active=m.work;
                if(!m.released) {
                    Prof.PROF.clear();Prof.profile=true;m.changedProfile=true;
                    // Release in START, after the timer starts: the first search spike is sampled.
                    m.release.run();m.released=true;
                }
            } catch(RuntimeException failure) {m.failure=failure;stop(m,false);}
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var m=active;
            if(m==null || m.server!=server || !m.released || m.started==0)return;
            try {
                long cpu=SharedNavigationProbe.cpuTime();
                if(cpu>=0&&m.cpuStarted>=0&&m.cpuNanos>=0)m.cpuNanos+=cpu-m.cpuStarted;
                else m.cpuNanos=-1;
                m.work.maxTickSpent=Math.max(m.work.maxTickSpent,m.work.tickSpent);
                SharedNavigationProbe.checkValidationTick(m.work);
                if(m.work.tickSpent>io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav.nodesPerTick())
                    throw new IllegalStateException("actual navigation expanded more than the original per-tick node budget");
                m.samples[m.count++]=System.nanoTime()-m.started;
                SharedNavigationProbe.active=null;
                m.started=0;
                if(MsptGuard.throttled())m.guardedTicks++;
                if(m.count==m.samples.length)stop(m,true);
            } catch(RuntimeException failure) {m.failure=failure;stop(m,false);}
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{
            if(active!=null && active.server==server)stop(active,false);
        });
    }

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_walk20",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void normalBrainWalkingLoad20(GameTestHelper ctx) {run(ctx,Scene.WALK,COUNT);}

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_build20",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void normalBrainConstructionLoad20(GameTestHelper ctx) {run(ctx,Scene.BUILD,COUNT);}

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_build50",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void normalBrainConstructionLoad50(GameTestHelper ctx) {run(ctx,Scene.BUILD,50);}

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_shapes20",structure="fakesoldiers-gametest:arena_open",maxTicks=1200)
    public void normalBrainPartialSupportLoad20(GameTestHelper ctx) {run(ctx,Scene.SHAPES,COUNT);}

    private static final class Progress {
        final Vec3 initial;
        double bestGroundDistance;
        int minimumBlocks,firstMove=-1,lastGoal,lastCombined,longestGoalGap,longestCombinedGap;
        int goalRecords,confirmedBuildEvents,unconfirmedDropEvents;
        boolean wasOutstanding=true;
        Progress(Vec3 initial,Vec3 goal,int blocks) {
            this.initial=initial;bestGroundDistance=initial.distanceTo(goal);minimumBlocks=blocks;
        }
        void observe(GameTestHelper ctx,ServerPlayer player,Vec3 goal,int sample,boolean inGoal,
                     boolean build,boolean mixed,boolean preserveMaterials,Set<Block> materials,Set<Long> seenBlocks) {
            if(firstMove<0 && Math.hypot(player.getX()-initial.x,player.getZ()-initial.z)>=.25)firstMove=sample;
            boolean goalProgress=false,constructionProgress=false;
            double distance=player.position().distanceTo(goal);
            if(player.onGround() && distance<=bestGroundDistance-.25) {
                bestGroundDistance=distance;goalRecords++;goalProgress=true;
            }
            int blocks=io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player);
            if(preserveMaterials)ctx.assertTrue(blocks==minimumBlocks,"far walking observation must retain each actor's original construction materials");
            if(blocks<minimumBlocks) {
                minimumBlocks=blocks;
                if(build && observeNearbyNewBlocks(ctx,player,materials,seenBlocks,build,mixed)>0) {
                    confirmedBuildEvents++;constructionProgress=true;
                } else unconfirmedDropEvents++;
            }
            // Completed-region idle time is excluded; leaving it resumes an outstanding interval.
            if(!inGoal || wasOutstanding) {
                longestGoalGap=Math.max(longestGoalGap,sample-lastGoal);
                longestCombinedGap=Math.max(longestCombinedGap,sample-lastCombined);
            }
            if(goalProgress || inGoal)lastGoal=sample;
            if(goalProgress || constructionProgress || inGoal)lastCombined=sample;
            wasOutstanding=!inGoal;
        }
    }

    private static int observeNearbyNewBlocks(GameTestHelper ctx,ServerPlayer player,Set<Block> materials,
                                              Set<Long> seen,boolean build,boolean mixed) {
        int found=0;
        var feet=player.blockPosition();
        // Only an inventory record-low triggers this bounded 27-cell observation, never a per-tick world scan.
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++) {
            var at=feet.offset(dx,dy,dz);
            if(seen.contains(at.asLong()))continue;
            var state=ctx.getLevel().getBlockState(at);
            if(!materials.contains(state.getBlock()))continue;
            var rel=ctx.relativePos(at);
            int x=rel.getX(),y=rel.getY(),z=rel.getZ();
            if(x<0 || x>=64 || z<0 || z>=64 || y<1 || y>17)continue;
            boolean original=build?x>=40 && x<=58 && z>=23 && z<=41 && y<=8
                    :y<=4 && ((x==28 || x==42) && z>=14 && z<=42 || z==42 && x>=28 && x<=42);
            if(mixed && y==1 && (x>=24 && x<=44 && z>=12 && z<=13 || x>=29 && x<=41 && z>=14 && z<=18))original=true;
            if(!original && seen.add(at.asLong()))found++;
        }
        return found;
    }

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_build20_tail",structure="fakesoldiers-gametest:arena_open",maxTicks=1800)
    public void normalBrainConstructionTailObservation20(GameTestHelper ctx) {run(ctx,Scene.TAIL,COUNT);}

    @GameTest(environment="fakesoldiers-gametest:ac_nav_load_far20",structure="fakesoldiers-gametest:arena_escape",maxTicks=2000)
    public void normalBrainFarFormationLoad20(GameTestHelper ctx) {run(ctx,Scene.FAR,COUNT);}

    static void runFarInFlightAdoption20(GameTestHelper ctx) {
        // BF1127 #59
        io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg.ON=false;
        run(ctx,Scene.IN_FLIGHT,COUNT);
    }

    private enum Scene { WALK, BUILD, SHAPES, TAIL, FAR, IN_FLIGHT }

    private static void run(GameTestHelper ctx,Scene scene,int count) {
        boolean traceTail=scene==Scene.TAIL, build=traceTail||scene==Scene.BUILD, mixed=scene==Scene.SHAPES;
        boolean requireInFlight=scene==Scene.IN_FLIGHT, far=requireInFlight||scene==Scene.FAR;
        hooks();
        int sampleTicks=far?1200:SAMPLE_TICKS;
        ctx.assertTrue(active==null,"load fixtures must run separately so their server samples do not overlap");
        long seed=far?11030371L:11030320L+(build?1:0)+(mixed?2:0);
        SoldierGameTests.reset(ctx,seed);
        if(far) {
            var box=ctx.getRelativeBounds();
            ctx.assertTrue(box.minX<=8&&box.maxX>150&&box.minY<=0&&box.maxY>18&&box.minZ<=0&&box.maxZ>102,
                    "far scene floor, barriers, spawn cohort, original owner goal and near-owner formation region must fit the declared fixture box");
        } else SoldierGameTests.arena(ctx,18);
        NullArmy.formation=Formation.FREE;
        LeaderArmy.nul().terrain=build;
        LeaderArmy.nul().idlefill=false;
        if(build) {
            for(int x=40;x<=58;x++)for(int z=23;z<=41;z++)for(int y=1;y<=8;y++)
                ctx.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        } else {
            for(int y=1;y<=4;y++) {
                for(int z=14;z<=42;z++) {
                    ctx.setBlock(new BlockPos(28,y,z),Blocks.STONE);
                    ctx.setBlock(new BlockPos(42,y,z),Blocks.STONE);
                }
                for(int x=28;x<=42;x++)ctx.setBlock(new BlockPos(x,y,42),Blocks.STONE);
            }
        }
        if(far) {
            // Same real Brain/formation/noise; only extend the physical scene and stationary owner's destination.
            for(int x=8;x<=150;x++)for(int z=0;z<=56;z++) {
                ctx.setBlock(new BlockPos(x,0,z),Blocks.STONE);
                for(int y=1;y<=5;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
            }
            for(int y=1;y<=4;y++)for(int z=14;z<=42;z++)ctx.setBlock(new BlockPos(28,y,z),Blocks.STONE);
        }
        if(mixed) {
            // Cover the U opening and extend into its interior: a single running jump cannot skip every slab support.
            for(int x=24;x<=44;x++)for(int z=12;z<=13;z++)ctx.setBlock(new BlockPos(x,1,z),Blocks.STONE_SLAB);
            for(int x=29;x<=41;x++)for(int z=14;z<=18;z++)ctx.setBlock(new BlockPos(x,1,z),Blocks.STONE_SLAB);
        }
        io.github.noncontextual.playerecho.brain.mech.McBlockGrid.clear();Navigator.clearSharedRoutes();
        String name=(far?"gt_far20":build?"gt_load_build20":mixed?"gt_load_shapes20":"gt_load_walk20").replace("20",Integer.toString(count));
        String tag=(far?"FAR20":build?"BUILD20":mixed?"SHAPES20":"WALK20").replace("20",Integer.toString(count));
        Vec3 master=far?new Vec3(138.5,1,32.5):build?new Vec3(49.5,9,32.5):new Vec3(35.5,1,32.5);
        CritFixGameTests.spawn(ctx,name,master,0);
        var server=ctx.getLevel().getServer();
        var names=new ArrayList<String>();
        var initialBlocks=new HashMap<String,Integer>();
        var initialSearches=new HashMap<String,Integer>();
        var initialResolves=new HashMap<String,Integer>();
        var initialPositions=new HashMap<String,Vec3>();
        var progress=new HashMap<String,Progress>();
        var seenProgressBlocks=new HashSet<Long>();
        Vec3 observerGoal=ctx.absoluteVec(master);
        int[] checkpoints=far?new int[]{100,250,500,800,1200}:new int[]{100,250,500};
        boolean[] reportedCheckpoint=new boolean[checkpoints.length];
        int[] curveSample=new int[checkpoints.length],curveNow=new int[checkpoints.length],curveEver=new int[checkpoints.length];
        var maxDisplacement=new HashMap<String,Double>();
        var slabSupported=new HashSet<String>();
        var materialTypes=new HashSet<Block>();
        var arrived=new HashSet<String>();
        var atCurrentOrderEver=new HashSet<String>();
        int[] curveOrderNow=new int[checkpoints.length],curveOrderEver=new int[checkpoints.length];
        Measurement[] measurement={null};
        boolean[] spawned={false},finished={false};
        TailTrace[] tail={null};
        int[] combatTicks={0};
        ctx.failIfEver(()->{
            if(finished[0])return;
            try {
                var owner=server.getPlayerList().getPlayerByName(name);
                if(owner==null) {
                    ctx.assertTrue(!spawned[0],"load master must remain present without artificial repositioning");
                    return;
                }
                if(!spawned[0]) {
                    if(owner.tickCount<3)return;
                    for(int i=0;i<count;i++) {
                        // 途中接入要求脚下恰好是队友路线的一格。沿墙排两列，其他负载场景沿用原方阵。
                        Vec3 at=ctx.absoluteVec(requireInFlight
                                ?new Vec3(24.5+2*(i/10),1,24.5+1.8*(i%10))
                                :new Vec3(16.5+(i%5)*1.8,1,27.5+(i/5)*1.8));
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(),at,0,
                                TroopFixture.SOLDIER,owner.getUUID(),true,4),"generate each normal generic soldier with its usual Kit");
                        names.add(BotSpawning.lastSpawned);
                    }
                    spawned[0]=true;
                    SoldierGameTests.log("AC-NAV-LOAD %s setup seed=%d generated=%d; measuring Fabric START_SERVER_TICK to END_SERVER_TICK, not FPS or rendering",tag,seed,names.size());
                    return;
                }
                var bodies=new ArrayList<ServerPlayer>();
                boolean ready=names.size()==count;
                for(String actor:names) {
                    var unit=NullArmy.units().get(actor);
                    var player=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(measurement[0]==null && player!=null && player.tickCount>=3) {
                        GtStaging.enablePhysics(player);
                        ctx.assertTrue(!player.isSpectator() && unit.command.held(), "load setup needs survival physics with the order still held");
                    }
                    if(player==null || !player.isAlive() || player.isRemoved() || player.tickCount<3 || !player.onGround())ready=false;
                    if(player!=null)bodies.add(player);
                }
                var m=measurement[0];
                if(m==null) {
                    ctx.assertTrue(ctx.getTick()<350,"all "+count+" real soldier entities must finish normal spawn/equipment initialization before measurement");
                    if(!ready)return;
                    ctx.assertTrue(bodies.size()==count,"all "+count+" bodies must exist before releasing the cohort");
                    for(String actor:names) {
                        var unit=NullArmy.units().get(actor);
                        var player=server.getPlayerList().getPlayer(unit.id);
                        ctx.assertTrue(TroopFixture.of(unit)==TroopFixture.SOLDIER && unit.spec.placement().troop() && BrainProbe.of(unit).legacy("command.held()",Boolean.class)
                                && owner.getUUID().equals(unit.owner) && LeaderArmy.nul().squadOf(actor)==4,"fixture must retain real normal generic army soldiers before common release");
                        // 只在验证途中接入时让目标落在同一片区域，避免随机编队终点超过走廊的共享半径。
                        if(requireInFlight)GtFixtures.followRadius(player, 2.0);
                        initialBlocks.put(actor,io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player));
                        initialSearches.put(actor,unit.nav().trig[0]);
                        initialResolves.put(actor,unit.nav().trig[18]);
                        initialPositions.put(actor,player.position());
                        if(far)ctx.assertTrue(player.position().distanceTo(observerGoal)>80,"every real initial owner goal must remain far");
                        if(far)SoldierGameTests.log("AC-NAV-FAR %s setup bot=%s origin=%s originalOwner=%s routeJitter=%.6f blockSaving=%.6f climbBias=%.6f digVsDetour=%.6f gait=%s",tag,actor,ctx.relativeVec(player.position()),master,
                                unit.habits.profile().num("realism.routeJitter",0),unit.habits.profile().num("build.blockSaving",1),unit.habits.profile().num("build.climbBias",1),unit.habits.profile().num("build.digVsDetour",1),unit.habits.profile().str("gait.style","-"));
                        maxDisplacement.put(actor,0.0);
                        progress.put(actor,new Progress(player.position(),observerGoal,initialBlocks.get(actor)));
                        if(build)ctx.assertTrue(initialBlocks.get(actor)>=16,"normal construction Kit must contain sufficient actual placeable materials");
                        for(int slot=0;slot<36;slot++) {
                            var stack=player.getInventory().getItem(slot);
                            if(!stack.isEmpty() && stack.getItem() instanceof BlockItem item && item.getBlock()!=Blocks.AIR)
                                materialTypes.add(item.getBlock());
                        }
                    }
                    measurement[0]=new Measurement(server,()->{
                        for(String actor:names) {
                            var unit=NullArmy.units().get(actor);
                            var player=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                            if(player==null || !player.isAlive() || !BrainProbe.of(unit).legacy("command.held()",Boolean.class))throw new IllegalStateException("cohort changed before common START release: "+actor);
                            player.setInvulnerable(false);
                            unit.command.hold(false);unit.arrive();
                        }
                    },sampleTicks);
                    active=measurement[0];
                    SoldierGameTests.log("AC-NAV-LOAD %s observation definition: sample=completed START->END ticks; firstMove=first horizontal displacement>=0.25 from initial; goal record=grounded 3D distance to fixed master improves all-time best by>=0.25; loops/airborne jumps do not reset records; construction=new inventory block low plus previously unseen real material block in known initial air within one cell, not proof of exact block ownership; legitimate detours/mining may not refresh these conservative records; completed-region idle is excluded from gaps",tag);
                    return;
                }
                if(tail[0]!=null) {
                    if(tail[0].observe(ctx)) {
                        finished[0]=true;
                        CritFixGameTests.kill(ctx,name);
                        SoldierGameTests.finish(ctx);
                    }
                    return;
                }
                if(m.failure!=null)throw new IllegalStateException("server-tick measurement hook failed: "+m.failure,m.failure);
                int alive=0,observedArrived=0,observedOrder=0;
                for(String actor:names) {
                    var unit=NullArmy.units().get(actor);
                    var player=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(player!=null && player.isAlive() && !player.isRemoved() && player.level()==ctx.getLevel()) {
                        alive++;
                        Vec3 initial=initialPositions.get(actor);
                        maxDisplacement.merge(actor,Math.hypot(player.getX()-initial.x,player.getZ()-initial.z),Math::max);
                        if(mixed && touchesSlabTop(ctx,player))slabSupported.add(actor);
                        if(unit.target!=null)combatTicks[0]++;
                        boolean inGoal=arrived(ctx,player,build,far);
                        if(inGoal) {arrived.add(actor);observedArrived++;}
                        if(far&&atCurrentOrder(unit,player)) {observedOrder++;atCurrentOrderEver.add(actor);}
                        progress.get(actor).observe(ctx,player,observerGoal,m.count,inGoal,build,mixed,far,materialTypes,seenProgressBlocks);
                    }
                }
                ctx.assertTrue(alive==count,"all "+count+" real cohort entities must remain present for the load measurement; actual alive="+alive+" samples="+m.count);
                ctx.assertTrue(ctx.getTick()<sampleTicks+550,"load fixture did not finish its fixed complete server-tick intervals");
                for(int i=0;i<checkpoints.length;i++)if(!reportedCheckpoint[i] && m.count>=checkpoints[i]) {
                    reportedCheckpoint[i]=true;
                    curveSample[i]=m.count;curveNow[i]=observedArrived;curveEver[i]=arrived.size();
                    curveOrderNow[i]=observedOrder;curveOrderEver[i]=atCurrentOrderEver.size();
                }
                if(!m.complete)return;
                int searches=0,blockDelta=0,arrivedNow=0,resolves=0,stationary=0;
                int unfinished=0,waiting=0,pendingSearch=0,queued=0,commandWaiting=0,noRoute=0;
                for(String actor:names) {
                    var unit=NullArmy.units().get(actor);
                    var player=server.getPlayerList().getPlayer(unit.id);
                    int opened=unit.nav().trig[0]-initialSearches.get(actor);
                    int used=initialBlocks.get(actor)-io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player);
                    searches+=opened;blockDelta+=used;
                    int complete=unit.nav().trig[18]-initialResolves.get(actor);
                    resolves+=complete;
                    double displacement=maxDisplacement.get(actor);
                    if(displacement<=.25)stationary++;
                    if(arrived(ctx,player,build,far))arrivedNow++;
                    SoldierGameTests.log("AC-NAV-LOAD %s bot=%s initialSearches=%d inventoryBlockDelta=%d pos=%s",tag,actor,opened,used,ctx.relativeVec(player.position()));
                    if(far)SoldierGameTests.log("AC-NAV-FAR %s bot=%s originalOwner=%s actualOrder=%s actualNavGoal=%s sharedHits=%d",tag,actor,master,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),unit.nav().goalDebug(),unit.nav().sharedHits());
                    SoldierGameTests.log("AC-NAV-LOAD %s progress bot=%s completeResolves=%d initialPos=%s maxHorizontalDisplacement=%.4f groundedSlabSupport=%s",
                            tag,actor,complete,ctx.relativeVec(initialPositions.get(actor)),displacement,slabSupported.contains(actor));
                    boolean outstanding=!arrived(ctx,player,build,far);
                    String path=unit.nav().pathKind();
                    boolean queue=unit.nav().queued(server.getTickCount());
                    var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                    boolean commandWait=BrainProbe.of(unit).legacy("command.starting()",Boolean.class) || BrainProbe.of(unit).legacy("command.returnTries.cantReturn()",Boolean.class) || order==null || !order.move();
                    if(outstanding) {
                        unfinished++;
                        if(path.equals("searching"))pendingSearch++;
                        if(queue)queued++;
                        if(commandWait)commandWaiting++;
                        if(path.equals("-"))noRoute++;
                        if(path.equals("searching") || path.equals("-") || queue || commandWait)waiting++;
                    }
                    var observed=progress.get(actor);
                    SoldierGameTests.log("AC-NAV-LOAD %s timing bot=%s firstMoveSample=%d longestNoGroundGoalRecordTicks=%d longestNoGoalOrConfirmedBuildTicks=%d unfinishedTailTicks=%d goalRecords=%d confirmedBuildObservations=%d unconfirmedMaterialDropEvents=%d outstanding=%s path=%s queued=%s commandWait=%s",
                            tag,actor,observed.firstMove,observed.longestGoalGap,observed.longestCombinedGap,
                            outstanding?m.count-observed.lastCombined:0,observed.goalRecords,observed.confirmedBuildEvents,observed.unconfirmedDropEvents,outstanding,path,queue,commandWait);
                }
                int placed=placedBlocks(ctx,materialTypes,build);
                ctx.assertTrue(m.work.spent>=m.work.privateExpanded,"private PathSearch expansions must all be budget-accounted during this cohort observation");
                SharedNavigationProbe.report(tag,m.work,m.cpuNanos);
                SharedNavigationProbe.checkValidationWindow(m.work);
                if(far) {
                    ctx.assertTrue(m.work.farQueries>0&&m.work.distinctSeeds>1,"far cohort must issue actual >80-block production queries with differing original noise seeds");
                    for(int i=0;i<checkpoints.length;i++)if(reportedCheckpoint[i])SoldierGameTests.log("AC-NAV-FAR %s orderCurve checkpoint=%d observedSample=%d withinOneBlockCurrentOrderNow=%d withinOneBlockCurrentOrderEver=%d; current normal-Brain order can change, owner-region curve is separate",tag,checkpoints[i],curveSample[i],curveOrderNow[i],curveOrderEver[i]);
                    for(int z=14;z<=42;z++)for(int y=1;y<=4;y++)
                        ctx.assertTrue(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(28,y,z))).is(Blocks.STONE),"far fixture's original barriers must remain intact");
                }
                if(requireInFlight){
                    ctx.assertTrue(m.work.publications.predictionDisagreements==0,"publication metadata diagnostic must agree with real cache results");
                    ctx.assertTrue(m.work.publications.opportunityProgressAdoptions>0,"must observe a real Navigator adoption after the original private search already expanded nodes");
                    ctx.assertTrue(m.work.publications.opportunityInvariantViolations==0,"adoption must keep the original goal and progress clocks, with no active follow path cancelled");
                    ctx.assertTrue(arrived.size()==count&&atCurrentOrderEver.size()==count,"all real actors must physically reach the original owner region and their normal current order destinations");
                }
                report(tag,m,names.size(),alive,arrivedNow,arrived.size(),searches,blockDelta,placed,combatTicks[0]);
                SoldierGameTests.log("AC-NAV-LOAD %s progressSummary completeResolves=%d stationaryWithinQuarterBlock=%d groundedSlabActors=%d; displacement is descriptive, not an acceptance threshold",
                        tag,resolves,stationary,slabSupported.size());
                SoldierGameTests.log("AC-NAV-LOAD %s finalBacklog unfinishedRegion=%d neverArrived=%d waitingDistinct=%d pendingSearch=%d queued=%d commandWait=%d noRoute=%d; waiting categories overlap and are descriptive, not failure thresholds",
                        tag,unfinished,count-arrived.size(),waiting,pendingSearch,queued,commandWaiting,noRoute);
                // Emit recorded checkpoints after sampling, so intermediate logging does not inflate measured ticks.
                for(int i=0;i<checkpoints.length;i++)if(reportedCheckpoint[i])
                    SoldierGameTests.log("AC-NAV-LOAD %s arrivalCurve checkpoint=%d observedSample=%d arrivedNow=%d arrivedEver=%d unfinishedNow=%d neverArrived=%d",
                            tag,checkpoints[i],curveSample[i],curveNow[i],curveEver[i],count-curveNow[i],count-curveEver[i]);
                ctx.assertTrue(m.count==sampleTicks && searches>0,"load setup must include actual normal-Brain navigation searches during the complete fixed horizon");
                ctx.assertTrue(combatTicks[0]==0,"navigation-only load fixture must not include actual combat targets");
                if(mixed)ctx.assertTrue(!slabSupported.isEmpty(),"partial-support load must include at least one real grounded bot physically supported by a half slab");
                if(build)ctx.assertTrue(placed>0 && blockDelta>0,"construction setup must include real placed material and actual inventory consumption, not only idle or flight");
                if(traceTail) {
                    tail[0]=new TailTrace(ctx,names);
                    tail[0].observe(ctx);
                    return;
                }
                finished[0]=true;
                CritFixGameTests.kill(ctx,name);
                SoldierGameTests.finish(ctx);
            } catch(RuntimeException failure) {
                var m=measurement[0];stop(m,false);
                if(m!=null && m.count>0) {
                    SharedNavigationProbe.report(tag+"-INCOMPLETE",m.work,m.cpuNanos);
                    report(tag+"-INCOMPLETE",m,names.size(),-1,-1,arrived.size(),-1,-1,-1,combatTicks[0]);
                }
                finished[0]=true;
                Dismissal.withdraw(server, LeaderArmy.nul(), Set.of(4));CritFixGameTests.kill(ctx,name);
                throw failure;
            }
        });
    }

    /** Separate diagnostic continuation: no extra per-bot observations inside the original 500 measured ticks. */
    private static final class TailTrace {
        private static final int TICKS=400, EVERY=20;
        private final int began;
        private final List<String> actors=new ArrayList<>();
        private final Map<String,int[]> originalTrig=new HashMap<>(),previousTrig=new HashMap<>();
        private final Map<String,Integer> initialBlocks=new HashMap<>(),firstArrival=new HashMap<>();
        private final Map<String,Integer> initialQueueWaits=new HashMap<>(),previousQueueWaits=new HashMap<>();
        private final Map<String,java.util.UUID> identity=new HashMap<>();
        private final java.util.IdentityHashMap<Object,Integer> paths=new java.util.IdentityHashMap<>();
        TailTrace(GameTestHelper ctx,List<String> names) {
            began=(int)ctx.getTick();
            for(String actor:names) {
                var unit=NullArmy.units().get(actor);
                var player=unit==null?null:ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
                if(player==null || arrived(ctx,player,true))continue;
                actors.add(actor);identity.put(actor,player.getUUID());
                originalTrig.put(actor,unit.nav().trig.clone());previousTrig.put(actor,unit.nav().trig.clone());
                initialBlocks.put(actor,io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player));
                initialQueueWaits.put(actor,unit.nav().queueWaits());previousQueueWaits.put(actor,unit.nav().queueWaits());
            }
            SoldierGameTests.log("AC-NAV-TAIL v2 begin originalSamples=500 extraTicks=%d sampleEvery=%d unfinished=%s; new diagnostic fixture, not eligible for old ABBA pairing; input owner echoes are not execution confirmation; queued=false can mean queue credit exhausted and does not rule out bridgeQueue; observation completion is not navigation acceptance",TICKS,EVERY,actors);
        }
        boolean observe(GameTestHelper ctx) {
            int age=(int)ctx.getTick()-began,now=ctx.getLevel().getServer().getTickCount();
            for(String actor:actors) {
                var unit=NullArmy.units().get(actor);
                var player=unit==null?null:ctx.getLevel().getServer().getPlayerList().getPlayer(unit.id);
                boolean original=player!=null&&identity.get(actor).equals(player.getUUID());
                boolean live=original&&player.isAlive()&&!player.isRemoved()&&player.level()==ctx.getLevel();
                if(live&&arrived(ctx,player,true))firstArrival.putIfAbsent(actor,age);
                if(age%EVERY!=0&&age<TICKS)continue;
                if(!live) {
                    SoldierGameTests.log("AC-NAV-TAIL v2 t=%d bot=%s original=%s live=false; no replacement or relocation inserted",age,actor,original);
                    continue;
                }
                var nav=unit.nav();var input=BotInput.active(player);var shadow=BrainProbe.of(unit).legacy("shadow",Soldier.class);
                Object path=nav.pathId();int pathId=path==null?0:paths.computeIfAbsent(path,key->paths.size()+1);
                int index=-1;String nextState="-";
                if(path instanceof io.github.noncontextual.playerecho.brain.control.nav.Path route&&route.size()>0) {
                    index=Math.max(0,route.size()-1-nav.pathRemaining());
                    var next=route.get(Math.min(route.size()-1,index+1));
                    // One selected next-step lookup, not a world/nearby-entity scan.
                    nextState=ctx.getLevel().getBlockState(new BlockPos(next.x(),next.y(),next.z())).toString();
                }
                int[] current=nav.trig.clone(),delta=new int[current.length],total=new int[current.length];
                for(int i=0;i<current.length;i++){delta[i]=current[i]-previousTrig.get(actor)[i];total[i]=current[i]-originalTrig.get(actor)[i];}
                previousTrig.put(actor,current);
                int queueWaits=nav.queueWaits(),queueDelta=queueWaits-previousQueueWaits.get(actor);
                previousQueueWaits.put(actor,queueWaits);
                SoldierGameTests.log("AC-NAV-TAIL v2 t=%d server=%d bot=%s pos=%s vel=%s ground=%s glide=%s hp=%.2f blocks=%d materialDelta500=%d arrived=%s firstArrival=%d path=%s pathId=%d index=%d remaining=%d step=%s nextBlock=%s goal=%s trigDelta=%s trigSince500=%s pillar={%s} road={%s} editingRecent=%s miningRecent=%s climbingRecent=%s unreachableRecent=%s queueCredit={%s} queueWaitDelta=%d queueWaitSince500=%d sideAttempts=%d sidePending=%s",
                        age,now,actor,ctx.relativeVec(player.position()),player.getDeltaMovement(),player.onGround(),player.isFallFlying(),player.getHealth(),io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player),initialBlocks.get(actor)-io.github.noncontextual.playerecho.brain.perception.ItemFacts.blockCount(player),arrived(ctx,player,true),firstArrival.getOrDefault(actor,-1),nav.pathKind(),pathId,index,nav.pathRemaining(),nav.stepDebug(),nextState,nav.goalDebug(),Arrays.toString(delta),Arrays.toString(total),nav.pillarDebug(now),nav.roadDebug(),nav.editing(now,20),nav.mining(now,20),nav.climbing(now),nav.unreachable(now),nav.queueDebug(),queueDelta,queueWaits-initialQueueWaits.get(actor),nav.sideAttempts(),nav.sidePending());
                SoldierGameTests.log("AC-NAV-TAIL-CONTROL v2 t=%d bot=%s order=%s homing=%s cant=%s stuck=%s retryAt=%d returnRetries=%d climb={%s} terrain=%s selected=%d main=%s using=%s pillarBase=%s pillarWait=%d pillarFails=%d snapshotTick=%s sustain=%s restock=%s restockPhase=%s descend=%s descendState={%s} escape=%s pearlEscape=%s lift=%s mace={%s} net={%s}",
                        age,actor,BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class),BrainProbe.of(unit).legacy("command.homing()",Boolean.class),BrainProbe.of(unit).legacy("command.returnTries.cantReturn()",Boolean.class),BrainProbe.of(unit).legacy("command.stuckAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class),BrainProbe.of(unit).legacy("command.retryAt()",Long.class),BrainProbe.of(unit).legacy("command.returnRetries()",Integer.class),BrainProbe.of(unit).legacy("command.climbDebug()",String.class),OrderFixtures.terrainAllowed(player),player.getInventory().getSelectedSlot(),player.getMainHandItem(),player.isUsingItem(),unit.st.pillarBase,unit.st.pillarWait,unit.st.pillarFails,shadow==null||shadow.snap==null?null:shadow.snap.tick,
                        shadow!=null&&shadow.sustain.active(),shadow!=null&&shadow.restock.active(),shadow==null?null:shadow.restock.phase(),shadow!=null&&shadow.descend.active(),shadow==null?"-":shadow.descend.voidState(),shadow!=null&&shadow.escape.busy(),shadow!=null&&shadow.pearlEscape.active(),shadow!=null&&shadow.mace.lift.active(),shadow==null?"-":UnitFixtures.state(shadow.mace),ElytraNet.describe(player));
                if(input!=null)SoldierGameTests.log("AC-NAV-TAIL-INPUT v2 t=%d bot=%s ownerMove=%s ownerLook=%s ownerSelect=%s keys=%d,%d jump=%s sneak=%s requestSelect=%d slotLock=%d menu=%s buildWhy=%d bridgeRun=%s pillarJump=%s pathJump=%s netTakeover=%s crowdGuard=%d guardPillarWait=%d actualUse=%s actualSelect=%s consumed=%s; sparse last-written owner/report snapshot, not all intervening grants or actions",
                        age,actor,input.moveBy,input.lookBy,input.selectBy,input.forward,input.strafe,input.jump,input.sneak,input.select,input.slotLock,player.containerMenu!=player.inventoryMenu,input.buildWhy,input.bridgeRun,input.pillarJump,input.leg,input.netActive,input.crowdGuard,input.pillarWait,input.report.use,input.report.select,input.report.consumed);
            }
            if(age<TICKS)return false;
            SoldierGameTests.log("AC-NAV-TAIL v2 end extraTicks=%d actors=%s observedContinuationFirstArrival=%s; completed observation, not all-arrived or retry correctness acceptance",age,actors,firstArrival);
            return true;
        }
    }

    private static boolean touchesSlabTop(GameTestHelper ctx,ServerPlayer player) {
        if(!player.onGround() || Math.abs(ctx.relativeVec(player.position()).y-1.5)>.03)return false;
        var body=player.getBoundingBox();
        int y=(int)Math.floor(player.getY());
        for(int x=(int)Math.floor(body.minX+.001);x<=(int)Math.floor(body.maxX-.001);x++)
            for(int z=(int)Math.floor(body.minZ+.001);z<=(int)Math.floor(body.maxZ-.001);z++) {
                var at=new BlockPos(x,y,z);
                var state=ctx.getLevel().getBlockState(at);
                if(!state.is(Blocks.STONE_SLAB))continue;
                for(var shape:state.getCollisionShape(ctx.getLevel(),at).toAabbs())
                    if(Math.abs(at.getY()+shape.maxY-player.getY())<.03
                            && at.getX()+shape.maxX>body.minX+.001 && at.getX()+shape.minX<body.maxX-.001
                            && at.getZ()+shape.maxZ>body.minZ+.001 && at.getZ()+shape.minZ<body.maxZ-.001)return true;
            }
        return false;
    }

    static boolean atCurrentOrder(BotUnit unit,ServerPlayer player) {
        var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
        if(order==null||order.dest()==null||!player.onGround())return false;
        var goal=order.dest();
        return Math.hypot(player.getX()-goal.x(),player.getZ()-goal.z())<=1&&Math.abs(player.getY()-goal.y())<.1;
    }

    private static boolean arrived(GameTestHelper ctx,ServerPlayer player,boolean build) {return arrived(ctx,player,build,false);}

    private static boolean arrived(GameTestHelper ctx,ServerPlayer player,boolean build,boolean far) {
        if(far) {
            Vec3 at=ctx.relativeVec(player.position());
            // A fixed owner region, not a fabricated exact per-unit formation-goal completion.
            // 14 = largest legal idle home radius (home.base 2 + home.extra hi 10) + settle slack; 10 excluded legitimately far homes (11-04)
            return player.onGround()&&Math.abs(at.y-1)<.1&&Math.hypot(at.x-138.5,at.z-32.5)<=14;
        }
        Vec3 at=ctx.relativeVec(player.position());
        return player.onGround() && Math.abs(at.y-(build?9:1))<.1
                && (build?at.x>=40 && at.x<59 && at.z>=23 && at.z<42:at.x>28 && at.x<42 && at.z>14 && at.z<42);
    }

    private static int placedBlocks(GameTestHelper ctx,Set<Block> materials,boolean build) {
        int count=0;
        for(int x=0;x<64;x++)for(int z=0;z<64;z++)for(int y=1;y<=17;y++) {
            boolean original=build?x>=40 && x<=58 && z>=23 && z<=41 && y<=8
                    :y<=4 && ((x==28 || x==42) && z>=14 && z<=42 || z==42 && x>=28 && x<=42);
            if(!original && materials.contains(ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(x,y,z))).getBlock()))count++;
        }
        return count;
    }

    private static void report(String tag,Measurement m,int generated,int alive,int arrivedNow,int arrivedEver,int searches,int blockDelta,int placed,int combatTicks) {
        long[] samples=Arrays.copyOf(m.samples,m.count);Arrays.sort(samples);
        long sum=0,max=0;int over=0;
        for(long ns:samples) {sum+=ns;max=Math.max(max,ns);if(ns>50_000_000L)over++;}
        long p50=samples.length==0?0:samples[(int)Math.ceil(samples.length*.50)-1];
        long p95=samples.length==0?0:samples[(int)Math.ceil(samples.length*.95)-1];
        SoldierGameTests.log("AC-NAV-LOAD %s Fabric START->END ns samples=%d mean=%.0f p50=%d p95=%d max=%d over50ms=%d guardedTicks=%d generated=%d alive=%d arrivedNow=%d arrivedEver=%d initialSearches=%d inventoryBlockDelta=%d observedPlaced=%d combatTargetTicks=%d profiling=true; not FPS/rendering, no performance acceptance threshold",
                tag,m.count,m.count==0?0:(double)sum/m.count,p50,p95,max,over,m.guardedTicks,generated,alive,arrivedNow,arrivedEver,searches,blockDelta,placed,combatTicks);
        m.hotspots.entrySet().stream().sorted((a,b)->Long.compare(b.getValue()[0],a.getValue()[0])).limit(20)
                .forEach(row->SoldierGameTests.log("AC-NAV-LOAD %s hotspot=%s totalNs=%d calls=%d",tag,row.getKey(),row.getValue()[0],row.getValue()[1]));
    }
}
