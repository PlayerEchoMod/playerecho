package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.control.route.Affordances;
import io.github.noncontextual.playerecho.brain.control.route.Lunge;
import io.github.noncontextual.playerecho.brain.control.route.MeansKind;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteScorer;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** AC-FSK-3 / 4 / 5：浮点档的快切失误（clickEarly）与整数档零漂移 */
class FloatSkillTest {
    final Snapshot s = new Snapshot();
    {s.self.attackProgress = 1f;} // 来源武器满蓄力（AC-CRIT-3）
    final ResolvedProfile h = io.github.noncontextual.playerecho.brain.assign.MaceDraw.draw(
            io.github.noncontextual.playerecho.brain.assign.HabitDraw.draw(ContentRegistry.get().unit("null", "commander"), Rng.seeded(7), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(ContentRegistry.get()), 7), Rng.seeded(8)).profile();
    final TierTable tiers = t -> ContentRegistry.get().skill("mace").tier(String.valueOf(t));
    final List<Intent> out = new ArrayList<>();
    static final int N = 2000;

    FloatSkillTest() {
        s.mace.probed = s.mace.column = true; s.mace.mace = 0; s.mace.wind = 6; s.mace.spear = 4; s.mace.lunge = 3; s.mace.fed = true; s.mace.headroom = 30;
        s.self.hp = 20; s.inv.selected = 0;
        h.override("tier.maceSmash", 3); h.override("tier.spearStab", 3); h.override("strike.style", "timed"); h.override("strike.retryGap", 4);
        h.override("lungeSwap.methodPref.sameTick", 1);
        var t = new Snapshot.EnemyView(); t.id = 1; t.visible = true; t.pos = new Vec3(0, 0, 2); t.eye = new Vec3(0, 1.62, 2); s.targets.add(t);
    }

    SkillContext ctx(Rng rng) {
        return new SkillContext(s, null, null, h, Purpose.ATTACK, rng);
    }

    SkillRun owner() {
        return new SkillRun(new LungeChase(tiers), Purpose.ATTACK, Band.MAIN, 0, 0, null);
    }

    AirSmash wired() {
        return new AirSmash(q -> q.mace.mace, () -> false).sameTick(q -> AirStrike.maceSameTick(h, tiers))
                .clickEarly(q -> MaceKit.clickEarly(tiers, h, "quickSwap.maceClickEarly"));
    }

    /** 持矛下落、目标在长矛准星里（AC-SW-1 的场景） */
    void spearFall(long tick) {
        s.tick = tick; s.inv.selected = 4; s.self.onGround = false; s.self.vel = new Vec3(0, -.8, 0); s.self.pos = new Vec3(0, 3, 0);
        s.self.eye = new Vec3(0, 4.62, 0); s.self.fallDistance = 4;
        var t = s.target(); t.pos = new Vec3(0, 0, 2); t.eye = new Vec3(0, 1.62, 2); t.estVel = Vec3.ZERO; t.inReach = false; t.crosshair = false;
        s.mace.spearCrosshair = true; s.report.attack = Snapshot.Outcome.NONE;
    }

    enum Kind { SAME, EARLY, SWAP, NONE }

    static Kind classify(List<Intent> out, int target) {
        for (Intent i : out) if (i.get(Channel.MOUSE_L) == Button.CLICK) return new HotbarSlot(target).equals(i.get(Channel.HOTBAR)) ? Kind.SAME : i.get(Channel.HOTBAR) == null ? Kind.EARLY : Kind.NONE;
        for (Intent i : out) if (new HotbarSlot(target).equals(i.get(Channel.HOTBAR))) return Kind.SWAP;
        return Kind.NONE;
    }

    static void band(double p, int k, String what) {
        if (p == 0) {
            assertEquals(0, k, what + " must be exactly 0");
            return;
        }
        double se = Math.sqrt(p * (1 - p) / N);
        assertEquals(p, k / (double) N, 4 * se + 1e-9, what + " " + k + "/" + N);
    }

