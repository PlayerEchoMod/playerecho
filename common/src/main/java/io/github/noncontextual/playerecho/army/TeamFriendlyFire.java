package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.world.scores.Scoreboard;

/** Optional saved policy; an unconfigured world keeps each team's existing vanilla flag. */
public final class TeamFriendlyFire {
    private static Boolean override;
    private TeamFriendlyFire() {}

    public enum State {
        OPEN("开"), CLOSED("关"), MIXED("部分开启");
        public final String label;
        State(String label) { this.label=label; }
    }

    public static void clear() { override=null; }
    /** A new army team: the saved policy, else open (owner 11-18: friendly fire on by default). Existing teams keep their saved flag. */
    public static final boolean DEFAULT_OPEN = true;
    public static boolean armyDefault() { return override==null?DEFAULT_OPEN:override; }
    public static void load(JsonObject root) {
        clear();
        if(root.get("devSettings") instanceof JsonObject settings
                &&settings.get("friendlyFire") instanceof JsonPrimitive flag&&flag.isBoolean())override=flag.getAsBoolean();
    }
    public static void store(JsonObject settings) {
        if(override==null)settings.remove("friendlyFire");else settings.addProperty("friendlyFire",override);
    }
    /** Client/standalone scoreboards must not inherit the integrated server's configuration. */
    public static Boolean defaultFor(Scoreboard scoreboard) {
        return scoreboard instanceof ServerScoreboard?override:null;
    }
    public static State state(Scoreboard scoreboard) {
        boolean open=false,closed=false;
        for(var team:scoreboard.getPlayerTeams()) {
            if(team.isAllowFriendlyFire())open=true;else closed=true;
            if(open&&closed)return State.MIXED;
        }
        return open?State.OPEN:closed?State.CLOSED:armyDefault()?State.OPEN:State.CLOSED;
    }
    public static void apply(Scoreboard scoreboard) {
        if(override!=null)for(var team:scoreboard.getPlayerTeams())
            if(team.isAllowFriendlyFire()!=override)team.setAllowFriendlyFire(override);
    }
    public static String toggle(MinecraftServer server) {
        Boolean previous=override;
        override=state(server.getScoreboard())==State.CLOSED;
        if(!WorldState.saveOrRestore("devSettings", ()->override=previous)) {
            return "保存失败，队内伤害未切换";
        }
        apply(server.getScoreboard());
        return "队内伤害："+state(server.getScoreboard()).label;
    }
}
