package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Squad;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;

/** A squad skill: choose scope and its on/off value together, then apply once. */
final class TotemRecallPanel {
    private TotemRecallPanel() {}

    static boolean picking(SquadPanel.Ui u) {
        return u.pending != null && u.pending.kind().equals("totem-recall");
    }

    static void open(ServerPlayer player) {
        if (!LeaderDispatcher.armies(LeaderDispatcher.Issuer.of(player)).contains(StrikePanel.faction(player))) {
            player.closeContainer();
            return;
        }
        var army = StrikePanel.army(player);
        Map<Integer, String> identities = new LinkedHashMap<>();
        for (var squad : army.squads) identities.put(squad.no, squad.identity);
        SquadPanel.ui(player).totemRecall = true;
        SquadPanel.openPick(player, new SquadPanel.Pending("totem-recall", "", "滞留图腾", picked -> {
            Map<Integer, String> scope = new LinkedHashMap<>();
            for (int n : Squad.ordered(picked.squads())) scope.put(n, identities.get(n));
            boolean enabled = SquadPanel.ui(player).totemRecall;
            if (!SquadOrders.applyTotemRecall(player, scope, enabled)) return;
            LeaderNotify.actionBar(player, "滞留图腾：" + SquadOrders.recallLabel(enabled));
            StrikePanel.openView(player, StrikePanel.View.MAIN);
        }, () -> StrikePanel.openView(player, StrikePanel.View.MAIN)));
    }
}
