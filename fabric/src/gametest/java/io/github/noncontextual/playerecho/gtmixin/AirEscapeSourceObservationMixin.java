package io.github.noncontextual.playerecho.gtmixin;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.AirEscapeSourceProbe;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.escape.AirEscape;
import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import java.util.function.BiPredicate;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Each original corridor callback executes exactly once; only its returned value is recorded. */
@Mixin(value=AirEscape.class,remap=false)
public abstract class AirEscapeSourceObservationMixin {
    @Shadow private BiPredicate<Vec3,Vec3> flightClear;
    @Shadow private long started,phaseAt,eatAt;
    @Shadow private boolean direct,rocket,airborne,gliding;
    @Shadow private double yaw;
    @Shadow private FireworkRequest firework;
    @Unique private BiPredicate<Vec3,Vec3> originalClear;
    @Unique private int cells,blocked;
    @Unique private String corridors;
    @Unique private boolean pendingBefore;
    @Inject(method="tick",at=@At("HEAD"))
    private void before(IntentOwner owner,SkillContext context,IntentSink sink,CallbackInfoReturnable<AirEscape.Out> ci){
        if(!AirEscapeSourceProbe.watching(context.snap))return;
        cells=blocked=0;corridors="";pendingBefore=firework.pending();originalClear=flightClear;
        var original=originalClear;
        flightClear=(from,to)->{boolean result=original.test(from,to);cells++;if(!result)blocked++;return result;};
    }
    @Inject(method="corridor",at=@At("RETURN"))
    private void corridorResult(Snapshot s,double yaw,double pitch,boolean powered,CallbackInfoReturnable<Boolean> ci){
        if(originalClear!=null)corridors+=" [powered="+powered+" yaw="+yaw+" pitch="+pitch+" clear="+ci.getReturnValue()+"]";
    }
    @Inject(method="tick",at=@At("RETURN"))
    private void after(IntentOwner owner,SkillContext context,IntentSink sink,CallbackInfoReturnable<AirEscape.Out> ci){
        if(originalClear==null)return;
        flightClear=originalClear;originalClear=null;
        var s=context.snap;
        ModLog.LOG.info("[air-escape-source-step] identity={} owner={} tick={} out={} direct={} age={} phaseAge={} ground={} water={} glide={} airborne={} glidingSeen={} pos={} vel={} actualYaw={} actualPitch={} wantedYaw={} yawError={} pitchError={} cells={} blocked={} corridors={} rocket={} pendingBefore={} pendingAfter={} submission={} possiblyConsumed={} stock={} boost={} consumed={} use={} eatAt={} ate={} using={} useTicks={} handsBusy={} cursorEmpty={} slotLock={} screen={}",
                AirEscapeSourceProbe.nativeState(),System.identityHashCode(owner),s.tick,ci.getReturnValue(),direct,s.tick-started,s.tick-phaseAt,s.self.onGround,s.self.inWater,s.self.gliding,airborne,gliding,s.self.pos,s.self.vel,s.self.yaw,s.self.pitch,yaw,((s.self.yaw-yaw)%360+540)%360-180,s.self.pitch+10,cells,blocked,corridors,rocket,pendingBefore,firework.pending(),firework.submission(),firework.possiblyConsumed(),s.mace.rocketStock,s.self.fireworkBoostLeft,s.report.consumed,s.report.use,eatAt,s.self.ate,s.self.usingItem,s.self.useTicks,s.mace.inventoryBusy,s.inv.cursorEmpty,s.inv.slotLock,s.descend.screenOpen);
    }
}
