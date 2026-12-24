package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 编队模板的在场一侧（design/squad_templates.md §4、§5）：从在场单位与待上线预定拼出编成快照、从模板建队、补充兵力、手动分配、闲散兵补缺、
 * 编队的种类说明。落队与缺额的算法在 SquadTemplates（纯逻辑）；生成走现有出兵流程（待命区 → 派出），这里只决定生成多少、生成什么、预定进哪一队
 */
public final class SquadOps {
    private SquadOps() {}

    /** 编成快照：在场成员（含待命冻结的）按兵种、人物在哪一队，加上已预定还没上线的；人物不按兵种数（_slicee 的大脑是指挥官，但不占指挥官位） */
    public static SquadTemplates.Roster roster(LeaderArmy army) {
        SquadTemplates.Roster r = new SquadTemplates.Roster(army.faction);
        for (Map.Entry<String, Integer> e : army.members.entrySet()) {
            BotUnit u = NullArmy.units().get(e.getKey());
            if (u == null) continue;
            r.add(e.getValue(), u.spec.bot(), u.incarnation, u.spec.placement());
            if (u.standalone() && u.spec.placement().account() != null) r.standalone.add(u.spec.placement().account());
        }
        StagedBots.pendingInto(army, r);
        return r;
    }

    static int joinSquad(LeaderArmy army, io.github.noncontextual.playerecho.unit.Placement seat) {
        return SquadTemplates.joinSquad(army.squads, roster(army), seat);
    }

    /** 「第 7 队」；池为「未编队·士兵」等 */
    public static String label(int n) {
        return Squad.isPool(n) ? Squad.poolName(n) : "第 " + n + " 队";
    }

    /** 同上，池的名字按这支军队的池表 */
    public static String label(LeaderArmy army, int n) {
        return army.squads[n].spaced();
    }

    /** 模板队（有绑定；池不能绑定） */
    public static boolean custom(Squad sq) {
        return sq.template != null;
    }

    /** 空编队（第 1–27 队里无成员、无绑定、没有预定进来的单位）：两种建队都只往这里建（§4） */
    public static boolean empty(LeaderArmy army, SquadTemplates.Roster r, int n) {
        return n >= 1 && n <= Squad.NUMBERED && army.squads[n].template == null && !army.hasMembers(n) && r.members(n) == 0;
    }

