package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.kits.KitIds;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * rc.4 旧数据的查表（ontology §7）：旧键 → 现行键（key_aliases.json 按类型分表，经 KitIds），兵种 + 时期 → 兵种 Bot（troops），
 * 时期 id → 领袖 id（eras），特殊角色开关 → 成员授权。只有迁移用；运行时代码不读这些表
 */
public final class Legacy {
    private static final JsonObject TABLES = tables();

    private Legacy() {}

    private static JsonObject tables() {
        try (var in = Legacy.class.getResourceAsStream("/fakesoldiers/key_aliases.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject out = new JsonObject();
            for (String k : List.of("troops", "eras", "mergedRows")) out.add(k, root.has(k) ? root.getAsJsonObject(k) : new JsonObject());
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("key_aliases.json", e);
        }
    }

    /** 完整引用的旧键换成现行键（preset:&lt;旧&gt; → preset:&lt;新&gt;；打法另认三段地址 null/spoke/soldier）；不是旧键原样 */
    public static String ref(KitIds.Type type, String ref) {
        return KitIds.ref(type, ref);
    }

    /** kit id：带 preset: 的按引用换，不带的（UnitSpec.kit、kitOverrides 的键）按 id 换；自建、数据包原样 */
    public static String kitId(String id) {
        if (id == null) return null;
        return id.startsWith(KitIds.PRESET) ? ref(KitIds.Type.KIT, id) : KitIds.canonical(KitIds.Type.KIT, id);
    }

    /** 外援账号 aux:&lt;Bot 引用&gt; 里的旧 Bot 键 */
    public static String aux(String account) {
        if (account == null || !account.startsWith(AUX)) return account;
        String ref = account.substring(AUX.length());
        return AUX + ref(KitIds.Type.BOT, ref);
    }

    static final String AUX = "aux:";

    /** 阵营有没有兵种表（rc.4 的五个阵营） */
    static boolean hasTroops(String faction) {
        return faction != null && TABLES.getAsJsonObject("troops").get(faction) instanceof JsonObject eras && !eras.isEmpty();
    }

    /**
     * 那个时期的兵种 Bot；era 为 null 或没有这个时期 = 第一个时期。那个时期没有这个兵种（Jamato 时期的 Wraith）时取表里第一个有它的时期，
     * 与迁移前运行时（时期不明按第一个时期）召出的一致；没有为 null
     */
    public static String troop(String faction, String era, String rank) {
        if (!hasTroops(faction) || rank == null) return null;
        JsonObject eras = TABLES.getAsJsonObject("troops").getAsJsonObject(faction);
        JsonObject row = era != null && eras.get(era) instanceof JsonObject e ? e : eras.getAsJsonObject(eras.keySet().iterator().next());
        if (row.has(rank)) return row.get(rank).getAsString();
        for (var other : eras.entrySet()) if (other.getValue().getAsJsonObject().has(rank)) return other.getValue().getAsJsonObject().get(rank).getAsString();
        return null;
    }

    /**
     * 兵种键（可带「阵营/」前缀）：先按给的阵营与时期，不是那个阵营的兵种再按表序（NULL 在先）找第一个有它的阵营，时期同名的取那个时期。
     * 前缀是本阵营时沿用当前时期（同 rc.4），别的阵营按那个阵营的第一个时期
     */
    static String troop(String faction, String era, String rank, boolean anyFaction) {
        if (rank == null) return null;
        int slash = rank.indexOf('/');
        if (slash >= 0) {
            String prefix = rank.substring(0, slash);
            return troop(prefix, prefix.equals(faction) ? era : null, rank.substring(slash + 1));
        }
        String bot = troop(faction, era, rank);
        if (bot != null || !anyFaction) return bot;
        for (String f : TABLES.getAsJsonObject("troops").keySet()) if ((bot = troop(f, era, rank)) != null) return bot;
        return null;
    }

    /** 一个（阵营, 兵种）在各时期对应的全部兵种 Bot（旧覆盖表按兵种记，换成按 Bot 记时每个时期一条） */
    static List<String> troops(String faction, String rank) {
        List<String> out = new ArrayList<>();
        if (!hasTroops(faction)) return out;
        for (var era : TABLES.getAsJsonObject("troops").getAsJsonObject(faction).entrySet())
            if (era.getValue().getAsJsonObject().get(rank) instanceof JsonPrimitive bot && !out.contains(bot.getAsString())) out.add(bot.getAsString());
        return out;
    }

    /**
     * 内置召唤模板在 rc.4 → 现行时并掉的预备行（key_aliases.json mergedRows，由 rc.4 内置资源经 LegacyArmies 转出，测试核对）：
     * 预备行 id → {into, main, bot}；没有为空表
     */
    static JsonObject mergedRows(String template) {
        return template != null && TABLES.getAsJsonObject("mergedRows").get(template) instanceof JsonObject m ? m : new JsonObject();
    }

    /** 时期 id → 军队文件里发那种信物的领袖 id；没有为 null */
    public static String era(String faction, String era) {
        if (faction == null || era == null) return null;
        JsonObject all = TABLES.getAsJsonObject("eras");
        if (!(all.get(all.has(faction) ? faction : "null") instanceof JsonObject eras)) return null;
        return eras.has(era) ? eras.get(era).getAsString() : null;
    }

    /** rc.4 特殊角色开关「人物 id:能力」→ 成员授权「能力:Bot 键」（同命令里的写法，MemberGrants.key）；认不出为 null */
    static String grant(String old) {
        String key = io.github.noncontextual.playerecho.army.MemberGrants.key(old);
        return key == null || key.equals(old) ? null : key;
    }

    static String text(JsonObject o, String key) {
        return o != null && o.get(key) instanceof JsonPrimitive p && p.isString() && !p.getAsString().isBlank() ? p.getAsString() : null;
    }

    static JsonArray strings(List<String> values) {
        JsonArray out = new JsonArray();
        values.forEach(out::add);
        return out;
    }
}
