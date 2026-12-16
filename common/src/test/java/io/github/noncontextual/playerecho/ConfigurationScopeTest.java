package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.world.ConfigurationScope;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class ConfigurationScopeTest {
    @TempDir Path dir;
    private static JsonObject json(String value) {return JsonParser.parseString(value).getAsJsonObject();}
    /** 这个实例选过隔离（shared:false）。没选过的实例默认共享（作者 11-18），测从隔离切出去的夹具先钉成隔离 */
    static void isolate(Path profile) throws IOException {Files.createDirectories(profile.toAbsolutePath().getParent());Files.writeString(profile,"{\"format\":\"1.0.0\",\"shared\":false}");}

    @Test void independentEditPreferencesCrossWorldsButPatrolRoutesRemainLocal() throws Exception {
        Path shared = dir.resolve("config/edits.json"), file = dir.resolve("a.json");
        var a = json("""
            {"leaderOrders":{"null":{"terrain":true,"squadDig":{"1":false},"squadPlace":{"1":true},
              "members":{"a-bot":1},"squads":[{}, {"identity":"a-team","stance":"passive",
              "order":{"type":"patrol","route":{"world":"minecraft:overworld","loop":true,"pts":[
                {"x":1,"y":64,"z":1},{"x":20,"y":64,"z":20}]}},"wp":1}]}}}
            """);
        isolate(shared);
        var scope = new ConfigurationScope(shared, a);
        a = scope.toggle(a, file);
        var b = json("""
            {"leaderOrders":{"null":{"terrain":false,"squadDig":{"1":true},"squadPlace":{"1":false},
              "members":{"b-bot":1},"squads":[{}, {"identity":"b-team","stance":"active",
              "order":{"type":"patrol","route":{"world":"minecraft:the_nether","loop":false,"pts":[
                {"x":100,"y":70,"z":100},{"x":120,"y":70,"z":120}]}},"wp":0}]}}}
            """);
        var original = b.deepCopy();
        var order = b.getAsJsonObject("leaderOrders").getAsJsonObject("null").getAsJsonArray("squads").get(1).getAsJsonObject().get("order").deepCopy();
        var second = new ConfigurationScope(shared, b);
        var army = b.getAsJsonObject("leaderOrders").getAsJsonObject("null");
        assertFalse(army.getAsJsonObject("squadDig").get("1").getAsBoolean());
        assertTrue(army.getAsJsonObject("squadPlace").get("1").getAsBoolean());
        var squad = army.getAsJsonArray("squads").get(1).getAsJsonObject();
        assertEquals(order, squad.get("order")); assertEquals("b-team", squad.get("identity").getAsString());
        assertEquals(0, squad.get("wp").getAsInt());
        assertEquals(java.util.Set.of("b-bot"), army.getAsJsonObject("members").keySet());
        b = second.toggle(b, dir.resolve("b.json"));
        assertEquals(original.get("leaderOrders"), b.get("leaderOrders"), "returning to isolation restores local preferences and retains its patrol");
    }

    /** 作者 11-18「配置默认共享」：实例没选过模式（没有文件 / 没有 shared 键）= 共享，第一个存档的设置在它第一次存盘时成为共享资料；选过隔离（shared:false）的照旧隔离 */
    @Test void sharedByDefaultUntilTheInstanceChoosesIsolation() throws Exception {
        Path shared=dir.resolve("config/scope.json"),bFile=dir.resolve("b.json");
        JsonObject a=json("{\"unitCap\":11,\"totemId\":\"world-a\"}");
        var first=new ConfigurationScope(shared,a);
        assertTrue(first.shared());assertEquals(11,a.get("unitCap").getAsInt());assertFalse(Files.exists(shared));
        first.save(a);
        var doc=JsonParser.parseString(Files.readString(shared)).getAsJsonObject();
        assertFalse(doc.has("shared"),"saving does not turn the default into a choice");
        assertEquals(11,doc.getAsJsonObject("settings").get("unitCap").getAsInt());assertFalse(doc.toString().contains("world-a"));
        JsonObject b=json("{\"unitCap\":222,\"totemId\":\"world-b\"}");
        var second=new ConfigurationScope(shared,b);
        assertTrue(second.shared());assertEquals(11,b.get("unitCap").getAsInt());assertEquals("world-b",b.get("totemId").getAsString());
        b=second.toggle(b,bFile);
        assertFalse(second.shared());assertEquals(222,b.get("unitCap").getAsInt(),"leaving the default restores the world's own settings");
        var c=json("{\"unitCap\":5}");
        assertFalse(new ConfigurationScope(shared,c).shared());assertEquals(5,c.get("unitCap").getAsInt());
    }

    @Test void explicitlyIsolatedInstanceAndSharedPreferencesSurviveIndependentWorldLoads() throws Exception {
        Path shared=dir.resolve("config/scope.json"),aFile=dir.resolve("a.json"),bFile=dir.resolve("b.json");
        JsonObject a=json("{\"unitCap\":11,\"totemId\":\"world-a\"}");
        isolate(shared);
        var first=new ConfigurationScope(shared,a);
        assertFalse(first.shared());
        a=first.toggle(a,aFile);
        assertTrue(first.shared());
        a.addProperty("unitCap",33);first.save(a);
        JsonObject b=json("{\"unitCap\":222,\"totemId\":\"world-b\",\"supplyJobs\":{\"id\":\"local-task\"}}");
        var second=new ConfigurationScope(shared,b);
        assertTrue(second.shared());assertEquals(33,b.get("unitCap").getAsInt());
        assertEquals("world-b",b.get("totemId").getAsString());
        b=second.toggle(b,bFile);
        assertFalse(second.shared());assertEquals(222,b.get("unitCap").getAsInt());
        assertEquals("local-task",b.getAsJsonObject("supplyJobs").get("id").getAsString());
        JsonObject again=JsonParser.parseString(Files.readString(aFile)).getAsJsonObject();
        var third=new ConfigurationScope(shared,again);
        assertFalse(third.shared());assertEquals(11,again.get("unitCap").getAsInt());
        again=third.toggle(again,aFile);
        assertEquals(33,again.get("unitCap").getAsInt());
    }

    /** AG1128 R8.2：地狱门关门顺序 / 间隔跟着共享配置走（含预设槽里的），往返不丢 */
    @Test void gateCloseOrderAndIntervalTravelWithSharedConfig() {
        var source=json("""
            {"strikeSettings":{"p":{"closeOrder":"RANDOM","closeInterval":9}},
             "strikeSlots":{"p":{"1":{"name":"slot","settings":{"closeOrder":"ALL","closeInterval":3}}}}}
            """);
        var portable=ConfigProjection.extract(source);
        var local=json("""
            {"strikeSettings":{"p":{"closeOrder":"ALL","closeInterval":1}}}
            """);
        ConfigProjection.apply(portable,local);
        var p=local.getAsJsonObject("strikeSettings").getAsJsonObject("p");
        assertEquals("RANDOM",p.get("closeOrder").getAsString());
        assertEquals(9,p.get("closeInterval").getAsInt());
        var slot=local.getAsJsonObject("strikeSlots").getAsJsonObject("p").getAsJsonObject("1").getAsJsonObject("settings");
        assertEquals("ALL",slot.get("closeOrder").getAsString());
        assertEquals(3,slot.get("closeInterval").getAsInt());
        var back=StrikeStore.fromJson(p);
        assertEquals(StrikeSettings.CloseOrder.RANDOM,back.closeOrder);
        assertEquals(9,back.closeInterval);
    }

    @Test void projectionExcludesWorldIdentitiesAndNestedSlotTargetsAndRestoresOriginalSlots() {
        var source=json("""
            {"unitCap":100,"totemId":"secret","generation":{"batch":"secret"},
             "hornSettings":{"p":{"targetKind":"self","stealthAttempt":"secret"}},
             "strikeSettings":{"p":{"gates":4,"targetEntity":"secret","fillTargets":{"1":"secret"}}},
             "strikeSlots":{"p":{"1":{"name":"slot","settings":{"gates":4,"targetEntity":"secret","fillTargets":{"1":"secret"}}}}},
             "leaderOrders":{"null":{"terrain":false,"members":{"secret":1},"points":{"secret":{}},
                 "squads":[{"identity":"secret","stance":"active","order":{"type":"hold","point":"secret"},"fallen":["secret"]}]}}}
            """);
        var portable=ConfigProjection.extract(source);
        assertFalse(portable.toString().contains("secret"));
        var local=json("""
            {"totemId":"local","generation":{"batch":"keep"},"strikeSettings":{"p":{"targetEntity":"local","gates":2}},
             "hornSettings":{"p":{"stealthAttempt":"local","targetKind":"crosshair"}},
             "strikeSlots":{"p":{"1":{"name":"old slot","settings":{"gates":2,"targetEntity":"local"}}}},
             "leaderOrders":{"null":{"members":{"local":2},"points":{"local":{}},
                 "squads":[{"identity":"local","stance":"passive","order":{"type":"hold","point":"local"},"fallen":["local"]}]}}}
            """);
        var original=local.deepCopy();ConfigProjection.apply(portable,local);
        assertEquals("local",local.get("totemId").getAsString());
        assertEquals("keep",local.getAsJsonObject("generation").get("batch").getAsString());
        assertEquals("self",local.getAsJsonObject("hornSettings").getAsJsonObject("p").get("targetKind").getAsString());
        assertEquals("local",local.getAsJsonObject("hornSettings").getAsJsonObject("p").get("stealthAttempt").getAsString());
        assertEquals(4,local.getAsJsonObject("strikeSettings").getAsJsonObject("p").get("gates").getAsInt());
        assertEquals("local",local.getAsJsonObject("strikeSettings").getAsJsonObject("p").get("targetEntity").getAsString());
        var squad=local.getAsJsonObject("leaderOrders").getAsJsonObject("null").getAsJsonArray("squads").get(0).getAsJsonObject();
        assertEquals("active",squad.get("stance").getAsString());assertEquals("local",squad.get("identity").getAsString());
        assertEquals("local",squad.getAsJsonObject("order").get("point").getAsString());
        ConfigProjection.restore(original,local);
        assertEquals(original.get("strikeSlots"),local.get("strikeSlots"));
        assertEquals("passive",squad.get("stance").getAsString());
        assertFalse(local.has("unitCap"));
        assertEquals("crosshair",local.getAsJsonObject("hornSettings").getAsJsonObject("p").get("targetKind").getAsString());
    }

    @Test void failedWorldWriteRollsBackTheModeAndDoesNotMutateLivePreferences() throws Exception {
        var live=json("{\"unitCap\":11}");
        Path shared=dir.resolve("shared.json"),directory=Files.createDirectory(dir.resolve("not-a-file"));
        Files.writeString(directory.resolve("keep.txt"),"keep");
        isolate(shared);
        var scope=new ConfigurationScope(shared,live);
        assertThrows(IOException.class,()->scope.toggle(live,directory));
        assertFalse(scope.shared());assertEquals(11,live.get("unitCap").getAsInt());
        assertFalse(new ConfigurationScope(shared,live.deepCopy()).shared());
        assertEquals("keep",Files.readString(directory.resolve("keep.txt")));
    }

    @Test void corruptSharedDocumentDoesNotReplaceLocalSettingsWithDefaults() throws Exception {
        Path shared=dir.resolve("shared.json");Files.writeString(shared,"{broken");
        var live=json("{\"unitCap\":222}");
        assertThrows(IOException.class,()->new ConfigurationScope(shared,live));
        assertEquals(222,live.get("unitCap").getAsInt());
    }

    @Test void failedWorldSaveDoesNotPublishTheChangedSharedPreferences() throws Exception {
        Path shared=dir.resolve("shared.json"),world=dir.resolve("world.json");
        isolate(shared);
        var scope=new ConfigurationScope(shared,json("{\"unitCap\":11}"));
        var live=scope.toggle(json("{\"unitCap\":11}"),world);
        Path blocked=Files.createDirectory(dir.resolve("blocked"));Files.writeString(blocked.resolve("keep"),"keep");
        live.addProperty("unitCap",22);
        assertThrows(IOException.class,()->scope.persist(live,blocked));
        var another=json("{\"unitCap\":99}");new ConfigurationScope(shared,another);
        assertEquals(11,another.get("unitCap").getAsInt());
    }

    @Test void invalidInactiveProfileIsNotOverwrittenWhenEnablingSharing() throws Exception {
        Path shared=dir.resolve("shared.json");
        String bad="{\"format\":\"1.0.0\",\"shared\":false,\"settings\":\"broken profile\"}";Files.writeString(shared,bad);
        assertThrows(IOException.class,()->new ConfigurationScope(shared,json("{\"unitCap\":222}")));
        assertEquals(bad,Files.readString(shared));
    }

    @Test void slotMissingOptionalFieldsDoesNotGainNullNamedMetadata() {
        var shared=ConfigProjection.extract(json("{\"strikeSlots\":{\"p\":{\"1\":{\"settings\":{\"gates\":4}}}}}"));
        var slot=shared.getAsJsonObject("strikeSlots").getAsJsonObject("p").getAsJsonObject("1");
        assertFalse(slot.has("name"));assertFalse(slot.has("savedAt"));assertFalse(slot.has("terrain"));
        assertEquals(4,slot.getAsJsonObject("settings").get("gates").getAsInt());
    }

    @Test void malformedNestedProfileCannotPartiallyOverwriteLocalPreferences() throws Exception {
        Path shared=dir.resolve("shared.json");
        Files.writeString(shared,"{\"format\":\"1.0.0\",\"shared\":true,\"settings\":{\"unitCap\":99,\"atmosphere\":{\"active\":{}}}}");
        var local=json("{\"unitCap\":222}");
        assertThrows(IOException.class,()->new ConfigurationScope(shared,local));
        assertEquals(222,local.get("unitCap").getAsInt());
    }

    @Test void nightPreferencesDoNotCopyWorldTimeOrRuleRestorationData() {
        var source=json("{\"atmosphere\":{\"active\":true,\"time\":12345,\"target\":18000,\"advanceTime\":1}}");
        var portable=ConfigProjection.extract(source);
        assertEquals(1,portable.getAsJsonObject("atmosphere").size());
        var target=json("{\"atmosphere\":{\"active\":false,\"time\":98765,\"target\":90000,\"advanceTime\":0}}");
        var before=target.get("atmosphere").deepCopy();
        ConfigProjection.apply(portable,target);
        assertEquals(before,target.get("atmosphere"));
        assertTrue(target.get("configurationAtmosphere").getAsBoolean());
        var local=target.deepCopy();local.addProperty("configurationAtmosphere",false);
        ConfigProjection.restore(local,target);
        assertFalse(target.get("configurationAtmosphere").getAsBoolean());
        assertEquals(before,target.get("atmosphere"));
    }
}
