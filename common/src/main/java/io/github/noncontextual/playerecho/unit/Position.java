package io.github.noncontextual.playerecho.unit;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 编制的一个位置行（protocols_1217 §2）：id、Bot、总数 count、维持在场 field（≤ count，其余为预备），可选维持待命 staged。
 * lead 只出现在召唤计划里由军队领袖项拼进来的那一行（领袖不写在编制里）
 */
public record Position(String id, Value value) {
    /** 召唤计划的领袖行：自动化配方（ontology §9.2）与领 kit 时补的物品 */
    public record Lead(JsonArray skills, JsonObject addItems) {
        public Lead {
            skills = skills == null ? new JsonArray() : skills.deepCopy();
            if (addItems != null) addItems = addItems.deepCopy();
        }
    }

    /** 一行人数上限（protocols_1217 §2） */
    public static final int MAX_COUNT = 700;

    public record Value(String bot, int count, int field, Integer staged, Lead lead) {
        public Value {
            if (bot == null) throw new IllegalArgumentException("value.bot");
            if (count < 0 || count > MAX_COUNT || lead != null && count > 1) throw new IllegalArgumentException("value.count");
            if (field < 0 || field > count) throw new IllegalArgumentException("value.field");
            if (staged != null && (staged < 0 || staged > count)) throw new IllegalArgumentException("value.staged");
        }
    }

    public Position {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("position.id");
        java.util.Objects.requireNonNull(value);
    }

    /** 主行人数合计（预备不算） */
    public static int total(List<Position> rows, String bot) {
        return rows.stream().filter(p -> bot.equals(p.bot())).mapToInt(Position::field).sum();
    }

    /** 卡片改的那一行：同 id 的行就是它（换过 Bot 的行 id 不变），否则取第一条同 Bot 的行；不覆盖别的 id */
    public static Position editRow(List<Position> rows, Position base) {
        Position first = null;
        for (var row : rows) {
            if (row.leads() != base.leads()) continue;
            if (row.id.equals(base.id)) return row;
            if (first == null && row.bot().equals(base.bot())) first = row;
        }
        if (first != null) return first;
        String id = base.id;
        var ids = rows.stream().map(Position::id).collect(java.util.stream.Collectors.toSet());
        for (int i = 2; ids.contains(id); i++) id = base.id + "-" + i;
        return new Position(id, base.value);
    }

    public static Position bot(String ref, int count) {
        return new Position(ref, new Value(ref, count, count, null, null));
    }

    public static Position leader(String id, String ref, JsonArray skills, JsonObject addItems) {
        return new Position(id, new Value(ref, 1, 1, null, new Lead(skills, addItems)));
    }

    public boolean leads() { return value.lead != null; }

    /** 这一行占的账号：外援行 aux:&lt;Bot 引用&gt;（行 id）、有单人队编号的人物 Bot（人物 id）；其余为 null */
    public String aux() {
        if (leads()) return null;
        if (id.startsWith(UnitSpec.AUXILIARY_PREFIX)) return id;
        return io.github.noncontextual.playerecho.kits.FactionDefs.personSlot(value.bot);
    }
    public String bot() { return value.bot; }
    public int count() { return value.count; }
    /** 维持在场数（rc.4 的主行人数） */
    public int field() { return value.field; }
    /** 预备人数 = count − field（rc.4 的 reserve 行） */
    public int reserve() { return value.count - value.field; }

    /** 改总人数；没有预备的行在场数跟着改，有预备的行在场数不超过总数 */
    public Position count(int n) {
        int field = value.field == value.count ? n : Math.min(value.field, n);
        return new Position(id, new Value(value.bot, n, field, value.staged == null ? null : Math.min(value.staged, n), value.lead));
    }

    public Position field(int n) {
        return new Position(id, new Value(value.bot, value.count, Math.clamp(n, 0, value.count), value.staged, value.lead));
    }

    public Position rename(String updated) { return new Position(updated, value); }

    /** 召唤运行时把一行拆成在场部分（原 id）与预备部分（id + RESERVE），各自记账；预备部分 field = 0 */
    public static final String RESERVE = "+";

    public static List<Position> split(List<Position> rows) {
        var out = new ArrayList<Position>();
        for (var p : rows) {
            if (p.leads() || p.reserve() == 0 || p.field() == 0) { out.add(p); continue; }
            out.add(new Position(p.id, new Value(p.bot(), p.field(), p.field(), null, null)));
            out.add(new Position(p.id + RESERVE, new Value(p.bot(), p.reserve(), 0, null, null)));
        }
        return List.copyOf(out);
    }

    /** 拆开后的行 id 回到编制里的行 id（模板技能 positions、覆盖按它写） */
    public static String baseId(String id) {
        return id.endsWith(RESERVE) ? id.substring(0, id.length() - RESERVE.length()) : id;
    }

    /** 整行都是预备（拆开后的预备部分，或编制里 field = 0 的行） */
    public boolean reserveOnly() { return !leads() && value.count > 0 && value.field == 0; }

    public Position choose(String ref) { return new Position(id, new Value(ref, value.count, value.field, value.staged, value.lead)); }

    public static void set(List<Position> rows, Position row) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id.equals(row.id)) {
            rows.set(i, row);
            return;
        }
        rows.add(row);
    }

    public static JsonArray json(List<Position> rows) {
        var out = new JsonArray();
        for (Position p : rows) {
            var row = new JsonObject();
            row.addProperty("id", p.id);
            row.addProperty("bot", p.value.bot);
            row.addProperty("count", p.count());
            if (p.field() != p.count()) row.addProperty("field", p.field());
            if (p.value.staged != null) row.addProperty("staged", p.value.staged);
            if (p.leads()) {
                var lead = new JsonObject();
                lead.add("skills", p.value.lead.skills.deepCopy());
                if (p.value.lead.addItems != null) lead.add("addItems", p.value.lead.addItems.deepCopy());
                row.add("lead", lead);
            }
            out.add(row);
        }
        return out;
    }

    /** 读位置行（现行形状；rc.4 的 {id, value: {treatment, bot, count, reserve}} 行由 migrate 在读档时改写） */
    public static List<Position> read(JsonArray rows, boolean template) {
        var out = new ArrayList<Position>();
        var seen = new HashSet<String>();
        int leaders = 0, total = 0;
        for (var raw : rows) {
            var row = raw.getAsJsonObject();
            Integer count = integer(row, "count");
            if (count == null) throw new IllegalArgumentException("positions.count");
            Integer field = integer(row, "field");
            Lead lead = row.get("lead") instanceof JsonObject l ? new Lead(l.getAsJsonArray("skills"), l.getAsJsonObject("addItems")) : null;
            var p = new Position(text(row, "id"), new Value(text(row, "bot"), count, field == null ? count : field, integer(row, "staged"), lead));
            if (!seen.add(p.id)) throw new IllegalArgumentException("positions[" + p.id + "]");
            total += p.count();
            if (p.leads() && ++leaders > 1 || template && (p.count() == 0 || total > 700))
                throw new IllegalArgumentException("positions[" + p.id + "]");
            out.add(p);
        }
        return List.copyOf(out);
    }

    private static Integer integer(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        if (!(o.get(key) instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException(key);
        return p.getAsBigDecimal().intValueExact();
    }

    private static String text(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        if (!(o.get(key) instanceof JsonPrimitive p) || !p.isString() || p.getAsString().isBlank())
            throw new IllegalArgumentException(key);
        return p.getAsString();
    }
}
