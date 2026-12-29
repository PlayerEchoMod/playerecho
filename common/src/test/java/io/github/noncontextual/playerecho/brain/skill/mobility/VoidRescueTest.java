package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.VoidPredict;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-END-1..3：虚空坠落推演、珍珠出手角、烟花发数、做法选择与反应延迟 */
class VoidRescueTest {
    private final SkillDef def;

    VoidRescueTest() throws Exception {
        def = ContentRegistry.load(ContentRegistry.classpath()).skill("descend");
    }

    private static final class Habits implements HabitView {
        final Map<String, Object> m = new HashMap<>();

        @Override
        public double num(String path, double fallback) {
            Object v = m.get(path);
            return v instanceof Number n ? n.doubleValue() : fallback;
        }

        @Override
        public String str(String path, String fallback) {
            Object v = m.get(path);
            return v instanceof String s ? s : fallback;
        }
    }

    /** 平台：x、z ∈ [−3, 3]，顶面 y = 0，厚 1；玩家碰撞箱 0.6 × 1.8 */
    private static boolean platform(Vec3 from, Vec3 step) {
        double minX = Math.min(from.x(), from.x() + step.x()) - 0.3, maxX = Math.max(from.x(), from.x() + step.x()) + 0.3;
        double minY = Math.min(from.y(), from.y() + step.y()), maxY = Math.max(from.y(), from.y() + step.y()) + 1.8;
        double minZ = Math.min(from.z(), from.z() + step.z()) - 0.3, maxZ = Math.max(from.z(), from.z() + step.z()) + 0.3;
        return maxX > -3 && minX < 3 && maxY > -1 && minY < 0 && maxZ > -3 && minZ < 3;
    }

    @Test
    void predictsVoidWhileRising() {
        // 平台边被扫飞：水平 1.5 背离平台、竖直 +0.6（还在往上）→ 离地那一刻就判虚空，到底部（平台下 28 格）的 tick 照报
        int k = VoidPredict.ticks(new Vec3(2.9, 0, 0), new Vec3(1.5, 0.6, 0), -28, VoidRescueTest::platform);
        assertTrue(k > 0 && k < 60, "void ticks " + k);
        // 平台上原地跳：落回平台，不是虚空
        assertEquals(-1, VoidPredict.ticks(new Vec3(0, 0, 0), new Vec3(0, 0.42, 0), -28, VoidRescueTest::platform));
        // 往平台里扫：撞上 / 落在平台上
        assertEquals(-1, VoidPredict.ticks(new Vec3(4, 0.5, 0), new Vec3(-0.6, 0.3, 0), -28, VoidRescueTest::platform));
    }

    /** 按原版珍珠逐 tick 推（三轴都带扔的人的速度），下落穿过 dy 时离目标的水平距离 */
    private static double miss(double[] a, double dx, double dy, double dz, double vx, double vy, double vz) {
        Vec3 dir = Ballistics.direction(a[0], a[1]);
        double x = 0, y = 0, z = 0, ux = dir.x() * 1.5 + vx, uy = dir.y() * 1.5 + vy, uz = dir.z() * 1.5 + vz;
        for (int t = 0; t < 400; t++) {
            uy -= Ballistics.PEARL_GRAVITY;
            ux *= Ballistics.PEARL_DRAG;
            uy *= Ballistics.PEARL_DRAG;
            uz *= Ballistics.PEARL_DRAG;
            double ny = y + uy;
            if (uy < 0 && ny <= dy && y > dy) {
                double f = (y - dy) / (y - ny);
                return Math.hypot(x + f * ux - dx, z + f * uz - dz);
            }
            x += ux;
            y = ny;
            z += uz;
        }
        return Double.POSITIVE_INFINITY;
    }

    @Test
    void pearlAimCancelsOwnVelocity() {
        // 背离目标飞、带横向速度：解出来的角度落点离目标 < 0.3 格
        double[][] cases = {{-11, -3.5, 0, 0.6, -0.1, 0}, {-8, 2, 3, 0.4, 0.2, -0.3}, {6, -10, -6, -0.2, -0.8, 0.5}};
        for (double[] k : cases) {
            double[] a = Ballistics.pearlAim(k[0], k[1], k[2], k[3], k[4], k[5]);
            assertNotNull(a, java.util.Arrays.toString(k));
            assertTrue(miss(a, k[0], k[1], k[2], k[3], k[4], k[5]) < 0.3, "miss " + miss(a, k[0], k[1], k[2], k[3], k[4], k[5]));
        }
        // 刚被扫飞：背离 1.5 格 / tick，珍珠水平最多 1.5，解不出
        assertNull(Ballistics.pearlAim(-4, -1, 0, 1.5, 0.6, 0));
    }

