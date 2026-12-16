package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.control.HotbarLayout.Cat;
import io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** v3_contracts §9 计划函数（所有兵同一条，player_layer_1213 §5 第 1 条）：格位照 kit、补关键物与吃的那一格、条件项、排好了没有下一步、应急拿武器 */
class LoadoutPlanTest {
    static String[] soldier() {
        String[] k = new String[36];
        String[] hot = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "TOOL", null, "FOOD"};
        System.arraycopy(hot, 0, k, 0, 9);
        k[9] = "TOTEM";
        k[10] = "BLOCKS";
        k[11] = "APPLE";
        return k;
    }

    static String[] general() {
        String[] k = new String[36];
        String[] hot = {"CROSSBOW", "SWORD", "APPLE", "TOTEM", "BLOCKS", "PEARL", "SHIELD", "FIREWORK", "FOOD"};
        System.arraycopy(hot, 0, k, 0, 9);
        return k;
    }

    /** 默认指挥官 kit（NullKits.rank COMMANDER）的 36 格种类：图腾在副手，3 号格空着 */
    static String[] commander() {
        String[] k = new String[36];
        String[] hot = {"MACE", "AXE", "APPLE", null, "BLOCKS", "PEARL", "WIND", "FLIGHT_FIREWORK", "FOOD"};
        System.arraycopy(hot, 0, k, 0, 9);
        k[9] = "GLIDER";
        k[10] = "MACE";
        k[11] = "SPEAR";
        return k;
    }

    /** 运行中的输入 */
    static LoadoutPlan.Inv inv(String[] kinds, int reserved) {
        LoadoutPlan.Inv v = new LoadoutPlan.Inv();
        System.arraycopy(kinds, 0, v.kinds, 0, 36);
        v.reserved = reserved;
        return v;
    }

    static Ctx ctx(String[] k, boolean spawn) {
        return new Ctx(habit(Map.of()), 20, spawn, false, Ctx.carried(k, null, false));
    }

    static String[] settle(String[] k) {
        return apply(k, LoadoutPlan.plan(inv(k, -1), ctx(k, true)).perm());
    }

    static String[] apply(String[] k, int[] perm) {
        String[] out = new String[36];
        for (int i = 0; i < 36; i++) out[i] = perm[i] < 0 ? null : k[perm[i]];
        return out;
    }

    static String[] swap(String[] k, Move m) {
        String[] out = k.clone();
        out[m.from()] = k[m.to()];
        out[m.to()] = k[m.from()];
        return out;
    }

    static int count(String[] k, Cat c) {
        int n = 0;
        for (String s : k) if (LoadoutPlan.cat(s) == c) n++;
        return n;
    }

    static String[] shuffled(String[] kit, long seed) {
        List<String> l = new ArrayList<>(Arrays.asList(kit));
        Collections.shuffle(l, new Random(seed));
        return l.toArray(new String[0]);
    }

    static Move next(String[] k, int reserved, String offhand) {
        LoadoutPlan.Inv v = inv(k, reserved);
        v.offhand = offhand;
        return LoadoutPlan.plan(v, new Ctx(habit(Map.of()), 20, false, false, Ctx.carried(k, offhand, false))).next();
    }

    static Move next(String[] k, int reserved) {
        return LoadoutPlan.plan(inv(k, reserved), ctx(k, false)).next();
    }

    @Test
    void kitSlotsStayAsTheKitPutThem() {
        for (String[] k : List.of(soldier(), general(), commander())) {
            String[] s = settle(k);
            for (int i = 0; i < 9; i++) if (k[i] != null) assertEquals(k[i], s[i], "slot " + i + " is not sorted");
            assertNull(next(k, 4), "runtime: nothing to do on a kit as it came");
        }
        String[] k = soldier();
        k[0] = null;
        k[20] = "SWORD";
        assertNull(next(k, 4), "a sword in the backpack is not put back into a layout slot (no layout)");
    }

    @Test
    void shuffledKitsLoseNothingAndRuntimeConverges() {
        for (String[] kit : List.of(soldier(), general(), commander()))
            for (long seed = 1; seed <= 30; seed++) {
                String[] k = shuffled(kit, seed);
                String[] s = settle(k);
                for (Cat c : Cat.values()) if (c != Cat.EMPTY) assertEquals(count(k, c), count(s, c), "seed " + seed + " kept every " + c);
                assertNull(next(s, -1), "seed " + seed + ": spawn result needs no runtime move");
                String[] cur = k;
                int steps = 0;
                for (Move m = next(cur, 4); m != null; m = next(cur, 4)) {
                    assertTrue(m.from() >= 9 && m.to() < 9 && m.to() != 4, "a move lifts one backpack item onto a hotbar slot other than the flex slot: " + m);
                    assertNotEquals(Cat.OTHER, LoadoutPlan.cat(cur[m.from()]), "R2-1: misc items are not fetched at runtime");
                    cur = swap(cur, m);
                    assertTrue(++steps <= 20, "seed " + seed + " does not converge");
                }
            }
    }

    /** R2-1：鞘翅是杂项，运行中不从背包拿；出生时进空格 */
    @Test
    void elytraIsFetchedAtSpawnOnly() {
        String[] k = commander();
        LoadoutPlan.Inv at = inv(k, -1);
        at.reserved = 4;
        var plan = LoadoutPlan.plan(at, ctx(k, true));
        assertEquals(new Move(9, 3), plan.next(), "at spawn the elytra goes into the first empty slot, the rest stays where the kit put it");
        assertNull(next(k, 4), "R2-1: at runtime the elytra is not lifted out of the backpack (backpack wear path)");
        String[] s = apply(k, plan.perm());
        assertEquals("GLIDER", s[3]);
        for (int i : new int[]{0, 1, 2, 4, 5, 6, 7, 8}) assertEquals(k[i], s[i], "slot " + i);
        assertNull(next(s, 4));
        String[] full = new String[36];
        String[] hot = {"MACE", "SWORD", "APPLE", "WIND", "FLIGHT_FIREWORK", "PEARL", "TOTEM", "SPEAR", "AXE"};
        System.arraycopy(hot, 0, full, 0, 9);
        full[9] = "GLIDER";
        assertNull(next(full, -1), "key items never evict weapons / flight gear / totem / healing");
    }

    /** R2-3：图腾 / 推进烟花在快捷栏或副手里已有就不拿，两处都没有才从背包拿（进空格） */
    @Test
    void offhandSwapItemsCountInTheOffhand() {
        String[] m = new String[36];
        String[] mh = {"MACE", "AXE", "APPLE", null, "BLOCKS", "PEARL", "WIND", "FLIGHT_FIREWORK", "FOOD"};
        System.arraycopy(mh, 0, m, 0, 9);
        m[10] = "TOTEM";
        assertNull(next(m, 4, "TOTEM"), "a totem in the offhand counts");
        assertEquals(new Move(10, 3), next(m, 4, null));
        m[7] = null;
        m[12] = "FLIGHT_FIREWORK";
        assertEquals(new Move(10, 3), next(m, 4, "FLIGHT_FIREWORK"), "rockets in the offhand count; the totem still comes up");
    }

    // ---- 吃的那一格（player_layer_1213 §5 第 1 条：食物与金苹果共用一格）----

    @Test
    void eatSlotHoldsTheGoldenApple() {
        String[] k = new String[36];
        String[] hot = {"SWORD", "AXE", null, "TOTEM", "BLOCKS", "PEARL", null, null, null};
        System.arraycopy(hot, 0, k, 0, 9);
        k[9] = "FOOD";
        k[10] = "APPLE";
        assertEquals("APPLE", settle(k)[2], "spawn: the golden apple takes the first free slot");
        assertTrue(Arrays.stream(settle(k), 0, 9).noneMatch("FOOD"::equals), "food stays in the backpack");
        assertEquals(new Move(10, 2), next(k, 4));
        k[10] = "ENCHANTED_APPLE";
        k[11] = "APPLE";
        assertEquals(new Move(10, 2), next(k, 4), "enchanted first, one slot for both");
        String[] s = swap(k, new Move(10, 2));
        assertNull(next(s, 4), "the other golden apple and the food stay in the backpack");
    }

    @Test
    void eatSlotHoldsFoodWhenThereIsNoGoldenApple() {
        String[] k = new String[36];
        String[] hot = {"SWORD", "AXE", null, "TOTEM", "BLOCKS", "PEARL", null, null, null};
        System.arraycopy(hot, 0, k, 0, 9);
        k[9] = "FOOD";
        assertEquals(new Move(9, 2), next(k, 4));
        String[] s = swap(k, new Move(9, 2));
        assertNull(next(s, 4));
        String[] full = s.clone();
        for (int h : new int[]{6, 7, 8}) full[h] = "OTHER";
        full[12] = "SPEAR";
        var plan = LoadoutPlan.plan(inv(full, 4), new Ctx(habit(Map.of("tier.spearStab", 1.0, "lunge.use", 1.0)), 20, false, false, Ctx.carried(full, null, false)));
        assertNotEquals(2, plan.next() == null ? -1 : plan.next().to(), "an extra does not push the only food off the hotbar");
    }

    /** 饿了：解饿取食物（Fetch → LoadoutPlan.target）换进金苹果那一格，吃完整理把金苹果换回同一格；另放的 kit 食物格不补 */
    @Test
    void hungryEatingSwapsFoodIntoTheAppleSlotAndBack() {
        String[] k = new String[36];
        String[] hot = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", null, null, null};
        System.arraycopy(hot, 0, k, 0, 9);
        k[15] = "FOOD";
        assertNull(next(k, 4), "with a golden apple on the hotbar food is not kept there");
        int to = LoadoutPlan.target(inv(k, 4), "FOOD", 0);
        assertEquals(2, to, "food goes into the eat slot, not the free slot 6");
        String[] eating = swap(k, new Move(15, to));
        assertEquals("FOOD", eating[2]);
        assertEquals("APPLE", eating[15]);
        WorkSlots work = new WorkSlots();
        work.borrowed(15, to, eating[15], eating[to]);
        assertEquals(new Move(15, 2), work.next(i -> eating[i]));
        assertNull(next(swap(eating, new Move(15, 2)), 4));
        LoadoutPlan.Inv held = inv(k, 4);
        held.hold(2);
        assertEquals(6, LoadoutPlan.target(held, "FOOD", 0), "an apple slot in use is not taken: ordinary target");
    }

    @Test
    void kitFoodSlotNextToAnAppleIsNotRefilled() {
        String[] k = soldier();
        k[8] = null;
        k[20] = "FOOD";
        assertNull(next(k, 4), "the kit's own food slot is not kept up once eaten");
    }

    private static HabitView habit(Map<String, Double> v) {
        return new HabitView() {
            public double num(String key, double fallback) { return v.getOrDefault(key, fallback); }

            public String str(String key, String fallback) { return fallback; }
        };
    }

    @Test
    void conditionalResidentsUseTheSameHabits() {
        var v = hot("MACE", "APPLE");
        v.kinds[9] = "GLIDER";
        v.kinds[11] = "SPEAR";
        v.kinds[12] = "MACE";
        v.marks[12] = "MACE_BREACH";
        var carried = Ctx.carried(v.kinds, null, false);
        assertNull(LoadoutPlan.plan(v, new Ctx(habit(Map.of()), 20, false, false, carried)).next());
        assertEquals(new Move(9, 2), LoadoutPlan.plan(v, new Ctx(null, 10, false, true, carried)).next());
        var spear = habit(Map.of("tier.spearStab", 1.0, "lunge.use", 1.0));
        var stabbing = new Ctx(spear, 20, false, false, carried);
        assertEquals(new Move(11, 2), LoadoutPlan.plan(v, stabbing).next());
        v.kinds[5] = "SPEAR";
        assertNull(LoadoutPlan.plan(v, stabbing).next());
        var breach = habit(Map.of("tier.quickSwap", 2.0, "attrSwap.use", 1.0));
        assertEquals(new Move(12, 2), LoadoutPlan.plan(v, new Ctx(breach, 20, false, false, carried)).next());
        assertNull(LoadoutPlan.plan(v, new Ctx(breach, 19, false, false, carried)).next());
        var fb = habit(Map.of("tier.quickSwap", 2.0, "breachSwap.use", 1.0));
        var swap = new Ctx(fb, 20, false, false, carried);
        assertNull(LoadoutPlan.plan(v, swap).next());
        carried.add("SWORD");
        assertEquals(new Move(12, 2), LoadoutPlan.plan(v, swap).next());
        v.kinds[3] = "MACE";
        v.marks[3] = "MACE_BREACH";
        assertNull(LoadoutPlan.plan(v, swap).next());
    }

    @Test
    void emptyThenPreferredThenAnUnclaimedSlot() {
        var v = hot("MACE", "SWORD", "APPLE", "WIND", "TOOL", "PEARL", "TOTEM", "AXE", "BLOCKS");
        v.kinds[11] = "SPEAR";
        var h = habit(Map.of("tier.spearStab", 1.0, "lunge.use", 1.0));
        var ctx = new Ctx(h, 20, false, false, Ctx.carried(v.kinds, null, false));
        assertEquals(new Move(11, 4), LoadoutPlan.plan(v, ctx).next());
        v.reserved = 4;
        assertEquals(new Move(11, 8), LoadoutPlan.plan(v, ctx).next());
        v.hold(8);
        assertNull(LoadoutPlan.plan(v, ctx).next());
        v.kinds[6] = null;
        assertEquals(new Move(11, 6), LoadoutPlan.plan(v, ctx).next());
    }

    @Test
    void emergencyFetchesOnlyAWeaponWhenTheHotbarHasNone() {
        String[] k = soldier();
        assertNull(LoadoutPlan.weapon(inv(k, 4), ctx(k, false)));
        k[0] = null;
        k[20] = "SWORD";
        k[1] = null;
        k[21] = "AXE";
        assertEquals(new Move(20, 0), LoadoutPlan.weapon(inv(k, 4), ctx(k, false)), "the first empty slot");
        String[] g = general();
        g[0] = null;
        g[22] = "CROSSBOW";
        assertNull(LoadoutPlan.weapon(inv(g, 4), ctx(g, false)), "a sword on the hotbar is a usable weapon");
        g[1] = null;
        g[23] = "SWORD";
        g[6] = "TRIDENT";
        assertEquals(Cat.SPEAR, LoadoutPlan.cat(g[6]));
        assertEquals(new Move(23, 0), LoadoutPlan.weapon(inv(g, 4), ctx(g, false)), "without crossbow use the sword comes up");
        String[] m = new String[36];
        String[] hot = {"OTHER", "APPLE", "WIND", "FLIGHT_FIREWORK", "PEARL", "TOTEM", "GLIDER", "BLOCKS", "FOOD"};
        System.arraycopy(hot, 0, m, 0, 9);
        m[15] = "SWORD";
        assertEquals(new Move(15, 8), LoadoutPlan.weapon(inv(m, -1), ctx(m, false)),
                "no slot for a sword in the kit: any unclaimed slot, right to left (the kit's food next to an apple is not kept)");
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
        s.mace.backpackFlex = 4;
        LoadoutPlan.Inv v = LoadoutPlan.Inv.of(s);
        assertEquals("MACE", v.kinds[0]);
        assertEquals("OTHER", v.kinds[1]);
        assertEquals("OTHER", v.kinds[2]);
        assertNull(v.kinds[3]);
        assertEquals("SPEAR", v.kinds[11]);
        assertEquals(4, v.reserved);
        s.inv.mainKinds[1] = "SWORD";
        assertEquals("SWORD", LoadoutPlan.Inv.of(s).kinds[1], "the snapshot's own kinds win");
    }

    // ---- hotbar_v2 §2：取物原子的目标格（LoadoutPlan.target，唯一出口）----

    static LoadoutPlan.Inv hot(String... hot) {
        LoadoutPlan.Inv v = new LoadoutPlan.Inv();
        System.arraycopy(hot, 0, v.kinds, 0, hot.length);
        return v;
    }

    @Test
    void targetTakesTheFirstEmptySlot() {
        assertEquals(7, LoadoutPlan.target(hot(soldier()), "PEARL", 0));
        assertEquals(3, LoadoutPlan.target(hot("SWORD", "AXE", "APPLE", null, "BLOCKS", "PEARL", "TOOL", null, "FOOD"), "WIND", 0));
    }

    @Test
    void targetWithoutEmptySlotsReplacesTheRightmostThatIsNeitherALifesaverNorInUse() {
        String[] full = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "TOOL", "WIND", "FOOD"};
        assertEquals(8, LoadoutPlan.target(hot(full), "SHIELD", 0));
        assertEquals(6, LoadoutPlan.target(hot(full), "SHIELD", 8), "the slot the current move uses this tick stays; wind charges at 7 go last (P-112)");
        String[] lifesaversRight = {"SWORD", "AXE", "TOOL", "TOTEM", "BLOCKS", "FOOD", "WIND", "APPLE", "PEARL"};
        assertEquals(5, LoadoutPlan.target(hot(lifesaversRight), "SHIELD", 0), "golden apples and pearls are never swapped out (owner 11-06), wind charges go last (P-112)");
    }

    /** hotbar_lru_1207 §3 b：没有空格时换下最久没用的一格（只有真动作才算用），不是最右一格 */
    @Test
    void targetSwapsOutTheLeastRecentlyUsedSlot() {
        String[] full = {"SWORD", "AXE", "APPLE", "TOTEM", "BLOCKS", "PEARL", "TOOL", "WIND", "FOOD"};
        LoadoutPlan.Inv v = hot(full);
        v.now = 1000;
        Arrays.fill(v.lastUse, 900);
        v.lastUse[1] = 100;
        assertEquals(1, LoadoutPlan.target(v, "SHIELD", 0), "the axe idled longest");
        v.lastUse[1] = 990;
        v.lastUse[8] = 995;
        assertEquals(6, LoadoutPlan.target(v, "SHIELD", 0), "food was just eaten: the oldest unprotected slot (tie → rightmost) goes");
    }

    /** §1 B1：选中格本身是空的（显装把手上那件收进了背包）也可以放，不再落到最右可换格挤掉图腾 */
    @Test
    void anEmptySelectedSlotTakesTheFetch() {
        assertEquals(4, LoadoutPlan.target(hot("SPEAR", "PEARL", "WIND", "SWORD", null, "TOTEM", "APPLE", "FLIGHT_FIREWORK", "GLIDER"), "MACE", 4));
    }

    /** 保命物不换（作者 11-06「不管档位必上」，hotbar_lru_1207 §7）：只剩保命物与在用格时没有能放的格 */
    @Test
    void lifesaversStayEvenUnderLru() {
        LoadoutPlan.Inv v = hot("APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "PEARL", "SWORD");
        v.now = 1000;
        v.lastUse[8] = 999;
        assertEquals(8, LoadoutPlan.target(v, "SHIELD", 0), "the sword was just used but it is the only slot that can go");
        v.held[8] = true;
        assertEquals(-1, LoadoutPlan.target(v, "SHIELD", 0));
    }

    /**
     * 11-07 b089r（flight_travel underscore_flight_landing_then_leader_restart）：_________ 出生排好后快捷栏 8 是鞘翅、4 是图腾、没有空格；
     * 出生就喷增益药，取药不换下鞘翅与推进烟花（跟随起飞只认快捷栏里的这两样，运行中 / 赶路时的整理补不回来），换右边第一格别的；只剩它们能换时照旧换
     */
    @Test
    void targetSwapsTheElytraOutOnlyWhenNothingElseCanGo() {
        String[] underscore = {"MACE", "SWORD", "APPLE", "WIND", "TOTEM", "PEARL", "SPEAR", "FLIGHT_FIREWORK", "GLIDER"};
        assertEquals(6, LoadoutPlan.target(hot(underscore), "POTION", 0), "elytra (8) and flight rockets (7) stay; the spear goes (acc089)");
        String[] onlyFlight = {"APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "FLIGHT_FIREWORK", "GLIDER"};
        assertEquals(8, LoadoutPlan.target(hot(onlyFlight), "POTION", 0), "nothing else can go: swapped as before");
    }

    /** design/item_categories.md §9a.3 */
    @Test
    void fetchedFoodGoesIntoTheEatSlotAndThePlanThenSettles() {
        LoadoutPlan.Inv v = hot("MACE", "AXE", "APPLE", "MACE", "BLOCKS", "PEARL", "WIND", "FLIGHT_FIREWORK", "MACE");
        v.kinds[9] = "GLIDER";
        v.kinds[11] = "FOOD";
        v.reserved = 4;
        v.offhand = "TOTEM";
        int to = LoadoutPlan.target(v, "FOOD", 8);
        assertEquals(2, to);
        swapKinds(v, 11, to);
        WorkSlots work = new WorkSlots();
        work.borrowed(11, to, v.kinds[11], v.kinds[to]);
        Move m = work.next(i -> v.kinds[i]);
        assertEquals(new Move(11, 2), m, "the golden apple comes back into the same slot");
        swapKinds(v, m.from(), m.to());
        assertNull(LoadoutPlan.plan(v, ctx(v.kinds, false)).next(), "at most one move and the plan is settled");
    }

    private static void swapKinds(LoadoutPlan.Inv v, int a, int b) {
        String t = v.kinds[a];
        v.kinds[a] = v.kinds[b];
        v.kinds[b] = t;
    }

    /**
     * R7-1（world_handoff can_fight_again）：穿着鞘翅、快捷栏满、金苹果在背包。取物原来从 8 往左挑、胸甲不是保命物 → 挤掉 8 号胸甲 → chestHotbar = −1 →
     * 俯冲不 ready。身体状态在用的胸甲不挤；不穿鞘翅时照旧可挤
     */
    @Test
    void targetDoesNotEvictTheChestplateKeptForLandingWhileWearingAnElytra() {
        Snapshot s = new Snapshot();
        String[] hot = {"MACE", "AXE", "PEARL", "BLOCKS", "WIND", "FLIGHT_FIREWORK", "FOOD", "SWORD", "CHESTPLATE"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.inv.mainKinds[12] = "APPLE";
        s.mace.chestHotbar = 8;
        s.mace.wearingElytra = true;
        assertEquals(7, LoadoutPlan.target(LoadoutPlan.Inv.of(s), "APPLE", 0), "the chestplate for swapping back on landing stays");
        s.mace.wearingElytra = false;
        assertEquals(8, LoadoutPlan.target(LoadoutPlan.Inv.of(s), "APPLE", 0), "not wearing the elytra: the spare chestplate can go");
    }

    /** R7-1：锤兵空战宏在跑时它的锤 / 风弹 / 推进烟花 / 胸甲 / 鞘翅都在用；在用的、保命物、选中格都挤不了 → −1（取物不成，技能本 tick 不 ready） */
    @Test
    void targetSkipsTheRunningAirMacroItemsAndIsNoneWhenNothingElseIsLeft() {
        Snapshot s = new Snapshot();
        String[] hot = {"MACE", "APPLE", "PEARL", "GLIDER", "WIND", "FLIGHT_FIREWORK", "FOOD", "PEARL", "CHESTPLATE"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, 9);
        s.inv.mainKinds[12] = "MACE";
        s.mace.mace = 0;
        s.mace.elytraHotbar = 3;
        s.mace.wind = 4;
        s.mace.firework = 5;
        s.mace.chestHotbar = 8;
        assertEquals(8, LoadoutPlan.target(LoadoutPlan.Inv.of(s), "MACE", 6));
        s.mace.airSkillActive = true;
        assertEquals(-1, LoadoutPlan.target(LoadoutPlan.Inv.of(s), "MACE", 6), "only lifesavers, the selected slot and the macro's items are left");
        LoadoutPlan.Inv v = LoadoutPlan.Inv.of(s);
        v.kinds[6] = null;
        assertEquals(6, LoadoutPlan.target(v, "MACE", 6), "an empty slot is still a place to put it");
    }

    @Test
    void targetIsNoneWhenOnlyLifesaversAndTheSlotInUseAreLeft() {
        String[] k = {"APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "PEARL", "APPLE", "PEARL", "SWORD"};
        assertEquals(-1, LoadoutPlan.target(hot(k), "WIND", 8));
        k[8] = null;
        assertEquals(8, LoadoutPlan.target(hot(k), "WIND", 8), "an empty selected slot is still a place to put it");
    }

    @Test void runtimeFoodIsReplacedUnlessBorrowed() {
        var v = hot("SWORD", "FOOD");
        v.kinds[10] = "APPLE";
        var ctx = ctx(v.kinds, false);
        assertEquals(new Move(10, 1), LoadoutPlan.plan(v, ctx).next());
        v.borrowed = 1 << 1;
        assertNull(LoadoutPlan.plan(v, ctx).next());
        assertFalse(LoadoutPlan.retain(v, ctx, new Move(10, 1)));
    }

    @Test void residentOrPlannedMealDoesNotMakeARoundTrip() {
        var v = hot("SWORD", "WIND");
        v.kinds[12] = "TOOL";
        Move back = new Move(12, 1);
        assertFalse(LoadoutPlan.retain(v, ctx(v.kinds, false), back));
        v.kinds[0] = "MACE";
        assertTrue(LoadoutPlan.retain(v, ctx(v.kinds, false), back));
        v.kinds[1] = "APPLE";
        assertTrue(LoadoutPlan.retain(v, ctx(v.kinds, false), back));
    }

    @Test void unconditionalProtectionAndHeldSlotSurviveGroundWingPreparation() {
        var v = hot("SWORD", "AXE", "SPEAR", "TOOL", "MACE", "PEARL", "TOTEM", "GLIDER", "OTHER");
        v.hold(8);
        v.kinds[10] = "CHESTPLATE";
        assertEquals(new Move(10, 3), LoadoutPlan.plan(v, ctx(v.kinds, false)).next());
        v.kinds[7] = null;
        v.kinds[11] = "GLIDER";
        assertEquals(new Move(11, 7), LoadoutPlan.plan(v, new Ctx(null, 20, false, true, Set.of())).next());
    }

    @Test void fullGroundKitKeepsBothWingsAndSpearWhenTotemIsMissing() {
        var v = hot("MACE", "SWORD", "APPLE", "GLIDER", "BLOCKS", "PEARL", "SPEAR", "FLIGHT_FIREWORK", "WIND");
        v.reserved = 4;
        v.kinds[24] = "TOTEM";
        var h = habit(Map.of("tier.glide", 1.0, "tier.firework", 1.0));
        var ctx = new Ctx(h, 20, false, false, Ctx.carried(v.kinds, null, false));
        assertNull(LoadoutPlan.plan(v, ctx).next());
    }
}
