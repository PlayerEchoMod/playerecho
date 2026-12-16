package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.MovementPolicy;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 补给被近敌挡着时士兵珍珠拉开（design/movement_and_distance_policy_1209.md §3；12-09 三方大混战打空矿车的 wraith_cart 带 16 颗珍珠开不出盒） */
class SoldierPearlSupplyTest {
    private final ShulkerRestock restock = new ShulkerRestock(() -> true, 24, 400);
    private final SoldierPearlEscape low = SoldierPearlEscapeTest.esc().supply(restock);
    private final EscapeSlot slot = new EscapeSlot(low, () -> false).knock(new SprintKnockbackGap(null));
    private final SkillRun mount = new SkillRun(slot, null, io.github.noncontextual.playerecho.brain.core.Band.ESCAPE, 0, 0, null);
    private final Rng rng = Rng.seeded(5);
    private final List<Intent> out = new ArrayList<>();

    /** 满血（20）、快捷栏有珍珠、没金苹果、敌人在正东 3 格；补给：本次扫描有缺的东西、有落点、许可放盒 */
    private static Snapshot supplyDue() {
        Snapshot s = SoldierPearlEscapeTest.snap();
        s.self.hp = 20;
        s.escapeLow = false;
        s.hpLow = false;
        s.inv.slots.remove(ItemIds.HEAL);
        s.need = Need.SUPPLY;
        s.primary = "escape:soldierPearl";
        s.restock.allowed = s.restock.near = true;
        s.restock.sources = List.of(new Snapshot.RestockView.Source(9, 2, 5));
        s.restock.candidate = new Vec3(1, 64, 0);
        return s;
    }

    private SkillContext ctx(Snapshot s) {
        return SoldierPearlEscapeTest.ctx(s, 1, rng, null);
    }

    private void tick(Snapshot s) {
        out.clear();
        slot.tick(mount, ctx(s), out::add);
    }

    private Skill wrapper() {
        for (Skill k : slot.techniques()) if (k.id().equals(low.id())) return k;
        throw new AssertionError("no soldier pearl in the escape mount");
    }

    private Object last(Channel ch) {
        Object v = null;
        for (Intent it : out) if (it.get(ch) != null) v = it.get(ch);
        return v;
    }

    /** 只有士兵珍珠进补给候选；补给下兜底层在补给盒（0）之后、步行后撤（2）之前 */
    @Test
    void onlyTheSoldierPearlServesSupply() {
        assertTrue(wrapper().servesNeed(Need.SUPPLY));
        assertEquals(1, wrapper().fallback(Need.SUPPLY));
        assertTrue(wrapper().fallback(Need.SUPPLY) > restock.fallback(Need.SUPPLY));
        for (Skill k : slot.techniques()) if (k != wrapper()) assertFalse(k.servesNeed(Need.SUPPLY), k.id());
        assertFalse(SoldierPearlEscapeTest.esc().servesNeed(Need.SUPPLY), "no restock wired: AVOID / HEAL only");
        assertEquals(MovementPolicy.supplySafeRange(), ShulkerRestock.SAFE_RANGE, "one source for the supply safe range");
    }