    /** AC-FSK-4：持矛下刺 clickEarly 0.21 / 0.105 / 0、swapOnly 0.03 / 0.015 / 0，2.0 &gt; 2.5 &gt; 3.0 */
    @Test
    void clickEarlySpearToMaceRates() {
        h.override("mistake.scale", 1);
        double[] xs = {2.0, 2.5, 3.0}, early = {0.21, 0.105, 0}, swap = {0.03, 0.015, 0};
        int[] ke = new int[3], ks = new int[3];
        Rng rng = Rng.seeded(41);
        for (int j = 0; j < 3; j++) {
            h.override("tier.quickSwap", xs[j]);
            for (int i = 0; i < N; i++) {
                out.clear();
                spearFall(1000L * i + 5);
                wired().tick(owner(), ctx(rng), out::add);
                Kind k = classify(out, 0);
                assertNotEquals(Kind.NONE, k, "every occasion swaps, clicks early or clicks with the swap");
                if (k == Kind.EARLY) ke[j]++;
                if (k == Kind.SWAP) ks[j]++;
            }
            band(early[j], ke[j], "clickEarly x=" + xs[j]);
            band(swap[j], ks[j], "swapOnly x=" + xs[j]);
        }
        System.out.printf("AC-FSK-4 spear->mace n=%d/cell: clickEarly %s, swapOnly %s%n", N, Arrays.toString(ke), Arrays.toString(ks));
        assertTrue(ke[0] > ke[1] && ke[1] > ke[2]);
        assertTrue(ks[0] > ks[1] && ks[1] >= ks[2]);
    }

    /** AC-FSK-4 形态：T 只交左键；T + 1 只交数字键 = 锤；到落地前不再左键 */
    @Test
    void clickEarlySpearToMaceShape() {
        h.override("mistake.scale", 100);
        h.override("tier.quickSwap", 2.0);
        Rng rng = Rng.seeded(43);
        int seen = 0;
        for (int i = 0; i < 200 && seen < 20; i++) {
            var sm = wired();
            var r = owner();
            out.clear();
            spearFall(1000L * i + 5);
            sm.tick(r, ctx(rng), out::add);
            if (classify(out, 0) != Kind.EARLY) continue;
            seen++;
            for (Intent it : out) assertNull(it.get(Channel.HOTBAR), "T: no hotbar key with the early click");
            out.clear();
            spearFall(1000L * i + 6);
            s.report.attack = Snapshot.Outcome.EXECUTED;
            sm.tick(r, ctx(rng), out::add);
            assertEquals(Kind.SWAP, classify(out, 0), "T+1: only the mace hotbar key");
            for (int k = 2; k < 12; k++) {
                out.clear();
                spearFall(1000L * i + 5 + k);
                sm.tick(r, ctx(rng), out::add);
                assertTrue(out.stream().noneMatch(it -> it.get(Channel.MOUSE_L) == Button.CLICK), "no smash after the early click, k=" + k);
            }
            assertEquals(AirSmash.Block.MISTAKE, sm.block());
        }
        assertEquals(20, seen, "scale 100 caps clickEarly at the same-tick share");
    }

    void chase() {
        s.self.onGround = true; s.self.inWater = false; s.self.gliding = false; s.self.usingItem = false; s.self.pos = Vec3.ZERO; s.self.eye = new Vec3(0, 1.62, 0);
        s.self.vel = Vec3.ZERO; s.self.pitch = 0; s.self.canSprint = true; s.inv.selected = 0; s.mace.attackCharge = 1; s.mace.spearAllyAhead = false;
        var t = s.target(); t.pos = new Vec3(0, 0, 5); t.eye = new Vec3(0, 1.62, 5); t.dist = 5; t.estVel = new Vec3(0, 0, 0.2); t.visible = true;
        s.self.yaw = (float) Ballistics.yawTo(0, 5);
        s.report.lungeImpulse = 0;
    }

