package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.mace.FollowLift;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RescueFlightRebindTest {
    private static SkillRun pilot(){return new SkillRun(new FollowLift(null,null),null,Band.COMMAND,0,0,Situation.IDLE);}
    private static Intent move(SkillRun owner){return Intent.of(owner).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false).plan(MoveGuard.Plan.flight("route")).motor(Intent.Motor.FLIGHT_CONTROL);}
    private static Intent look(SkillRun owner){return Intent.of(owner).put(Channel.LOOK,Aim.steady(new Vec3(10,0,0)));}
    @Test void oldWorldRescueWaitsForTheNewPilotWithoutDiscardingAnInventoryTransaction(){
        assertEquals(ElytraNet.Rebind.WAIT_PILOT,ElytraNet.rebindDecision(true,false,Long.MAX_VALUE));
        assertEquals(ElytraNet.Rebind.TRANSACTION,ElytraNet.rebindDecision(true,true,0));
        assertEquals(ElytraNet.Rebind.TRANSACTION,ElytraNet.rebindDecision(true,true,Long.MAX_VALUE));
        assertEquals(ElytraNet.Rebind.RESUME,ElytraNet.rebindDecision(true,false,0));
        assertEquals(ElytraNet.Rebind.RESUME,ElytraNet.rebindDecision(true,false,1));
        assertEquals(ElytraNet.Rebind.WAIT_PILOT,ElytraNet.rebindDecision(true,false,2));
        assertEquals(ElytraNet.Rebind.WAIT_PILOT,ElytraNet.rebindDecision(true,false,-1));
        assertEquals(ElytraNet.Rebind.RESCUE,ElytraNet.rebindDecision(false,false,0));
        assertEquals(ElytraNet.Rebind.RESCUE,ElytraNet.rebindDecision(false,true,0));
    }
    @Test void onlyActuallyGrantedLookAndFlightKeysFromTheSameControllerProduceAResumeProof(){
        var run=pilot();var other=pilot();var keys=move(run);var aim=look(run);
        assertTrue(InputWriter.flightControlGranted(List.of(keys,aim)));
        assertFalse(InputWriter.flightControlGranted(List.of(keys)));
        assertFalse(InputWriter.flightControlGranted(List.of(aim)));
        assertFalse(InputWriter.flightControlGranted(List.of(keys,look(other))),"same skill name is not the same granted controller");
        assertFalse(InputWriter.flightControlGranted(List.of(Intent.of(run).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false),aim)));
        assertFalse(InputWriter.flightControlGranted(List.of(Intent.of(run).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false).plan(MoveGuard.Plan.flight("followLift")),aim)));
        // Simulate arbitration: the requested pilot LOOK lost to another controller, so only its movement is granted.
        assertFalse(InputWriter.flightControlGranted(List.of(keys,look(other))));
    }
}
