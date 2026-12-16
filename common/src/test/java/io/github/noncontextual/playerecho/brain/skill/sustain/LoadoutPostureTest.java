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

    /** 前提：仪态照常时，计划要把背包 12 的图腾放进空着的选中格 1（保命物必上）——实机来回的那一步 */
    @Test
    void withoutPostureThePlanPutsTheTotemIntoTheSelectedEmptySlot() {
        var ops = tick(0);
        assertEquals(1, ops.size(), events.toString());
        assertEquals(List.of(InvOp.pickup(12), InvOp.pickup(37), InvOp.pickup(12)), ops.getFirst().clicks(), "Move 12 > 1, the owner-log loop step");
    }

    /** 两手空手、已经摆好：碰选中格的那一步不开，200 tick 一笔背包事务都没有，skip 只报一次 */
    @Test
    void emptyHandsAreNotRefilledAndTheStateConverges() {
        handsEmptyAndSettled();
        for (long t = 0; t < 200; t++) assertTrue(tick(t).isEmpty(), "tick " + t + ": " + events);
        assertEquals(List.of("skip 12>1 posture"), events, "one skip line, no start / end churn");
    }

    /** 姿态车道还在摆手（主手还拿着斧）：整理一笔都不开，不碰选中格的也不开 */
    @Test
    void nothingStartsWhileThePostureLaneIsStillArranging() {
        handsEmptyAndSettled();
        s.ceremony.mainEmpty = false;
        s.inv.mainKinds[1] = "AXE";
        s.inv.mainKinds[13] = null;
        s.inv.mainKinds[20] = "WIND";
        s.inv.mainKinds[3] = null;
        s.mace.emptySlot = 3;
        for (long t = 0; t < 50; t++) assertTrue(tick(t).isEmpty(), events.toString());
        assertEquals(List.of("skip - posture"), events);
        // 副手还没收：同样让路
        s.ceremony.mainEmpty = true;
        s.ceremony.offEmpty = false;
        events.clear();
        assertTrue(tick(60).isEmpty());
        assertTrue(s.handsSettling());
        // 没地方放（快捷栏、背包都没空格）= 姿态车道摆不了，算摆好了
        s.ceremony.emptyPack = -1;
        s.ceremony.emptyHotbar = -1;
        assertFalse(s.handsSettling());
    }

    /** 主手设了物品、已经拿着：不碰选中格的步照做（这里把背包 12 的图腾放进空格 3），碰选中格的不做 */
    @Test
    void anItemPostureOnlyFreezesTheSelectedSlot() {
        s.ceremony.main = Ceremony.Hold.MACE;
        s.ceremony.mainMatch = true;
        s.inv.selected = 0;
        var ops = tick(0);
        assertEquals(1, ops.size(), "slot 1 is not the hand: arrangement goes on " + events);
        assertEquals(List.of(InvOp.pickup(12), InvOp.pickup(37), InvOp.pickup(12)), ops.getFirst().clicks());
        assertFalse(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 1)));
        assertTrue(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 0)), "into the hand");
        assertTrue(Loadout.touchesHand(s, new LoadoutPlan.Move(0, 20)), "out of the hand");
        s.ceremony.main = Ceremony.Hold.DEFAULT;
        assertFalse(Loadout.touchesHand(s, new LoadoutPlan.Move(12, 0)), "照常：the hand is the soldier's own");
    }

    /**
     * 喷隐身（实机 ____Y____ 07:31:44、____N____ 07:35:57）：药刚取上快捷栏 6、还没选中 → 姿态车道在摆，整理不开；选中 6 拿着药时计划要的「风弹回 6」碰手上那格，不开
     */
    @Test
    void theSplashThrowKeepsItsPotionInHand() {
        s.self.kitClass = "mace";
        s.ceremony.forced = Ceremony.Forced.SPLASH;
        s.ceremony.forcedId = 1;
        s.ceremony.forcedRole = SplashClusters.Role.FEET;
        String[] hot = {"MACE", "AXE", "APPLE", "SPEAR", "APPLE", "PEARL", "POTION", "FLIGHT_FIREWORK", "GLIDER"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.inv.mainKinds[12] = null;
        s.inv.mainKinds[13] = "WIND";
        s.mace.emptySlot = -1;
        s.inv.selected = 1;
        s.ceremony.mainHotbar = 6;
        assertEquals(Ceremony.Hold.INVISIBILITY, s.handMain());
        assertTrue(s.handsSettling(), "the potion is on the hotbar but not in hand yet");
        assertTrue(tick(0).isEmpty(), events.toString());
        s.inv.selected = 6;
        s.ceremony.mainHotbar = -1;
        s.ceremony.mainMatch = true;
        assertFalse(s.handsSettling());
        for (long t = 1; t < 100; t++) assertTrue(tick(t).isEmpty(), "wind back into 6 would take the potion out of the hand: " + events);
        // 团里不扔的那名：主手照常，整理照做
        s.ceremony.forcedRole = SplashClusters.Role.SKIP;
        assertEquals(Ceremony.Hold.DEFAULT, s.handMain());
        assertEquals(1, tick(200).size());
    }

    /** 交了还没开背包（被拒着重交）时仪态改成空手、姿态车道开始摆：放弃这一笔，不往手上那格放 */
    @Test
    void aPendingStepIsDroppedWhenThePostureStartsArranging() {
        var first = tick(0);
        assertEquals(1, first.size());
        skill.denied(run, Intent.of(run).put(Channel.HOTBAR, first.getFirst()));
        handsEmptyAndSettled();
        s.ceremony.mainEmpty = false;
        assertTrue(tick(1).isEmpty(), "dropped, not resubmitted: " + events);
        assertFalse(skill.active());
        assertTrue(events.contains("giveUp 12>1 posture"), events.toString());
    }

    @Test void selectedReturnSlotDoesNotBlockAnotherOpenSlot() {
        handsEmptyAndSettled();
        s.inv.returnFrom = 13;
        s.inv.returnTo = s.inv.selected;
        s.inv.mainKinds[7] = null;
        var txn = tick(0).getFirst();
        assertEquals(InvTxn.Work.NONE, txn.work());
        assertEquals(InvOp.pickup(12), txn.clicks().getFirst());
        assertFalse(txn.clicks().contains(InvOp.pickup(36 + s.inv.selected)));
        assertEquals(-1, s.inv.forgetLoan);
    }
}
