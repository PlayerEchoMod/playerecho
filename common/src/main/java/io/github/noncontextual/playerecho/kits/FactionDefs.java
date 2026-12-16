package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import com.google.gson.JsonElement;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 阵营文件里「这类军队长什么样」的那一部分（design/army_relations.md §2.1、§2.6）：兵种的名字、用哪个大脑、哪个时期才出、信物触发后留不留；
 * 人物的同类规则；信物的名字。行为参数（habits / prefs / tier）仍由 ContentRegistry 读同一份文件。
 * 读 classpath 上的 /fakesoldiers/factions/&lt;id&gt;.json，每个阵营读一次；文件或字段缺了用调用方给的默认，不抛异常（枚举初始化时就会用到）
 */
public final class FactionDefs {
    private static final String PERSONAL = "dev:";
    static final String PERSONAL_ERA = "dev";
    private static final String CUSTOM_ARMY = "custom:";

    public static String personalArmy(java.util.UUID owner) { return PERSONAL + owner; }

    public static boolean personalArmy(String faction) { return faction != null && faction.startsWith(PERSONAL); }

    public static boolean personalOwner(String faction, java.util.UUID owner) { return personalArmy(owner).equals(faction); }

    public static String customArmy(java.util.UUID id) { return CUSTOM_ARMY + id; }

    public static boolean customArmy(String faction) { return faction != null && faction.startsWith(CUSTOM_ARMY); }

    static final String SUBORDINATE = "sub:";

    /** generation_1206 G2.4 */
    public static String subordinateArmy(java.util.UUID commander, String squad) { return SUBORDINATE + commander + "/" + squad; }

    public static boolean subordinateArmy(String faction) { return faction != null && faction.startsWith(SUBORDINATE); }

    private static final String SOLO = ContentRegistry.SOLO;

    /** BOT1213：独立 Bot 自己的一支军队（只在本次开服，不落盘），id = bot:&lt;小写名字&gt; */
    public static String soloArmyId(String botName) { return SOLO + botName.toLowerCase(java.util.Locale.ROOT); }

    public static boolean soloArmy(String faction) { return faction != null && faction.startsWith(SOLO); }

    /** 用 Dev 时期（全部能力、名册不限）的军队：个人军与它召进来的从属军（G2.4，同改前 Dev 召出的首领所在的军队） */
    static boolean devEra(String faction) { return personalArmy(faction) || subordinateArmy(faction); }

    /**
     * 兵种在阵营文件 ranks.&lt;key&gt; 里的身份字段（design/army_model.md §4.1、S5.1；行为参数 tier / prefs / habits 仍由 ContentRegistry 读同一行）。
     * naming = 起名规则的 id（fakesoldiers/name_rules.json，NameRules：alnum / underscored / letters / pool / smp）；
     * vanguard = 出兵和补兵时排在前面；pathBlock = 座位的搭路默认方块（BlockPreference 的 id，design/block_preference.md §3）。
     * 座位不带打法字段（player_layer_1213 §5 第 1 条：打法全在 Bot 层；SEAT_STYLE_FIELDS 读到记 C20 并忽略）
     */
    public record RankDef(String label, boolean survivesToken, String naming, boolean vanguard, String pathBlock) {
        public RankDef(String label, boolean survivesToken) {
            this(label, survivesToken, "alnum", false, null);
        }
    }

    /** 这个阵营能生成的兵种键，按阵营文件 roster 的顺序（下标 = 未编队池的序号、编成计数的下标）；文件没有 roster 为空表 */
    public static List<String> roster(String faction) {
        return strings(ContentRegistry.get().configuredFaction(faction), "roster");
    }

    /** 人物在阵营文件 persons.&lt;id&gt; 里的规格：固定名、习惯与熟练度解析到哪个兵种、领哪套 kit、人数满时的说法 */
    public record PersonDef(String id, String name, String capLabel) {}

    public static String troopIcon(String faction, String rank) {
        var ranks = child(content(faction), "ranks");
        var row = ranks == null ? null : child(ranks, rank);
        return row == null ? null : JsonReq.stringOr(row, "iconStack", null);
    }

