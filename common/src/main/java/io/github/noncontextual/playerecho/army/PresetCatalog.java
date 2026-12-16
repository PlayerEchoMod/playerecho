package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.data.PerRegistry;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.SkinCards;

import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PresetCatalog {
    private PresetCatalog() {}

    public static final String PRESET = "preset:", CUSTOM = "custom:";
    private static final PerRegistry<PresetCatalog.Data> DATA = new PerRegistry<>(registry -> load());

    private record Data(Map<String, BotEntries.Bot> bots, Map<String, Styles.Resolved> styles,
                        Map<String, Proficiencies.Proficiency> proficiencies, Set<String> kits, Map<String, Entry> entries) {}

    /**
     * 目录一行（pecho_ui_1214 §1.1）：ref 为完整引用；category 取 Kits.Category，预设没写为 null（未归档），自建为 CUSTOM；
     * factions 只作筛选，可属多个阵营
     */
    public record Entry(String ref, String name, Kits.Category category, List<String> factions) {
        public Entry { factions = List.copyOf(factions); }

        public boolean custom() { return category == Kits.Category.CUSTOM; }

        /** filter = null 为全部，人物含陌生人与怪胎；faction = null 不按阵营筛 */
        public boolean matches(Kits.Category filter, String faction) {
            boolean kind = filter == null || category == filter || filter == Kits.Category.PERSON && category == Kits.Category.FREAK;
            return kind && (faction == null || factions.contains(faction));
        }

        /** 类别、阵营、名称、ref；未归档排在自建之前 */
        static final Comparator<Entry> ORDER = Comparator.<Entry>comparingInt(e -> e.category == null ? Kits.Category.CUSTOM.ordinal() * 2 - 1 : e.category.ordinal() * 2)
                .thenComparing(e -> e.factions.isEmpty() ? "\uffff" : e.factions.getFirst())
                .thenComparing(Entry::name).thenComparing(Entry::ref);
    }

    private static Data load() {
        try {
            JsonObject root = io.github.noncontextual.playerecho.kits.PresetDefs.definitions();
            Map<String, BotEntries.Bot> bots = new LinkedHashMap<>();
            Map<String, Styles.Resolved> styles = new LinkedHashMap<>();
            Map<String, Proficiencies.Proficiency> proficiencies = new LinkedHashMap<>();
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (String type : List.of("bots", "styles", "proficiencies"))
                root.getAsJsonObject(type).entrySet().forEach(e -> entries.put(type + ":" + PRESET + e.getKey(), entry(PRESET + e.getKey(), e.getKey(), e.getValue().getAsJsonObject())));
            root.getAsJsonObject("styles").entrySet().forEach(e -> styles.put(PRESET + e.getKey(), style(e.getValue().getAsJsonObject())));
            root.getAsJsonObject("proficiencies").entrySet().forEach(e -> {
                JsonObject row = e.getValue().getAsJsonObject();
                proficiencies.put(PRESET + e.getKey(), Proficiencies.preset(e.getKey(), profile(row), row));
            });
            root.getAsJsonObject("bots").entrySet().forEach(e ->
                    bots.put(PRESET + e.getKey(), EntryStore.BOTS.decode().apply(e.getValue().getAsJsonObject())));
            return new Data(java.util.Collections.unmodifiableMap(bots), java.util.Collections.unmodifiableMap(styles),
                    java.util.Collections.unmodifiableMap(proficiencies), Set.copyOf(Kits.allBuiltinIds()), java.util.Collections.unmodifiableMap(entries));
        } catch (Exception e) {
            throw new IllegalStateException("presets.json", e);
        }
    }

    private static Entry entry(String ref, String id, JsonObject row) {
        String name = row.get("name") instanceof JsonPrimitive n ? n.getAsString() : id;
        Kits.Category category = row.has("category") ? Kits.Category.of(row.get("category").getAsString()) : null;
        if (category == Kits.Category.CUSTOM) throw new IllegalArgumentException(ref + ".category");
        List<String> factions = row.has("faction") ? row.getAsJsonArray("faction").asList().stream().map(JsonElement::getAsString).toList() : List.of();
        return new Entry(ref, name, category, factions);
    }

    /** 某类型的预设加本人自建，按 Entry.ORDER 排好；自建只列读得出的条目 */
    public static List<Entry> catalog(UUID owner, EntryStore.Table<?> t) {
        List<Entry> out = new ArrayList<>(presets(t));
        for (var row : EntryStore.list(owner, t)) out.add(new Entry(row.ref(), name(row.value()), Kits.Category.CUSTOM, List.of()));
        out.sort(Entry.ORDER);
        return out;
    }

    /** 预设部分：Bot、打法、熟练度带归档，起名规则、皮肤、随机方案未归档 */
    public static List<Entry> presets(EntryStore.Table<?> t) {
        String type = t == EntryStore.BOTS ? "bots" : t == EntryStore.STYLES ? "styles" : t == EntryStore.PROFICIENCIES ? "proficiencies" : null;
        if (type != null) return DATA.get().entries().entrySet().stream().filter(e -> e.getKey().startsWith(type + ":")).map(Map.Entry::getValue).toList();
        List<Entry> out = new ArrayList<>();
        if (t == EntryStore.RULES) NameRules.rules().keySet().forEach(id -> out.add(new Entry(PRESET + id, id, null, List.of())));
        if (t == EntryStore.PLANS) io.github.noncontextual.playerecho.kits.KitRandom.presets().forEach((ref, plan) -> out.add(new Entry(ref, plan.name(), null, List.of())));
        if (t == EntryStore.SKINS) {
            out.add(new Entry(PRESET + SoloBots.VANILLA, SoloBots.VANILLA, null, List.of()));
            SkinCards.get().skins().forEach(s -> out.add(new Entry(PRESET + s.id(), s.id(), null, List.of())));
            SkinBundle.get().entries().forEach(e -> out.add(new Entry(PRESET + e.name(), e.name(), null, List.of())));
        }
        return out;
    }

    private static String name(Object value) {
        return switch (value) {
            case BotEntries.Bot b -> b.name();
            case Styles.Style s -> s.name();
            case Proficiencies.Proficiency p -> p.name();
            case JsonObject row -> row.get("name").getAsString();
            default -> throw new IllegalArgumentException("entry");
        };
    }

    static Styles.Resolved style(JsonObject row) {
        Map<String, Object> habits = new LinkedHashMap<>();
        if (row.has("card")) habits.putAll(Kits.cardHabits(row.get("card").getAsString()));
        habits.keySet().removeIf(key -> key.startsWith("tier."));
        Styles.Style.checkedHabits(EntryStore.styleHabits(row)).forEach((k, v) ->
                habits.put(k, v.isJsonPrimitive() ? Styles.value(v, null) : v));
        return new Styles.Resolved(profile(row), habits, Styles.Style.checkedPrefs(EntryStore.stylePrefs(row)), Styles.Style.checkedActions(EntryStore.actions(row)));
    }

    private static String profile(JsonObject row) {
        var parts = row.getAsJsonArray("profile");
        return String.join("/", parts.asList().stream().map(com.google.gson.JsonElement::getAsString).toList());
    }

    public static Map<String, BotEntries.Bot> bots() { return DATA.get().bots(); }
    public static Map<String, Styles.Resolved> styles() { return DATA.get().styles(); }
    public static Map<String, Proficiencies.Proficiency> proficiencies() { return DATA.get().proficiencies(); }

    static String id(String ref) {
        return ref != null && ref.startsWith(PRESET) && ref.length() > PRESET.length() ? ref.substring(PRESET.length()) : null;
    }

    public static int customNo(String ref) {
        if (ref == null || !ref.startsWith(CUSTOM)) return 0;
        int no = KitStore.customNumber(new JsonPrimitive(ref.substring(CUSTOM.length())));
        return ref.equals(CUSTOM + no) ? no : 0;
    }

    static boolean known(String type, String ref) {
        String id = id(ref);
        if (id == null) return false;
        return switch (type) {
            case "bot" -> bots().containsKey(ref);
            case "style" -> styles().containsKey(ref);
            case "proficiency" -> proficiencies().containsKey(ref);
            case "kit" -> DATA.get().kits().contains(id);
            case "kitPlan" -> io.github.noncontextual.playerecho.kits.KitRandom.presets().containsKey(ref);
            case "naming" -> NameRules.rules().containsKey(id);
            case "skin" -> id.equals(SoloBots.VANILLA) || id.equals(SoloBots.ACCOUNT) || SkinCards.get().skin(id) != null || SkinBundle.get().byName(id) != null;
            default -> false;
        };
    }
}
