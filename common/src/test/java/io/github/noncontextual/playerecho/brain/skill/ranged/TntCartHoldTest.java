package io.github.noncontextual.playerecho.brain.skill.ranged;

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
        public TntCart.Plan plan(Snapshot s, boolean crossbow, double distance, double protectedRadius) { return plan; }
        public boolean admit(long tick) { return true; }
        public TntCart.Click place(TntCart.Plan p, TntCart.Stage stage, boolean observeCart) { return new TntCart.Click(p.cartAim(), true, false); }
        public Vec3 shot(TntCart.Plan p, boolean crossbow) { return null; }
        public boolean safe(TntCart.Plan p, double protectedRadius) { return safe; }
        public boolean canLoad(int slot) { return true; }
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
        for (int i = 0; i < 3; i++, s.tick++) assertEquals(Status.RUNNING, cart.tick(r, c, sink), "敌人被挡 blindGrace 内不算丢失");
        assertTrue(out.isEmpty());
        foe.visible = true;
        assertEquals(Status.RUNNING, cart.tick(r, c, sink));
        assertTrue(events.contains("click CART"), "队友走开后照常落车：" + events);
        assertTrue(events.stream().noneMatch(e -> e.startsWith("abort")), events.toString());

        // CARTLOCK1212：锁住的出车链不因看不见目标放弃；CARTFALLBACK1212：只有数据定的兜底收得掉
        foe.visible = false;
        set(cart, "deadline", s.tick + 200);
        for (int i = 0; i < 200; i++) { s.tick++; cart.tick(r, c, sink); }
        assertTrue(events.stream().noneMatch(e -> e.startsWith("lost setup") || e.startsWith("fallback")), "看不见目标不放弃：" + events);
        s.tick += 2;
        assertEquals(Status.FAILURE, cart.tick(r, c, sink));
        assertTrue(events.stream().anyMatch(e -> e.startsWith("fallback")), "过了兜底收：" + events);
    }

    @Test
    void directedShotsWaitForOriginalSightAndNeverFollowReplacement() throws Exception {
        TierTable tiers = t -> ContentRegistry.get().skill("tntCart").tier(String.valueOf(t));
        for (var stage : List.of(TntCart.Stage.PRESHOT, TntCart.Stage.SHOOT)) {
            var cart = new TntCart(tiers, port);
            Snapshot s = new Snapshot();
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
}