    /** 这个阵营文件里登记了规格的人物，文件顺序；没有 name 的行不算 */
    public static List<PersonDef> persons(String faction) {
        List<PersonDef> out = new java.util.ArrayList<>();
        JsonObject persons = child(ContentRegistry.get().configuredFaction(faction), "persons");
        if (persons != null) for (String id : persons.keySet()) {
            JsonObject p = child(persons, id);
            String name = JsonReq.stringOr(p, "name", null);
            if (name == null) continue;
            out.add(new PersonDef(id, name, JsonReq.stringOr(p, "capLabel", "人物与重锤手上限")));
        }
        return List.copyOf(out);
    }

    /**
     * 号角出兵的参数（阵营文件 deploy.horn，design/army_model.md §4.1、S5.2）。variant = 写在号角物品上的变体名，instrument = 原版号角音色；
     * spacing = 落点之间至少隔几格（1 = 一人一格相邻），rings = 一簇放不下时往外加几圈簇；
     * reveal = 到位后怎么整备：leftClick 等首领左键（NULL 想象号角）/ auto 到位后自己穿甲（LAW 沉思号角，作者 11-14 夜）；call = 没有待送批次时吹响召来人物；
     * dropHeight = 高空空降高度（>0 时在落点正上方安全高空投放，Cindercrest 呼唤号角）；slowFallTicks = 空降普通缓降时长（tick，有鞘翅者不给缓降）
     * invisibilityTicks = 号角入场单的隐身时长。
     */
    public record HornDef(String variant, String label, String instrument, int spacing, int rings, String reveal, boolean call,
                   int dropHeight, int slowFallTicks, int invisibilityTicks) {
        public HornDef(String variant, String label, String instrument, int spacing, int rings, String reveal, boolean call) {
            this(variant, label, instrument, spacing, rings, reveal, call, 0, 0, DREAM_INVISIBILITY);
        }
        public boolean auto() { return "auto".equals(reveal); }
        public boolean airdrop() { return dropHeight > 0; }
    }

    /** NULL 想象号角：改前写死的那一组值（一人一格、2 圈簇、等左键、召来 _________） */
    public static final int SITE_RADIUS = 12;
    public static final int DREAM_INVISIBILITY = 9600;
    public static final HornDef DREAM = new HornDef("dream", "想象号角", "minecraft:dream_goat_horn", 1, 2, "leftClick", true, 0, 0, DREAM_INVISIBILITY);
    private static final Map<String, HornDef> HORNS = new HashMap<>();

    /** 这个阵营的号角；文件没写 deploy.horn（NULL、没有阵营文件的军队 id）= 想象号角 */
    public static synchronized HornDef horn(String faction) {
        faction = ContentRegistry.configurationKey(faction);
        fresh();
        HornDef cached = HORNS.get(faction);
        if (cached == null) HORNS.put(faction, cached = readHorn(faction));
        return cached;
    }

    public static JsonObject configuredDeployment(String faction) {
        return child(ContentRegistry.get().configuredFaction(faction), "deploy");
    }

    public enum DeployMode { PORTAL, STEALTH }

    /** 入场单子的路径：HORN 的落点、投送参数读本阵营号角（deploy.horn；没写 = NULL 想象号角 DREAM） */
    public enum EntryPath { GATE, PEARL, HORN, INSTANT }

    /** 领袖入场单子的一行（bosses/<领袖>.json entry，DEP1206 第 3 轮）；invisibilityTicks < 0 = 用号角的隐身时长 */
    public record EntrySheet(EntryPath path, int invisibilityTicks) {
        public int invisibility(String faction) { return invisibilityTicks >= 0 ? invisibilityTicks : path == EntryPath.HORN ? horn(faction).invisibilityTicks() : 0; }

        public static EntrySheet of(EntryPath path) { return new EntrySheet(path, -1); }
    }

    public static DeployMode deployMode(String faction) {
        String mode = JsonReq.stringOr(ContentRegistry.get().configuredFaction(faction), "deployMode", "portal");
        return "stealth".equals(mode) ? DeployMode.STEALTH : DeployMode.PORTAL;
    }

    public static boolean deployFromTokenPanel(String faction) {
        return deployMode(faction) == DeployMode.STEALTH && token(faction).tokenOnlyKit();
    }

