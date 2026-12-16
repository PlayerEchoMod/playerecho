package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** AC-ENC-1：人多时包围（TODO 4l，COLLAB §12） */
class EncircleTest {
    private static final Encircle.Params P = Encircle.Params.DEFAULT;
    /** 目标在原点往 +z 逃，我在它身后 8 格，追兵平均位置在它身后 6 格 */
    private static final Vec3 TARGET = new Vec3(0, 64, 0), AWAY = new Vec3(0, 0, 0.2), SELF = new Vec3(0, 64, -8), GROUP = new Vec3(0, 64, -6);
    private final Rng rng = Rng.seeded(11);

    private Vec3 u(Encircle e, long t, Vec3 self, Vec3 vel, int chasers, int closer, int enemies, double use, double hold) {
        return e.update(t, 5, self, TARGET, vel, chasers, closer, GROUP, enemies, false, false, use, hold, rng);
    }

    @Test
    void onlyWhenOutnumbering() {
        Encircle e = new Encircle(P);
        assertNull(u(e, 0, SELF, AWAY, 1, 1, 1, 1, 0), "me + 1 chaser = 2 < 3");
        assertNull(u(e, 1, SELF, AWAY, 2, 1, 3, 1, 0), "3 vs 3 is not outnumbering");
        assertEquals(0, e.rolls());
        assertNotNull(u(e, 2, SELF, AWAY, 2, 1, 1, 1, 0), "3 vs 1, second in arrival order, use 1: flank");
        assertEquals(1, e.rolls());
        assertTrue(e.flanking());
    }

    @Test
    void firstArrivalNeverFlanks() {
        for (int i = 0; i < 200; i++) {
            Encircle e = new Encircle(P);
            assertNull(u(e, 0, SELF, AWAY, 5, 0, 1, 1, 0));
            assertFalse(e.flanking());
        }
    }

    @Test
    void oneRollPerEpisodeAtTheHabitRate() {
        for (double p : new double[]{0.3, 0.7}) {
            int n = 10_000, flank = 0;
            for (int i = 0; i < n; i++) {
                Encircle e = new Encircle(P);
                u(e, 0, SELF, AWAY, 3, 2, 1, p, 0);
                boolean first = e.flanking();
                if (first) flank++;
                for (int t = 1; t < 20; t++) {
                    u(e, t, SELF, AWAY, 3, 2, 1, p, 0);
                    assertEquals(first, e.flanking(), "no re-roll inside an episode");
                }
                assertEquals(1, e.rolls());
            }
            assertEquals(p, flank / (double) n, 0.02);
        }
    }

    @Test
    void slotsFollowArrivalOrder() {
        // 6 名追兵：前、左 60°、右 60°、左后 120°、右后 120°，第 6 个起循环
        double[] six = {0, 60, -60, 120, -120, 0};
        for (int k = 1; k <= 6; k++) {
            Encircle e = new Encircle(P);
            u(e, 0, SELF, AWAY, 5, k, 1, 1, 0);
            assertEquals(six[k - 1], e.slot(), 1e-9, "n = 6, k = " + k);
        }
        // 4 名：前、左、右；3 名：左前、右前 60°
        assertArrayEquals(new double[]{0, 90, -90}, new double[]{Encircle.slotFor(1, 4), Encircle.slotFor(2, 4), Encircle.slotFor(3, 4)}, 1e-9);
        assertArrayEquals(new double[]{60, -60}, new double[]{Encircle.slotFor(1, 3), Encircle.slotFor(2, 3)}, 1e-9);
    }

    @Test
    void episodeSurvivesShortBreaksAndEndsAfterGrace() {
        Encircle e = new Encircle(P);
        u(e, 0, SELF, AWAY, 3, 1, 1, 1, 0);
        assertTrue(e.flanking());
        u(e, P.grace(), SELF, AWAY, 1, 1, 1, 1, 0);
        assertTrue(e.flanking(), "break of exactly grace ticks keeps the episode");
        u(e, P.grace() + 1, SELF, AWAY, 1, 1, 1, 1, 0);
        assertFalse(e.flanking(), "break longer than grace ends it");
        Encircle f = new Encircle(P);
        u(f, 0, SELF, AWAY, 3, 1, 1, 1, 0);
        f.update(1, 6, SELF, TARGET, AWAY, 3, 1, GROUP, 1, false, false, 0, 0, rng);
        assertFalse(f.flanking(), "new target: new episode, rolled again with use 0");
    }