    private void airborne() {
        s.self.onGround = false;
        s.self.pitch = (float) LungeChase.throttle(LungeChase.intercept(s, s.target(), s.mace.lunge).horizontalLength(), s.mace.lunge, LungeChase.JUMP_AIR);
    }

    private RouteContext travel(float charge) {
        s.self.onGround = s.self.canSprint = true;
        s.mace.attackCharge = charge;
        s.mace.spearUses = 100;
        s.inv.hotbarItems[s.mace.spear] = "minecraft:iron_spear";
        s.inv.counts.put(ItemIds.SPEAR, 1);
        s.inv.counts.put(ItemIds.FOOD, 32);
        var c = new RouteContext();
        c.from = s.self.pos;
        c.goal = new Vec3(0, 0, 24);
        TravelLunge.offer(s, h, c);
        return c;
    }

    private static Snapshot.LiftView.Dash chosen(RouteContext c) {
        var options = RouteScorer.candidates(Affordances.EMPTY, c, x -> x.kind() == MeansKind.WALK || x.kind() == MeansKind.LUNGE, null);
        var selected = RouteScorer.choose(options, RouteScorer.Offsets.population(Tuning.get()), 3, RouteScorer.verifier(c, Affordances.EMPTY)).chosen();
        assertEquals(MeansKind.LUNGE, selected.kind());
        var step = Lunge.step(selected, c);
        assertEquals(step.end(), selected.via());
        assertEquals(step.swap() && (step.jump() ? c.quickLeap : c.quickStride) != null, selected.features().R() > 0);
        return step;
    }

    @Test
    void travelChoosesQuickOrDrawnSpearByTimeSavedAndTheRealEarlyClickRate() {
        h.override("tier.quickSwap", 2.5);
        h.override("mistake.scale", 1);
        var ready = travel(1);
        assertEquals(0.23, ready.quickLeap.early(), 1e-9);
        assertEquals(ready.leap.ticks(), ready.quickLeap.missTicks(), "recovery overlaps flight");
        assertEquals(LungeInput.EARLY_RETURN, ready.quickStride.missTicks());
        assertTrue(chosen(ready).swap(), "a full draw saved");
        var late = travel(0.05f);
        assertEquals(1, late.leap.setup() - late.quickLeap.step().setup());
        assertFalse(chosen(late).swap(), "one tick saved does not cover the missed impulse");
        h.override("mistake.scale", 0);
        assertTrue(chosen(travel(0.05f)).swap());
        h.override("tier.quickSwap", 1.9);
        assertFalse(chosen(travel(1)).swap());
        s.inv.selected = s.mace.spear;
        assertEquals(0, chosen(travel(1)).setup());
    }

    @Test
    void travelReofferCannotTurnAStaleJumpSwapIntoAStride() {
        h.override("tier.quickSwap", 2.5);
        h.override("mistake.scale", 1);
        var c = travel(1);
        var means = new Lunge();
        var old = means.propose(Affordances.EMPTY, c).stream().filter(x -> Lunge.step(x, c) == c.quickLeap.step()).findFirst().orElseThrow();
        s.self.canSprint = false;
        TravelLunge.offer(s, h, c);
        assertNotNull(c.stride);
        assertNull(c.quickLeap);
        assertNull(Lunge.step(old, c));
        assertFalse(means.estimate(old, c).feasible());
        var flat = means.propose(Affordances.EMPTY, c).getFirst();
        assertSame(c.quickStride.step(), Lunge.step(flat, c));
        s.self.usingItem = true;
        TravelLunge.offer(s, h, c);
        assertNull(c.quickStride);
        assertNull(Lunge.step(flat, c));
        assertFalse(means.available(c));
    }

