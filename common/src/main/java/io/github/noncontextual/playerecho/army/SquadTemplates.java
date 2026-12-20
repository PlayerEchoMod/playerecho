package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.unit.UnitCap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 编队模板（design/squad_templates.md §2.1、§3、§5.1）：模板 = 名字 + 兵种计数 + 人物位，按"玩家 × 阵营"存进 playerecho.json 的
 * leaderTemplates.&lt;UUID&gt;.&lt;阵营&gt;。补不上模板队的兵进自己种类的未编队池（§3，rev3 取消内置模板）。
 * 这里只放纯逻辑（存取、校验、编成快照 Roster 上的落队与缺额），在场单位的读取与生成在 SquadOps
 */
public final class SquadTemplates {
    public static final String KEY = "leaderTemplates";
    public static final int MAX_PER = 9, MAX_NAME = 16, MAX_COUNT = UnitCap.MAX;
    /** 按兵种池下标定长的表的长度（Roster.have、缺额、补兵回执）：一个军队至多这么多兵种池，下标 = 池号 − Squad.POOL_BASE */
    static final int RANKS = Squad.MAX_POOLS;

    /**
     * 补兵与建队的生成顺序（§4 ③）里兵种池家族的先后：先头家族（军队各领袖编制里 Positions.vanguard 的那一行）在前，其余按池表倒序
     *（NULL：指挥官 → Wraith 矿车 → Wraith 矛锤 → Wraith → 将军 → 士兵）
     */
    public static List<String> spawnOrder(String faction) {
        var families = Squad.families(faction);
        var out = new ArrayList<String>();
        for (String id : FactionDefs.leaderIds(faction))
            for (String ref : FactionDefs.leader(faction, id).squads())
                if (FactionDefs.squadFile(ref) instanceof JsonObject file && file.get("positions") instanceof com.google.gson.JsonArray raw) {
                    var rows = Position.read(raw, false);
                    for (var row : rows) if (Positions.vanguard(rows, row) && families.contains(Squad.family(row.bot())) && !out.contains(Squad.family(row.bot())))
                        out.add(Squad.family(row.bot()));
                }
        for (int i = families.size() - 1; i >= 0; i--) if (!out.contains(families.get(i))) out.add(families.get(i));
        return List.copyOf(out);
    }

    public record Template(String name, List<Position> positions) {
        public Template { positions = List.copyOf(positions); }

        /** 主行里这个兵种家族的人数（传 Bot 引用也按它的家族数） */
        public int count(String family) {
            String f = Squad.family(family);
            return positions.stream().filter(p -> !p.leads() && p.aux() == null && f.equals(Squad.family(p.bot()))).mapToInt(Position::field).sum();
        }

        public int total() { return positions.stream().mapToInt(Position::count).sum(); }

        public Template update(Position row) {
            var rows = new ArrayList<>(positions);
            Position.set(rows, row);
            rows.removeIf(p -> p.count() == 0);
            return new Template(name, rows);
        }

        public List<String> accounts() {
            return positions.stream().filter(p -> p.field() > 0 && p.aux() != null).map(Position::aux).toList();
        }

        public Position account(String id) {
            return positions.stream().filter(p -> id.equals(p.aux()) && p.field() > 0).findFirst().orElse(null);
        }

        Template named(String n) { return new Template(n, positions); }

        /** 按这个阵营的兵种名与生成顺序写 */
        public String summary(String faction) {
            List<String> l = new ArrayList<>();
            for (String f : spawnOrder(faction)) if (count(f) > 0) l.add(Squad.familyLabel(f) + " " + count(f));
            for (var row : positions) if (row.field() > 0 && row.aux() != null) l.add(personName(row.aux()) + (row.field() == 1 ? "" : " × " + row.field()));
            return l.isEmpty() ? "空" : String.join("、", l);
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("name", name);
            o.add("positions", Position.json(positions));
            return o;
        }

        static Template of(JsonElement e, String key) {
            if (e == null || e.isJsonNull()) return null;
            if (!e.isJsonObject()) {
                ModLog.dataFailure(key, new IllegalArgumentException("expected template object"));
                return null;
            }
            JsonObject o = e.getAsJsonObject();
            try {
                Template t = new Template(o.get("name").getAsString(), Position.read(o.getAsJsonArray("positions"), true));
                String error = check(t, null);
                if (error == null) return t;
                ModLog.dataFailure(key, new IllegalArgumentException(error));
                return null;
            } catch (RuntimeException ex) {
                ModLog.dataFailure(key, ex);
                return null;
            }
        }
    }

