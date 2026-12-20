package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.DeployShortcut;
import io.github.noncontextual.playerecho.ui.KitPanel;
import io.github.noncontextual.playerecho.ui.PanelClick;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelTitle;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.BlockPreference;
import io.github.noncontextual.playerecho.world.SkinBundle;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.mixin.client.gametest.input.MouseHandlerAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import org.lwjgl.glfw.GLFW;

import java.util.Set;
import java.util.function.Consumer;

/** Real vanilla client rendering against server-created menus in a disposable world. */
public final class LeaderClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.getInput().resizeWindow(1280, 960);
        context.runOnClient(client -> {
            client.options.guiScale().set(3);
            client.options.advancedItemTooltips = false;
            client.options.languageCode = "zh_cn";
            client.getLanguageManager().setSelected("zh_cn");
        });
        var reload = context.computeOnClient(client -> client.reloadResourcePacks());
        context.waitFor(client -> reload.isDone(), 1200);
        reload.join();
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.getInventory().clearContent();
                player.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(s, LeaderArmy.nul()));
                NullStrike.settings(player).clearGeneration();
                StrikePanel.open(player);
            });
            capture(context, "01-main", 10);
            hover(context, "02-move", StrikePanel.MOVE_CELL);
            hover(context, "03-gate-skill", StrikePanel.GATE_CELL);
            hover(context, "04-leader-info", 53);
            hover(context, "04a-generation-action", StrikePanel.STAGE_CELL);
            hover(context, "04b-deployment-action", StrikePanel.DEPLOY_CELL);
            hover(context, "04c-cannon-action", StrikePanel.CANNON_CELL);
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                var settings = NullStrike.settings(player);
                settings.gates = settings.layers = 1;
                settings.kind = TargetKind.SELF;
                StrikePanel.open(player);
            });
            context.waitTicks(5);
            // 作者 11-15（restock_gates_auto_1115 二）：主面板格只进地狱门页，第 5 行批次格点一下开、再点关
            clientClick(context, StrikePanel.GATE_CELL);
            if (!server.computeOnServer(s -> NullStrike.job == null)) throw new AssertionError("The main gate cell must only open the gate page");
            clientClick(context, StrikePanel.BATCH_ROW);
            if (!server.computeOnServer(s -> NullStrike.job != null)) throw new AssertionError("Client left click on batch cell 1 must open batch 1");
            capture(context, "04d-gate-batch-open", StrikePanel.BATCH_ROW);
            clientClick(context, StrikePanel.BATCH_ROW);
            if (!server.computeOnServer(s -> NullStrike.job == null)) throw new AssertionError("Client left click on the lit batch cell must close it");
            clientClick(context, PanelClick.BACK);
            // 主面板第 1 行第 1 格「生成」→ 生成页（设置 + 确认页，panel_rules 主面板布局、守则 3）；人数格只改草稿，不再发光（守则：发光只表示开 / 选中）
            clientClick(context, StrikePanel.STAGE_CELL, 1);
            int soldiers = PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.SOLDIERS);
            capture(context, "05-generation-zero", soldiers);
            requireCurrent(context, soldiers, "士兵", "0 名");
            clientClick(context, soldiers);
            capture(context, "06-generation-one", soldiers);
            requireCurrent(context, soldiers, "士兵", "1 名");
            hover(context, "07-fill-shortage", PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.REINFORCE));
            requireName(context, PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.STAGE_RUN), "生成 1 名");
            clientClick(context, PanelFixtures.slot(StrikePanel.View.ARMY, StrikePanel.Control.STAGE_RUN));
            capture(context, "07a-generation-saved", StrikePanel.STAGE_CELL);
            boolean ready = false;
            for (int i = 0; i < 100; i++) {
                if (server.computeOnServer(s -> NullArmy.count() == 1)) { ready = true; break; }
                context.waitTicks(5);
            }
            if (!ready) throw new AssertionError("Generation must create one real staged soldier");
            server.runOnServer(s -> {
                var staged = s.getPlayerList().getPlayers().stream().filter(p -> NullArmy.unitOf(p) != null).findFirst().orElseThrow();
                var at = staged.blockPosition();
                if (staged.level().dimension() != Level.END || at.getX() != 2_000_000 || at.getZ() != 2_000_000)
                    throw new AssertionError("The soldier generated from the client must wait on the remote End platform: " + at);
            });
            open(context, server, player -> { NullStrike.settings(player).transport = StrikeSettings.Transport.GATE; StrikePanel.open(player); });
            clientClick(context, StrikePanel.DEPLOY_CELL, 1);
            clientClick(context, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE));
            clientClick(context, SquadPanel.CLEAR);
            int savedPool = server.computeOnServer(s -> PanelFixtures.squadCellIndex(((SquadPanel) s.getPlayerList().getPlayers().getFirst().containerMenu), Squad.POOL_SOLDIER));
            clientClick(context, savedPool);
            capture(context, "08a-confirm-deploy-scope", SquadPanel.CONFIRM);
            clientClick(context, SquadPanel.CONFIRM);
            capture(context, "08b-deploy-scope-editor", PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_SCOPE));
            clientClick(context, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_RUN));
            capture(context, "08c-saved-deploy-main", StrikePanel.DEPLOY_CELL);
            clientClick(context, StrikePanel.DEPLOY_CELL);
            if (!server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().containerMenu instanceof StrikePanel p && p.view() == StrikePanel.View.MAIN))
                throw new AssertionError("Missing gate must refuse directly, without another squad picker");
            clientClick(context, StrikePanel.DEPLOY_CELL, 1);
            capture(context, "08-deploy-gate", PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT));
            clientClick(context, PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.TRANSPORT));
            capture(context, "09-deploy-pearl", PanelFixtures.slot(StrikePanel.View.DEPLOYMENT, StrikePanel.Control.DEPLOY_RUN));
            open(context, server, player -> {
                player.getInventory().setItem(9, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FISHING_ROD));
                PearlRodPanel.openRods(player);
            });
            capture(context, "09b-choose-rod", 0);
            clientClick(context, 0);
            int pool = server.computeOnServer(s -> PanelFixtures.squadCellIndex(((SquadPanel) s.getPlayerList().getPlayers().getFirst().containerMenu), Squad.POOL_SOLDIER));
            clientClick(context, pool);
            capture(context, "09c-bind-roster", SquadPanel.CONFIRM);
            clientClick(context, SquadPanel.CONFIRM);
            // 绑定成功回主面板（守则 7：做完动作回主面板）
            capture(context, "09d-bound-four-durability", PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.DEPLOY));
            context.runOnClient(client -> {
                var rod = client.player.getInventory().getItem(9);
                if (rod.getMaxDamage() != 64 || rod.getDamageValue() != 60 || !rod.getHoverName().getString().equals("Ender Pearl Orbital"))
                    throw new AssertionError("Client must receive Ender Pearl Orbital with 4/64 remaining durability");
            });
            open(context, server, player -> StrikePanel.openView(player, StrikePanel.View.PORTAL));
            capture(context, "10-gate-settings", PanelFixtures.slot(StrikePanel.View.PORTAL, StrikePanel.Control.CENTRE));
            open(context, server, SquadPanel::openAssign);
            capture(context, "11-squads", 0);
            hover(context, "12-squad-templates", SquadPanel.TPL_MGR);
            open(context, server, player -> {
                var army = LeaderArmy.nul();
                army.squads[1].template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("客户端补齐", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 2))));
                SquadOps.assign(army, NullArmy.units().keySet().iterator().next(), 1);
                SquadPanel.openMembers(player, 1);
            });
            // 缺额格只从未编队池调（作者 11-08：编队界面不生成）
            capture(context, "13-members-gap", 1);
            hover(context, "13b-empty-cell", 40);
            open(context, server, player -> StrikePanel.openView(player, StrikePanel.View.MAIN));
            context.runOnClient(client -> client.options.advancedItemTooltips = true);
            capture(context, "14-advanced-move", StrikePanel.MOVE_CELL);
            context.runOnClient(client -> client.options.advancedItemTooltips = false);
            int follow = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.MOVE_FOLLOW);
            int status = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.STATUS);
            int blocks = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.BLOCKS);
            capture(context, "15-command-follow", follow);
            requireName(context, follow, "移动命令：" + LeaderOrderSpec.get().order("follow").label());
            clientClick(context, follow);
            capture(context, "15b-follow-target-editor", 0);
            requireTitle(context, PanelTitle.FOLLOW);
            clientClick(context, PanelClick.back(PanelClick.rowsFor(3)));
            clientClick(context, follow);
            clientClick(context, 0);
            capture(context, "16-command-squad-picker", 0);
            requireTitle(context, PanelTitle.PICK);
            clientClick(context, PanelClick.BACK);
            clientClick(context, PanelClick.back(2));
            capture(context, "16b-block-material", blocks);
            requireCurrent(context, blocks, "搭路方块", "末地石");
            clientClick(context, blocks);
            capture(context, "16c-block-material-editor", 0);
            requireTitle(context, PanelTitle.BLOCK);
            clientClick(context, PanelClick.back(PanelClick.rowsFor(BlockPreference.values().length)));
            clientClick(context, blocks);
            clientClick(context, BlockPreference.END_STONE.ordinal());
            capture(context, "16d-block-squad-picker", 0);
            requireTitle(context, PanelTitle.PICK);
            open(context, server, player -> {
                var army = LeaderArmy.nul();
                var template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("状态测试", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                for (int n = 2; n <= Squad.NUMBERED; n++) army.squads[n].template = template;
                StrikePanel.open(player);
            });
            var destination = issueWorldOrders(context, server, follow);
            capture(context, "17-army-summary", status);
            // 信息格 Shift + 左键 = 各编队状态（作者 11-15「分开，信息格切换」后左键换军队）
            clientClick(context, status, 0, GLFW.GLFW_MOD_SHIFT);
            capture(context, "18-army-status-squad-27", Squad.NUMBERED - 1);
            requireName(context, Squad.NUMBERED - 1, "第 27 队");
            requireLore(context, Squad.NUMBERED - 1, "模板：状态测试");
            hover(context, "18b-army-following", 0);
            requireLore(context, 0, "移动命令：跟随首领");
            hover(context, "18c-army-stationed", 1);
            requireLore(context, 1, "移动命令：驻扎", "目的地：" + destination.coords());
            open(context, server, StrikePanel::open);
            clientClick(context, StrikePanel.PRESET_CELL);
            capture(context, "19-ready-preset", StanceFlow.Preset.READY.ordinal());
            requireName(context, StanceFlow.Preset.READY.ordinal(), "恢复战备");
            context.runOnClient(client -> {
                var handler = ((ContainerScreen) client.screen).getMenu();
                if (handler.getSlot(StanceFlow.Preset.READY.ordinal()).getItem().get(DataComponents.ATTRIBUTE_MODIFIERS) != null)
                    throw new AssertionError("The preset icon must not show real armor modifiers");
            });
            open(context, server, player -> SquadPanel.openMembers(player, 1));
            capture(context, "20-squad-orders-entry", SquadPanel.ORDERS_BTN);
            clientClick(context, SquadPanel.ORDERS_BTN);
            capture(context, "21-squad-orders", 0);
            requireTitle(context, PanelTitle.SQUAD_ORDERS);
            clientClick(context, 2);
            clientClick(context, StanceFlow.Preset.READY.ordinal());
            capture(context, "22-squad-ready-confirm", PanelClick.confirm(1));
            requireName(context, PanelClick.confirm(1), PanelFlow.APPLY);
            requireLore(context, PanelClick.confirm(1), "范围 第 1 队", "预设 恢复战备", "盔甲 穿", "主手 照常", "副手 照常");
            independentTerrainFromClient(context, server);
            recallToggleFromClient(context, server);
            renameFromClient(context, server);
            open(context, server, KitPanel::open);
            capture(context, "25-kits", 0);
            verifyKitHeads(context, server);
            open(context, server, player -> {
                NullStrike.settings(player).transport = StrikeSettings.Transport.GATE;
                var all = java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toSet());
                if (!DeployShortcut.save(player, LeaderArmy.nul(), DeployShortcut.capture(LeaderArmy.nul(), all)))
                    throw new AssertionError("Maximum scope visual fixture must save");
                StrikePanel.open(player);
            });
            capture(context, "26-all-squad-deploy-scope", StrikePanel.DEPLOY_CELL);
            for (var control : StrikePanel.MOVEMENT_CONTROLS)
                capture(context, "27-move-" + StrikePanel.movementId(control), PanelFixtures.slot(StrikePanel.View.MAIN, control));
            capture(context, "28-instant-before-preset", StrikePanel.INSTANT_CELL);
            requireName(context, StrikePanel.PRESET_CELL, "预设");
            clientClick(context, StrikePanel.POSTURE_CELL);
            clientClick(context, StrikePanel.PS_JUMP_CELL);
            capture(context, "29-jump-off", io.github.noncontextual.playerecho.brain.core.Ceremony.Jump.OFF.ordinal());
            requireName(context, io.github.noncontextual.playerecho.brain.core.Ceremony.Jump.OFF.ordinal(), "不跳");
            clientClick(context, io.github.noncontextual.playerecho.brain.core.Ceremony.Jump.OFF.ordinal());
            requireCurrent(context, StrikePanel.PS_JUMP_CELL, "跳", "不跳");
            clientClick(context, StrikePanel.PS_CROUCH_CELL);
            capture(context, "30-crouch-off", io.github.noncontextual.playerecho.brain.core.Ceremony.Crouch.OFF.ordinal());
            requireName(context, io.github.noncontextual.playerecho.brain.core.Ceremony.Crouch.OFF.ordinal(), "不蹲");
            clientClick(context, io.github.noncontextual.playerecho.brain.core.Ceremony.Crouch.OFF.ordinal());
            requireCurrent(context, StrikePanel.PS_CROUCH_CELL, "蹲", "不蹲");
            capture(context, "31-off-posture-draft", StrikePanel.PS_JUMP_CELL);
            open(context, server, StrikePanel::open);
            capture(context, "32-recall-skill-beside-cannon", StrikePanel.TOTEM_RECALL_CELL);
            requireName(context, StrikePanel.TOTEM_RECALL_CELL, "滞留图腾");
            clientClick(context, StrikePanel.TOTEM_RECALL_CELL);
            capture(context, "33-recall-enable-draft", SquadPanel.RECALL_MODE);
            requireCurrent(context, SquadPanel.RECALL_MODE, "本次设置", "开启");
            clientClick(context, SquadPanel.RECALL_MODE, 1);
            requireCurrent(context, SquadPanel.RECALL_MODE, "本次设置", "开启");
            clientClick(context, SquadPanel.RECALL_MODE);
            capture(context, "34-recall-disable-draft", SquadPanel.RECALL_MODE);
            requireCurrent(context, SquadPanel.RECALL_MODE, "本次设置", "关闭");
            clientClick(context, SquadPanel.BACK6);
        }
    }

    private static void independentTerrainFromClient(ClientGameTestContext context, TestServerContext server) {
        open(context, server, p -> SquadPanel.openMembers(p, 1));
        clientClick(context, SquadPanel.ORDERS_BTN);
        clientClick(context, 1);
        requireCurrent(context, 0, "挖掘", "允许");
        requireCurrent(context, 1, "放置", "允许");
        context.runOnClient(client -> {
            var handler = ((ContainerScreen) client.screen).getMenu();
            if (handler.getSlot(0).getItem().get(DataComponents.ATTRIBUTE_MODIFIERS) != null)
                throw new AssertionError("A digging option must not show pickaxe combat attributes");
        });
        capture(context, "22c-independent-terrain", 1);
        clientClick(context, 0);
        requireLore(context, PanelClick.confirm(1), "范围 第 1 队", "挖掘 不允许");
        clientClick(context, PanelClick.confirm(1));
        clientClick(context, SquadPanel.ORDERS_BTN);
        requireName(context, 1, "地形破坏");
        requireLore(context, 1, "挖掘：不允许 ｜ 放置：允许", "来源：单独设置");
        capture(context, "22d-place-only", 1);
        clientClick(context, 1);
        clientClick(context, 1);
        clientClick(context, PanelClick.confirm(1));
        clientClick(context, SquadPanel.ORDERS_BTN);
        clientClick(context, 1);
        clientClick(context, 0);
        clientClick(context, PanelClick.confirm(1));
        clientClick(context, SquadPanel.ORDERS_BTN);
        requireName(context, 1, "地形破坏");
        requireLore(context, 1, "挖掘：允许 ｜ 放置：不允许", "来源：单独设置");
        capture(context, "22e-dig-only", 1);
    }

    private static void recallToggleFromClient(ClientGameTestContext context, TestServerContext server) {
        open(context, server, p -> SquadPanel.openMembers(p, 1));
        clientClick(context, SquadPanel.ORDERS_BTN);
        int slot = 3;
        capture(context, "22a-squad-recall-off", slot);
        requireCurrent(context, slot, "滞留图腾", "关闭");
        requireLore(context, slot, "范围 第 1 队", "适用 NULL（不含 Wraith、_slicee）", "触发 身上最后一枚图腾用掉后", "计数 双手、背包散装（不含盒内）", "效果 回末地待命并补满补给");
        clientClick(context, slot);
        capture(context, "22b-squad-recall-on", slot);
        requireCurrent(context, slot, "滞留图腾", "开启");
        clientClick(context, slot, 1);
        context.waitTicks(4);
        requireCurrent(context, slot, "滞留图腾", "关闭");
    }

    private static void renameFromClient(ClientGameTestContext context, TestServerContext server) {
        open(context, server, p -> SquadPanel.openMembers(p, 1));
        requireLore(context, SquadPanel.RENAME_BTN, "经验费用 无");
        clientClick(context, SquadPanel.RENAME_BTN);
        context.waitFor(client -> client.screen instanceof AnvilScreen anvil && anvil.getMenu().getSlot(0).getItem().is(Items.NAME_TAG));
        int length = context.computeOnClient(client -> ((AnvilScreen) client.screen).getMenu()
                .getSlot(0).getItem().getHoverName().getString().length());
        var input = context.getInput();
        double[] field = context.computeOnClient(client -> {
            var anvil = (AnvilScreen) client.screen;
            double scale = client.getWindow().getGuiScale();
            return new double[]{((anvil.width - 176) / 2 + 80) * scale, ((anvil.height - 166) / 2 + 28) * scale};
        });
        input.setCursorPos(field[0], field[1]);
        context.waitTick();
        input.pressMouse(0);
        context.waitTick();
        input.pressKey(GLFW.GLFW_KEY_END);
        context.waitTick();
        for (int i = 0; i < length; i++) {
            input.pressKey(GLFW.GLFW_KEY_BACKSPACE);
            context.waitTick();
        }
        int result = AnvilMenu.RESULT_SLOT;
        context.waitFor(client -> client.screen instanceof AnvilScreen anvil
                && anvil.getMenu().getSlot(result).getItem().isEmpty()
                && anvil.getMenu().getCost() == 0);
        input.typeChars("北门巡防");
        context.waitFor(client -> client.screen instanceof AnvilScreen anvil
                && anvil.getMenu().getSlot(result).getItem().getHoverName().getString().equals("北门巡防")
                && anvil.getMenu().getCost() == 0);
        double[] point = context.computeOnClient(client -> {
            var anvil = (AnvilScreen) client.screen;
            var slot = anvil.getMenu().getSlot(result);
            double scale = client.getWindow().getGuiScale();
            return new double[]{((anvil.width - 176) / 2 + slot.x + 8) * scale, ((anvil.height - 166) / 2 + slot.y + 8) * scale};
        });
        input.setCursorPos(point[0], point[1]);
        context.waitTicks(2);
        System.out.println("PANEL_SCREENSHOT " + context.takeScreenshot("23-squad-name-anvil"));
        input.pressMouse(0);
        capture(context, "24-squad-renamed", SquadPanel.RENAME_BTN);
        requireTitle(context, PanelTitle.MEMBERS);
        requireLore(context, SquadPanel.RENAME_BTN, "编队 第 1 队 · 北门巡防");
    }

    private static UnitOrders.Pt issueWorldOrders(ClientGameTestContext context, TestServerContext server, int follow) {
        BlockPos block = server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var army = LeaderArmy.nul();
            var stand = new UnitOrders.State("active", new UnitOrders.Order("stand", null, null, 0), null);
            army.squads[1].state = army.squads[2].state = stand;
            var world = player.level();
            var feet = player.blockPosition();
            var target = feet.offset(0, 1, 3);
            world.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
            if (!player.teleportTo(world, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, Set.of(), 0, 0, false))
                throw new AssertionError("Could not position the client for a real world click");
            return target;
        });
        open(context, server, StrikePanel::open);
        clientClick(context, follow);
        clientClick(context, 0);
        clientClick(context, squadSlot(server, 1));
        capture(context, "16e-follow-confirm", SquadPanel.CONFIRM);
        requireLore(context, SquadPanel.CONFIRM, "移动命令 跟随首领", "对谁 第1队");
        clientClick(context, SquadPanel.CONFIRM);
        requireTitle(context, StrikePanel.mainTitle(LeaderArmy.nul()));

        clientClick(context, PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.MOVE_AREA));
        clientClick(context, PanelFixtures.areaChoice("hold"));
        clientClick(context, squadSlot(server, 2));
        capture(context, "16f-hold-confirm", SquadPanel.CONFIRM);
        requireLore(context, SquadPanel.CONFIRM, "移动命令 驻扎，半径 4 格", "对谁 第2队");
        clientClick(context, SquadPanel.CONFIRM);
        context.waitFor(client -> client.screen == null && client.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(block));
        server.runOnServer(s -> {
            var army = LeaderArmy.nul();
            if (!army.squads[1].state.standing().type().equals("follow") || !army.squads[2].state.standing().type().equals("stand")
                    || OrderFixtures.pick(s.getPlayerList().getPlayers().getFirst()) == null)
                throw new AssertionError("Only follow should be applied before a world click");
        });
        System.out.println("PANEL_SCREENSHOT " + context.takeScreenshot("16g-world-pick"));
        context.getInput().pressMouse(0);
        context.waitTicks(4);
        var destination = server.computeOnServer(s -> {
            var army = LeaderArmy.nul();
            var order = army.squads[2].state.standing();
            var dest = order.dest();
            if (!army.squads[1].state.standing().type().equals("follow") || !order.type().equals("hold") || dest == null
                    || dest.x() != block.getX() + 0.5 || dest.y() != block.getY() + 1 || dest.z() != block.getZ() + 0.5
                    || OrderFixtures.pick(s.getPlayerList().getPlayers().getFirst()) != null)
                throw new AssertionError("The real world click should station only squad 2 on the selected block");
            return dest;
        });
        open(context, server, StrikePanel::open);
        return destination;
    }

    private record KitHead(int slot, String id, String person, String era) {}

    private static void verifyKitHeads(ClientGameTestContext context, TestServerContext server) {
        int pages = server.computeOnServer(s -> ((KitPanel) s.getPlayerList().getPlayers().getFirst().containerMenu).pages());
        var seen = new java.util.HashSet<String>();
        var periods = new java.util.HashMap<String, java.util.List<String>>();
        for (int page = 0; page < pages; page++) {
            var expected = server.computeOnServer(s -> {
                var panel = (KitPanel) s.getPlayerList().getPlayers().getFirst().containerMenu;
                var kits = Kits.list(s);
                var heads = new java.util.ArrayList<KitHead>();
                for (int slot = 0; slot < io.github.noncontextual.playerecho.ui.PanelClick.LIST; slot++) {
                    int index = PanelFixtures.kitAt(panel, slot);
                    if (index < 0 || !kits.get(index).isBuiltin()) continue;
                    String id = kits.get(index).builtin();
                    heads.add(new KitHead(slot, id, KitIcons.person(id), KitIcons.skinEra(id)));
                }
                return heads;
            });
            String pageLabel = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().containerMenu
                    .getSlot(KitPanel.PAGE).getItem().getHoverName().getString());
            context.waitFor(client -> client.screen instanceof ContainerScreen screen
                    && screen.getMenu().getSlot(KitPanel.PAGE).getItem().getHoverName().getString().equals(pageLabel));
            context.runOnClient(client -> {
                var handler = ((ContainerScreen) client.screen).getMenu();
                for (KitHead want : expected) {
                    if (!seen.add(want.id())) throw new AssertionError("duplicate client kit page entry " + want.id());
                    var stack = handler.getSlot(want.slot()).getItem();
                    if (want.person() == null) {
                        if (stack.is(Items.PLAYER_HEAD)) throw new AssertionError("troop / standard kit became a head: " + want.id());
                        continue;
                    }
                    var component = stack.get(DataComponents.PROFILE);
                    if (!stack.is(Items.PLAYER_HEAD) || component == null)
                        throw new AssertionError("client kit is not a profiled head: " + want.id());
                    var profile = component.partialProfile();
                    if (!want.person().equals(profile.name()) || !java.util.Objects.equals(want.era(), SkinBundle.era(profile)))
                        throw new AssertionError("wrong client head profile / era for " + want.id() + ": " + profile);
                    var lore = LoreAsserts.raw(stack);
                    String period = lore == null ? null : lore.lines().stream().map(net.minecraft.network.chat.Component::getString)
                            .filter(line -> line.startsWith("时期：")).findFirst().orElse(null);
                    if (period != null) {
                        // faction_kits §6.1；OR1126
                        var first = lore.lines().getFirst();
                        var style = first.getStyle();
                        if (!first.getString().equals(period) || style.getColor() == null
                                || style.getColor().getValue() != ChatFormatting.AQUA.getColor() || style.isItalic())
                            throw new AssertionError("client period must be the first lore line, aqua and non-italic: " + want.id() + " " + lore.lines().stream().map(net.minecraft.network.chat.Component::getString).toList());
                    }
                    periods.computeIfAbsent(want.person(), key -> new java.util.ArrayList<>()).add(period);
                }
            });
            capture(context, "25-kits-page-" + (page + 1), 0);
            for (KitHead head : expected) {
                if (head.id().equals("person:LettuceK.law_leader") || head.id().equals("person:LettuceK.cinder_captain"))
                    capture(context, "25-kits-lettuce-" + head.era(), head.slot());
            }
            if (page + 1 < pages) clientClick(context, KitPanel.NEXT);
        }
        for (String id : java.util.List.of("person:SpokeIsHere.null_leader", "person:JamatoP.null_leader", "person:LettuceK.law_leader", "person:Saparata.cinder_leader",
                "person:ClownPierce.nether_leader", "person:SpokeIsHere.law_war", "person:JamatoP.defeated", "person:LettuceK.cinder_captain", "person:Boosfer.kings_arc", "person:slicee.null"))
            if (!seen.contains(id)) throw new AssertionError("missing client kit " + id);
        for (var entry : periods.entrySet()) {
            if (entry.getValue().size() > 1 && (entry.getValue().contains(null)
                    || new java.util.HashSet<>(entry.getValue()).size() != entry.getValue().size()))
                throw new AssertionError("client kits of " + entry.getKey() + " need distinct period lines: " + entry.getValue());
        }
        System.out.println("CLIENT_KIT_HEADS pages=" + pages + " builtins=" + seen.size()
                + " personKits=" + periods.values().stream().mapToInt(java.util.List::size).sum());
    }

    private static int squadSlot(TestServerContext server, int squad) {
        return server.computeOnServer(s -> PanelFixtures.squadCellIndex(((SquadPanel) s.getPlayerList().getPlayers().getFirst().containerMenu), squad));
    }

    private static void requireLore(ClientGameTestContext context, int slot, String... expected) {
        context.runOnClient(client -> {
            var screen = (ContainerScreen) client.screen;
            var lore = LoreAsserts.raw(screen.getMenu().getSlot(slot).getItem());
            var lines = lore == null ? java.util.List.of() : lore.lines().stream().map(net.minecraft.network.chat.Component::getString).toList();
            for (String line : expected) if (!lines.contains(line))
                throw new AssertionError("Rendered slot " + slot + " is missing " + line + ", got " + lines);
        });
    }

    private static void requireName(ClientGameTestContext context, int slot, String expected) {
        context.runOnClient(client -> {
            var screen = (ContainerScreen) client.screen;
            String name = screen.getMenu().getSlot(slot).getItem().getHoverName().getString();
            if (!name.equals(expected)) throw new AssertionError("Rendered slot " + slot + " must read " + expected + ", got " + name);
        });
    }

    // 守则 16
    private static void requireCurrent(ClientGameTestContext context, int slot, String noun, String value) {
        context.runOnClient(client -> {
            var item = ((ContainerScreen) client.screen).getMenu().getSlot(slot).getItem();
            if (!LoreAsserts.title(item).equals(noun) || !value.equals(LoreAsserts.current(item)))
                throw new AssertionError("Rendered slot " + slot + " must read " + noun + " / 当前：" + value + ", got " + LoreAsserts.dump(item));
        });
    }

    private static void requireTitle(ClientGameTestContext context, String expected) {
        context.runOnClient(client -> {
            String title = client.screen.getTitle().getString();
            if (!title.equals(expected)) throw new AssertionError("Expected screen " + expected + ", got " + title);
        });
    }

    private static void open(ClientGameTestContext context, TestServerContext server, Consumer<ServerPlayer> action) {
        int id = server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            action.accept(player);
            return player.containerMenu.containerId;
        });
        context.waitFor(client -> client.player.containerMenu.containerId == id);
    }

    private static void capture(ClientGameTestContext context, String name, int slot) {
        context.waitForScreen(ContainerScreen.class);
        context.waitTicks(3);
        hover(context, name, slot);
    }

    private static void hover(ClientGameTestContext context, String name, int slot) {
        double[] point = context.computeOnClient(client -> {
            var screen = (ContainerScreen) client.screen;
            var handler = screen.getMenu();
            var cell = handler.getSlot(slot);
            var stack = cell.getItem();
            var lore = LoreAsserts.raw(stack);
            System.out.println("PANEL_VISUAL " + name + " title=" + screen.getTitle().getString() + " item=" + stack.getHoverName().getString()
                    + " glint=" + stack.hasFoil() + " lore=" + (lore == null ? "[]" : lore.lines().stream().map(net.minecraft.network.chat.Component::getString).toList()));
            double scale = client.getWindow().getGuiScale();
            return new double[]{((screen.width - 176) / 2.0 + cell.x + 8) * scale,
                    ((screen.height - (114 + handler.getRowCount() * 18)) / 2.0 + cell.y + 8) * scale};
        });
        context.getInput().setCursorPos(point[0], point[1]);
        context.waitTicks(2);
        System.out.println("PANEL_SCREENSHOT " + context.takeScreenshot(name));
    }

    private static void clientClick(ClientGameTestContext context, int slot) {
        clientClick(context, slot, 0);
    }

    private static void clientClick(ClientGameTestContext context, int slot, int button) {
        clientClick(context, slot, button, 0);
    }

    private static void clientClick(ClientGameTestContext context, int slot, int button, int modifiers) {
        hover(context, "before-click-" + slot, slot);
        if (modifiers == 0) context.getInput().pressMouse(button);
        else {
            // Fabric 4.3.5's pressMouse always sends modifiers=0; 1.21.11 reads Shift from the click event.
            context.runOnClient(client -> {
                var mouse = (MouseHandlerAccessor) client.mouseHandler;
                var input = new MouseButtonInfo(button, modifiers);
                mouse.invokeOnMouseButton(client.getWindow().handle(), input, GLFW.GLFW_PRESS);
                mouse.invokeOnMouseButton(client.getWindow().handle(), input, GLFW.GLFW_RELEASE);
            });
            context.waitTick();
        }
        context.waitTicks(2);
    }
}
