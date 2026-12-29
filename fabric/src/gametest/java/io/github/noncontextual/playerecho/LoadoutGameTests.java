package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 背包整理接入大脑（v3_contracts §9 验收，AC-LOADOUT-1、4、5）：将军照 kit 格位拿弩并能射；士兵运行中关键物（珍珠）被挪进背包 → 安全时补回快捷栏；
 * 交战中快捷栏没武器 → 当场开背包拿剑开打；整理中挨打 → 关背包放弃、过后再来。快捷栏格位照 kit 不排序（player_layer_1213 §5 第 1 条）
 */
public class LoadoutGameTests {
    private static String hotbar(ServerPlayer p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 9; i++) b.append(' ').append(i).append('=').append(ItemCaps.category(p.getInventory().getItem(i)));
        return b.toString();
    }

    /** 快捷栏里珍珠那一格，没有为 −1 */
    private static int pearlSlot(ServerPlayer p) {
        return BotInput.hotbar(p, ItemCaps::pearl);
    }

    private static boolean dropsNear(GameTestHelper ctx, ServerPlayer p) {
        return !ctx.getLevel().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(4), e -> true).isEmpty();
    }

    /** AC-LOADOUT-4：出生摆放把将军的弩留在快捷栏；靶子出现后照常拉弩射出去 */
    @GameTest(environment = "fakesoldiers-gametest:ac_loadout_general_crossbow", structure = "fakesoldiers-gametest:arena", maxTicks = 900)
    public void ac_loadout_general_crossbow(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9101);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(4.5, 1, 12.5), -90f, TroopFixture.GENERAL, null);
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        long[] t0 = {-1};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                ServerPlayer p = bot[0];
                SoldierGameTests.log("AC-LOADOUT-4 hotbar after spawn%s", hotbar(p));
                ctx.assertTrue(BotInput.hotbar(p, s -> s.is(Items.CROSSBOW)) >= 0, "AC-LOADOUT-4: no crossbow on the hotbar:" + hotbar(p));
                ctx.assertTrue(SoldierGameTests.count(p, s -> s.is(Items.CROSSBOW)) == 1, "AC-LOADOUT-4: crossbow count changed");
                target[0] = SoldierGameTests.dummy(ctx, new Vec3(16.5, 1, 12.5));
                t0[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            int shots = p.getStats().getValue(Stats.ITEM_USED.get(Items.CROSSBOW));
            if (shots > 0 || target[0].getHealth() < 1024f) {
                SoldierGameTests.log("AC-LOADOUT-4 pass: fired %d ticks after the target appeared (shots %d, target hp %.0f)", ctx.getTick() - t0[0], shots, target[0].getHealth());
                SoldierGameTests.finish(ctx);
                return;
            }
            if (ctx.getTick() - t0[0] > 700) throw SoldierGameTests.error(ctx, "AC-LOADOUT-4: general never fired the crossbow (main %s,%s)", p.getMainHandItem(), hotbar(p));
        });
    }

    /** AC-LOADOUT-1：士兵运行中快捷栏的珍珠被挪进背包（格 20），附近没人 → 开背包把珍珠补回快捷栏；件数不变、不掉东西 */
    @GameTest(environment = "fakesoldiers-gametest:ac_loadout_soldier_rearrange", structure = "fakesoldiers-gametest:arena", maxTicks = 500)
    public void ac_loadout_soldier_rearranges_when_safe(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9102);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(12.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] t0 = {-1};
        int[] home = {-1}, txnBase = {0}, pearls = {0};
        boolean[] opened = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                ServerPlayer p = bot[0];
                var inv = p.getInventory();
                home[0] = pearlSlot(p);
                ctx.assertTrue(home[0] >= 0, "spawn settle: no pearl on the hotbar:" + hotbar(p));
                inv.setItem(20, inv.getItem(home[0]));
                inv.setItem(home[0], ItemStack.EMPTY);
                pearls[0] = SoldierGameTests.count(p, ItemCaps::pearl);
                txnBase[0] = BotInput.of(p).playerTxnsDone;
                t0[0] = ctx.getTick();
                return;
            }
            ServerPlayer p = bot[0];
            // R3-2：stepGap 0 时开-点-关在同一 tick（BotInput Phase.FLASH），逐 tick 看不到界面开着；完成的玩家背包事务同样是真开过背包（同 GroundElytraGameTests）
            opened[0] |= InventoryInput.inventoryOpen(p) || BotInput.of(p).playerTxnsDone > txnBase[0];
            int back = pearlSlot(p);
            if (back >= 0 && !InventoryInput.inventoryOpen(p)) {
                ctx.assertTrue(opened[0], "AC-LOADOUT-1: the pearl came back without opening the inventory");
                ctx.assertTrue(SoldierGameTests.count(p, ItemCaps::pearl) == pearls[0] && !dropsNear(ctx, p), "AC-LOADOUT-1: items not conserved");
                ctx.assertTrue(NullArmy.unitOf(p).target == null, "AC-LOADOUT-1: fixture must have no target");
                SoldierGameTests.log("AC-LOADOUT-1 pass: pearl back in slot %d %d ticks later", back, ctx.getTick() - t0[0]);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (ctx.getTick() - t0[0] > 300) throw SoldierGameTests.error(ctx, "AC-LOADOUT-1: pearl not back on the hotbar within 300 ticks:%s", hotbar(p));
        });
    }

    /**
     * AC-LOADOUT-5：士兵盯上靶子（3 格）以后，快捷栏的剑挪进背包、其余近战武器拿走 → 不等安全，当场开背包把剑拿上快捷栏（应急）并打中靶子
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_loadout_emergency_sword", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void ac_loadout_emergency_sword(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9103);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.spawn(ctx, new Vec3(9.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        Husk[] target = {null};
        long[] t0 = {-1}, fetched = {-1};
        int[] txnPrev = {0};
        boolean[] urgentSeen = {false}, openedWithTarget = {false};
        ctx.failIfEver(() -> {
            if (bot[0] == null) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                target[0] = SoldierGameTests.dummy(ctx, new Vec3(12.5, 1, 12.5));
                return;
            }
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.unitOf(p);
            if (t0[0] < 0) {
                if (u.target == null) {
                    if (ctx.getTick() > 200) throw SoldierGameTests.error(ctx, "AC-LOADOUT-5: fixture: never targeted the dummy");
                    return;
                }
                // 交战中拿走快捷栏的近战武器：剑进背包格 20，其余（斧等）清掉，这样能拿的只有剑
                var inv = p.getInventory();
                ItemStack sword = ItemStack.EMPTY;
                for (int i = 0; i < 9; i++) {
                    ItemStack s = inv.getItem(i);
                    if (ItemCaps.sword(s) && sword.isEmpty()) sword = s;
                    if (ItemCaps.sword(s) || ItemCaps.axe(s) || ItemCaps.spear(s) || ItemCaps.mace(s)) inv.setItem(i, ItemStack.EMPTY);
                }
                ctx.assertTrue(!sword.isEmpty(), "AC-LOADOUT-5: fixture: no sword on the hotbar:" + hotbar(p));
                inv.setItem(20, sword);
                target[0].setHealth(1024f);
                txnPrev[0] = BotInput.of(p).playerTxnsDone;
                t0[0] = ctx.getTick();
                return;
            }
            var loadout = u.shadow.mace.loadout;
            urgentSeen[0] |= loadout.urgent();
            // R3-2：同 AC-LOADOUT-1，一 tick 内做完的事务看不到界面开着；本 tick 新完成一笔玩家背包事务也算有目标时开过背包
            int txns = BotInput.of(p).playerTxnsDone;
            openedWithTarget[0] |= (InventoryInput.inventoryOpen(p) || txns > txnPrev[0]) && u.target != null;
            txnPrev[0] = txns;
            if (fetched[0] < 0 && BotInput.hotbar(p, ItemCaps::sword) >= 0) {
                fetched[0] = ctx.getTick();
                ctx.assertTrue(urgentSeen[0] && openedWithTarget[0], "AC-LOADOUT-5: the sword came back without an emergency fetch in the fight (urgent "
                        + urgentSeen[0] + ", opened with target " + openedWithTarget[0] + ")");
                SoldierGameTests.log("AC-LOADOUT-5: sword fetched %d ticks into the fight", fetched[0] - t0[0]);
            }
            if (fetched[0] >= 0 && target[0].getHealth() < 1024f) {
                ctx.assertTrue(SoldierGameTests.count(p, ItemCaps::sword) == 1 && !dropsNear(ctx, p), "AC-LOADOUT-5: items not conserved");
                SoldierGameTests.log("AC-LOADOUT-5 pass: hit %d ticks after the fetch, held %s", ctx.getTick() - fetched[0], p.getMainHandItem());
                SoldierGameTests.finish(ctx);
                return;
            }
            if (fetched[0] < 0 && ctx.getTick() - t0[0] > 100) throw SoldierGameTests.error(ctx, "AC-LOADOUT-5: no sword on the hotbar 100 ticks into the fight:%s", hotbar(p));
            if (ctx.getTick() - t0[0] > 400) throw SoldierGameTests.error(ctx, "AC-LOADOUT-5: fetched the sword but never hit the target (main %s)", p.getMainHandItem());
        });
    }
}