    private static HornDef readHorn(String faction) {
        JsonObject h = child(configuredDeployment(faction), "horn");
        if (h == null) return DREAM;
        JsonObject sites = child(h, "sites");
        return new HornDef(JsonReq.stringOr(h, "variant", DREAM.variant()), JsonReq.stringOr(h, "label", "号角"), JsonReq.stringOr(h, "instrument", DREAM.instrument()),
                Math.clamp(JsonReq.integerOr(sites, "spacing", DREAM.spacing()), 1, SITE_RADIUS),
                Math.clamp(JsonReq.integerOr(sites, "rings", DREAM.rings()), 1, 4), JsonReq.stringOr(h, "reveal", DREAM.reveal()), JsonReq.boolOr(h, "call", false),
                Math.clamp(JsonReq.integerOr(h, "dropHeight", 0), 0, 64), Math.clamp(JsonReq.integerOr(h, "slowFallTicks", 0), 0, 600),
                Math.clamp(JsonReq.integerOr(h, "invisibilityTicks", DREAM_INVISIBILITY), 0, 12000));
    }

    /** 作者 11-14「时期做成阵营文件里的数据」：能力名只在这一处登记；UI 与执行入口共用。 */
    public enum Feature {
        PEARL_ORBITAL("pearlOrbital", "珍珠投送"), MOB_ORBITAL("mobOrbital", "生物轨道炮"),
        TNT_MINECART("tntMinecart", "TNT 矿车轰炸"), NETHER_GATE("netherGate", "地狱门"), HORN("horn", "号角");
        public final String key, label;
        Feature(String key, String label) { this.key = key; this.label = label; }
        /** 这个时期没有这项能力时给领袖看的一行；有为 null */
        public String refusal(Era era) {
            if (this == HORN) return hornRefusal(era.faction());
            return era.has(this) ? null : era.missing(label);
        }
    }

    public record Era(String faction, String id, String label, List<String> leaderKits, Map<String, String> roster,
               List<String> personKits, List<String> persons, List<String> features) {
        public boolean hasRank(String rank) { return defaultBot(rank) != null; }

        public boolean hasPerson(String person) { return persons.contains(person); }
        public boolean has(Feature feature) { return features.contains(feature.key); }

        public boolean devGated(String ability) {
            var eras = child(ContentRegistry.get().configuredFaction(faction), "eras");
            return strings(child(eras, id), "devAbilities").contains(ability);
        }

        public String defaultBot(String rank) {
            JsonObject e = child(child(content(faction), "eras"), id);
            JsonObject defs = e == null ? null : child(e, "defaults");
            return defs == null || !defs.has(rank) ? null : defs.get(rank).getAsString();
        }
        public String missing(String what) { return "时期 " + label + "：没有 " + what; }
        List<String> kitIds() { return List.copyOf(roster.values()); }
    }

    /** 这个阵营的内容从哪份文件取：自己的文件里有 eras 就用自己的，没有（没有阵营文件的军队 id，只有测试会建）按 NULL 的取，同 era */
    static JsonObject content(String faction) {
        JsonObject own = ContentRegistry.get().configuredFaction(faction);
        return child(own, "eras") == null ? ContentRegistry.get().configuredFaction("null") : own;
    }

    /**
     * 不分时期的阵营能力（阵营文件的 abilities，design/army_model.md §4.1「能力分两层」）：witherCannon / totemRecall / spokeNight / deathSound。
     * 时期管的五项在 Feature 里。面板按这两层决定一格出不出现：阵营没有的不出现，阵营别的时期有、这个时期没有的灰掉写原因
     */
    public static boolean ability(String faction, String key) {
        if (devEra(faction)) return ContentRegistry.get().factionIds().stream().anyMatch(id -> ability(id, key));
        return strings(content(faction), "abilities").contains(key);
    }

    public static String hornRefusal(String faction) {
        return declares(faction, Feature.HORN) ? null : "这支军队没有号角";
    }

