package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CrowdTest {
    private static SkillRun owner(Band band, int order) {
        return new SkillRun(new Crowd(), null, band, order, 0, null);
    }
    private static Snapshot snapshot() {
        Snapshot s = new Snapshot();
        s.self.onGround = s.self.sprinting = true;
        s.fight.set("test", io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE);
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = new Vec3(0, 0, 3);
        t.dist = 3;
        t.visible = true;
        t.estCooldown = 1;
        s.targets.add(t);
        s.crowd.sideStep = 1;
        s.crowd.sideTicks = 5;
        return s;
    }
    private static HabitView habit(SprintHit.Reset reset) {
        return new HabitView() {
            public double num(String p, double fallback) {
                return switch (p) {
                    case "tap.shiftShare" -> reset == SprintHit.Reset.SHIFT ? 1 : 0;
                    case "tap.shieldShare" -> reset == SprintHit.Reset.SHIELD ? 1 : 0;
                    case "tap.sShare" -> reset == SprintHit.Reset.S ? 1 : 0;
                    case "strafe.adTap.use", "strafe.adTap.intensity", "strafe.adTap.holdW" -> 1;
                    default -> fallback;
                };
            }
            public String str(String p, String fallback) { return fallback; }
            public Dist dist(String p) { return new Dist.Fixed(p.endsWith("Onset") ? 0 : 3); }
        };
    }
    @Test void arbitrationRespectsAllBandsAndLeavesAttackFree() {
        Snapshot s = snapshot();
        Crowd crowd = new Crowd();
        SkillRun r = owner(Band.MAIN, 10);
        SkillContext c = new SkillContext(s, null, null, habit(SprintHit.Reset.W), null, Rng.seeded(1));
        List<Intent> out = new ArrayList<>();
        crowd.tick(r, c, out::add);
        Intent spacing = out.getFirst();
        assertEquals(java.util.Set.of(Channel.MOVE_PLANAR), spacing.channels());
        for (Band band : new Band[]{Band.MAIN, Band.PARALLEL, Band.REFLEX, Band.ESCAPE, Band.COMMAND}) {
            for (int sub : new int[]{0, 1}) {
                // MAIN 1 注册在后：KeepRange WAIT / S-hold；MAIN 0：接近 / 前压 / HitSelect。
                SkillRun rival = owner(band, 11);
                Intent move = Intent.of(rival).subPriority(sub).put(Channel.MOVE_PLANAR, new Move(1, 0));
                SkillRun hit = owner(Band.MAIN, 0);
                Intent attack = Intent.of(hit).put(Channel.MOUSE_L, Button.CLICK).put(Channel.HOTBAR, "#sword").put(Channel.JUMP, true);
                Arbiter arbiter = new Arbiter();
                arbiter.resolve(0, List.of(move, spacing, attack), List.of());
                assertEquals(band.value > Band.MAIN.value ? move.get(Channel.MOVE_PLANAR) : spacing.get(Channel.MOVE_PLANAR), arbiter.get(Channel.MOVE_PLANAR));
                assertEquals(Button.CLICK, arbiter.get(Channel.MOUSE_L));
                assertEquals("#sword", arbiter.get(Channel.HOTBAR));
                assertEquals(true, arbiter.get(Channel.JUMP));
            }
        }
    }
    @Test void realResetTailWinsWholeBundleIncludingShiftAndShield() {
        for (SprintHit.Reset how : new SprintHit.Reset[]{SprintHit.Reset.W, SprintHit.Reset.S, SprintHit.Reset.SHIFT, SprintHit.Reset.SHIELD}) {
            Snapshot s = snapshot();
            s.inv.offhand = "minecraft:shield";
            SkillContext c = new SkillContext(s, null, null, habit(how), null, Rng.seeded(8));
            SprintHit sprint = new SprintHit(Fix.AIM);
            sprint.startTail(c);
            Skill tail = sprint.tail();
            SkillRun tr = new SkillRun(tail, null, Band.MAIN, 9, 0, null), cr = owner(Band.MAIN, 10);
            List<Intent> proposals = new ArrayList<>();
            tail.tick(tr, c, proposals::add);
            Intent reset = proposals.getFirst();
            new Crowd().tick(cr, c, proposals::add);
            Arbiter a = new Arbiter();
            a.resolve(0, proposals, List.of());
            assertEquals(reset.get(Channel.MOVE_PLANAR), a.get(Channel.MOVE_PLANAR), how.name());
            if (how == SprintHit.Reset.SHIFT) assertEquals(true, a.get(Channel.SNEAK));
            if (how == SprintHit.Reset.SHIELD) assertEquals(Button.HOLD, a.get(Channel.MOUSE_R));
        }
    }
    @Test void spacingPausesAdTap() {
        Snapshot s = snapshot();
        Strafe strafe = new Strafe();
        SkillContext c = new SkillContext(s, null, null, habit(SprintHit.Reset.W), null, Rng.seeded(5));
        SkillRun r = new SkillRun(strafe, null, Band.PARALLEL, 12, 0, null);
        List<Intent> out = new ArrayList<>();
        for (int tick = 0; tick < 100; tick++) {
            s.tick = tick;
            strafe.tick(r, c, out::add);
        }
        assertTrue(out.isEmpty());
        assertEquals(0, strafe.adFlips);
        s.crowd.sideTicks = 0;
        for (int tick = 100; tick < 400; tick++) {
            s.tick = tick;
            strafe.tick(r, c, out::add);
        }
        assertTrue(strafe.adFlips > 0, "协作结束后 AD-tap 恢复");
    }
}
