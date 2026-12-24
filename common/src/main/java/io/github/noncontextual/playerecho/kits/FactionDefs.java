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
 * 军队文件（/fakesoldiers/factions/&lt;id&gt;.json，protocols_1217 §3）：信物、能力菜单、领袖与他们的编制、投送参数。
 * 行为参数（habits / prefs / tier）在 layers/&lt;id&gt;.json，由 ContentRegistry 读。每个军队读一次；文件或字段缺了用调用方给的默认
 */
public final class FactionDefs {
    private static final String PERSONAL = "dev:";
    static final String PERSONAL_PRESET = "dev";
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

    /** 用 Dev 信物（全部能力、名册不限）的军队：个人军与它召进来的从属军（G2.4，同改前 Dev 召出的首领所在的军队） */
    static boolean devArmy(String faction) { return personalArmy(faction) || subordinateArmy(faction); }

    /**
     * 号角出兵的参数（阵营文件 deploy.horn，design/army_model.md §4.1、S5.2）。variant = 写在号角物品上的变体名，instrument = 原版号角音色；
     * spacing = 落点之间至少隔几格（1 = 一人一格相邻），rings = 一簇放不下时往外加几圈簇；
     * reveal = 到位后怎么整备：leftClick 等首领左键（NULL 想象号角）/ auto 到位后自己穿甲（LAW 沉思号角，作者 11-14 夜）；call = 没有待送批次时吹响召来人物；
     * dropHeight = 高空空降高度（>0 时在落点正上方安全高空投放，Cindercrest 呼唤号角）；slowFallTicks = 空降普通缓降时长（tick，有鞘翅者不给缓降）
     * invisibilityTicks = 号角入场单的隐身时长。
     */
    public record HornDef(String variant, String label, String instrument, int spacing, int rings, String reveal, boolean call,
                   int dropHeight, int slowFallTicks, int invisibilityTicks, EntryRide ride) {
        public HornDef(String variant, String label, String instrument, int spacing, int rings, String reveal, boolean call,
                       int dropHeight, int slowFallTicks, int invisibilityTicks) {
            this(variant, label, instrument, spacing, rings, reveal, call, dropHeight, slowFallTicks, invisibilityTicks, null);
        }

        public HornDef(String variant, String label, String instrument, int spacing, int rings, String reveal, boolean call) {
            this(variant, label, instrument, spacing, rings, reveal, call, 0, 0, DREAM_INVISIBILITY);
        }
        public boolean auto() { return "auto".equals(reveal); }
        public boolean airdrop() { return dropHeight > 0; }
    }

    /** 坐着载具入场的参数；没写 = 直接到落点 */
    public sealed interface EntryRide permits GhastRide, SilkRide, BurstRide {}

    /** deploy.horn.ghast：骑快乐恶魂入场。harness = 挽具物品；riders = 每只坐几人；distance / height = 起飞点离落点多远、多高；speed = 每 tick 几格 */
    public record GhastRide(String harness, int riders, double distance, double height, double speed) implements EntryRide {}

    /** deploy.horn.silk：吊着蛛丝入场。height = 从多高垂下（格，洞里够不到就从洞顶）；speed = 平均每 tick 几格 */
    public record SilkRide(double height, double speed) implements EntryRide {}

    /** deploy.horn.burst：首领附近爆兵入场。radius = 优先选点半径；perTick = 每 tick 涌出几名 */
    public enum BurstStyle { GROUND, RUN, RIPTIDE, MIST }
    public record BurstRide(int radius, int perTick, BurstStyle style, int distance) implements EntryRide {
        public BurstRide(int radius, int perTick) { this(radius, perTick, BurstStyle.GROUND, 0); }
        public boolean advance() { return distance > 0 && (style == BurstStyle.RUN || style == BurstStyle.RIPTIDE); }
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
        return deployMode(faction) == DeployMode.STEALTH
                && (token(faction).tokenOnlyKit() || JsonReq.boolOr(child(configuredDeployment(faction), "horn"), "panelDeploy", false));
    }

