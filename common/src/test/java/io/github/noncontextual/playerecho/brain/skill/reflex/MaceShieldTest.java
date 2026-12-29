package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.skill.MainHandShield;
import io.github.noncontextual.playerecho.brain.core.ItemCategories;
import io.github.noncontextual.playerecho.brain.core.ItemDemand;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.LoadoutPlan;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.DiveSim;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** 0.9.4 F7 重锤兵主手举盾（design/shield_axe_093.md F7，AC-MACE-SHIELD-1 单元部分） */
class MaceShieldTest {
    static final int SLOT = 4;

    /** 锤视图的兵：副手图腾、快捷栏 4 号格是盾、选着 0 号格（武器） */
    static Snapshot maceSelf() {
        Snapshot s = MaceDefenceTest.self(20, 12, 16);
        s.inv.offhand = ItemIds.TOTEM;
        s.inv.slots.remove(ItemIds.TOTEM);
        s.inv.slots.put(ItemIds.SHIELD, SLOT);
        s.inv.selected = 0;
        return s;
    }

    /** 头顶 12 格（水平偏 dx）悬停 hover 帧后竖直落下 */
    static DiveSim drop(double dx, int hover) {
        DiveSim sim = new DiveSim();
        DiveForecast.Body b = new DiveForecast.Body(dx, 12, 0, 0, 0, 0);
        for (int k = 0; k < hover; k++) {
            sim.states.add(b);
            sim.gliding.add(false);
            sim.fall.add(0.0);
        }
        double f = 0;
        for (int k = 1; k <= 60; k++) {
            DiveForecast.Body n = DiveForecast.ballisticStep(b);
            if (n.y() < b.y()) f += b.y() - n.y();
            b = n;
            sim.states.add(b);
            sim.gliding.add(false);
            sim.fall.add(f);
            if (b.y() <= 0) break;
            if (sim.contact < 0 && f > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(b.x(), b.y() + DiveForecast.EYE, b.z(), 0, 0, 0) <= DiveForecast.REACH)
                sim.contact = sim.states.size() - 1;
        }
        return sim;
    }

    /** 一段：每 tick 交的申请（tick → 申请），选格按授予的 HOTBAR 改（模拟输入层），跑到落地后 40 tick */
    static final class Run {
        final List<List<Intent>> ticks = new ArrayList<>();
        final MaceDefenceTest.Out out = new MaceDefenceTest.Out();
        int firstHold = -1, back = -1, raisedFor = 0;

        int firstShieldSlot() {
            for (int t = 0; t < ticks.size(); t++) for (Intent i : ticks.get(t)) if (i.get(Channel.HOTBAR) instanceof HotbarSlot h && h.slot() == SLOT) return t;
            return -1;
        }
    }

    static Run run(ResolvedProfile prof, Snapshot s, DiveSim sim, Dist judge, long seed, Consumer<Snapshot> each) {
        Run r = new Run();
        MaceDefence md = MaceDefenceTest.skill(prof, judge, r.out);
        SkillRun sr = new SkillRun(md, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, prof, null, Rng.seeded(seed));
        int end = sim.frames() + sim.delay + 40;
        for (int t = 0; t < end; t++) {
            s.tick = t;
            s.threats.clear();
            Snapshot.ThreatView v = sim.view(t);
            if (v != null) s.threats.add(v);
            if (each != null) each.accept(s);
            List<Intent> l = new ArrayList<>();
            md.tick(sr, c, l::add);
            r.ticks.add(l);
            boolean hold = false;
            for (Intent i : l) {
                if (i.get(Channel.HOTBAR) instanceof HotbarSlot h) s.inv.selected = h.slot();
                if (i.get(Channel.MOUSE_R) == Button.HOLD) hold = true;
            }
            if (hold && s.inv.selected == SLOT) {
                if (r.firstHold < 0) r.firstHold = t;
                r.raisedFor++;
            }
            if (r.firstHold >= 0 && r.back < 0 && s.inv.selected == 0) r.back = t;
        }
        return r;
    }

    static ResolvedProfile prof(long seed, int tier, double use) {
        ResolvedProfile p = MaceDefenceTest.soldier(seed);
        // 爱侧闪、不爱副手盾：主手盾按自己那条习惯算
        MaceDefenceTest.pin(p, 0, 1, tier);
        p.override("maceShield.use", use);
        return p;
    }

    static Dist judge(int tier) {
        return ContentRegistry.get().skill("reaction").tier(String.valueOf(tier)).dist("judge");
    }