    public static String personName(String id) {
        SquadPersons.Person p = SquadPersons.byId(id);
        return p == null ? id : p.name();
    }

    // ---------------- 存取 ----------------

    private static final Map<UUID, Map<String, List<Template>>> STORE = new LinkedHashMap<>();

    private SquadTemplates() {}

    /** 这名玩家在这个阵营的自建模板（可改的那份） */
    public static List<Template> of(UUID owner, String faction) {
        return STORE.computeIfAbsent(owner, k -> new LinkedHashMap<>()).computeIfAbsent(faction, k -> new ArrayList<>());
    }

    public static Template find(UUID owner, String faction, String name) {
        for (Template t : of(owner, faction)) if (t.name().equals(name)) return t;
        return null;
    }

    /** 校验一份编成（§2.1）；faction 非空时人物还要属于这个阵营。返回错误文字，合法为 null */
    public static String check(Template t, String faction) {
        if (t.name() == null || t.name().isBlank() || t.name().length() > MAX_NAME || t.name().chars().anyMatch(Character::isWhitespace))
            return "模板名要 1–" + MAX_NAME + " 个字符、不含空格";
        if (t.total() > MAX_COUNT) return "模板合计至多 " + MAX_COUNT + " 名";
        var ids = new HashSet<String>();
        for (var row : t.positions()) {
            if (row.count() < 1 || !ids.add(row.id())) return "位置重复或数量无效：" + row.id();
        }
        if (t.total() < 1) return "模板合计至少 1 名";
        return null;
    }

    /** 新建或覆盖（§8 template set）；返回错误文字或 null */
    public static String put(UUID owner, String faction, Template t) {
        String err = check(owner, faction, t);
        if (err != null) return err;
        List<Template> l = of(owner, faction);
        for (int i = 0; i < l.size(); i++)
            if (l.get(i).name().equals(t.name())) {
                l.set(i, t);
                return null;
            }
        if (l.size() >= MAX_PER) return "每个阵营最多 " + MAX_PER + " 个模板";
        l.add(t);
        return null;
    }

    private static String check(UUID owner, String faction, Template t) {
        String err = check(t, faction);
        if (err != null) return err;
        return Positions.check(Positions.effective(owner, t.name(), 0, t.positions()), owner, new HashSet<>());
    }

    public static String rename(UUID owner, String faction, String from, String to) {
        Template t = find(owner, faction, from);
        if (t == null) return "没有模板 " + from;
        if (find(owner, faction, to) != null) return "已有模板 " + to;
        String err = check(owner, faction, t.named(to));
        if (err != null) return err;
        List<Template> l = of(owner, faction);
        l.set(l.indexOf(t), t.named(to));
        return null;
    }

    public static boolean remove(UUID owner, String faction, String name) {
        return of(owner, faction).removeIf(t -> t.name().equals(name));
    }

    /** 下一个空着的「模板 N」名字（面板「新建」） */
    public static String freshName(UUID owner, String faction) {
        for (int n = 1; ; n++) if (find(owner, faction, "模板" + n) == null) return "模板" + n;
    }

    static int references(UUID owner, String bot) {
        var templates = new HashSet<Template>();
        STORE.getOrDefault(owner, Map.of()).values().forEach(templates::addAll);
        for (var army : LeaderArmy.all()) for (var squad : army.squads)
            if (squad.template != null && owner.equals(squad.template.owner())) templates.add(squad.template.tpl());
        return (int) templates.stream().filter(t -> t.positions().stream().anyMatch(p -> bot.equals(p.value().bot()))).count();
    }

    static boolean loaded(UUID owner) { return STORE.containsKey(owner); }

    public static void clear() {
        STORE.clear();
    }

    public static void load(JsonObject root) {
        STORE.clear();
        if (!(root.get(KEY) instanceof JsonObject all)) return;
        for (Map.Entry<String, JsonElement> pe : all.entrySet()) {
            UUID owner;
            try {
                owner = UUID.fromString(pe.getKey());
            } catch (IllegalArgumentException ex) {
                ModLog.dataFailure(KEY, ex);
                continue;
            }
            if (!(pe.getValue() instanceof JsonObject byFaction)) continue;
            for (Map.Entry<String, JsonElement> fe : byFaction.entrySet()) {
                if (!(fe.getValue() instanceof JsonArray arr)) continue;
                List<Template> l = of(owner, fe.getKey());
                for (JsonElement e : arr) {
                    Template t = Template.of(e, KEY + "." + fe.getKey());
                    if (t != null && l.size() < MAX_PER && find(owner, fe.getKey(), t.name()) == null) l.add(t);
                }
            }
        }
    }

