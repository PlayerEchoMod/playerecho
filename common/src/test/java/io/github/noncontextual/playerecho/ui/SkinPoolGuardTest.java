package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 兵种皮肤池（protocols_1217 §8.1）不进权重页：权重页写回一律是组合，池会变成生成时随机、不再按 UUID 固定 */
class SkinPoolGuardTest {
    static final JsonElement POOL = JsonParser.parseString("[\"preset:null\",\"preset:vanilla\"]");

    @Test void poolIsNotWeightEditable() {
        assertFalse(BotFields.weighted("skin", POOL));
        assertTrue(BotFields.weighted("skin", new JsonPrimitive("preset:null")));
        assertTrue(BotFields.weighted("skin", JsonParser.parseString(
                "{\"start\":\"main\",\"symbols\":{\"main\":[{\"w\":2,\"seq\":[{\"skin\":\"preset:null\"}]}]}}")));
        assertTrue(BotFields.weighted("kit", new JsonPrimitive("preset:troop:null_soldier.spoke")));
    }

    /** 守卫存在的原因：同一个池走权重页的读写就成了组合 */
    @Test void weightPageWouldTurnThePoolIntoACombo() {
        var shape = WeightPage.bot("skin");
        JsonElement back = shape.value().apply(shape.rows().apply(POOL));
        assertFalse(back instanceof JsonArray, back.toString());
    }

    @Test void groupsPageConsultsTheGuardAndExplains() throws Exception {
        String src = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/ui/BotFields.java"));
        int own = src.indexOf("bot.group\"), ChatFormatting.AQUA)");
        assertTrue(own > 0 && src.indexOf("weighted(field, current())", own) > own);
        assertTrue(src.contains("if (!weighted(field, current())) return true;"));
        assertTrue(Files.readString(Path.of("common/src/main/resources/assets/playerecho/lang/zh_cn.json")).contains("\"playerecho.pecho.bot.skin_pool.fixed\""));
    }
}
