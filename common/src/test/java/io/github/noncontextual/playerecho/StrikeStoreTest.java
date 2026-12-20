package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.deploy.DeployPlan;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.StrikeStore;
import io.github.noncontextual.playerecho.world.GateLimits;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrikeStoreTest {
    private static final UUID ME = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID TARGET = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @Test void stealthRoundtripDoesNotOverwriteOtherDeliverySettings() {
        var settings = new StrikeSettings();
        settings.deployWave = 3; settings.deployGap = 35;
        settings.switchTransport(StrikeSettings.Transport.PEARL);
        settings.deployWave = 5; settings.deployGap = 50;
        settings.switchTransport(StrikeSettings.Transport.STEALTH);
        var root = new JsonObject(); StrikeStore.write(root, ME, ContentRegistry.NULL, settings);
        var loaded = StrikeStore.read(root, ME, ContentRegistry.NULL);
        assertEquals(StrikeSettings.Transport.STEALTH, loaded.transport);
        loaded.switchTransport(StrikeSettings.Transport.GATE);
        assertEquals(3, loaded.deployWave); assertEquals(35, loaded.deployGap);
        loaded.switchTransport(StrikeSettings.Transport.PEARL);
        assertEquals(5, loaded.deployWave); assertEquals(50, loaded.deployGap);
    }

    private static void assertSame(StrikeSettings a, StrikeSettings b) {
        assertEquals(StrikeStore.toJson(a), StrikeStore.toJson(b));
    }

    private static JsonObject reread(JsonObject root) {
        return JsonParser.parseString(new Gson().toJson(root)).getAsJsonObject();
    }

    @Test
    void allFieldsRoundTripThroughSavedJson() {
        StrikeSettings s = new StrikeSettings();
        s.kind = TargetKind.PLAYER;
        s.targetPlayer = TARGET;
        s.shape = 4;
        s.placement = StrikeSettings.Placement.AIR;
        s.layers = 3;
        s.gates = 20;
        s.interval = 17;
        s.setCount(TroopFixture.SOLDIER.bot, 33);
        s.setCount(TroopFixture.GENERAL.bot, 0);
        s.setCount(TroopFixture.COMMANDER.bot, 7);
        s.toggle(Positions.named("slicee"), false);
        JsonObject root = new JsonObject();
        root.addProperty("totemId", "abc");
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, s));
        JsonObject saved = reread(root);
        StrikeSettings back = StrikeStore.read(saved, ME, ContentRegistry.NULL);
        assertSame(s, back);
        assertEquals(TargetKind.PLAYER, back.kind);
        assertEquals(TARGET, back.targetPlayer);
        assertEquals("spiral", back.shapeName());
        assertEquals(StrikeSettings.Placement.AIR, back.placement);
        assertEquals(3, back.layers);
        assertEquals(20, back.gates);
        assertEquals(17, back.interval);
        assertEquals(33, back.count(TroopFixture.SOLDIER.bot));
        assertEquals(0, back.count(TroopFixture.GENERAL.bot));
        assertEquals(7, back.count(TroopFixture.COMMANDER.bot));
        assertFalse((back.quantity("slicee") > 0));
        assertEquals("abc", saved.get("totemId").getAsString());
        assertSame(new StrikeSettings(), StrikeStore.read(saved, TARGET, ContentRegistry.NULL));
    }

    @Test
    void writeReportsWhetherAnythingChanged() {
        JsonObject root = new JsonObject();
        StrikeSettings s = new StrikeSettings();
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, s));
        assertFalse(StrikeStore.write(root, ME, ContentRegistry.NULL, s));
        // 从文件读回的数字类型和新建的不同，内容相同仍算没变
        JsonObject saved = reread(root);
        assertFalse(StrikeStore.write(saved, ME, ContentRegistry.NULL, StrikeStore.read(saved, ME, ContentRegistry.NULL)));
        s.gates = 9;
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, s));
        assertEquals(9, StrikeStore.read(root, ME, ContentRegistry.NULL).gates);
    }

    @Test
    void missingFieldsUseDefaults() {
        JsonObject root = JsonParser.parseString("{\"strikeSettings\":{\"" + ME + "\":{\"gates\":12}}}").getAsJsonObject();
        StrikeSettings expected = new StrikeSettings();
        expected.gates = 12;
        assertSame(expected, StrikeStore.read(root, ME, ContentRegistry.NULL));
        assertSame(new StrikeSettings(), StrikeStore.read(new JsonObject(), ME, ContentRegistry.NULL));
    }

    @Test
    void invalidValuesFallBackToDefaults() {
        String json = "{\"strikeSettings\":{\"" + ME + "\":{"
                + "\"kind\":\"NOPE\",\"targetPlayer\":\"not-a-uuid\",\"shape\":\"hexagon\",\"placement\":7,"
                + "\"gates\":\"many\",\"slicee\":0,\"soldiers\":null,\"interval\":[1]}}}";
        StrikeSettings s = StrikeStore.read(JsonParser.parseString(json).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertSame(new StrikeSettings(), s);
        assertNull(s.targetPlayer);
        // 小写枚举名也认
        JsonObject lower = JsonParser.parseString("{\"strikeSettings\":{\"" + ME + "\":{\"kind\":\"crosshair\",\"placement\":\"mixed\"}}}").getAsJsonObject();
        StrikeSettings l = StrikeStore.read(lower, ME, ContentRegistry.NULL);
        assertEquals(TargetKind.CROSSHAIR, l.kind);
        assertEquals(StrikeSettings.Placement.MIXED, l.placement);
        // 整块类型不对
        assertSame(new StrikeSettings(), StrikeStore.read(JsonParser.parseString("{\"strikeSettings\":3}").getAsJsonObject(), ME, ContentRegistry.NULL));
        assertSame(new StrikeSettings(), StrikeStore.read(JsonParser.parseString("{\"strikeSettings\":{\"" + ME + "\":\"x\"}}").getAsJsonObject(), ME, ContentRegistry.NULL));
    }

    @Test
    void loadedValuesAreClamped() {
        String json = "{\"strikeSettings\":{\"" + ME + "\":{"
                + "\"placement\":\"SURFACE\",\"layers\":5,\"gates\":999,\"interval\":-3}}}";
        StrikeSettings s = StrikeStore.read(JsonParser.parseString(json).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(1, s.layers);
        assertEquals(GateLimits.MAX_TOTAL, s.gates);
        assertEquals(0, s.interval);

        String mixed = "{\"strikeSettings\":{\"" + ME + "\":{\"placement\":\"MIXED\",\"layers\":1,\"gates\":100}}}";
        StrikeSettings m = StrikeStore.read(JsonParser.parseString(mixed).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(2, m.layers);
        assertEquals(GateLimits.MAX_TOTAL / 2, m.gates);
    }

    @Test
    void offlineTargetIsKept() {
        // 目标玩家不在线或从没见过：UUID 照存，面板自己显示「已离线」
        String json = "{\"strikeSettings\":{\"" + ME + "\":{\"kind\":\"PLAYER\",\"targetPlayer\":\"" + TARGET + "\"}}}";
        StrikeSettings s = StrikeStore.read(JsonParser.parseString(json).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(TargetKind.PLAYER, s.kind);
        assertEquals(TARGET, s.targetPlayer);
    }

    /** AC-STRIKE-4：出兵方式三项存回读出 */
    @Test
    void deployFieldsRoundTrip() {
        StrikeSettings s = new StrikeSettings();
        s.deploy = StrikeSettings.Deploy.SURGE;
        s.deployWave = 5;
        s.deployGap = 33;
        JsonObject root = new JsonObject();
        assertTrue(StrikeStore.write(root, ME, ContentRegistry.NULL, s));
        StrikeSettings back = StrikeStore.read(reread(root), ME, ContentRegistry.NULL);
        assertSame(s, back);
        assertEquals(StrikeSettings.Deploy.SURGE, back.deploy);
        assertEquals(5, back.deployWave);
        assertEquals(33, back.deployGap);
        assertEquals("SURGE", root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(ME.toString()).get("deploy").getAsString());
    }

    /** AC-STRIKE-4：4z2j 之前的存档（只有旧字段）读回为分批式默认参数 = 改动前的波次 */
    @Test
    void missingDeployUsesBatchDefault() {
        String json = "{\"strikeSettings\":{\"" + ME + "\":{\"kind\":\"SELF\",\"shape\":\"circle\",\"gates\":6,\"layers\":1,\"interval\":5,"
                + "\"placement\":\"SURFACE\",\"soldiers\":8,\"generals\":4,\"commanders\":1,\"slicee\":true}}}";
        StrikeSettings s = StrikeStore.read(JsonParser.parseString(json).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(StrikeSettings.Deploy.BATCH, s.deploy);
        assertEquals(1, s.deployWave);
        assertEquals(20, s.deployGap);
        assertEquals(6, s.gates);
        assertEquals(new DeployPlan(StrikeSettings.Deploy.BATCH, 1, 20), DeployPlan.of(s));
        // 不认识的方式名、类型不对：按默认
        String bad = "{\"strikeSettings\":{\"" + ME + "\":{\"deploy\":\"burst\",\"deployWave\":\"x\",\"deployGap\":null}}}";
        assertSame(new StrikeSettings(), StrikeStore.read(JsonParser.parseString(bad).getAsJsonObject(), ME, ContentRegistry.NULL));
        // 小写也认
        String lower = "{\"strikeSettings\":{\"" + ME + "\":{\"deploy\":\"surge\"}}}";
        assertEquals(StrikeSettings.Deploy.SURGE, StrikeStore.read(JsonParser.parseString(lower).getAsJsonObject(), ME, ContentRegistry.NULL).deploy);
    }

    /** AC-STRIKE-4：每波每门 1–8、波间隔 5–100 */
    @Test
    void deployOutOfRangeIsClamped() {
        String hi = "{\"strikeSettings\":{\"" + ME + "\":{\"deployWave\":99,\"deployGap\":1000}}}";
        StrikeSettings h = StrikeStore.read(JsonParser.parseString(hi).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(StrikeSettings.DEPLOY_WAVE_MAX, h.deployWave);
        assertEquals(StrikeSettings.DEPLOY_GAP_MAX, h.deployGap);
        String lo = "{\"strikeSettings\":{\"" + ME + "\":{\"deployWave\":0,\"deployGap\":1}}}";
        StrikeSettings l = StrikeStore.read(JsonParser.parseString(lo).getAsJsonObject(), ME, ContentRegistry.NULL);
        assertEquals(1, l.deployWave);
        assertEquals(StrikeSettings.DEPLOY_GAP_MIN, l.deployGap);
    }

    @Test void obsoleteLocalTerrainSettingsAreIgnoredAndNotWrittenBack() {
        for (String blocks : List.of("follow", "break", "keep", "nonsense")) {
            JsonObject old = new JsonObject();
            old.addProperty("blocks", blocks);
            old.addProperty("waves", 7);
            TntPlan.Settings back = new TntPlan.Settings();
            StrikeStore.readTnt(old, back);
            assertEquals(7, back.waves, "other saved parameters survive migration");
            assertFalse(StrikeStore.tntJson(back).has("blocks"), "dev is the only TNT terrain setting");
            assertEquals(0, back.batch, "old blocks settings cannot select a gate batch");
        }
    }

    @Test void manualGateBatchSurvivesCopyAndSaveWithoutChangingOtherParameters() {
        assertEquals(0, new TntPlan.Settings().batch, "default selection is automatic");
        TntPlan.Settings settings = new TntPlan.Settings();
        settings.waves = 7; settings.gap = 30; settings.gates = 4; settings.carts = 2; settings.speed = 20; settings.spread = 8;
        settings.clamp();
        settings.batch = 9;
        TntPlan.Settings copy = settings.copy();
        assertEquals(9, copy.batch);
        TntPlan.Settings back = new TntPlan.Settings();
        StrikeStore.readTnt(StrikeStore.tntJson(copy), back);
        assertEquals(9, back.batch);
        assertEquals(List.of(7, 30, 4, 2, 20, 8), List.of(back.waves, back.gap, back.gates, back.carts, back.speed, back.spread));
        settings.batch = -1; settings.clamp(); assertEquals(0, settings.batch);
        settings.batch = 99; settings.clamp(); assertEquals(9, settings.batch);
        JsonObject broken = new JsonObject(); broken.addProperty("batch", "invalid");
        StrikeStore.readTnt(broken, back = new TntPlan.Settings());
        assertEquals(0, back.batch);
    }

    /** 存档：没有 tnt 段 = 默认；往返；坏值夹回 */
    @Test void tntSettingsPersist() {
        UUID me = UUID.randomUUID();
        StrikeSettings s = new StrikeSettings();
        s.tnt.waves = 9; s.tnt.gap = 33; s.tnt.gates = 5; s.tnt.carts = 3; s.tnt.speed = TntPlan.SPEED_AUTO; s.tnt.spread = 25;
        JsonObject root = new JsonObject();
        StrikeStore.write(root, me, ContentRegistry.NULL, s);
        TntPlan.Settings back = StrikeStore.read(root, me, ContentRegistry.NULL).tnt;
        assertEquals(List.of(9, 33, 5, 3, TntPlan.SPEED_AUTO, 25), List.of(back.waves, back.gap, back.gates, back.carts, back.speed, back.spread));
        s.tnt.speed = 15;
        StrikeStore.write(root, me, ContentRegistry.NULL, s);
        assertEquals(15, StrikeStore.read(root, me, ContentRegistry.NULL).tnt.speed);
        assertEquals(0.15, root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(me.toString()).getAsJsonObject("tnt").get("launch").getAsDouble(), 1e-12);
        root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(me.toString()).remove("tnt");
        back = StrikeStore.read(root, me, ContentRegistry.NULL).tnt;
        assertEquals(List.of(4, 20, 0, 1, 15, 10), List.of(back.waves, back.gap, back.gates, back.carts, back.speed, back.spread));
        JsonObject bad = new JsonObject();
        bad.addProperty("waves", 400); bad.addProperty("launch", 0.9); bad.addProperty("gap", "x");
        root.getAsJsonObject(StrikeStore.KEY).getAsJsonObject(me.toString()).add("tnt", bad);
        back = StrikeStore.read(root, me, ContentRegistry.NULL).tnt;
        assertEquals(List.of(16, 20, 40), List.of(back.waves, back.gap, back.speed));
    }

    @Test void witherSettingsRoundTripAndClamp() {
        StrikeSettings s = new StrikeSettings();
        assertEquals(WitherCannonPattern.Pattern.DISC, s.cannon.pattern);
        assertEquals(TargetKind.CROSSHAIR, s.cannon.kind, "default centre never the leader himself");
        s.cannon.pattern = WitherCannonPattern.Pattern.MULTIROUND;
        s.cannon.counts.put(WitherCannonPattern.Pattern.HEMISPHERE, 777);
        s.cannon.kind = TargetKind.ENTITY;
        s.cannon.targetEntity = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        s.cannon.targetName = "Zombie";
        UUID me = UUID.randomUUID();
        JsonObject root = new JsonObject();
        StrikeStore.write(root, me, ContentRegistry.NULL, s);
        StrikeSettings back = StrikeStore.read(root, me, ContentRegistry.NULL);
        assertEquals(StrikeStore.toJson(s), StrikeStore.toJson(back));
        assertEquals(777, back.cannon.count(WitherCannonPattern.Pattern.HEMISPHERE));

        JsonObject bad = StrikeStore.toJson(s);
        JsonObject c = bad.getAsJsonObject("cannon");
        c.getAsJsonObject("counts").addProperty("disc", 999999);
        c.getAsJsonObject("counts").addProperty("multiround", -5);
        c.addProperty("pattern", "nope");
        c.remove("targetEntity");
        c.addProperty("blocks", "keep");
        assertFalse(StrikeStore.cannonJson(StrikeStore.fromJson(bad).cannon).has("blocks"));
        StrikeSettings fixed = StrikeStore.fromJson(bad);
        assertEquals(WitherCannonPattern.MAX_COUNT, fixed.cannon.count(WitherCannonPattern.Pattern.DISC));
        assertEquals(WitherCannonPattern.MIN_COUNT, fixed.cannon.count(WitherCannonPattern.Pattern.MULTIROUND));
        assertEquals(WitherCannonPattern.Pattern.DISC, fixed.cannon.pattern, "unknown pattern -> default");
        assertEquals(TargetKind.CROSSHAIR, fixed.cannon.kind, "entity centre without an entity -> crosshair");

        StrikeSettings old = StrikeStore.fromJson(new JsonObject());
        assertEquals(1400, old.cannon.count(WitherCannonPattern.Pattern.DISC), "saves before the cannon read as defaults");
    }
}
