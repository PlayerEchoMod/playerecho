package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReturnMacroTest {
    @Test void activeAirRunKeepsItsOwnerThroughRecoveryAndDoesNotResumeWhenPermissionChangesBack() {
        var f=new MaceSkillsTest();var air=new MaceAir(f.tiers);
        f.h.override("mace.opener.ground",0);f.h.override("mace.pursueWeight",0);f.h.override("mace.opener.windJump",1);
        f.h.override("tier.windThrow",3);f.h.override("engage.air",1);
        var slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.WIND_HEIGHT.key,air.entry(MaceAir.Lift.WIND_HEIGHT),"windJump")),air,null,null);
        var mount=new SkillRun(slot,null,Band.MAIN,0,0,null);
        slot.decide(f.ctx,mount);assertTrue(slot.busy(),"fixture must actually start a real wind macro");
        slot.tick(mount,f.ctx,f.out::add);
        var owner=f.out.stream().filter(i->i.has(Channel.MOVE_PLANAR)).findFirst().orElseThrow().owner();
        f.s.tick++;f.s.self.onGround=false;f.s.self.pos=new Vec3(0,10,0);f.s.self.vel=new Vec3(0,-.3,0);
        f.s.combatDefendOnly=true;f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        assertTrue(slot.busy());assertTrue(slot.state().contains("taskRecover"));
        assertTrue(f.out.stream().anyMatch(i->i.owner()==owner&&i.has(Channel.MOVE_PLANAR)));
        f.s.combatDefendOnly=false;f.s.tick+=401;f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        assertTrue(slot.busy(),"elapsed recovery attempt budget is not an airborne completion");
        assertTrue(slot.state().contains("taskRecover"));
        assertTrue(f.out.stream().allMatch(i->i.owner()==owner));
        f.s.self.onGround=true;f.s.self.pos=Vec3.ZERO;f.s.tick++;f.out.clear();slot.tick(mount,f.ctx,f.out::add);
        assertFalse(slot.busy(),"actual ground completion releases the old macro, never resumes its launch");
    }

    @Test void newEntriesAreBlockedWithoutRollingTheUsualOpenerLottery() {
        var f=new MaceSkillsTest();var air=new MaceAir(f.tiers);
        var slot=new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.WIND_HEIGHT.key,air.entry(MaceAir.Lift.WIND_HEIGHT),"windJump")),air,null,f.h);
        var owner=new SkillRun(slot,null,Band.MAIN,0,0,null);
        f.s.combatDefendOnly=true;long draws=Rng.DRAWS[0];slot.tick(owner,f.ctx,f.out::add);
        assertFalse(slot.busy());assertTrue(slot.ground());assertTrue(slot.picks().isEmpty());assertEquals(draws,Rng.DRAWS[0]);
    }

    @Test void alreadyStartedLungeStopsBeforeAnotherImpulseWithoutCancellingReturn() {
        var f=new MaceSkillsTest();f.s.mace.spear=8;f.s.mace.lunge=3;f.s.mace.fed=true;
        var skill=new LungeChase(f.tiers);var run=skill.start(f.ctx);
        f.s.combatDefendOnly=true;assertFalse(skill.ready(f.ctx));
        assertEquals(Status.FAILURE,skill.tick(run,f.ctx,f.out::add));
        assertTrue(f.out.stream().noneMatch(i->i.has(Channel.MOVE_PLANAR)||i.has(Channel.MOUSE_L)||i.has(Channel.JUMP)));
    }
}
