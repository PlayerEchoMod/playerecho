package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GroundSwordPolicyTest {
    private static HabitView habit(String preference) {
        return new HabitView(){public double num(String key,double fallback){return key.equals("cooldownTarget")?.9:fallback;}
            public String str(String key,String fallback){return key.equals("mace.groundWeapon")?preference:fallback;}};
    }
    @Test void existingSwordWinsOrdinaryMeleeEvenForAnOldStoredMaceOrAxePreference() {
        var s=new Snapshot();s.self.kitClass="mace";s.self.onGround=true;
        s.inv.slots.put("#mace",0);s.inv.slots.put("#axe",1);s.inv.slots.put("#sword",4);
        for(String preference:new String[]{"mace","axe","sword"}) {
            var c=new SkillContext(s,null,null,habit(preference),null,Rng.seeded(7));
            assertEquals("#sword",MeleeSkill.mainWeapon(c));assertEquals("sword",MeleeSkill.weaponClass(c));
            s.self.onGround=false;assertEquals("#sword",MeleeSkill.mainWeapon(c),"an ordinary jumping sword crit must not switch back to a mace mid-move");s.self.onGround=true;
        }
    }
    @Test void noSwordKeepsExistingMacePreferenceAndTheOriginalAvailableWeaponFallbacks() {
        var s=new Snapshot();s.self.kitClass="mace";s.inv.slots.put("#mace",0);s.inv.slots.put("#axe",1);
        var mace=new SkillContext(s,null,null,habit("mace"),null,Rng.seeded(1));
        var axe=new SkillContext(s,null,null,habit("axe"),null,Rng.seeded(1));
        // P-105（作者 11-13「破甲秒切才拿，地面用剑 / 斧」）：有斧时抽到锤的兵地面也拿斧；只剩锤才拿锤
        assertEquals("#axe",MeleeSkill.mainWeapon(mace));assertEquals("#axe",MeleeSkill.mainWeapon(axe));
        s.inv.slots.remove("#axe");assertEquals("#mace",MeleeSkill.mainWeapon(axe));
        s.inv.slots.remove("#mace");assertNull(MeleeSkill.mainWeapon(mace));
    }
    @Test void shieldBreakingStillRequestsTheExistingAxeWhenOrdinaryMeleeWouldChooseSword() {
        var f=new Fix();f.snap.self.kitClass="mace";f.snap.inv.slots.put("#mace",2);f.target().blocking=true;
        var c=new SkillContext(f.snap,null,Fix.AIM,habit("mace"),null,Rng.seeded(4));var breaker=new AxeBreak(Fix.AIM);
        assertEquals("#sword",MeleeSkill.mainWeapon(c));assertTrue(breaker.ready(c));
        breaker.tick(breaker.start(c),c,f);assertEquals("#axe",f.get(Channel.HOTBAR));
    }
}
