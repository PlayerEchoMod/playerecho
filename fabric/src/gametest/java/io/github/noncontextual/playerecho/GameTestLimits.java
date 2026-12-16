package io.github.noncontextual.playerecho;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.world.level.block.entity.TestInstanceBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

public final class GameTestLimits {
    public static final int ALIGN_PERIOD = Integer.getInteger("playerecho.gtAlign", 600);
    private static final int DEFAULT_MAX_TICKS = 6000;
    private static final int MAX_EXCEPTION_TICKS = 60_000;
    /** GYM1211 常驻训练场是一个按 STOP 收工的服务循环，不是会跑飞的单项测试；60000 上限让它每 45 局重启一次（40 s） */
    static final String GYM_TEST = "kit_gym_game_tests_kit_gym_serve";
    static final int GYM_MAX_TICKS = 1_000_000_000;
    private static final int CHUNK_LOAD_TICKS = 1800;
    private static final String NAMESPACE = "fakesoldiers-gametest";
    private static final String ALLOW_LIST = "/gametest-max-ticks.tsv";

    private GameTestLimits() {}

    public static void validate(RegistryAccess registries) {
        Map<String, Integer> exceptions = readExceptions();
        registries.lookupOrThrow(Registries.TEST_INSTANCE).listElements().forEach(entry -> {
            var id = entry.key().identifier();
            if (!id.getNamespace().equals(NAMESPACE)) return;
            Integer exception = exceptions.remove(id.getPath());
            int limit = exception == null ? DEFAULT_MAX_TICKS : exception;
            int maxTicks = entry.value().maxTicks();
            if (maxTicks <= 0 || maxTicks > limit) {
                throw new IllegalStateException(id + " has maxTicks=" + maxTicks + ", expected 1.." + limit);
            }
            if (exception != null && maxTicks <= DEFAULT_MAX_TICKS) {
                throw new IllegalStateException("Remove obsolete GameTest timeout exception for " + id);
            }
        });
        if (!exceptions.isEmpty()) {
            throw new IllegalStateException("Unknown GameTest timeout exceptions: " + exceptions.keySet());
        }
    }

    public static String state(GameTestInfo test) {
        if (test.isDone()) return "finished";
        if (test.hasStarted()) return "running";
        // 超时时不能用 getTestInstanceBlockEntity()，它可能重新加载区块或抛出异常盖掉原始超时。
        var level = test.getLevel();
        var pos = test.getTestBlockPos();
        if (pos == null) return "waiting to start, no test position";
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return "waiting to start, test chunk unloaded at " + pos;
        if (!(chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) instanceof TestInstanceBlockEntity block))
            return "waiting to start, no test block at " + pos;
        var waiting = block.getStructureBoundingBox().intersectingChunks()
                .filter(c -> !level.areEntitiesActuallyLoadedAndTicking(c)).toList();
        if (waiting.isEmpty()) return "waiting to start, chunks ready";
        var first = waiting.getFirst();
        return "waiting to start, chunks=" + waiting.size() + " first=" + first
                + " forced=" + level.getForceLoadedChunks().contains(first.toLong())
                + " loaded=" + level.getChunkSource().hasChunk(first.x, first.z)
                + " ticking=" + level.isPositionEntityTicking(first.getWorldPosition());
    }

    public static long batchBudget(GameTestBatch batch) {
        long testTicks = batch.gameTestInfos().stream()
                .mapToLong(test -> (long) test.getTest().setupTicks() + test.getTimeoutTicks())
                .max().orElse(0);
        return testTicks + CHUNK_LOAD_TICKS + Math.max(ALIGN_PERIOD, 0);
    }

    private static Map<String, Integer> readExceptions() {
        Map<String, Integer> exceptions = new HashMap<>();
        try (var lines = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(GameTestLimits.class.getResourceAsStream(ALLOW_LIST), ALLOW_LIST),
                StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] fields = line.split("\t", 3);
                if (fields.length != 3 || fields[2].isBlank()) {
                    throw new IllegalStateException("Expected test ID, maxTicks and reason in " + ALLOW_LIST + ": " + line);
                }
                int maxTicks = Integer.parseInt(fields[1]);
                if (maxTicks <= DEFAULT_MAX_TICKS || maxTicks > (fields[0].equals(GYM_TEST) ? GYM_MAX_TICKS : MAX_EXCEPTION_TICKS)
                        || exceptions.putIfAbsent(fields[0], maxTicks) != null) {
                    throw new IllegalStateException("Invalid GameTest timeout exception: " + line);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + ALLOW_LIST, e);
        }
        return exceptions;
    }
}
