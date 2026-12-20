package io.github.noncontextual.playerecho.brain.data;

import io.github.noncontextual.playerecho.brain.core.FollowFlight;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.core.Dist;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * 加载 src/main/resources/fakesoldiers/ 下的数据文件并校验（docs/SKILLS.md §10.1）：defaults.json、factions/*.json、skills/*.json、
 * situations.json（参数分层 docs/design/param_layers.md §5）。任何错误都拒绝本次加载，reload 时保留旧注册表。
 */
public final class ContentRegistry {
    /** §8.2 桶变量封闭集合 */
    public static final Set<String> BUCKETS = Set.of("hpBand", "distBand", "targetBlocking", "airborne", "weapon", "prevAttack", "justPopped", "chaseCrit", "cutOffFront", "encircleOut", "offhandShield", "targetWebbed");
    public static final String DEFAULTS = "defaults.json";
    /** NULL 阵营 id（factions/null.json） */
    public static final String NULL = "null";
    /** 中性档案：只有 defaults.json 一层，不属于任何阵营（非 NULL 人物的内置打法，player_layer_1213 §4d） */
    public static final String NEUTRAL = "neutral";
    public static final String SOLO = "bot:";

    /** Solo names identify live armies, never distinct classpath configurations. */
    public static String configurationKey(String faction) {
        return faction != null && faction.startsWith(SOLO) ? SOLO : faction;
    }

    /** 只读文件；路径相对数据根目录，如 "skills/eat.json" */
    public interface Source {
        Reader open(String path) throws IOException;

        /** dir 下的 .json 文件名（不含目录），按名字排序 */
        List<String> list(String dir) throws IOException;
    }

    public static final class ContentException extends Exception {
        public final List<String> errors;

        ContentException(List<String> errors) {
            super(errors.size() + " content error(s):\n  " + String.join("\n  ", errors));
            this.errors = errors;
        }
    }

    private static volatile ContentRegistry current;
    private static final PerRegistry<FollowFlight.Params> FOLLOW_FLIGHT = new PerRegistry<>(r ->
            new FollowFlight.Params(JsonReq.num(r.skill("mace").json, "followLift.engageRadius")));
    private volatile ConcurrentHashMap<PerRegistry<?>, Object> derived = new ConcurrentHashMap<>();

    public final Map<String, SkillDef> skills;
    private final JsonObject defaults;
    /** 阵营 id → layers/<id>.json（行为参数层）；军队文件 factions/<id>.json 在 armyFiles */
    private final Map<String, JsonObject> factionFiles, armyFiles;
    private final Map<String, JsonObject> classpathFactions = new HashMap<>();
    public final JsonObject situations;
    /** situations.json 的距离线，SituationLayer.Thresholds 从这里取 */
    public final SituationLayer.Geometry geometry;
    /** 不拒绝加载的问题：引用了还没有 JSON 的技能等 */
    public final List<String> warnings;
    /** defaults.json attention 段（engage_tiers.md §9）；加载时读，缺键 = 加载失败（AG1128 R6 S-T9） */
    private io.github.noncontextual.playerecho.brain.core.Attention.Params attention;

    /** 偏好组 → 可乘的做法（情境候选、phase 槽及特殊组） */
    public final Map<String, Set<String>> prefCandidates;

    private ContentRegistry(Map<String, SkillDef> skills, JsonObject defaults, Map<String, JsonObject> factionFiles, Map<String, JsonObject> armyFiles,
                            JsonObject situations, SituationLayer.Geometry geometry, List<String> warnings, Map<String, Set<String>> prefCandidates) {
        this.prefCandidates = Map.copyOf(prefCandidates);
        this.skills = Collections.unmodifiableMap(skills);
        this.defaults = defaults;
        this.factionFiles = Collections.unmodifiableMap(factionFiles);
        this.armyFiles = Collections.unmodifiableMap(armyFiles);
        this.situations = situations;
        this.geometry = geometry;
        this.warnings = Collections.unmodifiableList(warnings);
    }

    /** 当前注册表；第一次调用时从类路径加载，出错直接抛（打包进 jar 的数据坏了是构建错误） */
    public static ContentRegistry get() {
        ContentRegistry r = current;
        if (r != null) return r;
        synchronized (ContentRegistry.class) {
            if (current == null) {
                try {
                    current = load(classpath());
                } catch (ContentException | IOException e) {
                    throw new IllegalStateException("fakesoldiers content failed to load", e);
                }
            }
            return current;
        }
    }

    public static FollowFlight.Params followFlight() {
        return FOLLOW_FLIGHT.get();
    }

    @SuppressWarnings("unchecked")
    <T> T derived(PerRegistry<T> key, Function<ContentRegistry, T> make) {
        var cache = derived;
        Object value = cache.get(key);
        if (value != null) return (T) value;
        // 派生值可能还读另一份参数，不在 ConcurrentHashMap 的计算锁内构建。
        T next = make.apply(this);
        Object prior = cache.putIfAbsent(key, next);
        return prior == null ? next : (T) prior;
    }

    public static void clearDerived() {
        ContentRegistry registry = current;
        if (registry != null) registry.derived = new ConcurrentHashMap<>();
    }

    /** 重新加载；失败时保留旧注册表并返回错误 */
    public static List<String> reload(Source src) {
        return reload(src, r -> List.of());
    }

    /**
     * 重新加载，装上之前先过 check（宿主查结构性的不变量：阵营集合、情境标签表）；load 或 check 有错时保留旧注册表并返回错误。
     * 装上之后各处按注册表实例派生的值（PerRegistry、AttentionProbe、FactionDefs…）下一次取时重算
     */
    public static List<String> reload(Source src, java.util.function.Function<ContentRegistry, List<String>> check) {
        try {
            ContentRegistry r = load(src);
            List<String> bad = check.apply(r);
            if (!bad.isEmpty()) return bad;
            synchronized (ContentRegistry.class) {
                current = r;
            }
            return List.of();
        } catch (ContentException e) {
            return e.errors;
        }
    }

    /** 军队 id（factions/ 下的文件名，加载顺序） */
    public Set<String> factionIds() {
        return armyFiles.keySet();
    }

    /** 数据包军队与编制（protocols_1217 §3、§4，army/PackDefs 整轮校验后发布）：军队 id 与编制键都是数据包引用，文件与内置 factions/、squads/ 同形 */
    private record Packs(Map<String, JsonObject> armies, Map<String, JsonObject> squads, int version) {}
    private static volatile Packs packs = new Packs(Map.of(), Map.of(), 0);

    public static synchronized void publishPacks(Map<String, JsonObject> armies, Map<String, JsonObject> squads) {
        packs = new Packs(Collections.unmodifiableMap(new LinkedHashMap<>(armies)), Collections.unmodifiableMap(new LinkedHashMap<>(squads)), packs.version() + 1);
    }

    /** 每次发布加 1：按军队文件派生的缓存（FactionDefs、召唤计划）据此重算 */
    public static int packVersion() {
        return packs.version();
    }