    /** ① supplyDue + 近敌 + 有珍珠：可行、被选中就扔（只扔珍珠）并报 clearing；出手后等落地、落地后原地等补给，补给接手记一次成功 */
    @Test
    void blockedSupplyPearlsAwayAndHandsBackToRestock() {
        Snapshot s = supplyDue();
        assertFalse(restock.feasible(ctx(s)), "restock itself is blocked by the enemy inside SAFE_RANGE");
        assertTrue(restock.gapWorth(ctx(s)));
        assertTrue(wrapper().feasible(ctx(s), Need.SUPPLY));
        tick(s);
        assertEquals(1, low.starts());
        assertTrue(low.active());
        assertFalse(low.inner().usedWind(), "for supply: pearl only");
        assertTrue(restock.clearing(s.tick + 1), "supplyDue holds between scans while clearing");
        s.restock.sources = List.of();
        assertTrue(wrapper().feasible(ctx(s), Need.SUPPLY), "running: feasible with empty sources");
        assertFalse(wrapper().feasible(ctx(s), Need.AVOID), "one need per run");
        // 转到计划扔向、扔出（冷却出现 = 出手）
        WindPearlEscape w = low.inner();
        for (int i = 0; i < 30 && !low.holding(); i++) {
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            tick(s);
            s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        }
        assertTrue(low.holding(), "thrown: waiting for the teleport");
        assertEquals(0, low.successes());
        s.tick++;
        tick(s);
        assertTrue(low.holding(), "still in flight, enemy still close: keep waiting, not a fresh decision");
        assertTrue(restock.clearing(s.tick));
        // 落地：敌人在 14 格外
        s.self.pearlTeleports++;
        s.self.pos = new Vec3(-14, 64, 0);
        s.self.eye = s.self.pos.add(new Vec3(0, io.github.noncontextual.playerecho.brain.core.Ballistics.EYE, 0));
        s.targets.clear();
        s.targets.add(SoldierPearlEscapeTest.enemy(1, new Vec3(3, 64, 0)));
        s.targets.get(0).dist = 17;
        s.tick++;
        tick(s);
        assertTrue(low.holding());
        assertEquals(new Move(0, 0), last(Channel.MOVE_PLANAR), "landed clear: hold still for the quiet period and the next scan");
        assertTrue(restock.clearing(s.tick));
        s.primary = "shulkerRestock";
        s.tick++;
        tick(s);
        assertFalse(low.holding());
        assertEquals(1, low.successes());
        assertEquals(0, low.failures());
        assertTrue(out.isEmpty(), "restock took over: the pearl lets go");
    }

    /** 落地后补给迟迟不接手：等满 holdTicks 交回（算成功） */
    @Test
    void holdAfterLandingIsBounded() {
        Snapshot s = supplyDue();
        tick(s);
        WindPearlEscape w = low.inner();
        for (int i = 0; i < 30 && !low.holding(); i++) {
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            tick(s);
            s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        }
        s.self.pearlTeleports++;
        s.targets.clear();
        int n = 0;
        do {
            s.tick++;
            tick(s);
            n++;
        } while (low.holding());
        assertEquals(restock.holdTicks() + 2, n);
        assertEquals(1, low.successes());
    }

