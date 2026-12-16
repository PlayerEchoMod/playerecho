package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Simulated native perception receipts through the real direct skill and its shared continuation, not direct manager entry. */
class EscapeMealContinuationTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final DirectFlightEscape skill=new DirectFlightEscape(f.tiers,(a,b)->true).flightClear((a,b)->true);
    final MaceAir air=new MaceAir(f.tiers).flightClear((a,b)->true);
    final FollowLift lift=new FollowLift(f.tiers,null);
    final FlightContinuation continuation=new FlightContinuation(air,lift,s->new FlightContinuation.Plan(
            List.of(new Vec3(12,16,0),new Vec3(64,16,0),new Vec3(80,0,0)),new Vec3(0,0,0))).flightClear((a,b)->true);
    final Object task=new Object();
    EscapeMealContinuationTest(){
        air.continuation(continuation);lift.continuation(continuation);skill.continuation(continuation);
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.mace.wearingElytra=f.s.mace.elytraUsable=true;
        f.s.self.pos=new Vec3(0,12,0);f.s.self.eye=new Vec3(0,13.62,0);f.s.self.yaw=180;f.s.self.pitch=-10;
        f.s.mace.elytraHotbar=2;f.s.mace.firework=3;f.s.mace.rocketStock=f.s.mace.fireworks=32;
        f.s.mace.groundY=f.s.mace.targetGroundY=0;f.s.mace.chestHotbar=5;
        f.s.lift.taskKey=task;f.s.lift.contextKey=new Object();f.s.lift.lifeKey=new Object();
        f.s.situation=Situation.ESCAPE;f.s.need=Need.AVOID;f.s.hpLow=true;f.s.self.hp=6;
    }
    void step(SkillRun run,long tick){f.s.tick=tick;f.out.clear();assertEquals(Status.RUNNING,skill.tick(run,f.ctx,f.out::add));}
    SkillRun depart(boolean food){
        if(food)f.s.inv.slots.put(ItemIds.HEAL,4);
        var run=skill.start(f.ctx);step(run,0);
        assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK&&new HotbarSlot(3).equals(i.get(Channel.HOTBAR))));
        f.s.self.pos=new Vec3(0,12,-10);f.s.self.eye=new Vec3(0,13.62,-10);
        f.s.mace.rocketStock=31;f.s.report.consumed="minecraft:firework_rocket";f.s.self.fireworkBoostLeft=20;
        step(run,1);f.s.report.consumed=null;return run;
    }
    void assertOwnedLowHealthRoute(SkillRun run,long next){
        assertTrue(continuation.owns(run),"phase completion must enter the existing manager under the original run");
        assertTrue(continuation.from(FlightContinuation.Source.DIRECT));assertFalse(skill.recovering());
        step(run,next);assertEquals(FlightContinuation.Mode.AIR_ROUTE,continuation.mode());
        assertTrue(f.s.hpLow);assertFalse(FlightContinuation.combatReady(f.s,f.ctx));assertFalse(continuation.combat());
        assertTrue(continuation.owns(run));assertSame(task,f.s.lift.taskKey);assertEquals(300,continuation.deadline());
        assertFalse(lift.escaping(),"a low-health route must not restart the same distant threat escape inside its borrowed body");
        assertTrue(f.out.stream().anyMatch(i->i.has(Channel.LOOK)));assertTrue(f.out.stream().anyMatch(i->i.has(Channel.MOVE_PLANAR)));
        assertTrue(f.out.stream().allMatch(i->i.owner()==run));
        step(run,301);assertNotEquals(FlightContinuation.Mode.AIR_ROUTE,continuation.mode());
        assertTrue(continuation.owns(run),"original deadline stops propulsion, never releases an airborne owner");assertEquals(300,continuation.deadline());
    }
    @Test void actualMealReceiptBelowHealExitReturnsToCurrentRouteOnlyAfterPressureEnds(){
        var run=depart(true);assertFalse(continuation.active());
        f.s.self.usingItem=f.s.self.activeConsumable=true;f.s.self.activeItem=ItemIds.GOLDEN_APPLE;
        step(run,2);assertFalse(continuation.active());assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.HOLD));
        f.s.self.usingItem=f.s.self.activeConsumable=false;f.s.self.activeItem=null;f.s.self.ate=ItemIds.GOLDEN_APPLE;f.s.self.hp=10;
        var enemy=f.s.target();var old=enemy.pos;enemy.pos=new Vec3(0,12,-9);
        step(run,3);assertFalse(continuation.active(),"actual meal alone cannot end ongoing nearby pressure");
        enemy.pos=old;step(run,4);assertOwnedLowHealthRoute(run,5);
    }
    @Test void realBorrowedRouteHelperDoesNotRestartEscapeForTheSameDistantVisibleEnemy(){
        lift.escape(AirEscape.flight((a,b)->true).flightClear((a,b)->true));
        var run=depart(true);f.s.self.usingItem=f.s.self.activeConsumable=true;f.s.self.activeItem=ItemIds.GOLDEN_APPLE;
        step(run,2);assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.HOLD));
        f.s.self.usingItem=f.s.self.activeConsumable=false;f.s.self.activeItem=null;f.s.self.ate=ItemIds.GOLDEN_APPLE;f.s.self.hp=10;
        step(run,3);assertOwnedLowHealthRoute(run,4);
    }
    @Test void noFoodAfterRealSeparationCanReturnToAnchorWithoutClaimingCombatHealth(){
        var run=depart(false);assertOwnedLowHealthRoute(run,2);
    }
}
