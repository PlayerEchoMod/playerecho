package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.world.CarpetFall;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-ENV-11 单元部分：carpetFakeFall 按存档读写，缺键 = 关 */
class CarpetFallSettingTest {
    @Test
    void readsWritesAndDefaultsOff() {
        CarpetFall.load(new JsonObject());
        assertFalse(CarpetFall.fakeFall());
        CarpetFall.load(JsonParser.parseString("{\"carpetFakeFall\": true}").getAsJsonObject());
        assertTrue(CarpetFall.fakeFall());
        JsonObject out = new JsonObject();
        CarpetFall.store(out);
        assertEquals("{\"carpetFakeFall\":true}", out.toString());
        CarpetFall.load(JsonParser.parseString("{\"carpetFakeFall\": false}").getAsJsonObject());
        assertFalse(CarpetFall.fakeFall());
        CarpetFall.store(out);
        assertFalse(out.get("carpetFakeFall").getAsBoolean());
    }
}