    @Test
    void travelDrawOverlapsTheTurnAndAnEarlyClickReallyNeedsAnExtraTick() {
        h.override("tier.quickSwap", 2);
        h.override("mistake.scale", 1);
        s.self.yaw = 90;
        s.lift.flightTurnTicks = ignored -> 13;
        assertFalse(chosen(travel(1)).swap());
        h.override("mistake.scale", 100);
        var input = new LungeInput();
        var run = owner();
        assertFalse(input.press(run, ctx(Rng.seeded(47)), out::add, tiers, true, true));
        assertTrue(input.early());
        s.tick++;
        assertEquals(Status.RUNNING, input.finish(run, s, out::add, 0, 0, 0));
        s.tick++;
        assertEquals(Status.FAILURE, input.finish(run, s, out::add, 0, 0, 0));
        assertEquals(2, LungeInput.EARLY_RETURN);
    }

    /** AC-FSK-4：换矛突进 clickEarly 0.46 / 0.23 / 0（LungeChase 同 tick 做法）；门控：x = 1.9 时没有同 tick 尝试 */
    @Test
    void clickEarlyLungeRates() {
        h.override("mistake.scale", 1);
        double[] xs = {2.0, 2.5, 3.0}, early = {0.46, 0.23, 0};
        int[] ke = new int[3];
        Rng rng = Rng.seeded(47);
        for (int j = 0; j < 3; j++) {
            h.override("tier.quickSwap", xs[j]);
            for (int i = 0; i < N; i++) {
                chase();
                s.tick = 1000L * i;
                var lc = new LungeChase(tiers);
                var c = ctx(rng);
                assertTrue(lc.ready(c));
                var r = lc.start(c);
                airborne();
                out.clear();
                lc.tick(r, c, out::add);
                Kind k = classify(out, 4);
                assertTrue(k == Kind.SAME || k == Kind.EARLY, "same-tick chase clicks on the first aimed tick: " + k);
                if (k == Kind.EARLY) ke[j]++;
            }
            band(early[j], ke[j], "lunge clickEarly x=" + xs[j]);
        }
        System.out.printf("AC-FSK-4 lunge n=%d/cell: clickEarly %s%n", N, Arrays.toString(ke));
        assertTrue(ke[0] > ke[1] && ke[1] > ke[2]);
        h.override("tier.quickSwap", 1.9);
        int same = 0;
        for (int i = 0; i < N; i++) {
            chase();
            s.tick = 1000L * i;
            var lc = new LungeChase(tiers);
            var c = ctx(rng);
            var r = lc.start(c);
            out.clear();
            lc.tick(r, c, out::add);
            if (out.stream().anyMatch(it -> it.get(Channel.MOUSE_L) == Button.CLICK)) same++;
        }
        assertEquals(0, same, "tier 1.9 never tries a same-tick swap");
    }

    /** AC-FSK-4 形态（WindLunge）：T 只交左键（手上风弹）；T + 1 只切矛；T + 1 + backAt 切回风弹并 FAILURE，不再戳 */
    @Test
    void clickEarlyWindLungeShape() throws Exception {
        h.override("mistake.scale", 100);
        h.override("tier.quickSwap", 2.0);
        Rng rng = Rng.seeded(53);
        for (int trial = 0; trial < 20; trial++) {
            chase();
            s.self.onGround = false;
            s.inv.selected = s.mace.wind;
            s.tick = 10_000L * trial;
            var w = new WindLunge(tiers, WindLunge.Kind.ENTRY);
            set(w, "targetId", s.target().id);
            set(w, "phase", WindLunge.Phase.AIR);
            set(w, "sameTick", true);
            set(w, "airAt", s.tick - 20);
            set(w, "spearAt", 0);
            set(w, "back", 1 + trial % 2);
            set(w, "started", s.tick - 25);
            set(w, "pitch", 0.0);
            var r = new SkillRun(w, Purpose.APPROACH, Band.MAIN, 0, s.tick, null);
            out.clear();
            assertEquals(Status.RUNNING, w.tick(r, ctx(rng), out::add));
            assertEquals(Kind.EARLY, classify(out, 4), "T: early click with the wind charge in hand");
            long t0 = s.tick;
            int back = 1 + trial % 2;
            Status st = Status.RUNNING;
            for (long k = 1; st == Status.RUNNING && k < 10; k++) {
                s.tick = t0 + k;
                out.clear();
                st = w.tick(r, ctx(rng), out::add);
                assertTrue(out.stream().noneMatch(it -> it.get(Channel.MOUSE_L) == Button.CLICK), "no stab after the mistake, k=" + k);
                if (k == 1) assertEquals(Kind.SWAP, classify(out, 4), "T+1 spear key only");
                if (st == Status.FAILURE) {
                    assertEquals(1 + back, k, "back to the wind charge at T+1+backAt");
                    assertEquals(Kind.SWAP, classify(out, s.mace.wind));
                }
            }
            assertEquals(Status.FAILURE, st);
        }
    }

