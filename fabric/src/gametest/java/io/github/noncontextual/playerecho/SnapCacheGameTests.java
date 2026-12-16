package io.github.noncontextual.playerecho;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

/** docs/design/snapshot_on_demand.md：快照缓存的接线（真物品、真组件表） */
public class SnapCacheGameTests {
    /** S1 背包指纹：原地改耐久 / 附魔 / 数量、换格、换选中格、改饥饿值都换代；什么都不动不换代 */
    @GameTest(environment = "fakesoldiers-gametest:ac_combat_rockets_seven", structure = "fakesoldiers-gametest:arena_open", maxTicks = 100)
    public void snap_inv_print(GameTestHelper ctx) {
        var player = ctx.makeMockServerPlayerInLevel();
        var inv = player.getInventory();
        inv.clearContent();
        try {
            ItemStack sword = new ItemStack(Items.DIAMOND_SWORD), chest = new ItemStack(Items.DIAMOND_CHESTPLATE);
            inv.setItem(0, sword);
            inv.setItem(1, new ItemStack(Items.GOLDEN_APPLE, 3));
            player.setItemSlot(EquipmentSlot.CHEST, chest);
            InvPrint ip = new InvPrint();
            long g = ip.observe(player);
            ctx.assertTrue(ip.observe(player) == g, "nothing changed: same generation");
            chest.setDamageValue(chest.getDamageValue() + 1);
            long g1 = ip.observe(player);
            ctx.assertTrue(g1 == g + 1, "armour damaged in place (component write) bumps the generation");
            ctx.assertTrue(ip.observe(player) == g1, "stable again");
            sword.set(DataComponents.REPAIR_COST, 1);
            long g2 = ip.observe(player);
            ctx.assertTrue(g2 == g1 + 1, "any component write on a held stack bumps");
            inv.getItem(1).shrink(1);
            long g3 = ip.observe(player);
            ctx.assertTrue(g3 == g2 + 1, "count change in place bumps");
            inv.setItem(5, new ItemStack(Items.WIND_CHARGE));
            long g4 = ip.observe(player);
            ctx.assertTrue(g4 == g3 + 1, "new stack in a slot bumps");
            inv.setSelectedSlot(3);
            long g5 = ip.observe(player);
            ctx.assertTrue(g5 == g4 + 1, "selected slot bumps");
            player.getFoodData().setFoodLevel(player.getFoodData().getFoodLevel() - 1);
            ctx.assertTrue(ip.observe(player) == g5 + 1, "food level bumps (MaceView.fed)");
            InvPrint.reloaded();
            ctx.assertTrue(ip.observe(player) == g5 + 2, "data pack reload bumps");
            ctx.succeed();
        } finally {
            inv.clearContent();
        }
    }
}
