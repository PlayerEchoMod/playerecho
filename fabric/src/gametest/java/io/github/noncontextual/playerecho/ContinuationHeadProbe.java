package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.skill.mace.FlightContinuation;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;

/** GameTest-only observation of the real native HEAD, including the actual menu gates and applied player input. */
public final class ContinuationHeadProbe {
    static final Map<UUID,Track> TRACK=new HashMap<>();
    static final class Track {
        final BotUnit unit;final FlightContinuation continuation;
        boolean lookAllowed,moveAllowed,badRelease;int rejected,descendHeads,netHeads,heads;long firstAccepted=-1;
        String last="",lastChest="",orbitMotorFailure;boolean observed,lastGround,lastGliding;
        int orbitCertifiedHeads,orbitRejectedMotorHeads,lastRocketUses=-1,usesForMotor;
        long motorTick=Long.MIN_VALUE;
        Track(BotUnit u){unit=u;continuation=BrainProbe.of(u).legacy("shadow.mace.continuation",FlightContinuation.class);}
    }
    static Track track(BotUnit u){var t=new Track(u);TRACK.put(u.id,t);return t;}
    static void remove(UUID id){TRACK.remove(id);}
    public static void begin(ServerPlayer p){var t=TRACK.get(p.getUUID());if(t!=null)t.lookAllowed=t.moveAllowed=false;}
    public static void looks(ServerPlayer p,boolean allowed){var t=TRACK.get(p.getUUID());if(t!=null)t.lookAllowed=allowed;}
    public static void moves(ServerPlayer p,boolean allowed){var t=TRACK.get(p.getUUID());if(t!=null)t.moveAllowed=allowed;}
    public static void finish(ServerPlayer p,Object raw){
        var t=TRACK.get(p.getUUID());if(t==null)return;var in=(BotInput)raw;var c=t.continuation;
        boolean receiver="descend".equals(in.lookBy)&&"descend".equals(in.moveBy);
        boolean look=t.lookAllowed&&in.look&&Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot()-in.yaw))<.02&&Math.abs(p.getXRot()-in.pitch)<.02;
        long now=p.level().getServer().getTickCount();
        int used=p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(net.minecraft.world.item.Items.FIREWORK_ROCKET));
        int actualRocketUses=t.lastRocketUses<0?0:used-t.lastRocketUses;t.lastRocketUses=used;
        var motor=c.lastOrbitMotor();boolean orbitPlan=in.guard.plan!=null&&FlightContinuation.LOITER_BODY.equals(in.guard.plan.why());
        if(!in.netActive&&(c.mode()==FlightContinuation.Mode.LOITER||orbitPlan)&&motor!=null){
            if(t.motorTick!=motor.tick()){t.motorTick=motor.tick();t.usesForMotor=0;}
            long age=now-motor.tick();
            if(motor.accepted()||motor.currentCertified()){
                t.orbitCertifiedHeads++;if(!motor.accepted())t.orbitRejectedMotorHeads++;
                // Brain/InputWriter runs at END_SERVER_TICK: native HEAD ages1..6 are the six certified steps.
                if(age<1||age>io.github.noncontextual.playerecho.brain.core.NetFlightSafety.TICKS||!c.owns(motor.owner())
                        ||!orbitPlan||!t.lookAllowed||!t.moveAllowed||!look||p.zza!=0||p.xxa!=0
                        ||Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot()-(float)motor.yaw()))>.001||Math.abs(p.getXRot()-(float)motor.pitch())>.001
                        ||motor.queries()>54||motor.cells()>2916||motor.paddedCells()>37044)
                    t.orbitMotorFailure="real native HEAD does not match its shared-budget actual-motor certificate: age="+age
                            +" ageOK="+(age>=1&&age<=io.github.noncontextual.playerecho.brain.core.NetFlightSafety.TICKS)
                            +" owns="+c.owns(motor.owner())+" orbitPlan="+orbitPlan+" plan="+in.guard.plan
                            +" lookAllowed="+t.lookAllowed+" moveAllowed="+t.moveAllowed+" look="+look+" lookFlag="+in.look
                            +" inputYaw="+in.yaw+" inputPitch="+in.pitch+" actualYaw="+p.getYRot()+" actualPitch="+p.getXRot()
                            +" yawOK="+(Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot()-(float)motor.yaw()))<=.001)
                            +" pitchOK="+(Math.abs(p.getXRot()-(float)motor.pitch())<=.001)
                            +" forward="+p.zza+" side="+p.xxa
                            +" queriesOK="+(motor.queries()<=54)+" cellsOK="+(motor.cells()<=2916)+" paddedOK="+(motor.paddedCells()<=37044)
                            +" mode="+c.mode()+" active="+c.active()+" pending="+c.takeoverPending()
                            +" lookBy="+in.lookBy+" moveBy="+in.moveBy+" useHeld="+in.useHeld+" motor="+motor;
                // Stats observe actual item use, including auto-repeat paths that do not set the queued-action report.
                if(actualRocketUses>0){
                    t.usesForMotor+=actualRocketUses;
                    if(!motor.rocketGranted()||motor.dropRocket()||!motor.accepted()||age!=1||t.usesForMotor>1)
                        t.orbitMotorFailure="LOITER CLICK repeated/executed without this native motor permission: age="+age+" uses="+t.usesForMotor+" motor="+motor;
                }
                ModLog.LOG.info("[loiter-motor-native-head] tick={} proofTick={} age={} owner={} accepted={} fallback={} actualYaw={} actualPitch={} forward={} side={} actualRocketUses={} totalForProof={} queries={} cells={} padded={} postSteps={}",
                        now,motor.tick(),age,System.identityHashCode(motor.owner()),motor.accepted(),motor.currentCertified(),p.getYRot(),p.getXRot(),p.zza,p.xxa,actualRocketUses,t.usesForMotor,motor.queries(),motor.cells(),motor.paddedCells(),motor.postSteps());
            }else if(c.mode()==FlightContinuation.Mode.LOITER)t.orbitMotorFailure="LOITER remained active without an accepted actual motor certificate";
        }else if(!in.netActive&&c.mode()==FlightContinuation.Mode.LOITER)t.orbitMotorFailure="LOITER native HEAD has no actual post-motor receipt";

        if(receiver&&!in.netActive&&!t.moveAllowed){t.rejected++;if(!c.active())t.badRelease=true;}
        if(receiver&&look&&t.moveAllowed&&!in.netActive){t.descendHeads++;if(t.firstAccepted<0)t.firstAccepted=now;}
        if(in.netActive){t.netHeads++;if(t.firstAccepted<0)t.firstAccepted=now;}
        t.heads++;
        String chest=io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.id(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST));
        boolean transition=!t.observed||p.onGround()!=t.lastGround||p.isFallFlying()!=t.lastGliding||!Objects.equals(chest,t.lastChest);
        t.observed=true;t.lastGround=p.onGround();t.lastGliding=p.isFallFlying();t.lastChest=chest;
        var probe=BrainProbe.of(t.unit);var snap=probe.legacy("shadow.mace.snap",io.github.noncontextual.playerecho.brain.core.Snapshot.class);
        t.last="tick="+now+" mode="+c.mode()+" active="+c.active()+" pending="+c.takeoverPending()+" void="+probe.legacy("shadow.descend.voidActive()",Boolean.class)
                +" look="+in.lookBy+"/"+look+" move="+in.moveBy+"/"+t.moveAllowed+" net="+in.netActive
                +" menu="+InventoryInput.inventoryBusy(p)+" cursor="+p.containerMenu.getCarried()+" slot="+p.getInventory().getSelectedSlot()
                +" keys="+p.getLastClientInput()+" forward="+p.zza+" side="+p.xxa+" actualYaw="+p.getYRot()+" actualPitch="+p.getXRot()
                +" ground="+p.onGround()+" glide="+p.isFallFlying()+" chest="+chest+" receiver="+probe.legacy("shadow.descend.voidState()",String.class)
                +" safeAt="+(snap==null?null:snap.descend.safeAt)+" voidGoal="+probe.legacy("shadow.descend.voidGoal",io.github.noncontextual.playerecho.brain.core.Vec3.class)
                +" pos="+p.position()+" vel="+p.getDeltaMovement()+" use="+BotInput.report(p).use+" consumed="+BotInput.report(p).consumed;
        if(transition)ModLog.LOG.info("[continuation-native-body-transition] {}",t.last);
        if(t.heads<45||receiver&&!t.moveAllowed||t.heads%20==0)ModLog.LOG.info("[continuation-native-head] {}",t.last);
    }
}
