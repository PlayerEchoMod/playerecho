package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReturnDefenceTest {
    @Test void existingCritPlanIsDiscardedAndOnlyActualClosePlainHitCanRunWithoutChasing() throws Exception {
        var f=new Fix();
        var profile=HabitDraw.draw(ContentRegistry.load(ContentRegistry.classpath()).unit("null",null),Rng.seeded(3)).profile();
        profile.override("spacing.hitDistance",3);
        profile.overridePref("engage","critTiming",1);
        profile.overridePref("engage","sprintHit",0);
        profile.overridePref("engage","plainHit",0);
        var slot=new MainSlot("engage","engage",List.of(
                new MainSlot.Candidate("critTiming",new CritTiming(Fix.AIM),Fix.CRIT),
                new MainSlot.Candidate("sprintHit",new SprintHit(Fix.AIM),Fix.SPRINT),
                new MainSlot.Candidate("plainHit",new PlainHit(Fix.AIM),Fix.NONE)),profile,s->s.fight.engage());
        var mount=new SkillRun(slot,null,Band.MAIN,0,0,null);
        var context=new SkillContext(f.snap,null,null,profile,null,f.rng);
        f.snap.self.attackProgress=0;f.snap.self.sinceSwing=0;
        slot.tick(mount,context,f);
        var old=slot.current();assertNotNull(old);assertEquals("critTiming",old.skill.id());
        f.out.clear();f.snap.tick++;f.snap.combatDefendOnly=true;slot.tick(mount,context,f);
        assertNotNull(slot.current());assertEquals("plainHit",slot.current().skill.id());
        assertTrue(f.out.stream().noneMatch(i->i.has(Channel.MOVE_PLANAR)||i.has(Channel.JUMP)));
        f.out.clear();f.snap.tick++;f.target().inReach=false;f.target().dist=5;slot.tick(mount,context,f);
        assertTrue(f.out.isEmpty(),"returning must not continue a paused attack outside physical reach");
    }

    @Test void plainHitSpacingAndStrafeCannotStealReturnMovementEvenWithCloseEnemy() {
        var f=new Fix();f.snap.combatDefendOnly=true;
        f.habits.nums.put("spacing.hitDistance",1.0);
        var hit=new PlainHit(Fix.AIM);var context=f.ctx(Fix.NONE);var run=hit.start(context);
        hit.tick(run,context,f);
        assertNull(f.get(Channel.MOVE_PLANAR));
        f.out.clear();var strafe=new Strafe();var owner=strafe.start(context);
        long before=Rng.DRAWS[0];strafe.tick(owner,context,f);
        assertTrue(f.out.isEmpty());assertEquals(before,Rng.DRAWS[0]);
    }
}
