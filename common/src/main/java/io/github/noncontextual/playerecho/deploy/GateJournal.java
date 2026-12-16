package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** A write-ahead log: a missing runtime job is closed by restoring only unchanged placed blocks. */
public final class GateJournal {
    public static final String KEY = "leaderGateBlocks", CHUNKS = "leaderGateChunks";
    public record Recovery(int restored, int preserved, int invalid) {}

    private GateJournal() {}

    /**
     * Closing a gate restores its blocks in memory only. The record stays (marked closed) so a crash before those chunks reach
     * disk is still repaired on startup; it is retired by a later vanilla save instead of a synchronous whole-world flush.
     * A flushing save (stop, /save-all flush) proves the chunks are on disk; an autosave only queues chunk IO, so a closed
     * record waits for the next save after the one it was first seen in.
     */
    public static void register() {
        Hooks.AFTER_SAVE.register((server, flush, force) -> retireClosed(flush));
    }

    public static boolean retireClosed(boolean flushed) {
        boolean removed = false;
        for (String key : new String[]{KEY, CHUNKS}) {
            if (!(WorldState.root().get(key) instanceof JsonObject all)) continue;
            for (var entry : new ArrayList<>(all.entrySet())) {
                if (!(entry.getValue() instanceof JsonObject row) || !closed(row)) continue;
                if (flushed || row.has("saved")) { all.remove(entry.getKey()); removed = true; }
                else row.addProperty("saved", true);
            }
        }
        if (removed) WorldState.save();
        return removed;
    }

    private static boolean closed(JsonObject row) {
        return row.get("closed") instanceof JsonPrimitive flag && flag.isBoolean() && flag.getAsBoolean();
    }

    private static boolean ownedByLiveJob(JsonObject all, String id) {
        return all.get(id) instanceof JsonObject row && !closed(row);
    }

    private static String key(ServerLevel world, BlockPos position) {
        return world.dimension().identifier() + "/" + position.asLong();
    }

    private static JsonObject records() { return records(KEY); }

    private static JsonObject records(String key) {
        if (!(WorldState.root().get(key) instanceof JsonObject)) WorldState.root().add(key, new JsonObject());
        return WorldState.root().getAsJsonObject(key);
    }

    public static boolean prepareChunks(ServerLevel world, java.util.Collection<net.minecraft.world.level.ChunkPos> chunks) {
        JsonObject all = records(CHUNKS);
        Map<String, JsonObject> added = new LinkedHashMap<>();
        for (var chunk : chunks) {
            if (world.getForceLoadedChunks().contains(chunk.toLong())) continue;
            String id = world.dimension().identifier() + "/" + chunk.toLong();
            if (ownedByLiveJob(all, id)) return false;
            JsonObject row = new JsonObject();
            row.addProperty("dimension", WorldScope.id(world)); row.addProperty("chunk", chunk.toLong());
            added.put(id, row);
        }
        if (added.isEmpty()) return true;
        Map<String, com.google.gson.JsonElement> replaced = new LinkedHashMap<>();
        added.keySet().forEach(id -> { if (all.has(id)) replaced.put(id, all.get(id)); });
        added.forEach(all::add);
        if (WorldState.save()) return true;
        added.keySet().forEach(all::remove);
        replaced.forEach(all::add);
        return false;
    }

    public static void closeChunk(ServerLevel world, net.minecraft.world.level.ChunkPos chunk) {
        close(records(CHUNKS), world.dimension().identifier() + "/" + chunk.toLong());
    }

    private static void close(JsonObject all, String id) {
        if (all.get(id) instanceof JsonObject row) { row.addProperty("closed", true); row.remove("saved"); }
    }

    public static boolean prepare(ServerLevel world, Map<BlockPos, BlockState> changes) {
        JsonObject all = records();
        Map<String, JsonObject> added = new LinkedHashMap<>();
        for (var entry : changes.entrySet()) {
            BlockPos position = entry.getKey();
            if (world.getBlockState(position).equals(entry.getValue())) continue;
            String id = key(world, position);
            // A live gate owns its position until it closes; a closed record only awaits retirement and may be replaced.
            if (ownedByLiveJob(all, id)) return false;
            JsonObject row = new JsonObject();
            row.addProperty("dimension", WorldScope.id(world));
            row.addProperty("position", position.asLong());
            row.add("before", BlockState.CODEC.encodeStart(JsonOps.INSTANCE, world.getBlockState(position)).getOrThrow());
            row.add("after", BlockState.CODEC.encodeStart(JsonOps.INSTANCE, entry.getValue()).getOrThrow());
            added.put(id, row);
        }
        Map<String, com.google.gson.JsonElement> replaced = new LinkedHashMap<>();
        added.keySet().forEach(id -> { if (all.has(id)) replaced.put(id, all.get(id)); });
        added.forEach(all::add);
        if (WorldState.save()) return true;
        added.keySet().forEach(all::remove);
        replaced.forEach(all::add);
        return false;
    }

