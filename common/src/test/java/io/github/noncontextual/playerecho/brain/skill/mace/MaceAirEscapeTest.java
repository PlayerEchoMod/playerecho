package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * fix-designs R6-5：锤兵空中逃生 escape:maceAir（EngageSlot 给出的避险 / 回血做法）。真 EngageSlot + 真 MaceAir：空战宏在滑翔时按被问的需要可行
 * （避险要 pressed，回血见 AirEscape.needed，两种都要逃生走廊）；被选中、需要换过去后同一个宏转 escape.glide；地面没有空战宏时不可行（R5-7c 照旧）
 */
class MaceAirEscapeTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final MaceAir air = new MaceAir(f.tiers).flightClear((a, b) -> true);
    final MaceDive hook = new MaceDive(f.h, Rng.seeded(1));
    final EngageSlot slot = new EngageSlot(List.of(new EngageSlot.Candidate(MaceAir.Lift.ELYTRA.key, air.entry(MaceAir.Lift.ELYTRA), "elytra")), air, hook, f.h);
    final SkillRun mount = new SkillRun(slot, Purpose.ATTACK, Band.MAIN, 0, 0, Situation.ENGAGE);
    final MaceAirEscape esc = slot.airEscape();

    MaceAirEscapeTest() {
        f.h.override("airEscape.glide", 1);
        f.h.override("airEat.glide", 1);
        f.s.mace.rocketStock = f.s.mace.fireworks = 32;
        f.s.mace.chestHotbar = 5;
        f.s.mace.groundY = f.s.mace.targetGroundY = 0;
        // 当前需要还是打；本 tick 的标签有 pressed（需要层问「换到避险可不可行」时就是这样）
        f.s.need = Need.FIGHT;
        f.s.needTags |= 1L << SituationTags.index("pressed");
        var t = f.s.target();
        t.pos = new Vec3(14, 0, 0); t.eye = new Vec3(14, 1.62, 0); t.dist = 24; t.inReach = t.crosshair = false;
    }

    /** 滑翔中、目标在下方：顺路锤砸接手（同 FlightContinuationMountTest 的空战来源），空战宏在空中跑 */
    private void airborneMacro() {
        f.s.self.onGround = false; f.s.self.gliding = true; f.s.mace.wearingElytra = true;
        f.s.self.pos = new Vec3(0, 20, 0); f.s.self.eye = new Vec3(0, 21.62, 0); f.s.self.vel = new Vec3(.4, -.4, 0);
        hook.offer();
        tick(0);
        assertTrue(slot.busy() && slot.airRunning(), "fixture: the mace macro runs in the air, state " + slot.state());
    }

    private void tick(long now) {
        f.s.tick = now;
        f.out.clear();
        slot.tick(mount, f.ctx, f.out::add);
    }

    @Test
    void theMaceSlotOffersItsStyleAndTheAirEscape() {
        assertEquals(List.of(slot, esc), slot.techniques());
        assertEquals(MaceAirEscape.ID, esc.id());
        assertTrue(esc.servesNeed(Need.AVOID) && esc.servesNeed(Need.HEAL) && !esc.servesNeed(Need.FIGHT));
        assertEquals(0, esc.fallback(Need.AVOID));
        assertEquals(0, esc.fallback(Need.HEAL), "UTIL1211: same layer as direct healing, compared by expected HP difference");
    }

    @Test
    void feasibleForTheAskedNeedWhileTheMacroIsAirborneWithACorridor() {
        airborneMacro();
        assertTrue(esc.feasible(f.ctx, Need.AVOID), "pressed, airborne macro, corridor clear: AVOID");
        f.s.self.hp = 8;
        var target = f.s.target();
        target.pos = new Vec3(4, 0, 0);
        target.eye = new Vec3(4, 1.62, 0);
        target.dist = target.pos.sub(f.s.self.pos).length();
        assertFalse(esc.feasible(f.ctx, Need.HEAL), "nothing to eat: not a HEAL technique");
        f.s.inv.slots.put(ItemIds.HEAL, 4);
        assertTrue(esc.feasible(f.ctx, Need.HEAL), "an apple and a nearby visible target: HEAL");
        target.visible = false;
        assertFalse(esc.feasible(f.ctx, Need.HEAL), "the nearby target must be visible");
        target.visible = true;
        f.s.needTags = 0;
        assertFalse(esc.feasible(f.ctx, Need.AVOID), "not pressed (e.g. a lethal fall): the macro would not turn away, so not feasible");
        f.s.needTags |= 1L << SituationTags.index("pressed");
        // 胸甲跳砸（风弹 / 珍珠起跳，离地没滑翔）出手前不转逃：砸中弹起时由 MaceAir.bounced 比（ac_m3_aesc_glide / ac_aireat_1）
        f.s.self.gliding = false;
        assertFalse(esc.feasible(f.ctx, Need.AVOID), "airborne but not gliding: the strike goes first");
        f.s.self.gliding = true;
        air.flightClear((a, b) -> false);
        assertFalse(esc.feasible(f.ctx, Need.AVOID), "no escape corridor");
        assertFalse(esc.feasible(f.ctx, Need.HEAL));
    }

    @Test
    void chosenTheSameMacroTurnsToTheGlideEscapeAndStaysFeasible() {
        airborneMacro();
        String before = slot.state();
        assertTrue(esc.feasible(f.ctx, Need.AVOID));
        f.s.need = Need.AVOID;
        tick(1);
        assertTrue(slot.escaping(), "the running macro itself turned away: " + before + " -> " + slot.state());
        assertEquals("escape.glide", air.phase());
        assertEquals(1, slot.picks().getOrDefault("glideSmash", 0), "same run continued: no new macro was drawn");
        assertTrue(esc.feasible(f.ctx, Need.AVOID), "while escaping it stays feasible (the candidate keeps it)");
        assertTrue(esc.feasible(f.ctx, Need.HEAL));
    }

    /** R5-7c 的目的不丢：地面（s21 指挥官那种，没有空战宏在空中）避险 / 回血都不可行 */
    @Test
    void onTheGroundWithoutAnAirborneMacroItIsNeverFeasible() {
        f.s.inv.slots.put(ItemIds.HEAL, 4);
        assertTrue(f.s.self.onGround);
        assertFalse(slot.busy());
        assertFalse(esc.feasible(f.ctx, Need.AVOID));
        assertFalse(esc.feasible(f.ctx, Need.HEAL));
        f.s.need = Need.AVOID;
        assertFalse(esc.ready(f.ctx));
    }
}
