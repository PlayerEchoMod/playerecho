package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.world.WorldFixtures;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.SkinBundle;
import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.item.component.ResolvableProfile;

import static org.junit.jupiter.api.Assertions.*;

/** AC-SKIN-BUNDLE-1：皮肤预下载包（docs/design/skins_bundle.md） */
class SkinBundleTest {
    static final Path RES = Path.of("common/src/main/resources");

    static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    static GameProfile bare(UUID id, String name) {
        return new GameProfile(id, name, new PropertyMap(ImmutableMultimap.of()));
    }

    static String textures(GameProfile p) {
        for (Property t : p.properties().get("textures")) return t.value();
        return null;
    }

    /** Head names the panels show, derived from the data exactly as tools/skins/fetch_skins.py does */
    static List<String> headNames() throws IOException {
        List<String> names = new ArrayList<>();
        for (SquadPersons.Person p : SquadPersons.ALL) if (!p.spec().nullSkin() && p.name() != null) names.add(p.name());
        JsonObject kits = JsonParser.parseString(Files.readString(RES.resolve("fakesoldiers/faction_kits.json"))).getAsJsonObject().getAsJsonObject("kits");
        for (var e : kits.entrySet())
            if (e.getValue().getAsJsonObject().has("head")) {
                String head = e.getValue().getAsJsonObject().get("head").getAsString();
                var person = SquadPersons.byName(head);
                if (person == null || !person.spec().nullSkin()) names.add(head);
            }
        names.addAll(JsonParser.parseString(Files.readString(RES.resolve("fakesoldiers/lawfight_characters.json"))).getAsJsonObject().keySet());
        return names;
    }

    @Test void bundleLoadsAndCoversEveryHeadName() throws IOException {
        SkinBundle bundle = SkinBundle.get();
        assertTrue(bundle.size() > 0, "skins.json loaded");
        List<String> uncovered = new ArrayList<>();
        for (String n : headNames())
            if (bundle.byName(n) == null && bundle.missing().stream().noneMatch(n::equalsIgnoreCase)) uncovered.add(n);
        assertEquals(List.of(), uncovered, "every head name is bundled or listed as missing; rerun tools/skins/fetch_skins.py");
        for (String m : bundle.missing()) assertNull(bundle.byName(m), m + " is both bundled and missing");
    }

    @Test void everyEntryHasItsPngAt64Wide() throws IOException {
        for (SkinBundle.Entry e : SkinBundle.get().entries()) {
            assertEquals(4, e.uuid().version(), e.name() + " source account id");
            assertNotNull(Base64.getDecoder().decode(e.signature()));
            try (InputStream in = SkinBundleTest.class.getClassLoader().getResourceAsStream(SkinBundle.PNG_DIR + e.textureHash() + ".png")) {
                assertNotNull(in, e.name() + " png");
                DataInputStream d = new DataInputStream(in);
                byte[] head = d.readNBytes(16);
                assertEquals((byte) 0x89, head[0]);
                assertEquals("IHDR", new String(head, 12, 4, StandardCharsets.US_ASCII));
                int w = d.readInt(), h = d.readInt();
                assertTrue(w == 64 && (h == 64 || h == 32), e.name() + " " + w + "x" + h);
            }
            SkinBundle.Skin skin = SkinBundle.decode(e.value());
            assertNotNull(skin);
            assertEquals(e.textureHash(), skin.textureHash());
            assertTrue(skin.url().startsWith("http://textures.minecraft.net/texture/") || skin.url().startsWith("https://textures.minecraft.net/texture/"));
            assertEquals(e.textureHash(), SkinBundle.get().byHash(e.textureHash()).textureHash());
        }
    }

    @Test void nameLookupIgnoresCase() {
        SkinBundle.Entry any = SkinBundle.get().entries().iterator().next();
        assertSame(any, SkinBundle.get().byName(any.name().toUpperCase()));
        assertSame(any, SkinBundle.get().byName(any.name().toLowerCase()));
        assertNull(SkinBundle.get().byName("Mace_7"));
        assertNull(SkinBundle.get().byName(null));
    }

    @Test void parseRejectsAHashThatDoesNotMatchTheValue() {
        String value = Base64.getEncoder().encodeToString(
                "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/abc123\",\"metadata\":{\"model\":\"slim\"}}}}".getBytes(StandardCharsets.UTF_8));
        JsonObject ok = JsonParser.parseString("{\"skins\":{\"Abc\":{\"uuid\":\"" + UUID.randomUUID() + "\",\"value\":\"" + value
                + "\",\"signature\":\"c2ln\",\"textureHash\":\"abc123\"}},\"missing\":[\"Nobody\"]}").getAsJsonObject();
        SkinBundle b = SkinBundle.parse(ok);
        assertTrue(b.byName("abc").slim());
        assertEquals(List.of("Nobody"), b.missing());
        ok.getAsJsonObject("skins").getAsJsonObject("Abc").addProperty("textureHash", "def456");
        assertThrows(IllegalArgumentException.class, () -> SkinBundle.parse(ok));
    }

