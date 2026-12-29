package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.kits.PresetDefs;
import io.github.noncontextual.playerecho.kits.Ref;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.unit.UnitOrders.Order;
import io.github.noncontextual.playerecho.unit.UnitOrders.State;
import io.github.noncontextual.playerecho.unit.UnitOrders.Route;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一个编队（leader_commands §2）：第 1–27 队与未编队的池（squad_templates §3：兵种池从 28 开始，各人物另有固定槽位）。状态 = 姿态 + 常驻指令（及其目的地 / 路线）+ 临时指令（攻击，及回退指令），
 * 每次变化换一份不可变的 State、序号升一；兵按 §4.5 的听到延迟把 State 复制成自己的视图。巡逻的路点进度与攻击的丢失计时是编队自己的运行状态
 */
public final class Squad {
    public static final int BOSS_SQUAD = 27;
    /** 第 1–27 队；SPECIAL 沿用旧的编号 0（存档里旧的未编队），兵种池接在第 27 队后面：编号 = POOL_BASE + 兵种 Bot 在 squad_slots.json pools.&lt;军队&gt; 里的下标 */
    public static final int NUMBERED = StrikeSettings.FILL_SCOPE_MAX, SPECIAL = 0, POOL_BASE = 28, POOL_SOLDIER = 28, POOL_GENERAL = 29, POOL_COMMANDER = 30, POOL_WRAITH = 31;

    /**
     * 未编队的一个池：编号、收哪个兵种（null = 单个人物）、命令里的写法（第一个是回执与 token 用的）、显示名、编队箱子里的堆叠数（leader_commands §2.3）。
     * 池只在这张表里登记：加池加一行，编号接着排（不能重用，存档按编号存）
     */
    public record Pool(int no, String family, List<String> aliases, String name, int stack) {}

    /** 一支军队的兵种池收哪几个兵种 Bot 家族（XXX，如 troop:null_soldier），下标 = 池号 − POOL_BASE；至多 MAX_POOLS 个 */
    public static final int MAX_POOLS = 8;

    /**
     * 存档里的人物 / 外援单人队编号（fakesoldiers/squad_slots.json）：编号 → 「person:人物 id」或「aux:账号」，只许追加、不重排、不回收。
     * 77 起（DATA_BASE）的外援号由 kits/index.json 的 auxiliarySquad 给出
     */
    private static final int PERSON_BASE = 36;
    public static final int AUXILIARIES = 48;
    private static final int AUXILIARY_BASE = AUXILIARIES + 1;
    private static final String SLOT_PERSON = "person:", SLOT_AUX = "aux:";
    private static final java.util.SortedMap<Integer, String> SLOT_TABLE = readNumbers();
    private static final int DATA_BASE = 77;
    public static final int COUNT = 164;
    private static final String[] DATA_ACCOUNTS = dataAccounts();
    static {
        for (var e : SLOT_TABLE.entrySet())
            if (e.getKey() >= COUNT || e.getKey() < PERSON_BASE || e.getKey() == AUXILIARIES || e.getKey() < AUXILIARIES && !e.getValue().startsWith(SLOT_PERSON))
                throw new IllegalStateException("Overlapping squad slots: " + e);
        if (POOL_BASE + MAX_POOLS > PERSON_BASE) throw new IllegalStateException("Overlapping squad slots");
        for (int i = 0; i < DATA_ACCOUNTS.length; i++)
            if (DATA_ACCOUNTS[i] != null && accountSlot(DATA_ACCOUNTS[i]) != DATA_BASE + i) throw new IllegalStateException("Duplicate auxiliary account: " + DATA_ACCOUNTS[i]);
    }

    private static String[] dataAccounts() {
        var slots = Kits.auxiliarySquads();
        String[] accounts = new String[COUNT - DATA_BASE];
        slots.forEach((family, no) -> {
            int i = no - DATA_BASE;
            if (!family.startsWith(KitIds.PERSON) || SLOT_TABLE.containsKey(no) || i < 0 || i >= accounts.length || accounts[i] != null)
                throw new IllegalStateException("Invalid auxiliary squad " + no + " for " + family);
            accounts[i] = KitIcons.personName(family);
        });
        return accounts;
    }

