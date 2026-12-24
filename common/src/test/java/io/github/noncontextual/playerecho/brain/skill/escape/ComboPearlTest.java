package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import org.junit.jupiter.api.Test;

import static io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscapeTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * pvp_skills_0806.md §4：防连击 ≥ 4 下交给现有珍珠逃生扔一发拉开——没金苹果也接；条件同珍珠那一路；申请只管下一 tick。
 * 作者 11-08「满血不扔，血低才扔」：只在逃逸线下（escapeLow / lowHp）接，血量健康时被连击不扔
 */
class ComboPearlTest {
    /** 低血（在逃逸线下）、交战中、没金苹果、敌人正东 3 格；没有被选中（primary 空） */
    private static Snapshot full() {
        Snapshot s = snap();
        s.situation = Situation.ENGAGE;
        s.self.hp = 6;
        s.inv.slots.remove(ItemIds.HEAL);
        return s;
    }

    @Test
    void healthyHpNeverPearlsOnACombo() {
        SoldierPearlEscape e = esc();
        Snapshot s = full();
        s.self.hp = 20;
        s.escapeLow = false;
        assertFalse(e.comboRequest(s, habit(1)), "满血不扔");
        s.escapeLow = true;
        assertTrue(e.comboRequest(s, habit(1)), "血低才扔");
        SoldierPearlEscape heal = esc();
        Snapshot h = full();
        h.escapeLow = false;
        h.hpLow = true;
        assertTrue(heal.comboRequest(h, habit(1)), "回血线下（拉开再吃，AC-C6-16）照旧能扔");
    }

    @Test
    void comboRequestStartsAPearlOnlyRunNextTick() {
        SoldierPearlEscape e = esc();
        Snapshot s = full();
        assertTrue(e.comboRequest(s, habit(1)));
        assertTrue(e.comboPending());
        s.tick++;
        tick(e, s, 1, Rng.seeded(3));
        assertEquals(1, e.comboStarts());
        assertEquals(0, e.starts(), "反射车道借用，不算这个做法被选中的一次");
        assertFalse(e.comboPending());
        assertTrue(e.active(), "连招接管（宿主停近战段）");
    }

    @Test
    void comboRequestNeedsAUsablePearlAndANearEnemy() {
        SoldierPearlEscape e = esc();
        Snapshot cd = full();
        cd.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertFalse(e.comboRequest(cd, habit(1)), "珍珠冷却");
        Snapshot none = full();
        none.mace.pearl = -1;
        assertFalse(e.comboRequest(none, habit(1)), "没珍珠");
        Snapshot air = full();
        air.self.onGround = false;
        assertTrue(e.comboRequest(air, habit(1)), "原版珍珠空中照扔");
        Snapshot far = full();
        far.targets.clear();
        far.targets.add(enemy(1, new Vec3(9, 64, 0)));
        assertFalse(e.comboRequest(far, habit(1)), "6 格内没人");
        Snapshot frail = full();
        frail.self.hp = 2;
        frail.mace.protection = 0;
        assertFalse(e.comboRequest(frail, habit(1)), "落地扛不住");
    }

