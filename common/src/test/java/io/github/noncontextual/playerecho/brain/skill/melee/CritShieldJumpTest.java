package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 举盾跳劈的节奏（CritTiming 的 shieldJump 分支）：起跳压近距离外不举盾疾跑压近 → 进距离举盾、触及内举着盾起跳、上升段举着、最高点松盾 →
 * 下落段不疾跑出手 → 出手后立刻再举盾（仲裁器的点按右键门之内最早那一 tick）
 */
class CritShieldJumpTest {
    /** 剑、副手盾、每次都举盾跳劈、松盾正好在最高点（sd 0）；k = 14、riseTicks 7：触及内 sinceSwing 6 起跳 */
    private static Fix shieldFix() {
        Fix f = new Fix();
        f.habits.nums.put("tier.jumpCrit", 3.0);
        f.habits.nums.put("crit.shieldJump.use", 1.0);
        f.habits.nums.put("crit.shieldJump.sd", 0.0);
        f.habits.dists.put("attack.clickK.sword", JsonParser.parseString("{\"dist\":\"fixed\",\"v\":14}"));
        f.snap.inv.offhand = ItemIds.SHIELD;
        f.snap.self.mainHandClass = "sword";
        f.snap.self.sinceSwing = 0;
        f.snap.self.attackProgress = 0f;
        f.snap.self.vel = Vec3.ZERO;
        return f;
    }

    /** 对手在触及外：边缘读数 reach 格（眼→碰撞箱），看得见、不动 */
    private static void away(Fix f, double reach) {
        Snapshot.EnemyView t = f.target();
        t.inReach = false;
        t.crosshair = false;
        t.reachDist = reach;
        t.dist = reach + 0.3;
        t.pos = new Vec3(0, 0, reach + 0.3);
        t.eye = new Vec3(0, 1.62, reach + 0.3);
        t.estVel = Vec3.ZERO;
        f.snap.fight.phase = Snapshot.FightView.Phase.APPROACH;
    }

    private static void inReach(Fix f) {
        Snapshot.EnemyView t = f.target();
        t.inReach = true;
        t.reachDist = 2.2;
        t.dist = 2.5;
        t.pos = new Vec3(0, 0, 2.5);
        t.eye = new Vec3(0, 1.62, 2.5);
        f.snap.fight.phase = Snapshot.FightView.Phase.ENGAGE;
    }

    /** 服务端照申请举盾：这一 tick 申请了按住右键，下一 tick 的快照就在用盾（useTicks 累加）；松了就放下 */
    private static void applyShield(Fix f) {
        Snapshot.SelfView s = f.snap.self;
        if (f.get(Channel.MOUSE_R) == Button.HOLD) {
            s.useTicks = s.usingItem ? s.useTicks + 1 : 1;
            s.usingItem = true;
            s.activeItem = ItemIds.SHIELD;
        } else {
            s.usingItem = false;
            s.activeItem = null;
            s.useTicks = 0;
        }
    }

    // ① 触及外疾跑压近、不举盾

