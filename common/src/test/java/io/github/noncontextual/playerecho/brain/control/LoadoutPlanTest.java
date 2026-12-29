package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan.Move;
import io.github.noncontextual.playerecho.brain.core.ItemDemand;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** design/item_categories.md §10：快捷栏每格一个分，低的让高的，空格是 0 分 */
class LoadoutPlanTest {
    private static final HabitView HABIT = habit(Map.of("tier.glide", 3.0, "tier.firework", 3.0, "tier.quickSwap", 3.0, "tier.spearStab", 3.0));

    private static HabitView habit(Map<String, Double> v) {
        return new HabitView() {
            public double num(String key, double fallback) { return v.getOrDefault(key, fallback); }

            public String str(String key, String fallback) { return fallback; }
        };
    }

    static LoadoutPlan.Inv hot(String... hot) {
        LoadoutPlan.Inv v = new LoadoutPlan.Inv();
        System.arraycopy(hot, 0, v.kinds, 0, hot.length);
        v.demand = new ItemDemand();
        v.now = 1000;
        return v;
    }

    private static LoadoutPlan.Inv mace() {
        return hot("MACE", "SWORD", "APPLE", "WIND", "TOTEM", "PEARL", "SPEAR", "FLIGHT_FIREWORK", "GLIDER");
    }

    private static Ctx ctx(LoadoutPlan.Inv v) {
        return new Ctx(HABIT, Ctx.carried(v.kinds, v.offhand, false));
    }

    private static int target(LoadoutPlan.Inv v, int inUse) {
        return LoadoutPlan.target(v, inUse, ctx(v));
    }

    private static int[] move(LoadoutPlan.Inv v) {
        Move m = LoadoutPlan.next(v, ctx(v));
        return m == null ? null : new int[]{m.from(), m.to()};
    }

    @Test
    void emptySlotsFillUpBestFirst() {
        var v = hot("SWORD", null, "APPLE", null);
        v.kinds[10] = "FOOD";
        v.kinds[11] = "PEARL";
        v.kinds[12] = "BOX";
        LoadoutPlan.arrange(v, ctx(v));
        assertEquals("PEARL", v.kinds[1]);
        assertEquals("FOOD", v.kinds[3]);
        assertEquals("BOX", v.kinds[12], "nobody wants a box in the hand");
    }

    /** 斧平时排不上，要劈盾时那一锤值多少血它就值多少，挤掉最低的；过后慢慢降回去 */
    @Test
    void theItemAMoveNeedsTakesTheLowestSlotAndLeavesWhenTheNeedFades() {
        var v = mace();
        v.kinds[17] = "AXE";
        assertNull(move(v), "axe and spear are worth about the same");
        v.demand.want("AXE", 16, v.now);
        assertArrayEquals(new int[]{17, 6}, move(v));
        v.swap(17, 6);
        assertNull(move(v));
        v.now += 1600;
        assertNull(move(v), "back to its start, still no reason to swap again");
        v.demand.want("SPEAR", 9, v.now);
        assertArrayEquals(new int[]{17, 6}, move(v));
    }

