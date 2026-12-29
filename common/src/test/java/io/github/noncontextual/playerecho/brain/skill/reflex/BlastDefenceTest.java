package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Blast;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** 防爆的决策表（design/blast_defence.md §4、§5）：不理 / 跑 / 举盾（副手、主手）/ 尽量拉开 / 档 0 只看眼前 / 轰炸区 / 每兵关 */
class BlastDefenceTest {
    static final Dist JUDGE = ContentRegistry.get().skill("reaction").tier("3").dist("judge");

    static final class Out implements BlastDefence.Listener {
        long latched = -1, acted = -1;
        BlastDefence.Choice first, last;
        final List<String> trace = new ArrayList<>();
        final List<Intent> intents = new ArrayList<>();
        final List<Long> ticks = new ArrayList<>();
        int reaction;

        @Override
        public void latched(long tick, int r, int threats) {
            if (latched < 0) latched = tick;
        }

        @Override
        public void decided(long tick, BlastDefence.Choice c, double here, int left, double run) {
            if (first == null) first = c;
            last = c;
            trace.add(tick + ":" + c + ":" + Math.round(here * 10) + ":" + left);
        }

        @Override
        public void acted(long tick, BlastDefence.Choice c) {
            if (acted < 0) acted = tick;
        }
    }

    static ResolvedProfile prof(int tier, double shieldPref) {
        ResolvedProfile p = MaceDefenceTest.soldier(11);
        p.override("tier.blastDefence", tier);
        p.override("blast.shieldPref", shieldPref);
        return p;
    }

    /** 站在原点、满血、无甲、朝 +z（偏航 0） */
    static Snapshot self() {
        Snapshot s = new Snapshot();
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.hp = 20;
        s.self.yaw = 0;
        s.inv.selected = 0;
        return s;
    }

    static Snapshot.BlastView.Explosive tnt(int id, Vec3 at, int fuseAt0, long tick, boolean inView) {
        Snapshot.BlastView.Explosive e = new Snapshot.BlastView.Explosive();
        e.id = id;
        e.kind = Blast.Kind.TNT;
        e.frame = tick;
        e.pos = at;
        e.centre = at;
        e.ticks = (int) (fuseAt0 - tick);
        e.power = 4;
        e.inView = inView;
        return e;
    }

    /** 跑 n tick；每 tick 由 fill 重填 s.blast（引信随 tick 减） */
    static Out run(ResolvedProfile p, Snapshot s, int n, long seed, Consumer<Long> fill) {
        Out out = new Out();
        SkillDef d = ContentRegistry.get().skill("blastDefence");
        BlastDefence b = new BlastDefence(JUDGE, a -> Math.max(1, (int) Math.round(a / 30.0)), t -> d.tier(String.valueOf(t)), null, out);
        SkillRun run = new SkillRun(b, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, p, null, Rng.seeded(seed));
        for (long t = 0; t < n; t++) {
            s.tick = t;
            s.blast.list.clear();
            fill.accept(t);
            List<Intent> got = new ArrayList<>();
            b.tick(run, c, got::add);
            for (Intent i : got) {
                out.intents.add(i);
                out.ticks.add(t);
                out.trace.add(t + ":" + i.band() + i.channels());
            }
        }
        out.reaction = b.reactionTicks();
        return out;
    }

    static boolean has(Out o, Channel ch, Object v) {
        for (Intent i : o.intents) if (i.has(ch) && v.equals(i.get(ch))) return true;
        return false;
    }

    @Test
    void distantExplosionNoReaction() {
        Snapshot s = self();
        Out o = run(prof(3, 0.2), s, 60, 1, t -> s.blast.list.add(tnt(1, new Vec3(15, 0, 0), 50, t, true)));
        assertEquals(0, o.reaction, "a TNT 15 blocks away (radius 8) must not cause any reaction: " + o.trace);
        assertTrue(o.intents.isEmpty());
        assertEquals(-1, o.latched);
    }

    @Test
    void openGroundRunsOut() {
        Snapshot s = self();
        s.inv.offhand = ItemIds.SHIELD;
        Out o = run(prof(3, 0), s, 40, 2, t -> s.blast.list.add(tnt(1, new Vec3(0, 0, 3), 80, t, true)));
        assertEquals(BlastDefence.Choice.RUN, o.first, o.trace.toString());
        // 往 −z 跑（离 TNT 的反方向），疾跑
        boolean away = false;
        for (Intent i : o.intents)
            if (i.has(Channel.MOVE_PLANAR) && new Move(1, 0).equals(i.get(Channel.MOVE_PLANAR)) && i.band() == Band.ESCAPE) away = true;
        assertTrue(away, o.trace.toString());
        assertTrue(o.acted > 0 && o.acted >= o.latched + 1, "acts after the judgement reaction");
    }

