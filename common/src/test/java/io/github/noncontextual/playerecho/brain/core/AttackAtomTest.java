package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** attack 原子（atoms_framework §7.2）：前提 / 节奏 / 效果 / 失败 */
class AttackAtomTest {
    private static final int TARGET = 7, ALLY = 9;
    private final TestOwner owner = new TestOwner(Band.MAIN, 0);
    private final List<AtomResult> results = new ArrayList<>();

    private static Snapshot snap(long tick) {
        Snapshot s = new Snapshot();
        s.tick = tick;
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = TARGET;
        t.inReach = true;
        t.crosshair = true;
        t.visible = true;
        t.dist = 2.5;
        s.targets.add(t);
        return s;
    }

    private static Snapshot reported(long tick, Snapshot.Outcome o, int hitId) {
        Snapshot s = snap(tick);
        s.report.attack = o;
        s.report.swung = o == Snapshot.Outcome.EXECUTED;
        s.report.hitEntity = hitId >= 0;
        s.report.hitId = hitId;
        return s;
    }

    // ---------------- 前提 ----------------

    @Test
    void premiseGoneOutOfReachNotAimed() {
        Snapshot s = snap(10);
        ItemAttack a = new ItemAttack(results::add);
        assertNull(a.click(s, owner, null, Button.CLICK, ItemAttack.Basis.CROSSHAIR), "没有目标：不点");
        assertEquals(AtomResult.premiseLost("gone"), a.result());

        s.target().inReach = false;
        s.target().crosshair = false;
        assertNull(a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.SEEN));
        assertEquals(AtomResult.premiseLost("out_of_reach"), a.result());

