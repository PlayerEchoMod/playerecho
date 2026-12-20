package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 作者 12-17：模板行 count = 「总数」；「剩余」只指军队实例的运行时值，面板写「剩余 23 / 总数 30」 */
class CountWordingTest {
    @Test void templateSaysTotalAndRuntimeSaysRemainingOfTotal() throws IOException {
        JsonObject zh = JsonParser.parseString(Files.readString(Path.of("common/src/main/resources/assets/playerecho/lang/zh_cn.json"))).getAsJsonObject();
        assertEquals("总数", zh.get(PanelLore.PREFIX + "position.count").getAsString());
        assertEquals("剩余 23 / 总数 30", String.format(zh.get(PanelLore.PREFIX + "army.remaining").getAsString(), 23, 30));
        for (var e : zh.entrySet())
            if (e.getKey().startsWith(PanelLore.PREFIX + "position.")) assertFalse(e.getValue().getAsString().contains("剩余数"), e.getKey());
    }
}
