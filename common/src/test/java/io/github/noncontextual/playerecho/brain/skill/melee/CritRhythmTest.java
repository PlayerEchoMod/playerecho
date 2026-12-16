package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** pvp_092b E3（4zb5）：档 3 剑兵命中后 J tick 起跳、触及外 6 格内照跳、空中松疾跑、落地未出手走 D4 不再跳 */
class CritRhythmTest {
    @Test
    void clearWebOnLandingBeforeStartingAnotherCritJump() {
        Fix f = swordT3(false);
        inReach(f);
        f.habits.nums.put("tier.jumpCrit", 1.0);
        f.snap.self.onGround = true;
        f.snap.self.sinceSwing = 7;
        f.target().crosshair = false;
        f.target().clearTicks = 9;
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        assertEquals(Status.RUNNING, crit.tick(crit.start(c), c, f));
        assertEquals(io.github.noncontextual.playerecho.brain.core.Button.HOLD, f.get(Channel.MOUSE_L));
        assertNotEquals(Boolean.TRUE, f.get(Channel.JUMP));
    }

    /** 默认（crit.postHitJump 没开）：档 3 命中那一 tick 开始的运行不走 E3、不抽 J（作者 11-17） */
    @org.junit.jupiter.api.Test
    void postHitJumpIsOffByDefault() {
        Fix f = swordT3(true);
        f.habits.nums.remove("crit.postHitJump");
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillRun r = crit.start(f.ctx(Fix.CRIT));
        assertEquals(-1, crit.jumpAfter(r));
        assertFalse(crit.continuesOutsideReach());
    }