    static void set(Object o, String field, Object v) throws Exception {
        var f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, v);
    }

    /** AC-FSK-3：x = 2.0、mistake.scale = 0 时 Intent 流与 Rng 消耗和不接失误的旧写法逐项相同 */
    @Test
    void integerTierZeroDrift() {
        h.override("mistake.scale", 0);
        h.override("tier.quickSwap", 2.0);
        assertSame(tiers.at(2), TierLerp.at(tiers, 2.0));
        // AirSmash：接了 clickEarly 的与没接的（改前宿主）同种子各跑 1,000 段
        var ra = new RecordingRng(Rng.seeded(61));
        var rb = new RecordingRng(Rng.seeded(61));
        List<String> a = new ArrayList<>(), b = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            for (int pass = 0; pass < 2; pass++) {
                var sm = pass == 0 ? wired() : new AirSmash(q -> q.mace.mace, () -> false).sameTick(q -> AirStrike.maceSameTick(h, tiers));
                var r = owner();
                for (int k = 0; k < 4; k++) {
                    out.clear();
                    spearFall(1000L * i + k);
                    sm.tick(r, ctx(pass == 0 ? ra : rb), out::add);
                    (pass == 0 ? a : b).add(out.toString());
                }
            }
        }
        assertEquals(b, a, "AirSmash intent stream");
        assertEquals(rb.calls().stream().map(c -> c.op() + c.value()).toList(), ra.calls().stream().map(c -> c.op() + c.value()).toList(), "AirSmash rng draws");
        // WindLunge 同 tick：失误率 0 时 clickEarlyRoll 不抽随机数，出手捆 = 切矛 + 左键
        var rw = new RecordingRng(Rng.seeded(67));
        for (int i = 0; i < 1000; i++) {
            chase();
            s.self.onGround = false;
            s.tick = 1000L * i;
            var w = new WindLunge(tiers, WindLunge.Kind.ENTRY);
            try {
                set(w, "targetId", s.target().id);
                set(w, "phase", WindLunge.Phase.AIR); set(w, "sameTick", true); set(w, "airAt", s.tick - 20); set(w, "spearAt", 0);
                set(w, "back", 1); set(w, "started", s.tick - 25); set(w, "pitch", 0.0);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            out.clear();
            w.tick(new SkillRun(w, Purpose.APPROACH, Band.MAIN, 0, s.tick, null), ctx(rw), out::add);
            assertEquals(Kind.SAME, classify(out, 4));
        }
        assertTrue(rw.calls().stream().noneMatch(c -> c.site().contains("clickEarlyRoll")), "no rng draw for mistakes at scale 0");
        // AxeBreak：档表 2.0 与 2 是同一对象
        TierTable axe = t -> ContentRegistry.get().skill("axeBreak").tier(String.valueOf(t));
        assertSame(axe.at(2), TierLerp.at(axe, 2.0));
    }

    /** AC-FSK-5：命令改成 2.4 之后按 2.4 插值、门控按 2、显示两位小数 */
    @Test
    void commandFractionalTier() {
        h.override("tier.quickSwap", 2.4);
        assertEquals(0.97 + 0.4 * 0.03, AirStrike.maceSameTick(h, tiers), 1e-9);
        assertEquals(2, MaceKit.tier(h, "quickSwap"));
        assertEquals("2.40", TierLerp.text(2.4));
        assertEquals("2", TierLerp.text(2));
    }
}