    /** 档 3：先盯后举，按下那一 tick 同捆选盾格 + 右键按住，按下 + 5 ≤ 真实接触；之前不碰快捷栏；收尾后切回 0 号格 */
    @Test
    void tier3RaisesMainHandShieldInTime() {
        int n = 40, ok = 0, backOk = 0;
        for (long seed = 0; seed < n; seed++) {
            DiveSim sim = drop(0.3 + (seed % 10) * 0.1, 30);
            Run r = run(prof(seed, 3, 1), maceSelf(), sim, judge(3), seed, null);
            assertEquals(MaceDefence.Choice.SHIELD, r.out.choice, "seed " + seed);
            // 真实接触帧号 = 服务端 tick（tick t 看到 t − delay 帧）
            int contactTick = sim.contact;
            assertTrue(r.firstHold >= 0, "never raised, seed " + seed);
            assertEquals(r.firstShieldSlot(), r.firstHold, "shield slot selected before the raise (seed " + seed + ")");
            // 档 3 晚举：不在悬停时就举
            assertTrue(r.firstHold >= 30, "raised during the hover at " + r.firstHold);
            if (r.firstHold + MaceDefence.BLOCK_DELAY <= contactTick) ok++;
            // 落地（视图帧越界后 4 tick 无接触 = 结束）+ 收尾 4 tick + 切回
            if (r.back >= 0 && r.back - sim.frames() <= sim.delay + MaceDefence.MISS_TICKS + MaceDefence.SHIELD_AFTER + 3) backOk++;
            for (List<Intent> l : r.ticks) for (Intent i : l) assertEquals(Band.REFLEX, i.band());
        }
        System.out.printf("F7 tier3 main-hand shield: raised >= 5 before contact %d/%d, back to weapon %d/%d%n", ok, n, backOk, n);
        assertEquals(n, ok);
        assertEquals(n, backOk);
    }

    /** 档 1 / 2 也走主手盾（决定后就举；档 1 看见他往下掉才推）：档 2 这个高度都来得及；档 1 约四分之一来得及（作者 12-25「t5 我感觉挡住 5 次都行」） */
    @Test
    void lowerTiersRaiseToo() {
        for (int tier = 1; tier <= 2; tier++) {
            int ok = 0, n = 200;
            for (long seed = 0; seed < n; seed++) {
                DiveSim sim = drop(0.6, 30);
                Run r = run(prof(seed, tier, 1), maceSelf(), sim, judge(tier), seed, null);
                if (r.firstHold >= 0 && r.firstHold + MaceDefence.BLOCK_DELAY <= sim.contact) ok++;
            }
            System.out.printf("F7 tier %d raised in time %d/%d%n", tier, ok, n);
            assertTrue(tier == 1 ? ok >= 0.1 * n && ok <= 0.4 * n : ok >= 0.9 * n, "tier " + tier + " " + ok);
        }
    }

    /** 前提逐项：档 0、副手是盾、在吃东西、盾在冷却、快捷栏没盾 → 从不交盾格；不爱用只多扣一点，没别的躲法时照样举 */
    @Test
    void premises() {
        for (long seed = 0; seed < 10; seed++) {
            DiveSim sim = drop(0.6, 30);
            Snapshot cliff = maceSelf();
            cliff.idle.spots = (x, y, z) -> false;
            assertTrue(run(prof(seed, 3, 0), cliff, sim, judge(3), seed, null).firstShieldSlot() >= 0, "disliked but cheaper than the blow");
            assertEquals(-1, run(prof(seed, 0, 1), maceSelf(), sim, judge(3), seed, null).firstShieldSlot(), "tier 0");
            Snapshot soldier = maceSelf();
            assertTrue(run(prof(seed, 3, 1), soldier, sim, judge(3), seed, null).firstShieldSlot() >= 0, "totem offhand");
            Snapshot bare = maceSelf();
            bare.inv.offhand = null;
            assertTrue(run(prof(seed, 3, 1), bare, sim, judge(3), seed, null).firstShieldSlot() >= 0, "empty offhand");
            Snapshot off = maceSelf();
            off.inv.offhand = ItemIds.SHIELD;
            ResolvedProfile pinned = prof(seed, 3, 1);
            MaceDefenceTest.pin(pinned, 1, 0, 3);
            pinned.override("maceShield.use", 1);
            Run offRun = run(pinned, off, sim, judge(3), seed, null);
            assertEquals(-1, offRun.firstShieldSlot(), "offhand shield uses the offhand path");
            assertEquals(MaceDefence.Choice.SHIELD, offRun.out.choice, "offhand path unchanged");
            Snapshot eating = maceSelf();
            assertEquals(-1, run(prof(seed, 3, 1), eating, sim, judge(3), seed, q -> {
                q.self.usingItem = true;
                q.self.activeItem = "minecraft:golden_carrot";
            }).firstShieldSlot(), "eating");
            Snapshot cd = maceSelf();
            cd.self.itemCooldowns.put(ItemIds.SHIELD, 1);
            assertEquals(-1, run(prof(seed, 3, 1), cd, sim, judge(3), seed, null).firstShieldSlot(), "cooldown");
            Snapshot none = maceSelf();
            none.inv.slots.remove(ItemIds.SHIELD);
            assertEquals(-1, run(prof(seed, 3, 1), none, sim, judge(3), seed, null).firstShieldSlot(), "no shield");
        }
    }

