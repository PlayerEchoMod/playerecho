package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.CandidateSets;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import io.github.noncontextual.playerecho.brain.skill.style.KnockStyle;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.8.6 弓（design/pvp_skills_0806.md §5）：距离分档、前提、节奏（满弓 + 对准才松手）、效果（USED 统计确认）、失败（蓄力中丢目标切格松手不射）。
 * 参数读真 skills/bowShot.json（加载即校验）；旧代码没有这个技能，整份在旧代码上编译不过 = 红
 */
class BowShotTest {
    final ContentRegistry reg;
    final Snapshot snap = new Snapshot();
    final Map<String, Double> habits = new HashMap<>();
    final List<Intent> out = new ArrayList<>();
    final List<AtomResult> results = new ArrayList<>();
    final io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails = new io.github.noncontextual.playerecho.brain.core.AtomFailMemory();
    final BowShot skill;
    final SkillRun run;
    final Snapshot.EnemyView e = new Snapshot.EnemyView();

    BowShotTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        SkillDef d = reg.skill("bowShot");
        skill = new BowShot(t -> d.tier(String.valueOf(t)), (tick, r) -> results.add(r));
        run = new SkillRun(skill, null, Band.MAIN, 0, 0, Situation.IDLE);
        snap.self.onGround = true;
        snap.self.pos = Vec3.ZERO;
        snap.self.eye = new Vec3(0, 1.62, 0);
        snap.inv.selected = 0;
        snap.inv.hotbarItems[0] = "minecraft:netherite_sword";
        snap.inv.hotbarItems[2] = ItemIds.BOW;
        snap.inv.bowSlot = 2;
        snap.inv.arrows = 16;
        // 这里测切换线与滞回，不测近战够不到的耐心（defaults 40 tick 会把每次回弓推迟）
        habits.put("bow.reachPatience", 0.0);
        e.id = 7;
        e.visible = true;
        place(0, 15);
        snap.targets.add(e);
    }

    void place(double x, double z) {
        e.pos = new Vec3(x, 0, z);
        e.eye = new Vec3(x, 1.62, z);
        e.dist = Math.hypot(x, z);
    }

    List<Intent> tick() {
        out.clear();
        HabitView h = new HabitView() {
            public double num(String path, double fallback) { return habits.getOrDefault(path, fallback); }
            public String str(String path, String fallback) { return fallback; }
        };
        skill.tick(run, new SkillContext(snap, null, null, h, null, Rng.seeded(1), 0, fails), out::add);
        snap.tick++;
        return List.copyOf(out);
    }

    static Object get(List<Intent> it, Channel c) {
        for (Intent i : it) if (i.has(c)) return i.get(c);
        return null;
    }

    /** 模拟原版：右键按住满 n tick、选中弓、朝向已转到解 */
    void drawn(int n, boolean aimed) {
        snap.inv.selected = 2;
        snap.self.usingItem = true;
        snap.self.activeItem = ItemIds.BOW;
        snap.self.useTicks = n;
        double[] sol = skill.solution();
        if (aimed && sol != null) {
            snap.self.yaw = (float) sol[0];
            snap.self.pitch = (float) sol[1];
        }
    }

    @Test
    void retreatRequiresVisibleClosingMotionAndSafeGroundDuringARealDraw() {
        snap.idle.spots = (x, y, z) -> z >= -1;
        tick();
        drawn(8, true);
        assertEquals(Move.NONE, get(tick(), Channel.MOVE_PLANAR));
        for (int i = 1; i <= 5; i++) {
            place(0, 15 - .3 * i);
            tick();
        }
        assertEquals(new Move(-1, 0), get(tick(), Channel.MOVE_PLANAR));
        snap.idle.spots = (x, y, z) -> false;
        assertEquals(Move.NONE, get(tick(), Channel.MOVE_PLANAR));
    }

    /** BOW_KITE（movement_and_distance_policy_1209 §4）：近敌逼近进舒适带下界、还没在拉弓 → 后撤一步同时起跳；远处逼近、正在拉弓都只后撤不跳 */
    @Test
    void kiteHopsOnlyWhenACloseTargetClosesBetweenDraws() {
        snap.idle.spots = (x, y, z) -> z >= -1;
        habits.put("bow.meleeWithin", 5.0);
        List<Intent> last = null;
        for (int i = 0; i <= 6; i++) {
            place(0, 8.5 - .1 * i);
            last = tick();
        }
        assertEquals(new Move(-1, 0), get(last, Channel.MOVE_PLANAR), "7.9 blocks closing at 0.1 / tick: still bow range (5 + 0.1 x 12)");
        assertEquals(Boolean.TRUE, get(last, Channel.JUMP), "inside BOW.min 8, not drawing yet: hop back");
        drawn(8, true);
        place(0, 7.8);
        List<Intent> drawingTick = tick();
        assertEquals(new Move(-1, 0), get(drawingTick, Channel.MOVE_PLANAR));
        assertEquals(Boolean.FALSE, get(drawingTick, Channel.JUMP), "mid-draw: no hop");
    }

    @Test
    void noKiteHopWhileTheTargetIsStillFar() {
        snap.idle.spots = (x, y, z) -> z >= -1;
        List<Intent> last = null;
        for (int i = 0; i <= 6; i++) {
            place(0, 15 - .3 * i);
            last = tick();
        }
        assertEquals(new Move(-1, 0), get(last, Channel.MOVE_PLANAR), "predicted inside comfort at release: step back");
        assertEquals(Boolean.FALSE, get(last, Channel.JUMP), "13.2 blocks: outside BOW.min, no hop");
    }

    @Test
    void learnsOnlyCompleteVisibleIntervalsAndYieldsToAnUnexpectedlyLongOpening() {
        var timing = new BowShot.ShieldTiming();
        for (int f = 0; f <= 108; f++) {
            boolean raised = f % 36 < 24;
            timing.observe(17, f, raised);
            if (f == 30) assertFalse(timing.wouldClose(17, f, 8), "one partial exposure gives no rhythm");
        }
        for (int f = 109; f < 132; f++) {
            timing.observe(17, f, true);
            if (f == 125) assertTrue(timing.openingSoon(17, f, 8));
        }
        for (int f = 132; f <= 150; f++) {
            timing.observe(17, f, false);
            if (f == 140) assertTrue(timing.wouldClose(17, f, 5));
        }
        assertFalse(timing.wouldClose(17, 150, 5), "a sustained new opening is real");
        timing.observe(17, 175, true);
        assertFalse(timing.openingSoon(17, 178, 30), "observation gap erased the rhythm");
        timing.observe(19, 179, false);
        assertFalse(timing.wouldClose(19, 180, 20));
    }

    @Test
    void zonesFollowVexBotBands() {
        assertEquals(BowShot.Zone.MELEE, BowShot.zone(5, 7, 20, 35));
        assertEquals(BowShot.Zone.MELEE, BowShot.zone(7, 7, 20, 35), "exactly 7 = back to melee");
        assertEquals(BowShot.Zone.STAND, BowShot.zone(7.01, 7, 20, 35));
        assertEquals(BowShot.Zone.STAND, BowShot.zone(20, 7, 20, 35));
        assertEquals(BowShot.Zone.CHASE, BowShot.zone(20.5, 7, 20, 35));
        assertEquals(BowShot.Zone.CHASE, BowShot.zone(35, 7, 20, 35));
        assertEquals(BowShot.Zone.OUT, BowShot.zone(35.5, 7, 20, 35));
    }

    // ---- 切近战线：每兵习惯 + 逼近提前 + 回弓滞回（design/bow_switch_habit_1203.md）----

    @Test void perfectComparesTheRemainingShotWithWalkingInEvenWhenAlreadyInReach() {
        habits.put("tier.perfect", 1.0);
        place(0, 3);
        e.onGround = e.inReach = true;
        e.armor = 20;
        e.toughness = 8;
        e.glintPieces = 4;
        snap.self.hp = 20;
        snap.self.attackProgress = 1;
        snap.inv.arrows = 64;
        var c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
        var walk = new KnockStyle();
        var choices = new CandidateSets(List.of(
                new CandidateSets.Entry(walk, habit(), () -> true, () -> 0, () -> false, () -> walk.value(c)),
                new CandidateSets.Entry(skill, habit(), () -> skill.ready(c), () -> 0, () -> skill.holdsSelection(c), () -> skill.value(c))));
        skill.observe(snap, c.habit);
        assertTrue(skill.ready(c));
        assertSame(skill, choices.choose(Need.FIGHT, snap, c.habit, c.rng, walk));

        snap.inv.heldDamage = snap.inv.bestMeleeDmg = 7;
        snap.inv.bestMeleeCd = 12.5f;
        assertSame(walk, choices.choose(Need.FIGHT, snap, c.habit, c.rng, skill));
        drawn(19, false);
        snap.inv.heldDamage = 0;
        snap.tick++;
        skill.observe(snap, c.habit);
        var shot = skill.estimate(c, snap.inv.bowSlot);
        assertEquals(2, shot.release());
        assertEquals(21, shot.period());
        assertSame(skill, choices.choose(Need.FIGHT, snap, c.habit, c.rng, walk));
        assertTrue(skill.value(c) > shot.damage(), "the sword can land after the arrow");

        snap.host.shots = (s, foe, wait, weapon, rocket) -> new Snapshot.Flight(0, 0, 1, 0, foe.pos);
        assertSame(walk, choices.choose(Need.FIGHT, snap, c.habit, c.rng, skill));
    }

    @Test void loadedCrossbowCountsTheChamberedBoltAndUsesTheReadChargeDuration() {
        habits.put("tier.perfect", 1.0);
        snap.inv.arrows = 1;
        snap.foeEhp = 20;
        skill.observe(snap, habit());
        snap.host.crossbow = new ArrowProfile(true, true, 10, ArrowProfile.BASE, 0, 0, 1, 0);
        var shot = AttackUtility.loaded(snap, new Snapshot.Bolt(0, false, -1));
        assertEquals(1, shot.release());
        assertEquals(12, shot.period());
        assertEquals(NeedValue.beaten(snap.foeEhp, 2 * shot.damage() * shot.keep()) - 2, shot.worth(snap, 1, 1));
    }

    @Test void pollingReadyCannotLatchMeleeOrTeachClosingSpeed() {
        var c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
        place(0, 6);
        for (int i = 0; i < 8; i++) assertFalse(skill.ready(c));
        snap.tick++;
        place(0, 8.5);
        assertTrue(skill.ready(c));
        place(0, 6);
        skill.observe(snap, c.habit);
        place(0, 8.5);
        snap.tick++;
        assertFalse(skill.ready(c), "only observation latches melee");
    }

    boolean readyNow() {
        skill.observe(snap, habit());
        return skill.ready(new SkillContext(snap, null, null, habit(), null, Rng.seeded(1), 0, fails));
    }

    /** 目标在 (x, z) 站定：连看 velWindow + 2 帧，逼近速度归零后的可行性 */
    boolean settle(double x, double z) {
        place(x, z);
        boolean r = false;
        for (int i = 0; i < 7; i++) {
            r = readyNow();
            snap.tick++;
        }
        return r;
    }

    @Test
    void switchDistanceIsHabitPlusClosingLeadCapped() {
        assertEquals(7, BowShot.switchDistance(7, 0, 12, 12), 1e-9, "still target = habit");
        assertEquals(7, BowShot.switchDistance(7, -0.3, 12, 12), 1e-9, "retreating target does not lower the line");
        assertEquals(10.6, BowShot.switchDistance(7, 0.3, 12, 12), 1e-9);
        assertEquals(12, BowShot.switchDistance(9, 0.33, 12, 12), 1e-9, "capped");
        BowShot.Track t = new BowShot.Track();
        for (int f = 0; f < 10; f++) t.add(1, f, new Vec3(0, 0, 12 - 0.3 * f));
        assertEquals(0.3, t.closing(5, 0, -5), 1e-9, "toward the soldier at the origin");
        assertEquals(-0.3, t.closing(5, 0, 5), 1e-9);
        assertEquals(0, t.closing(5, 3, 0), 1e-9, "perpendicular");
    }

    @Test
    void theSwitchLineIsThePerSoldierHabit() {
        assertFalse(settle(0, 7), "no habit drawn = 7 (old shared value)");
        assertTrue(settle(0, 9.5));
        habits.put("bow.meleeWithin", 5.0);
        assertTrue(settle(3, 5.2), "habit 5: 6 blocks is still bow range");
        habits.put("bow.meleeWithin", 9.0);
        assertFalse(settle(0, 8.5), "habit 9: 8.5 blocks is melee");
    }

    @Test
    void aClosingTargetSwitchesEarlierThanAStillOne() {
        boolean r = true;
        for (int i = 0; i <= 5; i++) {
            place(0, 12 - .3 * i);
            r = readyNow();
            snap.tick++;
        }
        assertFalse(r, "10.5 blocks closing at 0.3 / tick: 7 + 0.3 x 12 = 10.6 -> melee");
        SkillDef d = reg.skill("bowShot");
        BowShot still = new BowShot(t -> d.tier(String.valueOf(t)));
        place(0, 10.5);
        SkillContext c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
        for (int i = 0; i < 7; i++, snap.tick++) assertTrue(still.ready(c), "same distance, standing still -> bow");
    }

    @Test
    void switchingBackToTheBowNeedsTheHysteresisMargin() {
        assertFalse(settle(0, 6), "melee");
        assertFalse(settle(0, 8.5), "8.5 <= 7 + 2: stays melee");
        assertTrue(settle(0, 9.5), "past 7 + 2: bow again");
        assertTrue(settle(3, Math.sqrt(8.5 * 8.5 - 9)), "8.5 coming from the bow side: bow (not latched)");
        assertFalse(settle(0, 6));
        e.id = 8;
        assertTrue(settle(0, 8.5), "a new target is not latched");
        e.id = 7;
        assertFalse(settle(0, 6));
        place(0, 8.5);
        snap.tick += 40;
        assertTrue(readyNow(), "the latch is forgotten after meleeForget ticks without a check");
    }

    @Test
    void trackVelocityIsFromObservedPositionsOnly() {
        BowShot.Track t = new BowShot.Track();
        for (int f = 0; f < 10; f++) t.add(1, f, new Vec3(0.2 * f, 0, 3));
        Vec3 v = t.velocity(5);
        assertEquals(0.2, v.x(), 1e-9);
        assertEquals(0.0, v.z(), 1e-9);
        // 同一帧重复看到（视图延迟抖动）不重复记；帧号倒退不记
        t.add(1, 9, new Vec3(50, 0, 3));
        t.add(1, 4, new Vec3(-50, 0, 3));
        assertEquals(0.2, t.velocity(5).x(), 1e-9);
        // 一帧跳 5 格（传送）从头记：只剩一帧，速度未知 = 0
        t.add(1, 10, new Vec3(7, 0, 3));
        assertEquals(Vec3.ZERO, t.velocity(5));
        // 换目标从头记
        t.add(2, 11, new Vec3(0, 0, 0));
        t.add(2, 12, new Vec3(0, 0, 0.3));
        assertEquals(0.3, t.velocity(5).z(), 1e-9);
    }

    private List<Intent> seatedTick() {
        var intents = tick();
        var allowed = java.util.EnumSet.of(Channel.LOOK, Channel.HOTBAR, Channel.MOUSE_R);
        for (var it : intents) assertTrue(allowed.containsAll(it.channels()), it::toString);
        return intents;
    }

    @Test void passengerDrawsReleasesAndConfirmsWithoutTakingTheLegs() {
        snap.self.vehicle = true;
        snap.self.onGround = false;
        place(0, 30);
        assertTrue(tick().isEmpty());
        snap.self.mountedFire = true;
        var first = seatedTick();
        assertEquals(new HotbarSlot(2), get(first, Channel.HOTBAR));
        assertInstanceOf(Aim.class, get(first, Channel.LOOK));
        assertEquals(Button.HOLD, get(first, Channel.MOUSE_R));
        drawn(20, true);
        assertEquals(Button.RELEASE, get(seatedTick(), Channel.MOUSE_R));
        assertEquals(Button.RELEASE, get(seatedTick(), Channel.MOUSE_R));
        snap.self.usingItem = false;
        snap.inv.arrows--;
        assertEquals(Button.HOLD, get(seatedTick(), Channel.MOUSE_R));
        assertEquals(1, skill.shots());
    }

    @Test void seatVelocityAppliesAtEveryTierAndLosingTheSeatClearsSelection() {
        snap.self.vehicle = snap.self.mountedFire = true;
        snap.self.onGround = false;
        for (double tier : new double[]{1, 2, 3}) {
            habits.put("tier.bowShot", tier);
            snap.bowLaunchMovement = new Vec3(0.4, 0, 0);
            seatedTick();
            assertTrue(skill.solution()[0] > 0, "compensate sideways movement at tier " + tier);
            assertTrue(skill.holdsSelection(null));
            skill.suspend(run, new SkillContext(snap, null, null, null, null, null));
            assertFalse(skill.holdsSelection(null));
        }
        seatedTick();
        snap.self.mountedFire = false;
        e.visible = false;
        skill.observe(snap, null);
        assertFalse(skill.holdsSelection(null));
        assertNull(skill.solution());
    }

    @Test void passengerDoesNotFetchOrChaseAndCanShootAtCloseRange() {
        snap.self.vehicle = snap.self.mountedFire = true;
        snap.inv.bowInv = 12;
        snap.inv.bowSlot = -1;
        assertTrue(seatedTick().isEmpty());
        snap.inv.bowSlot = 2;
        place(0, 40);
        assertTrue(seatedTick().isEmpty());
        place(0, 4);
        assertEquals(Button.HOLD, get(seatedTick(), Channel.MOUSE_R));
        drawn(20, true);
        e.visible = false;
        var cancelled = seatedTick();
        assertEquals(Button.RELEASE, get(cancelled, Channel.MOUSE_R));
        assertNotEquals(new HotbarSlot(2), get(cancelled, Channel.HOTBAR));
    }

    @Test
    void standsDrawsAndReleasesOnlyWhenFullAndAligned() {
        List<Intent> first = tick();
        assertEquals(new HotbarSlot(2), get(first, Channel.HOTBAR), "switch to the bow");
        assertEquals(Button.HOLD, get(first, Channel.MOUSE_R));
        assertEquals(Move.NONE, get(first, Channel.MOVE_PLANAR), "7–20 blocks: stand");
        assertTrue(get(first, Channel.LOOK) instanceof Aim);
        assertTrue(skill.holding(snap.tick - 1));
        // 拉了 19 tick、已对准：不松
        drawn(19, true);
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        // 满弓但偏航差 10°（档 3 容差 2°）：不松
        drawn(20, true);
        snap.self.yaw += 10;
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        // 满弓且对准：松手，换格不动
        drawn(25, true);
        List<Intent> rel = tick();
        assertEquals(Button.RELEASE, get(rel, Channel.MOUSE_R));
        assertEquals(new HotbarSlot(2), get(rel, Channel.HOTBAR));
        // 效果：弓的 USED 统计 +1 → DONE
        snap.self.usingItem = false;
        snap.self.activeItem = null;
        snap.inv.bowUses++;
        tick();
        assertEquals(1, skill.shots());
        assertEquals(AtomResult.DONE, results.get(results.size() - 1));
    }

    @Test
    void aFullDrawThatCannotAlignIsCancelledAndCanRetry() {
        tick();
        drawn(20, false);
        snap.self.yaw = 90;
        for (int i = 0; i < 39; i++) assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        List<Intent> cancelled = tick();
        assertEquals(Button.RELEASE, get(cancelled, Channel.MOUSE_R));
        assertEquals(new HotbarSlot(0), get(cancelled, Channel.HOTBAR));
        assertEquals("aimTimeout", results.getLast().reason());
        assertFalse(skill.holding(snap.tick - 1));
        snap.self.usingItem = false;
        for (int i = 0; i < 19; i++) assertNull(get(tick(), Channel.MOUSE_R));
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R));
    }

    @Test
    void aKnownAllyInFrontHoldsAndReaimsWithoutRepeatingPerTickPerception() {
        int[] reads = {0};
        snap.bowSight = range -> { reads[0]++; return bowView(7.5); };
        tick();
        assertEquals(0, reads[0], "drawing alone never queries allies");
        drawn(20, true);
        List<Intent> held = tick();
        assertEquals(Button.HOLD, get(held, Channel.MOUSE_R));
        assertNotNull(get(held, Channel.LOOK), "the original aim stays active while blocked");
        for (int i = 0; i < 19; i++) assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        assertEquals(1, reads[0], "blocked ticks reuse the held verdict until the existing 20-tick draw cadence");
        snap.bowSight = range -> { reads[0]++; return bowView(18); };
        List<Intent> clear = tick();
        assertEquals(2, reads[0]);
        assertEquals(Button.RELEASE, get(clear, Channel.MOUSE_R));
        assertEquals(new HotbarSlot(2), get(clear, Channel.HOTBAR), "a cleared line releases the bow itself");
    }

    @Test
    void aKnownAllyBehindTheEnemyDoesNotBlockTheShot() {
        snap.bowSight = range -> bowView(18);
        tick();
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R));
        assertEquals(0, skill.cancels());
    }

    @Test
    void anExpiredSightViewNeverReleasesTheFullyDrawnBow() {
        snap.bowSight = range -> Snapshot.BowView.STALE;
        tick();
        drawn(20, true);
        List<Intent> held = tick();
        assertEquals(Button.HOLD, get(held, Channel.MOUSE_R), "a stale world/tick/target view cannot authorize a release");
        assertEquals(new HotbarSlot(2), get(held, Channel.HOTBAR));
        assertEquals(0, skill.shots());
    }

    @Test
    void allyHoldTimeoutSwitchesAwayBeforeReleasingTheFullyDrawnBow() {
        snap.bowSight = range -> bowView(7.5);
        tick();
        drawn(20, true);
        int stopped = -1;
        for (int i = 0; i < 150; i++) {
            List<Intent> next = tick();
            if (get(next, Channel.MOUSE_R) == Button.RELEASE) {
                stopped = i;
                assertEquals(new HotbarSlot(0), get(next, Channel.HOTBAR), "cancel switches away; releasing slot 2 would fire");
                break;
            }
        }
        assertTrue(stopped >= 60 && stopped <= 100);
        assertEquals(0, skill.shots());
        assertEquals(1, skill.cancels());
        assertEquals("allyHold", results.get(results.size() - 1).reason());
    }

    @Test
    void nativeShooterMovementIsUsedEvenWhenThePhysicalVelocitySnapshotIsZero() {
        snap.self.vel = Vec3.ZERO;
        // At z7.5 a native +.5 X / 3 Z launch contribution crosses x1.25, irrespective of drag.
        snap.bowSight = range -> new Snapshot.BowView(true, bodyAt(0, 15), List.of(bodyAt(1.25, 7.5)), new Vec3(.5, 0, 0));
        tick();
        drawn(20, true);
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "getMovement, not getVelocity, determines this native arrow lane");
    }

    @Test
    void checksTheActualAllowedReleaseYawRatherThanOnlyTheIdealAimSolution() {
        habits.put("tier.bowShot", 1.0);
        snap.bowSight = range -> new Snapshot.BowView(true, bodyAt(0, 15), List.of(bodyAt(-1.3, 7.5)));
        tick();
        drawn(20, true);
        snap.self.yaw = 10;
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "tier1 allows this yaw, but its actual arrow crosses the ally");
    }

    private static Snapshot.BodyBox bodyAt(double x, double z) {
        return new Snapshot.BodyBox(x - .3, 0, z - .3, x + .3, 1.8, z + .3);
    }

    private static Snapshot.BowView bowView(double allyZ) {
        return new Snapshot.BowView(true, bodyAt(0, 15), List.of(bodyAt(0, allyZ)));
    }

    @Test
    void basicArcherStillRequiresBothAxesInItsReleaseWindow() {
        habits.put("tier.bowShot", 1.0);
        tick();
        drawn(20, true);
        snap.self.yaw += 10;
        snap.self.pitch += 10;
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R));
        snap.self.yaw -= 10;
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "pitch alone is still outside the basic release window");
        snap.self.pitch -= 10;
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R));
    }

    @Test
    void noEffectMeansFailed() {
        tick();
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R));
        snap.self.usingItem = false;
        for (int i = 0; i < 6; i++) tick();
        assertEquals(0, skill.shots());
        assertEquals(1, skill.fails());
        assertEquals(AtomResult.Kind.FAILED, results.get(0).kind());
    }

    @Test
    void targetLostWhileDrawingSwitchesAwayThenReleasesWithoutShooting() {
        tick();
        drawn(12, true);
        e.visible = false;
        List<Intent> it = tick();
        Intent cancel = it.stream().filter(i -> i.has(Channel.MOUSE_R)).findFirst().orElseThrow();
        assertEquals(Button.RELEASE, cancel.get(Channel.MOUSE_R));
        assertEquals(new HotbarSlot(0), cancel.get(Channel.HOTBAR), "same bundle switches back to the previous slot (clears the bow, no arrow)");
        assertEquals(1, skill.cancels());
        assertEquals(AtomResult.Kind.PREMISE_LOST, results.get(0).kind());
        assertFalse(skill.holding(snap.tick - 1));
        // 之后不再申请任何东西
        snap.self.usingItem = false;
        assertTrue(tick().isEmpty());
    }

    @Test
    void closingToMeleeRangeCancelsTheDraw() {
        tick();
        drawn(10, true);
        place(0, 6);
        List<Intent> it = tick();
        assertEquals(new HotbarSlot(0), get(it, Channel.HOTBAR));
        assertEquals(Button.RELEASE, get(it, Channel.MOUSE_R));
        assertEquals("melee", results.get(0).reason());
    }

    @Test
    void premisesKeepItQuiet() {
        place(0, 5);
        assertTrue(tick().isEmpty(), "≤ 7 blocks: melee");
        place(0, 40);
        assertTrue(tick().isEmpty(), "beyond max range");
        place(0, 15);
        snap.inv.arrows = 0;
        assertTrue(tick().isEmpty(), "no arrows");
        snap.inv.arrows = 5;
        snap.combatDefendOnly = true;
        assertTrue(tick().isEmpty(), "defend-only follow: command is not attack / engage");
        snap.combatDefendOnly = false;
        e.visible = false;
        assertTrue(tick().isEmpty(), "not visible");
        e.visible = true;
        snap.inv.bowSlot = -1;
        assertTrue(tick().isEmpty(), "no bow");
        habits.put("tier.bowShot", 0.0);
        snap.inv.bowSlot = 2;
        assertTrue(tick().isEmpty(), "tier 0");
    }

    @Test
    void farTargetChasesBetweenShots() {
        place(0, 25);
        List<Intent> first = tick();
        assertEquals(Move.NONE, get(first, Channel.MOVE_PLANAR), "stops to draw");
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R));
        snap.self.usingItem = false;
        snap.inv.bowUses++;
        snap.inv.arrows--;
        tick();
        assertEquals(1, skill.shots());
        // 射完一箭先追 chaseTicks：只握着弓，移动 / 视角交给近战段
        List<Intent> walk = tick();
        assertNull(get(walk, Channel.MOVE_PLANAR));
        assertNull(get(walk, Channel.LOOK));
        assertEquals(new HotbarSlot(2), get(walk, Channel.HOTBAR));
        assertEquals(Button.RELEASE, get(walk, Channel.MOUSE_R));
        assertTrue(skill.engaged(snap.tick - 1));
        assertFalse(skill.holding(snap.tick - 1));
        for (int i = 0; i < 20; i++) tick();
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "draws again after chasing");
    }

    @Test
    void bowInBackpackIsFetchedByInventoryTransaction() {
        snap.inv.bowSlot = -1;
        snap.inv.bowInv = 20;
        snap.inv.hotbarItems[5] = null;
        for (int i = 0; i < 9; i++) if (i != 5) snap.inv.hotbarItems[i] = "minecraft:stone";
        // 取物目标格读快照的种类（LoadoutPlan.target，hotbar_v2 §2）：夹具同步填 mainKinds 与第一格空格
        for (int i = 0; i < 9; i++) snap.inv.mainKinds[i] = i == 5 ? null : "BLOCKS";
        snap.inv.mainKinds[20] = "OTHER";
        snap.mace.emptySlot = 5;
        Object v = get(tick(), Channel.HOTBAR);
        assertTrue(v instanceof InvTxn, String.valueOf(v));
        InvTxn t = (InvTxn) v;
        assertEquals(InvOp.swapPlayer(20, 5), t.clicks().get(0));
        // 事务完成前每 tick 重交
        assertSame(t, get(tick(), Channel.HOTBAR));
        t.finish(AtomResult.DONE);
        snap.inv.bowInv = -1;
        snap.inv.bowSlot = 5;
        assertEquals(new HotbarSlot(5), get(tick(), Channel.HOTBAR));
    }

    /** hotbar_lru_1207 §2 #14：弓只在背包里也不设距离门（原 fetchMinDist 12 格），取弓的 1 tick 是代价；可行时战斗中也当场取 */
    @Test
    void aPackBowIsFeasibleWithoutADistanceGate() {
        HabitView h = new HabitView() {
            public double num(String path, double fallback) { return habits.getOrDefault(path, fallback); }
            public String str(String path, String fallback) { return fallback; }
        };
        SkillContext c = new SkillContext(snap, null, null, h, null, Rng.seeded(1));
        snap.inv.bowSlot = -1;
        snap.inv.bowInv = 20;
        place(0, 10);
        assertTrue(skill.ready(c), "10 blocks with the bow only in the pack: feasible (no fetchMinDist gate)");
        place(0, 15);
        assertTrue(skill.ready(c), "15 blocks: feasible, the bow is fetched on the spot");
    }

    @Test
    void leadUsesObservedMotion() {
        // 目标横向 0.2 格 / tick 走：解的偏航偏向它走的方向（+x = yaw 负）
        for (int f = 0; f < 6; f++) {
            place(0.2 * f, 15);
            tick();
        }
        double[] moving = skill.solution();
        assertNotNull(moving);
        double still = Ballistics.yawTo(e.pos.x(), e.pos.z());
        assertTrue(moving[0] < still - 1, "lead yaw " + moving[0] + " vs still " + still);
    }

    /** 弓打法的可行性（v3_contracts §1.6，M3a）= 前提成立且在站射 / 追射距离带；改前恒真（WS-B 差异清单） */
    @Test
    void readyIsTheStyleFeasibility() {
        HabitView h = new HabitView() {
            public double num(String path, double fallback) { return habits.getOrDefault(path, fallback); }
            public String str(String path, String fallback) { return fallback; }
        };
        SkillContext c = new SkillContext(snap, null, null, h, null, Rng.seeded(1));
        assertTrue(skill.ready(c), "15 blocks: stand zone");
        place(0, 30);
        assertTrue(skill.ready(c), "30 blocks: chase zone");
        place(0, 7);
        assertFalse(skill.ready(c), "exactly 7 = melee");
        place(0, 36);
        assertFalse(skill.ready(c), "out of range");
        place(0, 15);
        snap.inv.arrows = 0;
        assertFalse(skill.ready(c), "no arrows");
        snap.inv.arrows = 16;
        snap.combatDefendOnly = true;
        assertFalse(skill.ready(c), "defend only");
        snap.combatDefendOnly = false;
        habits.put("tier.bowShot", 0.0);
        assertFalse(skill.ready(c), "tier 0");
        habits.remove("tier.bowShot");
        assertTrue(skill.ready(c));
        assertEquals(Need.FIGHT, skill.serves());
    }

    // ---- 0.9.3 F1 对着举起的盾不射（design/shield_axe_093.md F1，11-11 修订：远处可以预拉，只是不对着盾放）----

    /** 目标在 (0, 15)、兵在原点：headYaw 180 = 正对兵，0 = 背对兵，90 / 270 = 侧对 */
    void shield(boolean raising, float headYaw) {
        e.raising = raising;
        e.headYaw = headYaw;
    }

    HabitView habit() {
        return new HabitView() {
            public double num(String path, double fallback) { return habits.getOrDefault(path, fallback); }
            public String str(String path, String fallback) { return fallback; }
        };
    }

    @Test
    void farTargetWithARaisedShieldIsPreDrawnButNotLoosed() {
        shield(true, 180);
        SkillContext c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
        assertTrue(skill.ready(c), "15 blocks > shieldDrawRange 7: drawing may start while the shield is up");
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "pre-draw");
        drawn(20, true);
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "full, shield still up: hold, do not loose");
        // 盾从正对转到侧面 100°：在盾的正面扇区外，本发拿住过，同盾放下：shieldReact（档 3 0–2 tick）内放
        shield(true, 180 + 100);
        int released = -1;
        for (int i = 0; i < 4 && released < 0; i++) if (get(tick(), Channel.MOUSE_R) == Button.RELEASE) released = i;
        assertTrue(released >= 0 && released <= 2, "outside the front 180° sector: release, at " + released);
    }

    @Test
    void shieldDownOrBehindShootsAsBefore() {
        shield(false, 180);
        tick();
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R), "shield lowered (or on cooldown: vanilla cannot raise it) → release");
        snap.self.usingItem = false;
        snap.inv.bowUses++;
        tick();
        shield(true, 0);
        tick();
        drawn(20, true);
        assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R), "target faces away: release");
        assertEquals(0, skill.shieldAways());
    }

    @Test
    void fullDrawHoldsUntilTheShieldDropsThenReleasesAfterTheReaction() {
        tick();
        drawn(12, true);
        shield(true, 180);
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "already drawing: keep drawing");
        drawn(20, true);
        for (int i = 0; i < 19; i++) {
            List<Intent> it = tick();
            assertEquals(Button.HOLD, get(it, Channel.MOUSE_R), "full but the shield is up: hold (tick " + i + ")");
            assertEquals(new HotbarSlot(2), get(it, Channel.HOTBAR));
            drawn(20 + i + 1, true);
        }
        shield(false, 180);
        // 档 3 shieldReact 0–2：放下后 3 tick 内松手，不切格
        int released = -1;
        for (int i = 0; i < 4 && released < 0; i++) {
            List<Intent> it = tick();
            if (get(it, Channel.MOUSE_R) == Button.RELEASE) {
                released = i;
                assertEquals(new HotbarSlot(2), get(it, Channel.HOTBAR), "a real release, not a cancel");
            }
        }
        assertTrue(released >= 0 && released <= 2, "released " + released + " ticks after the drop");
        assertEquals(0, skill.cancels());
    }

    @Test
    void holdTimeoutPutsTheBowAwayWithoutShooting() {
        tick();
        drawn(20, true);
        shield(true, 180);
        int away = -1;
        for (int i = 0; i < 150 && away < 0; i++) {
            List<Intent> it = tick();
            if (get(it, Channel.MOUSE_R) == Button.RELEASE) {
                away = i;
                assertEquals(new HotbarSlot(0), get(it, Channel.HOTBAR), "switch back to the previous slot first: vanilla fires no arrow");
            }
        }
        assertTrue(away >= 60 && away <= 100, "tier 3 holds 60–100 ticks from full draw, put away after " + away);
        assertEquals(1, skill.shieldAways());
        assertEquals(1, skill.cancels());
        assertEquals("shieldHold", results.get(results.size() - 1).reason());
        // 盾还举着：对这名目标退避本发抽到的 shieldHold（= away）tick 不预拉，交接近原子；之后再预拉
        snap.self.usingItem = false;
        snap.inv.selected = 0;
        SkillContext c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
        int again = -1;
        for (int i = 0; i < 200 && again < 0; i++) {
            if (get(tick(), Channel.MOUSE_R) == Button.HOLD) again = i;
            else assertFalse(skill.ready(c) && i < away - 2, "back-off: not feasible at " + i);
        }
        assertTrue(again >= away - 1 && again <= away + 1, "pre-draws again after the back-off (" + away + "), at " + again);
    }

    @Test
    void backOffOnlyStopsPreDrawingNotNormalShots() {
        tick();
        drawn(20, true);
        shield(true, 180);
        for (int i = 0; i < 120; i++) if (get(tick(), Channel.MOUSE_R) == Button.RELEASE) break;
        assertEquals(1, skill.shieldAways());
        snap.self.usingItem = false;
        snap.inv.selected = 0;
        shield(false, 180);
        assertEquals(Button.HOLD, get(tick(), Channel.MOUSE_R), "shield lowered during the back-off: draw as usual");
    }

    @Test
    void lowerTiersHoldShorter() {
        habits.put("tier.bowShot", 1.0);
        tick();
        drawn(20, true);
        shield(true, 180);
        int away = -1;
        for (int i = 0; i < 60 && away < 0; i++) if (get(tick(), Channel.MOUSE_R) == Button.RELEASE) away = i;
        assertTrue(away >= 10 && away <= 25, "tier 1 holds 10–25 ticks, put away after " + away);
    }

    // ---- hotbar_lru_1207 §8（F10）：近身代价 = OpenRisk 口径，T = 到箭出手还要的 tick ----

    SkillContext tier3() {
        habits.put("tier.base", 3.0);
        habits.put("windSmash.tier.3", 1.0);
        return new SkillContext(snap, null, null, habit(), null, Rng.seeded(1));
    }

    void threat(double reachDist, double closing) {
        e.reachDist = reachDist;
        e.estCooldown = 1f;
        e.swingAgo = 40;
        e.estVel = new Vec3(0, 0, -closing);
    }

    /** ground_sword wraith 盐 2 的局面（§8 定因表）：NoAI 靶子 8.98 格、弓在背包、习惯线在它内侧 → 弓可行且独占最低兜底层，代价为 0 */
    @Test
    void wraithSalt2BreakdownBowOwnsTheLowestLayer() {
        SkillContext c = tier3();
        snap.inv.bowSlot = -1;
        snap.inv.bowInv = 20;
        habits.put("bow.meleeWithin", 8.5);
        assertTrue(settle(0, 8.98), "zone STAND");
        e.reachDist = 8.68;
        double w = Skill.weight(skill, c.habit, 0L), keep = skill.openKeep(c);
        System.out.printf("F10 wraith2: dist=%.2f zone=STAND ready=%s w=%.3f layer=%d meleeLayer=%d keep=%.3f value=%.3f%n",
                e.dist, readyNow(), w, skill.fallback(Need.FIGHT), io.github.noncontextual.playerecho.brain.skill.style.FightStyle.ATTACK, keep, skill.value(c));
        assertTrue(w > 0);
        assertEquals(0, skill.fallback(Need.FIGHT), "bow shares layer 0 with melee under unified attack utility");
        assertEquals(0, io.github.noncontextual.playerecho.brain.skill.style.FightStyle.ATTACK);
        assertEquals(1, keep, 1e-9, "a still, never-swinging target never reaches me: no close-range cost");
        assertTrue(skill.value(c) > 0);
    }

    @Test
    void faceToFaceTheBowYieldsToMelee() {
        SkillContext c = tier3();
        place(0, 3);
        threat(2.7, 0);
        assertEquals(0, skill.value(c), 1e-9, "in reach and ready: r = 1, a = 1.2");
        assertFalse(skill.ready(c));
    }

    @Test
    void fifteenBlocksKeepsTheBow() {
        SkillContext c = tier3();
        assertTrue(settle(0, 15));
        threat(14.7, 0.28);
        assertEquals(1, skill.openKeep(c), 1e-9, "sprinting in: reach in ~42 ticks, arrow out in 21");
        assertTrue(skill.value(c) > 0);
    }

    @Test
    void eightBlocksRetreatingKeepsTheBowAvailableButNotWhenCharging() {
        SkillContext c = tier3();
        habits.put("bow.meleeWithin", 7.0);
        assertTrue(settle(0, 8));
        threat(7.7, -0.2);
        assertEquals(1, skill.openKeep(c), 1e-9, "retreating: never reaches me");
        assertTrue(skill.value(c) > 0);
        assertTrue(skill.ready(c));
        threat(7.7, 0.28);
        assertEquals(0, skill.value(c), 1e-9, "charging: in reach after ~17 ticks, before a fresh 21-tick shot");
        drawn(18, false);
        assertEquals(1, skill.openKeep(c), 1e-9, "a bow drawn 18 ticks fires in 3: no cost");
        assertTrue(skill.value(c) > 0);
    }

    @Test
    void theCostGrowsWithTheTicksToTheArrow() {
        SkillContext c = tier3();
        place(0, 9.75);
        threat(9.45, 0.3);
        // reach in 21.5 ticks: hotbar bow T = 21 → r = 0.25；pack bow T = 22 → r = 0.75
        double hotbar = skill.value(c);
        assertEquals(1 - 1.2 * 0.25, skill.openKeep(c), 1e-9);
        snap.inv.bowSlot = -1;
        snap.inv.bowInv = 20;
        assertEquals(1 - 1.2 * 0.75, skill.openKeep(c), 1e-9);
        assertTrue(skill.value(c) < hotbar, "pack bow costs more time and exposure than hotbar bow");
    }

    @Test void pollingDoesNotEraseRetryMemoryForAnotherPosition() {
        var c = new SkillContext(snap, null, null, habit(), null, Rng.seeded(1), 0, fails);
        fails.record(AtomFailMemory.Kind.SKILL, BowShot.RETRY_KEY, BowShot.retryPremise(snap, e), 0, 10);
        place(0, 20);
        assertTrue(skill.ready(c));
        place(0, 15);
        assertTrue(skill.ready(c));
        assertFalse(skill.feasible(c));
    }
}
