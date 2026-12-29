package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.skill.flight.FireworkRequest;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.skill.escape.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DirectFlightEscapeTest {
    final MaceSkillsTest f = new MaceSkillsTest();
    final AirEscape flight = AirEscape.flight((a, b) -> true).flightClear((a, b) -> true);
    final DirectFlightEscape skill = new DirectFlightEscape(f.tiers, (a, b) -> true).flightClear((a, b) -> true);
    final SkillRun owner = new SkillRun(skill, Purpose.ESCAPE, Band.ESCAPE, 0, 0, Situation.ESCAPE);
    DirectFlightEscapeTest() {
        f.s.mace.mace = -1; f.h.override("tier.maceSmash", 0);
        f.s.mace.elytraHotbar = 2; f.s.mace.firework = 3; f.s.mace.rocketStock = f.s.mace.fireworks = 32;
        f.s.mace.groundY = 0; f.s.mace.chestHotbar = 5;
        f.s.self.pos = Vec3.ZERO; f.s.self.eye = new Vec3(0, 1.62, 0); f.s.self.yaw = 180; f.s.self.pitch = -10;
        // 敌压逃生（fix-designs C3）= 避险 ∧ 情境 pressed：夹具的「逃生情境」两样都给（换成别的需要时 pressedAvoid 自然为假）
        f.s.situation = Situation.ESCAPE; f.s.hpLow = true; f.s.need = Need.AVOID; f.s.needTags |= 1L << SituationTags.index("pressed");
    }
    /** 距离由感知给，夹具挪了位置要跟着算 */
    void measure() { for (var e : f.s.targets) e.dist = e.pos.sub(f.s.self.pos).length(); }
    AirEscape.Out tick(long now) { measure(); f.s.tick = now; f.out.clear(); return flight.tick(owner, f.ctx, f.out::add); }
    boolean click(int slot) { return f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK && new HotbarSlot(slot).equals(i.get(Channel.HOTBAR))); }
    boolean jump() { return f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))); }
    void airborne() { f.s.self.onGround = false; f.s.self.gliding = true; f.s.mace.wearingElytra = true; f.s.self.pos = new Vec3(0, 12, 0); f.s.self.eye = new Vec3(0, 13.62, 0); }
    static final class Hands {
        final MaceSkillsTest f;
        final Sustain meal = new Sustain(Sustain.SILENT);
        final SkillRun mount = new SkillRun(meal, Purpose.HEAL, Band.MAIN, 1, 0, Situation.ESCAPE);
        final SkillContext ctx;
        final Arbiter arbiter = new Arbiter();

        Hands(MaceSkillsTest f) {
            this.f = f;
            var actions = new ActionBook();
            ctx = new SkillContext(f.s, ContentRegistry.get().skill("eat").shared(), f.h, Purpose.HEAL, f.ctx.rng, 1, null, actions);
            meal.registerActions(ctx);
            actions.seal();
            var s = f.s;
            s.self.hp = 6;
            s.self.food = 20;
            s.inv.slots.put(ItemIds.HEAL, 4);
            s.inv.slots.put(ItemIds.GOLDEN_APPLE, 4);
            s.inv.hotbarItems[4] = ItemIds.GOLDEN_APPLE;
            s.inv.counts.put(ItemIds.GOLDEN_APPLE, 1);
        }

        Skill select(boolean free) {
            var s = f.s;
            s.steeringOnly = free;
            s.parallel = null;
            if (!free || !s.handsFree() || s.self.usingItem && !s.self.activeConsumable) return null;
            var t = s.target();
            t.dist = t.pos.sub(s.self.pos).length();
            t.inReach = t.crosshair = t.dist <= Range.MELEE_REACH;
            Skill pick = Composition.partner(ctx, k -> k.feasible(ctx));
            if (pick != null) s.parallel = pick.id();
            return pick;
        }

        void hold(SkillRun owner) {
            var s = f.s;
            assertEquals(meal.id(), s.parallel);
            assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR) || i.has(Channel.MOUSE_R)));
            assertEquals(Status.RUNNING, meal.tick(mount, ctx, f.out::add));
            arbiter.hotbar(s.inv.selected, v -> v instanceof HotbarSlot h ? h.slot() : s.inv.slotOf((String) v));
            arbiter.resolve(s.tick, f.out, java.util.List.of(owner, mount), s.self.usingItem);
            assertEquals(Button.HOLD, arbiter.get(Channel.MOUSE_R));
            assertTrue(arbiter.granted().stream().anyMatch(i -> i.owner() == meal.current() && i.has(Channel.MOUSE_R)));
            assertTrue(arbiter.granted().stream().anyMatch(i -> i.owner() == owner && i.has(Channel.LOOK)));
            assertTrue(arbiter.granted().stream().anyMatch(i -> i.owner() == owner && i.has(Channel.MOVE_PLANAR)));
        }

        void using(boolean use) {
            var s = f.s;
            s.inv.selected = s.inv.slotOf(ItemIds.HEAL);
            s.self.usingItem = s.self.activeConsumable = use;
            s.self.activeItem = use ? ItemIds.GOLDEN_APPLE : null;
            s.self.useTicks = use ? 1 : 0;
            s.self.useLeft = use ? HealingFood.EAT_TICKS - 1 : 0;
        }

        void receipt() {
            using(false);
            var s = f.s;
            s.self.ate = ItemIds.GOLDEN_APPLE;
            s.self.hp = 10;
            s.inv.slots.remove(ItemIds.HEAL);
            s.inv.slots.remove(ItemIds.GOLDEN_APPLE);
            s.inv.hotbarItems[4] = null;
            s.inv.counts.remove(ItemIds.GOLDEN_APPLE);
            s.tick++;
            meal.tick(mount, ctx, i -> fail("finished meal issued another input"));
            assertEquals(Eat.Outcome.FINISHED, meal.eat().outcome());
            assertNull(meal.current());
            assertNull(select(true));
        }
    }

    @Test void readinessUsesRealFlightResourcesAndSpaceWithoutWeaponOrFood() {
        assertTrue(skill.ready(f.ctx)); assertFalse(f.s.inv.slots.containsKey(ItemIds.HEAL));
        f.h.override("tier.glide", 0); assertFalse(skill.ready(f.ctx)); f.h.override("tier.glide", 3);
        f.h.override("tier.firework", 0); assertFalse(skill.ready(f.ctx)); f.h.override("tier.firework", 3);
        f.s.mace.elytraUsable = false; assertFalse(skill.ready(f.ctx)); f.s.mace.elytraUsable = true;
        f.s.mace.rocketStock = 0; assertFalse(skill.ready(f.ctx)); f.s.mace.rocketStock = 32;
        f.s.mace.headroom = 2; assertFalse(skill.ready(f.ctx)); f.s.mace.headroom = 30;
        assertFalse(new DirectFlightEscape(f.tiers, (a, b) -> false).ready(f.ctx));
    }
    /** 穿上鞘翅到飞起来之间不换主意：换了就是站在地上没有胸甲 */
    @Test void theTakeoffIsCommittedUntilTheBodyGlidesOrTheWindowEnds() {
        f.s.tick = 100; skill.start(f.ctx);
        f.s.tick = 101; f.s.mace.wearingElytra = true; assertTrue(skill.commitment(f.ctx) > 0);
        f.s.self.gliding = true; assertEquals(0, skill.commitment(f.ctx));
        f.s.self.gliding = false; f.s.tick = 131; assertEquals(0, skill.commitment(f.ctx), "a takeoff that never leaves the ground is given up");
    }
    @Test void equipAndActualTakeoffUseTheNativeReleasedGapBeforeTheNextWingEdge() {
        assertTrue(flight.beginFlight(f.ctx)); tick(0); assertTrue(click(2)); assertFalse(jump());
        tick(4); assertFalse(jump(), "a requested armor use is not an equipment confirmation");
        f.s.mace.wearingElytra = true; tick(8); assertTrue(jump());
        f.s.self.onGround = false; tick(12); assertTrue(jump(), "native ticks 9..11 already released the ground request");
        tick(16); assertTrue(jump());
        assertTrue(f.out.stream().allMatch(i -> i.owner() == owner));
        assertFalse(f.s.self.gliding, "input must not manufacture native wing state");
    }
    /**
     * fix-designs C2：离地没滑翔、贴近地面（一次小跳）按地面起飞——可行性按地面查（起跳与起飞弧线，R4-7），开始后不对下落中的身体跑走廊预测，
     * 等落地再按起跳；离地高的照旧按空中查走廊
     */
    @Test void aLowHopTakesOffLikeTheGroundInsteadOfForecastingTheFallingBody() {
        f.s.self.onGround = false; f.s.self.gliding = false; f.s.self.pos = new Vec3(0, 1.1, 0); f.s.self.eye = new Vec3(0, 2.72, 0);
        f.s.self.vel = new Vec3(0, -0.2, 0);
        Vec3 p = f.s.self.pos;
        // 只放行地面起飞的走廊（从落脚点起跳、起飞弧线，R4-7），身体走廊预测从身体此刻位置出发的第一段就挡
        var hop = AirEscape.flight((a, b) -> true).flightClear((a, b) -> !a.equals(p));
        assertTrue(hop.fromGround(f.s));
        assertTrue(hop.flightReady(f.ctx), "a hop 1.1 above the ground is checked like a ground takeoff");
        f.s.tick = 0; assertTrue(hop.beginFlight(f.ctx));
        f.out.clear();
        assertEquals(AirEscape.Out.RUNNING, hop.tick(owner, f.ctx, f.out::add), "the falling body's corridor is not forecast");
        assertTrue(click(2), "equips the wings while still in the hop");
        f.s.mace.wearingElytra = true; f.s.tick = 1; f.out.clear();
        assertEquals(AirEscape.Out.RUNNING, hop.tick(owner, f.ctx, f.out::add));
        assertFalse(jump(), "no takeoff jump before landing");
        f.s.self.onGround = true; f.s.self.pos = new Vec3(0, 0, 0); f.s.tick = 2; f.out.clear();
        assertEquals(AirEscape.Out.RUNNING, hop.tick(owner, f.ctx, f.out::add));
        assertTrue(jump(), "landed: the ground takeoff jumps");
        f.s.self.onGround = false; f.s.self.pos = new Vec3(0, 5, 0); f.s.self.eye = new Vec3(0, 6.62, 0);
        var high = AirEscape.flight((a, b) -> true).flightClear((a, b) -> false);
        assertFalse(high.fromGround(f.s));
        assertFalse(high.flightReady(f.ctx), "5 above the ground: the airborne corridor is still forecast");
    }
    /** R4-7：地面起飞按起飞弧线查到前方 16 格——四周 10 格有墙（封闭场地）不可行，20 格外才有墙可行；直飞逃生的可行性读同一处 */
    @Test void groundTakeoffChecksTheClimbArcSixteenBlocksAhead() {
        assertTrue(f.s.self.onGround);
        for (double wall : new double[]{10, 20}) {
            java.util.function.BiPredicate<Vec3, Vec3> walls = (a, b) -> b.horizontalLength() < wall;
            boolean open = wall > 16;
            assertEquals(open, AirEscape.flight((a, b) -> true).flightClear(walls).flightReady(f.ctx), "walls at " + wall);
            assertEquals(open, new DirectFlightEscape(f.tiers, (a, b) -> true).flightClear(walls).feasible(f.ctx), "direct flight, walls at " + wall);
        }
    }
    @Test void bothYawAndPitchMustTurnAwayBeforeRocketUse() {
        f.h.override("firework.mace", 0);
        airborne(); assertTrue(flight.beginFlight(f.ctx));
        f.s.self.yaw = 90; tick(0); assertFalse(click(3), "still turning onto the course");
        f.s.self.yaw = 180; f.s.self.pitch = 30; tick(1); assertFalse(click(3), "still pulling up");
        f.s.self.pitch = -10; tick(2); assertTrue(click(3));
    }
    @Test void requestAloneDoesNotPermitAppleAndNativeMealInterruptionIsNotCompletion() {
        airborne(); var hands = new Hands(f); assertTrue(flight.beginFlight(f.ctx));
        tick(0); assertTrue(click(3)); tick(1); assertFalse(click(3));
        assertNull(hands.select(flight.steering(f.s)));
        f.s.report.consumed = ItemIds.ROCKET; f.s.self.fireworkBoostLeft = 20; f.s.mace.rocketStock = 31;
        f.s.self.pos = new Vec3(0, 12, -10); f.s.self.eye = new Vec3(0, 13.62, -10);
        assertEquals(AirEscape.Out.RUNNING, tick(2));
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR) || i.has(Channel.MOUSE_R)));
        f.s.report.consumed = null;
        assertSame(hands.meal, hands.select(flight.steering(f.s)));
        assertEquals(AirEscape.Out.RUNNING, tick(3)); hands.hold(owner);
        var first = hands.meal.current();
        hands.using(true);
        assertEquals(AirEscape.Out.RUNNING, tick(4)); hands.hold(owner);
        hands.using(false);
        assertSame(hands.meal, hands.select(flight.steering(f.s)));
        assertEquals(AirEscape.Out.RUNNING, tick(9)); hands.hold(owner);
        assertNotSame(first, hands.meal.current(), "a broken use can restart without claiming a receipt");
        hands.using(true);
        assertEquals(AirEscape.Out.RUNNING, tick(10)); hands.hold(owner);
        hands.receipt(); f.s.hpLow = false;
        assertEquals(AirEscape.Out.DONE, tick(11));
    }

    @Test void unresolvedEarlierRocketIsInheritedWithoutAnotherClick() {
        airborne(); var pending = new FireworkRequest(); pending.submit(0, 32, 1, false);
        flight.firework(pending); f.s.tick = 1; assertTrue(flight.beginFlight(f.ctx)); tick(1);
        assertTrue(pending.pending()); assertFalse(click(3));
        tick(2); assertTrue(pending.pending()); assertFalse(click(3));
    }
    @Test void cursorTransactionBlocksHandsButNotTheFlightOwnersLookAndMove() {
        airborne(); assertTrue(flight.beginFlight(f.ctx)); f.s.inv.cursorEmpty = false;
        tick(0); assertFalse(click(3));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR)));
        assertTrue(f.out.stream().allMatch(i -> i.owner() == owner));
    }
    @Test void noFoodPhaseKeepsTheSameOwnerUntilActualDown() {
        airborne(); measure(); f.s.target().mainHandClass = "sword"; SkillRun run = skill.start(f.ctx);
        f.s.self.fireworkBoostLeft = 20; f.out.clear();
        assertEquals(Status.RUNNING, skill.tick(run, f.ctx, f.out::add)); assertFalse(skill.recovering(), "a rocket proof alone is not actual separation");
        f.s.self.pos = new Vec3(0, 12, -10); f.s.self.eye = new Vec3(0, 13.62, -10); f.s.tick = 1; measure();
        f.s.steeringOnly = skill.held(java.util.Set.of(Skill.Resource.HANDS), f.s).equals(MaceKit.STEERING);
        assertTrue(f.s.steeringOnly);
        assertEquals(Status.RUNNING, skill.tick(run, f.ctx, f.out::add)); assertTrue(skill.recovering(), "completed separation without food hands the airborne owner to safe recovery");
        assertTrue(f.out.stream().allMatch(i -> i.owner() == run));
        f.s.tick = 201; f.out.clear(); assertEquals(Status.RUNNING, skill.tick(run, f.ctx, f.out::add)); assertTrue(skill.recovering());
        f.s.tick = 601; f.out.clear(); assertEquals(Status.RUNNING, skill.tick(run, f.ctx, f.out::add));
        f.s.self.onGround = true; f.s.self.gliding = false; f.s.mace.wearingElytra = false;
        assertEquals(Status.SUCCESS, skill.tick(run, f.ctx, f.out::add), "completed escape without food releases only after actual down");
    }
    @Test void unresolvedPressureStillExhaustsTheOriginalAttemptBeforeSafeRelease() {
        airborne();var run=skill.start(f.ctx);f.s.self.fireworkBoostLeft=20;
        f.s.tick=1;assertEquals(Status.RUNNING,skill.tick(run,f.ctx,x->{}));assertFalse(skill.recovering());
        f.s.tick=201;f.out.clear();assertEquals(Status.RUNNING,skill.tick(run,f.ctx,f.out::add));assertTrue(skill.recovering());
        assertTrue(f.out.stream().allMatch(i->i.owner()==run));
        f.s.self.onGround=true;f.s.self.gliding=false;f.s.mace.wearingElytra=false;
        assertEquals(Status.FAILURE,skill.tick(run,f.ctx,x->{}),"attempt exhaustion remains failure after actual down");
    }
    @Test void activeNormalFlightSwitchesToEscapeBeforeOldRouteOrDiveOutput() {
        var lift = new FollowLift(f.tiers, null).escape(AirEscape.flight((a, b) -> true).flightClear((a, b) -> true));
        var run = new SkillRun(lift, null, Band.COMMAND, 0, 0, Situation.IDLE);
        f.s.situation = Situation.IDLE; f.s.need = Need.IDLE; f.s.hpLow = false; f.s.targets.clear(); f.s.mace.wearingElytra = true;
        f.s.lift.wanted = true; f.s.lift.goal = f.s.lift.leader = new Vec3(70, 0, 0);
        f.s.lift.route = java.util.List.of(new Vec3(12, 6, 0), new Vec3(54, 6, 0), f.s.lift.goal);
        lift.tick(run, f.ctx, x -> {}); airborne(); f.s.tick = 1; lift.tick(run, f.ctx, x -> {});
        var enemy = new Snapshot.EnemyView(); enemy.visible = true; enemy.pos = new Vec3(0, 0, 2); enemy.eye = new Vec3(0, 1.62, 2); f.s.targets.add(enemy);
        f.s.situation = Situation.ESCAPE; f.s.need = Need.AVOID; f.s.hpLow = true; f.s.inv.slots.put(ItemIds.HEAL, 4); f.s.self.fireworkBoostLeft = 20;
        f.s.tick = 2; f.out.clear(); lift.tick(run, f.ctx, f.out::add);
        assertTrue(lift.active()); assertTrue(lift.escaping()); assertTrue(f.out.stream().allMatch(i -> i.owner() == run));
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_L) == Button.CLICK));
    }
    @Test void maceAirSwitchesTheExistingOwnerBeforeOldAttackOutput() {
        airborne(); var air = new MaceAir(f.tiers).flightClear((a, b) -> true); var run = air.beginFromGlide(skill, f.ctx);
        f.s.self.fireworkBoostLeft = 20; f.s.inv.slots.put(ItemIds.HEAL, 4); f.out.clear();
        assertEquals(Status.RUNNING, air.tick(run, f.ctx, f.out::add)); assertTrue(air.phase().startsWith("escape."));
        assertTrue(f.out.stream().allMatch(i -> i.owner() == run));
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_L) == Button.CLICK));
    }

    @Test void emergencyRocketReleasesFoodAndWaitsForActualStopBeforeChangingHands() {
        airborne(); f.s.inv.slots.put(ItemIds.HEAL, 4); assertTrue(flight.beginFlight(f.ctx));
        f.s.target().mainHandClass = "sword"; f.s.target().facingDot = 1;
        f.s.self.fireworkBoostLeft = 20; f.s.self.pos = new Vec3(0, 12, -10); tick(0);
        f.s.self.activeConsumable = f.s.self.usingItem = true; f.s.self.activeItem = ItemIds.GOLDEN_APPLE;
        f.s.self.fireworkBoostLeft = 0; f.s.targets.getFirst().pos = new Vec3(0, 12, -9);
        tick(8); assertTrue(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.RELEASE)); assertFalse(click(3));
        f.s.self.usingItem = f.s.self.activeConsumable = false; f.s.self.activeItem = null;
        tick(9); assertTrue(click(3)); assertFalse(click(4));
    }

    @Test void consecutiveNativeTicksStillRequireAnActualReleasedWingFrame() {
        f.s.mace.wearingElytra = true; assertTrue(flight.beginFlight(f.ctx)); tick(0); assertTrue(jump());
        f.s.self.onGround = false; tick(1); assertFalse(jump()); tick(2); assertTrue(jump());
        assertFalse(f.s.self.gliding);
    }
    @Test void genericEscapeOwnerContinuesBeforeThePhysicalMaceSplit() {
        var low = new SoldierPearlEscape(new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y())));
        var slot = new EscapeSlot(low).add(skill, () -> true);
        var mount = new SkillRun(slot, null, Band.ESCAPE, 0, 0, Situation.ESCAPE);
        // sword_092 D1：夹具没有回血手段，避险的拉开做法要近处有自己人才可行
        f.s.host.mateNear = true;
        f.s.primary = skill.id(); slot.tick(mount, f.ctx, x -> {}); assertTrue(slot.busy());
        f.s.tick = 4; f.s.mace.wearingElytra = true; f.out.clear(); slot.tick(mount, f.ctx, f.out::add);
        assertTrue(slot.busy()); assertEquals(1, slot.picks().get(skill.id()));
        assertTrue(f.out.stream().anyMatch(i -> Boolean.TRUE.equals(i.get(Channel.JUMP))));
    }
    @Test void unavailableNewCandidateLeavesTheOldRandomStreamUntouched() {
        f.s.mace.elytraUsable = false;
        var low = new SoldierPearlEscape(new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y())));
        var slot = new EscapeSlot(low).add(skill, () -> true);
        var mount = new SkillRun(slot, null, Band.ESCAPE, 0, 0, Situation.ESCAPE);
        f.s.primary = skill.id(); long before = Rng.DRAWS[0]; slot.tick(mount, f.ctx, x -> {});
        assertEquals(before, Rng.DRAWS[0]); assertFalse(slot.busy());
    }

    @Test void oldBoostDoesNotSettleAnInheritedPendingRequestOrPermitFood() {
        airborne(); var pending = new FireworkRequest(); pending.submit(0, 32, 1, true);
        f.s.self.fireworkBoostLeft = 20; f.s.inv.slots.put(ItemIds.HEAL, 4);
        flight.firework(pending); f.s.tick = 1; assertTrue(flight.beginFlight(f.ctx));
        f.s.self.pos = new Vec3(0, 12, -10); tick(1);
        assertTrue(pending.pending()); assertFalse(click(3)); assertFalse(click(4));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
    }
    @Test void anotherUseMustActuallyStopBeforeTheHandIsAvailable() {
        airborne(); var hands = new Hands(f); assertTrue(flight.beginFlight(f.ctx));
        f.s.self.pos = new Vec3(0, 12, -10); f.s.self.fireworkBoostLeft = 20;
        f.s.self.usingItem = true; f.s.self.activeItem = "minecraft:bow";
        tick(1); assertNull(hands.select(flight.steering(f.s)));
        assertTrue(f.out.stream().noneMatch(i -> i.has(Channel.HOTBAR) || i.has(Channel.MOUSE_R)));
        tick(2); assertNull(hands.select(flight.steering(f.s)));
        f.s.self.usingItem = false; f.s.self.activeItem = null;
        assertSame(hands.meal, hands.select(flight.steering(f.s)));
        tick(3); hands.hold(owner);
    }
    @Test void bodyCorridorIsIndependentOfPearlLosAndRecheckedBeforeRocket() {
        assertTrue(AirEscape.flight((a,b) -> false).flightClear((a,b) -> true).flightReady(f.ctx));
        assertFalse(AirEscape.flight((a,b) -> true).flightClear((a,b) -> false).flightReady(f.ctx));
        airborne(); boolean[] safe = {true}; flight.flightClear((a,b) -> safe[0]); assertTrue(flight.beginFlight(f.ctx));
        safe[0] = false; assertEquals(AirEscape.Out.FAILED, tick(1)); assertFalse(click(3));
    }
    @Test void zeroFlightPreferencesDisableAllThreePreviewEntrances() {
        airborne(); var air = new MaceAir(f.tiers).flightClear((a,b) -> true); air.beginFromGlide(skill, f.ctx);
        var lift = new FollowLift(f.tiers, null).escape(AirEscape.flight((a,b) -> true).flightClear((a,b) -> true));
        f.s.situation = Situation.IDLE; f.s.need = Need.IDLE; f.s.hpLow = false; f.s.targets.clear(); f.s.self.onGround = true;
        f.s.lift.wanted = true; f.s.lift.goal = f.s.lift.leader = new Vec3(80,0,0);
        lift.tick(owner, f.ctx, x -> {}); airborne(); f.s.situation = Situation.ESCAPE; f.s.need = Need.AVOID;
        for (String key : new String[]{"airEscape.glide", "airEat.glide"}) {
            f.h.override("airEscape.glide",1); f.h.override("airEat.glide",1); f.h.override(key,0);
            assertFalse(skill.ready(f.ctx)); assertFalse(air.willEscape(f.s,f.h)); assertFalse(lift.willEscape(f.s,f.h));
        }
    }
    @Test void revokedEscapeStopsPoweredHandsImmediatelyAndKeepsAirborneOwner() {
        var lift = new FollowLift(f.tiers, null).escape(AirEscape.flight((a,b) -> true).flightClear((a,b) -> true));
        f.s.situation = Situation.IDLE; f.s.need = Need.IDLE; f.s.hpLow = false; f.s.targets.clear(); f.s.mace.wearingElytra = true;
        f.s.lift.wanted = true; f.s.lift.goal = f.s.lift.leader = new Vec3(80,0,0);
        lift.tick(owner, f.ctx, x -> {}); airborne(); f.s.situation = Situation.ESCAPE; f.s.need = Need.AVOID;
        f.s.tick=1; lift.tick(owner, f.ctx, x -> {}); assertTrue(lift.escaping()); lift.revoke();
        f.s.tick=2; f.out.clear(); lift.tick(owner, f.ctx, f.out::add);
        assertTrue(lift.active()); assertFalse(lift.escaping()); assertTrue(lift.revoked());
        assertFalse(f.out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
        assertTrue(f.out.stream().anyMatch(i -> i.has(Channel.LOOK)));
        f.s.tick=500; f.out.clear(); lift.tick(owner, f.ctx, f.out::add); assertTrue(lift.active());
    }
    @Test void orderedReflexThenAirMacroPreviewsEscapeBeforeChestSwapArbitration() {
        airborne(); f.s.mace.mace=0; f.h.override("tier.maceSmash",3);
        f.s.self.pos=new Vec3(0,7,0); f.s.self.eye=new Vec3(0,8.62,0); f.s.self.vel=new Vec3(0,-1,0);
        f.s.target().inReach=f.s.target().crosshair=false;
        var air=new MaceAir(f.tiers).flightClear((a,b)->true); var run=air.beginFromGlide(skill,f.ctx);
        var control=new AirSmash(q->0,()->false,()->false).glideSwap(q->AirSmash.GLIDE_ANY);
        var reflex=new AirSmash(q->0,()->false,()->air.willEscape(f.s,f.h)).glideSwap(q->AirSmash.GLIDE_ANY);
        var reflectRun=new SkillRun(reflex,null,Band.STRIKE,0,0,Situation.ESCAPE);
        f.out.clear();control.tick(reflectRun,f.ctx,f.out::add);
        assertTrue(f.out.stream().anyMatch(i->i.get(Channel.MOUSE_R)==Button.CLICK),"fixture must really predict the old chest swap");
        f.out.clear();reflex.tick(reflectRun,f.ctx,f.out::add);air.tick(run,f.ctx,f.out::add);
        var arbiter=new Arbiter();arbiter.resolve(f.s.tick,f.out,java.util.List.of(reflectRun,run),false);
        assertFalse(arbiter.granted().stream().anyMatch(i->i.owner()==reflectRun&&i.get(Channel.MOUSE_R)==Button.CLICK));
        assertTrue(arbiter.granted().stream().anyMatch(i->i.owner()==run&&i.has(Channel.LOOK)));
        assertTrue(arbiter.granted().stream().anyMatch(i->i.owner()==run&&i.has(Channel.MOVE_PLANAR)));
    }
    /**
     * x1carrier 复验（11-06）：直飞逃生逃完交给 DIRECT 续飞后，需要换走、人已落地（续做 NONE）→ EscapeSlot 放下这个做法时连同它的续飞一起放
     * （DirectFlightEscape.forceEnd 同一释放路径）；改前只丢 run，续飞成了没人 tick 的孤儿，载体一直不落
     */
    @Test void abortingAnUnchosenDirectFlightReleasesItsContinuation() {
        var cont = new FlightContinuation(new MaceAir(f.tiers), new FollowLift(f.tiers, null), q -> new FlightContinuation.Plan(java.util.List.of(), null));
        skill.continuation(cont);
        var slot = new EscapeSlot(null).add(skill, () -> true);
        var mount = new SkillRun(slot, Purpose.ESCAPE, Band.ESCAPE, 0, 0, Situation.ESCAPE);
        airborne(); f.s.primary = skill.id(); f.s.self.hp = 8;
        f.s.inv.slots.put(ItemIds.HEAL, 4);
        java.util.function.LongConsumer at = now -> { measure(); f.s.tick = now; f.out.clear(); slot.tick(mount, f.ctx, f.out::add); };
        // 同 requestAloneDoesNotPermitAppleAndNativeMealInterruptionIsNotCompletion 的节拍：放烟花 → 推进确认 → 开吃 → 吃完 DONE
        at.accept(0); assertTrue(slot.busy(), "the chosen direct flight started");
        at.accept(1);
        f.s.report.consumed = ItemIds.ROCKET; f.s.self.fireworkBoostLeft = 20; f.s.mace.rocketStock = 31;
        f.s.self.pos = new Vec3(0, 12, -10); f.s.self.eye = new Vec3(0, 13.62, -10);
        at.accept(2);
        f.s.report.consumed = null;
        f.s.steeringOnly = slot.held(java.util.Set.of(Skill.Resource.HANDS), f.s).equals(MaceKit.STEERING);
        assertTrue(f.s.steeringOnly);
        at.accept(3);
        assertTrue(cont.active() && cont.from(FlightContinuation.Source.DIRECT), "fixture: the escape handed over to its DIRECT continuation");
        // 需要换走（主技能不再是它）、人落地：续做 NONE → 放下
        f.s.primary = null; f.s.self.onGround = true; f.s.self.gliding = false;
        at.accept(11);
        assertFalse(slot.busy(), "the unchosen technique was dropped");
        assertFalse(cont.active(), "and its DIRECT continuation went with it, no orphan carrier");
    }
}
