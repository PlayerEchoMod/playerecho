package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EngageBackboneTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final EngageSlot slot = new EngageSlot(List.of(), null, null, null);
    final SkillRun run = new SkillRun(slot, null, Band.MAIN, 0, 0, Situation.IDLE);

    EngageBackboneTest() {
        f.h.override("mace.opener.ground", 0);
        f.s.mace.spear = 8; f.s.inv.selected = 8;
        f.s.mace.weapons = List.of(new WeaponProfile(8, 0, 2, 4.5, 0, 5, 20, 0, 0, true, true, null));
        f.s.self.onGround = false; f.s.self.vel = new Vec3(0, -.23, 0);
    }

    void tick() { f.out.clear(); slot.tick(run, f.ctx, f.out::add); f.s.tick++; }

    @Test void groundedMemoryAtTheFeetDoesNotHoldTheDivingPitch() {
        f.s.self.onGround = true;
        f.s.self.eye = new Vec3(0, 1.62, 0);
        f.s.self.pitch = 85;
        var t = f.s.target();
        t.visible = false;
        t.remembered = true;
        t.pos = new Vec3(.05, 0, 0);
        t.eye = new Vec3(.05, 1.62, 0);
        tick();
        var look = (Aim) f.out.stream().filter(i -> i.has(Channel.LOOK)).findFirst().orElseThrow().get(Channel.LOOK);
        assertEquals(f.s.self.eye.y(), look.at().y(), 1e-6);
    }

    @Test void idleHopDoesNotReplaceTheHeldSpearWithAMace() {
        f.s.targets.clear(); tick();
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR)), "idle composition must keep a usable weapon during an ordinary hop");
    }

    @Test void fallingWithVisibleOrRememberedOpponentStillEquipsMaceImmediately() {
        for (boolean visible : new boolean[]{true, false}) {
            var combat = new EngageSlot(List.of(), null, null, null);
            var mount = new SkillRun(combat, null, Band.MAIN, 0, 0, Situation.IDLE);
            f.s.target().visible = visible; f.out.clear(); combat.tick(mount, f.ctx, f.out::add);
            assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof HotbarSlot selected && selected.slot() == 0),
                    "combat falling must retain its immediate mace preparation, visible=" + visible);
        }
    }

    @Test void enteringFromGroundChaseKeepsTheAxeUntilASmashIsPossible() {
        f.s.mace.axe = 1;
        f.s.inv.selected = 1;
        f.s.self.fallDistance = 0.5f;
        tick();
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR)));
        var falling = new EngageSlot(List.of(), null, null, null);
        f.s.self.fallDistance = 2;
        f.out.clear();
        falling.tick(new SkillRun(falling, null, Band.MAIN, 0, 0, Situation.IDLE), f.ctx, f.out::add);
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof HotbarSlot selected && selected.slot() == 0));
    }

    @Test void idleNonWeaponStillReturnsToAWeaponAfterSettling() {
        f.s.targets.clear(); tick(); f.s.inv.selected = 7; tick();
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR)));
        f.s.tick += EngageSlot.SETTLE; tick();
        assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof HotbarSlot selected && selected.slot() == 0));
    }
}
