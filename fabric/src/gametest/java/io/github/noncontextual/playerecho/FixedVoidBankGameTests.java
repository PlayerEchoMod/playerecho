package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import java.util.HashSet;
import java.util.Locale;

/** Optional physical entry diagnostic. A missed entry window is reported separately from a failed rescue. */
public class FixedVoidBankGameTests {
    private static final int BANK_X=98, BANK_TOP=8, BANK_Z=120;
    private static final int GATE_X=BANK_X+12, GATE_Z=BANK_Z-13, HOLE_RADIUS=40, ARM_SPAN=8;

    @GameTest(environment="fakesoldiers-gametest:ac_void_last_rocket_fixed_bank",structure="fakesoldiers-gametest:arena_escape",maxTicks=900,required=false)
    public void lastRocketOntoFixedBank(GameTestHelper ctx) {
        class Run implements LeaderPanelGameTests.Scenario {
            final HashSet<ChunkPos> forced=new HashSet<>();
            net.minecraft.world.phys.Vec3 target=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(BANK_X+.5,BANK_TOP,BANK_Z+.5));
            int bankX=BANK_X, bankTop=BANK_TOP, bankZ=BANK_Z;
            boolean spawned, configured, armed, received, rocketUsed, lastBoost;
            int firstUsedAt=-1, firstBoostEnd=-1, rescuedAt=-1, stable, base, armUsed;
            double previousZ=Double.NaN;
            Object originalTask;
            ServerPlayer actor;
            BotUnit unit;

            void ground() {
                var world=ctx.getLevel();
                int floor=ctx.absolutePos(BlockPos.ZERO).getY();
                var from=new ChunkPos(ctx.absolutePos(new BlockPos(70,0,39)));
                var to=new ChunkPos(ctx.absolutePos(new BlockPos(154,0,208)));
                for(int x=from.x;x<=to.x;x++) for(int z=from.z;z<=to.z;z++) {
                    var chunk=new ChunkPos(x,z);
                    if(!world.getForceLoadedChunks().contains(chunk.toLong())) {
                        world.setChunkForced(x,z,true);
                        forced.add(chunk);
                    }
                    world.getChunk(x,z);
                }
                for(int x=70;x<=154;x++) for(int z=39;z<=208;z++) {
                    var at=ctx.absolutePos(new BlockPos(x,0,z));
                    world.setBlock(at,Blocks.STONE.defaultBlockState(),3);
                    if(Math.abs(x-GATE_X)<=HOLE_RADIUS && Math.abs(z-GATE_Z)<=HOLE_RADIUS)
                        for(int y=world.getMinY();y<floor;y++) {
                            var below=new BlockPos(at.getX(),y,at.getZ());
                            if(!world.getBlockState(below).isAir()) world.setBlock(below,Blocks.AIR.defaultBlockState(),3);
                        }
                }
                bank(BANK_X,BANK_TOP,BANK_Z);
            }

            /** OR1126 #15 */
            void bank(int bx,int top,int bz) {
                for(int x=bankX-2;x<=bankX+2;x++) for(int z=bankZ-2;z<=bankZ+2;z++) ctx.setBlock(new BlockPos(x,bankTop-1,z),Blocks.AIR.defaultBlockState());
                for(int x=bx-2;x<=bx+2;x++) for(int z=bz-2;z<=bz+2;z++) ctx.setBlock(new BlockPos(x,top-1,z),Blocks.STONE.defaultBlockState());
                bankX=bx; bankTop=top; bankZ=bz;
                target=ctx.absoluteVec(new net.minecraft.world.phys.Vec3(bx+.5,top,bz+.5));
            }

            void openFloor() {
                for(int x=GATE_X-HOLE_RADIUS;x<=GATE_X+HOLE_RADIUS;x++) for(int z=GATE_Z-HOLE_RADIUS;z<=GATE_Z+HOLE_RADIUS;z++)
                    ctx.setBlock(new BlockPos(x,0,z),Blocks.AIR.defaultBlockState());
            }

            void cleanup() {
                for(var chunk:forced) ctx.getLevel().setChunkForced(chunk.x,chunk.z,false);
                forced.clear();
            }

            @Override public boolean tick(ServerPlayer leader,int tick) {
                try {
                    boolean done=step(leader,tick);
                    if(done) cleanup();
                    return done;
                } catch(RuntimeException | Error failure) { cleanup(); throw failure; }
            }

            boolean step(ServerPlayer leader,int tick) {
                var world=ctx.getLevel();
                var server=world.getServer();
                if(!spawned) {
                    if(tick<3) return false;
                    ground();
                    leader.snapTo(ctx.absoluteVec(new net.minecraft.world.phys.Vec3(112.5,1,202.5)));
                    ctx.assertTrue(GtFixtures.troop(world,ctx.absoluteVec(new net.minecraft.world.phys.Vec3(112.5,1,46.5)),0,
                            TroopFixture.SOLDIER,leader.getUUID(),false),"SETUP: spawn follower");
                    spawned=true;
                    return false;
                }
                if(actor==null) {
                    unit=NullArmy.units().values().stream().filter(u->leader.getUUID().equals(u.owner)).findFirst().orElse(null);
                    actor=unit==null?null:server.getPlayerList().getPlayer(unit.id);
                    if(actor==null) { ctx.assertTrue(tick<100,"SETUP: follower unavailable"); return false; }
                }
                ctx.assertTrue(actor.isAlive() && server.getPlayerList().getPlayer(unit.id)==actor,
                        (armed?"RESCUE":"SETUP")+": lost original follower at "+actor.position());
                if(!configured) {
                    actor.getInventory().clearContent();
                    actor.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.NETHERITE_CHESTPLATE));
                    actor.getInventory().setItem(2,new ItemStack(Items.ELYTRA));
                    actor.getInventory().setItem(3,new ItemStack(Items.FIREWORK_ROCKET,64));
                    for(String atom:new String[]{"glide","firework","quickSwap","armorSwap"}) unit.habits.profile().override("tier."+atom,3);
                    unit.habits.profile().override("travel.preferFlight", 1000);unit.habits.profile().override("route.ELYTRA", 1000);
                    unit.habits.profile().override("travel.windLaunch",0);
                    LeaderOrderGameTests.say(leader,"playerecho army order follow @all");
                    base=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));
                    configured=true;
                }
                if(unit.shadow==null || unit.shadow.snap==null) { ctx.assertTrue(tick<100,"SETUP: no decision"); return false; }
                var snap=unit.shadow.snap;
                int used=actor.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-base;
                boolean boost=snap.self.fireworkBoostLeft>0;
                if(firstUsedAt<0 && used>0) firstUsedAt=tick;
                if(firstBoostEnd<0 && firstUsedAt>=0 && lastBoost && !boost) firstBoostEnd=tick;
                lastBoost=boost;
                var pos=actor.position(); var vel=actor.getDeltaMovement();
                double dx=target.x-pos.x,dz=target.z-pos.z,dist=Math.hypot(dx,dz),below=target.y-pos.y;
                double hv=Math.hypot(vel.x,vel.z),closing=dist>0?(dx*vel.x+dz*vel.z)/dist:0;
                double angle=hv>0?Math.toDegrees(Math.acos(Math.clamp(closing/hv,-1,1))):Double.NaN;
                boolean source=unit.shadow.mace.lift.routing() && actor.isFallFlying();
                double z=ctx.relativeVec(pos).z;
                String details=String.format(Locale.ROOT,"t=%d pos=%s v=%s d=%.3f below=%.3f hv=%.3f angle=%.2f used=%d boost=%s firstUsed=%d firstBoostEnd=%d routing=%s",
                        tick,ctx.relativeVec(pos),vel,dist,below,hv,angle,used,boost,firstUsedAt,firstBoostEnd,source);
                if(!armed) {
                    if(!(previousZ>=GATE_Z+.5)) {
                        boolean crossed=previousZ<GATE_Z+.5 && z>=GATE_Z+.5;
                        previousZ=z;
                        if(!crossed) { ctx.assertTrue(tick<500,"SETUP: never crossed fixed plane "+details); return false; }
                    }
                    // OR1126 #15
                    boolean flight=source && firstBoostEnd>=0 && !boost && vel.z>0 && hv>=1.5 && hv<=1.8 && vel.y>=-.25 && vel.y<=-.05;
                    if(!flight && z<GATE_Z+.5+ARM_SPAN) return false;
                    var rel=ctx.relativeVec(pos);
                    double hx=vel.x/hv,hz=vel.z/hv,c=Math.cos(Math.toRadians(45)),sn=Math.sin(Math.toRadians(45));
                    bank((int)Math.floor(rel.x+(hx*c-hz*sn)*17),(int)Math.ceil(rel.y+2),(int)Math.floor(rel.z+(hx*sn+hz*c)*17));
                    dx=target.x-pos.x; dz=target.z-pos.z; dist=Math.hypot(dx,dz); below=target.y-pos.y;
                    closing=dist>0?(dx*vel.x+dz*vel.z)/dist:0;
                    angle=hv>0?Math.toDegrees(Math.acos(Math.clamp(closing/hv,-1,1))):Double.NaN;
                    details=String.format(Locale.ROOT,"t=%d pos=%s v=%s d=%.3f below=%.3f hv=%.3f angle=%.2f used=%d boost=%s firstUsed=%d firstBoostEnd=%d routing=%s bank=%d,%d,%d",
                            tick,rel,vel,dist,below,hv,angle,used,boost,firstUsedAt,firstBoostEnd,source,bankX,bankTop,bankZ);
                    SoldierGameTests.log("AC-FIXED-VOID-ENTRY %s",details);
                    ctx.assertTrue(source && firstBoostEnd>=0 && !boost && vel.z>0 && dist>=16 && dist<=18 && below>=2 && below<=3
                            && hv>=1.5 && hv<=1.8 && vel.y>=-.25 && vel.y<=-.05 && angle>=35 && angle<=55,"SETUP: outside fixed entry window "+details);
                    originalTask=unit.movementTask(actor);
                    var stack=actor.getInventory().getItem(3);
                    ctx.assertTrue(originalTask!=null && stack.is(Items.FIREWORK_ROCKET) && actor.getInventory().countItem(Items.FIREWORK_ROCKET)==stack.getCount(),
                            "SETUP: original order and single actual rocket stack required "+details);
                    stack.setCount(1);
                    armUsed=used;
                    openFloor();
                    armed=true;
                    return false;
                }
                ctx.assertTrue(unit.movementTask(actor)==originalTask,"RESCUE: follow order changed");
                boolean owns=unit.shadow.descend.voidActive();
                var goal=owns?BrainProbe.of(unit).legacy("shadow.descend.voidGoal",Vec3.class):null;
                if(owns && !received) { received=true; rescuedAt=tick; }
                int spent=used-armUsed, left=actor.getInventory().countItem(Items.FIREWORK_ROCKET);
                ctx.assertTrue(spent>=0 && spent<=1 && left<=1,"RESCUE: exceeded one-rocket budget "+details);
                if(spent>0 && !rocketUsed) {
                    SoldierGameTests.log("AC-FIXED-VOID-IGNITION owns=%s goal=%s %s",owns,goal,details);
                    rocketUsed=true;
                }
                var pack=unit.shadow.mace;
                boolean released=!unit.shadow.descend.active() && !pack.lift.active() && !pack.recovery.owned() && !pack.escape.busy()
                        && !ElytraNet.active(actor) && !BotInput.of(actor).netActive;
                boolean down=received && released && actor.onGround() && !actor.isFallFlying()
                        && ContinuationVoidGameTests.safeGround(world,actor);
                stable=down?stable+1:0;
                if((tick%5==0 && (rescuedAt<0 || tick-rescuedAt<=65)) || stable==20)
                    SoldierGameTests.log("AC-FIXED-VOID owns=%s goal=%s stable=%d sideHit=%s left=%d %s",
                            owns,goal,stable,actor.horizontalCollision,actor.getInventory().countItem(Items.FIREWORK_ROCKET),details);
                if(stable>=20) {
                    var order=BrainProbe.of(unit).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class);
                    if(order!=null && (order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW
                            || order.mode()==io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP && order.move() && order.dest()!=null)) {
                        ctx.assertTrue(left+spent==1,"RESCUE: remaining stock does not match native use "+details);
                        return true;
                    }
                }
                ctx.assertTrue(tick<780,(!received?"RECEIVER: never took flight":"RESCUE: safe landing and original follow did not finish")+" "+details);
                return false;
            }
        }
        LeaderPanelGameTests.run(ctx,"gt_fixedbank",new Run());
    }
}
