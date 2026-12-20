package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.skill.mace.DiveTransfer;
import io.github.noncontextual.playerecho.brain.skill.mace.MaceDive;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;

/** 坠落自救和俯冲之间的交接 */
final class DiveHandoff {
    private final ElytraNet net;

    DiveHandoff(ElytraNet net) {
        this.net = net;
    }

    record DiveOrder(int pool,int seq,int heard,boolean held,UUID hunt,Object mode) {}

    DiveTransfer.Key diveKey(ServerPlayer p){
        var unit=BotUnit.directory.player(p);
        if(unit==null||!(unit.target instanceof EnderDragon dragon)||!dragon.isAlive())return null;
        int pool=-1,seq=unit.view.seq();
        if(!unit.standalone()){
            String name = p.getName().getString().toLowerCase(Locale.ROOT);
            if (!BotUnit.directory.nullSquadOrder(name, unit.heardSquad, seq)) return null;
            pool = unit.heardSquad;
        }
        var order=new DiveOrder(pool,seq,unit.view.seq(),unit.command.held(),unit.command.hunt(),unit.command.mode());
        return new DiveTransfer.Key(net.trigger,unit.incarnation,WorldScope.id(p),dragon.getUUID(),dragon.getId(),order);
    }

    static boolean sameDiveTask(ServerPlayer p,DiveTransfer offer){
        var net=ElytraNet.STATE.get(p.getUUID());return net!=null&&offer.key().equals(net.diveHandoff.diveKey(p));
    }

    boolean otherDiveOwners(ServerPlayer p,MacePack pack,long now){
        var shadow=pack==null?null:pack.shell.shadow;
        return pack==null||shadow==null||pack.slot.busy()&&!pack.slot.ownsNet(net.pendingDive)
                ||shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot","recovery")||p.isUsingItem();
    }

    /** This runs after native takeover/steer, immediately before returning the still-owning Net frame. */
    void transferRecoveryAfterSteer(ServerPlayer p,BotInput in,long now){
        var offer=net.pendingDive;var pack=MacePack.LIVE.get(p.getUUID());
        if(net.recoveryYield!=null||offer==null||pack==null||!pack.recovery.active()||!in.netActive||net.steeredAt!=now
                ||net.step!=ElytraNet.Step.FLY||!p.isFallFlying()||now-net.deployed<ElytraNet.CHAIN_SETTLE||net.evadeFrom>=0||net.refill
                ||p.hurtTime!=0||InventoryInput.inventoryBusy(p)||otherDiveOwners(p,pack,now)||!ElytraNet.chainReady(p)
                ||!ElytraNet.isElytra(p.getItemBySlot(EquipmentSlot.CHEST))||!offer.matches(diveKey(p),now)
                ||pack.snap==null||now<pack.snap.tick||now-pack.snap.tick>1||!MaceDive.netReady(pack.snap,pack.habits.profile())||pack.snap.target().id!=offer.key().targetEntity())return;
        var unit=BotUnit.directory.player(p);var lease=new Object();
        if(unit!=null&&pack.recovery.yieldToNet(lease,pack.snap,true)){
            net.recoveryYield=new ElytraNet.RecoveryYield(pack.recovery,lease,unit.incarnation,WorldScope.id(p));
            net.log(p,"air recovery transferred to native Net",now);
        }
    }

    void forgetRecoveryYield(){
        var ordinary=net.engageRecoveryYield;net.engageRecoveryYield=null;
        if(ordinary!=null)ordinary.controller().finishRecoveryNetLease(ordinary.lease(),false);
        var yielded=net.recoveryYield;net.recoveryYield=null;
        if(yielded!=null)yielded.controller().finishNetLease(yielded.lease(),false);
    }

    void finishRecoveryYield(ServerPlayer p,boolean received){
        var ordinary=net.engageRecoveryYield;net.engageRecoveryYield=null;
        if(ordinary!=null){
            var unit=BotUnit.directory.player(p);
            boolean same=unit!=null&&ordinary.life().equals(unit.incarnation)
                    &&ordinary.world().equals(WorldScope.id(p));
            ordinary.controller().finishRecoveryNetLease(ordinary.lease(),!received&&same&&p.isAlive()&&!p.onGround()&&!p.isInWater());
        }
        var yielded=net.recoveryYield;net.recoveryYield=null;if(yielded==null)return;
        var unit=BotUnit.directory.player(p);
        boolean same=unit!=null&&yielded.life().equals(unit.incarnation)
                &&yielded.world().equals(WorldScope.id(p));
        boolean resume=!received&&same&&p.isAlive()&&!p.onGround()&&!p.isInWater();
        yielded.controller().finishNetLease(yielded.lease(),resume);
    }

    void cancelDive(ServerPlayer p){
        if(net.pendingDive==null)return;
        var offer=net.pendingDive;net.pendingDive=null;offer.cancel();
        var pack=MacePack.LIVE.get(p.getUUID());if(pack!=null)pack.slot.rejectNet(offer);
    }

    /** Both preparation poses require real grants; Net remains the safety owner through initialization. */
    boolean resumeDive(ServerPlayer p,BotInput in,long now){
        if(net.pendingDive==null)return false;
        var offer=net.pendingDive;var key=diveKey(p);var pack=MacePack.LIVE.get(p.getUUID());
        boolean receiver=pack!=null&&pack.snap!=null&&now>=pack.snap.tick&&now-pack.snap.tick<=1
                &&MaceDive.netReady(pack.snap,pack.habits.profile())
                &&key!=null&&pack.snap.target().id==key.targetEntity();
        var shadow=pack==null?null:pack.shell.shadow;
        boolean unoccupied=pack!=null&&shadow!=null&&(!pack.slot.busy()||pack.slot.ownsNet(offer))
                &&!shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot")&&!p.isUsingItem();
        boolean eligible=unoccupied&&net.step==ElytraNet.Step.FLY&&net.lastGliding&&p.isFallFlying()&&net.evadeFrom<0&&!net.refill
                &&!InventoryInput.inventoryBusy(p)&&p.hurtTime==0&&ElytraNet.chainReady(p)
                &&ElytraNet.isElytra(p.getItemBySlot(EquipmentSlot.CHEST));
        if(!eligible||!offer.matches(key,now)){
            cancelDive(p);return false;
        }
        if(!receiver)return false;
        if(!offer.adopted()){
            pack.slot.adoptNet(offer,key,now);
            return false;
        }
        if(!offer.commit(key,now))return false;
        net.pendingDive=null;
        finishRecoveryYield(p,true);
        ElytraNet.CHAINS.put(p.getUUID(),now);net.end(p,"chained to a dive after initialized input grant",now);net.step=ElytraNet.Step.IDLE;
        return true;
    }
}
