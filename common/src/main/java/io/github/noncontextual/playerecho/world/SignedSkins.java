package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * MineSkin signatures for PNG skins (docs/design/skins_bundle.md「PNG 皮肤自动签名」): a library or datapack PNG is uploaded
 * once to mineskin.org on a background thread, and the signed textures it returns go into every later profile that wears the PNG, so
 * vanilla clients see it. Cache config/playerecho/signed_skins.json keyed by the PNG's sha256 (a changed PNG is a new key); autoSign = false
 * there means nothing is uploaded. Until a PNG is signed, profiles carry only the local marker (modded clients) and vanilla clients see default.
 */
public final class SignedSkins {
    public static final String FILE = "playerecho/signed_skins.json", PACK_DIR = "playerecho/pack_skins", REF = "png:";
    public static final String ENDPOINT = "https://api.mineskin.org/generate/upload", USER_AGENT = "PlayerEcho";
    /** MineSkin without an API key allows about one upload per 6 s */
    static final long INTERVAL_MS = 7_000;
    private static final String DOC = "PlayerEcho: MineSkin signatures of PNG skins by sha256. autoSign = upload unsigned library / datapack PNGs to mineskin.org. "
            + "See docs/design/skins_bundle.md";

    /** One upload; returns MineSkin's response (data.texture.value / signature) */
    public interface Uploader {
        JsonObject upload(byte[] png, boolean slim) throws IOException;
    }

    /** Waits between uploads; tests pass a no-op */
    interface Pause {
        void sleep(long ms) throws InterruptedException;
    }

    private static final SignedSkins OFFLINE = new SignedSkins(null, null, null, ms -> {}, System::currentTimeMillis);
    private static volatile SignedSkins current = OFFLINE;

    private final Path file;
    private final Uploader uploader;
    private final ExecutorService worker;
    private final Pause pause;
    private final LongSupplier clock;
    private final Map<String, Property> signed = new ConcurrentHashMap<>();
    private final Map<String, byte[]> packPngs = new ConcurrentHashMap<>();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final boolean autoSign;
    private long last = Long.MIN_VALUE / 2;

    /** file = null: memory only; uploader = null: never uploads; worker = null: uploads on the caller's thread (tests) */
    SignedSkins(Path file, Uploader uploader, ExecutorService worker, Pause pause, LongSupplier clock) {
        this.file = file;
        this.uploader = uploader;
        this.worker = worker;
        this.pause = pause;
        this.clock = clock;
        JsonObject doc = file == null ? null : read(file);
        if (doc == UNREADABLE) ModLog.LOG.warn("[skins] {} could not be read; PNG auto-signing stays off until it is fixed (nothing is uploaded)", file);
        autoSign = doc != UNREADABLE && (doc == null || !(doc.get("autoSign") instanceof com.google.gson.JsonPrimitive p) || !p.isBoolean() || p.getAsBoolean());
        if (doc != null && doc.get("skins") instanceof JsonObject skins)
            for (var e : skins.entrySet())
                if (e.getKey().matches("[0-9a-f]{64}") && e.getValue() instanceof JsonObject o && o.has("value") && o.has("signature"))
                    signed.put(e.getKey(), new Property("textures", o.get("value").getAsString(), o.get("signature").getAsString()));
        if (file != null && doc == null) save();
    }

    public static SignedSkins get() {
        return current;
    }

