package io.github.noncontextual.playerecho.brain.skill.mobility;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.InvOp;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.Interruptibility;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** AC-DESC-2：门控、习惯顺序、珍珠血量门槛、下界不放水、鞘翅穿脱的输入序列（docs/DESCEND.md） */
class DescendTest {
    private final SkillDef def;

    DescendTest() throws Exception {
        def = ContentRegistry.load(ContentRegistry.classpath()).skill("descend");
    }

    private static final class Habits implements HabitView {
        final Map<String, Object> m = new HashMap<>();

        @Override
        public double num(String path, double fallback) {
            Object v = m.get(path);
            return v instanceof Number n ? n.doubleValue() : fallback;
        }

        @Override
        public String str(String path, String fallback) {
            Object v = m.get(path);
            return v instanceof String s ? s : fallback;
        }
    }

    private final Habits habits = new Habits();
    private final Snapshot s = new Snapshot();
    private final List<Intent> out = new ArrayList<>();

    private Descend descend() {
        return new Descend(t -> def.tier(String.valueOf(t)), null, null);
    }

    private SkillRun mount(Descend d) {
        return new SkillRun(d, Purpose.DESCEND, Band.ESCAPE, 0, 0, null);
    }

    private SkillContext ctx() {
        return new SkillContext(s, null, null, habits, Purpose.DESCEND, Rng.seeded(1));
    }

    /** 站在 20 格高的门里，出口在前方，什么物品都没有 */
    private void stuck() {
        s.self.pos = new Vec3(0.5, 20, 0.5);
        s.self.eye = new Vec3(0.5, 21.62, 0.5);
        s.self.onGround = true;
        s.self.hp = 20;
        var d = s.descend;
        d.wanted = d.probed = true;
        d.goal = new Vec3(10, 0, 0);
        d.protection = 28;
        d.inPortal = true;
        d.groundY = 0;
        d.hasExit = true;
        d.exit = new Vec3(0.5, 20, 1.5);
        d.exitLandY = 0;
        d.exitSolid = true;
        habits.m.put("descend.hesitate", 0.0);
    }

    private void giveAll() {
        s.inv.slots.put(ItemIds.PEARL, 5);
        s.inv.counts.put(ItemIds.PEARL, 16);
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        s.inv.slots.put(ItemIds.ELYTRA, 8);
        s.descend.elytraUsable = true;
    }

    @Test
    void nothingToUseMeansNoInput() {
        stuck();
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        for (int t = 0; t < 1000; t++) {
            s.tick = t;
            d.tick(m, c, out::add);
            assertFalse(d.active());
        }
        assertTrue(out.isEmpty());
    }

    /**
     * 11-21 起赶路下高处的做法按选路效用选（o11_decision_registry #44；作者 11-20 movement_fit_o11 §9-5：过地形手段统一进效用、不再按习惯顺序 / 先比档）：
     * 原「habitOrderPicksFirstUsable」作废。Descend 只把此刻做得了的做法交给宿主的 Chooser；descend.only 是场景测试限定做法的口子
     */
    @Test
    void chooserSeesExactlyTheUsableMethods() {
        stuck();
        giveAll();
        java.util.List<java.util.Set<Descend.Method>> seen = new java.util.ArrayList<>();
        Descend d = descend().chooser((usable, snap, habit, dmg) -> {
            seen.add(java.util.Set.copyOf(usable));
            return usable.contains(Descend.Method.WATER) ? Descend.Method.WATER : usable.iterator().next();
        });
        SkillContext c = ctx();
        assertEquals(Descend.Method.WATER, d.choose(c));
        assertEquals(java.util.Set.of(Descend.Method.PEARL, Descend.Method.WIND, Descend.Method.WATER, Descend.Method.ELYTRA), seen.getLast());
        s.inv.slots.remove(ItemIds.WATER_BUCKET);
        d.choose(c);
        assertFalse(seen.getLast().contains(Descend.Method.WATER));
        // 冷却中的风弹不可用
        s.self.itemCooldowns.put(ItemIds.WIND, 1);
        d.choose(c);
        assertFalse(seen.getLast().contains(Descend.Method.WIND));
        habits.m.put("descend.only", "elytra");
        assertEquals(Descend.Method.ELYTRA, d.choose(c));
        assertEquals(java.util.Set.of(Descend.Method.ELYTRA), seen.getLast());
        habits.m.put("descend.only", "none");
        assertNull(d.choose(c), "nothing allowed: the chooser is not asked");
    }

    @Test
    void pearlNeedsHealthAndNetherHasNoWater() {
        stuck();
        giveAll();
        Descend d = descend();
        SkillContext c = ctx();
        habits.m.put("descend.only", "pearl,water");
        d.chooser((usable, snap, habit, dmg) -> usable.contains(Descend.Method.PEARL) ? Descend.Method.PEARL : usable.isEmpty() ? null : usable.iterator().next());
        // 11-21：赶路珍珠只判扔了会不会死（RouteParams.pearlSurvives，作者 11-20）；原 pearl.minHpAfter = 2 的门作废，留血归选路风险项
        s.self.hp = 6.5f;
        s.descend.protection = 0;
        assertEquals(Descend.Method.PEARL, d.choose(c), "6.5 − 5 > 0");
        s.self.hp = 5f;
        assertEquals(Descend.Method.WATER, d.choose(c), "5 − 5 = 0: the throw would kill");
        s.descend.protection = 28;
        s.self.hp = 2.5f;
        assertEquals(Descend.Method.PEARL, d.choose(c), "2.5 − 1 > 0");
        s.self.hp = 8;
        assertEquals(Descend.Method.PEARL, d.choose(c), "8 − 1 ≥ 2");
        habits.m.put("descend.only", "water");
        s.descend.waterAllowed = false;
        assertNull(d.choose(c));
        s.descend.waterAllowed = true;
        s.descend.exitSolid = false;
        assertNull(d.choose(c), "落点不是整块面放不了水");
    }