    /** 这个阵营有没有哪个时期带这项能力（一个都没有 = 这个阵营没有它，面板上不出现） */
    public static boolean declares(String faction, Feature feature) {
        if (devEra(faction)) return true;
        if (feature == Feature.NETHER_GATE && deployMode(faction) == DeployMode.STEALTH) return false;
        JsonObject eras = child(content(faction), "eras");
        if (eras != null) for (String id : eras.keySet()) if (strings(child(eras, id), "features").contains(feature.key)) return true;
        return false;
    }

    /** 阵营可选的时期键（文件顺序，同 {@link #era} 的取法：没有自己的 eras 按 NULL 的取）；Dev 时期的军队不分时期，为空 */
    public static List<String> eraIds(String faction) {
        if (devEra(faction)) return List.of();
        JsonObject eras = child(content(faction), "eras");
        return eras == null ? List.of() : List.copyOf(eras.keySet());
    }

    /** 这个阵营有几个时期（只有一个的，面板标题不写时期） */
    public static int eraCount(String faction) {
        if (devEra(faction)) return 1;
        JsonObject eras = child(content(faction), "eras");
        return eras == null ? 0 : eras.size();
    }

    /**
     * 阵营 faction 的时期 id。id 为 null 或文件里没有这个 id = 文件里的第一个时期（缺省时期由数据定，不写死名字）。
     * 没有阵营文件、或文件里没有 eras 的军队 id（只有测试会用到）按 NULL 的内容取
     */
    public static synchronized Era era(String faction, String id) {
        faction = ContentRegistry.configurationKey(faction);
        fresh();
        String key = faction + ":" + (id == null ? "" : id);
        Era cached = ERAS.get(key);
        if (cached == null) ERAS.put(key, cached = readEra(faction, id));
        return cached;
    }

    private static Era readEra(String faction, String id) {
        if (devEra(faction)) {
            return new Era(faction, PERSONAL_ERA, "Dev", List.of(), Map.of(), List.of(), List.of(),
                    java.util.Arrays.stream(Feature.values()).map(f -> f.key).toList());
        }
        JsonObject eras = child(ContentRegistry.get().configuredFaction(faction), "eras");
        if (eras == null || eras.size() == 0) {
            if ("null".equals(faction)) throw new IllegalStateException("Missing eras: " + faction);
            return era("null", id);
        }
        JsonObject e = id == null ? null : child(eras, id);
        if (e == null) { id = eras.keySet().iterator().next(); e = child(eras, id); }
        if (e == null) throw new IllegalStateException("Missing eras: " + faction);
        Map<String, String> roster = new java.util.LinkedHashMap<>();
        JsonObject source = child(e, "roster");
        if (source != null) for (var entry : source.entrySet())
            roster.put(entry.getKey(), entry.getValue().getAsString());
        List<String> personKits = new java.util.ArrayList<>(), persons = new java.util.ArrayList<>();
        for (String entry : strings(e, "persons")) {
            String key = entry;
            String person = rosterPerson(faction, key);
            if (person == null) throw new IllegalArgumentException("Unknown roster kit " + key);
            personKits.add(key);
            if (!persons.contains(person)) persons.add(person);
        }
        List<String> features = strings(e, "features");
        if (deployMode(faction) == DeployMode.STEALTH) features = features.stream().filter(key -> !Feature.NETHER_GATE.key.equals(key)).toList();
        return new Era(faction, id, JsonReq.stringOr(e, "label", id), strings(e, "leaderKits"),
                java.util.Collections.unmodifiableMap(roster), List.copyOf(personKits), List.copyOf(persons),
                features);
    }

    /**
     * 名单上一项 kit 键 → 人物 id：这个阵营文件 persons 里 kit 就是它的那一行，或固定名与键里的名字（person:&lt;名字&gt;[.&lt;时期&gt;]）相同的那一行；
     * 都不是为 null。只读阵营文件和键本身（不经 Kits，免得两边初始化互相等）
     */
    public static String rosterPerson(String faction, String key) {
        JsonObject persons = child(content(faction), "persons");
        if (persons == null || key == null) return null;
        String name = key.startsWith(KitIds.PERSON) ? key.substring(KitIds.PERSON.length()) : null;
        if (name != null && name.indexOf('.') >= 0) name = name.substring(0, name.indexOf('.'));
        for (String id : persons.keySet()) if (child(persons, id) != null && key.equals(JsonReq.stringOr(child(persons, id), "kit", null))) return id;
        if (name != null) for (String id : persons.keySet()) if (child(persons, id) != null && name.equalsIgnoreCase(JsonReq.stringOr(child(persons, id), "name", null))) return id;
        return null;
    }

