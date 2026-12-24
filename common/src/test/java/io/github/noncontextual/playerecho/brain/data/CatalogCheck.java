package io.github.noncontextual.playerecho.brain.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;

/** identity_i18n_1223 */
final class CatalogCheck {
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private final ZipFile jar;
    private final JsonObject en, bots, index;
    private final Map<String, JsonObject> skins = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, String> sources = new HashMap<>();
    private final Set<String> checked = new HashSet<>();
    private final Set<String> auxiliaries = new HashSet<>();
    private final Set<Integer> slots = new HashSet<>();

    static void check(Path path) throws IOException {
        try (var jar = new ZipFile(path.toFile())) {
            new CatalogCheck(jar).check();
        }
    }

    private CatalogCheck(ZipFile jar) throws IOException {
        this.jar = jar;
        en = json("i18n/en");
        bots = json("presets").getAsJsonObject("bots");
        index = json("kits/index");
        try (var in = CatalogCheck.class.getResourceAsStream("/fakesoldiers/source_accounts.tsv")) {
            new String(in.readAllBytes(), UTF_8).lines().skip(1).forEach(line -> {
                var row = line.split("\t");
                require(sources.put(row[3], row[1] + "/" + row[2]) == null, line);
                if (!row[0].equals("-")) require(sources.put(row[0], row[1] + "/" + row[2]) == null, line);
            });
        }
        json("skins").getAsJsonObject("skins").entrySet().forEach(e ->
                require(skins.put(e.getKey(), e.getValue().getAsJsonObject()) == null, e.getKey()));
        json("squad_slots").getAsJsonObject("slots").entrySet().forEach(e -> {
            slots.add(Integer.parseInt(e.getKey()));
            if (e.getValue().getAsString().startsWith("aux:")) auxiliaries.add(e.getValue().getAsString().substring(4));
        });
    }

