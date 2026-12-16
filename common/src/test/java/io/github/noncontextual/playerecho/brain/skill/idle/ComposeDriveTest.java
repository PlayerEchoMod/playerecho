package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** AC-COMP-2 / 4 / 6 / 7 / 8：compose 搬到行军与战斗间隙（design/compose_4w_design.md §7） */
class ComposeDriveTest {
    static HabitDraw.Result draw(JsonObject tree, long seed) {
        var p = ContentRegistry.get().unit("null", null);
        return GaitDraw.draw(new HabitDraw.Result(p.withHabits(tree), Map.of(), Map.of()), Rng.seeded(seed));
    }

    static HabitView habit(Map<String, Double> m) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                Double v = m.get(path);
                return v == null ? fallback : v;
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    /** AC-COMP-7：末三项依次 compose.march、compose.lull、shield.rhythm；加入前已有的全部习惯逐项不变 */
    @Test
    void habitsAppended() throws Exception {
        var f = GaitDraw.class.getDeclaredField("NODES");
        f.setAccessible(true);
        String[] nodes = (String[]) f.get(null);
        var tail = List.of("compose.march", "compose.lull", "shield.rhythm", "buildYield", "portalFollow", "free",
                "realism", "idle", "ceremony", "splash", "glideStyle", "elytraSpear", "waitOut", "xbowHop", "windSmash");
        assertEquals(tail, Arrays.asList(nodes).subList(nodes.length - tail.size(), nodes.length));
        JsonObject tree = ContentRegistry.get().unit("null", null).habitTree();
        assertTrue(tree.has("compose") && tree.getAsJsonObject("shield").has("rhythm"), "legacy profile carries the new nodes");
        JsonObject without = tree.deepCopy();
        without.remove("compose");
        without.getAsJsonObject("shield").remove("rhythm");
        for (long seed = 0; seed < 2000; seed++) {
            var with = draw(tree, seed);
            var base = draw(without, seed);
            Map<String, Double> rest = new TreeMap<>(with.drawn());
            rest.keySet().removeIf(k -> k.startsWith("compose.") || k.startsWith("shield.rhythm.") || k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            Map<String, Double> baseRest = new TreeMap<>(base.drawn());
            baseRest.keySet().removeIf(k -> k.startsWith("buildYield.") || k.startsWith("portalFollow.") || k.startsWith("free.") || k.startsWith("realism.") || k.startsWith("idle.shield"));
            assertTrue(rest.containsKey("waitOut.use"));
            assertEquals(baseRest, rest, "seed " + seed);
            assertEquals(new TreeMap<>(base.labels()), new TreeMap<>(with.labels()), "seed " + seed);
            assertTrue(with.drawn().containsKey("compose.lull.sneak") && with.drawn().containsKey("shield.rhythm.p"));
        }
    }

    /**
     * AC-COMP-6 单元：p 的人群按"占比 ≈ p × 0.213"折算，中位 ∈ [0.06, 0.21]，作者 0.084 落在 q20–q60。
     * 生效的抽签暂是固定 1（等作者裁 AC-Q4-2 冲突），这里验的是 styles.json 里待启用的 proposedDraw
     */
    @Test
    void shieldRhythmShare() {
        JsonObject tree = ContentRegistry.get().unit("null", null).habitTree();
        var proposed = io.github.noncontextual.playerecho.brain.data.DistJson.parse(tree.getAsJsonObject("shield").getAsJsonObject("rhythm").get("proposedDraw"));
        assertEquals(1.0, draw(tree, 1).drawn().get("shield.rhythm.p"), "live draw stays 1 until the owner rules");
        int n = 2000;
        double[] share = new double[n];
        Rng prng = Rng.seeded(66);
        for (int i = 0; i < n; i++) share[i] = proposed.sample(prng) * 0.213;
        Arrays.sort(share);
        double med = share[n / 2];
        int below = 0;
        for (double v : share) if (v < 0.084) below++;
        double q = below / (double) n;
        System.out.printf("AC-COMP-6 unit: population median share %.3f, owner 0.084 at q%.2f%n", med, q);
        assertTrue(med >= 0.06 && med <= 0.21, "median " + med);
        assertTrue(q >= 0.2 && q <= 0.6, "owner quantile " + q);
    }

    // ---------------- 间隙模拟 ----------------

    static final class Lull {
        double lullTicks, sneakPress, selChanges, combos, jumps;
        int violUse, violLong, violPlan, violLock, violUnsafe;
        long nanos, ticks;
    }

    static Snapshot lullSnap() {
        Snapshot s = new Snapshot();
        var e = new Snapshot.EnemyView();
        e.dist = 4.5;
        e.pos = new Vec3(4.5, 0, 0);
        e.eye = new Vec3(4.5, 1.62, 0);
        e.visible = true;
        e.onGround = true;
        s.targets.add(e);
        s.self.onGround = true;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.inv.slots.put("#sword", 0);
        s.inv.slots.put("#axe", 1);
        s.inv.slots.put("#heal", 2);
        s.inv.slots.put("#block", 4);
        s.inv.slots.put("#pearl", 5);
        s.inv.slots.put("#food", 8);
        return s;
    }

    /** 一名兵对绕圈对手 36,000 tick（AC-COMP-4 场景） */
    static Lull lullRun(HabitView h, long seed, int ticks) {
        ComposeDrive d = new ComposeDrive();
        Snapshot s = lullSnap();
        Rng rng = Rng.seeded(seed), world = Rng.seeded(seed ^ 0x77);
        SkillContext c = new SkillContext(s, null, null, h, null, rng);
        SkillRun r = new SkillRun(d, null, Band.BASELINE, 0, 0, null);
        Lull o = new Lull();
        List<Intent> got = new ArrayList<>();
        int tier = (int) h.num("tier.base", 1);
        boolean prevSneak = false;
        int sneakRun = 0, useLeft = 0, lockLeft = 0;
        for (int t = 0; t < ticks; t++) {
            s.tick = t;
            var e = s.targets.get(0);
            e.estCooldown = (t % 12) / 12f;
            s.compose.plannedAttack = (t / 48 + 1) * 48L;
            if (useLeft > 0) useLeft--;
            else if (world.nextDouble() < 0.05 / 20) useLeft = 20;
            if (lockLeft > 0) lockLeft--;
            else if (world.nextDouble() < 0.02 / 4) lockLeft = 4;
            s.self.usingItem = useLeft > 0;
            s.inv.slotLock = lockLeft > 0 ? 1 : 0;
            boolean lull = ComposeDrive.inLull(s), unsafe = ComposeDrive.unsafe(s, tier);
            boolean plan = s.compose.plannedAttack - t <= ComposeDrive.PLAN_GUARD;
            int sneaks0 = d.sneaks, strings0 = d.strings;
            got.clear();
            long t0 = System.nanoTime();
            d.tick(r, c, got::add);
            o.nanos += System.nanoTime() - t0;
            o.ticks++;
            boolean sneak = false, hot = false;
            for (Intent it : got) {
                if (it.has(Channel.JUMP)) o.jumps++;
                if (it.get(Channel.SNEAK) == Boolean.TRUE) sneak = true;
                Object v = it.get(Channel.HOTBAR);
                if (v != null) {
                    hot = true;
                    if (s.self.usingItem) o.violUse++;
                    if (s.inv.slotLock > 0) o.violLock++;
                    if (plan && v instanceof HotbarSlot) o.violPlan++;
                    int sel = v instanceof HotbarSlot hs ? hs.slot() : s.inv.slotOf((String) v);
                    if (sel != s.inv.selected) {
                        s.inv.selected = sel;
                        o.selChanges++;
                    }
                }
            }
            if (plan && sneak && !prevSneak) o.violPlan++;
            if (unsafe && (d.sneaks > sneaks0 || d.strings > strings0)) o.violUnsafe++;
            sneakRun = sneak ? sneakRun + 1 : 0;
            if (sneakRun > ComposeDrive.SNEAK_MAX) o.violLong++;
            if (lull) {
                o.lullTicks++;
                if (sneak && !prevSneak) o.sneakPress++;
                if (sneak && hot) o.combos++;
            }
            prevSneak = sneak;
        }
        return o;
    }

    /** AC-COMP-4：间隙速率按作者实测、硬约束零违反、档 ≥ 2 对手将出手时不新开、间隙不跳；照报间隙 / 空闲倍数；AC-COMP-8 计时 */
    @Test
    void lullChannels() {
        JsonObject tree = ContentRegistry.get().unit("null", null).habitTree();
        int units = 20, ticks = 36_000;
        double[] sneakRate = new double[units], selRate = new double[units];
        List<Double> withHabit = new ArrayList<>();
        double combos = 0, jumps = 0;
        int viol = 0, violUnsafe = 0;
        long nanos = 0, n = 0;
        for (int u = 0; u < units; u++) {
            var dr = draw(tree, 100 + u).drawn();
            Map<String, Double> m = new java.util.HashMap<>(dr);
            m.put("tier.base", (double) (u % 4));
            Lull o = lullRun(habit(m), 500 + u, ticks);
            double mins = o.lullTicks / 1200.0;
            sneakRate[u] = o.sneakPress / mins;
            selRate[u] = o.selChanges / mins;
            if (dr.get("compose.lull.sneak") > 0) withHabit.add(sneakRate[u]);
            combos += o.combos;
            jumps += o.jumps;
            viol += o.violUse + o.violLong + o.violPlan + o.violLock;
            violUnsafe += o.violUnsafe;
            nanos += o.nanos;
            n += o.ticks;
        }
        double meanSneak = Arrays.stream(sneakRate).average().orElse(0), meanSel = Arrays.stream(selRate).average().orElse(0);
        withHabit.sort(null);
        double medHabit = withHabit.isEmpty() ? Double.NaN : withHabit.get(withHabit.size() / 2);
        System.out.printf("AC-COMP-4 unit: sneak presses/min mean %.2f (with habit median %.2f, n=%d), selection changes/min mean %.2f, combos %.0f, jumps %.0f, violations %d, unsafe starts %d; vs idle compose (owner idle 0.64 / 1.3): sneak x%.1f, hotbar x%.1f%n",
                meanSneak, medHabit, withHabit.size(), meanSel, combos, jumps, viol, violUnsafe, meanSneak / 0.64, meanSel / 1.3);
        System.out.printf("AC-COMP-8 lull: %.0f ns per unit-tick (n=%d)%n", nanos / (double) n, n);
        assertTrue(meanSneak >= 2.0 && meanSneak <= 4.5, "sneak mean " + meanSneak);
        assertTrue(medHabit >= 2.0 && medHabit <= 6.0, "sneak with-habit median " + medHabit);
        assertTrue(meanSel >= 6 && meanSel <= 16, "selection changes mean " + meanSel);
        assertTrue(combos > 0, "sneak + hotbar in the same tick");
        assertEquals(0, viol, "hard constraint violations");
        assertEquals(0, violUnsafe, "tier >= 2 started a sneak with the foe about to swing");
        assertEquals(0, jumps, "no lull jump");
    }

    // ---------------- 不抢键 ----------------

    /** EM1128-T1（BF1128.md「EM1128-T1」）：滚格被别的申请方切回后这一串结束、本段间隙不再滚；没被切回时照旧滚完再切回 */
    @Test
    void hotbarStringYieldsWhenOverridden() {
        Map<String, Double> m = Map.of("compose.lull.hotbar", 30.0, "compose.lull.sneak", 0.0, "tier.base", 1.0);
        for (boolean override : new boolean[] {false, true}) {
            ComposeDrive d = new ComposeDrive();
            Snapshot s = lullSnap();
            s.inv.selected = 0;
            SkillContext c = new SkillContext(s, null, null, habit(m), null, Rng.seeded(3));
            SkillRun r = new SkillRun(d, null, Band.BASELINE, 0, 0, null);
            List<Intent> got = new ArrayList<>();
            int overriddenAt = -1, asksAfter = 0, changes = 0, restored = 0;
            for (int t = 0; t < 400; t++) {
                s.tick = t;
                s.compose.plannedAttack = 100_000;
                got.clear();
                d.tick(r, c, got::add);
                Integer ask = null;
                for (Intent it : got) {
                    Object v = it.get(Channel.HOTBAR);
                    if (v != null) ask = v instanceof HotbarSlot hs ? hs.slot() : s.inv.slotOf((String) v);
                }
                if (overriddenAt >= 0 && ask != null) asksAfter++;
                if (override && overriddenAt < 0 && s.inv.selected != 0) {
                    // 打法这 tick 以 MAIN 切回剑，compose 的申请输掉
                    s.inv.selected = 0;
                    overriddenAt = t;
                    changes++;
                } else if (ask != null && ask != s.inv.selected) {
                    if (ask == 0) restored++;
                    s.inv.selected = ask;
                    changes++;
                }
            }
            if (override) {
                assertTrue(overriddenAt >= 0, "string started");
                assertEquals(0, asksAfter, "no hotbar request after being overridden in the same lull");
                assertEquals(2, changes, "one excursion + one switch back");
            } else {
                assertTrue(d.strings > 1, "strings " + d.strings);
                // 上一 tick 在近战段：快捷栏归打法，不开新串
                int before = d.strings;
                s.compose.melee = true;
                for (int t = 400; t < 800; t++) {
                    s.tick = t;
                    d.tick(r, c, x -> {});
                }
                assertEquals(before, d.strings, "no new string while the style held the melee phase");
                assertTrue(restored > 0, "restores to the weapon after a string");
            }
        }
    }

    /** 只用来当 IntentOwner 的桩 */
    static SkillRun owner(Band b, int sub, int reg) {
        return new SkillRun(new ComposeDrive(), null, b, reg, 0, null);
    }

    /** AC-COMP-2：同一通道上有高于 compose 的申请者时 compose 分不到；lookFree 为假时看路 100%；出手 tick 主手 = 出手武器；门外不申请 */
    @Test
    void neverOutranks() {
        ComposeDrive d = new ComposeDrive();
        Map<String, Double> m = new java.util.HashMap<>(Map.of("compose.march.glanceGap", 30.0, "compose.march.yawSd", 30.0,
                "compose.lull.sneak", 20.0, "compose.lull.hotbar", 10.0, "tier.base", 2.0));
        Snapshot s = lullSnap();
        Rng rng = Rng.seeded(9), world = Rng.seeded(10);
        SkillContext c = new SkillContext(s, null, null, habit(m), null, rng);
        SkillRun me = new SkillRun(d, null, Band.BASELINE, 20, 0, null);
        SkillRun nav = owner(Band.COMMAND, 0, 1), attack = owner(Band.MAIN, 0, 2), normalizer = owner(Band.BASELINE, 0, 3), sprintTail = owner(Band.MAIN, 0, 4),
                shield = owner(Band.PARALLEL, 0, 5), strafe = owner(Band.PARALLEL, 0, 6), aimTrack = owner(Band.BASELINE, 0, 7);
        Arbiter a = new Arbiter();
        List<Intent> intents = new ArrayList<>(), mine = new ArrayList<>();
        int stolen = 0, lookNotNav = 0, attackSlotWrong = 0, outside = 0, composeGranted = 0;
        // 行军 72,000 tick
        s.targets.clear();
        s.host.marching = true;
        for (int t = 0; t < 72_000; t++) {
            s.tick = t;
            s.host.navLookFree = world.nextDouble() < 0.6;
            s.host.navYaw = 0;
            intents.clear();
            mine.clear();
            Intent look = Intent.of(nav).put(Channel.LOOK, Aim.steady(new Vec3(0, 1.62, 8)));
            if (s.host.navLookFree) look.band(Band.BASELINE).subPriority(-1);
            intents.add(look);
            intents.add(Intent.of(nav).put(Channel.MOVE_PLANAR, new Move(1, 0)));
            d.tick(me, c, mine::add);
            if (!s.host.navLookFree && !mine.isEmpty()) outside++;
            intents.addAll(mine);
            a.resolve(t, intents, List.of());
            for (Intent g : a.granted()) {
                if (g.owner() == me) composeGranted++;
                if (g.has(Channel.LOOK) && g.owner() != nav && !s.host.navLookFree) lookNotNav++;
                if (g.owner() == me && g.has(Channel.MOVE_PLANAR)) stolen++;
            }
        }
        // 对峙 72,000 tick：出手每 24 tick（T 那一 tick 的出手捆 MAIN 带主武器），出手后 3 tick 疾跑尾段潜行，常态举盾、横移、跟踪瞄准一直在
        s.host.marching = false;
        s.targets.add(lullSnap().targets.get(0));
        for (int t = 0; t < 72_000; t++) {
            s.tick = t;
            long T = (t / 24 + 1) * 24L;
            s.compose.plannedAttack = T;
            s.targets.get(0).estCooldown = (t % 12) / 12f;
            intents.clear();
            mine.clear();
            boolean atT = t % 24 == 0;
            if (atT) intents.add(Intent.of(attack).put(Channel.HOTBAR, "#sword").put(Channel.MOUSE_L, Button.CLICK));
            if (t % 24 >= 1 && t % 24 <= 3) intents.add(Intent.of(sprintTail).put(Channel.SNEAK, true));
            if (t % 7 == 0) intents.add(Intent.of(normalizer).put(Channel.HOTBAR, "#sword"));
            intents.add(Intent.of(shield).put(Channel.MOUSE_R, Button.HOLD));
            intents.add(Intent.of(strafe).put(Channel.MOVE_PLANAR, new Move(0, 1)));
            intents.add(Intent.of(aimTrack).put(Channel.LOOK, Aim.steady(new Vec3(4.5, 1.62, 0))));
            d.tick(me, c, mine::add);
            boolean lull = ComposeDrive.inLull(s);
            for (Intent it : mine) {
                if (it.has(Channel.LOOK) || it.has(Channel.MOVE_PLANAR) || it.has(Channel.MOUSE_R) || it.has(Channel.MOUSE_L) || it.has(Channel.JUMP)) outside++;
                if (!lull && (it.has(Channel.SNEAK) || it.get(Channel.HOTBAR) instanceof HotbarSlot)) outside++;
            }
            intents.addAll(mine);
            a.resolve(t, intents, List.of());
            for (Intent g : a.granted()) {
                if (g.owner() == me) {
                    composeGranted++;
                    for (Intent other : intents)
                        if (other.owner() != me && !java.util.Collections.disjoint(other.channels(), g.channels())
                                && (other.band().value > g.band().value || other.band() == g.band() && other.subPriority() > g.subPriority())) stolen++;
                }
                if (atT && g.has(Channel.HOTBAR) && !"#sword".equals(g.get(Channel.HOTBAR))) attackSlotWrong++;
            }
            if (atT && a.get(Channel.HOTBAR) == null) attackSlotWrong++;
            // 选格回写（滚格要能看到选中变化）
            Object v = a.get(Channel.HOTBAR);
            if (v instanceof HotbarSlot hs) s.inv.selected = hs.slot();
            else if (v instanceof String sel) s.inv.selected = s.inv.slotOf(sel);
        }
        System.out.printf("AC-COMP-2 unit: compose granted %d bundles; stolen %d, look not nav while !lookFree %d, attack slot wrong %d, submits outside gates %d%n",
                composeGranted, stolen, lookNotNav, attackSlotWrong, outside);
        assertTrue(composeGranted > 0);
        assertEquals(0, stolen);
        assertEquals(0, lookNotNav);
        assertEquals(0, attackSlotWrong);
        assertEquals(0, outside);
    }

    /** AC-COMP-8：行军每兵每 tick 的 ns（照报，不设线） */
    @Test
    void costReport() {
        ComposeDrive d = new ComposeDrive();
        Snapshot s = new Snapshot();
        s.self.eye = new Vec3(0, 1.62, 0);
        s.host.marching = true;
        Rng rng = Rng.seeded(3);
        SkillContext c = new SkillContext(s, null, null, habit(Map.of("compose.march.glanceGap", 80.0, "compose.march.yawSd", 25.0, "tier.base", 2.0)), null, rng);
        SkillRun r = new SkillRun(d, null, Band.BASELINE, 0, 0, null);
        List<Intent> sink = new ArrayList<>();
        long[] ns = new long[5];
        for (int rep = 0; rep < ns.length + 2; rep++) {
            long t0 = System.nanoTime();
            for (int t = 0; t < 100_000; t++) {
                s.tick = rep * 100_000L + t;
                s.host.navLookFree = (t / 40) % 3 != 0;
                sink.clear();
                d.tick(r, c, sink::add);
            }
            if (rep >= 2) ns[rep - 2] = (System.nanoTime() - t0) / 100_000;
        }
        Arrays.sort(ns);
        System.out.printf("AC-COMP-8 march: median %d ns per unit-tick (5 x 100,000 ticks), glances %d%n", ns[2], d.glances);
        assertTrue(d.glances > 0);
    }
    /** AC-COMP-1 ③（0.8.1）：环顾上限按每兵 aim 终点误差的 99.9%（z 3.09）收：各 aim 档、各 compose 档的上限 T 满足 T(1 + over) + 3.09σ(T) ≤ max + 5，且 T ≤ max */
    @Test
    void acComp1GlanceFitPerTick() {
        var aim = ContentRegistry.get().skill("aim");
        double over = aim.json.getAsJsonObject("base").get("over").getAsDouble();
        for (int a = 0; a <= 3; a++) {
            var t = aim.tier(String.valueOf(a));
            if (t == null) continue;
            double sdAlong = t.num("sdAlong", 0.15), floor = t.num("floor", 2.5);
            for (double max : ComposeDrive.MAX_OFFSET) {
                double fit = ComposeDrive.glanceFit(max, over, sdAlong, floor);
                assertTrue(fit <= max + 1e-9 && fit >= 0, "aim " + a + " max " + max + ": " + fit);
                assertTrue(fit * (1 + over) + 3.09 * Math.hypot(sdAlong * fit, floor) <= max + 5 + 1e-6, "aim " + a + " max " + max + " fit " + fit + " leaves the 99.9% band");
            }
        }
        assertEquals(3.09, ComposeDrive.GLANCE_Z, 1e-12);
    }
}
