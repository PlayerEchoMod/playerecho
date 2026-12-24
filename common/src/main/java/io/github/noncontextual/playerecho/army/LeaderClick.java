package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.platform.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 持信物左键（leader_commands §5）：从面板下了需要世界目标的指令后的选点状态（§5.1），和平时的上下文模式（§5.2）。输入层按手势处理（§5.4）：
 * 右键交互包之后本 tick / 下一 tick 的挥手包丢掉（右键也会挥手）；左键类包（攻击实体回调、开始挖方块回调、没被丢掉的挥手包）相邻间隔 ≤ 4 tick
 * 属于同一个手势；每个手势只按第一个包分类一次。选点状态、上一组、手势都只在内存
 */
public final class LeaderClick {
    private LeaderClick() {}

    public static final int GESTURE_GAP = 4, PICK_TIMEOUT = 1200, ROUTE_SHOW = 100, ROUTE_DRAW_EVERY = 10;
    static final double CLOSE_LOOP = 1.5, RAY = 256;

    /** 选点状态：参数类型（pos / entity / route）、正在下的指令、发给哪组编队（阵营 + 编队写法）、画到一半的路线 */
    public static final class Pick {
        public final String kind, order, faction, selector, label;
        public final List<UnitOrders.Pt> route = new ArrayList<>();
        String world;
        long last;
        /** 路点 < 2 时按过一次潜行左键：再按一次才取消（§5.1） */
        boolean armed;
        /** 选的是「全部编队」时身上别的军队：同一个点 / 目标 / 路线也发给它们的全部编队（panel_tidy_1115） */
        List<String> also = List.of();
        /** 区域的半径 */
        public int radius;

        Pick(String kind, String order, String faction, String selector, String label, String world, long now) {
            this.kind = kind;
            this.order = order;
            this.faction = faction;
            this.selector = selector;
            this.label = label;
            this.world = world;
            this.last = now;
        }
    }

    static final Map<UUID, Pick> PICKS = new HashMap<>();
    /** 刚右键（tick）；上一个左键类包（tick） */
    private static final Map<UUID, Long> RIGHT = new HashMap<>(), LEFT = new HashMap<>();
    /** 只发给这名玩家的路线粒子：路线 + 到期 tick */
    private record Show(UnitOrders.Route route, long until) {}

    private static final Map<UUID, Show> SHOWS = new HashMap<>();
    /** 测试：本 tick 发出的路线粒子包数（按玩家名） */
    public static final Map<String, Integer> PARTICLES = new HashMap<>();

    public static void register() {
        Hooks.TICK_END.register(LeaderClick::tick);
    }

    public static void clear() {
        PICKS.clear();
        INSPECTED.clear();
        RIGHT.clear();
        LEFT.clear();
        SHOWS.clear();
    }

    /** 左键归信物处理时那件信物的军队（OFFTOKEN1213）：主手的一直算；副手的只在选点状态里算，平时副手信物不改左键 */
    public static String leftArmy(ServerPlayer p) {
        return PICKS.containsKey(p.getUUID()) ? Tokens.handArmy(p) : Tokens.validArmy(p.getMainHandItem());
    }

    // ---------------- 输入层（§5.4） ----------------

    /** 服务端处理右键交互包（物品、方块、实体的 interact 类）时调：记"刚右键" */
    public static void rightClick(ServerPlayer p) {
        RIGHT.put(p.getUUID(), (long) p.level().getServer().getTickCount());
    }

    /** 左键类包：与上一个间隔 ≤ GESTURE_GAP 属于同一个手势；返回这是不是新手势的第一个包 */
    private static boolean fresh(ServerPlayer p, long now) {
        Long last = LEFT.put(p.getUUID(), now);
        return last == null || now - last > GESTURE_GAP;
    }