    /** 数据包军队 id，按引用排序 */
    public static Set<String> packArmyIds() {
        return packs.armies().keySet();
    }

    /** 数据包编制文件；没有为 null */
    public static JsonObject packSquad(String ref) {
        return ref == null ? null : packs.squads().get(ref);
    }

    /** 数据包编制键，按引用排序 */
    public static Set<String> packSquadIds() {
        return packs.squads().keySet();
    }

    /** 行为参数层原文（layers/<id>.json，只读）；没有为 null */
    public JsonObject layerFile(String faction) {
        return factionFiles.get(faction);
    }

    /** Factions outside the registry, such as GameTest fixtures, use their classpath file. */
    public synchronized JsonObject configuredFaction(String faction) {
        faction = configurationKey(faction);
        JsonObject known = armyFiles.get(faction);
        if (known != null) return known;
        JsonObject pack = faction == null ? null : packs.armies().get(faction);
        if (pack != null) return pack;
        return classpathFactions.computeIfAbsent(faction, id -> {
            try (var in = ContentRegistry.class.getResourceAsStream("/fakesoldiers/factions/" + id + ".json")) {
                if (in == null) return new JsonObject();
                JsonElement content = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                return content.isJsonObject() ? content.getAsJsonObject() : new JsonObject();
            } catch (Exception ex) {
                ModLog.dataFailure("factions/" + id, ex);
                return new JsonObject();
            }
        });
    }

    /** 行为参数层里的旧兵种行 id（layers/<id>.json ranks 的键，文件顺序；只给熟练度底子与测试用，不是军队模型） */
    public Set<String> rankIds(String faction) {
        JsonObject f = factionFiles.get(faction);
        return f == null || !f.has("ranks") ? Set.of() : f.getAsJsonObject("ranks").keySet();
    }

    private String rankProfile(String faction, String rank) {
        JsonObject file = factionFiles.get(faction);
        JsonObject ranks = file == null ? null : file.getAsJsonObject("ranks");
        JsonObject row = ranks == null || rank == null ? null : ranks.getAsJsonObject(rank);
        return row != null && row.get("profile") instanceof JsonPrimitive p && p.isString() ? p.getAsString() : rank;
    }

    /**
     * 一个兵种解析好的档案：层 = 兵种 → 时期 prefs → 阵营 → 全局（param_layers §1.1）。
     * rank 为 null 时只到阵营层（指挥官的士兵侧习惯树，两棵树合并前，§7 I9）
     */
    public ResolvedProfile unit(String faction, String rank) {
        return unit(faction, rank, null);
    }

    /** 时期由宿主在构造兵时传入；未指定时沿用原继承链，不读取世界状态。 */
    public ResolvedProfile unit(String faction, String rank, String era) {
        if (NEUTRAL.equals(faction)) {
            if (rank != null || era != null) throw new IllegalArgumentException("neutral has no rank or era");
            return new ResolvedProfile("defaults", List.of("defaults"), List.of(defaults));
        }
        JsonObject f = factionFiles.get(faction);
        if (f == null) throw new IllegalArgumentException("no faction '" + faction + "'");
        List<String> chain = new ArrayList<>();
        List<JsonObject> layers = new ArrayList<>();
        if (rank != null) {
            JsonObject r = f.has("ranks") ? f.getAsJsonObject("ranks").getAsJsonObject(rank) : null;
            if (r == null) throw new IllegalArgumentException("faction '" + faction + "' has no rank '" + rank + "'");
            chain.add(faction + "/" + rank);
            layers.add(r);
            String inherited = rankProfile(faction, rank);
            if (!inherited.equals(rank)) {
                JsonObject base = f.getAsJsonObject("ranks").getAsJsonObject(inherited);
                if (base == null) throw new IllegalArgumentException("faction '" + faction + "' has no rank profile '" + inherited + "'");
                chain.add(faction + "/" + inherited);
                layers.add(base);
                rank = inherited;
            }
        }
        if (era != null) {
            // layers/ 只留带 prefs 的时期节（ontology §8 第 4 步）；没有这一节 = 这一层为空
            JsonObject e = f.has("eras") ? f.getAsJsonObject("eras").getAsJsonObject(era) : null;
            if (e != null && e.has("prefs")) {
                JsonObject layer = new JsonObject();
                layer.add("prefs", e.getAsJsonObject("prefs").deepCopy());
                chain.add(faction + "/eras/" + era);
                layers.add(layer);
            }
        }
        chain.add(faction);
        layers.add(f);
        chain.add("defaults");
        layers.add(defaults);
        return new ResolvedProfile(chain.get(0), chain, layers);
    }

    /**
     * 内置打法的档案：它自带的一层（habits / prefs，ontology §8 第 1 步从旧 profile 回查展开）叠在 defaults.json 上，不经阵营文件；
     * layer 为空 = 中性（只有 defaults.json）
     */
    public ResolvedProfile styleProfile(String id, JsonObject layer) {
        return layer == null || layer.size() == 0 ? new ResolvedProfile(id, List.of("defaults"), List.of(defaults))
                : new ResolvedProfile(id, List.of(id, "defaults"), List.of(layer, defaults));
    }

    /** 内置打法自带的那一层按阵营层同样的规则查（偏好候选、习惯须是 defaults.json 的下层）；没问题为空 */
    public List<String> styleLayerProblems(JsonObject layer, String where) {
        List<String> errors = new ArrayList<>();
        Set<String> tierKeys = new HashSet<>();
        if (defaults.has("tierKeys")) for (JsonElement k : defaults.getAsJsonArray("tierKeys")) tierKeys.add(k.getAsString());
        for (String key : layer.keySet()) if (!key.equals("habits") && !key.equals("prefs")) errors.add(where + "." + key + ": a style layer has only habits and prefs");
        layer(layer, where, prefCandidates, errors);
        lower(layer, where, defaults.has("habits") ? defaults.getAsJsonObject("habits") : new JsonObject(), tierKeys, errors);
        return errors;
    }

    /** defaults.json 顶层的一段非习惯参数（如 attention，engage_tiers.md §9）；没有为 null */
    public JsonObject defaultsBlock(String key) {
        return defaults != null && defaults.has(key) && defaults.get(key).isJsonObject() ? defaults.getAsJsonObject(key) : null;
    }

    /** 注意力档参数（这份注册表的；reload 换注册表就换） */
    public io.github.noncontextual.playerecho.brain.core.Attention.Params attention() {
        return attention;
    }

    public SkillDef skill(String id) {
        SkillDef s = skills.get(id);
        if (s == null) throw new IllegalArgumentException("no skill '" + id + "'");
        return s;
    }

    // ---------------- 加载 ----------------

