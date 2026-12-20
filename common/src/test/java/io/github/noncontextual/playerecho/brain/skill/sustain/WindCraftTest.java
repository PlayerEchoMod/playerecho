package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.InvTxnRunner;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/** 旋风棒 2×2 原版合成风弹事务与 kit 旋风棒上限验证 */
class WindCraftTest {
    private static Snapshot snap(int windCount, int rodSlot, int rodCount, boolean fillRest) {
        Snapshot s = new Snapshot();
        if (windCount > 0) {
            s.inv.counts.put(ItemIds.WIND, windCount);
            s.inv.mainKinds[0] = "WIND";
            s.inv.mainCounts[0] = Math.min(64, windCount);
        }
        if (rodSlot >= 0 && rodCount > 0) {
            s.inv.mainKinds[rodSlot] = "BREEZE_ROD";
            s.inv.mainCounts[rodSlot] = rodCount;
            s.inv.counts.put(ItemIds.BREEZE_ROD, rodCount);
        }
        if (fillRest) {
            for (int i = 0; i < 36; i++) {
                if (s.inv.mainKinds[i] == null) {
                    s.inv.mainKinds[i] = "BLOCKS";
                    s.inv.mainCounts[i] = 64;
                }
            }
        }
        return s;
    }

    /** 模拟原版玩家 2×2 背包菜单（0=产出格，1=原料格，9–35=背包主区，36–44=快捷栏） */
    private static final class FakeCraftHands implements InvTxnRunner.Hands {
        final String[] kind = new String[46];
        final int[] count = new int[46];
        String cursorKind;
        int cursorCount;
        boolean open;

        FakeCraftHands(int rodScreenSlot, int rods) {
            kind[rodScreenSlot] = "BREEZE_ROD";
            count[rodScreenSlot] = rods;
        }

        private void refreshResult() {
            if ("BREEZE_ROD".equals(kind[1]) && count[1] > 0) {
                kind[0] = "WIND";
                count[0] = 4;
            } else {
                kind[0] = null;
                count[0] = 0;
            }
        }

        @Override public boolean playerMenu() { return true; }
        @Override public int menuId() { return 0; }
        @Override public boolean freshOwnedContainer() { return false; }
        @Override public boolean cursorEmpty() { return cursorKind == null || cursorCount <= 0; }
        @Override public boolean validSlot(int slot) { return slot >= 0 && slot < 46; }
        @Override public boolean slotEmpty(int slot) { return kind[slot] == null || count[slot] <= 0; }
        @Override public Object slot(int slot) { return (kind[slot] == null ? "" : kind[slot]) + ":" + count[slot]; }
        @Override public boolean holds(int slot, String k) { return Objects.equals(kind[slot], k); }
        @Override public int resolve(InvOp op) { return -1; }
        @Override public void openPlayer() { open = true; }
        @Override public void close() { open = false; }

        @Override public void click(InvOp op, int slot) {
            switch (op.kind()) {
                case PICKUP -> {
                    if (cursorEmpty()) {
                        cursorKind = kind[slot];
                        cursorCount = count[slot];
                        kind[slot] = null;
                        count[slot] = 0;
                    } else if (slotEmpty(slot)) {
                        kind[slot] = cursorKind;
                        count[slot] = cursorCount;
                        cursorKind = null;
                        cursorCount = 0;
                    } else if (Objects.equals(cursorKind, kind[slot])) {
                        int move = Math.min(cursorCount, 64 - count[slot]);
                        count[slot] += move;
                        cursorCount -= move;
                        if (cursorCount == 0) cursorKind = null;
                    }
                }
                case PICKUP_HALF -> {
                    if (cursorEmpty() && !slotEmpty(slot)) {
                        int take = (count[slot] + 1) / 2;
                        cursorKind = kind[slot];
                        cursorCount = take;
                        count[slot] -= take;
                        if (count[slot] == 0) kind[slot] = null;
                    }
                }
                case QUICK_MOVE -> {
                    if (slot == InvOp.CRAFT_OUT && "BREEZE_ROD".equals(kind[1]) && count[1] > 0) {
                        int crafted = count[1] * 4;
                        count[1] = 0;
                        kind[1] = null;
                        for (int i = 9; i < 45 && crafted > 0; i++) {
                            if (slotEmpty(i)) {
                                int put = Math.min(64, crafted);
                                kind[i] = "WIND";
                                count[i] = put;
                                crafted -= put;
                            }
                        }
                    }
                }
                default -> throw new IllegalArgumentException("unsupported " + op);
            }
            refreshResult();
        }

