package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BannerPatternLayers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** TOKBANNER1213：design/token_banner_1213.md §2、§3 */
public final class TokenBanners {
    public static final String KEY = "tokenBanners";
    /** §1 */
    public static final int MAX_LAYERS = 16;

    public record Spec(String base, List<FactionDefs.BannerLayer> layers) {
        public Spec {
            layers = List.copyOf(layers);
        }

        public Spec withBase(String next) {
            return new Spec(next, layers);
        }

        public Spec plus(FactionDefs.BannerLayer layer) {
            List<FactionDefs.BannerLayer> next = new ArrayList<>(layers);
            next.add(layer);
            return new Spec(base, next);
        }

        public Spec withoutLast() {
            return layers.isEmpty() ? this : new Spec(base, layers.subList(0, layers.size() - 1));
        }
    }

    public record Look(DyeColor base, BannerPatternLayers layers) {}

    private static final Object NONE = new Object();
    private static final Map<String, Object> CACHE = new ConcurrentHashMap<>();
    private static long cachedRevision = -1;
    private static Object cachedRegistry;

    private TokenBanners() {}

    public static void clear() {
        CACHE.clear();
        cachedRegistry = null;
    }

    /** §1 */
    public static boolean customizable(String army) {
        return Tokens.def(army).bannerBase() != null;
    }

    public static Spec defaults(String army) {
        FactionDefs.TokenDef def = Tokens.def(army);
        return def.bannerBase() == null ? null : new Spec(def.bannerBase(), def.banner());
    }

    public static boolean custom(MinecraftServer server, String army) {
        return customizable(army) && saved(server, army) != null;
    }

    public static Spec spec(MinecraftServer server, String army) {
        if (!customizable(army)) return null;
        Spec own = saved(server, army);
        return own != null ? own : defaults(army);
    }

    /** §3 */
    public static Look of(MinecraftServer server, String army) {
        if (server == null) return null;
        var registry = server.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN);
        long revision = WorldState.documentViewRevision();
        if (revision != cachedRevision || registry != cachedRegistry) {
            CACHE.clear();
            cachedRevision = revision;
            cachedRegistry = registry;
        }
        Object hit = CACHE.computeIfAbsent(army, a -> {
            Spec s = spec(server, a);
            return s == null ? NONE : look(server, s);
        });
        return hit == NONE ? null : (Look) hit;
    }

    /** §3 */
    public static Look look(MinecraftServer server, Spec spec) {
        var patterns = server.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN);
        var layers = new BannerPatternLayers.Builder();
        for (FactionDefs.BannerLayer layer : spec.layers()) {
            Identifier id = Identifier.tryParse(layer.pattern());
            if (id != null) patterns.get(id).ifPresent(p -> layers.add(p, DyeColor.byName(layer.color(), DyeColor.WHITE)));
        }
        return new Look(DyeColor.byName(spec.base(), DyeColor.WHITE), layers.build());
    }

    /** §3 */
    public static boolean dress(ItemStack stack, Look look) {
        if (look == null) return false;
        boolean changed = false;
        if (stack.get(DataComponents.BASE_COLOR) != look.base()) {
            stack.set(DataComponents.BASE_COLOR, look.base());
            changed = true;
        }
        if (!look.layers().equals(stack.get(DataComponents.BANNER_PATTERNS))) {
            stack.set(DataComponents.BANNER_PATTERNS, look.layers());
            changed = true;
        }
        return changed;
    }

    /** §2 */
    public static boolean save(MinecraftServer server, String army, Spec next) {
        if (!customizable(army)) return false;
        if (next != null) {
            try {
                parse(json(next), exists(server));
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
        Spec fallback = defaults(army);
        return WorldState.edit(KEY, root -> {
            JsonObject all = root.get(KEY) instanceof JsonObject o ? o : new JsonObject();
            if (next == null || next.equals(fallback)) all.remove(army);
            else all.add(army, json(next));
            if (all.size() == 0) root.remove(KEY);
            else root.add(KEY, all);
        });
    }

    private static Spec saved(MinecraftServer server, String army) {
        if (!(WorldState.root().get(KEY) instanceof JsonObject all) || !all.has(army)) return null;
        try {
            return parse(all.get(army), exists(server));
        } catch (IllegalArgumentException malformed) {
            ModLog.dataFailure(KEY + "." + army, malformed);
            return null;
        }
    }

    private static Predicate<String> exists(MinecraftServer server) {
        if (server == null) return id -> Identifier.tryParse(id) != null;
        var patterns = server.registryAccess().lookupOrThrow(Registries.BANNER_PATTERN);
        return id -> {
            Identifier parsed = Identifier.tryParse(id);
            return parsed != null && patterns.containsKey(parsed);
        };
    }

    /** §2 */
    static Spec parse(JsonElement raw, Predicate<String> patternExists) {
        if (!(raw instanceof JsonObject o)) throw new IllegalArgumentException("Expected token banner object");
        String base = dye(o.get("base"));
        if (!(o.get("patterns") instanceof JsonArray rows)) throw new IllegalArgumentException("Expected token banner patterns");
        if (rows.size() > MAX_LAYERS) throw new IllegalArgumentException("Token banner has " + rows.size() + " layers");
        List<FactionDefs.BannerLayer> layers = new ArrayList<>();
        for (JsonElement row : rows) {
            if (!(row instanceof JsonObject layer) || !(layer.get("pattern") instanceof JsonPrimitive p) || !p.isString())
                throw new IllegalArgumentException("Invalid token banner layer");
            if (!patternExists.test(p.getAsString())) throw new IllegalArgumentException("Unknown banner pattern " + p.getAsString());
            layers.add(new FactionDefs.BannerLayer(p.getAsString(), dye(layer.get("color"))));
        }
        return new Spec(base, layers);
    }

    private static String dye(JsonElement value) {
        if (!(value instanceof JsonPrimitive p) || !p.isString() || DyeColor.byName(p.getAsString(), null) == null)
            throw new IllegalArgumentException("Invalid dye " + value);
        return p.getAsString();
    }

    static JsonObject json(Spec spec) {
        JsonObject o = new JsonObject();
        o.addProperty("base", spec.base());
        JsonArray rows = new JsonArray();
        for (FactionDefs.BannerLayer layer : spec.layers()) {
            JsonObject row = new JsonObject();
            row.addProperty("pattern", layer.pattern());
            row.addProperty("color", layer.color());
            rows.add(row);
        }
        o.add("patterns", rows);
        return o;
    }
}
