package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 状态画像（design/state_profile.md §4 单元）：状态键对手工快照固定；两张表合并 = 单表；自动开关的 20 / 200 tick 滞回；BrainSystem 里兵·tick 两边对账 */
class StateProfTest {
    @AfterEach
    void clear() {
        StateProf.serverStop();
        StateProf.sink = null;
        BrainSystem.clear();
    }

    private static Snapshot.EnemyView enemy(boolean visible, double dist, boolean inReach) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = visible;
        e.dist = dist;
        e.inReach = inReach;
        return e;
    }

    private static List<String> dims(boolean skip, Snapshot s, String slot) {
        return dims(skip, s, slot, false, null);
    }

    private static List<String> dims(boolean skip, Snapshot s, String slot, boolean airSkill, String role) {
        return List.of(StateProf.dims(StateProf.key(skip, s, slot, StateProf.motion(s, airSkill), role)));
    }

    @Test
    void keyOfHandMadeSnapshots() {
        Snapshot s = new Snapshot();
        // 默认快照没着地：离地、没滑翔、没空战技能 = jump
        assertEquals(List.of("skip", "IDLE", "-", "-", "none", "none", "jump", "-", "-", "-"), dims(true, s, null));
        s.self.onGround = true;
        s.need = Need.FIGHT;
        s.primary = "sprintHit";
        s.self.kitClass = "mace";
        s.targets.add(enemy(true, 4, false));
        assertEquals(List.of("run", "FIGHT", "sprintHit", "sword.crit", "seen", "near", "ground", "commander", "mace", "-"), dims(false, s, "sword.crit", true, "commander"));
        assertEquals(StateProf.key(false, s, "sword.crit", 0, "soldier"), StateProf.key(false, s, new String("sword.crit"), 0, new String("soldier")), "same state -> same key");
        assertNotEquals(StateProf.key(false, s, null, 0, "soldier"), StateProf.key(false, s, null, 0, "slicee"), "role is a dimension");
        s.self.onGround = false;
        s.targets.set(0, enemy(true, 2, true));
        assertEquals(List.of("run", "FIGHT", "sprintHit", "-", "seen", "reach", "jump", "-", "mace", "-"), dims(false, s, null));
        // 离地：空战技能在跑 = airfight；滑翔优先于空战技能；着地时空战技能在跑也算 ground
        assertEquals("airfight", dims(false, s, null, true, "wraith").get(6));
        s.self.gliding = true;
        assertEquals("glide", dims(false, s, null, true, "wraith").get(6));
        assertEquals("glide", dims(false, s, null, false, "wraith").get(6));
        s.self.gliding = false;
        s.self.onGround = true;
        assertEquals("ground", dims(false, s, null, true, "wraith").get(6));
        s.self.onGround = false;
        s.targets.set(0, enemy(true, 6, false));
        assertEquals("near", dims(false, s, null).get(5), "6 is near");
        s.targets.set(0, enemy(true, 10, false));
        assertEquals("mid", dims(false, s, null).get(5));
        s.targets.set(0, enemy(true, 16, false));
        assertEquals("mid", dims(false, s, null).get(5), "16 is mid");
        s.targets.set(0, enemy(true, 16.5, false));
        assertEquals("far", dims(false, s, null).get(5));
        // 有目标看不见：target = lost，dist 只看看得见的
        s.targets.set(0, enemy(false, 3, false));
        assertEquals(List.of("lost", "none"), dims(false, s, null).subList(4, 6));
        s.targets.add(enemy(true, 20, false));
        assertEquals(List.of("lost", "far"), dims(false, s, null).subList(4, 6));
        s.targets.add(enemy(true, 8, false));
        assertEquals("mid", dims(false, s, null).get(5), "nearest visible");
        s.need = Need.AVOID;
        s.primary = null;
        assertEquals(List.of("run", "AVOID", "-", "-"), dims(false, s, null).subList(0, 4));
        assertTrue(StateProf.key(false, s, "sword.crit", 3, "_________") >>> 59 == 0, "key fits in 59 bits");
    }

    /** 交战分档（engage_tiers.md §10）：attn 列 = 档与原因；分档跳过的 lod 记 t1skip / t2skip，现有规则跳过仍是 skip；角色等其余维不受高位影响 */
    @Test
    void attentionTierInLodAndAttnColumns() {
        Snapshot s = new Snapshot();
        s.need = Need.COMMAND;
        var A = io.github.noncontextual.playerecho.brain.core.Attention.Reason.class;
        for (var r : A.getEnumConstants()) {
            String[] run = StateProf.dims(StateProf.key(false, s, null, 0, "commander", r.ordinal()));
            String[] skip = StateProf.dims(StateProf.key(true, s, null, 0, "commander", r.ordinal()));
            assertEquals(r.key, run[9]);
            assertEquals("run", run[0]);
            assertEquals(r.tier == 2 ? "t1skip" : r.tier == 3 ? "t2skip" : "skip", skip[0], r.key);
            assertEquals("commander", run[7], "role bits untouched by attn");
            assertEquals("COMMAND", run[1]);
        }
        assertTrue(A.getEnumConstants().length <= 32, "attn packs into 5 bits");
        assertEquals(StateProf.key(false, s, null, 0, "soldier"), StateProf.key(false, s, null, 0, "soldier", 0), "attn 0 = old key");
    }

    @Test
    void mergedThreadTablesEqualSingleThread() {
        Random r = new Random(4242);
        StateProf.Table one = new StateProf.Table(), a = new StateProf.Table(), b = new StateProf.Table();
        List<Long> keys = new ArrayList<>();
        // 300 个键：两张小表与单表都要扩容重散列
        for (int i = 0; i < 300; i++) keys.add(r.nextLong() >>> 18);
        for (int i = 0; i < 20_000; i++) {
            long k = keys.get(r.nextInt(keys.size())), ns = r.nextInt(100_000), nav = r.nextInt(1000);
            long[] st = r.nextInt(5) == 0 ? null : new long[]{r.nextInt(1000), r.nextInt(1000), r.nextInt(1000), r.nextInt(1000)};
            one.add(k, ns, nav, st);
            (r.nextBoolean() ? a : b).add(k, ns, nav, st);
        }
        a.merge(b);
        assertEquals(one.size(), a.size());
        for (long k : keys) assertArrayEquals(one.find(k), a.find(k), "key " + k);
        long ticks = 0;
        for (int i = 0; i < a.size(); i++) ticks += a.get(i, StateProf.Table.TICKS);
        assertEquals(20_000, ticks);
        b.clear();
        assertEquals(0, b.size());
        assertNull(b.find(keys.get(0)));
    }

    /** 开着时每兵每 tick 的记账（键 + 表）照报 ns / 次；线 2 µs 只防数量级退化（一次决策在 GameTest 里是几百 µs） */
    @Test
    void recordCostPerSoldierTick() {
        Snapshot[] snaps = new Snapshot[40];
        for (int i = 0; i < snaps.length; i++) {
            Snapshot s = snaps[i] = new Snapshot();
            s.need = Need.values()[i % Need.values().length];
            s.primary = i % 3 == 0 ? null : "engageSlot";
            s.self.kitClass = i % 2 == 0 ? "mace" : "sword";
            s.self.onGround = i % 4 != 0;
            if (i % 5 != 0) s.targets.add(enemy(i % 7 != 0, i % 20, i % 9 == 0));
        }
        String[] slots = {null, "sprintHit", "critTiming", "kbDisplacement"}, roles = {"commander", "soldier", "general", "slicee"};
        long[] stage = {100, 200, 30, 40};
        StateProf.Table t = new StateProf.Table();
        long best = Long.MAX_VALUE, sink = 0;
        for (int round = 0; round < 7; round++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < 400_000; i++) {
                Snapshot s = snaps[i % snaps.length];
                long k = StateProf.key(false, s, slots[i & 3], StateProf.motion(s, (i & 8) != 0), roles[(i >> 2) & 3]);
                t.add(k, 370, 5, stage);
                sink += k;
            }
            best = Math.min(best, System.nanoTime() - t0);
        }
        double per = best / 400_000.0;
        System.out.printf(java.util.Locale.ROOT, "[stateprof] record cost %.1f ns per soldier-tick (best of 7 x 400k; keys %d, sink %d)%n", per, t.size(), sink & 1);
        assertTrue(per < 2000, "record cost " + per + " ns");
    }

    @Test
    void gateHysteresis() {
        StateProf.Gate g = new StateProf.Gate();
        for (int i = 1; i < StateProf.ON_TICKS; i++) assertEquals(0, g.update(false, true), "tick " + i);
        assertEquals(1, g.update(false, true), "20th consecutive tick starts");
        for (int i = 1; i < StateProf.OFF_TICKS; i++) assertEquals(0, g.update(true, false), "tick " + i);
        assertEquals(0, g.update(true, true), "one good tick resets the off count");
        for (int i = 1; i < StateProf.OFF_TICKS; i++) assertEquals(0, g.update(true, false));
        assertEquals(-1, g.update(true, false), "200th consecutive tick stops");
        // 开之前断一次就从头数
        for (int i = 1; i < StateProf.ON_TICKS; i++) g.update(false, true);
        assertEquals(0, g.update(false, false));
        for (int i = 1; i < StateProf.ON_TICKS; i++) assertEquals(0, g.update(false, true));
        assertEquals(1, g.update(false, true));
        // 手动开的不按门槛关
        g.manual = true;
        for (int i = 0; i < 3 * StateProf.OFF_TICKS; i++) assertEquals(0, g.update(true, false));
        // 手动关之后条件一直成立也不重开，断过一次才重新数
        g.manual = false;
        g.armed = false;
        g.run = 0;
        for (int i = 0; i < 3 * StateProf.ON_TICKS; i++) assertEquals(0, g.update(false, true));
        assertEquals(0, g.update(false, false));
        for (int i = 1; i < StateProf.ON_TICKS; i++) assertEquals(0, g.update(false, true));
        assertEquals(1, g.update(false, true));
    }

    @Test
    void sessionSeriesWindows() {
        StateProf.Session s = new StateProf.Session("manual");
        for (int t = 100; t < 112; t++) s.tick(t, 1000L * (t - 99), 10, 7, 5, 2, t % 3, 1);
        s.close("manual");
        assertEquals(12, s.ticks());
        assertEquals(3, s.windows(), "5 + 5 + 2");
        long n = 0, run = 0, skip = 0, air = 0, nav = 0;
        for (int w = 0; w < s.windows(); w++) {
            n += s.series(w, StateProf.Session.T_N);
            run += s.series(w, StateProf.Session.T_RUN);
            skip += s.series(w, StateProf.Session.T_SKIP);
            air += s.series(w, StateProf.Session.T_AIR);
            nav += s.series(w, StateProf.Session.T_NAV);
        }
        assertEquals(12, n);
        assertEquals(12, air);
        assertEquals(120, nav);
        assertEquals(60, run);
        assertEquals(24, skip);
        assertEquals(110, s.series(2, StateProf.Session.T_TICK));
        assertEquals(12_000, s.series(2, StateProf.Session.T_WALL_MAX));
        assertEquals(100, s.firstTick);
        assertEquals(111, s.lastTick);
    }

    /** 最小宿主：没有技能；far 的那名在 LOD 开时 4 tick 里跳 3 tick */
    private static final class Host implements BrainHost {
        final boolean far;

        Host(boolean far) {
            this.far = far;
        }

        public String name() {
            return "stateprof";
        }

        public String role() {
            return far ? "wraith" : "soldier";
        }

        public Prep prepare() {
            return Prep.DECIDE;
        }

        public void fail(RuntimeException ex) {
            throw ex;
        }

        public List<Mount> skills() {
            return List.of();
        }

        public void snapshot(Snapshot s, long tick) {
            s.tick = tick;
        }

        public void flush(IntentSink out) {
        }

        public void write(List<Intent> granted) {
        }

        public boolean far() {
            return far;
        }

        public void backfill() {
        }
    }

    @Test
    void systemUnitTicksMatchSeries() {
        boolean lod = BrainSystem.lod;
        List<StateProf.Session> done = new ArrayList<>();
        StateProf.sink = done::add;
        try {
            BrainSystem.lod = true;
            BrainSystem.add(new UUID(7, 1), new Brain(new Host(false)), 0);
            BrainSystem.add(new UUID(7, 2), new Brain(new Host(true)), 1);
            BrainSystem.add(new UUID(7, 3), new Brain(new Host(true)), 2);
            BrainSystem.tick(1, false);
            assertFalse(StateProf.on, "3 units never auto-start");
            assertTrue(StateProf.manualOn());
            assertFalse(StateProf.manualOn(), "already on");
            for (long t = 2; t <= 14; t++) BrainSystem.tick(t, false);
            assertNotNull(StateProf.manualOff());
            assertFalse(StateProf.on);
            assertNull(StateProf.manualOff(), "nothing to stop");
            assertEquals(1, done.size());
            StateProf.Session s = done.get(0);
            assertEquals(13, s.ticks());
            assertEquals(2, s.firstTick);
            assertEquals(14, s.lastTick);
            long k = 0, skipK = 0, t = 0, skipT = 0;
            for (int r = 0; r < s.table.size(); r++) {
                long n = s.table.get(r, StateProf.Table.TICKS);
                k += n;
                assertTrue(List.of("soldier", "wraith").contains(StateProf.dims(s.table.key(r))[7]), "role from the host");
                if ((s.table.key(r) & 1) != 0) {
                    skipK += n;
                    assertEquals(0, s.table.get(r, StateProf.Table.TOTAL), "skipped ticks cost 0");
                }
                long stages = 0;
                for (int i = 0; i < StateProf.STAGES.length; i++) stages += s.table.get(r, StateProf.Table.STAGE0 + i);
                assertEquals(s.table.get(r, StateProf.Table.TOTAL), stages, "total = sum of stage columns");
            }
            for (int w = 0; w < s.windows(); w++) {
                t += s.series(w, StateProf.Session.T_RUN) + s.series(w, StateProf.Session.T_SKIP);
                skipT += s.series(w, StateProf.Session.T_SKIP);
            }
            assertEquals(3 * 13, k);
            assertEquals(k, t, "K unit-ticks = T run + skip");
            assertEquals(skipK, skipT);
            assertTrue(skipK > 0, "far units were skipped");
        } finally {
            BrainSystem.lod = lod;
        }
    }
}
