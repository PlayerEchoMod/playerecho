package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.DevFixtures;
import io.github.noncontextual.playerecho.ui.DeployShortcut;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeployShortcutTest {
    @AfterEach void resetArmies() { LeaderArmy.clearAll(); }

    @Test void roundTripKeepsExplicitSquadIdentities() {
        var scope = new DeployShortcut.Scope(Map.of(1, "first-life", 3, "third-life", 71, "high-life"));
        assertEquals(scope, DevFixtures.parse(DeployShortcut.json(scope)));
        // 11-11 前的存档行带 rod 字段：照常读出编队，rod 不再使用
        var old = DeployShortcut.json(scope); old.addProperty("rod", "rod-id");
        assertEquals(scope, DevFixtures.parse(old));
        assertEquals(SquadScope.of(Set.of(1, 3, 71)), scope.selection());
        var all = java.util.stream.IntStream.range(0, Squad.COUNT).boxed().collect(java.util.stream.Collectors.toMap(n -> n, n -> "life"));
        assertTrue(DevFixtures.label(new DeployShortcut.Scope(all)).length() < 60, "a full roster needs a compact scope summary");
    }

    @Test void malformedScopeNeverFallsBackToAllOrAPartialSubset() {
        var json = DeployShortcut.json(new DeployShortcut.Scope(Map.of(1, "first-life")));
        json.getAsJsonObject("squads").addProperty("bad", "other-life");
        assertNull(DevFixtures.parse(json));
        json.getAsJsonObject("squads").remove("bad");
        json.getAsJsonObject("squads").addProperty(String.valueOf(Squad.COUNT), "outside");
        assertNull(DevFixtures.parse(json));
        assertNull(DevFixtures.parse(new JsonObject()));
    }

    @Test void retiredPersonPoolRequiresExplicitReselection() {
        LeaderArmy army = LeaderArmy.nul();
        int slicee = Squad.personPool("slicee");
        var old = new DeployShortcut.Scope(Map.of(Squad.SPECIAL, army.squads[Squad.SPECIAL].identity, 1, army.squads[1].identity));
        assertEquals(old, DevFixtures.parse(DeployShortcut.json(old)));
        assertFalse(DeployShortcut.validScope(army, old));
        assertTrue(DeployShortcut.validScope(army, DeployShortcut.capture(army, Set.of(slicee, 1))));
        assertFalse(DeployShortcut.validScope(LeaderArmy.of("law"), new DeployShortcut.Scope(Map.of(slicee, army.squads[slicee].identity))));
        int wemmbu = Squad.auxiliaryPool("wemmbu");
        var oldAux = new DeployShortcut.Scope(Map.of(Squad.AUXILIARIES, army.squads[Squad.AUXILIARIES].identity));
        assertFalse(DeployShortcut.validScope(army, DevFixtures.parse(DeployShortcut.json(oldAux))));
        assertTrue(DeployShortcut.validScope(army, DeployShortcut.capture(army, Set.of(wemmbu))));
    }

    @Test void worldScopesAreNeverExportedAsPortablePreferences() {
        var world = new JsonObject();
        world.add(DeployShortcut.KEY, DeployShortcut.json(new DeployShortcut.Scope(Map.of(1, "world-A-life"))));
        assertFalse(ConfigProjection.extract(world).has(DeployShortcut.KEY));
    }
}
