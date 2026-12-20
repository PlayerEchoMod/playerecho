package io.github.noncontextual.playerecho.army;

import java.util.List;
import java.util.UUID;
import static io.github.noncontextual.playerecho.army.Tokens.*;

public final class GtArmies {
    public static boolean syncJoin, holdJoin;
    public static Boolean waiting;

    public static boolean waitForBatch(net.minecraft.server.MinecraftServer server) {
        if (holdJoin) return true;
        if (!syncJoin) return false;
        if (waiting == null) waiting = BotSpawning.PENDING.entrySet().stream().anyMatch(e ->
                BotProfiles.online(server, e.getKey()) == null && e.getValue().waited()[0] < BotSpawning.SPAWN_TIMEOUT);
        return waiting;
    }

    private GtArmies() {}

    public static void forget(String id) {
        if ("null".equals(id)) return;
        LeaderArmy.removeArmy(id);
        TABLE.remove(id);
    }

    /**
     * 只在 GameTest：各军队归属人的快照 / 还原（GlobalSwitches 在一批测试前后用）。归属人落盘、跨测试留着——上一批里带过信物的测试首领
     * 会让后面所有「直接生成、认召唤者」的测试里的兵改成等他回来。只动内存，不写盘
     */
    public static java.util.Map<String, List<String>> holders() {
        java.util.Map<String, List<String>> out = new java.util.TreeMap<>();
        // everHeld（「这支军队有没有过首领」，补稿 §2）也要跟着还原：不还原时一个信物测试之后，后面的测试里召唤者不再算自己人，兵不跟（full26 117 红）
        for (var e : TABLE.entrySet()) if (e.getValue().holder != null || e.getValue().everHeld) out.put(e.getKey(), List.of(String.valueOf(e.getValue().holder), String.valueOf(e.getValue().holderName),
                String.valueOf(e.getValue().carried), String.valueOf(e.getValue().away), String.valueOf(e.getValue().returning), String.valueOf(e.getValue().everHeld)));
        return out;
    }

    public static void restoreHolders(java.util.Map<String, List<String>> saved) {
        for (var e : TABLE.entrySet()) {
            List<String> was = saved.get(e.getKey());
            Entry t = e.getValue();
            t.holder = was == null || was.get(0).equals("null") ? null : UUID.fromString(was.get(0));
            t.holderName = was == null || was.get(1).equals("null") ? null : was.get(1);
            t.everHeld = was != null && Boolean.parseBoolean(was.get(5));
            t.carried = was == null || Boolean.parseBoolean(was.get(2));
            t.away = was != null && Boolean.parseBoolean(was.get(3));
            t.returning = was != null && Boolean.parseBoolean(was.get(4));
        }
    }

    /** 只在 GameTest：这名测试首领收尾时不再是任何军队的归属人 */
    public static void releaseHolder(UUID player) {
        for (Entry e : TABLE.values()) if (player.equals(e.holder)) { e.holder = null; e.holderName = null; e.carried = true; e.away = e.returning = false; }
    }
}
