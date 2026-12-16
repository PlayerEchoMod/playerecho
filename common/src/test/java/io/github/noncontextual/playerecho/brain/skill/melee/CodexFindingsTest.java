package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 1b 审计（round 2）逐条复现：每条先写成会失败的测试，修好后留作回归 */
class CodexFindingsTest {
    private final Fix f = new Fix();
    private final ContentRegistry reg;
    private final Triggers log = new Triggers();
    private final SkillRun mount;

    CodexFindingsTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        f.habits.nums.put("shield.faceDot", 0.5);
        mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
    }

    private TierTable tiers(String id) {
        SkillDef d = reg.skill(id);
        return t -> d.tier(String.valueOf(t));
    }

    private void tier(String id, int t) {
        f.habits.nums.put("tier." + id, (double) t);
    }

    private void cooldown(int ticksSinceSwing) {
        f.snap.self.sinceSwing = ticksSinceSwing;
        f.snap.self.attackProgress = Math.min(1f, (ticksSinceSwing + 0.5f) / 12.5f);
    }

    private SkillContext ctx() {
        return f.ctx(null);
    }

    private ResolvedProfile legacy(long seed) {
        return HabitDraw.draw(reg.unit("null", null), Rng.seeded(seed), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), seed).profile();
    }

    // ---------------- P1 AxeBreak 只认看得见、连续的举盾 ----------------

    @Test
    void axeBreakIgnoresShieldRaisedOutOfSight() {
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.blockingTicks = 50;
        t.crosshair = true;
        t.visible = false;
        AxeBreak legacyAxe = new AxeBreak(Fix.AIM);
        assertFalse(legacyAxe.ready(ctx()), "L 档：看不见的举盾不算");
        AxeBreak tiered = new AxeBreak(Fix.AIM, tiers("axeBreak"), log);
        tier("axeBreak", 3);
        assertFalse(tiered.ready(ctx()), "档位：看不见的举盾不算");
    }

    @Test
    void blockingTicksRestartAfterAnObservationGap() {
        int b = 0;
        for (int i = 0; i < 10; i++) b = io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(b, true, true);
        assertEquals(10, b);
        b = io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(b, false, true);
        assertEquals(0, b, "看不见的一 tick：观察中断");
        b = io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(b, true, true);
        assertEquals(1, b, "重新看见：反应窗口从头算");
        assertEquals(0, io.github.noncontextual.playerecho.brain.core.Mechanics.seenBlocking(7, true, false));
    }

    // ---------------- pCrit 只经 E5 抽 ----------------

    @Test
    void pCritIsDrawnOnlyThroughE5() {
        f.rng = Rng.seeded(5);
        int n = 4000, picked = 0;
        for (int i = 0; i < n; i++) {
            ResolvedProfile p = legacy(i);
            Fix.flatProficiency(p);
            p.override("tier.pCrit", 3);
            PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, null);
            MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT),
                    new MainSlot.Candidate("sprintHit", new SprintHit(Fix.AIM), Fix.SPRINT),
                    new MainSlot.Candidate("pCrit", pc, null)), p, s -> s.fight.engage(), null);
            // 着地挨打（让 pCrit 记下起跳），下一 tick 被打飞、没有运行中的主技能
            f.snap.tick = 100;
            f.snap.self.onGround = true;
            f.snap.self.freshHit = true;
            f.snap.self.pos = Vec3.ZERO;
            f.snap.self.attackProgress = 1;
            f.snap.self.sinceSwing = 0;
            pc.ready(new SkillContext(f.snap, null, null, p, null, f.rng, 7));
            f.snap.tick = 101;
            f.snap.self.onGround = false;
            f.snap.self.freshHit = false;
            f.snap.self.pos = new Vec3(0, 0.4, 0);
            f.snap.self.vel = new Vec3(0, 0.3, 0);
            f.out.clear();
            slot.tick(mount, new SkillContext(f.snap, null, null, p, null, f.rng, 7), f);
            if (slot.current() != null && slot.current().skill.id().equals("pCrit")) picked++;
        }
        double rate = picked / (double) n, expect = 0.5 / (0.5 + 1.0);
        assertEquals(expect, rate, 3 * Math.sqrt(expect * (1 - expect) / n), "E5 一次：w_pCrit / (w_pCrit + 其余可用权重)");
    }

    // ---------------- Backstab 选近的一侧（镜像两个位置） ----------------

    @Test
    void backstabTierThreeTakesTheShorterSideBothMirrors() {
        tier("backstab", 3);
        Backstab bs = new Backstab(Fix.AIM, tiers("backstab"), log, null);
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.pos = Vec3.ZERO;
        t.eye = new Vec3(0, 1.62, 0);
        t.headYaw = 0;  // 面朝 +z
        for (int sx : new int[]{1, -1}) {
            f.snap.self.pos = new Vec3(2 * sx, 0, 1);
            SkillRun r = bs.start(ctx());
            Vec3 p = Backstab.behindPoint(t, (int) r.param("side"));
            assertEquals(sx, Math.signum(p.x()), "我在 x = " + 2 * sx + "：从同一侧绕，背后那一点也在这一侧");
        }
    }

    // ---------------- HitBait 点空被拒：不前进 ----------------

    @Test
    void hitBaitRetriesADeniedBaitClick() {
        tier("hitBait", 1);
        HitBait hb = new HitBait(Fix.AIM, tiers("hitBait"), log, null);
        Snapshot.EnemyView t = f.target();
        cooldown(1);
        SkillRun r = hb.start(ctx());
        t.inReach = false;
        t.dist = 3.6;
        t.pos = new Vec3(0, 0, 3.6);
        t.eye = new Vec3(0, 1.62, 3.6);
        hb.tick(r, ctx(), f);
        Intent click = f.with(Channel.MOUSE_L);
        assertNotNull(click);
        r.denied(click);  // 仲裁器把这一捆整捆拒了
        f.next();
        f.snap.report.attack = Snapshot.Outcome.NONE;
        hb.tick(r, ctx(), f);
        assertNotNull(f.with(Channel.MOUSE_L), "被拒的点空重发，不跳到 PUNISH");
        assertEquals(0, log.get("hitBait:lost:none"));
    }

    // ---------------- MainSlot 目标作废时清干净 ----------------

    /** 交出手捆、记待定标签的桩技能 */
    private static final class Tagger implements Skill {
        final Triggers log;
        final String tag;

        Tagger(Triggers log, String tag) {
            this.log = log;
            this.tag = tag;
        }

        public String id() {
            return tag;
        }

        public Set<Purpose> purposes() {
            return Set.of(Purpose.ATTACK);
        }

        public boolean ready(SkillContext c) {
            return c.target() != null;
        }

        public double suitability(SkillContext c) {
            return 1;
        }

        public Range effectiveRange(SkillContext c) {
            return new Range(0, 3);
        }

        public SkillRun start(SkillContext c) {
            return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, null);
        }

        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            out.submit(Intent.of(r).put(Channel.MOUSE_L, Button.CLICK));
            log.pending(tag);
            return Status.SUCCESS;
        }

        public Interruptibility interruptibility(SkillRun r) {
            return Interruptibility.ANY;
        }
    }

    /** 交出手捆、不记标签的桩技能（跳劈 / 疾跑一击就是这样） */
    private static final class NoTag implements Skill {
        public String id() {
            return "noTag";
        }

        public Set<Purpose> purposes() {
            return Set.of(Purpose.ATTACK);
        }

        public boolean ready(SkillContext c) {
            return c.target() != null;
        }

        public double suitability(SkillContext c) {
            return 1;
        }

        public Range effectiveRange(SkillContext c) {
            return new Range(0, 3);
        }

        public SkillRun start(SkillContext c) {
            return new SkillRun(this, Purpose.ATTACK, Band.MAIN, c.regOrder, c.snap.tick, null);
        }

        public Status tick(SkillRun r, SkillContext c, IntentSink out) {
            out.submit(Intent.of(r).put(Channel.MOUSE_L, Button.CLICK));
            return Status.SUCCESS;
        }

        public Interruptibility interruptibility(SkillRun r) {
            return Interruptibility.ANY;
        }
    }

    @Test
    void targetChangeDiscardsPendingTag() {
        ResolvedProfile p = legacy(1);
        p.overridePref("engage", "critTiming", 1);
        p.overridePref("engage", "sprintHit", 0);
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new Tagger(log, "stale"), null),
                new MainSlot.Candidate("sprintHit", new NoTag(), null)), p, s -> s.fight.engage(), log);
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        slot.tick(mount, c, f);  // 交了出手捆、记下 stale
        // 出手没执行（回报 NONE），目标就换了人；新目标抽到不记标签的出手
        f.next();
        f.target().id = 99;
        p.overridePref("engage", "critTiming", 0);
        p.overridePref("engage", "sprintHit", 1);
        slot.tick(mount, c, f);
        f.next();
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        slot.tick(mount, c, f);
        assertEquals(1, log.get("exec:sprintHit"));
        assertEquals(0, log.get("stale"), "旧目标上没执行的出手不能在新目标的出手执行时计数");
    }

    @Test
    void targetChangeResetsChanceEdge() {
        ResolvedProfile p = legacy(2);
        p.override("tier.pCrit", 3);
        p.overridePref("engage", "pCrit", 1000);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, null);
        Tagger other = new Tagger(log, "x");
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", other, null),
                new MainSlot.Candidate("pCrit", pc, null)), p, s -> s.fight.engage(), log);
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        // 对手在空中、被我打过：落地时机（counter）机会一直成立
        f.target().onGround = false;
        f.target().hurtTime = 5;
        f.snap.self.attackProgress = 1;
        slot.tick(mount, c, f);
        assertEquals("pCrit", slot.current().skill.id());
        // 换了目标，新目标同样是机会：边沿要重新算
        f.next();
        f.target().id = 77;
        slot.tick(mount, c, f);
        assertNotNull(slot.current());
        assertEquals("pCrit", slot.current().skill.id(), "新目标的机会不能被旧目标留下的边沿状态压住");
    }

    // ---------------- KeepRange：换目标 / 被拒不前进 ----------------

    private KeepRange sHolding() {
        tier("keepRange", 1);
        f.habits.nums.put("keepRange.use", 1.0);
        KeepRange kr = new KeepRange(tiers("keepRange"), log);
        cooldown(2);
        f.snap.report.swung = true;
        f.snap.self.hitsInRow = 2;
        return kr;
    }

    @Test
    void keepRangeDropsSHoldOnTargetChange() {
        KeepRange kr = sHolding();
        SkillRun r = kr.start(ctx());
        kr.tick(r, ctx(), f);
        assertEquals(new Move(-1, 0), f.get(Channel.MOVE_PLANAR));
        f.next();
        f.snap.report.swung = false;
        f.target().id = 42;
        f.snap.self.hitsInRow = 0;
        kr.tick(r, ctx(), f);
        assertNotEquals(new Move(-1, 0), f.get(Channel.MOVE_PLANAR), "换了对手：上一个对手的 S-hold 作废");
    }

    @Test
    void keepRangeDeniedSHoldTicksDoNotAdvance() {
        KeepRange kr = sHolding();
        SkillRun r = kr.start(ctx());
        kr.tick(r, ctx(), f);
        int planned = kr.sHoldLeft() + 1;
        Intent s = f.with(Channel.MOVE_PLANAR);
        r.denied(s);  // 仲裁器回调：SkillRun.denied → KeepRange.denied
        int granted = 0;
        for (int i = 0; i < 40 && (kr.sHoldLeft() > 0 || i == 0); i++) {
            f.next();
            f.snap.report.swung = false;
            kr.tick(r, ctx(), f);
            if (new Move(-1, 0).equals(f.get(Channel.MOVE_PLANAR))) granted++;
        }
        assertEquals(planned, granted, "被拒的那一 tick 不算：S-hold 实际按满抽到的 tick 数");
    }

    // ---------------- 疾跑尾段：出手执行后才换计划 ----------------

    @Test
    void deniedTechniqueAttackKeepsTheRunningTail() {
        SprintHit sp = new SprintHit(Fix.AIM);
        Skill tail = sp.tail();
        SkillRun tr = tail.start(ctx());
        f.snap.self.sprinting = true;
        sp.startTail(ctx());
        assertNull(sp.plan(), "交出手捆时只是待定");
        f.next();
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = true;
        f.snap.self.sprinting = false;
        tail.tick(tr, ctx(), f);
        SprintHit.Plan a = sp.plan();
        assertNotNull(a, "执行了才生效");
        // 一招技巧交了疾跑出手捆（被拒了）
        f.next();
        f.snap.report.attack = Snapshot.Outcome.NONE;
        f.snap.self.sprinting = true;
        sp.startTail(ctx());
        tail.tick(tr, ctx(), f);
        f.next();
        f.snap.report.attack = Snapshot.Outcome.NONE;
        f.snap.report.hitEntity = false;
        f.snap.self.sprinting = false;
        tail.tick(tr, ctx(), f);
        assertSame(a, sp.plan(), "没执行的出手不能替换正在走的重置计划");
    }

    // ---------------- HitBait 看对手的触及 ----------------

    @Test
    void hitBaitWaitsUntilOutsideTheOpponentsReach() {
        tier("hitBait", 1);
        HitBait hb = new HitBait(Fix.AIM, tiers("hitBait"), log, null);
        Snapshot.EnemyView t = f.target();
        cooldown(1);
        SkillRun r = hb.start(ctx());
        // 我高 1.5 格、水平 3.2 格：我够不着他（眼到他碰撞箱 ≈ 3.19），他够得着我（他眼到我碰撞箱 ≈ 2.9）
        f.snap.self.pos = new Vec3(0, 1.5, 0);
        f.snap.self.eye = new Vec3(0, 3.12, 0);
        t.pos = new Vec3(0, 0, 3.2);
        t.eye = new Vec3(0, 1.62, 3.2);
        t.dist = Math.hypot(3.2, 1.5);
        t.inReach = false;
        hb.tick(r, ctx(), f);
        assertNull(f.with(Channel.MOUSE_L), "还在对手触及内：继续退，不点空");
        assertEquals(new Move(-1, 0), f.get(Channel.MOVE_PLANAR));
    }

    // ---------------- pCrit 落地时机的期限 / kbDisplacement 放弃时刻 ----------------

    @Test
    void pCritCounterDoesNotExecuteAfterTheTwoTickWindow() {
        tier("pCrit", 3);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, null);
        Snapshot.EnemyView t = f.target();
        t.onGround = false;
        t.hurtTime = 5;
        f.snap.self.attackProgress = 0.5f;
        assertTrue(pc.ready(ctx()));
        SkillRun r = pc.start(ctx());
        r.param("react", 0);
        pc.tick(r, ctx(), f);
        // 第 L tick 的 END 看到落地；出手在下一 tick HEAD 执行，所以 END 决策最晚在 L + 1
        long land = f.snap.tick + 1;
        Status st = Status.RUNNING;
        for (long tick = land; tick <= land + 2 && st == Status.RUNNING; tick++) {
            f.next();
            t.onGround = true;
            t.crosshair = true;
            f.snap.self.attackProgress = tick == land + 2 ? 1f : 0.5f;
            st = pc.tick(r, ctx(), f);
            if (tick == land + 2) assertNull(f.with(Channel.MOUSE_L), "L + 2 的 END 决策要到 L + 3 才执行，超出落地后 2 tick");
        }
    }

    @Test
    void kbDisplacementGivesUpAtItsLimitAfterDue() {
        tier("kbDisplacement", 1);
        KbDisplacement kb = new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), log, null);
        f.target().inReach = true;
        cooldown(0);
        SkillRun r = kb.start(ctx());
        cooldown(20);
        int offset = 0;
        Status st = Status.RUNNING;
        while (st == Status.RUNNING && offset < 30) {
            st = kb.tick(r, ctx(), f);  // 一直不在疾跑：出不了手
            if (st == Status.RUNNING) {
                f.next();
                offset++;
            }
        }
        assertEquals(Status.FAILURE, st);
        assertEquals(KbDisplacement.GIVE_UP, offset, "出手时刻（offset 0）起等满 GIVE_UP tick 放弃");
    }

    // ---------------- axeBreak 同 tick 率按实际切斧 / 出手 tick 量 ----------------

    @Test
    void axeBreakSameTickRateFromExecutedTicks() {
        // 0.9.3 F2：档 3 0.85（= 作者木桩）；完全体（tier.perfect）每次都同 tick
        assertEquals(0.85, sameTickRate(false), 4 * Math.sqrt(0.85 * 0.15 / 5000), "档 3 实际同 tick 切斧出手的比例（规格 0.85）");
        assertEquals(1.0, sameTickRate(true), 0, "完全体实际同 tick 切斧出手的比例（规格 1.0）");
    }

    private double sameTickRate(boolean perfect) {
        tier("axeBreak", 3);
        f.habits.nums.put("tier.perfect", perfect ? 1.0 : 0.0);
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.blockingTicks = 20;
        t.crosshair = true;
        int n = 5000, same = 0, clicks = 0;
        for (int i = 0; i < n; i++) {
            AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), null);
            f.snap.self.mainHandClass = "sword";
            SkillRun r = axe.start(ctx());
            long selectTick = -1, clickTick = -1;
            for (int k = 0; k < 4 && clickTick < 0; k++) {
                f.next();
                axe.tick(r, ctx(), f);
                for (Intent it : f.out) {
                    if ("#axe".equals(it.get(Channel.HOTBAR)) && selectTick < 0) selectTick = f.snap.tick;
                    if (it.get(Channel.MOUSE_L) == Button.CLICK) clickTick = f.snap.tick;
                }
                // 执行：选格本 tick 生效
                if (selectTick >= 0) f.snap.self.mainHandClass = "axe";
            }
            if (clickTick < 0) continue;
            clicks++;
            if (clickTick == selectTick) same++;
        }
        assertEquals(n, clicks);
        return same / (double) clicks;
    }
    // ---------------- AC-1b-11 出手距离约束 ----------------

    @Test
    void attackSkillsCloseInBeyondHitDistanceThenGiveUpAfterCloseTicks() {
        f.habits.nums.put("spacing.hitDistance", 2.0);
        f.habits.nums.put("spacing.hitTolerance", 0.4);
        f.habits.nums.put("spacing.closeTicks", 10.0);
        Snapshot.EnemyView t = f.target();
        t.crosshair = true;
        // first_principles_1104 D4（群聊 #8，11-04 实测）：触及内永远不拦出手；约束只管够不着（inReach = false）时往前走多少
        t.inReach = true;
        t.dist = 2.8;
        SkillRun r0 = new PlainHit(Fix.AIM).start(ctx());
        cooldown(15);
        assertEquals(Status.SUCCESS, new PlainHit(Fix.AIM).tick(r0, ctx(), f), "触及内比 d_hit + 0.4 远也照常出手");
        f.next();
        t.inReach = false;
        PlainHit plain = new PlainHit(Fix.AIM);
        SkillRun r = plain.start(ctx());
        cooldown(15);
        int ticks = 0;
        Status st = Status.RUNNING;
        while (st == Status.RUNNING && ticks < 20) {
            st = plain.tick(r, ctx(), f);
            if (st == Status.RUNNING) {
                assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR), "比 d_hit + 0.4 远：先走近");
                assertNull(f.get(Channel.MOUSE_L));
                f.next();
                ticks++;
            }
        }
        assertEquals(10, ticks, "走满 closeTicks 仍没走近：照常出手");
        // 走近了就出手
        SkillRun r2 = plain.start(ctx());
        f.next();
        t.dist = 2.3;
        t.inReach = true;
        assertEquals(Status.SUCCESS, plain.tick(r2, ctx(), f));
        // 跳劈：太远不起跳，先走近
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillRun r3 = crit.start(ctx());
        f.next();
        t.dist = 3.0;
        t.inReach = false;
        cooldown(6);
        crit.tick(r3, f.ctx(Fix.CRIT), f);
        assertNull(f.get(Channel.JUMP), "离起跳时刻到了但太远：不跳");
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
        f.next();
        t.dist = 2.2;
        t.inReach = true;
        crit.tick(r3, f.ctx(Fix.CRIT), f);
        assertEquals(Boolean.TRUE, f.get(Channel.JUMP), "走近了再跳");
    }

    @Test
    void spacingGateOffWithoutHitDistanceHabit() {
        Snapshot.EnemyView t = f.target();
        t.crosshair = true;
        t.dist = 2.9;
        PlainHit plain = new PlainHit(Fix.AIM);
        SkillRun r = plain.start(ctx());
        cooldown(15);
        assertEquals(Status.SUCCESS, plain.tick(r, ctx(), f), "没有 spacing.hitDistance 的档案：照旧冷却到就出手");
    }
}
