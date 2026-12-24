package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.KitProtocol.KitDef;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

/**
 * 内置 kit（KITFMT1219）：一套一个文件 fakesoldiers/kits/&lt;类&gt;/&lt;名&gt;.json，和数据包 kit 同一格式、同一解码；
 * kits/index.json 是目录：顺序就是编号的顺序，行里只放列表与补给要的信息，不放装备
 */
final class BuiltinKits {
    private BuiltinKits() {}

    private static final String DIR = "/fakesoldiers/kits/";
    /** 从 VexBot 导入的人物时期的 source 前缀 */
    static final String IMPORTED = "VexBot ";

    /** person = 用谁的头像；base = 同一人的默认那套；supply = 末影箱里算进 kit 目标量的补给；squad = 外援编队号，0 = 没有 */
    record Row(KitDef def, String category, String faction, String note, String person, String base, String source, int version, int squad, JsonObject supply, List<String> needs) {}

    private static final class Holder {
        static final Map<String, Row> ROWS = load();
    }

    static Map<String, Row> rows() {
        return Holder.ROWS;
    }

    static Row row(String id) {
        return id == null ? null : rows().get(KitIds.canonical(KitIds.Type.KIT, id));
    }

    private static Map<String, Row> load() {
        Map<String, Row> out = new LinkedHashMap<>();
        for (var e : file("index").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            try {
                var squad = o.get("auxiliarySquad");
                List<String> needs = new ArrayList<>();
                if (o.has("needs")) o.getAsJsonArray("needs").forEach(x -> needs.add(x.getAsString()));
                out.put(e.getKey(), new Row(KitProtocol.decodeKit(file(e.getKey().replace(':', '/')), true), text(o, "category"), text(o, "faction"),
                        text(o, "note"), text(o, "person"), text(o, "base"), text(o, "source"), o.get("version").getAsInt(),
                        squad == null ? 0 : squad.getAsInt(), o.getAsJsonObject("supply"), needs));
            } catch (RuntimeException bad) {
                throw new IllegalStateException("kits/" + e.getKey().replace(':', '/') + ".json", bad);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static JsonObject file(String name) {
        try (var in = BuiltinKits.class.getResourceAsStream(DIR + name + ".json")) {
            if (in == null) throw new IllegalStateException("no " + DIR + name + ".json");
            return KitProtocol.read(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException bad) {
            throw new IllegalStateException(DIR + name + ".json", bad);
        }
    }

    private static String text(JsonObject o, String key) {
        return o.get(key) instanceof JsonPrimitive p ? p.getAsString() : null;
    }

    // ---------------- 物品（要服务端注册表） ----------------

    private static final Map<String, Optional<PackKits.Entry>> DECODED = new HashMap<>();
    private static MinecraftServer decodedFor;

    /** 有物品解不出来的整套不可领（null），记一次日志 */
    static synchronized PackKits.Entry entry(MinecraftServer server, String id) {
        Row row = row(id);
        if (row == null) return null;
        if (decodedFor != server) {
            DECODED.clear();
            decodedFor = server;
        }
        return DECODED.computeIfAbsent(id, k -> {
            try {
                return Optional.of(PackKits.entry(server, row.def()));
            } catch (RuntimeException bad) {
                ModLog.dataFailure("kits/" + id.replace(':', '/') + ".json", bad);
                return Optional.empty();
            }
        }).orElse(null);
    }

    static synchronized void stopped() {
        DECODED.clear();
        decodedFor = null;
    }

    static List<ItemStack> supply(MinecraftServer server, String id) {
        Row row = row(id);
        if (row == null || row.supply() == null) return List.of();
        var slots = new TreeMap<Integer, JsonObject>();
        row.supply().entrySet().forEach(e -> slots.put(Integer.parseInt(e.getKey()), e.getValue().getAsJsonObject()));
        List<ItemStack> out = new ArrayList<>();
        slots.forEach((i, item) -> out.add(PackKits.stack(server, item, "$.supply." + i)));
        return out;
    }
}