    public static List<String> strings(JsonObject o, String key) {
        List<String> out = new java.util.ArrayList<>();
        if (o != null && o.get(key) instanceof com.google.gson.JsonArray a) for (JsonElement e : a) out.add(e.getAsString());
        return List.copyOf(out);
    }

    /** 这套首领 kit 属于哪个阵营的哪个时期（阵营只在 ContentRegistry 已加载的里面找，同命令树与面板的枚举）；不是首领 kit 为 null */
    public static Era leaderKitOwner(String kit) {
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()) {
            JsonObject eras = child(ContentRegistry.get().configuredFaction(faction), "eras");
            if (eras != null) for (String id : eras.keySet()) if (era(faction, id).leaderKits().contains(kit)) return era(faction, id);
        }
        return null;
    }

    public record BannerLayer(String pattern, String color) {}

    /**
     * 阵营文件 token 一节（design/army_model.md §4.1，作者 11-15「信物 = 模块」）：信物是什么物品、叫什么、长什么样、怎么开面板、
     * 被触发后军队坠不坠虚空。代码里不许按物品种类分支，只读这些字段。
     * strip = 整理时摘掉的附魔（以前发出去的信物带着、现在不该有的）；glint / rarity = 不靠真附魔的光效和名字颜色，null = 不管
     */
    public record TokenDef(String item, String name, String bannerBase, List<BannerLayer> banner,
                    Map<String, Integer> enchantments, List<String> strip, Boolean glint, String rarity, boolean unbreakable,
                    List<String> lore, String open, boolean voidOnPop, boolean voidOnHook, boolean tokenOnlyKit, String onLeaderDeath) {}

    private static final TokenDef NO_TOKEN = new TokenDef("minecraft:totem_of_undying", "Token", null, List.of(), Map.of(), List.of(),
            null, null, false, List.of(), "use", false, false, false, "drop");

    private static final Map<String, Era> ERAS = new HashMap<>();

    private FactionDefs() {}

    private static io.github.noncontextual.playerecho.brain.data.ContentRegistry loadedFrom;

    /** 注册表换了（/playerecho reload）就丢掉按旧文件派生的各表（AG1128 R6 S-T3） */
    private static synchronized void fresh() {
        var r = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        if (r == loadedFrom) return;
        loadedFrom = r;
        ERAS.clear();
        HORNS.clear();
        TOKENS.clear();
    }

    public static JsonObject child(JsonObject o, String key) {
        return o != null && o.get(key) instanceof JsonObject c ? c : null;
    }

    /** 兵种定义；文件里没有这个兵种或缺字段时用 fallback 的对应值 */
    public static RankDef rank(String faction, String key, RankDef fallback) {
        JsonObject ranks = child(ContentRegistry.get().configuredFaction(faction), "ranks");
        JsonObject r = child(ranks, key);
        if (r == null) return fallback;
        String profile = JsonReq.stringOr(r, "profile", key);
        if (!profile.equals(key)) fallback = rank(child(ranks, profile), fallback);
        return rank(r, fallback);
    }

    private static final List<String> SEAT_STYLE_FIELDS = List.of("brain", "maceGroup", "loadout");

    private static RankDef rank(JsonObject r, RankDef fallback) {
        if (r != null) for (String field : SEAT_STYLE_FIELDS) if (r.has(field))
            ModLog.dataFailure("factions ranks." + JsonReq.stringOr(r, "label", fallback.label()) + "." + field,
                    new IllegalArgumentException("ranks.<key>." + field + " is ignored; seats carry no play style, the hotbar follows the kit (player_layer_1213 §5)"));
        if (r != null && r.has("block")) ModLog.dataFailure("factions ranks." + JsonReq.stringOr(r, "label", fallback.label()) + ".block",
                new IllegalArgumentException("ranks.<key>.block is removed; the seat's default building block is pathBlock (player_layer_1213 §4)"));
        return new RankDef(JsonReq.stringOr(r, "label", fallback.label()),
                JsonReq.boolOr(r, "survivesToken", fallback.survivesToken()), JsonReq.stringOr(r, "naming", fallback.naming()), JsonReq.boolOr(r, "vanguard", fallback.vanguard()),
                JsonReq.stringOr(r, "pathBlock", fallback.pathBlock()));
    }

    private static final Map<String, TokenDef> TOKENS = new HashMap<>();

    /**
     * 这个阵营的信物定义，每个阵营读一次。没有阵营文件、或文件里没有 token 的军队 id（只有测试会用到）按 NULL 的取（同 era）；
     * 字段缺了用 NO_TOKEN 的对应值，不抛异常
     */
    public static synchronized TokenDef token(String faction) {
        faction = ContentRegistry.configurationKey(faction);
        fresh();
        TokenDef cached = TOKENS.get(faction);
        if (cached == null) TOKENS.put(faction, cached = readToken(faction));
        return cached;
    }

    private static TokenDef readToken(String faction) {
        JsonObject t = child(ContentRegistry.get().configuredFaction(faction), "token");
        if (t == null) return "null".equals(faction) ? NO_TOKEN : token("null");
        JsonObject item = child(t, "item");
        JsonObject banner = child(item, "banner");
        List<BannerLayer> layers = new java.util.ArrayList<>();
        if (banner != null && banner.get("patterns") instanceof com.google.gson.JsonArray a) for (JsonElement e : a)
            if (e instanceof JsonObject layer) layers.add(new BannerLayer(JsonReq.stringOr(layer, "pattern", ""), JsonReq.stringOr(layer, "color", "white")));
        Map<String, Integer> enchantments = new java.util.LinkedHashMap<>();
        JsonObject ench = child(item, "enchantments");
        if (ench != null) for (var e : ench.entrySet()) enchantments.put(e.getKey(), e.getValue().getAsInt());
        Boolean glint = item != null && item.get("glint") instanceof com.google.gson.JsonPrimitive g && g.isBoolean() ? g.getAsBoolean() : null;
        return new TokenDef(JsonReq.stringOr(item, "id", NO_TOKEN.item()), JsonReq.stringOr(item, "name", NO_TOKEN.name()),
                JsonReq.stringOr(banner, "base", null), List.copyOf(layers), java.util.Collections.unmodifiableMap(enchantments),
                item == null ? List.of() : strings(item, "strip"), glint, JsonReq.stringOr(item, "rarity", null), JsonReq.boolOr(item, "unbreakable", false),
                item == null ? List.of() : strings(item, "lore"), JsonReq.stringOr(t, "open", NO_TOKEN.open()), JsonReq.boolOr(t, "voidOnPop", false),
                JsonReq.boolOr(t, "voidOnHook", false), JsonReq.boolOr(t, "tokenOnlyKit", false), JsonReq.stringOr(t, "onLeaderDeath", "drop"));
    }

    /** 给人看的阵营名（面板标题、信物说明、拒绝提示）；文件没写为 null */
    public static String label(String faction) {
        return JsonReq.stringOr(ContentRegistry.get().configuredFaction(faction), "label", null);
    }

    /** 显示名：配了 label 用 label，否则用 id 本身 */
    public static String name(String faction) {
        String label = label(faction);
        return label == null ? faction : label;
    }

    /**
     * 信物被触发（全军坠虚空）后这名兵留不留：人物看 persons.&lt;person&gt;.survivesToken，通用兵看 ranks.&lt;rank&gt;.survivesToken。
     * 按兵所属军队的阵营文件查；文件里没有 ranks 的军队 id（只有测试会用到）按 NULL 的内容取（同 era）
     */
    public static boolean survivesToken(String faction, String rank, String person) {
        JsonObject f = ContentRegistry.get().configuredFaction(faction);
        if (child(f, "ranks") == null) f = ContentRegistry.get().configuredFaction("null");
        if (person != null) return JsonReq.boolOr(child(child(f, "persons"), person), "survivesToken", false);
        return rank(f == ContentRegistry.get().configuredFaction("null") ? "null" : faction, rank,
                new RankDef(rank, false)).survivesToken();
    }
}
