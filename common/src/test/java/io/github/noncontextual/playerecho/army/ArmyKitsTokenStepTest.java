package io.github.noncontextual.playerecho.army;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** kit_token_oneclick_1216 §2：左键首领 kit 这一下发不发信物 */
class ArmyKitsTokenStepTest {
    private static Tokens.Plan plan(Tokens.Branch branch, boolean confirm, String cell) {
        return new Tokens.Plan(branch, confirm, cell, cell);
    }

    private static ArmyKits.TokenStep step(boolean mine, Tokens.Plan plan, boolean full, boolean tokenOnly) {
        return ArmyKits.step("null", "NULL", mine, plan, full, tokenOnly);
    }

    @Test void issuesWhenNobodyHoldsIt() {
        var issue = step(false, plan(Tokens.Branch.ISSUE, false, "本次 发 NULL 信物"), false, false);
        assertTrue(issue.issue());
        assertEquals("本次 发 NULL 信物", issue.cell());
        var takeover = step(false, plan(Tokens.Branch.TAKEOVER, false, "本次 接管 NULL 军 3 名"), false, false);
        assertTrue(takeover.issue());
        assertEquals("null", takeover.faction());
    }

    @Test void ownTokenIsNotReissued() {
        var s = step(true, null, true, false);
        assertFalse(s.issue());
        assertEquals("你带着 NULL 信物：只换装备", s.cell());
    }

    @Test void someoneElsesArmyIsNotTaken() {
        var s = step(false, plan(Tokens.Branch.REFUSED, false, "NULL 的信物在 Bob 身上 不能领取"), false, false);
        assertFalse(s.issue());
        assertEquals("NULL 的信物在 Bob 身上 不能领取：只换装备", s.cell());
    }

    @Test void neverDisbandsFromTheKitCell() {
        var s = step(false, plan(Tokens.Branch.DISBAND, true, "点两次 解散 NULL 军 4 名并发新信物"), false, false);
        assertFalse(s.issue());
        assertTrue(s.cell().contains("成为领袖"), s.cell());
        assertTrue(step(false, plan(Tokens.Branch.DISBAND, false, "本次 发新信物 旧信物作废"), false, false).issue());
    }

    @Test void noRoomForAnotherToken() {
        var s = step(false, plan(Tokens.Branch.ISSUE, false, "本次 发 NULL 信物"), true, false);
        assertFalse(s.issue());
        assertTrue(s.cell().startsWith("背包和副手都是信物"), s.cell());
    }

    @Test void tokenOnlyKitsDoNotPromiseEquipment() {
        assertEquals("你带着 NULL 信物", step(true, null, false, true).cell());
        assertEquals("NULL 的信物在 Bob 身上 不能领取",
                step(false, plan(Tokens.Branch.REFUSED, false, "NULL 的信物在 Bob 身上 不能领取"), false, true).cell());
    }
}
