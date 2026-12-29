package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.Recovery;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Completion is native contact, not elapsed attempts or a submitted equipment click. */
class RecoveryCompletionTest {
    private static MaceSkillsTest falling(boolean wing) {
        var f=new MaceSkillsTest();
        f.s.targets.clear();f.s.self.onGround=false;f.s.self.inWater=false;
        f.s.self.pos=new Vec3(0,20,0);f.s.self.eye=new Vec3(0,21.62,0);
        f.s.self.vel=new Vec3(.5,-.3,0);f.s.self.fallDistance=8;
        f.s.mace.groundY=0;f.s.mace.wearingElytra=wing;f.s.self.gliding=wing;
        f.s.mace.elytraHotbar=wing?-1:2;f.s.mace.chestHotbar=3;
        return f;
    }
    @Test void blindReopeningDoesNotCarryTheSearchPitchIntoTheGlide() {
        var f = falling(false);
        var recovery = new Recovery(f.tiers);
        f.s.self.pitch = 80;
        assertEquals(Recovery.Method.ELYTRA, recovery.begin(f.ctx));
        for (boolean wearing : new boolean[]{false, true}) {
            f.s.mace.wearingElytra = wearing;
            f.s.tick++;
            f.out.clear();
            assertFalse(recovery.tick(f.owner(), f.ctx, f.out::add));
            var look = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
            var d = look.at().sub(f.s.self.eye);
            assertEquals(Ballistics.SETTLE_PITCH, Ballistics.pitchTo(d.x(), d.y(), d.z()), 1e-6);
        }
    }