    public static ContentRegistry load(Source src) throws ContentException {
        List<String> errors = new ArrayList<>(), warnings = new ArrayList<>();
        JsonObject situations = read(src, "situations.json", errors);
        JsonObject defaults = read(src, DEFAULTS, errors);
        if (defaults != null && src instanceof OverlaySource overlay && overlay.overrides(DEFAULTS)) {
            JsonObject builtIn = read(overlay.base(), DEFAULTS, errors);
            if (builtIn != null) {
                JsonObject habits = JsonReq.object(builtIn, "habits");
                var paths = builtIn.getAsJsonObject("requiredNumericHabits").keySet();
                if (!defaults.has("habits")) defaults.add("habits", new JsonObject());
                JsonObject custom = JsonReq.object(defaults, "habits");
                if (custom != null) {
                    for (String path : paths) {
                        if (fillHabitGap(custom, habits, path.split("\\."), 0))
                            warnBuiltIn(DEFAULTS, "habits." + path, warnings);
                    }
                }
            }
        }
        Map<String, JsonObject> factionFiles = new LinkedHashMap<>(), armyFiles = new LinkedHashMap<>();
        for (var dir : List.of(Map.entry("factions/", armyFiles), Map.entry("layers/", factionFiles))) {
            try {
                for (String f : src.list(dir.getKey().substring(0, dir.getKey().length() - 1))) {
                    JsonObject o = read(src, dir.getKey() + f, errors);
                    if (o != null) dir.getValue().put(f.substring(0, f.length() - ".json".length()), o);
                }
            } catch (IOException e) {
                errors.add(dir.getKey() + ": " + e.getMessage());
            }
        }
        if (!armyFiles.containsKey(NULL)) errors.add("factions/null.json: missing");
        if (!factionFiles.containsKey(NULL)) errors.add("layers/null.json: missing");
        if (armyFiles.containsKey(NEUTRAL) || factionFiles.containsKey(NEUTRAL)) errors.add("factions/" + NEUTRAL + ".json: reserved for the neutral profile");
        for (var e : armyFiles.entrySet()) {
            String where = "factions/" + e.getKey() + ".json";
            if (!(e.getValue().get("token") instanceof JsonObject)) errors.add(where + ": missing token");
            if (!(e.getValue().get("leaders") instanceof JsonArray leaders) || leaders.isEmpty()) errors.add(where + ": missing leaders");
            if (!factionFiles.containsKey(e.getKey())) errors.add("layers/" + e.getKey() + ".json: missing");
        }
        Map<String, SkillDef> skills = loadSkills(src, errors, warnings);
        for (SkillDef s : skills.values()) {
            for (String ref : new String[]{"tier0Fallback", "ladder"}) {
                if (s.json.has(ref) && !skills.containsKey(s.json.get(ref).getAsString())) {
                    errors.add("skills/" + s.id + ".json: " + ref + " '" + s.json.get(ref).getAsString() + "' does not exist");
                }
            }
        }
        Map<String, Set<String>> candidates = new HashMap<>();
        if (situations != null) {
            Map<String, List<String>> noFile = new LinkedHashMap<>();
            situations(situations, skills.keySet(), candidates, errors, noFile);
            noFile.forEach((id, refs) -> warnings.add("No separate skills/" + id + ".json for " + String.join(", ", refs)));
        }
        // 锤兵开局偏好（I18）不是情境表：候选 = 全局 prefs.maceOpener.w 的键，下层只能 mul 这些
        if (defaults != null && defaults.has("prefs") && defaults.getAsJsonObject("prefs").has("maceOpener")
                && defaults.getAsJsonObject("prefs").getAsJsonObject("maceOpener").has("w"))
            candidates.put("maceOpener", new HashSet<>(defaults.getAsJsonObject("prefs").getAsJsonObject("maceOpener").getAsJsonObject("w").keySet()));
        SkillDef defence = skills.get("maceDefence");
        if (defence != null && defence.json.get("webShapes") instanceof JsonObject shapes)
            candidates.put("maceWebShape", Set.copyOf(shapes.keySet()));
        if (defaults != null && defaults.has("prefs") && defaults.getAsJsonObject("prefs").has("idleFidget"))
            candidates.put("idleFidget", Set.of("frequency"));
        SituationLayer.Geometry geometry = situations == null ? null : geometry(situations, errors);
        if (defaults != null) {
            schema(defaults, DEFAULTS, errors);
            pyramid(defaults, DEFAULTS, errors);
            layer(defaults, DEFAULTS, candidates, errors);
        }
        Set<String> tierKeys = new HashSet<>();
        if (defaults != null && defaults.has("tierKeys")) for (JsonElement k : defaults.getAsJsonArray("tierKeys")) tierKeys.add(k.getAsString());
        // 选项的关键原子（param_layers §4.2）：skills/*.json 的 keyAtoms 必须是 tierKeys 里的基本功
        for (SkillDef d : skills.values()) for (String atom : d.keyAtoms)
            if (!tierKeys.contains(atom)) errors.add("skills/" + d.id + ".json: keyAtoms: '" + atom + "' is not in defaults.json tierKeys");
        JsonObject defaultHabits = defaults != null && defaults.has("habits") ? defaults.getAsJsonObject("habits") : new JsonObject();
        for (Map.Entry<String, JsonObject> e : factionFiles.entrySet()) {
            String where = "layers/" + e.getKey() + ".json";
            JsonObject o = e.getValue();
            schema(o, where, errors);
            pyramid(o, where, errors);
            layer(o, where, candidates, errors);
            lower(o, where, defaultHabits, tierKeys, errors);
            if (o.has("eras")) for (Map.Entry<String, JsonElement> era : o.getAsJsonObject("eras").entrySet()) {
                String ew = where + ".eras." + era.getKey();
                if (!era.getValue().isJsonObject()) { errors.add(ew + ": must be an object"); continue; }
                JsonObject eLayer = new JsonObject();
                if (era.getValue().getAsJsonObject().has("prefs")) eLayer.add("prefs", era.getValue().getAsJsonObject().get("prefs"));
                layer(eLayer, ew, candidates, errors);
                lower(eLayer, ew, defaultHabits, tierKeys, errors);
            }
            if (!o.has("ranks") || !o.get("ranks").isJsonObject()) {
                errors.add(where + ": missing ranks");
                continue;
            }
            for (Map.Entry<String, JsonElement> r : o.getAsJsonObject("ranks").entrySet()) {
                String rw = where + ": ranks." + r.getKey();
                if (!r.getValue().isJsonObject()) {
                    errors.add(rw + ": not an object");
                    continue;
                }
                JsonObject rank = r.getValue().getAsJsonObject();
                layer(rank, rw, candidates, errors);
                lower(rank, rw, defaultHabits, tierKeys, errors);
            }
        }
        if (!errors.isEmpty()) throw new ContentException(errors);
        ContentRegistry reg = new ContentRegistry(skills, defaults, factionFiles, armyFiles, situations, geometry, warnings, candidates);
        try {
            JsonObject a = reg.defaultsBlock("attention");
            reg.attention = io.github.noncontextual.playerecho.brain.core.Attention.Params.read(k -> JsonReq.num(a, k));
        } catch (IllegalArgumentException e) {
            throw new ContentException(List.of(DEFAULTS + " attention: " + e.getMessage()));
        }
        {
            // 熟练度区间份额（param_layers §2.1 末段）：要用解析好的兵种层与技能表，所以放在注册表建好之后
            List<String> tierErrors = new ArrayList<>();
            TierDistribution.check(reg, tierErrors, warnings);
            if (!tierErrors.isEmpty()) throw new ContentException(tierErrors);
        }
        // Resolve against the candidate before publishing it. A failed reload must leave live Bots on the previous data.
        try {
            FOLLOW_FLIGHT.get(reg);
            NullTuning.get(reg);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new ContentException(List.of(e.getMessage()));
        }
        return reg;
    }

