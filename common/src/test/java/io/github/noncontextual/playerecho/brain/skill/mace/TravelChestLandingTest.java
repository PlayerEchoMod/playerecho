package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TravelChestLandingTest {
    final MaceSkillsTest f=new MaceSkillsTest();
    final Vec3 goal=new Vec3(70,0,0);
    final io.github.noncontextual.playerecho.brain.core.DiveCut.Support floor = new io.github.noncontextual.playerecho.brain.core.DiveCut.Support("test", java.util.List.of(new io.github.noncontextual.playerecho.brain.core.DiveCut.Top(60,80,-10,10,0)));
    TravelChestLandingTest(){
        f.s.self.pos=new Vec3(70,2,0);f.s.self.vel=new Vec3(.2,-.1,0);
        f.s.mace.wearingElytra=true;f.s.mace.chestHotbar=2;f.s.mace.groundY=0;
    }
    @Test void twoBlocksAboveTheCheckedFloorCanEndGlideBeforeContact(){
        assertFalse(FollowLift.chestLanding(f.s,goal), "groundY alone is unknown geometry");
        assertTrue(FollowLift.chestLanding(f.s,goal,floor));
    }

    @Test void theActualSlowLandChestBranchCannotBypassObservedContact() throws Exception {
        f.s.self.pos = new Vec3(70, .4, 0);
        f.s.self.vel = new Vec3(0, -.2, 0);
        f.s.self.onGround = false;
        f.s.self.gliding = true;
        // At .4 high the two >=.6 dive/zone windows are ineligible; only the old slow branch can swap.
        for (var support : java.util.List.of(io.github.noncontextual.playerecho.brain.core.DiveCut.Support.UNKNOWN, floor)) {
            var events = new java.util.ArrayList<String>();
            var lift = new FollowLift(f.tiers, new FollowLift.Listener() {
                public void event(String event, io.github.noncontextual.playerecho.brain.core.Snapshot s) { events.add(event); }
            }).knownSupport(at -> support);
            var destination = FollowLift.class.getDeclaredField("goal");
            destination.setAccessible(true); destination.set(lift, goal);
            var preference = FollowLift.class.getDeclaredField("landChest");
            preference.setAccessible(true); preference.set(lift, true);
            var descend = FollowLift.class.getDeclaredMethod("descend", io.github.noncontextual.playerecho.brain.skill.SkillRun.class,
                    io.github.noncontextual.playerecho.brain.core.Snapshot.class, io.github.noncontextual.playerecho.brain.core.IntentSink.class);
            descend.setAccessible(true);
            var owner = new io.github.noncontextual.playerecho.brain.skill.SkillRun(lift, null, io.github.noncontextual.playerecho.brain.core.Band.COMMAND, 0, 0, null);
            var out = new java.util.ArrayList<io.github.noncontextual.playerecho.brain.core.Intent>();
            descend.invoke(lift, owner, f.s, (io.github.noncontextual.playerecho.brain.core.IntentSink) out::add);
            boolean known = support == floor;
            assertEquals(known, events.stream().anyMatch(event -> event.startsWith("chest drop")));
            assertEquals(known, out.stream().anyMatch(intent -> intent.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R)
                    == io.github.noncontextual.playerecho.brain.core.Button.CLICK));
        }
    }
    @Test void missingOrDifferentFloorCannotBeTreatedAsTheLandingArea(){
        f.s.mace.groundY=Double.NaN;assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.mace.groundY=-20;assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.mace.groundY=2;f.s.self.pos=new Vec3(70,4,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
    }
    @Test void fastHighOrOffTargetFlightKeepsItsWings(){
        f.s.self.vel=new Vec3(1,-.1,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.self.vel=new Vec3(.2,.4,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.self.vel=new Vec3(.2,-.1,0);f.s.self.pos=new Vec3(70,4,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.self.pos=new Vec3(74,2,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
    }
    @Test void blockedRouteOrMissingChestplateDoesNotRequestASwap(){
        f.s.lift.routeClear=false;assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.lift.routeClear=true;f.s.mace.chestHotbar=-1;assertFalse(FollowLift.chestLanding(f.s,goal,floor));
    }
    @Test void safeThreeBlockDropSwapsToChestplate(){
        // 作者 11-05：安全高度（≤ 3 格不掉血）内换胸甲直接落
        f.s.self.pos=new Vec3(70,3,0);assertTrue(FollowLift.chestLanding(f.s,goal,floor));
        f.s.self.pos=new Vec3(70,3.4,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
    }
    @Test void dropIsJudgedAtThePredictedLandingPointNotTheCurrentOne(){
        // 0.5 水平速度从 3 格落下约漂 3 格：正上方放手会落出落点，提前放手才落进去
        f.s.self.vel=new Vec3(.5,-.1,0);
        f.s.self.pos=new Vec3(69.5,3,0);assertFalse(FollowLift.chestLanding(f.s,goal,floor));
        f.s.self.pos=new Vec3(67.2,3,0);assertTrue(FollowLift.chestLanding(f.s,goal,floor));
    }
    @Test void glideSurplusSkipsSpeedRocketsOnlyWithEnoughHeight(){
        Vec3 wp=new Vec3(40,30,0);
        f.s.self.vel=new Vec3(.9,-.2,0);
        f.s.self.pos=new Vec3(10,30,0);assertTrue(FollowLift.glideSurplus(f.s,wp,goal));   // 余量 30 × 8 ≥ 60
        f.s.self.pos=new Vec3(10,6,0);assertFalse(FollowLift.glideSurplus(f.s,new Vec3(40,6,0),goal)); // 余量 6 × 8 < 60
        f.s.self.pos=new Vec3(10,27,0);assertFalse(FollowLift.glideSurplus(f.s,wp,goal));  // 低于航点 3 格：按原规则补推力
        f.s.self.pos=new Vec3(10,30,0);f.s.self.vel=new Vec3(.3,-.2,0);assertFalse(FollowLift.glideSurplus(f.s,wp,goal)); // 失速
    }
}
