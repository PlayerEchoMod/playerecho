package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.core.NetFlightSafety;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.mixin.FireworkRocketEntityAccessor;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;

/** Real native positions/velocities are the oracle. Never feeds model output back into an actor. */
public final class OwnRocketFlightProbe {
    static final Map<UUID,Trace> LIVE=new HashMap<>();
    private static long order;
    private static final Map<FireworkRocketEntity,RocketTick> TICKING=new IdentityHashMap<>();
    private static final class RocketTick {
        final Trace trace;final ServerPlayer shooter;final int rocket;final long tick,headOrder;
        final net.minecraft.world.phys.Vec3 headVel,headLook;final boolean gliding;
        net.minecraft.world.phys.Vec3 returnVel;long returnOrder;
        RocketTick(Trace trace,ServerPlayer shooter,FireworkRocketEntity rocket){
            this.trace=trace;this.shooter=shooter;this.rocket=rocket.getId();tick=shooter.level().getServer().getTickCount();headOrder=++order;
            headVel=shooter.getDeltaMovement();headLook=shooter.getLookAngle();gliding=shooter.isFallFlying();
        }
    }
    static final class Trace {
        Object world;net.minecraft.world.phys.Vec3 headPos,headVel,tailVel,tailLook;float yaw,pitch;
        long tailTick=-1;int headRocket=-1,tailRocket=-1,samples,impulses,ambiguous;
        long tailOrder=-1;
        final List<RocketTick> sinceTail=new ArrayList<>();
        final Set<Integer> tickedRockets=new HashSet<>();
        int nativeRocketTicks,crossings,startupExcluded;
        boolean valid;double maxPositionError,maxImpulseError;String failure;
    }
    static Trace track(ServerPlayer p){var t=new Trace();t.world=p.level();LIVE.put(p.getUUID(),t);return t;}
    static void remove(UUID id){var t=LIVE.remove(id);TICKING.values().removeIf(event->event.trace==t);}
    static int ownRocket(ServerPlayer p){
        var rockets=p.level().getEntitiesOfClass(FireworkRocketEntity.class,p.getBoundingBox().inflate(3),
                r->r.isAlive()&&((FireworkRocketEntityAccessor)r).fakesoldiers$shooter()==p);
        return rockets.size()==1?rockets.getFirst().getId():-1;
    }
    public static void beforeRocketTick(FireworkRocketEntity rocket){
        var shooter=((FireworkRocketEntityAccessor)rocket).fakesoldiers$shooter();
        if(!(shooter instanceof ServerPlayer p))return;
        var t=LIVE.get(p.getUUID());if(t==null)return;
        var event=new RocketTick(t,p,rocket);TICKING.put(rocket,event);
        ModLog.LOG.info("[own-rocket-native-HEAD] tick={} order={} rocket={} shooter={} worldSame={} gliding={} actualVelocity={} actualLook={}",
                event.tick,event.headOrder,event.rocket,p.getId(),p.level()==t.world,event.gliding,event.headVel,event.headLook);
    }
    public static void afterRocketTick(FireworkRocketEntity rocket){
        var event=TICKING.remove(rocket);if(event==null)return;
        var t=event.trace;var p=event.shooter;event.returnOrder=++order;event.returnVel=p.getDeltaMovement();
        t.nativeRocketTicks++;t.tickedRockets.add(event.rocket);t.sinceTail.add(event);
        ModLog.LOG.info("[own-rocket-native-RETURN] tick={} order={} headOrder={} rocket={} shooter={} actualVelocity={} actualLook={} alive={}",
                p.level().getServer().getTickCount(),event.returnOrder,event.headOrder,event.rocket,p.getId(),event.returnVel,p.getLookAngle(),rocket.isAlive());
        if(!event.gliding)return;
        // Count observed native boost invocations before inspecting error, never only matching samples.
        t.impulses++;
        var expected=impulse(event.headVel,event.headLook);double error=expected.distanceTo(event.returnVel);
        t.maxImpulseError=Math.max(t.maxImpulseError,error);
        ModLog.LOG.info("[own-rocket-native-impulse] tick={} rocket={} HEADvel={} HEADlook={} expectedRETURN={} actualRETURN={} error={} impulses={}",
                event.tick,event.rocket,event.headVel,event.headLook,expected,event.returnVel,error,t.impulses);
        if(p.level()!=t.world||((FireworkRocketEntityAccessor)rocket).fakesoldiers$shooter()!=p)
            t.failure="native rocket changed its tracked shooter/world";
        if(error>2e-4)t.failure="native rocket HEAD->RETURN impulse mismatch "+error;
    }
    private static net.minecraft.world.phys.Vec3 impulse(net.minecraft.world.phys.Vec3 v,net.minecraft.world.phys.Vec3 l){
        // Independent expansion of FireworkRocketEntity.tick, using actual tick-entry observations.
        return new net.minecraft.world.phys.Vec3(v.x+.1*l.x+.5*(1.5*l.x-v.x),v.y+.1*l.y+.5*(1.5*l.y-v.y),v.z+.1*l.z+.5*(1.5*l.z-v.z));
    }
    public static void beforeHead(ServerPlayer p){
        var t=LIVE.get(p.getUUID());if(t==null)return;long headOrder=++order;
        if(t.tailVel==null)return;long now=p.level().getServer().getTickCount();
        int rocket=ownRocket(p);
        if(p.level()!=t.world||now!=t.tailTick+1||rocket<0||rocket!=t.tailRocket||!p.isFallFlying()||p.onGround()||p.hurtTime>0)return;
        if(t.sinceTail.isEmpty()){
            if(!t.tickedRockets.contains(rocket)){
                t.startupExcluded++;
                ModLog.LOG.info("[own-rocket-startup-excluded] tick={} headOrder={} prevTailOrder={} rocket={} reason=entity-present-but-no-observed-first-native-tick excluded={}",
                        now,headOrder,t.tailOrder,rocket,t.startupExcluded);
            }else t.failure="steady attached rocket has no observed native tick between TAIL and next HEAD";
            return;
        }
        if(t.sinceTail.size()!=1){t.failure="expected exactly one observed native rocket tick in TAIL->HEAD interval, got "+t.sinceTail.size();return;}
        var event=t.sinceTail.getFirst();
        if(event.rocket!=rocket||event.headOrder<=t.tailOrder||event.returnOrder>=headOrder||!event.gliding){
            t.failure="native rocket tick did not occur wholly within the normal TAIL->next HEAD interval";return;
        }
        t.crossings++;
        var expected=impulse(t.tailVel,event.headLook);
        double beforeError=t.tailVel.distanceTo(event.headVel),afterError=event.returnVel.distanceTo(p.getDeltaMovement());
        double error=expected.distanceTo(p.getDeltaMovement());
        t.maxImpulseError=Math.max(t.maxImpulseError,Math.max(error,Math.max(beforeError,afterError)));
        ModLog.LOG.info("[own-rocket-impulse] tick={} rocket={} prevTailOrder={} nativeHEADorder={} nativeRETURNorder={} nextHeadOrder={} nativeTick={} actualPrevTail={} actualRocketHEAD={} nativeLook={} actualRocketRETURN={} expectedPostRocket={} actualNextHead={} beforeError={} afterError={} error={} crossings={}",
                now,rocket,t.tailOrder,event.headOrder,event.returnOrder,headOrder,event.tick,t.tailVel,event.headVel,event.headLook,event.returnVel,expected,p.getDeltaMovement(),beforeError,afterError,error,t.crossings);
        if(beforeError>2e-4||afterError>2e-4||error>2e-4)t.failure="normal observed TAIL->rocket tick->next HEAD impulse mismatch "+error+" pre="+beforeError+" post="+afterError;
    }
    public static void afterHead(ServerPlayer p,Object raw){
        var t=LIVE.get(p.getUUID());if(t==null)return;++order;var in=(BotInput)raw;
        t.valid=p.level()==t.world&&p.isFallFlying()&&!p.onGround()&&!p.isInWater()&&!p.isPassenger()
                &&!in.netActive&&!InventoryInput.inventoryBusy(p)&&p.hurtTime==0;
        t.headPos=p.position();t.headVel=p.getDeltaMovement();t.yaw=p.getYRot();t.pitch=p.getXRot();t.headRocket=ownRocket(p);
    }
    public static void afterTail(ServerPlayer p,Object raw){
        var t=LIVE.get(p.getUUID());if(t==null)return;long tailOrder=++order;var in=(BotInput)raw;int rocket=ownRocket(p);
        t.sinceTail.clear();
        if(!t.valid||t.headRocket<0||rocket!=t.headRocket||p.level()!=t.world||!p.isFallFlying()||p.onGround()
                ||p.horizontalCollision||p.verticalCollision||in.netActive||p.hurtTime>0){t.tailVel=null;return;}
        var actual=p.position();double length=actual.distanceTo(t.headPos),q=length/NetFlightSafety.SPACING;
        // The observed displacement fixes which sampler endpoint is the first native integration boundary.
        // Exclude only an ambiguous exact .5-grid boundary where float rounding could change ceil(), and report its count.
        if(Math.abs(q-Math.rint(q))<1e-7){t.ambiguous++;t.tailVel=null;return;}
        int end=Math.max(1,(int)Math.ceil(q));int[] n={0};Vec3[] predicted={null};
        var forecast=NetFlightSafety.forecast(new Vec3(t.headPos.x,t.headPos.y,t.headPos.z),new Vec3(t.headVel.x,t.headVel.y,t.headVel.z),
                t.yaw,t.pitch,NetFlightSafety.TICKS,at->{if(++n[0]==end){predicted[0]=at;return NetFlightSafety.Cell.LAND;}return NetFlightSafety.Cell.CLEAR;});
        if(predicted[0]==null){t.failure="first native endpoint not reached within unchanged forecast budget";return;}
        var point=new net.minecraft.world.phys.Vec3(predicted[0].x(),predicted[0].y(),predicted[0].z());double error=point.distanceTo(actual);
        t.samples++;t.maxPositionError=Math.max(t.maxPositionError,error);
        ModLog.LOG.info("[own-rocket-head-tail] tick={} rocket={} bornAfterActor={} HEADpos={} HEADvel={} yaw={} pitch={} predictedBoundary={} nativeTAILpos={} nativeTAILvel={} error={} samples={} budgetEnd={}",
                p.level().getServer().getTickCount(),rocket,rocket>p.getId(),t.headPos,t.headVel,t.yaw,t.pitch,point,actual,p.getDeltaMovement(),error,forecast.samples(),forecast.end());
        if(error>2e-4)t.failure="normal same-world HEAD->TAIL position mismatch "+error;
        if(rocket<=p.getId())t.failure="own rocket fixture must be naturally born after its player";
        t.tailVel=p.getDeltaMovement();t.tailLook=p.getLookAngle();t.tailRocket=rocket;t.tailTick=p.level().getServer().getTickCount();t.tailOrder=tailOrder;
    }
}
