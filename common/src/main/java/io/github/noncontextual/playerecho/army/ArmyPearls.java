package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;

public final class ArmyPearls {
    private ArmyPearls() {}

    public static PearlDeployment.PearlRoster roster() {
        return new PearlDeployment.PearlRoster() {
            @Override public UUID leader(String army) {
                LeaderArmy selected = LeaderArmy.byId(army);
                return selected == null ? null : selected.leader;
            }

            @Override public boolean carriesToken(ServerPlayer player, String army) { return Tokens.carries(player, army); }

            @Override public boolean refusesUse(ServerPlayer player, String army) {
                return ArmyWeapons.refuse(player, LeaderArmy.of(army), FactionDefs.Feature.PEARL_ORBITAL);
            }

            @Override public boolean canLaunch(String army) {
                LeaderArmy selected = LeaderArmy.byId(army);
                return selected != null && selected.era().has(FactionDefs.Feature.PEARL_ORBITAL);
            }

            @Override public Set<String> staged(String army, Set<Integer> squads) { return NullArmy.stagedIn(LeaderArmy.of(army), squads); }

            @Override public BotUnit named(String name) { return NullArmy.units().get(name); }

            @Override public String life(String name) { return NullArmy.life(name); }

            @Override public boolean crew(UUID player) { return NullCrew.has(player); }

            @Override public String crewName(UUID player) { return NullCrew.name(player); }

            @Override public void notify(ServerPlayer player, String message) { LeaderNotify.actionBar(player, message); }
        };
    }
}
