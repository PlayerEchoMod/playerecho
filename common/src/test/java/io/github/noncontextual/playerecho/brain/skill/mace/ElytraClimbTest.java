package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-P2-45：两段式份额按作者（research/owner_elytra_mace.md §10），档位不强制 */
class ElytraClimbTest {
    private static double share(double steepScale, double hd) {
        Rng rng = Rng.of(new Random(45));
        int n = 4000, k = 0;
        for (int i = 0; i < n; i++) if (ElytraTiming.drawTwoStage(rng, steepScale, hd)) k++;
        return (double) k / n;
    }

    @Test
    void twoStageShareFollowsOwnerByDistance() {
        double far = share(1, 14), near = share(1, 4);
        assertTrue(far >= 0.15 && far <= 0.25, "14 blocks: " + far);
        assertTrue(near >= 0.48 && near <= 0.58, "4 blocks: " + near);
    }

    @Test
    void steepScaleShiftsButClamps() {
        assertTrue(share(10, 14) >= 0.93, "steepScale 10 clamps to 0.95");
        double zero = share(0, 4);
        assertTrue(zero >= 0.03 && zero <= 0.07, "steepScale 0 keeps the 0.05 floor: " + zero);
    }

    private static Snapshot at(double x, double vx, int flight) {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        var e = new Snapshot.EnemyView();
        e.pos = new Vec3(x, 0, 0);
        e.eye = new Vec3(x, 1.62, 0);
        e.estVel = new Vec3(vx, 0, 0);
        e.onGround = true;
        e.viewDelay = 3;
        s.targets.add(e);
        s.mace.fireworkFlight = flight;
        s.predictTier = 3;
        return s;
    }

    /** AC-P2-45 part 10 ④：档 3 按"两段式够不够得着"选，不抽签 */
    @Test
    void tier3ChoosesByReach() {
        assertTrue(ElytraTiming.tier3TwoStage(at(14, 0, 2)), "still target 14 blocks");
        assertTrue(ElytraTiming.tier3TwoStage(at(16, 0, 2)));
        assertFalse(ElytraTiming.tier3TwoStage(at(17, 0, 2)));
        assertFalse(ElytraTiming.tier3TwoStage(at(14, 0.28, 2)), "fleeing 0.28 b/t: 18.2 blocks (ground target extrapolated 15 ticks)");
        assertFalse(ElytraTiming.tier3TwoStage(at(14, 0, 1)), "flight 1 reaches 12");
        assertTrue(ElytraTiming.tier3TwoStage(at(12, 0, 1)));
        assertFalse(ElytraTiming.tier3TwoStage(new Snapshot()), "no target");
    }

    /** W5R eaves_ledge：起飞地面段头顶净空不足 12 格时中止起飞，不在檐下硬开翼 */
    @Test
    void groundTakeoffAbortsWhenHeadroomDropsUnderEaves() {
        Snapshot s = at(30, 0, 1);
        s.self.onGround = true;
        s.mace.probed = true;
        s.mace.mace = 0;
        s.mace.elytraHotbar = 2;
        s.mace.elytraUsable = true;
        s.mace.firework = 3;
        s.mace.wind = 4;
        s.mace.chestHotbar = -1;
        s.mace.wearingElytra = false;
        s.mace.headroom = 30;
        var h = new io.github.noncontextual.playerecho.brain.data.HabitView() {
            public double num(String p, double fb) { return p.startsWith("tier.") ? 3 : fb; }
            public String str(String p, String fb) { return "dive.takeoff".equals(p) ? "wind" : fb; }
        };
        assertTrue(ElytraFlight.takeoffStocked(s, h));
        var mace = ContentRegistry.get().skill("mace");
        var flight = new ElytraFlight(tier -> mace.tier(String.valueOf(tier)));
        var ctx = new io.github.noncontextual.playerecho.brain.skill.SkillContext(s, null, null, h, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, Rng.of(new Random(1)));
        flight.begin(ctx);
        // 移到 5 格净空檐下（headroom = 3.38）
        s.mace.headroom = 3.38;
        assertFalse(ElytraFlight.takeoffClear(s, h));
        var run = run();
        assertTrue(flight.tick(run, ctx, i -> {}) == ElytraFlight.Out.FAILED, "under eaves headroom < 12 must abort ground takeoff");
    }