    /** SHIELD1226 */
    @Test
    void offhandShieldFreesTheMainHand() {
        Snapshot s = maceSelf();
        s.inv.shieldHand = 2;
        SkillRun r = new SkillRun(MaceDefenceTest.skill(prof(0, 3, 1), judge(3), new MaceDefenceTest.Out()), null, Band.REFLEX, 0, 0, null);
        assertEquals(new HotbarSlot(2), MainHandShield.offhand(s, r, false).get(Channel.HOTBAR));
        assertFalse(MainHandShield.offhand(s, r, true).has(Channel.HOTBAR));
    }

    /** 时间不够（他落下来才看见）：不晚举，照现行抽（侧闪钉成唯一） */
    @Test
    void tooLateFallsBack() {
        int n = 20;
        for (long seed = 0; seed < n; seed++) {
            DiveSim sim = drop(0.6, 0);
            // 接触前 6 帧才看得见：r_judge ≥ 1 后 ETA < 转头 + 5 + 1
            sim.visibleFrom = sim.contact - 6;
            Run r = run(prof(seed, 3, 1), maceSelf(), sim, new Dist.Fixed(2), seed, null);
            assertEquals(-1, r.firstShieldSlot(), "late raise, seed " + seed + " choice " + r.out.choice);
            assertNotEquals(MaceDefence.Choice.SHIELD, r.out.choice);
        }
    }

    /** 看到他在空中切出斧：主手盾不多举，r_judge 后切回 */
    @Test
    void axeMidDiveSwitchesBack() {
        int n = 20, back = 0;
        for (long seed = 0; seed < n; seed++) {
            DiveSim sim = drop(0.6, 30);
            int[] axeFrom = {-1};
            Run first = run(prof(seed, 3, 1), maceSelf(), sim, judge(3), seed, null);
            axeFrom[0] = first.firstHold + 1;
            Run r = run(prof(seed, 3, 1), maceSelf(), sim, judge(3), seed, q -> {
                if (q.tick >= axeFrom[0]) for (Snapshot.ThreatView v : q.threats) if (v.visible) v.mainHandClass = "axe";
            });
            // 切回早于落地后的正常收尾
            if (r.back >= 0 && r.back < sim.frames() + sim.delay) back++;
        }
        System.out.printf("F7 axe mid-dive: switched back before landing %d/%d%n", back, n);
        assertTrue(back >= 0.9 * n, "back " + back);
    }

    private static Snapshot packed(int ticks) {
        var s = maceSelf();
        s.self.armor = s.self.toughness = s.self.protEpf = 0;
        s.idle.spots = (x, y, z) -> false;
        s.mace.carries = true;
        s.inv.slots.remove(ItemIds.SHIELD);
        s.inv.packSlots.put(ItemIds.SHIELD, 17);
        s.inv.mainKinds[17] = "SHIELD";
        String[] hot = {"SWORD", "SPEAR", "PEARL", "MACE", "AXE", "APPLE", "WIND", "GLIDER", "FLIGHT_FIREWORK"};
        System.arraycopy(hot, 0, s.inv.mainKinds, 0, hot.length);
        s.inv.fetchTicks = ticks;
        s.demand = new ItemDemand();
        return s;
    }