    @Test
    void holderStopsAtTheSlotChargerChargesNearTheBearing() {
        // k = 2：左侧方位（目标往 +z 走时左 = +x）
        Vec3 atLeft = new Vec3(P.ring() + 0.4, 64, 0);
        Encircle h = new Encircle(P);
        h.update(-1, 5, atLeft, TARGET, AWAY, 3, 2, GROUP, 1, false, false, 1, 1, rng);
        Vec3 r = h.update(0, 5, atLeft, TARGET, new Vec3(0, 0, 0), 3, 2, GROUP, 1, false, false, 1, 1, rng);
        assertEquals(90, h.slot(), 1e-9);
        assertNull(r);
        assertTrue(h.holding(), "holder within slotTol of the slot point waits");
        assertFalse(h.passing());
        for (int t = 1; t < P.holdMax(); t++) assertNull(h.update(t, 5, atLeft, TARGET, Vec3.ZERO, 3, 2, GROUP, 1, false, false, 1, 1, rng));
        assertEquals(TARGET, h.update(P.holdMax() + 1, 5, atLeft, TARGET, Vec3.ZERO, 3, 2, GROUP, 1, false, false, 1, 1, rng),
                "target never came: charge after holdMax");
        Encircle c = new Encircle(P);
        Vec3 nearLeft = new Vec3(6, 64, 3);  // ~27° off the left bearing
        c.update(-1, 5, nearLeft, TARGET, AWAY, 3, 2, GROUP, 1, false, false, 1, 0, rng);
        // AC-ENC-9（0.7.8）：冲向它在我这一侧、离它 2.2 格的点（原来冲它本身，走的时候都落到它身后）
        Vec3 ch = c.update(0, 5, nearLeft, TARGET, Vec3.ZERO, 3, 2, GROUP, 1, false, false, 1, 0, rng);
        assertEquals(Encircle.CHARGE_RING, Math.hypot(ch.x() - TARGET.x(), ch.z() - TARGET.z()), 1e-9, "charger within 45° charges to its side of the target");
        assertTrue(ch.x() > 0 && !c.passing(), "on my (left = +x) side, not passing: " + ch);
    }

    @Test
    void farFromTheBearingGoesAroundNotThrough() {
        // k = 1：前方方位，我在它正后方 8 格
        Encircle e = new Encircle(P);
        Vec3 p = u(e, 0, SELF, AWAY, 3, 1, 1, 1, 0);
        assertEquals(0, e.slot(), 1e-9);
        assertTrue(e.passing());
        assertTrue(Math.hypot(p.x() - TARGET.x(), p.z() - TARGET.z()) > 2, "waypoint on the arc, not on the target");
        double ang = Math.toDegrees(Math.atan2(p.z() - AWAY.z() * P.lead(), p.x()));  // 绕外推 lead tick 的位置：我在 −90°（−z），转 60° 到 −30° 或 −150°
        assertTrue(Math.abs(Math.abs(ang) - 30) < 25 || Math.abs(Math.abs(ang) - 150) < 25, "turned 60° along the arc: " + ang);
    }

    @Test
    void frontWhenAFlankerIsAheadOfTheTarget() {
        // COLLAB §11 / AC: the CutOff front-position contract from CutOffTest now belongs to Encircle.
        Vec3 ahead = new Vec3(0, 64, 3), aside = new Vec3(3, 64, 0.5);
        for (int k = 1; k <= 7; k++) {
            Encircle f = new Encircle(P);
            u(f, 0, ahead, AWAY, 8, k, 1, 1, 0);
            assertTrue(f.front(), "k = " + k + ": 3 blocks ahead of the fleeing target");
            Encircle s = new Encircle(P);
            u(s, 0, aside, AWAY, 8, k, 1, 1, 0);
            assertFalse(s.front(), "k = " + k + ": beside it is not in front");
        }
        Encircle behind = new Encircle(P);
        u(behind, 0, SELF, AWAY, 3, 1, 1, 1, 0);
        assertFalse(behind.front());
        Encircle chaser = new Encircle(P);
        u(chaser, 0, ahead, AWAY, 3, 0, 1, 1, 0);
        assertFalse(chaser.front(), "first arrival does not flank, no front gate");
    }