    /** 珍珠出手后迟迟没传送（被挡、掉出世界）：失败，记失败记忆 */
    @Test
    void lostPearlFails() {
        AtomFailMemory fails = new AtomFailMemory();
        Snapshot s = supplyDue();
        slot.tick(mount, SoldierPearlEscapeTest.ctx(s, 1, rng, fails), out::add);
        WindPearlEscape w = low.inner();
        for (int i = 0; i < 30 && !low.holding(); i++) {
            s.self.yaw = (float) w.plannedYaw();
            s.self.pitch = (float) w.plannedPitch();
            s.tick++;
            slot.tick(mount, SoldierPearlEscapeTest.ctx(s, 1, rng, fails), out::add);
            s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        }
        assertTrue(low.holding());
        for (int i = 0; i <= SoldierPearlEscape.PEARL_FLIGHT_LIMIT + 1 && low.holding(); i++) {
            s.tick++;
            slot.tick(mount, SoldierPearlEscapeTest.ctx(s, 1, rng, fails), out::add);
        }
        assertFalse(low.holding());
        assertEquals(1, low.failures());
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.LEGS, low.key()));
    }

    /** ② 只有 wantedItemNearby（本次扫描没有缺的东西 / 没有盒）、或近处没有敌人：绝不为补给扔珍珠 */
    @Test
    void noRealShortageNeverPearls() {
        Snapshot s = supplyDue();
        s.restock.sources = List.of();
        assertFalse(restock.gapWorth(ctx(s)), "loot on the ground is not a shortage");
        assertFalse(wrapper().feasible(ctx(s), Need.SUPPLY));
        tick(s);
        assertEquals(0, low.starts());
        assertFalse(restock.clearing(s.tick + 1));
        Snapshot far = supplyDue();
        far.targets.clear();
        far.targets.add(SoldierPearlEscapeTest.enemy(1, new Vec3(12, 64, 0)));
        assertFalse(wrapper().feasible(ctx(far), Need.SUPPLY), "nobody inside the supply safe range: restock opens the box itself");
        Snapshot noPerm = supplyDue();
        noPerm.restock.allowed = false;
        assertFalse(wrapper().feasible(ctx(noPerm), Need.SUPPLY), "no placing permission: pearling away cannot end in a restock");
        Snapshot cd = supplyDue();
        cd.self.itemCooldowns.put(ItemIds.PEARL, 1);
        assertFalse(wrapper().feasible(ctx(cd), Need.SUPPLY), "pearl on cooldown");
    }

    /** ③ 落地后剩不到 SUPPLY_HP_RESERVE 血：不为补给扔（不拿残血换距离） */
    @Test
    void cannotAffordTheLandingDamage() {
        Snapshot s = supplyDue();
        s.mace.protection = 0;
        s.self.hp = 8;
        assertFalse(wrapper().feasible(ctx(s), Need.SUPPLY), "8 - 5 landing damage < reserve 4");
        tick(s);
        assertEquals(0, low.starts());
        s.self.hp = 9;
        assertTrue(wrapper().feasible(ctx(s), Need.SUPPLY), "9 - 5 = 4: affordable");
    }

    /** ④ 避险 / 回血：接上补给盒前后，各局面下的可行性、兜底层、开始行为都一样 */
    @Test
    void avoidAndHealAreUnchanged() {
        SoldierPearlEscape plain = SoldierPearlEscapeTest.esc();
        EscapeSlot plainSlot = new EscapeSlot(plain, () -> false).knock(new SprintKnockbackGap(null));
        Skill plainWrap = plainSlot.techniques().get(0);
        for (Need n : new Need[]{Need.AVOID, Need.HEAL}) {
            assertEquals(plainWrap.servesNeed(n), wrapper().servesNeed(n), n.name());
            assertEquals(plainWrap.fallback(n), wrapper().fallback(n), n.name());
            for (int k = 0; k < 4; k++) {
                Snapshot s = SoldierPearlEscapeTest.chosen();
                if (k == 1) s.inv.slots.remove(ItemIds.HEAL);
                if (k == 2) { s.self.hp = 20; s.escapeLow = false; }
                if (k == 3) s.self.itemCooldowns.put(ItemIds.PEARL, 1);
                s.need = n;
                assertEquals(plainWrap.feasible(ctx(s), n), wrapper().feasible(ctx(s), n), n + " case " + k);
                assertEquals(plain.feasible(ctx(s), n), low.feasible(ctx(s), n), n + " case " + k);
            }
        }
        Snapshot a = SoldierPearlEscapeTest.chosen();
        a.need = Need.AVOID;
        Snapshot b = SoldierPearlEscapeTest.chosen();
        b.need = Need.AVOID;
        plainSlot.tick(mount, SoldierPearlEscapeTest.ctx(a, 1, Rng.seeded(9), null), it -> {});
        slot.tick(mount, SoldierPearlEscapeTest.ctx(b, 1, Rng.seeded(9), null), it -> {});
        assertEquals(plain.starts(), low.starts());
        assertEquals(1, low.starts());
        assertEquals(plain.inner().usedWind(), low.inner().usedWind());
        assertFalse(low.supplyRun(), "an AVOID run is not a supply run");
        assertFalse(restock.clearing(b.tick + 1), "AVOID never reports supply clearing");
    }
}