    @Test void sliceeBodyGetsTheBundledSkinOthersKeepTheirs() {
        SkinBundle.Entry slicee = SkinBundle.get().byName(StrikeJob.SLICEE);
        GameProfile body = ArmyFixtures.personProfile(bare(offline(StrikeJob.SLICEE), StrikeJob.SLICEE));
        if (slicee == null) {
            assertNull(textures(body), "not bundled -> unchanged (no textures)");
        } else {
            assertEquals(slicee.value(), textures(body));
            assertEquals(offline(StrikeJob.SLICEE), body.id(), "keeps the offline id");
        }
        // _________ keeps the NULL black skin
        GameProfile underscore = ArmyFixtures.personProfile(bare(offline("_________"), "_________"));
        assertTrue(ArmyFixtures.nullSkin(underscore));
        // a name without a bundled skin is untouched
        GameProfile mace = bare(offline("Mace_3"), "Mace_3");
        assertSame(mace, ArmyFixtures.personProfile(mace));
        // G1.1: the id prefix decides nothing; a bundled name gets its account skin whatever the id
        String named = SkinBundle.get().entries().iterator().next().name();
        assertEquals(SkinBundle.get().byName(named).value(), textures(ArmyFixtures.personProfile(bare(new UUID(NullIds.PREFIX << 32 | 7, 9), named))));
        assertEquals(SkinBundle.get().byName(named).value(), textures(ArmyFixtures.personProfile(bare(new UUID(NullIds.WRAITH_PREFIX << 32 | 7, 9), named))));
        // a profile that already has textures (online-mode real account) is untouched
        GameProfile withSkin = new GameProfile(offline(named), named, new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", "x", "y"))));
        assertSame(withSkin, ArmyFixtures.personProfile(withSkin));
    }

    @Test void panelHeadIsStaticWithPropertiesAndMissingNamesStayDynamic() {
        for (SkinBundle.Entry e : SkinBundle.get().entries()) {
            ResolvableProfile head = Kits.headProfile(e.name());
            assertInstanceOf(ResolvableProfile.Static.class, head, e.name());
            GameProfile p = head.partialProfile();
            assertEquals(e.name(), p.name());
            assertEquals(offline(e.name()), p.id());
            Property t = p.properties().get("textures").iterator().next();
            assertEquals(e.value(), t.value());
            assertEquals(e.signature(), t.signature());
        }
        ResolvableProfile unknown = Kits.headProfile("Mace_3");
        assertFalse(unknown instanceof ResolvableProfile.Static, "not bundled -> client looks the name up as before");
        assertEquals("Mace_3", unknown.name().orElseThrow());
        for (String m : SkinBundle.get().missing()) assertFalse(Kits.headProfile(m) instanceof ResolvableProfile.Static, m);
    }

    /** AC-SKIN-BUNDLE-2: every tools/skins/overrides/<name>.png is in the jar byte for byte, named by its sha256, with the model its arms show */
    @Test void everyOverrideFileIsBundledWithItsModel() throws Exception {
        DevTree.only();
        Path dir = Path.of("tools/skins/overrides");
        List<String> sources = new ArrayList<>();
        try (var files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".png")).sorted().toList()) {
                String name = f.getFileName().toString().replaceFirst("\\.png$", "");
                sources.add(name.toLowerCase());
                SkinBundle.LocalSkin o = SkinBundle.get().override(name);
                assertNotNull(o, name + " override missing; run python -I tools/skins/fetch_skins.py --overrides-only");
                byte[] src = Files.readAllBytes(f);
                assertEquals(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(src)), o.texture(), name);
                try (InputStream in = SkinBundleTest.class.getClassLoader().getResourceAsStream(o.png())) {
                    assertNotNull(in, name + " png");
                    assertArrayEquals(src, in.readAllBytes(), name + " copied unchanged");
                }
                var img = javax.imageio.ImageIO.read(f.toFile());
                boolean empty = img.getHeight() == 64;
                // the strips a wide arm draws and a slim arm leaves empty (same table as fetch_skins.py SLIM_EMPTY)
                for (int[] r : new int[][]{{50, 16, 2, 4}, {54, 20, 2, 12}, {42, 48, 2, 4}, {46, 52, 2, 12}})
                    for (int y = r[1]; empty && y < r[1] + r[3]; y++)
                        for (int x = r[0]; x < r[0] + r[2]; x++) if (img.getRGB(x, y) >>> 24 != 0) empty = false;
                assertEquals(empty, o.slim(), name + " model");
            }
        }
        for (SkinBundle.LocalSkin o : WorldFixtures.overrides(SkinBundle.get()))
            assertTrue(sources.contains(o.name().toLowerCase()), o.name() + " has no source file under " + dir);
        assertNotNull(SkinBundle.get().override(StrikeJob.SLICEE), "owner-supplied story-era _slicee skin (11-07)");
    }

    @Test void overrideLookupIgnoresCaseAndLeavesTheServerSideSigned() {
        SkinBundle.LocalSkin o = SkinBundle.get().override(StrikeJob.SLICEE);
        assertSame(o, SkinBundle.get().override(StrikeJob.SLICEE.toUpperCase()));
        assertNull(SkinBundle.get().override("Mace_3"));
        assertNull(SkinBundle.get().override(null));
        // server side unchanged: body and panel head still carry the signed real-account property, never the override
        SkinBundle.Entry signed = SkinBundle.get().byName(StrikeJob.SLICEE);
        assertEquals(signed.value(), textures(ArmyFixtures.personProfile(bare(offline(StrikeJob.SLICEE), StrikeJob.SLICEE))));
        assertEquals(signed.value(), textures(Kits.headProfile(StrikeJob.SLICEE).partialProfile()));
        assertNull(SkinBundle.get().byHash(o.texture()), "override texture is not a signed hash");
    }

    /** Owner 11-17: LettuceK's LAW-leader and Cindercrest-captain skins; the era marker picks one, no marker / unknown era falls back to the name */
    @Test void eraOverrideFirstThenTheName() {
        SkinBundle b = SkinBundle.get();
        assertEquals("0889073867e5e3b907088577d106b186a10885c1dcd728056947b4f7ad91fbb1", b.override("LettuceK", "law").texture());
        assertEquals("678ad4ae3a47d6dc725520c313f57a403798fd1a9984efe68bca6b6f98f9e762", b.override("lettucek", "cinder").texture());
        assertNull(b.override("LettuceK", null));
        assertNull(b.override("LettuceK", "spoke"));
        assertSame(b.override(StrikeJob.SLICEE), b.override(StrikeJob.SLICEE, "law"), "no era file: the plain override");
        var marked = SkinBundle.withEra(bare(offline("LettuceK"), "LettuceK"), "law");
        assertEquals("law", SkinBundle.era(marked));
        assertEquals("cinder", SkinBundle.era(SkinBundle.withEra(marked, "cinder")));
        assertEquals(1, SkinBundle.withEra(marked, "cinder").properties().get(SkinBundle.ERA_PROPERTY).size());
        assertNull(SkinBundle.era(bare(offline("LettuceK"), "LettuceK")));
    }

    @Test void parseReadsOverridesAndRejectsBadOnes() {
        String tex = "a".repeat(64);
        JsonObject root = JsonParser.parseString("{\"skins\":{},\"overrides\":{\"Wraith\":{\"texture\":\"" + tex + "\",\"model\":\"classic\"}}}").getAsJsonObject();
        SkinBundle b = SkinBundle.parse(root);
        assertEquals(tex, b.override("wraith").texture());
        assertFalse(b.override("WRAITH").slim());
        assertEquals(SkinBundle.PNG_DIR + tex + ".png", b.override("Wraith").png());
        assertEquals(0, WorldFixtures.overrides(SkinBundle.parse(JsonParser.parseString("{\"skins\":{}}").getAsJsonObject())).size(), "old skins.json without overrides");
        root.getAsJsonObject("overrides").getAsJsonObject("Wraith").addProperty("model", "wide");
        assertThrows(IllegalArgumentException.class, () -> SkinBundle.parse(root));
        root.getAsJsonObject("overrides").getAsJsonObject("Wraith").addProperty("model", "slim");
        root.getAsJsonObject("overrides").getAsJsonObject("Wraith").addProperty("texture", "../x");
        assertThrows(IllegalArgumentException.class, () -> SkinBundle.parse(root));
    }

    /** What fetch_skins.py's cleanup keeps: every PNG in the skins dir is referenced by a signed entry or an override, and vice versa */
    @Test void everyBundledPngIsReferenced() throws IOException {
        java.util.Set<String> referenced = new java.util.HashSet<>();
        for (SkinBundle.Entry e : SkinBundle.get().entries()) referenced.add(e.textureHash());
        for (SkinBundle.LocalSkin o : WorldFixtures.overrides(SkinBundle.get())) referenced.add(o.texture());
        java.util.Set<String> files = new java.util.HashSet<>();
        try (var list = Files.list(RES.resolve(SkinBundle.PNG_DIR))) {
            list.forEach(p -> files.add(p.getFileName().toString().replaceFirst("\\.png$", "")));
        }
        assertEquals(referenced, files);
    }

    @Test void runtimeCodeNeverFetches() throws IOException {
        String src = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/world/SkinBundle.java"));
        for (String banned : List.of("http", "URL", "HttpClient", "SessionService"))
            assertFalse(src.contains(banned + "(") || src.contains("new " + banned), banned);
        String mixin = Files.readString(Path.of("common/src/main/java/io/github/noncontextual/playerecho/mixin/client/PlayerSkinProviderMixin.java"));
        assertTrue(mixin.contains("filter(Files::isRegularFile)"), "only hands the downloader a local file it will read, never a download");
    }
}