    @Test void elapsedAttemptBudgetDoesNotCompleteAnAirborneGlideOrDropItsLandingLook() {
        var f=falling(true);var recovery=new Recovery(f.tiers);var run=f.owner();
        assertEquals(Recovery.Method.ELYTRA,recovery.begin(f.ctx));
        assertFalse(recovery.tick(run,f.ctx,f.out::add));
        f.out.clear();f.s.tick=401;
        assertFalse(recovery.tick(run,f.ctx,f.out::add),"400 elapsed ticks cannot certify landing");
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)),"the existing landing controller must still own an actual look intent");
    }
    @Test void losingTheChosenWingWhileStillAirborneIsNotSuccessfulRecovery() {
        var f=falling(false);var recovery=new Recovery(f.tiers);var run=f.owner();
        assertEquals(Recovery.Method.ELYTRA,recovery.begin(f.ctx));
        f.s.tick=1;f.s.mace.elytraHotbar=-1;f.s.mace.elytraUsable=false;
        assertFalse(recovery.tick(run,f.ctx,f.out::add),"missing equipment must not certify native ground contact");
    }
    @Test void mountedRecoveryDoesNotRelinquishAirborneControlAtItsAttemptTimeout() {
        var f=falling(false);var recovery=new AirRecovery(f.tiers,()->false);var run=f.owner();
        recovery.tick(run,f.ctx,f.out::add);assertTrue(recovery.active());
        f.s.self.gliding=true;f.s.mace.wearingElytra=true;f.s.mace.elytraHotbar=-1;
        f.s.tick=401;f.out.clear();recovery.tick(run,f.ctx,f.out::add);
        assertTrue(recovery.active(),"ready() excludes gliding, so silently ending here leaves no guaranteed successor");
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));
    }
    @Test void aBounceEndsTheFallItWasStartedForAndTheNextFallIsJudgedAgain() {
        var f=falling(false);f.s.mace.elytraHotbar=-1;f.s.mace.wind=5;
        var recovery=new AirRecovery(f.tiers,()->false);var run=f.owner();
        recovery.tick(run,f.ctx,f.out::add);assertTrue(recovery.active());
        f.s.tick++;f.s.self.vel=new Vec3(0,1.65,0);f.s.self.fallDistance=0;f.out.clear();
        recovery.tick(run,f.ctx,f.out::add);
        assertFalse(recovery.active());
        assertTrue(f.out.isEmpty(),"the hands and the view are free while he rises");
        f.s.tick+=20;f.s.self.vel=new Vec3(0,-.3,0);f.s.self.fallDistance=2;
        recovery.tick(run,f.ctx,f.out::add);
        assertTrue(recovery.active());
    }
    @Test void maceAirRecoveryCannotReportSuccessOnlyBecauseItsRecoveryAttemptBudgetExpired() {
        var f=falling(true);var air=new MaceAir(f.tiers);var owner=air.entry(MaceAir.Lift.ELYTRA);
        var run=air.beginFromGlide(owner,f.ctx);
        assertEquals(Status.RUNNING,air.tick(run,f.ctx,f.out::add));
        assertEquals("recover",air.phase(),"lost target should enter the real recovery path");
        f.s.tick=401;f.out.clear();
        assertEquals(Status.RUNNING,air.tick(run,f.ctx,f.out::add),"EngageSlot must not resume ground pursuit while the body is gliding");
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));
    }
    @Test void rejectedGroundEquipmentAttemptsAreBoundedWithoutPretendingTheChestplateWasEquipped() {
        var f=falling(true);var recovery=new Recovery(f.tiers);var run=f.owner();recovery.begin(f.ctx);
        f.s.tick=10;f.s.self.onGround=true;f.s.self.gliding=false;
        assertFalse(recovery.tick(run,f.ctx,f.out::add),"native armor result has not arrived");
        boolean done=false,sawClick=false;
        for(int i=11;i<=411&&!done;i++){
            f.s.tick=i;f.out.clear();done=recovery.tick(run,f.ctx,f.out::add);
            sawClick|=f.out.stream().anyMatch(in->in.get(Channel.MOUSE_R)==Button.CLICK);
        }
        assertTrue(sawClick,"exercise actual attempted right-click armor restoration");
        assertTrue(done,"native ground contact permits bounded handoff back to the ground equipment owner");
        assertTrue(f.s.mace.wearingElytra,"a click never fabricates the native equipment result");
    }
    @Test void actualLandingAfterTheAirAttemptBudgetHandsBackWithoutInventingAnArmorResult() {
        var f=falling(true);var recovery=new Recovery(f.tiers);var run=f.owner();recovery.begin(f.ctx);
        f.s.tick=1000;assertFalse(recovery.tick(run,f.ctx,f.out::add));
        f.s.tick=1001;f.s.self.onGround=true;f.s.self.gliding=false;f.out.clear();
        assertTrue(recovery.tick(run,f.ctx,f.out::add),"actual contact permits immediate ground handoff after the operation budget");
        assertTrue(f.s.mace.wearingElytra,"handoff cannot certify an unobserved armor replacement");
        assertTrue(f.out.stream().noneMatch(in->in.get(Channel.MOUSE_R)==Button.CLICK));
    }
    @Test void exhaustedOpeningAttemptsDoNotRepeatJumpOrUseButStillWaitForActualContact() {
        var f=falling(true);f.s.self.gliding=false;var recovery=new Recovery(f.tiers);var run=f.owner();recovery.begin(f.ctx);
        for(int tick:new int[]{401,450,900}){
            f.s.tick=tick;f.out.clear();assertFalse(recovery.tick(run,f.ctx,f.out::add));
            assertTrue(f.out.stream().noneMatch(in->Boolean.TRUE.equals(in.get(Channel.JUMP))||in.get(Channel.MOUSE_R)==Button.CLICK));
        }
        f.s.self.onGround=true;f.s.mace.wearingElytra=false;assertTrue(recovery.tick(run,f.ctx,f.out::add));
    }
    @Test void recoveryDoesNotDisruptAnExistingNativeCursorTransactionToRestoreArmor() {
        var f=falling(true);var recovery=new Recovery(f.tiers);var run=f.owner();recovery.begin(f.ctx);
        f.s.self.onGround=true;f.s.self.gliding=false;f.s.mace.inventoryBusy=true;f.s.inv.cursorEmpty=false;
        for(int tick=0;tick<40;tick++){
            f.s.tick=tick;f.out.clear();assertFalse(recovery.tick(run,f.ctx,f.out::add));
            assertTrue(f.out.stream().noneMatch(in->in.get(Channel.MOUSE_R)==Button.CLICK||in.has(Channel.HOTBAR)));
        }
        assertTrue(f.s.mace.inventoryBusy);assertFalse(f.s.inv.cursorEmpty);
    }
    @Test void actualGroundOrWaterContactWithoutAnOutstandingArmorAttemptCompletesNormally() {
        for(boolean water:new boolean[]{false,true}){
            var f=falling(true);var recovery=new Recovery(f.tiers);recovery.begin(f.ctx);
            f.s.tick=1;f.s.self.onGround=!water;f.s.self.inWater=water;f.s.self.gliding=false;f.s.mace.wearingElytra=false;
            assertTrue(recovery.tick(f.owner(),f.ctx,f.out::add));
        }
    }
}
