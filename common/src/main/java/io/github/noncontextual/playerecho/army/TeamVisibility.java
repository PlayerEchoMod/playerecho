package io.github.noncontextual.playerecho.army;

import net.minecraft.world.scores.Scoreboard;

/** Loaded team flags override constructor defaults; apply defaults once when a server starts. */
public final class TeamVisibility {
    private TeamVisibility() {}

    public static void applyDefaults(Scoreboard scoreboard) {
        for (var team : scoreboard.getPlayerTeams())
            if (team.canSeeFriendlyInvisibles()) team.setSeeFriendlyInvisibles(false);
    }
}
