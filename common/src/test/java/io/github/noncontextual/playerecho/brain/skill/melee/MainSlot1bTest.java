package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 1b 接进 MainSlot：机会候选（§6.5 E5）、触及外继续（§6.6）、多招同场时按净生命点选 */
class MainSlot1bTest {
    private final ContentRegistry reg;
    private final Fix f = new Fix();
    private final SkillRun mount;

    MainSlot1bTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
    }

    private TierTable tiers(String id) {
        SkillDef d = reg.skill(id);
        return t -> d.tier(String.valueOf(t));
    }

    /** legacy 档案按 BotUnit 的方式抽（含档位），再按需强制 */
    private ResolvedProfile legacy(long seed) {
        return HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), seed).profile();
    }

    private SkillContext ctx(ResolvedProfile p) {
        return new SkillContext(f.snap, null, null, p, null, f.rng, 7);
    }

    // MELEEBID1228
    @Test
    void frontGuardChangesTheBidForTheSameSwordAndAxe() {
        var profile = legacy(4);
        Fix.flatProficiency(profile);
        var c = ctx(profile);
        var me = f.snap.self;
        var t = f.target();
        me.mainHandClass = t.mainHandClass = "sword";
        f.snap.inv.bestMeleeDmg = 7;
        t.onGround = true;
        var axe = new AxeBreak(Fix.AIM);
        var flank = new Backstab(Fix.AIM, tiers("backstab"), null, null);
        assertTrue(Double.isNaN(ChaseUtility.prepare(c).value(flank, c)));
        t.reachDist = 2.2;
        var open = ChaseUtility.prepare(c);
        t.blocking = t.raising = true;
        t.raiseTicks = 20;
        f.snap.lift.flightTurnTicks = angle -> 1;
        var guard = ChaseUtility.prepare(c);
        assertTrue(axe.ready(c));
        assertTrue(guard.ground() < open.ground());
        assertTrue(guard.value(axe, c) > guard.ground() * guard.hit());
        double front = guard.value(flank, c);
        t.headYaw = 90;
        assertTrue(ChaseUtility.prepare(c).value(flank, c) > front);
        t.headYaw = 0;
        assertEquals(open.ground(), ChaseUtility.prepare(c).ground(), 1e-9);
        assertFalse(axe.ready(c));
    }

    @Test
    void extraStepsCostTimeAndOnlyObservedKnockbackGetsTheEdge() {
        var profile = legacy(5);
        Fix.flatProficiency(profile);
        var c = ctx(profile);
        var me = f.snap.self;
        var t = f.target();
        me.mainHandClass = t.mainHandClass = "sword";
        f.snap.inv.bestMeleeDmg = 7;
        t.onGround = me.sprinting = me.canSprint = true;
        t.reachDist = 2.2;
        t.swingAgo = 0;
        var wait = new HitSelect(Fix.AIM, tiers("hitSelect"), null, null);
        var flick = new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), null, null);
        var bait = new HitBait(Fix.AIM, tiers("hitBait"), null, null);
        var p = ChaseUtility.prepare(c);
        double hold = p.value(wait, c);
        me.freshHit = true;
        assertTrue(p.value(wait, c) > hold);
        me.freshHit = false;
        // 他随时能打、我也随时能打：先挨一刀换不来便宜
        t.swingAgo = 20;
        p = ChaseUtility.prepare(c);
        assertTrue(p.value(wait, c) < p.sprint() * p.hit());
        t.swingAgo = 0;
        t.facingDot = 0;
        f.snap.lift.flightTurnTicks = angle -> 1;
        p = ChaseUtility.prepare(c);
        double quick = p.value(flick, c);
        f.snap.lift.flightTurnTicks = angle -> 5;
        assertTrue(p.value(flick, c) < quick);
        f.snap.lift.flightTurnTicks = angle -> 1;
        t.pushEdge = 1;
        var edge = ChaseUtility.prepare(c);
        assertTrue(edge.sprint() > p.sprint());
        assertEquals(quick, edge.value(flick, c), 1e-9);
        t.pushEdge = Double.POSITIVE_INFINITY;
        t.facingDot = 1;
        t.mainHandClass = "bow";
        t.estCooldown = 1;
        me.attackProgress = 0.1f;
        me.sinceSwing = 1;
        p = ChaseUtility.prepare(c);
        assertTrue(bait.ready(c));
        assertTrue(p.value(bait, c) < p.ground() * p.hit());
    }

    @Test
    void borrowedCritNeedsContactBeforeLandingWhenTheGapIsKnown() {
        var profile = legacy(6);
        Fix.flatProficiency(profile);
        var c = ctx(profile);
        var pc = new PCrit(Fix.AIM, tiers("pCrit"), null, null);
        f.snap.tick = 100;
        f.snap.self.freshHit = true;
        assertFalse(pc.ready(c));
        f.next();
        f.snap.self.freshHit = f.snap.self.onGround = false;
        f.snap.self.pos = new Vec3(0, 0.4, 0);
        f.snap.self.vel = new Vec3(0, 0.3, 0);
        f.target().reachDist = 2.2;
        assertEquals(1, pc.suitability(c));
        f.snap.self.vel = new Vec3(0, 0.3, -1.3);
        assertEquals(0, pc.suitability(c));
        f.target().reachDist = Double.NaN;
        assertEquals(1, pc.suitability(c));
    }

    /** 0.9.3 F5c：运行写了 SkillRun.FAIL_COOLDOWN 的 FAILURE 按它进失败冷却（绕背放弃 100），没写的照旧 select.failCooldown；watch 每 tick 都调 */
    @Test
    void backstabAbandonCoolsDownForItsOwnFailCooldown() {
        f.rng = Rng.seeded(5);
        ResolvedProfile p = legacy(3);
        Fix.flatProficiency(p);
        f.target().blocking = true;
        f.target().headYaw = 180;
        f.snap.self.sinceSwing = 12;
        f.snap.self.attackProgress = 1f;
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("backstab", new Backstab(Fix.AIM, tiers("backstab"), null, null), null)),
                p, s -> s.fight.engage(), null);
        long started = -1;
        for (int k = 0; k < 30 && !slot.selector().cooling("backstab", f.snap.tick); k++) {
            f.out.clear();
            f.snap.tick++;
            slot.tick(mount, ctx(p), f);
            if (started < 0 && slot.current() != null) started = f.snap.tick;
        }
        assertEquals(started + Backstab.ABANDON_TICKS, f.snap.tick, "开始后跟满 16 tick 放弃");
        long failed = f.snap.tick;
        assertTrue(slot.selector().cooling("backstab", failed + Backstab.ABANDON_COOLDOWN - 1));
        assertFalse(slot.selector().cooling("backstab", failed + Backstab.ABANDON_COOLDOWN));
    }

    @Test
    void opportunisticCandidateIsComparedOncePerOpportunity() {
        f.rng = Rng.seeded(9);
        int switched = 0;
        for (int i = 0; i < 500; i++) {
            ResolvedProfile p = legacy(i);
            Fix.flatProficiency(p);
            Triggers log = new Triggers();
            MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                    new MainSlot.Candidate("pCrit", new PCrit(Fix.AIM, tiers("pCrit"), log, null), null)), p, s -> s.fight.engage(), log);
            f.snap.tick = 100;
            f.snap.self.onGround = true;
            f.snap.self.freshHit = true;
            f.snap.self.pos = Vec3.ZERO;
            f.snap.self.vel = Vec3.ZERO;
            f.snap.self.fallDistance = 0;
            f.snap.self.sinceSwing = 0;
            f.snap.self.attackProgress = 1;
            slot.tick(mount, ctx(p), f);
            assertEquals("critTiming", slot.current().skill.id(), "还在地上：没有借力的机会");
            f.snap.self.freshHit = false;
            f.snap.self.onGround = false;
            f.snap.self.pos = new Vec3(0, 0.4, 0);
            f.snap.self.vel = new Vec3(0, 0.3, 0);
            int first = 0;
            for (int t = 0; t < 5; t++) {
                f.next();
                slot.tick(mount, ctx(p), f);
                if (t == 0) first = log.get("chance:pCrit");
            }
            assertEquals(first, log.get("chance:pCrit"), "机会出现的那一 tick 比一次，之后不再比");
            switched += first;
        }
        assertTrue(switched > 0);
    }

    @Test
    void continuingSkillRunsOutsideReachOthersPause() {
        ResolvedProfile p = legacy(1);
        p.override("tier.hitBait", 1);
        Triggers log = new Triggers();
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("hitBait", new HitBait(Fix.AIM, tiers("hitBait"), log, null), null)), p, s -> s.fight.engage(), log);
        f.snap.self.sinceSwing = 1;
        f.snap.self.attackProgress = 0.1f;
        f.target().inReach = true;
        slot.tick(mount, ctx(p), f);
        assertEquals("hitBait", slot.current().skill.id());
        assertEquals(-1, ((io.github.noncontextual.playerecho.brain.core.Move) f.get(Channel.MOVE_PLANAR)).forward(), "退出触及");
        // 出了触及：engage 门关了，诱刀照常 tick
        f.next();
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        f.target().inReach = false;
        f.target().dist = 3.6;
        f.target().pos = new Vec3(0, 0, 3.6);
        f.target().eye = new Vec3(0, 1.62, 3.6);
        slot.tick(mount, ctx(p), f);
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L), "触及外点空");
        // 看不见了：不在 near 里，暂停
        f.next();
        f.target().visible = false;
        slot.tick(mount, ctx(p), f);
        assertTrue(f.out.isEmpty());
        // 普通技能出了触及照旧暂停
        ResolvedProfile q = legacy(2);
        MainSlot plain = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT)), q,
                s -> s.fight.engage(), null);
        f.next();
        f.target().visible = true;
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE;
        plain.tick(mount, ctx(q), f);
        assertNotNull(plain.current());
        f.next();
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        plain.tick(mount, ctx(q), f);
        assertTrue(f.out.isEmpty(), "跳劈不在触及外运行");
    }

    // LOOP1226
    @Test
    void unlearnedOrImpossibleMovesNeverShowAndTheRestStayNearTheBest() {
        f.rng = Rng.seeded(21);
        f.snap.self.mainHandClass = f.target().mainHandClass = "sword";
        f.snap.inv.bestMeleeDmg = 7;
        f.snap.self.sinceSwing = 1;
        f.snap.self.attackProgress = 0.1f;
        f.target().reachDist = 2.2;
        var table = io.github.noncontextual.playerecho.brain.core.NeedLayer.Table.get();
        for (int tier : new int[]{3, 0}) {
            for (int i = 0; i < 500; i++) {
                ResolvedProfile p = legacy(1000 + i);
                Fix.flatProficiency(p);
                for (String id : new String[]{"hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait"}) p.override("tier." + id, tier);
                List<MainSlot.Candidate> cands = new ArrayList<>(List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                        new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                        new MainSlot.Candidate("plainHit", new PlainHit(Fix.AIM), Fix.NONE),
                        new MainSlot.Candidate("axeBreak", new AxeBreak(Fix.AIM, tiers("axeBreak"), null), Fix.NONE),
                        new MainSlot.Candidate("hitSelect", new HitSelect(Fix.AIM, tiers("hitSelect"), null, null), null),
                        new MainSlot.Candidate("pCrit", new PCrit(Fix.AIM, tiers("pCrit"), null, null), null),
                        new MainSlot.Candidate("backstab", new Backstab(Fix.AIM, tiers("backstab"), null, null), null),
                        new MainSlot.Candidate("kbDisplacement", new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), null, null), null),
                        new MainSlot.Candidate("hitBait", new HitBait(Fix.AIM, tiers("hitBait"), null, null), null)));
                MainSlot slot = new MainSlot("engage", "engage", cands, p, s -> s.fight.engage(), null);
                var c = ctx(p);
                f.out.clear();
                var u = ChaseUtility.prepare(c);
                double best = Math.max(u.value(cands.get(0).skill(), c), Math.max(u.value(cands.get(1).skill(), c), u.value(cands.get(2).skill(), c)));
                slot.tick(mount, c, f);
                var key = slot.currentKey();
                assertFalse(java.util.Set.of("pCrit", "backstab", "axeBreak").contains(key), "没被打飞、对手没举盾: " + key);
                if (tier == 0) assertTrue(java.util.Set.of("critTiming", "sprintHit", "plainHit").contains(key), "档 0 = 不会: " + key);
                assertTrue(u.value(slot.current().skill, c.child(null, null, 7)) >= best - table.tieBand() - table.prefCost(), key);
            }
        }
    }

    /** 局面变了就换招，没有一条「举盾用这几招」的名单：盾举起来换破盾，放下来换回去；对手的盾一直漏就不再理它 */
    @Test
    void theBlockItselfDecidesWhetherToBreakIt() {
        ResolvedProfile p = legacy(4);
        Fix.flatProficiency(p);
        var me = f.snap.self;
        var t = f.target();
        me.mainHandClass = t.mainHandClass = "sword";
        me.sinceSwing = 20;
        f.snap.inv.bestMeleeDmg = 7;
        t.reachDist = 2.2;
        for (int leaks : new int[]{0, 8}) {
            MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                    new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                    new MainSlot.Candidate("axeBreak", new AxeBreak(Fix.AIM), Fix.NONE)), p, s -> s.fight.engage(), null);
            t.blocking = t.raising = false;
            t.shieldLeaks = leaks;
            f.next();
            slot.tick(mount, ctx(p), f);
            assertNotEquals("axeBreak", slot.currentKey());
            t.blocking = t.raising = true;
            t.raiseTicks = 5;
            f.next();
            slot.tick(mount, ctx(p), f);
            if (leaks == 0) assertEquals("axeBreak", slot.currentKey());
            else assertNotEquals("axeBreak", slot.currentKey(), "这面盾从来没挡住过");
        }
    }
}
