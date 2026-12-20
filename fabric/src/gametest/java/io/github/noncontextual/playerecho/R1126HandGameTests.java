package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * R1126 H1 / H2（docs/waves/R1126.md，作者 11-26 录像）：换手。
 * H1 = 常态副手换手与近战抢快捷栏 → 主手剑 ↔ 图腾闪切；H2 = 手上留着非武器（扔完喷溅药水空手、弩将军收弩后主手图腾）
 */
public class R1126HandGameTests {
    /**
     * H1（录像 13:25 份 03:43–03:50：增援 4 兵主手每 4 tick 剑 ↔ 图腾）：4 名兵副手盾、常态副手钉成图腾（快捷栏 3），追一个在场里来回跑的尸壳 400 tick。
     * 主手一次也不拿图腾（常态副手开背包换物、不动选格）；副手换物在战斗中做成
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_h1_flip", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void r1126_h1_no_sword_totem_flip(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0};
        Husk[] foe = {null};
        Map<UUID, String> main = new HashMap<>();
        Map<UUID, Integer> totemMain = new HashMap<>(), offTotemAt = new HashMap<>();
        TroopFixture[] ranks = {TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.SOLDIER};
        LeaderOrderGameTests.army(ctx, 11261301, "gt_r1126_h1", ranks, (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            List<BotUnit> us = NullArmy.soldiers();
            if (stage[0] == 0) {
                for (BotUnit u : us) {
                    ServerPlayer a = server.getPlayerList().getPlayer(u.id);
                    if (a == null) return false;
                    a.getInventory().clearContent();
                    a.getInventory().setItem(0, GtGear.sword(server));
                    a.getInventory().setItem(3, new ItemStack(Items.TOTEM_OF_UNDYING));
                    a.setItemSlot(EquipmentSlot.OFFHAND, GtGear.shield(server));
                    a.getInventory().setSelectedSlot(0);
                    u.habits.profile().override("offhand.default", "totem");
                }
                foe[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 34.5));
                foe[0].setSilent(true);
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            // 来回跑：沿 x 每 tick 至多 0.3 格，振幅 10 格
            Vec3 f = ctx.absoluteVec(new Vec3(40.5 + 10 * Math.sin(t * 0.03), 1, 34.5));
            foe[0].snapTo(f.x, f.y, f.z);
            for (BotUnit u : us) {
                ServerPlayer a = server.getPlayerList().getPlayer(u.id);
                if (a == null) continue;
                String item = String.valueOf(a.getMainHandItem().getItem());
                if (!item.equals(main.get(u.id))) {
                    SoldierGameTests.log("R1126-H1 %s t=%d main %s -> %s by %s off=%s", a.getName().getString(), t, main.get(u.id), item,
                            BotInput.of(a).hotbar.lastBy(), a.getOffhandItem().getItem());
                    if (ItemCaps.totem(a.getMainHandItem())) totemMain.merge(u.id, 1, Integer::sum);
                    main.put(u.id, item);
                }
                if (ItemCaps.totem(a.getOffhandItem())) offTotemAt.putIfAbsent(u.id, t);
            }
            if (t < 400) return false;
            int flips = totemMain.values().stream().mapToInt(Integer::intValue).sum();
            SoldierGameTests.log("R1126-H1 end: totem-in-main %d over %d soldiers, offhand totem at %s", flips, us.size(), offTotemAt.values());
            ctx.assertTrue(flips == 0, "R1126 H1: main hand took the totem " + flips + " times (sword <-> totem flip)");
            ctx.assertTrue(offTotemAt.size() == us.size(), "R1126 H1: home totem reached the offhand for " + offTotemAt.size() + "/" + us.size() + " soldiers");
            foe[0].discard();
            return true;
        });
    }

    /** H2（录像 13:40 份 01:32：扔喷溅药水后空手 183 tick）：没有目标的兵选中格的药水扔掉（格空了）后 60 tick 内切回剑 */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_h2_splash", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void r1126_h2_empty_hand_after_splash(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0};
        LeaderOrderGameTests.army(ctx, 11261302, "gt_r1126_h2s", new TroopFixture[]{TroopFixture.SOLDIER}, (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            BotUnit u = NullArmy.soldiers().get(0);
            ServerPlayer a = server.getPlayerList().getPlayer(u.id);
            if (a == null) return false;
            if (stage[0] == 0) {
                a.getInventory().clearContent();
                a.getInventory().setItem(0, GtGear.sword(server));
                a.setItemSlot(EquipmentSlot.OFFHAND, GtGear.shield(server));
                u.habits.profile().override("offhand.default", "shield");
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            if (stage[0] == 1) {
                if (t < 40) return false;
                // 扔出去那一下之后：选中格（4）空了
                a.getInventory().setSelectedSlot(4);
                a.getInventory().setItem(4, ItemStack.EMPTY);
                stage[0] = 2;
                mark[0] = tick.intValue();
                return false;
            }
            boolean sword = ItemCaps.sword(a.getMainHandItem());
            if (sword) {
                SoldierGameTests.log("R1126-H2 splash: back on the sword after %d ticks by %s", t, BotInput.of(a).hotbar.lastBy());
                return true;
            }
            ctx.assertTrue(t < 60, "R1126 H2: still empty-handed " + t + " ticks after the splash (main=" + a.getMainHandItem().getItem() + ", by " + BotInput.of(a).hotbar.lastBy() + ")");
            return false;
        });
    }

