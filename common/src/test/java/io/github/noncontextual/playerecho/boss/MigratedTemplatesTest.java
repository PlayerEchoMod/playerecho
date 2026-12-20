package io.github.noncontextual.playerecho.boss;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** 审计：rc.4 玩家分区迁移后的自建召唤模板，新运行时的读法整份读得出（门技能不再留在领袖配方里） */
class MigratedTemplatesTest {
    @Test void everyMigratedCustomTemplateParses() throws Exception {
        JsonObject root;
        try (var in = MigratedTemplatesTest.class.getResourceAsStream("/migrate/player_rc4.json")) {
            root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        io.github.noncontextual.playerecho.migrate.Migrations.player(root, "player_rc4");
        int n = 0;
        for (var e : root.getAsJsonObject("factionTemplates").entrySet()) {
            JsonObject t = e.getValue().getAsJsonObject();
            assertDoesNotThrow(() -> FactionTemplateLoader.parse(t), e.getKey());
            n++;
        }
        assertTrue(n > 0);
    }
}
