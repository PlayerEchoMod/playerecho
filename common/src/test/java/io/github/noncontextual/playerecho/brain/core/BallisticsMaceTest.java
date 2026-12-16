package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BallisticsMaceTest {
    @Test void smashSegmentsMatchVanilla() {
        double[] distances={1.5,3,5,8,11,20}, bonus={0,12,16,22,25,34};
        for(int i=0;i<distances.length;i++) {
            assertEquals(bonus[i],Ballistics.maceBonus(distances[i],0),1e-10);
            assertEquals(bonus[i]+(distances[i]>1.5?2.5*distances[i]:0),Ballistics.maceBonus(distances[i],5),1e-10);
        }
    }
    @Test void fireworkConvergesToLookTimesOnePointSeven() {
        for(Vec3 look:new Vec3[]{new Vec3(1,0,0),new Vec3(0,1,0),Ballistics.direction(37,-35)}) {
            double[] v={.2,-.4,.7};
            for(int t=1;t<=10;t++) {
                Ballistics.fireworkStep(v,look);
                double decay=Math.pow(.5,t);
                assertEquals(1.7*look.x()+(.2-1.7*look.x())*decay,v[0],1e-12);
                assertEquals(1.7*look.y()+(-.4-1.7*look.y())*decay,v[1],1e-12);
                assertEquals(1.7*look.z()+(.7-1.7*look.z())*decay,v[2],1e-12);
            }
        }
    }
    @Test void bonusIsNotAttackCooldownScaled() {
        assertEquals(52.5,Ballistics.maceBonus(11,5));
        assertEquals(0,Ballistics.maceBonus(0,5));
    }
    @Test void criticalMultipliesTheItemSmashBonusBeforeArmor() {
        assertEquals(26.5356,Ballistics.smashVsNetherite(11,5,0),1e-5);
    }
    @Test void armorSwapUsesTheSameFreeFallRecurrenceAsDescend() {
        for(double start:new double[]{.6,0,-.8,-1.7}){
            double height=30,vy=start;
            for(int tick=1;tick<=30;tick++){
                height=Math.max(0,height+vy);vy=(vy-.08)*.98;
                assertEquals(height,Ballistics.heightAfter(30,start,tick),1e-12);
                if(height==0){assertEquals(tick,Ballistics.ticksToLand(30,start));break;}
            }
        }
    }
}
