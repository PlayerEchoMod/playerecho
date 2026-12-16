package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GroundSwordAirSelectionTest {
    @Test void theEngageAirWeaponSelectorStillKeepsItsRealMaceWithSwordAndBreachAlsoPresent() {
        var s=new Snapshot();s.self.kitClass="mace";s.mace.mace=0;s.mace.sword=1;s.mace.axe=2;s.mace.maceBreach=4;
        s.inv.slots.put("#mace",0);s.inv.slots.put("#sword",1);s.inv.slots.put("#axe",2);
        var h=new HabitView(){public double num(String key,double fallback){return fallback;}public String str(String key,String fallback){return key.equals("mace.groundWeapon")?"mace":fallback;}};
        assertEquals("#sword",MeleeSkill.mainWeapon(new SkillContext(s,null,null,h,null,Rng.seeded(1))));
        assertEquals(0,io.github.noncontextual.playerecho.brain.skill.MaceKit.airWeapon(s.mace),"ordinary melee priority must not replace the independent mace-first selector used by Engage's air plan");
    }
}