    @Test
    void rocketsNeeded() {
        assertEquals(1, Ballistics.rocketsNeeded(12, 10, 1));
        assertEquals(3, Ballistics.rocketsNeeded(60, 0, 1));
        assertTrue(Ballistics.rocketsNeeded(60, 0, 3) < Ballistics.rocketsNeeded(60, 0, 1));
        assertTrue(Descend.elytraReach(12, 10, 1, 1));
        assertFalse(Descend.elytraReach(12, 10, 0, 1), "no rockets, target above");
        assertTrue(Descend.elytraReach(20, -8, 0, 1), "glide down 8 over 20");
        assertFalse(Descend.elytraReach(40, -8, 0, 1));
    }

    @Test
    void tierTableMonotone() {
        double prevMin = Double.POSITIVE_INFINITY, prevMiss = 1;
        for (int t = 0; t <= 3; t++) {
            var tp = def.tier(String.valueOf(t));
            var r = Rng.seeded(7);
            double lo = Double.POSITIVE_INFINITY;
            for (int i = 0; i < 2000; i++) lo = Math.min(lo, tp.dist("void.react").sample(r));
            double miss = tp.num("void.missP", -1);
            assertTrue(miss >= 0 && miss <= prevMiss, "tier " + t + " missP " + miss);
            assertTrue(lo <= prevMin, "tier " + t + " react min " + lo);
            prevMin = lo;
            prevMiss = miss;
            if (t == 3) {
                assertTrue(lo >= 2, "tier 3 react is not instant");
                assertEquals(0, miss);
            }
        }
    }

    private final Habits habits = new Habits();
    private final Snapshot s = new Snapshot();
    private final List<Intent> out = new ArrayList<>();

    private void flungOff() {
        s.self.pos = new Vec3(10, 64, 0.5);
        s.self.eye = new Vec3(10, 65.62, 0.5);
        s.self.vel = new Vec3(0.8, 0.2, 0);
        s.self.onGround = false;
        s.self.hp = 20;
        var d = s.descend;
        d.probed = true;
        d.voidFall = true;
        d.voidTicks = 40;
        d.groundY = Double.NaN;
        d.safeAt = new Vec3(2.5, 64, 0.5);
        d.protection = 0;
        d.fireworkSlot = -1;
        d.fireworks = 0;
    }

    private Descend.Method run(Descend d, long from, long to) {
        SkillRun m = new SkillRun(d, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(3));
        for (long t = from; t <= to; t++) {
            s.tick = t;
            d.tick(m, c, out::add);
        }
        return d.method();
    }

    @Test
    void reactsAfterTier3DelayAndDropsUnusable() {
        flungOff();
        habits.m.put("tier.pearlThrow", 3);
        habits.m.put("tier.glide", 3);
        habits.m.put("voidRescue.unit.elytra", 1.0);
        habits.m.put("voidRescue.unit.pearl", 0.01);
        s.inv.slots.put(ItemIds.PEARL, 5);
        s.inv.slots.put(ItemIds.ELYTRA, 7);
        s.descend.elytraUsable = true;
        Descend d = new Descend(t -> def.tier(String.valueOf(t)), null, null);
        // 珍珠解不出、鞘翅没有烟花又在目标下方：都不可用 → 不开始，每 tick 重查
        assertNull(run(d, 0, 6));
        // 珍珠解出来了：鞘翅仍不可用（烟花不够、滑不上去），权重再偏鞘翅也选珍珠
        s.descend.voidPearl = true;
        s.descend.voidPearlYaw = 90;
        s.descend.voidPearlPitch = -10;
        assertEquals(Descend.Method.PEARL, run(d, 7, 7));
        assertTrue(d.voidActive());
    }

    @Test
    void tier3WaitsReactionTicks() {
        flungOff();
        habits.m.put("tier.pearlThrow", 3);
        s.inv.slots.put(ItemIds.PEARL, 5);
        s.descend.voidPearl = true;
        s.descend.voidPearlYaw = 90;
        s.descend.voidPearlPitch = -10;
        Descend d = new Descend(t -> def.tier(String.valueOf(t)), null, null);
        assertNull(run(d, 100, 102), "tier 3 must not act within 2 ticks of seeing the void");
        assertEquals(Descend.Method.PEARL, run(d, 103, 104));
    }

