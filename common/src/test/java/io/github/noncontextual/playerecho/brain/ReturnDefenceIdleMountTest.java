package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.idle.Idle;
import io.github.noncontextual.playerecho.brain.skill.melee.PlainHit;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Brain runs the real command -> idle -> MainSlot order, then the real Arbiter. No native hit is simulated.
 * legacy_migration S1：回程的走路归指令技能（这里用 id = regroup 的桩代替，按键同 NavService.travel 收尾的 ReturnDefenceLook）；停顿在建快照时写（Snapshot.idle）
 */
class ReturnDefenceIdleMountTest {
    private static final ProfParams AIM = new ProfParams() {
        public int tier() { return -1; }
        public String method() { return "legacy"; }
        public Dist dist(String key) { throw new IllegalArgumentException(key); }
        public double num(String key, double fallback) {
            return switch (key) {
                case "leadTicks" -> 0;
                default -> fallback;
            };
        }
    };

    private static final class Host implements BrainHost {
        final ResolvedProfile profile;
        final Idle idle = new Idle();
        final MainSlot main;
        Snapshot snap;
        List<Intent> granted = List.of();
        boolean contact, visible = true, inReach = true, moving;

        Host(String engine) throws Exception {
            profile = HabitDraw.draw(ContentRegistry.get().unit("null", null), Rng.seeded(3)).profile();
            profile.override("idle.engine", engine);
            profile.override("idle.style", "lookAround");
            profile.override("idle.social.punchRate", 0);
            profile.override("spacing.hitDistance", 3);
            main = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("plainHit", new PlainHit(AIM), AIM)), profile, s -> s.fight.engage());
        }

        public String name() { return "return-defence-idle"; }
        public Prep prepare() { return Prep.DECIDE; }
        public void fail(RuntimeException ex) { throw ex; }
        public List<Mount> skills() {
            // The regroup command skill walks before Idle (same COMMAND band); MAIN comes later.
            return List.of(SegmentSkill.mount(new SegmentSkill((owner, out) -> {
                if (moving) {
                    var pending = new ArrayList<Intent>();
                    pending.add(Intent.of(owner).put(Channel.MOVE_PLANAR, new Move(1, 1)));
                    pending.add(Intent.of(owner).put(Channel.LOOK, Aim.steady(new Vec3(-8, 1.62, 0))));
                    ReturnDefenceLook.apply(snap, pending, owner, 90);
                    pending.forEach(out::submit);
                }
            }) {
                public String id() { return "regroup"; }
                public java.util.Set<Purpose> purposes() { return java.util.Set.of(Purpose.TRAVEL); }
                public Band band() { return Band.COMMAND; }
            }), new Mount(idle, Band.COMMAND, null, profile, Rng.seeded(64)),
                    new Mount(main, Band.MAIN, null, profile, Rng.seeded(65)));
        }
        public void snapshot(Snapshot s, long tick) {
            snap = s; s.tick = tick; s.combatDefendOnly = true;
            s.idle.on = !moving; s.idle.spot = Vec3.ZERO; s.idle.lookOnly = !moving;
            s.self.onGround = true; s.self.attackProgress = 1; s.self.attackPerTick = 12.5f; s.self.sinceSwing = 100;
            s.self.eye = new Vec3(0, 1.62, 0); s.self.yaw = 90; s.inv.slots.put("#sword", 0);
            s.fight.phase = contact ? io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE : null; s.idle.enemyNear = contact;
            s.targets.clear();
            if (contact) {
                var target = new Snapshot.EnemyView(); target.id = 19;
                target.pos = new Vec3(0, 0, 1.6); target.eye = new Vec3(0, 1.62, 1.6);
                target.dist = 1.6; target.visible = visible; target.inReach = inReach; target.crosshair = false;
                s.targets.add(target);
            }
        }
        public void flush(IntentSink out) {}
        public void write(List<Intent> granted) { this.granted = List.copyOf(granted); }
        public boolean far() { return false; }
        public void backfill() {}
        public int hotbarTarget(Object value) { return "#sword".equals(value) ? 0 : -1; }
        Intent look() { return granted.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElse(null); }
    }

    private static long warmIdle(Brain brain, Host host) {
        long start = host.snap == null ? 0 : host.snap.tick + 1;
        for (long tick = start; tick < start + 500; tick++) {
            brain.tick(tick, new long[5], false);
            if (host.look() != null) {
                assertEquals("idle", ((SkillRun) host.look().owner()).skill.id());
                return tick;
            }
        }
        throw new AssertionError("real idle engine never produced LOOK");
    }

    @Test void closeReturnDefenceGetsActualAimGrantForBothIdleEngines() throws Exception {
        for (String engine : List.of("chain", "compose")) {
            var host = new Host(engine); var brain = new Brain(host); long tick = warmIdle(brain, host);
            host.contact = true; brain.tick(++tick, new long[5], false);
            assertNotNull(host.main.current());
            assertNotNull(host.look(), engine + " must grant physical self-defence aim");
            assertSame(host.main.current(), host.look().owner(), engine + " idle COMMAND must yield LOOK to plainHit MAIN");
            assertTrue(host.granted.stream().noneMatch(i -> i.has(Channel.MOUSE_L)), "a grant is not a hit; actual crosshair is still false");
            host.moving = true; brain.tick(++tick, new long[5], false);
            Intent move = host.granted.stream().filter(i -> i.has(Channel.MOVE_PLANAR)).findFirst().orElseThrow();
            assertEquals(Band.COMMAND, move.band(), "return movement stays with command");
            Steer steer = assertInstanceOf(Steer.class, move.get(Channel.MOVE_PLANAR));
            assertEquals(-1, steer.dx(), 1e-9, "forward remains west along the original return heading");
            assertEquals(1, steer.dz(), 1e-9, "navigation's left sidestep also retains its world direction");
            assertSame(host.main.current(), host.look().owner(), "moving return still permits close defence aim");
            host.moving = false; host.contact = false;
            warmIdle(brain, host);
        }
    }

    @Test void unreachableOrUnseenEnemyDoesNotDisableReturnWaitIdle() throws Exception {
        for (boolean visible : List.of(false, true)) {
            var host = new Host("chain"); var brain = new Brain(host); long tick = warmIdle(brain, host);
            host.contact = true; host.visible = visible; host.inReach = !visible;
            brain.tick(++tick, new long[5], false);
            assertNotNull(host.look());
            assertEquals("idle", ((SkillRun) host.look().owner()).skill.id());
            assertNull(host.main.current(), "no unreachable/unseen defence plan");
            host.moving = true; brain.tick(++tick, new long[5], false);
            assertEquals("regroup", ((SkillRun) host.look().owner()).skill.id());
            assertEquals(Band.COMMAND, host.look().band(), "navigation keeps its normal LOOK when physical defence is unavailable");
            assertTrue(host.granted.stream().anyMatch(i -> i.get(Channel.MOVE_PLANAR) instanceof Move), "normal relative navigation is untouched");
        }
    }

    @Test void movingReturnYieldsCommandLookWithoutTurningItsWorldMovementTowardEnemy() throws Exception {
        var host = new Host("chain"); host.contact = true; host.moving = true;
        var brain = new Brain(host); brain.tick(0, new long[5], false);
        assertNotNull(host.main.current());
        assertSame(host.main.current(), host.look().owner(), "the actual command LOOK must lose to physical defence LOOK");
        Intent move = host.granted.stream().filter(i -> i.has(Channel.MOVE_PLANAR)).findFirst().orElseThrow();
        assertEquals(Band.COMMAND, move.band());
        Steer steer = assertInstanceOf(Steer.class, move.get(Channel.MOVE_PLANAR));
        assertEquals(-1, steer.dx(), 1e-9);
        assertEquals(1, steer.dz(), 1e-9);
    }
}