    public static void close(ServerLevel world, BlockPos position) { close(records(), key(world, position)); }

    /** gate_network_1210 §1.1：停服时留着的门，这些格的记录标成网络门，开服恢复时不还原（GateSave 重建后再放回普通记录） */
    public static void hold(ServerLevel world, java.util.Collection<BlockPos> positions, boolean held) {
        JsonObject all = records();
        for (BlockPos p : positions)
            if (all.get(key(world, p)) instanceof JsonObject row && !closed(row)) {
                if (held) row.addProperty("network", true);
                else row.remove("network");
            }
    }

    private static boolean network(JsonObject row) {
        return row.get("network") instanceof JsonPrimitive flag && flag.isBoolean() && flag.getAsBoolean();
    }

    public static Recovery recover(MinecraftServer server) {
        return recover(server, false);
    }

    /** held = true：只还原仍标着网络门的记录（GateSave 开服重建后没人认领的），不碰别的记录与区块票 */
    public static Recovery recover(MinecraftServer server, boolean held) {
        JsonObject all = records();
        int restored = 0, preserved = 0, invalid = 0;
        var done = new ArrayList<String>();
        var released = new ArrayList<String>();
        java.util.Set<ServerLevel> worlds = new java.util.LinkedHashSet<>();
        for (var entry : new ArrayList<>(all.entrySet())) {
            try {
                JsonObject row = entry.getValue().getAsJsonObject();
                if (network(row) != held) continue;
                ServerLevel world = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(row.get("dimension").getAsString())));
                if (world == null) { invalid++; continue; }
                if (!(row.get("position") instanceof JsonPrimitive number) || !number.isNumber()) { invalid++; continue; }
                BlockPos position = BlockPos.of(number.getAsLong());
                if (position.getY() < world.getMinY() || position.getY() > world.getMaxY()) { invalid++; continue; }
                var before = BlockState.CODEC.parse(JsonOps.INSTANCE, row.get("before")).result();
                var after = BlockState.CODEC.parse(JsonOps.INSTANCE, row.get("after")).result();
                if (before.isEmpty() || after.isEmpty()) { invalid++; continue; }
                if (world.getBlockState(position).equals(after.get())) {
                    world.setBlock(position, before.get(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
                    restored++;
                } else preserved++;
                done.add(entry.getKey());
                worlds.add(world);
            } catch (RuntimeException malformed) {
                ModLog.dataFailure(KEY + "." + entry.getKey(), malformed);
                invalid++;
            }
        }
        JsonObject chunks = records(CHUNKS);
        if (!held) for (var entry : new ArrayList<>(chunks.entrySet())) {
            try {
                JsonObject row = entry.getValue().getAsJsonObject();
                ServerLevel world = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(row.get("dimension").getAsString())));
                if (world == null) { invalid++; continue; }
                var chunk = new net.minecraft.world.level.ChunkPos(row.get("chunk").getAsLong());
                world.setChunkForced(chunk.x, chunk.z, false);
                worlds.add(world); released.add(entry.getKey());
            } catch (RuntimeException malformed) {
                ModLog.dataFailure(CHUNKS + "." + entry.getKey(), malformed);
                invalid++;
            }
        }
        try {
            // Retire the write-ahead records only after restored blocks and ticket ownership reach disk.
            for (ServerLevel world : worlds) world.save(null, true, false);
            done.forEach(all::remove);
            released.forEach(chunks::remove);
            if (!worlds.isEmpty()) WorldState.save();
        } catch (RuntimeException failure) {
            ModLog.LOG.error("Gate cleanup could not be flushed; recovery records retained", failure);
            invalid += done.size() + released.size();
        }
        if (restored + preserved + invalid > 0) ModLog.LOG.info("[gate recovery] restored={} preserved={} unresolved={}", restored, preserved, invalid);
        return new Recovery(restored, preserved, invalid);
    }
}
