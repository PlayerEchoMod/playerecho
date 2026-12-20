package io.github.noncontextual.playerecho.world;

import com.mojang.logging.LogUtils;
import io.github.noncontextual.playerecho.bot.BotPlayer;
import io.github.noncontextual.playerecho.platform.Hooks;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueOutput;
import org.slf4j.Logger;

/**
 * Bot 的存档（docs/design/perf_1219.md A1）。原版在服务端线程给每名玩家写三个文件（背包、统计、进度），阵亡一次写一遍，
 * 自动保存时所有在线玩家写一遍。Bot 的统计和进度没人读，不写；背包在服务端线程只转成 NBT，压缩和写盘交给后台线程。
 * 自动保存每 tick 转 PER_TICK 名；关服时当场转完，STOPPED 等写盘结束。没写完就有人读，直接给内存里那份
 */
public final class BotSaves {
    private BotSaves() {}

    private static final Logger LOG = LogUtils.getLogger();
    private static final int PER_TICK = 4;

    /** 按对象身份比较：同一名 Bot 又存了一次时，写完旧的不能把新的当成写过了 */
    private static final class Entry {
        final CompoundTag tag;

        Entry(CompoundTag tag) {
            this.tag = tag;
        }
    }

    private static final Map<UUID, Entry> PENDING = new ConcurrentHashMap<>();
    private static final LinkedHashSet<UUID> DUE = new LinkedHashSet<>();
    private static ExecutorService writer;

    public static void register() {
        Hooks.TICK_END.register(BotSaves::tick);
    }

    /** 自动保存点到的 Bot：运行中排队，关服途中当场存 */
    public static void due(BotPlayer bot) {
        if (bot.level().getServer().isRunning()) DUE.add(bot.getUUID());
        else save(bot);
    }

    private static void tick(MinecraftServer server) {
        if (DUE.isEmpty()) return;
        var batch = new ArrayDeque<UUID>(PER_TICK);
        for (UUID id : DUE) {
            batch.add(id);
            if (batch.size() == PER_TICK) break;
        }
        for (UUID id : batch) {
            DUE.remove(id);
            if (server.getPlayerList().getPlayer(id) instanceof BotPlayer bot) save(bot);
        }
    }

    public static void save(BotPlayer bot) {
        UUID id = bot.getUUID();
        DUE.remove(id);
        CompoundTag tag;
        try (var problems = new ProblemReporter.ScopedCollector(bot.problemPath(), LOG)) {
            var out = TagValueOutput.createWithContext(problems, bot.registryAccess());
            bot.saveWithoutId(out);
            tag = out.buildResult();
        } catch (RuntimeException e) {
            LOG.warn("Failed to save player data for {}", bot.getPlainTextName(), e);
            return;
        }
        PENDING.put(id, new Entry(tag));
        Path dir = bot.level().getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR);
        if (writer == null) writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "playerecho-bot-saves"));
        writer.execute(() -> write(dir, id));
    }

    private static void write(Path dir, UUID id) {
        Entry entry = PENDING.get(id);
        if (entry == null) return;
        try {
            Path tmp = Files.createTempFile(dir, id + "-", ".dat");
            NbtIo.writeCompressed(entry.tag, tmp);
            Util.safeReplaceFile(dir.resolve(id + ".dat"), tmp, dir.resolve(id + ".dat_old"));
        } catch (IOException | RuntimeException e) {
            LOG.warn("Failed to save player data for {}", id, e);
        }
        PENDING.remove(id, entry);
    }

    /** 还没写到盘上的那份；没有为 null */
    public static CompoundTag pending(UUID id) {
        Entry entry = PENDING.get(id);
        return entry == null ? null : entry.tag.copy();
    }

    /** 停服后（RuntimeState）：等写盘结束 */
    public static void close() {
        DUE.clear();
        if (writer == null) return;
        writer.shutdown();
        try {
            if (!writer.awaitTermination(60, TimeUnit.SECONDS)) LOG.warn("Bot player data still being written after 60 s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        writer = null;
    }
}
