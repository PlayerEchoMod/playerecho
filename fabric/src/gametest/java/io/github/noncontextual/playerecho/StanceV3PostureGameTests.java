package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.SplashClusters;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 仪态与即时指令（docs/design/stance_v3.md §8 第 5–8 条，AC-STANCE3-5..8）：真军队、真命令。
 * ⑤主手剑 + 副手盾 + 右键长按 = 举盾行军，来了敌人也照设定（作者 11-07「打起来也照设定」）；主副手都要盾、只有一面 → 主手盾、副手空；
 * ⑥水平朝向（与首领同向 / 固定方位）与俯仰各自独立；⑦喷隐身：3 名兵挤在一起只扔 1 瓶、分开的各扔一瓶
 */
public class StanceV3PostureGameTests {
    private static void posture(GameTestHelper ctx, ServerPlayer owner, String... args) {
        CeremonyOwnerRulingsGameTests.ceremony(ctx, owner, args);
    }

    private static int count(ServerPlayer p, java.util.function.Predicate<ItemStack> m) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (m.test(p.getInventory().getItem(i))) n += p.getInventory().getItem(i).getCount();
        if (m.test(p.getOffhandItem())) n += p.getOffhandItem().getCount();
        return n;
    }

    private static final java.util.function.Predicate<ItemStack> INVIS = s -> s.is(Items.SPLASH_POTION)
            && s.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.LONG_INVISIBILITY);

    // ---------------- ⑤ 装备：举盾行军，打起来也照设定；主手优先 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_equip", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void swordAndShieldRaiseOnTheMarchHoldWhileFightingAndMainHandWinsTheOnlyShield(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldEquips = army.equips.clone();
        int[] phase = {0}, since = {0}, stable = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Husk[] husk = {null};
        Runnable restore = () -> {
            army.ceremonies(old);
            System.arraycopy(oldEquips, 0, army.equips, 0, army.equips.length);
            WorldState.save();
            if (husk[0] != null) husk[0].discard();
        };
        LeaderPanelGameTests.run(ctx, "gt_stance3_equip", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1700, "equip posture test must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 1));
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 40) return false;
                    p.getInventory().clearContent();
                    p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                    p.getInventory().setItem(4, new ItemStack(Items.COOKED_BEEF, 16));
                    p.getInventory().setItem(12, new ItemStack(Items.SHIELD));
                    posture(ctx, leader, "posture", "all", "main", "sword", "off", "shield", "right", "hold");
                    ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).equals(new Ceremony.Equip(false, Ceremony.Hold.SWORD, Ceremony.Hold.SHIELD))
                            && army.ceremony(Squad.POOL_SOLDIER).right() == Ceremony.Press.HOLD, "one posture command sets items and the key");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                boolean raised = p.getMainHandItem().is(Items.IRON_SWORD) && p.getOffhandItem().is(Items.SHIELD) && p.isBlocking();
                if (phase[0] == 2) {
                    stable[0] = raised ? stable[0] + 1 : 0;
                    if (stable[0] < 20) {
                        ctx.assertTrue(tick - since[0] < 300, "sword in hand, shield raised from the off hand (main " + p.getMainHandItem() + ", off " + p.getOffhandItem() + ")");
                        return false;
                    }
                    var to = leader.position().add(8, 0, 0);
                    leader.teleportTo(ctx.getLevel(), to.x, to.y, to.z, Set.of(), 0, 0, false);
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    // 举盾行军：跟着首领走，一路上剑在手、盾在副手（举盾时走得慢，只看手和到没到）
                    ctx.assertTrue(p.getMainHandItem().is(Items.IRON_SWORD) && p.getOffhandItem().is(Items.SHIELD), "marching keeps sword + shield");
                    if (p.position().distanceTo(leader.position()) > 5) {
                        ctx.assertTrue(tick - since[0] < 400, "the soldier follows with its shield up");
                        return false;
                    }
                    var rel = ctx.relativeVec(p.position().add(1.2, 0, 0));
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(rel.x, 1, rel.z));
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if ((tick - since[0]) % 10 == 0) p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk[0]), 1f);
                    ctx.assertTrue(p.getMainHandItem().is(Items.IRON_SWORD) && p.getOffhandItem().is(Items.SHIELD),
                            "an enemy: the posture holds (owner 11-07), sword + shield stay");
                    if (tick - since[0] < 120) return false;
                    ctx.assertTrue(p.isBlocking(), "and the right key still holds the shield up");
                    husk[0].discard();
                    husk[0] = null;
                    // 主副手都要盾、只有一面：主手优先
                    posture(ctx, leader, "posture", "all", "main", "shield", "right", "none");
                    since[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                boolean mainWins = p.getMainHandItem().is(Items.SHIELD) && p.getOffhandItem().isEmpty();
                ctx.assertTrue(count(p, s -> s.is(Items.SHIELD)) + (p.containerMenu.getCarried().is(Items.SHIELD) ? 1 : 0) == 1, "one shield, conserved");
                if (!mainWins) {
                    ctx.assertTrue(tick - since[0] < 300, "both hands want the only shield: main hand gets it, off hand empty (main " + p.getMainHandItem() + ", off " + p.getOffhandItem() + ")");
                    return false;
                }
                SoldierGameTests.log("AC-STANCE3-5 PASS shield march, held while fighting, main hand took the only shield after %d ticks", tick - since[0]);
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /** 背包 36 格 + 副手 + 光标的一行字（每 tick 比，变了 = 有过一笔背包事务） */
    private static String bag(ServerPlayer p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            b.append(i).append('=').append(s.isEmpty() ? "-" : s.getItem() + "x" + s.getCount()).append(' ');
        }
        ItemStack off = p.getOffhandItem(), cur = p.containerMenu.getCarried();
        return b.append("off=").append(off.isEmpty() ? "-" : off.getItem()).append(" cur=").append(cur.isEmpty() ? "-" : cur.getItem()).toString();
    }

    /**
     * 仪态高于保命（作者 11-08，0.9.1-test.1 实机「左键右键都选不拿东西后，为啥 bot 会把物品在左右手交换来交换去」）：快捷栏 9 格满、副手图腾、背包里另有一个图腾，
     * 仪态主手空手 + 副手空手 → 400 tick 内两只手都空；再给背包整理 100 tick 做完不碰手上那格的步，之后 200 tick 背包一格都不变（实机是整理每 ~50 tick 往空着的选中格塞回东西、
     * 姿态车道再收走），两只手一直空着，图腾都在背包；再把血压到 6 的 200 tick 里不选金苹果、不吃、不扔珍珠、不垫图腾（作者 11-08「不能，仪态锁死手上」）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_handsempty", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void emptyHandsPostureConvergesWithAFullHotbarAndATotem(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldEquips = army.equips.clone();
        int[] phase = {0}, since = {0}, held = {0, 0};
        String[] last = {null};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Runnable restore = () -> {
            army.ceremonies(old);
            System.arraycopy(oldEquips, 0, army.equips, 0, army.equips.length);
            WorldState.save();
        };
        LeaderPanelGameTests.run(ctx, "gt_stance3_handsempty", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1650, "empty-hands posture test must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 1));
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 40) return false;
                    var inv = p.getInventory();
                    inv.clearContent();
                    Item[] hot = {Items.IRON_SWORD, Items.IRON_AXE, Items.GOLDEN_APPLE, Items.ENDER_PEARL, Items.COBBLESTONE, Items.COOKED_BEEF, Items.BOW, Items.ARROW, Items.IRON_PICKAXE};
                    int[] n = {1, 1, 4, 8, 64, 16, 1, 32, 1};
                    for (int i = 0; i < 9; i++) inv.setItem(i, new ItemStack(hot[i], n[i]));
                    inv.setItem(9, new ItemStack(Items.TOTEM_OF_UNDYING));
                    inv.setItem(10, new ItemStack(Items.COOKED_BEEF, 16));
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    posture(ctx, leader, "posture", "all", "main", "empty", "off", "empty");
                    ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).main() == Ceremony.Hold.EMPTY && army.equip(Squad.POOL_SOLDIER).off() == Ceremony.Hold.EMPTY,
                            "posture main + off = empty");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                boolean empty = p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty();
                ctx.assertTrue(count(p, s -> s.is(Items.TOTEM_OF_UNDYING)) + (p.containerMenu.getCarried().is(Items.TOTEM_OF_UNDYING) ? 1 : 0) == 2, "two totems, conserved");
                if (phase[0] == 2) {
                    if (!empty) {
                        ctx.assertTrue(tick - since[0] < 400, "both hands empty within 400 ticks (main " + p.getMainHandItem() + ", off " + p.getOffhandItem() + ")");
                        return false;
                    }
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                ctx.assertTrue(empty, "the hands stay empty (main " + p.getMainHandItem() + ", off " + p.getOffhandItem() + ", selected " + p.getInventory().getSelectedSlot() + ")");
                if (phase[0] == 3) {
                    // 背包整理做完不碰手上那格的步（有限几步）
                    if (tick - since[0] < 100) return false;
                    last[0] = bag(p);
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    String now = bag(p);
                    ctx.assertTrue(now.equals(last[0]), "no inventory transaction after converging (tick +" + (tick - since[0]) + "): was " + last[0] + " / now " + now);
                    ctx.assertTrue(!p.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "仪态高于保命：the totem stays in the pack");
                    if (tick - since[0] < 200) return false;
                    // 仪态锁死手上（作者 11-08）：血压到 6、快捷栏有金苹果和珍珠——不选、不吃、不扔、不垫图腾
                    p.setHealth(6);
                    held[0] = count(p, s -> s.is(Items.GOLDEN_APPLE));
                    held[1] = count(p, s -> s.is(Items.ENDER_PEARL));
                    ctx.assertTrue(held[0] > 0 && held[1] > 0, "apples and pearls are still on hand: " + bag(p));
                    since[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if ((tick - since[0]) % 20 == 0 && p.getHealth() > 6) p.setHealth(6);
                ctx.assertTrue(!p.isUsingItem(), "low health under 空手：nothing is eaten / used");
                ctx.assertTrue(count(p, s -> s.is(Items.GOLDEN_APPLE)) == held[0] && count(p, s -> s.is(Items.ENDER_PEARL)) == held[1],
                        "仪态锁死手上：no golden apple eaten, no pearl thrown (" + bag(p) + ")");
                ctx.assertTrue(!p.getOffhandItem().is(Items.TOTEM_OF_UNDYING), "low health: the totem still stays in the pack");
                if (tick - since[0] < 200) return false;
                SoldierGameTests.log("AC-STANCE3-5 PASS empty hands with a full hotbar + totem converged, 200 ticks without an inventory change, 200 low-health ticks locked");
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    private static int splashUsed(ServerPlayer p) {
        return p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED.get(Items.SPLASH_POTION));
    }

    /**
     * 仪态锁死手上 × 喷治疗（作者 11-08「仪态锁死手上」「kit 药水都换成喷的」）：主手仪态 = 剑，快捷栏 0 剑、4 喷溅治疗 II，血压到 6、尸壳在旁 →
     * 200 tick 里剑一直在手、一瓶不扔（不换手去扔）；仪态主手改回照常 → 200 tick 内扔出那瓶、血量上升（同一场景不锁就扔，证明前一段不是没触发）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_splash_lock", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void aLockedMainHandNeverSwitchesToThrowTheHealSplash(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldEquips = army.equips.clone();
        int[] phase = {0}, since = {0}, base = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Husk[] husk = {null};
        java.util.function.Predicate<ItemStack> heal = s -> s.is(Items.SPLASH_POTION)
                && s.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.STRONG_HEALING);
        Runnable restore = () -> {
            army.ceremonies(old);
            System.arraycopy(oldEquips, 0, army.equips, 0, army.equips.length);
            WorldState.save();
            if (husk[0] != null) husk[0].discard();
        };
        LeaderPanelGameTests.run(ctx, "gt_stance3_splash_lock", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1300, "locked-hand splash test must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 1));
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 40) return false;
                    var inv = p.getInventory();
                    inv.clearContent();
                    inv.setItem(0, new ItemStack(Items.IRON_SWORD));
                    inv.setItem(4, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
                    inv.setItem(8, new ItemStack(Items.COOKED_BEEF, 16));
                    p.getFoodData().setFoodLevel(17);
                    p.getFoodData().setSaturation(0);
                    posture(ctx, leader, "posture", "all", "main", "sword");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (!p.getMainHandItem().is(Items.IRON_SWORD)) {
                        ctx.assertTrue(tick - since[0] < 300, "posture main sword settles (main " + p.getMainHandItem() + ")");
                        return false;
                    }
                    var rel = ctx.relativeVec(p.position().add(2, 0, 0));
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(rel.x, 1, rel.z));
                    husk[0].setSilent(true);
                    p.setHealth(6);
                    base[0] = splashUsed(p);
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if ((tick - since[0]) % 20 == 0 && p.getHealth() > 6) p.setHealth(6);
                    ctx.assertTrue(p.getMainHandItem().is(Items.IRON_SWORD), "仪态锁死手上：the sword stays in hand (main " + p.getMainHandItem() + ", selected " + p.getInventory().getSelectedSlot() + ")");
                    ctx.assertTrue(splashUsed(p) == base[0] && count(p, heal) == 1, "仪态锁死手上：the heal splash is not thrown");
                    if (tick - since[0] < 200) return false;
                    posture(ctx, leader, "posture", "all", "main", "default");
                    p.setHealth(6);
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (splashUsed(p) == base[0] + 1 && count(p, heal) == 0 && p.getHealth() > 6) {
                    SoldierGameTests.log("AC-STANCE3-5 PASS locked sword hand held 200 low-health ticks without throwing; posture default threw the heal splash after %d ticks", tick - since[0]);
                    restore.run();
                    return true;
                }
                if (p.getHealth() > 6 && splashUsed(p) == base[0]) p.setHealth(6);
                ctx.assertTrue(tick - since[0] < 200, "posture back to default: the heal splash is thrown (used " + (splashUsed(p) - base[0]) + ", hp " + p.getHealth() + ")");
                return false;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /** 不是食物（兵闲着可能吃）的物品总数：背包 36 格 + 盔甲 + 副手 + 光标 */
    private static int gear(ServerPlayer p) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (!inv.getItem(i).has(DataComponents.FOOD)) n += inv.getItem(i).getCount();
        ItemStack cur = p.containerMenu.getCarried();
        if (!cur.has(DataComponents.FOOD)) n += cur.getCount();
        return n;
    }

    /** AC-KIT-RESERVE-1 */
    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_reserve", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void builtInKitMakesOnlyTheNecessaryRoomForArmour(GameTestHelper ctx) {
        stripKit(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_room", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void withRoomArmourAndHandsAreStowedWithoutDrops(GameTestHelper ctx) {
        stripKit(ctx, true);
    }

    private static void stripKit(GameTestHelper ctx, boolean makeRoom) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldEquips = army.equips.clone();
        int[] phase = {0}, since = {0}, base = {0}, stable = {0}, shortage = {0};
        Set<Integer> dropped = new java.util.HashSet<>();
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Runnable restore = () -> {
            army.ceremonies(old);
            System.arraycopy(oldEquips, 0, army.equips, 0, army.equips.length);
            WorldState.save();
        };
        net.minecraft.world.entity.EquipmentSlot[] armour = {net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};
        LeaderPanelGameTests.run(ctx, makeRoom ? "gt_stance3_room" : "gt_stance3_reserve", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1100, "reserve strip test must finish (phase " + phase[0] + ")");
                var server = ctx.getLevel().getServer();
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    var at = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
                    leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5, 1, 25.5)), 0,
                            TroopFixture.COMMANDER, leader.getUUID(), false), "spawn an army commander with the built-in kit");
                    names.add(BotSpawning.lastSpawned);
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                var drops = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, p.getBoundingBox().inflate(24));
                for (var drop : drops) dropped.add(drop.getId());
                ctx.assertTrue(dropped.size() <= shortage[0], "unnecessary drops " + dropped + ", shortage " + shortage[0]);
                if (phase[0] == 1) {
                    if (tick < 60) return false;
                    int free = 0;
                    for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
                    int worn = 0;
                    for (var slot : armour) if (!p.getItemBySlot(slot).isEmpty()) worn++;
                    ctx.assertTrue(free >= io.github.noncontextual.playerecho.brain.core.Snapshot.InventoryView.RESERVE, "built-in commander kit free slots: " + free + " (" + bag(p) + ")");
                    ctx.assertTrue(worn == 4 && !p.getMainHandItem().isEmpty(), "fixture: armour worn and something in hand (worn " + worn + ")");
                    int needed = worn + (p.getOffhandItem().isEmpty() ? 0 : 1) + 1;
                    if (makeRoom) {
                        for (int i = 35; i >= 9 && free < needed; i--) {
                            if (p.getInventory().getItem(i).isEmpty()) continue;
                            p.getInventory().setItem(i, ItemStack.EMPTY);
                            free++;
                        }
                    }
                    shortage[0] = Math.max(0, needed - free);
                    ctx.assertTrue(makeRoom == (shortage[0] == 0), "fixture shortage " + shortage[0]);
                    base[0] = gear(p) + gear(leader);
                    posture(ctx, leader, "posture", "all", "armor", "off", "main", "empty", "off", "empty");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                // The nearby leader can pick up a discarded stack before the next armour move.
                int total = gear(p) + gear(leader);
                for (var drop : drops) {
                    var stack = drop.getItem();
                    if (!stack.has(DataComponents.FOOD)) total += stack.getCount();
                }
                ctx.assertTrue(total == base[0], "non-food items conserved: " + total + " of " + base[0] + " " + drops);
                boolean bare = p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty();
                for (var slot : armour) bare &= p.getItemBySlot(slot).isEmpty();
                stable[0] = bare ? stable[0] + 1 : 0;
                if (stable[0] < 40) {
                    ctx.assertTrue(tick - since[0] < 400, "armour off and both hands empty within 400 ticks (" + bag(p) + ")");
                    return false;
                }
                int pieces = count(p, st -> st.is(net.minecraft.tags.ItemTags.HEAD_ARMOR) || st.is(net.minecraft.tags.ItemTags.CHEST_ARMOR)
                        || st.is(net.minecraft.tags.ItemTags.LEG_ARMOR) || st.is(net.minecraft.tags.ItemTags.FOOT_ARMOR));
                ctx.assertTrue(pieces >= 4, "the four armour pieces are in the commander's own pack: " + pieces);
                SoldierGameTests.log("AC-KIT-RESERVE-1 PASS commander stripped armour + hands into its own pack, %d ticks, shortage %d, drops %d", tick - since[0], shortage[0], dropped.size());
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    // ---------------- ⑥ 朝向：水平与俯仰各自独立 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_gaze", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void facingAndPitchAreIndependent(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        String[][] steps = {{"facing", "same"}, {"pitch", "-45"}, {"facing", "plus_x"}, {"facing", "away"}, {"pitch", "default"}};
        int[] phase = {0}, since = {0}, step = {0}, stable = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_stance3_gaze", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1100, "gaze steps must finish (step " + step[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 1));
                    var at = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
                    leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 37, 0, false);
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 80) return false;
                    phase[0] = 2;
                    since[0] = -1;
                }
                if (since[0] < 0) {
                    List<String> args = new ArrayList<>(List.of("look", "all"));
                    args.addAll(List.of(steps[step[0]]));
                    posture(ctx, leader, args.toArray(String[]::new));
                    since[0] = tick;
                    stable[0] = 0;
                    return false;
                }
                var k = army.ceremony(Squad.POOL_SOLDIER);
                // 只改了写的那一项：前一步设的另一项还在
                if (step[0] == 1) ctx.assertTrue(k.facing() == Ceremony.Facing.SAME, "setting the pitch keeps 与首领同向");
                if (step[0] == 2 || step[0] == 3) ctx.assertTrue(k.pitch() == -45, "setting the facing keeps 低头 45");
                double wantYaw = switch (k.facing()) {
                    case SAME -> leader.getYRot();
                    case AWAY -> {
                        var to = leader.getEyePosition().subtract(p.getEyePosition());
                        yield Math.toDegrees(Math.atan2(-to.x, to.z)) + 180;
                    }
                    default -> k.facing().fixedYaw();
                };
                double wantPitch = k.pitch() == Ceremony.NO_PITCH ? 0 : -k.pitch();
                boolean pitchFree = k.pitch() == Ceremony.NO_PITCH && k.facing() == Ceremony.Facing.AWAY;
                boolean there = Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - wantYaw)) < 8 && (pitchFree || Math.abs(p.getXRot() - wantPitch) < 6);
                stable[0] = there ? stable[0] + 1 : 0;
                if (stable[0] < 5) {
                    ctx.assertTrue(tick - since[0] < 80, "step " + String.join(" ", steps[step[0]]) + ": yaw " + p.getYRot() + " want " + wantYaw + ", pitch " + p.getXRot() + " want " + wantPitch);
                    return false;
                }
                step[0]++;
                since[0] = -1;
                if (step[0] < steps.length) return false;
                SoldierGameTests.log("AC-STANCE3-6 PASS facing (same / plus_x / away) and pitch set independently");
                army.ceremonies(old);
                WorldState.save();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old);
                WorldState.save();
                throw failure;
            }
        });
    }

    // ---------------- ⑦ 喷隐身：挤在一起合用一瓶，分开的各扔一瓶 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_stance3_splash", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800)
    public void huddledSoldiersShareOnePotionSpreadOnesThrowTheirOwn(GameTestHelper ctx) {
        int[] phase = {0}, since = {0}, total = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Map<String, Integer> before = new HashMap<>();
        LeaderPanelGameTests.run(ctx, "gt_stance3_splash", (leader, tick) -> {
            ctx.assertTrue(tick < 1700, "splash test must finish (phase " + phase[0] + ")");
            if (phase[0] == 0) {
                if (tick < 3) return false;
                names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 3));
                phase[0] = 1;
                return false;
            }
            var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
            if (ps == null) return false;
            if (phase[0] == 1) {
                if (tick < 60) return false;
                // 挤在一起：首领站在团中间，三名兵 0.8 格一名排开（团内两两 ≤ 3 格）
                var centre = ctx.absoluteVec(new Vec3(20.5, 1, 20.5));
                leader.teleportTo(ctx.getLevel(), centre.x, centre.y, centre.z + 1.5, Set.of(), 0, 0, false);
                for (int i = 0; i < ps.size(); i++) {
                    var p = ps.get(i);
                    p.getInventory().clearContent();
                    p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                    p.getInventory().setItem(9, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                    p.removeEffect(MobEffects.INVISIBILITY);
                    p.teleportTo(ctx.getLevel(), centre.x - 0.8 + i * 0.8, centre.y, centre.z, Set.of(), 0, 0, false);
                }
                total[0] = ps.stream().mapToInt(p -> count(p, INVIS)).sum();
                posture(ctx, leader, "action", "splash", "all");
                long throwers = names.stream().filter(n -> LeaderArmy.forcedFor(n) != null && LeaderArmy.forcedFor(n).role() == SplashClusters.Role.FEET).count();
                ctx.assertTrue(throwers == 1, "three soldiers close together: one thrower (" + throwers + ")");
                since[0] = tick;
                phase[0] = 2;
                return false;
            }
            if (phase[0] == 2) {
                int now = ps.stream().mapToInt(p -> count(p, INVIS)).sum();
                ctx.assertTrue(now >= total[0] - 1, "only one potion is thrown for the huddle (left " + now + " of " + total[0] + ")");
                boolean all = ps.stream().allMatch(p -> p.hasEffect(MobEffects.INVISIBILITY));
                boolean finished = names.stream().allMatch(n -> LeaderArmy.forcedFor(n) == null);
                if (!all || !finished || tick - since[0] < 100) {
                    ctx.assertTrue(tick - since[0] < 600, "the shared potion makes all three invisible");
                    return false;
                }
                ctx.assertTrue(now == total[0] - 1, "exactly one potion used: " + now + " of " + total[0]);
                // 分开：10 格一名
                var base = ctx.absoluteVec(new Vec3(8.5, 1, 8.5));
                for (int i = 0; i < ps.size(); i++) {
                    var p = ps.get(i);
                    p.removeEffect(MobEffects.INVISIBILITY);
                    p.teleportTo(ctx.getLevel(), base.x + i * 10, base.y, base.z, Set.of(), 0, 0, false);
                    if (count(p, INVIS) == 0) p.getInventory().setItem(10, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                    before.put(names.get(i), count(p, INVIS));
                }
                posture(ctx, leader, "action", "splash", "all");
                for (String n : names) ctx.assertTrue(LeaderArmy.forcedFor(n) != null && LeaderArmy.forcedFor(n).role() == SplashClusters.Role.SOLO, "spread: everyone throws its own");
                since[0] = tick;
                phase[0] = 3;
                return false;
            }
            boolean done = true;
            for (int i = 0; i < ps.size(); i++) {
                var p = ps.get(i);
                done &= p.hasEffect(MobEffects.INVISIBILITY) && count(p, INVIS) == before.get(names.get(i)) - 1;
            }
            if (!done) {
                ctx.assertTrue(tick - since[0] < 600, "each spread soldier throws one potion (up or at its feet by habit) and turns invisible");
                return false;
            }
            SoldierGameTests.log("AC-STANCE3-7 PASS huddle used 1 potion for 3, spread used 1 each");
            return true;
        });
    }
}
