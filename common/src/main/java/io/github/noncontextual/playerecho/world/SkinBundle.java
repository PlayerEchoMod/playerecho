package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Pre-downloaded signed skins of the real accounts the mod shows (docs/design/skins_bundle.md). skins.json is written by
 * tools/skins/fetch_skins.py; at run time it is only read from the jar, never refreshed, so neither side looks a name up at Mojang.
 * Server: managed bodies and panel heads carry the bundled textures property, or an override's MineSkin signature when it has one (skins_bundle.md「覆盖的签名」).
 * Modded client: PlayerSkinProviderMixin draws the bundled PNG for a textures hash it knows, and an owner-supplied override PNG
 * (tools/skins/overrides) for a profile name in "overrides".
 */
public final class SkinBundle {
    public static final String RESOURCE = "/fakesoldiers/skins.json";
    public static final String PNG_DIR = "assets/playerecho/textures/skins/";
    /**
     * Unsigned profile property naming which period of the person a head / body shows (skins_bundle.md「按时期的覆盖」): modded clients look up
     * the "name@era" override first. Vanilla clients read only "textures" and ignore it
     */
    public static final String ERA_PROPERTY = "playerecho_era";

    /** uuid = the source account (kept for reference only; bodies and heads keep their own ids) */
    public record Entry(String name, UUID uuid, String value, String signature, String textureHash, boolean slim) {
        public Property property() {
            return new Property("textures", value, signature);
        }
    }

    /** Override PNG for this profile name; texture = sha256 of the PNG = its file name under PNG_DIR; signed = its MineSkin textures (vanilla clients), or null */
    public record LocalSkin(String name, String texture, boolean slim, Property signed) {
        public String png() {
            return PNG_DIR + texture + ".png";
        }
    }

    /** SKIN of a textures property value: hash = last segment of its textures.minecraft.net url */
    public record Skin(String url, String textureHash, boolean slim) {}

    private final Map<String, Entry> byName;
    private final Map<String, Entry> byHash;
    private final List<String> missing;
    final Map<String, LocalSkin> overrides;

    SkinBundle(Map<String, Entry> byName, List<String> missing) {
        this(byName, missing, Map.of());
    }

    SkinBundle(Map<String, Entry> byName, List<String> missing, Map<String, LocalSkin> overrides) {
        this.byName = Map.copyOf(byName);
        this.overrides = Map.copyOf(overrides);
        Map<String, Entry> h = new HashMap<>();
        for (Entry e : byName.values()) h.putIfAbsent(e.textureHash(), e);
        this.byHash = Map.copyOf(h);
        this.missing = List.copyOf(missing);
    }

    private static final class Holder {
        static final SkinBundle INSTANCE = load();
    }

    public static SkinBundle get() {
        return Holder.INSTANCE;
    }

