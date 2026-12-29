package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.style.Composition;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MendRepair（pvp_skills_0806 §3）：开修 / 停修阈值（滞回）、首瓶预备与每 3 tick 一瓶、近敌边跑边修、连续 5 瓶没修上判失败；
 * pvp_092b E2（AC-MEND-KITE-1）：修完之前够得着我的敌人，背离他跑着扔（疾跑 / 饥饿 ≤ 6 走、跑跳按 mend.kiteJump、视线顺着跑的方向、腾空不挡），够不着就站住扔；
 * v3_contracts §6 M5-A：被选为回血主技能才开修、修到一半按滞回续做
 */
class MendRepairTest {
    static final String BOTTLE = ItemIds.EXP_BOTTLE;
    final MendRepair.Params prm = MendRepair.Params.of(ContentRegistry.get().skill("mendRepair").json);
    final MendRepair skill = new MendRepair(() -> true, null, prm, null);
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, Situation.IDLE);
    final AtomFailMemory fails = new AtomFailMemory();
    final Snapshot s = new Snapshot();

    MendRepairTest() {
        s.primary = "mendRepair";
        s.self.onGround = true;
        s.self.pitch = 90;
        s.self.pos = new Vec3(0, 64, 0);
        s.self.eye = new Vec3(0, 65.62, 0);
        s.inv.selected = 3;
        s.inv.hotbarItems[0] = "minecraft:diamond_sword";
        s.inv.hotbarItems[3] = BOTTLE;
        s.inv.slots.put(BOTTLE, 3);
        s.mend.bottles = 64;
        s.mend.mending[1] = true;
        s.mend.armor[1] = 0.5f;
        s.mend.maximum[1] = 528;
    }

    /** 跑一 tick；扔出（右键单击）的那一 tick 之后模拟原版：USED 统计 +1，瓶数 −1 */
    SkillContext ctx() {
        return new SkillContext(s, null, null, kiteJump, null, Rng.seeded(1), 0, fails);
    }

    static final double FOV = 90, DOWN = Notice.verticalHalf(FOV);
    io.github.noncontextual.playerecho.brain.data.HabitView kiteJump = kiteJump(false);

    static io.github.noncontextual.playerecho.brain.data.HabitView kiteJump(boolean jump) {
        return new io.github.noncontextual.playerecho.brain.data.HabitView() {
            @Override public double num(String path, double fallback) { return path.equals("view.fov") ? FOV : fallback; }
            @Override public String str(String path, String fallback) { return path.equals("mend.kiteJump") ? String.valueOf(jump) : fallback; }
        };
    }

    /** 朝 −x（敌人在 +x，跑的方向）看：跑着扔的准星对上 */
    void faceAway() {
        s.self.yaw = 90;
        s.self.pitch = (float) DOWN;
    }

    static Intent moveBundle(List<Intent> out) {
        for (Intent i : out) if (i.get(Channel.MOVE_PLANAR) != null) return i;
        return null;
    }

    List<Intent> tick() {
        List<Intent> out = new ArrayList<>();
        skill.tick(run, ctx(), out::add);
        if (throwsBottle(out)) { s.mend.uses++; s.mend.bottles--; }
        s.tick++;
        return out;
    }

    static boolean throwsBottle(List<Intent> out) {
        return out.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    static boolean moves(List<Intent> out) {
        return out.stream().anyMatch(i -> i.get(Channel.MOVE_PLANAR) instanceof Steer);
    }

    Snapshot.EnemyView enemy(double dist, boolean visible) {
        var e = new Snapshot.EnemyView();
        e.dist = dist;
        e.visible = visible;
        e.pos = new Vec3(dist, 64, 0);
        e.eye = new Vec3(dist, 65.62, 0);
        s.targets.add(e);
        return e;
    }

    /** n tick 内扔了几瓶；gain = 每扔一瓶下一 tick 耐久 +0.01（原版经验球修上） */
    int run(int n, boolean gain) {
        int k = 0;
        for (int i = 0; i < n; i++) {
            boolean t = throwsBottle(tick());
            if (t) {
                k++;
                if (gain) s.mend.armor[1] += 0.01f;
            }
        }
        return k;
    }

    // MEND1228 当前航向指向一格下的地面；胸甲在副手，主手选瓶。
    private SkillContext flight() {
        s.primary = null;
        s.steeringOnly = s.self.gliding = true;
        s.self.onGround = false;
        s.self.hp = 20;
        s.self.eye = s.self.pos.add(new Vec3(0, .4, 0));
        s.self.projectileMotion = s.self.vel = new Vec3(0, .15, 0);
        s.descend.probed = true;
        s.descend.groundY = 63;
        s.projectileTerrain = (x, y, z) -> y < 63;
        s.inv.counts.put(BOTTLE, s.mend.bottles);
        s.mend.mending[1] = false;
        int off = Snapshot.MendView.OFFHAND;
        s.mend.mending[off] = true;
        s.mend.armor[off] = .04f;
        s.mend.maximum[off] = 528;
        var book = new ActionBook();
        var c = new SkillContext(s, null, null, null, Rng.seeded(1), 0, fails, book);
        skill.registerActions(c);
        book.seal();
        return c;
    }

    private Skill pick(SkillContext c) {
        s.parallel = null;
        Skill best = Composition.partner(c, k -> k.handsFeasible(c));
        if (best != null) s.parallel = best.id();
        return best;
    }

    @Test void glideUsesOnlyFreeHandsAndConfirmsTheSamePiece() {
        var c = flight();
        s.inv.selected = 0;
        assertFalse(skill.feasible(c), "flight keeps the primary action");
        assertEquals(java.util.Set.of(Skill.Resource.HANDS), skill.requested(java.util.EnumSet.allOf(Skill.Resource.class), s));
        for (int t = 0; t <= prm.windup(); t++) {
            assertSame(skill, pick(c));
            List<Intent> intents = tick();
            assertTrue(intents.stream().noneMatch(i -> i.has(Channel.LOOK) || i.has(Channel.MOVE_PLANAR) || i.has(Channel.JUMP)));
            assertEquals(t == prm.windup(), throwsBottle(intents));
            var selected = (HotbarSlot) intents.getFirst().get(Channel.HOTBAR);
            assertEquals(t == prm.windup(), selected.lock(), "leave the hands free to compete during windup");
            s.inv.selected = selected.slot();
        }
        int off = Snapshot.MendView.OFFHAND;
        s.mend.stack[off]++;
        s.mend.armor[off] += .01f;
        s.parallel = null;
        assertFalse(throwsBottle(tick()));
        assertEquals(1, skill.thrown());
        assertEquals(0, skill.repairs(), "replacing gear is not a repair");
        s.mend.armor[off] += .01f;
        tick();
        assertEquals(1, skill.repairs());
    }

    // THRUST1228
    @Test void aBottleUsesTheLastMovementAndTheRocketUsesTheLastHeading() {
        flight();
        s.self.pitch = 45;
        s.self.projectileMotion = s.self.vel = new Vec3(0, .15, .25);
        assertNotNull(SplashPath.experience(s, 1, 8));
        s.tick++;
        s.self.fireworkBoostLeft = 1;
        assertNull(SplashPath.experience(s, 1, 8));

        s.tick++;
        s.self.pitch = 90;
        s.self.projectileMotion = s.self.vel = new Vec3(0, -.1, 0);
        s.lift.flightTurnTicks = angle -> 2;
        var aim = Aim.steady(s.self.eye.add(new Vec3(0, 0, 1)));
        var hit = SplashPath.shared(s, aim);
        assertNotNull(hit);
        assertEquals(2, hit.ticks());
        assertEquals(1, hit.strength());
    }

    @Test void anImpactAloneDoesNotBuyTheHands() {
        var c = flight();
        assertSame(skill, pick(c));
        tick();
        s.self.projectileMotion = s.self.vel = new Vec3(0, .15, 2);
        assertNull(pick(c), "the bottle still hits the floor but the pilot leaves the orbs behind");
        assertFalse(throwsBottle(tick()));
        s.self.projectileMotion = s.self.vel = new Vec3(0, .15, 0);
        s.mend.pickupDelay = prm.effectWindow() + prm.windup() + 1;
        assertNull(pick(c));
        s.tick++;
        s.mend.pickupDelay = 0;
        s.mend.bottles = 1;
        s.inv.counts.put(BOTTLE, 1);
        assertTrue(skill.handsFeasible(c), "same trajectory");
        assertNull(pick(c), "the last bottle costs more than the expected repair");
        s.mend.bottles = 64;
        s.inv.counts.put(BOTTLE, 64);
        assertSame(skill, pick(c));
        s.mend.mending[Snapshot.MendView.OFFHAND] = false;
        s.mace.chestHotbar = 0;
        assertNull(pick(c), "a stowed chestplate cannot receive experience");
    }

    @Test void startsAtFifteenPercentAndStopsAboveNinety() {
        assertEquals(0, run(40, true), "50% 不开修");
        s.mend.armor[1] = 0.16f;
        assertEquals(0, run(20, true), "16% 不开修");
        s.mend.armor[1] = 0.15f;
        // 首瓶预备 windup tick，之后每 interval tick 一瓶
        List<Long> at = new ArrayList<>();
        long t0 = s.tick;
        for (int i = 0; i < 13; i++) {
            long now = s.tick;
            if (throwsBottle(tick())) { at.add(now - t0); s.mend.armor[1] += 0.01f; }
        }
        assertEquals(List.of(3L, 6L, 9L, 12L), at, "首瓶第 3 tick，之后每 3 tick 一瓶");
        assertTrue(skill.active(s.tick));
        // 滞回：修到 50% 还继续（开修后到全部 > 90% 才停）
        s.mend.armor[1] = 0.5f;
        assertTrue(run(12, true) >= 3, "开修后 50% 照修");
        s.mend.armor[1] = 0.9f;
        assertTrue(run(6, true) >= 1, "90% 不算修好（要 > 90%）");
        s.mend.armor[1] = 0.91f;
        tick();
        assertFalse(skill.active(s.tick), "全部 > 90% 停");
        assertEquals(0, run(40, true));
        assertEquals(AtomResult.DONE, skill.lastResult());
        assertTrue(skill.repairs() > 0);
    }

    @Test void noMendingPieceOrNoBottlesNeverStarts() {
        s.mend.mending[1] = false;
        s.mend.armor[1] = 0.05f;
        assertEquals(0, run(30, false), "没有经验修补的护甲不修");
        s.mend.mending[1] = true;
        s.mend.bottles = 0;
        s.inv.slots.remove(BOTTLE);
        assertEquals(0, run(30, false), "没瓶不修");
    }

    @Test void nearbyEnemyChangesExposureWithoutVetoingRepair() {
        s.self.hp = 20;
        s.self.armor = 20;
        s.mend.armor[1] = 0.05f;
        var e = enemy(2, true);
        e.mainHandClass = "sword";
        assertTrue(skill.feasible(ctx()));
        double near = skill.value(ctx());
        e.visible = false;
        assertTrue(skill.value(ctx()) > near);
        e.visible = true;
        faceAway();
        assertTrue(run(10, true) > 0);
    }

    @Test void movementOverlapsWindup() {
        s.mend.armor[1] = 0.10f;
        enemy(10, true);
        faceAway();
        long t0 = s.tick;
        long first = -1;
        int retreatMoves = 0;
        for (int i = 0; i < 60 && first < 0; i++) {
            long now = s.tick;
            List<Intent> out = tick();
            if (throwsBottle(out)) first = now - t0;
            else if (moves(out)) retreatMoves++;
        }
        assertEquals(prm.windup(), first);
        assertEquals(first, retreatMoves);
        assertTrue(moves(tick()), "他还追得上：边跑边扔");
    }

    @Test void criticalPieceStillWaitsForWindup() {
        s.mend.armor[1] = 0.05f;
        enemy(10, true);
        faceAway();
        long t0 = s.tick, first = -1;
        for (int i = 0; i < 10 && first < 0; i++) {
            long now = s.tick;
            if (throwsBottle(tick())) first = now - t0;
        }
        assertEquals(prm.windup(), first);
    }

    @Test void fiveBottlesWithoutRepairFailsAndRemembers() {
        s.mend.armor[1] = 0.10f;
        int thrown = run(80, false);
        assertEquals(prm.failBottles(), thrown, "未确认的瓶攒满 5 瓶就不再扔");
        assertEquals(AtomResult.Kind.FAILED, skill.lastResult().kind());
        assertEquals(1, skill.failures());
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.USE, MendRepair.KEY), "写进失败记忆 (USE, 经验瓶)");
        assertFalse(skill.active(s.tick));
        assertEquals(0, run(prm.failTicks() - 60, false), "失败记忆期内不再开修");
        assertEquals("failMemory", skill.blockedBy());
        assertTrue(run(100, false) > 0, "到期后再试");
    }

    @Test void repairReportedWithinTheWindowKeepsThrowing() {
        s.mend.armor[1] = 0.10f;
        assertTrue(run(80, true) > 20, "每瓶都修上：一直扔，不判失败");
        assertEquals(0, skill.failures());
    }

    @Test void bottleOnlyInBackpackIsFetchedWithOneSwapTransaction() {
        s.inv.slots.remove(BOTTLE);
        s.inv.hotbarItems[3] = null;
        // 取物目标格读快照的种类（LoadoutPlan.target，hotbar_v2 §2）：夹具同步填 mainKinds（剑 0，其余空）与第一格空格
        s.inv.mainKinds[0] = "SWORD";
        s.inv.mainKinds[20] = "OTHER";
        s.mace.emptySlot = 1;
        s.mend.bottleInv = 20;
        s.mend.armor[1] = 0.10f;
        InvTxn t = null;
        for (Intent i : tick()) if (i.get(Channel.HOTBAR) instanceof InvTxn x) t = x;
        assertNotNull(t);
        assertEquals(InvTxn.Menu.PLAYER, t.menu());
        assertEquals(List.of(InvOp.swapPlayer(20, 1)), t.clicks(), "放到第一个空的快捷栏格");
        assertFalse(throwsBottle(tick()), "事务没回结果不扔");
        t.finish(AtomResult.DONE);
        s.inv.slots.put(BOTTLE, 1);
        s.inv.hotbarItems[1] = BOTTLE;
        s.mend.bottleInv = -1;
        s.inv.selected = 1;
        assertTrue(run(6, true) > 0);
    }

    /** M5-A：残血 / 避险不再由修甲自己让开（要不要修归需要层与候选集），只看是否被选中 */
    @Test void lowHpOrEscapeNoLongerBlocks() {
        s.mend.armor[1] = 0.10f;
        s.hpLow = true;
        s.situation = Situation.ESCAPE;
        s.need = Need.AVOID;
        assertTrue(skill.feasible(ctx()));
        assertTrue(run(40, true) > 0, "被选中就修");
        assertNull(skill.blockedBy());
        assertEquals(0, skill.failures());
    }

    /** 没被选为主技能：可行也不开修，不报被挡 */
    @Test void notChosenDoesNotStart() {
        s.mend.armor[1] = 0.10f;
        s.primary = "sustain";
        assertTrue(skill.feasible(ctx()));
        assertEquals(0, run(40, true));
        assertFalse(skill.active(s.tick));
        assertNull(skill.blockedBy());
    }

    /** 修到一半换了主技能（armorLow 消失、回血需要结束）：维持类，照样修完这一轮 */
    @Test void roundAlreadyRunningContinuesWhenNoLongerChosen() {
        s.mend.armor[1] = 0.10f;
        assertTrue(run(6, true) > 0);
        s.primary = null;
        s.mend.armor[1] = 0.5f;
        assertTrue(skill.maintains(ctx()));
        assertTrue(run(12, true) >= 3, "修到一半：照修");
        s.mend.armor[1] = 0.91f;
        tick();
        assertFalse(skill.active(s.tick), "全部 > 90% 停");
        s.mend.armor[1] = 0.10f;
        assertEquals(0, run(20, true), "这一轮修完了，没被选中不再开修");
    }

    /** AC-MEND-KITE-1：修完之前他走得到：首瓶照 windup 扔，每 tick 背离敌人疾跑（饥饿 ≤ 6 回落到走）、视线顺着跑的方向，地平线还在屏幕上 */
    @Test void runsAwayWhileThrowingFromSomeoneWhoWouldArriveInTime() {
        s.mend.armor[1] = 0.10f;
        enemy(30, true);
        faceAway();
        long t0 = s.tick, first = -1;
        for (int i = 0; i < 12; i++) {
            long now = s.tick;
            List<Intent> out = tick();
            if (throwsBottle(out) && first < 0) first = now - t0;
            Intent m = moveBundle(out);
            assertNotNull(m, "tick " + i + " 在跑");
            Steer d = (Steer) m.get(Channel.MOVE_PLANAR);
            assertTrue(d.dx() < 0 && Math.abs(d.dz()) < 1e-9, "背离 +x 的敌人");
            assertEquals(Boolean.TRUE, m.get(Channel.SPRINT));
            assertEquals(Boolean.FALSE, m.get(Channel.JUMP), "习惯说不跳");
            for (Intent x : out) if (x.get(Channel.LOOK) instanceof Aim a) {
                Vec3 v = a.at().sub(s.self.eye);
                assertEquals(DOWN, Math.toDegrees(Math.atan2(-v.y(), Math.hypot(v.x(), v.z()))), 1e-6);
                assertTrue(v.x() < 0 && Math.abs(v.z()) < 1e-9, "顺着跑的方向看");
            }
        }
        assertEquals(prm.windup(), first, "首瓶节奏不变");
        s.self.canSprint = false;
        assertEquals(Boolean.FALSE, moveBundle(tick()).get(Channel.SPRINT), "饥饿 ≤ 6（canSprint 假）回落到走");
        assertTrue(moves(tick()));
    }

    /** 站着修也看得见走近的人：同一个对手，低头盯脚下时不在屏幕上，修甲时的视线里在 */
    @Test void standingRepairKeepsTheHorizonOnScreen() {
        s.mend.armor[1] = 0.10f;
        double wide = Notice.horizontalHalf(FOV, Notice.ASPECT);
        var foe = s.self.eye.add(new Vec3(0, -.5, 15));
        assertFalse(Notice.onScreen(s.self.eye, 0, 90, foe, wide, DOWN));
        int looks = 0;
        for (int i = 0; i < 6; i++) for (Intent x : tick()) if (x.get(Channel.LOOK) instanceof Aim a) {
            Vec3 v = a.at().sub(s.self.eye);
            assertTrue(Notice.onScreen(s.self.eye, (float) Ballistics.yawTo(v.x(), v.z()), (float) Ballistics.pitchTo(v.x(), v.y(), v.z()), foe, wide, DOWN));
            looks++;
        }
        assertTrue(looks > 0);
    }

    /** 修完他还走不到（或看不见他）：站住扔，不交移动方向 */
    @Test void someoneTooFarToArriveInTimeIsNotWorthRunningFrom() {
        s.mend.armor[1] = 0.10f;
        var e = enemy(45, true);
        int n = 0;
        for (int i = 0; i < 12; i++) {
            List<Intent> out = tick();
            assertFalse(moves(out), "走不到就站住");
            if (throwsBottle(out)) { n++; s.mend.armor[1] += 0.01f; }
        }
        assertTrue(n > 0, "站着照扔");
        e.dist = 20;
        e.visible = false;
        assertFalse(moves(tick()), "看不见的敌人不算");
    }

    /** mend.kiteJump = true：着地就按跳，腾空不挡扔瓶（站着修时腾空仍是 air）；准星朝向敌人（没转过来）不扔 */
    @Test void kiteJumpAndAirborneThrows() {
        kiteJump = kiteJump(true);
        s.mend.armor[1] = 0.10f;
        enemy(30, true);
        faceAway();
        assertEquals(Boolean.TRUE, moveBundle(tick()).get(Channel.JUMP), "着地起跳");
        s.self.onGround = false;
        List<Intent> air = new ArrayList<>();
        int thrown = 0;
        for (int i = 0; i < 8; i++) {
            air = tick();
            assertEquals(Boolean.FALSE, moveBundle(air).get(Channel.JUMP), "空中不按跳");
            if (throwsBottle(air)) { thrown++; s.mend.armor[1] += 0.01f; }
        }
        assertTrue(thrown > 0, "跑跳的空中照扔");
        assertNull(skill.blockedBy());
        s.self.yaw = -90;
        assertEquals(0, run(9, true), "朝着敌人看（瓶会落到身后）不扔");
        s.targets.clear();
        assertEquals(0, run(5, true), "没有敌人、腾空：站着修的前提不满足");
        assertEquals("air", skill.blockedBy());
    }

    @Test void rejectedCloseEndsTheRepairRound() {
        s.inv.slots.remove(BOTTLE);
        s.inv.hotbarItems[3] = null;
        s.mend.bottleInv = 20;
        s.mend.armor[1] = 0.1f;
        assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) instanceof InvTxn));
        s.descend.screenOpen = true;
        s.self.usingItem = true;
        for (int n = 0; n < 3; n++) assertTrue(tick().stream().anyMatch(i -> i.get(Channel.HOTBAR) == InvOp.CLOSE));
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Status.FAILURE, skill.tick(run, ctx(), i -> fail("claimed after timeout")));
        assertTrue(tick().isEmpty());
    }
}
