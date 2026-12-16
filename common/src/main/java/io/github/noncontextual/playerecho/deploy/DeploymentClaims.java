package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonArray;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Read claims from their original records; no second roster can drift. */
public final class DeploymentClaims {
    public static final String PEARL_KEY = "pearlDeployment", BATCH_KEY = "deploymentBatches";
    public record Unit(String name, String life) {}
    public record Claim(String kind, String id, String owner, Unit unit) {}

    private DeploymentClaims() {}

    /** 本存档的珍珠投送绑定表；没有就建（PearlRodPanel、PearlDeployment 写行；AG1128 R9 S-T6：这两段只有这里碰 WorldState.root()） */
    public static JsonObject pearls() {
        return table(PEARL_KEY);
    }

    /** 本存档的隐身 / 滑翔投送批次表；没有就建（StealthDeployment、GlideCall 写行） */
    static JsonObject batches() {
        return table(BATCH_KEY);
    }

    /** 只读：没有这一段或不是对象返回 null，不建 */
    public static JsonObject pearlsOrNull() {
        return WorldState.root().get(PEARL_KEY) instanceof JsonObject o ? o : null;
    }

    public static JsonObject batchesOrNull() {
        return WorldState.root().get(BATCH_KEY) instanceof JsonObject o ? o : null;
    }

    public static String batchOwner(String task) {
        var batches = batchesOrNull();
        return batches != null && batches.get(task) instanceof JsonObject batch ? PearlRecord.text(batch, "owner") : "";
    }

    private static JsonObject table(String key) {
        var root = WorldState.root();
        if (!(root.get(key) instanceof JsonObject)) root.add(key, new JsonObject());
        return root.getAsJsonObject(key);
    }

    /** 只有已经出发的出兵占兵：分配 / 绑定只是预定、中断的批次不占（DEP1206 B1，deploy_1206 裁决 5） */
    static List<Claim> readCurrent(int squadSlots) {
        return read(WorldState.root(), squadSlots);
    }

    public static List<Claim> read(JsonObject root, int squadSlots) {
        List<Claim> claims = new ArrayList<>();
        if (root.get(PEARL_KEY) instanceof JsonObject rods) for (var row : rods.entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || !PearlRecord.valid(record, squadSlots)
                    || !Set.of("sending", "consumed").contains(PearlRecord.text(record, "state"))) continue;
            append(claims, "pearl", row.getKey(), record);
        }
        if (root.get(BATCH_KEY) instanceof JsonObject batches) for (var row : batches.entrySet()) {
            if (!(row.getValue() instanceof JsonObject record) || record.has("interrupted") || !validBatch(record)) continue;
            append(claims, PearlRecord.text(record, "kind"), row.getKey(), record);
        }
        return List.copyOf(claims);
    }

    private static void append(List<Claim> claims, String kind, String id, JsonObject record) {
        for (JsonObject member : PearlRecord.members(record)) if (!PearlRecord.done(member) && !PearlRecord.player(member))
            claims.add(new Claim(kind, id, PearlRecord.text(record, "owner"),
                    new Unit(PearlRecord.text(member, "name"), PearlRecord.text(member, "life"))));
    }

    private static boolean validBatch(JsonObject record) {
        if (!Set.of("stealth", "glide").contains(PearlRecord.text(record, "kind"))
                || !(Set.of("active", "concealed", "warming", "landing", "landed", "revealing", "enroute").contains(PearlRecord.text(record, "state"))
                    || PearlRecord.text(record, "kind").equals("glide") && PearlRecord.text(record, "state").equals("waiting"))
                || !uuid(PearlRecord.text(record, "owner")) || !(record.get("members") instanceof JsonArray rows)
                || rows.isEmpty() || rows.size() > 10000) return false;
        Set<String> names = new HashSet<>();
        for (var row : rows) {
            if (!(row instanceof JsonObject member)) return false;
            String name = PearlRecord.text(member, "name");
            if (!KitFamilies.savedMemberName(name) || !names.add(name) || !uuid(PearlRecord.text(member, "life"))) return false;
            if (member.has("done") && (!(member.get("done") instanceof com.google.gson.JsonPrimitive p) || !p.isBoolean())) return false;
        }
        return true;
    }

    private static boolean uuid(String value) {
        try { return UUID.fromString(value).toString().equalsIgnoreCase(value); }
        catch (IllegalArgumentException invalid) { return false; }
    }
}
