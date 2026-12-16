package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MendRepair（pvp_skills_0806 §3）：开修 / 停修阈值（滞回）、首瓶预备与每 3 tick 一瓶、敌人门（6 格不修、6–16 格先背离、危急件直接修）、连续 5 瓶没修上判失败；
 * pvp_092b E2（AC-MEND-KITE-1）：kiteRange 内背离敌人跑着扔（疾跑 / 饥饿 ≤ 6 走、跑跳按 mend.kiteJump、视线顺着跑的方向俯仰 pitchKite、腾空不挡），外面站住扔；
 * v3_contracts §6 M5-A：被选为回血主技能才开修、修到一半照修完，可行性含 noRepairRange 内没有看得见的敌人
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
    }

    /** 跑一 tick；扔出（右键单击）的那一 tick 之后模拟原版：USED 统计 +1，瓶数 −1 */
    SkillContext ctx() {
        return new SkillContext(s, null, null, kiteJump, null, Rng.seeded(1), 0, fails);
    }

    /** 习惯只钉 mend.kiteJump（null = 没有习惯树，同改前的夹具） */
    io.github.noncontextual.playerecho.brain.data.HabitView kiteJump;

    static io.github.noncontextual.playerecho.brain.data.HabitView kiteJump(boolean jump) {
        return new io.github.noncontextual.playerecho.brain.data.HabitView() {
            @Override public double num(String path, double fallback) { return fallback; }
            @Override public String str(String path, String fallback) { return path.equals("mend.kiteJump") ? String.valueOf(jump) : fallback; }
        };
    }

    /** 朝 −x（敌人在 +x，跑的方向）看、俯仰 pitchKite：跑着扔的准星对上 */
    void faceAway() {
        s.self.yaw = 90;
        s.self.pitch = (float) prm.pitchKite();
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

    @Test void visibleEnemyWithinSixBlocksBlocksRepair() {
        s.mend.armor[1] = 0.05f;
        var e = enemy(5, true);
        assertFalse(skill.feasible(ctx()), "noRepairRange 内看得见的敌人：不可行，先由拉开做法拉开");
        assertEquals(0, run(40, true), "看得见的敌人在 6 格内：危急件也不修");
        assertEquals("enemyNear", skill.blockedBy());
        assertFalse(skill.active(s.tick));
        e.visible = false;
        assertTrue(skill.feasible(ctx()));
        assertTrue(run(40, true) > 0, "看不见的敌人不算");
        // 修的途中敌人出现在 6 格内：立刻停
        e.visible = true;
        assertEquals(0, run(20, true));
        assertFalse(skill.active(s.tick));
    }

    @Test void enemyInSixToSixteenRetreatsThirtyTicksFirst() {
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
        assertTrue(first >= prm.retreatTicks(), "先背离 " + prm.retreatTicks() + " tick 再扔，实际第 " + first + " tick");
        assertTrue(retreatMoves >= prm.retreatTicks(), "背离期间在走：" + retreatMoves);
        assertTrue(moves(tick()), "敌人仍在 kiteRange 内：边跑边扔");
    }

    @Test void criticalPieceSkipsTheRetreat() {
        s.mend.armor[1] = 0.05f;
        enemy(10, true);
        faceAway();
        long t0 = s.tick, first = -1;
        for (int i = 0; i < 10 && first < 0; i++) {
            long now = s.tick;
            if (throwsBottle(tick())) first = now - t0;
        }
        assertEquals(prm.windup(), first, "≤ 8% 只要 6 格内没人就直接修");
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

    /** AC-MEND-KITE-1：看得见的敌人在 kiteRange 内（16 格外，不先背离）：首瓶照 windup 扔，每 tick 背离敌人疾跑（饥饿 ≤ 6 回落到走）、视线顺着跑的方向俯仰 pitchKite */
    @Test void kiteRangeRunsAwayWhileThrowing() {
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
            assertEquals(Boolean.FALSE, m.get(Channel.JUMP), "没有习惯树 = 不跑跳");
            for (Intent x : out) if (x.get(Channel.LOOK) instanceof Aim a) {
                Vec3 v = a.at().sub(s.self.eye);
                assertEquals(prm.pitchKite(), Math.toDegrees(Math.atan2(-v.y(), Math.hypot(v.x(), v.z()))), 1e-6, "俯仰 pitchKite");
                assertTrue(v.x() < 0 && Math.abs(v.z()) < 1e-9, "顺着跑的方向看");
            }
        }
        assertEquals(prm.windup(), first, "首瓶节奏不变");
        s.self.canSprint = false;
        assertEquals(Boolean.FALSE, moveBundle(tick()).get(Channel.SPRINT), "饥饿 ≤ 6（canSprint 假）回落到走");
        assertTrue(moves(tick()));
    }

    /** kiteRange 外（或看不见）照旧站住扔：不交移动方向、俯仰 ≥ pitchStill 才扔 */
    @Test void beyondKiteRangeStandsStill() {
        s.mend.armor[1] = 0.10f;
        var e = enemy(prm.kiteRange() + 5, true);
        int n = 0;
        for (int i = 0; i < 12; i++) {
            List<Intent> out = tick();
            assertFalse(moves(out), "kiteRange 外站住");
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
