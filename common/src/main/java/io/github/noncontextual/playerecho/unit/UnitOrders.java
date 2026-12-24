package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class UnitOrders {
    public static final String FOLLOW = "follow";

    private UnitOrders() {}

    /** 点：维度 + 坐标 + 朝向（固定锚点的"首领"记录用） */
    public record Pt(String world, double x, double y, double z, float yaw) {
        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("world", world);
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("z", z);
            o.addProperty("yaw", yaw);
            return o;
        }

        /** 读存档：缺字段、类型不对、坐标不是有限数或出了世界水平边界的返回 null（审计 #9） */
        public static Pt of(JsonElement e, String key) {
            if (e == null || e.isJsonNull()) return null;
            try {
                JsonObject o = e.getAsJsonObject();
                double x = o.get("x").getAsDouble(), y = o.get("y").getAsDouble(), z = o.get("z").getAsDouble();
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || Math.abs(x) > 3.0E7 || Math.abs(z) > 3.0E7 || Math.abs(y) > 3.0E7)
                    throw new IllegalArgumentException("Invalid order coordinates");
                return new Pt(o.get("world").getAsString(), x, y, z, o.has("yaw") ? o.get("yaw").getAsFloat() : 0);
            } catch (RuntimeException ex) {
                ModLog.dataFailure(key, ex);
                return null;
            }
        }

        public static Pt at(Entity p, float yaw) {
            return new Pt(WorldScope.id(p), p.getX(), p.getY(), p.getZ(), yaw);
        }

        boolean samePos(Pt o) {
            return o != null && world.equals(o.world) && x == o.x && y == o.y && z == o.z;
        }

        public Vec3 vec() {
            return new Vec3(x, y, z);
        }

        public double dist(Entity e) {
            double dx = e.getX() - x, dy = e.getY() - y, dz = e.getZ() - z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        public String coords() {
            return String.format(Locale.ROOT, "%.0f %.0f %.0f", x, y, z);
        }
    }

    /** 每兵采点：驻扎点、无点自由活动中心、就地点各按维度一份；目的地阵位（驻扎带目的地）；自由活动到不了时自己的中心；在不在去目的地的路上 */
    public static final class Pts {
        public final Map<String, Pt> hold = new LinkedHashMap<>(), free = new LinkedHashMap<>(), local = new LinkedHashMap<>();
        public Pt slot, freeAt;
        /** gapFor 这个站格离最近队友站格的水平距离（分格时算）；slot 换成别的点后作废 */
        public Pt gapFor;
        public double gap = Double.NaN;
        public boolean travel;
        /** 去目的地的计时起点；−1 = 下一次在场时从那一 tick 起算（读档后、冻结兵出门，审计 #5） */
        public long travelStart = -1;

        /** 这名兵还没听到新指令时，它按旧指令用的点（§4.5：听到之后才按新状态算站位，审计 #6） */
        public Pts copy() {
            Pts c = new Pts();
            c.hold.putAll(hold);
            c.free.putAll(free);
            c.local.putAll(local);
            c.slot = slot;
            c.freeAt = freeAt;
            c.gapFor = gapFor;
            c.gap = gap;
            c.travel = travel;
            c.travelStart = travelStart;
            return c;
        }
    }

    /** 巡逻路线：维度、首尾相连（loop）或来回走（line），路点上限见 LeaderDispatcher。 */
    public record Route(String world, boolean loop, List<Pt> pts) {
        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("world", world);
            o.addProperty("loop", loop);
            JsonArray a = new JsonArray();
            for (Pt p : pts) a.add(p.json());
            o.add("pts", a);
            return o;
        }

        public static Route of(JsonElement e) {
            if (e == null || e.isJsonNull()) return null;
            try {
                JsonObject o = e.getAsJsonObject();
                // 缺 pts / loop / world、路点不足 2 个或任一路点无效：整条路线作废（读回时巡逻改默认指令，审计 #9）
                if (!(o.get("pts") instanceof JsonArray arr) || arr.size() < 2 || !o.has("loop") || !o.has("world"))
                    throw new IllegalArgumentException("Incomplete patrol route");
                List<Pt> pts = new ArrayList<>();
                for (JsonElement p : arr) {
                    if (p.isJsonNull()) throw new IllegalArgumentException("Missing patrol waypoint");
                    Pt pt = Pt.of(p, "leaderOrders.squads.order.route.pts");
                    if (pt == null) return null;
                    pts.add(pt);
                }
                return new Route(o.get("world").getAsString(), o.get("loop").getAsBoolean(), List.copyOf(pts));
            } catch (RuntimeException ex) {
                ModLog.dataFailure("leaderOrders.squads.order.route", ex);
                return null;
            }
        }

        boolean same(Route r) {
            if (r == null || loop != r.loop || !world.equals(r.world) || pts.size() != r.pts.size()) return false;
            for (int i = 0; i < pts.size(); i++) if (!pts.get(i).samePos(r.pts.get(i))) return false;
            return true;
        }

        /** 下一个路点：首尾相连到末点回第 1 点，来回走到两端调头；返回 {序号, 方向} */
        public int[] next(int wp, int dir) {
            int n = pts.size();
            if (loop) return new int[]{(wp + 1) % n, 1};
            if (wp + dir < 0 || wp + dir >= n) dir = -dir;
            return new int[]{wp + dir, dir};
        }
    }

    /**
     * 常驻指令：选项 id + 目的地（驻扎 / 自由活动可选）+ 路线（巡逻）；anchor = 下令那次分发的编号，同一条命令发给几队时共用（阵位按锚点分组，C13）；
     * squad = 跟随第 N 队的目标（只对锚点为领袖的指令，0 = 跟随我，leader_commands §4.1）；player / playerName = 跟随某玩家（stance_v3 §3，
     * 只对锚点为领袖的指令，与 squad 互斥；null = 不是）；
     * radius = 区域或跟随的半径（格，0 = 每兵自己的习惯）
     */
    public record Order(String type, Pt dest, Route route, long anchor, int squad, UUID player, String playerName, int radius) {
        public Order(String type, Pt dest, Route route, long anchor, int squad, UUID player, String playerName) {
            this(type, dest, route, anchor, squad, player, playerName, 0);
        }

        public Order(String type, Pt dest, Route route, long anchor) {
            this(type, dest, route, anchor, 0);
        }

        public Order(String type, Pt dest, Route route, long anchor, int squad) {
            this(type, dest, route, anchor, squad, null, null);
        }

        /** 同一条指令换一个分发编号 */
        public Order withAnchor(long a) {
            return new Order(type, dest, route, a, squad, player, playerName, radius);
        }

        public Order withRadius(int r) {
            return new Order(type, dest, route, anchor, squad, player, playerName, r);
        }

        public boolean same(Order o) {
            return o != null && type.equals(o.type) && radius == o.radius && squad == o.squad && java.util.Objects.equals(player, o.player)
                    && (dest == null ? o.dest == null : dest.samePos(o.dest)) && (route == null ? o.route == null : route.same(o.route));
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("type", type);
            if (dest != null) o.add("dest", dest.json());
            if (route != null) o.add("route", route.json());
            o.addProperty("anchor", anchor);
            if (squad > 0) o.addProperty("squad", squad);
            if (radius > 0) o.addProperty("radius", radius);
            if (player != null) {
                o.addProperty("player", player.toString());
                if (playerName != null) o.addProperty("playerName", playerName);
            }
            return o;
        }
    }

    /**
     * 临时指令（§10.1）：类型 id + 目标 + 已知位置 + 回退指令。v1 只有攻击（type = attack，persist = false）；id = 下令那次分发的编号，
     * 换目标时换 id，刷新同一目标时 id 不变、已知位置换新
     */
    public record Temp(String type, long id, UUID target, String name, Pt known, Order fallback) {
        public boolean primary() { return "primary".equals(type); }
    }

    /** 兵听到的那一份：姿态 + 常驻指令 + 临时指令（可空） */
    public record State(String stance, Order order, Temp temp) {
        /** 兵这一刻在执行的常驻指令（攻击中为回退指令） */
        public Order standing() {
            return temp != null ? temp.fallback() : order;
        }
    }

    /** 一单即时指令；id 区分同一种行动的前后两单；role = 喷隐身里这名兵的角色（合用一瓶，stance_v3 §5） */
    public record ForcedOrder(Ceremony.Forced kind, long id, io.github.noncontextual.playerecho.brain.core.SplashClusters.Role role) {
        public ForcedOrder(Ceremony.Forced kind, long id) {
            this(kind, id, io.github.noncontextual.playerecho.brain.core.SplashClusters.Role.SOLO);
        }
    }

    public record March(UUID commander, Ceremony layout) {}

    /**
     * 成对出门后先走到的点（StrikeJob 在出门那一刻查过前方安全才给，design/army_model.md S6.3）与最晚到哪个 tick。
     * 走到 ARRIVE 格内、过了时限、换了维度都算走完；只在内存（兵不跨重启）
     */
    public record GateStep(Pt at, long until, Mode mode) {
        public enum Mode { GATE, RUN, RIPTIDE }
        public GateStep(Pt at, long until) { this(at, until, Mode.GATE); }
        public boolean approach() { return mode != Mode.GATE; }
        public boolean arrived(double distanceSquared) {
            double reach = io.github.noncontextual.playerecho.brain.core.Ballistics.REACH;
            return distanceSquared < ARRIVE * ARRIVE || approach() && distanceSquared <= reach * reach;
        }
        public static final int TICKS = 40;
        public static final double ARRIVE = 0.7;
        /**
         * 站住了也算走完：站格的跟随半径（HoldSpot.HOLD_FOLLOW_RADIUS）内水平速度近乎 0。走向站格的移动层在这个半径内就不再往前按，
         * 停在 0.7–1.0 格的兵原先要干站到 TICKS 时限（11-20 full30：起步一 tick 的差别让兵停在 0.78 格，站满 40 tick）
         */
        public static final double STILL_V2 = 1e-4;
    }
}
