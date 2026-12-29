package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DivePlanExactTest {
    static List<Snapshot> grid() {
        var result=new ArrayList<Snapshot>();int row=0;
        for(double origin:new double[]{0,-10587333})for(int tier:new int[]{0,2,3})for(int motion=0;motion<3;motion++)
            for(double height:new double[]{2,8,24})for(int velocity=0;velocity<3;velocity++)for(double dx:new double[]{-24,-8,8}) {
                var s=new Snapshot();var t=new Snapshot.EnemyView();t.id=1;t.visible=true;
                t.pos=new Vec3(origin,3,origin+7);t.eye=t.pos.add(new Vec3(0,motion==2?.55:1.62,0));
                t.estVel=motion==0?Vec3.ZERO:motion==1?new Vec3(.12,.2,-.2):new Vec3(-.18,-.3,.17);
                t.onGround=motion==0;t.gliding=motion==2;t.viewDelay=(row&1)==0?0:4;
                s.targets.add(t);s.predictTier=tier;s.self.pos=t.pos.add(new Vec3(dx,height,2));
                s.self.eye=s.self.pos.add(new Vec3(0,1.62,0));
                s.self.vel=velocity==0?Vec3.ZERO:velocity==1?new Vec3(.7,-.8,.1):new Vec3(1.6,.6,-.4);
                s.self.pitch=(float)(velocity==0?-30:velocity==1?45:80);s.self.yaw=(float)((row%4)*90-180);
                s.self.fallDistance=row%7;s.mace.groundY=row%3==0?Double.NaN:row%3==1?3:1;
                result.add(s);row++;
            }
        return result;
    }
    private static void bits(double a,double b,String field) {if(a!=b)assertEquals(a,b,1e-9,field);}
    private static void equal(DivePlanReference.Result a,DivePlan.Result b) {
        assertEquals(a.ok(),b.ok());assertEquals(a.swapNow(),b.swapNow());assertEquals(a.swapIn(),b.swapIn());assertEquals(a.beyond(),b.beyond());
        if (a.ok()) {
            assertNotNull(b.touch());
            assertTrue(b.touch().descent() > 1.5);
            assertTrue(b.touch().falling() > 0 && b.touch().falling() <= DivePlan.FALL_TICKS);
            assertTrue(b.touch().swap() >= b.swapIn());
        } else assertNull(b.touch());
        bits(a.pitch(),b.pitch(),"pitch");bits(a.yaw(),b.yaw(),"yaw");bits(a.score(),b.score(),"score");
        bits(a.nowScore(),b.nowScore(),"nowScore");bits(a.miss(),b.miss(),"miss");
    }
    @Test void everyResultComponentMatchesFrozenReferenceBitsAcrossFixedGeometryMotionAndPredictionGrid() {
        int index=0;
        for(var s:grid()) {
            int g=1+index%4,boost=index%3==0?0:index%3==1?9:30,minSwap=index%5, want=(index&1)==0?1:4;
            equal(DivePlanReference.plan(s,g,minSwap,boost,s.self.pitch,want),DivePlan.plan(s,g,minSwap,boost,s.self.pitch,want));
            equal(DivePlanReference.plan(s,g,0,0,-0.0,1),DivePlan.plan(s,g,0,0,-0.0,1));
            if(index%8==0)for(int ahead:new int[]{0,3,8})
                equal(DivePlanReference.planAfter(s,ahead,-20,boost,g),DivePlan.planAfter(s,ahead,-20,boost,g));
            index++;
        }
        assertEquals(486,index);
    }
    @Test void standaloneContactPreservesBitsAndItsReturnedArraysNeverAliasOtherCalls() {
        int index=0;
        for(var s:grid()) {
            var p=s.self.pos;var v=s.self.vel;
            double[] st={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),s.self.fallDistance,s.self.yaw};
            double[] expected=DivePlanReference.contact(s,st,index%5,1+index%4,s.self.pitch);
            double[] actual=DivePlan.contact(s,st,index%5,1+index%4,s.self.pitch);
            bits(expected[0],actual[0],"contact score");bits(expected[1],actual[1],"contact miss");
            double score=actual[0],miss=actual[1];
            double[] other=DivePlan.contact(s,st,0,1,0);assertNotSame(actual,other);
            bits(score,actual[0],"retained score");bits(miss,actual[1],"retained miss");index++;
        }
    }
    @Test void newCallReadsEditedSnapshotAndDoesNotReuseAnotherPlanOrTarget() {
        var s=grid().get(111);
        DivePlan.plan(s,2,0,10,15,4);
        s.target().pos=s.target().pos.add(new Vec3(19,-2,-7));s.target().eye=s.target().pos.add(new Vec3(0,1.62,0));
        s.target().viewDelay=9;s.target().estVel=new Vec3(.4,-.2,0);s.target().onGround=false;
        s.self.vel=new Vec3(-.1,-1.8,.3);s.mace.groundY=-20;
        equal(DivePlanReference.plan(s,3,1,3,35,1),DivePlan.plan(s,3,1,3,35,1));
        equal(DivePlanReference.planAfter(s,3,-35,0,2),DivePlan.planAfter(s,3,-35,0,2));
    }
}
