package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.assign.MaceDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaceGroundTest {
    @Test void c5UsesTheKitPreferenceAndDrawsAnActualMaceCadence() {
        var h=MaceDraw.draw(HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7),Rng.seeded(8)).profile();
        var s=new Snapshot();s.self.kitClass="mace";s.inv.slots.put("#mace",0);s.inv.slots.put("#axe",1);
        var c=new SkillContext(s,null,null,h,null,Rng.seeded(9));
        h.override("mace.groundWeapon","mace");
        // P-105（作者 11-13）：有斧时地面拿斧；只有锤的兵才拿锤砍，出手节奏按锤抽
        assertEquals("#axe",MeleeSkill.weapon(c));s.inv.slots.remove("#axe");
        assertEquals("#mace",MeleeSkill.weapon(c));assertEquals("mace",MeleeSkill.weaponClass(c));
        var plain=new PlainHit(Fix.AIM);var run=plain.start(c);
        assertTrue(run.has(MeleeSkill.K));assertTrue(run.param(MeleeSkill.K)>=12 && run.param(MeleeSkill.K)<=60);
        s.inv.slots.remove("#mace");s.inv.slots.put("#axe",1);assertEquals("#axe",MeleeSkill.weapon(c));
        s.self.kitClass="soldier";s.inv.slots.put("#sword",4);assertEquals("#sword",MeleeSkill.weapon(c));
    }
}
