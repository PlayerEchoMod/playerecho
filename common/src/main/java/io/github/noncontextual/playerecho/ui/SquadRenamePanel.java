package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.world.WorldState;
import java.util.Objects;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;

public final class SquadRenamePanel extends NameInputPanel {
    private SquadRenamePanel(int id, Inventory inventory, ServerPlayer viewer, Squad squad) {
        super(id, inventory, viewer, squad.name == null ? squad.spaced() : squad.name, Squad::validName,
                authorized(viewer, squad.no, squad.identity),
                named(viewer, squad.no, squad.name), () -> SquadPanel.openMembers(viewer, squad.no));
    }

    private static java.util.function.Predicate<net.minecraft.world.entity.player.Player> authorized(ServerPlayer viewer, int number, String identity) {
        return p -> identity.equals(StrikePanel.army(viewer).squads[number].identity)
                && LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(viewer)).contains(StrikePanel.faction(viewer));
    }

    public static boolean open(ServerPlayer p, int number) {
        LeaderArmy army = StrikePanel.army(p);
        if (number < 1 || number > Squad.NUMBERED || SquadOps.empty(army, SquadOps.roster(army), number)) return false;
        p.openMenu(new SimpleMenuProvider((id, inventory, player) ->
                new SquadRenamePanel(id, inventory, p, army.squads[number]), Component.literal(PanelTitle.SQUAD_RENAME)));
        return true;
    }

    private static java.util.function.Consumer<String> named(ServerPlayer viewer, int number, String original) {
        return name -> {
            if (PanelClick.stale(viewer)) return;
            Squad squad = StrikePanel.army(viewer).squads[number];
            if (!Objects.equals(squad.name, original)) {
                LeaderNotify.actionBar(viewer, "队名已更新，请重新打开编队命名");
                SquadPanel.openMembers(viewer, number);
                return;
            }
            if (!WorldState.saveEdit(() -> squad.name = name.equals(squad.spaced()) ? null : name, () -> {
                squad.name = original;
                LeaderArmy.resync();
            })) {
                LeaderNotify.actionBar(viewer, "队名保存失败，已保留原名");
                return;
            }
            LeaderNotify.actionBar(viewer, "编队已命名：" + squad.displayName());
            SquadPanel.openMembers(viewer, number);
        };
    }
}