    @Test
    void cornerWithOffhandShieldRaisesInTime() {
        Snapshot s = self();
        s.inv.offhand = ItemIds.SHIELD;
        // 引信只剩 14：跑不出 8 格
        Out o = run(prof(3, 0.2), s, 14, 3, t -> {
            s.blast.list.add(tnt(1, new Vec3(0, 0, 2), 14, t, true));
            // 举起后快照报「在用盾」
            s.self.usingItem = false;
        });
        assertEquals(BlastDefence.Choice.SHIELD, o.first, o.trace.toString());
        long press = -1;
        for (int k = 0; k < o.intents.size(); k++)
            if (o.intents.get(k).has(Channel.MOUSE_R) && Button.HOLD.equals(o.intents.get(k).get(Channel.MOUSE_R))) {
                press = o.ticks.get(k);
                break;
            }
        assertTrue(press >= 0 && 14 - press >= 6, "shield pressed at " + press + ", fuse ends at 14: " + o.trace);
    }

    @Test
    void hotbarShieldGoesToMainHand() {
        Snapshot s = self();
        s.inv.slots.put(ItemIds.SHIELD, 4);
        Out o = run(prof(3, 0.2), s, 14, 4, t -> s.blast.list.add(tnt(1, new Vec3(0, 0, 2), 14, t, true)));
        assertEquals(BlastDefence.Choice.SHIELD, o.first, o.trace.toString());
        assertTrue(has(o, Channel.HOTBAR, new HotbarSlot(4)) && has(o, Channel.MOUSE_R, Button.HOLD), o.trace.toString());
    }

    @Test
    void noShieldNoTimeDoesDamageControl() {
        Snapshot s = self();
        Out o = run(prof(3, 0.2), s, 14, 5, t -> s.blast.list.add(tnt(1, new Vec3(0, 0, 2), 14, t, true)));
        assertEquals(BlastDefence.Choice.PARTIAL, o.first, o.trace.toString());
        assertTrue(has(o, Channel.JUMP, Boolean.TRUE), "jumps at the last moment: " + o.trace);
    }

    @Test
    void aBlastThatOnlyHurtsWhereItWouldRunCounts() {
        Snapshot s = self();
        SkillDef d = ContentRegistry.get().skill("blastDefence");
        BlastDefence b = new BlastDefence(JUDGE, a -> 1, t -> d.tier(String.valueOf(t)), null, null);
        SkillContext c = new SkillContext(s, null, null, prof(3, 0), null, Rng.seeded(6));
        BlastDefence.Threat front = new BlastDefence.Threat(1, Blast.Kind.TNT, new Vec3(0, 0, 3), new Vec3(0, 0, 3), 25, 4, 20, false, 0);
        BlastDefence.Threat behind = new BlastDefence.Threat(2, Blast.Kind.TNT, new Vec3(0, 0, -9), new Vec3(0, 0, -9), 25, 4, 0, false, 0);
        b.decide(List.of(front), s, b.params(c.habit), c, 0);
        assertTrue(b.runDir()[1] < -0.9, "alone: straight away from it");
        b.decide(List.of(front, behind), s, b.params(c.habit), c, 0);
        assertTrue(Math.abs(b.runDir()[0]) > 0.6, "the second one is out of range here but not there: " + b.runDir()[0] + "," + b.runDir()[1]);
    }

    @Test
    void harmlessNewcomersDoNotReopenTheChoiceEveryTick() {
        Snapshot s = self();
        Out o = run(prof(3, 0), s, 40, 2, t -> {
            s.blast.list.add(tnt(1, new Vec3(0, 0, 3), 80, t, true));
            for (int i = 0; i <= t; i++) s.blast.list.add(tnt(10 + i, new Vec3(0, 0, 20 + i), 80, t, true));
        });
        assertEquals(BlastDefence.Choice.RUN, o.first, o.trace.toString());
        assertTrue(o.trace.stream().filter(x -> x.matches("\\d+:[A-Z]+:\\d+:\\d+")).count() <= 40 / BlastDefence.REPICK, o.trace.toString());
    }

