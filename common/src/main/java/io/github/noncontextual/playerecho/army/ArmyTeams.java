package io.github.noncontextual.playerecho.army;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;

import java.util.UUID;

public final class ArmyTeams {
    private ArmyTeams() {}

    public static final String TEAM = "sr_army";

    /** 军队的记分板队伍名：NULL 军是 sr_army（同改前），别的军队是 sr_army_&lt;军队 id&gt; */
    public static String teamName(String army) {
        return army == null || "null".equals(army) ? TEAM : TEAM + "_" + army;
    }

    /** 这支军队的记分板队伍（没有就建）：友伤按 TeamFriendlyFire.armyDefault；不设颜色（W2-2） */
    public static PlayerTeam armyTeam(MinecraftServer server, String army) {
        ServerScoreboard sb = server.getScoreboard();
        String name = teamName(army);
        PlayerTeam team = sb.getPlayerTeam(name);
        if (team == null) {
            team = sb.addPlayerTeam(name);
            team.setAllowFriendlyFire(TeamFriendlyFire.armyDefault());
        }
        return team;
    }

    /** 这个队伍是不是本模组给军队建的（sr_army / sr_army_&lt;军队 id&gt;）；别的都当地图队伍，不动 */
    public static boolean armyTeam(PlayerTeam team) {
        return team.getName().equals(TEAM) || team.getName().startsWith(TEAM + "_");
    }

    static void joinOwnerTeam(MinecraftServer server, String holder, UUID owner) {
        joinOwnerTeam(server, holder, owner, "null");
    }

    static void joinOwnerTeam(MinecraftServer server, String holder, UUID owner, String army) {
        Player o = owner == null ? null : server.getPlayerList().getPlayer(owner);
        PlayerTeam team = o != null && o.getTeam() != null ? o.getTeam() : armyTeam(server, army);
        server.getScoreboard().addPlayerToTeam(holder, team);
    }
}