    /** 021304 回归：档 3 两段式抬头爬升（-70°）把地面目标甩出视锥时，climb 必须靠 lastGoal 继续爬升，不得第 1 tick 秒退 RECOVER */
    @Test
    void steepClimbSurvivesNullTargetWhilePitchingUp() {
        Snapshot s = at(3, 0, 1);
        s.targets.getFirst().visible = true;
        s.self.onGround = true;
        s.self.hp = 20;
        s.mace.probed = true;
        s.mace.mace = 0;
        s.mace.elytraHotbar = -1;
        s.mace.elytraUsable = true;
        s.mace.wearingElytra = true;
        s.mace.chestHotbar = 2;
        s.mace.firework = 3;
        s.mace.rocketStock = 16;
        s.mace.headroom = 30;
        var h = new io.github.noncontextual.playerecho.brain.data.HabitView() {
            public double num(String p, double fb) {
                if (p.startsWith("tier.")) return 3;
                return switch (p) {
                    case "firework.mace" -> 1;
                    case "elytra.steepScale" -> 1;
                    case "dive.cruiseAbove" -> 14;
                    case "dive.swapDist" -> 4;
                    case "firework.climbPitch" -> -35;
                    case "firework.steepPitch" -> -80;
                    case "dive.angle" -> 45;
                    case "dive.aimAbove" -> 1;
                    case "elytra.holdChest" -> 0;
                    case "dive.boost.use" -> 0;
                    default -> fb;
                };
            }
            public String str(String p, String fb) { return "dive.takeoff".equals(p) ? "ground" : fb; }
        };
        var mace = ContentRegistry.get().skill("mace");
        var flight = new ElytraFlight(tier -> mace.tier(String.valueOf(tier)));
        var ctx = new io.github.noncontextual.playerecho.brain.skill.SkillContext(s, null, null, h, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, Rng.of(new Random(2)));
        flight.begin(ctx);
        var run = run();
        // 离地展开进入 STEEP climb
        s.tick = 1;
        s.self.onGround = false;
        s.self.gliding = true;
        s.self.pitch = -40f;
        assertTrue(flight.tick(run, ctx, i -> {}) == ElytraFlight.Out.RUNNING);
        // 抬头把地面目标甩出视野（s.target() == null）：连续 10 tick 仍应继续爬升，不得秒退 RECOVER
        s.targets.clear();
        for (int t = 2; t <= 12; t++) {
            s.tick = t;
            s.self.pitch = -75f;
            assertTrue(flight.tick(run, ctx, i -> {}) == ElytraFlight.Out.RUNNING, "steep climb must not abort on tick " + t + " when target leaves vertical FOV");
        }
    }

    /** 021304 回归：水里（inWater && !onGround）允许珍珠拉升，避免 94s 水战零空中技能 */
    @Test
    void pearlLiftReadyInWater() {
        Snapshot s = at(6, 0, 1);
        s.self.onGround = false;
        s.self.inWater = true;
        s.self.hp = 20;
        s.mace.probed = true;
        s.mace.mace = 0;
        s.mace.pearl = 1;
        s.mace.pearls = 8;
        s.mace.wind = 2;
        s.mace.winds = 16;
        s.mace.headroom = 30;
        var h = new io.github.noncontextual.playerecho.brain.data.HabitView() {
            public double num(String p, double fb) { return p.startsWith("tier.") ? 3 : fb; }
            public String str(String p, String fb) { return fb; }
        };
        var mace = ContentRegistry.get().skill("mace");
        var air = new MaceAir(tier -> mace.tier(String.valueOf(tier)));
        var ctx = new io.github.noncontextual.playerecho.brain.skill.SkillContext(s, null, null, h, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, Rng.of(new Random(3)));
        assertTrue(air.ready(MaceAir.Lift.PEARL, ctx), "PEARL lift should be ready while swimming in water");
        assertTrue(air.ready(MaceAir.Lift.PEARL_ANGLED, ctx), "PEARL_ANGLED lift should be ready while swimming in water");
    }

    /** 只为驱动 ElytraFlight.tick 的空壳 run */
    static io.github.noncontextual.playerecho.brain.skill.SkillRun run() {
        return new io.github.noncontextual.playerecho.brain.skill.SkillRun(new io.github.noncontextual.playerecho.brain.skill.Skill() {
            public String id() { return "elytraDive"; }
            public java.util.Set<io.github.noncontextual.playerecho.brain.core.Purpose> purposes() { return java.util.Set.of(); }
            public boolean ready(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return true; }
            public double suitability(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return 1; }
            public io.github.noncontextual.playerecho.brain.core.Range effectiveRange(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { return new io.github.noncontextual.playerecho.brain.core.Range(0, 0); }
            public io.github.noncontextual.playerecho.brain.skill.SkillRun start(io.github.noncontextual.playerecho.brain.skill.SkillContext c) { throw new UnsupportedOperationException(); }
            public io.github.noncontextual.playerecho.brain.skill.Status tick(io.github.noncontextual.playerecho.brain.skill.SkillRun r, io.github.noncontextual.playerecho.brain.skill.SkillContext c, io.github.noncontextual.playerecho.brain.core.IntentSink out) { return io.github.noncontextual.playerecho.brain.skill.Status.RUNNING; }
            public io.github.noncontextual.playerecho.brain.skill.Interruptibility interruptibility(io.github.noncontextual.playerecho.brain.skill.SkillRun r) { return io.github.noncontextual.playerecho.brain.skill.Interruptibility.ANY; }
        }, io.github.noncontextual.playerecho.brain.core.Purpose.APPROACH, io.github.noncontextual.playerecho.brain.core.Band.MAIN, 0, 0, io.github.noncontextual.playerecho.brain.core.Situation.APPROACH);
    }
}
