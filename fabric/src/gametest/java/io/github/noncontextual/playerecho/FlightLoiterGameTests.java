package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Real direct escape, actual meal and orbit displacement. Never changes actor position, velocity, wings or snapshot flags. */
public class FlightLoiterGameTests {
    enum Case { TURN, WALL, EXHAUST, MOVING, EXPIRY }
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_turn",structure="fakesoldiers-gametest:arena_escape",maxTicks=1200)
    public void lowHealthFollowMakesARealFullTurnThenObeysNewHold(GameTestHelper c){run(c,Case.TURN);}
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_wall",structure="fakesoldiers-gametest:arena_escape",maxTicks=1200)
    public void newRealWallStopsOrbitWithoutReleasingAirborneOwner(GameTestHelper c){run(c,Case.WALL);}
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_exhaust",structure="fakesoldiers-gametest:arena_escape",maxTicks=1200)
    public void actualRocketInventoryExhaustionStopsOrbitWithoutAnotherUse(GameTestHelper c){run(c,Case.EXHAUST);}
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_moving",structure="fakesoldiers-gametest:arena_escape",maxTicks=1200)
    public void aRealWalkingLeaderInvalidatesTheOldCircleWithoutRenewingItsOwnerBudget(GameTestHelper c){run(c,Case.MOVING);}
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_expiry",structure="fakesoldiers-gametest:arena_escape",maxTicks=1200)
    public void observedOwnRocketTicksThenExpiresUnderTheSameOriginalAirborneOwner(GameTestHelper c){run(c,Case.EXPIRY);}
    static void run(GameTestHelper ctx,Case kind){
        int[] phase={0},began={0},foodBase={0},rocketBase={0},orbitFrames={0},quadrants={0},changed={0},safeFrames={0},stable={0},heard={-1};
        boolean[] airMeal={false},previousGlide={false},previousOwner={false},anchorReselected={false};
        double[] angle={Double.NaN},sweep={0},minX={Double.POSITIVE_INFINITY},maxX={Double.NEGATIVE_INFINITY},minZ={Double.POSITIVE_INFINITY},maxZ={Double.NEGATIVE_INFINITY};
        Object[] ownerToken={null};long[] absoluteDeadline={-1};
        int[] knownMoveAt={-1},expiryAt={-1},deniedAt={-1};
        Vec3[] leaderWalk={null},previousLeader={null};
        OwnRocketFlightProbe.Trace[] rocketTrace={null};net.minecraft.world.entity.projectile.FireworkRocketEntity[] expiring={null};
        UUID[] id={null};String[] life={null};Object[] task={null};Vec3[] previous={null};
        io.github.noncontextual.playerecho.brain.core.Vec3[] anchor={null};double[] cruise={0},radius={0};
        ContinuationHeadProbe.Track[] trace={null};net.minecraft.world.entity.monster.zombie.Husk[] enemy={null};var chunks=new HashSet<ChunkPos>();
        Runnable cleanup=()->{if(id[0]!=null){ContinuationHeadProbe.remove(id[0]);if(rocketTrace[0]!=null)OwnRocketFlightProbe.remove(id[0]);}if(enemy[0]!=null)enemy[0].discard();for(var c:chunks)ctx.getLevel().setChunkForced(c.x,c.z,false);};
        LeaderPanelGameTests.run(ctx,"gt_loiter_"+kind.name().toLowerCase(Locale.ROOT),(leader,tick)->{
            try{
                var world=ctx.getLevel();var destination=ctx.absoluteVec(new Vec3(110.5,1,70.5));
                if(phase[0]==0){
                    if(tick<3)return false;
                    ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(110.5,1,130.5))&&ctx.getRelativeBounds().contains(new Vec3(110.5,1,70.5)),"all setup is inside the dedicated flight structure");
                    for(int x=0;x<224;x++)for(int z=0;z<224;z++){
                        var at=ctx.absolutePos(new BlockPos(x,0,z));var chunk=new ChunkPos(at);if(chunks.add(chunk))world.setChunkForced(chunk.x,chunk.z,true);
                        world.getChunk(at);world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    }
                    leader.teleportTo(world,destination.x,destination.y,destination.z,Set.of(),0,0,false);
                    var follow=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","follow").at("all"));ctx.assertTrue(follow.ok(),"actual FOLLOW anchor accepted");
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new Vec3(110.5,1,130.5)),0,TroopFixture.SOLDIER,leader.getUUID(),false),"spawn a real ordinary owner");phase[0]=1;return false;
                }
                if(kind==Case.MOVING&&phase[0]==4){
                    if(previousLeader[0]!=null)ctx.assertTrue(leader.position().distanceTo(previousLeader[0])<1,"moving leader uses ordinary native walking, not position/velocity assistance");
                    previousLeader[0]=leader.position();BotInput.of(leader).release(leader);
                    if(leaderWalk[0]!=null&&leader.distanceToSqr(leaderWalk[0])>.16)BotInput.walkTo(leader,leaderWalk[0],false);
                }else if(leader.distanceToSqr(destination)>.0001)leader.snapTo(destination);
                var u=NullArmy.units().values().stream().filter(v->leader.getUUID().equals(v.owner)).findFirst().orElse(null);if(u==null)return false;
                var actor=world.getServer().getPlayerList().getPlayer(u.id);if(actor==null||actor.tickCount<3)return false;var pack=BrainProbe.of(u).legacy("shadow.mace",MacePack.class);
                if(phase[0]==1){
                    actor.getInventory().clearContent();actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                    var h=u.habits.profile();for(String atom:List.of("glide","firework","quickSwap","armorSwap","aim"))h.override("tier."+atom,3);
                    h.override("tier.maceSmash",0);h.override("airEscape.glide",1);h.override("airEat.glide",1);h.override("travel.preferFlight",0);h.override("travel.windLaunch",0);h.override("idle.style","stand");
                    // Two blocks, within genuine body-defense reach even when FOLLOW is returning; no remote aggression setup.
                    enemy[0]=LeaderOrderGameTests.calm(ctx,net.minecraft.world.entity.EntityType.HUSK,ctx.relativeVec(actor.position().add(0,0,2)));
                    enemy[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);enemy[0].setHealth(1024);
                    id[0]=actor.getUUID();life[0]=u.incarnation;previous[0]=actor.position();phase[0]=2;return false;
                }
                ctx.assertTrue(actor.isAlive()&&id[0].equals(actor.getUUID())&&life[0].equals(u.incarnation),"one real living owner throughout orbit");
                ctx.assertTrue(actor.position().distanceTo(previous[0])<6,"no actor teleport or velocity assistance");previous[0]=actor.position();
                var c=BrainProbe.of(u).legacy("shadow.mace.continuation",FlightContinuation.class);var in=BotInput.of(actor);
                if(phase[0]==2){
                    ctx.assertTrue(tick<240,"real nearby threat must be perceived before low health setup");
                    if(u.target!=enemy[0]||pack.snap.target()==null||!pack.snap.target().visible)return false;
                    // A genuinely hungry actor stays below natural-regeneration food level after one real apple; no health/status buff is injected.
                    actor.getFoodData().setFoodLevel(10);actor.getInventory().setItem(4,new ItemStack(Items.GOLDEN_APPLE,2));actor.setHealth(6);task[0]=u.movementTask(actor);began[0]=tick;
                    trace[0]=ContinuationHeadProbe.track(u);
                    foodBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE));rocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));phase[0]=3;return false;
                }
                int food=actor.getStats().getValue(Stats.ITEM_USED.get(Items.GOLDEN_APPLE))-foodBase[0];
                int rockets=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-rocketBase[0];
                if(food>0&&!airMeal[0]){ctx.assertTrue(actor.isFallFlying()&&pack.escape.busy()||previousGlide[0]&&previousOwner[0],"first actual apple USED must belong to the native airborne direct owner");airMeal[0]=true;}
                previousGlide[0]=actor.isFallFlying();previousOwner[0]=pack.escape.busy();
                if(rocketTrace[0]!=null)ctx.assertTrue(rocketTrace[0].failure==null,rocketTrace[0].failure==null?"":rocketTrace[0].failure);
                if(trace[0]!=null)ctx.assertTrue(trace[0].orbitMotorFailure==null,trace[0].orbitMotorFailure==null?"":trace[0].orbitMotorFailure);
                if(airMeal[0]&&enemy[0]!=null){enemy[0].discard();enemy[0]=null;}
                if(tick%20==0)ModLog.LOG.info("[loiter-native] case={} phase={} t={} pos={} vel={} hp={} hpLow={} glide={} mode={} owner={} radius={} cruise={} sweep={} quadrants={} frames={} apples={} rockets={} LOOK={} MOVE={} ledger={} HEAD={}",
                        kind,phase[0],tick-began[0],ctx.relativeVec(actor.position()),actor.getDeltaMovement(),actor.getHealth(),pack.snap.hpLow,actor.isFallFlying(),c.mode(),c.active(),c.orbitRadius(),c.orbitCruiseY(),sweep[0],quadrants[0],orbitFrames[0],food,rockets,in.lookBy,in.moveBy,c.ledgerPending(),trace[0]==null?"not-installed":trace[0].last);
                if(phase[0]==3){
                    ctx.assertTrue(task[0]==u.movementTask(actor),"waiting orbit preserves its original FOLLOW task");
                    ctx.assertTrue(tick-began[0]<300,"must perform the real requested orbit within the original direct episode budget");
                    if(c.mode()!=FlightContinuation.Mode.LOITER)return false;
                    ctx.assertTrue(actor.isFallFlying()&&pack.escape.busy()&&c.from(FlightContinuation.Source.DIRECT)&&airMeal[0]&&rockets>0,"real flight and actual meal precede the same-source orbit");
                    if(ownerToken[0]==null){
                        if(trace[0]==null)trace[0]=ContinuationHeadProbe.track(u);anchor[0]=c.orbitAnchor();cruise[0]=c.orbitCruiseY();radius[0]=c.orbitRadius();
                        ownerToken[0]=BrainProbe.of(u).legacy("shadow.mace.continuation.owner",Object.class);absoluteDeadline[0]=BrainProbe.of(u).legacy("shadow.mace.continuation.deadline",Long.class);
                        if(kind==Case.EXPIRY)rocketTrace[0]=OwnRocketFlightProbe.track(actor);
                        double period=actor.getDeltaMovement().horizontalDistance()>1e-9?2*Math.PI*radius[0]/actor.getDeltaMovement().horizontalDistance():Double.POSITIVE_INFINITY;
                        ModLog.LOG.info("[loiter-budget-entry] case={} nativeTick={} originalDeadline={} remainingNativeTicks={} actualSpeed={} radius={} constantSpeedCircleTicks={} motor90Decisions={}",kind,world.getServer().getTickCount(),absoluteDeadline[0],absoluteDeadline[0]-world.getServer().getTickCount(),actor.getDeltaMovement().horizontalDistance(),radius[0],period,pack.snap.lift.flightTurnTicks==null?-1:pack.snap.lift.flightTurnTicks.applyAsInt(90));
                    }
                    ctx.assertTrue(BrainProbe.of(u).legacy("shadow.mace.continuation.owner",Object.class)==ownerToken[0]&&BrainProbe.of(u).legacy("shadow.mace.continuation.deadline",Long.class)==absoluteDeadline[0],"all orbit evidence belongs to the original owner and absolute budget");
                    ctx.assertTrue(world.getServer().getTickCount()<=absoluteDeadline[0],"full turn or trigger must occur before its real absolute deadline");
                    ctx.assertTrue(anchor[0].equals(c.orbitAnchor())&&cruise[0]==c.orbitCruiseY()&&radius[0]==c.orbitRadius(),"orbit center, cruise and radius stay fixed");
                    double dx=actor.getX()-anchor[0].x(),dz=actor.getZ()-anchor[0].z(),a=Math.atan2(dz,dx);
                    if(!Double.isNaN(angle[0]))sweep[0]+=Math.atan2(Math.sin(a-angle[0]),Math.cos(a-angle[0]));angle[0]=a;
                    minX[0]=Math.min(minX[0],dx);maxX[0]=Math.max(maxX[0],dx);minZ[0]=Math.min(minZ[0],dz);maxZ[0]=Math.max(maxZ[0],dz);
                    quadrants[0]|=1<<((dx>=0?0:1)+(dz>=0?0:2));orbitFrames[0]++;
                    ctx.assertTrue(Math.hypot(dx,dz)<=FlightContinuation.ORBIT_MAX_RADIUS+2,"native orbit remains inside its actual local permission");
                    ctx.assertTrue(Math.abs(actor.getY()-cruise[0])<4,"waiting is a real level orbit, not an ever-rising or falling heading");
                    boolean enough=kind==Case.TURN?Math.abs(sweep[0])>=2*Math.PI&&quadrants[0]==15&&maxX[0]-minX[0]>radius[0]&&maxZ[0]-minZ[0]>radius[0]:Math.abs(sweep[0])>.8&&orbitFrames[0]>12;
                    if(kind==Case.EXPIRY){
                        expiring[0]=attached(actor);
                        if(expiring[0]==null||orbitFrames[0]<3)return false;
                    }else if(!enough||c.ledgerPending()||pack.snap.self.fireworkBoostLeft>0)return false;
                    ctx.assertTrue(trace[0].orbitCertifiedHeads>(kind==Case.EXPIRY?0:5)&&trace[0].lookAllowed&&trace[0].moveAllowed,"real subsequent HEAD allowed the original orbit body input");
                    changed[0]=tick;rocketBase[0]=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    if(kind==Case.MOVING){
                        leaderWalk[0]=leader.position().add(8,0,0);previousLeader[0]=leader.position();
                    }else if(kind==Case.EXPIRY){
                        ModLog.LOG.info("[loiter-expiry-armed] nativeTick={} rocket={} observedAge={} sourceDeadline={} speed={} radius={}",world.getServer().getTickCount(),expiring[0].getId(),expiring[0].tickCount,absoluteDeadline[0],actor.getDeltaMovement().horizontalDistance(),radius[0]);
                    }else if(kind==Case.EXHAUST)actor.getInventory().setItem(3,ItemStack.EMPTY);
                    else if(kind==Case.WALL){
                        var v=actor.getDeltaMovement();double h=Math.hypot(v.x,v.z);ctx.assertTrue(h>.1,"wall scene needs actual forward motion");
                        var at=BlockPos.containing(actor.getX()+v.x/h*(h*8+4),actor.getY(),actor.getZ()+v.z/h*(h*8+4));
                        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-3;y<=5;y++)world.setBlock(at.offset(x,y,z),Blocks.STONE.defaultBlockState(),3);
                    }else{
                        var hold=LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader),LeaderDispatcher.Action.of("null","order","area",coordinate(destination.x),coordinate(destination.y),coordinate(destination.z)).at("all"));ctx.assertTrue(hold.ok(),"new HOLD is really committed");
                    }
                    phase[0]=4;return false;
                }
                if(phase[0]==4){
                    if(kind==Case.MOVING||kind==Case.EXPIRY){
                        ctx.assertTrue(task[0]==u.movementTask(actor),"walking/expiry never manufactures a new task");
                        ctx.assertTrue(BrainProbe.of(u).legacy("shadow.mace.continuation.deadline",Long.class)==absoluteDeadline[0],"original absolute budget never renews");
                        ctx.assertTrue(BrainProbe.of(u).legacy("shadow.mace.continuation.owner",Object.class)==ownerToken[0]&&c.active()&&pack.escape.busy()&&actor.isFallFlying(),"real airborne continuation retains exactly its original source owner");
                        if(kind==Case.MOVING)ctx.assertTrue(world.getServer().getTickCount()<=absoluteDeadline[0],"anchor invalidation must occur within the original episode budget");
                        else{
                            ctx.assertTrue(tick-changed[0]<60,"expiry cleanup observation is bounded and never renews the original action deadline");
                            if(world.getServer().getTickCount()>absoluteDeadline[0])ctx.assertTrue(c.mode()!=FlightContinuation.Mode.LOITER,"the original deadline still forbids continued orbit");
                        }
                        if(kind==Case.MOVING){
                            var known=pack.snap.lift.leader;
                            if(known!=null&&known.sub(anchor[0]).horizontalLength()>4&&knownMoveAt[0]<0)knownMoveAt[0]=tick;
                            if(knownMoveAt[0]<0){
                                ctx.assertTrue(c.mode()==FlightContinuation.Mode.LOITER,"orbit ended before the known task anchor moved; this cannot prove moving-anchor invalidation");
                                ctx.assertTrue(anchor[0].equals(c.orbitAnchor())&&cruise[0]==c.orbitCruiseY()&&radius[0]==c.orbitRadius(),"sub-threshold leader motion must not drag or raise the fixed circle");
                                ctx.assertTrue(tick-changed[0]<70,"real leader walk must cross the known four-block anchor boundary");return false;
                            }
                            if(c.mode()==FlightContinuation.Mode.SELECT&&c.orbitAnchor()==null||c.mode()==FlightContinuation.Mode.LOITER&&!anchor[0].equals(c.orbitAnchor()))anchorReselected[0]=true;
                            boolean old=c.mode()==FlightContinuation.Mode.LOITER&&anchor[0].equals(c.orbitAnchor());
                            if(old){ctx.assertTrue(tick-knownMoveAt[0]<9,"old fixed circle must invalidate within one bounded decision gap of known leader movement");return false;}
                            ctx.assertTrue(anchorReselected[0],"a generic budget/obstacle denial cannot stand in for known-anchor reselection");
                            ctx.assertTrue(leader.position().distanceTo(destination)>=5||tick-changed[0]<70,"leader must really walk across the anchor boundary");
                            if(leader.position().distanceTo(destination)<5)return false;
                        }else{
                            if(c.mode()!=FlightContinuation.Mode.LOITER&&deniedAt[0]<0)deniedAt[0]=tick;
                            if(expiring[0].isAlive()){
                                ctx.assertTrue(tick-changed[0]<45,"observed own rocket must naturally end without lifetime mutation");return false;
                            }
                            ctx.assertTrue(expiring[0].tickCount>=10&&!actor.horizontalCollision&&!actor.verticalCollision,"natural attached-rocket expiry must not be an immediate spawned projectile or actor collision");
                            ctx.assertTrue(rocketTrace[0].nativeRocketTicks>0&&rocketTrace[0].impulses>0,"actual native rocket tick and impulse observations must precede its removal");
                            if(expiryAt[0]<0){expiryAt[0]=tick;ModLog.LOG.info("[loiter-expiry-observed] nativeTick={} rocket={} age={} nativeTicks={} impulses={} crossings={} orbitDeniedAt={} mode={} sourceRetained=true",world.getServer().getTickCount(),expiring[0].getId(),expiring[0].tickCount,rocketTrace[0].nativeRocketTicks,rocketTrace[0].impulses,rocketTrace[0].crossings,deniedAt[0],c.mode());}
                        }
                        String ownerId=((io.github.noncontextual.playerecho.brain.skill.SkillRun)ownerToken[0]).skill.id();
                        if(trace[0].lookAllowed&&trace[0].moveAllowed&&ownerId.equals(in.lookBy)&&ownerId.equals(in.moveBy))safeFrames[0]++;
                        if(safeFrames[0]<3)return false;
                        ModLog.LOG.info("[loiter-native-PASS] case={} fullCircleProved=false sweep={} sourceRetained=true originalDeadline={} knownMoveAt={} actualLeader={} expiryAt={} conservativeOrbitExitAt={} safeHEADframes={}",kind,sweep[0],absoluteDeadline[0],knownMoveAt[0],leader.position(),expiryAt[0],deniedAt[0],safeFrames[0]);cleanup.run();return true;
                    }
                    ctx.assertTrue(tick-changed[0]<500,"orbit exit must retain control and finish its explicit observation window");
                    if(kind==Case.TURN&&task[0]!=u.movementTask(actor)&&heard[0]<0)heard[0]=tick;
                    if(c.mode()==FlightContinuation.Mode.LOITER){
                        if(kind==Case.TURN&&heard[0]<0)return false;
                        ctx.assertTrue(kind==Case.TURN?tick-heard[0]<9:tick-changed[0]<12,"heard task/body obstruction/exhaustion must stop the old orbit promptly");return false;}
                    if(kind!=Case.TURN){
                        ctx.assertTrue(actor.isFallFlying()&&c.active()&&pack.escape.busy(),"safe exit retains the same airborne source owner");
                        ctx.assertTrue(rockets==0,"no new native rocket consumption after the settled orbit is denied");
                        if(trace[0].lookAllowed&&trace[0].moveAllowed&&in.lookBy!=null&&in.moveBy!=null)safeFrames[0]++;
                        if(safeFrames[0]<3)return false;
                    }else{
                        stable[0]=actor.onGround()&&!actor.isFallFlying()&&!c.active()&&!pack.escape.busy()?stable[0]+1:0;
                        if(stable[0]<10)return false;
                    }
                    ModLog.LOG.info("[loiter-native-PASS] case={} sweep={} radius={} frames={} HEADs={} sourceRetained={} stableDown={}",kind,sweep[0],radius[0],orbitFrames[0],trace[0].heads,c.active(),stable[0]);cleanup.run();return true;
                }
                return false;
            }catch(RuntimeException failure){cleanup.run();throw failure;}
        });
    }
    private static net.minecraft.world.entity.projectile.FireworkRocketEntity attached(net.minecraft.server.level.ServerPlayer actor){
        var rockets=actor.level().getEntitiesOfClass(net.minecraft.world.entity.projectile.FireworkRocketEntity.class,actor.getBoundingBox().inflate(3),
                rocket->rocket.isAlive()&&((io.github.noncontextual.playerecho.mixin.FireworkRocketEntityAccessor)rocket).fakesoldiers$shooter()==actor);
        return rockets.size()==1?rockets.getFirst():null;
    }
    @GameTest(environment="fakesoldiers-gametest:ac_loiter_envelope_adapter",structure="fakesoldiers-gametest:arena_open",maxTicks=100)
    public void realEnvelopeAdapterChecksThinCollisionNonCollidingDangerUnknownChunksAndBounds(GameTestHelper ctx){
        var world=ctx.getLevel();var player=ctx.makeMockServerPlayerInLevel();
        for(int x=18;x<=26;x++)for(int z=18;z<=26;z++)for(int y=4;y<=11;y++)ctx.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        var low=ctx.absolutePos(new BlockPos(20,6,20));var high=ctx.absolutePos(new BlockPos(24,9,24));
        var body=new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds(
                new io.github.noncontextual.playerecho.brain.core.Vec3(low.getX(),low.getY(),low.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(high.getX(),high.getY(),high.getZ()));
        ctx.assertTrue(FlightRoutes.clearEnvelope(player,body),"loaded open actual volume must be accepted");
        var obstacle=ctx.absolutePos(new BlockPos(22,6,22));
        world.setBlock(obstacle,Blocks.GLASS_PANE.defaultBlockState(),3);
        ctx.assertTrue(!StandingSite.danger(world.getBlockState(obstacle))&&!world.getBlockState(obstacle).getCollisionShape(world,obstacle).isEmpty(),"the inserted obstacle is an actual thin collision, not danger or a scaled full block");
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,body),"a thin real collision inside the envelope must be refused");
        world.setBlock(obstacle,Blocks.AIR.defaultBlockState(),3);
        world.setBlock(obstacle.below(),Blocks.STONE.defaultBlockState(),3);world.setBlock(obstacle,Blocks.FIRE.defaultBlockState(),3);
        ctx.assertTrue(StandingSite.danger(world.getBlockState(obstacle)),"prepare real non-colliding fire with support below the envelope");
        ctx.assertTrue(world.noCollision(player,new AABB(low.getX(),low.getY(),low.getZ(),high.getX(),high.getY(),high.getZ())),"collision alone must not explain the danger rejection");
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,body),"non-colliding real danger must be refused");
        world.setBlock(obstacle,Blocks.AIR.defaultBlockState(),3);
        BlockPos cold=null;
        for(int offset:new int[]{10_000,-10_000,1_000_000,-1_000_000}){
            var candidate=low.offset(offset,0,offset);
            if(world.getWorldBorder().isWithinBounds(candidate)&&world.getWorldBorder().isWithinBounds(candidate.offset(2,3,2))&&!world.hasChunkAt(candidate)){cold=candidate;break;}
        }
        ctx.assertTrue(cold!=null,"fixture must find an actually unloaded in-border chunk without loading it");
        var unknown=new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds(
                new io.github.noncontextual.playerecho.brain.core.Vec3(cold.getX(),cold.getY(),cold.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(cold.getX()+2,cold.getY()+3,cold.getZ()+2));
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,unknown)&&!world.hasChunkAt(cold),"unloaded terrain must be refused without force-loading it");
        // Find a loaded/unknown chunk boundary using only non-loading membership queries.
        int loadedX=low.getX()>>4,edgeZ=low.getZ()>>4;Integer unknownX=null;
        for(int offset:new int[]{625,-625,62_500,-62_500}){
            var candidate=new BlockPos((loadedX+offset)*16,low.getY(),edgeZ*16+8);
            if(world.getWorldBorder().isWithinBounds(candidate)&&!world.hasChunkAt(candidate)){unknownX=loadedX+offset;break;}
        }
        ctx.assertTrue(unknownX!=null,"fixture must find an unknown chunk on a line from the loaded body without getChunk");
        while(Math.abs(unknownX-loadedX)>1){
            int middle=loadedX+(unknownX-loadedX)/2;
            if(world.hasChunkAt(new BlockPos(middle*16,low.getY(),edgeZ*16+8)))loadedX=middle;
            else unknownX=middle;
        }
        var haloUnknown=new BlockPos(unknownX*16,low.getY(),edgeZ*16+8);
        double edgeX=loadedX*16+(unknownX>loadedX?15.25:.25),edgeZAt=edgeZ*16+8.25;
        var edgeBody=new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds(
                new io.github.noncontextual.playerecho.brain.core.Vec3(edgeX,low.getY(),edgeZAt),
                new io.github.noncontextual.playerecho.brain.core.Vec3(edgeX+.5,low.getY()+2,edgeZAt+.5));
        ctx.assertTrue(world.hasChunkAt(BlockPos.containing(edgeBody.min().x(),edgeBody.min().y(),edgeBody.min().z()))
                &&world.hasChunkAt(BlockPos.containing(edgeBody.max().x(),edgeBody.max().y(),edgeBody.max().z()))
                &&!world.hasChunkAt(haloUnknown),"the whole body is in one loaded chunk but the native collision halo crosses into unknown terrain");
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,edgeBody)&&!world.hasChunkAt(haloUnknown),
                "unknown collision halo must be rejected and remain unloaded after the adapter call");
        double west=world.getWorldBorder().getMinX();
        var outside=new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds(
                new io.github.noncontextual.playerecho.brain.core.Vec3(west-2,low.getY(),low.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(west-1,low.getY()+2,low.getZ()+2));
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,outside),"whole-volume world border must bind");
        var below=new io.github.noncontextual.playerecho.brain.core.FlightEnvelope.Bounds(
                new io.github.noncontextual.playerecho.brain.core.Vec3(low.getX(),world.getMinY()-1,low.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(low.getX()+2,world.getMinY()+1,low.getZ()+2));
        ctx.assertTrue(!FlightRoutes.clearEnvelope(player,below),"whole-volume bottom boundary must bind");
        ctx.succeed();
    }
    static String coordinate(double value){return String.format(Locale.ROOT,"%.6f",value);}
}