    private static HornDef readHorn(String faction) {
        JsonObject h = child(configuredDeployment(faction), "horn");
        if (h == null) return DREAM;
        JsonObject sites = child(h, "sites");
        return new HornDef(JsonReq.stringOr(h, "variant", DREAM.variant()), JsonReq.stringOr(h, "label", "号角"), JsonReq.stringOr(h, "instrument", DREAM.instrument()),
                Math.clamp(JsonReq.integerOr(sites, "spacing", DREAM.spacing()), 1, SITE_RADIUS),
                Math.clamp(JsonReq.integerOr(sites, "rings", DREAM.rings()), 1, 4), JsonReq.stringOr(h, "reveal", DREAM.reveal()), JsonReq.boolOr(h, "call", false),
                Math.clamp(JsonReq.integerOr(h, "dropHeight", 0), 0, 64), Math.clamp(JsonReq.integerOr(h, "slowFallTicks", 0), 0, 600),
                Math.clamp(JsonReq.integerOr(h, "invisibilityTicks", DREAM_INVISIBILITY), 0, 12000), readRide(h));
    }

    private static EntryRide readRide(JsonObject h) {
        JsonObject burst = child(h, "burst"), silk = child(h, "silk"), g = child(h, "ghast");
        if (burst != null) return new BurstRide(Math.clamp(JsonReq.integerOr(burst, "radius", 3), 0, 8), Math.clamp(JsonReq.integerOr(burst, "perTick", 10), 1, 16),
                BurstStyle.valueOf(JsonReq.stringOr(burst, "style", "ground").toUpperCase(java.util.Locale.ROOT)),
                Math.clamp(JsonReq.integerOr(burst, "distance", 0), 0, 64));
        if (silk != null) return new SilkRide(Math.clamp(JsonReq.numberOr(silk, "height", 14), 4, 48), Math.clamp(JsonReq.numberOr(silk, "speed", 0.35), 0.05, 1));
        return g == null ? null : new GhastRide(JsonReq.stringOr(g, "harness", "minecraft:black_harness"), Math.clamp(JsonReq.integerOr(g, "riders", 4), 1, 4),
                Math.clamp(JsonReq.numberOr(g, "distance", 0), 0, 96), Math.clamp(JsonReq.numberOr(g, "height", 0), 0, 64),
                Math.clamp(JsonReq.numberOr(g, "speed", 0.5), 0.1, 2));
    }

    /**
     * 军队文件 leaders 的一项（protocols_1217 §3、ontology §1.1）：可选的 Bot 领袖与他带的编制。id = 第一个别名的小写（= 内置召唤名）；
     * opens = 这位领袖发的信物开哪几项（项里 abilities 缺省 = 军队菜单全开）∪ 军队 events；devAbilities = 只在开发者开关打开时开的那几项。
     * troops / persons = 编制里的兵种 Bot 与人物 id（Bot 键第二段 troop / person，ontology §2）
     */
    public record Leader(String faction, String id, String label, String bot, List<String> squads, List<String> aliases,
                         List<String> opens, List<String> devAbilities, List<String> troops, List<String> persons, JsonObject entry,
                         List<String> leaderKits) {
        public boolean devGated(String ability) { return devAbilities.contains(ability); }

        /** 只随领袖变的那几项（Abilities.PER_LEADER）里开着的 */
        public List<String> features() { return opens.stream().filter(Abilities.PER_LEADER::contains).toList(); }

        public boolean hasPerson(String person) { return persons.contains(person); }

        public String missing(String what) { return label + "：没有 " + what; }

        public JsonObject entry() { return entry.deepCopy(); }
    }

    /** 这个阵营的军队文件；没有军队文件、或文件里没有 leaders 的军队 id（只有测试会建）按 NULL 的取 */
    static JsonObject content(String faction) {
        JsonObject own = ContentRegistry.get().configuredFaction(faction);
        return own == null || child(own, "token") == null && !own.has("leaders") ? ContentRegistry.get().configuredFaction("null") : own;
    }

