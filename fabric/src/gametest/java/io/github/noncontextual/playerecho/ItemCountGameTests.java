package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * O11 M1b（11-20 AI 助手裁决）：寻路等只有实体的地方读的块数 = ItemCounts.n(BLOCK) 的口径：背包 36 格 + 副手里种类为 BLOCKS 的总数。
 * 改前 Survival.blockCount 只数 0–35 格、不数副手
 */
public class ItemCountGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_m1b_block_count", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void blockCountIncludesTheOffhandAndSkipsNonBlocks(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        LeaderOrderGameTests.army(ctx, 112001, "gt_m1b_count", 1, (lead, t) -> {
            var l = LeaderOrderGameTests.units(server);
            ServerPlayer q = l.isEmpty() ? null : l.get(0);
            if (q == null || q.tickCount < 3) return false;
            var inv = q.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) inv.setItem(i, ItemStack.EMPTY);
            inv.setItem(4, new ItemStack(Items.COBBLESTONE, 20));
            inv.setItem(12, new ItemStack(Items.SHULKER_BOX, 1));
            inv.setItem(13, new ItemStack(Items.FIREWORK_ROCKET, 16));
            inv.setItem(14, new ItemStack(Items.ENDER_PEARL, 8));
            q.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(Items.STONE, 10));
            int main = 0;
            for (int i = 0; i < 36; i++) if (ItemCaps.block(inv.getItem(i))) main += inv.getItem(i).getCount();
            ctx.assertTrue(main == 20, "before (slots 0-35 by ItemCaps.block): 20, got " + main);
            int n = SnapshotBuilder.blockCount(q);
            ctx.assertTrue(n == 30, "after: 20 in the hotbar + 10 in the offhand = 30, got " + n);
            int byKind = "BLOCKS".equals(SnapshotBuilder.kind(q.getOffhandItem())) ? q.getOffhandItem().getCount() : 0;
            for (int i = 0; i < 36; i++) if ("BLOCKS".equals(SnapshotBuilder.kind(inv.getItem(i)))) byKind += inv.getItem(i).getCount();
            ctx.assertTrue(n == byKind, "same rule as the snapshot's kindCount(BLOCKS): " + byKind);
            return true;
        });
    }
}
