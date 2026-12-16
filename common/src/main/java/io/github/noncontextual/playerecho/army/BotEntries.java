package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonArray;
import io.github.noncontextual.playerecho.kits.PresetDefs.Candidate;
import static io.github.noncontextual.playerecho.kits.PresetDefs.candidates;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.Choice;
import io.github.noncontextual.playerecho.kits.PlayerNames;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

public final class BotEntries {
    private BotEntries() {}

    public record Bot(String name, String nick, String naming, JsonElement kit, JsonElement skin, String style, String proficiency) {
        public Bot {
            EntryStore.checkName(name);
            if ((nick == null) == (naming == null)) throw new IllegalArgumentException("identity: nick xor naming");
            if (nick != null && !PlayerNames.encodable(nick)
                    && !io.github.noncontextual.playerecho.kits.KitFamilies.savedMemberName(nick.toLowerCase(java.util.Locale.ROOT))) throw new IllegalArgumentException("nick");
            if (naming != null) check("naming", naming);
            kit = map("kit", kit, BotEntries::check);
            skin = map("skin", skin, BotEntries::check);
            check("style", style);
            check("proficiency", proficiency);
        }

        @Override public JsonElement kit() { return kit.deepCopy(); }
        @Override public JsonElement skin() { return skin.deepCopy(); }

        public String previewSkin() {
            return candidates("skin", skin).stream().max(java.util.Comparator.comparingDouble(Candidate::weight)).orElseThrow().ref();
        }

        public String previewKit() {
            return candidates("kit", kit).stream().max(java.util.Comparator.comparingDouble(Candidate::weight)).orElseThrow().ref();
        }
    }

    private static String check(String path, String ref) {
        if (PresetCatalog.id(ref) == null && PresetCatalog.customNo(ref) == 0)
            throw new IllegalArgumentException(path + ": " + ref);
        return ref;
    }

    static JsonElement map(String key, JsonElement value, BiFunction<String, String, String> translate) {
        List<Candidate> choices = candidates(key, value);
        if (value.isJsonPrimitive()) return new JsonPrimitive(translate.apply(key, choices.getFirst().ref()));
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : choices) out.add(new Candidate(translate.apply(key + "[" + out.size() + "]", c.ref()), c.weight()));
        return combo(key, out);
    }

    /** 《协议》§2.1 组合：一个 main 符号，每行一个候选，按给的顺序（重复行照留） */
    public static JsonObject combo(String key, List<Candidate> choices) {
        JsonArray rows = new JsonArray();
        for (Candidate c : choices) {
            JsonObject node = new JsonObject();
            node.addProperty(key, c.ref());
            JsonArray seq = new JsonArray();
            seq.add(node);
            JsonObject row = new JsonObject();
            row.addProperty("w", c.weight());
            row.add("seq", seq);
            rows.add(row);
        }
        JsonObject symbols = new JsonObject(), group = new JsonObject();
        symbols.add("main", rows);
        group.addProperty("start", "main");
        group.add("symbols", symbols);
        return group;
    }

    private static Choice choice(String key, JsonElement raw, UnaryOperator<String> resolve) {
        var rows = candidates(key, raw).stream().filter(c -> c.weight() > 0).toList();
        var labels = rows.stream().map(c -> resolve.apply(c.ref())).toList();
        if (labels.size() == 1) return Choice.of(labels.getFirst());
        return new Choice(labels, new Dist.Empirical(java.util.stream.IntStream.range(0, rows.size()).asDoubleStream().toArray(),
                rows.stream().mapToDouble(Candidate::weight).toArray()));
    }

    public static Players.Player toPlayer(Bot b) {
        UnaryOperator<String> id = ref -> ref.startsWith(PresetCatalog.PRESET) ? PresetCatalog.id(ref) : ref;
        return new Players.Player(b.nick(), b.naming() == null ? null : id.apply(b.naming()), choice("kit", b.kit(), id),
                choice("skin", b.skin(), id), null, b.style(), b.proficiency(), 0);
    }
}
