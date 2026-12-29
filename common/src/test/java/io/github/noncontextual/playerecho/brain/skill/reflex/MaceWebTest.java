package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan;
import io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.style.Opening;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaceWebTest {
    @Test void aLateNetIsRiskyAndAWideOneCatchesMoreOfHisDrift() {
        assertEquals(1, MaceWeb.caught(1, 0));
        assertTrue(MaceWeb.caught(5, 3) > MaceWeb.caught(1, 3));
        assertTrue(MaceWeb.late(0) > MaceWeb.late(4));
        assertEquals(0, MaceWeb.late(20));
    }

    private static Snapshot.EnemyView diver(Snapshot s) {
        var foe = new Snapshot.EnemyView();
        foe.id = 42;
        foe.visible = true;
        foe.mainHandClass = "mace";
        foe.facingDot = 1;
        foe.pos = new Vec3(0.5, 20, 0.5);
        foe.dist = 20;
        s.targets.add(foe);
        return foe;
    }

    @Test void aNetUnderHisLandingIsWorthTheTimeItHoldsHim() {
        Snapshot s = MaceDefenceTest.self(20, 12, 0);
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        s.inv.bestMeleeCd = 12.5f;
        var foe = diver(s);
        Vec3 feet = new Vec3(0.5, 0, 0.5), near = new Vec3(4.5, 0, 0.5);
        double held = Opening.afterLanding(s, foe, feet, near, 10, 1, null);
        assertTrue(held > 0, () -> "held " + held);
        assertTrue(held > Opening.afterLanding(s, foe, feet, near, 40, 1, null));
        foe.webMain = WebWindow.Tool.WATER;
        foe.webTiming = new WebWindow.Timing(3, 5, 5, 10, 32);
        assertTrue(held > Opening.afterLanding(s, foe, feet, near, 10, 1, null));
        assertEquals(20, foe.dist);
        assertEquals(20, foe.pos.y());
    }

    @Test void netAndPearlDoNotNeedACart() {
        var h = MaceDefenceTest.soldier(80);
        var route = route(h, new Floor());
        Snapshot s = MaceDefenceTest.self(20, 12, 0);
        int slot = 0;
        for (String item : List.of(ItemIds.COBWEB, ItemIds.PEARL)) {
            s.inv.slots.put(item, slot);
            s.inv.hotbarItems[slot++] = item;
            s.inv.counts.put(item, 2);
        }
        diver(s);
        var seen = new Snapshot.ThreatView();
        seen.id = 42;
        seen.visible = true;
        seen.pos = new Vec3(0.5, 20, 0.5);
        seen.vel = Vec3.ZERO;
        var c = new SkillContext(s, null, null, h, null, Rng.seeded(80));
        var hurt = new java.util.HashMap<String, Double>();
        route.offer(new MaceDefence.Eval(null, seen, DiveForecast.Forecast.NONE, 19), c, 19, 0, 1, angle -> 3, hurt);
        assertEquals(java.util.Set.of("web"), hurt.keySet());
        double alone = hurt.get("web");
        s.targets.clear();
        route.offer(new MaceDefence.Eval(null, seen, DiveForecast.Forecast.NONE, 19), c, 19, 0, 1, angle -> 3, hurt);
        assertTrue(alone < hurt.get("web"));
    }

    @Test void oneTransactionReservesDistinctSlotsAndKeepsReadyItems() {
        Snapshot s = new Snapshot();
        s.inv.packSlots.put(ItemIds.TNT_CART, 10);
        s.inv.packSlots.put(ItemIds.FLINT, 11);
        assertNull(Fetch.bundle(s, null, ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT));
        s.inv.packSlots.put(ItemIds.RAIL, 9);
        var all = Fetch.bundle(s, null, ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT);
        assertEquals(List.of(9, 10, 11), all.clicks().stream().map(InvOp::slot).toList());
        assertEquals(3, all.clicks().stream().map(InvOp::argument).distinct().count());
        int ready = all.clicks().getFirst().argument();
        s.inv.slots.put(ItemIds.RAIL, ready);
        var two = Fetch.bundle(s, null, ItemIds.RAIL, ItemIds.TNT_CART, ItemIds.FLINT);
        assertEquals(2, two.clicks().size());
        assertTrue(two.clicks().stream().noneMatch(op -> op.argument() == ready));
    }

    static class Floor implements BlockGrid, PearlPlan.Terrain {
        int built;
        public int cell(int x, int y, int z) { return y < 0 ? Cell.SOLID : Cell.OPEN; }
        public int breakTicks(int x, int y, int z) { return NO_BREAK; }
        public boolean hasBlocks() { return false; }
        public Vec3 face(int x, int y, int z, Vec3 eye) { return y <= built ? new Vec3(x + .5, y, z + .5) : null; }
        public boolean placesNow(int x, int y, int z) { return y == built; }
        public boolean standable(Vec3 feet) { return feet.y() >= 0 && feet.y() < 1; }
        public PearlPlan.Hit raycast(Vec3 a, Vec3 b) {
            if (b.y() > 0 || a.y() <= 0) return null;
            return new PearlPlan.Hit(a.add(b.sub(a).scale(a.y() / (a.y() - b.y()))), new Vec3(0, 1, 0));
        }
    }

    @Test void visibleVerticalDiveStartsSelfNetAndFinishesAfterLossOfSight() {
        verticalDive(0);
    }

    @Test void existingFootWebNeedsOnlyOneMoreWeb() {
        verticalDive(1);
    }

    private void verticalDive(int existing) {
        var h = MaceDefenceTest.soldier(79);
        h.override("tier.maceDefence", 3);
        var md = MaceDefenceTest.skill(h, new Dist.Fixed(1), new MaceDefenceTest.Out());
        var floor = new Floor();
        md.web(route(h, floor));
        Snapshot s = MaceDefenceTest.self(0, 0, 0);
        s.idle.spots = (x, y, z) -> false; // nowhere to run and nothing to block with
        s.inv.offhand = null;
        s.inv.arrows = 12;
        int slot = 0;
        for (String item : List.of(ItemIds.COBWEB, ItemIds.PEARL, ItemIds.FLAME_BOW, ItemIds.RAIL, ItemIds.FLINT, ItemIds.TNT_CART)) {
            s.inv.slots.put(item, slot);
            s.inv.hotbarItems[slot++] = item;
            s.inv.counts.put(item, 2);
        }
        floor.built = existing;
        s.web.trapped = s.web.feetWeb = existing > 0;
        s.inv.counts.put(ItemIds.COBWEB, 2 - existing);
        var c = new SkillContext(s, null, null, h, null, Rng.seeded(79));
        var run = md.start(c);
        Snapshot.ThreatView diver = new Snapshot.ThreatView();
        diver.id = 42;
        diver.mainHandClass = "mace";
        diver.visible = true;
        diver.pos = new Vec3(0, 20, 0);
        diver.vel = Vec3.ZERO;
        s.threats.add(diver);
        for (int i = 0; i < 16; i++) {
            s.tick = diver.frame = i;
            var intents = new ArrayList<Intent>();
            md.tick(run, c, intents::add);
            for (var it : intents) {
                if (it.get(Channel.HOTBAR) instanceof String item) s.inv.selected = s.inv.slotOf(item);
                if (it.get(Channel.LOOK) instanceof Aim aim) {
                    Vec3 to = aim.at().sub(s.self.eye);
                    s.self.yaw = (float) Ballistics.yawTo(to.x(), to.z());
                    s.self.pitch = (float) Ballistics.pitchTo(to.x(), to.y(), to.z());
                }
                if (it.get(Channel.MOUSE_R) != Button.CLICK) continue;
                if (s.inv.selected == 0) {
                    floor.built++;
                    s.inv.counts.put(ItemIds.COBWEB, 2 - floor.built);
                    s.web.trapped = s.web.feetWeb = true;
                    s.web.headWeb = floor.built == 2;
                    if (floor.built == 2) s.threats.clear();
                } else {
                    assertEquals(2, floor.built);
                    assertEquals(1, s.inv.selected);
                    s.inv.counts.put(ItemIds.PEARL, 1);
                    s.self.pos = new Vec3(4, 0, 0);
                    s.web.trapped = s.web.feetWeb = s.web.headWeb = false;
                }
            }
        }
        assertEquals(1, md.web().selfNets());
        assertEquals(1, md.web().counters());
        assertFalse(md.active());
    }

    @Test void rangeRailAndDiveLine() {
        Vec3 enemy = Vec3.ZERO, forward = new Vec3(1, 0, 0), side = new Vec3(0, 0, 4.5);
        for (double d : new double[]{2.99, 7.51}) assertFalse(MaceWeb.clear(new Vec3(0, 0, d), enemy, forward, 7.5, true));
        for (double d : new double[]{3, 7.5}) assertTrue(MaceWeb.clear(new Vec3(0, 0, d), enemy, forward, 7.5, true));
        assertFalse(MaceWeb.clear(side, enemy, forward, 7.5, false));
        assertFalse(MaceWeb.clear(forward.scale(4), enemy, forward, 7.5, true));
    }

    private static MaceWeb route(io.github.noncontextual.playerecho.brain.data.ResolvedProfile h, Floor floor) {
        var reg = ContentRegistry.get();
        var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), new TntCart.Port() {
            public boolean railFrom(Vec3 feet, Vec3 enemy, boolean crossbow) { return !crossbow; }
            public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double power) { return null; }
            public boolean admit(long tick) { return true; }
            public TntCart.Click place(TntCart.Plan plan, TntCart.Stage stage, boolean observe) { return null; }
            public boolean preshot(TntCart.Plan plan, double speed) { return true; }
            public Vec3 shot(TntCart.Plan plan, boolean crossbow, double speed) { return null; }
            public boolean safe(TntCart.Plan plan, double power) { return true; }
            public void event(String message) {}
        });
        PlaceProbe probe = new PlaceProbe() {
            public int cell(int x, int y, int z) { return y < floor.built ? WEB : EMPTY; }
            public Vec3 face(int x, int y, int z, Vec3 eye) { return floor.face(x, y, z, eye); }
            public boolean placesNow(int x, int y, int z) { return floor.placesNow(x, y, z); }
            public boolean placeAllowed() { return true; }
        };
        return new MaceWeb(probe, () -> floor, floor, cart, WebEscape.Params.of(reg.skill("webEscape").json), h, reg.skill("maceDefence").json);
    }

    @Test void skippedWebExpiresWithoutAnExecutionTickAndCanBeInterruptedAgain() {
        var h = MaceDefenceTest.soldier(79);
        var md = MaceDefenceTest.skill(h, new Dist.Fixed(1), new MaceDefenceTest.Out());
        md.web(route(h, new Floor()));
        Snapshot s = MaceDefenceTest.self(0, 0, 0);
        var c = new SkillContext(s, null, null, h, null, Rng.seeded(79));
        md.web().start(c, false, 3);
        assertTrue(md.web().busy());
        s.tick += 4;
        md.observe(s, h, c.rng);
        assertFalse(md.web().busy());
        md.web().start(c, false, 3);
        md.forceEnd(s);
        assertFalse(md.web().busy());
        assertNull(md.moveItem(c));
    }

    @Test void landingNetRequiresLateralTravelAndPlacementWithoutAPriorHit() {
        var h = MaceDefenceTest.soldier(80);
        var floor = new Floor();
        var route = route(h, floor);
        Snapshot s = MaceDefenceTest.self(0, 0, 0);
        s.inv.slots.put(ItemIds.COBWEB, 0);
        s.inv.hotbarItems[0] = ItemIds.COBWEB;
        s.inv.counts.put(ItemIds.COBWEB, 1);
        var c = new SkillContext(s, null, null, h, null, Rng.seeded(80));
        var run = MaceDefenceTest.skill(h, new Dist.Fixed(1), new MaceDefenceTest.Out()).start(c);
        var diver = new Snapshot.ThreatView();
        diver.visible = true;
        diver.pos = new Vec3(6, 20, 0);
        diver.vel = new Vec3(-0.6, -0.1, 0);
        var e = new MaceDefence.Eval(null, diver, DiveForecast.Forecast.NONE, 19);
        var hurt = new java.util.HashMap<String, Double>();
        route.offer(e, c, 19, 0, 1, angle -> 3, hurt);
        assertEquals(java.util.Set.of("landingWeb"), hurt.keySet());
        assertTrue(hurt.get("landingWeb") > 0);
        route.start(c, false, 19);
        var intents = new ArrayList<Intent>();
        route.tick(run, c, intents::add);
        assertEquals(Button.RELEASE, intents.getLast().get(Channel.MOUSE_R));
        assertEquals(0, route.landingNets());
        // 从格边出发，已横移一格却仍可能擦到预报格，需再让开。
        s.self.pos = new Vec3(0, 0, 1);
        s.self.eye = new Vec3(0, 1.62, 1);
        s.tick += 4;
        intents.clear();
        route.tick(run, c, intents::add);
        assertEquals(Button.RELEASE, intents.getLast().get(Channel.MOUSE_R));
        s.self.pos = new Vec3(0, 0, 1.5);
        s.self.eye = new Vec3(0, 1.62, 1.5);
        s.tick += 2;
        intents.clear();
        route.tick(run, c, intents::add);
        assertEquals(Button.CLICK, intents.getLast().get(Channel.MOUSE_R));
        floor.built++;
        s.inv.counts.put(ItemIds.COBWEB, 0);
        s.tick++;
        route.tick(run, c, intents::add);
        assertEquals(1, route.landingNets());
        assertFalse(route.busy());
    }
}
