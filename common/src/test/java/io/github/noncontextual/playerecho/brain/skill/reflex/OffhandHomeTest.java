package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 副手放什么只有 OffhandHome 一条规则；缓降箭从不进副手；宿主要副手空出弹药时按申请方的档换 */
class OffhandHomeTest {
    private static final String FLIGHT_ID = ItemIds.ROCKET, TIPPED = "minecraft:tipped_arrow";

    private static HabitView habit(String offhand) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return Map.of("offhand.mixedEngage", 8.0).getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return path.equals("offhand.default") ? offhand : fallback;
            }
        };
    }

    /** 副手图腾、快捷栏：2 号盾、7 号缓降箭、6 号飞行烟花（只有 id 与 #flightFirework，没有星） */
    private static Snapshot kit() {
        Snapshot s = new Snapshot();
        s.inv.offhand = ItemIds.TOTEM;
        s.inv.slots.put(ItemIds.SHIELD, 2);
        s.inv.slots.put(TIPPED, 7);
        s.inv.slots.put(ItemIds.SLOWFALL_ARROW, 7);
        s.inv.slots.put(FLIGHT_ID, 6);
        s.inv.slots.put(ItemIds.FLIGHT_ROCKET, 6);
        s.inv.slots.put(ItemIds.CROSSBOW, 0);
        s.inv.offhandSelectors.add(ItemIds.TOTEM);
        return s;
    }

    private static void fightWithCrossbow(Snapshot s) {
        var t = new Snapshot.EnemyView();
        t.dist = 20;
        s.targets.add(t);
        s.primary = CrossbowStyle.ID;
        s.usesRocketCrossbow = true;
    }

    private static String home(Snapshot s, String habit) {
        return OffhandHome.of(s, habit(habit)).item();
    }

    @Test
    void habitPicksShieldOrTotemByWhatTheKitHas() {
        Snapshot s = kit();
        assertEquals(ItemIds.SHIELD, home(s, "shield"));
        assertEquals(ItemIds.TOTEM, home(s, "totem"), "totem habit, totem in the offhand");
        s.inv.slots.remove(ItemIds.SHIELD);
        assertEquals(ItemIds.TOTEM, home(s, "shield"), "shield habit without a shield");
        s.host.boss = true;
        s.inv.slots.put(ItemIds.SHIELD, 2);
        assertEquals(ItemIds.TOTEM, home(s, "shield"), "boss keeps the totem");
    }

    @Test
    void onlyStarredRocketsClaimTheOffhandForTheCrossbow() {
        Snapshot s = kit();
        fightWithCrossbow(s);
        assertEquals(ItemIds.TOTEM, home(s, "totem"), "F23: a flight rocket is no ammunition, the totem stays");
        s.inv.slots.put(ItemIds.STAR_ROCKET, 5);
        assertEquals(ItemIds.STAR_ROCKET, home(s, "totem"));
        s.inv.offhand = FLIGHT_ID;
        s.inv.offhandSelectors.clear();
        s.inv.offhandSelectors.add(ItemIds.FLIGHT_ROCKET);
        assertFalse(OffhandHome.inPlace(s.inv, ItemIds.STAR_ROCKET), "a flight rocket in the offhand is not the starred one");
        s.inv.offhandSelectors.add(ItemIds.STAR_ROCKET);
        assertTrue(OffhandHome.inPlace(s.inv, ItemIds.STAR_ROCKET));
    }

    @Test
    void slowFallArrowNeverClaimsTheOffhand() {
        for (String habit : List.of("shield", "totem", "mixed"))
            for (int mask = 0; mask < 32; mask++) {
                Snapshot s = kit();
                if ((mask & 1) != 0) fightWithCrossbow(s);
                if ((mask & 2) != 0) s.inv.slots.put(ItemIds.STAR_ROCKET, 5);
                if ((mask & 4) != 0) s.host.offhandClear = Band.MAIN;
                if ((mask & 8) != 0) s.host.riptideOffhand = true;
                if ((mask & 16) != 0) s.host.boss = true;
                String home = home(s, habit);
                assertFalse(home.equals(ItemIds.SLOWFALL_ARROW) || home.equals(TIPPED), habit + " " + mask + " -> " + home);
            }
    }

    /** 缓降箭上弦时宿主要副手空出弹药：星烟花让位给习惯的图腾 / 盾，首领照旧图腾 */
    @Test
    void clearRequestKeepsRocketsOutOfTheOffhand() {
        Snapshot s = kit();
        fightWithCrossbow(s);
        s.inv.slots.put(ItemIds.STAR_ROCKET, 5);
        s.host.offhandClear = Band.MAIN;
        assertEquals(ItemIds.TOTEM, home(s, "totem"));
        assertEquals(ItemIds.SHIELD, home(s, "shield"));
        s.host.offhandClear = null;
        assertEquals(ItemIds.STAR_ROCKET, home(s, "totem"));
    }

    @Test
    void emptyOffhandFallsBackToTotemThenShield() {
        Snapshot s = kit();
        s.inv.offhand = null;
        s.inv.offhandSelectors.clear();
        s.host.riptideOffhand = true;
        s.inv.packSlots.put(ItemIds.TOTEM, 20);
        assertEquals(new OffhandHome.Pick(ItemIds.TOTEM, true), OffhandHome.of(s, habit("shield")), "wanted trident missing: totem first");
        s.inv.packSlots.clear();
        assertEquals(new OffhandHome.Pick(ItemIds.SHIELD, true), OffhandHome.of(s, habit("shield")));
    }

    /** 副手是星烟花、身上没有图腾和盾：EquipmentNormalizer 换不走，宿主得自己按 F 清副手（不干等） */
    @Test
    void rocketWithoutTotemOrShieldIsNotReachable() {
        Snapshot s = kit();
        fightWithCrossbow(s);
        s.inv.slots.remove(ItemIds.SHIELD);
        s.inv.offhand = FLIGHT_ID;
        s.inv.offhandSelectors.clear();
        s.inv.offhandSelectors.addAll(List.of(FLIGHT_ID, ItemIds.STAR_ROCKET));
        s.host.offhandClear = Band.MAIN;
        for (String habit : List.of("shield", "totem", "mixed")) assertFalse(OffhandHome.reachable(s, habit(habit)), habit);
        s.inv.packSlots.put(ItemIds.TOTEM, 20);
        assertTrue(OffhandHome.reachable(s, habit("shield")), "a totem in the pack: the normalizer swaps it in");
        s.inv.packSlots.clear();
        s.host.offhandClear = null;
        assertTrue(OffhandHome.reachable(s, habit("totem")), "no clear request: the rocket is the home and in place");
    }

    /** F25 一类：宿主在 MAIN 等副手空出弹药时，星烟花换回图腾也在 MAIN 交，不会被 BASELINE 以上的选格饿住 */
    @Test
    void clearRequestSwapsAtTheRequestersBand() {
        Snapshot s = kit();
        fightWithCrossbow(s);
        s.inv.offhand = FLIGHT_ID;
        s.inv.offhandSelectors.clear();
        s.inv.offhandSelectors.addAll(List.of(FLIGHT_ID, ItemIds.STAR_ROCKET));
        s.inv.slots.put(ItemIds.TOTEM, 3);
        s.host.offhandClear = Band.MAIN;
        var normalizer = new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        var run = new SkillRun(normalizer, null, Band.BASELINE, 0, 0, null);
        List<Intent> out = new ArrayList<>();
        normalizer.tick(run, new SkillContext(s, null, null, habit("totem"), null, Rng.of(new java.util.Random(1))), out::add);
        Intent swap = out.stream().filter(i -> i.get(Channel.HOTBAR) instanceof InvTxn).findFirst().orElseThrow(() -> new AssertionError(out.toString()));
        assertEquals(Band.MAIN, swap.band());
        assertEquals(List.of(InvOp.swapPlayer(36 + 3, Fetch.OFFHAND)), ((InvTxn) swap.get(Channel.HOTBAR)).clicks());
        s.host.offhandClear = null;
        assertEquals(ItemIds.STAR_ROCKET, home(s, "totem"), "request expired: the rocket goes back");
    }

    @Test
    void maceRoleAndAirCombatPreferTotemOverShieldHabit() {
        Snapshot s = kit();
        s.mace.column = true;
        assertEquals(ItemIds.SHIELD, home(s, "shield"), "a terrain probe alone does not imply a mace");
        s.mace.carries = true;
        assertEquals(ItemIds.TOTEM, home(s, "shield"), "mace fighter keeps totem in offhand and shield on hotbar");
        s.mace.carries = false;
        s.mace.wearingElytra = true;
        assertEquals(ItemIds.TOTEM, home(s, "shield"), "gliding / elytra fighter keeps totem in offhand");
        s.mace.wearingElytra = false;
        s.mace.airSkillActive = true;
        assertEquals(ItemIds.TOTEM, home(s, "shield"), "active air skill keeps totem in offhand");
    }

    private static Snapshot duel(int swords) {
        var s = kit();
        s.mace.column = true;
        s.mace.pearl = 5;
        s.self.hp = 20;
        s.self.maxHp = 20;
        s.self.armor = 20;
        for (int i = 0; i < swords; i++) {
            var enemy = new Snapshot.EnemyView();
            enemy.id = i + 1;
            enemy.visible = true;
            enemy.dist = 2;
            enemy.facingDot = 1;
            enemy.mainHandClass = "sword";
            s.targets.add(enemy);
        }
        return s;
    }

    /** UESC1216 副手：效用选盾 / 图腾，习惯 offhand.default 是使用代价——另一件要比习惯那件高出代价 + 近似平手带才换 */
    @Test void shieldOrTotemByValueWithTheHabitAsACost() {
        double margin = io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().prefCost() + io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get().tieBand();
        var idle = duel(0);
        assertArrayEquals(new double[]{0, 0}, OffhandHome.values(idle), 1e-12);
        assertEquals(ItemIds.TOTEM, home(idle, "totem"), "nobody around: the habit");
        assertEquals(ItemIds.SHIELD, home(idle, "shield"));
        var away = duel(1);
        away.targets.getFirst().facingDot = 0;
        double[] u = OffhandHome.values(away);
        assertTrue(u[0] > u[1] && u[0] - u[1] < margin, java.util.Arrays.toString(u));
        assertEquals(ItemIds.TOTEM, home(away, "totem"), "the shield is ahead but not by the habit's cost plus the band");
        var one = duel(1);
        u = OffhandHome.values(one);
        assertTrue(u[0] - u[1] > margin, java.util.Arrays.toString(u));
        assertEquals(ItemIds.SHIELD, home(one, "totem"), "a sword in reach at full health: blocking is worth more than the habit's cost");
        one.self.itemCooldowns.put(ItemIds.SHIELD, 1);
        assertEquals(ItemIds.TOTEM, home(one, "totem"), "disabled shield blocks nothing");
        assertEquals(ItemIds.SHIELD, home(one, "shield"), "the totem barely helps at full health: the shield habit stays");
        var low = duel(1);
        low.self.hp = 4;
        low.self.armor = 0;
        assertEquals(ItemIds.TOTEM, home(low, "shield"), "near death the totem is worth far more than the habit's cost");
    }

    @Test void failedChestAndOffhandInputsYieldForTwentyTicks() {
        for (int mode = 0; mode < 4; mode++) {
            var s = new Snapshot();
            var normalizer = new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
            var run = new SkillRun(normalizer, null, Band.BASELINE, 0, 0, null);
            var c = new SkillContext(s, null, null, habit("totem"), null, Rng.seeded(1));
            s.self.onGround = true;
            s.self.hp = 20;
            if (mode == 0) {
                s.mace.column = s.mace.wearingElytra = true;
                s.mace.chestHotbar = 4;
                s.need = io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
            } else if (mode == 3) s.inv.packSlots.put(ItemIds.TOTEM, 20);
            else s.inv.slots.put(ItemIds.TOTEM, mode == 1 ? 0 : 4);
            for (s.tick = 0; s.tick <= 26; s.tick++) {
                var list = new ArrayList<Intent>();
                normalizer.tick(run, c, list::add);
                if (s.tick >= 6 && s.tick < 26) assertTrue(list.isEmpty(), "mode " + mode + " tick " + s.tick);
                else {
                    assertEquals(1, list.size(), "mode " + mode + " tick " + s.tick);
                    var i = list.getFirst();
                    assertEquals(Band.REFLEX, i.band());
                    assertTrue(i.has(Channel.HOTBAR));
                    if (mode == 0) assertEquals(io.github.noncontextual.playerecho.brain.core.Button.CLICK, i.get(Channel.MOUSE_R));
                    if (mode == 1) assertEquals(OffhandSwap.F, i.get(Channel.HOTBAR));
                    if (mode == 2) assertEquals(ItemIds.TOTEM, i.get(Channel.HOTBAR));
                    if (mode == 3) assertInstanceOf(InvTxn.class, i.get(Channel.HOTBAR));
                }
            }
        }
    }

    @Test void successfulSwapClearsTheAttemptBeforeTheNextRefill() {
        var s = new Snapshot();
        s.inv.slots.put(ItemIds.TOTEM, 0);
        var normalizer = new EquipmentNormalizer(new OffhandSwap(new Dist.Fixed(0)));
        var run = new SkillRun(normalizer, null, Band.BASELINE, 0, 0, null);
        var c = new SkillContext(s, null, null, habit("totem"), null, Rng.seeded(1));
        var out = new ArrayList<Intent>();
        normalizer.tick(run, c, out::add);
        assertEquals(OffhandSwap.F, out.removeFirst().get(Channel.HOTBAR));
        s.tick = 5;
        s.inv.offhand = ItemIds.TOTEM;
        normalizer.tick(run, c, out::add);
        assertTrue(out.isEmpty());
        s.tick = 6;
        s.inv.offhand = null;
        normalizer.tick(run, c, out::add);
        assertEquals(OffhandSwap.F, out.removeFirst().get(Channel.HOTBAR));
    }
}