    /** 宿主同款接线的锤视图逃生挂载：被连打 4 下之后的下一 tick 跑一次 */
    private static EscapeSlot maceComboed(SoldierPearlEscape e, Snapshot s) {
        Rng rng = Rng.seeded(9);
        EscapeSlot slot = new EscapeSlot(e, () -> true)
                .mace(new EscapeSlot.Candidate("escape", new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> 0.0)), null, () -> true);
        s.mace.mace = 0;
        comboed(slot, s, rng);
        slot.tick(new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null), new SkillContext(s, null, null, habit(1), null, rng), it -> {});
        return slot;
    }

    /** R7-4 后续：锤视图（身上有锤）没有风弹 → 风弹珍珠只剩扔珍珠，同士兵珍珠估值；防连击照样扔出珍珠 */
    @Test
    void maceViewComboStillRequestsThePearl() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = maceComboed(e, full());
        assertTrue(e.comboStarts() == 1 || slot.state() != null, "a pearl goes out");
        assertTrue(slot.active() || slot.busy());
    }

    /** 有风弹、被两人围着快速连打的快照 */
    private static Snapshot surroundedWithWind() {
        Snapshot s = full();
        s.mace.wind = 1;
        s.mace.headroom = 10;
        s.inv.slots.put(ItemIds.HEAL, 2);
        s.targets.add(enemy(2, new Vec3(-3, 64, 0)));
        for (var t : s.targets) t.swingInterval = 4;
        return s;
    }

    /** 需要是打的时候风弹珍珠也参选：它暴露短得多（4 tick 对 12 tick），比士兵珍珠高出代价加近似平手带以上 → 当场起跳 */
    @Test
    void windPearlCompetesForAComboWhileTheNeedIsFight() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = maceComboed(e, surroundedWithWind());
        assertEquals("escape:windPearl", slot.state(), "the wind pearl starts");
        assertEquals(0, e.comboStarts());
    }

    /** 正被连打，来不及翻背包：风弹只在背包主区时风弹珍珠不参选，归士兵珍珠 */
    @Test
    void windInThePackDoesNotCompeteForACombo() {
        SoldierPearlEscape e = esc();
        Snapshot s = surroundedWithWind();
        s.mace.wind = -1;
        s.inv.packSlots.put(ItemIds.WIND, 12);
        maceComboed(e, s);
        assertEquals(1, e.comboStarts());
    }

    /** 申请只管下一 tick：隔了一 tick 以上条件也不再看 */
    @Test
    void staleRequestIsDropped() {
        SoldierPearlEscape e = esc();
        Snapshot s = full();
        assertTrue(e.comboRequest(s, habit(1)));
        s.tick += 2;
        tick(e, s, 1, Rng.seeded(4));
        assertEquals(0, e.comboStarts());
        assertFalse(e.active());
    }

    private static io.github.noncontextual.playerecho.brain.data.ProfParams comboProf() {
        java.util.Map<String, Double> m = java.util.Map.of("jumpAt", 2.0, "pearlAt", 4.0, "jumpCooldown", 12.0, "pearlCooldown", 60.0, "chainFresh", 12.0,
                "armTicks", 30.0, "hopDelayMax", 4.0, "hopSkip", 0.0);
        return new io.github.noncontextual.playerecho.brain.data.ProfParams() {
            public int tier() { return 3; }
            public String method() { return "reactive"; }
            public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) { throw new IllegalArgumentException(key); }
            public double num(String key, double fallback) { return m.getOrDefault(key, fallback); }
        };
    }

    /** 被连 4 下（宿主接线：ComboBreak → EscapeSlot.comboRequest），需要 = 交战、主技能空；返回下一 tick 的快照 */
    private static Snapshot comboed(EscapeSlot slot, Rng rng) {
        Snapshot s = full();
        comboed(slot, s, rng);
        return s;
    }

    private static void comboed(EscapeSlot slot, Snapshot s, Rng rng) {
        io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak cb = new io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak(slot::comboRequest);
        SkillRun reflex = new SkillRun(cb, null, io.github.noncontextual.playerecho.brain.core.Band.REFLEX, 0, 0, null);
        s.need = io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
        s.primary = null;
        for (int i = 0; i < 4; i++) {
            s.self.freshHit = true;
            s.self.hitsInRow++;
            cb.tick(reflex, new SkillContext(s, null, comboProf(), habit(1), null, rng), it -> {});
            s.tick++;
        }
        assertEquals(1, cb.pearls(), "the escape mount takes the request");
        s.self.freshHit = false;
    }

    /**
     * 交战需要下防连击照样扔得出去：申请待接的下一 tick 逃生挂载以反射借用续做（不是载体），被放行、开始只扔珍珠的一段；
     * 对手不在近处了（条件失效）就放下，不站着瞄
     */
    @Test
    void comboPearlStartsUnderFightAndLetsGoWhenTheComboIsOver() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = new EscapeSlot(e, () -> false);
        SkillRun mount = new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null);
        Rng rng = Rng.seeded(9);
        Snapshot s = comboed(slot, rng);
        SkillContext c = new SkillContext(s, null, null, habit(1), null, rng);
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.REFLEX, slot.continues(c), "a pending combo request keeps the mount running under FIGHT");
        slot.tick(mount, c, it -> {});
        assertEquals(1, e.comboStarts());
        assertTrue(e.active());
        s.tick++;
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.REFLEX, slot.continues(c), "borrowed, not a carrier");
        s.targets.clear();
        slot.tick(mount, c, it -> {});
        assertFalse(e.active(), "nobody near any more: drop the unthrown pearl");
        s.tick++;
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.NONE, slot.continues(c));
    }

    /** 防连击借用在地上转不到位、一直没扔出：COMBO_LIMIT 后放下，不凭借用一直占着腿和视角 */
    @Test
    void comboPearlThatNeverThrowsIsDroppedAfterTheLimit() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = new EscapeSlot(e, () -> false);
        SkillRun mount = new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null);
        Rng rng = Rng.seeded(9);
        Snapshot s = comboed(slot, rng);
        SkillContext c = new SkillContext(s, null, null, habit(1), null, rng);
        int ticks = 0;
        java.util.List<io.github.noncontextual.playerecho.brain.core.Intent> clicks = new java.util.ArrayList<>();
        do {
            slot.tick(mount, c, it -> {
                if (it.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R) == io.github.noncontextual.playerecho.brain.core.Button.CLICK) clicks.add(it);
            });
            s.tick++;
            ticks++;
        } while (e.active() && ticks < 40);
        assertTrue(clicks.isEmpty(), "the view never turns in this fixture, so nothing is thrown");
        assertTrue(ticks <= SoldierPearlEscape.COMBO_LIMIT + 2, "dropped after the limit, took " + ticks);
        assertEquals(io.github.noncontextual.playerecho.brain.skill.Continuation.NONE, slot.continues(c));
    }

    /** 转身扔的时候对手出了视野（不可见、还记得、仍在近处）：借用照做，转到位扔出去 */
    @Test
    void comboPearlIsStillThrownWhenTheTurnLosesSightOfTheAttacker() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = new EscapeSlot(e, () -> false);
        SkillRun mount = new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null);
        Rng rng = Rng.seeded(9);
        Snapshot s = comboed(slot, rng);
        SkillContext c = new SkillContext(s, null, null, habit(1), null, rng);
        java.util.List<io.github.noncontextual.playerecho.brain.core.Intent> clicks = new java.util.ArrayList<>();
        slot.tick(mount, c, it -> {});
        assertEquals(1, e.comboStarts());
        Snapshot.EnemyView foe = s.targets.get(0);
        foe.visible = false;
        foe.remembered = true;
        WindPearlEscape w = e.inner();
        for (int i = 0; i < SoldierPearlEscape.COMBO_LIMIT && clicks.isEmpty(); i++) {
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            slot.tick(mount, c, it -> {
                if (it.get(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R) == io.github.noncontextual.playerecho.brain.core.Button.CLICK) clicks.add(it);
            });
        }
        assertFalse(clicks.isEmpty(), "out of sight but remembered and near: the pearl still goes");
    }
}
