package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * gate_network_1210 §1.1：门跨重启保留。停服时把开好、没在拆的批次（门的形状、网络开关、归属军队、批次号）写进 playerecho.json 的 {@link #KEY}，
 * 方块留在世界里，GateJournal 里这些格的记录标成网络门（开服恢复不还原）；开服恢复后按存档重建。重建不了（军队没了、世界没了、记录坏了）的批次照旧还原方块。
 * 没正常停服（崩溃）时没有存档、记录也没标，GateJournal 照旧全还原
 */
public final class GateSave {
    public static final String KEY = "gateNetwork";

    private GateSave() {}

    /** 停服前（NullStrike.runtimeStopping，在 closeAll 之前）：先写存档、标网络门，写盘成功才把批次放下；写不成就留给 closeAll 照旧还原 */
    public static void stopping(MinecraftServer server) {
        JsonArray out = new JsonArray();
        List<GateBatches.Batch> kept = new ArrayList<>();
        for (GateBatches.Batch b : List.copyOf(GateBatches.all())) {
            StrikeJob j = b.job;
            if (j.closingDown.closing || j.finished || !j.all || j.gateCount() == 0 || j.army == null) continue;
            if (b.auto() && !b.kept()) continue;
            try {
                JsonArray gates = j.saveGates();
                if (gates.isEmpty()) continue;
                JsonObject row = new JsonObject();
                row.addProperty("army", j.army.faction());
                if (b.owner != null) row.addProperty("holder", b.owner.toString());
                row.addProperty("batchNo", b.slot);
                row.addProperty("byHand", !b.auto());
                row.addProperty("dimension", io.github.noncontextual.playerecho.brain.mt.WorldScope.id(j.world));
                row.addProperty("title", j.targetName == null ? "" : j.targetName);
                row.addProperty("network", j.network);
                row.add("doors", gates);
                out.add(row);
                kept.add(b);
            } catch (RuntimeException e) {
                ModLog.dataFailure(KEY, e);
            }
        }
        for (GateBatches.Batch b : kept) GateJournal.hold(b.job.world, b.job.heldPositions(), true);
        if (out.isEmpty()) WorldState.root().remove(KEY);
        else WorldState.root().add(KEY, out);
        if (!WorldState.save()) {
            for (GateBatches.Batch b : kept) GateJournal.hold(b.job.world, b.job.heldPositions(), false);
            WorldState.root().remove(KEY);
            ModLog.LOG.warn("[gate save] 存档写不进去，门照旧在停服时还原");
            return;
        }
        for (GateBatches.Batch b : kept) GateBatches.detach(b);
        if (!out.isEmpty()) ModLog.LOG.info("[gate save] {} 批门留到下次开服", out.size());
    }

    /** 开服恢复（WorldState 的 recover，GateJournal.recover 之后）：重建成功的批次放回普通记录；失败的与没人认领的网络门记录按批次还原 */
    public static void recover(MinecraftServer server) {
        if (!(WorldState.root().get(KEY) instanceof JsonArray rows)) {
            GateJournal.recover(server, true);
            return;
        }
        int restored = 0, dropped = 0;
        for (var e : rows) {
            try {
                JsonObject row = e.getAsJsonObject();
                ServerLevel world = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(row.get("dimension").getAsString())));
                GateArmy army = NullStrike.gateRoster.army(row.get("army").getAsString());
                if (world == null || army == null) throw new IllegalStateException("army or world gone: " + row.get("army") + " " + row.get("dimension"));
                UUID owner = row.has("holder") ? UUID.fromString(row.get("holder").getAsString()) : null;
                StrikeJob job = StrikeJob.restore(world, new StrikeSettings(), owner, row.get("title").getAsString(), row.getAsJsonArray("doors"));
                if (job == null) throw new IllegalStateException("no gates");
                job.army = army;
                job.network = network(row);
                GateBatches.restored(job, owner, row.get("batchNo").getAsInt(), row.get("byHand").getAsBoolean());
                GateJournal.hold(world, job.heldPositions(), false);
                restored++;
            } catch (RuntimeException failure) {
                ModLog.dataFailure(KEY, failure);
                dropped++;
            }
        }
        WorldState.root().remove(KEY);
        var orphans = GateJournal.recover(server, true);
        WorldState.save();
        ModLog.LOG.info("[gate save] 开服放回 {} 批门，{} 批重建不了，还原方块 {} 格", restored, dropped, orphans.restored());
    }

    static boolean network(JsonObject row) {
        if (row.get("network") instanceof com.google.gson.JsonPrimitive p && p.isBoolean()) return p.getAsBoolean();
        return true;
    }
}
