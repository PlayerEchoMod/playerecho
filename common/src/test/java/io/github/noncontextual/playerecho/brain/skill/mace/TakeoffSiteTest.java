package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.MaceView;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** wemmbu_1207 §6：头顶不够时去附近起飞格（代价），没有起飞格才不可行 */
class TakeoffSiteTest {
    static final HabitView H = new HabitView() {
        public double num(String p, double fb) { return p.startsWith("tier.") ? 3 : fb; }
        public String str(String p, String fb) { return fb; }
    };

    /** 平地、目标在 x = 20 同一层；手里有烟花（地面起飞）；sites = 宿主的起飞格查询 */
    static Snapshot snap(double headroom, double targetY, MaceView.Spot spot, int[] asked) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.onGround = true;
        var e = new Snapshot.EnemyView();
        e.pos = new Vec3(20, targetY, 0);
        e.eye = new Vec3(20, targetY + 1.62, 0);
        e.estVel = Vec3.ZERO;
        e.onGround = true;
        e.visible = true;
        e.dist = 20;
        s.targets.add(e);
        s.inv.counts.put(ItemIds.ROCKET, 64);
        MaceView m = s.mace;
        m.probed = true;
        m.mace = 0;
        m.elytraHotbar = 2;
        m.elytraUsable = true;
        m.firework = 3;
        m.fireworkFlight = 1;
        m.chestHotbar = -1;
        m.headroom = headroom;
        m.sites = (need, reach) -> {
            asked[0]++;
            assertEquals(ElytraFlight.SITE_REACH, reach);
            assertTrue(need >= ElytraFlight.rise(s, H), "the site must let the climb reach the cruise height");
            return spot;
        };
        return s;
    }

    @Test
    void openSkyTakesOffHereWithoutAskingTheHost() {
        int[] asked = {0};
        Snapshot s = snap(MaceView.HEADROOM_OPEN, 0, new MaceView.Spot(new Vec3(5.5, 0, 0.5), 5), asked);
        var site = ElytraFlight.site(s, H);
        assertTrue(site.ok());
        assertNull(site.walk());
        assertTrue(ElytraFlight.takeoffStocked(s, H));
        assertEquals(0, site.ticks());
        assertEquals(0, asked[0], "open sky: no world read");
    }

    @Test
    void roofWithAnOpenSpotNearbyWalksThereAtACost() {
        int[] asked = {0};
        Vec3 spot = new Vec3(5.5, 0, 0.5);
        Snapshot s = snap(6.38, 0, new MaceView.Spot(spot, 5), asked);
        assertFalse(ElytraFlight.takeoffClear(s, H), "glass roof at y = 9: the climb cannot reach cruise height here");
        var site = ElytraFlight.site(s, H);
        assertTrue(site.ok());
        assertEquals(spot, site.walk());
        assertEquals(Vec3.horizontalDistance(Vec3.ZERO, spot) * Primitives.SPRINT, site.ticks(), 1e-9);
        assertTrue(ElytraFlight.takeoffStocked(s, H), "feasible: a reachable takeoff spot exists (C1)");
        var open = LiftReach.of(MaceAir.Lift.ELYTRA, snap(MaceView.HEADROOM_OPEN, 0, null, asked), s.target(), H);
        var walk = LiftReach.of(MaceAir.Lift.ELYTRA, s, s.target(), H);
        assertEquals(site.ticks(), walk.ticks() - open.ticks(), 1e-9, "the walk is paid in time");
        assertTrue(walk.delay() > open.delay(), "and in blows taken on the ground");
        assertEquals(open.height(), walk.height(), 1e-9, "outside the roof he climbs as high as anywhere");
        assertTrue(asked[0] > 0);
    }

    @Test
    void fullyEnclosedIsInfeasible() {
        int[] asked = {0};
        Snapshot s = snap(6.38, 0, null, asked);
        assertFalse(ElytraFlight.site(s, H).ok());
        assertFalse(ElytraFlight.takeoffStocked(s, H), "no spot and the climb cannot reach: physically impossible");
        assertNull(LiftReach.of(MaceAir.Lift.ELYTRA, s, s.target(), H));
    }

    @Test
    void lowRoofIsEnoughWhenTheTargetIsFarBelow() {
        int[] asked = {0};
        // 8 格净空：旧的常数 12 判不可行；目标在 10 格下面时只要爬 2 格（rise 按目标高差算）
        Snapshot s = snap(8, -10, null, asked);
        assertTrue(ElytraFlight.takeoffClear(s, H));
        var site = ElytraFlight.site(s, H);
        assertTrue(site.ok());
        assertNull(site.walk());
    }

    @Test
    void walksToTheSpotThenTakesOff() {
        int[] asked = {0};
        Vec3 spot = new Vec3(5.5, 0, 0.5);
        Snapshot s = snap(6.38, 0, new MaceView.Spot(spot, 5), asked);
        var mace = ContentRegistry.get().skill("mace");
        var flight = new ElytraFlight(tier -> mace.tier(String.valueOf(tier)));
        var ctx = new SkillContext(s, null, null, H, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, Rng.of(new Random(1)));
        flight.begin(ctx);
        assertEquals("walk", flight.phase());
        var run = ElytraClimbTest.run();
        List<Intent> out = new ArrayList<>();
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, out::add));
        assertTrue(out.stream().anyMatch(i -> i.has(io.github.noncontextual.playerecho.brain.core.Channel.MOVE_PLANAR)), "walks toward the spot");
        s.tick++;
        s.self.pos = new Vec3(5.4, 0, 0.5);
        s.mace.headroom = MaceView.HEADROOM_OPEN;
        assertEquals(ElytraFlight.Out.RUNNING, flight.tick(run, ctx, i -> {}));
        assertNotEquals("walk", flight.phase(), "reached: the ground takeoff starts");
    }

    @Test
    void walkTimesOut() {
        int[] asked = {0};
        Snapshot s = snap(6.38, 0, new MaceView.Spot(new Vec3(5.5, 0, 0.5), 5), asked);
        var mace = ContentRegistry.get().skill("mace");
        var flight = new ElytraFlight(tier -> mace.tier(String.valueOf(tier)));
        var ctx = new SkillContext(s, null, null, H, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, Rng.of(new Random(1)));
        flight.begin(ctx);
        s.tick += 200;
        assertEquals(ElytraFlight.Out.FAILED, flight.tick(ElytraClimbTest.run(), ctx, i -> {}));
    }
}
