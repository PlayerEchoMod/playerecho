package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** design/token_banner_1213.md §2、§6 */
class TokenBannersTest {
    static final Predicate<String> KNOWN = Set.of("minecraft:flower", "minecraft:border", "minecraft:base")::contains;

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void restore() {
        WorldState.root().remove(TokenBanners.KEY);
    }

    static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    void savedShapeRoundTrips() {
        JsonObject raw = json("""
                {"base":"red","patterns":[{"pattern":"minecraft:flower","color":"yellow"},{"pattern":"minecraft:border","color":"black"}]}""");
        TokenBanners.Spec spec = TokenBanners.parse(raw, KNOWN);
        assertEquals(new TokenBanners.Spec("red", List.of(new FactionDefs.BannerLayer("minecraft:flower", "yellow"),
                new FactionDefs.BannerLayer("minecraft:border", "black"))), spec);
        assertEquals(raw, TokenBanners.json(spec));
    }

    @Test
    void anyInvalidPartRejectsTheWholeBanner() {
        for (String bad : List.of(
                "[]",
                "{\"patterns\":[]}",
                "{\"base\":\"crimson\",\"patterns\":[]}",
                "{\"base\":\"red\"}",
                "{\"base\":\"red\",\"patterns\":[{\"pattern\":\"minecraft:nope\",\"color\":\"red\"}]}",
                "{\"base\":\"red\",\"patterns\":[{\"pattern\":\"minecraft:flower\",\"color\":\"rose\"}]}",
                "{\"base\":\"red\",\"patterns\":[{\"pattern\":3,\"color\":\"red\"}]}",
                "{\"base\":\"red\",\"patterns\":[\"minecraft:flower\"]}"))
            assertThrows(IllegalArgumentException.class, () -> TokenBanners.parse(JsonParser.parseString(bad), KNOWN), bad);
    }

    @Test
    void sixteenLayersIsTheCap() {
        TokenBanners.Spec spec = new TokenBanners.Spec("white", List.of());
        for (int i = 0; i < TokenBanners.MAX_LAYERS; i++) spec = spec.plus(new FactionDefs.BannerLayer("minecraft:flower", "black"));
        assertEquals(16, TokenBanners.MAX_LAYERS);
        assertEquals(spec, TokenBanners.parse(TokenBanners.json(spec), KNOWN), "16 layers are accepted");
        TokenBanners.Spec over = spec.plus(new FactionDefs.BannerLayer("minecraft:flower", "black"));
        assertThrows(IllegalArgumentException.class, () -> TokenBanners.parse(TokenBanners.json(over), KNOWN), "17 layers are rejected");
        assertEquals(TokenBanners.MAX_LAYERS - 1, spec.withoutLast().layers().size());
        TokenBanners.Spec bare = new TokenBanners.Spec("black", List.of());
        assertSame(bare, bare.withoutLast(), "removing from an empty banner changes nothing");
        assertEquals("red", bare.withBase("red").base());
    }

    @Test
    void onlyBannerTokensAreCustomizable() {
        assertTrue(TokenBanners.customizable("law"));
        assertTrue(TokenBanners.customizable("nether"));
        assertFalse(TokenBanners.customizable(LeaderArmy.ROOT_KEYED), "the NULL totem has no banner");
        assertNull(TokenBanners.spec(null, LeaderArmy.ROOT_KEYED));
    }

    @Test
    void savedCustomWinsAndMalformedFallsBackToTheFactionDefault() {
        TokenBanners.Spec law = TokenBanners.defaults("law");
        assertEquals(law, TokenBanners.spec(null, "law"));
        assertFalse(TokenBanners.custom(null, "law"));
        JsonObject all = new JsonObject();
        all.add("law", json("{\"base\":\"red\",\"patterns\":[{\"pattern\":\"minecraft:border\",\"color\":\"black\"}]}"));
        WorldState.root().add(TokenBanners.KEY, all);
        assertEquals(new TokenBanners.Spec("red", List.of(new FactionDefs.BannerLayer("minecraft:border", "black"))), TokenBanners.spec(null, "law"));
        assertTrue(TokenBanners.custom(null, "law"));
        all.add("law", json("{\"base\":\"red\",\"patterns\":[{\"pattern\":\"minecraft:border\",\"color\":\"crimson\"}]}"));
        assertEquals(law, TokenBanners.spec(null, "law"), "malformed entry falls back to the default");
        assertFalse(TokenBanners.custom(null, "law"));
    }

    @Test
    void failedSaveLeavesTheDocumentUntouched() {
        JsonObject all = new JsonObject();
        all.add("law", json("{\"base\":\"red\",\"patterns\":[]}"));
        WorldState.root().add(TokenBanners.KEY, all.deepCopy());
        assertFalse(TokenBanners.save(null, "law", new TokenBanners.Spec("blue", List.of())), "no save file in unit tests: the write fails");
        assertEquals(all, WorldState.root().get(TokenBanners.KEY), "a failed write restores the previous value");
        assertFalse(TokenBanners.save(null, LeaderArmy.ROOT_KEYED, new TokenBanners.Spec("blue", List.of())), "the NULL totem cannot take a banner");
    }
}