    @Test
    void givingUpTodaysGuardHasAPriceButDoesNotLockTheSlot() {
        var h = prof(12, 3, 1);
        MaceDefenceTest.pin(h, 0, 0, 3);
        h.override("tier.glide", 3);
        h.override("tier.firework", 3);
        h.override("tier.spearStab", 3);
        var s = packed(1);
        s.tick = 241;
        DefenceHands.choose(Map.of("none", 20.7, "pearl", 23.1), s, 1, 17, 0);
        var bag = LoadoutPlan.Inv.of(s);
        var move = LoadoutPlan.next(bag, ItemCategories.Ctx.of(s, h, bag.kinds));
        assertNotNull(move);
        assertEquals(17, move.from());
        assertEquals(SLOT, move.to());
        s.demand.checked(s.tick);
        s.inv.mainKinds[17] = "AXE";
        s.inv.mainKinds[SLOT] = "SHIELD";
        s.inv.packSlots.remove(ItemIds.SHIELD);
        s.inv.slots.put(ItemIds.SHIELD, SLOT);
        s.tick++;
        assertEquals("shield", DefenceHands.choose(Map.of("shield", 0., "pearl", 2.4), s, 1, SLOT, 0));
        bag = LoadoutPlan.Inv.of(s);
        var ctx = ItemCategories.Ctx.of(s, h, bag.kinds);
        assertNull(LoadoutPlan.next(bag, ctx));
        assertEquals(0, s.demand.early(s.tick));
        bag.now = ++s.tick;
        assertEquals("shield", DefenceHands.choose(Map.of("shield", 0., "pearl", .5), s, 1, SLOT, 0));
        assertEquals(new LoadoutPlan.Move(17, SLOT, 1.5), LoadoutPlan.next(bag, ctx));
        bag.now = ++s.tick;
        assertEquals("wind", DefenceHands.choose(Map.of("shield", 45.6, "wind", 12.7), s, 1, SLOT, 45.6));
        assertEquals(new LoadoutPlan.Move(17, SLOT, 2), LoadoutPlan.next(bag, ctx));
    }

    @Test
    void aTimelyShieldCompetesForTheAxeSlotBeforeItCanBeRaised() {
        var h = prof(12, 3, 1);
        MaceDefenceTest.pin(h, 0, 0, 3);
        h.override("tier.glide", 3);
        h.override("tier.firework", 3);
        h.override("tier.spearStab", 3);
        var sim = drop(0.6, 20);
        sim.glint = true;
        var s = packed(1);
        int[] prepared = {-1};
        var result = run(h, s, sim, new Dist.Fixed(2), 12, q -> {
            long last = q.tick - 1;
            if (!(q.demand.early(last) > 0)) return;
            assertEquals(-1, prepared[0]);
            assertEquals(-1, q.inv.slotOf(ItemIds.SHIELD));
            var bag = LoadoutPlan.Inv.of(q);
            bag.now = last;
            var move = LoadoutPlan.next(bag, ItemCategories.Ctx.of(q, h, bag.kinds));
            assertNotNull(move);
            assertEquals(17, move.from());
            assertEquals(SLOT, move.to());
            q.demand.checked(last);
            prepared[0] = (int) q.tick;
            q.inv.mainKinds[17] = "AXE";
            q.inv.mainKinds[SLOT] = "SHIELD";
            q.inv.packSlots.remove(ItemIds.SHIELD);
            q.inv.slots.put(ItemIds.SHIELD, SLOT);
        });
        assertTrue(result.out.decided >= result.out.latched + result.out.r);
        assertTrue(prepared[0] > result.out.decided);
        assertTrue(result.firstHold >= prepared[0]);
        assertTrue(result.firstHold + MaceDefence.BLOCK_DELAY <= sim.contact);
        assertEquals(ItemIds.TOTEM, s.inv.offhand);

        var slow = packed(DiveForecast.HORIZON);
        var late = run(h, slow, sim, new Dist.Fixed(2), 12, q -> assertEquals(0, q.demand.early(q.tick - 1)));
        assertEquals(-1, late.firstHold);
    }

    /** 会主手举盾的兵，盾在背包也会占上空格；习惯关、档 0 不占 */
    @Test
    void loadoutBringsShieldBack() {
        ResolvedProfile p = MaceDefenceTest.soldier(1);
        p.override("maceShield.use", 1);
        p.override("tier.maceDefence", 3);
        var inv = new LoadoutPlan.Inv();
        inv.kinds[15] = inv.offhand = "SHIELD";
        var ready = new io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx(p, java.util.Set.of("SHIELD"));
        assertEquals(new LoadoutPlan.Move(15, 0, 3), LoadoutPlan.next(inv, ready));
        inv.kinds[2] = "SHIELD";
        assertNull(LoadoutPlan.next(inv, ready), "already on the hotbar");
        inv.kinds[2] = null;
        p.override("maceShield.use", 0);
        assertNull(LoadoutPlan.next(inv, ready), "habit off");
        p.override("maceShield.use", 1);
        p.override("tier.maceDefence", 0);
        assertNull(LoadoutPlan.next(inv, ready), "tier 0");
    }
}
