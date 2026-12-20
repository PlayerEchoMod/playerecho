package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** kit_token_oneclick_1216：装备列表左键首领 kit 连同本阵营信物一次领 */
public class KitTokenGameTests {
    private static int tokens(ServerPlayer p) {
        int n = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (ArmyFixtures.isValid(p.getInventory().getItem(i))) n++;
        return n;
    }

    private static ItemStack tokenOf(ServerPlayer p) {
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) if (ArmyFixtures.isValid(p.getInventory().getItem(i))) return p.getInventory().getItem(i);
        return ItemStack.EMPTY;
    }

    /** 打开装备列表，左键这套 kit，关界面，返回最后一条动作栏 */
    private static String claimFromList(GameTestHelper ctx, ServerPlayer p, String builtin) {
        var kits = Kits.list(ctx.getLevel().getServer(), p.getUUID());
        int index = -1;
        for (int i = 0; i < kits.size() && index < 0; i++) if (builtin.equals(kits.get(i).builtin())) index = i;
        ctx.assertTrue(index >= 0, "fixture: the kit exists: " + builtin);
        KitPanel.open(p);
        var panel = (KitPanel) p.containerMenu;
        for (int page = 0; page < panel.pages(); page++) {
            for (int slot = 0; slot < KitPanel.PER_PAGE; slot++) if (PanelFixtures.kitAt(panel, slot) == index) {
                panel.clicked(slot, 0, ClickType.PICKUP, p);
                p.closeContainer();
                var q = LeaderNotify.pending(p);
                return q.isEmpty() ? "" : q.get(q.size() - 1);
            }
            panel.clicked(KitPanel.NEXT, 0, ClickType.PICKUP, p);
        }
        throw new IllegalStateException("kit must be visible in the list: " + builtin);
    }

    /**
     * 没人带着 → 一次左键 = 装备 + 副手 NULL 图腾；再点不重发；兵种 kit 不发信物；信物在另一名在线玩家身上 → 只换装备，回执写他的名字
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_token_oneclick", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void leaderKitClickBringsTheToken(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        String other = "gt_kt_b";
        ItemStack[] first = {ItemStack.EMPTY};
        List<UUID> holders = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_kt_a", (p, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            String army = LeaderArmy.ROOT_KEYED;
            Runnable finish = () -> {
                CommandGameTests.op(p, false);
                holders.add(p.getUUID());
                var b = server.getPlayerList().getPlayerByName(other);
                if (b != null) holders.add(b.getUUID());
                TokenStateGameTests.end(ctx, List.of(), List.of(), holders, other);
                p.getInventory().clearContent();
            };
            try {
                if (phase[0] == 0) {
                    CommandGameTests.op(p, true);
                    p.getInventory().clearContent();
                    var step = ArmyKits.tokenStep(p, Kits.spawnKit(server, "person:SpokeIsHere.null_leader", p.getUUID()));
                    ctx.assertTrue(step != null && step.issue(), "fixture: nobody carries the NULL token: " + (step == null ? null : step.cell()));
                    p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT));
                    String receipt = claimFromList(ctx, p, "person:SpokeIsHere.null_leader");
                    ctx.assertTrue(!p.getMainHandItem().is(Items.DIRT), "the leader kit was equipped: " + receipt);
                    ctx.assertTrue(ArmyFixtures.isValid(p.getOffhandItem()) && tokens(p) == 1 && Tokens.carries(p, army),
                            "one click also issued the NULL token into the off hand: " + receipt);
                    ctx.assertTrue(receipt.contains("副手"), "the receipt says where the token went: " + receipt);
                    first[0] = tokenOf(p).copy();
                    // 再点一次：只换装备，不重发
                    p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT));
                    receipt = claimFromList(ctx, p, "person:SpokeIsHere.null_leader");
                    ctx.assertTrue(!p.getMainHandItem().is(Items.DIRT) && tokens(p) == 1 && Tokens.validArmy(first[0]) != null,
                            "a second click keeps the same token and adds none: " + receipt);
                    // 兵种 kit 不发信物
                    var lawman = ArmyKits.claimWithToken(p, Kits.spawnKit(server, "law:lawman", p.getUUID()));
                    ctx.assertTrue(lawman.refused() == null && !Tokens.carries(p, "law") && Tokens.carries(p, army),
                            "a troop kit issues no token and keeps the NULL one: " + lawman.receipt());
                    CritFixGameTests.spawn(ctx, other, new Vec3(14.5, 1, 10.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var b = server.getPlayerList().getPlayerByName(other);
                if (b == null || b.tickCount < 5) return false;
                if (phase[0] == 1) {
                    var inv = p.getInventory();
                    for (int i = 0; i < inv.getContainerSize(); i++) if (ArmyFixtures.isValid(inv.getItem(i))) b.getInventory().setItem(9, inv.removeItemNoUpdate(i));
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (tick - at[0] < 3) return false;
                ctx.assertTrue(Tokens.carries(b, army) && !Tokens.carries(p, army), "fixture: the other player carries the NULL token");
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT));
                String receipt = claimFromList(ctx, p, "person:SpokeIsHere.null_leader");
                ctx.assertTrue(!p.getMainHandItem().is(Items.DIRT) && tokens(p) == 0 && Tokens.carries(b, army) && Tokens.validArmy(first[0]) != null,
                        "someone else's army: equipment only, his token untouched: " + receipt);
                ctx.assertTrue(receipt.contains(other), "the receipt names the carrier: " + receipt);
                finish.run();
                return true;
            } catch (RuntimeException failed) {
                finish.run();
                throw failed;
            }
        });
    }
}