    private JsonObject json(String key) throws IOException {
        var entry = jar.getEntry("fakesoldiers/" + key + ".json");
        require(entry != null, key);
        try (var reader = new InputStreamReader(jar.getInputStream(entry), UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("Catalog: " + reason);
    }

    private void translated(String text) {
        if (HAN.matcher(text).find()) require(en.has(text) && !en.get(text).getAsString().isBlank()
                && !HAN.matcher(en.get(text).getAsString()).find(), "missing English for " + text);
    }

    private void check() throws IOException {
        var cards = json("skin_cards");
        var overrides = json("skins").getAsJsonObject("overrides");
        for (var card : cards.getAsJsonObject("persons").entrySet()) {
            var data = card.getValue().getAsJsonObject();
            if (data.has("skin")) require(cards.getAsJsonObject("skins").has(data.get("skin").getAsString()), card.getKey());
            if (data.has("eras")) for (var era : data.getAsJsonObject("eras").entrySet()) {
                String id = era.getKey();
                require(index.has(id) && index.getAsJsonObject(id).get("person").getAsString().equals(card.getKey())
                        && overrides.has(card.getKey() + "@" + era.getValue().getAsString()), id + " portrait era");
            }
        }
        for (var entry : overrides.entrySet()) {
            var signed = entry.getValue().getAsJsonObject().getAsJsonObject("signed");
            require(signed != null && !signed.get("signature").getAsString().isBlank(), entry.getKey() + " unsigned override");
            String texture = new String(Base64.getDecoder().decode(signed.get("value").getAsString()), UTF_8);
            require(JsonParser.parseString(texture).getAsJsonObject().getAsJsonObject("textures").has("SKIN"), entry.getKey());
        }
        for (var key : index.keySet()) {
            var kit = json("kits/" + key.replace(':', '/'));
            String name = kit.get("name").getAsString();
            translated(name);
            if (kit.has("era")) translated(kit.get("era").getAsString().strip().replaceFirst("时期$", "").strip());
            if (!key.startsWith("person:")) continue;
            var row = index.getAsJsonObject(key);
            String person = row.get("person").getAsString();
            require(name.equals(person) || name.startsWith(person + "（"), key + " Kit name " + name);
            if (row.has("auxiliarySquad")) {
                int slot = row.get("auxiliarySquad").getAsInt();
                require(slots.add(slot) && auxiliaries.add(person), key + " duplicate auxiliary " + slot);
            }
            if (row.has("source") && row.get("source").getAsString().startsWith("kits.unstable.sh "))
                require(bots.has(key), key + " missing imported Bot");
            if (bots.has(key)) checkPerson(key, person, row);
        }
        require(checked.equals(sources.keySet()), "unmatched source accounts " + sources.keySet() + " vs " + checked);
        for (var bot : bots.entrySet()) translated(bot.getValue().getAsJsonObject().get("name").getAsString());
        var solos = new HashSet<>(json("boss_defaults").getAsJsonObject("soloBots").keySet());
        for (var alias : json("key_aliases").getAsJsonObject("summonBots").entrySet())
            solos.add(alias.getValue().getAsString());
        for (String ref : solos) {
            String id = ref.substring("preset:".length());
            require(bots.has(id) && index.has(id) && auxiliaries.contains(index.getAsJsonObject(id).get("person").getAsString()),
                    ref + " missing solo Bot or auxiliary slot");
        }
        for (var file : jar.stream().map(e -> e.getName()).filter(n -> n.matches("fakesoldiers/factions/[^/]+\\.json")).toList()) {
            var army = json(file.substring("fakesoldiers/".length(), file.length() - 5));
            translated(army.get("name").getAsString());
            if (!army.has("leaders")) continue;
            for (var entry : army.getAsJsonArray("leaders")) {
                var leader = entry.getAsJsonObject();
                String id = leader.get("bot").getAsString().substring("preset:".length());
                String person = index.getAsJsonObject(id).get("person").getAsString();
                require(person.equals(leader.getAsJsonArray("aliases").get(0).getAsString()), id + " summon name");
                for (var ref : leader.getAsJsonArray("squads")) {
                    var squad = json("squads/" + ref.getAsString().substring("preset:".length()));
                    require(person.equals(squad.get("name").getAsString()), id + " squad title");
                    for (var pos : squad.getAsJsonArray("positions")) {
                        var key = pos.getAsJsonObject().get("bot").getAsString().substring("preset:".length());
                        require(bots.has(key), id + " unknown Bot " + key);
                    }
                }
            }
        }
        System.out.println("Catalog ok: " + index.size() + " kits, " + sources.size() + " source bindings");
    }

    private void checkPerson(String key, String person, JsonObject row) {
        var bot = bots.getAsJsonObject(key);
        require(!bot.has("icon"), key + " item hides portrait");
        String family = key.substring("person:".length(), key.indexOf('.'));
        String nick = bot.has("nick") ? bot.get("nick").getAsString() : family;
        String title = bot.get("name").getAsString();
        require(nick.equals(person) && (title.equals(person) || title.startsWith(person + "（")), key + " display/spawn mismatch");
        String skin = bot.has("skin") ? bot.get("skin").getAsString() : "preset:account";
        String source = row.has("source") ? row.get("source").getAsString() : "";
        boolean imported = source.startsWith("kits.unstable.sh ");
        if (!imported && (key.equals("person:Chimericu.base") && skin.equals("preset:vanilla")
                || key.equals("person:underscore.null") && skin.equals("preset:null"))) return;
        String skinKey = skin.equals("preset:account") ? nick : skin.substring("preset:".length());
        var bundle = skins.get(skinKey);
        if (bundle == null && skinKey.equals(person)) bundle = skins.get(family);
        require(bundle != null, key + " missing skin " + skinKey);
        var value = JsonParser.parseString(new String(Base64.getDecoder().decode(bundle.get("value").getAsString()), UTF_8)).getAsJsonObject();
        String uuid = value.get("profileId").getAsString();
        String url = value.getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
        require(person.equals(value.get("profileName").getAsString()) && uuid.equals(bundle.get("uuid").getAsString().replace("-", ""))
                && url.endsWith("/" + bundle.get("textureHash").getAsString())
                && !bundle.get("signature").getAsString().isBlank(), key + " wrong skin owner or texture");
        String identity = "person:" + family;
        require((person + "/" + uuid).equals(sources.get(identity)), key + " wrong account for " + identity);
        checked.add(identity);
        if (imported) {
            String site = source.split(" ")[1];
            require((person + "/" + uuid).equals(sources.get(site)), key + " wrong source identity");
            checked.add(site);
        }
    }
}
