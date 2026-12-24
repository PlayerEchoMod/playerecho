package io.github.noncontextual.playerecho.brain.skill.web;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.data.TierDistribution;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.assign.ChoiceDraw;
import io.github.noncontextual.playerecho.brain.assign.DefenceDraw;
import io.github.noncontextual.playerecho.brain.assign.DescendDraw;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 放网（design/web_play.md §4–§7）：落点推演（WebPredict）、执行器（WebPlacer：选网 → 转头 → 准星对上才右键 → 看见网 → 切回）、
 * 打中之后网落点（WebPlay：只在交战、每刀一判、档 ≥ 2、冷却）、用网拉开（WebGap：档 1 只避险、档 2 起回血、偏好、放哪一格）
 */
class WebPlayTest {
    static final SkillDef DEF = ContentRegistry.get().skill("webPlay");
    static final TierTable TIERS = t -> DEF.tier(String.valueOf(t));

    /** 平地：y < 0 实心，其余空气；walls 里的格实心 */
    static class Flat implements BlockGrid {
        final java.util.Set<Long> walls = new java.util.HashSet<>();

        @Override
        public int cell(int x, int y, int z) {
            if (y < 0 || walls.contains(key(x, y, z))) return Cell.SOLID;
            return Cell.OPEN;
        }

        @Override
        public int breakTicks(int x, int y, int z) {
            return NO_BREAK;
        }

        @Override
        public boolean hasBlocks() {
            return false;
        }
    }

    static long key(int x, int y, int z) {
        return ((long) x & 0xFFFFF) << 40 | ((long) y & 0xFFFFF) << 20 | ((long) z & 0xFFFFF);
    }

    /** 假的放块探针：y &lt; 0 实心；网的格在 webs；face = 目标格地面中心（离眼 ≤ reach）；aimed = 测试说准星对上了 */
    static class Probe implements PlaceProbe {
        final Map<Long, Integer> cells = new HashMap<>();
        boolean allowed = true, aimed;
        double reach = 4.35;
        int faces, clicksInto;

        @Override
        public int cell(int x, int y, int z) {
            if (y < 0) return BLOCKED;
            return cells.getOrDefault(key(x, y, z), EMPTY);
        }

        @Override
        public Vec3 face(int x, int y, int z, Vec3 eye) {
            faces++;
            Vec3 at = new Vec3(x + 0.5, y, z + 0.5);
            int below = cell(x, y - 1, z);
            return (below == BLOCKED || below == WEB) && at.sub(eye).length() <= reach ? at : null;
        }

        @Override
        public boolean placesNow(int x, int y, int z) {
            return aimed;
        }

        @Override
        public boolean placeAllowed() {
            return allowed;
        }
    }

