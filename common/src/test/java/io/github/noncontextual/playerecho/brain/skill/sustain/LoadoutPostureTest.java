package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仪态高于保命（作者 11-08「仪态高于保命」，0.9.1-test.1 实机「左键右键都选不拿东西后，为啥 bot 会把物品在左右手交换来交换去」）：
 * 姿态车道摆手时背包整理让路；主手归姿态车道时整理不往选中格放、不从选中格拿（保命物必上照排，只是不进手上那一格）。
 * 夹具 = 实机 ____Y____ 07:34:41 的背包：锤兵排法，快捷栏 [锤, 空(选中), 苹果, 风弹, 苹果, 珍珠, 矛, 推进烟花, 鞘翅]，图腾刚从副手收进背包 12，斧收进 13
 */
class LoadoutPostureTest {
    private final Snapshot s = new Snapshot();
    private final List<String> events = new ArrayList<>();
    private final Loadout skill = new Loadout().listener((tick, what, move, why) -> events.add(what + " " + (move == null ? "-" : move.from() + ">" + move.to()) + " " + why));
    private final SkillRun run = new SkillRun(skill, null, Band.MAIN, 0, 0, null);
    private final SkillContext context = new SkillContext(s, null, null, new EatFix.Habits(), null, Rng.seeded(1));

    LoadoutPostureTest() {
        s.self.onGround = true;
        s.self.food = 20;
        s.need = Need.IDLE;
        String[] hot = {"MACE", null, "APPLE", "WIND", "APPLE", "PEARL", "SPEAR", "FLIGHT_FIREWORK", "GLIDER"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.inv.mainKinds[12] = "TOTEM";
        s.inv.mainKinds[13] = "AXE";
        s.mace.emptySlot = 1;
        s.inv.selected = 1;
        s.inv.offhandKind = null;
    }

    /** 两只手都照仪态空着了：主手（选中格 1）空、副手空 */
    private void handsEmptyAndSettled() {
        s.ceremony.main = Ceremony.Hold.EMPTY;
        s.ceremony.off = Ceremony.Hold.EMPTY;
        s.ceremony.mainEmpty = true;
        s.ceremony.offEmpty = true;
        s.ceremony.emptyPack = 14;
    }

    private List<InvTxn> tick(long t) {
        s.tick = t;
        var ops = new ArrayList<InvTxn>();
        skill.tick(run, context, i -> {
            if (i.get(Channel.HOTBAR) instanceof InvTxn x) ops.add(x);
        });
        return ops;
    }

    /** 有目标、快捷栏没武器：手上那格空着就放进去；仪态要空手时不放，skip 只报一次 */
    @Test
    void anEmergencyWeaponDoesNotGoIntoAHandThePostureKeepsEmpty() {
        String[] hot = {"OTHER", null, "APPLE", "WIND", "APPLE", "PEARL", "OTHER", "FLIGHT_FIREWORK", "GLIDER"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        var target = new Snapshot.EnemyView();
        target.visible = true;
        target.dist = 9;
        s.targets.add(target);
        handsEmptyAndSettled();
        for (long t = 0; t < 200; t++) assertTrue(tick(t).isEmpty(), "tick " + t + ": " + events);
        assertEquals(List.of("skip 13>1 posture"), events);
        s.ceremony.main = s.ceremony.off = Ceremony.Hold.DEFAULT;
        assertEquals(1, tick(200).size());
        handsEmptyAndSettled();
        s.ceremony.mainEmpty = false;
        assertTrue(tick(201).isEmpty(), "dropped, not resubmitted: " + events);
        assertFalse(skill.active());
        assertTrue(events.contains("giveUp 13>1 posture"), events.toString());
    }

    @Test
    void anItemPostureOnlyFreezesTheSelectedSlot() {
        s.ceremony.main = Ceremony.Hold.MACE;
        s.ceremony.mainMatch = true;
        s.inv.selected = 0;
        assertFalse(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 1)));
        assertTrue(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 0)), "into the hand");
        assertTrue(Loadout.touchesHand(s, new LoadoutPlan.Move(0, 20)), "out of the hand");
        s.ceremony.main = Ceremony.Hold.DEFAULT;
        assertFalse(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 0)), "the hand is the soldier's own");
    }
}
