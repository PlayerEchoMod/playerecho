package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Actual ordinary macro entry, real pre-MAIN AirSmash, real task recovery, actual Arbiter grants. */
class FollowReflexEdgesTest {
    private static FollowReturnReflexTest falling(boolean defending,double distance,boolean reachable,boolean sprinting) {
        var rig=new FollowReturnReflexTest();var s=rig.f.s;
        s.tick=1;s.combatDefendOnly=defending;s.self.gliding=false;s.mace.wearingElytra=false;
        s.self.pos=new Vec3(0,5,0);s.self.eye=new Vec3(0,6.62,0);s.self.vel=new Vec3(0,-.2,0);
        s.self.fallDistance=5;s.self.sprinting=sprinting;s.self.attackProgress=1;
        s.inv.selected=0;s.mace.spear=-1;s.mace.others.clear();
        var target=s.target();target.id=2;target.pos=new Vec3(0,5,distance);target.eye=new Vec3(0,6.62,distance);
        target.dist=distance;target.visible=true;target.inReach=target.crosshair=reachable;
        return rig;
    }
    private static List<Intent> frame(FollowReturnReflexTest rig,AirSmash reflex,SkillRun owner) {
        rig.f.out.clear();reflex.tick(owner,rig.f.ctx,rig.f.out::add);
        rig.slot.tick(rig.mounted,rig.f.ctx,rig.f.out::add);
        var arb=new Arbiter();arb.resolve(rig.f.s.tick,rig.f.out,List.of(owner,rig.mounted),false);
        return List.copyOf(arb.granted());
    }
    private static SkillRun owner(AirSmash reflex) { return new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.IDLE); }

    @Test void validSpearCrosshairMustNotBecomeAMaceClickBeyondTheMacesPhysicalReachDuringReturn() {
        var rig=falling(true,4.2,false,false);var s=rig.f.s;
        s.mace.spear=1;s.inv.selected=1;s.mace.spearCrosshair=true;s.mace.spearReach=4.625;s.self.mainHandClass="spear";
        double collisionDistance=s.target().nearestPoint(s.self.eye,0).sub(s.self.eye).length();
        assertTrue(collisionDistance>3&&collisionDistance<4.625,"source spear reach is legitimate; the swapped mace is the problem");
        assertTrue(rig.slot.returnRecovery(s));assertNull(AirSmash.pick(s));
        var reflex=rig.reflex().sameTick(q->1);var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertFalse(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK
                &&i.get(Channel.HOTBAR) instanceof HotbarSlot slot&&slot.slot()==s.mace.mace),"valid source-spear crosshair cannot certify the newly selected mace's reach");
        assertTrue(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK
                &&i.get(Channel.HOTBAR) instanceof HotbarSlot slot&&slot.slot()==s.mace.spear),"keep the legitimate same-source spear hit instead of suppressing it");
    }

    @Test void spamOutsidePhysicalReachCannotStartANewReturnDefenceClick() {
        var rig=falling(true,4.2,false,false);rig.f.h.override("strike.style","spam");
        assertNull(AirSmash.pick(rig.f.s));assertTrue(rig.slot.returnRecovery(rig.f.s));
        var reflex=rig.reflex();var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertFalse(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK),"return preview must not turn visible-within-five spam into a new out-of-reach attack");
    }

    // 回放修复 0952f0a5（11-04 移植）：每次空砸都要客户端准星在目标上，spam 不再在触及外盲点
    @Test void ordinaryCombatSpamNoLongerClicksOutsideReach() {
        var rig=falling(false,4.2,false,false);rig.f.h.override("strike.style","spam");
        var reflex=rig.reflex();var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertFalse(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK));
    }

    @Test void aRealReachableSurvivalHitCannotClaimRecoveryMoveForCritSprintPreparation() {
        var rig=falling(true,2,true,true);
        assertNotNull(AirSmash.pick(rig.f.s));assertFalse(AirSmash.lastChance(rig.f.s,rig.f.s.target()));
        var reflex=rig.reflex();var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertTrue(rig.f.out.stream().anyMatch(i->i.owner()!=owner&&i.has(Channel.MOVE_PLANAR)),"actual recovery must really submit competing MOVE");
        assertFalse(grants.stream().anyMatch(i->i.owner()==owner&&i.has(Channel.MOVE_PLANAR)),"crit-only stop-W preparation cannot take the recovering owner's flight movement");
        assertTrue(grants.stream().anyMatch(i->i.owner()!=owner&&i.has(Channel.MOVE_PLANAR)),"preserve actual recovery MOVE, not merely a physical-hit plan");
        assertTrue(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK),"use the physically reachable survival swing without stopping the recovery movement");
    }

    @Test void actualReachableFallingMaceClickStillWinsWithoutTheSprintPreparation() {
        var rig=falling(true,2,true,false);var reflex=rig.reflex();var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertTrue(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK));
        assertTrue(grants.stream().noneMatch(i->i.owner()==owner&&i.has(Channel.MOVE_PLANAR)));
        assertTrue(grants.stream().anyMatch(i->i.owner()!=owner&&i.has(Channel.MOVE_PLANAR)));
    }

    @Test void aSpearSourceCanStillSwapToMaceWhenTheMaceActuallyReaches() {
        var rig=falling(true,2,true,false);var s=rig.f.s;
        s.mace.spear=1;s.inv.selected=1;s.mace.spearCrosshair=true;s.mace.spearReach=4.625;s.self.mainHandClass="spear";
        var reflex=rig.reflex().sameTick(q->1);var owner=owner(reflex);var grants=frame(rig,reflex,owner);
        assertTrue(grants.stream().anyMatch(i->i.owner()==owner&&i.get(Channel.MOUSE_L)==Button.CLICK
                &&i.get(Channel.HOTBAR) instanceof HotbarSlot slot&&slot.slot()==s.mace.mace));
    }
}
