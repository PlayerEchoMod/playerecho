package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.TeamFriendlyFire;
import io.github.noncontextual.playerecho.world.ConfigurationScope;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import net.minecraft.world.scores.Scoreboard;

import static org.junit.jupiter.api.Assertions.*;

class TeamFriendlyFireTest {
    @AfterEach void reset() { TeamFriendlyFire.clear(); }
    private static JsonObject config(boolean enabled) {
        var root=new JsonObject();var dev=new JsonObject();dev.addProperty("friendlyFire",enabled);root.add("devSettings",dev);return root;
    }
    /** 作者 11-18「队内伤害默认开」：没存过 friendlyFire 的世界新建军队队伍允许友伤；存过的按存的值 */
    @Test void newArmyTeamsAllowFriendlyFireUnlessTheWorldSavedOff() {
        TeamFriendlyFire.load(new JsonObject());assertTrue(TeamFriendlyFire.armyDefault());
        TeamFriendlyFire.load(config(false));assertFalse(TeamFriendlyFire.armyDefault());
        TeamFriendlyFire.load(config(true));assertTrue(TeamFriendlyFire.armyDefault());
    }
    @Test void unconfiguredOldWorldRetainsMixedFlagsAndOnlyConfiguredPolicyApplies() {
        var board=new Scoreboard();var a=board.addPlayerTeam("a");var b=board.addPlayerTeam("b");
        a.setAllowFriendlyFire(true);b.setAllowFriendlyFire(false);
        TeamFriendlyFire.load(new JsonObject());TeamFriendlyFire.apply(board);
        assertTrue(a.isAllowFriendlyFire());assertFalse(b.isAllowFriendlyFire());
        assertEquals(TeamFriendlyFire.State.MIXED,TeamFriendlyFire.state(board));
        var dev=new JsonObject();TeamFriendlyFire.store(dev);assertFalse(dev.has("friendlyFire"));
        TeamFriendlyFire.load(config(false));TeamFriendlyFire.apply(board);
        assertEquals(TeamFriendlyFire.State.CLOSED,TeamFriendlyFire.state(board));
        TeamFriendlyFire.store(dev);assertFalse(dev.get("friendlyFire").getAsBoolean());
        TeamFriendlyFire.load(config(true));TeamFriendlyFire.apply(board);
        assertEquals(TeamFriendlyFire.State.OPEN,TeamFriendlyFire.state(board));
    }
    @Test void emptyBoardUsesSavedPolicyButOrdinaryClientBoardDoesNotInheritConstructorDefault() {
        var empty=new Scoreboard();
        TeamFriendlyFire.load(config(false));assertEquals(TeamFriendlyFire.State.CLOSED,TeamFriendlyFire.state(empty));
        assertNull(TeamFriendlyFire.defaultFor(empty));
        TeamFriendlyFire.load(new JsonObject());assertEquals(TeamFriendlyFire.State.OPEN,TeamFriendlyFire.state(empty));
        var saved=new JsonObject();TeamFriendlyFire.store(saved);assertFalse(saved.has("friendlyFire"));
    }
    @Test void malformedAndMissingSettingsClearPreviousWorldPolicy() {
        TeamFriendlyFire.load(config(false));
        var root=config(true);root.getAsJsonObject("devSettings").addProperty("friendlyFire","false");
        TeamFriendlyFire.load(root);var out=new JsonObject();TeamFriendlyFire.store(out);assertFalse(out.has("friendlyFire"));
        TeamFriendlyFire.load(config(false));TeamFriendlyFire.clear();TeamFriendlyFire.store(out);assertFalse(out.has("friendlyFire"));
    }
    @Test void optionalFlagFollowsExistingSharedAndIsolatedScope(@TempDir Path directory) throws Exception {
        var profile=directory.resolve("profile.json");var file=directory.resolve("world.json");
        ConfigurationScopeTest.isolate(profile);
        var local=config(false);var scope=new ConfigurationScope(profile,local);
        var shared=scope.toggle(local,file);
        assertFalse(shared.getAsJsonObject("devSettings").get("friendlyFire").getAsBoolean());
        shared.getAsJsonObject("devSettings").addProperty("friendlyFire",true);scope.persist(shared,file);
        var other=config(false);var otherScope=new ConfigurationScope(profile,other);
        assertTrue(otherScope.shared());assertTrue(other.getAsJsonObject("devSettings").get("friendlyFire").getAsBoolean());
        var restored=scope.toggle(shared,file);
        assertFalse(restored.getAsJsonObject("devSettings").get("friendlyFire").getAsBoolean());
        var legacy=new JsonObject();new ConfigurationScope(profile,legacy);
        assertFalse(legacy.has("devSettings"));
    }
}
