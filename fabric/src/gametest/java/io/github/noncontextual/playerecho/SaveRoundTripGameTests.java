package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.TokenBanners;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.DyeColor;
import io.github.noncontextual.playerecho.world.ConfigProjection;
import io.github.noncontextual.playerecho.world.JsonFiles;
import io.github.noncontextual.playerecho.world.SaveSchema;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * 存档往返（AG1128 R9 S-T6 / S-T12）。要 Minecraft 注册表（DevTools / Formation 等读档时用到），普通 JUnit 起不来，所以放 GameTest。
 */
public class SaveRoundTripGameTests {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    record Sample(String name, String file, String json, Consumer<Result> check) {}

    record Result(Path dir, JsonObject once, JsonObject twice) {}

    static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(what);
    }

    static List<Sample> samples() throws Exception {
        List<Sample> out = new ArrayList<>();
        // TOKBANNER1213：SYNC 键原样往返；合格的那支读成自定义、预览信物带着它，不合格的那支回到阵营默认
        String banners = """
                {"schemaVersion":"1.0.0","tokenBanners":{"law":{"base":"red","patterns":[{"pattern":"minecraft:border","color":"black"}]},
                 "nether":{"base":"crimson","patterns":[]}}}
                """;
        out.add(new Sample("tokenBanners", WorldState.FILE, banners, r -> {
            check(json(banners).get(TokenBanners.KEY).equals(r.twice.get(TokenBanners.KEY)), "tokenBanners pass through unchanged: " + r.twice.get(TokenBanners.KEY));
            var server = WorldState.server();
            var custom = TokenBanners.spec(server, "law");
            check("red".equals(custom.base()) && custom.layers().equals(List.of(new FactionDefs.BannerLayer("minecraft:border", "black"))), "custom LAW banner read back: " + custom);
            check(TokenBanners.spec(server, "nether").equals(TokenBanners.defaults("nether")), "malformed nether banner falls back to the faction default");
            var token = Tokens.preview(server, "law");
            check(token.get(DataComponents.BASE_COLOR) == DyeColor.RED && token.get(DataComponents.BANNER_PATTERNS).layers().size() == 1,
                    "the LAW token preview wears the saved banner: " + token.getComponents());
        }));
        out.add(new Sample("fresh", WorldState.FILE, "{\"schemaVersion\":\"1.0.0\"}", r -> {}));
        return out;
    }

    static JsonObject loadAndCollect(Path world) throws Exception {
        adopt(WorldState.read(world));
        return collect();
    }

    private static java.lang.reflect.Field field(String name) throws ReflectiveOperationException {
        var field = WorldState.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static void adopt(JsonObject document) {
        try {
            var server = field("server");
            var live = WorldState.server();
            server.set(null, null);
            try {
                field("root").set(null, document);
                field("epoch").setInt(null, WorldState.epoch() + 1);
                WorldState.invalidateDocumentViews();
                participants().load(document, null);
            } finally {
                server.set(null, live);
            }
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    static WorldState.Participants participants() {
        try {
            return (WorldState.Participants) field("participants").get(null);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    static JsonObject collect() {
        participants().store(WorldState.root());
        return WorldState.root().deepCopy();
    }

    static Result roundTrip(Path world, Sample s) throws Exception {
        Files.writeString(world.resolve(s.file), s.json, StandardCharsets.UTF_8);
        JsonObject once = loadAndCollect(world);
        JsonFiles.writeAtomic(world.resolve(WorldState.FILE), GSON.toJson(once));
        JsonObject twice = loadAndCollect(world);
        return new Result(world, once, twice);
    }

    static Set<String> normalizable() {
        Set<String> out = new TreeSet<>();
        for (SaveSchema.Key k : SaveSchema.WORLD)
            if (k.write() == SaveSchema.Write.MIRROR || k.write() == SaveSchema.Write.LOAD) out.add(k.name());
        return out;
    }

    static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.addAll(b);
        return out;
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_save_round_trip", structure = "fakesoldiers-gametest:arena", maxTicks = 40)
    public void savesRoundTripWithOnlyIntendedNormalisation(GameTestHelper ctx) {
        JsonObject live = collect();
        Path tmp = null;
        try {
            tmp = Files.createTempDirectory("pe-roundtrip");
            Set<String> registered = new TreeSet<>();
            for (SaveSchema.Key k : SaveSchema.WORLD) registered.add(k.name());
            List<String> report = new ArrayList<>();
            for (Sample s : samples()) {
                Path world = Files.createDirectories(tmp.resolve(s.name));
                Result r = roundTrip(world, s);
                JsonObject original = json(s.json);
                Set<String> unstable = new TreeSet<>();
                for (String k : union(r.once.keySet(), r.twice.keySet())) if (!Objects.equals(r.once.get(k), r.twice.get(k))) unstable.add(k);
                check(unstable.isEmpty(), s.name + ": second load/save changed " + unstable);
                Set<String> allowed = normalizable();
                Set<String> changed = new TreeSet<>(), unexpected = new TreeSet<>();
                for (String k : union(original.keySet(), r.once.keySet()))
                    if (!Objects.equals(original.get(k), r.once.get(k))) (allowed.contains(k) ? changed : unexpected).add(k);
                check(unexpected.isEmpty(), s.name + ": keys that must pass through changed " + unexpected);
                Set<String> fresh = new TreeSet<>(r.once.keySet());
                fresh.removeAll(original.keySet());
                fresh.removeAll(registered);
                check(fresh.isEmpty(), s.name + ": unregistered keys written " + fresh);
                s.check.accept(r);
                JsonObject settings = ConfigProjection.extract(r.once), other = new JsonObject();
                ConfigProjection.apply(settings, other);
                check(settings.equals(ConfigProjection.extract(other)), s.name + ": shared projection does not round-trip");
                report.add(s.name + ": normalised " + changed + ", " + (original.keySet().size() - changed.stream().filter(original::has).count()) + " keys byte-identical");
            }
            SoldierGameTests.log("[SaveRoundTrip] %s", String.join(" | ", report));
            ctx.succeed();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            adopt(live);
            if (tmp != null) try (var walk = Files.walk(tmp)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (java.io.IOException ignored) { }
        }
    }
}
