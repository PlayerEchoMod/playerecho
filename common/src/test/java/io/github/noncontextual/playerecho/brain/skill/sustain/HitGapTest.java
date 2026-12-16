package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** D4（11-05 夜）：出一手开窗口——只服务回血、比步行后撤高一层；打中（AttackAtom 确认）后背离对手退，硬直里拉出开吃窗口 = 成功 */
class HitGapTest {
    private final EatFix f = new EatFix();
    private final AtomFailMemory fails = new AtomFailMemory();
    private final HitGap g = new HitGap(null, EatFix.EAT_L);

    HitGapTest() {
        f.snap.need = Need.HEAL;
        f.snap.primary = "gap:hit";
        f.snap.self.attackProgress = 1;
    }

    private SkillContext ctx() {
        return new SkillContext(f.snap, null, null, f.habits, null, f.rng, 4, fails);
    }

    /** 看得见的目标在 +z 方向 d 格（3 格内在触及内） */
    private Snapshot.EnemyView enemy(double d) {
        Snapshot.EnemyView e = f.enemy(d);
        e.visible = true;
        e.inReach = d <= 3;
        return e;
    }

    /** 下一 tick 的回报：左键执行过（hit = 落在目标 7 身上） */
    private void next(Snapshot.Outcome attack, boolean hit) {
        f.next();
        f.snap.report.reset();
        f.snap.report.attack = attack;
        f.snap.report.hitEntity = hit;
        f.snap.report.hitId = hit ? 7 : -1;
    }

    private boolean clicked() {
        return f.get(Channel.MOUSE_L) == Button.CLICK;
    }

    @Test
    void servesOnlyHealOneLayerAboveTheWalkingRetreat() {
        enemy(2.0);
        assertTrue(g.servesNeed(Need.HEAL));
        assertFalse(g.servesNeed(Need.AVOID), "AVOID wants distance, not an eating window");
        assertEquals(new RetreatGap(null).fallback(Need.HEAL), g.fallback(Need.HEAL), "UTIL1211: same layer as the walking retreat, compared by expected HP difference");
        assertTrue(g.feasible(ctx(), Need.HEAL));
        f.snap.inv.slots.remove(ItemIds.HEAL);
        assertFalse(g.feasible(ctx(), Need.HEAL), "nothing to eat after the window (C5)");
        f.snap.inv.slots.put(ItemIds.HEAL, 2);
        enemy(4.0);
        assertFalse(g.feasible(ctx(), Need.HEAL), "out of reach: no hit to make");
        f.habits.nums.put("gapGate.near", 1.5);
        enemy(2.0).hurtTime = 5;
        assertFalse(g.feasible(ctx(), Need.HEAL), "in reach but the window is already there (stunned beyond this soldier's near gate): just eat");
    }

    @Test
    void landedHitThenBackOffUntilTheWindowOpens() {
        enemy(2.0);
        SkillRun r = g.start(ctx());
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
        assertTrue(clicked(), "full cooldown, in reach: one hit");
        next(Snapshot.Outcome.EXECUTED, true);
        enemy(2.4).hurtTime = 9;
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
        assertFalse(clicked());
        Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
        assertTrue(s.dz() < 0, "the hit landed: back away from the opponent at +z");
        next(Snapshot.Outcome.NONE, false);
        enemy(4.0).hurtTime = 7;
        assertEquals(Status.SUCCESS, g.tick(r, ctx(), f), "opponent stunned beyond the near gate: window, Sustain eats");
    }

    @Test
    void twoMissesFail() {
        enemy(2.0);
        SkillRun r = g.start(ctx());
        g.tick(r, ctx(), f);
        assertTrue(clicked());
        next(Snapshot.Outcome.EXECUTED, false);
        enemy(2.0);
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f), "first miss: hit again");
        assertTrue(clicked());
        next(Snapshot.Outcome.EXECUTED, false);
        enemy(2.0);
        assertEquals(Status.FAILURE, g.tick(r, ctx(), f), "second miss");
    }

    @Test
    void noWindowWithinTheHurtStunFails() {
        enemy(2.0);
        SkillRun r = g.start(ctx());
        g.tick(r, ctx(), f);
        next(Snapshot.Outcome.EXECUTED, true);
        enemy(2.0);
        g.tick(r, ctx(), f);
        Status st = Status.RUNNING;
        for (int i = 0; i < 12 && st == Status.RUNNING; i++) {
            next(Snapshot.Outcome.NONE, false);
            enemy(2.0);
            st = g.tick(r, ctx(), f);
        }
        assertEquals(Status.FAILURE, st, "the opponent stayed on us through the stun");
    }

    /** 宿主 EscapeSlot：被选为回血的主技能才开始，做完回报（成功歇一会儿） */
    @Test
    void hostedInTheEscapeSlotStartsOnlyWhenChosen() {
        EscapeSlot slot = new EscapeSlot(null, () -> false).hit(g);
        assertTrue(slot.techniques().contains(g));
        SkillRun mount = new SkillRun(slot, null, Band.ESCAPE, 4, 0, null);
        enemy(2.0);
        f.snap.primary = "sustain";
        slot.tick(mount, ctx(), f);
        assertFalse(clicked(), "not chosen");
        f.snap.primary = "gap:hit";
        f.next();
        enemy(2.0);
        slot.tick(mount, ctx(), f);
        assertTrue(clicked(), "chosen for HEAL: hits");
        assertEquals("gap:hit", slot.state());
        next(Snapshot.Outcome.EXECUTED, true);
        enemy(2.4);
        slot.tick(mount, ctx(), f);
        next(Snapshot.Outcome.NONE, false);
        enemy(4.0).hurtTime = 7;
        slot.tick(mount, ctx(), f);
        assertNull(slot.state(), "done");
        assertEquals(1, g.successes());
        assertFalse(g.feasible(ctx(), Need.HEAL), "rests after success");
    }

    /** R3-11：Basis.SEEN 的准星由技能判——朝向偏 90° 时冷却满也不点（也不算一次打空），转过来了才打 */
    @Test
    void noStrikeWithoutAim() {
        enemy(2.0);
        f.snap.self.yaw = 90;
        SkillRun r = g.start(ctx());
        for (int i = 0; i < 3; i++) {
            assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
            assertFalse(clicked(), "facing 90° off the opponent: no click " + i);
            next(Snapshot.Outcome.NONE, false);
            enemy(2.0);
        }
        f.snap.self.yaw = 0;
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
        assertTrue(clicked(), "facing the opponent at +z, full cooldown, in reach: hit");
    }

    /** R3-11：冷却满且准星对上才出手 */
    @Test
    void strikesOnlyWhenReadyAndAimed() {
        enemy(2.0);
        f.snap.self.attackProgress = 0.5f;
        SkillRun r = g.start(ctx());
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
        assertFalse(clicked(), "cooldown not ready");
        next(Snapshot.Outcome.NONE, false);
        enemy(2.0);
        f.snap.self.attackProgress = 1;
        assertEquals(Status.RUNNING, g.tick(r, ctx(), f));
        assertTrue(clicked(), "ready and aimed");
    }
}
