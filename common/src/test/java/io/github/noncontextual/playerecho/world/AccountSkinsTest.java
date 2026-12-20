package io.github.noncontextual.playerecho.world;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import io.github.noncontextual.playerecho.army.BotProfiles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** preset:account 的运行时查皮（作者 12-17）：不联网，接口换成假的 */
class AccountSkinsTest {
    final AtomicLong now = new AtomicLong(1_000_000);
    final List<Runnable> tasks = new ArrayList<>();
    final Fake api = new Fake();

    static Property skin(String hash) {
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + hash + "\"}}}";
        return new Property("textures", Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)), "sig-" + hash);
    }

    static final class Fake implements AccountSkins.Api {
        final Map<String, Property> accounts = new HashMap<>();
        final List<List<String>> batches = new ArrayList<>();
        int sessions;
        IOException fail;

        @Override public Map<String, UUID> uuids(List<String> names) throws IOException {
            batches.add(List.copyOf(names));
            IOException f = fail;
            onUuids.run();
            if (f != null) throw f;
            Map<String, UUID> out = new HashMap<>();
            for (String n : names) if (accounts.containsKey(n.toLowerCase())) out.put(n.toLowerCase(), UUID.nameUUIDFromBytes(n.toLowerCase().getBytes()));
            return out;
        }

        /** 每次 sessionserver 调用前跑（测试用来模拟慢请求、换世界） */
        Runnable onSession = () -> {};
        Runnable onUuids = () -> {};

        @Override public Property textures(UUID account) {
            onSession.run();
            sessions++;
            for (var e : accounts.entrySet()) if (UUID.nameUUIDFromBytes(e.getKey().getBytes()).equals(account)) return e.getValue();
            return null;
        }
    }

    void install() {
        AccountSkins.install(api, tasks::add, now::get);
    }

    void run() {
        while (!tasks.isEmpty()) tasks.removeFirst().run();
    }

    @AfterEach void clear() {
        AccountSkins.clearRuntime();
    }

    static Property dressed(String name) {
        var p = BotProfiles.dress(new GameProfile(UUID.randomUUID(), name), new SkinCards.Look(null, name, null), true).properties().get("textures");
        return p.isEmpty() ? null : p.iterator().next();
    }

    @Test void lookupRunsOffTheCallerAndTheSkinIsAppliedWhenItArrives() {
        api.accounts.put("realguy", skin("aa11"));
        install();
        AccountSkins.want("RealGuy");
        assertTrue(api.batches.isEmpty(), "want only queues");
        assertTrue(AccountSkins.waiting("RealGuy"));
        run();
        assertFalse(AccountSkins.waiting("RealGuy"));
        assertEquals(List.of(List.of("RealGuy")), api.batches);
        Property tex = dressed("RealGuy");
        assertNotNull(tex);
        assertEquals("sig-aa11", tex.signature());
        assertNull(dressed("SomebodyElse"), "names never wanted are left alone");
    }

    @Test void namesGoTenPerBulkRequest() {
        install();
        for (int i = 0; i < 12; i++) AccountSkins.want("Name" + i);
        assertEquals(1, tasks.size(), "one worker drains the queue");
        run();
        assertEquals(List.of(10, 2), api.batches.stream().map(List::size).toList());
        assertEquals(0, api.sessions, "no account, no sessionserver call");
    }

    @Test void negativeResultsAreCachedForTheirTtl() {
        api.accounts.put("defaultskin", new Property("textures", Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8)), "sig"));
        install();
        AccountSkins.want("NotAnAccount");
        AccountSkins.want("DefaultSkin");
        run();
        AccountSkins.want("NotAnAccount");
        AccountSkins.want("DefaultSkin");
        run();
        assertEquals(1, api.batches.size(), "cached");
        now.addAndGet(AccountSkins.NEGATIVE_TTL + 1);
        AccountSkins.want("NotAnAccount");
        run();
        assertEquals(2, api.batches.size(), "asked again after the TTL");
        assertNull(AccountSkins.texture("NotAnAccount"));
        assertNull(AccountSkins.texture("DefaultSkin"), "an account without a custom skin = vanilla");
    }

    @Test void rateLimitBacksOffAndDoubles() {
        api.fail = new AccountSkins.RateLimited("api.mojang.com");
        api.accounts.put("later", skin("bb22"));
        install();
        AccountSkins.want("First");
        run();
        assertEquals(1, api.batches.size());
        AccountSkins.want("Second");
        run();
        assertEquals(1, api.batches.size(), "no request while backing off");
        assertNull(AccountSkins.texture("Second"), "rate-limited = vanilla");
        now.addAndGet(AccountSkins.BACKOFF_MIN + 1);
        AccountSkins.want("Third");
        run();
        assertEquals(2, api.batches.size(), "retried after the backoff");
        now.addAndGet(AccountSkins.BACKOFF_MIN + 1);
        AccountSkins.want("Fourth");
        run();
        assertEquals(2, api.batches.size(), "second backoff is twice as long");
        now.addAndGet(AccountSkins.BACKOFF_MIN);
        api.fail = null;
        AccountSkins.want("Later");
        run();
        assertEquals(3, api.batches.size());
        assertEquals("sig-bb22", AccountSkins.texture("Later").signature());
    }

    @Test void offlineGivesVanillaAndRetriesLater() {
        api.fail = new IOException("no route to host");
        install();
        AccountSkins.want("RealGuy");
        run();
        AccountSkins.want("RealGuy");
        run();
        assertEquals(1, api.batches.size());
        assertNull(dressed("RealGuy"));
        AccountSkins.clearRuntime();
        AccountSkins.want("RealGuy");
        assertTrue(tasks.isEmpty() && !AccountSkins.waiting("RealGuy"), "lookups off (GameTest, unit tests) = vanilla, nothing queued");
    }

    @Test void aBotKeepsItsSkinAcrossRespawn() {
        api.accounts.put("realguy", skin("aa11"));
        install();
        AccountSkins.want("RealGuy");
        run();
        assertEquals("sig-aa11", dressed("RealGuy").signature());
        api.accounts.put("realguy", skin("cc33"));
        now.addAndGet(AccountSkins.POSITIVE_TTL + 1);
        AccountSkins.want("RealGuy");
        run();
        assertEquals(1, api.batches.size(), "respawn does not ask again");
        assertEquals("sig-aa11", dressed("RealGuy").signature());

        AccountSkins.want("SlowGuy");
        now.addAndGet(AccountSkins.MAX_WAIT_MS);
        assertFalse(AccountSkins.waiting("SlowGuy"), "the join queue stops waiting");
        assertNull(dressed("SlowGuy"));
        api.accounts.put("slowguy", skin("dd44"));
        run();
        assertNull(dressed("SlowGuy"), "a late answer does not change a Bot already wearing vanilla");
    }

    /** 账号皮缓存只给「穿同名账号皮」的卡；同名 Bot 之后明写 vanilla 或别人的人物皮，不被旧签名盖掉 */
    @Test void anExplicitSkinBeatsTheAccountCache() {
        api.accounts.put("realguy", skin("aa11"));
        install();
        AccountSkins.want("RealGuy");
        run();
        assertEquals("sig-aa11", dressed("RealGuy").signature());
        assertTrue(BotProfiles.dress(new GameProfile(UUID.randomUUID(), "RealGuy"), SkinCards.Look.NONE, true).properties().get("textures").isEmpty(), "skin vanilla");
        assertTrue(BotProfiles.dress(new GameProfile(UUID.randomUUID(), "RealGuy"), new SkinCards.Look(null, "SomeoneElse", null), true).properties().get("textures").stream()
                .noneMatch(p -> "sig-aa11".equals(p.signature())), "another person's skin");
    }

    /** 世界 A 的查询在换到世界 B 之后才回来（429）：不动 B 的退避，也不删 B 里同名的 IN_FLIGHT */
    @Test void aLookupFromThePreviousWorldTouchesNothing() {
        install();
        api.fail = new AccountSkins.RateLimited("api.mojang.com");
        api.accounts.put("shared", skin("ee55"));
        boolean[] inFlight = {false};
        api.onUuids = () -> {
            api.fail = null;
            api.onUuids = () -> inFlight[0] = AccountSkins.waiting("Shared");
            install();
            AccountSkins.want("Shared");
        };
        AccountSkins.want("Shared");
        run();
        assertEquals(2, api.batches.size(), "world B asks Mojang: the stale 429 set no backoff");
        assertTrue(inFlight[0], "world B's request for the same name stayed in flight");
        assertEquals("sig-ee55", AccountSkins.texture("Shared").signature());
    }

    /** 一批里先查到的名字立刻可用，不等同批的慢请求 */
    @Test void eachNameIsPublishedAsSoonAsItResolves() {
        api.accounts.put("fast", skin("f001"));
        api.accounts.put("slow", skin("5103"));
        install();
        AccountSkins.want("Fast");
        AccountSkins.want("Slow");
        Property[] seen = new Property[1];
        api.onSession = () -> {
            if (api.sessions == 1) {
                now.addAndGet(2_000);
                seen[0] = dressed("Fast");
            }
        };
        run();
        assertNotNull(seen[0], "Fast spawned while Slow was still being asked");
        assertEquals("sig-f001", seen[0].signature());
    }

    /** 上线队列已不等的名字不再查，队列不被拖住 */
    @Test void namesPastTheirDeadlineAreDropped() {
        api.accounts.put("late", skin("1a7e"));
        install();
        AccountSkins.want("Late");
        now.addAndGet(AccountSkins.MAX_WAIT_MS);
        run();
        assertEquals(List.of(), api.batches);
        assertFalse(AccountSkins.waiting("Late"));
        assertNull(dressed("Late"), "already on field in vanilla");
    }

    /** 钉住的皮满 4096 条时去掉最久没用的一条，不整表清空 */
    @Test void pinnedSkinsEvictTheLeastRecentlyUsedOnly() {
        install();
        int n = 4096;
        for (int i = 0; i <= n; i++) api.accounts.put("p" + i, skin(Integer.toHexString(i + 1)));
        for (int i = 0; i < n; i++) AccountSkins.want("P" + i);
        run();
        for (int i = 0; i < n; i++) assertNotNull(AccountSkins.texture("P" + i), "P" + i);
        AccountSkins.texture("P0");
        AccountSkins.want("P" + n);
        run();
        assertNotNull(AccountSkins.texture("P" + n));
        for (int i = 0; i <= n; i++) api.accounts.put("p" + i, skin("cafe"));
        now.addAndGet(AccountSkins.POSITIVE_TTL + 1);
        assertEquals("sig-1", AccountSkins.texture("P0").signature(), "recently used, kept");
        assertEquals("sig-3", AccountSkins.texture("P2").signature(), "only the least recently used one (P1) went");
    }
}
