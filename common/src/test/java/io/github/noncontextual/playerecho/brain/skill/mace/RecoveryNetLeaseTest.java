package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecoveryNetLeaseTest {
    static final class Rig {
        final MaceSkillsTest f=new MaceSkillsTest();final AirRecovery recovery=new AirRecovery(f.tiers,()->false);final Object lease=new Object();
        Rig(){
            f.s.targets.clear();f.s.self.onGround=false;f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,21.62,0);
            f.s.self.vel=new Vec3(0,-.8,0);f.s.self.fallDistance=8;f.s.mace.groundY=0;f.s.mace.elytraHotbar=2;
            recovery.tick(f.owner(),f.ctx,f.out::add);assertTrue(recovery.active(),"the real original recovery has begun");
            f.s.tick=1;f.s.self.gliding=true;f.s.mace.wearingElytra=true;f.s.mace.elytraHotbar=-1;f.out.clear();
        }
        void transfer(){assertTrue(recovery.yieldToNet(lease,f.s,true));assertFalse(recovery.active());assertTrue(recovery.owned());}
    }
    @Test void aRequestWithoutConfirmedNativeInputsDoesNotReleaseTheOriginalRecovery(){
        var r=new Rig();assertFalse(r.recovery.yieldToNet(r.lease,r.f.s,false));assertTrue(r.recovery.active());
        assertFalse(r.recovery.yieldToNet(null,r.f.s,true));assertTrue(r.recovery.active());
    }
    @Test void illegalWingBodyOrInventoryStatesNeverTransferTheirRunningOwner(){
        for(int bad=0;bad<9;bad++){
            var r=new Rig();switch(bad){
                case 0->r.f.s.self.gliding=false;case 1->r.f.s.mace.wearingElytra=false;case 2->r.f.s.mace.elytraUsable=false;
                case 3->r.f.s.self.usingItem=true;case 4->r.f.s.mace.inventoryBusy=true;case 5->r.f.s.inv.cursorEmpty=false;case 6->r.f.s.inv.slotLock=1;case 7->r.f.s.self.onGround=true;case 8->r.f.s.self.inWater=true;
            }
            assertFalse(r.recovery.yieldToNet(r.lease,r.f.s,true));assertTrue(r.recovery.active());assertTrue(r.recovery.owned());
        }
    }
    @Test void transferredRecoveryCannotEmitCompetingInputOrRestartOnABrokenGlide(){
        var r=new Rig();r.transfer();r.f.s.self.gliding=false;
        for(int now=2;now<12;now++){r.f.s.tick=now;r.f.out.clear();r.recovery.tick(r.f.owner(),r.f.ctx,r.f.out::add);assertTrue(r.f.out.isEmpty());}
        r.recovery.finishNetLease(new Object(),true);assertFalse(r.recovery.active());assertTrue(r.recovery.owned());
    }
    @Test void nativeOwnerFailureResumesTheOldBudgetAgainstFreshBodyStateWithoutReplayingUse(){
        var r=new Rig();r.transfer();r.f.s.tick=410;r.f.s.self.gliding=false;
        r.recovery.finishNetLease(r.lease,true);assertTrue(r.recovery.active());
        for(int now=410;now<422;now++){
            r.f.s.tick=now;r.f.out.clear();r.recovery.tick(r.f.owner(),r.f.ctx,r.f.out::add);
            assertTrue(r.f.out.stream().noneMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK||Boolean.TRUE.equals(i.get(Channel.JUMP))),"the original 400-tick operation allowance is already exhausted");
        }
        r.f.s.self.gliding=true;r.f.s.tick=422;r.f.out.clear();r.recovery.tick(r.f.owner(),r.f.ctx,r.f.out::add);
        assertTrue(r.recovery.active());assertTrue(r.f.out.stream().anyMatch(i->i.has(Channel.LOOK)),"actual gliding still has landing control after the attempt budget");
        r.f.s.self.onGround=true;r.f.s.self.gliding=false;r.f.s.mace.wearingElytra=false;r.f.s.tick=423;
        r.recovery.tick(r.f.owner(),r.f.ctx,r.f.out::add);assertFalse(r.recovery.active());assertFalse(r.recovery.owned());
    }
    @Test void aConfirmedReceiverOrActualGroundCleanupClearsTheSuspensionWithoutASecondRecoveryOwner(){
        var r=new Rig();r.transfer();r.recovery.finishNetLease(r.lease,false);assertFalse(r.recovery.owned());
        r.f.out.clear();r.recovery.tick(r.f.owner(),r.f.ctx,r.f.out::add);assertTrue(r.f.out.isEmpty());assertFalse(r.recovery.active());
        r.recovery.finishNetLease(r.lease,true);assertFalse(r.recovery.active(),"a settled lease cannot later be replayed");
    }
}