    static SkinBundle load() {
        try (InputStream in = SkinBundle.class.getResourceAsStream(RESOURCE)) {
            if (in == null) return new SkinBundle(Map.of(), List.of());
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return parse(JsonParser.parseReader(r).getAsJsonObject());
            }
        } catch (Exception ex) {
            ModLog.dataFailure("skins.json", ex);
            return new SkinBundle(Map.of(), List.of());
        }
    }

    public static SkinBundle parse(JsonObject root) {
        Map<String, Entry> byName = new HashMap<>();
        for (var e : root.getAsJsonObject("skins").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            String value = o.get("value").getAsString();
            Skin skin = decode(value);
            String hash = o.get("textureHash").getAsString();
            if (skin == null || !skin.textureHash().equals(hash))
                throw new IllegalArgumentException("skins.json: textureHash of " + e.getKey() + " does not match its value");
            Entry entry = new Entry(e.getKey(), UUID.fromString(o.get("uuid").getAsString()), value, o.get("signature").getAsString(), hash, skin.slim());
            if (byName.put(e.getKey().toLowerCase(Locale.ROOT), entry) != null)
                throw new IllegalArgumentException("skins.json: duplicate name " + e.getKey());
        }
        List<String> missing = new ArrayList<>();
        if (root.has("missing")) for (JsonElement n : root.getAsJsonArray("missing")) missing.add(n.getAsString());
        Map<String, LocalSkin> overrides = new HashMap<>();
        if (root.has("overrides")) for (var e : root.getAsJsonObject("overrides").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            String texture = o.get("texture").getAsString();
            if (!texture.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("skins.json: override texture of " + e.getKey() + " is not a sha256");
            String model = o.get("model").getAsString();
            if (!model.equals("slim") && !model.equals("classic"))
                throw new IllegalArgumentException("skins.json: override model of " + e.getKey() + ": " + model);
            Property signed = null;
            if (o.get("signed") instanceof JsonObject s) {
                signed = new Property("textures", s.get("value").getAsString(), s.get("signature").getAsString());
                Skin skin = decode(signed.value());
                if (skin == null || skin.slim() != model.equals("slim"))
                    throw new IllegalArgumentException("skins.json: signed model of override " + e.getKey() + " differs from its PNG");
            }
            if (overrides.put(e.getKey().toLowerCase(Locale.ROOT), new LocalSkin(e.getKey(), texture, model.equals("slim"), signed)) != null)
                throw new IllegalArgumentException("skins.json: duplicate override " + e.getKey());
        }
        return new SkinBundle(byName, missing, overrides);
    }

    /** Minecraft names are case-insensitive */
    public Entry byName(String name) {
        if (name == null) return null;
        Entry exact = byName.get(name.toLowerCase(Locale.ROOT));
        if (exact != null) return exact;
        String account = io.github.noncontextual.playerecho.brain.data.PresetAccounts.accountName(name);
        return byName.get(account.toLowerCase(Locale.ROOT));
    }

    /** Override for a profile name (case-insensitive), or null */
    public LocalSkin override(String name) {
        return name == null ? null : overrides.get(name.toLowerCase(Locale.ROOT));
    }

    /** Override for this period of the name ("name@era"), else the name's plain override, else null */
    public LocalSkin override(String name, String era) {
        LocalSkin e = name == null || era == null ? null : overrides.get((name + "@" + era).toLowerCase(Locale.ROOT));
        return e != null ? e : override(name);
    }

    /** Textures the server sends for this person: the override's signature ("name@era" first, then the name), else the bundled account skin, else null */
    public Property textures(String name, String era) {
        LocalSkin o = override(name, era);
        if (o != null && o.signed() != null) return o.signed();
        Entry e = byName(name);
        return e == null ? null : e.property();
    }

    public LocalSkin profileOverride(GameProfile profile) {
        if (ManagedProfile.marked(profile)) {
            for (Property p : profile.properties().get(SkinCards.OVERRIDE_OWNER))
                return p.value().isEmpty() ? null : override(p.value(), era(profile));
        }
        return override(ManagedProfile.familyName(profile), era(profile));
    }

    /** The profile's period marker, or null */
    public static String era(GameProfile profile) {
        for (Property p : profile.properties().get(ERA_PROPERTY)) return p.value();
        return null;
    }

    /** 固定 id、无皮肤属性（默认皮肤），不让客户端按名字去查 */
    public static GameProfile placeholder(String name) {
        return new GameProfile(UUID.nameUUIDFromBytes(("playerecho:" + name).getBytes(StandardCharsets.UTF_8)), name);
    }

    /** The profile with its period marker set to era (others kept); unchanged when era is null */
    public static GameProfile withEra(GameProfile original, String era) {
        if (era == null) return original;
        var props = ImmutableMultimap.<String, Property>builder();
        for (var entry : original.properties().entries())
            if (!entry.getKey().equals(ERA_PROPERTY)) props.put(entry.getKey(), entry.getValue());
        props.put(ERA_PROPERTY, new Property(ERA_PROPERTY, era));
        return new GameProfile(original.id(), original.name(), new PropertyMap(props.build()));
    }

    public Entry byHash(String textureHash) {
        return textureHash == null ? null : byHash.get(textureHash);
    }

    public List<String> missing() {
        return missing;
    }

    public int size() {
        return byName.size();
    }

    public java.util.Collection<Entry> entries() {
        return byName.values();
    }

    /** Decodes a textures property value; null if it is not one or has no SKIN */
    public static Skin decode(String value) {
        try {
            JsonObject tex = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!tex.has("textures") || !tex.getAsJsonObject("textures").has("SKIN")) return null;
            JsonObject skin = tex.getAsJsonObject("textures").getAsJsonObject("SKIN");
            String url = skin.get("url").getAsString();
            String hash = url.substring(url.lastIndexOf('/') + 1);
            boolean slim = skin.has("metadata") && skin.getAsJsonObject("metadata").has("model")
                    && "slim".equals(skin.getAsJsonObject("metadata").get("model").getAsString());
            return new Skin(url, hash, slim);
        } catch (RuntimeException ex) {
            ModLog.dataFailure("profile.textures", ex);
            return null;
        }
    }

    /** First textures property of a profile, decoded; null if absent */
    public static Skin skinOf(GameProfile profile) {
        for (Property p : profile.properties().get("textures")) return decode(p.value());
        return null;
    }

    /** Panel head profile: offline id (same as the managed body), textures(name, era); null if there are none */
    public GameProfile headProfile(String name, String era) {
        Property t = textures(name, era);
        if (t == null) return null;
        UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        return new GameProfile(id, name, new PropertyMap(ImmutableMultimap.of("textures", t)));
    }
}
