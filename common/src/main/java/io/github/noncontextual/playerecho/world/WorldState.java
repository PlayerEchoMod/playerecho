package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.platform.Platform;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 按存档保存的数据，唯一文件 <存档>/playerecho.json。
 * 顶层键、负责类、能否共享、写盘方式只登记在 SaveSchema（AG1128 R9 S-T5），这里不列第二份。
 */
public final class WorldState {
    public static final String FILE = "playerecho.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static JsonObject root = new JsonObject();
    /** root 换成另一份文档（读档 / 停服）就加一：按文档缓存的类比它，不拿 root 本身（AG1128 R9 S-T6） */
    private static int epoch;
    private static Path file;
    private static boolean writable;
    private static ConfigurationScope scope;
    private static Participants participants;
    private static PlayerStore players;

    public static PlayerStore players() {
        return players;
    }
    private static long documentViewRevision;

    public interface Participants {
        void load(JsonObject document, MinecraftServer server);
        void reload(JsonObject document, MinecraftServer server);
        void store(JsonObject document);
        void started(MinecraftServer server);
        void recover(MinecraftServer server);
        void beforeClose();
        void afterClose();
    }
    private static MinecraftServer server;

    public static MinecraftServer server() {
        return server;
    }
    /** 每名兵一次的高频事件只标脏，按 tick 合并写（SaveCoalescer） */
    static final SaveCoalescer DIRTY = new SaveCoalescer(WorldState::save);

    private WorldState() {}

    public static void register(Participants saveParticipants) {
        participants = saveParticipants;
        Hooks.STARTED.register(WorldState::load);
    }

    public static boolean saveOrRestore(String key, Runnable revert) {
        return saveEdit(key, () -> {}, revert);
    }

    public static void tick(MinecraftServer server) {
        DIRTY.tick(server.getTickCount());
    }

    private static void load(MinecraftServer s) {
        invalidateDocumentViews();
        server = s;
        writable = false;
        scope = null;
        players = new PlayerStore(Platform.I.configDir().resolve("playerecho/players"));
        root = new JsonObject();
        epoch++;
        Path dir = s.getWorldPath(LevelResource.ROOT);
        file = dir.resolve(FILE);
        try {
            root = read(dir);
            epoch++;
            writable = true;
            try {
                scope = new ConfigurationScope(Platform.I.configDir()
                        .resolve("playerecho/config-scope.json"),root);
            } catch(IOException invalidShared) {
                ModLog.dataFailure("config-scope.json", invalidShared);
            }
        } catch (IOException | RuntimeException e) {
            ModLog.dataFailure(file.toString(), e);
        }
        boolean configurationOverlay=root.has("configurationAtmosphere");
        participants.load(root, server);
        participants.started(s);
        if (writable) {
            participants.recover(s);
            if(configurationOverlay)save();
        }
    }