    @Test
    void blastsInsideTheHurtGuardOnlyAddTheDifference() {
        List<BlastDefence.Threat> salvo = new ArrayList<>();
        for (int i = 0; i < 4; i++) salvo.add(new BlastDefence.Threat(i, Blast.Kind.TNT_CART, Vec3.ZERO, Vec3.ZERO, 20 + i, 4, 6 + i, false, 0));
        assertEquals(9, BlastDefence.merged(salvo, BlastDefence.Threat::here), 1e-9);
        salvo.add(new BlastDefence.Threat(9, Blast.Kind.TNT_CART, Vec3.ZERO, Vec3.ZERO, 40, 4, 5, false, 0));
        assertEquals(14, BlastDefence.merged(salvo, BlastDefence.Threat::here), 1e-9);
    }

    @Test
    void tierZeroIgnoresWhatItDoesNotSee() {
        Snapshot s = self();
        Out o = run(prof(0, 0.2), s, 60, 7, t -> s.blast.list.add(tnt(1, new Vec3(0, 0, -2), 60, t, false)));
        assertEquals(0, o.reaction, "tier 0: a swelling creeper / TNT behind it is unknown: " + o.trace);
        Out o3 = run(prof(3, 0.2), self(), 1, 7, t -> {});
        assertEquals(0, o3.reaction);
    }

    @Test
    void ownBombardmentZoneLeaveAndFence() {
        Snapshot s = self();
        s.blast.zone = true;
        s.blast.zoneFiring = true;
        s.blast.zoneCentre = new Vec3(0, 0, 2);
        s.blast.zoneScatter = 4;
        s.blast.zonePower = 5;
        Out o = run(prof(3, 0.2), s, 30, 8, t -> {
            s.blast.zone = true;
        });
        assertEquals(BlastDefence.Choice.RUN, o.first, o.trace.toString());
        // 区外、往里走 → 不动
        Snapshot f = self();
        f.self.pos = new Vec3(0, 0, -13);
        f.self.lastMove = new Vec3(0, 0, 0.2);
        f.blast.zone = true;
        f.blast.zoneCentre = new Vec3(0, 0, 2);
        f.blast.zoneScatter = 4;
        f.blast.zonePower = 5;
        Out g = run(prof(3, 0.2), f, 3, 8, t -> f.blast.zone = true);
        assertTrue(has(g, Channel.MOVE_PLANAR, Move.NONE), "fence: do not walk into the zone " + g.trace);
        // 坚守原地且 overrideHold 关 → 不理区
        Snapshot h = self();
        h.stand = true;
        h.blast.zone = true;
        h.blast.zoneCentre = new Vec3(0, 0, 2);
        h.blast.zoneScatter = 4;
        h.blast.zonePower = 5;
        ResolvedProfile p = prof(3, 0.2);
        Out k = run(p, h, 20, 8, t -> h.blast.zone = true);
        assertEquals(BlastDefence.Choice.RUN, k.first, "overrideHold 1 (default): standing soldiers leave too");
    }

    @Test
    void perSoldierOffAndDeterminism() {
        Snapshot s = self();
        ResolvedProfile p = prof(3, 0.2);
        p.set("blast.off", 1);
        Out o = run(p, s, 30, 9, t -> s.blast.list.add(tnt(1, new Vec3(0, 0, 2), 30, t, true)));
        assertTrue(o.intents.isEmpty());
        for (long seed = 0; seed < 50; seed++) {
            Snapshot a = self(), b = self();
            a.inv.offhand = b.inv.offhand = ItemIds.SHIELD;
            int fuse = 10 + (int) (seed % 40);
            Out x = run(prof(2, 0.5), a, 50, seed, t -> a.blast.list.add(tnt(1, new Vec3(1, 0, 2), fuse, t, true)));
            Out y = run(prof(2, 0.5), b, 50, seed, t -> b.blast.list.add(tnt(1, new Vec3(1, 0, 2), fuse, t, true)));
            assertEquals(x.trace, y.trace, "seed " + seed);
        }
    }

    // ---------------- 挡块（design/blast_defence.md §4b，作者 11-13） ----------------

    /** 平地：脚这一层全空、哪一格都点得到面；右键那一 tick 手上是方块就放得下，之后那一格是实心 */
    static final class FlatPlace implements io.github.noncontextual.playerecho.brain.core.PlaceProbe {
        final Snapshot s;
        final java.util.Set<String> placed = new java.util.TreeSet<>();
        boolean allowed = true;

        FlatPlace(Snapshot s) {
            this.s = s;
        }

