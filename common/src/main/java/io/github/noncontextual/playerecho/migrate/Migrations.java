package io.github.noncontextual.playerecho.migrate;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import io.github.noncontextual.playerecho.world.Migration;

import java.util.UUID;

/**
 * 自动迁移（ontology §7）的唯一入口，启动层装进 world.Migration。每类记录一个版本号，旧形状只在这里读一次、改写成新形状并把版本加到 CURRENT：
 * 存档 playerecho.json 与共享配置 config-scope.json、玩家分区 presets.json 的 dataVersion 1 → 2（rc.4 形状）→ 3（玩家分区的起名引用：
 * Bot 行 naming 的旧键如 preset:pool、自建起名规则 names: "@wraith"；存档与共享配置这一步只改版本号）；自建召唤模板 schema 4 → 5；
 * 数据包文件与分享包条目按内容判断（rc.4 旧键 = v1），读取时转换不改写原文件
 */
public final class Migrations implements Migration.Migrator {
    /** rc.4 形状的最后一个版本：低于 V2 的文档走整套 v1 迁移 */
    static final int V2 = 2;

    @Override
    public boolean world(JsonObject root) {
        Report report = new Report("playerecho.json");
        int from = Migration.version(root);
        if (from < V2) WorldMigration.migrate(root, report);
        root.addProperty(Migration.KEY, Migration.CURRENT);
        report.log(from, Migration.CURRENT);
        return true;
    }

    @Override
    public boolean shared(int from, JsonObject settings) {
        Report report = new Report("config-scope.json settings");
        if (from < V2) WorldMigration.migrate(settings, report);
        report.log(from, Migration.CURRENT);
        return true;
    }

    @Override
    public boolean player(UUID owner, JsonObject root) {
        Report report = new Report("players/" + owner + "/presets.json");
        int from = Migration.version(root);
        step(root, from, report);
        root.addProperty(Migration.KEY, Migration.CURRENT);
        report.log(from, Migration.CURRENT);
        return true;
    }

    /** v1 整套（含起名引用）；v2 只补起名那一步（3ed01ffec 起 v2 分区里可能已有 naming: preset:pool、names: @wraith） */
    private static void step(JsonObject root, int from, Report report) {
        if (from < V2) PlayerMigration.migrate(root, report);
        else if (from < 3) PlayerMigration.naming(root, report);
    }

    @Override
    public JsonObject pack(String type, String where, JsonObject root) {
        return PackMigration.pack(type, where, root);
    }

    /**
     * 数据包里 rc.4 的 factions/ + bosses/：在内存里转成军队与编制文件交给加载，另把新文件写到 playerecho_migrated/ 供替换旧文件；
     * 每个文件一行日志，没有去处的旧字段逐条记下
     */
    @Override
    public Migration.Armies armies(String namespace, java.util.Map<String, JsonObject> factions, java.util.Map<String, JsonObject> bosses) {
        java.util.Map<String, JsonObject> f = new java.util.LinkedHashMap<>(), b = new java.util.LinkedHashMap<>();
        factions.forEach((k, v) -> { if (LegacyArmies.legacyFaction(v)) f.put(k, v); });
        bosses.forEach((k, v) -> { if (LegacyArmies.legacyBoss(v)) b.put(k, v); });
        if (f.isEmpty() && b.isEmpty()) return Migration.Armies.NONE;
        var result = LegacyArmies.convert(f, b, namespace + ":");
        String root = "data/" + namespace + "/playerecho/";
        f.keySet().removeIf(k -> result.failed().contains("factions/" + k));
        b.keySet().removeIf(k -> result.failed().contains("bosses/" + k));
        f.keySet().forEach(k -> io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[migrate] migrated {}factions/{}.json from v1（rc.4 阵营）", root, k));
        b.keySet().forEach(k -> io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[migrate] migrated {}bosses/{}.json from v1（rc.4 召唤模板，schema 4）", root, k));
        List<String> dropped = new ArrayList<>(result.dropped());
        result.files().forEach((path, json) -> PackMigration.write(root + path, PackCopies.external(path, json, dropped)));
        result.soloBots().forEach((name, bot) -> io.github.noncontextual.playerecho.brain.core.ModLog.LOG.info("[migrate] {} 召唤名 {} 不属于军队，改为独立 Bot {}（/pecho bot）", root, name, bot));
        dropped.forEach(line -> io.github.noncontextual.playerecho.brain.core.ModLog.LOG.warn("[migrate] {}{}", root, line));
        return new Migration.Armies(result.files(), f.keySet(), b.keySet(), result.origin());
    }

    /** 测试与转换工具用：不落盘、不写日志，返回报告 */
    public static Report world(JsonObject root, String record) {
        Report report = new Report(record);
        WorldMigration.migrate(root, report);
        root.addProperty(Migration.KEY, Migration.CURRENT);
        return report;
    }

    public static Report shared(JsonObject settings, String record) {
        Report report = new Report(record);
        WorldMigration.migrate(settings, report);
        return report;
    }

    public static Report player(JsonObject root, String record) {
        Report report = new Report(record);
        PlayerMigration.migrate(root, report);
        root.addProperty(Migration.KEY, Migration.CURRENT);
        return report;
    }

    /** 测试用：按文档自己的版本走（与 player(owner, root) 同一条），不写日志 */
    public static Report playerFrom(JsonObject root, String record) {
        Report report = new Report(record);
        step(root, Migration.version(root), report);
        root.addProperty(Migration.KEY, Migration.CURRENT);
        return report;
    }
}
