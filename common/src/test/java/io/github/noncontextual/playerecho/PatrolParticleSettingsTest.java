package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.UxSettings;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.world.ConfigurationScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class PatrolParticleSettingsTest {
    @TempDir Path dir;
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test void oldMissingAndBadValuesKeepVisibleDefaultPerRecipient() {
        assertTrue(UxSettings.patrolParticles(new JsonObject(), A));
        JsonElement[] invalid = {JsonNull.INSTANCE, new JsonArray(), new JsonObject(), new JsonPrimitive(0), new JsonPrimitive("false")};
        for (var value : invalid) {
            var root = new JsonObject(); var ux = new JsonObject(); var preferences = new JsonObject();
            preferences.add(A.toString(), value); preferences.addProperty(B.toString(), false);
            ux.add("patrolParticles", preferences); root.add("ux", ux);
            assertTrue(UxSettings.patrolParticles(root, A));
            assertFalse(UxSettings.patrolParticles(root, B));
        }
    }

    @Test void actualUxStoreAndJsonReloadPreserveOnlyThisRecipientsChoice() {
        var root = new JsonObject();
        UxSettings.patrolParticles(root, A, false);
        assertFalse(UxSettings.patrolParticles(root, A)); assertTrue(UxSettings.patrolParticles(root, B));
        UxSettings.store(root);
        var loaded = JsonParser.parseString(root.toString()).getAsJsonObject();
        assertFalse(UxSettings.patrolParticles(loaded, A)); assertTrue(UxSettings.patrolParticles(loaded, B));
        UxSettings.patrolParticles(loaded, B, false); UxSettings.patrolParticles(loaded, A, true);
        UxSettings.store(loaded);
        assertTrue(UxSettings.patrolParticles(loaded, A)); assertFalse(UxSettings.patrolParticles(loaded, B));
        assertFalse(loaded.getAsJsonObject("ux").getAsJsonObject("patrolParticles").has(A.toString()));
    }

    @Test void existingUxProjectionSharesChoicesButNotWorldIdentity() {
        var source = new JsonObject(); source.addProperty("totemId", "source-world");
        UxSettings.patrolParticles(source, A, false);
        var projected = ConfigProjection.extract(source);
        assertFalse(projected.toString().contains("source-world"));
        var destination = new JsonObject(); destination.addProperty("totemId", "destination-world");
        ConfigProjection.apply(projected, destination);
        assertFalse(UxSettings.patrolParticles(destination, A)); assertTrue(UxSettings.patrolParticles(destination, B));
        assertEquals("destination-world", destination.get("totemId").getAsString());
    }

    @Test void sharedLoadAndIsolatedRestoreUseTheExistingConfigurationScope() throws Exception {
        var a = new JsonObject(); UxSettings.patrolParticles(a, A, false);
        Path profile = dir.resolve("profile.json"), aFile = dir.resolve("a.json"), bFile = dir.resolve("b.json");
        ConfigurationScopeTest.isolate(profile);
        var first = new ConfigurationScope(profile, a);
        assertFalse(first.shared()); a = first.toggle(a, aFile); first.persist(a, aFile);
        var b = new JsonObject(); b.addProperty("totemId", "world-b");
        var second = new ConfigurationScope(profile, b);
        assertTrue(second.shared()); assertFalse(UxSettings.patrolParticles(b, A)); assertTrue(UxSettings.patrolParticles(b, B));
        b = second.toggle(b, bFile);
        assertTrue(UxSettings.patrolParticles(b, A)); assertEquals("world-b", b.get("totemId").getAsString());
        var storedA = JsonParser.parseString(Files.readString(aFile)).getAsJsonObject();
        assertFalse(UxSettings.patrolParticles(storedA, A));
    }
}
