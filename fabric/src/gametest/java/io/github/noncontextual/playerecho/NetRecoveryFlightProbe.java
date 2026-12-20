package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.core.*;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;

/** Native HEAD observation only. Never invokes an acceptance method or changes an actor/controller. */
public final class NetRecoveryFlightProbe {
    static final Map<UUID,Trace> LIVE=new HashMap<>();
    static final class Trace {
        Object beforeSource,lastLease,world;long beforeRecoveryClock,beforeAirClock;
        Object source;long sourceRecoveryClock,sourceAirClock,acceptedAt=-1;int accepted,sourceHeads,receiverHeads;
        long netHeadTick=-1;int netHeads;
        SkillRun receiver;String failure;IntentOwner lookOwner,moveOwner;long grantAt=Long.MIN_VALUE;
        Object pressureSource;long pressureAt=-1,pressureRecoveryClock,pressureAirClock,nativeWingStoppedAt=-1,nativeRedeployedAt=-1,pressureMenuAt=-1;
    }
    static Trace track(ServerPlayer actor){var trace=new Trace();trace.world=actor.level();LIVE.put(actor.getUUID(),trace);return trace;}
    static void expectReceiver(ServerPlayer actor,SkillRun receiver){var trace=LIVE.get(actor.getUUID());if(trace!=null&&trace.receiver!=receiver){trace.receiver=receiver;trace.receiverHeads=0;}}
    public static void inputsWritten(ServerPlayer actor,List<Intent> granted){
        var trace=LIVE.get(actor.getUUID());if(trace==null)return;
        trace.lookOwner=trace.moveOwner=null;trace.grantAt=actor.level().getServer().getTickCount();
        for(var intent:granted){if(intent.has(Channel.LOOK))trace.lookOwner=intent.owner();if(intent.has(Channel.MOVE_PLANAR))trace.moveOwner=intent.owner();}
    }
    static boolean ordinaryBodyGranted(ServerPlayer actor){
        var trace=LIVE.get(actor.getUUID());var pack=MacePack.LIVE.get(actor.getUUID());
        if(trace==null||pack==null||!pack.slot.recoveryForNet())return false;
        var source=BrainProbe.legacyOf(pack.slot,"run",Object.class);long age=actor.level().getServer().getTickCount()-trace.grantAt;
        return age>=0&&age<=1&&trace.lookOwner==source&&trace.moveOwner==source;
    }
    static void armInventoryPressure(ServerPlayer actor){
        var trace=LIVE.get(actor.getUUID());var pack=MacePack.LIVE.get(actor.getUUID());
        if(trace==null||pack==null||!ordinaryBodyGranted(actor))throw new IllegalStateException("ordinary source must really own resolved LOOK+MOVE before inventory pressure");
        trace.pressureSource=BrainProbe.legacyOf(pack.slot,"run",Object.class);trace.pressureRecoveryClock=recoveryClock(pack);
        trace.pressureAirClock=((Number)BrainProbe.legacyOf(pack.air,"started",Object.class)).longValue();trace.pressureAt=actor.level().getServer().getTickCount();
    }
    private static long recoveryClock(MacePack pack){return ((Number)BrainProbe.legacyOf(BrainProbe.legacyOf(pack.air,"recovery",Object.class),"started",Object.class)).longValue();}
    public static void beforeHead(ServerPlayer actor){
        var trace=LIVE.get(actor.getUUID());if(trace==null||trace.failure!=null)return;
        try{
            var pack=MacePack.LIVE.get(actor.getUUID());trace.beforeSource=null;if(pack==null)return;
            if(trace.pressureAt>=0&&!actor.isFallFlying()&&trace.nativeWingStoppedAt<0){
                trace.nativeWingStoppedAt=actor.level().getServer().getTickCount();
                SoldierGameTests.log("AC-NET-INVENTORY-NATIVE wingStoppedAt=%d source=%d actualGliding=%s chest=%s",trace.nativeWingStoppedAt,System.identityHashCode(trace.pressureSource),actor.isFallFlying(),actor.getItemBySlot(EquipmentSlot.CHEST));
            }
            if(pack.slot.recoveryForNet()){
                trace.beforeSource=BrainProbe.legacyOf(pack.slot,"run",Object.class);trace.beforeRecoveryClock=recoveryClock(pack);trace.beforeAirClock=((Number)BrainProbe.legacyOf(pack.air,"started",Object.class)).longValue();trace.sourceHeads++;
            }
        }catch(RuntimeException ex){trace.failure=ex.toString();SoldierGameTests.log("AC-NET-PROBE-FAILURE %s",trace.failure);}
    }
    public static void afterHead(ServerPlayer actor,Object rawInput){
        var trace=LIVE.get(actor.getUUID());if(trace==null||trace.failure!=null)return;
        try{
            var pack=MacePack.LIVE.get(actor.getUUID());if(pack==null)return;var input=(BotInput)rawInput;
            var lease=BrainProbe.legacyOf(pack.slot,"netRecovery",Object.class);long now=actor.level().getServer().getTickCount();
            if(input.netActive&&input.look&&actor.isFallFlying()&&actor.getYRot()==input.yaw&&actor.getXRot()==input.pitch
                    &&actor.zza==0&&actor.xxa==0){trace.netHeadTick=now;trace.netHeads++;}
            if(trace.pressureAt>=0&&trace.pressureMenuAt<0&&input.screen().isOpen()){
                trace.pressureMenuAt=now;SoldierGameTests.log("AC-NET-INVENTORY-NATIVE menuAt=%d source=%d actualCursorEmpty=%s",now,System.identityHashCode(trace.pressureSource),actor.inventoryMenu.getCarried().isEmpty());
            }
            if(trace.nativeWingStoppedAt>=0&&trace.nativeRedeployedAt<0&&actor.isFallFlying()&&ElytraNet.isElytra(actor.getItemBySlot(EquipmentSlot.CHEST))){
                trace.nativeRedeployedAt=now;
                SoldierGameTests.log("AC-NET-INVENTORY-NATIVE redeployedAt=%d source=%d actualGliding=%s net=%s",now,System.identityHashCode(trace.pressureSource),actor.isFallFlying(),input.netActive);
            }
            if(lease!=null&&lease!=trace.lastLease){
                Object source=BrainProbe.legacyOf(lease,"run",Object.class);trace.accepted++;
                if(source!=trace.beforeSource||source==null||trace.world!=actor.level()
                        ||trace.beforeRecoveryClock!=recoveryClock(pack)||trace.beforeAirClock!=((Number)BrainProbe.legacyOf(pack.air,"started",Object.class)).longValue())
                    throw new IllegalStateException("native lease did not retain this HEAD's exact original Recovery source/world/clocks");
                if(!input.netActive||!input.look||!actor.isFallFlying()||!ElytraNet.isElytra(actor.getItemBySlot(EquipmentSlot.CHEST))
                        ||actor.getYRot()!=input.yaw||actor.getXRot()!=input.pitch||actor.zza!=0||actor.xxa!=0
                        ||input.appliedForward!=0||InventoryInput.inventoryBusy(actor)||!actor.containerMenu.getCarried().isEmpty())
                    throw new IllegalStateException("ordinary Recovery released without this real native HEAD applying Net LOOK+MOVE");
                if(trace.pressureAt>=0&&(source!=trace.pressureSource||trace.pressureRecoveryClock!=recoveryClock(pack)
                        ||trace.pressureAirClock!=((Number)BrainProbe.legacyOf(pack.air,"started",Object.class)).longValue()||trace.nativeWingStoppedAt<0||trace.nativeRedeployedAt<0))
                    throw new IllegalStateException("inventory pressure did not preserve its original real source/clocks through native wing stop/redeployment");
                trace.source=source;trace.sourceRecoveryClock=recoveryClock(pack);trace.sourceAirClock=((Number)BrainProbe.legacyOf(pack.air,"started",Object.class)).longValue();trace.acceptedAt=now;
                SoldierGameTests.log("AC-NET-RECOVERY-NATIVE source=%d skill=%s runStart=%d recoveryStart=%d airStart=%d acceptedAt=%d actualYaw=%.3f actualPitch=%.3f actualForward=%.3f actualSide=%.3f guard=%s/%s net=%s",System.identityHashCode(source),((SkillRun)source).skill.id(),((SkillRun)source).startTick,trace.sourceRecoveryClock,trace.sourceAirClock,now,actor.getYRot(),actor.getXRot(),actor.zza,actor.xxa,input.lookBy,input.moveBy,ElytraNet.describe(actor));
            }else if(trace.beforeSource!=null&&lease==null&&BrainProbe.legacyOf(pack.slot,"run",Object.class)!=trace.beforeSource&&!actor.onGround()&&!actor.isInWater())
                throw new IllegalStateException("ordinary airborne Recovery source disappeared without a native Net lease");
            trace.lastLease=lease;
            if(trace.receiver!=null&&trace.receiverHeads<3&&BrainProbe.legacyOf(pack.slot,"run",Object.class)!=trace.receiver)
                throw new IllegalStateException("accepted receiver disappeared before three real native body HEADs");
            if(trace.receiver!=null&&BrainProbe.legacyOf(pack.slot,"run",Object.class)==trace.receiver){
                trace.receiverHeads++;
                long grantAge=now-trace.grantAt;
                String lost=trace.lookOwner!=trace.receiver?"lookOwner":trace.moveOwner!=trace.receiver?"moveOwner":grantAge<0||grantAge>1?"grantAge "+grantAge
                        :input.netActive?"netActive":!input.look?"look":actor.getYRot()!=input.yaw||actor.getXRot()!=input.pitch?"rotation":input.guard.plan==null||!input.guard.plan.flight()?"guardPlan "+input.guard.plan
                        :InventoryInput.inventoryBusy(actor)?"inventoryBusy":input.slotLock>0?"slotLock "+input.slotLock:!actor.connection.hasClientLoaded()?"clientLoaded"
                        :actor.level()!=BrainProbe.legacyOf(input,"headWorld",Object.class)?"headWorld":null;
                if(lost!=null)
                    throw new IllegalStateException("accepted receiver lost real native body LOOK+MOVE on HEAD "+trace.receiverHeads+" ("+lost+")");
                SoldierGameTests.log("AC-NET-RECOVERY-RECEIVER nativeHead=%d source=%d receiver=%d now=%d grantAt=%d lookOwner=%d moveOwner=%d actualYaw=%.3f actualPitch=%.3f actualForward=%.3f actualSide=%.3f",trace.receiverHeads,System.identityHashCode(trace.source),System.identityHashCode(trace.receiver),now,trace.grantAt,System.identityHashCode(trace.lookOwner),System.identityHashCode(trace.moveOwner),actor.getYRot(),actor.getXRot(),actor.zza,actor.xxa);
            }
        }catch(RuntimeException ex){trace.failure=ex.toString();SoldierGameTests.log("AC-NET-PROBE-FAILURE %s",trace.failure);}
    }
}