    private static void schema(JsonObject o, String f, List<String> errors) {
        if (!o.has("schema") || o.get("schema").getAsInt() != 1) errors.add(f + ": schema must be 1");
    }

    private static void pyramid(JsonObject o, String f, List<String> errors) {
        if (!o.has("pyramid")) return;
        for (String k : o.getAsJsonObject("pyramid").keySet()) if (!k.matches("[1-9]\\d*")) errors.add(f + ": pyramid." + k + ": tier must be ≥ 1");
    }

    private static JsonObject read(Source src, String path, List<String> errors) {
        try (Reader r = src.open(path)) {
            JsonElement e = JsonParser.parseReader(r);
            if (!e.isJsonObject()) {
                errors.add(path + ": top level is not an object");
                return null;
            }
            return e.getAsJsonObject();
        } catch (Exception e) {
            errors.add(path + ": " + e.getMessage());
            return null;
        }
    }

    private static Map<String, SkillDef> loadSkills(Source src, List<String> errors, List<String> warnings) {
        Map<String, JsonObject> files = new LinkedHashMap<>();
        List<String> overrides = new ArrayList<>();
        try {
            for (String f : src.list("skills")) {
                String path = "skills/" + f;
                JsonObject o = read(src, path, errors);
                if (o == null) continue;
                boolean partOverride = parts(src, f, o, errors);
                if (partOverride || src instanceof OverlaySource overlay && overlay.overrides(path)) overrides.add(f);
                files.put(f, o);
            }
        } catch (IOException e) {
            errors.add("skills/: " + e.getMessage());
        }
        if (!overrides.isEmpty() && src instanceof OverlaySource overlay) {
            Map<String, SkillDef> builtIns = loadSkills(overlay.base(), errors, warnings);
            for (boolean inherits : new boolean[]{false, true}) {
                for (String f : overrides) {
                    JsonObject o = files.get(f);
                    if (o.has("inherit") != inherits) continue;
                    SkillDef builtIn = builtIns.get(f.substring(0, f.length() - ".json".length()));
                    if (builtIn == null) continue;
                    JsonObject parent = inherits ? files.get(o.get("inherit").getAsString() + ".json") : null;
                    fillSkillGaps(o, parent, builtIn, warnings);
                    if (f.equals("gait.json")) fillGaitScenario(o, builtIn.json, warnings);
                }
            }
        }
        Map<String, SkillDef> skills = new LinkedHashMap<>();
        files.forEach((f, o) -> skill(f, o, skills, errors));
        for (SkillDef s : new ArrayList<>(skills.values())) {
            if (!s.json.has("inherit")) continue;
            SkillDef from = skills.get(s.json.get("inherit").getAsString());
            if (from == null || from.json.has("inherit")) errors.add("skills/" + s.id + ".json: inherit '" + s.json.get("inherit").getAsString() + "' does not exist or inherits itself");
            else skills.put(s.id, s.inherit(from));
        }
        return skills;
    }

    private static boolean fillHabitGap(JsonElement custom, JsonElement builtIn, String[] path, int offset) {
        String key = path[offset];
        if (builtIn instanceof JsonObject base && custom instanceof JsonObject target) {
            JsonElement value = base.get(key);
            if (value == null) return false;
            if (target.has(key)) return offset + 1 < path.length && fillHabitGap(target.get(key), value, path, offset + 1);
            if (offset + 1 == path.length || value.isJsonArray()) {
                target.add(key, value.deepCopy());
                return true;
            }
            var branch = new JsonObject();
            if (!fillHabitGap(branch, value, path, offset + 1)) return false;
            target.add(key, branch);
            return true;
        }
        if (builtIn instanceof JsonArray base && custom instanceof JsonArray target) {
            if (!key.chars().allMatch(Character::isDigit)) return false;
            int index = Integer.parseInt(key);
            if (index >= base.size() || index < target.size()) return false;
            while (target.size() <= index) target.add(base.get(target.size()).deepCopy());
            return true;
        }
        return false;
    }

    private static void fillGaitScenario(JsonObject custom, JsonObject builtIn, List<String> warnings) {
        if (!custom.has("scenario")) custom.add("scenario", new JsonObject());
        JsonObject scenario = JsonReq.object(custom, "scenario");
        if (scenario == null) return;
        JsonObject base = builtIn.getAsJsonObject("scenario");
        for (String key : List.of("faceoff", "faceoffChain")) {
            if (fillHabitGap(scenario, base, new String[]{key}, 0)) warnBuiltIn("skills/gait.json", "scenario." + key, warnings);
        }
    }

    private static void warnBuiltIn(String file, String path, List<String> warnings) {
        String warning = file + ": missing '" + path + "'; using built-in value";
        warnings.add(warning);
        ModLog.LOG.warn(warning);
    }

    /** AG1128 R12, C10 */
    private static void fillSkillGaps(JsonObject override, JsonObject parent, SkillDef builtIn, List<String> warnings) {
        if (!(override.get("tiers") instanceof JsonObject tiers)) return;
        JsonObject parentTiers = parent != null && parent.get("tiers") instanceof JsonObject rows ? rows : new JsonObject();
        Set<String> missing = new TreeSet<>();
        for (var tier : tiers.entrySet()) {
            if (!(tier.getValue() instanceof JsonObject row)) continue;
            JsonObject inherited = parentTiers.get(tier.getKey()) instanceof JsonObject p ? p : null;
            JsonElement shared = (inherited == null ? override : parent).get("shared");
            for (ProfParams params = builtIn.tier(tier.getKey()); params instanceof SkillDef.Params p; params = p.base()) {
                for (var param : p.o().entrySet()) {
                    String key = param.getKey();
                    if (row.has(key) || inherited != null && inherited.has(key) || shared instanceof JsonObject s && s.has(key)) continue;
                    row.add(key, param.getValue().deepCopy());
                    missing.add(key);
                }
            }
        }
        for (String key : missing) {
            String warning = "skills/" + builtIn.id + ".json: missing tier parameter '" + key + "'; using built-in tier value";
            warnings.add(warning);
            ModLog.LOG.warn(warning);
        }
    }

