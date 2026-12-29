package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.mace.MaceSkillsTest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unknown support is not evidence that the body has already reached a landing flare threshold. */
class RecoveryUnknownTerrainTest {
    @Test void unresolvedHeightDoesNotPermanentlyLatchLandingFlareAfterARealHighGroundPlanBecomesAvailable() {
        var f=new MaceSkillsTest();f.s.targets.clear();
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(0,90,0);f.s.self.eye=new Vec3(0,90.4,0);
        f.s.self.vel=new Vec3(.8,-.4,0);f.s.self.pitch=8;
        f.s.mace.wearingElytra=true;f.s.mace.elytraHotbar=-1;f.s.mace.groundY=Double.NaN;
        var recovery=new Recovery(f.tiers);assertEquals(Recovery.Method.ELYTRA,recovery.begin(f.ctx));
        assertFalse(recovery.tick(f.owner(),f.ctx,f.out::add));
        // A later real probe resolves ground far below, with no ahead obstacle.
        f.s.tick=4;f.s.mace.groundY=0;f.s.descend.aheadBlocked=false;f.out.clear();
        assertFalse(recovery.tick(f.owner(),f.ctx,f.out::add));
        var aim=(Aim)f.out.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        var delta=aim.at().sub(f.s.self.eye);
        double pitch=Ballistics.pitchTo(delta.x(),delta.y(),delta.z());
        assertTrue(pitch>=0,"a high valid landing plan must descend instead of retaining the unknown-ground flare, pitch="+pitch);
    }
    /** AC-AIR-HANDBACK-1（TODO 4zag）：目标丢了的落地保护朝首领滑，不沿当前朝向滑出去 */
    @Test void withoutATargetTheGlideTurnsTowardTheLeader() {
        var f=new MaceSkillsTest();f.s.targets.clear();
        f.s.self.onGround=false;f.s.self.gliding=true;f.s.self.pos=new Vec3(0,90,0);f.s.self.eye=new Vec3(0,90.4,0);
        f.s.self.vel=new Vec3(0,-.4,.8);f.s.self.yaw=0;f.s.self.pitch=8;
        f.s.mace.wearingElytra=true;f.s.mace.elytraHotbar=-1;f.s.mace.groundY=60;
        f.s.lift.leader=new Vec3(-40,64,0);
        var recovery=new Recovery(f.tiers);assertEquals(Recovery.Method.ELYTRA,recovery.begin(f.ctx));
        recovery.tick(f.owner(),f.ctx,f.out::add);
        var aim=(Aim)f.out.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        var delta=aim.at().sub(f.s.self.eye);
        assertTrue(delta.x()<-Math.abs(delta.z()),"heading -x toward the leader, not +z along the old yaw: "+delta);
        f.s.lift.leader=null;f.out.clear();
        assertNull(Landing.home(f.s),"no leader and no anchor: keeps the current heading");
    }

    private static double firstPitch(double ground, double y, boolean ahead) {
        var f=glider(ground,y,ahead);
        var recovery=new Recovery(f.tiers);assertEquals(Recovery.Method.ELYTRA,recovery.begin(f.ctx));recovery.tick(f.owner(),f.ctx,f.out::add);
        var aim=(Aim)f.out.stream().filter(i->i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        var delta=aim.at().sub(f.s.self.eye);return Ballistics.pitchTo(delta.x(),delta.y(),delta.z());
    }
    private static MaceSkillsTest glider(double ground, double y, boolean ahead) {
        var f=new MaceSkillsTest();f.s.targets.clear();f.s.self.onGround=false;f.s.self.gliding=true;
        f.s.self.pos=new Vec3(0,y,0);f.s.self.eye=new Vec3(0,y+.4,0);f.s.self.vel=new Vec3(.8,-1,0);
        f.s.mace.wearingElytra=true;f.s.mace.elytraHotbar=-1;f.s.mace.wind=-1;f.s.mace.groundY=ground;f.s.descend.aheadBlocked=ahead;
        return f;
    }
    @Test void aKnownNearSurfaceStillGetsTheOriginalProtectiveFlare() {
        assertEquals(Ballistics.FLARE_PITCH,firstPitch(0,2,false),.00001);
    }
    @Test void aRealAheadObstacleStillGetsTheOriginalProtectiveFlareWithoutKnownHeight() {
        assertEquals(Ballistics.FLARE_PITCH,firstPitch(Double.NaN,90,true),.00001);
    }
    @Test void unresolvedTerrainKeepsUnpoweredDescentInsteadOfPretendingItHasReachedTheGround() {
        assertEquals(Ballistics.SETTLE_PITCH,firstPitch(Double.NaN,90,false),.00001);
    }
}
