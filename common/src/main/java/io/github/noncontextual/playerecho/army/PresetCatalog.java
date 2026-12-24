package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.PresetDefs;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.assign.Repertoire;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PerRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.kits.Header;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.Ref;
import io.github.noncontextual.playerecho.world.SkinBundle;
import io.github.noncontextual.playerecho.world.SkinCards;
import io.github.noncontextual.playerecho.world.SkinLibrary;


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
    private static final PerRegistry<PresetCatalog.Data> DATA = new PerRegistry<>(PresetCatalog::load);

    private record Data(Map<String, BotEntries.Bot> bots, Map<String, Styles.Resolved> styles, Map<String, Root> roots,
                        Map<String, Proficiencies.Proficiency> proficiencies, Set<String> kits, Map<String, Entry> entries) {}

    /**
     * 内置打法的行为（ontology §8 第 1 步，由旧 profile 回查展开）：layer = 叠在 defaults.json 上的一层 habits / prefs（空 = 中性）；
     * repertoire = repertoires.json 里对它生效的一节，null 为不受限
     */
    /** pathBlock = 这套打法搭路默认用的方块（BlockPreference 的 id，design/block_preference.md §3；ontology §1.3 从兵种表移来） */
    record Root(JsonObject layer, String repertoire, String pathBlock) {
        static final Root NEUTRAL = new Root(new JsonObject(), null, null);
    }

    /**
     * 目录一行（pecho_ui_1214 §1.1、ontology §2.1）：key 为完整引用；group = 筛选按钮（内置键的第二段 person / troop / mctiers，数据包 pack，
     * 自建 custom，中性等保留键为 null）；family = 折叠用的 XXX（XXX.Y 的 XXX；数据包路径里的点是 id 的一部分，不拆）
     */
    public record Entry(Ref key, String name, String group, Header header) {
        public Entry(String ref, String name, String group) {
            this(new Ref(ref), name, group, Header.NONE);
        }

        public static final String PACK = "pack", CUSTOM_GROUP = "custom";
        /** 筛选按钮的顺序（「全部」与「在用中」由页面另加） */
        public static final List<String> GROUPS = List.of("person", "troop", "mctiers", PACK, CUSTOM_GROUP);

        public boolean custom() { return CUSTOM_GROUP.equals(group); }

        /** filter = null 为全部 */
        public boolean matches(String filter) {
            return filter == null || filter.equals(group);
        }

        public String family() {
            if (header.group() != null) return "pack-group:" + header.group();
            String id = id(key.id());
            return id == null ? key.id() : group == null ? PRESET + KitIds.family(id) : KitIds.family(id);
        }

        /** 筛选组、XXX、名称、ref；保留键（中性）排在内置之后、数据包之前 */
        static final Comparator<Entry> ORDER = Comparator.<Entry>comparingInt(e -> e.group == null ? 3 : GROUPS.indexOf(e.group) + (GROUPS.indexOf(e.group) >= 3 ? 1 : 0))
                .thenComparing(Entry::family).thenComparing(Entry::name).thenComparing(e -> e.key().id());
    }

    /** 内置表按旧键也能查到（ontology §2.2）：get / containsKey 先把引用按本类型的别名换成现行键，遍历只有现行键 */
    private static final class Aliased<V> extends java.util.AbstractMap<String, V> {
        private final Map<String, V> map;
        private final KitIds.Type type;

        Aliased(Map<String, V> map, KitIds.Type type) {
            this.map = java.util.Collections.unmodifiableMap(map);
            this.type = type;
        }

        @Override public V get(Object key) { return key instanceof String s ? map.get(KitIds.ref(type, s)) : null; }
        @Override public boolean containsKey(Object key) { return get(key) != null; }
        @Override public Set<Map.Entry<String, V>> entrySet() { return map.entrySet(); }
        @Override public int size() { return map.size(); }
    }

    private static Data load(ContentRegistry registry) {
        try {
            JsonObject root = io.github.noncontextual.playerecho.kits.PresetDefs.definitions();
            Map<String, BotEntries.Bot> bots = new LinkedHashMap<>();
            Map<String, Styles.Resolved> styles = new LinkedHashMap<>();
            Map<String, Proficiencies.Proficiency> proficiencies = new LinkedHashMap<>();
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (String type : List.of("bots", "styles", "proficiencies"))
                root.getAsJsonObject(type).entrySet().forEach(e -> entries.put(type + ":" + PRESET + e.getKey(), entry(PRESET + e.getKey(), e.getKey(), e.getValue().getAsJsonObject(), root.getAsJsonObject("bots"))));
            tellApart(entries);
            Set<String> kits = Set.copyOf(Kits.allBuiltinIds());
            Map<String, Root> roots = new LinkedHashMap<>();
            root.getAsJsonObject("styles").entrySet().forEach(e -> {
                JsonObject row = e.getValue().getAsJsonObject();
                styles.put(PRESET + e.getKey(), style(PRESET + e.getKey(), row));
                roots.put(PRESET + e.getKey(), root(registry, e.getKey(), row));
            });
            root.getAsJsonObject("proficiencies").entrySet().forEach(e -> proficiencies.put(PRESET + e.getKey(), Proficiencies.preset(e.getKey(), e.getValue().getAsJsonObject())));
            root.getAsJsonObject("bots").entrySet().forEach(e -> bots.put(PRESET + e.getKey(),
                    EntryStore.BOTS.decode().apply(derived(e.getKey(), e.getValue().getAsJsonObject(), kits, styles.keySet(), proficiencies.keySet()))));
            return new Data(new Aliased<>(bots, KitIds.Type.BOT), new Aliased<>(styles, KitIds.Type.STYLE),
                    new Aliased<>(roots, KitIds.Type.STYLE), new Aliased<>(proficiencies, KitIds.Type.PROFICIENCY),
                    kits, java.util.Collections.unmodifiableMap(entries));
        } catch (Exception e) {
            throw new IllegalStateException("presets.json", e);
        }
    }

    /** 没写名字的打法、熟练度跟同一人物或兵种的 Bot 叫一个名字，不拿内部编号当名字 */
    private static Entry entry(String ref, String id, JsonObject row, JsonObject bots) {
        String name = row.get("name") instanceof JsonPrimitive n ? n.getAsString() : null;
        if (name == null) {
            String same = bots.has(id) ? id : bots.keySet().stream().filter(k -> KitIds.family(k).equals(KitIds.family(id)))
                    .min(Comparator.comparingInt(k -> bots.getAsJsonObject(k).get("name").getAsString().length())).orElse(null);
            name = same == null ? id.substring(id.indexOf(':') + 1) : bots.getAsJsonObject(same).get("name").getAsString();
        }
        return new Entry(ref, name, KitIds.group(id));
    }

    /** 同一张表里重名的（NULL 士兵有两个时期）名字后面写时期 */
    private static void tellApart(Map<String, Entry> entries) {
        Map<String, Integer> seen = new java.util.HashMap<>();
        entries.forEach((key, e) -> seen.merge(key.substring(0, key.indexOf(':')) + e.name(), 1, Integer::sum));
        entries.replaceAll((key, e) -> {
            String id = id(e.key().id()), period = id.indexOf('.') < 0 ? null : io.github.noncontextual.playerecho.kits.KitFamilies.period(id);
            return seen.get(key.substring(0, key.indexOf(':')) + e.name()) < 2 || period == null ? e : new Entry(e.key().id(), e.name() + "（" + period + "）", e.group());
        });
    }

    /**
     * 内置 Bot 没写的字段按同一个键推导（ontology §2.1，加载时一次）：kit = 同名 kit；打法、熟练度先找 XXX.Y 再找 XXX；
     * 昵称（没写起名规则时）= XXX 的名字段，皮肤 = 正版账号皮。找不到同名 kit / 打法 / 熟练度的行要显式写
     */
    static JsonObject derived(String id, JsonObject row, Set<String> kits, Set<String> styles, Set<String> proficiencies) {
        JsonObject out = row.deepCopy();
        String family = KitIds.family(id);
        if (!out.has("kit")) {
            if (!kits.contains(id)) throw new IllegalArgumentException("presets.json bots." + id + ".kit: no kit " + id);
            out.addProperty("kit", PRESET + id);
        }
        if (!out.has("nick") && !out.has("naming")) out.addProperty("nick", PresetDefs.accountName(family.substring(family.indexOf(':') + 1)));
        if (!out.has("skin")) out.addProperty("skin", PRESET + SoloBots.ACCOUNT);
        for (var field : List.of(Map.entry("style", styles), Map.entry("proficiency", proficiencies))) {
            if (out.has(field.getKey())) continue;
            String found = field.getValue().contains(PRESET + id) ? PRESET + id : field.getValue().contains(PRESET + family) ? PRESET + family : null;
            if (found == null) throw new IllegalArgumentException("presets.json bots." + id + "." + field.getKey() + ": no " + id + " or " + family);
            out.addProperty(field.getKey(), found);
        }
        return out;
    }

    /** 某类型的预设加本人自建，按 Entry.ORDER 排好；自建只列读得出的条目（owner 为 null 或没开存档时只有预设） */
    public static List<Entry> catalog(UUID owner, EntryStore.Table<?> t) {
        List<Entry> out = new ArrayList<>(presets(t, Header.language(owner)));
        if (owner != null && io.github.noncontextual.playerecho.world.WorldState.players() != null) for (var row : EntryStore.list(owner, t)) out.add(new Entry(row.ref(), name(row.value()), Entry.CUSTOM_GROUP));
        out.sort(Entry.ORDER);
        return out;
    }

    /** 公共部分：Bot、打法、熟练度的预设按第二段分组，数据包条目为 pack；起名规则、皮肤、随机方案不分组 */
    public static List<Entry> presets(EntryStore.Table<?> t) {
        return presets(t, null);
    }

    private static List<Entry> presets(EntryStore.Table<?> t, String language) {
        String type = t == EntryStore.BOTS ? "bots" : t == EntryStore.STYLES ? "styles" : t == EntryStore.PROFICIENCIES ? "proficiencies" : null;
        if (type != null) {
            List<Entry> out = new ArrayList<>(DATA.get().entries().entrySet().stream().filter(e -> e.getKey().startsWith(type + ":")).map(Map.Entry::getValue).toList());
            packs(t, language, out);
            return out;
        }
        List<Entry> out = new ArrayList<>();
        packs(t, language, out);
        if (t == EntryStore.RULES) NameRules.rules().keySet().forEach(id -> out.add(new Entry(PRESET + id, id, null)));
        if (t == EntryStore.PLANS) io.github.noncontextual.playerecho.kits.KitRandom.presets().forEach((ref, plan) -> out.add(new Entry(ref, plan.name(), null)));
        if (t == EntryStore.SKINS) {
            out.add(new Entry(PRESET + SoloBots.VANILLA, SoloBots.VANILLA, null));
            SkinCards.get().skins().forEach(s -> out.add(new Entry(PRESET + s.id(), s.id(), null)));
            SkinBundle.get().entries().forEach(e -> out.add(new Entry(PRESET + e.name(), PresetDefs.accountName(e.name()), null)));
        }
        return out;
    }

    /** 数据包条目；和别的条目重名而写了 era 的，名字后面写 era */
    private static void packs(EntryStore.Table<?> t, String language, List<Entry> out) {
        Map<String, Integer> seen = new java.util.HashMap<>();
        out.forEach(e -> seen.merge(e.name(), 1, Integer::sum));
        PackDefs.headers(t).values().forEach(h -> seen.merge(h.name(language), 1, Integer::sum));
        PackDefs.headers(t).forEach((ref, h) -> {
            String name = h.name(language);
            out.add(new Entry(new Ref(ref), h.era() == null || seen.get(name) < 2 ? name : name + "（" + h.era() + "）", Entry.PACK, h));
        });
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

    static Styles.Resolved style(String ref, JsonObject row) {
        Map<String, Object> habits = new LinkedHashMap<>();
        Styles.Style.checkedHabits(EntryStore.styleHabits(row)).forEach((k, v) ->
                habits.put(k, v.isJsonPrimitive() ? Styles.value(v, null) : v));
        return new Styles.Resolved(ref, habits, Styles.Style.checkedPrefs(EntryStore.stylePrefs(row)), Styles.Style.checkedActions(EntryStore.actions(row)));
    }

    private static Root root(ContentRegistry registry, String id, JsonObject row) {
        JsonObject layer = row.has("layer") ? row.getAsJsonObject("layer") : new JsonObject();
        var problems = registry.styleLayerProblems(layer, "presets.json styles." + id + ".layer");
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join("; ", problems));
        String section = row.has("repertoire") ? row.get("repertoire").getAsString() : null;
        if (section != null && !Repertoire.has(section)) throw new IllegalArgumentException("presets.json styles." + id + ".repertoire: no section " + section);
        return new Root(layer, section, row.has("pathBlock") ? row.get("pathBlock").getAsString() : null);
    }

    /**
     * 内置打法的 layer 对着一份注册表逐条校验（/playerecho reload 装上新注册表之前调用，DataReload）：
     * 打法目录按注册表懒加载，不先查的话坏层要等第一次生成才抛
     */
    public static List<String> layerProblems(ContentRegistry registry) {
        List<String> out = new ArrayList<>();
        io.github.noncontextual.playerecho.kits.PresetDefs.definitions().getAsJsonObject("styles").entrySet().forEach(e -> {
            JsonObject row = e.getValue().getAsJsonObject();
            if (row.get("layer") instanceof JsonObject layer) out.addAll(registry.styleLayerProblems(layer, "presets.json styles." + e.getKey() + ".layer"));
        });
        return out;
    }

    /** 根打法 ref 的搭路默认方块；没写为 null */
    public static String pathBlock(String styleRef) {
        return root(styleRef).pathBlock();
    }

    private static Root root(String ref) {
        Root r = DATA.get().roots().get(ref);
        return r == null ? Root.NEUTRAL : r;
    }

    /**
     * 根打法 ref（Styles.Resolved.root、UnitSpec.profile）的档案：它自带的层叠在 defaults.json 上，不读阵营文件。
     * 旧键与旧存档里的「阵营/时期/兵种」地址按打法别名表（key_aliases.json）换成现行键；认不出的读成中性
     */
    public static ResolvedProfile profile(String root) {
        return ContentRegistry.get().styleProfile(root, root(root).layer());
    }

    /** 出兵抽签用：profile 再叠它写明的打法表一节（当前选项） */
    public static ResolvedProfile drawProfile(String root) {
        return Repertoire.apply(profile(root), root(root).repertoire());
    }

    public static Map<String, BotEntries.Bot> bots() { return DATA.get().bots(); }
    public static Map<String, Styles.Resolved> styles() { return DATA.get().styles(); }
    public static Map<String, Proficiencies.Proficiency> proficiencies() { return DATA.get().proficiencies(); }

    static String id(String ref) {
        return ref != null && ref.startsWith(PRESET) && ref.length() > PRESET.length() ? ref.substring(PRESET.length()) : null;
    }

    /** protocols_1214 §1.2 三种语法之一：preset:、custom:、数据包 namespace:path；只看写法，不查存在 */
    public static boolean isRef(String ref) {
        return id(ref) != null && !ref.startsWith(PRESET + CUSTOM) || customNo(ref) > 0 || io.github.noncontextual.playerecho.kits.KitProtocol.packRef(ref);
    }

    public static int customNo(String ref) {
        if (ref == null || !ref.startsWith(CUSTOM)) return 0;
        int no = KitStore.customNumber(new JsonPrimitive(ref.substring(CUSTOM.length())));
        return ref.equals(CUSTOM + no) ? no : 0;
    }

    /** 公共引用是否存在：preset: 查内置表，namespace:path 查当前数据包目录；custom: 不在这里查 */
    static boolean known(String type, String ref) {
        if (type.equals("skin") && SkinLibrary.name(ref) != null) return true;
        if (ref != null && io.github.noncontextual.playerecho.kits.KitProtocol.packRef(ref)) return switch (type) {
            case "bot", "style", "proficiency", "naming", "skin" -> PackDefs.get(type, ref) != null;
            case "kit" -> KitPacks.packIds().contains(KitPacks.PACK + ref);
            default -> false;
        };
        String id = id(ref);
        if (id == null) return false;
        return switch (type) {
            case "bot" -> bots().containsKey(ref);
            case "style" -> styles().containsKey(ref);
            case "proficiency" -> proficiencies().containsKey(ref);
            case "kit" -> DATA.get().kits().contains(KitIds.canonical(KitIds.Type.KIT, id));
            case "kitPlan" -> io.github.noncontextual.playerecho.kits.KitRandom.presets().containsKey(ref);
            case "naming" -> NameRules.rules().containsKey(id);
            case "skin" -> id.equals(SoloBots.VANILLA) || id.equals(SoloBots.ACCOUNT) || SkinCards.get().skin(id) != null || SkinBundle.get().byName(id) != null;
            default -> false;
        };
    }

    /** 兵种 Bot 的面板图标（Bot 的 icon）；不认识的 Bot 为盾 */
    public static net.minecraft.world.item.ItemStack unitIcon(net.minecraft.server.MinecraftServer server, String botRef) {
        var bot = botRef == null ? null : bots().get(botRef);
        return io.github.noncontextual.playerecho.kits.KitIcons.unitIcon(server, bot == null ? null : bot.traits().icon());
    }
}
