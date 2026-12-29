package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** gate_network_1210 §11.4：架好以后队友短暂擦进爆炸圈、敌人被挡一两 tick，不当场流产 */
class TntCartHoldTest {
    private final List<String> events = new ArrayList<>();
    private boolean safe;
    private final TntCart.Plan plan = new TntCart.Plan(new Vec3(4, 0, 0), new Vec3(4, 0, 0), new Vec3(4, 0.1, 0), new Vec3(5, 0, 0), new Vec3(1, 0, 0));

    private final TntCart.Port port = new TntCart.Port() {
        public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double protectedRadius) { return plan; }
        public boolean admit(long tick) { return true; }
        public TntCart.Click place(TntCart.Plan p, TntCart.Stage stage, boolean observeCart) { return new TntCart.Click(p.cartAim(), true, false); }
        public boolean preshot(TntCart.Plan p, double speed) { events.add("check preshot"); return false; }
        public Vec3 shot(TntCart.Plan p, boolean crossbow, double speed) { return null; }
        public boolean safe(TntCart.Plan p, double protectedRadius) { return safe; }
        public void event(String message) { events.add(message); }
    };

    private static void set(Object o, String field, Object value) throws Exception {
        var f = TntCart.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, value);
    }

    @Test
    void allyBrushAndBriefOcclusionDuringCartStageHoldInsteadOfAbort() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        TntCart cart = new TntCart(tiers, port);
        Snapshot s = new Snapshot();
        s.primary = TntCart.ID;
        s.tick = 100;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.selected = 3;
        Snapshot.EnemyView foe = new Snapshot.EnemyView();
        foe.id = 7;
        foe.visible = true;
        foe.pos = new Vec3(6, 0, 0);
        foe.dist = 6;
        foe.estVel = Vec3.ZERO;
        s.targets.add(foe);
        HabitView h = new HabitView() {
            @Override public double num(String path, double fallback) { return Map.of("tier.aim", 3.0).getOrDefault(path, fallback); }
            @Override public String str(String path, String fallback) { return fallback; }
        };
        SkillContext c = new SkillContext(s, null, null, h, null, null, 0, null);
        set(cart, "phase", TntCart.Stage.CART);
        set(cart, "busyAt", s.tick);
        set(cart, "targetId", foe.id);
        set(cart, "deadline", s.tick + 200);
        set(cart, "tuning", tiers.at(3));
        set(cart, "plan", plan);
        set(cart, "gap", 1);
        SkillRun r = cart.start(c);
        List<Intent> out = new ArrayList<>();
        IntentSink sink = out::add;

        safe = false;
        for (int i = 0; i < 5; i++, s.tick++) assertEquals(Status.RUNNING, cart.tick(r, c, sink), "队友在爆炸圈里：等，不流产");
        assertTrue(events.stream().anyMatch(e -> e.startsWith("ally hold CART")), events.toString());
        assertTrue(events.stream().noneMatch(e -> e.startsWith("abort") || e.equals("click CART")), events.toString());

        foe.visible = false;
        safe = true;
        out.clear();
        for (int i = 0; i < 3; i++, s.tick++) assertEquals(Status.RUNNING, cart.tick(r, c, sink), "敌人被挡一两 tick 不算丢失");
        assertTrue(out.isEmpty());
        foe.visible = true;
        assertEquals(Status.RUNNING, cart.tick(r, c, sink));
        assertTrue(events.contains("click CART"), "队友走开后照常落车：" + events);
        assertTrue(events.stream().noneMatch(e -> e.startsWith("abort")), events.toString());

        // CARTIDLE1221：一直看不见就在 stageIdle 收，不等兜底
        foe.visible = false;
        set(cart, "deadline", s.tick + 200);
        long blind = s.tick;
        Status last = Status.RUNNING;
        while (last == Status.RUNNING && s.tick < blind + 60) { s.tick++; last = cart.tick(r, c, sink); }
        assertEquals(Status.FAILURE, last);
        assertTrue(s.tick - blind >= 14 && s.tick - blind <= 23, "看不见目标等了 " + (s.tick - blind));
        assertTrue(events.contains("abort CART"), events.toString());
    }

    @Test void failedIgnitionCheckNeverReleasesAndGivesUpAtFullDraw() throws Exception {
        TierTable tiers = t -> ContentRegistry.get().skill("tntCart").tier(String.valueOf(t));
        TntCart cart = new TntCart(tiers, port);
        Snapshot s = new Snapshot();
        s.primary = TntCart.ID;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.activeItem = ItemIds.BOW;
        s.self.usingItem = true;
        s.self.useTicks = 5;
        s.self.yaw = -90;
        s.self.pitch = (float) Ballistics.arrowPitch(4, 0.35 - 1.62 + Ballistics.ARROW_EYE_DROP, Ballistics.bowSpeed(6));
        s.inv.slots.put(ItemIds.FLAME_BOW, 1);
        s.inv.slots.put(ItemIds.TNT_CART, 2);
        s.inv.selected = 1;
        var foe = new Snapshot.EnemyView();
        foe.id = 7;
        foe.visible = true;
        foe.pos = plan.rail();
        s.targets.add(foe);
        set(cart, "phase", TntCart.Stage.PRESHOT);
        set(cart, "targetId", foe.id);
        set(cart, "deadline", s.tick + 20);
        set(cart, "tuning", tiers.at(3));
        set(cart, "plan", plan);
        set(cart, "drawTicks", 5);
        safe = true;
        var c = new SkillContext(s, null, null, null, null, null);
        var run = cart.start(c);
        assertEquals(Status.RUNNING, cart.tick(run, c, i -> assertFalse(i.toString().contains("MOUSE_R=RELEASE"), i.toString())));
        assertTrue(events.contains("check preshot"));
        s.tick++;
        s.self.useTicks = 20;
        s.self.pitch = (float) Ballistics.arrowPitch(4, 0.35 - 1.62 + Ballistics.ARROW_EYE_DROP, Ballistics.bowSpeed(21));
        assertEquals(Status.FAILURE, cart.tick(run, c, i -> fail("unsafe preshot " + i)));
    }

    @Test
    void directedShotsWaitForOriginalSightAndNeverFollowReplacement() throws Exception {
        TierTable tiers = t -> ContentRegistry.get().skill("tntCart").tier(String.valueOf(t));
        for (var stage : List.of(TntCart.Stage.PRESHOT, TntCart.Stage.SHOOT)) {
            var cart = new TntCart(tiers, port);
            Snapshot s = new Snapshot();
            s.primary = TntCart.ID;
            s.tick = 100;
            s.self.pos = new Vec3(-8, 0, 0);
            s.self.eye = new Vec3(-8, 1.62, 0);
            s.inv.selected = 1;
            s.inv.slots.put(ItemIds.FLAME_BOW, 1);
            s.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 1);
            s.inv.slots.put(ItemIds.TNT_CART, 2);
            s.self.yaw = -90;
            var foe = new Snapshot.EnemyView();
            foe.id = 7;
            foe.pos = plan.rail();
            foe.remembered = true;
            s.targets.add(foe);
            var c = new SkillContext(s, null, null, null, null, null);
            set(cart, "phase", stage);
            set(cart, "busyAt", s.tick);
            set(cart, "targetId", foe.id);
            set(cart, "deadline", s.tick + 20);
            set(cart, "tuning", tiers.at(3));
            set(cart, "crossbow", stage == TntCart.Stage.SHOOT);
            set(cart, "plan", plan);
            set(cart, "shot", new Vec3(4, 1.62, 0));
            set(cart, "inspectAt", s.tick + 5);
            set(cart, "drawTicks", 4);
            safe = true;
            var run = cart.start(c);
            assertEquals(Status.RUNNING, cart.tick(run, c, i -> fail("blind " + i)));
            foe.id++;
            foe.visible = true;
            s.tick++;
            assertEquals(Status.FAILURE, cart.tick(run, c, i -> fail("wrong target " + i)));
        }
    }

    /** 起跳、横移中射出的轻箭，抵掉继承的速度后仍落在车位上 */
    @Test
    void lightArrowAimCancelsTheShootersOwnMovement() {
        double speed = Ballistics.bowSpeed(6), dx = 3, dy = 0.35 - 1.52;
        for (Vec3 mv : List.of(Vec3.ZERO, new Vec3(0.1, 0.3, 0.1), new Vec3(-0.2, -0.3, 0))) {
            double[] aim = Ballistics.arrowAim(dx, dy, 0, -mv.x(), -mv.y(), -mv.z(), 0, speed);
            assertNotNull(aim, mv.toString());
            Vec3 v = Ballistics.direction(aim[0], aim[1]).scale(speed).add(mv), at = Vec3.ZERO;
            double miss = 9;
            for (int k = 0; k < 20; k++) {
                for (int j = 1; j <= 10; j++) miss = Math.min(miss, at.add(v.scale(j / 10.0)).sub(new Vec3(dx, dy, 0)).length());
                at = at.add(v);
                v = v.scale(Ballistics.ARROW_DRAG).add(new Vec3(0, -Ballistics.ARROW_GRAVITY, 0));
            }
            assertTrue(miss < 0.2, mv + " 偏 " + miss);
        }
    }
}
