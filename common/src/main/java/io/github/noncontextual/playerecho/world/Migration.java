package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.UUID;

/**
 * 自动迁移的接入点（ontology §7）：存档、玩家分区、共享配置读盘时，数据包与分享包读取时，旧形状交给 migrate 包改写一次，版本号加 1。
 * 实现在 migrate/Migrations，由启动层装上（存档层不引用上层模块）；没装（单元测试）时原样返回。运行时代码只读新形状
 */
public final class Migration {
    /** 存档、玩家分区、共享配置记录的版本键；没有这个键 = 1（0.9.10-rc.4 的形状）；3 = 起名引用改键（preset:pool、@wraith） */
    public static final String KEY = "dataVersion";
    public static final int CURRENT = 3;

    public interface Migrator {
        /** playerecho.json 整份；改了返回 true（调用方先备份再写盘） */
        boolean world(JsonObject root);
        /** config-scope.json 的 settings（存档键的子集，同一套规则）；from = 文档迁移前的版本 */
        boolean shared(int from, JsonObject settings);
        /** 一名玩家的 presets.json */
        boolean player(UUID owner, JsonObject root);
        /** 数据包一个文件（type = kits / bots / styles / proficiencies / kit_rules 等目录名）：返回转换后的副本，不是旧形状原样返回 */
        JsonObject pack(String type, String where, JsonObject root);
        /**
         * 数据包里的 factions/ 与 bosses/（一个 namespace 一批，键 = 文件路径去掉 .json）：rc.4 形状的转成军队与编制文件（内存里交给加载，另写副本并记日志），
         * 新形状的不动
         */
        Armies armies(String namespace, java.util.Map<String, JsonObject> factions, java.util.Map<String, JsonObject> bosses);
    }

    /**
     * files = 相对 data/&lt;ns&gt;/playerecho/ 的路径 → 新形状文件；factions、bosses = 被认作 rc.4 形状、已转换的源文件键（转换出错的不在内，按原文件报错）；
     * origin = 编制文件路径 → 来源召唤模板键
     */
    public record Armies(java.util.Map<String, JsonObject> files, java.util.Set<String> factions, java.util.Set<String> bosses, java.util.Map<String, String> origin) {
        public static final Armies NONE = new Armies(java.util.Map.of(), java.util.Set.of(), java.util.Set.of(), java.util.Map.of());
    }

    private static volatile Migrator migrator;
    /** 数据包转换副本写到哪（世界目录下 playerecho_migrated/）；没开服为 null */
    private static volatile Path packOutput;

    private Migration() {}

    public static void install(Migrator m) {
        migrator = m;
    }

    static void worldOpened(Path worldDir) {
        packOutput = worldDir == null ? null : worldDir.resolve("playerecho_migrated");
    }

    public static Path packOutput() {
        return packOutput;
    }

    public static int version(JsonObject root) {
        return root != null && root.get(KEY) instanceof com.google.gson.JsonPrimitive p && p.isNumber() ? p.getAsInt() : 1;
    }

    static boolean world(JsonObject root) {
        return migrator != null && version(root) < CURRENT && migrator.world(root);
    }

    static boolean shared(JsonObject document) {
        if (migrator == null || version(document) >= CURRENT) return false;
        if (document.get("settings") instanceof JsonObject settings) migrator.shared(version(document), settings);
        document.addProperty(KEY, CURRENT);
        return true;
    }

    static boolean player(UUID owner, JsonObject root) {
        return migrator != null && version(root) < CURRENT && migrator.player(owner, root);
    }

    /** 停服：副本目录跟着世界走；migrator 是启动时装的，留着 */
    public static void worldClosed() {
        packOutput = null;
    }

    public static JsonObject pack(String type, String where, JsonObject root) {
        return migrator == null ? root : migrator.pack(type, where, root);
    }

    /** 没装迁移层（单元测试）为 null：旧形状无从转换 */
    public static Armies armies(String namespace, java.util.Map<String, JsonObject> factions, java.util.Map<String, JsonObject> bosses) {
        if (migrator == null) return null;
        return factions.isEmpty() && bosses.isEmpty() ? Armies.NONE : migrator.armies(namespace, factions, bosses);
    }
}
