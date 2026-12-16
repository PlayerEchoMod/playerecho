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
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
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

/** sword_092 D2（AC-SWORD-D2）：挨打还手 tradeHit——反应先于接手的可用窗口、每次挨打一抽、出手与放弃线、下落时不丢暴击、在跑的 hitSelect 不抢、排在 pCrit 之前问 */
class TradeHitTest {
    private final Fix f = new Fix();
    private final ContentRegistry reg;
    private final Triggers log = new Triggers();
    private final SkillRun mount;

    TradeHitTest() throws Exception {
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

    /** 各档同一张表：反应固定 d tick，window 3、giveUp 4 */
    private static TierTable fixedReact(int d) {
        ProfParams p = new ProfParams() {
            public int tier() {
                return 3;
            }

            public String method() {
                return "test";
            }

            public Dist dist(String key) {
                if (key.equals("react")) return new Dist.Fixed(d);
                throw new IllegalArgumentException(key);
            }

            public double num(String key, double fallback) {
                return key.equals("window") ? 3 : key.equals("giveUp") ? 4 : fallback;
            }
        };
        return t -> t >= 1 ? p : null;
    }

    /** 这一 tick 挨打、蓄满、够得着 */
    private void hitNow() {
        f.snap.self.freshHit = true;
        f.snap.self.attackProgress = 1f;
        f.target().inReach = true;
    }

    private void nextQuiet() {
        f.next();
        f.snap.self.freshHit = false;
    }

    /** 反应 2 tick：挨打后第 2..4 tick 可用（window 3），之前之后都不可用；条件在那时逐项判 */
    @Test
    void availableOnlyAfterTheReactionForTheWindow() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(2), log, null);
        SkillContext c = f.ctx(null);
        f.snap.tick = 100;
        hitNow();
        assertFalse(th.ready(c), "挨打那一 tick：反应中，原技能照跑");
        nextQuiet();
        assertFalse(th.ready(c), "反应中");
        nextQuiet();
        assertTrue(th.ready(c), "挨打 + 2");
        f.snap.self.attackProgress = 0.85f;
        assertFalse(th.ready(c), "蓄力 < cooldownTarget 0.9（原技能先出手了就是这样）");
        f.snap.self.attackProgress = 1f;
        f.target().inReach = false;
        assertFalse(th.ready(c), "够不着");
        f.target().inReach = true;
        f.snap.self.usingItem = true;
        assertFalse(th.ready(c), "在用物品（举盾 / 吃）");
        f.snap.self.usingItem = false;
        f.snap.inv.slots.clear();
        assertFalse(th.ready(c), "没有剑、斧");
        f.snap.inv.slots.put("#sword", 0);
        tier("tradeHit", 0);
        assertFalse(th.ready(c), "档 0 不会");
        tier("tradeHit", 3);
        nextQuiet();
        assertTrue(th.ready(c), "挨打 + 3");
        nextQuiet();
        assertTrue(th.ready(c), "挨打 + 4");
        nextQuiet();
        assertFalse(th.ready(c), "挨打 + 5：窗口过了");
    }

    /** 窗口里再挨打：从新的那一下重新算；同一 tick 被问几次只抽一次，没挨打的 tick 不动随机流 */
    @Test
    void aNewerHitRestartsTheClockAndDrawsOncePerHit() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(2), log, null);
        SkillContext c = f.ctx(null);
        f.snap.tick = 100;
        hitNow();
        th.ready(c);
        nextQuiet();
        hitNow();
        assertFalse(th.ready(c), "101 又挨打");
        nextQuiet();
        assertFalse(th.ready(c), "按旧的那一下这里该可用了，按新的还在反应");
        nextQuiet();
        assertTrue(th.ready(c), "新的那一下 + 2");

        Fix a = new Fix(), b = new Fix();
        a.habits.nums.put("tier.tradeHit", 1.0);
        b.habits.nums.put("tier.tradeHit", 1.0);
        TradeHit ta = new TradeHit(Fix.AIM, tiers("tradeHit"), log, null), tb = new TradeHit(Fix.AIM, tiers("tradeHit"), log, null);
        for (int i = 0; i < 5; i++) {
            ta.ready(a.ctx(null));
            a.next();
        }
        assertEquals(Rng.seeded(1).nextDouble(), a.rng.nextDouble(), "没挨打的 tick 不抽");
        a.rng = Rng.seeded(1);
        a.snap.self.freshHit = b.snap.self.freshHit = true;
        ta.ready(a.ctx(null));
        for (int i = 0; i < 3; i++) tb.ready(b.ctx(null));
        assertEquals(a.rng.nextDouble(), b.rng.nextDouble(), "同一 tick 被问几次只抽一次");
    }

    /** 抽中那一 tick 准星对上就出手，能疾跑就按住 W + 疾跑，不为等疾跑拖 */
    @Test
    void strikesWhenAimedHoldingSprint() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(0), log, null);
        SkillContext c = f.ctx(null);
        f.snap.tick = 100;
        hitNow();
        assertTrue(th.ready(c));
        f.target().crosshair = true;
        SkillRun r = th.start(c);
        assertEquals(Status.SUCCESS, th.tick(r, c, f));
        Intent click = f.with(Channel.MOUSE_L);
        assertEquals(Button.CLICK, click.get(Channel.MOUSE_L));
        assertEquals(1, click.subPriority());
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT), "出手那一 tick 疾跑照按");
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
        assertEquals(100, r.plannedAttack);
        log.commit();
        assertEquals(1, log.get("tradeHit"));
    }

    /** 在空中下落、没在疾跑：原版出手就是暴击，不按 W + 疾跑；上升段、或已在疾跑（本来就不是暴击）照按 */
    @Test
    void fallingWithoutSprintKeepsTheCrit() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(0), log, null);
        SkillContext c = f.ctx(null);
        hitNow();
        f.target().crosshair = true;
        f.snap.self.onGround = false;
        f.snap.self.fallDistance = 0.3;
        f.snap.self.sprinting = false;
        assertEquals(Status.SUCCESS, th.tick(th.start(c), c, f));
        assertNotNull(f.get(Channel.MOUSE_L));
        assertNull(f.get(Channel.SPRINT), "下落中的暴击不丢");
        assertNull(f.get(Channel.MOVE_PLANAR));
        f.next();
        f.snap.self.fallDistance = 0;
        assertEquals(Status.SUCCESS, th.tick(th.start(c), c, f));
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT), "上升段：照按");
        f.next();
        f.snap.self.fallDistance = 0.3;
        f.snap.self.sprinting = true;
        assertEquals(Status.SUCCESS, th.tick(th.start(c), c, f));
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT), "已在疾跑：不是暴击，照按");
    }

    @Test
    void cannotSprintStillStrikesOnTime() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(0), log, null);
        SkillContext c = f.ctx(null);
        hitNow();
        f.snap.self.canSprint = false;
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, th.tick(th.start(c), c, f));
        assertNull(f.get(Channel.SPRINT));
    }

    /** giveUp 从抽中那一 tick 算：准星一直不在，第 0..3 tick 等，第 4 tick 失败；离开触及当 tick 失败 */
    @Test
    void givesUpFromThePickOrWhenLeavingReach() {
        tier("tradeHit", 3);
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(0), log, null);
        SkillContext c = f.ctx(null);
        hitNow();
        SkillRun r = th.start(c);
        f.snap.self.yaw = 180;
        f.target().crosshair = false;
        for (int i = 0; i < 4; i++) {
            assertEquals(Status.RUNNING, th.tick(r, c, f), "抽中后第 " + i + " tick");
            assertNull(f.get(Channel.MOUSE_L));
            f.next();
        }
        assertEquals(Status.FAILURE, th.tick(r, c, f), "giveUp 4");
        SkillRun r2 = th.start(c);
        f.next();
        f.target().inReach = false;
        assertEquals(Status.FAILURE, th.tick(r2, c, f), "离开触及");
    }

    /** 档 1（反应 2–6）：反应期间原技能照跑、不被抢；反应到点才换成还手 */
    @Test
    void tierOneDoesNotPreemptDuringTheReaction() {
        ResolvedProfile p = profile();
        p.override("tier.tradeHit", 1);
        p.override("tier.base", 1);
        p.overridePref("engage", "stub", 0.001);
        p.overridePref("engage", "tradeHit", 1000);
        f.snap.tick = 100;
        f.snap.self.attackProgress = 1f;
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("stub", new Stub(), null),
                new MainSlot.Candidate("tradeHit", new TradeHit(Fix.AIM, tiers("tradeHit"), log, null), null)), p, s -> s.fight.engage(), log);
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        slot.tick(mount, c, f);
        assertEquals("stub", slot.currentKey());
        nextQuiet();
        f.snap.self.freshHit = true;
        long hit = f.snap.tick;
        long took = -1;
        for (int i = 0; i < 10 && took < 0; i++) {
            slot.tick(mount, c, f);
            if ("tradeHit".equals(slot.currentKey())) took = f.snap.tick;
            nextQuiet();
        }
        assertTrue(took >= hit + 2 && took <= hit + 6, "档 1 反应 2–6 tick 后才接手，实际挨打 + " + (took - hit));
    }

    private ResolvedProfile profile() {
        ResolvedProfile p = HabitDraw.draw(reg.unit("null", null), Rng.seeded(5), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), 5).profile();
        p.override("tier.tradeHit", 3);
        p.override("tier.hitSelect", 3);
        p.override("tier.pCrit", 3);
        return p;
    }

    /** 在跑的是 hitSelect（有意等对手先打）：挨打的机会不抢；在跑的是别的招：同档、权重压倒时换成还手 */
    @Test
    void doesNotPreemptARunningHitSelect() {
        ResolvedProfile p = profile();
        p.overridePref("engage", "hitSelect", 0.001);
        p.overridePref("engage", "tradeHit", 1000);
        f.target().swingAgo = 5;
        f.snap.self.attackProgress = 1f;
        f.snap.tick = 100;
        TradeHit th = new TradeHit(Fix.AIM, fixedReact(0), log, null);
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("hitSelect", new HitSelect(Fix.AIM, tiers("hitSelect"), log, null), null),
                new MainSlot.Candidate("tradeHit", th, null)), p, s -> s.fight.engage(), log);
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        slot.tick(mount, c, f);
        assertEquals("hitSelect", slot.currentKey());
        f.next();
        f.snap.self.freshHit = true;
        slot.tick(mount, c, f);
        assertEquals("hitSelect", slot.currentKey(), "hitSelect 挨打后自己出手，tradeHit 不抢");

        Fix g = new Fix();
        g.snap.tick = 100;
        p.overridePref("engage", "stub", 0.001);
        MainSlot other = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("stub", new Stub(), null),
                new MainSlot.Candidate("tradeHit", new TradeHit(Fix.AIM, fixedReact(0), log, null), null)), p, s -> s.fight.engage(), log);
        SkillContext gc = new SkillContext(g.snap, null, null, p, null, g.rng, 7);
        other.tick(mount, gc, g);
        assertEquals("stub", other.currentKey());
        g.next();
        g.snap.self.freshHit = true;
        other.tick(mount, gc, g);
        assertEquals("tradeHit", other.currentKey());
    }

    /** 同一 tick 还手与 pCrit（反击：对手在空中、受击中）都出现：先问还手；还手开始后 pCrit 这次机会算用掉，下一 tick 不来抢 */
    @Test
    void askedBeforePCritAndConsumesTheSameTickChance() {
        ResolvedProfile p = profile();
        p.overridePref("engage", "tradeHit", 1000);
        p.overridePref("engage", "pCrit", 1000);
        f.snap.tick = 100;
        f.snap.self.attackProgress = 1f;
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("tradeHit", new TradeHit(Fix.AIM, fixedReact(0), log, null), null),
                new MainSlot.Candidate("pCrit", new PCrit(Fix.AIM, tiers("pCrit"), log, null), null)), p, s -> s.fight.engage(), log);
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        f.snap.self.yaw = 180;
        f.target().crosshair = false;
        f.target().onGround = false;
        f.target().hurtTime = 5;
        f.snap.self.freshHit = true;
        slot.tick(mount, c, f);
        assertEquals("tradeHit", slot.currentKey(), "没有运行中的技能、两个机会同 tick：按顺序先问还手");
        f.next();
        f.snap.self.freshHit = false;
        slot.tick(mount, c, f);
        assertEquals("tradeHit", slot.currentKey(), "pCrit 的边沿在上一 tick 已记下，不再抢");
    }

    /** 一直跑着、不出手的桩技能 */
    private static final class Stub implements Skill {
        public String id() {
            return "stub";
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
            return Status.RUNNING;
        }

        public Interruptibility interruptibility(SkillRun r) {
            return Interruptibility.ANY;
        }
    }
}
