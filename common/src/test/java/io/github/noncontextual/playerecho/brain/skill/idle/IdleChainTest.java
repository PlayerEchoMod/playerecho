package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 空闲的半马尔可夫链（docs/SKILLS.md §4.7 Idle）：AC-IDLE-6 人群多样性、AC-IDLE-7 小动作成串（每分钟计数方差 / 均值 &gt; 1）、
 * 吃东西的可用性，社交层的冷却与"一来一回最多 3 下"。
 */
class IdleChainTest {
    @Test void differentSlotsWithSameVisibleItemDoNotBypassTheIdleReturnPause() {
        var unit = new Unit(habit(Map.of("idle.engine", "chain")), 1, 20);
        unit.s.idle.on = false;
        unit.s.inv.hotbarItems[0] = unit.s.inv.hotbarItems[8] = "minecraft:mace";
        unit.s.inv.hotbarItems[7] = "minecraft:firework_rocket";
        unit.tick(0);
        unit.s.inv.selected = 7; unit.tick(110);
        unit.s.tick = 114;
        assertFalse(unit.idle.maySelect(unit.s, 8), "0 -> 7 -> 8 is still mace -> rocket -> mace");
        assertTrue(unit.idle.maySelect(unit.s, 7), "holding current item is allowed");
        unit.s.tick = 115;
        assertTrue(unit.idle.maySelect(unit.s, 8), "the original candidate resumes after a short actual pause");
    }

    @Test void composeHotbarSequenceAvoidsFastVisualReturnsWithoutStoppingScrolling() {
        int changes = 0;
        for (int seed = 0; seed < 12; seed++) {
            var unit = new Unit(habit(Map.of("idle.style", "fidget", "idle.engine", "compose", "idle.compose.engagement", "restless")), seed, 20);
            String[] items = {"minecraft:diamond_sword", "minecraft:cooked_beef", "minecraft:netherite_axe", "minecraft:elytra", "minecraft:wind_charge",
                    "minecraft:golden_apple", "minecraft:ender_pearl", "minecraft:firework_rocket", "minecraft:diamond_sword"};
            System.arraycopy(items, 0, unit.s.inv.hotbarItems, 0, 9);
            unit.s.idle.hotbarUsed = 511;
            String previous = null;
            long changedAt = -100;
            for (long tick = 0; tick < 12000; tick++) {
                String before = items[unit.s.inv.selected];
                unit.tick(tick);
                String after = items[unit.s.inv.selected];
                if (!before.equals(after)) {
                    assertFalse(after.equals(previous) && tick - changedAt <= 4, "fast visual return: seed=" + seed + " gap=" + (tick - changedAt));
                    previous = before; changedAt = tick; changes++;
                }
            }
        }
        assertTrue(changes > 500, "compose continues to perform actual selection changes");
    }

    @Test void finalScrollSelectionRestsBeforeIdleRestoresWeapon() {
        int restores = 0;
        for (int seed = 0; seed < 40; seed++) {
            var unit = new Unit(habit(Map.of("idle.style", "fidget", "idle.engine", "chain")), seed, 20);
            long changedAt = -100;
            for (long tick = 0; tick < 6000; tick++) {
                int before = unit.s.inv.selected;
                unit.tick(tick);
                boolean restoring = before != 0 && unit.out.stream().anyMatch(i -> "#sword".equals(i.get(Channel.HOTBAR)));
                if (restoring) {
                    restores++;
                    assertTrue(tick - changedAt >= 5, "idle restored the last scroll selection too early: seed=" + seed + " gap=" + (tick - changedAt));
                }
                if (unit.s.inv.selected != before) changedAt = tick;
            }
        }
        assertTrue(restores > 100, "exercise actual scroll completion and weapon restoration");
    }

    @Test void ridingIdleNeitherCrouchesNorJumps() {
        for (String engine : new String[]{"chain", "draw", "compose"}) for (boolean riding : new boolean[]{false, true}) {
            int sneaks = 0, jumps = 0;
            for (int seed = 0; seed < 8; seed++) {
                var unit = new Unit(habit(Map.of("idle.style", "fidget", "idle.engine", engine)), seed, 20);
                unit.s.self.vehicle = riding;
                for (long tick = 0; tick < 6000; tick++) {
                    unit.tick(tick);
                    for (Intent i : unit.out) {
                        if (Boolean.TRUE.equals(i.get(Channel.SNEAK))) sneaks++;
                        if (Boolean.TRUE.equals(i.get(Channel.JUMP))) jumps++;
                    }
                }
            }
            if (riding) assertEquals(0, sneaks + jumps, engine + ": sneaking dismounts; riding idle keeps both keys up");
            else assertTrue(sneaks > 0 && jumps > 0, engine + ": the same seeds crouch and jump on foot");
        }
    }