    private static JsonObject armyFile(String faction) {
        JsonObject own = ContentRegistry.get().configuredFaction(faction);
        return own != null && own.has("leaders") ? own : ContentRegistry.get().configuredFaction("null");
    }

    /** 军队可选的领袖 id（文件顺序；第一个是缺省）；Dev 信物的军队不分领袖，为空 */
    public static synchronized List<String> leaderIds(String faction) {
        if (devArmy(faction)) return List.of();
        fresh();
        return leaders(ContentRegistry.configurationKey(faction)).stream().map(Leader::id).toList();
    }

    /** 军队 faction 的领袖 id；id 为 null 或没有这一项 = 军队文件里的第一位领袖（缺省由数据定，不写死名字） */
    public static synchronized Leader leader(String faction, String id) {
        faction = ContentRegistry.configurationKey(faction);
        fresh();
        if (devArmy(faction)) {
            var opens = new java.util.LinkedHashSet<String>(Abilities.PER_LEADER);
            opens.addAll(Abilities.factionAbilities(faction));
            return new Leader(faction, PERSONAL_PRESET, "Dev", null, List.of(), List.of(), List.copyOf(opens), List.of(), List.of(), List.of(), new JsonObject(), List.of());
        }
        List<Leader> all = leaders(faction);
        if (all.isEmpty()) throw new IllegalStateException("Missing leaders: " + faction);
        for (Leader l : all) if (l.id().equals(id)) return l;
        return all.getFirst();
    }

    private static List<Leader> leaders(String faction) {
        var cached = LEADERS.get(faction);
        if (cached == null) LEADERS.put(faction, cached = readLeaders(faction));
        return cached;
    }

    private static List<Leader> readLeaders(String faction) {
        JsonObject army = armyFile(faction);
        String owner = army == ContentRegistry.get().configuredFaction(faction) ? faction : "null";
        if (!owner.equals(faction)) return leaders(owner);
        List<String> menu = strings(army, "abilities"), events = strings(army, "events");
        // 数据包军队的 leaderKits 已过 PackArmies 校验，是 kit 引用（preset:<id> / <命名空间>:<路径>）；内置军队文件写内置 id
        boolean pack = ContentRegistry.packArmyIds().contains(faction);
        List<String> kits = strings(army, "leaderKits").stream().map(k -> pack ? KitPacks.kitId(k) : k).toList();
        List<Leader> out = new java.util.ArrayList<>();
        if (army.get("leaders") instanceof com.google.gson.JsonArray rows) for (JsonElement raw : rows) {
            JsonObject e = raw.getAsJsonObject();
            List<String> aliases = strings(e, "aliases");
            var opens = new java.util.LinkedHashSet<String>(e.has("abilities") ? strings(e, "abilities") : menu);
            if (deployMode(owner) == DeployMode.STEALTH) opens.remove(Abilities.NETHER_GATE);
            opens.addAll(events);
            List<String> squads = strings(e, "squads"), troops = new java.util.ArrayList<>(), persons = new java.util.ArrayList<>();
            for (String ref : squads) if (squadFile(ref) instanceof JsonObject sq && sq.get("positions") instanceof com.google.gson.JsonArray positions)
                for (JsonElement row : positions) {
                    String bot = JsonReq.stringOr(row.getAsJsonObject(), "bot", null);
                    if (bot == null) continue;
                    if (bot.startsWith(KitIds.PRESET + KitIds.TROOP) && !troops.contains(bot)) troops.add(bot);
                    String person = personSlot(bot);
                    if (person != null && !persons.contains(person)) persons.add(person);
                }
            for (String extra : e.has("troops") ? strings(e, "troops") : List.<String>of()) if (!troops.contains(extra)) troops.add(extra);
            String bot = JsonReq.stringOr(e, "bot", null);
            // 内置领袖改账号名时保留存档和召唤计划使用的旧 ID。
            String id = pack ? aliases.getFirst() : JsonReq.stringOr(e, "id", aliases.getFirst());
            out.add(new Leader(faction, id.toLowerCase(java.util.Locale.ROOT), aliases.getFirst(),
                    bot, squads, aliases, List.copyOf(opens), strings(e, "devAbilities"),
                    List.copyOf(troops), List.copyOf(persons), e, leaderKits(bot, kits)));
        }
        return List.copyOf(out);
    }