    @Test
    void slotTurnsWithTheTargetsSmoothedHeading() {
        // k = 2（n = 4）左侧：人群在它 −z 一侧时左 = +x；人群绕到 −x 后它的前方变成 +x，左侧方位慢慢转到 −z，不逐 tick 跳
        Encircle e = new Encircle(P);
        e.update(0, 5, new Vec3(0, 64, -8), TARGET, AWAY, 3, 2, GROUP, 1, false, false, 1, 1, rng);
        assertEquals(0, e.slotBearing(), 1e-6, "left of a +z heading is +x");
        e.update(1, 5, new Vec3(0, 64, -8), TARGET, Vec3.ZERO, 3, 2, new Vec3(-6, 64, 0), 1, false, false, 1, 1, rng);
        double one = e.slotBearing();
        assertTrue(one < 0 && one > -20, "one tick turns only a little: " + one);
        for (long t = 2; t < 80; t++) e.update(t, 5, new Vec3(0, 64, -8), TARGET, Vec3.ZERO, 3, 2, new Vec3(-6, 64, 0), 1, false, false, 1, 1, rng);
        assertEquals(-90, e.slotBearing(), 2, "settles at the new left side (−z)");
    }

    @Test
    void standingTargetStartsNoEpisode() {
        Encircle e = new Encircle(P);
        for (int t = 0; t < 100; t++) assertNull(u(e, t, SELF, Vec3.ZERO, 5, 2, 1, 1, 0));
        assertEquals(0, e.rolls(), "a target standing still is the 5b soft cap's job");
    }

    @Test
    void notOutnumberingReturnsNullEvenWithUseOne() {
        Encircle e = new Encircle(P);
        for (int t = 0; t < 400; t++) assertNull(u(e, t, SELF, AWAY, 1, 1, 3, 1, 1));
        assertEquals(0, e.flanks());
    }

