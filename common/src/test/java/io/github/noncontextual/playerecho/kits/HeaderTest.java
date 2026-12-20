package io.github.noncontextual.playerecho.kits;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** 共用抬头（HEADER1219）：名字按语言写、旧写法不变；内置打法的继承 */
class HeaderTest {
    private static JsonObject json(String text) {
        return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject();
    }

    @Test void nameFollowsThePlayersLanguage() {
        Header h = Header.take(json("{'name':{'zh_cn':'巡逻','en_us':'Patrol'},'group':'港口','era':'冬'}"));
        assertEquals("巡逻", h.name("zh_cn"));
        assertEquals("Patrol", h.name("en_us"));
        assertEquals("Patrol", h.name("de_de"), "没有这种语言用 en_us");
        assertEquals("Patrol", h.name(null));
        assertEquals("巡逻", Header.take(json("{'name':{'zh_cn':'巡逻','ja_jp':'巡回'}}")).name("de_de"), "连 en_us 也没有用第一个");
        assertEquals("港口", h.group());
        assertEquals("冬", h.era());
    }

    @Test void oneNameForEveryLanguageStillWorks() {
        JsonObject root = json("{'name':'巡逻','group':'g','items':{}}");
        assertEquals("巡逻", Header.take(root).name("en_us"));
        assertEquals(json("{'name':'巡逻','items':{}}"), root, "取走抬头，正文不动");
    }

    @Test void badNamesSayWhere() {
        assertEquals("$.name.zh_cn", assertThrows(KitProtocol.Diagnostic.class, () -> Header.take(json("{'name':{'zh_cn':' '}}"))).path);
        assertEquals("$.name.中文", assertThrows(KitProtocol.Diagnostic.class, () -> Header.take(json("{'name':{'中文':'a'}}"))).path);
        for (String bad : new String[]{"{}", "{'name':{}}", "{'name':3}", "{'name':''}"})
            assertEquals("$.name", assertThrows(KitProtocol.Diagnostic.class, () -> Header.take(json(bad))).path, bad);
    }

    @Test void kitKeepsItsNamesThroughExport() {
        JsonObject kit = json("{'format':1,'name':{'zh_cn':'剑','en_us':'Sword'},'items':{},'group':'g','era':'冬'}");
        assertEquals(kit, KitFiles.encode(KitProtocol.decodeKit(kit, true)));
    }

    @Test void styleWritesOnlyWhatDiffersFromItsBase() {
        JsonObject styles = json("{'a':{'name':'甲','layer':{'habits':{'x':1,'y':{'p':1,'q':2}},'list':[1,2]}},"
                + "'b':{'base':'preset:a','layer':{'habits':{'y':{'q':3}},'list':[9]}},'c':{'base':'preset:b','name':'丙'},"
                + "'loop':{'base':'preset:loop'},'gone':{'base':'preset:none'}}");
        assertEquals(json("{'layer':{'habits':{'x':1,'y':{'p':1,'q':3}},'list':[9]}}"), PresetDefs.inherited(styles, "b", 0), "名字不继承");
        assertEquals("丙", PresetDefs.inherited(styles, "c", 0).get("name").getAsString());
        for (String bad : new String[]{"loop", "gone"}) assertThrows(IllegalArgumentException.class, () -> PresetDefs.inherited(styles, bad, 0), bad);
        PresetDefs.definitions().getAsJsonObject("styles").entrySet().forEach(e -> assertFalse(e.getValue().getAsJsonObject().has("base"), e.getKey()));
    }
}