    /**
     * 鞘翅在背包第 9 格：一个背包事务（S2-6：开 / 关由事务补全）点 9 → 点胸甲槽 → 点 9，然后走出去；穿上后不可打断。
     * 原断言是逐 tick 的 OPEN / PICKUP / CLOSE；first_principles_1104 S2-6 把节奏收进输入层，这里改断言事务内容（取哪格放哪格不变）
     */
    @Test
    void elytraFromInventorySequence() {
        stuck();
        s.descend.elytraSlot = 9;
        s.descend.elytraUsable = true;
        s.self.chestSlot = "minecraft:netherite_chestplate";
        habits.m.put("tier.armorSwap", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        List<InvOp> ops = new ArrayList<>();
        InvTxn pending = null;
        for (int t = 0; t < 80 && d.method() != null || t == 0; t++) {
            s.tick = t;
            // 上一 tick 交出的事务在这一 tick 的输入层 HEAD 一次做完（stepGap = 0）
            if (pending != null) {
                pending.finish(AtomResult.DONE);
                s.descend.wearingElytra = true;
                s.self.chestSlot = ItemIds.ELYTRA;
                pending = null;
            }
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) {
                if (it.get(Channel.HOTBAR) instanceof InvTxn txn && !txn.finished()) {
                    ops.addAll(txn.clicks());
                    pending = txn;
                }
            }
            if (s.descend.wearingElytra && !s.descend.screenOpen && t > 3) break;
        }
        assertEquals(List.of(InvOp.pickup(9), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(9)), ops);
        s.tick++;
        out.clear();
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.ELYTRA, d.method());
        assertEquals(Interruptibility.NEVER, d.interruptibility(m), "穿着鞘翅不能中止");
        boolean walking = out.stream().anyMatch(i -> i.get(Channel.MOVE_PLANAR) instanceof io.github.noncontextual.playerecho.brain.core.Drop dr && dr.forward() == 1);
        assertTrue(walking, "穿好后走向出口");
    }

    /** 鞘翅在快捷栏：选中鞘翅右键 */
    @Test
    void elytraFromHotbarIsRightClick() {
        stuck();
        s.inv.slots.put(ItemIds.ELYTRA, 4);
        s.descend.elytraUsable = true;
        s.self.chestSlot = "minecraft:netherite_chestplate";
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        boolean clicked = false;
        for (int t = 0; t < 20 && !clicked; t++) {
            s.tick = t;
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) {
                if (ItemIds.ELYTRA.equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK) clicked = true;
            }
        }
        assertTrue(clicked);
    }

    /** 落地风弹：走出去之前就拿着风弹，开始下落后按计划的 tick 右键一次 */
    @Test
    void windChargeThrownOnceDuringFall() {
        stuck();
        s.inv.slots.put(ItemIds.WIND, 6);
        habits.m.put("tier.windThrow", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        int clicks = 0;
        double h = 20, vy = 0;
        for (int t = 0; t < 120; t++) {
            s.tick = t;
            if (t > 3) {
                // 走出去后开始自由下落
                s.self.onGround = false;
                h += vy;
                vy = (vy - 0.08) * 0.98;
                if (h <= 0) {
                    h = 0;
                    s.self.onGround = true;
                }
            }
            s.self.pos = new Vec3(0.5, h, 1.5);
            s.self.eye = new Vec3(0.5, h + 1.62, 1.5);
            s.self.vel = new Vec3(0, vy, 0);
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) if (ItemIds.WIND.equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK) clicks++;
            if (s.self.onGround && t > 5) break;
        }
        assertEquals(1, clicks);
    }

    /** 审计 #1：背包事务被仲裁拒了就原样重交（S2-6：整个事务没交到输入层，不会半途跳步） */
    @Test
    void deniedInventoryClickIsRetried() {
        stuck();
        s.descend.elytraSlot = 9;
        s.descend.elytraUsable = true;
        s.self.chestSlot = "minecraft:netherite_chestplate";
        habits.m.put("tier.armorSwap", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        List<InvTxn> granted = new ArrayList<>();
        InvTxn denied = null, pending = null;
        for (int t = 0; t < 80; t++) {
            s.tick = t;
            if (pending != null) {
                pending.finish(AtomResult.DONE);
                s.descend.wearingElytra = true;
                pending = null;
            }
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) {
                if (!(it.get(Channel.HOTBAR) instanceof InvTxn txn) || txn.finished()) continue;
                // 第一次交出的事务被更高优先级抢了：不执行、回调 denied
                if (denied == null) {
                    denied = txn;
                    d.denied(m, it);
                    continue;
                }
                granted.add(txn);
                pending = txn;
            }
            if (s.descend.wearingElytra && !s.descend.screenOpen && t > 3) break;
        }
        assertEquals(1, granted.size());
        assertSame(denied, granted.getFirst(), "the same transaction is resubmitted after denial");
        assertEquals(List.of(InvOp.pickup(9), InvOp.pickup(InvOp.CHEST_SLOT), InvOp.pickup(9)), granted.getFirst().clicks());
    }

    /** 审计 #4：宿主跳过了计划那一 tick 的决策，下一次决策照样按出去 */
    @Test
    void skippedPlannedTickStillClicks() {
        stuck();
        s.inv.slots.put(ItemIds.WIND, 6);
        habits.m.put("tier.windThrow", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        int clicks = 0;
        double h = 20, vy = 0;
        for (int t = 0; t < 120; t++) {
            if (t > 3) {
                s.self.onGround = false;
                h += vy;
                vy = (vy - 0.08) * 0.98;
                if (h <= 0) {
                    h = 0;
                    s.self.onGround = true;
                }
            }
            s.tick = t;
            s.self.pos = new Vec3(0.5, h, 1.5);
            s.self.eye = new Vec3(0.5, h + 1.62, 1.5);
            s.self.vel = new Vec3(0, vy, 0);
            // 下落开始后每 4 tick 才决策一次（LOD 降频那样）
            if (t > 6 && t % 4 != 0) continue;
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) if (ItemIds.WIND.equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK) clicks++;
            if (s.self.onGround && t > 5) break;
        }
        assertEquals(1, clicks);
    }

    /** 审计 #5：穿上鞘翅后走不出去（出口被挡、超时）也要先把胸甲换回再结束 */
    @Test
    void failureAfterEquipSwapsBack() {
        stuck();
        s.inv.slots.put(ItemIds.ELYTRA, 4);
        s.descend.elytraUsable = true;
        s.self.chestSlot = "minecraft:netherite_chestplate";
        habits.m.put("tier.armorSwap", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        boolean swappedBack = false;
        for (int t = 0; t < 600; t++) {
            s.tick = t;
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) {
                if (it.get(Channel.MOUSE_R) != Button.CLICK) continue;
                if (ItemIds.ELYTRA.equals(it.get(Channel.HOTBAR))) {
                    s.descend.wearingElytra = true;
                    s.self.chestSlot = ItemIds.ELYTRA;
                    s.inv.slots.remove(ItemIds.ELYTRA);
                    s.inv.slots.put("minecraft:netherite_chestplate", 4);
                } else if ("minecraft:netherite_chestplate".equals(it.get(Channel.HOTBAR)) && s.descend.wearingElytra) {
                    s.descend.wearingElytra = false;
                    s.self.chestSlot = "minecraft:netherite_chestplate";
                    swappedBack = true;
                }
            }
            // 一直站在原地（出口走不过去）
            if (d.method() == null && t > 10) break;
        }
        assertTrue(swappedBack, "超时失败后换回胸甲");
        assertFalse(s.descend.wearingElytra);
        assertNull(d.method(), "换回后结束");
    }

    private static final io.github.noncontextual.playerecho.brain.core.FallModel.Cushion
            HAY = new io.github.noncontextual.playerecho.brain.core.FallModel.Cushion(io.github.noncontextual.playerecho.brain.core.FallModel.Landing.HAY, false, false),
            WEB = new io.github.noncontextual.playerecho.brain.core.FallModel.Cushion(io.github.noncontextual.playerecho.brain.core.FallModel.Landing.NONE, true, false);

    /** 没见过的物品只要宿主说它接得住人就会用：选它、拿它、出手 */
    @Test
    void anUnknownItemThatBreaksAFallIsUsedByItsProperties() {
        falling(12);
        s.inv.slots.clear();
        s.inv.slots.put("othermod:foam", 4);
        s.descend.cushions.put("othermod:foam", new io.github.noncontextual.playerecho.brain.core.FallModel.Cushion(io.github.noncontextual.playerecho.brain.core.FallModel.Landing.NONE, false, false));
        habits.m.put("tier.place", 3.0);
        Descend d = descend();
        d.tick(mount(d), ctx(), out::add);
        assertEquals("othermod:foam", d.rescueMove.best.get(d.method()));
        assertTrue(out.stream().anyMatch(it -> "othermod:foam".equals(it.get(Channel.HOTBAR))));
    }

    /** 炸起来的人原版只从爆点往下算摔落：落回爆点那么高不疼，掉到更低的地方只摔低的那一截 */
    @Test
    void aBlastOnlyCountsTheFallBelowWhereItHit() {
        var d = new io.github.noncontextual.playerecho.brain.core.DescendView();
        d.groundY = 60;
        assertEquals(12, io.github.noncontextual.playerecho.brain.core.FallRescue.distance(d, 4, 8), 1e-9);
        d.blastY = 60;
        assertEquals(0, io.github.noncontextual.playerecho.brain.core.FallRescue.distance(d, 4, 8), 1e-9);
        d.blastY = 65;
        assertEquals(5, io.github.noncontextual.playerecho.brain.core.FallRescue.distance(d, 4, 8), 1e-9);
    }

    /** 被推下 20 格高的柱子：空中、向下 0.5、离地 18 格、预测摔伤 dmg */
    private void falling(double dmg) {
        s.self.pos = new Vec3(0.5, 18, 0.5);
        s.self.eye = new Vec3(0.5, 19.62, 0.5);
        s.self.vel = new Vec3(0.3, -0.5, 0);
        s.self.onGround = false;
        s.self.hp = 20;
        var d = s.descend;
        d.wanted = false;
        d.probed = true;
        d.falling = true;
        d.fallDamage = dmg;
        d.groundY = 0;
        d.protection = 0;
        d.waterAllowed = true;
        d.cushions.clear();
        d.cushions.put(ItemIds.WATER_BUCKET, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.WATER);
        d.cushions.put(ItemIds.WIND, io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.BLAST);
        // 探针解出了一发转得过去、比身体早落地的珍珠（design/fall_rescue.md §2）
        d.voidPearl = true;
    }

    /** 摔不疼什么都不做；只摔一点点时，收得回来的水桶照用，用掉就没的最后一颗风弹留着 */
    @Test
    void aSmallHurtIsWorthWaterButNotTheLastWindCharge() {
        falling(0);
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        Descend none = descend();
        none.tick(mount(none), ctx(), out::add);
        assertNull(none.method(), "nothing to save");
        falling(1);
        Descend water = descend();
        water.tick(mount(water), ctx(), out::add);
        assertEquals(Descend.Method.WATER, water.method());
        falling(1);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 1);
        habits.m.put("tier.windThrow", 3.0);
        Descend wind = descend();
        wind.tick(mount(wind), ctx(), out::add);
        assertNull(wind.method(), "the last wind charge is worth more than 1 HP");
    }

    @Test
    void aChosenRescueIsKeptForTheWholeFall() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        habits.m.put("fallRescue.w.water", 0.25);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.WATER, d.method());
        assertTrue(d.rescuing());
    }

    @Test
    void ordinaryMaceFallChoosesWaterButAnActiveAirMacroKeepsTheBody() {
        falling(8);
        s.mace.carries = true;
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        habits.m.put("fallRescue.w.water", 1.0);
        boolean[] airMacro = {true};
        Descend d = descend().rescues(() -> !airMacro[0]);
        SkillRun run = mount(d);
        SkillContext c = ctx();
        assertTrue(Descend.rescueNeeded(s));

        d.tick(run, c, out::add);
        assertNull(d.method());
        assertFalse(d.rescuing());

        airMacro[0] = false;
        s.tick++;
        assertEquals(Descend.Method.WATER, d.rescueMove.rescueChoice(c));
        d.tick(run, c, out::add);
        assertTrue(d.rescuing());
        assertEquals(Descend.Method.WATER, d.method());
    }

    /** R1126 A3：情境层 carrierSolvable 与执行方 rescueUsable 读同一份窗口，同一输入结论一致 */
    @Test
    void situationAndDescendAgreeOnRescue() {
        falling(8);
        Descend d = descend();
        SkillContext c = ctx();
        java.util.List<Runnable> steps = java.util.List.of(
                () -> {},
                () -> {s.descend.softNear = new Vec3(3.5, 1, 0.5);s.descend.soft = io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.WATER;},
                () -> s.descend.softNear = null,
                () -> s.inv.slots.put(ItemIds.WATER_BUCKET, 7),
                () -> s.descend.cushions.remove(ItemIds.WATER_BUCKET),
                () -> {s.inv.slots.put("minecraft:hay_block", 3);s.descend.cushions.put("minecraft:hay_block", HAY);},
                () -> s.descend.groundWater = true,
                () -> s.inv.slots.clear(),
                () -> s.inv.slots.put(ItemIds.WIND, 6),
                () -> s.self.itemCooldowns.put(ItemIds.WIND, 10),
                () -> s.inv.slots.put(ItemIds.ELYTRA, 8),
                () -> s.descend.elytraUsable = true,
                () -> s.self.pos = new Vec3(0.5, 6, 0.5),
                () -> s.descend.elytraUsable = false,
                () -> s.inv.slots.put(ItemIds.PEARL, 5),
                () -> s.self.pos = new Vec3(0.5, 18, 0.5),
                () -> s.descend.voidPearl = false,
                () -> s.descend.voidPearl = true,
                () -> s.self.hp = 5,
                () -> s.self.hp = 9,
                () -> s.self.itemCooldowns.put(ItemIds.PEARL, 20));
        int i = 0;
        for (Runnable r : steps) {
            r.run();
            boolean any = false;
            for (Descend.Method m : Descend.RESCUE) any |= d.rescueMove.rescueUsable(m, c);
            assertEquals(any, io.github.noncontextual.playerecho.brain.core.Situations.carrierSolvable(s), "step " + i);
            i++;
        }
    }

    /** AC-FALL-7：各做法的可用条件；planned 下高处从不选 steer / block */
    @Test
    void rescueUsability() {
        falling(8);
        Descend d = descend();
        SkillContext c = ctx();
        for (Descend.Method m : Descend.RESCUE) assertFalse(d.rescueMove.rescueUsable(m, c), m + " with nothing");
        assertNull(d.rescueMove.rescueChoice(c));
        s.descend.softNear = new Vec3(3.5, 1, 0.5);
        s.descend.soft = io.github.noncontextual.playerecho.brain.core.FallModel.Cushion.WATER;
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.STEER, c));
        s.descend.softNear = null;
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.WATER, c));
        s.descend.cushions.remove(ItemIds.WATER_BUCKET);
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.WATER, c), "nether: the probe lists no water");
        s.inv.slots.put("minecraft:hay_block", 3);
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.BLOCK, c), "the probe found no place for it");
        s.descend.cushions.put("minecraft:hay_block", HAY);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.BLOCK, c));
        s.inv.slots.put(ItemIds.WIND, 6);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.WIND, c));
        s.inv.slots.put(ItemIds.ELYTRA, 8);
        s.descend.elytraUsable = true;
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.ELYTRA, c));
        s.self.pos = new Vec3(0.5, 6, 0.5);
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.ELYTRA, c), "too low to open");
        s.self.pos = new Vec3(0.5, 18, 0.5);
        s.inv.slots.put(ItemIds.PEARL, 5);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.PEARL, c));
        s.descend.voidPearl = false;
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.PEARL, c), "no solved throw that lands before the body");
        s.descend.voidPearl = true;
        // 虚空救命只要扔完还活着（作者 11-20）
        s.self.hp = 9;
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.PEARL, c), "9 − 5 > 0");
        s.self.hp = 5;
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.PEARL, c), "5 − 5 = 0: the pearl would kill");
        // 下高处（站着、寻路器想下去）从不选失足专用的两种
        stuck();
        assertFalse(d.rescueMove.usable(Descend.Method.STEER, c));
        assertFalse(d.rescueMove.usable(Descend.Method.BLOCK, c));
        // 只剩一种可用的做法时总是选它
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WIND, 6);
        habits.m.put("fallRescue.w.wind", 0.12);
        assertEquals(Descend.Method.WIND, d.rescueMove.rescueChoice(c));
        // 习惯权重 0 不否决唯一能用的救命做法（只在平手时不选它）；要整个关掉用 fallRescue.disabled
        habits.m.put("fallRescue.unit.wind", 0.0);
        assertEquals(Descend.Method.WIND, d.rescueMove.rescueChoice(c));
        habits.m.put("fallRescue.disabled", "wind");
        assertNull(d.rescueMove.rescueChoice(c));
        habits.m.remove("fallRescue.disabled");
    }


    /**
     * design/fall_rescue.md §5：效用近似平手的做法之间按偏好抽（差 ≤ 4.89 个标准误）。风弹带满一组（边际价 < 1 生命点）、档 3 出手时机无误差：
     * 水桶、风弹都恒成，差的只是风弹那一件。熟练度只改把握，不改权重
     */
    @Test
    void nearTieRescuePicksByPreferenceAndSkillOnlyMovesTheOdds() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 64);
        habits.m.put("fallRescue.w.water", 0.25);
        habits.m.put("fallRescue.w.wind", 0.75);
        habits.m.put("tier.place", 3.0);
        habits.m.put("tier.windThrow", 3.0);
        Descend d = descend();
        SkillContext c = ctx();
        int n = 20_000, water = 0;
        for (int i = 0; i < n; i++) if (d.rescueMove.rescueChoice(c) == Descend.Method.WATER) water++;
        System.out.printf(java.util.Locale.ROOT, "AC-PARAM-6⑪ fallRescue water: %.4f vs 0.25, n %d, z %.2f%n", water / (double) n, n, (water / (double) n - 0.25) / Math.sqrt(0.25 * 0.75 / n));
        assertEquals(0.25, water / (double) n, 4.89 * Math.sqrt(0.25 * 0.75 / n));
        double sure = d.rescueMove.rescueU[3];
        habits.m.put("tier.windThrow", 1.0);
        d.rescueMove.rescueChoice(c);
        assertTrue(d.rescueMove.rescueU[3] < sure, "低档的风弹输在把握上：" + d.rescueMove.rescueU[3] + " vs " + sure);
        habits.m.put("tier.windThrow", 3.0);
        // 只会不熟的水桶、不太喜欢风弹（偏好 0）：偏好是使用代价，把握差出它加平手带以上时照用风弹
        habits.m.put("fallRescue.unit.wind", 0.0);
        habits.m.put("tier.place", 0.0);
        s.descend.fallDamage = 18;
        d.rescueMove.rescueChoice(c);
        if (d.rescueMove.rescueU[3] - d.rescueMove.rescueU[1] > 2.5)
            for (int i = 0; i < 2000; i++) assertEquals(Descend.Method.WIND, d.rescueMove.rescueChoice(c), java.util.Arrays.toString(d.rescueMove.rescueU));
        else fail("fixture: " + java.util.Arrays.toString(d.rescueMove.rescueU));
    }

    /** 效用差得多的不进抽签：只有一颗风弹（用掉的边际价 > 1 生命点）时，权重再偏风弹也选水桶 */
    @Test
    void costlyRescueLosesOutsideTheBand() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 1);
        habits.m.put("fallRescue.w.water", 0.01);
        habits.m.put("fallRescue.w.wind", 1.0);
        habits.m.put("tier.place", 3.0);
        habits.m.put("tier.windThrow", 3.0);
        Descend d = descend();
        SkillContext c = ctx();
        for (int i = 0; i < 2000; i++) assertEquals(Descend.Method.WATER, d.rescueMove.rescueChoice(c));
    }

    /** 选定的风弹还没扔出去就没了（被打掉 / 冷却）：这次算没成，下一 tick 按此刻能用的换成水桶，不干等着摔 */
    @Test
    void staleRescueSwitchesMidFall() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 64);
        habits.m.put("fallRescue.w.water", 1e-6);
        habits.m.put("fallRescue.w.wind", 1.0);
        habits.m.put("tier.place", 3.0);
        habits.m.put("tier.windThrow", 3.0);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        s.tick = 0;
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.WIND, d.method());
        s.self.itemCooldowns.put(ItemIds.WIND, 10);
        s.tick = 1;
        d.tick(m, c, out::add);
        assertNull(d.method(), "wind no longer usable before the throw: gives it up");
        s.tick = 2;
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.WATER, d.method(), "reselects what still works");
    }

    /**
     * 鞘翅救不救得成按本兵的真实耗时，成 = 落地前拉平到 vy &gt; −0.5（原版滑翔摔落清零的线）：
     * 已穿、离地 8 格、vy −1.6：最快的兵拉不平，不进比较；已穿、离地 12 格、vy −0.5：档 0（离地后等 6–10 tick 才按空格）只有部分机会，档 3 恒成；
     * 鞘翅在背包、离地 20 格、vy −1、档 3（取物 1 tick、等 1 tick）恒成
     */
    @Test
    void elytraOddsFollowTheBotsOwnTiming() {
        falling(8);
        s.inv.slots.clear();
        s.descend.elytraUsable = true;
        s.descend.wearingElytra = true;
        s.self.pos = new Vec3(0.5, 8, 0.5);
        s.self.vel = new Vec3(0, -1.6, 0);
        habits.m.put("tier.glide", 0.0);
        Descend d = descend();
        SkillContext c = ctx();
        assertFalse(d.rescueMove.rescueUsable(Descend.Method.ELYTRA, c), "even the fastest bot cannot level off in 8 blocks at −1.6");
        s.self.pos = new Vec3(0.5, 12, 0.5);
        s.self.vel = new Vec3(0, -0.5, 0);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.ELYTRA, c));
        double u0 = d.rescueMove.rescueValue(Descend.Method.ELYTRA, c);
        habits.m.put("tier.glide", 3.0);
        double u3 = d.rescueMove.rescueValue(Descend.Method.ELYTRA, c);
        d.rescueMove.rescueChoice(c);
        assertTrue(u0 < u3 - 1 && u0 >= d.rescueMove.drop, "tier 0 opens 6–10 ticks after leaving: " + u0 + " vs " + u3);
        assertTrue(u3 > -1, "a level landing costs almost nothing: " + u3);
        s.descend.wearingElytra = false;
        s.descend.elytraSlot = 20;
        s.self.pos = new Vec3(0.5, 20, 0.5);
        s.self.vel = new Vec3(0, -1, 0);
        assertTrue(d.rescueMove.rescueUsable(Descend.Method.ELYTRA, c), "fetch + open + level off fit in 20 blocks");
        assertTrue(d.rescueMove.rescueValue(Descend.Method.ELYTRA, c) > -1);
    }

    /**
     * 每种减伤方块单独算效用，剩下的伤与 FallModel.damage 同一条公式（12-16 审计的例子）：5 血、无保护、已摔 2 格、离地 34 格、vy −0.6，快捷栏只有干草块和蜘蛛网、档 3——
     * 干草块落地还要掉 6 血（致死），蜘蛛网 0，放蜘蛛网
     */
    @Test
    void eachClutchBlockIsItsOwnCandidate() {
        falling(30);
        s.inv.slots.clear();
        s.inv.slots.put("minecraft:hay_block", 3);
        s.inv.slots.put(ItemIds.COBWEB, 4);
        s.descend.cushions.put("minecraft:hay_block", HAY);
        s.descend.cushions.put(ItemIds.COBWEB, WEB);
        s.self.hp = 5;
        s.self.pos = new Vec3(0.5, 34, 0.5);
        s.self.vel = new Vec3(0, -0.6, 0);
        s.descend.fallModel = io.github.noncontextual.playerecho.brain.core.FallModel.BARE;
        s.descend.fallDistance = 36;
        s.descend.fallDamage = s.descend.fallModel.damage(36);
        habits.m.put("tier.place", 3.0);
        assertEquals(6, io.github.noncontextual.playerecho.brain.core.FallRescue.damage(s.descend, HAY), 1e-9);
        assertEquals(0, io.github.noncontextual.playerecho.brain.core.FallRescue.damage(s.descend, WEB), 1e-9);
        Descend d = descend();
        SkillContext c = ctx();
        assertEquals(Descend.Method.BLOCK, d.rescueMove.rescueChoice(c));
        assertEquals(ItemIds.COBWEB, d.rescueMove.best.get(Descend.Method.BLOCK));
        // 选了干草块（只有它）、出手前用完了：这次算没成，下一 tick 按此刻能用的重选（不点空的那一格）
        s.inv.slots.remove(ItemIds.COBWEB);
        SkillRun m = mount(d);
        s.tick = 0;
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.BLOCK, d.method());
        s.inv.slots.put(ItemIds.COBWEB, 4);
        s.inv.slots.remove("minecraft:hay_block");
        s.tick = 1;
        d.tick(m, c, out::add);
        assertNull(d.method(), "the chosen block is gone before placing: gives it up");
        s.tick = 2;
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.BLOCK, d.method());
        assertEquals(ItemIds.COBWEB, d.rescueMove.best.get(Descend.Method.BLOCK));
    }

    /**
     * 同一种做法一次次在出手前用不上（风弹冷却来了又走）：这次下落里风弹最多失败 RESCUE_RESELECT_MAX 次，之后不再选它，
     * 还没试过的水桶照选（上限按做法计，不是整次下落停止自救）
     */
    @Test
    void rescueReselectsAreCappedPerMethod() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 64);
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        habits.m.put("tier.windThrow", 3.0);
        habits.m.put("tier.place", 3.0);
        habits.m.put("fallRescue.w.wind", 1.0);
        habits.m.put("fallRescue.w.water", 1e-9);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        int winds = 0;
        Descend.Method last = null;
        for (int t = 0; t < 40 && last != Descend.Method.WATER; t += 2) {
            s.self.itemCooldowns.remove(ItemIds.WIND);
            s.tick = t;
            d.tick(m, c, out::add);
            last = d.method();
            if (last == Descend.Method.WIND) winds++;
            s.self.itemCooldowns.put(ItemIds.WIND, 10);
            s.tick = t + 1;
            d.tick(m, c, out::add);
        }
        assertEquals(RescueMove.RESCUE_RESELECT_MAX, winds);
        assertEquals(Descend.Method.WATER, last, "the untried water bucket is still picked");
    }

    /**
     * design/fall_rescue.md §5 让位：鞘翅 / 风弹照样进效用比较；选中风弹且宿主挂了空中恢复（它有风弹）时不自己扔，等空中恢复接手（airCall = WIND）；
     * 它做不了（airAnswer false）这次下落不再选风弹，按此刻重选；它一直不接，过 AIR_HANDOFF tick 自己扔
     */
    @Test
    void windChosenByUtilityIsHandedToAirRecovery() {
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.WIND, 6);
        s.inv.counts.put(ItemIds.WIND, 64);
        s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
        s.mace.wind = 6;
        habits.m.put("tier.windThrow", 3.0);
        habits.m.put("tier.place", 3.0);
        habits.m.put("fallRescue.w.wind", 1.0);
        habits.m.put("fallRescue.w.water", 1e-9);
        Descend d = descend().rescueYieldsToAirRecovery(q -> true);
        SkillRun m = mount(d);
        SkillContext c = ctx();
        assertEquals(io.github.noncontextual.playerecho.brain.skill.flight.Recovery.Method.NONE, d.rescueMove.airCall(s), "deciding: air recovery waits");
        s.tick = 0;
        d.tick(m, c, out::add);
        assertNull(d.method());
        assertEquals(io.github.noncontextual.playerecho.brain.skill.flight.Recovery.Method.WIND, d.rescueMove.airCall(s));
        d.rescueMove.airAnswer(s, false);
        s.tick = 1;
        d.tick(m, c, out::add);
        assertEquals(Descend.Method.WATER, d.method(), "air recovery could not: reselect without wind");
        // 一直不接：自己扔
        falling(8);
        Descend d2 = descend().rescueYieldsToAirRecovery(q -> true);
        SkillRun m2 = mount(d2);
        for (int t = 10; t <= 10 + RescueMove.AIR_HANDOFF; t++) {
            s.tick = t;
            d2.tick(m2, c, out::add);
            assertNull(d2.method());
        }
        s.tick = 11 + RescueMove.AIR_HANDOFF;
        d2.tick(m2, c, out::add);
        assertEquals(Descend.Method.WIND, d2.method());
    }

    /** 偏好 0 的最多付使用代价 1.5：好出它加平手带以上照选；代价扣完不比不动强的不做 */
    @Test
    void dislikeIsACostNotAVeto() {
        boolean[] ok = {true, true};
        double[] pref = {0, 1}, ref = {1, 1};
        for (int i = 0; i < 50; i++) {
            assertEquals(0, RescueUtility.choose(new double[]{-2, -4.6}, ok, pref, ref, -20, Rng.seeded(i)));
            assertEquals(1, RescueUtility.choose(new double[]{-2, -4.4}, ok, pref, ref, -20, Rng.seeded(i)));
            assertEquals(-1, RescueUtility.choose(new double[]{-2, Double.NaN}, new boolean[]{true, false}, pref, ref, -3, Rng.seeded(i)));
        }
    }

    /** 失足珍珠跟着探针的解走 n tick（档 3：此刻视角扔得上 = now）；返回扔出的次数 */
    private int pearlTicks(Descend d, SkillRun m, SkillContext c, int from, int n, boolean solved, boolean now) {
        int clicks = 0;
        for (int t = from; t < from + n; t++) {
            s.tick = t;
            s.descend.voidPearl = solved;
            s.descend.voidPearlNow = now;
            out.clear();
            d.tick(m, c, out::add);
            for (Intent it : out) if (ItemIds.PEARL.equals(it.get(Channel.HOTBAR)) && it.get(Channel.MOUSE_R) == Button.CLICK) clicks++;
        }
        return clicks;
    }

    /**
     * design/fall_rescue.md §4（评审 11-15 第 2 条）：一次下落里珍珠解丢了 20 tick 判失败，落地后下一次下落的珍珠自救从头记——
     * 原来"解丢了几 tick"只在虚空那条清，档 3 下一次失足选了珍珠、第 0 tick 还没转过去（此刻视角扔不上）就判失败，整次下落只剩图腾
     */
    @Test
    void nextFallStartsItsOwnPearlBookkeeping() {
        habits.m.put("fallRescue.w.pearl", 0.3);
        habits.m.put("tier.pearlThrow", 3.0);
        falling(16);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.PEARL, 5);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        // 第一次下落：选了珍珠，此刻视角一直扔不上（回去的窗口在转头时关了）
        pearlTicks(d, m, c, 0, 30, true, false);
        // 落地
        s.tick = 30;
        s.self.onGround = true;
        s.descend.falling = false;
        d.tick(m, c, out::add);
        s.tick = 31;
        d.tick(m, c, out::add);
        assertNull(d.method());
        // 第二次下落：选了珍珠，转头的前几 tick 此刻视角还扔不上，不能判"解丢了"
        falling(16);
        pearlTicks(d, m, c, 40, 6, true, false);
        assertEquals(Descend.Method.PEARL, d.method(), "a fresh fall must not inherit the last fall's lost-solution count");
        assertEquals(1, pearlTicks(d, m, c, 46, 1, true, true), "turned onto the solution: throws");
    }

    /**
     * design/fall_rescue.md §4（评审 11-15 第 3 条）：回去的解在转头时没了、20 tick 后判失败，往下的解晚些才出来——珍珠这种做法不划掉，
     * 解出来的那一 tick 重新选上；一次下落只反应一次，重选的那一 tick 转到位就扔
     */
    @Test
    void lostPearlSolutionComesBackLater() {
        habits.m.put("fallRescue.w.pearl", 0.3);
        habits.m.put("tier.pearlThrow", 3.0);
        falling(16);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.PEARL, 5);
        Descend d = descend();
        SkillRun m = mount(d);
        SkillContext c = ctx();
        pearlTicks(d, m, c, 0, 2, true, false);
        assertEquals(Descend.Method.PEARL, d.method());
        // 解没了 25 tick：第 20 tick 判失败，没有解时珍珠用不上，什么都不选
        assertEquals(0, pearlTicks(d, m, c, 2, 25, false, false));
        assertNull(d.method(), "no solution: pearl not usable");
        // 往下的解出来了：重新选上珍珠，此刻视角扔得上就扔
        assertEquals(1, pearlTicks(d, m, c, 27, 1, true, true), "the later down solution is still used");
        assertEquals(Descend.Method.PEARL, d.method());
    }

    /** AC-PARAM-7⑥（I13，10-31 审计 #5，AC-FALL-7 改写稿）：一次下落里空集不消耗决策机会，可用集合一变就重选；选出非空结果后不再重选 */
    @Test
    void aHopelessPearlIsKeptUnlessTheFallKills() {
        habits.m.put("tier.pearlThrow", 0.0);
        falling(8);
        s.inv.slots.clear();
        s.inv.slots.put(ItemIds.PEARL, 5);
        Descend d = descend();
        assertTrue(d.rescueMove.pearlOdds(ctx()) < 0.2);
        assertNull(d.rescueMove.rescueChoice(ctx()), "the last pearl is worth more than a small chance to save 3 HP");
        falling(30);
        assertEquals(Descend.Method.PEARL, d.rescueMove.rescueChoice(ctx()), "nothing is worth keeping when the fall kills");
    }

    @Test
    void rescueReselectAfterEmpty() {
        habits.m.put("tier.pearlThrow", 3.0);
        habits.m.put("fallRescue.w.pearl", 0.3);
        habits.m.put("fallRescue.w.water", 0.3);
        for (int i = 0; i < 1000; i++) {
            // 场景一：唯一手段珍珠在冷却，空中冷却结束的那一 tick 选中珍珠
            falling(16);
            s.inv.slots.clear();
            s.inv.slots.put(ItemIds.PEARL, 5);
            s.self.itemCooldowns.put(ItemIds.PEARL, 1);
            Descend d = descend();
            SkillRun m = mount(d);
            SkillContext c = ctx();
            s.tick = 2 * i;
            d.tick(m, c, out::add);
            assertNull(d.method(), "冷却中：空集");
            s.self.itemCooldowns.remove(ItemIds.PEARL);
            s.tick = 2 * i + 1;
            d.tick(m, c, out::add);
            assertEquals(Descend.Method.PEARL, d.method(), "冷却结束：重选");
            // 场景二：什么都没有，下落途中拿到水桶
            falling(16);
            s.inv.slots.clear();
            s.self.itemCooldowns.clear();
            Descend d2 = descend();
            SkillRun m2 = mount(d2);
            d2.tick(m2, c, out::add);
            assertNull(d2.method());
            s.inv.slots.put(ItemIds.WATER_BUCKET, 7);
            d2.tick(m2, c, out::add);
            assertEquals(Descend.Method.WATER, d2.method(), "拿到物品：重选");
            out.clear();
        }
    }
    private Descend pendingGlideSource(boolean[] pending) {
        stuck();s.descend.wearingElytra=s.descend.elytraUsable=true;s.self.chestSlot=ItemIds.ELYTRA;
        habits.m.put("tier.glide",3.0);
        var d=new Descend(t->def.tier(String.valueOf(t)),null,new Descend.DiveHook(){
            public boolean dive(Snapshot snapshot){return false;}
            public boolean pending(Snapshot snapshot){return pending[0];}
        });
        var mount=mount(d);var c=ctx();s.tick=0;d.tick(mount,c,out::add);
        assertEquals(Descend.Method.ELYTRA,d.method());
        s.tick=1;s.self.onGround=false;s.self.gliding=true;
        s.self.pos=new Vec3(.5,18,1.5);s.self.eye=new Vec3(.5,18.4,1.5);s.self.vel=new Vec3(.3,-.2,0);
        out.clear();d.tick(mount,c,out::add);assertTrue(d.diveYieldReady());return d;
    }
    @Test void pendingReceiverPoseDoesNotReportAPlannedGlideAsFinished() {
        var pending=new boolean[]{true};var d=pendingGlideSource(pending);
        assertTrue(d.active(),"the source remains a body owner before native receiver confirmation");
        assertTrue(out.stream().anyMatch(it->it.has(Channel.LOOK)&&it.band()==Band.MAIN&&it.subPriority()<0),"the pending source retains a safe lower-priority flight fallback");
        assertTrue(out.stream().anyMatch(it->it.has(Channel.MOVE_PLANAR)&&it.plan()!=null&&it.plan().flight()));
        assertTrue(d.releaseDiveYield(s));assertFalse(d.active());assertNull(d.method());
    }
    @Test void aRejectedPlannedGlideHandoffResumesTheActualSourceLookWithoutFalseCompletion() {
        var pending=new boolean[]{true};var d=pendingGlideSource(pending);
        pending[0]=false;s.tick=2;out.clear();d.tick(mount(d),ctx(),out::add);
        assertTrue(d.active());assertTrue(d.diveYieldReady());
        assertTrue(out.stream().anyMatch(it->it.has(Channel.LOOK)),"the original landing controller resumes when the receiver is rejected");
    }

    @Test
    void webCatchImmediatelyHandsOffEvenDuringRescueStartup() {
        falling(8);
        s.inv.slots.put(ItemIds.COBWEB, 3);
        habits.m.put("fallRescue.w.block", 1.0);
        s.descend.cushions.put(ItemIds.COBWEB, WEB);
        Descend d = descend();
        var run = mount(d);
        var c = ctx();
        d.tick(run, c, out::add);
        assertEquals(Descend.Method.BLOCK, d.method());
        s.web.trapped = true;
        for (int i = 0; i < 3; i++) {
            s.tick++;
            out.clear();
            d.tick(run, c, out::add);
            assertFalse(d.active());
            assertTrue(out.stream().noneMatch(it -> it.has(Channel.LOOK) || it.has(Channel.HOTBAR)));
        }
    }
}
