package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** MainSlot 接管旧 critPlan：legacy 权重 6 : 4、举盾桶换斧、跳劈放弃后同 tick 改抽 */
class MainSlotTest {
    private final Fix f = new Fix();
    private final ResolvedProfile legacy;
    private final CritTiming crit = new CritTiming(Fix.AIM);
    private final SprintHit sprint = new SprintHit(Fix.AIM);
    private final AxeBreak axe = new AxeBreak(Fix.AIM);
    private final MainSlot slot;
    private final SkillRun mount;

    MainSlotTest() throws Exception {
        legacy = HabitDraw.draw(ContentRegistry.load(ContentRegistry.classpath()).unit("null", null), Rng.seeded(3)).profile();
        // 这里测确认 / 重试 / 失败冷却：出手距离约束（AC-1b-11）关掉，靶子 2.5 格不算太远
        legacy.override("spacing.hitDistance", 3.0);
        slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", crit, Fix.CRIT),
                new MainSlot.Candidate("sprintHit", sprint, Fix.SPRINT), new MainSlot.Candidate("plainHit", new PlainHit(Fix.AIM), Fix.NONE),
                new MainSlot.Candidate("axeBreak", axe, Fix.NONE)), legacy, s -> s.fight.engage());
        mount = new SkillRun(slot, null, Band.MAIN, 7, 0, null);
        f.snap.self.attackProgress = 0;
        f.snap.self.sinceSwing = 0;
    }

    private SkillContext ctx() {
        return new SkillContext(f.snap, null, null, legacy, null, f.rng, 7);
    }

    @Test
    void drawsCritSixTenthsAndRedrawsOnlyAfterTheAttackEnds() {
        f.rng = Rng.seeded(42);
        int n = 20_000;
        for (int i = 0; i < n; i++) {
            MainSlot s = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", crit, Fix.CRIT),
                    new MainSlot.Candidate("sprintHit", sprint, Fix.SPRINT), new MainSlot.Candidate("plainHit", new PlainHit(Fix.AIM), Fix.NONE),
                    new MainSlot.Candidate("axeBreak", axe, Fix.NONE)), legacy, x -> x.fight.engage());
            s.tick(mount, ctx(), f);
            f.out.clear();
            if (i == 0) {
                SkillRun first = s.current();
                s.tick(mount, ctx(), f);
                assertSame(first, s.current(), "运行中不重抽");
                assertEquals(7, first.regOrder(), "主技能按槽的挂载位置仲裁");
            }
            slot.picks().merge(s.current().skill.id(), 1, Integer::sum);
        }
        // 这份档案没抽档位：各招都回落到底子 1，plainHit（maxTier 1）同档，I17 后按 0.05 分到份额（0.8.3 第 6 步）
        double p = slot.picks().getOrDefault("critTiming", 0) / (double) n, ph = slot.picks().getOrDefault("plainHit", 0) / (double) n;
        assertEquals(0.6 / 1.05, p, 4.89 * Math.sqrt(0.25 / n), "prefs.engage critTiming 0.6 / (0.6 + 0.4 + 0.05)");
        assertEquals(0.05 / 1.05, ph, 4.89 * Math.sqrt(0.05 / n), "plainHit 同档份额");
    }

    @Test
    void targetBlockingSwitchesToAxeBreakImmediately() {
        slot.tick(mount, ctx(), f);
        String first = slot.current().skill.id();
        assertNotEquals("axeBreak", first);
        f.target().blocking = true;
        f.next();
        slot.tick(mount, ctx(), f);
        assertEquals("axeBreak", slot.current().skill.id(), "当前技能在举盾桶里权重 0，让出");
        assertEquals("#axe", f.get(Channel.HOTBAR));
        f.target().blocking = false;
        f.next();
        slot.tick(mount, ctx(), f);
        assertNotEquals("axeBreak", slot.current().skill.id(), "放下盾：斧 FAILURE，同 tick 改抽");
    }

    @Test
    void draftUsesTheFightPhaseAtItsRosterSlot() {
        slot.draftSelection();
        f.snap.fight.reset();
        var context = ctx();
        long draws = Rng.DRAWS[0];
        var work = slot.draft(mount, context);
        assertNotNull(work);
        assertEquals(draws, Rng.DRAWS[0]);
        assertNull(slot.current());
        assertTrue(f.out.isEmpty());

        f.snap.fight.phase = Snapshot.FightView.Phase.ENGAGE;
        assertTrue(work.commit(f));
        assertNotNull(slot.current());
        assertTrue(Rng.DRAWS[0] > draws);
        assertFalse(f.out.isEmpty());
    }

    @Test
    void draftRejectionLeavesRosterRecomputationUntouched() {
        slot.draftSelection();
        var context = ctx();
        long draws = Rng.DRAWS[0];
        var work = slot.draft(mount, context);
        assertNotNull(work);
        f.target().blocking = true;
        assertFalse(work.commit(f));
        assertEquals(draws, Rng.DRAWS[0]);
        assertNull(slot.current());
        assertTrue(f.out.isEmpty());
        slot.tick(mount, context, f);
        assertEquals("axeBreak", slot.currentKey());
    }

    /**
     * 11-07（hotbar_v2 §1 §2 迁移补漏，AC-KIT-17④）：斧只在背包主区（将军默认 kit）→ 斧破盾照样可选；在跑时槽报招式物品 #axe（Brain 统一前奏取物），
     * 斧没上快捷栏前不出手不切格；取上来以后照常切斧砍。改前 ready 只认快捷栏，将军永远不破盾
     */
    @Test
    void axeOnlyInTheBackpackIsFetchedThenBreaksTheShield() {
        f.snap.inv.slots.remove("#axe");
        f.snap.inv.packSlots.put("#axe", 20);
        assertEquals("#axe", axe.moveItem(new SkillContext(f.snap, null, Fix.NONE, legacy, null, f.rng, 7)));
        slot.tick(mount, ctx(), f);
        assertNull(slot.moveItem(ctx()), "not running axeBreak: no move item");
        f.target().blocking = true;
        f.next();
        slot.tick(mount, ctx(), f);
        assertEquals("axeBreak", slot.current().skill.id(), "axe in the backpack still makes axeBreak feasible");
        assertNull(f.get(Channel.HOTBAR), "no hotbar pick while the axe is still in the backpack");
        assertNull(f.get(Channel.MOUSE_L), "no strike before the axe is fetched");
        assertEquals("#axe", slot.moveItem(ctx()), "the slot reports the axe for the Brain prelude");
        // 前奏取完：斧到了快捷栏 4
        f.snap.inv.packSlots.remove("#axe");
        f.snap.inv.slots.put("#axe", 4);
        f.next();
        assertNull(slot.moveItem(ctx()), "fetched: nothing left to move");
        slot.tick(mount, ctx(), f);
        assertEquals("axeBreak", slot.current().skill.id());
        assertEquals("#axe", f.get(Channel.HOTBAR), "now selects the fetched axe");
        // 斧哪儿都没有：不可行
        f.snap.inv.slots.remove("#axe");
        assertFalse(axe.ready(new SkillContext(f.snap, null, Fix.NONE, legacy, null, f.rng, 7)));
    }

    @Test
    void pausedOutsideReachKeepsTheRunAndForwardsPlannedAttack() {
        slot.tick(mount, ctx(), f);
        SkillRun run = slot.current();
        assertEquals(run.plannedAttack, mount.plannedAttackTick());
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        f.next();
        slot.tick(mount, ctx(), f);
        assertTrue(f.out.isEmpty());
        assertSame(run, slot.current());
        assertEquals(SkillRun.NO_PLAN, mount.plannedAttackTick(), "暂停时不声明出手时刻");
    }

    /** 跳劈抽中、跑到 abortAfter 仍没出手：同一 tick 进失败冷却并改抽，新技能这一 tick 就申请 */
    @Test
    void critAbortFallsThroughToAnotherAttackSameTick() {
        MainSlot s = null;
        for (int seed = 1; s == null; seed++) {
            f.rng = Rng.seeded(seed);
            MainSlot t = newSlot();
            t.tick(mount, ctx(), f);
            if (t.current().skill == crit) s = t;
            f.out.clear();
        }
        SkillRun critRun = s.current();
        // 冷却早已到、一直在地面：每 tick 起跳等下落，等满 abortAfter（Fix.CRIT 12）个出手 tick
        f.snap.self.sinceSwing = 100;
        int ticks = 0;
        while (s.current() == critRun) {
            f.next();
            s.tick(mount, ctx(), f);
            ticks++;
            assertTrue(ticks <= 20, "跳劈应在 abortAfter 后放弃");
        }
        assertEquals(14, ticks, "13 个出手 tick 在等（WAIT 0..12），第 14 个放弃");
        SkillRun next = s.current();
        assertNotNull(next, "同一 tick 改抽");
        assertEquals("sprintHit", next.skill.id(), "跳劈在失败冷却里");
        assertTrue(f.out.stream().anyMatch(i -> i.owner() == next), "新技能同一 tick 就申请");
        assertTrue(f.out.stream().noneMatch(i -> i.owner() == critRun), "放弃的跳劈这一 tick 不再申请");
    }

    private MainSlot newSlot() {
        return new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", crit, Fix.CRIT),
                new MainSlot.Candidate("sprintHit", sprint, Fix.SPRINT), new MainSlot.Candidate("plainHit", new PlainHit(Fix.AIM), Fix.NONE),
                new MainSlot.Candidate("axeBreak", axe, Fix.NONE)), legacy, x -> x.fight.engage());
    }

    /** 只剩疾跑一击可抽（水里不跳劈）、不能疾跑（直接出手）、冷却早到、准星在目标上：第一 tick 就交出手捆 */
    private SkillRun clickNow() {
        f.snap.self.inWater = true;
        f.snap.self.canSprint = false;
        f.snap.self.sinceSwing = 100;
        f.target().crosshair = true;
        slot.tick(mount, ctx(), f);
        SkillRun run = slot.current();
        assertEquals("sprintHit", run.skill.id());
        assertNotNull(f.with(Channel.MOUSE_L), "交了出手捆");
        return run;
    }

    @Test
    void deniedClickRetriesWithTheSameRunAndK() {
        SkillRun run = clickNow();
        double k = run.param(MeleeSkill.K);
        run.denied(f.with(Channel.MOUSE_L));
        f.next();
        slot.tick(mount, ctx(), f);
        assertSame(run, slot.current(), "出手捆被拒：不重抽");
        assertEquals(k, run.param(MeleeSkill.K), "k 不重抽");
        assertNotNull(f.with(Channel.MOUSE_L), "下一 tick 重新申请");
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.self.sinceSwing = 0;
        f.next();
        slot.tick(mount, ctx(), f);
        assertNotSame(run, slot.current(), "回报 EXECUTED：完成，同一 tick 重抽");
        assertNull(f.with(Channel.MOUSE_L), "新的一次按新 k 等冷却");
    }

    @Test
    void clickDeniedMoreThanMaxDeniedFails() {
        SkillRun run = clickNow();
        for (int i = 0; i < SkillRun.MAX_DENIED; i++) {
            run.denied(f.with(Channel.MOUSE_L));
            f.next();
            slot.tick(mount, ctx(), f);
            assertSame(run, slot.current(), "被拒第 " + (i + 1) + " 次仍重试");
        }
        run.denied(f.with(Channel.MOUSE_L));
        f.next();
        slot.tick(mount, ctx(), f);
        assertNotSame(run, slot.current(), "连续被拒超过 MAX_DENIED：FAILURE");
        assertTrue(slot.selector().cooling("sprintHit", f.snap.tick), "疾跑一击进失败冷却");
        assertEquals("plainHit", slot.current().skill.id(), "同 tick 改抽（其余都被门控时权重 0 的均匀抽）");
    }

    @Test
    void droppedClickRetriesOnceThenFails() {
        SkillRun run = clickNow();
        f.snap.report.attack = Snapshot.Outcome.DROPPED_USING;
        f.next();
        slot.tick(mount, ctx(), f);
        assertSame(run, slot.current(), "执行时被丢弃：重试一次");
        assertNotNull(f.with(Channel.MOUSE_L));
        f.next();
        slot.tick(mount, ctx(), f);
        assertNotSame(run, slot.current(), "再被丢弃：FAILURE");
        assertTrue(slot.selector().cooling("sprintHit", f.snap.tick));
    }

    @Test
    void targetLossOrReplacementAbortsTheRun() {
        slot.tick(mount, ctx(), f);
        SkillRun run = slot.current();
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        f.next();
        slot.tick(mount, ctx(), f);
        assertSame(run, slot.current(), "离开触及：暂停保留");
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE;
        Snapshot.EnemyView b = new Snapshot.EnemyView();
        b.id = 5;
        b.dist = 2.5;
        b.eye = f.target().eye;
        b.pos = f.target().pos;
        b.facingDot = 1;
        b.visible = true;
        f.snap.targets.set(0, b);
        f.next();
        slot.tick(mount, ctx(), f);
        assertNotSame(run, slot.current(), "换了目标：作废，按新目标重抽");
        SkillRun second = slot.current();
        f.snap.targets.clear();
        f.next();
        slot.tick(mount, ctx(), f);
        assertNull(slot.current(), "目标没了：作废");
        assertNotSame(second, slot.current());
    }
}