    /** AC-ENC-5：同一份数据，谁来算、输入顺序怎么排，分配都一样；方位两两相差 360°/n 的整数倍、绕它的先后顺序不变 */
    @Test
    void assignmentIsUniqueAndObserverIndependent() {
        Rng r = Rng.seeded(85);
        int n = 6;
        for (int trial = 0; trial < 1000; trial++) {
            int[] ids = new int[n];
            double[] xs = new double[n], zs = new double[n];
            for (int i = 0; i < n; i++) {
                ids[i] = 100 + (int) (r.nextDouble() * 50) * 8 + i;
                double a = r.nextDouble() * 2 * Math.PI, d = 1 + r.nextDouble() * 10;
                xs[i] = Math.cos(a) * d;
                zs[i] = Math.sin(a) * d;
            }
            double[] base = Encircle.assign(ids, xs, zs, 0, 0);
            int nan = 0, k0 = -1;
            for (int i = 0; i < n; i++) if (Double.isNaN(base[i])) {
                nan++;
                k0 = i;
            }
            assertEquals(1, nan, "exactly one direct chaser");
            for (int i = 0; i < n; i++) assertTrue(Math.hypot(xs[k0], zs[k0]) <= Math.hypot(xs[i], zs[i]) + 1e-9, "the direct chaser is the closest");
            // 其余 5 人：两两不同、彼此差 60° 的整数倍；按现在方位角排序与按分到的方位排序是同一个循环顺序
            java.util.List<Integer> rest = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) if (i != k0) rest.add(i);
            for (int x = 0; x < rest.size(); x++) for (int y = x + 1; y < rest.size(); y++) {
                double d = Math.abs(((base[rest.get(x)] - base[rest.get(y)]) % 360 + 540) % 360 - 180);
                assertTrue(d > 59.999, "distinct slots " + d);
                assertEquals(0, ((d + 1e-6) % 60), 1e-5, "multiple of 60°");
            }
            java.util.List<Integer> byNow = new java.util.ArrayList<>(rest), bySlot = new java.util.ArrayList<>(rest);
            byNow.sort(java.util.Comparator.comparingDouble(i -> Math.atan2(zs[i], xs[i])));
            bySlot.sort(java.util.Comparator.comparingDouble(i -> base[i]));
            int off = bySlot.indexOf(byNow.get(0));
            for (int x = 0; x < byNow.size(); x++) assertEquals(byNow.get(x), bySlot.get((x + off) % bySlot.size()), "order kept");
            java.util.Map<Integer, Double> byId = new java.util.HashMap<>();
            for (int i = 0; i < n; i++) byId.put(ids[i], base[i]);
            for (int obs = 0; obs < n; obs++) {
                Integer[] perm = new Integer[n];
                for (int i = 0; i < n; i++) perm[i] = (i + obs) % n;
                if (obs % 2 == 1) java.util.Collections.reverse(java.util.Arrays.asList(perm));
                int[] pi = new int[n];
                double[] px = new double[n], pz = new double[n];
                for (int i = 0; i < n; i++) {
                    pi[i] = ids[perm[i]];
                    px[i] = xs[perm[i]];
                    pz[i] = zs[perm[i]];
                }
                double[] o = Encircle.assign(pi, px, pz, 0, 0);
                for (int i = 0; i < n; i++) {
                    Double want = byId.get(pi[i]);
                    if (want.isNaN()) assertTrue(Double.isNaN(o[i]));
                    else assertEquals(want, o[i], 1e-9, "observer " + obs + " trial " + trial);
                }
            }
        }
    }

    /** AC-ENC-5：已经均匀站开的人分到的就是脚下的方位 */
    @Test
    void assignmentKeepsEvenlySpacedSoldiers() {
        int n = 6;
        int[] ids = {9, 4, 7, 1, 12, 3};
        double[] xs = new double[n], zs = new double[n], at = new double[n];
        for (int k = 0; k < n; k++) {
            at[k] = ((17 + k * 60) + 540) % 360 - 180;
            xs[k] = Math.cos(Math.toRadians(at[k])) * (k == 0 ? 2 : 3.5);
            zs[k] = Math.sin(Math.toRadians(at[k])) * (k == 0 ? 2 : 3.5);
        }
        double[] got = Encircle.assign(ids, xs, zs, 0, 0);
        assertTrue(Double.isNaN(got[0]), "closest chases directly");
        for (int k = 1; k < n; k++) assertEquals(at[k], got[k], 1e-6, "soldier " + k);
    }

    /** AC-ENC-5：挤在它身后（−z，±10°）的 6 人分到以身后为中心、两边展开的一圈：最外侧两人去左前 / 右前（±30° 于前方），中间两人留在身后 ±30° */
    @Test
    void assignmentSpreadsAClusterBothWays() {
        int n = 6;
        int[] ids = {1, 2, 3, 4, 5, 6};
        double[] xs = new double[n], zs = new double[n];
        for (int k = 0; k < n; k++) {
            double a = Math.toRadians(-90 - 10 + 4 * k);
            xs[k] = Math.cos(a) * (5 + k * 0.3);
            zs[k] = Math.sin(a) * (5 + k * 0.3);
        }
        double[] got = Encircle.assign(ids, xs, zs, 0, 0);
        assertTrue(Double.isNaN(got[0]));
        // 排在线上的顺序就是 k（角度递增），中心 −90°：θ = −90 − 150 = −240 ≡ 120 → 第 k 个 = −240 + 60k
        for (int k = 1; k < n; k++) assertEquals(((-240 + 60 * k) % 360 + 540) % 360 - 180, got[k], 1.0, "soldier " + k);
    }

    /** AC-ENC-6：交上手后被带离方位 70°（仍在触及内）：绕回方位、passing 为真；回到 30° 内才打它 */
    @Test
    void knockedOffTheBearingGoesBack() {
        Encircle e = new Encircle(P);
        Vec3 off = new Vec3(Math.cos(Math.toRadians(70)) * 2.5, 64, Math.sin(Math.toRadians(70)) * 2.5);
        e.updateAssigned(0, 5, off, TARGET, AWAY, 3, 0.0, GROUP, 1, false, false, 1, 0, rng);
        assertTrue(e.flanking());
        e.updateAssigned(1, 5, off, TARGET, Vec3.ZERO, 3, 0.0, GROUP, 1, false, true, 1, 0, rng);
        assertTrue(e.contact());
        Vec3 r = e.updateAssigned(2, 5, off, TARGET, Vec3.ZERO, 3, 0.0, GROUP, 1, true, false, 1, 0, rng);
        assertNotNull(r);
        assertTrue(Math.hypot(r.x() - TARGET.x(), r.z() - TARGET.z()) >= 2, "goes around, not into it: " + r);
        assertTrue(e.passing());
        Vec3 near = new Vec3(Math.cos(Math.toRadians(30)) * 2.5, 64, Math.sin(Math.toRadians(30)) * 2.5);
        assertEquals(TARGET, e.updateAssigned(3, 5, near, TARGET, Vec3.ZERO, 3, 0.0, GROUP, 1, true, false, 1, 0, rng));
        assertFalse(e.passing());
    }

    /** AC-ENC-7：它往 +x 走了很久、刚拐向 +z 朝我走来，下一 tick 我就算它的前面（平滑朝向这时还指着 +x） */
    @Test
    void frontFollowsTheSeenVelocityNotTheSmoothedHeading() {
        Encircle e = new Encircle(P);
        Vec3 ahead = new Vec3(0, 64, 3), east = new Vec3(0.2, 0, 0);
        for (long t = 0; t < 100; t++) e.updateAssigned(t, 5, ahead, TARGET, east, 3, 90.0, GROUP, 1, false, false, 1, 0, rng);
        assertFalse(e.front(), "beside it while it walks east");
        e.updateAssigned(100, 5, ahead, TARGET, AWAY, 3, 90.0, GROUP, 1, false, false, 1, 0, rng);
        assertTrue(e.headingDeg() < 30, "smoothed heading still points east: " + e.headingDeg());
        assertTrue(e.front(), "it now walks at me");
    }

    /** AC-ENC-7：前面的兵在触及内、它在闪红：不打、看着它等；闪完就打 */
    @Test
    void frontWaitsOutTheHurtFlash() {
        Encircle e = new Encircle(P);
        Vec3 ahead = new Vec3(0, 64, 2.5);
        e.updateAssigned(0, 5, ahead, TARGET, AWAY, 3, 90.0, GROUP, 1, false, false, 1, 0, rng);
        assertNull(e.updateAssigned(1, 5, ahead, TARGET, AWAY, 3, 90.0, GROUP, 1, true, true, 1, 0, rng));
        assertTrue(e.front());
        assertTrue(e.waiting());
        assertEquals(TARGET, e.updateAssigned(2, 5, ahead, TARGET, AWAY, 3, 90.0, GROUP, 1, true, false, 1, 0, rng));
        assertFalse(e.waiting());
    }

    /** AC-ENC-8：这一段占方位的兵（掷中 use，此刻是最近的那名也算）击退方向上没有队友时 out 为真；有队友、不在一段包围里、或照旧追（use 没中）时为假 */
    @Test
    void noKnockbackTowardsNobody() {
        Encircle e = new Encircle(P);
        Vec3 behind = new Vec3(0, 64, -3);
        e.mateBeyond(false);
        assertNull(e.updateAssigned(0, 5, behind, TARGET, Vec3.ZERO, 3, Double.NaN, GROUP, 1, false, false, 1, 0, rng));
        assertFalse(e.out(), "no episode while it stands");
        e.updateAssigned(1, 5, behind, TARGET, AWAY, 3, Double.NaN, GROUP, 1, false, false, 1, 0, rng);
        assertTrue(e.flanking());
        assertTrue(e.out(), "closest this tick, still in the flank episode");
        e.mateBeyond(true);
        e.updateAssigned(2, 5, behind, TARGET, AWAY, 3, Double.NaN, GROUP, 1, false, false, 1, 0, rng);
        assertFalse(e.out(), "a mate beyond it");
        Encircle plain = new Encircle(P);
        plain.mateBeyond(false);
        plain.updateAssigned(0, 5, behind, TARGET, AWAY, 3, 90.0, GROUP, 1, false, false, 0, 0, rng);
        assertFalse(plain.flanking());
        assertFalse(plain.out(), "use 0 chases as before");
    }

    /** AC-ENC-5：给了朝向时，最近那名之外的 m 人分到 layout(m)（相对朝向，两侧 ±80° 先排），两两不同，谁来算都一样 */
    @Test
    void assignmentWithAHeadingUsesTheLayout() {
        Rng r = Rng.seeded(86);
        int n = 6;
        double[] lay = Encircle.layout(n - 1);
        for (int trial = 0; trial < 500; trial++) {
            int[] ids = new int[n];
            double[] xs = new double[n], zs = new double[n];
            for (int i = 0; i < n; i++) {
                ids[i] = 10 + i * 7;
                double a = r.nextDouble() * 2 * Math.PI, d = 1 + r.nextDouble() * 8;
                xs[i] = Math.cos(a) * d;
                zs[i] = Math.sin(a) * d;
            }
            double hx = r.nextDouble() - 0.5, hz = r.nextDouble() - 0.5, head = Math.toDegrees(Math.atan2(hz, hx));
            double[] got = Encircle.assign(ids, xs, zs, 0, 0, hx, hz);
            java.util.List<Double> rel = new java.util.ArrayList<>();
            for (double g : got) if (!Double.isNaN(g)) rel.add(((g - head) % 360 + 540) % 360 - 180);
            rel.sort(null);
            assertEquals(n - 1, rel.size());
            for (int j = 0; j < n - 1; j++) assertEquals(lay[j], rel.get(j), 1e-6, "trial " + trial);
            double[] again = Encircle.assign(new int[]{ids[5], ids[4], ids[3], ids[2], ids[1], ids[0]}, new double[]{xs[5], xs[4], xs[3], xs[2], xs[1], xs[0]},
                    new double[]{zs[5], zs[4], zs[3], zs[2], zs[1], zs[0]}, 0, 0, hx, hz);
            for (int i = 0; i < n; i++) {
                if (Double.isNaN(got[i])) assertTrue(Double.isNaN(again[5 - i]));
                else assertEquals(got[i], again[5 - i], 1e-9);
            }
        }
        assertArrayEquals(new double[]{-145, -80, 0, 80, 145}, lay, 1e-9);
    }
}