    public static void store(JsonObject root) {
        JsonObject all = new JsonObject();
        for (Map.Entry<UUID, Map<String, List<Template>>> pe : STORE.entrySet()) {
            JsonObject byFaction = new JsonObject();
            for (Map.Entry<String, List<Template>> fe : pe.getValue().entrySet()) {
                if (fe.getValue().isEmpty()) continue;
                JsonArray a = new JsonArray();
                for (Template t : fe.getValue()) a.add(t.json());
                byFaction.add(fe.getKey(), a);
            }
            if (!byFaction.isEmpty()) all.add(pe.getKey().toString(), byFaction);
        }
        root.add(KEY, all);
    }

    // ---------------- 落队与缺额（纯逻辑，§5.1、§5.3） ----------------

    /**
     * 一支军队此刻的编成快照：每队按兵种的已有数（在场成员，含待命冻结的，加上已预定进这一队、还没上线的），人物在哪一队（成员或已预定；
     * 不在场的没有键），哪些人物只是预定、还没上线
     */
    public static final class Roster {
        public final Map<String, NullArmy.SummonMember> seats = new LinkedHashMap<>();
        final String faction;
        public final int[][] have = new int[Squad.COUNT][RANKS];
        /** 这支军队的兵种池家族（池表顺序）与生成顺序：缺额、落队、说明都按它遍历；不带军队建的快照 = NULL 的 */
        public final List<String> families, spawnOrder;
        public final Map<String, Integer> person = new HashMap<>();
        public final Set<String> pendingPerson = new HashSet<>();
        /** 在场人物里还是独立重锤手的（不收编队命令，§9.1 ④ 的提示只给它们）；走 NULL 兵路径的人物不在这里 */
        public final Set<String> standalone = new HashSet<>();

        public Roster() {
            this(LeaderArmy.ROOT_KEYED);
        }

        public Roster(String faction) {
            this.faction = faction;
            families = Squad.families(faction);
            spawnOrder = spawnOrder(faction);
        }

        /** 家族在池表里的下标；不在为 −1 */
        public int index(String family) {
            return families.indexOf(family);
        }

        public void add(int squad, String bot, String life, Placement placement) {
            int i = placement.troop() ? index(Squad.family(bot)) : -1;
            if (i >= 0) have[squad][i]++;
            if (placement.account() != null) person.put(placement.account(), squad);
            seats.put(life, new NullArmy.SummonMember(life, placement, false, squad));
        }

        public List<Position> rows(Squad squad) { return effective(squad); }

        public boolean matches(Squad squad, Position row, Placement seat) {
            return seat.matches(row, row.bot(), squad.template.owner(), false);
        }

        public int pool(Placement seat) {
            if (seat.account() != null) return Squad.accountPool(seat);
            return seat.troop() ? Squad.troopPool(faction, seat.bot()) : Squad.SPECIAL;
        }

        public int members(int squad) {
            return (int) seats.values().stream().filter(m -> m.squad() == squad).count();
        }
    }

    /** 编队绑定的模板按覆盖后的主行（预备不进编队模板）；领袖行不算 */
    public static List<Position> effective(Squad sq) {
        if (sq.template == null) return List.of();
        var template = sq.template.tpl();
        return Positions.effective(sq.template.owner(), template.name(), sq.no - 1, template.positions()).stream()
                .filter(row -> row.field() > 0 && !row.leads()).map(row -> row.count() == row.field() ? row : row.count(row.field()).field(row.field())).toList();
    }

    record Coverage(Template template, List<Reinforcement.Step> gaps) {
        int filled() { return template.total() - gaps.size(); }
        String ratio() { return filled() + "/" + template.total(); }
    }

    static Coverage coverage(Squad sq, Roster r) {
        var rows = r.rows(sq);
        var used = new HashSet<String>();
        var gaps = new ArrayList<Reinforcement.Step>();
        for (var row : rows)
            gaps.addAll(Reinforcement.vacancies(sq.no, row, row.bot(), sq.template.owner(), -1, r.seats, List.of(), used));
        return new Coverage(new Template(sq.template == null ? "" : sq.template.tpl().name(), rows), gaps);
    }

