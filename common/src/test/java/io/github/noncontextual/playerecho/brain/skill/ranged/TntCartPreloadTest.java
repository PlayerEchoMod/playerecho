package io.github.noncontextual.playerecho.brain.skill.ranged;

import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.style.AttackUtility;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** CARTLOAD1212：带打火石的出车兵，战斗中顺手把快捷栏的矿车弩装上（装好的弩出车优先于火矢弓）；装好就收、不进冷却 */
class TntCartPreloadTest {
    private final List<String> events = new ArrayList<>();
    private final TntCart.Port port = new TntCart.Port() {
        public TntCart.Plan plan(Snapshot s, boolean crossbow, java.util.function.ToDoubleFunction<Vec3> worth, double protectedRadius) {
            assertTrue(crossbow);
            return new TntCart.Plan(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, true);
        }
        public boolean admit(long tick) { events.add("admit"); return true; }
        public TntCart.Click place(TntCart.Plan p, TntCart.Stage stage, boolean observeCart) { return null; }
        public TntCart.Plan adopt(Snapshot s, int cartId) {
            Vec3 at = s.blast.dormant.getFirst().pos();
            return new TntCart.Plan(at, at, at, null, s.self.pos);
        }
        public boolean preshot(TntCart.Plan p, double speed) { return true; }
        public Vec3 shot(TntCart.Plan p, boolean crossbow, double speed) { return p.rail().add(new Vec3(0, 1.62, 0)); }
        public boolean safe(TntCart.Plan p, double protectedRadius) { return true; }
        public int chargeTicks(int slot) { return 10; }
        public void event(String message) { events.add(message); }
    };

    private static Snapshot scene(double dist) {
        Snapshot s = new Snapshot();
        s.tick = 100;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = false;
        s.self.hp = 20;
        s.self.armor = 20;
        s.self.toughness = 12;
        s.blast.epf = 16;
        s.self.attackProgress = 1;
        s.inv.slots.put(ItemIds.RAIL, 2);
        s.inv.slots.put(ItemIds.TNT_CART, 3);
        s.inv.slots.put(ItemIds.FLINT, 1);
        s.inv.slots.put(ItemIds.CROSSBOW, 0);
        s.inv.slots.put(ItemIds.CART_CROSSBOW, 0);
        s.inv.arrows = 16;
        s.inv.canLoadCartArrow = true;
        s.inv.heldDamage = s.inv.bestMeleeDmg = 8;
        s.inv.bestMeleeCd = 12.5f;
        Snapshot.EnemyView foe = new Snapshot.EnemyView();
        foe.id = 7;
        foe.visible = true;
        foe.armor = 20;
        foe.toughness = 12;
        foe.pos = new Vec3(dist, 0, 0);
        foe.eye = new Vec3(dist, 1.62, 0);
        foe.dist = dist;
        foe.reachDist = Math.max(0, dist - 0.3);
        foe.inReach = dist <= 3;
        foe.estVel = Vec3.ZERO;
        s.targets.add(foe);
        return s;
    }

    private static final HabitView H = new HabitView() {
        @Override public double num(String path, double fallback) { return Map.of("tier.aim", 3.0).getOrDefault(path, fallback); }
        @Override public String str(String path, String fallback) { return fallback; }
    };

    private static SkillContext ctx(Snapshot s) {
        return new SkillContext(s, null, null, H, null, null, 0, null);
    }