    /** preset:person:&lt;XXX&gt;.&lt;Y&gt; → 人物 id XXX（存档单人队编号 squad_slots.json 按它记）；不是人物 Bot 为 null */
    public static String person(String botRef) {
        if (botRef == null || !botRef.startsWith(KitIds.PRESET + KitIds.PERSON)) return null;
        String family = KitIds.family(botRef.substring(KitIds.PRESET.length()));
        return family.substring(KitIds.PERSON.length());
    }

    private static java.util.Set<String> slottedPersons;

    private static synchronized java.util.Set<String> slottedPersons() {
        if (slottedPersons != null) return slottedPersons;
        try (var in = FactionDefs.class.getResourceAsStream("/fakesoldiers/squad_slots.json")) {
            var slots = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("slots");
            var out = new java.util.HashSet<String>();
            for (var e : slots.entrySet()) if (e.getValue().getAsString().startsWith(KitIds.PERSON)) out.add(e.getValue().getAsString().substring(KitIds.PERSON.length()));
            return slottedPersons = java.util.Set.copyOf(out);
        } catch (Exception ex) {
            throw new IllegalStateException("squad_slots.json", ex);
        }
    }

    /** 人物 Bot 在存档里有单人队编号（squad_slots.json）时的人物 id：这名 Bot 占人物位；否则 null（当普通 Bot 算） */
    public static String personSlot(String botRef) {
        String id = person(botRef);
        return id != null && slottedPersons().contains(id) ? id : null;
    }

    /** 编制文件 preset:&lt;军队&gt;/&lt;名字&gt; → fakesoldiers/squads/&lt;军队&gt;/&lt;名字&gt;.json，数据包引用查已发布的数据包编制；读不出为 null（记 C20） */
    public static synchronized JsonObject squadFile(String ref) {
        if (ref != null && !ref.startsWith(KitIds.PRESET)) return ContentRegistry.packSquad(ref);
        if (ref == null) return null;
        String path = "/fakesoldiers/squads/" + ref.substring(KitIds.PRESET.length()) + ".json";
        if (SQUADS.containsKey(path)) return SQUADS.get(path);
        JsonObject out = null;
        try (var in = FactionDefs.class.getResourceAsStream(path)) {
            if (in == null) throw new java.io.FileNotFoundException(path);
            out = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception ex) {
            ModLog.dataFailure("squads " + ref, ex);
        }
        SQUADS.put(path, out);
        return out;
    }

    private static final Map<String, JsonObject> SQUADS = new HashMap<>();

    /** 人物 id → 他所在军队与 Bot：各军队文件里领袖编制中的人物行，军队按注册表顺序，同一人物取第一次出现 */
    public record PersonDef(String id, String name, String bot) {}

