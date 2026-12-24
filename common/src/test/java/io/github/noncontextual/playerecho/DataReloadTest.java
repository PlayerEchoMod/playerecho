package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.DataReload;
import io.github.noncontextual.playerecho.brain.control.route.RouteParams;
import io.github.noncontextual.playerecho.brain.control.route.Tuning;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** AG1128 R6（S-T3，作者 11-28「保留并做成完整刷新」）：reload 换注册表后派生值跟着换；结构性改动整单拒绝、旧数据保留 */
class DataReloadTest {
    @TempDir
    Path dir;

    @AfterEach
    void restore() throws Exception {
        assertEquals(java.util.List.of(), ContentRegistry.reload(ContentRegistry.classpath()));
    }

    private static String resource(String path) throws Exception {
        try (var in = DataReloadTest.class.getResourceAsStream("/fakesoldiers/" + path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void reloadRefreshesEveryRegistryDerivedValue() throws Exception {
        ContentRegistry before = ContentRegistry.get();
        NullTuning tune = NullTuning.get();
        Tuning route = Tuning.get();
        RouteParams rp = RouteParams.get();
        assertSame(tune, NullTuning.get(), "cached while the registry stays");
        String defaults = resource("defaults.json");
        assertTrue(defaults.contains("\"nearFull\": 24"), "fixture: attention.nearFull is 24 in the shipped data");
        Files.writeString(dir.resolve("defaults.json"), defaults.replace("\"nearFull\": 24", "\"nearFull\": 31"), StandardCharsets.UTF_8);
        assertEquals(java.util.List.of(), DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath())));
        assertNotSame(before, ContentRegistry.get());
        assertEquals(31, ContentRegistry.get().attention().nearFull(), "attention block re-read");
        assertEquals(24, before.attention().nearFull(), "the old registry keeps its own values");
        assertNotSame(tune, NullTuning.get(), "NullTuning rebuilt for the new registry");
        assertNotSame(route, Tuning.get(), "route tuning rebuilt");
        assertNotSame(rp, RouteParams.get(), "route params rebuilt");
    }

    @Test
    void missingParamKeyRejectsTheWholeReload() throws Exception {
        ContentRegistry before = ContentRegistry.get();
        Files.writeString(dir.resolve("defaults.json"), resource("defaults.json").replace("\"nearFull\": 24,", ""), StandardCharsets.UTF_8);
        var errors = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
        assertFalse(errors.isEmpty());
        assertTrue(errors.get(0).contains("nearFull"), errors.toString());
        assertSame(before, ContentRegistry.get(), "old data kept");
    }

    @Test
    void missingSharedAimValueKeepsTheActiveRegistry() throws Exception {
        rejectSkill("aim", "leadTicks", resource("skills/aim.json").replace("\"leadTicks\": 1.5", ""));
    }

    @Test
    void malformedFollowRadiusKeepsTheActiveRegistry() throws Exception {
        rejectSkill("mace", "engageRadius", resource("skills/mace.json").replace("\"engageRadius\": 32", "\"engageRadius\": false"));
    }

    private void rejectSkill(String skill, String key, String json) throws Exception {
        String path = "skills/" + skill + ".json";
        assertNotEquals(resource(path), json, "fixture no longer changes " + key);
        ContentRegistry before = ContentRegistry.get();
        var flight = ContentRegistry.followFlight();
        var tuning = NullTuning.get();
        Files.createDirectories(dir.resolve("skills"));
        Files.writeString(dir.resolve(path), json);
        var errors = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
        assertTrue(errors.stream().anyMatch(e -> e.contains(skill) && e.contains(key)), errors.toString());
        assertSame(before, ContentRegistry.get());
        assertSame(flight, ContentRegistry.followFlight());
        assertSame(tuning, NullTuning.get());
    }

    @Test
    void structuralChangesNeedARestart() throws Exception {
        ContentRegistry before = ContentRegistry.get();
        Files.createDirectories(dir.resolve("factions"));
        Files.writeString(dir.resolve("factions/extra.json"), resource("factions/cinder.json"), StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("layers"));
        Files.writeString(dir.resolve("layers/extra.json"), resource("layers/cinder.json"), StandardCharsets.UTF_8);
        var errors = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
        assertTrue(errors.stream().anyMatch(e -> e.contains("阵营有增减")), errors.toString());
        assertSame(before, ContentRegistry.get());
        assertTrue(DataReload.structural(before).isEmpty(), "same data is not a structural change");
    }
}