    /**
     * "parts": ["&lt;原子&gt;", …]：一个原子的各档参数单放在 skills/&lt;id&gt;/&lt;原子&gt;.json（vexbot_mpr_1116 批 1：一个原子一个参数文件），
     * 加载时按 "&lt;原子&gt;.&lt;键&gt;" 并回本表同一档，读者照旧按前缀键读。键重名、缺档都是加载错误
     */
    private static boolean parts(Source src, String file, JsonObject o, List<String> errors) {
        if (!o.has("parts")) return false;
        boolean overridden = false;
        String id = file.substring(0, file.length() - ".json".length());
        if (!o.has("tiers")) o.add("tiers", new JsonObject());
        JsonObject tiers = o.getAsJsonObject("tiers");
        for (JsonElement pe : o.getAsJsonArray("parts")) {
            String atom = pe.getAsString(), where = "skills/" + id + "/" + atom + ".json";
            if (src instanceof OverlaySource overlay && overlay.overrides(where)) overridden = true;
            JsonObject part = read(src, where, errors);
            if (part == null) continue;
            if (!part.has("tiers") || !part.get("tiers").isJsonObject()) {
                errors.add(where + ": missing tiers");
                continue;
            }
            for (Map.Entry<String, JsonElement> te : part.getAsJsonObject("tiers").entrySet()) {
                if (!tiers.has(te.getKey())) tiers.add(te.getKey(), new JsonObject());
                JsonObject into = tiers.getAsJsonObject(te.getKey());
                for (Map.Entry<String, JsonElement> ke : te.getValue().getAsJsonObject().entrySet()) {
                    String key = atom + "." + ke.getKey();
                    if (into.has(key)) errors.add(where + ": tiers." + te.getKey() + "." + ke.getKey() + " already in skills/" + file);
                    else into.add(key, ke.getValue());
                }
            }
        }
        return overridden;
    }

    private static void skill(String file, JsonObject o, Map<String, SkillDef> out, List<String> errors) {
        String where = "skills/" + file;
        for (String k : new String[]{"id", "purposes", "channels", "maxTier", "tiers", "evidence", "status"}) {
            if (!o.has(k)) errors.add(where + ": missing " + k);
        }
        if (!o.has("id") || !o.has("maxTier") || !o.has("tiers")) return;
        String id = o.get("id").getAsString();
        if (!file.equals(id + ".json")) errors.add(where + ": id '" + id + "' does not match file name");
        int maxTier = o.get("maxTier").getAsInt();
        if (o.has("channels")) {
            for (JsonElement c : o.getAsJsonArray("channels")) {
                try {
                    Channel.valueOf(c.getAsString());
                } catch (IllegalArgumentException e) {
                    errors.add(where + ": channels: unknown channel '" + c.getAsString() + "'");
                }
            }
        }
        if (o.has("purposes")) for (JsonElement p : o.getAsJsonArray("purposes")) purpose(p.getAsString(), where + ": purposes", errors);
        if (o.has("range")) for (String p : o.getAsJsonObject("range").keySet()) purpose(p, where + ": range", errors);
        Map<String, ProfParams> tiers = new LinkedHashMap<>();
        JsonObject t = o.getAsJsonObject("tiers");
        for (int i = 0; i <= maxTier; i++) if (!t.has(String.valueOf(i))) errors.add(where + ": tiers: missing tier " + i);
        resolveScaled(t, where, errors);
        ProfParams shared = null;
        if (o.has("shared")) {
            // 各档共用的常量段（tier_table_mapping 协调者裁决 #7）：每档缺的键从这里读，行为同 共用段原值
            if (!o.get("shared").isJsonObject()) errors.add(where + ": shared must be an object");
            else {
                shared = new SkillDef.Params(-2, SkillDef.Params.parsed(o.getAsJsonObject("shared").deepCopy()));
                // 共用段同样过分布校验（第 6 步审计 #6）：写错的分布在加载时拒绝，不等执行器第一次读
                for (Map.Entry<String, JsonElement> pe : o.getAsJsonObject("shared").entrySet()) {
                    if (!DistJson.isDist(pe.getValue())) continue;
                    try {
                        DistJson.check(pe.getValue());
                    } catch (RuntimeException ex) {
                        errors.add(where + ": shared." + pe.getKey() + ": " + ex.getMessage());
                    }
                }
            }
        }
        for (Map.Entry<String, JsonElement> e : t.entrySet()) {
            String key = e.getKey();
            int tier;
            try {
                tier = Integer.parseInt(key);
            } catch (NumberFormatException ex) {
                tier = Integer.MIN_VALUE;
            }
            if (tier < 0 || tier > maxTier) {
                errors.add(where + ": tiers: '" + key + "' outside 0.." + maxTier);
                continue;
            }
            if (e.getValue().isJsonNull()) {
                tiers.put(key, null);
                continue;
            }
            JsonObject params = e.getValue().getAsJsonObject();
            for (Map.Entry<String, JsonElement> pe : params.entrySet()) {
                if (!DistJson.isDist(pe.getValue())) continue;
                try {
                    DistJson.check(pe.getValue());
                } catch (RuntimeException ex) {
                    errors.add(where + ": tiers." + key + "." + pe.getKey() + ": " + ex.getMessage());
                }
            }
            tiers.put(key, new SkillDef.Params(tier, SkillDef.Params.parsed(params.deepCopy()), shared));
        }
        List<String> keyAtoms = new ArrayList<>();
        if (o.has("keyAtoms")) {
            if (o.get("keyAtoms") instanceof JsonArray keys && !keys.isEmpty()) {
                for (JsonElement key : keys) {
                    if (key instanceof JsonPrimitive p && p.isString()) keyAtoms.add(p.getAsString());
                    else errors.add(where + ": keyAtoms must contain only strings");
                }
            } else errors.add(where + ": keyAtoms must be a non-empty array");
        }
        out.put(id, new SkillDef(id, maxTier, o, keyAtoms, tiers, shared));
    }

