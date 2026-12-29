package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PackKitsTest {
    @BeforeAll
    static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static int count(String json) {
        JsonObject raw = JsonParser.parseString(json).getAsJsonObject();
        return PackKits.stack(JsonOps.INSTANCE, raw, "$").getCount();
    }

    @Test
    void aStackOverTheCurrentLimitIsCutDownNotRefused() {
        assertEquals(64, count("{\"id\":\"minecraft:tipped_arrow\",\"count\":64}"));
        assertEquals(16, count("{\"id\":\"minecraft:tipped_arrow\",\"count\":64,\"components\":{\"minecraft:max_stack_size\":16}}"));
    }
}