    /** 档 3 剑兵、k = 14（满冷却后一 tick）、riseTicks 7：jumpLead 规则在 sinceSwing 6 起跳 */
    private static Fix swordT3(boolean postHit) {
        Fix f = new Fix();
        f.habits.nums.put("tier.jumpCrit", 3.0);
        // E3 作者 11-17 起默认关（档 3 走冷却倒数），这里开着测 E3 本身
        f.habits.nums.put("crit.postHitJump", 1.0);
        f.habits.dists.put("attack.clickK.sword", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":14}"));
        f.snap.self.mainHandClass = "sword";
        f.snap.self.sinceSwing = 0;
        f.snap.self.attackProgress = 0f;
        f.snap.self.vel = Vec3.ZERO;
        f.snap.report.attack = Snapshot.Outcome.EXECUTED;
        f.snap.report.hitEntity = postHit;
        return f;
    }

    /** 对手被打出触及、4.5 格、看得见 */
    private static void outOfReach(Fix f) {
        Snapshot.EnemyView t = f.target();
        t.inReach = false;
        t.crosshair = false;
        t.dist = 4.5;
        t.pos = new Vec3(0, 0, 4.5);
        t.eye = new Vec3(0, 1.62, 4.5);
        f.snap.fight.phase = Snapshot.FightView.Phase.APPROACH;
    }

    private static void inReach(Fix f) {
        Snapshot.EnemyView t = f.target();
        t.inReach = true;
        t.dist = 2.5;
        t.pos = new Vec3(0, 0, 2.5);
        t.eye = new Vec3(0, 1.62, 2.5);
        f.snap.fight.phase = Snapshot.FightView.Phase.ENGAGE;
    }

    /** 从命中那一 tick 起逐 tick 走到起跳，返回起跳那一 tick 的 sinceSwing（没跳为 −1） */
    private static int jumpTick(CritTiming crit, SkillRun r, SkillContext c, Fix f, int upTo) {
        for (int since = 0; since <= upTo; since++) {
            f.next();
            f.snap.self.sinceSwing = since;
            crit.tick(r, c, f);
            if (Boolean.TRUE.equals(f.get(Channel.JUMP))) return since;
        }
        return -1;
    }

    @Test
    void jumpDelayIsRoundedNormalClampedToOneSeven() {
        assertEquals(4, CritTiming.jFrom(0), "round(3.5) = 4");
        assertEquals(3, CritTiming.jFrom(-0.6));
        assertEquals(1, CritTiming.jFrom(-10), "截到 1");
        assertEquals(7, CritTiming.jFrom(10), "截到 7");
        Rng rng = Rng.seeded(5);
        int n = 20000;
        double sum = 0;
        int[] hist = new int[9];
        for (int i = 0; i < n; i++) {
            int j = CritTiming.drawJ(rng);
            assertTrue(j >= 1 && j <= 7, "J = " + j);
            hist[j]++;
            sum += j;
        }
        assertEquals(3.5, sum / n, 0.05, "N(3.5, 1) 取整的均值");
        assertEquals(0.683, (hist[3] + hist[4]) / (double) n, 0.02, "3 或 4 = 正态落在 [2.5, 4.5)，±1σ 的质量");
        assertTrue(hist[1] > 0 && hist[7] > 0, "两端都抽得到");
    }

    @Test
    void postHitRunJumpsAtJOrJumpLeadWhicheverFirstEvenOutOfReach() {
        for (long seed = 1; seed <= 40; seed++) {
            Fix f = swordT3(true);
            f.rng = Rng.seeded(seed);
            // 出手距离约束在：触及外 tooFar 本会压住起跳，E3 运行不判
            f.habits.nums.put("spacing.hitDistance", 2.6);
            CritTiming crit = new CritTiming(Fix.AIM);
            SkillContext c = f.ctx(Fix.CRIT);
            SkillRun r = crit.start(c);
            int j = crit.jumpAfter(r);
            assertTrue(j >= 1 && j <= 7);
            assertTrue(crit.continuesOutsideReach(), "E3 运行在落地前触及外照常 tick");
            outOfReach(f);
            // J 生效于下一 tick HEAD：sinceSwing + 1 ≥ J；jumpLead：k 14 − (sinceSwing + 1) ≤ 7 → sinceSwing 6
            assertEquals(Math.min(j - 1, 6), jumpTick(crit, r, c, f, 12), "seed " + seed + " J " + j);
        }
    }

    /** 起跳门（第二轮实验）：推到出手那一 tick 对手仍在触及外（被击退在飞、在后撤）就不跳；它朝我回来、推得进触及就跳 */
    @Test
    void postHitJumpWaitsWhileTheStrikeTickWouldBeOutOfReach() {
        for (boolean comingBack : new boolean[]{false, true}) {
            Fix f = swordT3(true);
            f.rng = Rng.seeded(11);
            CritTiming crit = new CritTiming(Fix.AIM);
            SkillContext c = f.ctx(Fix.CRIT);
            SkillRun r = crit.start(c);
            outOfReach(f);
            f.target().reachDist = 4.2;
            f.target().estVel = new Vec3(0, 0, comingBack ? -0.25 : 0.2);
            int at = jumpTick(crit, r, c, f, 5);
            if (comingBack) assertEquals(crit.jumpAfter(r) - 1 <= 5 ? Math.min(crit.jumpAfter(r) - 1, 6) : -1, at, "朝我回来：照 J 跳");
            else assertEquals(-1, at, "在后撤：不跳");
        }
    }

    @Test
    void ordinaryRunKeepsTheJumpLeadTimingAndStaysInReach() {
        Fix f = swordT3(false);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        assertEquals(-1, crit.jumpAfter(r), "不是命中那一 tick 开始的：不抽 J");
        assertFalse(crit.continuesOutsideReach());
        assertEquals(6, jumpTick(crit, r, c, f, 12), "照旧 due ≤ rise");
        // 低档：命中那一 tick 开始也照旧
        Fix g = swordT3(true);
        g.habits.nums.put("tier.jumpCrit", 2.9);
        SkillRun r2 = crit.start(g.ctx(Fix.CRIT));
        assertEquals(-1, crit.jumpAfter(r2));
        assertFalse(crit.continuesOutsideReach());
        // 斧：照旧（D4 只管剑，斧落地后没有地面出手可兜底）
        Fix a = swordT3(true);
        a.snap.inv.slots.remove("#sword");
        a.snap.self.mainHandClass = "axe";
        assertEquals(-1, crit.jumpAfter(crit.start(a.ctx(Fix.CRIT))));
    }

    @Test
    void airborneAfterTheJumpReleasesSprintThenStrikesACritInTheFall() {
        Fix f = swordT3(true);
        f.rng = Rng.seeded(3);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        outOfReach(f);
        int at = jumpTick(crit, r, c, f, 12);
        assertTrue(at >= 0);
        int since = at;
        // 起跳后第一个腾空 tick：客户端还在疾跑 → 这一 tick 松 W（压过接近段的 W），疾跑键不按
        f.next();
        f.snap.self.sinceSwing = ++since;
        f.snap.self.onGround = false;
        f.snap.self.vel = new Vec3(0, 0.33, 0);
        f.snap.self.sprinting = true;
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        Intent rel = f.with(Channel.SPRINT);
        assertNotNull(rel);
        assertEquals(Boolean.FALSE, rel.get(Channel.SPRINT));
        assertEquals(Move.NONE, rel.get(Channel.MOVE_PLANAR));
        assertEquals(1, rel.subPriority(), "压过同为 MAIN、注册在前的接近段");
        assertTrue(crit.continuesOutsideReach());
        // 停了疾跑：只压疾跑键，W 交还接近段（空中照常朝对手走）
        f.next();
        f.snap.self.sinceSwing = ++since;
        f.snap.self.sprinting = false;
        f.snap.self.vel = new Vec3(0, 0.1, 0);
        crit.tick(r, c, f);
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
        assertNull(f.get(Channel.MOVE_PLANAR));
        // 下落段、蓄满、进了触及、准星在：出手（暴击条件：下落、不在地面、不疾跑）
        while (since < 13) {
            f.next();
            f.snap.self.sinceSwing = ++since;
            f.snap.self.vel = new Vec3(0, -0.2, 0);
            f.snap.self.fallDistance = 0.3;
            crit.tick(r, c, f);
            assertNull(f.get(Channel.MOUSE_L), "没到 k 不出手");
        }
        inReach(f);
        f.target().crosshair = true;
        f.snap.self.attackProgress = 1f;
        f.next();
        f.snap.self.sinceSwing = ++since;
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        assertNotNull(f.get(Channel.MOUSE_L));
        assertNull(f.get(Channel.JUMP));
    }

    /**
     * E3 B1：空中、没在疾跑；按现在的合拢速度推到出手那一 tick 对手仍在触及外 → 自己按 W（不按疾跑键）；推得进触及就不占移动（侧移照常）
     */
    @Test
    void airborneKeysForwardOnlyWhenTheStrikeTickWouldBeOutOfReach() {
        Fix f = swordT3(true);
        f.rng = Rng.seeded(3);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        outOfReach(f);
        int since = jumpTick(crit, r, c, f, 12);
        assertTrue(since >= 0);
        f.snap.self.onGround = false;
        f.snap.self.sprinting = false;
        f.snap.self.vel = new Vec3(0, 0.2, 0);
        // k 14：出手在 14 − (since + 1) tick 后；对手 4.0 格、不动：推到那时还在 4.0 → 按 W
        f.target().reachDist = 4.0;
        f.next();
        f.snap.self.sinceSwing = ++since;
        crit.tick(r, c, f);
        Intent fwd = f.with(Channel.MOVE_PLANAR);
        assertNotNull(fwd);
        assertEquals(new Move(1, 0), fwd.get(Channel.MOVE_PLANAR));
        assertEquals(Boolean.FALSE, fwd.get(Channel.SPRINT), "不按疾跑键：这一下要是暴击");
        assertEquals(1, fwd.subPriority());
        // 对手朝我走 0.15 格 / tick：到出手时合拢够了 → 不占移动
        int due = 14 - (since + 2);
        f.target().reachDist = 3.0 + 0.15 * due - 0.05;
        f.target().estVel = new Vec3(0, 0, -0.15);
        f.next();
        f.snap.self.sinceSwing = ++since;
        crit.tick(r, c, f);
        assertNull(f.get(Channel.MOVE_PLANAR), "推算在触及内：移动归侧移");
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
        // 看不见（reachDist 未知）：不按
        f.target().reachDist = Double.NaN;
        f.target().estVel = Vec3.ZERO;
        f.next();
        f.snap.self.sinceSwing = ++since;
        crit.tick(r, c, f);
        assertNull(f.get(Channel.MOVE_PLANAR));
    }

    @Test
    void landingWithoutAStrikeTakesTheGroundedHitAndNeverJumpsTwice() {
        Fix f = swordT3(true);
        f.rng = Rng.seeded(7);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        outOfReach(f);
        int since = jumpTick(crit, r, c, f, 12);
        assertTrue(since >= 0);
        f.snap.self.onGround = false;
        f.snap.self.sprinting = false;
        for (int i = 0; i < 10; i++) {
            f.next();
            f.snap.self.sinceSwing = ++since;
            f.snap.self.vel = new Vec3(0, i < 5 ? 0.2 : -0.3, 0);
            f.snap.self.fallDistance = i < 5 ? 0 : 0.5;
            crit.tick(r, c, f);
        }
        // 落地：还在触及外，剑蓄满——不再跳，交还 MainSlot 暂停
        f.next();
        f.snap.self.sinceSwing = ++since;
        f.snap.self.onGround = true;
        f.snap.self.fallDistance = 0;
        f.snap.self.vel = Vec3.ZERO;
        f.snap.self.attackProgress = 1f;
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        assertNull(f.get(Channel.JUMP), "落地后不跳第二次");
        assertFalse(crit.continuesOutsideReach(), "落地后照旧只在触及内 tick");
        // 回到触及、准星还没对上：等，不跳
        inReach(f);
        f.target().crosshair = false;
        f.next();
        f.snap.self.sinceSwing = ++since;
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        assertNull(f.get(Channel.JUMP));
        assertNull(f.get(Channel.MOUSE_L));
        // 准星对上：D4 地面出手
        f.target().crosshair = true;
        f.next();
        f.snap.self.sinceSwing = ++since;
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        assertNotNull(f.get(Channel.MOUSE_L));
        assertNull(f.get(Channel.JUMP));
    }

    @Test
    void shieldJumpRunIsLeftAlone() {
        Fix f = swordT3(true);
        f.snap.inv.offhand = ItemIds.SHIELD;
        f.habits.nums.put("crit.shieldJump.use", 1.0);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        assertEquals(1, crit.shieldJumps);
        assertEquals(-1, crit.jumpAfter(r), "举盾跳劈不进 E3");
        // 举盾跳劈自己管触及外的压近（不举盾疾跑，CritShieldJumpTest），不是 E3 的触及外续跑起跳
        assertTrue(crit.continuesOutsideReach());
        f.next();
        f.snap.self.sinceSwing = 0;
        crit.tick(r, c, f);
        assertEquals(io.github.noncontextual.playerecho.brain.core.Button.HOLD, f.get(Channel.MOUSE_R), "照旧先举盾");
        assertNull(f.get(Channel.JUMP));
    }

    // ---- MainSlot 层：触及外续跑的范围 = 6 格内、看得见（MainSlot.near） ----

    private final ContentRegistry reg;

    CritRhythmTest() throws Exception {
        reg = ContentRegistry.load(ContentRegistry.classpath());
    }

    /** 只留跳劈一个候选；命中那一 tick 选中；之后对手在 dist 格、visible，sinceSwing 走到 7（J 与 jumpLead 都已过）时有没有起跳 */
    private boolean jumpsOutOfReach(boolean postHit, double dist, boolean visible) {
        ResolvedProfile p = HabitDraw.draw(reg.unit("null", null), Rng.seeded(1), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), 1).profile();
        p.override("tier.jumpCrit", 3);
        p.override("crit.postHitJump", 1.0);
        Fix f = swordT3(postHit);
        SkillRun mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", new CritTiming(Fix.AIM), Fix.CRIT)), p,
                s -> s.fight.engage(), new Triggers());
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        slot.tick(mount, c, f);
        assertEquals("critTiming", slot.currentKey());
        outOfReach(f);
        f.target().dist = dist;
        f.target().pos = new Vec3(0, 0, dist);
        f.target().eye = new Vec3(0, 1.62, dist);
        f.target().visible = visible;
        boolean jumped = false;
        for (int since = 1; since <= 7; since++) {
            f.next();
            f.snap.self.sinceSwing = since;
            slot.tick(mount, c, f);
            jumped |= Boolean.TRUE.equals(f.get(Channel.JUMP));
        }
        return jumped;
    }

    @Test
    void outOfReachJumpNeedsTheTargetVisibleWithinSix() {
        assertTrue(jumpsOutOfReach(true, 4.5, true), "4.5 格、看得见：跳");
        assertTrue(jumpsOutOfReach(true, 5.9, true));
        assertFalse(jumpsOutOfReach(true, 6.5, true), "6 格外不为它起跳");
        assertFalse(jumpsOutOfReach(true, 4.5, false), "看不见不跳");
        assertFalse(jumpsOutOfReach(false, 4.5, true), "不是命中后的那次：触及外照旧暂停");
    }
}