    /**
     * empiricalScaled（tier_table_mapping §6 #2）：装表时按同表 from 档的同名 quantiles 换算成 quantiles——
     * Q(p) = (Q_from(p) − 中位_from) × iqrScale + 中位_from + medianShift，逐个分位点（含 lo / hi）算；from 档缺失或不是 quantiles 时加载失败
     */
    static void resolveScaled(JsonObject tiers, String where, List<String> errors) {
        for (Map.Entry<String, JsonElement> te : tiers.entrySet()) {
            if (!te.getValue().isJsonObject()) continue;
            JsonObject params = te.getValue().getAsJsonObject();
            for (Map.Entry<String, JsonElement> pe : new ArrayList<>(params.entrySet())) {
                JsonElement v = pe.getValue();
                if (!DistJson.isDist(v) || !"empiricalScaled".equals(v.getAsJsonObject().get("dist").getAsString())) continue;
                JsonObject d = v.getAsJsonObject();
                String w = where + ": tiers." + te.getKey() + "." + pe.getKey();
                JsonElement fromTier = d.has("from") ? tiers.get(d.get("from").getAsString()) : null;
                JsonElement src = fromTier != null && fromTier.isJsonObject() ? fromTier.getAsJsonObject().get(pe.getKey()) : null;
                if (src == null || !DistJson.isDist(src) || !"quantiles".equals(src.getAsJsonObject().get("dist").getAsString())) {
                    errors.add(w + ": empiricalScaled 'from' tier must have a quantiles " + pe.getKey());
                    continue;
                }
                if (!d.has("iqrScale") || !d.has("medianShift")) {
                    errors.add(w + ": empiricalScaled needs iqrScale and medianShift");
                    continue;
                }
                JsonObject q = src.getAsJsonObject();
                try {
                    Dist.Quantiles base = (Dist.Quantiles) DistJson.quantiles(q, false);
                    double med = base.at(0.5), scale = d.get("iqrScale").getAsDouble(), shift = d.get("medianShift").getAsDouble();
                    JsonObject r = new JsonObject();
                    r.addProperty("dist", "quantiles");
                    if (q.has("int")) r.add("int", q.get("int"));
                    for (Map.Entry<String, JsonElement> k : q.entrySet()) {
                        if (!(k.getKey().equals("lo") || k.getKey().equals("hi") || k.getKey().matches("p\\d{1,2}"))) continue;
                        r.addProperty(k.getKey(), (k.getValue().getAsDouble() - med) * scale + med + shift);
                    }
                    r.add("derivedFrom", d);
                    params.add(pe.getKey(), r);
                } catch (RuntimeException ex) {
                    errors.add(w + ": " + ex.getMessage());
                }
            }
        }
    }

    /** JSON 里的用途写小驼峰（webSelf）或全大写（ESCAPE） */
    static Purpose purpose(String s, String where, List<String> errors) {
        String name = s.chars().anyMatch(Character::isLowerCase) ? s.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase() : s;
        try {
            return Purpose.valueOf(name);
        } catch (IllegalArgumentException e) {
            errors.add(where + ": unknown purpose '" + s + "'");
            return null;
        }
    }

    private static void candidate(String c, Set<String> skills, String where, List<String> errors, Map<String, List<String>> noFile) {
        int colon = c.indexOf(':');
        String skill = colon < 0 ? c : c.substring(0, colon);
        if (colon >= 0) purpose(c.substring(colon + 1), where, errors);
        if (!skills.contains(skill)) noFile.computeIfAbsent(skill, k -> new ArrayList<>()).add(where + " (" + c + ")");
    }

    /** distance 里 melee 的线写成 {"base": "kitReach", "add": 0.5}，mid 的线是格数；ESCAPE.nearHysteresis 是"近"的退出余量 */
    private static SituationLayer.Geometry geometry(JsonObject o, List<String> errors) {
        String f = "situations.json: ";
        hpMetrics(o, errors);
        Map<String, JsonObject> bands = new HashMap<>();
        if (o.has("distance")) for (JsonElement e : o.getAsJsonArray("distance")) bands.put(e.getAsJsonObject().get("id").getAsString(), e.getAsJsonObject());
        JsonObject melee = bands.get("melee"), mid = bands.get("mid");
        JsonObject escape = o.has("situations") ? o.getAsJsonObject("situations").getAsJsonObject("ESCAPE") : null;
        if (melee == null || mid == null) {
            errors.add(f + "distance: needs melee and mid");
            return null;
        }
        double[] v = {pad(melee, "enter", errors), pad(melee, "exit", errors), number(mid, "enter", errors), number(mid, "exit", errors),
                escape != null && escape.has("nearHysteresis") ? escape.get("nearHysteresis").getAsDouble() : Double.NaN};
        if (Double.isNaN(v[4])) errors.add(f + "situations.ESCAPE.nearHysteresis: missing");
        for (double x : v) if (Double.isNaN(x)) return null;
        if (v[0] > v[1] || v[2] > v[3]) errors.add(f + "distance: enter must not exceed exit");
        return new SituationLayer.Geometry(v[2], v[3], v[0], v[1], v[4]);
    }

    private static double pad(JsonObject band, String key, List<String> errors) {
        JsonElement e = band.get(key);
        if (e != null && e.isJsonObject()) {
            JsonObject x = e.getAsJsonObject();
            JsonElement base = x.get("base"), add = x.get("add");
            if (x.size() == 2 && base != null && base.isJsonPrimitive() && "kitReach".equals(base.getAsString())
                    && add != null && add.isJsonPrimitive() && add.getAsJsonPrimitive().isNumber()) return add.getAsDouble();
        }
        errors.add("situations.json: distance.melee." + key + ": must be {\"base\": \"kitReach\", \"add\": <number>}");
        return Double.NaN;
    }

    /** hp.*.metric 是 {"sum": [量名]}，量名只有 health / absorption（Situations 的 Java 谓词按这个算，这里只验写法） */
    private static void hpMetrics(JsonObject o, List<String> errors) {
        if (!o.has("hp")) return;
        for (var line : o.getAsJsonObject("hp").entrySet()) {
            JsonElement m = line.getValue().getAsJsonObject().get("metric");
            boolean ok = m != null && m.isJsonObject() && m.getAsJsonObject().size() == 1 && m.getAsJsonObject().has("sum") && m.getAsJsonObject().get("sum").isJsonArray();
            if (ok) for (JsonElement t : m.getAsJsonObject().getAsJsonArray("sum"))
                ok &= t.isJsonPrimitive() && Set.of("health", "absorption").contains(t.getAsString());
            if (!ok) errors.add("situations.json: hp." + line.getKey() + ".metric: must be {\"sum\": [\"health\" | \"absorption\", ...]}");
        }
    }

    private static double number(JsonObject band, String key, List<String> errors) {
        JsonElement e = band.get(key);
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return e.getAsDouble();
        errors.add("situations.json: distance." + band.get("id").getAsString() + "." + key + ": must be a number");
        return Double.NaN;
    }