    public static List<Reinforcement.Step> vacancies(Squad sq, Roster r) { return coverage(sq, r).gaps(); }

    public static String ratio(Squad sq, Roster r) { return coverage(sq, r).ratio(); }

    public static int[] missing(Squad sq, Roster r) { return missing(vacancies(sq, r), r); }

    private static int[] missing(List<Reinforcement.Step> gaps, Roster r) {
        int[] out = new int[RANKS];
        for (var gap : gaps) {
            int i = gap.row().aux() == null ? r.index(Squad.family(gap.row().bot())) : -1;
            if (i >= 0) out[i]++;
        }
        return out;
    }

    public static int joinSquad(Squad[] squads, Roster r, Placement seat) {
        for (int i = 1; i <= Squad.NUMBERED; i++) {
            for (var gap : vacancies(squads[i], r)) {
                if (r.matches(squads[i], gap.row(), seat)) return i;
            }
        }
        if (seat.account() != null) return Squad.accountPool(seat);
        return seat.troop() ? Squad.troopPool(r.faction, seat.bot()) : Squad.OTHER_POOL;
    }

    /** 编队格 / 状态格里的种类说明（§7.2、§7.3）：「模板：突击组 6/8，缺 士兵 2，_slicee 在第 9 队」「手动 3 人」；池「12 人」；空编队、空池 null */
    public static String kind(Squad sq, Roster r) {
        Kind k = kindParts(sq, r);
        if (k == null) return null;
        StringBuilder b = new StringBuilder(k.head);
        for (Note n : k.notes) b.append("，").append(n.chat);
        return b.toString();
    }

    public static List<Note> notes(Squad sq, Roster r) {
        Kind k = kindParts(sq, r);
        return k == null ? List.of() : k.notes();
    }

    public record Note(String chat, String label, String value) {
        static Note missing(String what) {
            return new Note("缺：" + what, "缺额", what);
        }

        static Note intro(String text) {
            return new Note(text, null, text);
        }
    }

    private record Kind(String head, List<Note> notes) {}

    private static Kind kindParts(Squad sq, Roster r) {
        int members = r.members(sq.no);
        List<Note> notes = new ArrayList<>();
        Squad.Binding b = sq.template;
        String head;
        var current = b == null ? null : coverage(sq, r);
        if (Squad.isPool(sq.no)) {
            if (members == 0) return null;
            head = members + " 人";
        } else if (b == null) {
            if (members == 0) return null;
            head = "手动 " + members + " 人";
        } else {
            Template t = current.template();
            int[] miss = missing(current.gaps(), r);
            int extra = members - current.filled();
            head = "模板：" + t.name() + " " + current.ratio();
            if (extra > 0) notes.add(new Note("编外 " + extra, "编外", String.valueOf(extra)));
            for (String k : r.spawnOrder) if (r.index(k) >= 0 && miss[r.index(k)] > 0) {
                String what = Squad.familyLabel(k) + " " + miss[r.index(k)];
                notes.add(new Note("缺 " + what, "缺额", what));
            }
            for (String ref : t.accounts()) {
                String id = ref;
                Integer at = r.person.get(id);
                if (at == null) notes.add(Note.missing(personName(id) + "（补兵时生成）"));
                else if (at == Squad.personPool(id)) notes.add(Note.missing(personName(id) + "（补兵时从人物队分配）"));
                else if (at != sq.no) notes.add(Note.intro(personName(id) + " 在第 " + at + " 队"));
            }
        }
        for (String name : sq.fallen) {
            SquadPersons.Person p = SquadPersons.byName(name);
            if (p == null) continue;
            boolean wanted = current != null && current.template().account(p.id()) != null;
            Integer at = r.person.get(p.id());
            if (!wanted && (at == null || at != sq.no)) notes.add(Note.missing(p.name() + "（不补充）"));
        }
        for (Map.Entry<String, Integer> e : r.person.entrySet())
            if (e.getValue() == sq.no && r.standalone.contains(e.getKey())) notes.add(Note.intro(personName(e.getKey()) + " 只跟随首领（独立重锤手不收编队命令）"));
        return new Kind(head, notes);
    }
}
