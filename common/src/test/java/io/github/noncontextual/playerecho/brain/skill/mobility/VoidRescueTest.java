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
}
