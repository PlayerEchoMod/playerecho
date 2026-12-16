package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.BrainHost;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Real mounted ground attacks must outrank preparatory hotbar selection in actual arbitration. */
class GroundMountedArbitrationTest {
    @Test void plainHitCanActuallyAttackWithoutThePreparationMount() throws Exception {check(false,false);}
    @Test void groundPreparationMustNotConsumeThePlainHitAttackBundle() throws Exception {check(true,false);}
    @Test void groundPreparationMustNotConsumeTheShieldBreakingAxeBundle() throws Exception {check(true,true);}

    private static void check(boolean prepare,boolean shield) throws Exception {
        var f=new Fix();f.snap.tick=100;f.snap.self.kitClass="mace";f.snap.situation=Situation.IDLE;
        f.snap.inv.slots.put("#mace",2);f.target().crosshair=true;f.target().blocking=shield;
        var profile=HabitDraw.draw(ContentRegistry.load(ContentRegistry.classpath()).unit("null",null),Rng.seeded(110354)).profile();
        profile.override("spacing.hitDistance",3);
        profile.overridePref("mace","groundMelee",1);
        var decision=new EngageSlot(List.of(),null,null,profile);
        Skill attack=shield?new AxeBreak(Fix.AIM):new PlainHit(Fix.AIM);
        String key=attack.id();profile.overridePref("engage",key,1);
        var ground=new MainSlot("engage","engage",List.of(new MainSlot.Candidate(key,attack,Fix.NONE)),profile,s->s.fight.engage());
        // SoldierHost's real relative order is decision, melee, command, ground MainSlot.
        // The omitted intervening legacy movement mounts emit no fixture input here.
        var decisionMount=new BrainHost.Mount(decision,Band.MAIN,null,profile,Rng.seeded(110354));
        var groundMount=new BrainHost.Mount(ground,Band.MAIN,null,profile,Rng.seeded(110355)).gated(()->decision.ground());
        var decisionRun=new SkillRun(decisionMount.skill(),null,decisionMount.band(),0,0,null);
        var groundRun=new SkillRun(groundMount.skill(),null,groundMount.band(),3,0,null);
        var intents=new ArrayList<Intent>();
        decisionMount.skill().tick(decisionRun,new SkillContext(f.snap,null,null,profile,null,decisionMount.rng()),intents::add);
        assertTrue(decision.ground(),"the actual EngageSlot must choose GROUND before opening the ground mount gate");
        if(!prepare)intents.clear();
        assertTrue(groundMount.gate().getAsBoolean());
        groundMount.skill().tick(groundRun,new SkillContext(f.snap,null,null,profile,null,groundMount.rng()),intents::add);
        assertNotNull(ground.current());assertEquals(3,ground.current().regOrder(),"MainSlot must bind its child to the actual later mount order");
        var click=intents.stream().filter(i->i.owner()==ground.current()&&i.get(Channel.MOUSE_L)==Button.CLICK).findFirst().orElseThrow();
        assertEquals(shield?"#axe":"#sword",click.get(Channel.HOTBAR));
        if(prepare)assertTrue(intents.stream().anyMatch(i->i.owner()==decisionRun&&"#sword".equals(i.get(Channel.HOTBAR))),"use actual preparation output, not fabricated conflicting intents");
        var arbiter=new Arbiter();
        arbiter.hotbar(0,v->v instanceof String selector?f.snap.inv.slotOf(selector):v instanceof HotbarSlot slot?slot.slot():-1);
        arbiter.resolve(f.snap.tick,intents,List.of(decisionRun,groundRun),false);
        assertTrue(arbiter.granted().contains(click),"GROUND preparation must not reject the actual "+key+" CLICK bundle; submitted="+intents+" granted="+arbiter.granted());
    }
}
