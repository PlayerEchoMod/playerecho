package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.properties.Property;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * 皮肤 preset:account 而名字不在 skins.json 的 Bot（如 smp 生成的名字，skins_bundle.md「兵种的正版账号皮」）：开服时向 Mojang 查同名正版账号的带签名皮肤。
 * 查询在自己的线程上做，不占服务器线程：名字批量换 UUID（POST api.mojang.com/profiles/minecraft，一次至多 10 个），再逐个到 sessionserver 取 textures。
 * 结果按名字缓存（有皮 POSITIVE_TTL，没有账号 / 没有自定义皮 NEGATIVE_TTL，断网 ERROR_TTL，被限流到退避结束），HTTP 429 后指数退避。
 * 上线队列等结果至多 MAX_WAIT_MS（NullArmy.tick）；第一次穿上的结果钉在这个名字上直到停服，重生不换皮。GameTest 与单测不联网（api = null）。
 */
public final class AccountSkins {
    public static final int BATCH = 10;
    static final long POSITIVE_TTL = Duration.ofHours(6).toMillis(), NEGATIVE_TTL = Duration.ofHours(1).toMillis(),
            ERROR_TTL = Duration.ofMinutes(5).toMillis(), BACKOFF_MIN = Duration.ofSeconds(30).toMillis(),
            BACKOFF_MAX = Duration.ofMinutes(10).toMillis(), MAX_WAIT_MS = 3000;
    private static final int MAX_CACHE = 4096;

    /** Mojang 的两个接口；测试换成假的 */
    public interface Api {
        /** 名字 → 账号 UUID（键小写），不存在的名字不在结果里；names 至多 BATCH 个 */
        Map<String, UUID> uuids(List<String> names) throws IOException;

        /** 账号的带签名 textures 属性；没有为 null */
        Property textures(UUID account) throws IOException;
    }

    public static final class RateLimited extends IOException {
        public RateLimited(String what) { super(what); }
    }

    private record Entry(Property texture, long until) {}

    /** 排队的一个名字：generation = 排队时的服务器运行（换世界后旧的一律作废），deadline = 上线队列不再等它的时刻 */
    private record Wanted(String name, int generation, long deadline) {}

    private static final Map<String, Entry> CACHE = lru();
    private static final ConcurrentHashMap<String, Long> IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Map<String, Optional<Property>> PINNED = lru();
    private static final ConcurrentLinkedQueue<Wanted> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean DRAINING = new AtomicBoolean();
    private static volatile Api api;
    private static volatile Executor executor;
    private static volatile LongSupplier clock = System::currentTimeMillis;
    private static volatile long backoffUntil, backoffMs;
    /** 每次开服 / 清空加 1：上一个世界还在路上的查询回来时对不上，不碰这个世界的缓存、退避与 IN_FLIGHT */
    private static volatile int generation;