    static HabitView habit(Map<String, Object> m) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.get(path) instanceof Number d ? d.doubleValue() : fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return m.get(path) instanceof String s ? s : fallback;
            }
        };
    }

    /** 一名站在阵位上的兵：起跳后 11 tick 在空中，快捷栏 0 = 剑、1 = 牛排，其余空；按 HOTBAR 意图换格 */
    static final class Unit {
        final Idle idle = new Idle();
        final Snapshot s = new Snapshot();
        final SkillContext c;
        final SkillRun r;
        final List<Intent> out = new ArrayList<>();
        int air;
        /** 每 tick 的活动，按 1200 tick 一分钟的起跳 / 切格计数 */
        final int[] actTicks = new int[Idle.Activity.values().length];
        final List<int[]> perMinute = new ArrayList<>();
        int clicks;

        Unit(HabitView h, long seed, int food) {
            c = new SkillContext(s, null, null, h, null, Rng.seeded(seed));
            r = idle.start(c);
            s.idle.on = true;
            s.idle.spot = Vec3.ZERO;
            s.self.onGround = true;
            s.self.food = food;
            s.self.hp = 20;
            s.inv.slots.put("#sword", 0);
            s.inv.slots.put(ItemIds.FOOD, 1);
            s.idle.hotbarUsed = 0b11;
            s.idle.emptySlot = 2;
        }

        void tick(long t) {
            s.tick = t;
            s.self.onGround = air == 0;
            if (air > 0) air--;
            out.clear();
            int[] before = idle.counts();
            idle.tick(r, c, out::add);
            for (Intent i : out) {
                if (i.has(Channel.JUMP) && (Boolean) i.get(Channel.JUMP) && s.self.onGround) air = 11;
                if (i.has(Channel.HOTBAR) && i.get(Channel.HOTBAR) instanceof HotbarSlot hs) s.inv.selected = hs.slot();
                if (i.has(Channel.HOTBAR) && "#sword".equals(i.get(Channel.HOTBAR))) s.inv.selected = 0;
                if (i.has(Channel.MOUSE_L) && i.get(Channel.MOUSE_L) == Button.CLICK) clicks++;
            }
            actTicks[idle.activity().ordinal()]++;
            int[] after = idle.counts();
            if (t % 1200 == 0) perMinute.add(new int[6]);
            int[] m = perMinute.get(perMinute.size() - 1);
            for (int k = 0; k < 6; k++) m[k] += after[k] - before[k];
        }
    }

    static double dispersion(List<int[]> perMinute, int k) {
        double mean = perMinute.stream().mapToInt(a -> a[k]).average().orElse(0);
        double var = perMinute.stream().mapToDouble(a -> (a[k] - mean) * (a[k] - mean)).sum() / Math.max(1, perMinute.size() - 1);
        return mean == 0 ? Double.NaN : var / mean;
    }

    /** 按 styles.json 的 legacy 档案抽 idle.style（HabitDraw 同一路径），返回风格名 */
    static List<String> drawStyles(int n) {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(HabitDraw.draw(legacy, Rng.seeded(77 + i)).profile().str("idle.style", "?"));
        return out;
    }

    @Test
    void styleDrawCoversAllStyles() {
        List<String> st = drawStyles(2000);
        Map<String, Integer> n = new HashMap<>();
        for (String s : st) n.merge(s, 1, Integer::sum);
        System.out.println("idle.style draws " + n);
        assertEquals(0.20, n.getOrDefault("stand", 0) / 2000.0, 0.03);
        assertEquals(0.35, n.getOrDefault("lookAround", 0) / 2000.0, 0.03);
        assertEquals(0.20, n.getOrDefault("walk", 0) / 2000.0, 0.03);
        assertEquals(0.25, n.getOrDefault("fidget", 0) / 2000.0, 0.03);
    }

    /** AC-IDLE-6：200 名兵（风格按 styles.json 抽、矩阵每兵抽）在阵位上空闲 12 000 tick，人群里站着为主、环顾为主、小动作多的都有 */
    @Test
    void populationIsDiverse() {
        List<String> styles = drawStyles(200);
        int standers = 0, lookers = 0, busy = 0;
        double[] jumpRate = new double[styles.size()], hotRate = new double[styles.size()];
        for (int i = 0; i < styles.size(); i++) {
            Unit u = new Unit(habit(Map.of("idle.style", styles.get(i))), 900 + i, 20);
            for (long t = 0; t < 12_000; t++) u.tick(t);
            double all = 12_000;
            double stand = u.actTicks[Idle.Activity.STAND.ordinal()] / all, look = (u.actTicks[Idle.Activity.LOOK.ordinal()] + u.actTicks[Idle.Activity.UPDOWN.ordinal()]) / all;
            int[] k = u.idle.counts();
            jumpRate[i] = k[0] / 10.0;
            hotRate[i] = k[2] / 10.0;
            double fidget = (u.actTicks[Idle.Activity.JUMP.ordinal()] + u.actTicks[Idle.Activity.CROUCH.ordinal()] + u.actTicks[Idle.Activity.HOTBAR.ordinal()]
                    + u.actTicks[Idle.Activity.SWING.ordinal()] + u.actTicks[Idle.Activity.WALK.ordinal()]) / all;
            if (stand >= 0.5) standers++;
            if (look >= 0.5) lookers++;
            if (fidget >= 0.2) busy++;
        }
        Arrays.sort(jumpRate);
        Arrays.sort(hotRate);
        int n = styles.size();
        System.out.printf("AC-IDLE-6 n=%d: stand-dominant %d look-dominant %d busy %d | jumps/min q10/50/90 %.1f/%.1f/%.1f max %.1f | hotbar/min q10/50/90 %.1f/%.1f/%.1f max %.1f%n",
                n, standers, lookers, busy, jumpRate[n / 10], jumpRate[n / 2], jumpRate[9 * n / 10], jumpRate[n - 1], hotRate[n / 10], hotRate[n / 2], hotRate[9 * n / 10], hotRate[n - 1]);
        assertTrue(standers >= n / 10 && lookers >= n / 10 && busy >= n / 10, "三类都要有 ≥ 10%");
        assertTrue(jumpRate[9 * n / 10] >= 3 * Math.max(0.5, jumpRate[n / 10]), "起跳率在人群里分散");
    }

    /** AC-IDLE-7：小动作成串。fidget 风格的兵空闲 2 小时，每分钟起跳 / 切格次数的方差 / 均值 ≥ 1.5（泊松是 1） */
    @Test
    void burstsAreOverdispersed() {
        double jumpD = 0, hotD = 0;
        int units = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Unit u = new Unit(habit(Map.of("idle.style", "fidget")), seed * 13, 20);
            for (long t = 0; t < 144_000; t++) u.tick(t);
            double dj = dispersion(u.perMinute, 0), dh = dispersion(u.perMinute, 2);
            double mj = u.perMinute.stream().mapToInt(a -> a[0]).average().orElse(0), mh = u.perMinute.stream().mapToInt(a -> a[2]).average().orElse(0);
            System.out.printf("AC-IDLE-7 fidget/%d: jumps/min %.2f (var/mean %.2f), hotbar/min %.2f (var/mean %.2f)%n", seed, mj, dj, mh, dh);
            if (Double.isNaN(dj) || Double.isNaN(dh)) continue;
            jumpD += dj;
            hotD += dh;
            units++;
        }
        assertTrue(units >= 4);
        assertTrue(jumpD / units >= 1.5 && hotD / units >= 1.5, "方差 / 均值 jumps " + jumpD / units + " hotbar " + hotD / units);
    }

    @Test
    void eatsOnlyWhenHungry() {
        Unit full = new Unit(habit(Map.of("idle.style", "stand")), 3, 20), hungry = new Unit(habit(Map.of("idle.style", "stand")), 3, 14);
        for (long t = 0; t < 30_000; t++) {
            full.tick(t);
            hungry.tick(t);
        }
        assertEquals(0, full.idle.counts()[3]);
        assertTrue(hungry.idle.counts()[3] > 0);
    }

    /** 社交层：A 主动空手捶 B 一下，B 回捶（≤ 2 下），A 在冷却里不再回应；一来一回最多 3 下；B 冷却里再挨捶也不理 */
    @Test
    void banterIsCappedAndCoolsDown() {
        Unit a = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 1e6, "idle.social.react", "punchBack")), 1, 20);
        Unit b = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 0, "idle.social.react", "punchBack")), 2, 20);
        int aId = 1, bId = 2;
        int aClicksAt = -1, total = 0, aEmptyHand = 0;
        for (long t = 0; t < 1100; t++) {
            mate(a, bId);
            mate(b, aId);
            int ca = a.clicks, cb = b.clicks;
            a.tick(t);
            if (a.clicks > ca) {
                total++;
                if (aClicksAt < 0) aClicksAt = (int) t;
                if (a.s.inv.selected == a.s.idle.emptySlot) aEmptyHand++;
                b.s.idle.hitBy = aId;
            }
            b.tick(t);
            b.s.idle.hitBy = -1;
            if (b.clicks > cb) {
                total++;
                a.s.idle.hitBy = bId;
            } else {
                a.s.idle.hitBy = -1;
            }
            // B 冷却期间 A 又（假设）捶了一下：B 不理
            if (t == 600) b.s.idle.hitBy = aId;
        }
        System.out.printf("banter: A first punch at %d, A punches %d (empty hand %d), B punches %d, total %d%n", aClicksAt, a.idle.counts()[5], aEmptyHand,
                b.idle.counts()[5], total);
        assertTrue(aClicksAt >= 0, "A 捶了");
        assertEquals(1, a.idle.counts()[5], "发起者一下，被回捶时在冷却里不再回应");
        assertEquals(aEmptyHand, a.idle.counts()[5], "空手");
        assertTrue(b.idle.counts()[5] >= 1 && b.idle.counts()[5] <= 2, "回捶 1–2 下");
        assertTrue(total <= 3);
        // 有敌人、血少时不发起
        Unit c = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 1e6, "idle.social.react", "punchBack")), 4, 20);
        Unit d = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 1e6, "idle.social.react", "punchBack")), 5, 20);
        d.s.self.hp = 10;
        for (long t = 0; t < 1000; t++) {
            mate(c, bId);
            c.s.idle.enemyNear = true;
            c.tick(t);
            mate(d, aId);
            d.tick(t);
        }
        assertEquals(0, c.idle.counts()[5], "有敌人不捶");
        assertEquals(0, d.idle.counts()[5], "血少不捶");
    }

    /** AC-IDLE-18（作者 10-29 裁定）：队伍开着友伤也主动打闹 */
    @Test
    void startsBanterWithFriendlyFireOn() {
        Unit a = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 1e6, "idle.social.react", "punchBack")), 1, 20);
        for (long t = 0; t < 1000; t++) {
            mate(a, 2).noFriendlyFire = false;
            a.tick(t);
        }
        assertEquals(1, a.idle.counts()[5], "友伤开着的队友也捶，照常只发起一下");
    }

    /** 不主动捶首领；首领先捶了可以回应 */
    @Test
    void neverStartsOnTheLeader() {
        Unit a = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 1e6, "idle.social.react", "punchBack")), 1, 20);
        for (long t = 0; t < 1000; t++) {
            mate(a, 9).leader = true;
            a.tick(t);
        }
        assertEquals(0, a.idle.counts()[5]);
        Unit b = new Unit(habit(Map.of("idle.style", "stand", "idle.social.punchRate", 0, "idle.social.react", "punchBack")), 2, 20);
        for (long t = 0; t < 400; t++) {
            mate(b, 9).leader = true;
            if (t == 200) {
                b.s.idle.hitBy = 9;
                b.s.idle.hitByLeader = true;
            }
            b.tick(t);
            b.s.idle.hitBy = -1;
        }
        assertTrue(b.idle.counts()[5] >= 1, "首领先捶，回捶");
    }

    /** 在触及内、准星对着、看起来闲着的一个自己人 */
    static Snapshot.IdleView.Mate mate(Unit u, int id) {
        u.s.idle.mates.clear();
        Snapshot.IdleView.Mate m = new Snapshot.IdleView.Mate();
        m.id = id;
        m.eye = new Vec3(2, 1.62, 0);
        m.dist = 2;
        m.idle = m.inReach = m.crosshair = m.noFriendlyFire = true;
        u.s.idle.mates.add(m);
        return m;
    }
}
