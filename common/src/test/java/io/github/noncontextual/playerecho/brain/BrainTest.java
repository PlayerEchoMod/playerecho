package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BrainTest {
    /** 测试用 legacy 段：默认第二段 MAIN（C6 删掉 旧 Sustain 段 之后，仲裁顺序测试仍需要两段同 band 的旧代码）；REFLEX 那一段替原 旧 Offhand 段（S2a 删） */
    private static class Segment extends SegmentSkill {
        private final String id;
        private final Band band;

        Segment(Body body) {
            this("segment", Band.MAIN, body);
        }

        Segment(String id, Band band, Body body) {
            super(body);
            this.id = id;
            this.band = band;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public Band band() {
            return band;
        }
    }

    @Test
    void maceKitUsesTheSameCombatDriftUpdate() {
        var host = new FakeHost() {
            @Override
            public HabitView habits() {
                return new HabitView() {
                    public double num(String key, double fallback) { return key.equals("drift.k") ? 0.3 : fallback; }
                    public String str(String key, String fallback) { return fallback; }
                };
            }

            @Override
            public void snapshot(Snapshot s, long tick) {
                s.mace.carries = true;
                s.self.kitClass = "mace";
                s.self.hp = tick < 4 ? 20 : 6;
                s.self.hitsInRow = tick < 4 ? 0 : 3;
                var target = new Snapshot.EnemyView();
                target.id = 7;
                target.pos = new Vec3(3, 0, 0);
                target.visible = true;
                s.targets.add(target);
            }
        };
        var brain = new Brain(host);
        brain.tick(3, new long[5], false);
        assertEquals(0.3, brain.snap.driftK);
        double before = brain.snap.driftS;
        assertTrue(before > 0);
        brain.tick(4, new long[5], false);
        assertTrue(brain.snap.driftS < before);
    }

    /** 记录调用顺序；sustain 与 melee 都申请 MOUSE_R，模拟"吃到一半放下 + 近战松盾"同 tick */
    private static class FakeHost implements BrainHost {
        final List<String> calls = new ArrayList<>();
        List<Intent> granted;
        Prep prep = Prep.DECIDE;
        boolean throwInMelee, throwInPrepare, meleeOnlyRight;
        boolean far;
        IntentOwner meleeOwner;
        RuntimeException failed;
        SegmentSkill contextProbe;

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public Prep prepare() {
            calls.add("prepare");
            if (throwInPrepare) throw new IllegalStateException("prepare");
            return prep;
        }

        @Override
        public void fail(RuntimeException ex) {
            failed = ex;
        }

        @Override
        public List<Mount> skills() {
            var mounts = new ArrayList<>(List.of(SegmentSkill.mount(new Segment("reflex", Band.REFLEX, this::offhand)), SegmentSkill.mount(new Segment(this::sustain)),
                    SegmentSkill.mount(new Segment("legacyMelee", Band.MAIN, this::melee))));
            if (contextProbe != null) mounts.add(SegmentSkill.mount(contextProbe));
            return mounts;
        }

        @Override
        public void snapshot(Snapshot s, long tick) {
            calls.add("snapshot");
        }

        /** REFLEX 段不交意图（LOD 测试：交了 ESCAPE 以上的意图 = 刚在逃生，Brain 不降频；旧段曾被排除在这条之外，AG1128 R5 起生产里没有旧段） */
        boolean quietOffhand;

        void offhand(IntentOwner owner, IntentSink out) {
            calls.add("offhand");
            if (!quietOffhand) out.submit(Intent.of(owner).put(Channel.HOTBAR, "F"));
        }

        void sustain(IntentOwner owner, IntentSink out) {
            calls.add("sustain");
            out.submit(Intent.of(owner).put(Channel.MOUSE_R, Button.RELEASE));
        }

        void melee(IntentOwner owner, IntentSink out) {
            calls.add("melee");
            if (throwInMelee) throw new IllegalStateException("boom");
            meleeOwner = owner;
            out.submit(Intent.of(owner).put(Channel.MOUSE_R, Button.HOLD));
            if (meleeOnlyRight) return;
            out.submit(Intent.of(owner).put(Channel.HOTBAR, "#sword"));
            out.submit(Intent.of(owner).put(Channel.LOOK, "target"));
        }

        @Override
        public void flush(IntentSink out) {
            calls.add("flush");
        }

        @Override
        public void write(List<Intent> granted) {
            calls.add("write");
            this.granted = List.copyOf(granted);
        }

        @Override
        public boolean far() {
            return far;
        }

        @Override
        public void backfill() {
            calls.add("backfill");
        }
    }

    @Test
    void aLiveBidCanAdvanceOneTidyButCannotReserveTheSlot() {
        var h = new HabitView() {
            public double num(String key, double fallback) {
                if (key.startsWith("tier.")) return 3;
                return key.equals("maceShield.use") ? 1 : fallback;
            }
            public String str(String key, String fallback) { return fallback; }
        };
        for (boolean rival : List.of(false, true)) {
            var brain = new Brain(new FakeHost());
            var s = brain.snap;
            s.tick = 100;
            s.self.hp = 20;
            s.demand = brain.fetching.demand;
            String[] hot = {"SWORD", "SPEAR", "AXE", "MACE", "PEARL", "APPLE", "WIND", "GLIDER", "FLIGHT_FIREWORK"};
            System.arraycopy(hot, 0, s.inv.mainKinds, 0, hot.length);
            s.inv.mainKinds[17] = "SHIELD";
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);

            s.demand.offer("SHIELD", 5, ++s.tick, 101, true);
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);
            s.demand.offer("SHIELD", 20, ++s.tick, 101, true);
            assertEquals(0, s.demand.early(s.tick));
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);
            s.self.usingItem = true;
            s.demand.offer("SHIELD", 20, ++s.tick, 103, true);
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);
            s.self.usingItem = false;
            assertEquals(0, s.demand.hp("SHIELD", ++s.tick));
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);

            s.demand.offer("SHIELD", 20, ++s.tick, 105, true);
            if (rival) {
                s.inv.mainKinds[18] = "CROSSBOW";
                s.demand.want("CROSSBOW", 25, s.tick);
            }
            brain.fetching.prefetch(h);
            assertNotNull(brain.fetching.prefetch);
            assertEquals(rival ? 18 : 17, brain.fetching.prefetch.from());
            assertEquals(2, brain.fetching.prefetch.to());
            brain.fetching.prefetch.txn().finish(AtomResult.failed("rejected"));
            s.demand.offer("SHIELD", 20, ++s.tick, 106, true);
            brain.fetching.prefetch(h);
            assertNull(brain.fetching.prefetch);
        }
    }

    @Test
    void hostReplacementRebuildsSnapshotAndSkillContexts() {
        Brain b = new Brain(new FakeHost());
        Snapshot old = b.snap;
        old.mace.probed = old.mace.wearingElytra = true;
        old.mace.chestHotbar = 3;
        old.escapeReach = 6;
        old.hpLow = true;
        FakeHost fresh = new FakeHost();
        List<Snapshot> observed = new ArrayList<>();
        fresh.contextProbe = new Segment((owner, out) -> {}) {
            @Override
            public Status tick(SkillRun r, SkillContext c, IntentSink out) {
                observed.add(c.snap);
                return Status.RUNNING;
            }
        };
        b.replace(fresh);
        assertNotSame(old, b.snap);
        assertFalse(b.snap.mace.probed);
        assertFalse(b.snap.mace.wearingElytra);
        assertEquals(-1, b.snap.mace.chestHotbar);
        assertTrue(Double.isNaN(b.snap.escapeReach));
        assertFalse(b.snap.hpLow);
        b.tick(1, new long[5], false);
        assertEquals(List.of(b.snap), observed);
    }

    @Test
    void legacySegmentsRunInOldOrderAndAreArbitrated() {
        FakeHost host = new FakeHost();
        Brain b = new Brain(host);
        long[] times = new long[5];
        b.tick(7, times, true);
        assertEquals(List.of("snapshot", "offhand", "sustain", "melee", "flush", "write"), host.calls);
        // offhand 是 REFLEX，拿走 HOTBAR；sustain 与 melee 同为 MAIN，先注册的 sustain 拿走 MOUSE_R；LOOK 不受牵连
        assertEquals(3, host.granted.size());
        assertEquals("F", host.granted.get(0).get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, host.granted.get(1).get(Channel.MOUSE_R));
        assertEquals("target", host.granted.get(2).get(Channel.LOOK));
        assertEquals(2, b.denied);
        for (long t : times) assertTrue(t >= 0);
    }

    @Test
    void deniedCountIsPerTickButRunCountsConsecutive() {
        FakeHost host = new FakeHost();
        host.meleeOnlyRight = true;
        Brain b = new Brain(host);
        for (int t = 1; t <= 4; t++) {
            b.tick(t, new long[5], false);
            assertEquals(1, b.denied, "tick " + t);
        }
        SkillRun melee = (SkillRun) host.meleeOwner;
        assertEquals(4, melee.deniedTicks);
        assertTrue(melee.deniedTooLong(), "§5.4: > 3 consecutive ticks");
        host.meleeOnlyRight = false;
        b.tick(5, new long[5], false);
        assertEquals(0, melee.deniedTicks, "LOOK granted this tick");
    }

    @AfterEach
    void clearRegistry() {
        BrainSystem.clear();
    }

    @Test
    void systemSkipsHeldDropsGoneAndFailed() {
        FakeHost held = new FakeHost(), gone = new FakeHost(), bad = new FakeHost(), ok = new FakeHost();
        held.prep = BrainHost.Prep.HOLD;
        gone.prep = BrainHost.Prep.GONE;
        bad.throwInMelee = true;
        BrainSystem.add(new UUID(0, 1), new Brain(held));
        BrainSystem.add(new UUID(0, 2), new Brain(gone));
        BrainSystem.add(new UUID(0, 3), new Brain(bad));
        BrainSystem.add(new UUID(0, 4), new Brain(ok));
        BrainSystem.tick(1, false);
        assertEquals(List.of("prepare"), held.calls);
        assertEquals(List.of("prepare"), gone.calls);
        assertNotNull(bad.failed);
        assertEquals(List.of("prepare", "snapshot", "offhand", "sustain", "melee", "flush", "write"), ok.calls);
        held.calls.clear();
        gone.calls.clear();
        bad.calls.clear();
        BrainSystem.tick(2, false);
        assertEquals(List.of("prepare"), held.calls);
        assertTrue(gone.calls.isEmpty());
        assertTrue(bad.calls.isEmpty());
    }

    @Test
    void prepareFailureDropsOnlyThatBrain() {
        FakeHost bad = new FakeHost(), ok = new FakeHost();
        bad.throwInPrepare = true;
        BrainSystem.add(new UUID(0, 1), new Brain(bad));
        BrainSystem.add(new UUID(0, 2), new Brain(ok));
        BrainSystem.tick(1, false);
        assertNotNull(bad.failed);
        assertTrue(ok.calls.contains("write"));
        bad.calls.clear();
        BrainSystem.tick(2, false);
        assertTrue(bad.calls.isEmpty());
    }

    @Test
    void sameIdReplacesOldBrain() {
        FakeHost old = new FakeHost(), fresh = new FakeHost();
        UUID id = new UUID(0, 9);
        BrainSystem.add(id, new Brain(old));
        old.calls.clear();
        BrainSystem.add(id, new Brain(fresh));
        BrainSystem.tick(1, false);
        assertTrue(old.calls.isEmpty());
        assertEquals("prepare", fresh.calls.get(0));
        BrainSystem.remove(id);
        fresh.calls.clear();
        BrainSystem.tick(2, false);
        assertTrue(fresh.calls.isEmpty());
    }

    /** §12.1 LOD：远处的兵每 4 tick 决策一次，中间 tick 只回填（不跑技能 = 不重复出手）；首个 tick 和近处的兵不跳 */
    @Test
    void lodDecidesEveryFourthTickAndBackfillsBetween() {
        FakeHost farHost = new FakeHost(), nearHost = new FakeHost();
        farHost.far = true;
        farHost.quietOffhand = true;
        BrainSystem.add(new UUID(0, 4), new Brain(farHost));
        BrainSystem.add(new UUID(0, 5), new Brain(nearHost));
        BrainSystem.lod = true;
        // 宿主（AttentionProbe.params）在 attention() 前按注册表装好；FakeHost 不走宿主，这里装
        var attn = io.github.noncontextual.playerecho.brain.core.Attention.params;
        io.github.noncontextual.playerecho.brain.core.Attention.params = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().attention();
        try {
            int decided = 0, filled = 0, nearDecided = 0;
            for (long t = 1; t <= 12; t++) {
                farHost.calls.clear();
                nearHost.calls.clear();
                BrainSystem.tick(t, false);
                if (t == 1) assertTrue(farHost.calls.contains("write"));
                if (farHost.calls.contains("write")) decided++;
                if (farHost.calls.contains("backfill")) {
                    filled++;
                    assertFalse(farHost.calls.contains("melee"));
                }
                if (nearHost.calls.contains("write")) nearDecided++;
                assertFalse(nearHost.calls.contains("backfill"));
            }
            assertEquals(12, decided + filled);
            assertTrue(decided == 3 || decided == 4, "decided " + decided);
            assertEquals(12, nearDecided);
        } finally {
            io.github.noncontextual.playerecho.brain.core.Attention.params = attn;
            BrainSystem.lod = false;
        }
    }
}
