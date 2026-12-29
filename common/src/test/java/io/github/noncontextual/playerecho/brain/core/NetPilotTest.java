package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * NetPilot 离线推演（design/elytra_net_pilot.md §5）：一层 1 格厚、随机留洞的台子悬在虚空上（作者 11-14 录像 13_42 的 y=264 台子），
 * 落点是台上一格；兵从台子底下（台底下 1.6–5 格、在台子范围里）、台边下方、落点上空展开鞘翅。物理是原版滑翔一步 + 烟花推力（Ballistics），
 * 看的方向按档 3 每 tick 最多转 75°，烟花间隔 12 tick、推 25 tick。碰撞只做方块。
 * 判（每一次都要过，没有百分比余量）：都落到台上；展开到落地 ≤ 300 tick；速度方向带符号累计转角 < 2 圈；复飞 ≤ 2。
 * 严格线（≤ 160 tick、< 1.5 圈、烟花 ≤ 3）之外的次数只打印。另有 1 × 1 柱顶：落不落得上不判，转角一样 < 2 圈
 */
class NetPilotTest {
    static final int H = 26, HX = 14, HZ = 10;

    static class Deck implements NetPilot.Sky {
        final Set<Long> solid = new HashSet<>();
        /** 身上的烟花（fly 每放一发减一）；只有 VoidDeck 报给驾驶，别的场面照旧不报（不回头） */
        int fuel = Integer.MAX_VALUE;
        Deck(long seed, double holes) {
            Random r = new Random(seed);
            for (int x = -HX; x <= HX; x++) for (int z = -HZ; z <= HZ; z++)
                if (Math.abs(x) <= 1 && Math.abs(z) <= 1 || r.nextDouble() >= holes) solid.add(key(x, H, z));
        }
        /** 末地那种 5 × 5 的小平台（AC-END-19） */
        static Deck small() { return square(2); }
        /** 边长 2r+1 的方台；r = 0 是 1 × 1 柱顶（落不上去也不许绕） */
        static Deck square(int r) {
            Deck d = new Deck(0, 1);
            d.solid.clear();
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) d.solid.add(key(x, H, z));
            return d;
        }
        static long key(int x, int y, int z) { return ((long) x & 0xFFFFF) << 40 | ((long) y & 0xFFFFF) << 20 | ((long) z & 0xFFFFF); }
        boolean block(int x, int y, int z) { return solid.contains(key(x, y, z)); }
        boolean hits(double px, double py, double pz) {
            for (int x = (int) Math.floor(px - .3); x <= (int) Math.floor(px + .3); x++)
                for (int z = (int) Math.floor(pz - .3); z <= (int) Math.floor(pz + .3); z++)
                    for (int y = (int) Math.floor(py); y <= (int) Math.floor(py + .6); y++) if (block(x, y, z)) return true;
            return false;
        }
        boolean covered(double x, double y, double z, int up) {
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z), y0 = (int) Math.floor(y + .61);
            for (int yy = y0; yy <= y0 + up; yy++) if (block(bx, yy, bz)) return true;
            return false;
        }
        @Override public double cover(Vec3 b) {
            int bx = (int) Math.floor(b.x()), bz = (int) Math.floor(b.z()), y0 = (int) Math.floor(b.y() + .61);
            for (int yy = y0; yy <= y0 + 8; yy++) if (block(bx, yy, bz)) return yy;
            return Double.POSITIVE_INFINITY;
        }
        @Override public double exit(Vec3 b, double prefer) {
            double bestD = Double.POSITIVE_INFINITY, best = Double.NaN;
            for (double o : new double[]{0, 45, -45, 90, -90, 135, -135, 180}) {
                Vec3 d = Ballistics.direction(prefer + o, 0);
                for (double s = 2; s <= 24 && s < bestD; s += 2) {
                    double x = b.x() + d.x() * s, z = b.z() + d.z() * s;
                    if (hits(x, b.y(), z)) break;
                    if (!covered(x, b.y(), z, 6) && !covered(x + d.x() * 1.5, b.y(), z + d.z() * 1.5, 6)) { bestD = s; best = prefer + o; break; }
                }
            }
            return best;
        }
    }

    /** 冻住以后的回头要的两样也报：前面下面有没有方块（同宿主：脚下起沿航向每 3 格一列、48 格，往下到 H − 40）、身上的烟花 */
    static final class VoidDeck extends Deck {
        VoidDeck(int r) { super(0, 1); solid.clear(); for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) solid.add(key(x, H, z)); }
        @Override public boolean voidAhead(Vec3 b, double yaw) {
            Vec3 d = Ballistics.direction(yaw, 0);
            for (int s = 0; s <= 48; s += 3) {
                int bx = (int) Math.floor(b.x() + d.x() * s), bz = (int) Math.floor(b.z() + d.z() * s);
                for (int y = (int) Math.floor(b.y()); y >= H - 40; y--) if (block(bx, y, bz)) return false;
            }
            return true;
        }
        @Override public int fireworks() { return fuel; }
    }

    record Run(int ticks, boolean landed, double turns, int rockets, int goArounds, double miss, double vy) {}

    /** 排查用：不为 null 时每 4 tick 记一行（位置、速度、段、转角、航向、俯仰、烟花） */
    static StringBuilder TRACE;
    static Run fly(Deck deck, Vec3 start, Vec3 vel, Vec3 site) { return fly(deck, start, vel, site, new NetPilot(), false); }

    /** 最大 |累计转角|（度），fly 每 tick 更新：硬上限的检查用 */
    static double maxTurned;

    /** expire = 第 0 tick 起就是 fallback 用完 FINAL（航向冻住）的那一刻 */
    static Run fly(Deck deck, Vec3 start, Vec3 vel, Vec3 site, NetPilot pilot, boolean expire) {
        double[] p = {start.x(), start.y(), start.z()}, v = {vel.x(), vel.y(), vel.z()};
        double yaw = Ballistics.yawTo(vel.x(), vel.z()), pitch = 0, turns = 0, lastH = Double.NaN;
        if (!expire) yaw = 0;
        int boost = 0, rockets = 0;
        long lastRocket = -99;
        if (expire) pilot.expire(0);
        maxTurned = 0;
        for (int t = 0; t < 400; t++) {
            var s = pilot.tick(t, new Vec3(p[0], p[1], p[2]), new Vec3(v[0], v[1], v[2]), yaw, site, boost, deck);
            if (TRACE != null && t % 4 == 0) TRACE.append(String.format(java.util.Locale.ROOT, "%n t%d p %.1f %.1f %.1f v %.2f %.2f %.2f %s fb %b turned %.0f yaw %.0f->%.0f pitch %.0f rk %b boost %d cover %.1f",
                    t, p[0], p[1], p[2], v[0], v[1], v[2], s.phase(), pilot.fallback(), pilot.turned(), yaw, s.yaw(), s.pitch(), s.rocket(), boost, deck.cover(new Vec3(p[0], p[1], p[2]))));
            double dy = Angles.wrap(s.yaw() - yaw);
            yaw += Math.max(-75, Math.min(75, dy));
            pitch += Math.max(-75, Math.min(75, s.pitch() - pitch));
            maxTurned = Math.max(maxTurned, Math.abs(pilot.turned()));
            if (s.rocket() && boost == 0 && t - lastRocket >= 12 && deck.fuel > 0) { boost = 25; lastRocket = t; rockets++; if (deck.fuel != Integer.MAX_VALUE) deck.fuel--; }
            Ballistics.glideStep(v, yaw, pitch);
            double nx = p[0] + v[0], ny = p[1] + v[1], nz = p[2] + v[2];
            boolean landed = false;
            if (deck.hits(nx, ny, nz)) {
                if (!deck.hits(nx, p[1], nz)) {
                    if (v[1] < 0) { landed = true; ny = Math.floor(ny) + 1; } else ny = p[1];
                    v[1] = 0;
                } else { nx = p[0]; nz = p[2]; v[0] = v[2] = 0; }
            }
            double lvy = v[1];
            p[0] = nx; p[1] = ny; p[2] = nz;
            if (!landed && boost > 0 && t > lastRocket) { Ballistics.fireworkStep(v, Ballistics.direction(yaw, pitch)); boost--; }
            double hv = Math.hypot(v[0], v[2]);
            if (hv > 0.05) {
                double h = Math.atan2(v[2], v[0]);
                if (!Double.isNaN(lastH)) turns += ((h - lastH + Math.PI * 3) % (Math.PI * 2)) - Math.PI;
                lastH = h;
            }
            if (landed) return new Run(t, Math.abs(p[1] - (H + 1)) < .01, Math.abs(turns) / (Math.PI * 2), rockets, pilot.goArounds(),
                    Math.hypot(p[0] - site.x(), p[2] - site.z()), lvy);
            if (p[1] < H - 40) break;
        }
        return new Run(400, false, Math.abs(turns) / (Math.PI * 2), rockets, pilot.goArounds(), Double.NaN, 0);
    }

    /** 四类起点各 SEEDS 个种子：台底下、台边下方、落点上空（录像里在首领上空 6 格绕的那种）、从 5 × 5 小平台边上被击飞（AC-END-19 的击飞参数） */
    @Test void flyersFromUnderBesideAndAboveTheDeckLandWithoutCircling() {
        final int SEEDS = 120;
        int n = 0, bad = 0, worstTicks = 0, worstRockets = 0, worstGo = 0;
        double worstTurns = 0;
        StringBuilder why = new StringBuilder();
        for (int kind = 0; kind < 4; kind++) for (int seed = 0; seed < SEEDS; seed++) {
            Random r = new Random(seed * 31L + kind);
            Deck deck = kind == 3 ? Deck.small() : new Deck(seed, 0.1 + 0.3 * r.nextDouble());
            Vec3 site = kind == 3 ? new Vec3(2.5, H + 1, 0.5) : null;
            while (site == null) {
                int x = r.nextInt(17) - 8, z = r.nextInt(17) - 8;
                double d = Math.hypot(x, z);
                if (d >= 2 && d <= 8 && deck.block(x, H, z)) { site = new Vec3(x + .5, H + 1, z + .5); break; }
            }
            Vec3 start, vel = new Vec3(r.nextDouble() * .4 - .2, -.2 - .5 * r.nextDouble(), r.nextDouble() * .4 - .2);
            if (kind == 3) {
                double a = Math.toRadians(-60 + 120 * r.nextDouble()), sp = 4 / (1.5 + 5.2 * r.nextDouble());
                start = new Vec3(3.0, H + 1, 0.5);
                vel = new Vec3(Math.cos(a) * sp, r.nextDouble() < .75 ? 0.2 : 0.6 + 0.6 * r.nextDouble(), Math.sin(a) * sp);
            } else if (kind == 0) start = new Vec3(r.nextDouble() * 20 - 10, H - 1.6 - 3.4 * r.nextDouble(), r.nextDouble() * 14 - 7);
            else if (kind == 1) start = new Vec3((r.nextBoolean() ? 1 : -1) * (15 + 3 * r.nextDouble()), H - 5 * r.nextDouble(), r.nextDouble() * 16 - 8);
            else {
                double a = r.nextDouble() * Math.PI * 2, d = 6 * r.nextDouble(), hv = .3 + .6 * r.nextDouble(), b = r.nextDouble() * Math.PI * 2;
                start = new Vec3(site.x() + Math.cos(a) * d, H + 1 + 4 + 5 * r.nextDouble(), site.z() + Math.sin(a) * d);
                vel = new Vec3(Math.cos(b) * hv, -.3 + .4 * r.nextDouble(), Math.sin(b) * hv);
            }
            Run run = fly(deck, start, vel, site);
            n++;
            worstTurns = Math.max(worstTurns, run.turns());
            worstTicks = Math.max(worstTicks, run.ticks());
            worstRockets = Math.max(worstRockets, run.rockets());
            worstGo = Math.max(worstGo, run.goArounds());
            if (!run.landed()) worstTicks = 999;
            boolean ok = run.landed() && run.ticks() <= 160 && run.turns() < 1.5 && run.goArounds() <= 2 && run.rockets() <= 3;
            if (!ok) { bad++; if (why.length() < 6000) why.append(String.format(java.util.Locale.ROOT, "%n kind %d seed %d: %s", kind, seed, run)); }
        }
        System.out.println("NetPilot sim misses:" + why);
        System.out.printf(java.util.Locale.ROOT, "NetPilot sim: %d flights, %d bad, worst ticks %d, turns %.2f, rockets %d, go-arounds %d%n", n, bad, worstTicks, worstTurns, worstRockets, worstGo);
        // 每一次都要过：转角 < 2 圈（HARD_TURN 是驾驶里的不变量，速度方向的滞后只多几十度）、都落到台上、≤ 300 tick、复飞 ≤ 2
        assertTrue(worstTurns < 2, "no flight may circle: " + worstTurns + why);
        assertTrue(worstTicks <= 300, "every flight lands within 300 ticks: " + worstTicks + why);
        assertTrue(worstGo <= NetPilot.MAX_GO, "go-arounds " + worstGo);
    }

    /** 1 × 1 柱顶：几乎落不上去（滑翔下降角 6–12°、转弯半径 10 格上下），驾驶用完复飞、进 fallback、冻住航向——无论落没落上，转角都 < 2 圈 */
    @Test void aPillarTopTooSmallToHitStillNeverMakesTheFlyerCircle() {
        Deck deck = Deck.square(0);
        Vec3 site = new Vec3(0.5, H + 1, 0.5);
        int landed = 0;
        double worst = 0;
        for (int seed = 0; seed < 60; seed++) {
            Random r = new Random(seed);
            double a = r.nextDouble() * Math.PI * 2, hv = .4 + .8 * r.nextDouble(), b = r.nextDouble() * Math.PI * 2;
            Vec3 start = new Vec3(Math.cos(a) * (4 + 10 * r.nextDouble()), H + 1 + 2 + 8 * r.nextDouble(), Math.sin(a) * (4 + 10 * r.nextDouble()));
            Run run = fly(deck, start, new Vec3(Math.cos(b) * hv, -.2, Math.sin(b) * hv), site);
            if (run.landed()) landed++;
            worst = Math.max(worst, run.turns());
        }
        System.out.printf(java.util.Locale.ROOT, "NetPilot pillar: 60 flights, %d landed, worst turns %.2f%n", landed, worst);
        assertTrue(worst < 2, "worst " + worst);
    }

    /** fallback 里冻住以后一律照航向直飞：要它绕回落点也不转 */
    @Test void afterFinalTheHeadingIsFrozen() {
        NetPilot pilot = new NetPilot();
        Deck open = Deck.square(0);
        Vec3 site = new Vec3(0.5, H + 1, 0.5);
        pilot.tick(0, new Vec3(30, H + 6, 0.5), new Vec3(0.8, 0, 0), -90, site, 0, open);
        pilot.giveUp();
        var s = pilot.tick(NetPilot.FINAL + 5, new Vec3(40, H + 6, 0.5), new Vec3(0.8, -0.1, 0), -90, site, 0, open);
        assertEquals(Ballistics.yawTo(0.8, 0), s.yaw(), 1e-9, "frozen: straight on, the site behind is not chased");
        assertFalse(s.rocket());
    }

    /**
     * 冻住以后在虚空上（作者 11-15）：从 5 × 5 小平台外 8–30 格、往外飞、比台面低 3 格到高 10 格，冻住的那一刻起算——每一次都要转回去落到台上，
     * 速度方向累计 < 1.5 圈（只转一次回头）、≤ 300 tick
     */
    @Test void frozenOverTheVoidTurnsBackOnceWithRocketsAndLands() {
        int bad = 0, worstTicks = 0, worstRockets = 0;
        double worstTurns = 0;
        StringBuilder why = new StringBuilder();
        Vec3 site = new Vec3(0.5, H + 1, 0.5);
        for (int seed = 0; seed < 120; seed++) {
            Random r = new Random(seed * 7919L + 3);
            double a = r.nextDouble() * Math.PI * 2, dist = 8 + 22 * r.nextDouble(), away = a + Math.toRadians(-70 + 140 * r.nextDouble()), hv = .5 + .7 * r.nextDouble();
            Vec3 start = new Vec3(Math.cos(a) * dist, H + 1 - 3 + 13 * r.nextDouble(), Math.sin(a) * dist);
            Vec3 vel = new Vec3(Math.cos(away) * hv, -.3 + .4 * r.nextDouble(), Math.sin(away) * hv);
            Run run = fly(new VoidDeck(2), start, vel, site, new NetPilot(), true);
            worstTurns = Math.max(worstTurns, run.turns());
            worstTicks = Math.max(worstTicks, run.landed() ? run.ticks() : 999);
            worstRockets = Math.max(worstRockets, run.rockets());
            if (!run.landed() || run.turns() >= 1.5 || run.ticks() > 300) { bad++; if (why.length() < 6000) why.append(String.format(java.util.Locale.ROOT, "%n seed %d: %s", seed, run)); }
        }
        System.out.printf(java.util.Locale.ROOT, "NetPilot frozen over the void: 120 flights, %d bad, worst ticks %d, turns %.2f, rockets %d%s%n", bad, worstTicks, worstTurns, worstRockets, why);
        assertEquals(0, bad, "every frozen flyer over the void turns back once and lands: " + why);
    }

    @Test void frozenWithoutRocketsKeepsGlidingStraight() {
        Vec3 site = new Vec3(0.5, H + 1, 0.5);
        VoidDeck deck = new VoidDeck(2);
        deck.fuel = 0;
        NetPilot pilot = new NetPilot();
        pilot.expire(0);
        var s = pilot.tick(1, new Vec3(20, H + 6, 0.5), new Vec3(0.8, -0.1, 0), -90, site, 0, deck);
        assertEquals(Ballistics.yawTo(0.8, 0), s.yaw(), 1e-9);
        assertFalse(s.rocket());
        assertEquals(0, pilot.home());
    }

    /** 回头那一转受硬上限管：累计转角已经 +620° 时，近的那边（再往 + 转 150°）不许走，从另一边绕回去，|累计转角| 始终 < 720° */
    @Test void theTurnBackObeysTheHardTurnInvariant() {
        NetPilot pilot = new NetPilot();
        double h0 = 0;
        for (int t = -200; t < -138; t++) {
            Vec3 d = Ballistics.direction(h0 + (t + 200) * 10, 0);
            pilot.track(t, new Vec3(d.x(), -.1, d.z()), 0);
        }
        assertTrue(pilot.turned() > 600, "preloaded " + pilot.turned());
        // 起飞时的速度方向接着预载的最后一个航向（不然第一 tick 的航向跳变也记进累计转角）；落点在它 +150°（近的那边是继续往 + 转）
        double head = h0 + 61 * 10, sign = Math.signum(pilot.turned());
        Vec3 toSite = Ballistics.direction(head + sign * 150, 0), dir = Ballistics.direction(head, 0);
        Vec3 site = new Vec3(0.5, H + 1, 0.5), start = new Vec3(site.x() - toSite.x() * 20, H + 5, site.z() - toSite.z() * 20);
        Run run = fly(new VoidDeck(2), start, new Vec3(dir.x() * .9, -.1, dir.z() * .9), site, pilot, true);
        System.out.printf(java.util.Locale.ROOT, "NetPilot turn-back at the hard cap: %s, max |turned| %.0f%n", run, maxTurned);
        assertTrue(maxTurned < 720, "max |turned| " + maxTurned);
        assertTrue(run.landed(), run.toString());
    }

    @Test void attachedRocketCannotReverseAnEarlierTouchdown() {
        double first = NetPilot.touchdown(1, -.19, .10, -10, 0, 8);
        assertEquals(.604925, first, 1e-5);
        assertEquals(first, NetPilot.touchdown(1, -.19, .10, -10, 1, 8), 1e-9);
        assertTrue(Double.isFinite(NetPilot.touchdown(1, -.19, .20, -10, 0, 8)));
        assertTrue(Double.isNaN(NetPilot.touchdown(1, -.19, .20, -10, 1, 8)));
    }

    @Test void touchdownWindowIsBoundedAndNearTheGlidePhysics() {
        // 落点上方 4 格、水平 1.0：滑翔下降角只有 6–12°，平飞落到 4 格下要 20–40 格，压头更远
        double[] w = NetPilot.window(1.0, -0.1, 4, 0, 80);
        assertNotNull(w);
        assertTrue(w[0] > 10 && w[1] < 80, java.util.Arrays.toString(w));
        // 已经在那一层之下：落不到
        assertNull(NetPilot.window(1.0, 0.2, -1, 0, 80));
    }

    @Test void underAnOverhangTheExitHeadingIsCommittedOnceAndHeld() {
        Deck deck = new Deck(7, 0);
        NetPilot pilot = new NetPilot();
        Vec3 site = new Vec3(3.5, H + 1, 3.5);
        double first = Double.NaN;
        for (int t = 0; t < 5; t++) {
            var s = pilot.tick(t, new Vec3(0.5, H - 3, 0.5), new Vec3(0.2, -0.3, 0), 0, site, 0, deck);
            assertEquals(NetPilot.Phase.CLEAR, s.phase());
            if (t == 0) first = s.yaw();
            else assertEquals(first, s.yaw(), 1e-9, "the exit heading is chosen once, not re-picked every tick");
            assertTrue(s.pitch() > -10, "no climbing into the underside");
        }
    }
}
