package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** C5 触及内近战技能的逐 tick 时间线（L 档 = 旧 BotUnit 的对应分支；k 抖动见 ClickKTest） */
class MeleeTimelineTest {
    private final Fix f = new Fix();

    /** 冷却从挥手起每 tick 涨 1/12.5（剑） */
    private void cooldown(int ticksSinceSwing) {
        f.snap.self.sinceSwing = ticksSinceSwing;
        f.snap.self.attackProgress = Math.min(1f, (ticksSinceSwing + 0.5f) / 12.5f);
    }

    @Test
    void critJumpsRiseTicksBeforeReadyAndStrikesWhileFalling() {
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        cooldown(0);
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        assertNull(f.get(Channel.JUMP), "离出手还远不跳");
        assertEquals("#sword", f.get(Channel.HOTBAR));
        int jumpAt = -1;
        for (int t = 1; t < 12 && jumpAt < 0; t++) {
            f.next();
            cooldown(t);
            crit.tick(r, c, f);
            if (Boolean.TRUE.equals(f.get(Channel.JUMP))) jumpAt = t;
        }
        assertEquals(4, jumpAt, "冷却 0.9 在第 11 tick（END），提前 riseTicks = 7 tick 起跳");
        assertEquals(f.snap.tick + 7, r.plannedAttack, "起跳那一 tick：eta = riseTicks");
        f.next();
        cooldown(11);
        f.snap.self.onGround = false;
        f.snap.self.fallDistance = 0.2;
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L));
        assertEquals("#sword", f.with(Channel.MOUSE_L).get(Channel.HOTBAR), "出手捆带 HOTBAR [U5]");
        assertInstanceOf(Aim.class, f.get(Channel.LOOK), "出手阶段持续瞄准");
    }

    @Test
    void critReleasesShieldFirstAndAbortsAfterTwelveReadyTicks() {
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        cooldown(20);
        f.snap.self.usingItem = true;
        crit.tick(r, c, f);
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R));
        assertNull(f.get(Channel.MOUSE_L));
        f.snap.self.usingItem = false;
        // 一直在地面（被水托住之类）：等满 13 个出手 tick 之后放弃
        int t = 0;
        Status st;
        do {
            f.next();
            st = crit.tick(r, c, f);
            t++;
        } while (st == Status.RUNNING && t < 30);
        assertEquals(Status.FAILURE, st);
        assertEquals(14, t, "13 个出手 tick 等待，第 14 个 tick 判放弃（旧 critWait > 12）");
        f.snap.self.inWater = true;
        assertFalse(crit.ready(c), "水里不选跳劈");
    }

    @Test
    void sprintHitPrePressesThenStrikesAndStartsTail() {
        SprintHit sprint = new SprintHit(Fix.AIM);
        SkillContext c = f.ctx(Fix.SPRINT);
        SkillRun r = sprint.start(c);
        cooldown(5);
        sprint.tick(r, c, f);
        assertNull(f.get(Channel.SPRINT), "离出手 > wtapTicks 不按");
        cooldown(8);
        f.next();
        sprint.tick(r, c, f);
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR), "出手前 3 tick 起按住 W + 疾跑");
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        assertEquals(f.snap.tick, r.plannedAttack, "eta = ready − wtap ≤ 0");
        // 冷却到了、还没续上疾跑：再按，最多 3 次（被拒也算），之后不带疾跑出手
        cooldown(11);
        f.target().crosshair = true;
        for (int i = 0; i < 3; i++) {
            f.next();
            assertEquals(Status.RUNNING, sprint.tick(r, c, f));
            assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        }
        f.next();
        assertEquals(Status.SUCCESS, sprint.tick(r, c, f));
        assertNull(sprint.plan(), "没续上疾跑的出手不起尾段");
        // 续上疾跑后出手：起尾段（没有 tap 习惯 = 旧写法：命中 tick 松 W、下一 tick 按回）
        SkillRun r2 = sprint.start(c);
        f.snap.self.sprinting = true;
        f.next();
        assertEquals(Status.SUCCESS, sprint.tick(r2, c, f));
        assertNull(sprint.plan(), "出手还没确认执行：计划待定");
        // 下一 tick 回报执行且打中实体：计划生效
        SkillRun tail = new SkillRun(sprint.tail(), null, Band.MAIN, 5, 0, null);
        f.next();
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = true;
        sprint.tail().tick(tail, c, f);
        assertEquals(new SprintHit.Plan(false, false, 0, 0, 1), sprint.plan());
    }

    @Test
    void sprintTailHoldsSprintOffUntilResprintTickAndWaitsForGround() {
        SprintHit.Plan p = new SprintHit.Plan(false, false, 1, 2, 4);
        assertNull(SprintHit.keys(p, 0, true, false, false), "onset 2：命中 tick 不动");
        assertEquals(SprintHit.Keys.HOLD_OFF, SprintHit.keys(p, 1, true, false, false), "命中后压住疾跑键");
        assertEquals(new SprintHit.Keys(new Move(0, 1), false, false), SprintHit.keys(p, 2, true, false, false), "松 W，按着 A");
        assertEquals(new SprintHit.Keys(new Move(0, 1), false, false), SprintHit.keys(p, 5, true, false, false));
        assertEquals(new SprintHit.Keys(new Move(1, 0), true, false), SprintHit.keys(p, 6, true, false, false), "第 onset + dur tick 按回 W + 疾跑");
        assertEquals(SprintHit.Keys.HOLD_OFF, SprintHit.keys(p, 6, false, false, false), "空中先不按回");
        assertNull(SprintHit.keys(p, 7, true, true, false), "续上就结束");
        assertEquals(new SprintHit.Keys(new Move(1, 0), true, true), SprintHit.keys(p, 6, true, false, true), "还举着盾：同捆松右键（用物品挡开始疾跑）");
        SprintHit.Plan back = new SprintHit.Plan(false, true, 0, 0, 3);
        assertEquals(new SprintHit.Keys(new Move(-1, 0), false, false), SprintHit.keys(back, 0, true, false, false), "S 做法");
        SprintHit.Plan none = new SprintHit.Plan(true, false, 0, 0, 0);
        assertEquals(SprintHit.Keys.HOLD_OFF, SprintHit.keys(none, 20, true, false, false));
        assertNull(SprintHit.keys(none, 21, true, false, false), "不重置：20 tick 后放手");
    }

    @Test
    void sprintTailRunsAtMainSubPriorityOneAndCancelsOnMiss() {
        SprintHit sprint = new SprintHit(Fix.AIM);
        SkillContext c = f.ctx(Fix.SPRINT);
        SkillRun r = sprint.start(c);
        SkillRun tail = new SkillRun(sprint.tail(), null, Band.MAIN, 5, 0, null);
        cooldown(11);
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, sprint.tick(r, c, f));
        f.out.clear();
        sprint.tail().tick(tail, c, f);
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT), "k = 0 旧写法：松 W");
        assertEquals(1, f.with(Channel.SPRINT).subPriority());
        f.next();
        // 左键没打中实体：尾段作废
        sprint.tail().tick(tail, c, f);
        assertTrue(f.out.isEmpty());
        assertNull(sprint.plan());
    }

    @Test
    void plainHitAndAxeBreak() {
        PlainHit plain = new PlainHit(Fix.AIM);
        SkillContext c = f.ctx(Fix.NONE);
        SkillRun r = plain.start(c);
        cooldown(3);
        plain.tick(r, c, f);
        assertEquals(f.snap.tick + 8, r.plannedAttack);
        cooldown(11);
        f.next();
        f.snap.self.yaw = 90;
        assertEquals(Status.RUNNING, plain.tick(r, c, f), "朝向偏离目标且准星未命中就等");
        f.snap.self.yaw = 0;
        f.target().crosshair = true;
        f.next();
        assertEquals(Status.SUCCESS, plain.tick(r, c, f));

        AxeBreak axe = new AxeBreak(Fix.AIM);
        assertFalse(axe.ready(c), "对手没举盾");
        f.target().blocking = true;
        assertTrue(axe.ready(c));
        SkillRun a = axe.start(c);
        cooldown(0);
        f.snap.self.usingItem = true;
        f.next();
        axe.tick(a, c, f);
        assertEquals("#axe", f.get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "先松盾");
        f.snap.self.usingItem = false;
        f.next();
        assertEquals(Status.SUCCESS, axe.tick(a, c, f), "破盾不看冷却");
        f.target().blocking = false;
        f.next();
        assertEquals(Status.FAILURE, axe.tick(axe.start(c), c, f));
    }

    @Test
    void shieldRaisesOnlyWhenFacedAndNoAxe() {
        ShieldUse shield = new ShieldUse();
        SkillContext c = f.ctx(Fix.SHIELD);
        SkillRun r = new SkillRun(shield, null, Band.PARALLEL, 0, 0, null);
        f.habits.nums.put("shield.faceDot", 0.5);
        f.habits.nums.put("shield.preRaiseDistance", 4.5);
        f.snap.inv.offhand = "minecraft:shield";
        shield.tick(r, c, f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        f.next();
        f.target().mainHandClass = "axe";
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "对手拿斧不举");
        f.target().mainHandClass = "sword";
        f.target().facingDot = 0.2;
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "对手没看着我不举");
        f.target().facingDot = 1;
        f.snap.self.usingItem = true;
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "已举着不重复按");
        f.snap.self.usingItem = false;
        f.snap.fight.phase = io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH;
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "触及外不归它");
    }

    /** backoff_audit_1207 §6.3 c1：按满 maxHold 放下后的 DROP 窗口只挡常态举盾；窗口内对手下一剑马上到（前提变了）立刻自保举盾 */
    @Test
    void dropWindowYieldsToSelfGuard() {
        ShieldUse shield = new ShieldUse();
        SkillContext c = f.ctx(Fix.SHIELD);
        SkillRun r = new SkillRun(shield, null, Band.PARALLEL, 0, 0, null);
        f.habits.nums.put("shield.faceDot", 0.5);
        f.habits.nums.put("shield.preRaiseDistance", 4.5);
        f.habits.nums.put("shield.maxHold", 40.0);
        f.snap.inv.offhand = "minecraft:shield";
        f.target().estCooldown = 0.5f;
        f.snap.self.usingItem = true;
        f.snap.self.activeItem = "minecraft:shield";
        f.snap.self.useTicks = 40;
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "按满 maxHold：放下");
        f.snap.self.usingItem = false;
        f.snap.self.useTicks = 0;
        f.next();
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "前提不变：放下窗口内不立刻重举");
        f.next();
        f.target().estCooldown = 0.95f;
        shield.tick(r, c, f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "对手下一剑马上到：窗口内照样举盾自保");
    }

    /** 0.9.3 F5a：对手正举着盾不为它举；它放下、或推算冷却将满时照旧；已升 REFLEX 的盾按满 SHIELD_DELAY 再看 */
    @Test
    void shieldStaysDownWhileTheEnemyRaisesItsShield() {
        ShieldUse shield = new ShieldUse();
        SkillContext c = f.ctx(Fix.SHIELD);
        SkillRun r = new SkillRun(shield, null, Band.PARALLEL, 0, 0, null);
        f.habits.nums.put("shield.faceDot", 0.5);
        f.habits.nums.put("shield.preRaiseDistance", 4.5);
        f.snap.inv.offhand = "minecraft:shield";
        f.target().estCooldown = 0.5f;
        f.target().raising = true;
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "对手举着盾不举");
        f.next();
        f.target().raising = false;
        shield.tick(r, c, f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "对手放下盾照旧举");
        f.next();
        f.target().raising = true;
        f.target().estCooldown = 0.95f;
        shield.tick(r, c, f);
        assertEquals(Band.REFLEX, f.with(Channel.MOUSE_R).band(), "对手举着盾但推算冷却将满：照旧自保");
        // 升 REFLEX 后冷却推算过了 1.0、对手仍举着盾：按满 SHIELD_DELAY 再放
        for (int k = 1; k <= Arbiter.SHIELD_DELAY; k++) {
            f.next();
            f.target().estCooldown = 1f;
            shield.tick(r, c, f);
            assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "REFLEX 保持第 " + k + " tick");
        }
        f.next();
        shield.tick(r, c, f);
        assertNull(f.get(Channel.MOUSE_R), "REFLEX 保持期过后对手仍举着盾：放下");
    }

    /** §5.2：对手 3 格内、看得见、推算冷却将满时举盾升 REFLEX，盖过出手技能的 lookahead；早已满着的、3 格外的、看不见的不升 */
    @Test
    void shieldGoesReflexWhenTheEnemySwingIsImminent() {
        ShieldUse shield = new ShieldUse();
        SkillContext c = f.ctx(Fix.SHIELD);
        SkillRun r = new SkillRun(shield, null, Band.PARALLEL, 0, 0, null);
        SkillRun attack = new SkillRun(new PlainHit(Fix.AIM), Purpose.ATTACK, Band.MAIN, 1, 0, null);
        f.habits.nums.put("shield.faceDot", 0.5);
        f.habits.nums.put("shield.preRaiseDistance", 4.5);
        f.snap.inv.offhand = "minecraft:shield";
        f.target().estCooldown = 0.5f;
        shield.tick(r, c, f);
        assertEquals(Band.PARALLEL, f.with(Channel.MOUSE_R).band());
        attack.plannedAttack = f.snap.tick + 3;
        Arbiter arb = new Arbiter();
        arb.resolve(f.snap.tick, f.out, List.of(attack));
        assertTrue(arb.granted().isEmpty(), "常态举盾被 3 tick 后的出手拒（T−5..T 不新举）");

        f.next();
        f.target().estCooldown = 0.96f;
        shield.tick(r, c, f);
        assertEquals(Band.REFLEX, f.with(Channel.MOUSE_R).band(), "3 格内、冷却将满");
        attack.plannedAttack = f.snap.tick + 3;
        arb = new Arbiter();
        arb.resolve(f.snap.tick, f.out, List.of(attack));
        assertEquals(1, arb.granted().size(), "REFLEX 举盾不受 lookahead 拒");

        // 4q：升 REFLEX 后保持 SHIELD_DELAY tick（盾举满 blockDelay 才挡），之后冷却早已满着才降回常态
        long raisedAt = f.snap.tick;
        for (int k = 1; k <= Arbiter.SHIELD_DELAY; k++) {
            f.next();
            f.target().estCooldown = 1f;
            shield.tick(r, c, f);
            assertEquals(Band.REFLEX, f.with(Channel.MOUSE_R).band(), "REFLEX 举起后第 " + (f.snap.tick - raisedAt) + " tick 仍保持");
        }
        f.next();
        f.target().estCooldown = 1f;
        shield.tick(r, c, f);
        assertEquals(Band.PARALLEL, f.with(Channel.MOUSE_R).band(), "冷却早已满着（一直没挥手）不算将满");
        f.next();
        f.target().estCooldown = 0.96f;
        f.target().dist = 3.5;
        shield.tick(r, c, f);
        assertEquals(Band.PARALLEL, f.with(Channel.MOUSE_R).band(), "3 格外");
        f.next();
        f.target().dist = 2.5;
        f.target().visible = false;
        shield.tick(r, c, f);
        assertEquals(Band.PARALLEL, f.with(Channel.MOUSE_R).band(), "看不见");
    }

    @Test
    void strafeReversesAndKeepsDistance() {
        Strafe strafe = new Strafe();
        SkillContext c = f.ctx(Fix.NONE);
        SkillRun r = new SkillRun(strafe, null, Band.PARALLEL, 0, 0, null);
        f.habits.nums.put("strafe.reversalTicks.0", 8.0);
        f.habits.nums.put("strafe.reversalTicks.1", 20.0);
        f.habits.nums.put("strafe.keepDistance.0", 2.4);
        f.habits.nums.put("strafe.keepDistance.1", 3.0);
        int flips = 0;
        double lastX = 0;
        for (int t = 0; t < 400; t++) {
            f.next();
            strafe.tick(r, c, f);
            Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
            assertEquals(0, s.dz(), 1e-9, "2.5 格在保持距离内：纯横移");
            if (lastX != 0 && Math.signum(s.dx()) != Math.signum(lastX)) flips++;
            lastX = s.dx();
        }
        assertTrue(flips >= 400 / 21 && flips <= 400 / 8 + 2, "换向间隔 8–20 tick，flips=" + flips);
        f.target().dist = 1.5;
        f.next();
        strafe.tick(r, c, f);
        assertTrue(((Steer) f.get(Channel.MOVE_PLANAR)).dz() < 0, "太近退半步");

        AimTrack aim = new AimTrack();
        f.next();
        aim.tick(new SkillRun(aim, null, Band.BASELINE, 0, 0, null), f.ctx(Fix.AIM), f);
        assertEquals(new Vec3(0, 0.1, 2.3), ((Aim) f.get(Channel.LOOK)).at(), "对手不动时跟踪近侧箱内点");
    }
}
