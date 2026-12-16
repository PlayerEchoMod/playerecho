package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.deploy.BossGatePresets;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 自动放技能（docs/design/boss_jamatop_1116.md「技能」「自动化模式」「扩展点」，作者 11-15）：boss（以及以后召唤出来的角色）和开着自动化的玩家首领用同一套，
 * 只管生成、出兵、放技能，不动编队、姿态和移动命令。
 * 两层：能力（ABILITIES：id → 一段「条件成立就放」的代码：gate.reinforce、gate.raid、witherCannon、antiMaceGate）与配方（数据里的一行：用哪个能力、冷却、人数、距离）。
 * 新的物品能力（orbitalCannon、wolfCannon 已接能力，配方行未加）= 这里加一个能力 + 数据里加配方行，召唤角色和玩家自动化都能用。
 * 每 every tick 按配方表从上往下挑第一条成立、不在冷却的，放完整体歇 rest；watch 的配方（反重锤）每 2 tick 看一次（下落只有一秒上下），不受歇气限制。
 * 成本：每支开着的军队每 20 tick O(在线玩家 + 本军兵数)；watch 的只在目标在空中拿锤 / 滑翔时数兵。
 * 真人首领不再由这里替整支军队放技能（special_role_autoskills_1210：改由特殊角色在场时自己放，见 UnderscoreCannon）；
 * LeaderArmy.automation 只剩 Bot 伪领袖的军队用；-Dplayerecho.automation=false：这条也不跑（boss 照旧）
 */
public final class AutoSkills {
    public static final String ANTI_MACE = "antiMaceGate", REINFORCE = "gate.reinforce", RAID = "gate.raid", SUPPRESS = "witherCannon", POP_WAVE = "gate.popWave",
            ORBITAL = "orbitalCannon", WOLVES = "wolfCannon";

    private AutoSkills() {}

    public static boolean isAbility(String id) {
        return ABILITIES.containsKey(id);
    }

    static boolean automationEnabled() {
        return !"false".equals(SwitchRegistry.property("playerecho.automation"));
    }

    /** 一支军队的自动放技能状态（不落盘：重开服后自动化关着、boss 要重新召唤） */
    public static final class Driver {
        final LeaderArmy army;
        final boolean boss;
        java.util.function.Function<Map<String, Integer>, List<String>> reserve;
        /** 门预设取哪位首领的（BossGatePresets 按模板 id） */
        String presetId = "jamatop";
        /** faction_templates §统一自动化：重炮错开 */
        java.util.function.BooleanSupplier heavyBusy;
        /** 上一次放重炮（凋零炮）的 tick */
        public int lastHeavy = Integer.MIN_VALUE / 2;
        /** 仅本场 Boss 的点名；为空时按距离选。 */
        public UUID target;
        /** 本次判定选中的目标（watch 的配方每 2 tick 看它） */
        public UUID current;
        /** Boss 战的锁定组（作者 11-19「一组人」）：只在 pick 里加人，JamatoBoss.tick / targetGone 移人；本场不落盘 */
        public final java.util.Set<UUID> group = new java.util.LinkedHashSet<>();
        /** 配方行号 → 冷却到哪一 tick */
        public final Map<Integer, Integer> ready = new java.util.HashMap<>();
        public int restUntil, enemies = 1, airborne;
        /** 凋零炮：这一 tick 之前不放（boss 出场后 30 秒）；目标从哪一 tick 起一直够不着（−1 = 现在够得着） */
        public int quietUntil, unreachableSince = -1;
        /** gate_network_1210 §11.1：首波凋零炮这一 tick 之前不放（入场 / 进 FIGHT 时 now + cannonQuiet），只管凋零炮，与 quietUntil 无关 */
        public int cannonQuietUntil;
        /** gate_network_1210 §11.2：本场记仇表（真人玩家 → 到期 tick），阵亡不清、下线或到期清；不落盘 */
        public final Map<UUID, Integer> grudge = new java.util.HashMap<>();
        /** 增援 / 突袭 / 图腾弹出波共用的出兵间隔（作者 11-15：珍珠一扔两条同时成立，3 秒 24 名）：这一 tick 之前不再开出兵门 */
        int waveUntil;
        Vec3 lastPos, velocity = Vec3.ZERO;
        int lastAt;
        /** 测试读：各能力放过几次、最近一次放的是哪个 */
        public final Map<String, Integer> fired = new java.util.HashMap<>();
        String lastFired;
        /** 正在试的配方行号（出兵批次开不出门时退回它的冷却；事件放的为 −1） */
        int row = -1;

        Driver(LeaderArmy army, boolean boss) {
            this.army = army;
            this.boss = boss;
        }

        public void track(ServerPlayer player) {
            UUID id = player == null ? null : player.getUUID();
            if (java.util.Objects.equals(current, id)) return;
            current = id;
            lastPos = null;
            velocity = Vec3.ZERO;
            airborne = 0;
            unreachableSince = -1;
        }

    }

    /** 一次判定手上的东西 */
    record Ctx(MinecraftServer server, Driver d, ServerPlayer leader, ServerPlayer target, JamatoBoss.Data data, int now) {}

    /** 一种能力：条件成立就放，放了返回 true（冷却、歇气由调用方记）；r = 这一行配方的数字 */
    interface Ability {
        boolean fire(Ctx c, JamatoBoss.Recipe r);
    }

