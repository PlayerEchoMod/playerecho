package io.github.noncontextual.playerecho.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 存档键登记表（AG1128 R9 S-T5）：<存档>/playerecho.json 与 config/playerecho/config-scope.json 的每个顶层键只在这里登记一次。
 * ConfigProjection 的整键共享表、ConfigurationScope 的类型校验从这里派生；WorldState 注释只指向这里。
 * 负责类（owner）是唯一可以调 WorldState.root() 读写这个键的类，别的类走它的方法（ArchitectureGuardTest.saveKeysHaveOneOwner）；
 * coWriters 是经负责类给出的子树写行的类（预写日志跨键事务等），写明原因。类名用字符串，免得存档层引用上层模块（S-T5 / L-T8）。
 */
public final class SaveSchema {
    public static final String VERSION = "1.0.0";
    public static final String VERSION_KEY = "schemaVersion";

    private static Key table(String name) {
        return new Key(name, "army/EntryStore", Share.WORLD, Write.SYNC, Shape.OBJECT, 1, "", "{format,nextNo,rows}");
    }

    public static final List<Key> PLAYER = List.of(
            key(Migration.KEY, "world/Migration", Share.WORLD, Write.SYNC, Shape.NUMBER, "玩家分区的数据版本，同 playerecho.json"),
            key(PlayerStore.LAST_SPAR, "army/BotSelection", Share.WORLD, Write.SYNC, Shape.OBJECT, "上次陪练设置"),
            table("bots"), table("styles"), table("proficiencies"), table("skins"), table("nameRules"), table("kitPlans"),
            key("kits", "kits/Kits", Share.WORLD, Write.SYNC, Shape.ARRAY, "自建 kit"),
            key("kitNextNo", "kits/Kits", Share.WORLD, Write.SYNC, Shape.NUMBER, "下一个编号"),
            key("kitOverrides", "kits/Kits", Share.WORLD, Write.SYNC, Shape.OBJECT, "个人覆盖"),
            key("kitRandom", "kits/KitRandom", Share.WORLD, Write.SYNC, Shape.OBJECT, "随机方案绑定"),
            key("kitCells", "kits/KitRandom", Share.WORLD, Write.SYNC, Shape.OBJECT, "Kit 单格设置"),
            key("factionTemplates", "boss/CustomFactions", Share.WORLD, Write.SYNC, Shape.OBJECT, "玩家模板"),
            key("factionOverrides", "army/EntryStore", Share.WORLD, Write.SYNC, Shape.OBJECT, "阵营覆盖"),
            key("bindings", "army/EntryStore", Share.WORLD, Write.SYNC, Shape.OBJECT, "编队绑定"));

    /** 随共享配置走的方式 */
    enum Share {
        /** 整键共享（ConfigProjection.ROOT） */
        PORTABLE,
        /** 只共享部分字段（ConfigProjection 里逐字段的表：atmosphere.active、strikeSettings、hornSettings、strikeSlots、leaderOrders） */
        PARTIAL,
        /** 只属于这个存档 */
        WORLD
    }

    /** 写盘方式 */
    public enum Write {
        /** 内存镜像：负责类的 store 在 WorldState.collect 里每次存盘回写，跟着下一次 save / markDirty 落盘 */
        MIRROR,
        /** 改完同步 save，写失败把内存改回并提示「保存失败」（玩家操作的设置） */
        SYNC,
        /** 预写日志：必须先落盘再动世界（门方块、生成提交、珍珠 / 隐身投送阶段、补给任务），只许同步 save */
        WAL,
        /** 可以只标脏（markDirty，最迟 SaveCoalescer.FLUSH_EVERY tick 后写；停服补写） */
        BATCHED,
        /** 读档时写的标记 / 一次性叠加，不在运行中改 */
        LOAD
    }

    enum Shape { OBJECT, ARRAY, NUMBER, BOOLEAN, STRING }

    public record Key(String name, String owner, Share share, Write write, Shape shape, int version, String coWriters, String note) {}

    private static Key key(String name, String owner, Share share, Write write, Shape shape, String note) {
        return new Key(name, owner, share, write, shape, 0, "", note);
    }