    /** 攻击实体回调（服务端、持有效信物）：活体 FAIL（不伤害），非活体 PASS（原版那一下照做，不发命令，§11 ⑩） */
    public static InteractionResult attackEntity(ServerPlayer p, Entity target) {
        long now = p.level().getServer().getTickCount();
        boolean first = fresh(p, now);
        Entity e = Crosshair.hitOwner(target);
        if (!(e instanceof LivingEntity)) return InteractionResult.FAIL;
        if (first) act(p, Hit.entity(e), now);
        return InteractionResult.FAIL;
    }

    /** 开始挖方块回调（服务端、持有效信物）：拒绝开始挖（FAIL）；新手势就按这个方块分类 */
    public static InteractionResult attackBlock(ServerPlayer p, BlockPos pos) {
        long now = p.level().getServer().getTickCount();
        if (fresh(p, now)) act(p, Hit.block(p, pos), now);
        return InteractionResult.FAIL;
    }

    /** 挥手包（主线程，ServerHandSwingMixin TAIL）：刚右键过的丢掉；新手势按服务端射线分类 */
    public static void swing(ServerPlayer p) {
        // 手上的信物是指挥棒（design/army_model.md §6 第 1 条，OFFTOKEN1213）：哪支军队的有效信物都算，命令发给那一支（LeaderDispatcher.handArmy）
        if (leftArmy(p) == null) return;
        long now = p.level().getServer().getTickCount();
        Long r = RIGHT.get(p.getUUID());
        if (r != null && now - r <= 1) return;
        if (fresh(p, now)) act(p, ray(p), now);
    }

    private static final Map<UUID, Long> INSPECTED = new HashMap<>();

    public static boolean inspect(ServerPlayer player, Entity target) {
        String hand = target instanceof ServerPlayer ? Tokens.handArmy(player) : null;
        if (hand == null) return false;
        ServerPlayer soldier = (ServerPlayer) target;
        BotUnit unit = NullArmy.unitOf(soldier);
        // 只看手上那件信物的军队里的兵
        if (unit == null || unit.standalone() || !unit.faction().equals(hand)
                || !LeaderArmy.ofUnit(unit).members.containsKey(soldier.getName().getString().toLowerCase(Locale.ROOT))) return false;
        long now = player.level().getServer().getTickCount();
        INSPECTED.put(player.getUUID(), now);
        rightClick(player);
        LeaderNotify.actionBar(player, brief(player, target));
        return true;
    }

    public static boolean justInspected(ServerPlayer player) {
        Long tick = INSPECTED.get(player.getUUID());
        return tick != null && player.level().getServer().getTickCount() - tick <= 1;
    }

    // ---------------- 点击对象 ----------------

    enum Kind { LIVING, OWN, BARRED, BLOCK, AIR }

    record Hit(Kind kind, Entity entity, UnitOrders.Pt top) {
        static Hit entity(Entity e) {
            return new Hit(Kind.LIVING, e, null);
        }

        static Hit block(ServerPlayer p, BlockPos b) {
            return new Hit(Kind.BLOCK, null, new UnitOrders.Pt(WorldScope.id(p), b.getX() + 0.5, b.getY() + 1, b.getZ() + 0.5, p.getYRot()));
        }
    }

    /** 射线（§5.4 表）：先找 256 格内、方块挡着为止的第一个活体，再找方块（上表面），再没有为空处 */
    private static Hit ray(ServerPlayer p) {
        Entity e = Crosshair.sightTarget(p, RAY);
        if (e != null) return Hit.entity(e);
        UnitOrders.Pt top = OrderCommands.crosshairTop(p);
        return top == null ? new Hit(Kind.AIR, null, null) : new Hit(Kind.BLOCK, null, top);
    }

    /** 活体细分：他名下军队的兵或领袖本人 → OWN；同队普通玩家、创造 / 旁观模式玩家 → BARRED；其余（含别的首领的兵）→ LIVING（可攻击） */
    private static Kind living(ServerPlayer p, Entity e) {
        BotUnit unit = e instanceof ServerPlayer sp ? NullArmy.unitOf(sp) : null;
        if (unit != null && !unit.standalone() && (LeaderArmy.ofUnit(unit).ledBy(p.getUUID()) || Tokens.unowned(unit.faction())) || e == p) return Kind.OWN;
        if (Relations.of(p, e).friendly() || e instanceof Player pl && (!Relations.targetablePlayer(pl))) return Kind.BARRED;
        return Kind.LIVING;
    }

