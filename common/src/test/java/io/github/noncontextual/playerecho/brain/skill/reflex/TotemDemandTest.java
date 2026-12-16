package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TotemDemandTest {
    private static ProfParams params(double lethal,double safe,double margin) {
        return new ProfParams() {
            public int tier(){return -1;} public String method(){return "legacy";} public Dist dist(String key){return null;}
            public double num(String key,double fallback){return switch(key){case "lethalFloor"->lethal;case "safeFloor"->safe;case "safeMargin"->margin;default->fallback;};}
        };
    }
    private static HabitView habit(double line) {
        return new HabitView(){public double num(String key,double fallback){return key.equals("offhand.totemAt")?line:fallback;}public String str(String key,String fallback){return fallback;}};
    }
    @Test void configuredFallbackAndFloatBoundaryAreSharedWithoutHardcodedLegacySix() {
        var profile=params(7.25,12.5,2.75);
        assertTrue(TotemDemand.wants(7.25f,4,false,profile,null));
        assertFalse(TotemDemand.wants(Math.nextUp(7.25f),4,false,profile,null));
        assertTrue(TotemDemand.wants(1f+8f,4,false,profile,habit(9)));
        assertFalse(TotemDemand.wants(Math.nextUp(9f),4,false,profile,habit(9)));
        assertTrue(TotemDemand.wants(11,11,false,profile,habit(9)),"the latest observed single-hit loss overrides the habit");
        assertFalse(TotemDemand.wants(Math.nextUp(11f),11,false,profile,habit(9)));
        assertTrue(TotemDemand.wants(Math.nextDown(12.5f),4,true,profile,null));
        assertFalse(TotemDemand.wants(12.5f,4,true,profile,null),"the original safe boundary is exclusive");
    }
    @Test void extractedPolicyMatchesOriginalFloatEvaluationAcrossConfigAndHabitEdges() {
        for(double configured:new double[]{5.1,6,7.25,10})for(double habitLine:new double[]{5,9,9.0000003,12})
            for(float hit:new float[]{4,8.5f,11})for(boolean off:new boolean[]{false,true}) {
                var profile=params(configured,10,2.0000003);var habits=habit(habitLine);
                float floor=(float)habitLine,lethal=Math.max(floor,hit),safe=Math.max(10f,lethal+(float)2.0000003);
                for(float vitality:new float[]{1,9,lethal,Math.nextUp(lethal),Math.nextDown(safe),safe})
                    assertEquals(vitality<=lethal||off&&vitality<safe,TotemDemand.wants(vitality,hit,off,profile,habits));
            }
    }
    @Test void existingAirborneHotbarTotemUsesTheSameReflexAndMenuDoesNotStealItsInventoryTransaction() {
        var s=new Snapshot();s.self.hp=1;s.self.absorption=8;s.self.maxHit=11;s.self.onGround=false;s.self.gliding=true;
        s.inv.slots.put(ItemIds.TOTEM,2);s.inv.selected=2;s.inv.cursorEmpty=true;
        var skill=new TotemSwap(new OffhandSwap(new Dist.Fixed(0)));
        var run=new SkillRun(skill,null,Band.REFLEX,0,0,null);
        var c=new SkillContext(s,null,params(6,10,2),habit(9),null,Rng.of(new java.util.Random(1)));
        var out=new ArrayList<Intent>();s.descend.screenOpen=true;skill.tick(run,c,out::add);assertTrue(out.isEmpty());
        s.descend.screenOpen=false;skill.tick(run,c,out::add);
        assertEquals(1,out.size());assertEquals(OffhandSwap.F,out.get(0).get(Channel.HOTBAR));
        assertFalse(out.get(0).has(Channel.MOVE_PLANAR));assertFalse(out.get(0).has(Channel.LOOK));
    }

    @org.junit.jupiter.api.Test
    void fallingCountsAsTheHitAboutToLand() {
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(true, false, false, false, false, 40), "on the ground");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, true, false, false, false, 40), "gliding");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, false, true, false, false, 40), "in water");
        org.junit.jupiter.api.Assertions.assertEquals(0f, TotemDemand.fallHit(false, false, false, false, false, 3), "a safe drop");
        org.junit.jupiter.api.Assertions.assertEquals(17f, TotemDemand.fallHit(false, false, false, false, false, 20), "20 blocks = 17 damage");
    }
}