    private static void situations(JsonObject o, Set<String> skills, Map<String, Set<String>> candidates, List<String> errors, Map<String, List<String>> noFile) {
        String f = "situations.json";
        if (!o.has("schema") || o.get("schema").getAsInt() != 1) errors.add(f + ": schema must be 1");
        if (!o.has("situations")) {
            errors.add(f + ": missing situations");
            return;
        }
        JsonObject sits = o.getAsJsonObject("situations");
        for (Situation s : Situation.values()) if (!sits.has(s.name())) errors.add(f + ": situations: missing " + s.name());
        for (Map.Entry<String, JsonElement> e : sits.entrySet()) {
            String where = f + ": situations." + e.getKey();
            try {
                Situation.valueOf(e.getKey());
            } catch (IllegalArgumentException ex) {
                errors.add(where + ": unknown situation");
                continue;
            }
            JsonObject s = e.getValue().getAsJsonObject();
            Set<String> cs = new HashSet<>();
            if (s.has("candidates")) {
                for (JsonElement c : s.getAsJsonArray("candidates")) {
                    cs.add(c.getAsString());
                    candidate(c.getAsString(), skills, where + ".candidates", errors, noFile);
                }
            } else errors.add(where + ": missing candidates");
            candidates.put(e.getKey().toLowerCase(), cs);
        }
        for (Map.Entry<String, JsonElement> e : sits.entrySet()) {
            JsonObject s = e.getValue().getAsJsonObject();
            if (!s.has("fallback")) continue;
            for (JsonElement fb : s.getAsJsonArray("fallback")) {
                String v = fb.getAsString();
                if (!sits.has(v) && !candidates.getOrDefault(e.getKey().toLowerCase(), Set.of()).contains(v)) {
                    errors.add(f + ": situations." + e.getKey() + ".fallback: '" + v + "' is neither a situation nor a candidate");
                }
            }
        }
        if (o.has("reflexes")) for (JsonElement r : o.getAsJsonArray("reflexes")) candidate(r.getAsString(), skills, f + ": reflexes", errors, noFile);
        if (!o.has("phaseGraphs")) return;
        for (Map.Entry<String, JsonElement> g : o.getAsJsonObject("phaseGraphs").entrySet()) {
            JsonObject phases = g.getValue().getAsJsonObject().getAsJsonObject("phases");
            for (Map.Entry<String, JsonElement> ph : phases.entrySet()) {
                String where = f + ": phaseGraphs." + g.getKey() + ".phases." + ph.getKey();
                JsonObject p = ph.getValue().getAsJsonObject();
                Set<String> cs = candidates.computeIfAbsent("phase." + ph.getKey(), k -> new HashSet<>());
                for (JsonElement c : p.getAsJsonArray("candidates")) {
                    cs.add(c.getAsString());
                    candidate(c.getAsString(), skills, where + ".candidates", errors, noFile);
                }
                List<JsonElement> links = new ArrayList<>();
                if (p.has("next")) links.add(p.get("next"));
                if (p.has("back")) p.getAsJsonArray("back").forEach(links::add);
                for (JsonElement l : links) if (!phases.has(l.getAsString())) errors.add(where + ": unknown phase '" + l.getAsString() + "'");
            }
        }
    }

    /**
     * 阵营 / 兵种层的合并方式与键（param_layers §1.2，AC-PARAM-1①②）：habits 里每个叶子在 defaults.json 有定义（数值习惯整条 set，
     * 不能引入新键）；熟练度只用 tier.&lt;键&gt;.add（整数，键在 tierKeys 里）与 tierAll（整数）；偏好表只用 mul，不能写 add / set
     */
    private static void lower(JsonObject o, String where, JsonObject defaultHabits, Set<String> tierKeys, List<String> errors) {
        if (o.has("habits")) definedIn(o.getAsJsonObject("habits"), defaultHabits, where + ".habits", errors);
        if (o.has("tierAll") && !integer(o.get("tierAll"))) errors.add(where + ".tierAll: must be an integer (add)");
        if (o.has("tier")) {
            if (!o.get("tier").isJsonObject()) errors.add(where + ".tier: must be an object of {key: {add: n}}");
            else for (Map.Entry<String, JsonElement> t : o.getAsJsonObject("tier").entrySet()) {
                String tw = where + ".tier." + t.getKey();
                if (!tierKeys.contains(t.getKey())) errors.add(tw + ": not a tier key in defaults.json tierKeys");
                JsonElement v = t.getValue();
                if (!v.isJsonObject() || v.getAsJsonObject().size() != 1 || !v.getAsJsonObject().has("add") || !integer(v.getAsJsonObject().get("add")))
                    errors.add(tw + ": proficiency only takes {\"add\": integer}");
            }
        }
        if (o.has("prefs")) for (Map.Entry<String, JsonElement> t : o.getAsJsonObject("prefs").entrySet()) {
            if (!t.getValue().isJsonObject()) continue;
            for (String op : new String[]{"add", "set"})
                if (t.getValue().getAsJsonObject().has(op)) errors.add(where + ".prefs." + t.getKey() + "." + op + ": preferences only take mul");
        }
    }

    private static boolean integer(JsonElement e) {
        return e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() && e.getAsDouble() == Math.rint(e.getAsDouble());
    }

    /** 叶子 = 非对象，或带 value / perUnit / dist 的对象（整条替换） */
    static boolean leaf(JsonElement e) {
        return !e.isJsonObject() || e.getAsJsonObject().has("value") || e.getAsJsonObject().has(DistJson.PER_UNIT) || e.getAsJsonObject().has("dist");
    }

    /** 打法覆盖的是抽签后的习惯路径 → 默认值节点，分布参数和证据说明不是习惯。 */
    public Map<String, JsonElement> defaultHabits() {
        Map<String, JsonElement> keys = new HashMap<>();
        collectHabits(defaultsBlock("habits"), "", keys);
        return Map.copyOf(keys);
    }

    private static void collectHabits(JsonObject node, String prefix, Map<String, JsonElement> keys) {
        for (var e : node.entrySet()) {
            String name = e.getKey();
            if (name.startsWith("_") || name.equals("status") || name.equals("evidence") || name.endsWith("Status")) continue;
            String path = prefix + name;
            var value = e.getValue();
            if (name.equals("draw") && value instanceof JsonObject draw) {
                // GaitDraw 等写回同级；MaceDraw 的键本身就是完整路径。
                for (var item : draw.entrySet()) if (DistJson.isDist(item.getValue())) keys.put(prefix + item.getKey(), item.getValue());
                if (draw.get("habits") instanceof JsonObject habits) habits.entrySet().forEach(h -> keys.put(h.getKey(), h.getValue()));
            } else if (value instanceof JsonArray array) {
                for (int i = 0; i < array.size(); i++) if (array.get(i).isJsonPrimitive()) keys.put(path + "." + i, array.get(i));
            } else if (!leaf(value)) collectHabits(value.getAsJsonObject(), path + ".", keys);
            else if (!value.isJsonNull()) keys.put(path, value);
        }
    }

    private static void definedIn(JsonObject lower, JsonObject upper, String where, List<String> errors) {
        for (Map.Entry<String, JsonElement> e : lower.entrySet()) {
            if (e.getKey().equals("status") || e.getKey().equals("evidence")) continue;
            JsonElement up = upper.get(e.getKey());
            String w = where + "." + e.getKey();
            if (up == null) errors.add(w + ": not defined in defaults.json");
            else if (!leaf(e.getValue()) && !leaf(up)) definedIn(e.getValue().getAsJsonObject(), up.getAsJsonObject(), w, errors);
            else if (!leaf(e.getValue())) errors.add(w + ": defaults.json has a single value here, a lower layer cannot split it");
        }
    }

