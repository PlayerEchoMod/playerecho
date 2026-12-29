package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak;
import io.github.noncontextual.playerecho.brain.skill.style.NeedValue;
import org.junit.jupiter.api.Test;

import static io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscapeTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * pvp_skills_0806.md §4：防连击 ≥ 4 下交给现有珍珠逃生扔一发拉开——没金苹果也接；条件同珍珠那一路；申请只管下一 tick。
 * 扔不扔比两边剩的血（作者 12-28「不要写死底线」），不看血线
 */
class ComboPearlTest {
    /** 低血、交战中、没金苹果、敌人正东 3 格；没有被选中（primary 空） */
    private static Snapshot full() {
        Snapshot s = snap();
        s.situation = Situation.ENGAGE;
        s.self.hp = 6;
        s.inv.slots.remove(ItemIds.HEAL);
        s.inv.slots.put(ItemIds.PEARL, s.mace.pearl);
        return s;
    }

    private static void observeHardHits(Snapshot s) {
        s.target().feltHit = 6;
        s.target().facingDot = 1;
        s.target().swingInterval = 8;
    }

    private static Snapshot hardHits() {
        Snapshot s = full();
        observeHardHits(s);
        return s;
    }

    /** 满血也扔、残血也可以不扔：只看这一架留下来还要掉多少，血线标签翻不翻不影响 */
    @Test
    void theTradeDecidesThePearlNotAHealthLine() {
        for (boolean low : new boolean[]{false, true}) {
            Snapshot mild = full();
            mild.self.hp = 20;
            mild.escapeLow = mild.hpLow = low;
            assertTrue(Double.isNaN(relief(mild)), "对面打得轻，留着更划算");
            Snapshot deadly = hardHits();
            deadly.self.hp = 20;
            deadly.escapeLow = deadly.hpLow = low;
            deadly.target().feltHit = 12;
            deadly.target().swingInterval = 6;
            assertFalse(Double.isNaN(relief(deadly)), "满血也快被打死，扔");
        }
        Snapshot away = hardHits();
        away.targets.clear();
        away.targets.add(enemy(1, new Vec3(30, 64, 0)));
        assertTrue(Double.isNaN(relief(away)), "离得远，躲不掉什么");
    }

    private static double relief(Snapshot s) {
        return esc().relief(new SkillContext(s, null, null, habit(1), null, Rng.seeded(9)));
    }

    @Test
    void comboRequestStartsAPearlOnlyRunNextTick() {
        SoldierPearlEscape e = esc();
        Snapshot s = full();
        assertTrue(e.comboRequest(s));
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
        assertFalse(e.comboRequest(cd), "珍珠冷却");
        Snapshot none = full();
        none.mace.pearl = -1;
        assertFalse(e.comboRequest(none), "没珍珠");
        Snapshot packed = full();
        packed.mace.pearl = -1;
        packed.inv.packSlots.put(ItemIds.PEARL, 12);
        assertFalse(e.comboRequest(packed), "an immediate response cannot fetch from the pack");
        Snapshot air = full();
        air.self.onGround = false;
        assertTrue(e.comboRequest(air), "原版珍珠空中照扔");
        Snapshot far = full();
        far.targets.clear();
        assertFalse(e.comboRequest(far), "没有可躲的人");
        Snapshot frail = full();
        frail.self.hp = 2;
        frail.mace.protection = 0;
        assertFalse(e.comboRequest(frail), "落地扛不住");
    }

