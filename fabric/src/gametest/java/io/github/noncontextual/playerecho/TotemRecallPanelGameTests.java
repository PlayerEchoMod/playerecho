package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import java.util.List;

public class TotemRecallPanelGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_totem_recall_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void skillBesideCannonWithScopeAndInlineSwitch(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_recall_panel", (p, tick) -> {
            if (tick < 3) return false;
            var army = LeaderArmy.nul();
            var saved = army.file.json();
            try {
                var template = new Squad.Binding(p.getUUID(), new SquadTemplates.Template("技能范围", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                army.squads[1].template = army.squads[2].template = template;
                for (var squad : army.squads) squad.totemRecall = false;
                ctx.assertTrue(WorldState.save(), "establish saved off state");
                // Spoke 时期的滞留图腾要开发者面板打开（作者 11-15）
                io.github.noncontextual.playerecho.ui.GtDev.restoreDevAbilities(java.util.Set.of("totemRecall"));
                StrikePanel.open(p);
                var main = p.containerMenu;
                ctx.assertTrue(StrikePanel.TOTEM_RECALL_CELL == StrikePanel.CANNON_CELL + 1
                        && main.getSlot(StrikePanel.TOTEM_RECALL_CELL).getItem().getHoverName().getString().equals("滞留图腾"), "skill is immediately right of the cannon");
                main.clicked(StrikePanel.TOTEM_RECALL_CELL, 1, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu == main, "no right-click editor");
                enter(p);
                var picker = (SquadPanel) p.containerMenu;
                picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, p);
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu == picker && !army.squads[1].totemRecall, "empty confirmation does nothing");
                picker.clicked(SquadPanel.RECALL_MODE, 1, ClickType.PICKUP, p);
                ctx.assertTrue(SquadPanel.ui(p).totemRecall, "right click cannot alter the inline switch");
                choose(p, 1);
                ctx.assertTrue(picker.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals("开启滞留图腾")
                        && LoreAsserts.text(picker.getSlot(SquadPanel.CONFIRM).getItem()).contains("第1队") && !army.squads[1].totemRecall,
                        "confirmation shows the actual operation and selected squad before applying");
                picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(army.squads[1].totemRecall && !army.squads[2].totemRecall, "enable only the confirmed squad");
                ctx.assertTrue(WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null").toString().contains("\"totemRecall\":true"), "skill is persisted");
                enter(p);
                choose(p, 1);
                p.containerMenu.clicked(SquadPanel.RECALL_MODE, 0, ClickType.PICKUP, p);
                ctx.assertTrue(army.squads[1].totemRecall && p.containerMenu.getSlot(SquadPanel.CONFIRM).getItem().getHoverName().getString().equals("关闭滞留图腾"), "switch changes only the draft");
                p.containerMenu.clicked(SquadPanel.BACK6, 0, ClickType.PICKUP, p);
                ctx.assertTrue(army.squads[1].totemRecall, "back discards the off draft");
                enter(p);
                choose(p, 1);
                ctx.assertTrue(SquadPanel.ui(p).totemRecall, "new entry starts with enable, not the abandoned off draft");
                p.containerMenu.clicked(SquadPanel.RECALL_MODE, 0, ClickType.PICKUP, p);
                var multi = (SquadPanel) p.containerMenu;
                multi.clicked(PanelFixtures.squadCellIndex(multi, 2), 0, ClickType.PICKUP, p);
                var failed = p.containerMenu;
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> failed.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p));
                ctx.assertTrue(army.squads[1].totemRecall && !army.squads[2].totemRecall && p.containerMenu == failed,
                        "failed save restores the different prior states of every selected squad and keeps the draft open");
                failed.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(!army.squads[1].totemRecall, "confirmed off is saved");
                enter(p);
                choose(p, Squad.POOL_WRAITH);
                p.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(p.containerMenu instanceof SquadPanel && !army.squads[Squad.POOL_WRAITH].totemRecall, "Wraith-only scope cannot enable the skill");
                StrikePanel.open(p);
                enter(p);
                var all = p.containerMenu;
                all.clicked(SquadPanel.OWNED_ALL, 0, ClickType.PICKUP, p);
                all.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(army.squads[1].totemRecall && army.squads[2].totemRecall && !army.squads[Squad.POOL_WRAITH].totemRecall, "all selects visible squads and excludes the Wraith pool");
                enter(p);
                choose(p, 1);
                var oldIdentity = army.squads[1].identity;
                army.squads[1].reset();
                ctx.assertTrue(!oldIdentity.equals(army.squads[1].identity), "fixture replaces the selected squad identity");
                p.containerMenu.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
                ctx.assertTrue(!army.squads[1].totemRecall && p.containerMenu == p.inventoryMenu, "expired selection cannot affect the replacement squad");
                return true;
            } finally {
                army.file.read(saved);
                WorldState.save();
            }
        });
    }

    private static void enter(ServerPlayer p) {
        p.containerMenu.clicked(StrikePanel.TOTEM_RECALL_CELL, 0, ClickType.PICKUP, p);
    }

    private static void choose(ServerPlayer p, int squad) {
        var picker = (SquadPanel) p.containerMenu;
        picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, p);
        picker.clicked(PanelFixtures.squadCellIndex(picker, squad), 0, ClickType.PICKUP, p);
    }
}
