package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.TeamCache;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 军队主目标：点名、合法性、消失 */
public final class PrimaryTarget {
    private final LeaderArmy army;

    PrimaryTarget(LeaderArmy army) {
        this.army = army;
    }

    /** 首要目标（stance_v3 §2）：编队号 → 玩家 UUID（只存非空的）；名字只作显示，随 primary 落盘 */
    public final Map<Integer, java.util.Set<UUID>> primary = new java.util.TreeMap<>();
    /** 第 squad 队的首要目标（面板读；没有为空集） */
    public java.util.Set<UUID> primary(int squad) {
        java.util.Set<UUID> s = primary.get(squad);
        return s == null ? java.util.Set.of() : java.util.Collections.unmodifiableSet(s);
    }

    /** 首要目标的显示名：在线按现名，否则按设下时记的名字 */
    public String primaryName(MinecraftServer server, UUID id) {
        ServerPlayer q = server == null ? null : server.getPlayerList().getPlayer(id);
        return q != null ? q.getName().getString() : army.primaryNames.getOrDefault(id, id.toString());
    }

    /** 这几队的首要目标换成 ids（UUID → 名字，按给的顺序；空 = 清空）。不再在集合里的目标的进行中攻击结束（回移动命令）；返回改了几队 */
    public int primary(MinecraftServer server, List<Squad> sqs, Map<UUID, String> ids) {
        int n = 0;
        for (Squad sq : sqs) {
            java.util.Set<UUID> cur = primary.get(sq.no);
            if (ids.isEmpty() ? cur == null : cur != null && cur.equals(ids.keySet())) continue;
            if (ids.isEmpty()) primary.remove(sq.no);
            else primary.put(sq.no, new java.util.LinkedHashSet<>(ids.keySet()));
            UnitOrders.Temp t = sq.state.temp();
            if (t != null && t.primary() && !ids.containsKey(t.target())) army.revert(server, sq);
            n++;
        }
        army.primaryNames.putAll(ids);
        army.primaryNames.keySet().removeIf(id -> primary.values().stream().noneMatch(set -> set.contains(id)));
        return n;
    }

    /**
     * 玩家 id 真阵亡（不死图腾挡下的不算）或下线（作者 11-07）：从每支军队每个编队的首要目标里移除，正因它打着的攻击结束、回移动命令。返回是否有改动
     */
    public static boolean primaryGone(MinecraftServer server, UUID id, String why) {
        boolean any = false;
        for (LeaderArmy a : LeaderArmy.ARMIES.values()) {
            String name = a.primaryPick.primaryName(server, id);
            for (var it = a.primaryPick.primary.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (!e.getValue().remove(id)) continue;
                any = true;
                Squad sq = a.squads[e.getKey()];
                UnitOrders.Temp t = sq.state.temp();
                if (t != null && t.primary() && t.target().equals(id)) {
                    a.revert(server, sq);
                }
                if (server != null) a.tell(server, sq.label() + "：" + name + " " + why + "，已从首要目标里移除");
                if (e.getValue().isEmpty()) it.remove();
            }
            a.primaryNames.keySet().removeIf(k -> a.primaryPick.primary.values().stream().noneMatch(set -> set.contains(k)));
        }
        return any;
    }

    /** 能当首要目标去打的：在线、活着、不是创造 / 旁观、不是自己人 */
    public boolean legalPlayerTarget(MinecraftServer server, ServerPlayer q) {
        return canNamePrimary(server, null, q);
    }

    /** 信物刚换手时，归属扫描可能还没运行。提交和列头像都检查发令者此刻持有的信物。 */
    public boolean canNameEnemy(MinecraftServer server, ServerPlayer issuer, ServerPlayer q) {
        if (army.friend(server, q)) return false;
        if (issuer == null) return true;
        if (q == issuer || TeamCache.teammate(issuer, q)) return false;
        BotUnit unit = NullArmy.unitOf(q);
        return unit == null || unit.standalone() || !Tokens.carries(issuer, unit.faction());
    }

    public boolean canNamePrimary(MinecraftServer server, ServerPlayer issuer, ServerPlayer q) {
        return q != null && q.isAlive() && !q.isRemoved() && Relations.targetablePlayer(q) && canNameEnemy(server, issuer, q);
    }

    /**
     * 首要目标要不要发攻击指令去猎杀：只有跟随（锚点 = 首领 / 某队 / 某玩家，有跟随视距圈管着）；坚守原地、驻扎、巡逻、自由活动不发——攻击指令换掉移动命令、
     * 没有牵引区，等于把兵带出区（作者 11-08）。没认出的命令按出兵默认（跟随）
     */
    public static boolean huntsPrimary(LeaderOrderSpec.Option order) {
        return order == null || "leader".equals(order.effect("anchor"));
    }
}
