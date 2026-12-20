package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.UnitCap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** AC-NAME-6 单元部分：unitCap 读写与钳位 */
class UnitCapTest {
    @Test
    void acName6LoadStoreClamp() {
        UnitCap.load(JsonParser.parseString("{\"unitCap\":3}").getAsJsonObject());
        assertEquals(3, UnitCap.get());
        JsonObject out = new JsonObject();
        UnitCap.store(out);
        assertEquals(3, out.get("unitCap").getAsInt());
        UnitCap.load(new JsonObject());
        assertEquals(700, UnitCap.get());
        UnitCap.load(JsonParser.parseString("{\"unitCap\":0}").getAsJsonObject());
        assertEquals(1, UnitCap.get());
        UnitCap.load(JsonParser.parseString("{\"unitCap\":999}").getAsJsonObject());
        assertEquals(700, UnitCap.get());
        // 以前硬上限 50（0.8.3 及以前）/ 100（11-06 前）、存盘写当前值：存档里的 50 与 100 按"拉满"读成新上限；别的手调值照读
        UnitCap.load(JsonParser.parseString("{\"unitCap\":50}").getAsJsonObject());
        assertEquals(700, UnitCap.get());
        UnitCap.load(JsonParser.parseString("{\"unitCap\":100}").getAsJsonObject());
        assertEquals(700, UnitCap.get());
        UnitCap.load(JsonParser.parseString("{\"unitCap\":222}").getAsJsonObject());
        assertEquals(222, UnitCap.get());
        UnitCap.load(JsonParser.parseString("{\"unitCap\":49}").getAsJsonObject());
        assertEquals(49, UnitCap.get());
        assertEquals(BotSpawning.MAX_UNITS, UnitCap.MAX);
        UnitCap.load(new JsonObject());
    }
}
