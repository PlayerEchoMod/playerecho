package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.JsonFiles;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StrikeSaveTest {
    private static final UUID PLAYER = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @Test void consumedGenerationInputCannotReturnAfterReload() {
        JsonObject root = new JsonObject();
        StrikeSettings settings = new StrikeSettings();
        settings.setCount(TroopFixture.SOLDIER.bot, 12);
        settings.toggle(Positions.named("slicee"), true);
        settings.deploy = StrikeSettings.Deploy.SURGE;
        settings.transport = StrikeSettings.Transport.PEARL;
        settings.clearGeneration();
        StrikeStore.write(root, PLAYER, ContentRegistry.NULL, settings);
        StrikeSettings back = StrikeStore.read(JsonParser.parseString(root.toString()).getAsJsonObject(), PLAYER, ContentRegistry.NULL);
        assertEquals(0, back.count(TroopFixture.SOLDIER.bot) + back.count(TroopFixture.GENERAL.bot) + back.count(TroopFixture.COMMANDER.bot) + back.count(TroopFixture.WRAITH.bot));
        assertFalse((back.quantity("slicee") > 0));
        assertEquals(-1, back.fillScope);
        assertEquals(StrikeSettings.Deploy.SURGE, back.deploy);
        assertEquals(StrikeSettings.Transport.PEARL, back.transport);
    }

    @Test void failedReplacementKeepsOriginalDocument(@TempDir Path directory) throws Exception {
        Path target = directory.resolve("save.json");
        Files.createDirectory(target);
        Files.writeString(target.resolve("original"), "keep");
        assertThrows(java.io.IOException.class, () -> JsonFiles.writeAtomic(target, "{}"));
        assertEquals("keep", Files.readString(target.resolve("original")));
    }
    @Test void clearedOptionalTargetsDoNotReturnFromMergedSave() {
        JsonObject root = new JsonObject();
        StrikeSettings settings = new StrikeSettings();
        settings.targetPlayer = PLAYER; settings.targetName = "Previous";
        StrikeStore.write(root, PLAYER, ContentRegistry.NULL, settings);
        settings.targetPlayer = null; settings.targetName = null;
        StrikeStore.write(root, PLAYER, ContentRegistry.NULL, settings);
        StrikeSettings reread = StrikeStore.read(root, PLAYER, ContentRegistry.NULL);
        assertNull(reread.targetPlayer); assertNull(reread.targetName);
    }

    @Test void eachTransportKeepsItsCadenceThroughSave() {
        StrikeSettings settings = new StrikeSettings();
        settings.deploy = StrikeSettings.Deploy.SURGE; settings.deployWave = 3; settings.deployGap = 10;
        settings.switchTransport(StrikeSettings.Transport.PEARL);
        assertEquals(StrikeSettings.Deploy.SURGE, settings.deploy, "pearls have one wave only (owner 11-15)");
        settings.deployWave = 8; settings.deployGap = 65;
        settings.switchTransport(StrikeSettings.Transport.GATE);
        assertEquals(StrikeSettings.Deploy.SURGE, settings.deploy);
        assertEquals(3, settings.deployWave); assertEquals(10, settings.deployGap);
        StrikeSettings loaded = StrikeStore.fromJson(StrikeStore.toJson(settings));
        loaded.switchTransport(StrikeSettings.Transport.PEARL);
        assertEquals(StrikeSettings.Deploy.SURGE, loaded.deploy);
        assertEquals(8, loaded.deployWave); assertEquals(65, loaded.deployGap);
    }

}