    @Test
    void nothingToUseNoRescue() {
        flungOff();
        Descend d = new Descend(t -> def.tier(String.valueOf(t)), null, null);
        assertNull(run(d, 0, 30));
        assertFalse(d.voidActive());
    }

    private void glidingWithMixedRocketSlots() {
        flungOff();
        s.self.gliding = true;s.self.yaw = 90;
        s.descend.voidFall = false;s.descend.glideVoid = true;
        s.descend.wearingElytra = s.descend.elytraUsable = true;
        s.descend.safeAt = new Vec3(-20,64,.5);
        s.descend.fireworkSlot = 6;s.descend.fireworks = 17;s.descend.fireworkFlight = 3;
        s.inv.slots.put(ItemIds.ROCKET,1);s.inv.counts.put(ItemIds.ROCKET,99);
        habits.m.put("tier.glide",3);habits.m.put("voidRescue.unit.elytra",1.0);
    }

    @Test void voidGlideSelectsTheProbedFlightSlotInsteadOfTheFirstGenericRocket() {
        glidingWithMixedRocketSlots();
        Descend d=new Descend(t->def.tier(String.valueOf(t)),null,null);
        assertEquals(Descend.Method.ELYTRA,run(d,0,20));
        var clicks=out.stream().filter(it->it.get(Channel.MOUSE_R)==Button.CLICK).toList();
        assertFalse(clicks.isEmpty(),"the glide must actually request propulsion");
        assertTrue(clicks.stream().allMatch(it->new HotbarSlot(6).equals(it.get(Channel.HOTBAR))),"generic slot one holds combat ammunition, flight slot six must be selected");
    }

    @Test void genericCombatRocketCountsCannotSubstituteForAMissingFlightSlot() {
        glidingWithMixedRocketSlots();s.descend.fireworkSlot=-1;
        Descend d=new Descend(t->def.tier(String.valueOf(t)),null,null);
        assertNull(run(d,0,20));
        assertTrue(out.stream().noneMatch(it->it.get(Channel.MOUSE_R)==Button.CLICK));
    }

    /** design/fall_rescue.md §5：两种都试得了的兵（档 3，权重偏鞘翅） */
    private Descend bothHabits() {
        flungOff();
        habits.m.put("tier.pearlThrow", 3);
        habits.m.put("tier.glide", 3);
        habits.m.put("voidRescue.unit.elytra", 1.0);
        habits.m.put("voidRescue.unit.pearl", 1.0);
        s.inv.slots.put(ItemIds.PEARL, 5);
        s.inv.counts.put(ItemIds.PEARL, 16);
        s.descend.elytraUsable = true;
        s.descend.fireworkSlot = 6;
        s.descend.fireworks = 16;
        s.descend.fireworkFlight = 1;
        s.descend.voidPearl = true;
        s.descend.voidPearlYaw = 90;
        s.descend.voidPearlPitch = -10;
        return new Descend(t -> def.tier(String.valueOf(t)), null, null);
    }

