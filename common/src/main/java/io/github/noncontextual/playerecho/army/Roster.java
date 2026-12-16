package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.server.level.ServerPlayer;

import java.util.Arrays;
import java.util.List;

public record Roster(FactionDefs.Era era, boolean unrestricted) {
    public static Roster of(LeaderArmy army, ServerPlayer viewer) {
        return forViewer(army, viewer == null ? null : viewer.getUUID(),
                viewer != null && FactionDefs.personalArmy(army.faction) && Tokens.carries(viewer, army.faction));
    }

    static Roster forViewer(LeaderArmy army, java.util.UUID viewer, boolean carries) {
        return new Roster(army.era(), carries && viewer != null && FactionDefs.personalOwner(army.faction, viewer));
    }

    public List<UnitRank> ranks() {
        return Arrays.stream(NullArmy.Rank.roster(era.faction()))
                .filter(rank -> unrestricted || era.hasRank(rank.key)).toList();
    }

    public static io.github.noncontextual.playerecho.brain.data.ResolvedProfile resolved(String profile) {
        return io.github.noncontextual.playerecho.unit.UnitSpec.Profile.parse(profile).resolve();
    }
}
