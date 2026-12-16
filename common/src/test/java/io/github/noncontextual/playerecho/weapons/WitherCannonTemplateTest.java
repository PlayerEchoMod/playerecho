package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.deploy.StrikeStore;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 凋零炮模板化：独立圆盘直径（改直径不改数量）、只升不降高度抬升、半球无直径、连续多波模板序列化回读 */
class WitherCannonTemplateTest {
    @Test
    void discDiameterChangesSpreadWithoutChangingShotCount() {
        var narrow = new WitherCannonPattern.Wave(WitherCannonPattern.Pattern.DISC, 300, 0, 12, 0);
        var wide = new WitherCannonPattern.Wave(WitherCannonPattern.Pattern.DISC, 300, 0, 60, 0);
        var sNarrow = narrow.shots();
        var sWide = wide.shots();
        assertEquals(300, sNarrow.size());
        assertEquals(300, sWide.size());
        double maxNarrow = sNarrow.stream().mapToDouble(s -> Math.hypot(s.x(), s.z())).max().orElse(0);
        double maxWide = sWide.stream().mapToDouble(s -> Math.hypot(s.x(), s.z())).max().orElse(0);
        assertTrue(maxNarrow <= 6.01 && maxNarrow > 5.0, "12 格直径最大半径应接近 6 格: " + maxNarrow);
        assertTrue(maxWide <= 30.01 && maxWide > 28.0, "60 格直径最大半径应接近 30 格: " + maxWide);
    }

    @Test
    void hemisphereHasNoDiameterAndHeightOffsetOnlyGoesUp() {
        assertFalse(WitherCannonPattern.Pattern.HEMISPHERE.hasDiameter());
        assertTrue(WitherCannonPattern.Pattern.DISC.hasDiameter());
        assertTrue(WitherCannonPattern.Pattern.MULTIROUND.hasDiameter());

        var w = new WitherCannonPattern.Wave(WitherCannonPattern.Pattern.HEMISPHERE, 500, -20, 40, 0);
        assertEquals(0, w.heightOffset(), "高度抬升不允许负值");
        assertEquals(0, w.diameter(), "半球散射不保留圆盘直径");

        int cov0 = WitherCannonPattern.hemisphereCoverageDiameter(60, 0);
        int cov40 = WitherCannonPattern.hemisphereCoverageDiameter(60, 40);
        assertTrue(cov40 > cov0 + 70, "抬高 40 格后半球覆盖直径应明显扩大: " + cov0 + " -> " + cov40);
    }

    @Test
    void multiWaveTemplateRoundTripsThroughStrikeStore() {
        var tpl = WitherCannonPattern.builtinTemplate("salvo_sky_barrage");
        assertNotNull(tpl);
        assertEquals(1, WitherCannonPattern.BUILTIN_TEMPLATES.size(), "内置模板只保留超高空六波半球弹幕一种");
        assertEquals(6, tpl.waves().size());

        WitherCannonPattern.Settings s = new WitherCannonPattern.Settings();
        s.applyTemplate(tpl);
        JsonObject json = StrikeStore.cannonJson(s);

        WitherCannonPattern.Settings loaded = new WitherCannonPattern.Settings();
        StrikeStore.readCannon(json, loaded);
        assertEquals(6, loaded.waves().size());
        assertEquals(WitherCannonPattern.Pattern.HEMISPHERE, loaded.waves().get(0).pattern());
        assertEquals(4800, loaded.waves().get(0).count());
        assertEquals(48, loaded.waves().get(0).heightOffset());
        assertEquals(200, loaded.waves().get(1).delayTicks());
    }

    @Test
    void loadingLegacyPresetResetsHeightAndDiameterWithoutStaleLeak() {
        WitherCannonPattern.Settings draft = new WitherCannonPattern.Settings();
        draft.heightOffsets.put(WitherCannonPattern.Pattern.DISC, 40);
        draft.diameters.put(WitherCannonPattern.Pattern.DISC, 16);
        // 模拟旧版预设 JSON：无 heights / diameters 字段
        JsonObject legacy = new JsonObject();
        legacy.addProperty("pattern", "disc");
        JsonObject counts = new JsonObject();
        counts.addProperty("disc", 1400);
        legacy.add("counts", counts);

        StrikeStore.readCannon(legacy, draft);
        assertEquals(0, draft.heightOffset(WitherCannonPattern.Pattern.DISC), "载入旧预设必须清零残留高度偏移");
        assertEquals(WitherCannonPattern.Pattern.DISC.defaultDiameter, draft.diameter(WitherCannonPattern.Pattern.DISC),
                "载入旧预设必须恢复默认圆盘直径");
    }
}
