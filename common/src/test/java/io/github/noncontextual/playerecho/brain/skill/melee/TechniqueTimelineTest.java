package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Flick;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 1b 近战技巧（docs/SKILLS.md §4.7）的门控与逐 tick 时间线；各档参数取真实的 skills/*.json（AC-1b-15） */
class TechniqueTimelineTest {
    private final Fix f = new Fix();
    private final ContentRegistry reg;
    private final Triggers log = new Triggers();
    private final SprintHit sprint = new SprintHit(Fix.AIM);

    TechniqueTimelineTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
        f.habits.nums.put("shield.faceDot", 0.5);
    }

    private TierTable tiers(String id) {
        return t -> reg.skill(id).tier(String.valueOf(t));
    }

    private void tier(String id, int t) {
        f.habits.nums.put("tier." + id, (double) t);
    }

    /** 冷却从挥手起每 tick 涨 1/12.5（剑） */
    private void cooldown(int ticksSinceSwing) {
        f.snap.self.sinceSwing = ticksSinceSwing;
        f.snap.self.attackProgress = Math.min(1f, (ticksSinceSwing + 0.5f) / 12.5f);
    }

    private SkillContext ctx() {
        return f.ctx(null);
    }

    private Intent with(Channel c, Band band) {
        for (Intent i : f.out) if (i.has(c) && i.band() == band) return i;
        return null;
    }

    // ---------------- 门控（AC-1b-1 / 1b-2 的单元版） ----------------

    @Test
    void techniquesAreGatedByTierWeaponAndPreconditions() {
        HitSelect hs = new HitSelect(Fix.AIM, tiers("hitSelect"), log, sprint);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, sprint);
        Backstab bs = new Backstab(Fix.AIM, tiers("backstab"), log, sprint);
        KbDisplacement kb = new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), log, sprint);
        HitBait hb = new HitBait(Fix.AIM, tiers("hitBait"), log, sprint);
        KeepRange kr = new KeepRange(tiers("keepRange"), log);
        cooldown(1);
        f.target().blocking = true;
        f.target().inReach = true;
        f.target().estCooldown = 1f;
        // 档案没写档 = 不会
        assertFalse(hs.ready(ctx()));
        assertFalse(kb.ready(ctx()));
        assertFalse(bs.ready(ctx()));
        assertFalse(hb.ready(ctx()));
        assertFalse(kr.ready(ctx()));
        // 档 0 与 techniques 写"不会"的档 1
        for (String id : new String[]{"hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait", "keepRange"}) tier(id, 0);
        assertFalse(hs.ready(ctx()) || pc.ready(ctx()) || bs.ready(ctx()) || kb.ready(ctx()) || hb.ready(ctx()) || kr.ready(ctx()), "档 0 = 照常出手");
        tier("hitSelect", 1);
        tier("backstab", 1);
        assertFalse(hs.ready(ctx()), "hitSelect 档 1 不会");
        assertFalse(bs.ready(ctx()), "backstab 档 1 不会");
        for (String id : new String[]{"hitSelect", "pCrit", "backstab", "kbDisplacement", "hitBait", "keepRange"}) tier(id, 3);
        assertTrue(hs.ready(ctx()));
        assertTrue(bs.ready(ctx()));
        assertTrue(kb.ready(ctx()));
        assertTrue(hb.ready(ctx()));
        assertTrue(kr.ready(ctx()));
        assertFalse(pc.ready(ctx()), "站在地上、没被打飞：没有借力暴击的机会");
        // 没有剑和斧
        f.snap.inv.slots.clear();
        assertFalse(hs.ready(ctx()) || bs.ready(ctx()) || kb.ready(ctx()) || hb.ready(ctx()) || kr.ready(ctx()), "只用剑、斧");
        f.snap.inv.slots.put("#sword", 0);
        f.target().blocking = false;
        assertFalse(bs.ready(ctx()), "对手不举盾不绕背");
        f.target().inReach = false;
        assertFalse(kb.ready(ctx()), "甩准星要在触及内");
    }

    // ---------------- HitSelect ----------------

    @Test
    void hitSelectWaitsForTheOpponentsHitThenStrikesWithSprint() {
        tier("hitSelect", 3);
        HitSelect hs = new HitSelect(Fix.AIM, tiers("hitSelect"), log, sprint);
        f.habits.nums.put("tier.hitSelect", 3.0);
        cooldown(0);
        SkillContext c = ctx();
        assertEquals(1.0, hs.suitability(c), "对手朝向我、3.6 格内");
        SkillRun r = hs.start(c);
        r.param("offset", 0);
        // 冷却未到（L 档：冷却到 0.9 出手，剑第 11 tick）
        cooldown(5);
        assertEquals(Status.RUNNING, hs.tick(r, c, f));
        assertNull(f.get(Channel.MOUSE_L));
        f.next();
        cooldown(12);
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        assertEquals(Status.RUNNING, hs.tick(r, c, f), "到出手时刻也不先出手");
        assertNull(f.get(Channel.MOUSE_L));
        Intent rel = with(Channel.MOUSE_R, Band.REFLEX);
        assertNotNull(rel, "等的这段以 REFLEX 松盾，压过 ShieldUse 的将满举盾");
        assertEquals(Button.RELEASE, rel.get(Channel.MOUSE_R));
        assertEquals(1, rel.subPriority());
        assertEquals(1, ((Move) f.get(Channel.MOVE_PLANAR)).forward(), "按住 W（加 A/D 斜走）+ 疾跑");
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        f.next();
        f.snap.self.freshHit = true;
        assertEquals(Status.SUCCESS, hs.tick(r, c, f), "挨打的那一 tick 就决定出手（offset 0）");
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L));
        assertNull(sprint.plan(), "疾跑中出手交给尾段：执行确认前计划待定");
        log.commit();
        assertEquals(1, log.get("hitSelect"));
    }

    @Test
    void hitSelectStrikesAnywayAfterMaxWait() {
        tier("hitSelect", 2);
        HitSelect hs = new HitSelect(Fix.AIM, tiers("hitSelect"), log, sprint);
        SkillContext c = ctx();
        cooldown(0);
        SkillRun r = hs.start(c);
        cooldown(20);
        f.snap.self.sprinting = true;
        f.target().crosshair = true;
        Status st = Status.RUNNING;
        int t = 0;
        while (st == Status.RUNNING && t < 30) {
            f.next();
            st = hs.tick(r, c, f);
            t++;
        }
        assertEquals(Status.SUCCESS, st);
        assertEquals(9, t, "档 2 maxWait 8：等满 8 tick 后第 9 tick 出手");
        log.commit();
        assertEquals(1, log.get("hitSelect:timeout"));
    }

    // ---------------- PCrit ----------------

    @Test
    void airLeftFollowsVanillaJumpArc() {
        // 地面受击 vy 0.4：约 4–5 tick 后开始下落，共约 10 tick 落地（techniques #25）
        int air = PCrit.airLeft(0, 0.4);
        assertTrue(air >= 9 && air <= 11, "air " + air);
        assertEquals(1, PCrit.airLeft(0.05, -0.2));
    }

    @Test
    void pCritBorrowReleasesSprintAndStrikesWhileFalling() {
        tier("pCrit", 3);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, sprint);
        SkillContext c = ctx();
        cooldown(9);
        // 着地挨打
        f.snap.self.onGround = true;
        f.snap.self.freshHit = true;
        f.snap.self.pos = new Vec3(0, 64, 0);
        assertFalse(pc.ready(c), "还在地上");
        f.next();
        f.snap.self.freshHit = false;
        f.snap.self.onGround = false;
        f.snap.self.pos = new Vec3(0, 64.4, 0);
        f.snap.self.vel = new Vec3(0, 0.31, 0);
        f.snap.self.sprinting = true;
        cooldown(10);
        assertTrue(pc.ready(c), "被打飞");
        assertEquals(1.0, pc.suitability(c), "冷却 1 tick 后到 0.9，下落窗赶得上");
        SkillRun r = pc.start(c);
        r.param("react", 0);
        assertEquals(Status.RUNNING, pc.tick(r, c, f));
        Intent keys = f.with(Channel.SPRINT);
        assertEquals(Boolean.FALSE, keys.get(Channel.SPRINT), "先松疾跑：服务端疾跑时出手不是暴击");
        assertEquals(Move.NONE, keys.get(Channel.MOVE_PLANAR));
        assertEquals(1, keys.subPriority(), "压过尾段按回 W");
        assertNull(f.get(Channel.MOUSE_L), "还在上升");
        f.next();
        f.snap.self.sprinting = false;
        f.snap.self.fallDistance = 0.1;
        f.snap.self.vel = new Vec3(0, -0.1, 0);
        cooldown(12);
        f.target().crosshair = true;
        assertEquals(Status.SUCCESS, pc.tick(r, c, f), "下落、蓄力 ≥ 0.9、准星在目标上");
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L));
        log.commit();
        assertEquals(1, log.get("pCrit:borrow"));
    }

    @Test
    void pCritFailsWhenLandingBeforeTheWindow() {
        tier("pCrit", 2);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, sprint);
        SkillContext c = ctx();
        f.snap.self.onGround = true;
        f.snap.self.freshHit = true;
        cooldown(0);
        pc.ready(c);
        f.next();
        f.snap.self.freshHit = false;
        f.snap.self.onGround = false;
        f.snap.self.pos = new Vec3(0, 0.4, 0);
        f.snap.self.vel = new Vec3(0, 0.31, 0);
        cooldown(1);
        assertTrue(pc.ready(c));
        assertEquals(0.0, pc.suitability(c), "冷却还要 10 tick，落地前赶不上：不切");
        SkillRun r = pc.start(c);
        f.next();
        f.snap.self.onGround = true;
        assertEquals(Status.FAILURE, pc.tick(r, c, f));
    }

    /** sword_092 D3：反击等落地时对手一直在空中，蓄满、够得着、准星对上连续 counter.maxHold（档 3 = 2）tick 后第 3 tick 直接出手 */
    @Test
    void pCritCounterStrikesAfterMaxHoldWhileTheTargetStaysAirborne() {
        PCrit pc = counterRun();
        SkillRun r = pc.start(ctx());
        r.param("react", 0);
        for (int i = 0; i < 2; i++) {
            assertEquals(Status.RUNNING, pc.tick(r, ctx(), f), "hold " + (i + 1));
            assertNull(f.get(Channel.MOUSE_L));
            f.next();
        }
        assertEquals(Status.SUCCESS, pc.tick(r, ctx(), f), "第 maxHold + 1 tick");
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L));
        log.commit();
        assertEquals(1, log.get("pCrit:counterNow"));
    }

    /** 对手 2 tick 内落地：照旧打落地那一下；没蓄满或准星不在时一直等，不算进连续 tick */
    @Test
    void pCritCounterStillTakesTheLandingWithinMaxHold() {
        PCrit pc = counterRun();
        SkillRun r = pc.start(ctx());
        r.param("react", 0);
        assertEquals(Status.RUNNING, pc.tick(r, ctx(), f));
        f.next();
        assertEquals(Status.RUNNING, pc.tick(r, ctx(), f));
        f.next();
        f.target().onGround = true;
        assertEquals(Status.SUCCESS, pc.tick(r, ctx(), f), "落地那一下");
        log.commit();
        assertEquals(1, log.get("pCrit:counter"));
        assertEquals(0, log.get("pCrit:counterNow"));

        PCrit low = counterRun();
        SkillRun r2 = low.start(ctx());
        cooldown(5);
        for (int i = 0; i < 5; i++) {
            f.next();
            assertEquals(Status.RUNNING, low.tick(r2, ctx(), f), "蓄力不到 0.9：" + i);
        }
        cooldown(12);
        f.target().crosshair = false;
        f.snap.self.yaw = 180;
        for (int i = 0; i < 5; i++) {
            f.next();
            assertEquals(Status.RUNNING, low.tick(r2, ctx(), f), "准星不在：" + i);
        }
        f.target().crosshair = true;
        f.next();
        assertEquals(Status.RUNNING, low.tick(r2, ctx(), f), "准星回来，重新数");
    }

    /** 档 3、对手被我打到空中（hurtTime > 0）、我在地上蓄满、够得着、准星在：counter 机会 */
    /**
     * F6f（AC-AIM-TRACK-1 ⑥）：反击等落地时「准星此刻对上」按外推后的碰撞箱判（同 F6c 的容差路）。对手偏在右前（脚下 x 0.6、z 2.5），瞄点在
     * 箱子靠近自己的角上：准星在瞄点外侧 5.5°（以瞄点为圆心的圆内、箱子外）不再算对上、一直等；在瞄点内侧 9°（圆外、箱子上）连续 maxHold tick 后出手
     */
    @Test
    void pCritCounterHoldUsesTheBoxNotACircle() {
        double aimYaw = Math.toDegrees(Math.atan2(-0.4, 2.3));
        assertNotEquals(Status.SUCCESS, sideCounter((float) (aimYaw + 5.5)), "圆内、箱子外：不算对上");
        assertEquals(Status.SUCCESS, sideCounter((float) (aimYaw - 9)), "圆外、箱子上：maxHold + 1 tick 出手");
    }

    private Status sideCounter(float yaw) {
        tier("pCrit", 3);
        PCrit pc = new PCrit(AimedClickTest.AIM, tiers("pCrit"), log, sprint);
        f.out.clear();
        f.target().onGround = false;
        f.target().hurtTime = 5;
        f.target().inReach = true;
        f.target().crosshair = false;
        f.target().pos = new Vec3(0.6, 0, 2.5);
        f.target().eye = new Vec3(0.6, 1.62, 2.5);
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        f.snap.self.yaw = yaw;
        cooldown(12);
        SkillRun r = pc.start(ctx());
        r.param("react", 0);
        Status st = Status.RUNNING;
        for (int i = 0; i < 3 && st == Status.RUNNING; i++) {
            st = pc.tick(r, ctx(), f);
            f.next();
        }
        return st;
    }

    private PCrit counterRun() {
        tier("pCrit", 3);
        PCrit pc = new PCrit(Fix.AIM, tiers("pCrit"), log, sprint);
        f.out.clear();
        f.target().onGround = false;
        f.target().hurtTime = 5;
        f.target().inReach = true;
        f.target().crosshair = true;
        f.snap.self.yaw = 0;
        cooldown(12);
        assertTrue(pc.ready(ctx()));
        return pc;
    }

    // ---------------- Backstab ----------------

    @Test
    void backstabRunsBehindTheShieldThenStrikes() {
        tier("backstab", 3);
        Backstab bs = new Backstab(Fix.AIM, tiers("backstab"), log, sprint);
        SkillContext c = ctx();
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.headYaw = 180;  // 对手在 (0, 2.5) 面朝 −z，正对着我
        cooldown(12);
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        assertEquals(0, TechniqueSkill.behindAngle(c), 1e-6);
        SkillRun r = bs.start(c);
        assertEquals(1, log.get("backstab:start"));
        assertEquals(Status.RUNNING, bs.tick(r, c, f));
        assertInstanceOf(Aim.class, f.get(Channel.LOOK), "看向背后那一点");
        Vec3 at = ((Aim) f.get(Channel.LOOK)).at();
        assertTrue(at.z() > t.pos.z(), "背后那一点在对手身后（+z）");
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        assertNull(f.get(Channel.MOUSE_L));
        // 到了背后
        f.next();
        f.snap.self.pos = new Vec3(0.3, 0, 4.5);
        f.snap.self.eye = new Vec3(0.3, 1.62, 4.5);
        assertTrue(TechniqueSkill.behindAngle(c) > 100);
        t.crosshair = false;
        assertEquals(Status.RUNNING, bs.tick(r, c, f), "先转回对手");
        assertNull(f.get(Channel.MOVE_PLANAR));
        f.next();
        t.crosshair = true;
        assertEquals(Status.SUCCESS, bs.tick(r, c, f));
        log.commit();
        assertEquals(1, log.get("backstab"));
        t.blocking = false;
        assertEquals(Status.FAILURE, bs.tick(bs.start(c), c, f), "对手放下盾：交回常规出手");
    }

    /** 0.9.3 F5c：开始后对手一直转身跟着我（夹角 < 60°）超过 15 tick 就放弃，失败冷却 100；转开过就照旧跑到 MAX_TICKS */
    @Test
    void backstabGivesUpWhenTheOpponentKeepsTurningWithMe() {
        tier("backstab", 3);
        Backstab bs = new Backstab(Fix.AIM, tiers("backstab"), log, sprint);
        SkillContext c = ctx();
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.headYaw = 180;  // 一直正对着我（夹角 0）
        cooldown(12);
        SkillRun r = bs.start(c);
        for (int k = 0; k < Backstab.ABANDON_TICKS; k++) {
            assertEquals(Status.RUNNING, bs.tick(r, c, f), "跟了 " + (k + 1) + " tick");
            f.next();
        }
        assertEquals(Status.FAILURE, bs.tick(r, c, f), "跟满 16 tick：放弃");
        assertEquals(Backstab.ABANDON_COOLDOWN, r.param(SkillRun.FAIL_COOLDOWN), 0);
        assertEquals(1, log.get("backstab:abandon"));
        // 每 10 tick 转开一次（夹角 ≥ 60°）：不放弃，到 MAX_TICKS 照旧 FAILURE、不带加长冷却
        f.next();
        SkillRun r2 = bs.start(c);
        long start = f.snap.tick;
        Status st = Status.RUNNING;
        while (st == Status.RUNNING) {
            t.headYaw = (f.snap.tick - start) % 10 == 9 ? 90 : 180;
            st = bs.tick(r2, c, f);
            if (st == Status.RUNNING) f.next();
        }
        assertEquals(Backstab.MAX_TICKS + 1, f.snap.tick - start, "超过 MAX_TICKS 才失败");
        assertFalse(r2.has(SkillRun.FAIL_COOLDOWN));
    }

    /** 0.9.3 F5c：对手最近 20 tick 一直正面跟着我时绕背适合度为 0；断一 tick（没看见 / 转开）从头数 */
    @Test
    void backstabUnsuitableWhileTrackedForTwentyTicks() {
        tier("backstab", 3);
        Backstab bs = new Backstab(Fix.AIM, tiers("backstab"), log, sprint);
        SkillContext c = ctx();
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.headYaw = 180;
        for (int k = 1; k < Backstab.TRACKED_TICKS; k++) {
            if (k > 1) f.next();
            bs.watch(c);
        }
        assertEquals(1, bs.suitability(c), 0, "跟了 19 tick");
        f.next();
        f.next();
        assertEquals(1, bs.suitability(c), 0, "中间断了一 tick（没 watch）：从头数");
        for (int k = 1; k < Backstab.TRACKED_TICKS; k++) {
            f.next();
            bs.watch(c);
        }
        assertEquals(0, bs.suitability(c), 0, "连续跟满 20 tick");
        f.next();
        t.headYaw = 90;  // 夹角 90°
        assertEquals(1, bs.suitability(c), 0, "转开了");
    }

    // ---------------- KbDisplacement ----------------

    @Test
    void kbDisplacementTurnsAwayOneTickEarlyThenFlicksBack() {
        tier("kbDisplacement", 3);
        KbDisplacement kb = new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), log, sprint);
        SkillContext c = ctx();
        f.target().inReach = true;
        f.snap.self.eye = new Vec3(0, 1.62, 0);
        cooldown(0);
        SkillRun r = kb.start(c);
        double theta = r.param("theta");
        assertTrue(Math.abs(theta) >= 15 && Math.abs(theta) <= 30, "档 3：θ = 30° × U(0.5, 1)");
        cooldown(5);
        kb.tick(r, c, f);
        assertNull(f.get(Channel.LOOK), "离出手还远：不偏");
        f.next();
        cooldown(10);  // 冷却到 0.9 还要 1 tick
        kb.tick(r, c, f);
        Vec3 at = ((Aim) f.get(Channel.LOOK)).at();
        double yaw = Ballistics.yawTo(f.snap.self.eye, at);
        double toTarget = Ballistics.yawTo(f.snap.self.eye, f.target().eye);
        assertEquals(theta, Angles.wrap(yaw - toTarget), 1e-6, "出手前一 tick 朝向偏 θ");
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR), "偏的是疾跑附加击退：按住 W + 疾跑");
        assertNull(f.get(Channel.MOUSE_L));
        // 偏转生效，但还没续上疾跑：不出手
        f.next();
        cooldown(11);
        f.snap.self.yaw = (float) yaw;
        assertEquals(Status.RUNNING, kb.tick(r, c, f));
        assertNull(f.get(Channel.MOUSE_L), "不在疾跑：基础击退按位置给，偏了也白偏");
        f.next();
        f.snap.self.sprinting = true;
        assertEquals(Status.SUCCESS, kb.tick(r, c, f));
        Intent click = f.with(Channel.MOUSE_L);
        assertInstanceOf(Flick.class, click.get(Channel.MOUSE_L), "准星按甩回对手的朝向判定");
        assertEquals("#sword", click.get(Channel.HOTBAR));
        Vec3 back = ((Aim) f.get(Channel.LOOK)).at();
        assertEquals(toTarget, Ballistics.yawTo(f.snap.self.eye, back), 4, "同 tick 视角转回对手");
    }

    @Test
    void kbDisplacementRedisplacesWhenTheTurnWasNotApplied() {
        tier("kbDisplacement", 1);
        KbDisplacement kb = new KbDisplacement(Fix.AIM, tiers("kbDisplacement"), log, sprint);
        SkillContext c = ctx();
        f.target().inReach = true;
        cooldown(0);
        SkillRun r = kb.start(c);
        cooldown(15);
        f.snap.self.yaw = (float) Ballistics.yawTo(f.snap.self.eye, f.target().eye);
        assertEquals(Status.RUNNING, kb.tick(r, c, f), "朝向没偏（被别的 LOOK 盖掉）：不出手，重新偏");
        assertNull(f.get(Channel.MOUSE_L));
        assertNotNull(f.get(Channel.LOOK));
    }

    // ---------------- HitBait ----------------

    @Test
    void hitBaitBacksOutWhiffsThenPunishes() {
        tier("hitBait", 1);
        HitBait hb = new HitBait(Fix.AIM, tiers("hitBait"), log, sprint);
        assertTrue(hb.continuesOutsideReach());
        SkillContext c = ctx();
        Snapshot.EnemyView t = f.target();
        t.inReach = true;
        cooldown(1);
        assertTrue(hb.ready(c));
        f.snap.self.prevAttack = Snapshot.AttackKind.SPRINT;
        assertFalse(hb.ready(c), "上一击是疾跑击退：不与尾段抢移动键");
        f.snap.self.prevAttack = Snapshot.AttackKind.CRIT;
        SkillRun r = hb.start(c);
        assertEquals(Status.RUNNING, hb.tick(r, c, f));
        Intent back = f.with(Channel.MOVE_PLANAR);
        assertEquals(new Move(-1, 0), back.get(Channel.MOVE_PLANAR), "面朝对手按 S 退");
        assertEquals(1, back.subPriority());
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "退的时候不举盾");
        assertNull(f.get(Channel.MOUSE_L));
        // 出了对手触及（两边都够不着）
        f.next();
        t.inReach = false;
        t.dist = 3.6;
        t.pos = new Vec3(0, 0, 3.6);
        t.eye = new Vec3(0, 1.62, 3.6);
        hb.tick(r, c, f);
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L), "触及外点空");
        f.next();
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = false;
        cooldown(0);
        assertEquals(Status.RUNNING, hb.tick(r, c, f));
        assertEquals(1, log.get("hitBait"), "回报执行且没打中实体 = 诱刀一次");
        f.snap.report.attack = Snapshot.Outcome.NONE;
        // 惩罚：冷却从点空重新计
        int t1 = 0;
        Status st = Status.RUNNING;
        while (st == Status.RUNNING && t1 < 30) {
            f.next();
            cooldown(t1 + 1);
            t.inReach = true;
            t.crosshair = true;
            st = hb.tick(r, c, f);
            t1++;
        }
        assertEquals(Status.SUCCESS, st);
        assertEquals(11, t1, "冷却到 0.9（点空后第 11 tick 的 END）才出手");
    }

    // ---------------- KeepRange ----------------

    @Test
    void keepRangeHoldsTheEdgeThenAdvancesAndSHolds() {
        tier("keepRange", 1);
        f.habits.nums.put("keepRange.use", 1.0);
        f.habits.nums.put("keepRange.waitDistance", 3.6);
        f.habits.nums.put("spacing.hitDistance", 2.0);
        KeepRange kr = new KeepRange(tiers("keepRange"), log);
        SkillContext c = ctx();
        SkillRun r = kr.start(c);
        f.snap.self.pos = Vec3.ZERO;
        cooldown(0);
        f.snap.report.swung = true;
        kr.tick(r, c, f);
        assertTrue(kr.active());
        Intent wait = f.with(Channel.MOVE_PLANAR);
        assertNotNull(wait, "WAIT：对手在 2.5 格，退到等待距离");
        assertEquals(Band.MAIN, wait.band());
        assertEquals(1, wait.subPriority(), "与疾跑尾段同为 1，尾段挂载在前、先拿到移动键");
        assertEquals(Boolean.FALSE, wait.get(Channel.SPRINT));
        Steer st = (Steer) wait.get(Channel.MOVE_PLANAR);
        assertTrue(st.dz() < 0, "对手在 +z：往 −z 退");
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "退的时候不举盾（另一捆，REFLEX 举盾照样能压过）");
        assertFalse(f.with(Channel.MOUSE_R).has(Channel.MOVE_PLANAR));
        assertEquals(1, log.get("keepRange"));
        // 冷却快好了：进场到出手距离（PARALLEL，只压过 Strafe）
        f.next();
        f.snap.report.swung = false;
        f.target().dist = 3.6;
        f.target().pos = new Vec3(0, 0, 3.6);
        cooldown(9);
        kr.tick(r, c, f);
        Intent adv = f.with(Channel.MOVE_PLANAR);
        assertEquals(Band.PARALLEL, adv.band());
        assertTrue(((Steer) adv.get(Channel.MOVE_PLANAR)).dz() > 0, "往对手进");
        // S-hold：连挨两下没打回
        f.next();
        cooldown(2);
        f.snap.report.swung = true;
        f.snap.self.hitsInRow = 2;
        kr.tick(r, c, f);
        assertEquals(new Move(-1, 0), f.get(Channel.MOVE_PLANAR));
        assertEquals(1, log.get("keepRange:sHold"));
    }

    @Test
    void keepRangeTierZeroOrUseZeroDoesNothing() {
        f.habits.nums.put("keepRange.use", 1.0);
        KeepRange kr = new KeepRange(tiers("keepRange"), log);
        SkillContext c = ctx();
        SkillRun r = kr.start(c);
        tier("keepRange", 0);
        f.snap.report.swung = true;
        cooldown(0);
        kr.tick(r, c, f);
        assertTrue(f.out.isEmpty(), "档 0：不卡边距");
        tier("keepRange", 2);
        f.habits.nums.put("keepRange.use", 0.0);
        f.next();
        kr.tick(r, c, f);
        assertTrue(f.out.isEmpty(), "use 0：本周期不做");
        assertEquals(0, log.get("keepRange"));
    }

    // ---------------- AxeBreak 档位 ----------------

    @Test
    void axeBreakTiersSwapReactAndOnlyIfHolding() {
        AxeBreak axe = new AxeBreak(Fix.AIM, tiers("axeBreak"), log);
        SkillContext c = ctx();
        Snapshot.EnemyView t = f.target();
        t.blocking = true;
        t.crosshair = true;
        f.snap.self.mainHandClass = "sword";
        tier("axeBreak", 0);
        assertFalse(axe.ready(c), "档 0：主手不是斧不砍");
        f.snap.self.mainHandClass = "axe";
        assertTrue(axe.ready(c));
        f.snap.self.mainHandClass = "sword";
        tier("axeBreak", 1);
        SkillRun r = axe.start(c);
        double react = r.param("react");
        assertTrue(react == 4 || react == 5, "档 1 反应 U[4, 5]");
        t.blockingTicks = 1;
        assertEquals(Status.RUNNING, axe.tick(r, c, f));
        assertNull(f.get(Channel.HOTBAR), "还没反应过来");
        f.next();
        t.blockingTicks = 5;
        assertEquals(Status.RUNNING, axe.tick(r, c, f));
        assertEquals("#axe", f.get(Channel.HOTBAR), "档 1：这一 tick 只切斧");
        assertNull(f.get(Channel.MOUSE_L));
        f.next();
        f.snap.self.mainHandClass = "axe";
        assertEquals(Status.SUCCESS, axe.tick(r, c, f));
        assertEquals(Button.CLICK, f.with(Channel.MOUSE_L).get(Channel.MOUSE_L));
        log.commit();
        assertEquals(1, log.get("axeBreak:swapThenHit"));
        // 没有档位表：L 档照旧同 tick 切斧砍
        AxeBreak legacy = new AxeBreak(Fix.AIM);
        f.next();
        f.snap.self.mainHandClass = "sword";
        t.blockingTicks = 0;
        assertEquals(Status.SUCCESS, legacy.tick(legacy.start(c), c, f));
        assertEquals("#axe", f.with(Channel.MOUSE_L).get(Channel.HOTBAR));
        // 在对手侧后方：盾挡不到，也就破不了盾
        t.headYaw = 0;
        assertFalse(legacy.ready(c), "背后：L 档也不切斧");
        tier("axeBreak", 3);
        assertFalse(axe.ready(c));
    }
}
