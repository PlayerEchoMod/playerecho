package io.github.noncontextual.playerecho.migrate;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.world.Migration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 数据包文件与分享包条目的旧形状（ontology §7）：引用里的 rc.4 旧键换现行键。读取时转换、不拒绝，数据包文件本身不改写；
 * 每个转换过的文件记一行日志，并把转换后的 JSON 写到 &lt;世界&gt;/playerecho_migrated/&lt;同一路径&gt;，照着替换数据包文件即可
 */
public final class PackMigration {
    static final String BRAIN = "playerecho:";

    private PackMigration() {}

    /** type = 数据包目录名或分享行类型（kits / kit、bots / bot、styles / style…）；不是旧形状原样返回同一个对象 */
    public static JsonObject convert(String type, JsonObject root) {
        JsonObject out = root.deepCopy();
        switch (type) {
            case "kits", "kit" -> PlayerMigration.refs(out, Map.of("base", KitIds.Type.KIT, "include", KitIds.Type.KIT));
            case "bots", "bot" -> {
                PlayerMigration.refs(out, Map.of("kit", KitIds.Type.KIT, "naming", KitIds.Type.NAMING));
                if (out.get(BRAIN) instanceof JsonObject brain) PlayerMigration.refs(brain, Map.of("style", KitIds.Type.STYLE, "proficiency", KitIds.Type.PROFICIENCY));
            }
            case "styles", "style" -> {
                if (out.get(BRAIN) instanceof JsonObject brain) PlayerMigration.refs(brain, Map.of("base", KitIds.Type.STYLE));
            }
            case "name_rules", "nameRules", "rule" -> PlayerMigration.wraithPool(out);
            default -> { }
        }
        return out.equals(root) ? root : out;
    }

    /** 数据包读取入口（Migration.pack）：转换、记一行、写副本 */
    static JsonObject pack(String type, String where, JsonObject root) {
        JsonObject out = convert(type, root);
        if (out != root) {
            Path copy = write(where, out);
            ModLog.LOG.info("[migrate] migrated {} from v1{}", where, copy == null ? "" : "（新格式副本：" + copy + "）");
        }
        return out;
    }

    /** 把转换后的文件写到 playerecho_migrated/&lt;where&gt;；没开服或写失败为 null（只影响副本，不影响加载） */
    static Path write(String where, JsonObject json) {
        Path base = Migration.packOutput();
        if (base == null) return null;
        Path target = base.resolve(where.replace(':', '/')).normalize();
        if (!target.startsWith(base)) return null;
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json) + "\n", StandardCharsets.UTF_8);
            return target;
        } catch (IOException | RuntimeException failed) {
            ModLog.LOG.warn("[migrate] 写 {} 的新格式副本失败", where, failed);
            return null;
        }
    }

    /**
     * 分享包（protocols_1214 §1.1：条目带 id / type / format 外壳）：凡带 type 的对象按类型换引用；返回转换后的副本。
     * 导入入口落地（第 5 步）时由它先过一遍
     */
    public static JsonObject sharePack(JsonObject pack, Report report) {
        if (Legacy.text(pack, "type") != null) {
            JsonObject now = convert(Legacy.text(pack, "type"), pack);
            if (now != pack) report.count("分享条目");
            return now.deepCopy();
        }
        JsonObject out = pack.deepCopy();
        walk(out, report);
        return out;
    }

    private static void walk(JsonElement e, Report report) {
        if (e instanceof JsonArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (a.get(i) instanceof JsonObject entry && Legacy.text(entry, "type") != null) {
                    JsonObject now = convert(Legacy.text(entry, "type"), entry);
                    if (now != entry) { a.set(i, now); report.count("分享条目"); }
                } else walk(a.get(i), report);
            }
        } else if (e instanceof JsonObject o) for (var x : o.entrySet()) walk(x.getValue(), report);
    }
}