    public static JsonObject read(Path dir) throws IOException {
        Path path = dir.resolve(FILE);
        if (Files.notExists(path)) {
            JsonObject document = new JsonObject();
            document.addProperty(SaveSchema.VERSION_KEY, SaveSchema.VERSION);
            return document;
        }
        JsonObject document = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class);
        SaveSchema.requireVersion(document, SaveSchema.VERSION_KEY);
        return document;
    }

    /** 开发者面板手动触发：将旧版配置/存档（fakesoldiers.json、format:1 config-scope.json、旧 kit 与凋零炮参数）迁移至新版并热重载。 */
    public static String migrateLegacyConfigs(java.util.UUID actor) {
        if (server == null || file == null) return "存档未就绪，无法迁移";
        Path worldDir = file.getParent();
        Path configDir = Platform.I.configDir().resolve("playerecho");
        Path sharedPath = configDir.resolve("config-scope.json");
        Path playersDir = configDir.resolve("players");
        try {
            var report = LegacyConfigMigration.migrateAll(worldDir, sharedPath, playersDir, players, actor);
            if (!report.changed() && writable && scope != null) return "未发现可迁移的旧版配置";
            JsonObject next = read(worldDir);
            ConfigurationScope nextScope = new ConfigurationScope(sharedPath, next);
            root = next;
            scope = nextScope;
            writable = true;
            epoch++;
            invalidateDocumentViews();
            participants.reload(root, server);
            return report.changed() ? report.summary() : "配置已重新加载，" + configurationScope();
        } catch (IOException | RuntimeException e) {
            ModLog.dataFailure("migrateLegacyConfigs", e);
            return "迁移失败：" + e.getMessage();
        }
    }

    public static JsonObject root() {
        return root;
    }

    public static com.google.gson.JsonElement playerData(String key, java.util.UUID owner) {
        return root.get(key) instanceof JsonObject all ? all.get(owner.toString()) : null;
    }

    public static int epoch() {
        return epoch;
    }

    public static long documentViewRevision() {
        return documentViewRevision;
    }

    public static void invalidateDocumentViews() {
        documentViewRevision++;
    }

    /** 只标脏、不立即写：每名兵一次的高频事件用（阵亡、遣散逐名、首次记站位、珍珠落地、闲散补缺），最迟 SaveCoalescer.FLUSH_EVERY tick 后整份写 */
    public static void markDirty() {
        invalidateDocumentViews();
        DIRTY.mark();
    }

    public static boolean save() {
        invalidateDocumentViews();
        if (file == null || !writable) return false;
        participants.store(root);
        try {
            if(scope!=null)scope.persist(root,file);
            else JsonFiles.writeAtomic(file,GSON.toJson(root));
            DIRTY.saved();
            return true;
        } catch (IOException e) {
            ModLog.LOG.error("写入 {} 失败", file, e);
            return false;
        }
    }

    public static boolean saveEdit(Runnable apply, Runnable restore) {
        apply.run();
        if (save()) return true;
        restore.run();
        invalidateDocumentViews();
        return false;
    }

    public static boolean edit(String key, Consumer<JsonObject> apply) {
        return saveEdit(key, () -> apply.accept(root), () -> {});
    }

    public static boolean saveEdit(String key, Runnable apply, Runnable restore) {
        return saveEdit(List.of(key), apply, restore);
    }

    public static boolean saveEdit(List<String> keys, Runnable apply, Runnable restore) {
        JsonObject document = root;
        Map<String, JsonElement> previous = new LinkedHashMap<>();
        for (String key : keys) previous.put(key, document.has(key) ? document.get(key).deepCopy() : null);
        return saveEdit(apply, () -> {
            restore.run();
            previous.forEach((key, value) -> {
                if (value == null) document.remove(key); else document.add(key, value);
            });
        });
    }

    public static String configurationScope() {
        return scope!=null && scope.shared() ? "存档共享" : "存档隔离";
    }

    public static String toggleConfigurationScope() {
        if(file==null || !writable || scope==null)return "配置保存失败，模式未切换";
        participants.store(root);
        try {
            JsonObject changed=scope.toggle(root,file);
            ConfigProjection.restore(changed,root);
            participants.reload(root, server);
            return "配置："+configurationScope();
        } catch (IOException e) {
            ModLog.LOG.error("切换配置保存范围失败",e);
            return "配置保存失败，模式未切换";
        }
    }

    /** 停服前（STOPPING），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopping(net.minecraft.server.MinecraftServer s) {
        DIRTY.flush(s.getTickCount());
    }

    /** 停服后（STOPPED），RuntimeState 按登记顺序调（AG1128 R6 S-T1） */
    public static void runtimeStopped(net.minecraft.server.MinecraftServer s) {
        participants.beforeClose();
        invalidateDocumentViews();
        root = new JsonObject();
        epoch++;
        file = null;
        participants.afterClose();
        server = null;
        players = null;
        scope = null;
    }
}