    private static void act(ServerPlayer p, Hit h, long now) {
        if (h.kind() == Kind.LIVING) h = new Hit(living(p, h.entity()), h.entity(), null);
        Pick pk = PICKS.get(p.getUUID());
        if (pk != null) picking(p, pk, h, now);
        else context(p, h);
    }

    // ---------------- 上下文模式（§5.2） ----------------

    private static void context(ServerPlayer p, Hit h) {
        // World clicks only acquire meaning after an explicit panel command.

    }

    private static boolean send(ServerPlayer p, LeaderDispatcher.Action a) {
        CommandResult r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), a);
        LeaderDispatcher.notify(p, r);
        return r.ok();
    }

    public static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** 点本军的兵：名字、兵种、所在编队、编队的姿态与指令、当前目标 */
    static String brief(ServerPlayer p, Entity e) {
        BotUnit u = e instanceof ServerPlayer sp ? NullArmy.unitOf(sp) : null;
        if (u == null) return e.getName().getString() + "（领袖）";
        LeaderArmy army = LeaderArmy.ofUnit(u);
        Squad s = army.squads[army.squadOf(e.getName().getString().toLowerCase(Locale.ROOT))];
        String tgt = u.target == null ? "无" : u.target.getName().getString();
        return e.getName().getString() + "｜" + (!u.spec.placement().troop() ? "人物" : Squad.familyLabel(Squad.family(u.spec.bot()))) + "｜" + s.label() + "：" + LeaderDispatcher.stateLine(s) + "｜目标 " + tgt;
    }

    // ---------------- 选点状态（§5.1） ----------------

    public static void beginPick(ServerPlayer p, String kind, String order, String faction, String selector, String label, List<String> also) {
        beginPick(p, kind, order, 0, faction, selector, label, also);
    }

    /** 区域：选一个点，再按 radius 下令 */
    public static void beginArea(ServerPlayer p, int radius, String faction, String selector, String label, List<String> also) {
        beginPick(p, "pos", "area", radius, faction, selector, label, also);
    }

    public static void beginPick(ServerPlayer p, String kind, String order, int radius, String faction, String selector, String label, List<String> also) {
        long now = p.level().getServer().getTickCount();
        Pick pk = new Pick(kind, order, faction, selector, label, WorldScope.id(p), now);
        pk.also = List.copyOf(also);
        pk.radius = radius;
        PICKS.put(p.getUUID(), pk);
        LeaderNotify.actionBar(p, prompt(pk));
    }

    static String prompt(Pick pk) {
        return switch (pk.kind) {
            case "pos" -> "待选点：给 " + pk.label + " 下令：区域，半径 " + pk.radius + " 格——左键选点，潜行左键取消";
            case "entity" -> "给 " + pk.label + " 下令：攻击——左键选目标，潜行左键取消";
            default -> "巡逻路点 " + pk.route.size() + "/" + OrderCommands.MAX_WAYPOINTS + " · 左键加点 · 点首点成环 · 潜行左键完成往返";
        };
    }

    /** 取消选点状态（不下命令） */
    public static void cancelPick(ServerPlayer p, String why) {
        if (PICKS.remove(p.getUUID()) != null) {
            LeaderNotify.actionBar(p, why);
        }
    }

    private static void picking(ServerPlayer p, Pick pk, Hit h, long now) {
        pk.last = now;
        boolean sneak = p.isShiftKeyDown();
        switch (pk.kind) {
            case "pos" -> {
                if (sneak) cancelPick(p, "已取消下令");
                else if (h.kind() != Kind.BLOCK) LeaderNotify.actionBar(p, "请左键一个方块");
                else {
                    PICKS.remove(p.getUUID());
                    sendAll(p, pk, List.of(pk.order, num(h.top().x()), num(h.top().y()), num(h.top().z()), String.valueOf(pk.radius)));
                }
            }
            case "entity" -> {
                if (sneak) cancelPick(p, "已取消下令");
                else if (h.kind() != Kind.LIVING) LeaderNotify.actionBar(p, "请左键一个目标");
                else {
                    if (sendAll(p, pk, List.of(pk.order, h.entity().getStringUUID()))) PICKS.remove(p.getUUID());
                }
            }
            default -> route(p, pk, h, sneak);
        }
    }

    /** 画路线（§4.3）：左键方块加路点；≥ 3 点时左键第 1 点首尾相连；潜行左键 ≥ 2 点完成不相连，达到上限也按不相连完成。 */
    private static void route(ServerPlayer p, Pick pk, Hit h, boolean sneak) {
        if (sneak) {
            // 路点 < 2：第一次只提示，第二个潜行手势才取消（作者 10-31 bug：取消得悄无声息，下一次潜行左键就落到上下文模式变成跟随我）
            if (pk.route.size() >= 2) finish(p, pk, false, null);
            else if (pk.armed) cancelPick(p, "已取消下令");
            else {
                pk.armed = true;
                LeaderNotify.actionBar(p, "至少要 2 个路点才能完成；再按一次 Shift+左键取消");
            }
            return;
        }
        if (h.kind() != Kind.BLOCK) {
            LeaderNotify.actionBar(p, "请左键一个方块（" + prompt(pk) + "）");
            return;
        }
        UnitOrders.Pt top = h.top();
        if (pk.route.size() >= 3) {
            UnitOrders.Pt a = pk.route.get(0);
            double d = Math.sqrt((top.x() - a.x()) * (top.x() - a.x()) + (top.y() - a.y()) * (top.y() - a.y()) + (top.z() - a.z()) * (top.z() - a.z()));
            if (d <= CLOSE_LOOP) {
                finish(p, pk, true, null);
                return;
            }
        }
        if (!pk.route.isEmpty()) {
            UnitOrders.Pt q = pk.route.get(pk.route.size() - 1);
            double d = Math.sqrt((top.x() - q.x()) * (top.x() - q.x()) + (top.y() - q.y()) * (top.y() - q.y()) + (top.z() - q.z()) * (top.z() - q.z()));
            if (d > OrderCommands.MAX_LEG) {
                LeaderNotify.actionBar(p, "离上一个路点超过 " + (int) OrderCommands.MAX_LEG + " 格");
                return;
            }
        }
        pk.route.add(top);
        pk.armed = false;
        if (pk.route.size() >= OrderCommands.MAX_WAYPOINTS) {
            finish(p, pk, false, "已到 " + OrderCommands.MAX_WAYPOINTS + " 个路点上限");
            return;
        }
        LeaderNotify.actionBar(p, prompt(pk));
    }

    private static void finish(ServerPlayer p, Pick pk, boolean loop, String note) {
        PICKS.remove(p.getUUID());
        List<String> args = new ArrayList<>(List.of(pk.order, loop ? "loop" : "line"));
        for (UnitOrders.Pt q : pk.route) {
            args.add(num(q.x()));
            args.add(num(q.y()));
            args.add(num(q.z()));
        }
        if (pk.radius > 0) args.addAll(List.of("radius", String.valueOf(pk.radius)));
        CommandResult r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action(pk.faction, "order", args, pk.selector));
        for (String f : pk.also) LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action(f, "order", args, "all"));
        if (note != null) LeaderNotify.actionBar(p, note);
        LeaderDispatcher.notify(p, r);
    }

    /** 发给选点时定下的编队，再发给 also 那几支军队的全部编队；回执按第一条 */
    private static boolean sendAll(ServerPlayer p, Pick pk, List<String> args) {
        boolean ok = send(p, new LeaderDispatcher.Action(pk.faction, "order", args, pk.selector));
        if (ok) for (String f : pk.also) LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(p), new LeaderDispatcher.Action(f, "order", args, "all"));
        return ok;
    }

    // ---------------- 每 tick：选点状态的结束条件、路线粒子 ----------------

    private static void tick(MinecraftServer server) {
        long now = server.getTickCount();
        PARTICLES.clear();
        for (Iterator<Map.Entry<UUID, Pick>> it = PICKS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Pick> e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            Pick pk = e.getValue();
            // 选点要求手上一直是那支军队的信物（面板没写军队的 = 任何一支的；OFFTOKEN1213）
            String hand = p == null ? null : leftArmy(p);
            String why = p == null ? "" : hand == null || pk.faction != null && !pk.faction.equals(hand) ? "已取消下令（信物不在手上）"
                    : !WorldScope.id(p).equals(pk.world) ? "已取消下令（换了维度）" : now - pk.last >= PICK_TIMEOUT ? "已取消下令（太久没有左键）" : null;
            if (why != null) {
                it.remove();
                if (p != null) LeaderNotify.actionBar(p, why);
                continue;
            }
            if (pk.kind.equals("route") && !pk.route.isEmpty() && now % ROUTE_DRAW_EVERY == 0)
                draw(p, new UnitOrders.Route(pk.world, false, List.copyOf(pk.route)));
        }
        for (Iterator<Map.Entry<UUID, Show>> it = SHOWS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Show> e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null || now >= e.getValue().until()) {
                it.remove();
                continue;
            }
            if (now % ROUTE_DRAW_EVERY == 0) draw(p, e.getValue().route());
        }
    }

    /** 完成或查询后再显示一段时间（只发给这名领袖） */
    public static void showRoute(ServerPlayer p, UnitOrders.Route r, int ticks) {
        SHOWS.put(p.getUUID(), new Show(r, p.level().getServer().getTickCount() + ticks));
        draw(p, r);
    }

    /** 画路线：路点用竖直的一串 END_ROD，第 1 个路点另用更大的一簇 TOTEM 粒子，连线用稀疏的小点；形状不同，不靠颜色区分（作者红绿色盲） */
    private static void draw(ServerPlayer p, UnitOrders.Route r) {
        if (!LeaderDispatcher.presentation.patrolParticles(p.getUUID())) return;
        if (!(p.level() instanceof ServerLevel w) || !WorldScope.id(p).equals(r.world())) return;
        int n = 0;
        for (int i = 0; i < r.pts().size(); i++) {
            UnitOrders.Pt a = r.pts().get(i);
            n += particle(w, p, i == 0 ? ParticleTypes.TOTEM_OF_UNDYING : ParticleTypes.END_ROD, a.x(), a.y() + 0.5, a.z(), i == 0 ? 12 : 4, i == 0 ? 0.3 : 0.05, 0.6);
            boolean last = i == r.pts().size() - 1;
            if (last && !r.loop()) break;
            UnitOrders.Pt b = r.pts().get(last ? 0 : i + 1);
            double len = Math.sqrt((b.x() - a.x()) * (b.x() - a.x()) + (b.z() - a.z()) * (b.z() - a.z()));
            double step = dotStep(len);
            for (double t = 1; t < len; t += step) {
                double k = t / len;
                n += particle(w, p, ParticleTypes.CRIT, a.x() + (b.x() - a.x()) * k, a.y() + 0.3 + (b.y() - a.y()) * k, a.z() + (b.z() - a.z()) * k, 1, 0, 0);
            }
        }
        PARTICLES.merge(p.getName().getString(), n, Integer::sum);
    }

    public static final int MAX_LEG_DOTS = 256;

    /** 连线点距：每 2 格一个点，一段最多 MAX_LEG_DOTS 个（首尾相连的闭合边不受 MAX_LEG 限制）；长度不是有限数时整段只画 0 个点 */
    public static double dotStep(double len) {
        return Double.isFinite(len) ? Math.max(2, len / MAX_LEG_DOTS) : Double.POSITIVE_INFINITY;
    }

    private static int particle(ServerLevel w, ServerPlayer p, ParticleOptions type, double x, double y, double z, int count, double dxz, double dy) {
        return w.sendParticles(p, type, true, true, x, y, z, count, dxz, dy, dxz, 0) ? 1 : 0;
    }
}