    /** playerecho.json。PORTABLE 的先后就是共享配置里 settings 的键序 */
    public static final List<Key> WORLD = List.of(
            key("ux", "ui/UxSettings", Share.PORTABLE, Write.MIRROR, Shape.OBJECT, "难度预设、打法、MSPT 保护、巡逻粒子"),
            key("unitCap", "unit/UnitCap", Share.PORTABLE, Write.MIRROR, Shape.NUMBER, "NULL 上限"),
            key("deathSound", "world/DeathSound", Share.PORTABLE, Write.MIRROR, Shape.BOOLEAN, "面板开关"),
            key("carpetFakeFall", "world/CarpetFall", Share.PORTABLE, Write.MIRROR, Shape.BOOLEAN, "服务器设置"),
            key("leaderTemplates", "army/SquadTemplates", Share.PORTABLE, Write.MIRROR, Shape.OBJECT, "编队模板"),
            key("devSettings", "ui/DevTools", Share.PORTABLE, Write.MIRROR, Shape.OBJECT,
                    "开发者面板（子键编解码：TeamFriendlyFire / ExplosionRules / BossBlockRule）；debug / stats / lod 不写（S-T7）"),
            key("gatePresets", "deploy/GatePresets", Share.PORTABLE, Write.SYNC, Shape.OBJECT, "门预设槽"),
            key("panelPresets", "ui/PanelPresets", Share.PORTABLE, Write.SYNC, Shape.OBJECT, "面板预设槽"),
            key("atmosphere", "world/SpokeNight", Share.PARTIAL, Write.MIRROR, Shape.OBJECT, "配色包时间线；只有 active 共享"),
            new Key("strikeSettings", "deploy/NullStrike", Share.PARTIAL, Write.SYNC, Shape.OBJECT, 0, "deploy/GenerationCommit",
                    "每名玩家每支军队的打击设置（编解码 StrikeStore）；GenerationCommit 在生成提交里与 generationCommits 同一次写盘（预写日志）"),
            key("strikeSlots", "ui/UxSettings", Share.PARTIAL, Write.SYNC, Shape.OBJECT, "打击设置存档槽"),
            key("hornSettings", "army/HornControl", Share.PARTIAL, Write.SYNC, Shape.OBJECT, "号角偏好"),
            key("leaderOrders", "army/LeaderArmy", Share.PARTIAL, Write.MIRROR, Shape.OBJECT, "编队与命令，每军一份"),
            key("configurationAtmosphere", "world/SpokeNight", Share.WORLD, Write.LOAD, Shape.BOOLEAN, "共享配置叠加时带进来的配色开关，读档后应用并删掉"),
            new Key(VERSION_KEY, "world/WorldState", Share.WORLD, Write.LOAD, Shape.STRING, 0, "", "根级版本（S-T12）"),
            key("totemId", "army/Tokens", Share.WORLD, Write.MIRROR, Shape.STRING, "当前唯一有效的 Totem of NULL 编号（物品 NBT 键是 null_totem，不是这个）"),
            key("nullTotemOwnership", "army/Tokens", Share.WORLD, Write.MIRROR, Shape.OBJECT, "NULL 军图腾归属"),
            key("tokens", "army/Tokens", Share.WORLD, Write.MIRROR, Shape.OBJECT, "别的军队的信物"),
            key("tokenBanners", "army/TokenBanners", Share.WORLD, Write.SYNC, Shape.OBJECT, "信物盾的自定义旗帜，军队 id → {base, patterns}（design/token_banner_1213.md §2）"),
            key("kitEraPreferences", "kits/Kits", Share.WORLD, Write.SYNC, Shape.OBJECT, "人物时期领取偏好（玩家 UUID → 家族键 → 时期键）"),
            key("kitShares", "kits/KitFiles", Share.WORLD, Write.SYNC, Shape.OBJECT, "Kit 分享码 → {owner, no}"),
            key("demoBackup", "ui/UxSettings", Share.WORLD, Write.SYNC, Shape.OBJECT, "演示前的设置备份"),
            key("nullPreset", "army/LeaderArmy", Share.WORLD, Write.SYNC, Shape.STRING, "NULL 军用哪位领袖的信物（LeaderArmy.PRESET_KEY，ontology §7）"),
            key("nullCrew", "army/NullCrew", Share.WORLD, Write.SYNC, Shape.OBJECT, "珍珠投送队员登记"),
            key("deploymentShortcuts", "ui/DeployShortcut", Share.WORLD, Write.SYNC, Shape.OBJECT, "投送快捷编队"),
            new Key("pearlDeployment", "deploy/DeploymentClaims", Share.WORLD, Write.WAL, Shape.OBJECT, 0, "deploy/PearlDeployment ui/PearlRodPanel",
                    "珍珠投送绑定与阶段（预写日志；行由 PearlDeployment 写）"),
            new Key("deploymentBatches", "deploy/DeploymentClaims", Share.WORLD, Write.WAL, Shape.OBJECT, 0, "deploy/StealthDeployment deploy/GlideCall",
                    "隐身 / 滑翔投送批次（预写日志；行由 StealthDeployment、GlideCall 写）"),
            key("leaderGateBlocks", "deploy/GateJournal", Share.WORLD, Write.WAL, Shape.OBJECT, "门方块日志"),
            key("leaderGateChunks", "deploy/GateJournal", Share.WORLD, Write.WAL, Shape.OBJECT, "门区块日志"),
            key("gateNetwork", "deploy/GateSave", Share.WORLD, Write.WAL, Shape.ARRAY, "留到下次开服的门批次（gate_network_1210 §1.1；停服写、开服重建后删）"),
            key("generationCommits", "deploy/GenerationCommit", Share.WORLD, Write.WAL, Shape.OBJECT, "生成提交"),
            key("supplyJobs", "unit/SupplyJobs", Share.WORLD, Write.WAL, Shape.OBJECT, "补给任务"),
            key("joinNotice", "ui/JoinNotice", Share.WORLD, Write.BATCHED, Shape.OBJECT, "进服提示已读（编解码 JoinNoticeStore）"),
            key(Migration.KEY, "world/Migration", Share.WORLD, Write.SYNC, Shape.NUMBER, "数据版本（ontology §7）：缺 = 1 = rc.4 形状，读档时由 migrate 改写到 Migration.CURRENT"));

