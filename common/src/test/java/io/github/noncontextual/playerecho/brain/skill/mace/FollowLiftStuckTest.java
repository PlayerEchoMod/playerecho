package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FollowLiftStuckTest {
    final Vec3 o=new Vec3(0,0,0);
    @Test void noPreviousPositionStartsAtZero(){
        assertEquals(0,FollowLift.stuckStep(5,null,o));
    }
    @Test void tenSmallMovesReachTheStuckThreshold(){
        int n=0;Vec3 last=o;
        for(int i=0;i<10;i++){Vec3 now=new Vec3(0,0,.05*(i+1));n=FollowLift.stuckStep(n,last,now);last=now;}
        assertEquals(10,n);assertTrue(n>=FollowLift.STUCK_TICKS);
    }
    @Test void oneRealMoveResetsTheCount(){
        assertEquals(0,FollowLift.stuckStep(6,o,new Vec3(.2,0,0)));
        assertEquals(1,FollowLift.stuckStep(0,o,new Vec3(.05,0,0)));
    }
    @Test void exactlyTheThresholdIsMovement(){
        assertEquals(0,FollowLift.stuckStep(9,o,new Vec3(.08,0,0)));
    }
}