    /** Server start: the cache from the config folder, MineSkin on one background thread; library PNGs are queued at once */
    public static void started(MinecraftServer server) {
        ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PlayerEcho skin signing");
            t.setDaemon(true);
            return t;
        });
        SignedSkins s = new SignedSkins(Platform.I.configDir().resolve(FILE), new MineSkin(), worker, Thread::sleep, System::currentTimeMillis);
        current = s;
        Path dir = SkinLibrary.dir();
        for (SkinLibrary.Png p : SkinLibrary.pngs(dir)) if (p.problem() == null) s.library(p.name());
    }

    public static void stopped(MinecraftServer server) {
        SignedSkins s = current;
        current = OFFLINE;
        if (s.worker != null) s.worker.shutdownNow();
    }

    public boolean autoSign() {
        return autoSign && uploader != null;
    }

    /** Signed textures of this PNG, or null */
    public Property textures(String sha) {
        return sha == null ? null : signed.get(sha);
    }

    /** Signed textures of the PNG, or null; an unsigned one is queued for upload (autoSign) */
    public Property sign(byte[] png) {
        String sha = sha256(png);
        Property hit = signed.get(sha);
        if (hit == null) request(sha, png);
        return hit;
    }

    /** sign() for the skin library's file (SkinLibrary.png check) beside the cache file; null when the file is gone, not signed yet, or no server runs */
    public Property library(String name) {
        if (file == null) return null;
        Path png = SkinLibrary.png(file.resolveSibling(Path.of(SkinLibrary.DIR).getFileName().toString()), name);
        if (png == null) return null;
        try {
            return sign(Files.readAllBytes(png));
        } catch (IOException bad) {
            ModLog.dataFailure(png.toString(), bad);
            return null;
        }
    }

    /**
     * The datapack PNGs of the round PackDefs just published (sha256 → bytes, each already checked by SkinLibrary.problem): they replace the
     * previous round's, so a failed or replaced round keeps nothing; each is copied to PACK_DIR for a client in the same game and queued when unsigned
     */
    public void packs(Map<String, byte[]> pngs) {
        packPngs.clear();
        packPngs.putAll(pngs);
        for (var e : pngs.entrySet()) {
            if (file != null) {
                Path out = file.resolveSibling(Path.of(PACK_DIR).getFileName().toString()).resolve(e.getKey() + SkinLibrary.PNG);
                try {
                    if (Files.notExists(out)) {
                        Files.createDirectories(out.getParent());
                        Files.write(out, e.getValue());
                    }
                } catch (IOException bad) {
                    ModLog.dataFailure(out.toString(), bad);
                }
            }
            pack(e.getKey());
        }
    }

    /** Signed textures of a datapack PNG of the current round, or null (then it is queued) */
    public Property pack(String sha) {
        Property hit = signed.get(sha);
        if (hit == null && packPngs.containsKey(sha)) requestPack(sha);
        return hit;
    }

    /** sha256 of a "png:<sha256>" look, or null */
    public static String ref(String skin) {
        return skin != null && skin.startsWith(REF) && skin.substring(REF.length()).matches("[0-9a-f]{64}") ? skin.substring(REF.length()) : null;
    }

    /** The datapack PNG a profile is marked with (SkinCards.MARKER = png:<sha256>), or null */
    public static String marked(GameProfile profile) {
        for (Property p : profile.properties().get(SkinCards.MARKER)) return ref(p.value());
        return null;
    }

    /** Where packs() copies a datapack PNG; the client draws it only when the file passes SkinLibrary's check */
    public static Path packPng(String sha) {
        return Platform.I.configDir().resolve(PACK_DIR).resolve(sha + SkinLibrary.PNG);
    }

    public static Path usablePackPng(String sha) {
        Path p = packPng(sha);
        return Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && SkinLibrary.problem(p) == null ? p : null;
    }

    /** A skins/ datapack entry carrying these signed textures (what /pecho skin export prints) */
    public static JsonObject entry(String name, Property textures) {
        JsonObject out = new JsonObject();
        out.addProperty("format", 1);
        out.addProperty("name", name);
        JsonObject s = new JsonObject();
        s.addProperty("value", textures.value());
        s.addProperty("signature", textures.signature());
        out.add("signed", s);
        return out;
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Slim arms by the same strips SkinLibrary.slim reads; an unreadable image is classic */
    static boolean slim(byte[] png) {
        try {
            var img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            return img != null && SkinLibrary.slim(img.getWidth(), img.getHeight(), img::getRGB);
        } catch (IOException bad) {
            return false;
        }
    }

    private void request(String sha, byte[] png) {
        if (!autoSign() || !queued.add(sha)) return;
        if (worker == null) upload(sha, png);
        else worker.execute(() -> upload(sha, png));
    }

    /** A datapack PNG waits in the queue by its sha only: when its turn comes after a reload dropped it, nothing is uploaded or kept */
    private void requestPack(String sha) {
        if (!autoSign() || !queued.add(sha)) return;
        Runnable job = () -> {
            byte[] png = packPngs.get(sha);
            if (png != null) upload(sha, png);
            else queued.remove(sha);
        };
        if (worker == null) job.run();
        else worker.execute(job);
    }

    /** One upload at a time on the worker; a failed PNG is not retried until the next server start */
    private void upload(String sha, byte[] png) {
        boolean slim = slim(png);
        try {
            long wait = last + INTERVAL_MS - clock.getAsLong();
            if (wait > 0) pause.sleep(wait);
            JsonObject r = uploader.upload(png, slim);
            JsonObject tex = r.getAsJsonObject("data").getAsJsonObject("texture");
            Property p = new Property("textures", tex.get("value").getAsString(), tex.get("signature").getAsString());
            SkinBundle.Skin skin = SkinBundle.decode(p.value());
            if (skin == null || !skin.url().matches("https?://textures[.]minecraft[.]net/texture/[0-9a-fA-F]+"))
                throw new IOException("mineskin answer has no textures.minecraft.net skin");
            if (skin.slim() != slim) throw new IOException("mineskin signed the " + (slim ? "slim" : "classic") + " PNG as " + (skin.slim() ? "slim" : "classic"));
            signed.put(sha, p);
            save();
            ModLog.LOG.info("[skins] signed {} ({}) via mineskin.org", sha.substring(0, 12), slim ? "slim" : "classic");
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException bad) {
            ModLog.LOG.warn("[skins] mineskin.org signing of {} failed; vanilla clients keep the default skin until the next start: {}", sha.substring(0, 12), bad.toString());
        } finally {
            last = clock.getAsLong();
        }
    }

    /** read() of a cache file that exists but cannot be read or parsed: auto-signing is off (the admin may have written autoSign: false) */
    private static final JsonObject UNREADABLE = new JsonObject();

    private static JsonObject read(Path file) {
        try {
            if (Files.notExists(file)) return null;
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException bad) {
            ModLog.dataFailure(file.toString(), bad);
            return UNREADABLE;
        }
    }

    private synchronized void save() {
        if (file == null) return;
        JsonObject doc = new JsonObject();
        doc.addProperty("_doc", DOC);
        doc.addProperty("autoSign", autoSign);
        JsonObject skins = new JsonObject();
        new java.util.TreeMap<>(signed).forEach((sha, p) -> {
            JsonObject o = new JsonObject();
            o.addProperty("value", p.value());
            o.addProperty("signature", p.signature());
            skins.add(sha, o);
        });
        doc.add("skins", skins);
        try {
            Files.createDirectories(file.getParent());
            JsonFiles.writeAtomic(file, new GsonBuilder().setPrettyPrinting().create().toJson(doc));
        } catch (IOException bad) {
            ModLog.dataFailure(file.toString(), bad);
        }
    }

    /** POST /generate/upload (multipart file + variant + visibility); slim also goes in the query (skins_bundle.md: the form field alone is ignored) */
    static final class MineSkin implements Uploader {
        private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

        @Override
        public JsonObject upload(byte[] png, boolean slim) throws IOException {
            String boundary = "PlayerEcho" + Long.toHexString(System.nanoTime());
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            String variant = slim ? "slim" : "classic";
            for (String[] f : new String[][]{{"variant", variant}, {"visibility", "1"}})
                body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f[0] + "\"\r\n\r\n" + f[1] + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.writeBytes(png);
            body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT + (slim ? "?model=slim&variant=slim" : "")))
                    .timeout(Duration.ofSeconds(60))
                    .header("User-Agent", USER_AGENT)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                    .build();
            HttpResponse<String> r;
            try {
                r = http.send(req, HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", stop);
            }
            if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode() + " " + r.body().substring(0, Math.min(200, r.body().length())));
            return JsonParser.parseString(r.body()).getAsJsonObject();
        }
    }
}
