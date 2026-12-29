package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.ItemUse;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** AC-PE-1：士兵珍珠拉开（再吃）——手段、被选中才开始、做完歇息 / 失败记忆、风弹分支、吃时移动的抽签、扔向偏侧后 110°（TODO 4g；v3_contracts §6 M5-A） */
class SoldierPearlEscapeTest {
    private static final int PEARL = 5, WIND = 6, APPLE = 2;

    /** 平地上残血（6）、快捷栏有珍珠与金苹果、一名敌人在正东 3 格（看得见） */
    static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 64 + Ballistics.EYE, 0);
        s.self.onGround = true;
        s.self.hp = 6;
        s.escapeLow = true;
        s.inv.slots.put(ItemIds.HEAL, APPLE);
        s.mace.probed = s.mace.column = true;
        s.mace.pearl = PEARL;
        s.mace.groundY = 64;
        s.mace.protection = 8;
        s.targets.add(enemy(1, new Vec3(3, 64, 0)));
        return s;
    }

    static Snapshot.EnemyView enemy(int id, Vec3 at) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = id;
        e.pos = at;
        e.eye = at.add(new Vec3(0, 1.62, 0));
        e.dist = at.sub(new Vec3(0, 64, 0)).length();
        e.visible = true;
        return e;
    }

    static HabitView habit(double use) {
        return habit(Map.of("escapePearl.use", use, "escape.side", 0.2));
    }

    static HabitView habit(Map<String, Double> over) {
        Map<String, Double> m = new java.util.HashMap<>(Map.of("surround.inner", 4.0, "surround.outer", 6.0, "tier.pearlThrow", 3.0,
                "escapePearl.restTier.0", 120.0, "escapePearl.restTier.1", 120.0, "escapePearl.restTier.2", 10.0, "escapePearl.restTier.3", 10.0));
        m.putAll(over);
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return m.getOrDefault(path, fallback);
            }

            @Override
            public String str(String path, String fallback) {
                return fallback;
            }
        };
    }

    static WindPearlEscape inner() {
        return new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null).soldier();
    }

    static SoldierPearlEscape esc() {
        return new SoldierPearlEscape(inner());
    }

    private static final SkillRun MOUNT = new SkillRun(esc(), null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null);

    static void tick(SoldierPearlEscape e, Snapshot s, double use, Rng rng) {
        tick(e, s, use, rng, null);
    }

    static void tick(SoldierPearlEscape e, Snapshot s, double use, Rng rng, AtomFailMemory fails) {
        e.tick(MOUNT, ctx(s, use, rng, fails), it -> {});
    }

    static SkillContext ctx(Snapshot s, double use, Rng rng, AtomFailMemory fails) {
        return new SkillContext(s, null, null, habit(use), null, rng, 0, fails);
    }

    /** 需要层 + 候选集选中了本做法（Brain 每 tick 写 Snapshot.primary） */
    static Snapshot chosen() {
        Snapshot s = snap();
        s.primary = "escape:soldierPearl";
        return s;
    }

    /**
     * R7-4（作者 11-06「照样能珍珠高抛逃生」）：捡到锤（锤视图）、只有珍珠没风弹、没被围——锤用法的风弹珍珠不可行，避险可行的做法 = 士兵珍珠高抛；
     * 被选中时逃生挂载在锤视图里照样跑它（原来锤视图既不进候选、也不 tick）
     */
    @Test
    void maceViewWithOnlyPearlsStillOffersTheSoldierPearlEscape() {
        SoldierPearlEscape low = esc();
        WindPearlEscape maceUse = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), null);
        EscapeSlot slot = new EscapeSlot(low).add(maceUse, () -> true);
        Snapshot s = snap();
        s.mace.mace = 0;
        s.need = io.github.noncontextual.playerecho.brain.core.Need.AVOID;
        Rng rng = Rng.seeded(7);
        java.util.List<String> feasible = new java.util.ArrayList<>();
        for (var k : slot.techniques()) if (k.feasible(ctx(s, 1, rng, null), io.github.noncontextual.playerecho.brain.core.Need.AVOID)) feasible.add(k.id());
        assertEquals(java.util.List.of("escape:soldierPearl"), feasible, "mace view, pearls only: the soldier pearl lob is the AVOID candidate");
        s.primary = "escape:soldierPearl";
        slot.tick(MOUNT, ctx(s, 1, rng, null), it -> {});
        assertEquals(1, low.starts(), "chosen in the mace view: the escape mount runs it");
        assertTrue(slot.active());
    }

    /**
     * 载体只算已在发生的物理过程：地面上转身瞄准、珍珠还没扔出时需要层回到 FIGHT，逃生挂载不续做（交回需要层放下，不扔）；
     * 人离了地照样续做
     */
    @Test
    void groundedUnthrownPearlIsNotACarrier() {
        SoldierPearlEscape low = esc();
        EscapeSlot slot = new EscapeSlot(low);
        Snapshot s = chosen();
        s.need = io.github.noncontextual.playerecho.brain.core.Need.AVOID;
        Rng rng = Rng.seeded(7);
        SkillContext c = ctx(s, 1, rng, null);
        slot.tick(MOUNT, c, it -> {});
        assertTrue(low.active(), "aiming the pearl");
        s.tick++;
        s.primary = null;
        s.need = io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
        assertTrue(s.self.onGround);
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.NONE, slot.continues(c), "on the ground, nothing thrown: let it go");
        s.self.onGround = false;
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.CARRIER, slot.continues(c), "airborne: the escape still owns the landing");
    }

    /** 手段：着地、珍珠可用且落地扛得住、有知道位置的敌人；不看多少血、多远和情境、不看金苹果 */
    @Test
    void triggerNeedsANearEnemyAndAUsablePearl() {
        SoldierPearlEscape e = esc();
        assertTrue(e.trigger(snap()));
        Snapshot full = snap();
        full.situation = Situation.ENGAGE;
        full.self.hp = 20;
        assertTrue(e.trigger(full), "满血交战中手段也成立：要不要拉开归需要层");
        Snapshot noPearl = snap();
        noPearl.mace.pearl = -1;
        noPearl.mace.wind = WIND;
        assertFalse(e.trigger(noPearl), "no pearl: never, even with wind charges");
        Snapshot cd = snap();
        cd.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertFalse(e.trigger(cd), "pearl on cooldown");
        Snapshot frail = snap();
        frail.self.hp = 2;
        frail.mace.protection = 0;
        assertFalse(e.trigger(frail), "5 landing damage would leave < 2");
        Snapshot far = snap();
        far.targets.clear();
        assertFalse(e.trigger(far), "nobody to get away from");
        Snapshot air = snap();
        air.self.onGround = false;
        assertTrue(e.trigger(air), "原版珍珠空中照扔");
        Snapshot noApple = snap();
        noApple.inv.slots.remove(ItemIds.HEAL);
        assertTrue(e.trigger(noApple), "没金苹果：只扔珍珠");
    }

    /** 被选中（Snapshot.primary）才开始；不再按 escapePearl.use 掷签——use 0 被选中照样开始（use 现为候选偏好） */
    @Test
    void startsOnlyWhenChosen() {
        SoldierPearlEscape e = esc();
        Rng rng = Rng.seeded(3);
        tick(e, snap(), 1, rng);
        assertEquals(0, e.starts(), "没有主技能");
        assertFalse(e.active());
        Snapshot other = snap();
        other.primary = "gap:sprintKnockback";
        tick(e, other, 1, rng);
        assertEquals(0, e.starts(), "选中的是别的做法");
        Snapshot s = chosen();
        tick(e, s, 0, rng);
        assertEquals(1, e.starts());
        assertTrue(e.active(), "连招接管");
        assertTrue(e.feasible(ctx(s, 0, rng, null)), "在做的算可行，候选集据此留着它");
        s.tick++;
        tick(e, s, 0, rng);
        assertEquals(1, e.starts(), "在跑的这一次续做，不重开");
    }

    /** 偏好 = escapePearl.use × (1 − 直飞份额 airEscape.glide × airEat.glide) */
    @Test
    void preferenceIsUseTimesNonFlightShare() {
        SoldierPearlEscape e = esc();
        assertEquals(0.6 * (1 - 0.5 * 0.8), e.preference(habit(Map.of("escapePearl.use", 0.6, "airEscape.glide", 0.5, "airEat.glide", 0.8))), 1e-9);
        assertEquals(0, e.preference(habit(Map.of("escapePearl.use", 0.6, "airEscape.glide", 1.0, "airEat.glide", 1.0))), 1e-9, "全归直飞");
        assertEquals(0, e.preference(habit(Map.of("escapePearl.use", 0.0))), 1e-9);
    }

    /** N3 §2.2：可行性不看在用物品（放下嘴里这口就能扔）；被网困住时不可行 */
    @Test
    void feasibilityIgnoresUsingItemButNotWeb() {
        SoldierPearlEscape e = esc();
        Snapshot eating = snap();
        eating.self.usingItem = true;
        assertFalse(e.trigger(eating));
        assertTrue(e.possible(eating), "eating: could pearl once the bite is dropped");
        assertTrue(e.feasible(ctx(eating, 0, Rng.seeded(1), null)));
        Snapshot web = chosen();
        web.web.trapped = true;
        assertFalse(e.feasible(ctx(web, 0, Rng.seeded(1), null)), "被网困住只剩脱网");
        tick(e, web, 1, Rng.seeded(1));
        assertEquals(0, e.starts());
    }

    /** 没金苹果被选中：只扔珍珠（被围也不先风弹）；有金苹果照旧风弹起跳 */
    @Test
    void foodDoesNotControlPropulsion() {
        for (boolean apple : new boolean[]{false, true}) {
            SoldierPearlEscape e = esc();
            Snapshot s = chosen();
            if (!apple) s.inv.slots.remove(ItemIds.HEAL);
            s.mace.wind = WIND;
            s.mace.others.add(enemy(2, new Vec3(-2, 64, 2)));
            tick(e, s, 1, Rng.seeded(1));
            assertEquals(1, e.starts(), "apple " + apple);
            assertTrue(e.inner().usedWind(), "apple " + apple);
        }
    }

    @Test
    void aMissingPearlCannotSelectAnInvalidSlotOrReleaseCarrierHands() {
        var s = chosen();
        var c = ctx(s, 1, Rng.seeded(5), null);
        var w = inner();
        var run = w.start(c);
        assertNotNull(w.plannedLanding());
        s.mace.pearl = -1;
        w.tick(run, c, i -> fail("no slot remains for a throw"));
        assertEquals("coast", w.phase());
        assertFalse(w.ownsCarrier(c));
        assertFalse(w.pearlAway(s.tick));
    }

    @Test
    void delayedWindInputStartsItsJumpClockWhenTheHandIsActuallyFree() {
        var s = chosen();
        s.mace.wind = WIND;
        s.mace.headroom = 20;
        s.self.hitsInRow = 2;
        s.self.pitch = 89;
        var c = ctx(s, 1, Rng.seeded(5), null);
        var w = inner();
        var run = w.start(c);
        for (int n = 0; n < 10 && !w.phase().equals("launch"); n++, s.tick++) w.tick(run, c, i -> {});
        assertEquals("launch", w.phase());
        var out = new ArrayList<Intent>();
        s.inv.slotLock = 1;
        for (int n = 0; n <= Ballistics.WIND_JUMP_DELAY; n++, s.tick++) w.tick(run, c, out::add);
        assertFalse(out.stream().anyMatch(i -> i.has(Channel.HOTBAR) || Boolean.TRUE.equals(i.get(Channel.JUMP))));
        s.inv.slotLock = 0;
        out.clear();
        w.tick(run, c, out::add);
        var click = out.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow();
        assertEquals(new HotbarSlot(WIND), click.get(Channel.HOTBAR));
        w.denied(run, click);
        out.clear();
        s.tick++;
        w.tick(run, c, out::add);
        assertTrue(out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        s.self.itemCooldowns.put(ItemIds.WIND, 1);
        for (int n = 1; n <= Ballistics.WIND_JUMP_DELAY; n++) {
            s.tick++;
            out.clear();
            w.tick(run, c, out::add);
            assertTrue(w.launched());
            assertEquals(n == Ballistics.WIND_JUMP_DELAY, out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
        }
    }

    @Test
    void actualTeleportEndsTheMovementRegardlessOfFoodOrThreat() {
        for (int c = 0; c < 3; c++) {
            boolean wrong = c != 1, enemies = c == 2;
            SoldierPearlEscape e = esc();
            Rng rng = Rng.seeded(5);
            Snapshot s = chosen();
            WindPearlEscape w = reachCoast(e, s, rng);
            assertEquals(0, e.successes(), "case " + c + " before landing");
            Vec3 land = w.plannedLanding();
            assertNotNull(land, "case " + c);
            s.self.pearlTeleports++;
            s.self.pos = wrong ? land.add(new Vec3(30, 0, 0)) : land;
            s.self.eye = s.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
            if (!enemies) s.targets.clear();
            s.tick++;
            tick(e, s, 1, rng);
            assertEquals(1, e.successes(), "case " + c);
            assertFalse(e.active());
        }
    }

    @Test
    void handedBackMealOnlyKeepsAnUncontestedRightClick() {
        var e = esc();
        var rng = Rng.seeded(5);
        Snapshot s = chosen();
        var w = reachCoast(e, s, rng);
        s.inv.selected = APPLE;
        s.self.activeConsumable = s.self.usingItem = true;
        s.self.activeItem = ItemIds.GOLDEN_APPLE;
        s.self.useTicks = 3;
        s.self.useLeft = 29;
        s.tick++;
        var previous = new ArrayList<Intent>();
        e.tick(MOUNT, ctx(s, 1, rng, null), previous::add);
        assertTrue(previous.stream().noneMatch(i -> i.has(Channel.MOUSE_R) || i.has(Channel.HOTBAR)));
        previous.add(ItemUse.consume(true, ItemIds.GOLDEN_APPLE::equals, null).tick(s, MOUNT, null, true).keepUsing(s, q -> true));
        s.self.pearlTeleports++;
        s.self.pos = w.plannedLanding().add(new Vec3(30, 0, 0));
        s.targets.clear();
        s.tick++;
        s.self.useTicks++;
        s.self.useLeft--;
        var next = new ArrayList<Intent>();
        e.tick(MOUNT, ctx(s, 1, rng, null), next::add);
        assertFalse(e.active());
        Intent.continueUse(s, previous, next);
        assertEquals(1, next.size());
        assertEquals(Set.of(Channel.MOUSE_R), next.getFirst().channels());
        assertEquals(Button.HOLD, next.getFirst().get(Channel.MOUSE_R));
        for (var hand : List.of(Channel.MOUSE_R, Channel.MOUSE_L, Channel.HOTBAR)) {
            var busy = new ArrayList<>(List.of(Intent.of(MOUNT).put(hand, hand == Channel.HOTBAR ? new HotbarSlot(PEARL) : Button.RELEASE)));
            Intent.continueUse(s, previous, busy);
            assertEquals(1, busy.size());
        }
        s.tick++;
        s.self.useTicks++;
        s.self.useLeft--;
        var meal = ItemUse.consume(true, ItemIds.GOLDEN_APPLE::equals, null);
        assertEquals(Button.HOLD, meal.tick(s, MOUNT, null, true).get(Channel.MOUSE_R));
        assertEquals(ItemUse.Phase.HOLD, meal.phase());
        var other = ItemUse.consume(true, ItemIds.ENCHANTED_APPLE::equals, null);
        assertEquals(Button.RELEASE, other.tick(s, MOUNT, null, true).get(Channel.MOUSE_R));
        s.self.ate = s.self.activeItem;
        var done = new ArrayList<Intent>();
        Intent.continueUse(s, next, done);
        assertTrue(done.isEmpty());
    }

    @Test
    void shortLandingInACornerDoesNotChainAnotherPearl() {
        var e = esc();
        var rng = Rng.seeded(5);
        var s = chosen();
        s.inv.slots.put(ItemIds.PEARL, PEARL);
        var w = reachCoast(e, s, rng);
        s.self.itemCooldowns.clear();
        s.self.pearlTeleports++;
        s.self.pos = s.self.pos.add(new Vec3(1, 0, 0));
        s.self.eye = s.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
        assertTrue(w.plannedLanding().sub(s.self.pos).length() > PearlPlan.MIN_AWAY);
        for (int i = 0; i < 4; i++) {
            s.tick++;
            tick(e, s, 1, rng);
            assertTrue(w.landed());
            assertEquals("coast", w.phase());
        }
    }

    @Test
    void singleFlightPassMatchesBothLandingBands() {
        var s = snap();
        for (double radius : new double[]{8, 9, 10, 20, 40}) {
            java.util.function.BiPredicate<Vec3, Vec3> clear = (eye, end) -> Vec3.horizontalDistance(end, s.self.pos) < radius;
            var expected = PearlPlan.bestPerYaw(s, 64, PearlPlan.PREFERRED_AWAY, PearlPlan.DEFAULT_DIST, clear);
            if (java.util.Arrays.stream(expected).allMatch(java.util.Objects::isNull))
                expected = PearlPlan.bestPerYaw(s, 64, PearlPlan.RELEASE_AWAY, PearlPlan.DEFAULT_DIST, clear);
            assertArrayEquals(expected, PearlPlan.perYaw(s, 64, PearlPlan.PREFERRED_AWAY, PearlPlan.RELEASE_AWAY,
                    PearlPlan.DEFAULT_DIST, clear));
            var first = PearlPlan.choose(s, 64, PearlPlan.PREFERRED_AWAY, clear);
            assertEquals(first != null ? first : PearlPlan.choose(s, 64, PearlPlan.MIN_AWAY, clear),
                    PearlPlan.preferred(s, 64, clear));
        }
    }

    @Test
    void landingDoesNotScheduleAnotherThrowByDistance() {
        for (boolean teleported : new boolean[]{false, true}) {
            for (int distance : new int[]{4, 10}) {
                var e = esc();
                var rng = Rng.seeded(5);
                var s = chosen();
                s.inv.slots.put(ItemIds.PEARL, PEARL);
                var w = reachCoast(e, s, rng);
                s.self.itemCooldowns.clear();
                s.self.pos = w.plannedLanding();
                s.self.eye = s.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
                if (teleported) s.self.pearlTeleports++;
                s.targets.clear();
                s.tick++;
                tick(e, s, 1, rng);
                assertEquals(teleported, w.landed());
                assertEquals("coast", w.phase());
                var foe = enemy(2, s.self.pos.add(new Vec3(distance, 0, 0)));
                foe.dist = distance;
                foe.visible = false;
                s.targets.add(foe);
                s.tick++;
                tick(e, s, 1, rng);
                assertEquals("coast", w.phase());
                foe.visible = true;
                s.tick++;
                tick(e, s, 1, rng);
                assertEquals("coast", w.phase());
            }
        }
    }

    private static WindPearlEscape reachCoast(SoldierPearlEscape e, Snapshot s, Rng rng) {
        tick(e, s, 1, rng);
        WindPearlEscape w = e.inner();
        for (int i = 0; i < 30; i++) {
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            tick(e, s, 1, rng);
            s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        }
        return w;
    }

    @Test
    void blockedAfterTurningUsesAnotherExitOrGivesUpWithoutWaiting() {
        for (boolean sealed : new boolean[]{false, true}) {
            Snapshot s = chosen();
            var c = ctx(s, 1, Rng.seeded(5), null);
            Vec3[] first = {null};
            var w = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> 0,
                    (a, b) -> first[0] == null || !sealed && (b.x() * first[0].x() + b.z() * first[0].z() < 0)).soldier();
            var run = w.start(c);
            first[0] = w.plannedLanding();
            assertNotNull(first[0]);
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            w.tick(run, c, it -> {});
            if (sealed) {
                assertEquals("coast", w.phase());
                assertNull(w.plannedLanding());
            } else {
                assertEquals("pearl", w.phase());
                assertTrue(w.plannedLanding().sub(first[0]).length() > 9);
                s.tick += 40;
                w.tick(run, c, it -> fail("expired attempt still owns input"));
                assertEquals("coast", w.phase());
            }
        }
    }

    @Test
    void secondBlockedExitReleasesTheHandAfterAiming() {
        var s = chosen();
        var c = ctx(s, 1, Rng.seeded(5), null);
        Vec3[] first = {null};
        boolean[] sealed = {false};
        var w = new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> 0,
                (a, b) -> !sealed[0] && (first[0] == null || b.x() * first[0].x() + b.z() * first[0].z() < 0)).soldier();
        var run = w.start(c);
        first[0] = w.plannedLanding();
        assertNotNull(first[0]);
        for (int i = 0; i < 2; i++) {
            assertEquals("pearl", w.phase());
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            sealed[0] = i == 1;
            s.tick++;
            w.tick(run, c, it -> {});
        }
        assertEquals("coast", w.phase());
    }

    @Test
    void interruptedMealCannotConfirmOrFailTheTeleport() {
        SoldierPearlEscape e = esc();
        Rng rng = Rng.seeded(5);
        Snapshot s = chosen();
        reachCoast(e, s, rng);
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.GOLDEN_APPLE;
        s.tick++;
        tick(e, s, 1, rng);
        s.self.usingItem = false;
        s.self.activeItem = null;
        s.tick++;
        tick(e, s, 1, rng);
        assertEquals(0, e.successes());
        assertEquals(0, e.failures());
        assertTrue(e.active());
        s.tick += 81;
        tick(e, s, 1, rng);
        assertEquals(1, e.failures());
    }

    /** 做完回报（GapTechnique）：成功歇 DONE_REST tick；在歇的时候被选中也不开始 */
    @Test
    void successRestsBeforeFeasibleAgain() {
        SoldierPearlEscape e = esc();
        Rng rng = Rng.seeded(5);
        Snapshot s = chosen();
        reachCoast(e, s, rng);
        s.self.itemCooldowns.clear();
        s.self.pearlTeleports++;
        s.tick++;
        tick(e, s, 1, rng);
        assertEquals(1, e.successes());
        assertEquals(1, e.starts(), "歇着：不马上重开");
        assertFalse(e.active());
        assertFalse(e.feasible(ctx(s, 1, rng, null)));
        assertEquals(s.tick + GapTechnique.DONE_REST, e.feasibleAgainAt(ctx(s, 1, rng, null)));
        s.tick += GapTechnique.DONE_REST;
        assertTrue(e.feasible(ctx(s, 1, rng, null)));
        tick(e, s, 1, rng);
        assertEquals(2, e.starts());
    }

    /** 原版珍珠空中照扔：离地同样可行，不再等着地才问 */
    @Test
    void airborneStillFeasibleForPlainPearl() {
        SoldierPearlEscape e = esc();
        Rng rng = Rng.seeded(5);
        Snapshot s = chosen();
        assertTrue(e.feasible(ctx(s, 1, rng, null)));
        assertEquals(-1, e.feasibleAgainAt(ctx(s, 1, rng, null)), "on ground: nothing to wait for");
        s.self.onGround = false;
        assertTrue(e.feasible(ctx(s, 1, rng, null)));
        assertEquals(-1, e.feasibleAgainAt(ctx(s, 1, rng, null)));
    }

    /** 失败（没金苹果、珍珠没扔出就超时）：记失败、按前提签名写失败记忆 LEGS，前提不变时同一兵的这个做法暂不可行 */
    @Test
    void failureWritesFailMemory() {
        AtomFailMemory fails = new AtomFailMemory();
        SoldierPearlEscape e = esc();
        Rng rng = Rng.seeded(5);
        Snapshot s = chosen();
        s.inv.slots.remove(ItemIds.HEAL);
        tick(e, s, 1, rng, fails);
        assertEquals(1, e.starts());
        long failAt = 0;
        for (int i = 0; i < 40 && e.failures() == 0; i++) {
            s.tick++;
            tick(e, s, 1, rng, fails);
            failAt = s.tick;
        }
        assertEquals(1, e.failures());
        assertEquals(0, e.successes());
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.LEGS, e.key()));
        assertFalse(e.feasible(ctx(s, 1, rng, fails)));
        // 失败记忆按做法 id 记：同一兵换一个实例也不可行
        assertFalse(esc().feasible(ctx(s, 1, rng, fails)));
        // 前提不变：把握回到 cost 之后才再可行（backoff_audit_1207 §6.3 H2）
        double cost = AtomFailMemory.cost(s.self.hp / s.self.maxHp);
        int wait = (int) Math.ceil(io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_LEGS * Math.log(1 / (1 - cost)) / Math.log(2));
        s.tick = failAt + wait;
        assertTrue(e.feasible(ctx(s, 1, rng, fails)));
    }

    @Test
    void bodiesInTheWayMakeAGroundPearlWorthLess() {
        Snapshot alone = snap(), crowd = snap();
        for (int i = 0; i < 6; i++) {
            double a = Math.PI * i / 3;
            crowd.mace.others.add(enemy(10 + i, crowd.self.pos.add(new Vec3(1.2 * Math.cos(a), 0, 1.2 * Math.sin(a)))));
        }
        var free = PearlPlan.move(alone, 0, 0, 0, 64, 24, null, null, ItemIds.PEARL, null);
        var packed = PearlPlan.move(crowd, 0, 0, 0, 64, 24, null, null, ItemIds.PEARL, null);
        var above = PearlPlan.move(crowd, 5, 0.5, 0, 64, 24, null, null, ItemIds.PEARL, null);
        assertTrue(packed.chance() < free.chance(), packed + " / " + free);
        assertTrue(above.chance() > packed.chance(), "thrown from above the heads: " + above + " / " + packed);
        assertTrue(above.exposure() < packed.exposure(), "out of reach while the pearl flies: " + above + " / " + packed);
    }

    /** AC-PE-6：落地后移动按每兵份额抽（WeightedChoice）；扔向 0.8.3 起按敌人密度挑（AC-PE-4，见 emptiestDirection*） */
    @Test
    void releaseAndTeleportMayArriveTogether() {
        var s = chosen();
        var w = inner();
        var c = ctx(s, 1, Rng.seeded(5), null);
        var run = w.start(c);
        s.self.yaw = (float) w.plannedYaw();
        s.self.pitch = (float) w.plannedPitch();
        var out = new ArrayList<Intent>();
        s.tick++;
        w.tick(run, c, out::add);
        assertTrue(out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        s.self.pearlTeleports++;
        s.tick++;
        w.tick(run, c, i -> fail("observing a throw must not use the hand"));
        s.tick++;
        w.tick(run, c, i -> fail("landing must not claim the hand"));
        assertTrue(w.landed());
    }

    @Test
    void straightAwayPearlGoesBehind() {
        Snapshot s = snap();
        PearlPlan.Pick pick = PearlPlan.choose(s, 64, PearlPlan.PREFERRED_AWAY, 29, null, 180);
        assertNotNull(pick);
        double away = 90;   // 敌人在正东（+x）：背离 = 正西，MC 偏航 90
        assertTrue(Math.abs(((pick.yaw() - away) % 360 + 540) % 360 - 180) <= 20, "yaw " + pick.yaw());
    }

    @Test
    void pearlGoesToTheRearSideAbout110Degrees() {
        Snapshot s = snap();
        PearlPlan.Pick pick = PearlPlan.choose(s, 64, PearlPlan.PREFERRED_AWAY, PearlPlan.DEFAULT_DIST, null, WindPearlEscape.SIDE);
        assertNotNull(pick);
        // 敌人在正东（+x）：朝它的 MC 偏航 = −90，± 110 → 20 或 160
        double toward = -90, d1 = Math.abs(((pick.yaw() - (toward + 110)) % 360 + 540) % 360 - 180),
                d2 = Math.abs(((pick.yaw() - (toward - 110)) % 360 + 540) % 360 - 180);
        assertTrue(Math.min(d1, d2) <= 20, "yaw " + pick.yaw());
        assertTrue(pick.away() >= PearlPlan.PREFERRED_AWAY);
    }

    /** 三名敌人在东、东北、东南（3 格）：东边一侧人多，西边空 */
    private static Snapshot crowdedEast() {
        Snapshot s = snap();
        s.targets.add(enemy(2, new Vec3(2.5, 64, 2.5)));
        s.targets.add(enemy(3, new Vec3(2.5, 64, -2.5)));
        return s;
    }

    /** 扔向落在没有敌人的方位窗里（WindPearlEscape.density = 0：离每名敌人方位 &gt; 45°）的份额 */
    private static double westShare(double care, double tier, int n, long seed) {
        Rng rng = Rng.seeded(seed);
        int west = 0;
        for (int i = 0; i < n; i++) {
            Snapshot s = crowdedEast();
            s.self.yaw = -90;
            WindPearlEscape w = inner();
            w.start(new SkillContext(s, null, null, habit(Map.of("escapePearl.use", 1.0, "escape.emptyCare", care, "tier.pearlThrow", tier,
                    "escape.emptyCareTier.1", 1.5, "escape.emptyCareTier.3", 6.0, "escape.turnTie", 1.0)), null, rng));
            if (WindPearlEscape.density(s, w.plannedYaw()) == 0) west++;
        }
        return west / (double) n;
    }

    /**
     * AC-PE-4（作者 10-31「找少人的地方扔就行」，协调者 10-31）：东边三名敌人、兵面朝东（要转 180° 才朝西）：档 3 稳定扔向最空的西边，
     * 档 1 更随意但仍偏西，挑剔程度 0 时各安全方向只按转向代价分
     */
    @Test
    void emptiestDirectionByTier() {
        int n = 2000;
        double t3 = westShare(1, 3, n, 21), t1 = westShare(1, 1, n, 22), none = westShare(0, 3, n, 23);
        System.out.printf(java.util.Locale.ROOT, "AC-PE-4 empty-direction share, facing the crowd: tier 3 %.3f, tier 1 %.3f, care 0 %.3f (n %d)%n", t3, t1, none, n);
        assertTrue(t3 > 0.9, "档 3 稳定挑最空的方向");
        assertTrue(t1 > none + 0.1 && t1 < t3, "档 1 更随意");
    }

    /** AC-PE-4：几个方向一样空时转向代价破平手——一名敌人在正东、兵面朝北，扔向平均要转的角度明显小于各安全方向均匀时 */
    @Test
    void emptiestDirectionTieBrokenByTurn() {
        int n = 2000;
        double[] mean = new double[2];
        for (int k = 0; k < 2; k++) {
            Rng rng = Rng.seeded(31);
            double sum = 0;
            for (int i = 0; i < n; i++) {
                Snapshot s = snap();
                s.self.yaw = 180;
                WindPearlEscape w = inner();
                w.start(new SkillContext(s, null, null, habit(Map.of("escapePearl.use", 1.0, "escape.emptyCare", 1.0, "tier.pearlThrow", 3.0,
                        "escape.emptyCareTier.3", 6.0, "escape.turnTie", k == 0 ? 0.0 : 1.0)), null, rng));
                sum += Math.abs(io.github.noncontextual.playerecho.brain.core.Angles.wrapWithOffset(w.plannedYaw() - 180));
            }
            mean[k] = sum / n;
        }
        System.out.printf(java.util.Locale.ROOT, "AC-PE-4 mean turn, equally empty sides: turnTie 0 %.1f deg, turnTie 1 %.1f deg (n %d)%n", mean[0], mean[1], n);
        assertTrue(mean[1] < mean[0] - 15, mean[0] + " -> " + mean[1]);
    }

    /** AC-PE-4（协调者 10-31）：放弃时限 = 本兵转到扔向要的 tick + turnMargin，不低于 20（PEARL），不高于 turnWaitCap */
    @Test
    void giveUpScalesWithTurnAndIsCapped() throws Exception {
        double small = WindPearlEscape.turnTicks(habit(1), 20), big = WindPearlEscape.turnTicks(habit(1), 180);
        assertTrue(big > small && small > 1, small + " / " + big);
        Snapshot s = snap();
        s.self.yaw = -90;
        s.self.pitch = 80;
        WindPearlEscape w = inner();
        w.start(new SkillContext(s, null, null, habit(Map.of("escapePearl.use", 1.0, "escape.turnMargin", 6.0, "escape.turnWaitCap", 30.0, "aim.speed", 10.0)), null, Rng.seeded(1)));
        assertEquals(30, w.phaseLimit(), "大转身 × 慢转速：封顶");
        WindPearlEscape v = inner();
        s.self.yaw = 90;
        s.self.pitch = 0;
        v.start(new SkillContext(s, null, null, habit(Map.of("escapePearl.use", 1.0, "escape.turnMargin", 6.0, "escape.turnWaitCap", 30.0, "escape.turnTie", 50.0)), null, Rng.seeded(1)));
        assertEquals(WindPearlEscape.PEARL_LIMIT, v.phaseLimit(), "几乎不用转：原来的 20 tick");
    }

    // ---- hotbar_v2 §1 §2：珍珠只在背包主区也可行；被选中时报招式物品，由统一前奏先取上来 ----

    @Test
    void aPearlOnlyInThePackIsAMeansAndTheChosenEscapeAsksForIt() {
        SoldierPearlEscape e = esc();
        Snapshot s = chosen();
        s.mace.pearl = -1;
        assertFalse(e.trigger(s), "no pearl anywhere");
        s.inv.packSlots.put(ItemIds.PEARL, 25);
        assertTrue(e.trigger(s), "feasible = carried anywhere");
        assertEquals(ItemIds.PEARL, e.moveItem(ctx(s, 1, Rng.seeded(1), null)), "fetch the pearl before the throw");
        s.primary = null;
        assertNull(e.moveItem(ctx(s, 1, Rng.seeded(1), null)), "not chosen: nothing to fetch");
        Snapshot cd = chosen();
        cd.mace.pearl = -1;
        cd.inv.packSlots.put(ItemIds.PEARL, 25);
        cd.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertFalse(e.trigger(cd), "a pack pearl on cooldown is no means either");
    }

    @Test
    void aPearlOnTheHotbarNeedsNoFetch() {
        assertNull(esc().moveItem(ctx(chosen(), 1, Rng.seeded(1), null)));
    }

    /** 爆发感知珍珠闪避：满血面对 10 格高俯冲重锤手或近处爆炸物时允许珍珠拉开且抬高 suitability；普通满血近战仍不扔 */
    @Test
    void divingMaceOrBlastBurstUnlocksPearlEvenAtFullHpAndElevatedEnemy() {
        SoldierPearlEscape e = esc();
        Snapshot calm = snap();
        calm.self.hp = 20;
        calm.escapeLow = false;
        calm.hpLow = false;
        calm.targets.clear();
        calm.targets.add(enemy(1, new Vec3(3, 64, 0)));
        assertTrue(e.possible(calm), "多少血不是门");
        assertTrue(Double.isNaN(e.relief(ctx(calm, 1, Rng.seeded(1), null))), "对面打得轻，满血扔珍珠不划算");

        Snapshot dive = snap();
        dive.self.hp = 20;
        dive.escapeLow = false;
        dive.hpLow = false;
        dive.inv.slots.remove(ItemIds.HEAL);
        dive.targets.clear();
        // 敌人被风弹弹起到 10 格高处（欧氏距离 > 6 格近门）
        dive.targets.add(enemy(1, new Vec3(3, 74, 0)));
        Snapshot.ThreatView t = new Snapshot.ThreatView();
        t.id = 1;
        t.pos = new Vec3(3, 74, 0);
        t.vel = new Vec3(0, -0.8, 0);
        t.visible = true;
        dive.threats.add(t);
        assertTrue(e.possible(dive), "俯冲重锤高爆发时，满血且敌人 10 格高也允许珍珠拉开");
        assertTrue(e.feasible(ctx(dive, 1, Rng.seeded(1), null), io.github.noncontextual.playerecho.brain.core.Need.AVOID),
                "高爆发避险无需先有金苹果/队友");
        var mounted = new EscapeSlot(e).techniques().getFirst();
        assertSame(e, mounted);
        dive.need = io.github.noncontextual.playerecho.brain.core.Need.AVOID;
        dive.walledSides = 3;
        var c = ctx(dive, 1, Rng.seeded(1), null);
        assertTrue(mounted.feasible(c, dive.need));
        assertEquals(e.value(c), mounted.value(c));
    }

    @Test
    void invisibleCueCannotUnlockBurstEscapeEvenAfterTotemPop() {
        var s = new Snapshot();
        s.self.justPopped = true;
        var v = new Snapshot.ThreatView();
        s.threats.add(v);
        assertFalse(SoldierPearlEscape.imminentBurst(s));
        v.visible = true;
        assertTrue(SoldierPearlEscape.imminentBurst(s));
    }

    @Test void packedPearlRetriesAtActualCooldownEnd() {
        Snapshot s = snap();
        s.mace.pearl = -1;
        s.inv.packSlots.put(ItemIds.PEARL, 12);
        s.inv.counts.put(ItemIds.PEARL, 2);
        s.self.itemCooldowns.put(ItemIds.PEARL, 37);
        var skill = esc();
        var c = ctx(s, 1, Rng.seeded(2), null);
        assertFalse(inner().pearlHas(s));
        assertEquals(s.tick + 37, skill.feasibleAgainAt(c));
        assertEquals(0, io.github.noncontextual.playerecho.brain.control.route.Stock.of(s, 0, false)
                .n(io.github.noncontextual.playerecho.brain.control.route.Stock.Item.PEARL));
        s.self.itemCooldowns.clear();
        assertTrue(inner().pearlHas(s));
    }

    @Test void duplicateFlankDoesNotSurroundOrAddACollisionBody() {
        Snapshot s = snap();
        s.mace.others.add(enemy(1, s.target().pos));
        assertFalse(WindPearlEscape.surrounded(s, habit(1)));
        assertEquals(1, PearlPlan.bodies(s).size());
        s.mace.others.add(enemy(2, new Vec3(-2, 64, 2)));
        assertTrue(WindPearlEscape.surrounded(s, habit(1)));
        assertEquals(2, PearlPlan.bodies(s).size());
    }
}