        int total(String k) {
            int sum = 0;
            for (int i = 9; i < 45; i++) if (k.equals(kind[i])) sum += count[i];
            return sum;
        }
    }

    @Test
    void craftsExactOneStackFrom64RodsAndMidAndSmallStacks() {
        int[][] cases = {
                {64, 48, 64},
                {24, 12, 48},
                {12, 0, 48}
        };
        for (int[] c : cases) {
            int rods = c[0], expectLeft = c[1], expectWind = c[2];
            WindCraft.Plan plan = WindCraft.plan(snap(0, 15, rods, false), false);
            assertNotNull(plan, "rods=" + rods);
            InvTxnRunner runner = new InvTxnRunner();
            FakeCraftHands hands = new FakeCraftHands(15, rods);
            runner.grant(plan.txn(), 10);
            runner.step(hands, 10, 0);
            assertTrue(plan.txn().finished() && plan.txn().result().done(), "result=" + plan.txn().result());
            assertTrue(hands.cursorEmpty());
            assertTrue(hands.slotEmpty(InvOp.CRAFT_IN_0), "合成格应无残留");
            assertEquals(expectLeft, hands.total("BREEZE_ROD"), "剩余旋风棒数");
            assertEquals(expectWind, hands.total("WIND"), "合成出的风弹数");
        }
    }

    @Test
    void respectsThresholdIdleAndInventorySpace() {
        // 有足够风弹不合成
        assertNull(WindCraft.plan(snap(32, 15, 64, false), true));
        // 9–16 颗仅空闲时补合成
        assertNull(WindCraft.plan(snap(12, 15, 64, false), false));
        assertNotNull(WindCraft.plan(snap(12, 15, 64, false), true));
        // <= 8 颗时战斗安全空档即可合成
        assertNotNull(WindCraft.plan(snap(8, 15, 64, false), false));
        assertNotNull(WindCraft.plan(snap(0, 15, 64, false), false));
        // 满包时 >16 根不合成（防残留），<=16 根可腾出原格允许合成
        assertNull(WindCraft.plan(snap(0, 15, 64, true), true));
        assertNotNull(WindCraft.plan(snap(0, 15, 16, true), true));
    }

    /** 已知带 2 组的（KITFMT1219） */
    private static final java.util.Set<String> TWO_STACKS = java.util.Set.of("person:slicee.null", "troop:law_elytramacer.lettuce", "person:Marlowww.mafia",
            "troop:cinder_captain.saparata", "person:ShoeBilly_.cinder", "person:FerreMC.nether", "person:TorrinTheTitan.nether",
            "person:Boosfer.kings_arc", "person:Lomedy.law_war");

    @Test
    void noKitHasMoreThanOneStackOfWindChargesInMainInventory() {
        java.util.List<String> two = new java.util.ArrayList<>();
        for (String id : io.github.noncontextual.playerecho.kits.KitFiles.ids()) {
            long stacks = io.github.noncontextual.playerecho.kits.KitFiles.main(id).stream().filter(r -> r.is("wind_charge")).count();
            if (stacks > 1) two.add(id);
        }
        assertEquals(TWO_STACKS, java.util.Set.copyOf(two), "主背包风弹不超过 1 组；名单只减不增");
    }
}
