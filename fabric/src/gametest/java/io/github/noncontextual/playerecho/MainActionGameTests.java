package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.world.TargetKind;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;

public class MainActionGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_main_deploy", structure = "fakesoldiers-gametest:arena", maxTicks = 120)
    public void acMainDeploymentSkipsParameters(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_main_deploy", (player, tick) -> {
            if (tick < 3) return false;
            var settings = NullStrike.settings(player);
            // deploy_1206 B3：珍珠 / 隐身左键 = 上一次；没有上一次时只说原因（有上一次的情形见 SavedDeployGameTests）
            // 守则 15（作者 11-17）：提示 =「不可用：」+ 原因，悬停第一行与动作栏同一句
            for (var t : new StrikeSettings.Transport[]{StrikeSettings.Transport.STEALTH, StrikeSettings.Transport.PEARL}) {
                settings.transport = t;
                StrikePanel.open(player);
                String why = StrikePanel.unavailable(t == StrikeSettings.Transport.PEARL ? "还没有上一次的珍珠编队，右键绑定投送竿" : "还没有上一次的号角分配，右键分配");
                var tip = PanelGameTests.tooltip(GtFixtures.panel(player).getSlot(StrikePanel.DEPLOY_CELL).getItem());
                String first = tip.size() > 1 ? tip.get(1) : "";
                ctx.assertTrue(first.equals(why), t + " deploy hover first line is the reason: " + first);
                int said = LeaderNotify.pending(player).size();
                tap(player, StrikePanel.Control.DEPLOY, 0);
                var bar = LeaderNotify.pending(player).subList(said, LeaderNotify.pending(player).size());
                ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.MAIN && bar.contains(why),
                        t + " left click without a last deploy only states why, without opening a selector or binding: " + bar);
                player.closeContainer();
            }
            settings.transport = StrikeSettings.Transport.GATE;
            StrikePanel.open(player);
            tap(player, StrikePanel.Control.DEPLOY, 0);
            ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "no gate refuses deployment without opening parameter editing");
            tap(player, StrikePanel.Control.DEPLOY, 1);
            ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.DEPLOYMENT, "blocked action still allows right-click editing");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_main_editors", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void acMainEditorsSaveWithoutActing(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_main_edit", (player, tick) -> {
            if (tick < 3) return false;
            var settings = NullStrike.settings(player);
            int count = NullArmy.count();
            Object gate = NullStrike.job, cannon = WitherCannon.last;
            String settled = DeploymentFixtures.lastSettled(player.getUUID());
            var entries = new StrikePanel.Control[]{StrikePanel.Control.GATE, StrikePanel.Control.DEPLOY};
            var views = new StrikePanel.View[]{StrikePanel.View.PORTAL, StrikePanel.View.DEPLOYMENT};
            var fields = new StrikePanel.Control[]{StrikePanel.Control.GATES, StrikePanel.Control.DEPLOY_MODE};
            var confirm = new StrikePanel.Control[]{StrikePanel.Control.GATE_RUN, StrikePanel.Control.DEPLOY_RUN};
            StrikePanel.open(player);
            for (int i = 0; i < entries.length; i++) {
                // OR1126 H3；守则 3
                if (entries[i] == StrikePanel.Control.GATE) {
                    tap(player, entries[i], 1);
                    ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.MAIN && NullStrike.job == gate, "right click on the gate cell does nothing");
                }
                tap(player, entries[i], entries[i] == StrikePanel.Control.GATE ? 0 : 1);
                ctx.assertTrue(GtFixtures.panel(player).view() == views[i], "the editor click opens " + views[i] + " for " + entries[i]);
                tap(player, fields[i], 0);
                tap(player, confirm[i], 0);
                ctx.assertTrue(GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "saving returns to main");
                ctx.assertTrue(NullArmy.count() == count && NullStrike.job == gate && WitherCannon.last == cannon
                        && java.util.Objects.equals(settled, DeploymentFixtures.lastSettled(player.getUUID())), "saving must never act or create a generation commit");
            }
            int saved = settings.count(NullArmy.Rank.SOLDIER);
            tap(player, StrikePanel.Control.STAGE, 1);
            tap(player, StrikePanel.Control.SOLDIERS, 0);
            tap(player, StrikePanel.Control.BACK, 0);
            ctx.assertTrue(settings.count(NullArmy.Rank.SOLDIER) == saved, "back discards editing");
            tap(player, StrikePanel.Control.STAGE, 1);
            tap(player, StrikePanel.Control.SOLDIERS, 0);
            LeaderPanelGameTests.rejectWorldWrites(ctx, () -> tap(player, StrikePanel.Control.STAGE_RUN, 0));
            ctx.assertTrue(settings.count(NullArmy.Rank.SOLDIER) == saved && GtFixtures.panel(player).view() == StrikePanel.View.ARMY && NullArmy.count() == count
                    && java.util.Objects.equals(settled, DeploymentFixtures.lastSettled(player.getUUID())),
                    "failed generation submission preserves the old shortcut and does not spawn");
            player.closeContainer();
            StrikePanel.open(player);
            ctx.assertTrue(java.util.Arrays.stream(PanelFixtures.layout(StrikePanel.View.MAIN)).noneMatch(c -> c == StrikePanel.Control.QUICK_CEASEFIRE), "no duplicate ceasefire shortcut");
            return true;
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_main_actions", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void acMainLeftClicksReallyAct(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_main_act", (player, tick) -> {
            if (tick < 3) return false;
            var settings = NullStrike.settings(player);
            settings.kind = TargetKind.SELF;
            settings.gates = settings.layers = 1;
            settings.cannon.kind = TargetKind.SELF;
            settings.cannon.counts.put(settings.cannon.pattern, 1);
            settings.clearGeneration();
            StrikePanel.open(player);
            int before = NullArmy.count();
            tap(player, StrikePanel.Control.STAGE, 0);
            ctx.assertTrue(NullArmy.count() == before && GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "empty generation refuses without opening editor");
            // 作者 11-15（restock_gates_auto_1115 二）：主面板地狱门格只进地狱门页，开关在页上的批次格（取代「左键直接开 / 关」）
            tap(player, StrikePanel.Control.GATE, 0);
            ctx.assertTrue(NullStrike.job == null && GtFixtures.panel(player).view() == StrikePanel.View.PORTAL, "left click on the main gate cell opens the gate page and does not open a gate");
            tap(player, StrikePanel.Control.GATE_BATCH, 0);
            ctx.assertTrue(NullStrike.job != null && GtFixtures.panel(player).view() == StrikePanel.View.PORTAL, "the batch cell opens a real gate job");
            Object gate = NullStrike.job;
            tap(player, StrikePanel.Control.BACK, 0);
            tap(player, StrikePanel.Control.GATE, 1);
            ctx.assertTrue(NullStrike.job == gate && GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "right click on the gate cell does nothing while a gate is open");
            tap(player, StrikePanel.Control.GATE, 0);
            ctx.assertTrue(NullStrike.job == gate && GtFixtures.panel(player).view() == StrikePanel.View.PORTAL, "left click on an open gate opens the page without closing");
            tap(player, StrikePanel.Control.GATE_BATCH, 0);
            ctx.assertTrue(NullStrike.job == null, "the lit batch cell closes that gate");
            tap(player, StrikePanel.Control.BACK, 0);
            Object cannon = WitherCannon.last;
            tap(player, StrikePanel.Control.CANNON, 0);
            ctx.assertTrue(WitherCannon.last != cannon && WitherCannon.last.fired == 1 && GtFixtures.panel(player).view() == StrikePanel.View.MAIN, "left click really fires one configured warhead");
            settings.setCount(NullArmy.Rank.SOLDIER, 1);
            StrikePanel.open(player);
            var p = GtFixtures.panel(player);
            int slot = PanelFixtures.slot(StrikePanel.View.MAIN, StrikePanel.Control.STAGE);
            p.clicked(slot, 0, ClickType.SWAP, player);
            p.clicked(slot, 1, ClickType.THROW, player);
            ctx.assertTrue(NullArmy.count() == before, "number/drop keys cannot act");
            String settled = DeploymentFixtures.lastSettled(player.getUUID());
            tap(player, StrikePanel.Control.STAGE, 0);
            ctx.assertTrue(NullArmy.count() == before + 1 && !java.util.Objects.equals(settled, DeploymentFixtures.lastSettled(player.getUUID())), "left click generates exactly the configured real unit");
            return true;
        });
    }

    private static void tap(ServerPlayer player, StrikePanel.Control control, int button) {
        var panel = GtFixtures.panel(player);
        panel.clicked(PanelFixtures.slot(panel.view(), control), button, ClickType.PICKUP, player);
    }
}
