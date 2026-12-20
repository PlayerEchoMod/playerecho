package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import java.util.List;

public class MovementRowGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_move_row", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void acMovementRowAndParameterOrdering(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_move_row", (player, tick) -> {
            if (tick < 3) return false;
            var army = LeaderArmy.nul(); var one = army.squads[1]; var two = army.squads[2];
            var oldOne = one.json(); var oldTwo = two.json();
            try {
                var template = new Squad.Binding(player.getUUID(), new SquadTemplates.Template("移动行", java.util.List.of(Position.bot(io.github.noncontextual.playerecho.army.TroopFixture.of("null", "soldier").bot, 1))));
                one.template = two.template = template;
                one.state = two.state = new UnitOrders.State("active", new UnitOrders.Order("follow", null, null, 0), null);
                StrikePanel.open(player);
                var layout = PanelFixtures.layout(StrikePanel.View.MAIN);
                for (int i = 0; i < 9; i++) ctx.assertTrue(StrikePanel.movementId(layout[i]) == null, "first row contains no movement actions");
                for (int i = 0; i < StrikePanel.MOVEMENT_CONTROLS.length; i++) {
                    var c = StrikePanel.MOVEMENT_CONTROLS[i];
                    // 面板整理（作者 11-15）：移动命令在第 5 行
                    ctx.assertTrue(layout[StrikePanel.MOVE_CELL + i] == c && GtFixtures.panel(player).getSlot(StrikePanel.MOVE_CELL + i).getItem().getHoverName().getString().startsWith("移动命令："), "all movement titles occupy the movement row");
                    var before = player.containerMenu;
                    tap(player, c, 1);
                    ctx.assertTrue(player.containerMenu == before && OrderFixtures.pick(player) == null, "movement right click is inert");
                }
                tap(player, StrikePanel.Control.MOVE_AREA, 0);
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                choose(player, 1);
                ctx.assertTrue(one.state.standing().type().equals("stand") && two.state.standing().type().equals("follow"), "parameterless stand changes only confirmed squad");
                tap(player, StrikePanel.Control.MOVE_FOLLOW, 0);
                ctx.assertTrue(player.containerMenu instanceof LeaderChoices && one.state.standing().type().equals("stand"), "follow selects its target before squads");
                player.containerMenu.clicked(GtFixtures.choice(player, 0), 0, ClickType.PICKUP, player);
                choose(player, 1);
                ctx.assertTrue(one.state.standing().type().equals("follow"), "follow applies after selecting target and squad");
                for (String id : List.of("hold", "free", "patrol")) {
                    LeaderClick.clear(); // Each case starts with a fresh independent world gesture.
                    var before = one.state; var other = two.state;
                    tap(player, PanelFixtures.movementControl(id), 0);
                    boolean area = !id.equals("patrol");
                    if (area) player.containerMenu.clicked(GtFixtures.choice(player, PanelFixtures.areaChoice(id)), 0, ClickType.PICKUP, player);
                    ctx.assertTrue(player.containerMenu instanceof SquadPanel && OrderFixtures.pick(player) == null, "world-interaction commands select squads first: " + id);
                    choose(player, 1);
                    ctx.assertTrue(OrderFixtures.pick(player) != null && OrderFixtures.pick(player).order.equals(area ? "area" : id) && one.state.equals(before), "squad confirmation only begins world input: " + id);
                    if (id.equals("patrol")) {
                        LeaderClick.attackBlock(player, ctx.absolutePos(new BlockPos(15, 0, 15)));
                        ctx.assertTrue(one.state.equals(before) && OrderFixtures.pick(player).route.size() == 1, "unfinished route does not apply");
                        StrikePanel.open(player);
                        ctx.assertTrue(OrderFixtures.pick(player) == null && one.state.equals(before), "reopening the panel cancels the unfinished route");
                    } else {
                        LeaderClick.attackBlock(player, ctx.absolutePos(new BlockPos(14, 0, 14)));
                        ctx.assertTrue(one.state.standing().type().equals(id) && one.state.standing().dest() != null && OrderFixtures.pick(player) == null,
                                "actual world point applies only after squad confirmation: " + id);
                        StrikePanel.open(player);
                    }
                    ctx.assertTrue(two.state.equals(other), "unselected squad unchanged: " + id);
                }
                return true;
            } finally {
                one.read(oldOne); two.read(oldTwo);
                LeaderClick.clear(); WorldState.save();
            }
        });
    }

    private static void tap(ServerPlayer p, StrikePanel.Control c, int button) {
        var panel = GtFixtures.panel(p); panel.clicked(PanelFixtures.slot(panel.view(), c), button, ClickType.PICKUP, p);
    }
    private static void choose(ServerPlayer p, int squad) {
        var pick = (SquadPanel) p.containerMenu;
        pick.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, p);
        pick.clicked(PanelFixtures.squadCellIndex(pick, squad), 0, ClickType.PICKUP, p);
        pick.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
    }
}