    /** 满 MAX_CACHE 时去掉最久没用的一条（不整表清空：钉住的皮不会成批丢掉） */
    private static <V> Map<String, V> lru() {
        return java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, V>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > MAX_CACHE;
            }
        });
    }

    private AccountSkins() {}

    /** 开服：联网查（GameTest 服不查） */
    public static void start(MinecraftServer server) {
        install(server instanceof net.minecraft.gametest.framework.GameTestServer ? null : new Http(), null, System::currentTimeMillis);
    }

    /** 测试用：换接口、执行器（null = 自己的后台线程）与时钟，清空缓存 */
    public static void install(Api lookup, Executor runner, LongSupplier now) {
        clearRuntime();
        api = lookup;
        executor = runner;
        clock = now;
    }

    public static void clearRuntime() {
        generation++;
        api = null;
        CACHE.clear();
        IN_FLIGHT.clear();
        PINNED.clear();
        QUEUE.clear();
        backoffUntil = backoffMs = 0;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** 这名 Bot 要穿同名账号的皮：缓存里没有就排进查询（立即返回）；名字须先过 PlayerNames.encodable（Players.account） */
    public static void want(String name) {
        Api a = api;
        if (a == null || name == null) return;
        String k = key(name);
        long now = clock.getAsLong();
        Entry e = CACHE.get(k);
        if (PINNED.containsKey(k) || e != null && e.until > now || IN_FLIGHT.containsKey(k)) return;
        if (now < backoffUntil) {
            put(k, null, backoffUntil);
            return;
        }
        IN_FLIGHT.put(k, now);
        QUEUE.add(new Wanted(name, generation, now + MAX_WAIT_MS));
        kick();
    }

    /** 查询还在路上且没等满 MAX_WAIT_MS：上线队列先让别人走 */
    public static boolean waiting(String name) {
        Long since = name == null ? null : IN_FLIGHT.get(key(name));
        return since != null && clock.getAsLong() - since < MAX_WAIT_MS;
    }

    /**
     * 组档案时问：这个名字要穿的账号皮，没有 = null（原版默认皮）。没 want 过的名字不管；
     * 第一次回答之后钉住，同名重生穿同一张（查询超时后迟到的结果也不再换）
     */
    public static Property texture(String name) {
        if (name == null) return null;
        String k = key(name);
        Optional<Property> pinned = PINNED.get(k);
        if (pinned != null) return pinned.orElse(null);
        Entry e = CACHE.get(k);
        if (e == null && !IN_FLIGHT.containsKey(k)) return null;
        Optional<Property> got = Optional.ofNullable(e == null ? null : e.texture);
        Optional<Property> was = PINNED.putIfAbsent(k, got);
        return (was != null ? was : got).orElse(null);
    }

    private static void put(String k, Property texture, long until) {
        CACHE.put(k, new Entry(texture, until));
    }

    private static void kick() {
        if (!DRAINING.compareAndSet(false, true)) return;
        Executor ex = executor;
        if (ex == null) ex = Worker.POOL;
        ex.execute(AccountSkins::drain);
    }

    private static void drain() {
        try {
            while (true) {
                List<Wanted> batch = new ArrayList<>();
                long now = clock.getAsLong();
                for (Wanted w; batch.size() < BATCH && (w = QUEUE.poll()) != null; ) {
                    if (w.generation() != generation) continue;
                    // 上线队列已经不等它了（按默认皮上线并钉住）：不再查，队列不被过期的名字拖住
                    if (now >= w.deadline()) dropLate(w.name());
                    else batch.add(w);
                }
                if (batch.isEmpty()) {
                    if (QUEUE.isEmpty()) break;
                    continue;
                }
                lookup(batch);
            }
        } finally {
            DRAINING.set(false);
        }
        if (!QUEUE.isEmpty()) kick();
    }

    /** 一批（同一次服务器运行）：名字换 UUID 后逐个取皮，每取到一个立刻发布，不等整批；查询期间换了世界就什么都不写 */
    private static void lookup(List<Wanted> batch) {
        Api a = api;
        int gen = batch.getFirst().generation();
        List<String> names = batch.stream().map(Wanted::name).toList();
        List<Wanted> open = new ArrayList<>(batch);
        long until = 0;
        try {
            if (a == null) throw new IOException("lookups off");
            if (clock.getAsLong() < backoffUntil) throw new RateLimited("backing off");
            Map<String, UUID> ids = a.uuids(names);
            for (var it = open.iterator(); it.hasNext(); ) {
                Wanted w = it.next();
                UUID id = ids.get(key(w.name()));
                if (id != null && clock.getAsLong() >= w.deadline()) {
                    if (gen != generation) return;
                    dropLate(w.name());
                } else {
                    Property tex = id == null ? null : a.textures(id);
                    if (gen != generation) return;
                    publish(w.name(), tex != null && tex.signature() != null && SkinBundle.decode(tex.value()) != null ? tex : null);
                }
                it.remove();
            }
            backoffMs = 0;
        } catch (RateLimited limited) {
            if (gen != generation) return;
            long now = clock.getAsLong();
            if (now >= backoffUntil) {
                backoffMs = backoffMs == 0 ? BACKOFF_MIN : Math.min(BACKOFF_MAX, backoffMs * 2);
                backoffUntil = now + backoffMs;
                ModLog.LOG.info("Mojang skin lookups rate-limited; next try in {} s", backoffMs / 1000);
            }
            until = backoffUntil;
        } catch (IOException | RuntimeException failure) {
            ModLog.LOG.debug("account skin lookup failed for {}: {}", names, failure.toString());
            until = clock.getAsLong() + ERROR_TTL;
        }
        if (gen != generation) return;
        for (Wanted w : open) {
            put(key(w.name()), null, until);
            IN_FLIGHT.remove(key(w.name()));
        }
    }

    /** 等满 MAX_WAIT_MS 的名字已按默认皮上线：钉成默认皮（同 texture() 超时那一下），不再查 */
    private static void dropLate(String name) {
        String k = key(name);
        PINNED.putIfAbsent(k, Optional.empty());
        IN_FLIGHT.remove(k);
    }

    private static void publish(String name, Property texture) {
        String k = key(name);
        put(k, texture, clock.getAsLong() + (texture != null ? POSITIVE_TTL : NEGATIVE_TTL));
        IN_FLIGHT.remove(k);
    }

    private static final class Worker {
        static final Executor POOL = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "PlayerEcho account skins");
            t.setDaemon(true);
            return t;
        });
    }

    /** Mojang 公开接口 */
    static final class Http implements Api {
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        private HttpResponse<String> send(HttpRequest.Builder req) throws IOException {
            try {
                var res = client.send(req.timeout(Duration.ofSeconds(8)).header("User-Agent", "PlayerEcho").build(), HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() == 429) throw new RateLimited(res.uri().getHost());
                return res;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override public Map<String, UUID> uuids(List<String> names) throws IOException {
            JsonArray body = new JsonArray();
            names.forEach(body::add);
            var res = send(HttpRequest.newBuilder(URI.create("https://api.mojang.com/profiles/minecraft"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())));
            if (res.statusCode() != 200) throw new IOException("profiles HTTP " + res.statusCode());
            Map<String, UUID> out = new HashMap<>();
            for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                out.put(key(o.get("name").getAsString()), undashed(o.get("id").getAsString()));
            }
            return out;
        }

        @Override public Property textures(UUID account) throws IOException {
            var res = send(HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/"
                    + account.toString().replace("-", "") + "?unsigned=false")).GET());
            if (res.statusCode() == 204 || res.statusCode() == 404) return null;
            if (res.statusCode() != 200) throw new IOException("session HTTP " + res.statusCode());
            JsonObject prof = JsonParser.parseString(res.body()).getAsJsonObject();
            if (prof.get("properties") instanceof JsonArray props) for (JsonElement p : props) {
                JsonObject o = p.getAsJsonObject();
                if ("textures".equals(o.get("name").getAsString()) && o.has("signature"))
                    return new Property("textures", o.get("value").getAsString(), o.get("signature").getAsString());
            }
            return null;
        }

        static UUID undashed(String hex) {
            return UUID.fromString(hex.replaceFirst("(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}+)", "$1-$2-$3-$4-$5"));
        }
    }
}