    public static List<PersonDef> persons(String faction) {
        List<PersonDef> out = new java.util.ArrayList<>();
        JsonObject army = ContentRegistry.get().configuredFaction(faction);
        if (army == null || !(army.get("leaders") instanceof com.google.gson.JsonArray rows)) return List.of();
        for (JsonElement raw : rows) for (String ref : strings(raw.getAsJsonObject(), "squads"))
            if (squadFile(ref) instanceof JsonObject sq && sq.get("positions") instanceof com.google.gson.JsonArray positions)
                for (JsonElement row : positions) {
                    String bot = JsonReq.stringOr(row.getAsJsonObject(), "bot", null);
                    String id = personSlot(bot);
                    if (id == null || out.stream().anyMatch(p -> p.id().equals(id))) continue;
                    // 读 presets.json 原文（PresetCatalog 载入 Bot 时经 KitFamilies 回到这里，不能反过来问它）；nick 缺省同 PresetCatalog.derived
                    if (!(PresetDefs.definitions().getAsJsonObject("bots").get(bot.substring(KitIds.PRESET.length())) instanceof JsonObject def)) continue;
                    String nick = def.has("naming") ? null : PresetDefs.accountName(id);
                    if (nick != null) out.add(new PersonDef(id, nick, bot));
                }
        return List.copyOf(out);
    }

    public static List<String> strings(JsonObject o, String key) {
        List<String> out = new java.util.ArrayList<>();
        if (o != null && o.get(key) instanceof com.google.gson.JsonArray a) for (JsonElement e : a) out.add(e.getAsString());
        return List.copyOf(out);
    }

    /**
     * 一位领袖的 kit（内部 id）：军队 leaderKits 里与领袖 Bot 同键的那一套（内置 preset:person:X 领 person:X，NULL 两位领袖各领各的）；
     * 对不上时是整份 leaderKits（数据包领袖 Bot 与 kit 各自命名，如 Bot harbor:captain、kit preset:troop:null_general.spoke）
     */
    static List<String> leaderKits(String bot, List<String> armyKits) {
        String own = bot == null ? null : KitPacks.kitId(bot);
        return own != null && armyKits.contains(own) ? List.of(own) : List.copyOf(armyKits);
    }

    /** 这套首领 kit 是哪支军队哪位领袖的（领袖 Bot 的 kit；军队只在 ContentRegistry 已加载的里面找，同命令树与面板的枚举）；不是首领 kit 为 null */
    public static Leader leaderKitOwner(String kit) {
        var armies = new java.util.ArrayList<>(ContentRegistry.get().factionIds());
        armies.addAll(ContentRegistry.packArmyIds());
        for (String faction : armies) {
            // 数据包军队只认领数据包 kit：它的 leaderKits 可以引用内置 kit，但不能改内置 kit 的归属（同审计 #21：数据包不遮内置）
            boolean pack = ContentRegistry.packArmyIds().contains(faction);
            if (pack && (kit == null || !kit.startsWith(KitPacks.PACK))) continue;
            for (String id : leaderIds(faction)) if (leader(faction, id).leaderKits().contains(kit)) return leader(faction, id);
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

    private static final Map<String, List<Leader>> LEADERS = new HashMap<>();

    private FactionDefs() {}

    private static io.github.noncontextual.playerecho.brain.data.ContentRegistry loadedFrom;
    private static int loadedPacks = -1;

    /** 注册表换了（/playerecho reload）或数据包军队重新发布（/reload）就丢掉按旧文件派生的各表（AG1128 R6 S-T3） */
    private static synchronized void fresh() {
        var r = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get();
        if (r == loadedFrom && ContentRegistry.packVersion() == loadedPacks) return;
        loadedFrom = r;
        loadedPacks = ContentRegistry.packVersion();
        LEADERS.clear();
        SQUADS.clear();
        HORNS.clear();
        TOKENS.clear();
    }

    public static JsonObject child(JsonObject o, String key) {
        return o != null && o.get(key) instanceof JsonObject c ? c : null;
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
        // 数据包军队没写 token 不借 NULL 的信物（protocols_1214 §7.1）
        if (t == null) return "null".equals(faction) || ContentRegistry.packArmyIds().contains(faction) ? NO_TOKEN : token("null");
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
        return JsonReq.stringOr(ContentRegistry.get().configuredFaction(faction), "name", null);
    }

    /** 显示名：配了 name 用 name，否则用 id 本身 */
    public static String name(String faction) {
        String label = label(faction);
        return label == null ? faction : label;
    }
}