        s.target().inReach = true;
        assertNull(a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR));
        assertEquals(AtomResult.premiseLost("not_aimed"), a.result());
        assertEquals(List.of(AtomResult.premiseLost("gone"), AtomResult.premiseLost("out_of_reach"), AtomResult.premiseLost("not_aimed")), results);
        assertFalse(a.pending());
    }

    /** C8' Q3：准星落在触及内另一名允许打的敌人身上 = 对上了；落在它身上算打中，不是 miss */
    @Test
    void anotherAllowedEnemyUnderTheCrosshairCountsAsAimedAndAsAHit() {
        Snapshot s = snap(10);
        s.target().crosshair = false;
        s.target().enemyInCrosshair = true;
        s.target().crosshairEnemyId = 11;
        ItemAttack a = new ItemAttack(results::add);
        assertNotNull(a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR));
        a.observe(reported(11, Snapshot.Outcome.EXECUTED, 11));
        assertEquals(AtomResult.DONE, a.result());
        Snapshot u = snap(20);
        u.target().crosshair = false;
        assertNull(a.click(u, owner, u.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR), "no enemy under the crosshair: still not aimed");
        assertEquals(AtomResult.premiseLost("not_aimed"), a.result());
    }

    @Test
    void seenAndFlickDoNotRequireSnapshotCrosshair() {
        Snapshot s = snap(10);
        s.target().crosshair = false;
        assertNull(ItemAttack.premise(s, s.target(), ItemAttack.Basis.SEEN), "b1fix：准星大致在人身上就点，打没打中由原版定");
        assertNull(ItemAttack.premise(s, s.target(), ItemAttack.Basis.FLICK));
    }

    @Test
    void spearReachComesFromSpearCrosshair() {
        Snapshot s = snap(10);
        s.target().inReach = false;
        s.target().crosshair = false;
        s.target().dist = 4.2;
        assertEquals("out_of_reach", ItemAttack.premise(s, s.target(), ItemAttack.Basis.SPEAR));
        s.mace.spearCrosshair = true;
        assertNull(ItemAttack.premise(s, s.target(), ItemAttack.Basis.SPEAR), "长矛准星够得着：超过 3 格也出手");
        var a = new ItemAttack(results::add);
        assertNotNull(a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.SPEAR));
        var stab = reported(11, Snapshot.Outcome.EXECUTED, -1);
        stab.report.stab = true;
        a.observe(stab);
        assertEquals(List.of(AtomResult.UNCONFIRMED), results);
    }

    /** D4（bdb83f99）：原版触及内不拿统计距离拦出手；原子只看 inReach，不读 dist */
    @Test
    void withinVanillaReachNeverWithheldByDistance() {
        Snapshot s = snap(10);
        s.target().dist = 3.6;
        assertNotNull(new ItemAttack(null).click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR));
    }

    // ---------------- 节奏 ----------------

    @Test
    void oneClickOnMouseLeftOnly() {
        Snapshot s = snap(10);
        ItemAttack a = new ItemAttack(results::add);
        Intent it = a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        assertNotNull(it);
        assertSame(owner, it.owner());
        assertEquals(java.util.Set.of(Channel.MOUSE_L), it.channels(), "选格 / 视角由调用方加");
        assertEquals(Button.CLICK, it.get(Channel.MOUSE_L));
        assertTrue(a.pending());
        assertNull(a.result());
        assertEquals(TARGET, a.targetId());

        a.observe(snap(10));
        assertTrue(a.pending(), "同一 tick 还没执行");

        Flick f = new Flick(new Vec3(1, 2, 3));
        ItemAttack b = new ItemAttack(null);
        assertEquals(f, b.click(s, owner, s.target(), f, ItemAttack.Basis.FLICK).get(Channel.MOUSE_L));
    }

    // ---------------- 效果 ----------------

    @Test
    void hitOnTargetNextTickIsDone() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        a.observe(reported(11, Snapshot.Outcome.EXECUTED, TARGET));
        assertEquals(AtomResult.DONE, a.result());
        a.observe(reported(12, Snapshot.Outcome.EXECUTED, -1));
        assertEquals(List.of(AtomResult.DONE), results, "结果只回一次");
    }

    @Test
    void hitReportedOnSecondTickIsDone() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        a.observe(reported(11, Snapshot.Outcome.NONE, -1));
        assertTrue(a.pending());
        a.observe(reported(12, Snapshot.Outcome.EXECUTED, TARGET));
        assertEquals(AtomResult.DONE, a.result());
    }

    /** 旧写法只看 hitEntity：准星扫到挡在中间的队友也算打中。原子按实体 id 认 */
    @Test
    void hittingSomeoneElseIsAMiss() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.SEEN);
        a.observe(reported(11, Snapshot.Outcome.EXECUTED, ALLY));
        assertEquals(AtomResult.failed("miss"), a.result());
    }

    // ---------------- 失败 ----------------

    @Test
    void executedWithoutHitIsMiss() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.SEEN);
        a.observe(reported(11, Snapshot.Outcome.EXECUTED, -1));
        assertEquals(AtomResult.failed("miss"), a.result());
        assertFalse(a.pending());
    }

    @Test
    void neverExecutedWithinPatience() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        a.observe(reported(11, Snapshot.Outcome.DROPPED_USING, -1));
        assertTrue(a.pending());
        a.observe(reported(12, Snapshot.Outcome.NONE, -1));
        assertEquals(AtomResult.failed("notExecuted"), a.result());
    }

    @Test
    void unobservedAndSupersededAreReported() {
        ItemAttack a = new ItemAttack(results::add);
        Snapshot s = snap(10);
        a.click(s, owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        a.observe(reported(13, Snapshot.Outcome.EXECUTED, TARGET));
        assertEquals(AtomResult.failed("unobserved"), a.result(), "T+1 / T+2 的回报已经看不到了，不拿 T+3 的冒充");

        a.click(snap(20), owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR);
        assertNotNull(a.click(snap(20), owner, s.target(), Button.CLICK, ItemAttack.Basis.CROSSHAIR));
        assertEquals(AtomResult.failed("superseded"), results.get(results.size() - 1));
        assertTrue(a.pending());
    }

    /** miss 是正常结果，不写失败记忆：原子不持有 AtomFailMemory，也没有 ATTACK 种类 */
    @Test
    void missIsNotMemorised() {
        for (AtomFailMemory.Kind k : AtomFailMemory.Kind.values()) assertNotEquals("ATTACK", k.name());
    }
}