    @Test
    void outsideEngageDistanceSprintsInWithoutRaisingTheShield() {
        Fix f = shieldFix();
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        assertTrue(crit.continuesOutsideReach(), "举盾跳劈运行在触及外照常 tick（压近段由它定）");
        for (double reach : new double[]{5.5, 4.5, 3.8}) {
            away(f, reach);
            f.next();
            assertEquals(Status.RUNNING, crit.tick(r, c, f));
            assertNotEquals(Button.HOLD, f.get(Channel.MOUSE_R), reach + " 格：不举盾");
            assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
            assertEquals(Boolean.TRUE, f.get(Channel.SPRINT), reach + " 格：疾跑压近");
            assertNull(f.get(Channel.JUMP));
            assertTrue(r.plannedAttack - f.snap.tick <= Arbiter.SHIELD_ROOM, "出手计划报在 SHIELD_ROOM 内：常态举盾这段不新举");
        }
        // 常态举盾已经举着：放下，这一 tick 用着物品疾跑不起来，不按疾跑键
        f.snap.self.usingItem = true;
        f.snap.self.activeItem = ItemIds.SHIELD;
        f.snap.self.useTicks = 8;
        away(f, 4.5);
        f.next();
        crit.tick(r, c, f);
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R));
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
    }

    /** 起跳压近距离：扣掉疾跑滑行与举盾慢走仍在触及外才算远；进了距离举盾走近、不跳 */
    @Test
    void insideEngageDistanceRaisesAndWalksButDoesNotJumpOutOfReach() {
        Fix f = shieldFix();
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        // 3.4 格、站着不动：3.4 − 0.04 × 5 = 3.2 > 3，还算远
        away(f, 3.4);
        assertTrue(CritTiming.beyondEngage(c));
        // 正以疾跑速度 0.28 冲过来：滑行 0.28 × 1.2 ≈ 0.34，3.4 − 0.34 − 0.2 < 3 → 进距离
        f.snap.self.vel = new Vec3(0, 0, 0.28);
        assertFalse(CritTiming.beyondEngage(c));
        f.next();
        crit.tick(r, c, f);
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "进距离：举盾");
        assertTrue(f.with(Channel.MOUSE_R).noTap);
        assertEquals(new Move(1, 0), f.get(Channel.MOVE_PLANAR));
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
        assertNull(f.get(Channel.JUMP), "触及外不起跳");
        // 举着盾时回差：3.6 站着也不回去疾跑（3.6 − 0.2 = 3.4 ≤ 3 + 0.5）；对手退到 4.0 才回去
        applyShield(f);
        f.snap.self.vel = Vec3.ZERO;
        away(f, 3.6);
        assertFalse(CritTiming.beyondEngage(c));
        away(f, 4.0);
        assertTrue(CritTiming.beyondEngage(c));
        // 触及内：不算远
        inReach(f);
        assertFalse(CritTiming.beyondEngage(c));
    }

    // ② 进距离举盾起跳、上升段举盾、最高点松盾、下落出刀不疾跑；③ 劈完立刻举盾

    @Test
    void fullRhythmRaiseJumpReleaseAtApexStrikeWithoutSprintThenReraise() {
        Fix f = shieldFix();
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        int since = 0;
        // 远处：疾跑压近
        away(f, 5.0);
        f.next();
        f.snap.self.sinceSwing = since;
        crit.tick(r, c, f);
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT));
        applyShield(f);
        assertFalse(f.snap.self.usingItem);
        // 进触及：举盾准备，举够 SHIELD_UP 且 due ≤ rise（sinceSwing 6）才起跳
        inReach(f);
        int jumpAt = -1;
        while (since < 12) {
            f.next();
            f.snap.self.sinceSwing = ++since;
            assertEquals(Status.RUNNING, crit.tick(r, c, f));
            assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "准备段举着盾 since " + since);
            assertNotEquals(Boolean.TRUE, f.get(Channel.SPRINT));
            if (Boolean.TRUE.equals(f.get(Channel.JUMP))) {
                jumpAt = since;
                assertEquals(Boolean.FALSE, f.get(Channel.SPRINT), "起跳那一 tick 压住疾跑键");
                assertEquals(1, f.with(Channel.SPRINT).subPriority());
                break;
            }
            applyShield(f);
        }
        assertEquals(6, jumpAt);
        assertTrue(f.snap.self.useTicks >= CritTiming.SHIELD_UP, "起跳时盾已举满");
        applyShield(f);
        long jumpTick = f.snap.tick;
        // 上升段（最高点前）：举着盾、不疾跑
        f.snap.self.onGround = false;
        int rising = 0;
        while (f.snap.tick + 1 < jumpTick + CritTiming.APEX) {
            f.next();
            f.snap.self.sinceSwing = ++since;
            f.snap.self.vel = new Vec3(0, 0.3, 0);
            assertEquals(Status.RUNNING, crit.tick(r, c, f));
            assertEquals(Button.HOLD, f.get(Channel.MOUSE_R), "上升段举着盾");
            assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
            assertNull(f.get(Channel.MOUSE_L));
            applyShield(f);
            rising++;
        }
        assertEquals(rising, crit.shieldRiseTicks);
        // 最高点（sd 0）：松右键，不出手
        f.next();
        f.snap.self.sinceSwing = ++since;
        f.snap.self.vel = new Vec3(0, -0.01, 0);
        assertEquals(jumpTick + CritTiming.APEX, f.snap.tick);
        crit.tick(r, c, f);
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "最高点松盾");
        assertNull(f.get(Channel.MOUSE_L), "松右键与左键至少隔 1 tick");
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
        applyShield(f);
        long releaseTick = f.snap.tick;
        // 下落段：接近段的疾跑键让客户端在空中起了疾跑 → 不出手，松 W 停疾跑
        f.target().crosshair = true;
        f.snap.self.attackProgress = 1f;
        f.snap.self.vel = new Vec3(0, -0.2, 0);
        f.snap.self.fallDistance = 0.2;
        f.snap.self.sprinting = true;
        f.next();
        f.snap.self.sinceSwing = ++since;
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        assertNull(f.get(Channel.MOUSE_L), "疾跑中的出手不是暴击");
        Intent stop = f.with(Channel.SPRINT);
        assertEquals(Boolean.FALSE, stop.get(Channel.SPRINT));
        assertEquals(Move.NONE, stop.get(Channel.MOVE_PLANAR));
        // 停了疾跑：出手，同 tick 仍压着疾跑键
        f.snap.self.sprinting = false;
        f.snap.self.fallDistance = 0.5;
        f.next();
        f.snap.self.sinceSwing = ++since;
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        assertEquals(Button.CLICK, f.get(Channel.MOUSE_L));
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT), "出刀那一 tick 不疾跑");
        assertFalse(crit.continuesOutsideReach(), "运行结束：不再在触及外续跑");
        long strikeTick = f.snap.tick;
        assertEquals(releaseTick + 2, strikeTick);
        // 出手同一 tick 不再举（这一 tick 的左键要生效）
        crit.afterStrike(c, f);
        assertEquals(Button.CLICK, f.get(Channel.MOUSE_L));
        assertNotEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        // 下一拍（刚落地）：立刻申请举盾（minHold、noTap），压住疾跑键
        f.next();
        f.snap.self.sinceSwing = 0;
        f.snap.self.onGround = true;
        f.snap.self.fallDistance = 0;
        f.snap.self.vel = Vec3.ZERO;
        crit.afterStrike(c, f);
        Intent raise = f.with(Channel.MOUSE_R);
        assertNotNull(raise);
        assertEquals(Button.HOLD, raise.get(Channel.MOUSE_R));
        assertTrue(raise.minHold && raise.noTap);
        assertSame(r, raise.owner(), "以松过盾的那次运行的名义举：不受别人松盾后的不新举门");
        assertEquals(Boolean.FALSE, f.get(Channel.SPRINT), "刚落下的衔接拍不疾跑");
        // 盾举起来了：不再申请
        f.snap.self.usingItem = true;
        f.snap.self.activeItem = ItemIds.SHIELD;
        f.next();
        crit.afterStrike(c, f);
        assertTrue(f.out.isEmpty());
        f.next();
        f.snap.self.usingItem = false;
        crit.afterStrike(c, f);
        assertTrue(f.out.isEmpty(), "举起后收手，不重复申请");
    }

    /** 出手后的再举盾：窗口 POST_GUARD tick；盾在冷却（被破盾）只压疾跑不举 */
    @Test
    void reraiseRespectsWindowAndShieldCooldown() {
        for (boolean disabled : new boolean[]{false, true}) {
            Fix f = shieldFix();
            CritTiming crit = new CritTiming(Fix.AIM);
            SkillContext c = f.ctx(Fix.CRIT);
            SkillRun r = strikeOnce(f, crit, c);
            if (disabled) f.snap.self.itemCooldowns.put(ItemIds.SHIELD, 1);
            for (int i = 1; i <= CritTiming.POST_GUARD + 1; i++) {
                f.next();
                f.snap.self.onGround = true;
                crit.afterStrike(c, f);
                Object right = f.get(Channel.MOUSE_R);
                if (i > CritTiming.POST_GUARD) {
                    assertTrue(f.out.isEmpty(), "窗口过了不管");
                } else {
                    assertEquals(disabled ? null : Button.HOLD, right, "第 " + i + " tick");
                    assertEquals(Boolean.FALSE, f.get(Channel.SPRINT));
                }
            }
            assertNotNull(r);
        }
    }

    /**
     * 经真仲裁器：最高点前一 tick 松盾、出手、出手后第 1 tick 的再举被点按右键门（MIN_DOWN）拦下、第 2 tick 举起——
     * 原版松右键到出手至少隔 1 tick，AC-Q4-2 要求放下满 MIN_DOWN 才再举，这是两条一起允许的最早一拍
     */
    @Test
    void reraiseLandsOnTheEarliestTickTheTapGateAllows() {
        Fix f = shieldFix();
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        Arbiter arb = new Arbiter();
        List<SkillRun> none = List.of();
        SkillRun r = crit.start(c);
        inReach(f);
        // 举着盾 10 tick
        for (int i = 0; i < 10; i++) {
            f.next();
            arb.resolve(f.snap.tick, List.of(Intent.of(r).put(Channel.MOUSE_R, Button.HOLD)), none, i > 0);
        }
        long release = f.snap.tick + 1;
        arb.resolve(release, List.of(Intent.of(r).put(Channel.MOUSE_R, Button.RELEASE)), none, true);
        // 出手：直接走一次下落段出手，让 CritTiming 记下这次举盾跳劈出手
        f.snap.tick = release;
        r = strikeOnce(f, crit, c);
        arb.resolve(f.snap.tick, new ArrayList<>(f.out), none, false);
        assertEquals(Button.CLICK, arb.get(Channel.MOUSE_L));
        List<Boolean> held = new ArrayList<>();
        for (int i = 1; i <= CritTiming.POST_GUARD; i++) {
            f.next();
            f.snap.self.usingItem = !held.isEmpty() && held.get(held.size() - 1);
            crit.afterStrike(c, f);
            arb.resolve(f.snap.tick, new ArrayList<>(f.out), none, f.snap.self.usingItem);
            held.add(arb.get(Channel.MOUSE_R) == Button.HOLD);
        }
        assertFalse(held.get(0), "出手后第 1 tick：放下才 2 tick，点按右键门拦");
        assertTrue(held.get(1), "出手后第 2 tick：举起");
        assertTrue(held.get(2), "举起后仲裁器按 minHold 续按");
        assertNotNull(r);
    }

    /** 从空中、下落段、准星在、蓄满、刚松过盾的状态出一刀（新的一次运行），返回那次运行 */
    private static SkillRun strikeOnce(Fix f, CritTiming crit, SkillContext c) {
        inReach(f);
        SkillRun r = crit.start(c);
        f.snap.self.onGround = false;
        f.snap.self.usingItem = false;
        f.snap.self.sprinting = false;
        f.snap.self.vel = new Vec3(0, -0.3, 0);
        f.snap.self.fallDistance = 0.6;
        f.snap.self.attackProgress = 1f;
        f.snap.self.sinceSwing = 13;
        f.target().crosshair = true;
        f.next();
        assertEquals(Status.SUCCESS, crit.tick(r, c, f));
        assertEquals(Button.CLICK, f.get(Channel.MOUSE_L));
        return r;
    }

    // MainSlot 层：举盾跳劈在触及外（6 格内、看得见）由它压近

    @Test
    void mainSlotKeepsTheShieldJumpRunTickingOutOfReach() throws Exception {
        ContentRegistry reg = ContentRegistry.load(ContentRegistry.classpath());
        ResolvedProfile p = HabitDraw.draw(reg.unit("null", null), Rng.seeded(1), io.github.noncontextual.playerecho.brain.data.TierDistribution.skillSpec(reg), 1).profile();
        p.override("tier.jumpCrit", 3);
        p.override("crit.shieldJump.use", 1.0);
        Fix f = shieldFix();
        SkillRun mount = new SkillRun(new SprintHit(Fix.AIM), null, Band.MAIN, 7, 0, null);
        CritTiming crit = new CritTiming(Fix.AIM);
        MainSlot slot = new MainSlot("engage", "engage", List.of(new MainSlot.Candidate("critTiming", crit, Fix.CRIT)), p,
                s -> s.fight.engage(), new Triggers());
        SkillContext c = new SkillContext(f.snap, null, null, p, null, f.rng, 7);
        slot.tick(mount, c, f);
        assertEquals("critTiming", slot.currentKey());
        assertEquals(1, crit.shieldJumps);
        away(f, 4.6);
        f.next();
        slot.tick(mount, c, f);
        assertEquals(Boolean.TRUE, f.get(Channel.SPRINT), "触及外 6 格内：疾跑压近");
        assertNotEquals(Button.HOLD, f.get(Channel.MOUSE_R));
        // 6 格外不管（交接近段）
        away(f, 6.5);
        f.next();
        slot.tick(mount, c, f);
        assertTrue(f.out.isEmpty());
    }

    /** 图腾换进副手或盾进入斧劈冷却：举盾跳劈与出手后再举盾立刻让路，不卡 PREP_MAX 也不继续压疾跑 */
    @Test
    void totemSwapAbortsShieldJumpAndAfterStrikeCleanly() {
        Fix f = shieldFix();
        inReach(f);
        CritTiming crit = new CritTiming(Fix.AIM);
        SkillContext c = f.ctx(Fix.CRIT);
        SkillRun r = crit.start(c);
        assertTrue(crit.continuesOutsideReach());
        // 准备举盾中副手被图腾换走
        f.snap.inv.offhand = ItemIds.TOTEM;
        f.snap.self.sinceSwing = 14;
        f.snap.self.attackProgress = 1f;
        f.next();
        assertEquals(Status.RUNNING, crit.tick(r, c, f));
        assertFalse(crit.continuesOutsideReach(), "副手换成图腾后立刻退出举盾跳劈");
        assertNotEquals(Button.HOLD, f.get(Channel.MOUSE_R), "不再按住右键举空气盾");
        assertEquals(Boolean.TRUE, f.get(Channel.JUMP), "改走普通跳劈照常起跳");

        // 出手后 afterStrike 期间副手被图腾换走：立刻停压疾跑且不举盾
        Fix f2 = shieldFix();
        inReach(f2);
        f2.target().crosshair = true;
        CritTiming crit2 = new CritTiming(Fix.AIM);
        SkillContext c2 = f2.ctx(Fix.CRIT);
        SkillRun r2 = crit2.start(c2);
        f2.snap.self.onGround = false;
        f2.snap.self.fallDistance = 0.5;
        f2.snap.self.sinceSwing = 14;
        f2.snap.self.attackProgress = 1f;
        f2.next();
        assertEquals(Status.SUCCESS, crit2.tick(r2, c2, f2));
        f2.snap.inv.offhand = ItemIds.TOTEM;
        f2.next();
        crit2.afterStrike(c2, f2);
        assertTrue(f2.out.isEmpty(), "副手换成图腾后 afterStrike 不再压疾跑或举盾");
    }
}
