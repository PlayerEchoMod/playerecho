package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import net.minecraft.server.level.ServerPlayer;

/** Consume a confirmed draft on disk before any spawn request or squad transfer can happen. */
public final class GenerationCommit {
    public static final String KEY = "generationCommits";
    static final Map<UUID, String> SETTLED = new ConcurrentHashMap<>();
    private GenerationCommit() {}

    public record Outcome(int generated, int transferred, String text) {
        boolean changed() { return generated + transferred > 0; }
    }

    public record Result(boolean changed, boolean saved, String text) {}

    public record Member(String life, int squad) {}

    public static Result run(ServerPlayer player, String faction, StrikeSettings settings, StrikeSettings input,
                      Supplier<Map<String, Member>> members, Function<StrikeSettings, Outcome> operation) {
        JsonObject root = WorldState.root();
        if (root.has(KEY) && !(root.get(KEY) instanceof JsonObject)
                || root.has(StrikeStore.KEY) && !(root.get(StrikeStore.KEY) instanceof JsonObject))
            return new Result(false, false, "生成保存记录格式异常，未执行；请保留存档检查");
        boolean hadCommits = root.has(KEY), hadSettings = root.has(StrikeStore.KEY);
        JsonObject commits = hadCommits ? root.getAsJsonObject(KEY) : new JsonObject();
        String owner = player.getStringUUID();
        JsonElement previousCommit = commits.get(owner);
        if (previousCommit != null && (!(previousCommit instanceof JsonObject old) || !valid(owner, old)))
            return new Result(false, false, "你的生成保存记录无法核对，未执行；请保留存档检查");
        JsonElement previousSettings = hadSettings ? root.getAsJsonObject(StrikeStore.KEY).get(owner) : null;
        if (previousSettings != null) previousSettings = previousSettings.deepCopy();
        StrikeSettings kept = new StrikeSettings();
        kept.copyGenerationFrom(settings);
        StrikeSettings draft = StrikeStore.fromJson(StrikeStore.toJson(input));
        JsonObject record = new JsonObject();
        record.addProperty("id", UUID.randomUUID().toString());
        record.addProperty("owner", owner);
        record.addProperty("state", "submitted");
        record.add("draft", StrikeStore.toJson(draft));
        if (!ContentRegistry.NULL.equals(faction)) record.addProperty("army", faction);
        record.add("members", new JsonArray());
        settings.clearGeneration();
        StrikeStore.write(root, player.getUUID(), faction, settings);
        commits.add(owner, record);
        root.add(KEY, commits);
        if (!WorldState.save()) {
            settings.copyGenerationFrom(kept);
            restore(commits, owner, previousCommit);
            if (!hadCommits) root.remove(KEY);
            if (!hadSettings) root.remove(StrikeStore.KEY);
            else restore(root.getAsJsonObject(StrikeStore.KEY), owner, previousSettings);
            return new Result(false, false, "保存失败，未生成或调入；本次输入已保留");
        }
        var before = members.get();
        Outcome outcome;
        try {
            outcome = operation.apply(draft);
        } catch (RuntimeException failure) {
            record.addProperty("state", "interrupted");
            record.add("members", changes(before, members.get()));
            try { WorldState.save(); }
            catch (RuntimeException saveFailure) { failure.addSuppressed(saveFailure); }
            throw failure;
        }
        record.addProperty("state", outcome.changed() ? "complete" : "no_effect");
        record.addProperty("generated", outcome.generated());
        record.addProperty("transferred", outcome.transferred());
        record.add("members", changes(before, members.get()));
        settle(settings, outcome.changed() ? draft : kept, outcome);
        StrikeStore.write(root, player.getUUID(), faction, settings);
        if (!WorldState.save()) {
            if (!outcome.changed()) return new Result(false, false, outcome.text() + "；输入仍保留，保存未完成");
            // The disk still holds the consumed input next to a submitted record; keeping the setup now would invite a second run.
            settings.clearGeneration();
            StrikeStore.write(root, player.getUUID(), faction, settings);
            return new Result(true, false, outcome.text() + "；结果保存未完成，请先核对军队，勿重复生成");
        }
        if (outcome.changed()) SETTLED.put(player.getUUID(), PearlRecord.text(record, "id"));
        return new Result(outcome.changed(), true, outcome.text());
    }

    /** Free-add counts and people stay as the next setup; an executed fill plan is a snapshot of live gaps and is consumed. */
    public static void settle(StrikeSettings settings, StrikeSettings draft, Outcome outcome) {
        if (!outcome.changed() || draft.fillScope < 0) settings.copyGenerationFrom(draft);
        else settings.clearGeneration();
    }

    private static void restore(JsonObject object, String key, JsonElement value) {
        if (value == null) object.remove(key); else object.add(key, value);
    }

    private static JsonArray changes(Map<String, Member> before, Map<String, Member> after) {
        JsonArray rows = new JsonArray();
        after.forEach((name, member) -> {
            var old = before.get(name);
            if (member.equals(old)) return;
            JsonObject row = new JsonObject();
            row.addProperty("name", name);
            row.addProperty("life", member.life());
            row.addProperty("squad", member.squad());
            row.addProperty("kind", old != null && old.life().equals(member.life()) ? "transfer" : "generate");
            if (old != null) row.addProperty("previousSquad", old.squad());
            rows.add(row);
        });
        return rows;
    }

    private static boolean valid(String owner, JsonObject record) {
        try {
            if (!UUID.fromString(owner).toString().equalsIgnoreCase(owner)
                    || !PearlRecord.text(record, "owner").equals(owner)
                    || !UUID.fromString(PearlRecord.text(record, "id")).toString().equalsIgnoreCase(PearlRecord.text(record, "id"))) return false;
            return Set.of("submitted", "complete", "no_effect", "interrupted").contains(PearlRecord.text(record, "state"))
                    && record.get("draft") instanceof JsonObject && record.get("members") instanceof JsonArray;
        } catch (IllegalArgumentException malformed) {
            io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure(KEY + ".owner", malformed);
            return false;
        }
    }

    public static void recover() {
        if (!(WorldState.root().get(KEY) instanceof JsonObject commits)) return;
        boolean changed = false;
        for (var entry : commits.entrySet()) if (entry.getValue() instanceof JsonObject record
                && valid(entry.getKey(), record) && PearlRecord.text(record, "state").equals("submitted")) {
            record.addProperty("state", "interrupted");
            ModLog.LOG.warn("Generation submission {} interrupted; retained for review, not replayed", PearlRecord.text(record, "id"));
            changed = true;
        }
        if (changed) WorldState.save();
    }

    /** 停服清（RuntimeState，AG1128 R6 S-T1） */
    public static void clear() {
        SETTLED.clear();
    }
}
