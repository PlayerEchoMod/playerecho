package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入的人物 kit 时期（design/kit_eras.md §1.6）：kit_eras.json 由 tools/vexbot/import.py 生成，这里只读。
 * 物品是 ItemStack 编解码器 JSON，另有符号项 special 与带 contents 的潜影盒（§2.4），由 Kits 解码；没有这个文件 = 没有导入时期
 */
public final class KitEras {
    public static final String RESOURCE = "/fakesoldiers/kit_eras.json";

    public record Family(String key, String defaultKey, List<String> order) {}

    public record Era(String key, String family, String period, String source, int ver, boolean reserveExempt, boolean nonLeaderPeriod,
               JsonArray items, JsonArray ender, JsonArray extra, JsonElement icon) {}

    static Map<String, Family> families;
    static Map<String, Era> eras;

    private KitEras() {}

    private static synchronized void load() {
        if (eras != null) return;
        JsonObject root = null;
        try (InputStream in = KitEras.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    root = JsonParser.parseReader(r).getAsJsonObject();
                }
            }
        } catch (java.io.IOException | RuntimeException ex) {
            ModLog.LOG.error("读取 kit_eras.json 失败，导入时期不可用", ex);
        }
        set(root);
    }

    /** 解析整份文件（单元测试直接喂样本）；null = 空 */
    public static synchronized void set(JsonObject root) {
        Map<String, Family> fam = new LinkedHashMap<>();
        Map<String, Era> all = new LinkedHashMap<>();
        if (root != null) {
            for (var e : root.getAsJsonObject("families").entrySet()) {
                JsonObject f = e.getValue().getAsJsonObject();
                List<String> order = new ArrayList<>();
                for (JsonElement k : f.getAsJsonArray("order")) order.add(k.getAsString());
                fam.put(e.getKey(), new Family(e.getKey(), f.get("default").getAsString(), List.copyOf(order)));
            }
            for (var e : root.getAsJsonObject("eras").entrySet()) {
                JsonObject x = e.getValue().getAsJsonObject();
                all.put(e.getKey(), new Era(e.getKey(), x.get("family").getAsString(), x.get("period").getAsString(), x.get("source").getAsString(),
                        x.get("ver").getAsInt(), x.get("reserveExempt").getAsBoolean(), x.get("nonLeaderPeriod").getAsBoolean(),
                        x.getAsJsonArray("items"), x.getAsJsonArray("ender"), x.has("extra") ? x.getAsJsonArray("extra") : new JsonArray(), x.get("icon")));
            }
        }
        families = fam;
        eras = all;
    }

    public static Map<String, Family> families() {
        load();
        return families;
    }

    /** 时期键 → 时期（家族键本身在默认是导入时期时也在这里） */
    public static Map<String, Era> eras() {
        load();
        return eras;
    }

    public static Era era(String id) {
        return id == null ? null : eras().get(id);
    }

    public static boolean has(String id) {
        return era(id) != null;
    }

    static boolean reserveExempt(String id) {
        Era e = era(id);
        return e != null && e.reserveExempt();
    }
}
