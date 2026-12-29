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
        /** 旧形状的编制原地换成现行形状（手动迁移旧版配置用），返回跳过的项数；不是旧形状返回 -1 */
        int upgradeLegacyGeneration(JsonObject settings);
    }
    private static MinecraftServer server;

    public static MinecraftServer server() {
        return server;
    }
    /** 每名兵一次的高频事件只标脏，按 tick 合并写（SaveCoalescer） */
    static final SaveCoalescer DIRTY = new SaveCoalescer(WorldState::saveBehind);
    /** saveSoon 要求的：这一 tick 末尾就写，不等 SaveCoalescer.FLUSH_EVERY */
    private static boolean soon;
    /** 后台写盘。issued 按发起次序递增；写盘拿着 WRITE，比已写的旧就不写 */
    private static final Object WRITE = new Object();
    private static long issued, written;
    private static volatile boolean writing, failed;
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "playerecho-world-save");
        t.setDaemon(true);
        return t;
    });

    private WorldState() {}

    public static void register(Participants saveParticipants) {
        participants = saveParticipants;
        Hooks.STARTED.register(WorldState::load);
    }

    public static boolean saveOrRestore(String key, Runnable revert) {
        return saveEdit(key, () -> {}, revert);
    }

    public static void tick(MinecraftServer server) {
        if (failed) {
            failed = false;
            DIRTY.mark();
        }
        if (writing) return;
        if (!soon) DIRTY.tick(server.getTickCount());
        else {
            soon = false;
            DIRTY.flush(server.getTickCount());
        }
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
        Migration.worldOpened(dir);
        Path shared = Platform.I.configDir().resolve("playerecho/config-scope.json");
        try {
            if (LegacyConfigMigration.pending(file, shared)) {
                var host = s.getSingleplayerProfile();
                LegacyConfigMigration.migrateAll(dir, shared, Platform.I.configDir().resolve("playerecho/players"), players,
                        host == null ? null : host.id(), null);
            }
        } catch (IOException | RuntimeException e) {
            ModLog.dataFailure("migrateLegacyConfigs", e);
        }
        try {
            root = read(dir);
            migrate(file, root, Migration.version(root), Migration.world(root));
            epoch++;
            writable = true;
            try {
                migrateShared(shared);
                scope = new ConfigurationScope(shared, root);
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
            document.addProperty(Migration.KEY, Migration.CURRENT);
            return document;
        }
        JsonObject document = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class);
        SaveSchema.requireVersion(document, SaveSchema.VERSION_KEY);
        return document;
    }

    /** 迁移改了文档：先把旧文件留成 <文件>.v<旧版本>.bak（已有不覆盖，重跑不丢最早的备份），再整份写回 */
    static void migrate(Path path, JsonObject migrated, int from, boolean changed) throws IOException {
        migrate(path, migrated, from, changed, GSON);
    }

    private static void migrate(Path path, JsonObject migrated, int from, boolean changed, Gson gson) throws IOException {
        if (!changed) return;
        if (Files.exists(path)) {
            Path backup = path.resolveSibling(path.getFileName() + ".v" + from + ".bak");
            if (Files.notExists(backup)) Files.copy(path, backup);
        }
        JsonFiles.writeAtomic(path, gson.toJson(migrated));
    }

    private static void migrateShared(Path path) throws IOException {
        if (Files.notExists(path)) return;
        JsonObject document = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class);
        if (document != null) migrate(path, document, Migration.version(document), Migration.shared(document), new GsonBuilder().setPrettyPrinting().serializeNulls().create());
    }

    /** 开发者面板手动触发：将旧版配置/存档（fakesoldiers.json、format:1 config-scope.json、旧 kit 与凋零炮参数）迁移至新版并热重载。 */
    public static String migrateLegacyConfigs(java.util.UUID actor) {
        if (server == null || file == null) return "存档未就绪，无法迁移";
        Path worldDir = file.getParent();
        Path configDir = Platform.I.configDir().resolve("playerecho");
        Path sharedPath = configDir.resolve("config-scope.json");
        Path playersDir = configDir.resolve("players");
        try {
            var report = LegacyConfigMigration.migrateAll(worldDir, sharedPath, playersDir, players, actor,
                    participants::upgradeLegacyGeneration);
            if (!report.changed() && writable && scope != null) return "未发现可迁移的旧版配置";
            JsonObject next = read(worldDir);
            migrate(worldDir.resolve(FILE), next, Migration.version(next), Migration.world(next));
            migrateShared(sharedPath);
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

    /** 高频写盘（门的方块记录、补给记录）：改动并进这一 tick 末尾的一次后台写盘。返回 false = 存档不可写 */
    public static boolean saveSoon() {
        if (file == null || !writable) return false;
        markDirty();
        soon = true;
        return true;
    }

    /** 服务端线程只复制文档，转文字与写盘在 WRITER；写失败下一 tick 重新标脏 */
    private static boolean saveBehind() {
        invalidateDocumentViews();
        if (file == null || !writable) return false;
        participants.store(root);
        java.util.function.Supplier<String> text;
        try {
            if (scope != null) text = scope.deferred(root);
            else {
                JsonObject copy = root.deepCopy();
                text = () -> GSON.toJson(copy);
            }
        } catch (IOException e) {
            ModLog.LOG.error("写入共享配置失败", e);
            return false;
        }
        Path target = file;
        long order = ++issued;
        writing = true;
        WRITER.execute(() -> {
            try {
                String json = text.get();
                synchronized (WRITE) {
                    if (order > written) {
                        JsonFiles.writeAtomic(target, json);
                        written = order;
                    }
                }
            } catch (IOException | RuntimeException e) {
                ModLog.LOG.error("写入 {} 失败", target, e);
                failed = true;
            } finally {
                writing = false;
            }
        });
        return true;
    }

    public static boolean save() {
        invalidateDocumentViews();
        if (file == null || !writable) return false;
        participants.store(root);
        try {
            synchronized (WRITE) {
                if(scope!=null)scope.persist(root,file);
                else JsonFiles.writeAtomic(file,GSON.toJson(root));
                written = ++issued;
            }
            soon = false;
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
        return scopeLabel(scope!=null && scope.shared());
    }

    /** 没选过模式的实例用的那一种（ConfigurationScope.DEFAULT_SHARED） */
    public static String defaultConfigurationScope() {
        return scopeLabel(ConfigurationScope.DEFAULT_SHARED);
    }

    private static String scopeLabel(boolean shared) {
        return shared ? "存档共享" : "存档隔离";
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
        if (DIRTY.dirty() || writing || failed) save();
        failed = false;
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