    /** 家族 family 的兵种池里闲着的兵 */
    static List<Map.Entry<String, ServerPlayer>> idle(MinecraftServer server, LeaderArmy army, String family, boolean includeStaged) {
        List<Map.Entry<String, ServerPlayer>> out = new ArrayList<>();
        int pool = Squad.troopPool(army.faction, Squad.familyBot(family) == null ? family : Squad.familyBot(family));
        if (server == null) return out;
        for (Map.Entry<String, Integer> e : army.members.entrySet()) {
            if (e.getValue() != pool || army.placed.contains(e.getKey()) || DeploymentReservations.reserved(e.getKey())) continue;
            BotUnit u = NullArmy.units().get(e.getKey());
            if (u == null || !u.spec.placement().troop() || !family.equals(Squad.family(u.spec.bot())) || (u.command.held() ? !includeStaged : u.engagedTarget() != null || army.squads[pool].state.temp() != null)) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p.isAlive() && !p.isRemoved()) out.add(Map.entry(e.getKey(), p));
        }
        return out;
    }

    /** 候选里离第 n 队编队中心最近的一名 */
    static Map.Entry<String, ServerPlayer> nearest(MinecraftServer server, LeaderArmy army, int n, List<Map.Entry<String, ServerPlayer>> cands) {
        ServerPlayer lead = army.leader == null ? null : server.getPlayerList().getPlayer(army.leader);
        Map.Entry<String, ServerPlayer> best = null;
        double bd = Double.MAX_VALUE;
        for (Map.Entry<String, ServerPlayer> c : cands) {
            double d = centreDist(server, army, n, c.getValue(), lead);
            if (best == null || d < bd) {
                best = c;
                bd = d;
            }
        }
        return best;
    }

    // ---------------- 按缺额补一队（建队与补充兵力共用，§4 ②③、§5.2、§5.3） ----------------

    /** 一队的调入、待命、占用和逐行缺额。 */
    public static final class Fill {
        /** spawned = 生成待命的；pulled = 从池里调来的空闲通用兵 */
        public int spawned, pulled;
        final List<String> assigned = new ArrayList<>(), elsewhere = new ArrayList<>();
        final StageResult.Rows rows = new StageResult.Rows();
        /** 只从池里调（编队界面与编队命令，作者 11-08）：池里没有、留作缺额的通用兵（按兵种）与人物 */
        public final int[] gap = new int[SquadTemplates.RANKS];
        public final List<String> gapPerson = new ArrayList<>();
        String error;
        final String faction;

        public Fill(String faction) {
            this.faction = faction;
        }

        /** 池里没调到、留给生成页补的缺额 */
        public boolean gaps() {
            for (int g : gap) if (g > 0) return true;
            return !gapPerson.isEmpty();
        }

        public List<String> shortages() {
            List<String> l = new ArrayList<>(rows.shortages());
            for (String p : gapPerson) l.add("缺 " + p);
            var families = Squad.families(faction);
            for (String k : SquadTemplates.spawnOrder(faction))
                if (families.indexOf(k) >= 0 && gap[families.indexOf(k)] > 0) l.add("缺 " + Squad.familyLabel(k) + " " + gap[families.indexOf(k)]);
            if (error != null) l.add(error);
            return l;
        }
    }

    /** 待命平台：第一次要生成时才搭；不能生成时把原因记进 f.error */
    private static boolean platform(ServerPlayer leader, Fill f, boolean[] ready) {
        if (ready[0]) return true;
        if (f.error != null) return false;
        String no = leader == null ? "生成要在游戏里执行" : Staging.platform(leader);
        if (no != null) {
            f.error = no;
            return false;
        }
        ready[0] = true;
        return true;
    }

    static Fill fillSquad(ServerPlayer leader, LeaderArmy army, int n, SquadTemplates.Roster r, boolean[] ready, boolean spawn) {
        Fill f = new Fill(army.faction);
        var sq = army.squads[n];
        if (!custom(sq)) return f;
        var server = leader == null ? WorldState.server() : leader.level().getServer();
        UUID owner = sq.template.owner();
        for (var step : Reinforcement.plan(server, army, List.of(sq), false)) {
            var row = step.row();
            int rank = row.aux() == null ? r.index(Squad.family(row.bot())) : -1;
            var bot = Players.bot(owner, row.bot());
            String name = step.source();
            if (name != null) {
                if (!Reinforcement.pull(army, step)) continue;
                if (rank >= 0) {
                    r.have[Squad.POOL_BASE + rank][rank]--;
                    f.pulled++;
                } else f.assigned.add(step.source() + " → 第 " + n + " 队");
            } else if (bot != null && bot.nick() != null && server != null && BotSpawning.nameTaken(server, bot.nick())) {
                f.elsewhere.add(GenerationDraft.occupied(army, bot.nick()).getString());
                continue;
            } else if (!spawn) {
                if (rank < 0) f.gapPerson.add(step.label(owner));
                else f.gap[rank]++;
                continue;
            } else {
                if (!platform(leader, f, ready)) break;
                var result = Reinforcement.spawn(leader, army, step);
                f.rows.add(step, step.label(owner), result);
                name = result.name();
                if (name == null) continue;
            }
            r.add(n, row.bot(), StagedBots.life(name), StagedBots.placement(name));
        }
        f.spawned = f.rows.spawned();
        return f;
    }

    // ---------------- 从模板建队、补充兵力、手动分配（§4、§5.2、§8） ----------------

    public record Outcome(boolean ok, String text) {}

    /** 池里调不到时的提示（作者 11-08「只在生成界面补兵」） */
    public static final String GO_GENERATE = "池里没有可调的 Bot，去生成界面补兵";

    /**
     * leader squad new &lt;模板&gt; [n]：占一个空编队（不写 n = 编号最小的空编队）、绑定模板，从未编队池调合适的兵；不生成（作者 11-08「编队只管编队，不要管生成」），
     * 缺的留作「缺 N」，到生成页「填入缺额」或 leader faction stage fill 补
     */
    static Outcome newSquad(ServerPlayer leader, LeaderArmy army, UUID owner, SquadTemplates.Template t, int want) {
        SquadTemplates.Roster r = roster(army);
        int n = want;
        if (n > 0) {
            if (!empty(army, r, n)) return new Outcome(false, label(n) + "不是空编队（有成员或有绑定）");
        } else {
            for (int i = 1; i <= Squad.NUMBERED && n <= 0; i++) if (empty(army, r, i)) n = i;
            if (n <= 0) return new Outcome(false, "27 个编队都有人或有绑定，先解散一队");
        }
        army.squads[n].template = new Squad.Binding(owner, t);
        Fill f = fillSquad(leader, army, n, r, new boolean[1], false);
        List<String> parts = new ArrayList<>();
        parts.add(label(n) + " " + t.name() + "：" + (f.pulled > 0 ? "从未编队调 " + f.pulled + " 名，" : "") + "人数 " + SquadTemplates.ratio(army.squads[n], r));
        parts.addAll(f.assigned);
        parts.addAll(f.elsewhere);
        parts.addAll(f.shortages());
        if (f.gaps()) parts.add(GO_GENERATE);
        return new Outcome(true, String.join("；", parts));
    }

    /**
     * 本军全部自建模板队（或所选的几队）按编号从小到大补缺额（§5.2）。spawn = false：编队命令 leader reinforce 与编队界面的缺额格，只从池里调（作者 11-08）；
     * spawn = true：生成命令 leader faction stage fill，先调池里的、仍缺才生成
     */
    static Outcome reinforce(ServerPlayer leader, LeaderArmy army, Set<Integer> only, boolean spawn) {
        String head = spawn ? "填入缺额" : "补充兵力";
        SquadTemplates.Roster r = roster(army);
        boolean[] ready = new boolean[1];
        Map<Integer, Integer> spawned = new LinkedHashMap<>(), pulled = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>(), shortages = new ArrayList<>();
        int total = 0, squads = 0;
        boolean acted = false, gaps = false;
        for (int n = 1; n <= Squad.NUMBERED; n++) {
            if (!custom(army.squads[n]) || only != null && !only.contains(n)) continue;
            squads++;
            Fill f = fillSquad(leader, army, n, r, ready, spawn);
            if (f.spawned > 0) spawned.put(n, f.spawned);
            if (f.pulled > 0) pulled.put(n, f.pulled);
            total += f.spawned;
            gaps |= f.gaps();
            notes.addAll(f.assigned);
            notes.addAll(f.elsewhere);
            shortages.addAll(f.shortages());
            acted |= f.spawned > 0 || f.pulled > 0 || !f.assigned.isEmpty();
        }
        if (squads == 0) return new Outcome(true, only == null ? "没有模板队（先用模板建队）" : "所选编队没有模板队");
        List<String> parts = new ArrayList<>();
        if (!pulled.isEmpty()) {
            List<String> per = new ArrayList<>();
            int sum = 0;
            for (Map.Entry<Integer, Integer> e : pulled.entrySet()) {
                per.add(label(e.getKey()) + " " + e.getValue());
                sum += e.getValue();
            }
            parts.add(head + "：从未编队调 " + sum + " 名（" + String.join("、", per) + "）");
        }
        if (total > 0) {
            List<String> per = new ArrayList<>();
            for (Map.Entry<Integer, Integer> e : spawned.entrySet()) per.add(label(e.getKey()) + " " + e.getValue());
            parts.add(head + "：待命 " + total + " 名（" + String.join("、", per) + "）");
        }
        parts.addAll(notes);
        parts.addAll(shortages);
        if (!acted && shortages.isEmpty()) return new Outcome(true, notes.isEmpty() ? "模板队都满员" : head + "：没有可补的缺额；" + String.join("；", notes));
        if (gaps && pulled.isEmpty() && notes.isEmpty()) parts.add(0, GO_GENERATE);
        else if (gaps) parts.add(GO_GENERATE);
        else if (total == 0 && pulled.isEmpty()) parts.add(0, head + "：待命 0 名");
        return new Outcome(true, String.join("；", parts));
    }

    /** leader assign &lt;兵名或人物名&gt; &lt;0–27&gt;（§4、§10 提前进第一刀）：往空编队里移 = 建手动队；0 = 放进它自己种类的池，记"亲手放入"（不参与闲散兵补缺） */
    public static Outcome assign(LeaderArmy army, String name, int n) {
        String key = name.toLowerCase(Locale.ROOT);
        BotUnit nu = NullArmy.units().get(key);
        boolean unit = nu != null && LeaderArmy.ofUnit(nu) == army && !nu.standalone()
                && (nu.spec.placement().troop() || nu.spec.placement().account() != null);
        String pendingBot = StagedBots.pendingBot(army, key);
        if (nu == null && pendingBot != null) {
            int target = n == 0 ? Squad.homePool(key, army.faction, pendingBot) : n;
            if (StagedBots.retarget(key, target)) {
                army.move(key, target);
                return new Outcome(true, name + " → " + label(army, target));
            }
        }
        if (!unit) {
            if (Dismissal.isFighter(key)) return new Outcome(false, name + " 是独立重锤手，不进编队");
            return new Outcome(false, "找不到 Bot：" + name);
        }
        if (n == 0) n = Squad.homePool(key, army.faction, nu.spec.bot());
        if (army.squadOf(key) == n && army.members.containsKey(key)) {
            if (Squad.isPool(n)) army.placed.add(key);
            return new Outcome(true, name + " 已在 " + label(army, n));
        }
        army.move(key, n);
        if (Squad.isPool(n)) army.placed.add(key);
        return new Outcome(true, name + " → " + label(army, n));
    }

    /** 解散第 1–27 队（§8，rev3）：成员各回自己种类的池（人物进特殊），编队重置为默认、绑定清掉 */
    static Outcome disband(LeaderArmy army, List<Integer> sqs) {
        List<String> done = new ArrayList<>();
        int moved = 0;
        for (int n : sqs) {
            for (String name : new ArrayList<>(army.members.keySet())) {
                if (army.squadOf(name) != n) continue;
                BotUnit u = NullArmy.units().get(name);
                int home = u == null ? StagedBots.pendingPool(name) : Squad.homePool(name, army.faction, u.spec.bot());
                if (StagedBots.pendingBot(army, name) != null) StagedBots.retarget(name, home);
                army.join(name, home);
                army.points.remove(name);
                moved++;
            }
            moved += StagedBots.movePending(army, n, -1);
            army.dissolve(army.squads[n]);
            done.add(label(n));
        }
        army.followCheck();
        return new Outcome(true, "已解散 " + String.join("、", done) + "（" + moved + " 名回到未编队）");
    }

    /**
     * 合并（leader_commands §2.1）：所选编队的成员都进 target（所选里编号最小的第 1–27 队），target 保留姿态、指令与绑定，新进来的兵下一 tick 读它的当前状态并补采点
     * （同 leader assign）；其余所选的第 1–27 队变空并重置为默认（C14），参与的池只变空、不重置（池不撤销，squad_templates §3）
     */
    static Outcome merge(LeaderArmy army, int target, List<Integer> sqs) {
        List<String> from = new ArrayList<>();
        int moved = 0;
        for (int n : sqs) {
            if (n == target) continue;
            for (String name : new ArrayList<>(army.members.keySet())) {
                if (army.squadOf(name) != n) continue;
                if (StagedBots.pendingBot(army, name) != null) StagedBots.retarget(name, target);
                army.join(name, target);
                army.points.remove(name);
                moved++;
            }
            moved += StagedBots.movePending(army, n, target);
            if (!Squad.isPool(n)) army.dissolve(army.squads[n]);
            from.add(label(n));
        }
        army.followCheck();
        return new Outcome(true, "已合并到 " + label(target) + "（并入 " + String.join("、", from) + "，" + moved + " 名）");
    }

    /**
     * 一支只有不收命令的成员（独立重锤手路径上的人物）的编队收到编队命令时的提示（§9.1 ④）；没有这样的编队返回 null。
     * 走 NULL 兵路径的人物（军队的 _slicee，TODO 4z2e）执行编队命令，和通用兵一样不触发提示
     */
    public static String personOnlyNote(LeaderArmy army, List<Squad> sqs) {
        return personOnlyNote(army, sqs, Dismissal::isFighter);
    }

    /** standalone：这名成员是独立重锤手（不收编队命令） */
    public static String personOnlyNote(LeaderArmy army, List<Squad> sqs, java.util.function.Predicate<String> standalone) {
        List<String> l = new ArrayList<>();
        for (Squad sq : sqs) {
            List<String> persons = new ArrayList<>();
            boolean generic = false;
            for (Map.Entry<String, Integer> e : army.members.entrySet()) {
                if (e.getValue() != sq.no || army.squads[sq.no] != sq) continue;
                if (standalone.test(e.getKey())) persons.add(e.getKey());
                else generic = true;
            }
            if (!generic && !persons.isEmpty()) l.add(label(sq.no) + "只有 " + String.join("、", persons));
        }
        return l.isEmpty() ? null : String.join("、", l) + "，暂不执行编队命令";
    }

    // ---------------- 闲散兵补缺（§5.6） ----------------

    /**
     * 每 20 tick：缺某兵种的自建模板队从这个兵种的池里调空闲的通用兵（见 idle）；离那一队编队中心（同维度成员的平均位置，队里没人时用领袖位置）最近的先补；
     * 多队同缺按编号从小到大，每队每次最多 1 名。人物不参与（只在补兵时从未编队·特殊分配）
     */
    static void idleFill(MinecraftServer server, LeaderArmy army) {
        if (!army.idlefill) return;
        boolean any = false;
        for (Squad sq : army.squads) any |= custom(sq);
        if (!any) return;
        var targets = java.util.Arrays.stream(army.squads).filter(SquadOps::custom).toList();
        var filled = new java.util.HashSet<Integer>();
        for (var step : Reinforcement.plan(server, army, targets, true)) {
            if (step.source() == null || !filled.add(step.squad()) || !Reinforcement.pull(army, step)) continue;
            army.tell(server, "闲散 Bot 补缺：" + step.source() + " → " + label(army, step.squad()));
            WorldState.markDirty();
        }
    }

    /** 候选兵离第 n 队编队中心的距离：同维度在场成员的平均位置；队里没有同维度成员时用领袖位置；都没有时排在最后 */
    private static double centreDist(MinecraftServer server, LeaderArmy army, int n, ServerPlayer c, ServerPlayer lead) {
        double x = 0, y = 0, z = 0;
        int k = 0;
        for (LeaderArmy.Member m : army.membersOf(server, n)) {
            if (m.p() == null || !WorldScope.same(m.p(), c) || !m.p().isAlive()) continue;
            x += m.p().getX();
            y += m.p().getY();
            z += m.p().getZ();
            k++;
        }
        if (k > 0) return Math.sqrt(c.distanceToSqr(x / k, y / k, z / k));
        if (lead != null && WorldScope.same(lead, c)) return c.distanceTo(lead);
        return Double.MAX_VALUE / 2;
    }

    /** 常驻指令的名字；跟随第 N 队写「跟随第 N 队」（leader_commands §4.1） */
    public static String orderLabel(UnitOrders.Order o) {
        return orderName(o) + (o.radius() > 0 || o.type().equals("stand") ? "，半径 " + o.radius() + " 格" : "");
    }

    private static String orderName(UnitOrders.Order o) {
        if (o.player() != null) return followLabel(o.squad(), o.player(), o.playerName() != null ? o.playerName() : o.player().toString());
        if (o.squad() > 0 || (o.squad() == 0 && o.type().equals(UnitOrders.FOLLOW))) return followLabel(o.squad(), null, null);
        return LeaderOrderSpec.get().label(o.type());
    }

    public static String followLabel(int squad, java.util.UUID player, String name) {
        return player != null ? "跟随 " + name : squad > 0 ? "跟随第 " + squad + " 队" : "跟随首领";
    }

    /** 「士兵 ×6、将军 ×1、_slicee」；空编队 null */
    static String memberText(SquadTemplates.Roster r, int n) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < r.families.size(); i++) if (r.have[n][i] > 0) l.add(Squad.familyLabel(r.families.get(i)) + " ×" + r.have[n][i]);
        for (Map.Entry<String, Integer> e : r.person.entrySet()) if (e.getValue() == n) l.add(SquadTemplates.personName(e.getKey()));
        return l.isEmpty() ? null : String.join("、", l);
    }

    /**
     * 一个编队的状态行：「第 7 队（模板：突击组 6/8，缺 士兵 2，_slicee 在第 9 队）：被动交战，驻扎」；withMembers 时种类后再写成员（leader status）。
     * 空编队（无成员、无自建模板绑定）为 null
     */
    static String line(LeaderArmy army, Squad sq, SquadTemplates.Roster r, boolean withMembers) {
        String k = SquadTemplates.kind(sq, r), m = memberText(r, sq.no);
        if (k == null && m == null) return null;
        String inner = k == null ? m : withMembers && m != null ? k + "；" + m : k;
        return label(sq.no) + "（" + inner + "）：" + LeaderDispatcher.stateLine(sq);
    }
}