    /**
     * H2（录像 13:25 份 04:03 起：4 名将军满血主手图腾 / 盾 1255 tick）：弩将军（快捷栏弩、剑、图腾、烟花，副手图腾，常态副手图腾）打 200 tick 静止尸壳后尸壳消失，
     * 之后 300 tick 里主手连续拿着非武器（图腾 / 盾 / 烟花……）不超过 60 tick（反应 + 静置 SETTLE 的余量）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_r1126_h2_general", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1500)
    public void r1126_h2_general_hand_after_target(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0}, run = {0}, worst = {0};
        String[] main = {null};
        Husk[] foe = {null};
        LeaderOrderGameTests.army(ctx, 11261303, "gt_r1126_h2g", new TroopFixture[]{TroopFixture.GENERAL}, (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            BotUnit u = NullArmy.soldiers().get(0);
            ServerPlayer a = server.getPlayerList().getPlayer(u.id);
            if (a == null) return false;
            int t = tick.intValue() - mark[0];
            if (stage[0] == 0) {
                a.releaseUsingItem();
                a.getInventory().clearContent();
                a.getInventory().setItem(0, GtGear.crossbow(server));
                a.getInventory().setItem(1, GtGear.sword(server));
                a.getInventory().setItem(3, new ItemStack(Items.TOTEM_OF_UNDYING));
                a.getInventory().setItem(7, GtGear.blackRockets(64));
                a.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                a.getInventory().setSelectedSlot(0);
                u.habits.profile().override("offhand.default", "totem");
                foe[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 40.5));
                foe[0].setSilent(true);
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            String item = String.valueOf(a.getMainHandItem().getItem());
            if (!item.equals(main[0])) {
                SoldierGameTests.log("R1126-H2 general stage=%d t=%d main %s -> %s by %s off=%s posture=%s using=%s", stage[0], t, main[0], item,
                        BotInput.of(a).hotbar.lastBy(), a.getOffhandItem().getItem(), u.postureHands(), a.isUsingItem());
                main[0] = item;
            }
            if (stage[0] == 1) {
                if (t < 200) return false;
                foe[0].discard();
                stage[0] = 2;
                mark[0] = tick.intValue();
                return false;
            }
            // 没有目标：主武器 = 近战那件（仪态收弩、StyleWeapon），弩也算手上留着非主武器之外的武器，不计
            boolean off = !ItemCaps.sword(a.getMainHandItem()) && !ItemCaps.crossbow(a.getMainHandItem());
            run[0] = off ? run[0] + 1 : 0;
            worst[0] = Math.max(worst[0], run[0]);
            if (t < 300) return false;
            SoldierGameTests.log("R1126-H2 general end: longest non-weapon-in-main run %d ticks, main=%s off=%s", worst[0], item, a.getOffhandItem().getItem());
            ctx.assertTrue(worst[0] <= 60, "R1126 H2: general held a non-weapon (" + item + ") in the main hand for " + worst[0] + " ticks after the target was gone");
            return true;
        });
    }
}
