package io.github.noncontextual.playerecho.world;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** MineSkin signatures (skins_bundle.md「PNG 皮肤自动签名」, owner 12-17): built-ins carry them; PNGs are signed once per sha256, never in tests over the network */
class SignedSkinsTest {
    @TempDir Path tmp;

    static byte[] png(int rgb, boolean slim) throws IOException {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 64; x++) for (int y = 0; y < 64; y++) img.setRGB(x, y, 0xff000000 | rgb);
        if (slim) for (int[] r : SkinLibrary.SLIM_EMPTY)
            for (int x = r[0]; x < r[0] + r[2]; x++) for (int y = r[1]; y < r[1] + r[3]; y++) img.setRGB(x, y, 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Fake MineSkin: records uploads, answers with a texture whose model is what it was asked for (or forced) */
    static final class Fake implements SignedSkins.Uploader {
        final List<Boolean> calls = new ArrayList<>();
        Boolean answerSlim;

        @Override
        public JsonObject upload(byte[] png, boolean slim) {
            calls.add(slim);
            boolean s = answerSlim != null ? answerSlim : slim;
            String tex = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + Integer.toHexString(calls.size()) + "abc\""
                    + (s ? ",\"metadata\":{\"model\":\"slim\"}" : "") + "}}}";
            return JsonParser.parseString("{\"data\":{\"texture\":{\"value\":\"" + Base64.getEncoder().encodeToString(tex.getBytes(StandardCharsets.UTF_8))
                    + "\",\"signature\":\"c2ln" + calls.size() + "\"}}}").getAsJsonObject();
        }
    }

    SignedSkins signer(Fake fake) {
        return new SignedSkins(tmp.resolve("signed_skins.json"), fake, null, ms -> fail("first upload must not wait"), () -> 0L);
    }

    static GameProfile bare(String name) {
        return new GameProfile(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)), name, new PropertyMap(ImmutableMultimap.of()));
    }

    @Test void builtinWraithAndEveryOverrideCarryASignatureWithItsModel() {
        SkinCards.Skin wraith = SkinCards.get().skin("wraith");
        assertNotNull(wraith.signed(), "wraith card signed (MineSkin 12-17)");
        assertFalse(SkinBundle.decode(wraith.signed().value()).slim());
        assertEquals("wraith", wraith.local(), "modded clients keep drawing wraith.png");
        for (SkinBundle.LocalSkin o : WorldFixtures.overrides(SkinBundle.get())) {
            assertNotNull(o.signed(), o.name());
            assertEquals(o.slim(), SkinBundle.decode(o.signed().value()).slim(), o.name() + " slim metadata kept");
        }
        GameProfile law = SkinCards.get().apply(bare("LettuceK"), new SkinCards.Look(null, "LettuceK", "law"), true);
        assertEquals(SkinBundle.get().override("LettuceK", "law").signed(), law.properties().get("textures").iterator().next(), "the era picks its own signature");
        GameProfile plain = SkinCards.get().apply(bare("LettuceK"), new SkinCards.Look(null, "LettuceK", null), true);
        assertEquals(SkinBundle.get().byName("LettuceK").property(), plain.properties().get("textures").iterator().next(), "no plain LettuceK override: account skin");
        assertEquals(SkinBundle.get().override("LettuceK", "cinder").signed(),
                SkinBundle.get().headProfile("LettuceK", "cinder").properties().get("textures").iterator().next());
    }

    /** Owner 12-17: a pool name with no Mojang account (or no custom skin) gets vanilla's default skin: no textures, no marker, no wraith.png */
    @Test void poolNamesWithoutAnAccountStayVanillaDefault() {
        int n = 0;
        for (String name : io.github.noncontextual.playerecho.army.NameRules.poolNames()) {
            if (!SkinBundle.get().missing().contains(name)) continue;
            n++;
            GameProfile p = SkinCards.get().apply(bare(name), SkinCards.get().person(name, null), true);
            assertTrue(p.properties().get("textures").isEmpty(), name);
            assertTrue(p.properties().get(SkinCards.MARKER).isEmpty(), name);
            assertNull(SkinCards.get().local(p), name);
        }
        assertTrue(n > 0, "skins.json lists pool names without an account");
    }

    @Test void signedOncePerPngAndTheCacheSurvivesARestart() throws IOException {
        Fake fake = new Fake();
        byte[] slim = png(0x336699, true);
        SignedSkins s = signer(fake);
        assertNull(s.sign(slim), "first sight queues the upload");
        Property got = s.sign(slim);
        assertNotNull(got);
        assertEquals(List.of(true), fake.calls, "one upload, as slim");
        assertTrue(SkinBundle.decode(got.value()).slim(), "slim metadata preserved");
        Fake again = new Fake();
        assertEquals(got, signer(again).sign(slim), "cache file hit after restart");
        assertEquals(List.of(), again.calls);
        assertTrue(Files.readString(tmp.resolve("signed_skins.json")).contains(SignedSkins.sha256(slim)));
    }

    @Test void aChangedPngIsSignedAgainAndAWrongModelIsNotKept() throws IOException {
        Fake fake = new Fake();
        SignedSkins s = new SignedSkins(tmp.resolve("signed_skins.json"), fake, null, ms -> {}, () -> 0L);
        byte[] a = png(0x336699, false), b = png(0x336698, false);
        s.sign(a);
        assertNull(s.sign(b), "new sha256 = not signed yet");
        assertNotNull(s.textures(SignedSkins.sha256(b)));
        assertEquals(2, fake.calls.size());
        assertNotEquals(s.textures(SignedSkins.sha256(a)), s.textures(SignedSkins.sha256(b)));
        fake.answerSlim = true;
        byte[] c = png(0x112233, false);
        s.sign(c);
        assertNull(s.textures(SignedSkins.sha256(c)), "MineSkin signed a classic PNG as slim: dropped");
        s.sign(c);
        assertEquals(3, fake.calls.size(), "a failed PNG is not retried in the same run");
    }

    @Test void autoSignOffUploadsNothing() throws IOException {
        Files.writeString(tmp.resolve("signed_skins.json"), "{\"autoSign\": false, \"skins\": {}}");
        Fake fake = new Fake();
        SignedSkins s = signer(fake);
        assertFalse(s.autoSign());
        assertNull(s.sign(png(0x336699, false)));
        byte[] pack = png(0x445566, true);
        s.packs(java.util.Map.of(SignedSkins.sha256(pack), pack));
        assertNull(s.pack(SignedSkins.sha256(pack)));
        assertEquals(List.of(), fake.calls);
    }

    @Test void uploadsWaitTheIntervalBetweenRequests() throws IOException {
        Fake fake = new Fake();
        List<Long> waits = new ArrayList<>();
        SignedSkins s = new SignedSkins(null, fake, null, waits::add, () -> 1_000L);
        s.sign(png(1, false));
        s.sign(png(2, false));
        assertEquals(List.of(SignedSkins.INTERVAL_MS), waits);
    }

    @Test void pngLooksCarryTheMarkerAndTheSignatureOnceThereIsOne() throws IOException {
        byte[] data = png(0x778899, false);
        String sha = SignedSkins.sha256(data);
        GameProfile p = SkinCards.get().apply(bare("Cloak"), new SkinCards.Look(SignedSkins.REF + sha, null, null), true);
        assertEquals(SignedSkins.REF + sha, p.properties().get(SkinCards.MARKER).iterator().next().value());
        assertEquals(sha, SignedSkins.marked(p));
        assertTrue(p.properties().get("textures").isEmpty(), "unsigned: vanilla clients see default");
        assertNull(SignedSkins.ref("png:../x"));
    }

    /** 缓存文件读不出（坏 JSON）时不知道管理员是否关了 autoSign：按关处理，什么都不上传，文件不被覆盖 */
    @Test void unreadableConfigKeepsAutoSignOff() throws IOException {
        Path file = tmp.resolve("signed_skins.json");
        Files.writeString(file, "{\"autoSign\": false, \"skins\": {");
        Fake fake = new Fake();
        SignedSkins s = signer(fake);
        assertFalse(s.autoSign());
        assertNull(s.sign(png(0x123456, false)));
        byte[] pack = png(0x654321, false);
        s.packs(java.util.Map.of(SignedSkins.sha256(pack), pack));
        assertEquals(List.of(), fake.calls);
        assertEquals("{\"autoSign\": false, \"skins\": {", Files.readString(file));
    }

    /** 数据包 PNG 只按当前一轮留；排队中被下一轮去掉的不上传，旧字节不留 */
    @Test void packPngsFollowTheCurrentRoundOnly() throws IOException {
        Fake fake = new Fake();
        List<Runnable> tasks = new ArrayList<>();
        var worker = new java.util.concurrent.AbstractExecutorService() {
            @Override public void execute(Runnable r) { tasks.add(r); }
            @Override public void shutdown() {}
            @Override public List<Runnable> shutdownNow() { return List.of(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long t, java.util.concurrent.TimeUnit u) { return true; }
        };
        SignedSkins s = new SignedSkins(tmp.resolve("signed_skins.json"), fake, worker, ms -> {}, () -> 0L);
        byte[] a = png(0x111111, false), b = png(0x222222, false);
        String shaA = SignedSkins.sha256(a), shaB = SignedSkins.sha256(b);
        s.packs(java.util.Map.of(shaA, a));
        assertEquals(1, tasks.size(), "round 1 queues A");
        s.packs(java.util.Map.of(shaB, b));
        assertNull(s.pack(shaA), "A is not in the current round");
        tasks.forEach(Runnable::run);
        assertEquals(1, fake.calls.size(), "only B is uploaded; A was dropped before its turn");
        assertNull(s.textures(shaA));
        assertNotNull(s.textures(shaB));
        s.packs(java.util.Map.of());
        assertNotNull(s.pack(shaB), "a signature stays cached by sha after its round is gone");
    }
}
