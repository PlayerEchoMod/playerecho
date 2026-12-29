package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** AC-WL-1：风弹 + 长矛秒切的门控（原版突进不触发的情况先挡掉）与逃生入口的选法 */
class WindLungeTest {
    final Snapshot s = new Snapshot();
    final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    final SkillContext ctx = new SkillContext(s, null, null, h, Purpose.ATTACK, Rng.seeded(1));

    WindLungeTest() {
        s.mace.probed = s.mace.column = true; s.mace.mace = 0; s.mace.wind = 6; s.mace.spear = 4; s.mace.lunge = 3; s.mace.fed = true; s.mace.headroom = 30;
        s.self.hp = 20; s.self.onGround = true; s.inv.selected = 0;
        h.override("tier.spearStab", 3); h.override("tier.windThrow", 3); h.override("tier.quickSwap", 3);
        var t = new Snapshot.EnemyView(); t.id = 1; t.visible = true; t.pos = new Vec3(0, 0, 10); t.eye = new Vec3(0, 1.62, 10); t.dist = 10; s.targets.add(t);
    }

    @Test
    void impulseWindowTracksTheTargetInsteadOfAStaticRange() {
        assertEquals(0, io.github.noncontextual.playerecho.brain.core.Ballistics.interceptTicks(0, 1, 1, 5));
        assertEquals(2, io.github.noncontextual.playerecho.brain.core.Ballistics.interceptTicks(1.8, 0, 1, 5));
        assertEquals(6, io.github.noncontextual.playerecho.brain.core.Ballistics.interceptTicks(1.8, 1, 1, 5));
        var w = new WindLunge(tiers, WindLunge.Kind.ENTRY);
        s.target().estVel = new Vec3(0, 0, 0.95);
        assertFalse(w.ready(ctx));
        s.target().estVel = new Vec3(0, 0, -0.1);
        assertTrue(w.ready(ctx));
    }

    @Test
    void readyGates() {
        for (WindLunge.Kind kind : WindLunge.Kind.values()) {
            WindLunge w = new WindLunge(tiers, kind);
            assertTrue(w.ready(ctx), kind + " all gates satisfied");
            List<Runnable[]> cases = List.of(
                    new Runnable[]{() -> s.mace.spear = -1, () -> s.mace.spear = 4},
                    new Runnable[]{() -> s.mace.lunge = 0, () -> s.mace.lunge = 3},
                    new Runnable[]{() -> s.self.onGround = false, () -> s.self.onGround = true},
                    new Runnable[]{() -> s.mace.fed = false, () -> s.mace.fed = true},
                    new Runnable[]{() -> s.self.inWater = true, () -> s.self.inWater = false},
                    new Runnable[]{() -> s.self.gliding = true, () -> s.self.gliding = false},
                    new Runnable[]{() -> s.self.vehicle = true, () -> s.self.vehicle = false},
                    new Runnable[]{() -> s.self.usingItem = true, () -> s.self.usingItem = false},
                    new Runnable[]{() -> h.override("tier.spearStab", 1), () -> h.override("tier.spearStab", 3)});
            int i = 0;
            for (Runnable[] c : cases) {
                c[0].run();
                assertFalse(w.ready(ctx), kind + " case " + i);
                c[1].run();
                assertTrue(w.ready(ctx), kind + " restored case " + i);
                i++;
            }
        }
        WindLunge entry = new WindLunge(tiers, WindLunge.Kind.ENTRY);
        s.target().pos = new Vec3(0, 0, 3);
        assertFalse(entry.ready(ctx), "entry: target too close");
        s.target().pos = new Vec3(0, 0, 30);
        assertFalse(entry.ready(ctx), "entry: target too far");
        s.target().pos = new Vec3(0, 0, 10);
        s.target().visible = false;
        assertFalse(entry.ready(ctx), "entry: target not visible");
    }

    /** 矛在背包里也出价：先取上来，位移少掉取物那几 tick */
    @Test
    void spearInThePackIsFetched() {
        h.set("inv.fetchTicks", 6.0);
        WindLunge w = new WindLunge(tiers, WindLunge.Kind.ESCAPE);
        double held = w.movement(ctx).exposure();
        assertNull(w.moveItem(ctx));
        s.mace.spear = -1;
        s.mace.lunge = 0;
        s.inv.lungePack = 3;
        s.inv.packSlots.put(ItemIds.LUNGE, 20);
        assertTrue(w.ready(ctx));
        assertEquals(ItemIds.LUNGE, w.moveItem(ctx));
        assertEquals(6, Fetch.ticks(h));
        assertEquals(held + 6, w.movement(ctx).exposure(), 1e-9);
    }