        public int cell(int x, int y, int z) {
            return placed.contains(x + "," + y + "," + z) ? BLOCKED : EMPTY;
        }

        public Vec3 face(int x, int y, int z, Vec3 eye) {
            return new Vec3(x + 0.5, y, z + 0.5);
        }

        public boolean placesNow(int x, int y, int z) {
            if (s.inv.selected != 3) return false;
            placed.add(x + "," + y + "," + z);
            return true;
        }

        public boolean placeAllowed() {
            return allowed;
        }
    }

    /** 站在 (0.5, 0, 0.5)，TNT 在 +z 方向 4 格、引信 14（跑不出去），快捷栏第 3 格有方块；HOTBAR 申请的下一 tick 选格跟上 */
    static Out wallRun(int tier, boolean blocks, boolean allowed, java.util.Set<String> placedOut) {
        Snapshot s = self();
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        if (blocks) s.inv.slots.put(ItemIds.BLOCK, 3);
        FlatPlace probe = new FlatPlace(s);
        probe.allowed = allowed;
        Out out = new Out();
        SkillDef d = ContentRegistry.get().skill("blastDefence");
        BlastDefence b = new BlastDefence(JUDGE, a -> Math.max(1, (int) Math.round(a / 30.0)), t -> d.tier(String.valueOf(t)), null, out).place(probe);
        SkillRun run = new SkillRun(b, null, Band.REFLEX, 0, 0, null);
        SkillContext c = new SkillContext(s, null, null, prof(tier, 0.2), null, Rng.seeded(6));
        for (long t = 0; t < 14; t++) {
            s.tick = t;
            s.blast.list.clear();
            s.blast.list.add(tnt(1, new Vec3(0.5, 0.06, 4.5), 14, t, true));
            List<Intent> got = new ArrayList<>();
            b.tick(run, c, got::add);
            for (Intent i : got) {
                out.intents.add(i);
                out.ticks.add(t);
                out.trace.add(t + ":" + i.band() + i.channels());
                if (i.has(Channel.HOTBAR) && ItemIds.BLOCK.equals(i.get(Channel.HOTBAR))) s.inv.selected = 3;
            }
        }
        if (placedOut != null) placedOut.addAll(probe.placed);
        return out;
    }

    @Test
    void oneBlockBetweenBlocksTheSampleRays() {
        Vec3 centre = new Vec3(0.5, 0.06, 4.5), feet = new Vec3(0.5, 0, 0.5);
        // 贴着爆炸物的那一格：爆点低，射向全身的线都从这一格里穿过
        assertEquals(1.0, Blast.blockShare(centre, feet, 0, 0, 3), 1e-9);
        // 脚前那一格：最上面一层采样点（1.565）的线多数从块顶上过去，挡 39 / 45
        assertEquals(39 / 45.0, Blast.blockShare(centre, feet, 0, 0, 1), 1e-9);
        // 中间那一格也全挡
        assertEquals(1.0, Blast.blockShare(centre, feet, 0, 0, 2), 1e-9);
        // 再叠一块：剩下那一层也挡住
        assertEquals(1.0, Blast.blockShare(centre, feet, 0, 0, 1, 2), 1e-9);
        // 不在连线上的格不挡
        assertEquals(0.0, Blast.blockShare(centre, feet, 3, 0, 2), 1e-9);
    }

    @Test
    void theBlockGoesWhereItStopsTheMost() {
        for (int tier = 2; tier <= 3; tier++) {
            java.util.Set<String> placed = new java.util.TreeSet<>();
            Out o = wallRun(tier, true, true, placed);
            assertEquals(BlastDefence.Choice.WALL, o.first, o.trace.toString());
            assertTrue(has(o, Channel.HOTBAR, ItemIds.BLOCK) && has(o, Channel.MOUSE_R, Button.CLICK), o.trace.toString());
            assertTrue(placed.contains("0,0,2") && !placed.contains("0,0,1"), "the nearest of the cells that block everything: " + placed);
        }
    }

    @Test
    void noWallWithoutBlocksPermissionOrTheSkill() {
        assertEquals(BlastDefence.Choice.PARTIAL, wallRun(3, false, true, null).first, "no block in the hotbar");
        assertEquals(BlastDefence.Choice.PARTIAL, wallRun(3, true, false, null).first, "squad may not place");
        assertTrue(wallRun(0, true, true, null).first != BlastDefence.Choice.WALL, "tier 0 does not know the move");
    }
}
