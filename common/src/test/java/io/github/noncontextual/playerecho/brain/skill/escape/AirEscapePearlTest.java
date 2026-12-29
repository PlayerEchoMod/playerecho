package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AirEscapePearlTest {
    final Snapshot s = SoldierPearlEscapeTest.snap();
    final AirEscape escape = AirEscape.flight(null);
    final SkillRun run = new SkillRun(null, null, Band.ESCAPE, 0, 0, null);
    final List<Intent> out = new ArrayList<>();
    final SkillContext c = new SkillContext(s, null, null, SoldierPearlEscapeTest.habit(Map.of(
            "airEscape.glide", 0.0, "airEscape.pearl", 1.0, "tier.pearlThrow", 3.0)), null, Rng.seeded(4));

    AirEscapePearlTest() {
        s.self.onGround = false;
        s.self.pos = new Vec3(0, 70, 0);
        s.self.eye = new Vec3(0, 71.62, 0);
        s.inv.counts.put(ItemIds.PEARL, 2);
        s.self.ownPearls = 1;
        s.self.pearlTeleports = 3;
    }

    AirEscape.Out tick() {
        out.clear();
        return escape.tick(run, c, out::add);
    }

    boolean clicked(int slot) {
        return out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK && new HotbarSlot(slot).equals(i.get(Channel.HOTBAR)));
    }

    void launch() {
        var aim = PearlPlan.choose(s, s.mace.groundY, PearlPlan.PREFERRED_AWAY, null);
        assertNotNull(aim);
        s.self.yaw = (float) aim.yaw();
        s.self.pitch = (float) aim.pitch();
        assertTrue(escape.begin(c));
        assertEquals(AirEscape.Out.RUNNING, tick());
        assertTrue(clicked(s.mace.pearl));
    }

    @Test void aClickThatThrewNothingIsRetriedOnceItsReportIsDue() {
        launch();
        for (int i = 1; i <= AtomResult.REPORT_TICKS; i++) {
            s.tick++;
            assertEquals(AirEscape.Out.RUNNING, tick());
            assertFalse(escape.steering(s));
            assertTrue(out.stream().noneMatch(intent -> intent.has(Channel.HOTBAR) || intent.has(Channel.MOUSE_R)));
        }
        s.tick++;
        assertEquals(AirEscape.Out.RUNNING, tick());
        assertTrue(clicked(s.mace.pearl));
        s.tick++;
        s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertEquals(AirEscape.Out.RUNNING, tick());
        assertTrue(escape.steering(s));
        assertFalse(clicked(s.mace.pearl), "the cooldown shows it left: no second one");
    }

    @Test void onlyNewWorldEvidenceReleasesTheHands() {
        for (int signal = 0; signal < 5; signal++) {
            var f = new AirEscapePearlTest();
            f.launch();
            f.s.tick++;
            switch (signal) {
                case 0 -> f.s.inv.counts.put(ItemIds.PEARL, 1);
                case 1 -> f.s.self.itemCooldowns.put(ItemIds.PEARL, 1);
                case 2 -> f.s.self.pearlTeleports++;
                case 3 -> f.s.self.ownPearls++;
                case 4 -> f.s.report.consumed = ItemIds.PEARL;
            }
            assertEquals(AirEscape.Out.RUNNING, f.tick());
            assertTrue(f.escape.steering(f.s), "signal " + signal);
            assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR) || i.has(Channel.MOUSE_R)));
        }
    }

    @Test void lethalDamageBlocksEntryAndIsRecheckedAtRelease() {
        s.self.hp = 1;
        assertFalse(escape.begin(c));
        s.self.absorption = 6;
        assertTrue(escape.begin(c));
        s.self.absorption = 0;
        assertEquals(AirEscape.Out.FAILED, tick());
        assertTrue(out.isEmpty());
    }
}