    private static com.google.gson.JsonObject slotsFile() {
        try (var in = Squad.class.getResourceAsStream("/fakesoldiers/squad_slots.json")) {
            if (in == null) throw new IllegalStateException("Missing squad_slots.json");
            return com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Cannot read squad_slots.json", ex);
        }
    }

    private static java.util.SortedMap<Integer, String> readNumbers() {
        var out = new java.util.TreeMap<Integer, String>();
        for (var e : slotsFile().getAsJsonObject("slots").entrySet()) out.put(Integer.parseInt(e.getKey()), e.getValue().getAsString());
        return java.util.Collections.unmodifiableSortedMap(out);
    }

    private static final java.util.Map<String, List<String>> FAMILIES = readFamilies();

    private static java.util.Map<String, List<String>> readFamilies() {
        var out = new java.util.LinkedHashMap<String, List<String>>();
        for (var e : slotsFile().getAsJsonObject("pools").entrySet()) {
            List<String> families = e.getValue().getAsJsonArray().asList().stream().map(com.google.gson.JsonElement::getAsString).toList();
            if (families.size() > MAX_POOLS) throw new IllegalStateException("Too many pools for " + e.getKey());
            out.put(e.getKey(), families);
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    /** 军队的兵种池家族表；表里没有的军队 id（自建、个人军、测试）用 NULL 的 */
    public static List<String> families(String faction) {
        var own = FAMILIES.get(io.github.noncontextual.playerecho.brain.data.ContentRegistry.configurationKey(faction));
        return own != null ? own : FAMILIES.get(LeaderArmy.ROOT_KEYED);
    }

    /** Bot 引用的家族（preset:troop:null_soldier.spoke → troop:null_soldier）；自建 Bot 原样 */
    public static String family(String botRef) {
        return KitIds.botFamily(botRef);
    }

    /** 兵种 Bot 的未编队池：家族在哪支军队的池表里就用那一格（先查 faction 自己的）；都不在为 SPECIAL */
    public static int troopPool(String faction, String botRef) {
        String family = family(botRef);
        int i = families(faction).indexOf(family);
        if (i >= 0) return POOL_BASE + i;
        for (var table : FAMILIES.values()) if ((i = table.indexOf(family)) >= 0) return POOL_BASE + i;
        return SPECIAL;
    }

    /** 家族的显示名：内置 Bot 里第一位这个家族的名字；没有为家族键 */
    public static String familyLabel(String family) {
        for (var e : PresetCatalog.bots().entrySet()) if (family.equals(family(e.getKey()))) return e.getValue().name();
        return family;
    }

    /** 家族的代表 Bot（内置里第一位这个家族的）；没有为 null */
    public static String familyBot(String family) {
        for (var e : PresetCatalog.bots().entrySet()) if (family.equals(family(e.getKey()))) return e.getKey();
        return null;
    }

    /** 编号表里 prefix 那一类、名字为 name（不分大小写）的号；没有为 -1 */
    private static int slot(String prefix, String name) {
        for (var e : SLOT_TABLE.entrySet())
            if (e.getValue().startsWith(prefix) && e.getValue().substring(prefix.length()).equalsIgnoreCase(name)) return e.getKey();
        return -1;
    }

    /** 编号 n 在编号表里是 prefix 那一类时的名字；否则 null */
    private static String slotName(int n, String prefix) {
        String v = SLOT_TABLE.get(n);
        return v != null && v.startsWith(prefix) ? v.substring(prefix.length()) : null;
    }

    public static int personPool(String id) {
        int n = id == null ? -1 : slot(SLOT_PERSON, PresetDefs.accountKey(id));
        return n < 0 ? SPECIAL : n;
    }

    public static SquadPersons.Person poolPerson(int n) {
        String id = slotName(n, SLOT_PERSON);
        return id == null ? null : SquadPersons.byId(id);
    }

    /** 兵种以外、没有账号的 Bot（自建 Bot、领袖）回的池：rc.4 按指挥官兵种归池，编号不变 */
    public static final int OTHER_POOL = POOL_COMMANDER;

    static int homePool(String name, String faction, String bot) {
        var seat = StagedBots.placement(name);
        if (seat != null && seat.account() != null) return accountPool(seat);
        if (bot == null) return SPECIAL;
        int pool = seat != null && seat.troop() ? troopPool(faction, bot) : SPECIAL;
        return pool == SPECIAL ? OTHER_POOL : pool;
    }

    public static int accountPool(io.github.noncontextual.playerecho.unit.Placement seat) {
        if (!seat.auxiliary()) return personPool(seat.account());
        var account = Auxiliaries.byBot(seat.account().substring(io.github.noncontextual.playerecho.unit.UnitSpec.AUXILIARY_PREFIX.length()));
        return account == null ? -1 : auxiliaryPool(account.name());
    }

    /** 这个账号的外援单人队；不是外援账号、或账号已退役（它的人物 kit 都在名单上了，Auxiliaries.retired）为 -1 */
    public static int auxiliaryPool(String name) {
        int n = accountSlot(name);
        return n >= 0 && auxiliaryAccount(n) != null ? n : -1;
    }

    public static int accountSlot(String name) {
        if (name == null) return -1;
        name = PresetDefs.accountName(name);
        int fixed = slot(SLOT_AUX, PresetDefs.accountKey(name));
        if (fixed >= 0) return fixed;
        for (int i = 0; i < DATA_ACCOUNTS.length; i++)
            if (name.equalsIgnoreCase(DATA_ACCOUNTS[i])) return DATA_BASE + i;
        return -1;
    }

    public static boolean isAuxiliaryPool(int n) {
        return auxiliaryAccount(n) != null;
    }

    /** 外援队 n 的账号；n 不是外援槽或是退役的槽为 null */
    public static String auxiliaryAccount(int n) {
        String name = n >= DATA_BASE && n < COUNT ? DATA_ACCOUNTS[n - DATA_BASE] : slotName(n, SLOT_AUX);
        return name == null || Auxiliaries.retired(name) ? null : PresetDefs.accountName(name);
    }

    private static final java.util.Map<String, List<Pool>> POOL_TABLES = new java.util.HashMap<>();

    /**
     * 一个阵营的全部池，按显示顺序（panel_layout_pass §2：roster 顺序的兵种池 → 本阵营的人物队）；
     * 存档与命令按编号 / 写法，不按这里的下标。池表由阵营的 roster 生成（design/army_model.md S5.1）：写法 = 0 + 键的首字母（首字母在本阵营里
     * 不唯一、或撞上特殊池的 p 时用整个键）、0 + 显示名、0 + 键；显示名 = 未编队·兵种名；堆叠数 = 显示序号。
     * 别的阵营的写法不许和 NULL 池表里的任何写法相同（LAW 的 commander 写 0commander，不写 0c）：NULL 的写法在别的阵营里只表示「同编号的那个池」
     *（见 poolOf），两张表撞了写法就会指到两个池
     */
    public static synchronized List<Pool> pools(String faction) {
        faction = io.github.noncontextual.playerecho.brain.data.ContentRegistry.configurationKey(faction);
        List<Pool> table = POOL_TABLES.get(faction);
        if (table == null) {
            List<String> roster = families(faction);
            boolean own = roster != families(LeaderArmy.ROOT_KEYED);
            java.util.Set<String> taken = new java.util.HashSet<>();
            if (own) for (Pool p : pools(LeaderArmy.ROOT_KEYED)) taken.addAll(p.aliases());
            List<Pool> out = new ArrayList<>();
            String prefix = KitIds.TROOP + (own ? faction : LeaderArmy.ROOT_KEYED) + "_";
            for (int i = 0; i < roster.size(); i++) {
                String family = roster.get(i);
                String key = family.startsWith(prefix) ? family.substring(prefix.length()) : family.substring(family.indexOf(':') + 1);
                String initial = key.substring(0, 1);
                boolean unique = !initial.equals("p") && roster.stream().filter(o -> o.startsWith(prefix + initial)).count() == 1;
                List<String> aliases = new ArrayList<>();
                // NULL：首字母（唯一时；wraith 一族里第一位也给）、整个键；别的军队：首字母（能用的话）或整个键
                boolean shortAlias = unique || !own && i == roster.indexOf(prefix + io.github.noncontextual.playerecho.world.SettingKey.WRAITH.command);
                String[] candidates = own ? new String[]{unique ? "0" + initial : null, "0" + key}
                        : new String[]{shortAlias ? "0" + initial : "0" + key, key.equals(io.github.noncontextual.playerecho.world.SettingKey.WRAITH.command) ? "0" + key : null};
                for (String a : candidates) if (a != null && !aliases.contains(a) && !taken.contains(a)) aliases.add(a);
                if (aliases.isEmpty()) aliases.add(String.valueOf(POOL_BASE + i));
                out.add(new Pool(POOL_BASE + i, family, List.copyOf(aliases), "未编队：" + familyLabel(family), out.size() + 1));
            }
            List<String> personIds = new ArrayList<>();
            for (String s : SLOT_TABLE.values()) if (s.startsWith(SLOT_PERSON)) personIds.add(s.substring(SLOT_PERSON.length()));
            for (String id : personIds) {
                var person = SquadPersons.byId(faction, id);
                if (person != null) {
                    String name = person.name();
                    out.add(new Pool(personPool(id), null, List.of("0" + id), "未编队：" + name, 1));
                }
            }
            for (int n = AUXILIARY_BASE; n < COUNT; n++) {
                String name = auxiliaryAccount(n);
                if (name != null) out.add(new Pool(n, null, List.of("0aux:" + name.toLowerCase(java.util.Locale.ROOT)), "未编队：" + name, 1));
            }
            POOL_TABLES.put(faction, table = List.copyOf(out));
        }
        return table;
    }

    /** NULL 军的池表（手上没有军队的入口与测试用；有军队的地方用 pools(阵营)）。写法：0s、0g、0c、0w / 0wraith、0wraith_spear……；人物用 0 + id */
    public static final List<Pool> POOL_LIST = pools(LeaderArmy.ROOT_KEYED);

    /** 这个阵营实际有的编队：第 1–27 号，加它自己的兵种池与人物队（它没有的池号是永远没有成员的空编队，选编队、存范围时不带上） */
    public static boolean exists(String faction, int n) {
        return n >= 1 && n <= NUMBERED || poolInfo(faction, n) != null;
    }
    /** NULL 军的池编号，按显示顺序（@0 = 全部） */
    public static final int[] POOLS = poolNos(LeaderArmy.ROOT_KEYED);

    /** 这个阵营的池编号，按显示顺序 */
    public static int[] poolNos(String faction) {
        return pools(faction).stream().mapToInt(Pool::no).toArray();
    }

    /** 是未编队的一个池（不是第 1–27 队） */
    public static boolean isPool(int n) {
        return n == SPECIAL || n > NUMBERED;
    }

    /** 这个阵营池表里编号为 n 的一项；不是它的池为 null */
    public static Pool poolInfo(String faction, int n) {
        for (Pool p : pools(faction)) if (p.no() == n) return p;
        return null;
    }

    /** 池 no 收的兵种 Bot 是 Wraith（起名规则标着 wraith，NameRules.wraith）：这一池的兵用账号名，不走通用兵的名单 */
    public static boolean wraithPool(String faction, int no) {
        int index = no - POOL_BASE;
        var roster = families(faction);
        if (index < 0 || index >= roster.size()) return false;
        String bot = familyBot(roster.get(index));
        var def = bot == null ? null : PresetCatalog.bots().get(bot);
        return def != null && NameRules.wraith(Ref.id(def.namingRef()));
    }

    /**
     * 别的阵营除了自己池表里的写法，还认两种「只是编号」的写法：NULL 池表里同编号那个池的写法、以及池的编号本身（32 等）。
     * 手上没有军队的代码（Squad.token(n) 不带阵营的那些调用）按 NULL 的表写出来的写法，这样读回来还是同一个编号
     */
    public static int poolOf(String faction, String token) {
        if (token.regionMatches(true, 0, "0aux:", 0, 5)) return auxiliaryPool(token.substring(5));
        if (token.startsWith("0") && token.length() > 1) {
            int slot = personPool(token.substring(1));
            if (slot != SPECIAL && poolInfo(faction, slot) != null) return slot;
        }
        for (Pool p : pools(faction)) if (p.aliases().contains(token) || p.family() == null && p.aliases().getFirst().equalsIgnoreCase(token)) return p.no();
        if (families(faction) == families(LeaderArmy.ROOT_KEYED)) return -1;
        int n = poolOf(LeaderArmy.ROOT_KEYED, token);
        if (n < 0) try {
            n = Integer.parseInt(token);
        } catch (NumberFormatException ignored) {
            return -1;
        }
        return n >= POOL_BASE && poolInfo(faction, n) != null ? n : -1;
    }

    /**
     * 模板绑定（squad_templates §3）：所属玩家 + 编成快照。所属玩家改模板时同步改快照；换领袖后照旧按快照算
     */
    public record Binding(UUID owner, SquadTemplates.Template tpl) {
        JsonObject json() {
            JsonObject o = tpl.json();
            if (owner != null) o.addProperty("owner", owner.toString());
            return o;
        }

        /** 读存档；rev2 的内置绑定（{"builtin": …}）与坏数据返回 null（rev3 取消内置模板，§6.4） */
        static Binding of(JsonElement e, String key) {
            if (e == null || !e.isJsonObject()) return null;
            JsonObject o = e.getAsJsonObject();
            try {
                if (o.has("builtin")) return null;
                SquadTemplates.Template t = SquadTemplates.Template.of(o, key);
                return t == null ? null : new Binding(o.has("owner") ? UUID.fromString(o.get("owner").getAsString()) : null, t);
            } catch (RuntimeException ex) {
                ModLog.dataFailure(key + ".owner", ex);
                return null;
            }
        }
    }

    /** 人物阵亡记录最多几个（§5.5） */
    static final int FALLEN_MAX = 5;

    public static Order readOrder(JsonElement e) {
        if (e == null || !e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        if (!o.has("type") || !o.get("type").isJsonPrimitive()) return null;
        LeaderOrderSpec.Option spec = LeaderOrderSpec.get().order(o.get("type").getAsString());
        if (spec == null) return null;
        Route r = Route.of(o.get("route"));
        // 要路线的指令（巡逻）路线作废时整条指令作废，编队回默认指令
        if (spec.takesRoute() && r == null) return null;
        boolean leader = "leader".equals(spec.effect("anchor"));
        int sq = o.has("squad") && o.get("squad").isJsonPrimitive() ? o.get("squad").getAsInt() : 0;
        UUID pl = null;
        if (leader && o.get("player") instanceof com.google.gson.JsonPrimitive p && p.isString()) try {
            pl = UUID.fromString(p.getAsString());
        } catch (IllegalArgumentException bad) {
            ModLog.dataFailure("squads.order.player", bad);
            pl = null;
        }
        String pn = pl != null && o.get("playerName") instanceof com.google.gson.JsonPrimitive n && n.isString() ? n.getAsString() : null;
        return new Order(o.get("type").getAsString(), UnitOrders.Pt.of(o.get("dest"), "leaderOrders.squads.order.dest"), spec.takesRoute() ? r : null,
                o.has("anchor") && o.get("anchor").isJsonPrimitive() ? o.get("anchor").getAsLong() : 0,
                leader && pl == null && sq >= 1 && sq <= NUMBERED ? sq : 0, pl, pn,
                o.has("radius") && o.get("radius").isJsonPrimitive() ? Math.clamp(o.get("radius").getAsInt(), 0, OrderCommands.MAX_RADIUS) : 0);
    }

    public final int no;
    public String identity;
    public String name;
    public boolean totemRecall;
    /** 模板队自动补兵（AUTOFILL1226）；refillAt = 下次最早补的 tick，refillOwed = 补来的兵还没出门；都不落盘 */
    public boolean autofill;
    int refillAt;
    boolean refillOwed;
    public State state;
    public int seq;
    /** 模板绑定（null = 没有：有成员时是手动队）；人物阵亡记录（只显示，§5.5） */
    public Binding template;
    public final List<String> fallen = new ArrayList<>();

    // ---- 攻击运行状态（不落盘） ----
    /** 连续多少 tick 没有在场成员看见目标 */
    public int unseen;
    /** 最近一次有成员看见目标的 tick */
    public long sawTick = Long.MIN_VALUE / 2;

    // ---- 巡逻运行状态（不落盘：读档后从第 1 个路点起） ----
    public int wp, dir = 1, stuck;
    public boolean paused;
    long lastEngaged;

    /** 本次命令已通知过"到不了"（命令序号） */
    int unreachSeq = -1;

    // ---- 编队中心（跟随第 N 队的锚点，cohesion_style §2.1；不落盘） ----
    /** 本 tick 各维度的中心（只算在地面的成员）；各维度最近一次有效的中心 */
    public final java.util.Map<String, UnitOrders.Pt> centreNow = new java.util.HashMap<>(), lastCentre = new java.util.HashMap<>();
    public long centreTick = Long.MIN_VALUE;

    /** 所属军队的阵营 id：池的名字按这个阵营的池表写（label / spaced）；不带阵营建的 = NULL */
    final String faction;

    public Squad(int no) {
        this(no, LeaderArmy.ROOT_KEYED);
    }

    public Squad(int no, String faction) {
        this.no = no;
        this.faction = faction;
        reset();
    }

    /** 第一次建立 / 解散、合并后的默认：出兵默认的姿态与指令，无绑定 */
    public void reset() {
        identity = UUID.randomUUID().toString();
        name = null;
        totemRecall = false;
        autofill = false;
        refillAt = 0;
        refillOwed = false;
        LeaderOrderSpec spec = LeaderOrderSpec.get();
        state = new State(spec.defStance(), new Order(spec.defOrder(), null, null, 0), null);
        template = null;
        fallen.clear();
        unseen = 0;
        wp = 0;
        dir = 1;
        stuck = 0;
        paused = false;
    }

    /** 换状态并升序号（只在真的变了时调） */
    public void set(State s) {
        state = s;
        seq++;
    }

    /** 回执里的编队名：「第7队」；池为「未编队·士兵」等 */
    public String label() {
        return isPool(no) ? poolName(faction, no) : "第" + no + "队";
    }

    /** 动作栏与状态格的编队名：「第 7 队」；池同 label */
    public String spaced() {
        return isPool(no) ? poolName(faction, no) : "第 " + no + " 队";
    }

    public String displayName() {
        return name == null ? spaced() : spaced() + " · " + name;
    }

    public static String validName(String input) {
        String value = net.minecraft.util.StringUtil.filterText(input).strip();
        return value.isEmpty() || value.length() > net.minecraft.world.inventory.AnvilMenu.MAX_NAME_LENGTH ? null : value;
    }

    public static String token(String faction, int n) {
        Pool p = poolInfo(faction, n);
        return p != null ? p.aliases().get(0) : String.valueOf(n);
    }

    public static String poolName(int n) {
        var person = poolPerson(n);
        return poolName(person == null ? LeaderArmy.ROOT_KEYED : person.faction(), n);
    }

    public static String poolName(String faction, int n) {
        Pool p = poolInfo(faction, n);
        return p != null ? p.name() : "未编队";
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("identity", identity);
        if (name != null) o.addProperty("name", name);
        if (totemRecall) o.addProperty("totemRecall", true);
        if (autofill) o.addProperty("autofill", true);
        o.addProperty("stance", state.stance());
        // 攻击不落盘：读档时视为结束，存回退指令（§8）
        o.add("order", state.standing().json());
        o.addProperty("seq", seq);
        if (template != null) o.add("template", template.json());
        if (!fallen.isEmpty()) {
            JsonArray f = new JsonArray();
            for (String n : fallen) f.add(n);
            o.add("fallen", f);
        }
        return o;
    }

    public void read(JsonObject o) {
        reset();
        if (o.get("identity") instanceof com.google.gson.JsonPrimitive id && id.isString()) identity = id.getAsString();
        if (!isPool(no) && o.get("name") instanceof com.google.gson.JsonPrimitive label && label.isString()) name = validName(label.getAsString());
        totemRecall = o.get("totemRecall") instanceof com.google.gson.JsonPrimitive recall && recall.isBoolean() && recall.getAsBoolean();
        autofill = o.get("autofill") instanceof com.google.gson.JsonPrimitive auto && auto.isBoolean() && auto.getAsBoolean();
        LeaderOrderSpec.Option so = o.has("stance") ? LeaderOrderSpec.get().stance(o.get("stance").getAsString()) : null;
        String st = so != null ? so.id() : state.stance();
        Order od = readOrder(o.get("order"));
        state = new State(st, od == null ? state.order() : od, null);
        seq = o.has("seq") ? o.get("seq").getAsInt() : 0;
        if (o.has("template") && !isPool(no)) template = Binding.of(o.get("template"), "squads." + no + ".template");
        if (o.get("fallen") instanceof JsonArray f)
            for (JsonElement e : f) if (fallen.size() < FALLEN_MAX && e.isJsonPrimitive()) fallen.add(e.getAsString());
    }

    /** 这个编队此刻跟随的第 N 队（攻击中看回退指令）；跟随我、别的指令为 0 */
    public int following() {
        return state.standing().squad();
    }

    /**
     * 让第 from 队跟随第 to 队会不会成环（leader_commands §4.1）：沿 to 的跟随链往下走，走回 from（含 from == to 的自环）即成环。
     * follows[n] = 第 n 队跟随的编队号（0 = 不跟随编队）
     */
    public static boolean cycle(int[] follows, int from, int to) {
        int at = to;
        for (int i = 0; i <= follows.length && at > 0; i++) {
            if (at == from) return true;
            at = at < follows.length ? follows[at] : 0;
        }
        return false;
    }

    /** 合并的目标（§2.1）：所选里编号最小的第 1–27 队；只有池时为 −1（池不当目标） */
    public static int mergeTarget(java.util.Collection<Integer> nos) {
        int best = -1;
        for (int n : nos) if (!isPool(n) && (best < 0 || n < best)) best = n;
        return best;
    }

    /** 记一名阵亡的人物（最多 FALLEN_MAX 个，超出丢最早的） */
    public void fell(String name) {
        fallen.remove(name);
        fallen.add(name);
        while (fallen.size() > FALLEN_MAX) fallen.remove(0);
    }

    /** 命令序列保持编号优先；显示顺序由 list 单独定义，不改底层 selector 的既有格式。 */
    public static java.util.List<Integer> ordered(java.util.Set<Integer> nos) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (int i = 1; i <= Squad.NUMBERED; i++) if (nos.contains(i)) out.add(i);
        // 池按持久编号排序，兵种在前，人物在后。
        for (int p = Squad.POOL_BASE; p < Squad.COUNT; p++) if (nos.contains(p)) out.add(p);
        return out;
    }
}