    /** 逃生做法（M5-A 起进候选集）：两种同档时 windLunge 权重占比 = escape.windLunge；异档按 档 / 3 缩放；用不了的那种不可行（候选集去掉再归一） */
    @Test
    void escapeEntryShares() {
        Fake pearl = new Fake("escape:windPearl", true), lunge = new Fake("escape:windLunge", true);
        var slot = new EngageSlot(List.of(), new MaceAir(tiers), null, null);
        var esc = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(null).add(pearl, () -> true).add(lunge, () -> true);
        Skill tp = DecisionEntryTest.technique(esc, "escape:windPearl"), tl = DecisionEntryTest.technique(esc, "escape:windLunge");
        for (String a : new String[]{"tier.windThrow", "tier.pearlThrow", "tier.spearStab"}) h.set(a, 3.0);
        for (double share : new double[]{0.3, 0.7}) {
            h.set("escape.windLunge", share);
            double wp = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tp, h, 0), wl = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tl, h, 0);
            assertTrue(wp + wl > 0, "share " + share);
            assertEquals(share, wl / (wp + wl), 1e-9, "share " + share);
        }
        h.set("tier.spearStab", 2.5);
        double wp = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tp, h, 0), wl = io.github.noncontextual.playerecho.brain.skill.Skill.weight(tl, h, 0);
        assertEquals(0.7 * 2 / (0.3 * 3 + 0.7 * 2), wl / (wp + wl), 1e-9, "windLunge 档 2、windPearl 档 3：按 档 / 3 缩放");
        h.set("tier.spearStab", 3.0);
        assertTrue(tp.feasible(ctx) && tl.feasible(ctx));
        lunge.ok = false;
        assertTrue(tp.feasible(ctx));
        assertFalse(tl.feasible(ctx));
        lunge.ok = true;
        pearl.ok = false;
        assertFalse(tp.feasible(ctx));
        assertTrue(tl.feasible(ctx));
        lunge.ok = false;
        assertFalse(tl.feasible(ctx));
        assertFalse(esc.ready(ctx));
    }

    private static final class Fake implements DecisionEntryTest.FixtureMove {
        final String id;
        boolean ok;
        Fake(String id, boolean ok) { this.id = id; this.ok = ok; }
        public String id() { return id; }
        public Set<Purpose> purposes() { return Set.of(Purpose.ESCAPE); }
        public boolean ready(SkillContext c) { return ok; }
        public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
        public Status tick(SkillRun r, SkillContext c, IntentSink out) { return Status.SUCCESS; }
    }

    /** AC-WL-7：起跳方式 WeightedChoice（风弹 0.85 / 普通跳 0.15，缺风弹只剩普通跳）；逃生方位 = 最近敌 → 自己 */
    @Test
    void launchChoiceAndEscapeBearing() {
        Rng rng = Rng.seeded(9);
        int n = 20000, wind = 0;
        for (int i = 0; i < n; i++) if (WindLunge.pickWind(h, true, rng)) wind++;
        double se = Math.sqrt(0.85 * 0.15 / n);
        assertEquals(0.85, wind / (double) n, 4 * se);
        for (int i = 0; i < 200; i++) assertFalse(WindLunge.pickWind(h, false, rng));
        WindLunge esc = new WindLunge(tiers, WindLunge.Kind.ESCAPE);
        // 目标在正南 10 格（+z），另一名在正东 2 格（最近）：背离最近 = 正西，MC 偏航 90
        var near = new Snapshot.EnemyView(); near.id = 2; near.visible = true; near.pos = new Vec3(2, 0, 0); near.eye = new Vec3(2, 1.62, 0); near.dist = 2;
        s.mace.others.add(near);
        assertEquals(90, esc.wantYaw(s), 1e-6);
    }

    @Test
    void entryAndChaseRevalidateSightAndIdentityAtStab() {
        for (boolean wind : new boolean[]{false, true}) {
            for (int condition = 0; condition < 3; condition++) {
                s.tick = 100;
                s.self.onGround = true;
                s.mace.wind = -1;
                s.inv.selected = s.mace.spear;
                s.mace.attackCharge = 1;
                s.self.pitch = 0;
                s.target().id = 1;
                s.target().visible = true;
                h.override("lungeSwap.methodPref.sameTick", 0);
                Skill skill = wind ? new WindLunge(tiers, WindLunge.Kind.ENTRY) : new LungeChase(tiers);
                var run = skill.start(ctx);
                if (wind) {
                    s.self.onGround = false;
                    assertEquals(Status.RUNNING, skill.tick(run, ctx, it -> {}));
                }
                s.tick += 6;
                s.self.onGround = false;
                if (!wind) s.self.pitch = (float) LungeChase.throttle(s.target().dist, s.mace.lunge, LungeChase.JUMP_AIR - 6);
                s.target().visible = condition != 1;
                s.target().remembered = condition == 1;
                if (condition == 2) s.target().id = 2;
                var out = new ArrayList<Intent>();
                var result = skill.tick(run, ctx, out::add);
                assertEquals(condition == 0, out.stream().anyMatch(i -> i.get(Channel.MOUSE_L) == Button.CLICK), skill.id());
                if (condition != 0) {
                    assertEquals(Status.FAILURE, result);
                    assertTrue(out.stream().noneMatch(i -> i.has(Channel.LOOK)));
                }
            }
        }
    }
}