    /** config-scope.json（ConfigurationScope） */
    public static final List<Key> SHARED = List.of(
            key("shared", "world/ConfigurationScope", Share.WORLD, Write.SYNC, Shape.BOOLEAN, "共享 / 隔离；没有这个键 = 没选过，按 ConfigurationScope.DEFAULT_SHARED"),
            new Key("format", "world/ConfigurationScope", Share.WORLD, Write.SYNC, Shape.STRING, 0, "", "根级版本（S-T12）"),
            key("settings", "world/ConfigurationScope", Share.WORLD, Write.SYNC, Shape.OBJECT, "ConfigProjection.extract 的结果，键是 WORLD 里 PORTABLE + PARTIAL 的那些"),
            key(Migration.KEY, "world/Migration", Share.WORLD, Write.SYNC, Shape.NUMBER, "settings 的数据版本，同 playerecho.json"));

    private SaveSchema() {}

    static void requireVersion(JsonObject document, String key) throws java.io.IOException {
        JsonElement found = document == null ? null : document.get(key);
        if (!new JsonPrimitive(VERSION).equals(found))
            throw new java.io.IOException("Unsupported " + key + " " + found + ", expected " + VERSION);
    }

    /** ConfigProjection.ROOT：整键共享的顶层键，按登记顺序 */
    static List<String> portable() {
        return WORLD.stream().filter(k -> k.share == Share.PORTABLE).map(Key::name).toList();
    }

    static Map<String, Shape> shareableShapes() {
        return WORLD.stream().filter(k -> k.share != Share.WORLD).collect(Collectors.toUnmodifiableMap(Key::name, Key::shape));
    }

    static boolean fits(Shape shape, JsonElement value) {
        return switch (shape) {
            case OBJECT -> value.isJsonObject();
            case ARRAY -> value.isJsonArray();
            case NUMBER -> value instanceof JsonPrimitive p && p.isNumber();
            case BOOLEAN -> value instanceof JsonPrimitive p && p.isBoolean();
            case STRING -> value instanceof JsonPrimitive p && p.isString();
        };
    }

}