    @Test
    void aSecondStackIsWorthLessAndASecondToolNothing() {
        var v = hot("SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "POTION", "POTION", "FOOD");
        v.kinds[9] = "SPEAR";
        assertArrayEquals(new int[]{9, 8}, move(v), "food 1 goes before the second potion 2.1");
        v.kinds[8] = "SWORD";
        assertArrayEquals(new int[]{9, 8}, move(v), "the second sword goes first");
        v.kinds[8] = "MACE";
        v.offhand = "TOTEM";
        assertArrayEquals(new int[]{9, 7}, move(v), "then the second potion");
    }

    /** 手边还有 60 支烟花，第二叠再值钱也用不上；只剩一支时才要 */
    @Test
    void aSecondStackOnlyMattersWhenTheFirstIsNearlyGone() {
        var v = mace();
        v.kinds[20] = "FLIGHT_FIREWORK";
        v.counts[7] = 60;
        v.counts[20] = 64;
        v.demand.want("FLIGHT_FIREWORK", 40, v.now);
        assertNull(move(v));
        v.counts[7] = 1;
        assertArrayEquals(new int[]{20, 6}, move(v));
    }

    @Test
    void fetchedItemsTakeTheEmptySlotOrTheLowestAndNeverTheHand() {
        var v = mace();
        assertEquals(6, target(v, 0));
        assertEquals(4, target(v, 6), "the spear is in hand, the totem is next");
        v.hold(4);
        assertEquals(5, target(v, 6), "then the pearls: nothing is kept by name");
        v.kinds[6] = null;
        assertEquals(6, target(v, 6), "an empty slot in hand is still a place to put it");
        for (int h = 0; h < 9; h++) v.hold(h);
        assertEquals(-1, target(v, -1));
    }

    @Test
    void whatTheSoldierCannotUseHasNoStart() {
        var v = mace();
        v.kinds[17] = "AXE";
        var plain = new Ctx(habit(Map.of()), Ctx.carried(v.kinds, null, false));
        assertEquals(new Move(17, 8, 5), LoadoutPlan.next(v, plain), "cannot glide, cannot stab: the elytra goes first");
    }

    @Test
    void arrangeLosesNothingAndSettles() {
        for (long seed = 1; seed <= 60; seed++) {
            var v = mace();
            String[] pack = {"AXE", "FOOD", "TOTEM", "POTION", "POTION", "ARROW", "BOX", "BLOCKS", "COBWEB"};
            System.arraycopy(pack, 0, v.kinds, 9, pack.length);
            List<String> l = new ArrayList<>(Arrays.asList(v.kinds));
            Collections.shuffle(l, new Random(seed));
            String[] was = l.toArray(String[]::new);
            System.arraycopy(was, 0, v.kinds, 0, 36);
            int[] perm = LoadoutPlan.arrange(v, ctx(v));
            for (int i = 0; i < 36; i++) assertEquals(perm[i] < 0 ? null : was[perm[i]], v.kinds[i], "seed " + seed);
            Arrays.sort(perm);
            for (int i = 1; i < 36; i++) assertTrue(perm[i] < 0 || perm[i] != perm[i - 1], "seed " + seed);
            assertNull(LoadoutPlan.next(v, ctx(v)), "seed " + seed);
            assertTrue(Arrays.stream(v.kinds, 0, 9).noneMatch(Objects::isNull), "full");
            for (String must : List.of("MACE", "SWORD", "APPLE", "WIND", "PEARL", "FLIGHT_FIREWORK", "GLIDER"))
                assertTrue(Arrays.asList(v.kinds).subList(0, 9).contains(must), "seed " + seed + " " + must);
        }
    }

    @Test
    void emergencyFetchesTheBestWeaponOnlyWhenTheHotbarHasNone() {
        var v = hot("APPLE", "TOTEM", null);
        v.kinds[20] = "AXE";
        v.kinds[21] = "SWORD";
        assertEquals(new Move(21, 2), LoadoutPlan.weapon(v, ctx(v)));
        v.kinds[2] = "AXE";
        assertNull(LoadoutPlan.weapon(v, ctx(v)));
    }

    @Test
    void kindsMapToTheLayoutCategories() {
        assertEquals(Cat.EMPTY, LoadoutPlan.cat(null));
        assertEquals(Cat.FIREWORK, LoadoutPlan.cat("FLIGHT_FIREWORK"));
        for (String other : new String[]{"GLIDER", "POTION", "BOX", "CHESTPLATE", "OTHER"}) assertEquals(Cat.OTHER, LoadoutPlan.cat(other), other);
        assertEquals(Cat.CROSSBOW, LoadoutPlan.cat("CROSSBOW"));
    }

    @Test
    void snapshotWithOnlyMaceSlotsIsReadAsTheSameInventory() {
        Snapshot s = new Snapshot();
        s.mace.mace = 0;
        s.mace.emptySlot = 3;
        s.mace.spearInv = 11;
        LoadoutPlan.Inv v = LoadoutPlan.Inv.of(s);
        assertEquals("MACE", v.kinds[0]);
        assertEquals("OTHER", v.kinds[1]);
        assertEquals("OTHER", v.kinds[2]);
        assertNull(v.kinds[3]);
        assertEquals("SPEAR", v.kinds[11]);
        s.inv.mainKinds[1] = "SWORD";
        assertEquals("SWORD", LoadoutPlan.Inv.of(s).kinds[1], "the snapshot's own kinds win");
    }

    /** 落地要换回的胸甲、空中连段正在用的几样不动 */
    @Test
    void itemsInUseStay() {
        Snapshot s = new Snapshot();
        String[] hot = {"MACE", "OTHER", "OTHER", "GLIDER", "WIND", "FLIGHT_FIREWORK", "OTHER", "OTHER", "CHESTPLATE"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.mace.mace = 0;
        s.mace.elytraHotbar = 3;
        s.mace.wind = 4;
        s.mace.firework = 5;
        s.mace.chestHotbar = 8;
        s.mace.wearingElytra = true;
        var v = LoadoutPlan.Inv.of(s);
        assertTrue(v.held[8]);
        assertFalse(v.held[0]);
        s.mace.airSkillActive = true;
        v = LoadoutPlan.Inv.of(s);
        for (int h : new int[]{0, 3, 4, 5, 8}) assertTrue(v.held[h], "slot " + h);
    }
}
