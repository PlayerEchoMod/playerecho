package io.github.noncontextual.playerecho.deploy;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Set;

/**
 * 真人首领个人的进门目的地（gate_network_1210 §12.1 #2①）：随机 / 自己开的某几批门 / 离某人最近的网络门。
 * 存在首领的军队设置里（LeaderArmy.gateDest，随 leaderOrders 落盘）；门本身不再绑去向
 */
public record GateRoute(Kind kind, Set<Integer> slots, String track) {
    public enum Kind { RANDOM, GROUP, TRACK }

    public static final GateRoute RANDOM = new GateRoute(Kind.RANDOM, Set.of(), null);

    public static GateRoute group(Set<Integer> slots) {
        return new GateRoute(Kind.GROUP, Set.copyOf(slots), null);
    }

    public static GateRoute track(String name) {
        return new GateRoute(Kind.TRACK, Set.of(), name);
    }

    public String label() {
        return switch (kind) {
            case RANDOM -> "随机一扇网络门";
            case GROUP -> "我的第 " + slots.stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining("、")) + " 批门";
            case TRACK -> "跟踪 " + track + "，优先选其附近出口";
        };
    }

    /** 首页「个人去向」一行的短写：随机 / 第 N 批 / 跟踪 xxx */
    public String shortLabel() {
        return switch (kind) {
            case RANDOM -> "随机";
            case GROUP -> "第 " + slots.stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining("、")) + " 批";
            case TRACK -> "跟踪 " + track;
        };
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("mode", kind.name());
        JsonArray s = new JsonArray();
        for (int n : slots.stream().sorted().toList()) s.add(n);
        o.add("batches", s);
        if (track != null) o.addProperty("follow", track);
        return o;
    }

    /** 读不懂（字段缺失或值无效）一律按随机 */
    public static GateRoute read(com.google.gson.JsonElement e) {
        if (!(e instanceof JsonObject o) || !(o.get("mode") instanceof com.google.gson.JsonPrimitive m) || !m.isString()) return RANDOM;
        return switch (m.getAsString()) {
            case "TRACK" -> o.get("follow") instanceof com.google.gson.JsonPrimitive f && f.isString() ? track(f.getAsString()) : RANDOM;
            case "GROUP" -> {
                Set<Integer> slots = new HashSet<>();
                if (o.get("batches") instanceof JsonArray a) for (var s : a) if (s.isJsonPrimitive() && s.getAsJsonPrimitive().isNumber()) slots.add(s.getAsInt());
                yield slots.isEmpty() ? RANDOM : group(slots);
            }
            default -> RANDOM;
        };
    }
}