    /** 一层（全局 / 阵营 / 兵种）的 habits 与 prefs 校验 */
    private static void layer(JsonObject p, String where, Map<String, Set<String>> candidates, List<String> errors) {
        if (p.has("prefs")) prefs(p.getAsJsonObject("prefs"), candidates, where + ".prefs", errors);
        JsonElement si = p.has("habits") && p.getAsJsonObject("habits").has("heal") ? p.getAsJsonObject("habits").getAsJsonObject("heal").get("shieldInterleave") : null;
        if (si != null && si.isJsonObject()) si = si.getAsJsonObject().get("value");
        if (si != null && !(si.isJsonPrimitive() && si.getAsJsonPrimitive().isBoolean() && !si.getAsBoolean())) {
            errors.add(where + ".habits.heal.shieldInterleave: not implemented (SKILLS §4.7), must be false");
        }
        boolean critRatio = p.has("habits") && p.getAsJsonObject("habits").has("critRatio");
        if (critRatio && p.has("prefs") && p.getAsJsonObject("prefs").has("engage")) {
            errors.add(where + ": habits.critRatio and prefs.engage both set (critRatio is prefs.engage critTiming : sprintHit)");
        }
    }

    private static void prefs(JsonObject prefs, Map<String, Set<String>> candidates, String where, List<String> errors) {
        for (Map.Entry<String, JsonElement> e : prefs.entrySet()) {
            if (e.getKey().equals("phase")) {
                for (Map.Entry<String, JsonElement> slot : e.getValue().getAsJsonObject().entrySet()) {
                    Set<String> cs = candidates.get("phase." + slot.getKey());
                    if (cs == null) errors.add(where + ".phase." + slot.getKey() + ": unknown phase slot");
                    else table(slot.getValue().getAsJsonObject(), cs, where + ".phase." + slot.getKey(), errors);
                }
                continue;
            }
            Set<String> cs = candidates.get(e.getKey());
            if (cs == null) errors.add(where + "." + e.getKey() + ": unknown situation");
            else table(e.getValue().getAsJsonObject(), cs, where + "." + e.getKey(), errors);
        }
    }

    private static void table(JsonObject t, Set<String> cs, String where, List<String> errors) {
        if (t.has("w")) keys(t.getAsJsonObject("w"), cs, where + ".w", errors);
        for (String by : new String[]{"byWeapon"}) {
            if (!t.has(by)) continue;
            for (Map.Entry<String, JsonElement> e : t.getAsJsonObject(by).entrySet()) {
                keys(e.getValue().getAsJsonObject(), cs, where + "." + by + "." + e.getKey(), errors);
            }
        }
        if (t.has("when")) {
            int i = 0;
            for (JsonElement c : t.getAsJsonArray("when")) {
                String w = where + ".when[" + i++ + "]";
                JsonObject o = c.getAsJsonObject();
                if (!o.has("if") || !o.has("w")) {
                    errors.add(w + ": needs if and w");
                    continue;
                }
                for (String k : o.getAsJsonObject("if").keySet()) if (!BUCKETS.contains(k)) errors.add(w + ".if." + k + ": not a bucket variable " + BUCKETS);
                keys(o.getAsJsonObject("w"), cs, w + ".w", errors);
                if (o.has("share")) {
                    JsonObject s = o.getAsJsonObject("share");
                    if (!s.has("habit") || !s.has("a") || !s.has("b")) errors.add(w + ".share: needs habit, a and b");
                    else for (String k : new String[]{"a", "b"})
                        if (!o.getAsJsonObject("w").has(s.get(k).getAsString())) errors.add(w + ".share." + k + ": '" + s.get(k).getAsString() + "' is not in this row's w");
                }
            }
        }
        if (t.has("groups")) {
            for (Map.Entry<String, JsonElement> g : t.getAsJsonObject("groups").entrySet()) {
                for (JsonElement m : g.getValue().getAsJsonArray()) {
                    if (!cs.contains(m.getAsString())) errors.add(where + ".groups." + g.getKey() + ": '" + m.getAsString() + "' is not a candidate");
                }
            }
        }
        if (t.has("mul")) keys(t.getAsJsonObject("mul"), cs, where + ".mul", errors);
        if (t.has("renorm") && !Set.of("flat", "nested").contains(t.get("renorm").getAsString())) errors.add(where + ".renorm: flat or nested");
    }

    private static void keys(JsonObject w, Set<String> cs, String where, List<String> errors) {
        for (Map.Entry<String, JsonElement> e : w.entrySet()) {
            if (!cs.contains(e.getKey())) errors.add(where + "." + e.getKey() + ": not a candidate of this situation");
            JsonElement v = e.getValue().isJsonObject() ? e.getValue().getAsJsonObject().get("value") : e.getValue();
            if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() || v.getAsDouble() < 0) {
                errors.add(where + "." + e.getKey() + ": weight must be a number ≥ 0");
            }
        }
    }

    // ---------------- 来源 ----------------

    public static Source directory(Path root) {
        return new Source() {
            @Override
            public Reader open(String path) throws IOException {
                return Files.newBufferedReader(root.resolve(path), StandardCharsets.UTF_8);
            }

            @Override
            public List<String> list(String dir) throws IOException {
                Path d = root.resolve(dir);
                if (!Files.isDirectory(d)) return List.of();
                try (Stream<Path> s = Files.list(d)) {
                    return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json")).sorted().toList();
                }
            }
        };
    }

    /** 覆盖来源（/playerecho reload，AC-NAME-7）：dir 里有的文件读 dir，没有的读 base；list 取两边并集 */
    public static Source overlay(Path dir, Source base) {
        return new OverlaySource(dir, base);
    }

    private record OverlaySource(Path dir, Source base) implements Source {
        boolean overrides(String path) {
            return Files.isRegularFile(dir.resolve(path));
        }

        @Override
        public Reader open(String path) throws IOException {
            return overrides(path) ? Files.newBufferedReader(dir.resolve(path), StandardCharsets.UTF_8) : base.open(path);
        }

        @Override
        public List<String> list(String d) throws IOException {
            TreeSet<String> names = new TreeSet<>(base.list(d));
            names.addAll(directory(dir).list(d));
            return List.copyOf(names);
        }
    }

    /** 类路径上的 /fakesoldiers/（开发环境是目录，打包后在模组 jar 里）；以 defaults.json 定位（param_layers §5，审计 #13） */
    public static Source classpath() throws IOException {
        URL url = ContentRegistry.class.getResource("/fakesoldiers/" + DEFAULTS);
        if (url == null) throw new IOException("/fakesoldiers/" + DEFAULTS + " not on classpath");
        try {
            URI uri = url.toURI();
            Path anchor;
            if (uri.getScheme().equals("jar")) {
                try {
                    anchor = FileSystems.getFileSystem(uri).provider().getPath(uri);
                } catch (FileSystemNotFoundException e) {
                    anchor = FileSystems.newFileSystem(uri, Map.of()).provider().getPath(uri);
                }
            } else anchor = Path.of(uri);
            return directory(anchor.getParent());
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
    }
}