    static final Map<String, Ability> ABILITIES = new LinkedHashMap<>();

    static {
        ABILITIES.put(REINFORCE, AutoSkills::reinforce);
        ABILITIES.put(RAID, AutoSkills::raid);
        ABILITIES.put(SUPPRESS, AutoSkills::suppress);
        ABILITIES.put(ANTI_MACE, AutoSkills::antiMace);
        ABILITIES.put(POP_WAVE, AutoSkills::popWave);
        ABILITIES.put(ORBITAL, AutoSkills::orbital);
        ABILITIES.put(WOLVES, AutoSkills::wolves);
    }

    /** 玩家首领开着自动化的军队的状态（开关是 LeaderArmy.automation，落盘；这里只是冷却等运行状态）：军队 id → 状态 */
    private static final Map<String, Driver> AUTO = new LinkedHashMap<>();

    public static void clear() {
        AUTO.clear();
    }

    /** NullStrike.tick 每 tick 调：开着自动化、由 Bot 伪领袖带的军队（boss 的由 JamatoBoss 推进）。首领不在线时什么都不做。O(军队数) */
    public static void tick(MinecraftServer server) {
        if (!automationEnabled()) return;
        for (LeaderArmy a : LeaderArmy.all()) {
            ServerPlayer leader = a.leader == null ? null : server.getPlayerList().getPlayer(a.leader);
            if (!drives(a.automation, BossSummons.isBossArmy(a.faction), leader != null && NullArmy.unitOf(leader) == null)) {
                if (!AUTO.isEmpty()) AUTO.remove(a.faction);
                BossSummons.stopPlayerAutomation(a.faction);
                continue;
            }
            if (leader == null || !leader.isAlive()) continue;
            // faction_templates §玩家自动化：按军队当前时期找首领模板（Spoke 时期用 Spoke 的技能）；JamatoP 时期与没有首领技能的阵营用下面的配方表
            if (BossSummons.playerAutomation(server, a, leader)) continue;
            step(server, AUTO.computeIfAbsent(a.faction, k -> new Driver(a, false)), leader);
        }
    }

    /** 这一支非 Boss 军队由这里替首领放技能：开着自动化、不是 /pecho summon 的 Boss 军、首领不是真人（special_role_autoskills_1210 §1.3） */
    static boolean drives(boolean automation, boolean bossArmy, boolean humanLeader) {
        return automation && !bossArmy && !humanLeader;
    }

    /** 一支军队这一 tick 的自动放技能（boss 由 JamatoBoss 每 tick 调）。配方表现在都取 bosses/jamatop.json 的（玩家自动化同一份） */
    static void step(MinecraftServer server, Driver d, ServerPlayer leader) {
        step(server, d, leader, JamatoBoss.data());
    }

    /** faction_templates §统一自动化 1：所有首领（Boss 召唤与玩家自动化）共用这一个判定 + 分派，只换技能表 */
    static void step(MinecraftServer server, Driver d, ServerPlayer leader, JamatoBoss.Data data) {
        int now = server.getTickCount();
        if (now % data.every() == 0) judge(server, d, leader, data, now);
        if (now % 2 == 0) watch(server, d, leader, data, now);
    }

    // ---------------- 目标 ----------------