    /**
     * 被扫飞、鞘翅在背包里、离掉到底部只剩 10 tick，珍珠有落点：滑翔档 0（离地后等 6–10 tick 才按空格）取物 2 tick + 进入滑翔 1 tick，
     * 赶得上的概率只有 1/5，选珍珠；滑翔档 3（等 1 tick）赶得上，两种都留在比较里
     */
    @Test
    void tooLowToDeployElytraPearls() {
        Descend d = bothHabits();
        habits.m.put("tier.glide", 0);
        s.descend.elytraSlot = 20;
        s.descend.voidTicks = 10;
        var c0 = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(1));
        double[] u0 = new double[2];
        for (int i = 0; i < 200; i++) assertEquals(1, d.rescueMove.voidChoice(c0, new boolean[]{true, true}, u0), "elytra " + u0[0] + " pearl " + u0[1]);
        Descend d3 = bothHabits();
        s.descend.elytraSlot = 20;
        s.descend.voidTicks = 10;
        var c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(1));
        double[] u = new double[2];
        d3.rescueMove.voidChoice(c, new boolean[]{true, true}, u);
        double ehp = 20, fail = RescueUtility.voidLoss(ehp);
        assertTrue(u[0] > RescueUtility.value(0.95, 0, fail, ehp, 0), "tier 3 elytra from the inventory makes it in 10 ticks: " + u[0]);
    }

    /** 够高、鞘翅在快捷栏、烟花够飞回去，珍珠解不出落点：选鞘翅，珍珠权重再高也不选 */
    @Test
    void highWithElytraAndNoPearlLandingGlides() {
        Descend d = bothHabits();
        s.inv.slots.put(ItemIds.ELYTRA, 7);
        s.descend.voidPearl = false;
        habits.m.put("voidRescue.unit.pearl", 100.0);
        assertEquals(Descend.Method.ELYTRA, run(d, 0, 6));
    }

    /** 两种都来得及：鞘翅飞回去只烧几发烟花，珍珠要掉 5 血还耗一颗——差出 band 以外，按效用选鞘翅，不按习惯抽 */
    @Test
    void clearlyCheaperElytraWinsOverPearlHabit() {
        for (int i = 0; i < 200; i++) {
            Descend d = bothHabits();
            s.inv.slots.put(ItemIds.ELYTRA, 7);
            habits.m.put("voidRescue.unit.elytra", 0.01);
            var c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(i));
            double[] u = new double[2];
            assertEquals(0, d.rescueMove.voidChoice(c, new boolean[]{true, true}, u), "U " + u[0] + " / " + u[1]);
        }
    }

    /**
     * 鞘翅回程推进用完、滑不回去了，珍珠还扔得上：同一次自救里换成珍珠，不放手（每 tick 都还是 Descend 在做、方法从 ELYTRA 直接变 PEARL，
     * 中间没有一 tick 空着让探针以为没人接手而清掉珍珠解）；服务器 tick 很小也一样（不靠 tick − 1000 记"反应过了"）。
     * 珍珠送上去、站稳后换回原来的胸甲
     */
    @Test
    void exhaustedGlideSwitchesToPearl() {
        Descend d = bothHabits();
        SkillRun m = new SkillRun(d, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(3));
        int t = throwAfterSwitch(d, m, c);
        // 传送上平台、站稳
        s.self.ownPearls = 1;
        s.tick = t++;
        d.tick(m, c, out::add);
        s.self.pearlTeleports++;
        s.self.ownPearls = 0;
        landOnPlatform();
        assertTrue(swapsBack(d, m, c, t), "the chestplate goes back on after the pearl landing");
    }

    /**
     * 滑翔中换的珍珠没送上去（擦边、没传送就没了）：不放手，回到滑翔段（方法回 ELYTRA，Descend 仍在做，探针照解珍珠）；
     * 冷却好了、又有解就再换珍珠
     */
    @Test
    void failedPearlWhileGlidingReturnsToTheGlide() {
        Descend d = bothHabits();
        SkillRun m = new SkillRun(d, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(3));
        int t = throwAfterSwitch(d, m, c);
        s.self.ownPearls = 1;
        s.tick = t++;
        d.tick(m, c, out::add);
        s.self.ownPearls = 0;
        s.self.itemCooldowns.put(ItemIds.PEARL, 20);
        s.tick = t++;
        d.tick(m, c, out::add);
        assertTrue(d.active(), "still gliding: the body is not released");
        assertEquals(Descend.Method.ELYTRA, d.method());
        s.tick = t++;
        d.tick(m, c, out::add);
        assertTrue(d.active());
        s.self.itemCooldowns.remove(ItemIds.PEARL);
        boolean again = false;
        for (int k = 0; k < 10 && !again; k++, t++) {
            s.tick = t;
            d.tick(m, c, out::add);
            assertTrue(d.active());
            again = d.method() == Descend.Method.PEARL;
        }
        assertTrue(again, "cooldown over and the pearl still lands: switches again");
    }

    /** 换珍珠后被别的技能接走身体（forceEnd）、之后落地：空闲时照样把胸甲换回来 */
    @Test
    void forcedEndAfterTheSwitchStillSwapsBackOnLanding() {
        Descend d = bothHabits();
        SkillRun m = new SkillRun(d, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(3));
        int t = throwAfterSwitch(d, m, c);
        d.forceEnd(s);
        assertFalse(d.active());
        landOnPlatform();
        assertTrue(swapsBack(d, m, c, t), "an owed chestplate swap survives the forced end");
    }

    /** 鞘翅回程推进用完、珍珠扔得上：换成珍珠并扔出；返回下一个 tick。期间每 tick 都还是 Descend 在做 */
    private int throwAfterSwitch(Descend d, SkillRun m, SkillContext c) {
        s.self.gliding = true;
        s.self.yaw = 270;
        s.self.vel = new Vec3(-0.6, -0.1, 0);
        s.descend.voidFall = false;
        s.descend.glideVoid = true;
        s.descend.wearingElytra = true;
        s.self.chestSlot = ItemIds.ELYTRA;
        s.descend.voidPearl = false;
        int t = 0;
        for (; t <= 6; t++) {
            s.tick = t;
            d.tick(m, c, out::add);
        }
        assertEquals(Descend.Method.ELYTRA, d.method());
        // 穿鞘翅前胸口是铁胸甲（换下来的胸甲已在快捷栏）
        try {
            java.lang.reflect.Field f = Descend.class.getDeclaredField("chestBefore");
            f.setAccessible(true);
            f.set(d, "minecraft:iron_chestplate");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        // 烟花烧完了、落点在上面滑不上去；探针（Descend 在做 = active）每 tick 照样解珍珠
        s.descend.fireworkSlot = -1;
        s.descend.fireworks = 0;
        s.self.pos = new Vec3(10, 60, 0.5);
        s.self.eye = new Vec3(10, 60.4, 0.5);
        s.descend.voidPearl = true;
        s.descend.voidPearlNow = true;
        boolean thrown = false;
        for (; t <= 30 && !thrown; t++) {
            s.tick = t;
            out.clear();
            d.tick(m, c, out::add);
            assertTrue(d.active(), "tick " + t + ": the body stays with the rescue");
            assertNotNull(d.method(), "tick " + t);
            for (Intent it : out) thrown |= ItemIds.PEARL.equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK;
        }
        assertEquals(Descend.Method.PEARL, d.method());
        assertTrue(thrown, "switched to the pearl and threw it");
        return t;
    }

    private void landOnPlatform() {
        s.self.gliding = false;
        s.self.onGround = true;
        s.self.vel = new Vec3(0, 0, 0);
        s.descend.voidFall = s.descend.glideVoid = false;
        s.inv.slots.put("minecraft:iron_chestplate", 4);
        s.descend.chestplateHotbar = 4;
    }

    private boolean swapsBack(Descend d, SkillRun m, SkillContext c, int t) {
        for (int k = 0; k < 40; k++, t++) {
            s.tick = t;
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) if ("minecraft:iron_chestplate".equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK) return true;
        }
        return false;
    }

    /** design/fall_rescue.md §5：两种效用近似平手时按偏好抽（0.6 / 0.4）；熟练度低但来得及的照样选；voidRescue.disabled 关掉的不选；偏好 0 不否决唯一能用的 */
    @Test
    void voidTieWeightsAndDisable() {
        int n = 20_000, e = 0;
        boolean[] both = {true, true};
        double[] pref = {0.6, 0.4};
        Rng r = Rng.seeded(9);
        for (int i = 0; i < n; i++) if (RescueUtility.choose(new double[]{-5, -5.5}, both, pref, pref, Double.NEGATIVE_INFINITY, r) == 0) e++;
        assertEquals(0.6, e / (double) n, 4.89 * Math.sqrt(0.24 / n));
        Descend d = bothHabits();
        s.inv.slots.put(ItemIds.ELYTRA, 7);
        double[] u = new double[2];
        var c = new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(9));
        habits.m.put("tier.glide", 2);
        for (int i = 0; i < 500; i++) assertEquals(0, d.rescueMove.voidChoice(c, new boolean[]{true, true}, u), "glide tier 2 still makes it in 40 ticks and costs no blood");
        habits.m.put("tier.glide", 3);
        habits.m.put("voidRescue.disabled", "pearl");
        for (int i = 0; i < 500; i++) assertEquals(0, d.rescueMove.voidChoice(c, new boolean[]{true, true}, u));
        habits.m.remove("voidRescue.disabled");
        habits.m.put("voidRescue.unit.pearl", 0.0);
        assertEquals(1, d.rescueMove.voidChoice(c, new boolean[]{false, true}, u), "weight 0 does not veto the only way out");
    }
}
