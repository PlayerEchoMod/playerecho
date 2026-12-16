package io.github.noncontextual.playerecho.deploy;

import com.google.gson.JsonArray;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/** Validate persisted deployment data before it can reach the world tick or entity APIs. */
public final class PearlRecord {
    private PearlRecord() {}

    public static String text(JsonObject object, String key) {
        return object.get(key) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : "";
    }

    public static boolean done(JsonObject member) {
        return member.get("done") instanceof JsonPrimitive p && p.isBoolean() && p.getAsBoolean();
    }

    public static double vertical(JsonObject member) { return member.has("vy") ? member.get("vy").getAsDouble() : -1; }

    public static List<JsonObject> members(JsonObject binding) {
        List<JsonObject> out = new ArrayList<>();
        if (binding.get("members") instanceof JsonArray rows) for (var row : rows) if (row instanceof JsonObject member) out.add(member);
        return out;
    }

    /** 绑定 v2（pearl_crew §2）：只记编队号与队员，members 发射时才解析写入 */
    public static boolean v2(JsonObject binding) {
        return binding.get("v") instanceof JsonPrimitive p && p.isNumber() && p.getAsDouble() == 2;
    }

    /** 投送玩家（队员）的成员行：{player: uuid}，没有 name / life / pearl */
    public static boolean player(JsonObject member) { return member.has("player"); }

    public static List<Integer> squads(JsonObject binding) {
        List<Integer> out = new ArrayList<>();
        if (binding.get("squads") instanceof JsonArray rows) for (var row : rows)
            if (row instanceof JsonPrimitive p && p.isNumber()) out.add(p.getAsInt());
        return out;
    }

    public static List<UUID> crew(JsonObject binding) {
        List<UUID> out = new ArrayList<>();
        if (binding.get("crew") instanceof JsonArray rows) for (var row : rows)
            if (row instanceof JsonPrimitive p && p.isString() && uuid(p.getAsString())) out.add(UUID.fromString(p.getAsString()));
        return out;
    }

    /**
     * 发射那一刻取兵（pearl_crew §2）：编队里当刻的待命兵，去掉被别的投送 / 隐身批次占着的（claimed）和还没上线、已不在待命的（life = null），
     * 再接上调用方已核过的队员。顺序 = 兵在前、队员在后，和散布下标一一对应
     */
    public static JsonArray resolve(Collection<String> staged, Predicate<String> claimed, Function<String, String> life, Collection<UUID> crew) {
        JsonArray out = new JsonArray();
        for (String name : staged) {
            if (claimed.test(name)) continue;
            String current = life.apply(name);
            if (current == null) continue;
            JsonObject member = new JsonObject();
            member.addProperty("name", name);
            member.addProperty("life", current);
            out.add(member);
        }
        for (UUID id : crew) {
            JsonObject member = new JsonObject();
            member.addProperty("player", id.toString());
            out.add(member);
        }
        return out;
    }

    public static boolean valid(JsonObject binding, int squadSlots) {
        try {
            String state = text(binding, "state");
            if (!Set.of("bound", "sending", "consumed", "unbound", "rebound", "invalid").contains(state) || !uuid(text(binding, "owner"))) return false;
            if (!validTargets(binding, squadSlots)) return false;
            boolean flying = state.equals("sending") || state.equals("consumed");
            if (!flying && !binding.has("members")) return true;
            if (!(binding.get("members") instanceof JsonArray rows) || rows.isEmpty() || rows.size() > 10000) return false;
            Set<String> names = new java.util.HashSet<>(), pearls = new java.util.HashSet<>();
            for (var row : rows) {
                if (!(row instanceof JsonObject member)) return false;
                if (player(member)) {
                    if (!uuid(text(member, "player")) || !names.add(text(member, "player")) || member.has("pearl")) return false;
                } else {
                    String name = text(member, "name");
                    if (!KitFamilies.savedMemberName(name) || !names.add(name) || !uuid(text(member, "life"))) return false;
                }
                if (member.has("done") && (!(member.get("done") instanceof JsonPrimitive p) || !p.isBoolean())) return false;
                if (member.has("pearl") && (!uuid(text(member, "pearl")) || !pearls.add(text(member, "pearl")))) return false;
                if (member.has("vy") && !number(member, "vy", -4, 0)) return false;
                if ((state.equals("sending") && !done(member)) || member.has("pearl"))
                    if (!number(member, "vx", -4, 4) || !number(member, "vz", -4, 4)) return false;
            }
            if (flying) {
                if (text(binding, "world").isEmpty() || !number(binding, "x", -30000000, 30000000)
                        || !number(binding, "y", -1000000, 1000000) || !number(binding, "z", -30000000, 30000000)) return false;
                if (!integer(binding, "cursor", 0, rows.size()) || !integer(binding, "batch", 1, 10000) || !integer(binding, "gap", 5, 100)) return false;
            }
            return true;
        } catch (RuntimeException malformed) {
            io.github.noncontextual.playerecho.brain.core.ModLog.dataFailure(DeploymentClaims.PEARL_KEY, malformed);
            return false;
        }
    }

    private static boolean validTargets(JsonObject binding, int squadSlots) {
        if (!v2(binding) || !(binding.get("squads") instanceof JsonArray squads) || !(binding.get("crew") instanceof JsonArray crew)) return false;
        if (squads.isEmpty() && crew.isEmpty() || squads.size() > squadSlots || crew.size() > 10000) return false;
        Set<Integer> numbers = new java.util.HashSet<>();
        for (var row : squads) {
            if (!(row instanceof JsonPrimitive p) || !p.isNumber()) return false;
            double n = p.getAsDouble();
            if (n != Math.rint(n) || n < 0 || n >= squadSlots || !numbers.add((int) n)) return false;
        }
        Set<String> players = new java.util.HashSet<>();
        for (var row : crew) if (!(row instanceof JsonPrimitive p) || !p.isString() || !uuid(p.getAsString()) || !players.add(p.getAsString())) return false;
        return true;
    }

    private static boolean uuid(String value) {
        try { return UUID.fromString(value).toString().equalsIgnoreCase(value); }
        catch (IllegalArgumentException malformed) { return false; }
    }

    private static boolean number(JsonObject object, String key, double min, double max) {
        if (!(object.get(key) instanceof JsonPrimitive p) || !p.isNumber()) return false;
        double value = p.getAsDouble();
        return Double.isFinite(value) && value >= min && value <= max;
    }

    private static boolean integer(JsonObject object, String key, int min, int max) {
        return number(object, key, min, max) && object.get(key).getAsDouble() == Math.rint(object.get(key).getAsDouble());
    }
}