    /**
     * 范围内同维度的敌方玩家及 Bot：关系看军队（Relations.of，relations_1207 §2：Boss 军的表、队伍表、sr.enemy）；独立召唤（army == null）看首领本人（一人军队）。
     * 玩家自动技能另认首要目标，且不对兵放技能（只打首领与玩家）
     */
    public static List<ServerPlayer> enemies(MinecraftServer server, LeaderArmy army, ServerPlayer leader, double radius) {
        List<ServerPlayer> out = new ArrayList<>();
        boolean player = army != null && !BossSummons.leads(army);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p == leader || !p.isAlive() || !Relations.targetablePlayer(p) || !WorldScope.same(p, leader)) continue;
            if (p.distanceToSqr(leader) > radius * radius) continue;
            if (player && (NullArmy.unitOf(p) != null || army.enrolled(p))) continue;
            if ((army != null ? Relations.of(army, p) : Relations.of(leader, p)).hostile() || player && primary(army, p.getUUID())) out.add(p);
        }
        return out;
    }

    /** 目标对这名 Boss 或伪领袖是否合法（army == null 时为独立伪领袖：任意存活生存/冒险非同队玩家或 Bot） */
    static boolean legalTarget(MinecraftServer server, Driver d, ServerPlayer leader, ServerPlayer q) {
        if (q == null || q == leader || !q.isAlive() || !Relations.targetablePlayer(q)) return false;
        if (d.army == null) return Relations.of(leader, q).hostile();
        return d.army.legalPlayerTarget(server, q);
    }

    private static boolean primary(LeaderArmy army, UUID id) {
        for (Set<UUID> s : army.primary.values()) if (s.contains(id)) return true;
        return false;
    }

    /**
     * 点名者暂在异维时选本地敌人；离线、死亡或失去敌方资格后永久解除本次点名。
     * Boss 战与伪领袖的锁定组（作者 11-19「一组人」）：点名者始终在组里；没人时挑离他最近的入组；之后有敌人比组里每一名都更靠近他就加进组，原来的不放。
     * 技能打点名者，没有点名时打组里离他最近的那名。组员不合法 / 换维度由 tick、阵亡 / 下线由 targetGone 移出
     */
    public static ServerPlayer pick(MinecraftServer server, Driver d, ServerPlayer leader, List<ServerPlayer> enemies) {
        ServerPlayer named = null;
        if (d.target != null) {
            ServerPlayer t = server.getPlayerList().getPlayer(d.target);
            if (!legalTarget(server, d, leader, t)) d.target = null;
            else if (WorldScope.same(t, leader)) named = t;
        }
        if (named != null && !d.boss) return named;
        ServerPlayer best = null;
        for (ServerPlayer p : enemies) if (best == null || p.distanceToSqr(leader) < best.distanceToSqr(leader)) best = p;
        if (!d.boss) return best;
        if (named != null) d.group.add(named.getUUID());
        ServerPlayer closest = null;
        for (UUID id : d.group) {
            ServerPlayer q = server.getPlayerList().getPlayer(id);
            if (legalTarget(server, d, leader, q) && WorldScope.same(q, leader) && (closest == null || q.distanceToSqr(leader) < closest.distanceToSqr(leader))) closest = q;
        }
        if (best != null && !d.group.contains(best.getUUID()) && (closest == null || best.distanceToSqr(leader) < closest.distanceToSqr(leader))) {
            d.group.add(best.getUUID());
            closest = best;
        }
        ServerPlayer out = named != null ? named : closest;
        int now = server.getTickCount();
        forget(d, now, id -> server.getPlayerList().getPlayer(id) != null);
        if (out == null) {
            UUID back = avenge(d, id -> {
                ServerPlayer q = server.getPlayerList().getPlayer(id);
                return legalTarget(server, d, leader, q) && WorldScope.same(q, leader);
            }, id -> server.getPlayerList().getPlayer(id).distanceToSqr(leader));
            if (back != null) {
                d.group.add(back);
                out = server.getPlayerList().getPlayer(back);
            }
        }
        int ttl = (int) JamatoBoss.data().top().required("grudge");
        for (UUID id : d.group) {
            ServerPlayer q = server.getPlayerList().getPlayer(id);
            if (q != null && NullArmy.unitOf(q) == null) remember(d, id, now, ttl);
        }
        return out;
    }

    /** gate_network_1210 §11.2：记入 / 刷新一名仇人（到期 = now + ttl） */
    static void remember(Driver d, UUID id, int now, int ttl) {
        d.grudge.put(id, now + ttl);
    }

    /** 到期或下线（online 不认）的仇人移出；阵亡不在这里清 */
    static void forget(Driver d, int now, java.util.function.Predicate<UUID> online) {
        d.grudge.entrySet().removeIf(e -> e.getValue() <= now || !online.test(e.getKey()));
    }

    /** 范围内没人可打时：仇人里重新存活、在线、同维度且合法（ok）的离首领最近的一名，不看 targetRadius；没有为 null */
    static UUID avenge(Driver d, java.util.function.Predicate<UUID> ok, java.util.function.ToDoubleFunction<UUID> dist2) {
        UUID best = null;
        double bd = Double.MAX_VALUE;
        for (UUID id : d.grudge.keySet()) {
            if (!ok.test(id)) continue;
            double q = dist2.applyAsDouble(id);
            if (q < bd) { bd = q; best = id; }
        }
        return best;
    }

    /** 首波凋零炮静默期（§11.1）：从 now 起 cannonQuiet tick 内不放凋零炮 */
    static void quietCannon(Driver d, int now) {
        d.cannonQuietUntil = now + (int) JamatoBoss.data().top().required("cannonQuiet");
    }

    static boolean cannonQuiet(Driver d, int now) {
        return now < d.cannonQuietUntil;
    }

    // ---------------- 判定 ----------------

    private static void judge(MinecraftServer server, Driver d, ServerPlayer leader, JamatoBoss.Data data, int now) {
        List<ServerPlayer> enemies = enemies(server, d.army, leader, data.targetRadius());
        d.enemies = Math.max(1, (int) enemies.stream().filter(p -> NullArmy.unitOf(p) == null).count());
        ServerPlayer t = pick(server, d, leader, enemies);
        d.track(t);
        if (t == null) return;
        d.airborne = t.onGround() || t.isInWater() ? 0 : d.airborne + data.every();
        boolean unreachable = t.isFallFlying() || t.getY() - leader.getY() > data.desireDy() || d.airborne >= 40;
        d.unreachableSince = unreachable ? d.unreachableSince < 0 ? now : d.unreachableSince : -1;
        if (now < d.restUntil) return;
        run(new Ctx(server, d, leader, t, data, now), false);
    }

    /** 每 2 tick：目标的速度按两次位置差算（真人的速度服务端不知道，移动包只给位置），再试 watch 的配方 */
    private static void watch(MinecraftServer server, Driver d, ServerPlayer leader, JamatoBoss.Data data, int now) {
        // boss 也看 judge 选定的目标（currentTarget 对 boss 另查本场合法性）；11-18 起这里对 boss 恒为 null，反重锤门从不放（11-19 GameTest）
        ServerPlayer t = currentTarget(server, d, leader);
        if (t == null) {
            d.lastPos = null;
            return;
        }
        Vec3 pos = t.position();
        d.velocity = d.lastPos == null || now <= d.lastAt ? Vec3.ZERO : pos.subtract(d.lastPos).scale(1.0 / (now - d.lastAt));
        d.lastPos = pos;
        d.lastAt = now;
        run(new Ctx(server, d, leader, t, data, now), true);
    }

    private static ServerPlayer currentTarget(MinecraftServer server, Driver d, ServerPlayer leader) {
        ServerPlayer t = d.current == null ? null : server.getPlayerList().getPlayer(d.current);
        if (t == null || !t.isAlive() || !WorldScope.same(t, leader)) return null;
        if (d.boss && !legalTarget(server, d, leader, t)) return null;
        return t;
    }

    /**
     * 按配方表从上往下放第一条（watch = 只看 watch 的行；带 event 的行只由事件放）；冷却按增幅缩短。
     * 目标在 raidFirst 格外时突袭排到增援前面（作者 11-15：追玩家比在 boss 身边补人要紧）
     */
    private static void run(Ctx c, boolean watch) {
        List<JamatoBoss.Recipe> rows = c.data().recipes();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) order.add(i);
        if (!watch && c.target().distanceToSqr(c.leader()) >= c.data().raidFirst() * c.data().raidFirst()) {
            int raid = -1, reinforce = -1;
            for (int i = 0; i < rows.size(); i++) {
                if (raid < 0 && RAID.equals(rows.get(i).ability())) raid = i;
                if (reinforce < 0 && REINFORCE.equals(rows.get(i).ability())) reinforce = i;
            }
            if (raid > reinforce && reinforce >= 0) {
                order.remove(Integer.valueOf(raid));
                order.add(order.indexOf(reinforce), raid);
            }
        }
        for (int i : order) {
            JamatoBoss.Recipe r = rows.get(i);
            LeaderArmy army = c.d().army;
            if (!r.event().isEmpty() || r.watch() != watch || c.now() < c.d().ready.getOrDefault(i, 0)
                    || army != null && !army.skillReady(r.ability(), c.now())) continue;
            Ability a = ABILITIES.get(r.ability());
            c.d().row = i;
            if (a == null || !a.fire(c, r)) continue;
            int ready = c.now() + (int) Math.round(r.required("cooldown") * c.data().cooldownFactor(c.d().enemies));
            c.d().ready.put(i, ready);
            if (army != null) army.skillUsed(r.ability(), ready);
            c.d().restUntil = c.now() + c.data().rest();
            fired(c, r);
            return;
        }
    }

    private static void fired(Ctx c, JamatoBoss.Recipe r) {
        c.d().fired.merge(r.ability(), 1, Integer::sum);
        c.d().lastFired = r.ability();
        ModLog.LOG.info("[auto] {} {} → {}", c.d().army.faction, r.ability(), c.target().getName().getString());
    }

    /**
     * 事件触发的配方（event = pop：boss 的普通图腾弹掉一枚，JamatoBoss）：这一次放 event 相同的每一行，不看冷却与歇气（一次事件放一次）。
     * 目标同判定：首要目标，没有就最近的敌方真人；都没有就不放
     */
    static void event(MinecraftServer server, Driver d, ServerPlayer leader, String event) {
        JamatoBoss.Data data = JamatoBoss.data();
        ServerPlayer t = d.boss ? null : currentTarget(server, d, leader);
        if (t == null) {
            t = pick(server, d, leader, enemies(server, d.army, leader, data.targetRadius()));
            d.track(t);
        }
        if (t == null) return;
        Ctx c = new Ctx(server, d, leader, t, data, server.getTickCount());
        c.d().row = -1;
        for (JamatoBoss.Recipe r : data.recipes()) {
            if (!event.equals(r.event())) continue;
            Ability a = ABILITIES.get(r.ability());
            if (a != null && a.fire(c, r)) fired(c, r);
        }
    }

    // ---------------- 能力 ----------------

    private static boolean gates(Ctx c) {
        return c.d().army.era().has(FactionDefs.Feature.NETHER_GATE);
    }

    /**
     * gate.reinforce：首领身边 radius 格内自己的兵 < below → 首领身后 arc 格为中心，用现成的开门（同玩家手动开门的找位）开 gates 座，把身边补到 top 名
     *（先出待命的，只生成差的），一波全出（作者 11-15「出场之后气场就掉了」）
     */
    private static boolean reinforce(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer l = c.leader();
        int have = near(c.server(), c.d().army, l, r.required("radius"));
        if (!gates(c) || have >= r.required("below")) return false;
        // 一次至多补 max 名（作者 11-15：一波只拿配方的人数，不把待命的全带走）
        int want = Math.min((int) r.required("max"), Math.max(0, scaled(r.required("top"), c.d()) - have));
        if (want == 0) return false;
        return wave(c, List.of(ahead(l, -r.required("arc"))), List.of(Math.max(1, (int) r.required("gates"))), want, r);
    }

    /** gate.raid：目标在 min–max 格外（sight &gt; 0 时还要看得见，UNIFY1211）→ 以他为中心用现成的开门开 gates 座（门围着他，追踪他此刻的位置），一波全出，随机顺序关 */
    private static boolean raid(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer t = c.target();
        double dist = Math.sqrt(t.distanceToSqr(c.leader()));
        if (!gates(c) || dist < r.required("min") || dist > r.required("max")
                || r.required("sight") > 0 && !io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(c.leader(), t)) return false;
        // UNIFY1211 §2
        int g = Math.max(1, (int) r.required("gates"));
        return wave(c, List.of(ahead(c.leader(), -r.required("arc")), t.blockPosition()), List.of(g, g), scaled(r.required("total"), c.d()), r);
    }

    /** gate.popWave（event = pop）：目标周围 minRadius–maxRadius 格随机取 batches 个中心，每个中心用现成的开门开一份（共 gates 座），先出待命的、只生成差的，一波全出 */
    private static boolean popWave(Ctx c, JamatoBoss.Recipe r) {
        if (!gates(c)) return false;
        BlockPos t = c.target().blockPosition();
        int k = Math.max(1, (int) r.required("batches"));
        List<int[]> offs = centres(k, r.required("minRadius"), r.required("maxRadius"), r.required("spacing"));
        List<BlockPos> at = new ArrayList<>();
        for (int[] o : offs) at.add(t.offset(o[0], 0, o[1]));
        return wave(c, at, even((int) r.required("gates"), at.size()), scaled(r.required("total"), c.d()), r);
    }

    /** n 个中心随机散在 lo–hi 格的环里、互相至少 gap 格（全局随机源：测试按种子复现）；放不下的少给 */
    static List<int[]> centres(int n, double lo, double hi, double gap) {
        hi = Math.max(lo, hi);
        List<int[]> out = new ArrayList<>();
        for (int tries = 0; out.size() < n && tries < n * 40; tries++) {
            double a = GlobalRng.INSTANCE.nextDouble() * Math.PI * 2, rr = lo + GlobalRng.INSTANCE.nextDouble() * (hi - lo);
            int dx = (int) Math.round(Math.cos(a) * rr), dz = (int) Math.round(Math.sin(a) * rr);
            boolean close = false;
            for (int[] q : out) close |= (q[0] - dx) * (q[0] - dx) + (q[1] - dz) * (q[1] - dz) < gap * gap;
            if (!close) out.add(new int[]{dx, dz});
        }
        if (out.isEmpty()) out.add(new int[]{(int) Math.round(lo), 0});
        return out;
    }

    /** total 座门平分给 k 批（前面的多 1） */
    static List<Integer> even(int total, int k) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < k; i++) out.add(Math.max(1, total / k + (i < total % k ? 1 : 0)));
        return out;
    }

    static Map<String, Integer> requests(JamatoBoss.Recipe recipe, int total) {
        var rows = new LinkedHashMap<String, Integer>();
        if (recipe.o().get("positions") instanceof com.google.gson.JsonObject positions) {
            for (var entry : positions.entrySet()) {
                int n = Math.min(total, entry.getValue().getAsInt());
                if (n > 0) rows.put(entry.getKey(), n);
                total -= n;
            }
        }
        return rows;
    }

    private static List<String> reserves(Ctx c, JamatoBoss.Recipe recipe, int total) {
        return c.d().reserve == null ? List.of() : c.d().reserve.apply(requests(recipe, total));
    }

    /**
     * 一波（增援 / 突袭 / 图腾弹出波）：每个中心一批，用现成的开门（StrikeJob 的布局与找位，同玩家手动开门；贴地，作者 11-15「用已经有的开门代码」），
     * 每批自己生成自己那一份（先扣待命的），单波全出（deploy 写 pairs 回到成对），出完按随机顺序隔 1–closeInterval tick 关。
     * 一座门都没开出来的批次由 refund 改在首领身边开后备门。有一批开了门就算放了
     */
    static boolean wave(Ctx c, List<BlockPos> centres, List<Integer> gates, int total, JamatoBoss.Recipe r) {
        // 图腾弹出波是事件（一枚一次），不看共用间隔，但照样让增援 / 突袭从它起再等 15 秒
        if (r.event().isEmpty() && c.now() < c.d().waveUntil) return false;
        List<String> selected = reserves(c, r, total);
        if (selected.isEmpty()) return false;
        List<StrikeSettings> settings = new ArrayList<>();
        BossGatePresets.Preset preset = null;
        if (c.d().boss) {
            String ab = r.ability();
            double dist = Math.sqrt(c.target().distanceToSqr(c.leader()));
            boolean elevated = c.target().isFallFlying() || (c.target().getY() - c.leader().getY() >= 5);
            if (REINFORCE.equals(ab)) preset = BossGatePresets.pickReinforce(c.d().presetId, dist, c.d().enemies);
            else if (RAID.equals(ab)) preset = BossGatePresets.pickRaid(c.d().presetId, elevated, c.d().enemies);
            else if (POP_WAVE.equals(ab)) preset = BossGatePresets.of(c.d().presetId, BossGatePresets.Kind.DOUBLE_SIEGE);
        }
        for (int i = 0; i < centres.size(); i++) {
            // faction_templates §统一自动化 3：真人首领用自己出兵设置里的门（手动参数）
            boolean human = !c.d().boss && io.github.noncontextual.playerecho.army.NullArmy.unitOf(c.leader()) == null;
            StrikeSettings s = preset != null
                    ? preset.toSettings(gates.get(i), null)
                    : human ? StrikeSettings.copy(io.github.noncontextual.playerecho.deploy.NullStrike.settings(c.leader()))
                    : GateWave.batchSettings(StrikeSettings.Placement.SURFACE, gates.get(i));
            s.interval = Math.max(1, (int) r.required("interval"));
            s.deploy = r.o() != null && r.o().get("deploy") instanceof com.google.gson.JsonPrimitive p && "pairs".equals(p.getAsString())
                    ? StrikeSettings.Deploy.PAIRS : StrikeSettings.Deploy.SURGE;
            if (preset == null) s.closeOrder = StrikeSettings.CloseOrder.RANDOM;
            if (RAID.equals(r.ability())) s.density = StrikeSettings.Density.SPARSE; // UNIFY1211 §2
            s.closeInterval = Math.max(1, (int) r.required("closeInterval"));
            settings.add(s);
        }
        // 只用已经在待命平台上的兵（作者 11-15：打起来以后不生成）：这一波一名都调不到就不开门、不算放（不进冷却）
        // 整波一起：门全开完才出，每批只出自己那一份，出完等 2 秒再关；一座门都没开出来时后备门在 GateWave 里（作者 11-15）
        boolean relay = RAID.equals(r.ability());
        GateWave w = GateWave.open(c.server(), c.d().army, c.leader(), centres, settings, selected,
                (int) r.required("jitter"), r.ability(), 20, relay ? 1 : Integer.MAX_VALUE);
        if (w == null) return false;
        if (relay) {
            int until = c.now() + (int) Math.round(r.required("cooldown") * c.data().cooldownFactor(c.d().enemies));
            for (BotUnit u : NullArmy.units().values())
                if (!u.standalone() && LeaderArmy.ofUnit(u) == c.d().army) u.favor.set(c.target().getUUID(), r.required("favor"), until);
        }
        retryOnNothing(c, w);
        c.d().waveUntil = c.now() + c.data().waveGap();
        return true;
    }

    /** 这一波一座门都没开出来：冷却退回成 5 秒后再试，共用间隔与歇气清掉（作者 11-15：开不出来不能干等一整个冷却，也不能每 tick 试） */
    private static void retryOnNothing(Ctx c, GateWave w) {
        Driver d = c.d();
        int row = d.row;
        w.nothing = () -> {
            int now = WorldState.server() == null ? c.now() : WorldState.server().getTickCount();
            if (row >= 0) d.ready.put(row, now + 100);
            d.waveUntil = 0;
            d.restUntil = 0;
        };
    }

    /**
     * witherCannon（作者 11-15「凋零轨道炮怎么乱炸？」）：少放、有意放——出场后 quiet tick 内不放；目标连续够不着（在滑翔、高出 dy 格以上、在空中够久）
     * 满 unreachable tick 才放；小图样打他脚下（pattern / count），冷却见配方。方块破坏 / 掉落按开发者面板的全局开关（不在这里定）
     */
    private static boolean suppress(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer t = c.target();
        if (c.d().heavyBusy != null && c.d().heavyBusy.getAsBoolean()) return false;
        if (WitherCannon.salvoActive(c.leader().getUUID())) return false;
        if (c.now() < c.d().quietUntil || cannonQuiet(c.d(), c.now())) return false;
        String faction = c.d().army.faction;
        if (!c.d().army.allowsSkill(SUPPRESS)) return false;
        if (WitherCannon.factionCooling(faction, c.now())) return false;
        int sharedCd = (int) r.required("cooldown");
        boolean tactical = r.o() != null && r.o().get("tactical") instanceof com.google.gson.JsonPrimitive tp && tp.getAsBoolean();
        if (tactical) {
            double dist = c.leader().distanceTo(t);
            // 贴脸 12 格内不呼叫轨道炮，防自炸
            if (dist < 12.0) return false;
            WitherCannonPattern.Template picked = pickTacticalTemplate(dist, t.getY() - c.leader().getY(), t.isFallFlying());
            WitherCannon.launchTemplate(c.leader().level(), c.leader(), t.blockPosition(), picked, t.getUUID(), faction, sharedCd);
            c.d().unreachableSince = -1;
            c.d().lastHeavy = c.now();
            return true;
        }
        if (c.d().unreachableSince < 0 || c.now() - c.d().unreachableSince < r.required("unreachable")) return false;
        String tplId = r.o() != null && r.o().get("template") instanceof com.google.gson.JsonPrimitive p ? p.getAsString() : null;
        WitherCannonPattern.Template tpl = WitherCannonPattern.builtinTemplate(tplId);
        if (tpl != null) {
            WitherCannon.launchTemplate(c.leader().level(), c.leader(), t.blockPosition(), tpl, t.getUUID(), faction, sharedCd);
        } else {
            String id = r.o() != null && r.o().get("pattern") instanceof com.google.gson.JsonPrimitive p ? p.getAsString() : "disc";
            WitherCannonPattern.Pattern pattern = WitherCannonPattern.Pattern.byId(id);
            WitherCannonPattern.Pattern pat = pattern == null ? WitherCannonPattern.Pattern.DISC : pattern;
            int count = Math.max(1, (int) r.required("count"));
            int height = (int) r.num("heightOffset", 0);
            int diameter = (int) r.num("diameter", pat.defaultDiameter);
            WitherCannon.launch(c.leader().level(), c.leader(), t.blockPosition(), new WitherCannonPattern.Wave(pat, count, height, diameter, 0));
            WitherCannon.markFactionCooldown(faction, c.now() + sharedCd);
        }
        c.d().unreachableSince = -1;
        c.d().lastHeavy = c.now();
        return true;
    }

    /** 自动释放的每波发数比例（special_role_autoskills_1210.md） */
    static final double AUTO_SHOTS = 0.5;
    private static final WitherCannonPattern.Template AUTO_BARRAGE = scaled(WitherCannonPattern.builtinTemplate("salvo_sky_barrage"), AUTO_SHOTS);

    /** Spoke / _________ 战略打击模板：超高空六波半球弹幕，每波发数按 AUTO_SHOTS 缩 */
    static WitherCannonPattern.Template pickTacticalTemplate(double dist, double dy, boolean targetGliding) {
        return AUTO_BARRAGE;
    }

    static WitherCannonPattern.Template scaled(WitherCannonPattern.Template t, double k) {
        List<WitherCannonPattern.Wave> waves = new ArrayList<>(t.waves().size());
        for (var w : t.waves()) waves.add(new WitherCannonPattern.Wave(w.pattern(), Math.max(1, (int) Math.round(w.count() * k)), w.heightOffset(), w.diameter(), w.delayTicks()));
        return new WitherCannonPattern.Template(t.id(), t.name(), t.tracking(), List.copyOf(waves));
    }

    /** orbitalCannon（design/orbital_wolf_cannon_1124.md §4）：目标脚下方块呼叫轨道炮，mode = stab | nuke */
    private static boolean orbital(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer t = c.target();
        if (!c.d().army.allowsSkill(ORBITAL) || !WorldScope.same(t, c.leader())) return false;
        String fixed = r.o() != null && r.o().get("mode") instanceof com.google.gson.JsonPrimitive p ? p.getAsString() : null;
        String mode = orbitalMode(c.leader().level().getServer(), c.leader(), t, m -> fixed == null || fixed.equals(m));
        if (mode == null) return false;
        OrbitalCannon.launch(c.leader().level(), c.leader(), t.blockPosition().below(), mode);
        return true;
    }

    /** SOLOSTAB1213 / BLASTSAFE1213（design/orbital_wolf_cannon_1124.md §4）：所有自动放轨道炮的人共用；have = 手上有哪种；null = 这一刻不放 */
    public static String orbitalMode(MinecraftServer server, ServerPlayer self, ServerPlayer enemy, java.util.function.Predicate<String> have) {
        if (enemy.distanceToSqr(self) > 96 * 96) return null;
        int cluster = 0;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p == self || !p.isAlive() || !Relations.targetablePlayer(p) || !Relations.of(self, p).hostile()) continue;
            if (WorldScope.same(p, enemy) && p.distanceToSqr(enemy) <= 20 * 20) cluster++;
        }
        BlockPos target = enemy.blockPosition().below();
        boolean stab = have.test(OrbitalCannon.STAB) && clearAtDetonation(self, target, OrbitalCannon.STAB);
        boolean nuke = have.test(OrbitalCannon.NUKE) && clearAtDetonation(self, target, OrbitalCannon.NUKE);
        return orbitalMode(stab, nuke, cluster, enemy.isFallFlying());
    }

    static String orbitalMode(boolean stabClear, boolean nukeClear, int cluster, boolean gliding) {
        if ((cluster >= 2 || gliding) && nukeClear) return OrbitalCannon.NUKE;
        if (!gliding && stabClear) return OrbitalCannon.STAB;
        return nukeClear ? OrbitalCannon.NUKE : null;
    }

    /** BLASTSAFE1213：推到这一模式起爆那一 tick，自己在不在爆炸范围外 */
    static boolean clearAtDetonation(ServerPlayer self, BlockPos target, String mode) {
        if (self.isInWater() || self.isPassenger()) return false;
        var level = self.level();
        var dm = self.getDeltaMovement();
        double[] at = predictSelf(self.getX(), self.getY(), self.getZ(), dm.x, dm.y, dm.z, self.onGround(), self.isFallFlying(),
                self.getYRot(), self.getXRot(), OrbitalCannon.detonationTick(mode),
                (x, z) -> level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z)));
        return OrbitalCannon.clearOf(mode, at[0] - (target.getX() + 0.5), at[1] - (target.getY() + 1), at[2] - (target.getZ() + 0.5), at[3]);
    }

    /**
     * BLASTSAFE1213：ticks 次移动后的 {x, y, z, 高出脚下地面}。滑翔保持当前朝向（原版 glideStep），其余空中按原版下落、水平 × 0.91，
     * 在地上按当前水平速度走；groundY(x, z) = 那一列地面顶面
     */
    static double[] predictSelf(double x, double y, double z, double vx, double vy, double vz, boolean onGround, boolean gliding,
                                double yaw, double pitch, int ticks, java.util.function.DoubleBinaryOperator groundY) {
        double[] v = {vx, vy, vz};
        boolean ground = onGround;
        for (int t = 0; t < ticks; t++) {
            if (!ground && gliding) io.github.noncontextual.playerecho.brain.core.Ballistics.glideStep(v, yaw, pitch);
            x += v[0];
            z += v[2];
            double g = groundY.applyAsDouble(x, z);
            if (ground) { y = g; continue; }
            y += v[1];
            if (!gliding) {
                v[1] = io.github.noncontextual.playerecho.brain.core.Ballistics.nextFallVy(v[1]);
                v[0] *= 0.91;
                v[2] *= 0.91;
            }
            if (y <= g) { y = g; ground = true; v[0] = 0; v[2] = 0; }
        }
        return new double[]{x, y, z, y - groundY.applyAsDouble(x, z)};
    }

    /** wolfCannon（同上 §4）：目标脚下方块投放 count 只狼 */
    private static boolean wolves(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer t = c.target();
        if (!c.d().army.allowsSkill(WOLVES) || !WorldScope.same(t, c.leader())) return false;
        return ArmyWeapons.launchWolves(c.leader().level(), c.leader(), t.blockPosition().below(), (int) r.num("count", WolfCannon.DEFAULT_COUNT)) > 0;
    }

    /** antiMaceGate（watch）：目标在空中、拿锤或滑翔、没有缓降，推算的落点在首领或某名兵 landing 格内、高出 height 格 → 在落点上方 above 格开一座浮空门出指挥官 */
    private static boolean antiMace(Ctx c, JamatoBoss.Recipe r) {
        ServerPlayer t = c.target(), leader = c.leader();
        if (!gates(c) || !WorldScope.same(t, leader)) return false;
        if (t.onGround() || t.isInWater() || t.hasEffect(MobEffects.SLOW_FALLING) || !(ItemCaps.mace(t.getMainHandItem()) || t.isFallFlying())) return false;
        double height = r.required("height"), landing = r.required("landing");
        Vec3 v = c.d().velocity;
        List<ServerPlayer> victims = new ArrayList<>();
        victims.add(leader);
        for (BotUnit u : NullArmy.units().values()) {
            if (u.standalone() || LeaderArmy.ofUnit(u) != c.d().army) continue;
            ServerPlayer p = c.server().getPlayerList().getPlayer(u.id);
            if (p != null && p != leader && p.isAlive() && WorldScope.same(p, t) && !u.command.held()) victims.add(p);
        }
        for (ServerPlayer victim : victims) {
            double h = t.getY() - victim.getY();
            if (h < height) continue;
            double ticks = fallTicks(-v.y, h), lx = t.getX() + v.x * ticks, lz = t.getZ() + v.z * ticks;
            double dx = lx - victim.getX(), dz = lz - victim.getZ();
            if (dx * dx + dz * dz > landing * landing) continue;
            BlockPos at = BlockPos.containing(lx, victim.getY() + r.required("above"), lz);
            // 一座浮空门走 GateWave：调一名待命的指挥官，不生成；指挥官用完照开空门（replay_fix_1121 B2）
            StrikeSettings antiS = c.d().boss
                    ? BossGatePresets.of("jamatop", BossGatePresets.Kind.SKY_INTERCEPT).toSettings(1, StrikeSettings.Placement.AIR)
                    : GateWave.batchSettings(StrikeSettings.Placement.AIR, 1);
            var selected = reserves(c, r, scaled(r.required("total"), c.d()));
            GateWave w = GateWave.open(c.server(), c.d().army, leader, List.of(at), List.of(antiS),
                    selected, 0, r.ability(), 20, Integer.MAX_VALUE);
            if (w == null) ModLog.LOG.info("[auto] {} 反重锤开不了门", c.d().army.faction);
            else {
                w.unbounded();
                    }
            return w != null;
        }
        return false;
    }

    /** 从 h 格高、向下速度 down（格/tick）落到底要几 tick（重力 0.08，不计阻力） */
    static double fallTicks(double down, double h) {
        return (down + Math.sqrt(Math.max(0, down * down + 0.16 * h))) / 0.08;
    }

    /** 首领身边 radius 格内本军在场、不在待命的兵数 */
    static int near(MinecraftServer server, LeaderArmy army, ServerPlayer leader, double radius) {
        int n = 0;
        for (BotUnit u : NullArmy.units().values()) {
            if (u.standalone() || LeaderArmy.ofUnit(u) != army || u.command.held()) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u.id);
            if (p != null && p != leader && p.isAlive() && WorldScope.same(p, leader) && p.distanceToSqr(leader) <= radius * radius) n++;
        }
        return n;
    }

    /** 首领面前 front 格（水平朝向） */
    static BlockPos ahead(ServerPlayer p, double front) {
        double yaw = Math.toRadians(p.getYRot());
        return BlockPos.containing(p.getX() - Math.sin(yaw) * front, p.getY(), p.getZ() + Math.cos(yaw) * front);
    }

    private static int scaled(double n, Driver d) {
        return n <= 0 ? 0 : (int) Math.max(1, Math.round(n * JamatoBoss.data().countFactor(d.enemies)));
    }

    /** 本军四个池的编队号（出兵只出池里待命的：首领自己编好的队不动） */
    static Set<Integer> pools(LeaderArmy army) {
        Set<Integer> out = new java.util.TreeSet<>();
        for (UnitRank k : NullArmy.Rank.roster(army.faction)) out.add(Squad.pool(k));
        return out;
    }
}
