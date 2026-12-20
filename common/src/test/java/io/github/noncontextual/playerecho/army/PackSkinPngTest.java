package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.world.SignedSkins;
import io.github.noncontextual.playerecho.world.SkinCards;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.noncontextual.playerecho.army.EntryStore.SKINS;
import static org.junit.jupiter.api.Assertions.*;

/** skins/ entries that give a PNG instead of signed (skins_bundle.md「PNG 皮肤自动签名」), and /pecho skin export */
class PackSkinPngTest {
    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        PackDefs.clear();
    }

    static byte[] png() throws IOException {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 64; x++) for (int y = 0; y < 64; y++) img.setRGB(x, y, 0xff556677);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    static PackDefs.Context ctx(Map<String, byte[]> files) {
        return new PackDefs.Context(id -> false, Set.of(), signed -> {}, files::get);
    }

    static PackDefs.Source skin(String ref, String text) {
        return new PackDefs.Source("port-map", SKINS, ref, text);
    }

    @Test void pngEntryResolvesToItsPngLook() throws IOException {
        byte[] data = png();
        var files = Map.of("harbor:playerecho/skins/cloak.png", data);
        assertEquals(List.of(), PackDefs.apply(List.of(skin("harbor:cloak", "{\"format\":1,\"name\":\"斗篷\",\"png\":\"playerecho/skins/cloak.png\"}")), ctx(files)));
        JsonObject row = PackDefs.skin("harbor:cloak");
        assertEquals(SignedSkins.sha256(data), row.get(PackDefs.PNG_SHA).getAsString());
        SkinCards.Look look = Players.skin(null, "harbor:cloak");
        assertEquals(SignedSkins.REF + SignedSkins.sha256(data), look.skin());
        assertNull(SkinCards.get().textures(look), "not signed in a unit test (no network)");
    }

    @Test void badPngEntriesAreReported() throws IOException {
        var files = Map.of("harbor:playerecho/skins/cloak.png", png(), "harbor:playerecho/skins/big.png", new byte[]{1, 2, 3});
        for (String body : List.of("\"png\":\"playerecho/skins/none.png\"", "\"png\":\"playerecho/skins/big.png\"", "\"png\":\"../cloak.png\"",
                "\"png\":\"playerecho/skins/cloak.png\",\"signed\":{\"value\":\"a\",\"signature\":\"b\"}")) {
            var p = PackDefs.compile(List.of(skin("harbor:cloak", "{\"format\":1,\"name\":\"斗篷\"," + body + "}")), ctx(files)).problems();
            assertEquals(1, p.size(), body + " " + p);
        }
    }

    @Test void exportPrintsAValidSkinsEntry() {
        var out = SoloBots.export(null, "preset:wraith");
        assertNull(out.problem(), out.problem());
        JsonObject parsed = JsonParser.parseString(out.json()).getAsJsonObject();
        assertEquals(List.of(), PackDefs.apply(List.of(skin("harbor:wraith", out.json())), ctx(Map.of())));
        var look = Players.skin(null, "harbor:wraith");
        assertEquals(SkinCards.get().skin("wraith").signed(), look.signed(), "round trip keeps value and signature");
        assertEquals("wraith", parsed.get("name").getAsString());
        assertNotNull(SoloBots.export(null, "_slicee").json(), "a bundled person exports its override signature");
        assertNotNull(SoloBots.export(null, "nosuchskin_zz").problem());
        assertNotNull(SoloBots.export(null, "vanilla").problem(), "vanilla default has nothing to export");
    }

    /** 每张内置签名皮导出后都能原样导入（贴图 hash 有 63 位的，如 ShoeBilly_） */
    @Test void everyBundledSignatureRoundTripsExportToImport() {
        var sources = new java.util.ArrayList<PackDefs.Source>();
        int i = 0;
        for (var e : io.github.noncontextual.playerecho.world.SkinBundle.get().entries()) {
            var out = SoloBots.export(null, e.name());
            assertNull(out.problem(), e.name() + ": " + out.problem());
            sources.add(skin("harbor:s" + i++, out.json()));
        }
        assertEquals(243, sources.size());
        var ctx = new PackDefs.Context(id -> false, Set.of(), SharePack::checkSigned, id -> null);
        assertEquals(List.of(), PackDefs.apply(sources, ctx));
        assertEquals(io.github.noncontextual.playerecho.world.SkinBundle.get().textures("ShoeBilly_", null), Players.skin(null, "harbor:s" + indexOf("ShoeBilly_")).signed());
    }

    private static int indexOf(String name) {
        int i = 0;
        for (var e : io.github.noncontextual.playerecho.world.SkinBundle.get().entries()) {
            if (e.name().equals(name)) return i;
            i++;
        }
        return -1;
    }
}