    static ResolvedProfile prof(int tier) {
        ContentRegistry reg = ContentRegistry.get();
        long seed = 21;
        ResolvedProfile p = ChoiceDraw.draw(DefenceDraw.apply(GaitDraw.draw(DescendDraw.draw(HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed),
                TierDistribution.skillSpec(reg), seed), Rng.seeded(seed ^ DescendDraw.SEED)), Rng.seeded(seed ^ GaitDraw.SEED))), seed).profile();
        p.override("tier.webPlace", tier);
        p.override("webPlay.use", 1);
        p.override("webPlay.hit", 1);
        p.override("webPlay.gap", 1);
        p.override("webPlay.cooldown", 140);
        return p;
    }

    static Snapshot self() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.need = Need.FIGHT;
        s.inv.selected = 0;
        s.inv.hotbarItems[0] = "minecraft:diamond_sword";
        s.inv.hotbarItems[6] = ItemIds.COBWEB;
        s.inv.slots.put(ItemIds.COBWEB, 6);
        s.inv.counts.put(ItemIds.COBWEB, 8);
        // 拉开之后有事可做（sword_092 D1）：带金苹果
        s.inv.slots.put("#heal", 2);
        s.inv.counts.put("minecraft:golden_apple", 8);
        return s;
    }

    static Snapshot.EnemyView foe(Snapshot s, Vec3 at, Vec3 vel, boolean onGround) {
        s.targets.clear();
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.pos = at;
        e.eye = at.add(new Vec3(0, 1.62, 0));
        e.estVel = vel;
        e.onGround = onGround;
        e.visible = true;
        e.dist = at.sub(s.self.pos).length();
        s.targets.add(e);
        return e;
    }

    // ---------------- WebPredict ----------------

    @Test
    void predictsAKnockbackLandingOnFlatGround() {
        Flat g = new Flat();
        WebPredict.Landing l = WebPredict.land(new Vec3(2.5, 0.2, 0.5), new Vec3(0.6, 0.3, 0), false, g);
        assertNotNull(l);
        // 同一套原版空中运动手算：位移先，再 vy = (vy − 0.08) × 0.98、水平 × 0.91，脚 ≤ 地面 0 落地
        double x = 2.5, y = 0.2, vx = 0.6, vy = 0.3;
        int k = 0;
        while (true) {
            k++;
            double ny = y + vy, nx = x + vx;
            if (vy <= 0 && ny <= 0) {
                x = nx;
                break;
            }
            x = nx;
            y = ny;
            vy = (vy - 0.08) * 0.98;
            vx *= 0.91;
        }
        assertEquals(k, l.ticks());
        assertEquals((int) Math.floor(x), l.x());
        assertEquals(0, l.y());
        assertEquals(0, l.z());
        assertTrue(l.x() >= 5, "a sprint knockback carries the target several blocks: " + l);
    }

    @Test
    void onTheGroundLandsWhereItStands() {
        WebPredict.Landing l = WebPredict.land(new Vec3(3.4, 0, -1.2), Vec3.ZERO, true, new Flat());
        assertEquals(new WebPredict.Landing(new Vec3(3.4, 0, -1.2), 3, 0, -2, 0), l);
    }

    @Test
    void aWallStopsTheHorizontalFlight() {
        Flat g = new Flat();
        for (int y = 0; y < 4; y++) g.walls.add(key(4, y, 0));
        WebPredict.Landing l = WebPredict.land(new Vec3(2.5, 0.2, 0.5), new Vec3(0.8, 0.3, 0), false, g);
        assertNotNull(l);
        assertEquals(3, l.x(), "lands in front of the wall: " + l);
    }

    @Test
    void noGroundNoLanding() {
        BlockGrid air = new Flat() {
            @Override
            public int cell(int x, int y, int z) {
                return Cell.OPEN;
            }
        };
        assertNull(WebPredict.land(new Vec3(0, 10, 0), new Vec3(0.3, 0, 0), false, air));
    }

    // ---------------- WebPlacer ----------------

    @Test
    void placerSelectsAimsClicksConfirmsAndRestores() {
        Snapshot s = self();
        Probe pr = new Probe();
        WebPlacer w = new WebPlacer();
        SkillRun run = new SkillRun(new WebPlay(pr, Flat::new, TIERS, null), null, Band.ESCAPE, 0, 0, null);
        w.start(s, 2, 0, 0, false, 0, 20, null, 100);
        List<Intent> out = new ArrayList<>();
        // 第 1 tick：手上还是剑 → 选网、看点击面、不右键
        assertTrue(w.tick(s, run, out::add, pr));
        Intent first = out.get(0);
        assertEquals(ItemIds.COBWEB, first.get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, first.get(Channel.MOUSE_R));
        assertEquals(Move.NONE, first.get(Channel.MOVE_PLANAR));
        // 网选上了、准星对上 → 右键
        s.tick = 1;
        s.inv.selected = 6;
        pr.aimed = true;
        out.clear();
        w.tick(s, run, out::add, pr);
        assertEquals(Button.CLICK, out.get(0).get(Channel.MOUSE_R));
        // 下一 tick 看见网：放下，切回剑那一格
        s.tick = 2;
        pr.cells.put(key(2, 0, 0), PlaceProbe.WEB);
        out.clear();
        w.tick(s, run, out::add, pr);
        assertTrue(w.placed());
        assertEquals(new HotbarSlot(0), out.get(0).get(Channel.HOTBAR));
        s.tick = 3;
        s.inv.selected = 0;
        out.clear();
        assertFalse(w.tick(s, run, out::add, pr));
        assertEquals(WebPlacer.State.DONE, w.state());
    }

    @Test
    void placerDoesNotClickUntilTheCrosshairPlacesIntoTheCell() {
        Snapshot s = self();
        s.inv.selected = 6;
        Probe pr = new Probe();
        WebPlacer w = new WebPlacer();
        SkillRun run = new SkillRun(new WebPlay(pr, Flat::new, TIERS, null), null, Band.ESCAPE, 0, 0, null);
        w.start(s, 2, 0, 0, false, 0, 10, null, 100);
        List<Intent> out = new ArrayList<>();
        for (int t = 0; t <= 11 && w.aiming(); t++) {
            s.tick = t;
            w.tick(s, run, out::add, pr);
        }
        for (Intent i : out) assertNotEquals(Button.CLICK, i.get(Channel.MOUSE_R));
        assertFalse(w.placed());
        assertEquals("notAimed", w.why());
    }

    @Test
    void placerFailsWithoutPermissionAndWalksWhenOutOfReach() {
        Snapshot s = self();
        Probe pr = new Probe();
        pr.allowed = false;
        WebPlacer w = new WebPlacer();
        SkillRun run = new SkillRun(new WebPlay(pr, Flat::new, TIERS, null), null, Band.ESCAPE, 0, 0, null);
        w.start(s, 2, 0, 0, false, 0, 10, null, 100);
        w.tick(s, run, i -> {}, pr);
        assertFalse(w.placed());
        assertEquals("noPermission", w.why());
        // 够不着（7 格）、approach：朝它走，不疾跑
        pr.allowed = true;
        WebPlacer far = new WebPlacer();
        far.start(s, 7, 0, 0, true, 1.6, 20, null, 100);
        List<Intent> out = new ArrayList<>();
        far.tick(s, run, out::add, pr);
        assertEquals(new Move(1, 0), out.get(0).get(Channel.MOVE_PLANAR));
        assertEquals(Boolean.FALSE, out.get(0).get(Channel.SPRINT));
    }

    // ---------------- WebPlay（W-A） ----------------

    static final class Log implements WebPlay.Listener {
        final List<String> events = new ArrayList<>();

        @Override
        public void started(long tick, String use, int x, int y, int z, int landTicks) {
            events.add("start " + use + " " + x + "," + y + "," + z);
        }

        @Override
        public void ended(long tick, String use, boolean placed, String why, int x, int y, int z) {
            events.add("end " + placed + " " + why);
        }

        @Override
        public void rolled(long tick, boolean go) {
            events.add("roll " + go);
        }
    }

    /** 打中（report）之后一 tick 目标腾空背离我飞开；跑 n tick */
    static Log hitAndFly(int tier, Need need, int n) {
        Snapshot s = self();
        s.need = need;
        Probe pr = new Probe();
        Log log = new Log();
        WebPlay wp = new WebPlay(pr, Flat::new, TIERS, log);
        SkillRun run = wp.start(new SkillContext(s, null, null, prof(tier), null, Rng.seeded(1)));
        SkillContext c = new SkillContext(s, null, null, prof(tier), null, Rng.seeded(1));
        for (int t = 0; t < n; t++) {
            s.tick = t;
            s.report.reset();
            if (t == 0) {
                foe(s, new Vec3(2.5, 0, 0.5), Vec3.ZERO, true);
                s.report.hitEntity = true;
                s.report.hitId = 7;
            } else foe(s, new Vec3(2.5 + 0.5 * t, Math.max(0, 0.3 * t - 0.05 * t * t), 0.5), new Vec3(0.5, 0.2, 0), false);
            wp.tick(run, c, i -> {});
        }
        return log;
    }

    @Test
    void tierThreeWebsTheLandingAfterAKnockbackHit() {
        Log log = hitAndFly(3, Need.FIGHT, 3);
        assertTrue(log.events.contains("roll true"), log.events.toString());
        assertTrue(log.events.stream().anyMatch(e -> e.startsWith("start hit")), log.events.toString());
    }

    @Test
    void tiersBelowTwoAndOtherNeedsNeverHitWeb() {
        for (int tier : new int[]{0, 1}) assertTrue(hitAndFly(tier, Need.FIGHT, 4).events.isEmpty(), "tier " + tier);
        assertTrue(hitAndFly(3, Need.HEAL, 4).events.isEmpty(), "only while fighting");
    }

    @Test
    void tierTableGatesTheUses() {
        WebPlay wp = new WebPlay(new Probe(), Flat::new, TIERS, null);
        WebGap gap = new WebGap(new Probe(), TIERS);
        for (int t = 0; t <= 3; t++) {
            ResolvedProfile p = prof(t);
            assertEquals(t >= 3, wp.can(p, "hit"), "hit tier " + t);
            assertEquals(t >= 3, gap.tier(p) > 0, "gap tier " + t);
            assertEquals(t >= 3, wp.can(p, "heal"), "heal tier " + t);
        }
        // 每兵 use = 0：不放（偏好 0）
        ResolvedProfile none = prof(3);
        none.override("webPlay.use", 0);
        assertEquals(0, gap.preference(none), 1e-9);
        assertEquals(1, gap.preference(prof(3)), 1e-9);
    }

    // ---------------- WebGap（W-B） ----------------

    @Test
    void gapWebsTheChasersFeetOrTheLineBetween() {
        Snapshot s = self();
        Probe pr = new Probe();
        WebGap g = new WebGap(pr, TIERS);
        foe(s, new Vec3(3.3, 0, 0.4), Vec3.ZERO, true);
        assertArrayEquals(new int[]{3, 0, 0}, g.pick(s, s.target(), prof(3)));
        // 它脚下够不着（离眼 > reach）：退到线上离我 2.5 格那一格
        s.tick = 10;
        foe(s, new Vec3(5.4, 0, 0.4), Vec3.ZERO, true);
        assertArrayEquals(new int[]{2, 0, 0}, g.pick(s, s.target(), prof(3)));
        // P-109（作者 11-13「预判对面走位点」）：它朝我走来 → 网放在网出现时它会踩的那一格（脚格是 4，预判到 3），不是此刻的脚格
        s.tick = 20;
        foe(s, new Vec3(4.5, 0, 0.4), new Vec3(-0.2, 0, 0), true);
        assertArrayEquals(new int[]{3, 0, 0}, g.pick(s, s.target(), prof(3)));
        // 它已经在网里：不再用网拉开
        s.target().webFeet = true;
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(1));
        assertFalse(g.feasible(c, Need.AVOID));
    }

    /** 档表 enclose 开（缺省全关，design §11）：网上追兵脚格后接着网它的头格（点脚格那张网的顶面）；关着只网脚格 */
    @Test
    void encloseFollowsTheTierTable() {
        for (int on : new int[]{0, 1}) {
            int tier = 3;
            TierTable tiers = t -> {
                var row = DEF.tier(String.valueOf(t));
                return new io.github.noncontextual.playerecho.brain.data.ProfParams() {
                    @Override
                    public int tier() {
                        return row.tier();
                    }

                    @Override
                    public String method() {
                        return row.method();
                    }

                    @Override
                    public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
                        return row.dist(key);
                    }

                    @Override
                    public double num(String key, double fallback) {
                        return key.equals("enclose") ? on : row.num(key, fallback);
                    }
                };
            };
            Snapshot s = self();
            s.need = Need.AVOID;
            Probe pr = new Probe() {
                @Override
                public Vec3 face(int x, int y, int z, Vec3 eye) {
                    // 头格：下面是网也算有面
                    if (cell(x, y - 1, z) == WEB) return new Vec3(x + 0.5, y, z + 0.5);
                    return super.face(x, y, z, eye);
                }
            };
            WebGap g = new WebGap(pr, tiers);
            Log log = new Log();
            g.listener(log);
            foe(s, new Vec3(2.5, 0, 0.5), Vec3.ZERO, true);
            SkillContext c = new SkillContext(s, null, null, prof(tier), null, Rng.seeded(1));
            SkillRun run = g.start(c);
            s.inv.selected = 6;
            pr.aimed = true;
            io.github.noncontextual.playerecho.brain.skill.Status st = io.github.noncontextual.playerecho.brain.skill.Status.RUNNING;
            for (int t = 0; t < 12 && st == io.github.noncontextual.playerecho.brain.skill.Status.RUNNING; t++) {
                s.tick = t;
                st = g.tick(run, c, i -> {});
                // 点了之后下一 tick 那一格出现网
                if (t == 0) pr.cells.put(key(2, 0, 0), PlaceProbe.WEB);
                if (t == 2) pr.cells.put(key(2, 1, 0), PlaceProbe.WEB);
            }
            assertEquals(io.github.noncontextual.playerecho.brain.skill.Status.SUCCESS, st, log.events.toString());
            assertEquals(on == 1, log.events.stream().anyMatch(e -> e.startsWith("start enclose 2,1,0")), "enclose " + on + ": " + log.events);
        }
    }

    @Test
    void gapOnlyAvailableAtTierThree() {
        Snapshot s = self();
        s.self.hp = 8;
        foe(s, new Vec3(3.3, 0, 0.4), Vec3.ZERO, true);
        WebGap g = new WebGap(new Probe(), TIERS);
        for (int t : new int[]{0, 1, 2}) {
            SkillContext c = new SkillContext(s, null, null, prof(t), null, Rng.seeded(1));
            assertFalse(g.feasible(c, Need.AVOID), "tier " + t + " must not web-gap on avoid");
            assertFalse(g.feasible(c, Need.HEAL), "tier " + t + " must not web-gap on heal");
        }
        SkillContext three = new SkillContext(s, null, null, prof(3), null, Rng.seeded(1));
        assertTrue(g.feasible(three, Need.AVOID));
        assertTrue(g.feasible(three, Need.HEAL));
    }

    /** 抽水反制（VexBot WebDrain）：对手在网里且身旁有水源、我方快捷栏有空桶 → 切空桶瞄准水源右键抽走 */
    @Test
    void drainTimeoutDoesNotRearmOnTheSameTick() {
        Snapshot s = self();
        s.need = Need.FIGHT;
        s.inv.slots.put(ItemIds.BUCKET, 6);
        foe(s, new Vec3(3.0, 0, 0.5), Vec3.ZERO, true);
        s.target().webFeet = true;
        WebPlay wp = new WebPlay(new Probe() {
            @Override public Vec3 drainSpot(Vec3 pos, Vec3 eye) { return new Vec3(3.5, 1.5, 0.5); }
        }, Flat::new, TIERS, null);
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(2));
        SkillRun run = wp.start(c);
        List<Intent> out = new ArrayList<>();
        s.tick = 10;
        wp.tick(run, c, out::add);
        assertFalse(out.isEmpty());
        out.clear();
        s.tick += 5;
        wp.tick(run, c, out::add);
        assertTrue(out.stream().noneMatch(i -> new HotbarSlot(6).equals(i.get(Channel.HOTBAR))));
        s.tick += WebPlay.DRAIN_COOLDOWN;
        wp.tick(run, c, out::add);
        assertTrue(out.stream().anyMatch(i -> new HotbarSlot(6).equals(i.get(Channel.HOTBAR))));
    }

    @Test
    void webDrainScoopsWaterFromWebbedEnemy() {
        Snapshot s = self();
        s.need = Need.FIGHT;
        s.inv.slots.put(ItemIds.BUCKET, 6);
        foe(s, new Vec3(3.0, 0, 0.5), Vec3.ZERO, true);
        s.target().webFeet = true;
        Vec3 water = new Vec3(3.5, 1.5, 0.5);
        Probe pr = new Probe() {
            @Override public Vec3 drainSpot(Vec3 pos, Vec3 eye) { return water; }
        };
        WebPlay wp = new WebPlay(pr, Flat::new, TIERS, null);
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(2));
        SkillRun run = wp.start(c);
        List<Intent> out = new ArrayList<>();
        s.tick = 10;
        wp.tick(run, c, out::add);
        assertTrue(out.stream().anyMatch(i -> new HotbarSlot(6).equals(i.get(Channel.HOTBAR))), "切到空桶格");
        out.clear();
        s.tick = 11;
        s.inv.selected = 6;
        wp.tick(run, c, out::add);
        assertEquals(1, wp.drained, "右键抽走对手用来冲网的水源");
        assertTrue(out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK));
    }

    /** 双层叠网：对手脚已在网中、头格空着 → 补头顶 y+1 那一格 */
    @Test
    void doubleLayerPlacesHeadWebWhenEnemyFootWebbed() {
        Snapshot s = self();
        s.need = Need.FIGHT;
        s.inv.slots.put(ItemIds.COBWEB, 4);
        foe(s, new Vec3(3.0, 0, 0.5), Vec3.ZERO, true);
        s.target().webFeet = true;
        s.target().webHead = false;
        Probe pr = new Probe();
        pr.cells.put(key(3, 0, 0), PlaceProbe.WEB);
        Log log = new Log();
        WebPlay wp = new WebPlay(pr, Flat::new, TIERS, log);
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(3));
        SkillRun run = wp.start(c);
        s.tick = 10;
        wp.tick(run, c, i -> {});
        assertTrue(log.events.stream().anyMatch(e -> e.startsWith("start double 3,1,0")), log.events.toString());
    }

    @Test void healCancelsOffensiveWebBeforeItCanClick() {
        Snapshot s = self();
        s.need = Need.FIGHT;
        WebPlay wp = new WebPlay(new Probe(), Flat::new, TIERS, new Log());
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(1));
        SkillRun run = wp.start(c);
        foe(s, new Vec3(2.5, 0, 0.5), Vec3.ZERO, true);
        s.report.hitEntity = true;
        s.report.hitId = 7;
        wp.tick(run, c, i -> {});
        s.tick++;
        s.report.reset();
        foe(s, new Vec3(3, 0.25, 0.5), new Vec3(0.5, 0.2, 0), false);
        wp.tick(run, c, i -> {});
        assertTrue(wp.active());
        s.tick++;
        s.need = Need.HEAL;
        assertNull(wp.moveItem(c));
        wp.tick(run, c, i -> fail("offensive web kept the controls"));
        assertFalse(wp.active());
    }

    @Test void mealCoverRequiresOurClickAndLeavesEmergencyGapReady() {
        Snapshot s = self();
        s.need = Need.HEAL;
        s.self.hp = 6;
        var enemy = foe(s, new Vec3(2, 0, 0), Vec3.ZERO, true);
        enemy.knownMace = true;
        Probe pr = new Probe();
        WebGap gap = new WebGap(pr, TIERS);
        MealCover meal = new MealCover(gap, pr);
        SkillContext c = new SkillContext(s, null, null, prof(3), null, Rng.seeded(1));
        var run = new SkillRun(gap, null, Band.MAIN, 0, 0, null);
        assertTrue(meal.benefit(c) > 0);
        assertTrue(meal.tick(run, c, i -> {}));
        s.web.feetWeb = true;
        assertFalse(meal.protects(s));
        s.web.feetWeb = false;
        s.inv.selected = s.inv.slotOf(ItemIds.COBWEB);
        pr.aimed = true;
        s.tick++;
        assertTrue(meal.tick(run, c, i -> {}));
        s.tick++;
        s.web.trapped = s.web.feetWeb = true;
        s.inv.counts.merge(ItemIds.COBWEB, -1, Integer::sum);
        assertTrue(meal.protects(s));
        assertFalse(meal.tick(run, c, i -> {}));
        assertTrue(meal.protects(s));
        s.web.headWeb = true;
        assertFalse(meal.protects(s));
        meal.observe(s);
        s.web.headWeb = false;
        assertFalse(meal.protects(s));
        s.web.trapped = s.web.feetWeb = s.web.headWeb = false;
        s.need = Need.AVOID;
        assertTrue(gap.feasible(c));
        assertEquals(0, meal.benefit(c));
    }
}
