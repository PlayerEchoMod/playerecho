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
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Skin table of the cards (generation_1206 §1.2, G1.1; data skin_cards.json). */
public final class SkinCards {
    public static final String RESOURCE = "/fakesoldiers/skin_cards.json";
    /** Unsigned profile property naming a local-only skin (no signature): only modded clients draw it */
    public static final String MARKER = "playerecho_skin";
    static final String OVERRIDE_OWNER = "playerecho:skin_owner";
    public static final String NULL = "null";

    /** signed = null: only modded clients see it (local); local = texture under assets/playerecho/textures/entity, or null */
    public record Skin(String id, Property signed, String local) {}

    /**
     * What a card wears. skin = table skin id, a SkinLibrary ref or a datapack PNG (SignedSkins.REF + sha256); otherwise person = whose bundled account skin (SkinBundle), era = the
     * period marker of that person's local override (SkinBundle.ERA_PROPERTY). All null = vanilla default skin.
     */
    public record Look(String skin, String person, String era, Property signed) {
        public Look(String skin, String person, String era) { this(skin, person, era, null); }
        public static final Look NONE = new Look(null, null, null);
    }

    private record Troops(String fallback, Map<String, String> ranks, Map<String, Map<String, String>> eras) {}

    private record Person(String skin, Map<String, String> eras) {}

    private final Map<String, Skin> skins;
    private final Map<String, Troops> troops;
    private final Map<String, Person> persons;

    private SkinCards(Map<String, Skin> skins, Map<String, Troops> troops, Map<String, Person> persons) {
        this.skins = Map.copyOf(skins);
        this.troops = Map.copyOf(troops);
        this.persons = Map.copyOf(persons);
    }

    private static final class Holder {
        static final SkinCards INSTANCE = load();
    }

    public static SkinCards get() {
        return Holder.INSTANCE;
    }