    @Test
    void loadsWhenTheCartWouldUseTheCrossbowAndNotWithAFlameBowOnTheHotbar() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        TntCart cart = new TntCart(tiers, port);
        Snapshot far = scene(6);
        assertTrue(cart.value(ctx(far)) > AttackUtility.ground(far), "空弩 + 打火石 + 箭、敌人 6 格：顺手装");
        far.inv.canLoadCartArrow = false;
        assertFalse(cart.ready(ctx(far)));
        assertFalse(cart.feasible(ctx(far)));
        Snapshot bow = scene(6);
        bow.inv.slots.put(ItemIds.FLAME_BOW, 5);
        assertTrue(cart.value(ctx(bow)) > AttackUtility.ground(bow), "火矢弓在快捷栏也装：装好的弩优先（CARTLOAD1212）");
        Snapshot loaded = scene(6);
        loaded.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 0);
        assertFalse(cart.feasible(ctx(loaded)), "已装好：不再装");
        Snapshot close = scene(2.5), gap = scene(12);
        double worth = 30;
        assertTrue(AttackUtility.loadAhead(gap, worth, 10, 10) > 0, "够不着：装填不耽误近战");
        assertTrue(AttackUtility.loadAhead(close, worth, 10, 10) < AttackUtility.loadAhead(gap, worth, 10, 10), "贴身：扣掉装填时打不出的近战");
        assertTrue(AttackUtility.loadAhead(gap, worth, 20, 20) > AttackUtility.loadAhead(gap, worth, 10, 10), "省得越久越值");
        assertTrue(AttackUtility.loadAhead(gap, 0, 10, 10) <= 0 && AttackUtility.loadAhead(gap, -3, 10, 10) <= -3, "不值得出车就不装");
        assertTrue(AttackUtility.loadAhead(close, worth, 25, 2) > AttackUtility.loadAhead(close, worth, 25, 25), "快装完了：剩下的那点时间才是代价");
    }

    @Test
    void outsideSetupRangeFetchesThenReleasesTheActualDrawBeforePlanning() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TntCart cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port)
                .approach(new io.github.noncontextual.playerecho.brain.skill.style.Approach(null));
        Snapshot s = scene(12);
        s.primary = cart.id();
        s.self.onGround = true;
        s.inv.slots.remove(ItemIds.CROSSBOW);
        s.inv.slots.remove(ItemIds.CART_CROSSBOW);
        s.inv.packSlots.put(ItemIds.CART_CROSSBOW, 20);
        var c = new SkillContext(s, null, null, H, null, Rng.seeded(1));
        var r = cart.start(c);
        List<Intent> out = new ArrayList<>();
        assertEquals(Status.RUNNING, cart.tick(r, c, out::add));
        assertEquals(ItemIds.CART_CROSSBOW, cart.moveItem(c));
        s.inv.packSlots.clear();
        s.inv.slots.put(ItemIds.CART_CROSSBOW, 4);
        for (int draw = 0; draw <= port.chargeTicks(4); draw++) {
            s.tick++;
            s.inv.selected = draw == 0 ? 1 : 4;
            s.self.usingItem = draw > 0;
            s.self.activeItem = draw > 0 ? ItemIds.CROSSBOW : null;
            s.self.useTicks = draw;
            assertNull(cart.moveItem(c));
            assertEquals(Status.RUNNING, cart.tick(r, c, out::add));
            assertEquals(new HotbarSlot(4), out.getLast().get(Channel.HOTBAR));
            assertEquals(draw < port.chargeTicks(4) ? Button.HOLD : Button.RELEASE, out.getLast().get(Channel.MOUSE_R));
        }
        s.tick++;
        s.self.usingItem = false;
        s.self.activeItem = null;
        s.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 4);
        assertEquals(Status.SUCCESS, cart.tick(r, c, out::add));
        assertTrue(cart.ready(c));
        s.tick++;
        assertEquals(Status.RUNNING, cart.tick(r, c, out::add));
        assertEquals(List.of("setup preload", "preloaded"), events);
        s.tick++;
        s.target().dist = 8;
        s.target().pos = new Vec3(8, 0, 0);
        assertEquals(Status.RUNNING, cart.tick(r, c, out::add));
        assertFalse(events.contains("admit"), "进入伏击轨范围前继续走近，不提前消耗择址额度");
        s.tick++;
        s.target().dist = 4;
        s.target().pos = new Vec3(4, 0, 0);
        s.inv.slots.put(ItemIds.FLAME_BOW, 5);
        s.inv.slots.remove(ItemIds.LOADED_CART_CROSSBOW);
        s.inv.slots.remove(ItemIds.CART_CROSSBOW);
        s.inv.packSlots.put(ItemIds.LOADED_CART_CROSSBOW, 20);
        assertEquals(Status.RUNNING, cart.tick(r, c, out::add));
        assertEquals(ItemIds.LOADED_CART_CROSSBOW, cart.moveItem(c));
        s.tick++;
        s.inv.packSlots.clear();
        s.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 4);
        cart.tick(r, c, out::add);
        assertTrue(events.contains("step RAIL"), events.toString());
    }

    @Test
    void finishedPreloadReturnsWithoutCooldown() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        TierTable tiers = t -> reg.skill("tntCart").tier(String.valueOf(t));
        TntCart cart = new TntCart(tiers, port);
        Snapshot s = scene(6);
        s.primary = cart.id();
        SkillContext c = ctx(s);
        for (var e : Map.of("phase", (Object) TntCart.Stage.LOAD, "tuning", tiers.at(3), "preload", true, "crossbow", true, "deadline", s.tick + 40).entrySet()) {
            var f = TntCart.class.getDeclaredField(e.getKey());
            f.setAccessible(true);
            f.set(cart, e.getValue());
        }
        SkillRun r = cart.start(c);
        List<Intent> out = new ArrayList<>();
        IntentSink sink = out::add;
        assertEquals(Status.RUNNING, cart.tick(r, c, sink));
        assertTrue(out.get(out.size() - 1).toString().contains("HOLD"), out.toString());
        s.targets.clear();
        s.tick++;
        assertEquals(Status.RUNNING, cart.tick(r, c, sink));
        assertFalse(out.getLast().has(Channel.LOOK));
        s.tick++;
        s.inv.slots.put(ItemIds.LOADED_CART_CROSSBOW, 0);
        assertEquals(Status.SUCCESS, cart.tick(r, c, sink));
        assertTrue(events.contains("preloaded"), events.toString());
        var next = TntCart.class.getDeclaredField("next");
        next.setAccessible(true);
        assertEquals(0L, next.get(cart), "装好就收，不进冷却");
    }

    @Test void unconfirmedPreloadExpiresEvenWithRepeatedPolls() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port);
        Snapshot s = scene(12);
        s.primary = cart.id();
        s.self.onGround = true;
        var c = new SkillContext(s, null, null, H, null, Rng.seeded(1));
        var run = cart.start(c);
        for (; s.tick < 140; s.tick++) assertEquals(Status.RUNNING, cart.tick(run, c, i -> {}));
        assertTrue(events.contains("setup preload"));
        assertEquals(Status.FAILURE, cart.tick(run, c, i -> fail("expired preload claimed inputs")));
        assertFalse(cart.holdsSelection(c));
        assertFalse(cart.ready(c));
    }

    @Test void closeCartBacksAwayUntilDetonationDeadline() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port);
        Snapshot s = scene(12);
        s.primary = cart.id();
        s.self.onGround = true;
        s.inv.slots.put(ItemIds.FLAME_BOW, 5);
        s.inv.slots.remove(ItemIds.TNT_CART);
        s.inv.selected = 5;
        s.blast.dormant.add(new Snapshot.BlastView.Dormant(77, new Vec3(13, 0, 0)));
        var c = new SkillContext(s, null, null, H, null, Rng.seeded(1));
        var run = cart.start(c);
        assertEquals(Status.RUNNING, cart.tick(run, c, i -> {}));
        assertTrue(cart.commitment(c) > 0, events.toString());
        s.target().visible = false;
        s.self.pos = new Vec3(11.5, 0, 0);
        s.self.eye = new Vec3(11.5, 1.62, 0);
        s.self.yaw = -90;
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.BOW;
        s.self.useTicks = 30;
        for (s.tick++; s.tick < 180; s.tick++) {
            List<Intent> out = new ArrayList<>();
            assertEquals(Status.RUNNING, cart.tick(run, c, out::add));
            assertEquals(new io.github.noncontextual.playerecho.brain.core.Move(-1, 0), out.getLast().get(Channel.MOVE_PLANAR));
            assertEquals(Button.HOLD, out.getLast().get(Channel.MOUSE_R));
        }
        assertEquals(Status.FAILURE, cart.tick(run, c, i -> fail("expired detonation claimed inputs")));
        assertEquals(0, cart.commitment(c));
        assertFalse(cart.holdsSelection(c));
        s.self.pos = Vec3.ZERO;
        assertFalse(cart.ready(c));
        s.tick += 200;
        s.target().visible = true;
        assertTrue(cart.ready(c));
    }

    private Snapshot parked(double foe, double speed) {
        Snapshot s = scene(foe);
        s.self.onGround = true;
        s.inv.slots.put(ItemIds.FLAME_BOW, 5);
        s.inv.slots.remove(ItemIds.TNT_CART);
        s.inv.selected = 5;
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.BOW;
        s.self.useTicks = 30;
        s.self.yaw = -90;
        s.self.armor = 20;
        s.self.toughness = 12;
        s.target().armor = 20;
        s.target().toughness = 12;
        s.target().estVel = new Vec3(speed, 0, 0);
        s.blast.dormant.add(new Snapshot.BlastView.Dormant(77, new Vec3(13, 0, 0)));
        return s;
    }

    @Test void runningCartIsDroppedOnceFinishingIsWorthLess() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port);
        Snapshot s = parked(20, -0.28);
        s.primary = cart.id();
        var c = new SkillContext(s, null, null, H, null, Rng.seeded(1));
        var run = cart.start(c);
        assertEquals(Status.RUNNING, cart.tick(run, c, i -> {}), events.toString());
        double lock = cart.commitment(c);
        assertTrue(lock > 0 && Double.isFinite(lock), String.valueOf(lock));
        s.tick++;
        s.target().pos = new Vec3(60, 0, 0);
        s.target().estVel = Vec3.ZERO;
        assertEquals(0, cart.commitment(c));
        assertTrue(cart.value(c) <= AttackUtility.ground(s));
        s.primary = "knock";
        assertEquals(Status.FAILURE, cart.tick(run, c, i -> fail("dropped cart claimed inputs")));
        s.tick += 200;
        s.target().pos = new Vec3(12, 0, 0);
        assertTrue(cart.ready(c));
    }

    @Test void holdsTheShotWhileTheFoeWalksOntoTheCart() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        for (boolean walking : new boolean[]{true, false}) {
            var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port);
            Snapshot s = walking ? parked(20, -0.28) : parked(14, 0);
            s.primary = cart.id();
            var c = new SkillContext(s, null, null, H, null, Rng.seeded(1));
            var run = cart.start(c);
            List<Intent> out = new ArrayList<>();
            assertEquals(Status.RUNNING, cart.tick(run, c, out::add), events.toString());
            assertEquals(walking ? Button.HOLD : Button.RELEASE, out.getLast().get(Channel.MOUSE_R));
            if (!walking) {
                assertFalse(events.contains("fired detonate"));
                s.tick++;
                s.self.usingItem = false;
                s.self.activeItem = null;
                s.inv.bowUses++;
                assertEquals(Status.SUCCESS, cart.tick(run, c, i -> fail("duplicate shot")));
                assertTrue(events.contains("fired detonate"));
            }
        }
    }

    @Test void physicalReadinessDoesNotRequirePositiveDamage() throws Exception {
        var reg = ContentRegistry.load(ContentRegistry.classpath());
        var cart = new TntCart(t -> reg.skill("tntCart").tier(String.valueOf(t)), port);
        var s = scene(2);
        s.inv.heldDamage = s.inv.bestMeleeDmg = 100;
        var c = ctx(s);
        assertTrue(cart.value(c) < AttackUtility.ground(s));
        assertTrue(cart.ready(c));
        assertTrue(events.isEmpty());

        var spear = new TridentThrow(t -> reg.skill("tridentThrow").tier(String.valueOf(t)));
        s.self.onGround = true;
        s.mace.throwTridentSlot = 1;
        s.target().dist = 2;
        assertTrue(spear.ready(c));
        assertTrue(spear.value(c) < AttackUtility.ground(s), "贴身有把好剑：砍的更多，不必靠距离线");
        double once = spear.value(c);
        s.mace.tridentReturns = true;
        assertTrue(spear.value(c) > once, "扔了收不回来的只按这件东西值多少扣");
        s.self.itemCooldowns.put(ItemIds.TRIDENT, 7);
        assertFalse(spear.ready(c));
    }
}
