package io.github.noncontextual.playerecho.brain.skill.ranged;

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

import io.github.noncontextual.playerecho.brain.core.TrialGround;
import io.github.noncontextual.playerecho.brain.skill.style.Footing;

import static org.junit.jupiter.api.Assertions.*;

/** Cart PvP 台阶挡爆（CARTSTEP1212）：弩人低车高、弓人高车低，中间那块挡脚；弩车不后撤 */
class TntCartStepShieldTest {
    private final List<String> events = new ArrayList<>();
    private boolean step;

    private final TntCart.Port port = new TntCart.Port() {
        public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double protectedRadius) { return null; }
        public boolean admit(long tick) { return true; }
        public TntCart.Click place(TntCart.Plan p, TntCart.Stage stage, boolean observeCart) { return null; }
        public boolean preshot(TntCart.Plan p, double speed) { return true; }
        public Vec3 shot(TntCart.Plan p, boolean crossbow, double speed) { return null; }
        public boolean safe(TntCart.Plan p, double protectedRadius) { return true; }
        public boolean shieldStep(Snapshot s, boolean crossbow) { return step; }
        public void event(String message) { events.add(message); }
    };

    private static final TierTable TIERS;
    static {
        try {
            var reg = ContentRegistry.load(ContentRegistry.classpath());
            TIERS = t -> reg.skill("tntCart").tier(String.valueOf(t));
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static void set(Object o, String field, Object value) throws Exception {
        var f = TntCart.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, value);
    }

    private static Snapshot snap(Snapshot.EnemyView foe) {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.self.armor = 20;
        s.self.toughness = 12;
        s.blast.epf = 16;
        s.inv.slots.put(ItemIds.FLAME_BOW, 4);
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.arrows = 16;
        s.inv.selected = 4;
        s.targets.add(foe);
        return s;
    }

    private static Snapshot.EnemyView foe(double x, Vec3 vel) {
        Snapshot.EnemyView foe = new Snapshot.EnemyView();
        foe.id = 7;
        foe.visible = true;
        foe.pos = new Vec3(x, 0, 0);
        foe.dist = x;
        foe.estVel = vel;
        return foe;
    }

    private static SkillContext ctx(Snapshot s) {
        HabitView h = new HabitView() {
            @Override public double num(String path, double fallback) { return Map.of("tier.aim", 3.0).getOrDefault(path, fallback); }
            @Override public String str(String path, String fallback) { return fallback; }
        };
        return new SkillContext(s, null, null, h, null, null, 0, null);
    }

    @Test
    void stepCellsSitOneAboveFeetTowardEnemyWithinKillRadius() {
        Vec3 self = new Vec3(0.5, 64, 0.5), enemy = new Vec3(4.5, 64, 0.5);
        var cells = TntCart.stepCells(self, enemy, true);
        assertFalse(cells.isEmpty());
        double prev = -1;
        for (int[] c : cells) {
            Vec3 top = new Vec3(c[0] + 0.5, c[1], c[2] + 0.5);
            assertEquals(65, c[1], "铁轨格 = 脚面 +1");
            double h = Vec3.horizontalDistance(top, self);
            assertTrue(h >= TntCart.STEP_NEAR && h <= TntCart.STEP_FAR, "水平 1.5–4.0 格: " + h);
            assertTrue(top.x() > self.x(), "朝敌一侧");
            double kill = top.sub(enemy).length();
            assertTrue(kill <= TntCart.STEP_KILL, "敌人在杀伤半径内: " + kill);
            assertTrue(kill >= prev, "离敌近的在前");
            prev = kill;
        }
        assertArrayEquals(new int[]{4, 65, 0}, cells.getFirst());
        assertTrue(TntCart.stepCells(self, new Vec3(12.5, 64, 0.5), true).isEmpty(), "敌人超出台阶杀伤半径没有候选");
        var bow = TntCart.stepCells(self, new Vec3(4.5, 63, 0.5), false);
        assertFalse(bow.isEmpty());
        for (int[] c : bow) assertEquals(63, c[1], "弓：铁轨格 = 脚面 −1（人站台上，车在台下）");
    }

    /** 铺了轨却总没炸起来：这一仗出车的分数跟着掉，隔久了再慢慢信回来 */
    @Test
    void setupsThatKeepFailingAreWorthLess() throws Exception {
        TntCart cart = new TntCart(TIERS, port);
        var s = snap(foe(6, new Vec3(0.3, 0, 0)));
        var c = ctx(s);
        double fresh = cart.value(c);
        var f = TntCart.class.getDeclaredField("went");
        f.setAccessible(true);
        var went = (io.github.noncontextual.playerecho.brain.core.Tally) f.get(cart);
        for (int i = 0; i < 4; i++) went.add(TntCart.ID, false, s.tick);
        double failed = cart.value(c);
        assertTrue(failed < fresh - 0.5, fresh + " -> " + failed);
        s.tick += 4000;
        assertEquals(fresh, cart.value(c), 0.1);
    }

    @Test
    void shieldedStepRaisesSuitability() {
        TntCart cart = new TntCart(TIERS, port);
        var c = ctx(snap(foe(6, new Vec3(0.3, 0, 0))));
        step = false;
        double open = cart.value(c);
        step = true;
        double shielded = cart.value(c);
        assertTrue(shielded > open, "有挡爆台阶优先出车: " + open + " -> " + shielded);

        var target = foe(7.5, new Vec3(-0.3, 0, 0));
        var state = snap(target);
        Vec3 rail = new Vec3(3.5, 0, 0);
        var plan = new TntCart.Plan(rail, rail, rail, null, state.self.pos);
        state.self.armor = 20;
        state.self.toughness = 12;
        state.blast.epf = 20;
        assertEquals(TntCart.Stage.CART, CartTiming.first(state, plan, 3, 5, 5, 2, 16, 16));
        target.webHead = true;
        assertFalse(Footing.forecast(state.self.pos, target, 14, Footing.Scene.NOW).trapped());
        assertEquals(TntCart.Stage.CART, CartTiming.first(state, plan, 3, 5, 5, 2, 16, 16));
        target.pos = new Vec3(7.5, 0, 0.5);
        assertTrue(Footing.forecast(state.self.pos, target, 14, Footing.Scene.NOW).trapped());
        assertEquals(TntCart.Stage.PRESHOT, CartTiming.first(state, plan, 3, 5, 5, 2, 16, 16));
        assertEquals(TntCart.Stage.CART, CartTiming.first(state, plan, 3, 5, 1, 2, 16, 16));
        state.self.armor = state.self.toughness = state.blast.epf = 0;
        assertNull(CartTiming.first(state, plan, 3, 5, 5, 2, 16, 16));

        var fleeing = snap(foe(3, new Vec3(0.3, 0, 0)));
        fleeing.self.armor = 20;
        fleeing.blast.epf = 20;
        double plain = CartTiming.opportunity(fleeing, Footing.Scene.NOW, 16, 4.2);
        double trapped = CartTiming.opportunity(fleeing, new Footing.Scene(TrialGround.EMPTY.web(4, 0, 0, 4), null, 0, 0), 16, 4.2);
        assertTrue(trapped > plain);
        assertEquals(plain, CartTiming.opportunity(fleeing, new Footing.Scene(TrialGround.EMPTY.web(4, 0, 0, 15), null, 0, 0), 16, 4.2));
    }

    @Test
    void backsOffOnlyWhenTheBlastWouldKill() throws Exception {
        var cart = new TntCart(TIERS, port);
        var s = snap(foe(4, Vec3.ZERO));
        Vec3 rail = new Vec3(2.5, 0, 0);
        set(cart, "plan", new TntCart.Plan(rail, rail, rail, null, s.self.pos));
        set(cart, "drawTicks", 5);
        s.self.armor = 20;
        s.self.toughness = 12;
        s.blast.epf = 16;
        assertEquals(0, cart.room(s));
        s.self.hp = 3;
        assertTrue(cart.room(s) > 2.5);
    }

    @Test
    void heldInAWebIsWorthMoreThanBriefly() {
        var cart = new TntCart(TIERS, port);
        var foe = foe(4, Vec3.ZERO);
        var c = ctx(snap(foe));
        double brief = cart.punish(c, foe.id, new Vec3(-4, 0, 0), foe.pos, 0, 2);
        double held = cart.punish(c, foe.id, new Vec3(-4, 0, 0), foe.pos, 0, 30);
        assertTrue(brief > 0 && held > brief, brief + " -> " + held);
        assertEquals(0, cart.punish(c, 99, Vec3.ZERO, foe.pos, 0, 30));
    }

    @Test
    void crossbowCartGoesStraightToShootWithoutRetreat() throws Exception {
        events.clear();
        TntCart cart = new TntCart(TIERS, new TntCart.Port() {
            public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double protectedRadius) { return null; }
            public boolean admit(long tick) { return true; }
            public TntCart.Click place(TntCart.Plan p, TntCart.Stage stage, boolean observeCart) { return new TntCart.Click(p.cartAim(), true, true); }
            public boolean preshot(TntCart.Plan p, double speed) { return true; }
            public Vec3 shot(TntCart.Plan p, boolean crossbow, double speed) { return null; }
            public boolean safe(TntCart.Plan p, double protectedRadius) { return true; }
            public void event(String message) { events.add(message); }
        });
        Snapshot s = snap(foe(4, Vec3.ZERO));
        s.primary = TntCart.ID;
        s.inv.slots.put(ItemIds.TNT_CART, 5);
        s.inv.counts.put(ItemIds.TNT_CART, 0);
        var c = ctx(s);
        var rail = new Vec3(1, 1, 0);
        set(cart, "phase", TntCart.Stage.CART);
        set(cart, "targetId", s.target().id);
        set(cart, "deadline", s.tick + 200);
        set(cart, "tuning", TIERS.at(3));
        set(cart, "crossbow", true);
        set(cart, "cartCount", 1);
        set(cart, "plan", new TntCart.Plan(rail, rail, rail, null, s.self.pos, true));
        set(cart, "busyAt", s.tick);
        SkillRun r = cart.start(c);
        cart.tick(r, c, i -> {});
        assertTrue(events.stream().anyMatch(e -> e.startsWith("step SHOOT")), "放完车直接射，不后撤：" + events);
    }
}
