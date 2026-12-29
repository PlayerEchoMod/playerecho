package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-T3-2 ②③：竖直风弹跳不靠 aim 过冲——逃生风弹在空中不扔、档 3 低头目标 89.5°、WindLift 档 3 放行俯仰 ≥ 87° */
class Tier3WindTest {
    private static final int WIND = 6, PEARL = 5, APPLE = 2;

    static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.situation = Situation.ESCAPE;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 64 + Ballistics.EYE, 0);
        s.self.onGround = true;
        s.self.hp = 6;
        s.self.pitch = 89.5f;
        s.inv.slots.put(ItemIds.HEAL, APPLE);
        s.mace.probed = s.mace.column = true;
        s.mace.wind = WIND;
        s.mace.pearl = PEARL;
        s.mace.groundY = 64;
        s.mace.protection = 8;
        s.targets.add(enemy(1, new Vec3(3, 64, 0)));
        s.targets.add(enemy(2, new Vec3(0, 64, 4)));
        return s;
    }

    static Snapshot.EnemyView enemy(int id, Vec3 at) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = id;
        e.pos = at;
        e.eye = at.add(new Vec3(0, 1.62, 0));
        e.dist = at.sub(new Vec3(0, 64, 0)).length();
        e.visible = true;
        return e;
    }

    static HabitView habit(double windTier) {
        Map<String, Double> m = Map.of("tier.windThrow", windTier, "surround.inner", 4.0, "surround.outer", 6.0);
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    static boolean clicked(List<Intent> out) {
        return out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    static boolean jumped(List<Intent> out) {
        return out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP)));
    }

    /** WIND1218：鞘翅起飞的风弹，抬着头时照走，低过 45° 松键 */
    @Test
    void walksUntilTheHeadGoesDown() {
        Snapshot s = snap();
        SkillContext c = new SkillContext(s, null, null, habit(3), null, Rng.seeded(5));
        WindLift w = new WindLift(t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t)));
        w.start(c, WindLift.Use.ELYTRA);
        SkillRun r = new SkillRun(null, io.github.noncontextual.playerecho.brain.core.Purpose.HEIGHT, io.github.noncontextual.playerecho.brain.core.Band.MAIN, 0, s.tick, s.situation);
        for (double[] x : new double[][]{{0, 1}, {30, 1}, {60, 0}}) {
            s.self.pitch = (float) x[0];
            s.tick++;
            List<Intent> out = new ArrayList<>();
            w.tick(r, c, out::add);
            var m = out.stream().map(i -> (io.github.noncontextual.playerecho.brain.core.Move) i.get(Channel.MOVE_PLANAR)).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            assertEquals(x[1], Math.abs(m.forward()) + Math.abs(m.strafe()), 1e-9, "pitch " + x[0]);
        }
    }

    @Test
    void cofallUsesMovingFeetEvenAtHighSpeed() {
        Snapshot s = snap();
        s.predictTier = 3;
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 76, 0);
        s.self.vel = new Vec3(0, -1.4, 0);
        var e = enemy(3, new Vec3(1, 80, 0));
        e.onGround = false;
        e.estVel = s.self.vel;
        assertTrue(AirStrike.dropsOnto(s, e));
        var drop = LiftReach.drop(s, e, s.self.pos, s.self.vel, 0);
        assertEquals(2, drop.fall());
        assertTrue(drop.descent() > Ballistics.SMASH_MIN_FALL);
        assertEquals(1.0, drop.sure(), 0.05);
        e.estVel = Vec3.ZERO;
        assertFalse(AirStrike.dropsOnto(s, e));
        assertEquals(0, LiftReach.drop(s, e, s.self.pos, s.self.vel, 0).sure());
        e.estVel = new Vec3(0, -8, 0);
        assertEquals(Vec3.ZERO, e.lead());
    }

    /** WIND1218：刚离地时人在脚边不算，要看落下来的时候 */
    @Test
    void dropCountsOnlyTheWayDown() {
        Snapshot s = snap();
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 74, 0);
        s.self.vel = new Vec3(0, 0.2, 0);
        assertTrue(AirStrike.dropsOnto(s, enemy(1, new Vec3(2, 64, 0))));
        assertFalse(AirStrike.dropsOnto(s, enemy(1, new Vec3(14, 64, 0))));
        s.self.pos = new Vec3(0, 64.4, 0);
        s.self.vel = new Vec3(0.5, 1.47, 0);
        assertFalse(AirStrike.dropsOnto(s, enemy(1, new Vec3(-12, 64, 0))));
        assertEquals(16, ElytraTiming.ticksToApex(1.47), 1);
    }

    @Test
    void escapeTimeoutWithoutAnyActionIsFailure() {
        Snapshot s = snap();
        SkillContext c = new SkillContext(s, null, null, habit(3), null, Rng.seeded(5));
        WindPearlEscape e = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null);
        assertTrue(e.ready(c));
        SkillRun r = e.start(c);
        s.tick += 201;
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Status.FAILURE, e.tick(r, c, i -> {}));
    }

    @Test
    void escapeWindWaitsForTheGroundAndJumpsTwoTicksAfterTheThrow() {
        Snapshot s = snap();
        SkillContext c = new SkillContext(s, null, null, habit(3), null, Rng.seeded(5));
        WindPearlEscape e = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null);
        assertTrue(e.ready(c));
        SkillRun r = e.start(c);
        assertEquals("aim", e.phase());
        // 低头已到位，但被击退弹在空中 5 tick：不扔、不进 LAUNCH
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 64.3, 0);
        for (int t = 101; t <= 105; t++) {
            s.tick = t;
            List<Intent> out = new ArrayList<>();
            e.tick(r, c, out::add);
            assertFalse(clicked(out), "threw while airborne at tick " + t);
            assertEquals("aim", e.phase(), "left AIM while airborne at tick " + t);
        }
        s.self.onGround = true;
        s.self.pos = new Vec3(0, 64, 0);
        long throwTick = -1, jumpTick = -1;
        for (int t = 106; t <= 115 && jumpTick < 0; t++) {
            s.tick = t;
            List<Intent> out = new ArrayList<>();
            e.tick(r, c, out::add);
            if (throwTick < 0 && clicked(out)) {
                throwTick = t;
                s.self.itemCooldowns.put("minecraft:wind_charge", 1);
            }
            if (jumped(out)) jumpTick = t;
        }
        assertEquals(107, throwTick, "throw = the tick after landing+aimed (throwAt = now + 1)");
        assertEquals(throwTick + Ballistics.WIND_JUMP_DELAY, jumpTick);
    }

    @Test
    void escapeWindThrowSlidesWhenKnockedUpBeforeTheThrowTick() {
        Snapshot s = snap();
        SkillContext c = new SkillContext(s, null, null, habit(3), null, Rng.seeded(9));
        WindPearlEscape e = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null);
        SkillRun r = e.start(c);
        s.tick = 101;
        e.tick(r, c, it -> {});
        assertEquals("launch", e.phase());
        // throwAt = 102，这一 tick 被打离地面 3 tick
        s.self.onGround = false;
        for (int t = 102; t <= 104; t++) {
            s.tick = t;
            List<Intent> out = new ArrayList<>();
            e.tick(r, c, out::add);
            assertFalse(clicked(out), "threw while airborne at tick " + t);
        }
        s.self.onGround = true;
        s.tick = 105;
        List<Intent> out = new ArrayList<>();
        e.tick(r, c, out::add);
        assertTrue(clicked(out), "throws on the landing tick");
    }

    @Test
    void tier3EscapeAimsStraightDownTiersBelowKeepTheShake() {
        // 档 3：每次低头目标 = 89.5（手抖 0）；档 2：同种子下有手抖，且随机数消耗相同（后续抽签逐位一致）
        for (int seed = 0; seed < 50; seed++) {
            Rng a = Rng.seeded(seed), b = Rng.seeded(seed);
            double p3 = aimPitch(3, a), p2 = aimPitch(2, b);
            assertEquals(89.5, p3, 1e-9, "tier 3 target pitch, seed " + seed);
            assertTrue(p2 <= 89.5);
            assertEquals(a.nextDouble(), b.nextDouble(), "rng stream drifted, seed " + seed);
        }
    }

    /** 开一段逃生、取 AIM 第一 tick 交的视角目标点换算出的俯仰 */
    static double aimPitch(double tier, Rng rng) {
        Snapshot s = snap();
        s.self.pitch = 0;
        SkillContext c = new SkillContext(s, null, null, habit(tier), null, rng);
        WindPearlEscape e = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null);
        SkillRun r = e.start(c);
        List<Intent> out = new ArrayList<>();
        s.tick = 101;
        e.tick(r, c, out::add);
        for (Intent i : out) {
            if (i.get(Channel.LOOK) instanceof io.github.noncontextual.playerecho.brain.core.Aim aim && aim.at() != null) {
                Vec3 d = aim.at().sub(s.self.eye);
                return Math.toDegrees(Math.atan2(-d.y(), Math.hypot(d.x(), d.z())));
            }
        }
        throw new AssertionError("no LOOK intent");
    }

    @Test
    void windLiftVerticalGateTier3WaitsNearStraightDown() {
        assertTrue(WindLift.pitchGate(3) >= 87);
        assertEquals(82, WindLift.pitchGate(2));
        assertEquals(72, WindLift.pitchGate(1));
        assertEquals(62, WindLift.pitchGate(0));
    }

    /** W5R ac_wl_4：WindLift 瞄准时被击退弹起 0.4 格留在瞄准不扔、落地即扔；离地 ≥ 1.5 格仍判失败 */
    @Test
    void windLiftWaitsThroughSmallKnockbackHopAndFailsOnHighDrop() {
        Snapshot s = snap();
        s.mace.groundY = 64;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 65.62, 0);
        s.self.pitch = 89.5f;
        SkillContext c = new SkillContext(s, null, null, habit(3), null, Rng.seeded(7));
        var mace = ContentRegistry.get().skill("mace");
        TierTable tiers = t -> mace.tier(String.valueOf(t));
        WindLift lift = new WindLift(tiers);
        lift.start(c, WindLift.Use.ELYTRA, true);
        var r = new SkillRun(new io.github.noncontextual.playerecho.brain.skill.Skill() {
            public String id() { return "escape:windLunge"; }
            public java.util.Set<io.github.noncontextual.playerecho.brain.core.Purpose> purposes() { return java.util.Set.of(); }
            public boolean ready(SkillContext ctx) { return true; }
            public double suitability(SkillContext ctx) { return 1; }
            public SkillRun start(SkillContext ctx) { throw new UnsupportedOperationException(); }
            public io.github.noncontextual.playerecho.brain.skill.Status tick(SkillRun run, SkillContext ctx, io.github.noncontextual.playerecho.brain.core.IntentSink out) { return io.github.noncontextual.playerecho.brain.skill.Status.RUNNING; }
            public io.github.noncontextual.playerecho.brain.skill.Interruptibility interruptibility(SkillRun run) { return io.github.noncontextual.playerecho.brain.skill.Interruptibility.ANY; }
        }, io.github.noncontextual.playerecho.brain.core.Purpose.ESCAPE, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 100, Situation.ESCAPE);
        // 受击弹起 0.4 格：不失败也不在空中扔
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 64.4, 0);
        for (int t = 101; t <= 104; t++) {
            s.tick = t;
            List<Intent> out = new ArrayList<>();
            assertEquals(WindLift.Out.RUNNING, lift.tick(r, c, out::add), "small knockback hop waits for ground at t=" + t);
            assertFalse(clicked(out), "must not throw while airborne at t=" + t);
        }
        // 落地即扔
        s.self.onGround = true;
        s.self.pos = new Vec3(0, 64, 0);
        s.tick = 105;
        List<Intent> out = new ArrayList<>();
        assertEquals(WindLift.Out.RUNNING, lift.tick(r, c, out::add));
        assertTrue(clicked(out), "throws on landing tick");
        // 离地 ≥ 1.5 格（跌落/悬崖）仍判失败
        WindLift high = new WindLift(tiers);
        high.start(c, WindLift.Use.ELYTRA, true);
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 66.0, 0);
        s.tick = 106;
        assertEquals(WindLift.Out.FAILED, high.tick(r, c, i -> {}));
    }
}
