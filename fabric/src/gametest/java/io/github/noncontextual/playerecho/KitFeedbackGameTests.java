package io.github.noncontextual.playerecho;

import static io.github.noncontextual.playerecho.ui.GtDev.tr;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.ui.KitEditor;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.access.Perm;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.List;

public class KitFeedbackGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_feedback", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void editorFeedbackAndWarningsUseActionBarAndLore(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var before = new com.google.gson.JsonObject[1];
        int[] custom = {-1}, soldier = {-1};
        boolean debug = InputSession.debug;
        LeaderPanelGameTests.run(ctx, "gt_kit_feedback", (player, tick) -> {
            if (before[0] == null) before[0] = KitBoundaryGameTests.kitState(player);
            var entry = new net.minecraft.server.players.NameAndId(player.getGameProfile());
            Runnable cleanup = () -> {
                MessageLog.stop(); player.closeContainer();
                KitBoundaryGameTests.restore(player.getUUID(), before[0]);
                InputSession.debug = debug;
                server.getPlayerList().deop(entry); LeaderNotify.clear();
            };
            try {
                if (tick == 0) {
                    MessageLog.track(player.getName().getString());
                    var hand = player.getMainHandItem().copy(); player.setItemInHand(InteractionHand.MAIN_HAND, DevTools.tool());
                    ctx.assertTrue(!Perm.op(player), "permission-denial fixture must not be an operator");
                    DevTools.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND); player.setItemInHand(InteractionHand.MAIN_HAND, hand);
                    player.getInventory().setItem(20, new ItemStack(Items.EMERALD, 3));
                    player.getEnderChestInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
                }
                if (tick == 6) {
                    server.getPlayerList().op(entry, java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                    StrikePanel.openDev(player);
                    ((StrikePanel) player.containerMenu).clicked(PanelFixtures.slot(StrikePanel.View.DEV, StrikePanel.Control.DEBUG), 0, ClickType.PICKUP, player);
                    ctx.assertTrue(InputSession.debug != debug, "the actual developer toggle must still execute");
                }
                if (tick == 12) { custom[0] = GtFixtures.newKit(server, player.getUUID()); KitEditor.open(player, custom[0]); }
                if (tick == 18) editorClick(player, "用我身上的装备");
                if (tick == 24) {
                    editorClick(player, "清空");
                    ctx.assertTrue(player.getInventory().getItem(20).getCount() == 3, "clearing the kit must not clear the player's original inventory");
                }
                if (tick == 30) {
                    // pecho_ui_1214 §1.2 E0：返回（不保存）在 45
                    editorClick(player, tr("nav.cancel"));
                    ctx.assertTrue(Kits.list(server, player.getUUID()).get(custom[0]).items().stream().allMatch(ItemStack::isEmpty)
                            && player.getInventory().getItem(20).getCount() == 3, "discard must restore the original kit and inventory");
                }
                if (tick == 36) { KitEditor.open(player, custom[0]); editorClick(player, "用我身上的装备"); }
                if (tick == 42) {
                    // 守则 3：只有「保存」才存（原来关界面即保存）；保存后回装备列表（stance_v3 §10）
                    editorClick(player, tr("nav.save"));
                    ctx.assertTrue(Kits.list(server, player.getUUID()).get(custom[0]).items().get(20).getCount() == 3 && player.containerMenu instanceof KitPanel, "保存 must save the copied equipment and return to the kit list");
                }
                if (tick == 48) KitEditor.open(player, custom[0], true);
                if (tick == 54) {
                    editorClick(player, tr("nav.save"));
                    ctx.assertTrue(Kits.list(server, player.getUUID()).get(custom[0]).ender() == null && player.getEnderChestInventory().getItem(0).getCount() == 2,
                            "saving an unset empty ender kit must leave both the setting and the actual ender chest unchanged");
                }
                if (tick == 60) {
                    var kits = Kits.list(server, player.getUUID());
                    soldier[0] = java.util.stream.IntStream.range(0, kits.size()).filter(i -> "troop:null_soldier.spoke".equals(kits.get(i).builtin())).findFirst().orElseThrow();
                    KitEditor.open(player, soldier[0]); editorClick(player, "清空");
                }
                if (tick == 66) editorClick(player, tr("nav.save"));
                if (tick == 72) {
                    var lore = kitLore(player, soldier[0]);
                    ctx.assertTrue(lore.containsAll(List.of("缺少近战武器", "缺少金苹果", "缺少食物", "缺少方块")), "saved equipment details must remain visible in the kit tooltip: " + lore);
                    ctx.assertTrue(lore.stream().noneMatch(s -> s.contains("不会") || s.contains("只能")), "placement notes must not make unsupported ability claims");
                }
                if (tick == 78) {
                    var items = Kits.empty(); items.set(0, new ItemStack(Items.IRON_AXE));
                    items.set(9, new ItemStack(Items.GOLDEN_APPLE)); items.set(10, new ItemStack(Items.BREAD)); items.set(11, new ItemStack(Items.COBBLESTONE));
                    ctx.assertTrue(KitIssue.botWarnings("troop:null_soldier.spoke", items).isEmpty(), "an axe and loose backpack supplies must not be described as missing abilities");
                    items.set(9, ItemStack.EMPTY); items.set(40, new ItemStack(Items.GOLDEN_APPLE));
                    ctx.assertTrue(KitIssue.botWarnings("troop:null_soldier.spoke", items).isEmpty(), "offhand supplies must not be described as absent");
                    // v3_contracts §9：兵会自己把背包里的武器拿上快捷栏，武器按整个背包查
                    items.set(0, ItemStack.EMPTY); items.set(20, new ItemStack(Items.IRON_AXE));
                    ctx.assertTrue(KitIssue.botWarnings("troop:null_soldier.spoke", items).isEmpty(), "a weapon in the backpack is not missing: " + KitIssue.botWarnings("troop:null_soldier.spoke", items));
                    var general = Kits.empty(); general.set(21, new ItemStack(Items.CROSSBOW)); general.set(22, new ItemStack(Items.IRON_SWORD));
                    ctx.assertTrue(KitIssue.botWarnings("troop:null_general.spoke", general).stream().noneMatch(w -> w.contains("弩") || w.contains("近战")),
                            "a general's backpack crossbow and sword count: " + KitIssue.botWarnings("troop:null_general.spoke", general));
                    items.set(9, new ItemStack(Items.GOLDEN_APPLE)); items.set(40, ItemStack.EMPTY);
                    items.set(0, new ItemStack(Items.CROSSBOW)); items.set(1, new ItemStack(Items.IRON_AXE)); items.set(12, new ItemStack(Items.FIREWORK_ROCKET));
                    ctx.assertTrue(KitIssue.botWarnings("troop:null_general.spoke", items).isEmpty(), "backpack fireworks are available ammunition reserves");
                    items.set(0, new ItemStack(Items.IRON_AXE)); KitEditor.open(player, soldier[0]);
                    for (int i = 0; i < items.size(); i++) player.containerMenu.getSlot(i).setByPlayer(items.get(i).copy());
                    editorClick(player, tr("nav.save"));
                }
                if (tick == 84) ctx.assertTrue(kitLore(player, soldier[0]).stream().noneMatch(s -> s.contains("装备提示")), "fixed kit contents must remove stale warning lore");
                if (tick == 88) player.closeContainer();
                if (tick == 90) {
                    player.getEnderChestInventory().setItem(1, player.getMainHandItem().copy());
                    player.getInventory().setItem(10, Tokens.issue(server, LeaderArmy.nul()));
                    player.setItemInHand(InteractionHand.MAIN_HAND, player.getEnderChestInventory().getItem(1).copy());
                    StrikeInteractions.onUseItem(player, ctx.getLevel(), InteractionHand.MAIN_HAND);
                    player.getInventory().setItem(11, player.getEnderChestInventory().getItem(1));
                    player.getEnderChestInventory().setItem(1, ItemStack.EMPTY);
                }
                if (tick < 96) return false;
                // 同环境其他测试通过时 GameTest 框架自己会往聊天里广播「… passed!」，不是本 mod 的反馈
                ctx.assertTrue(MessageLog.MSGS.stream().allMatch(m -> m.overlay() || m.text().startsWith("fakesoldiers-gametest:") && m.text().contains(" passed!")),
                        "ordinary editor/dev/ownership feedback must not enter chat: " + MessageLog.MSGS);
                // pecho_ui_1214 §1.2：编辑页的复制、清空、放弃改走草稿标记（◆ 已改），动作栏只报保存结果
                String saved = tr("edit.saved", "%s");
                for (String text : List.of("仅管理员", saved.substring(0, saved.indexOf("%s")), "这枚 NULL 信物已失效", "已清理失效"))
                    ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.text().contains(text)), "missing actual action-bar feedback: " + text + " messages=" + MessageLog.MSGS);
                ModLog.LOG.info("[kit-feedback] actual messages={}", MessageLog.MSGS);
                cleanup.run(); return true;
            } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        });
    }

    /**
     * kit 只给管理员（作者 11-06 夜，取代 11-05 的 kitclaim 开关 AC-KIT-CLAIM-1）：非管理员列表说明书不写左键领取、
     * 左键不领、动作栏给 Perm.OPS_ONLY（pecho_ui_1214 §1）；/playerecho kit give 先被根拒，命令源有权限时可发给普通玩家；管理员两种方式照领
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_claim_switch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void kitClaimIsOperatorOnly(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        LeaderPanelGameTests.run(ctx, "gt_kit_claim", (player, tick) -> {
            Runnable cleanup = () -> {
                MessageLog.stop(); player.closeContainer();
                CommandGameTests.op(player, false); LeaderNotify.clear();
            };
            try {
                if (tick < 3) return false;
                if (tick == 3) {
                    ctx.assertTrue(!Perm.op(player), "denial fixture must not be an operator");
                    var kits = Kits.list(server, player.getUUID()); int law = lawman(kits);
                    MessageLog.track(player.getName().getString());
                    player.getInventory().setItem(20, claimMarker());
                    var before = Kits.snapshotAll(player);
                    int slot = kitSlot(player, law); var panel = (KitPanel) player.containerMenu;
                    ctx.assertTrue(LoreAsserts.lines(panel.getSlot(KitPanel.HELP).getItem()).stream().noneMatch(l -> l.contains("领取（")), "non-operator help book must not offer claiming: " + LoreAsserts.lines(panel.getSlot(KitPanel.HELP).getItem()));
                    // R4′（作者 11-08）：kit 格左键直接领；非管理员点了提示原因、留在列表
                    ItemStack card = panel.getSlot(slot).getItem();
                    ctx.assertTrue(!LoreAsserts.lines(card).contains(claimHint()) && "查看时期".equals(LoreAsserts.right(card)) && LoreAsserts.action(card, LoreAsserts.SHIFT_RIGHT) == null,
                            "non-operators are not offered claiming or editing: " + LoreAsserts.lines(panel.getSlot(slot).getItem()));
                    // pecho_ui_1214 §1：军队模式以外的 /pecho 目录只给管理员，非管理员点格一律 Perm.OPS_ONLY
                    panel.clicked(slot, 0, ClickType.PICKUP, player);
                    var q = LeaderNotify.pending(player);
                    ctx.assertTrue(player.containerMenu == panel && !q.isEmpty() && q.get(q.size() - 1).equals(Perm.OPS_ONLY),
                            "non-operator click must stay on the kit list and queue the denial, screen " + player.containerMenu + ", queue " + q);
                    ctx.assertTrue(unchanged(before, Kits.snapshotAll(player)), "denied left-click must not touch the inventory");
                    player.closeContainer();
                    CommandGameTests.assertRootDenied(ctx, player, "playerecho kit give law:lawman");
                }
                if (tick < 6) return false;
                ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.overlay() && m.text().contains(Perm.OPS_ONLY)), "panel denial must reach the action bar: " + MessageLog.MSGS);
                var before = Kits.snapshotAll(player);
                var give = CommandGameTests.run(CommandGameTests.asOp(player), "playerecho kit give law:lawman");
                ctx.assertTrue(give.result() == 1, "privileged source may give kit to non-op");
                ctx.assertTrue(!unchanged(before, Kits.snapshotAll(player)), "authorized give must equip the recipient");
                var kits = Kits.list(server, player.getUUID()); int law = lawman(kits);
                CommandGameTests.op(player, true);
                ctx.assertTrue(Perm.op(player), "fixture: player is an operator after addToOperators");
                claimBothWays(ctx, player, kits, law, "operator");
                cleanup.run(); return true;
            } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        });
    }

    /** 列表左键和 kit give 各领一次 LAW 法警：回执是最后一条动作栏、背包里的标记物被替换掉 */
    private static void claimBothWays(GameTestHelper ctx, ServerPlayer player, List<Kits.Kit> kits, int law, String who) {
        String receipt = Kits.claimReceipt(kits, law);
        var holder = Tokens.holder("law");
        player.getInventory().clearContent(); player.getInventory().setItem(20, claimMarker());
        int slot = kitSlot(player, law); var panel = (KitPanel) player.containerMenu;
        // 守则 16
        ctx.assertTrue(LoreAsserts.lines(panel.getSlot(slot).getItem()).contains(claimHint()), who + ": the kit cell's action section offers claiming (守则 16): " + LoreAsserts.lines(panel.getSlot(slot).getItem()));
        // R4′（作者 11-08）：左键直接领
        panel.clicked(slot, 0, ClickType.PICKUP, player);
        player.closeContainer();
        ctx.assertTrue(!Tokens.carries(player, "law") && java.util.Objects.equals(holder, Tokens.holder("law")),
                "a panel equipment claim cannot issue or transfer the LAW token");
        var q = LeaderNotify.pending(player);
        ctx.assertTrue(!q.isEmpty() && q.get(q.size() - 1).equals(receipt) && !holdsMarker(player), who + ": panel left-click must claim LAW 法警, queue " + q);
        player.getInventory().clearContent(); player.getInventory().setItem(20, claimMarker());
        var give = CommandGameTests.run(CommandGameTests.asOp(player), "playerecho kit give law:lawman");
        q = LeaderNotify.pending(player);
        ctx.assertTrue(!Tokens.carries(player, "law") && java.util.Objects.equals(holder, Tokens.holder("law")),
                "the equipment command also leaves LAW ownership alone");
        ctx.assertTrue(give.result() == 1 && !q.isEmpty() && q.get(q.size() - 1).equals(receipt) && !holdsMarker(player),
                who + ": kit give must claim LAW 法警, result " + give.result() + ", output " + give.out().strings() + ", queue " + q);
    }

    /** kit 格的「左键：领取当前时期」点法行（翻译后的） */
    private static String claimHint() {
        return "▶ " + tr("hint.left", tr("kit.claim"));
    }

    private static int lawman(List<Kits.Kit> kits) {
        return java.util.stream.IntStream.range(0, kits.size()).filter(i -> "troop:law_lawman.lettuce".equals(kits.get(i).builtin())).findFirst().orElseThrow();
    }

    private static ItemStack claimMarker() {
        var marker = new ItemStack(Items.EMERALD, 3);
        marker.set(DataComponents.CUSTOM_NAME, Component.literal("kit claim switch marker"));
        return marker;
    }

    private static boolean holdsMarker(ServerPlayer player) {
        var marker = claimMarker();
        return Kits.snapshotAll(player).stream().anyMatch(s -> ItemStack.matches(s, marker));
    }

    private static boolean unchanged(List<ItemStack> before, List<ItemStack> after) {
        return before.size() == after.size() && java.util.stream.IntStream.range(0, before.size()).allMatch(i -> ItemStack.matches(before.get(i), after.get(i)));
    }

    /** 翻页只给管理员（pecho_ui_1214 §1）：非管理员夹具临时提权翻到那一页，格子上的点按仍按原身份判 */
    private static int kitSlot(ServerPlayer player, int index) {
        boolean wasOp = Perm.op(player);
        if (!wasOp) CommandGameTests.op(player, true);
        try {
            KitPanel.open(player);
            var panel = (KitPanel) player.containerMenu;
            var shown = new java.util.ArrayList<String>();
            for (int page = 0; page < panel.pages(); page++) {
                for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) {
                    if (PanelFixtures.kitAt(panel, slot) == index) return slot;
                    String id = PanelFixtures.shownBuiltin(panel, slot);
                    if (id != null) shown.add(id);
                }
                panel.clicked(KitPanel.NEXT, 0, ClickType.PICKUP, player);
            }
            var kits = Kits.list(player.level().getServer(), player.getUUID());
            throw new IllegalStateException("kit must be visible in the list: " + index + " " + kits.get(index).builtin() + " shown " + shown);
        } finally {
            if (!wasOp) {
                CommandGameTests.op(player, false);
                if (player.containerMenu instanceof KitPanel panel) PanelFixtures.redraw(panel);
            }
        }
    }

    private static void editorClick(ServerPlayer player, String label) {
        if (!(player.containerMenu instanceof KitEditor editor)) throw new IllegalStateException("kit editor must be open");
        int slot = java.util.stream.IntStream.range(45, 54).filter(i -> editor.getSlot(i).getItem().getHoverName().getString().equals(label)).findFirst().orElseThrow();
        editor.clicked(slot, 0, ClickType.PICKUP, player);
    }

    private static List<String> kitLore(ServerPlayer player, int index) {
        KitPanel.open(player);
        for (int page = 0; page < ((KitPanel) player.containerMenu).pages(); page++) {
            var panel = (KitPanel) player.containerMenu;
            for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) if (PanelFixtures.kitAt(panel, slot) == index)
                return LoreAsserts.lines(panel.getSlot(slot).getItem());
            panel.clicked(KitPanel.NEXT, 0, ClickType.PICKUP, player);
        }
        throw new IllegalStateException("saved kit must remain in its list");
    }
}
