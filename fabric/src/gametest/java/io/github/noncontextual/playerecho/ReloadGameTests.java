package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.DataReload;
import io.github.noncontextual.playerecho.unit.AttentionProbe;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * AG1128 R6（S-T3，作者 11-28「保留并做成完整刷新」）：改一个数据值、reload，之后生成的兵读到新值；reload 前生成的兵保留出生时的习惯；
 * 全局调参（注意力档）对宿主立即生效。覆盖目录用临时目录（不写游戏 config），测完 reload 回 jar 内数据
 */
public class ReloadGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_r6_reload", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void reloadedDataReachesNewSoldiers(GameTestHelper ctx) {
        Path dir = null;
        try {
            var before = GtFixtures.soldier(UUID.randomUUID(), UUID.randomUUID());
            ctx.assertTrue(before.habits.profile().num("callout.lookTicks", -1) == 40, "fixture: shipped callout.lookTicks is 40");
            ctx.assertTrue(AttentionProbe.params().nearFull() == 24, "fixture: shipped attention.nearFull is 24");
            String defaults;
            try (var in = ContentRegistry.class.getResourceAsStream("/fakesoldiers/defaults.json")) {
                defaults = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            ctx.assertTrue(defaults.contains("\"lookTicks\": 40,") && defaults.contains("\"nearFull\": 24,"), "fixture: data text");
            dir = Files.createTempDirectory("pe-reload");
            Files.writeString(dir.resolve("defaults.json"),
                    defaults.replace("\"lookTicks\": 40,", "\"lookTicks\": 41,").replace("\"nearFull\": 24,", "\"nearFull\": 30,"), StandardCharsets.UTF_8);
            var errors = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
            ctx.assertTrue(errors.isEmpty(), "reload failed: " + errors);
            var after = GtFixtures.soldier(UUID.randomUUID(), UUID.randomUUID());
            ctx.assertTrue(after.habits.profile().num("callout.lookTicks", -1) == 41, "a soldier made after reload reads the new value, got "
                    + after.habits.profile().num("callout.lookTicks", -1));
            ctx.assertTrue(before.habits.profile().num("callout.lookTicks", -1) == 40, "a soldier made before reload keeps its drawn habits");
            ctx.assertTrue(AttentionProbe.params().nearFull() == 30, "shared tuning switches at reload");
            var active = ContentRegistry.get();
            var flight = ContentRegistry.followFlight();
            Files.createDirectories(dir.resolve("skills"));
            try (var in = ContentRegistry.class.getResourceAsStream("/fakesoldiers/skills/mace.json")) {
                var mace = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                mace.remove("followLift");
                Files.writeString(dir.resolve("skills/mace.json"), mace.toString());
            }
            var rejected = DataReload.reload(ContentRegistry.overlay(dir, ContentRegistry.classpath()));
            ctx.assertTrue(rejected.stream().anyMatch(e -> e.contains("mace") && e.contains("followLift")),
                    "missing followLift must reject the reload: " + rejected);
            ctx.assertTrue(ContentRegistry.get() == active && ContentRegistry.followFlight() == flight
                    && AttentionProbe.params().nearFull() == 30, "the last valid reload stays active");
            ctx.succeed();
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        } finally {
            try {
                var back = DataReload.reload(ContentRegistry.classpath());
                if (!back.isEmpty()) throw new IllegalStateException("restore reload failed: " + back);
                if (dir != null) {
                    Files.deleteIfExists(dir.resolve("skills/mace.json"));
                    Files.deleteIfExists(dir.resolve("skills"));
                    Files.deleteIfExists(dir.resolve("defaults.json"));
                    Files.deleteIfExists(dir);
                }
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