    static SkinCards load() {
        try (InputStream in = SkinCards.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("missing " + RESOURCE);
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return parse(JsonParser.parseReader(r).getAsJsonObject());
            }
        } catch (Exception ex) {
            ModLog.dataFailure("skin_cards.json", ex);
            return new SkinCards(Map.of(), Map.of(), Map.of());
        }
    }

    public static SkinCards parse(JsonObject root) {
        Map<String, Skin> skins = new HashMap<>();
        for (var e : root.getAsJsonObject("skins").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            Property signed = null;
            if (o.get("signed") instanceof JsonObject s)
                signed = new Property("textures", s.get("value").getAsString(), s.get("signature").getAsString());
            String local = o.get("local") instanceof JsonElement l && !l.isJsonNull() ? l.getAsString() : null;
            if (signed == null && local == null) throw new IllegalArgumentException("skin_cards.json: skin " + e.getKey() + " has neither signed nor local");
            if (local != null && !local.matches("[a-z0-9_]+")) throw new IllegalArgumentException("skin_cards.json: local texture of " + e.getKey() + ": " + local);
            skins.put(e.getKey(), new Skin(e.getKey(), signed, local));
        }
        Map<String, Troops> troops = new HashMap<>();
        for (var e : root.getAsJsonObject("troops").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            Map<String, Map<String, String>> eras = new HashMap<>();
            if (o.has("eras")) for (var era : o.getAsJsonObject("eras").entrySet()) eras.put(era.getKey(), strings(skins, era.getValue().getAsJsonObject()));
            troops.put(e.getKey(), new Troops(o.has("default") ? known(skins, o.get("default").getAsString()) : null,
                    o.has("ranks") ? strings(skins, o.getAsJsonObject("ranks")) : Map.of(), eras));
        }
        Map<String, Person> persons = new HashMap<>();
        for (var e : root.getAsJsonObject("persons").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            Map<String, String> eras = new HashMap<>();
            if (o.has("eras")) o.getAsJsonObject("eras").entrySet().forEach(k -> eras.put(k.getKey(), k.getValue().getAsString()));
            if (persons.put(e.getKey().toLowerCase(Locale.ROOT), new Person(o.has("skin") ? known(skins, o.get("skin").getAsString()) : null, Map.copyOf(eras))) != null)
                throw new IllegalArgumentException("skin_cards.json: duplicate person " + e.getKey());
        }
        return new SkinCards(skins, troops, persons);
    }

    private static String known(Map<String, Skin> skins, String id) {
        if (!skins.containsKey(id)) throw new IllegalArgumentException("skin_cards.json: unknown skin " + id);
        return id;
    }

    private static Map<String, String> strings(Map<String, Skin> skins, JsonObject o) {
        Map<String, String> out = new HashMap<>();
        o.entrySet().forEach(e -> out.put(e.getKey(), known(skins, e.getValue().getAsString())));
        return Map.copyOf(out);
    }

    public Skin skin(String id) {
        return id == null ? null : skins.get(id);
    }

    public java.util.Collection<Skin> skins() {
        return skins.values();
    }

    /** Troop card: (faction, era, rank) → (faction, rank) → faction default → none */
    public Look troop(String faction, String era, String rank) {
        Troops t = faction == null ? null : troops.get(faction);
        if (t == null) return Look.NONE;
        String id = era == null || !t.eras().containsKey(era) ? null : t.eras().get(era).get(rank);
        if (id == null) id = t.ranks().get(rank);
        if (id == null) id = t.fallback();
        return id == null ? Look.NONE : new Look(id, null, null);
    }

    /** Individual card: (name, period) → (name); period = the kit key of the card for now (see _doc) */
    public Look person(String name, String period) {
        if (name == null) return Look.NONE;
        Person p = persons.get(name.toLowerCase(Locale.ROOT));
        if (p != null && p.skin() != null) return new Look(p.skin(), null, null);
        return new Look(null, name, p == null || period == null ? null : p.eras().get(period));
    }

    /** Period marker of this individual card's local override, or null */
    public String era(String name, String period) {
        return person(name, period).era();
    }

    // roster_sustain_1223
    public Look forKit(Look look, String kit) {
        if (look == null || look.person() == null || look.era() != null || look.signed() != null || look.skin() != null) return look;
        return person(look.person(), kit);
    }

    /** Local texture the client draws for this profile (marker, or a table skin's signed textures), or null */
    public String local(GameProfile profile) {
        for (Property p : profile.properties().get(MARKER)) return skins.containsKey(p.value()) ? skin(p.value()).local() : null;
        for (Property t : profile.properties().get("textures"))
            for (Skin s : skins.values())
                if (s.signed() != null && s.local() != null && s.signed().value().equals(t.value()) && s.signed().signature().equals(t.signature())) return s.local();
        return null;
    }

    /** Carries exactly this table skin's signed textures (not the value alone) */
    public boolean signed(GameProfile profile, String id) {
        Skin s = skin(id);
        if (s == null || s.signed() == null) return false;
        for (Property t : profile.properties().get("textures"))
            if (s.signed().value().equals(t.value()) && s.signed().signature().equals(t.signature())) return true;
        return false;
    }

    /**
     * Signed textures the look gives vanilla clients, or null: a table skin's, the look's own, a library / datapack PNG's MineSkin signature
     * (SignedSkins; an unsigned one is queued), else the person's (SkinBundle.textures: era override signature, then the account skin)
     */
    public Property textures(Look look) {
        if (look == null) return null;
        Skin s = skin(look.skin());
        if (s != null) return s.signed();
        if (look.signed() != null) return look.signed();
        String library = SkinLibrary.name(look.skin());
        if (library != null) return SignedSkins.get().library(library);
        String png = SignedSkins.ref(look.skin());
        if (png != null) return SignedSkins.get().pack(png);
        return look.person() == null ? null : SkinBundle.get().textures(look.person(), look.era());
    }

    /**
     * The profile dressed as the look: a table skin replaces textures (signed) or adds MARKER (local only); a library or datapack PNG adds MARKER and,
     * once signed, its textures; a person's skin (textures(look)) is added only when the profile has no textures (a real account keeps its own);
     * era sets the period marker. Other properties are kept; unchanged = the same object.
     */
    public GameProfile apply(GameProfile base, Look look) {
        return apply(base, look, false);
    }

    public GameProfile apply(GameProfile base, Look look, boolean managed) {
        if (look == null) return base;
        Skin s = skin(look.skin());
        boolean png = SkinLibrary.name(look.skin()) != null || SignedSkins.ref(look.skin()) != null;
        String marker = s != null ? (s.signed() == null ? s.id() : null) : png ? look.skin() : null;
        Property textures = s != null || png || look.signed() != null || managed || base.properties().get("textures").isEmpty() ? textures(look) : null;
        boolean replace = managed || s != null || marker != null || textures != null;
        if (!replace && look.era() == null) return base;
        var props = ImmutableMultimap.<String, Property>builder();
        for (var entry : base.properties().entries()) {
            String k = entry.getKey();
            if (managed && (k.equals(OVERRIDE_OWNER) || k.equals(SkinBundle.ERA_PROPERTY))) continue;
            if (replace && (k.equals("textures") || k.equals(MARKER)) || look.era() != null && k.equals(SkinBundle.ERA_PROPERTY)) continue;
            props.put(k, entry.getValue());
        }
        if (textures != null) props.put("textures", textures);
        // Empty owner suppresses nickname overrides for vanilla, table and explicitly signed looks.
        if (managed) props.put(OVERRIDE_OWNER, new Property(OVERRIDE_OWNER, s != null || look.person() == null ? "" : look.person()));
        if (marker != null) props.put(MARKER, new Property(MARKER, marker));
        if (look.era() != null) props.put(SkinBundle.ERA_PROPERTY, new Property(SkinBundle.ERA_PROPERTY, look.era()));
        return new GameProfile(base.id(), base.name(), new PropertyMap(props.build()));
    }
}
