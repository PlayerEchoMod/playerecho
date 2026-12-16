package io.github.noncontextual.playerecho.brain.skill.reflex;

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
        // 应对权重全给侧闪：主手盾不走抽签，选上盾只能是 F7 的规则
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

    /** 档 1 / 2 也走主手盾（决定后就举；档 1 不推演，看见下落就举），这个高度都来得及 */
    @Test
    void lowerTiersRaiseToo() {
        for (int tier = 1; tier <= 2; tier++) {
            int ok = 0, n = 20;
            for (long seed = 0; seed < n; seed++) {
                DiveSim sim = drop(0.6, 30);
                Run r = run(prof(seed, tier, 1), maceSelf(), sim, judge(tier), seed, null);
                if (r.firstHold >= 0 && r.firstHold + MaceDefence.BLOCK_DELAY <= sim.contact) ok++;
            }
            System.out.printf("F7 tier %d raised in time %d/%d%n", tier, ok, n);
            assertTrue(ok >= 0.9 * n, "tier " + tier + " " + ok);
        }
    }

    /** 前提逐项：习惯关、档 0、非锤视图且副手不是图腾、副手是盾、在吃东西、盾在冷却、快捷栏没盾 → 从不交盾格 */
    @Test
    void premises() {
        for (long seed = 0; seed < 10; seed++) {
            DiveSim sim = drop(0.6, 30);
            assertEquals(-1, run(prof(seed, 3, 0), maceSelf(), sim, judge(3), seed, null).firstShieldSlot(), "habit off");
            assertEquals(-1, run(prof(seed, 0, 1), maceSelf(), sim, judge(3), seed, null).firstShieldSlot(), "tier 0");
            // 11-16 作者「每个习惯图腾的都应该主手举盾」（preview.10）：不在锤模式但副手是图腾也走主手盾；副手不是图腾才不走
            Snapshot soldier = maceSelf();
            assertTrue(run(prof(seed, 3, 1), soldier, sim, judge(3), seed, null).firstShieldSlot() >= 0, "not mace mode, totem offhand");
            Snapshot bare = maceSelf();
            bare.inv.offhand = null;
            assertEquals(-1, run(prof(seed, 3, 1), bare, sim, judge(3), seed, null).firstShieldSlot(), "not mace mode, no totem offhand");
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

    /** 整理条件项：会主手举盾、饱食 ≥ 18、盾只在背包 → 盾进快捷栏（不挑格）；饿了不拿；习惯关 / 档 0 不拿 */
    @Test
    void loadoutBringsShieldBack() {
        ResolvedProfile p = MaceDefenceTest.soldier(1);
        p.override("maceShield.use", 1);
        p.override("tier.maceDefence", 3);
        var inv = new LoadoutPlan.Inv();
        inv.kinds[15] = inv.offhand = "SHIELD";
        var ready = new io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx(p, 20, false, false, java.util.Set.of("SHIELD"));
        assertEquals(new LoadoutPlan.Move(15, 0), LoadoutPlan.plan(inv, ready).next());
        inv.kinds[2] = "SHIELD";
        assertNull(LoadoutPlan.plan(inv, ready).next(), "already on the hotbar");
        inv.kinds[2] = null;
        assertNull(LoadoutPlan.plan(inv, new io.github.noncontextual.playerecho.brain.core.ItemCategories.Ctx(p, 17, false, false, ready.carried())).next());
        p.override("maceShield.use", 0);
        assertNull(LoadoutPlan.plan(inv, ready).next(), "habit off");
        p.override("maceShield.use", 1);
        p.override("tier.maceDefence", 0);
        assertNull(LoadoutPlan.plan(inv, ready).next(), "tier 0");
    }
}