    /** 宿主同款接线的锤视图逃生挂载：被连打 4 下之后的下一 tick 跑一次 */
    private static EscapeSlot maceComboed(SoldierPearlEscape e, Snapshot s) {
        Rng rng = Rng.seeded(9);
        EscapeSlot slot = new EscapeSlot(e)
                .add(new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> 0.0), () -> true);
        s.mace.mace = 0;
        comboed(slot, s, rng);
        slot.tick(new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null), new SkillContext(s, null, null, habit(1), null, rng), it -> {});
        return slot;
    }

    /** R7-4 后续：锤视图（身上有锤）没有风弹 → 风弹珍珠只剩扔珍珠，同士兵珍珠估值；防连击照样扔出珍珠 */
    @Test
    void maceViewComboStillRequestsThePearl() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = maceComboed(e, hardHits());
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
        assertTrue(e.comboRequest(s));
        s.tick += 2;
        tick(e, s, 1, Rng.seeded(4));
        assertEquals(0, e.comboStarts());
        assertFalse(e.active());
    }

    private static io.github.noncontextual.playerecho.brain.data.ProfParams comboProf() {
        java.util.Map<String, Double> m = java.util.Map.of("jumpCooldown", 12.0, "pearlCooldown", 60.0, "armTicks", 30.0, "hopDelayMax", 4.0, "hopSkip", 0.0);
        return new io.github.noncontextual.playerecho.brain.data.ProfParams() {
            public int tier() { return 3; }
            public String method() { return "reactive"; }
            public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) { throw new IllegalArgumentException(key); }
            public double num(String key, double fallback) { return m.getOrDefault(key, fallback); }
        };
    }

    /** 被连 4 下（宿主接线：ComboBreak → EscapeSlot.comboRequest），需要 = 交战、主技能空；返回下一 tick 的快照 */
    private static Snapshot comboed(EscapeSlot slot, Rng rng) {
        Snapshot s = hardHits();
        comboed(slot, s, rng);
        return s;
    }

    private static ComboBreak comboed(EscapeSlot slot, Snapshot s, Rng rng) {
        ComboBreak cb = new ComboBreak(new ComboBreak.Response(slot::comboRequest, slot::comboStarted));
        SkillRun reflex = new SkillRun(cb, null, io.github.noncontextual.playerecho.brain.core.Band.REFLEX, 0, 0, null);
        s.need = io.github.noncontextual.playerecho.brain.core.Need.FIGHT;
        s.primary = null;
        s.self.freshHit = true;
        s.self.hitsInRow = 4;
        cb.tick(reflex, new SkillContext(s, null, comboProf(), habit(1), null, rng), it -> {});
        s.tick++;
        assertEquals(1, cb.pearls(), "the escape mount takes the request");
        s.self.freshHit = false;
        return cb;
    }

    @Test
    void keepingThePearlRestoresTheHopAndOnlyANewHitCanRequestAgain() {
        Snapshot s = hardHits();
        boolean[] open = {false};
        SoldierPearlEscape e = new SoldierPearlEscape(new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl, q -> 0, (from, to) -> open[0]).soldier());
        EscapeSlot slot = new EscapeSlot(e);
        Rng rng = Rng.seeded(9);
        ComboBreak cb = comboed(slot, s, rng);
        SkillRun reflex = new SkillRun(cb, null, Band.REFLEX, 0, 0, null);
        SkillRun mount = new SkillRun(slot, null, Band.ESCAPE, 0, 0, null);
        SkillContext c = new SkillContext(s, null, comboProf(), habit(1), null, rng);
        slot.tick(mount, c, it -> {});
        assertTrue(e.assess(c, Need.AVOID) < NeedValue.retreat(c, null, Need.AVOID));
        assertFalse(slot.comboStarted(s.tick - 1));
        assertEquals(0, e.comboStarts());
        assertFalse(slot.active());
        for (int i = 0; i < 6; i++) {
            cb.tick(reflex, c, it -> {});
            s.tick++;
        }
        assertEquals(1, cb.jumps(), "被拒后仍按原落地反应跳");
        assertEquals(1, cb.pearls(), "同一连击数不再申请");
        open[0] = true;
        s.self.hitsInRow++;
        s.self.freshHit = true;
        cb.tick(reflex, c, it -> {});
        assertEquals(2, cb.pearls(), "上次没开始，不耗用冷却");
        s.tick++;
        s.self.freshHit = false;
        slot.tick(mount, c, it -> {});
        assertTrue(slot.comboStarted(s.tick - 1));
        assertEquals(1, e.comboStarts());
        assertTrue(e.active());
    }

    @Test
    void aBlockedArcCannotWinOnTheNominalPearlDistance() {
        Snapshot s = hardHits();
        int[] checks = {0};
        SoldierPearlEscape e = new SoldierPearlEscape(new WindPearlEscape(q -> q.mace.wind, q -> q.mace.pearl,
                q -> 0, (from, to) -> {
                    checks[0]++;
                    return false;
                }).soldier());
        EscapeSlot slot = new EscapeSlot(e);
        Rng rng = Rng.seeded(9);
        comboed(slot, s, rng);
        assertEquals(0, checks[0], "接申请不预先查弹道");
        SkillContext c = new SkillContext(s, null, null, habit(1), null, rng);
        double stay = NeedValue.retreat(c, null, Need.AVOID);
        assertTrue(SoldierPearlEscape.THROW.value(c, Need.AVOID) > stay);
        slot.tick(new SkillRun(slot, null, Band.ESCAPE, 0, 0, null), c, it -> {});
        assertTrue(checks[0] > 0);
        assertTrue(e.assess(c, Need.AVOID) < stay);
        assertFalse(slot.comboStarted(s.tick - 1));
        assertEquals(0, e.comboStarts());
        assertFalse(e.active());
    }

    /**
     * 交战需要下防连击照样扔得出去：申请待接的下一 tick 逃生挂载以反射借用续做（不是载体），被放行、开始只扔珍珠的一段；
     * 对手不在近处了（条件失效）就放下，不站着瞄
     */
    @Test
    void comboPearlStartsUnderFightAndLetsGoWhenTheComboIsOver() {
        SoldierPearlEscape e = esc();
        EscapeSlot slot = new EscapeSlot(e);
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
        EscapeSlot slot = new EscapeSlot(e);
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
        EscapeSlot slot = new EscapeSlot(e);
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
