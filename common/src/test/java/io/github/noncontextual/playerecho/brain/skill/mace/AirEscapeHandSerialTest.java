package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Controller regression with an outstanding native consumption, not merely a queued click or a grant. */
class AirEscapeHandSerialTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final DirectFlightEscape direct=new DirectFlightEscape(f.tiers,(a,b)->true).flightClear((a,b)->true);
    final SkillRun owner=new SkillRun(direct,Purpose.ESCAPE,Band.ESCAPE,0,0,Situation.ESCAPE);
    AirEscapeHandSerialTest() {
        f.s.targets.clear();f.s.mace.elytraHotbar=2;f.s.mace.firework=3;f.s.mace.rocketStock=f.s.mace.fireworks=32;
        f.s.mace.chestHotbar=5;f.s.mace.groundY=0;f.s.mace.headroom=40;
        f.s.self.pos=new Vec3(0,12,0);f.s.self.eye=new Vec3(0,13.62,0);f.s.self.yaw=0;f.s.self.pitch=-10;
        // 敌压逃生（fix-designs C3）= 避险 ∧ 情境 pressed：夹具的「逃生情境」两样都给
        f.s.situation=Situation.ESCAPE;f.s.need=Need.AVOID;f.s.needTags|=1L<<SituationTags.index("pressed");f.s.hpLow=true;
        f.h.override("airEscape.glide",1);f.h.override("airEat.glide",1);
    }
    static <T>T field(Object owner,String name,Class<T> type) {
        try {var p=owner.getClass().getDeclaredField(name);p.setAccessible(true);return type.cast(p.get(owner));}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    void airborne(boolean wearing,boolean gliding){f.s.self.onGround=false;f.s.self.gliding=gliding;f.s.mace.wearingElytra=wearing;}
    boolean use(){return f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK||i.get(Channel.MOUSE_R)==Button.HOLD);}
    void body(){assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(f.out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));}
    @Test void tridentReleaseRequiresTheActualSelectedChargeInOneInput() {
        var flight = AirEscape.flight((a,b) -> true).flightClear((a,b) -> true);
        var s = f.s;
        f.h.override("tier.glide", 2);
        s.self.onGround = s.mace.wearingElytra = s.mace.riptideWet = true;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.pitch = -50;
        s.mace.riptideSlot = s.inv.selected = 6;
        assertTrue(flight.beginFlight(f.ctx));
        s.self.activeItem = ItemIds.TRIDENT;
        s.self.useTicks = Ballistics.TRIDENT_MIN_USE;
        for (int frame = 0; frame < 4; frame++) {
            s.tick = frame;
            s.self.usingItem = frame != 0;
            s.inv.selected = frame == 1 ? 3 : 6;
            s.self.useTicks = Ballistics.TRIDENT_MIN_USE - (frame == 2 ? 1 : 0);
            f.out.clear();
            assertEquals(AirEscape.Out.RUNNING, flight.tick(owner, f.ctx, f.out::add));
            assertEquals(1, f.out.size());
            var input = f.out.getFirst();
            assertSame(owner, input.owner());
            assertTrue(input.has(Channel.LOOK) && input.has(Channel.MOVE_PLANAR));
            assertEquals(new HotbarSlot(6), input.get(Channel.HOTBAR));
            assertEquals(ItemIds.TRIDENT, input.chargedItem);
            assertEquals(frame == 3 ? Button.RELEASE : Button.HOLD, input.get(Channel.MOUSE_R));
        }
    }
    @Test void pendingPreventsBothGroundEquipAndLostGlideBackupWingUse() {
        for(boolean ground:List.of(false,true)) {
            var flight=AirEscape.flight((a,b)->true).flightClear((a,b)->true);var request=new FireworkRequest();request.submit(0,32,1,false);
            flight.firework(request);airborne(false,false);f.s.self.onGround=ground;f.s.tick=0;
            assertTrue(flight.beginFlight(f.ctx));f.out.clear();assertEquals(AirEscape.Out.RUNNING,flight.tick(owner,f.ctx,f.out::add));
            assertTrue(request.pending());assertFalse(use(),"outstanding firework forbids backup-wing or ground equip USE");body();
        }
    }
    @Test void pendingKeepsLegalWingOpeningAndDoesNotFreezeBodyControl() {
        var flight=AirEscape.flight((a,b)->true).flightClear((a,b)->true);var request=new FireworkRequest();request.submit(0,32,1,false);
        flight.firework(request);airborne(true,false);assertTrue(flight.beginFlight(f.ctx));f.out.clear();flight.tick(owner,f.ctx,f.out::add);
        assertTrue(request.pending());assertFalse(use());body();assertTrue(f.out.stream().anyMatch(i->Boolean.TRUE.equals(i.get(Channel.JUMP))));
    }
    @Test void directTimeoutRetainsAndObservesLedgerBeforeRecoveryEquip() {
        airborne(true,true);var run=direct.start(f.ctx);var request=field(field(direct,"flight",AirEscape.class),"firework",FireworkRequest.class);
        request.submit(199,32,1,true);f.s.mace.rocketStock=31;airborne(false,false);f.s.tick=201;f.out.clear();
        assertEquals(Status.RUNNING,direct.tick(run,f.ctx,f.out::add));assertTrue(direct.recovering());assertTrue(request.pending());assertFalse(use());body();
        f.s.tick=202;f.out.clear();assertEquals(Status.RUNNING,direct.tick(run,f.ctx,f.out::add));assertTrue(request.pending());assertFalse(use());body();
        f.s.self.fireworkBoostLeft=20;f.s.report.consumed="minecraft:firework_rocket";
        boolean resumed=false;for(int n=203;n<210;n++){f.s.tick=n;f.out.clear();direct.tick(run,f.ctx,f.out::add);resumed|=use();f.s.report.consumed=null;}
        assertFalse(request.pending());assertTrue(resumed,"actual settlement unblocks the existing recovery operation");
    }
    @Test void maceEscapeTimeoutMustNotCancelItsLedgerBeforeRecovery() {
        airborne(true,true);var air=new MaceAir(f.tiers).flightClear((a,b)->true);var run=air.beginFromGlide(direct,f.ctx);
        air.tick(run,f.ctx,x->{});assertTrue(air.phase().startsWith("escape"));
        var request=field(air,"elytra",ElytraFlight.class).fireworkRequest();request.submit(199,32,1,true);
        f.s.mace.rocketStock=31;airborne(false,false);f.s.tick=201;f.out.clear();
        assertEquals(Status.RUNNING,air.tick(run,f.ctx,f.out::add));assertEquals("recover",air.phase());
        assertTrue(request.pending(),"recover must preserve the real unresolved consumption instead of resetting its ledger");assertFalse(use());body();
        f.s.tick=202;f.out.clear();air.tick(run,f.ctx,f.out::add);assertTrue(request.pending());assertFalse(use());body();
    }
    @Test void followEscapeCleanupCannotSwapChestOrReleaseOwnerWhileLedgerIsPending() {
        var escape=AirEscape.flight((a,b)->true).flightClear((a,b)->true);var lift=new FollowLift(f.tiers,null).escape(escape);
        var run=new SkillRun(lift,null,Band.COMMAND,0,0,Situation.IDLE);
        f.s.self.onGround=true;f.s.mace.wearingElytra=true;f.s.situation=Situation.IDLE;f.s.need=Need.IDLE;f.s.hpLow=false;
        f.s.lift.wanted=true;f.s.lift.goal=f.s.lift.leader=new Vec3(80,0,0);
        lift.tick(run,f.ctx,x->{});airborne(true,true);f.s.situation=Situation.ESCAPE;f.s.need=Need.AVOID;f.s.hpLow=true;f.s.tick=1;lift.tick(run,f.ctx,x->{});
        assertTrue(lift.escaping());var request=field(escape,"firework",FireworkRequest.class);request.submit(199,32,1,true);
        f.s.mace.rocketStock=31;f.s.tick=202;f.out.clear();lift.tick(run,f.ctx,f.out::add);assertTrue(lift.revoked());
        f.s.self.onGround=true;f.s.self.gliding=false;
        for(int n=203;n<=207;n++){f.s.tick=n;f.out.clear();lift.tick(run,f.ctx,f.out::add);assertTrue(request.pending());assertTrue(lift.active());assertFalse(use(),"pending cleanup must not issue chest USE at tick "+n);}
    }
}
