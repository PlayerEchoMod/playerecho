package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadRefill;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 自动放技能（docs/design/boss_jamatop_1116.md「技能」「自动化模式」「扩展点」，作者 11-15）：boss（以及以后召唤出来的角色）和开着自动化的玩家首领用同一套，
 * 只管生成、出兵、放技能，不动编队、姿态和移动命令。
 * 两层：能力（ABILITIES：id → 一段「条件成立就放」的代码：witherCannon、orbitalCannon、wolfCannon）与配方（数据里的一行：用哪个能力、冷却、距离）。
 * 出兵与开门不在这里：门技能（补兵、图腾弹出波、突袭、防空）由 deploy/GateSkills + GateSkillRunner 按 ontology §9 推进。
 * 每 every tick 按配方表从上往下挑第一条成立、不在冷却的，放完整体歇 rest。
 * 成本：每支开着的军队每 20 tick O(在线玩家 + 本军兵数)。
 * 真人首领不再由这里替整支军队放技能（special_role_autoskills_1210：改由特殊角色在场时自己放，见 UnderscoreCannon）；
 * LeaderArmy.automation 只剩 Bot 伪领袖的军队用；-Dplayerecho.automation=false：这条也不跑（boss 照旧）
 */
public final class AutoSkills {
    public static final String SUPPRESS = Abilities.WITHER_CANNON, ORBITAL = Abilities.ORBITAL_CANNON, WOLVES = Abilities.WOLF_CANNON;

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
        WitherCannonPattern.Template cannon;
        /** faction_templates §统一自动化：重炮错开 */
        java.util.function.BooleanSupplier heavyBusy;
        /** 上一次放重炮（凋零炮）的 tick */
        public int lastHeavy = Integer.MIN_VALUE / 2;
        /** 仅本场 Boss 的点名；为空时按距离选。 */
        public UUID target;
        /** 本次判定选中的目标 */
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
        /** 测试读：各能力放过几次、最近一次放的是哪个 */
        public final Map<String, Integer> fired = new java.util.HashMap<>();
        String lastFired;

        Driver(LeaderArmy army, boolean boss) {
            this.army = army;
            this.boss = boss;
        }

        public void track(ServerPlayer player) {
            UUID id = player == null ? null : player.getUUID();
            if (java.util.Objects.equals(current, id)) return;
            current = id;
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
        ABILITIES.put(SUPPRESS, AutoSkills::suppress);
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
            boolean human = leader != null && NullArmy.unitOf(leader) == null;
            if (human && leader.isAlive()) SquadRefill.tick(server, a, leader);
            if (a.automation && human && leader.isAlive()) GateSkillRunner.human(server, a, leader);
            else if (!a.automation) GateSkillRunner.humanOff(a);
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
        return d.army.primaryPick.legalPlayerTarget(server, q);
    }

    private static boolean primary(LeaderArmy army, UUID id) {
        for (Set<UUID> s : army.primaryPick.primary.values()) if (s.contains(id)) return true;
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
        run(new Ctx(server, d, leader, t, data, now));
    }

    /** 按配方表从上往下放第一条；冷却按增幅缩短 */
    private static void run(Ctx c) {
        List<JamatoBoss.Recipe> rows = c.data().recipes();
        for (int i = 0; i < rows.size(); i++) {
            JamatoBoss.Recipe r = rows.get(i);
            LeaderArmy army = c.d().army;
            if (c.now() < c.d().ready.getOrDefault(i, 0) || army != null && !army.skillReady(r.ability(), c.now())) continue;
            Ability a = ABILITIES.get(r.ability());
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

    // ---------------- 能力 ----------------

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
        if (!c.d().army.token().allows(SUPPRESS)) return false;
        if (WitherCannon.factionCooling(faction, c.now())) return false;
        int sharedCd = (int) r.required("cooldown");
        boolean tactical = r.o() != null && r.o().get("tactical") instanceof com.google.gson.JsonPrimitive tp && tp.getAsBoolean();
        if (tactical) {
            double dist = c.leader().distanceTo(t);
            // 贴脸 12 格内不呼叫轨道炮，防自炸
            if (dist < 12.0) return false;
            WitherCannonPattern.Template picked = c.d().cannon;
            if (picked == null) picked = pickTacticalTemplate(dist, t.getY() - c.leader().getY(), t.isFallFlying());
            WitherCannon.launchTemplate(c.leader().level(), c.leader(), t.blockPosition(), picked, t.getUUID(), faction, sharedCd);
            c.d().unreachableSince = -1;
            c.d().lastHeavy = c.now();
            return true;
        }
        if (c.d().unreachableSince < 0 || c.now() - c.d().unreachableSince < r.required("unreachable")) return false;
        String tplId = r.o() != null && r.o().get("template") instanceof com.google.gson.JsonPrimitive p ? p.getAsString() : null;
        WitherCannonPattern.Template tpl = c.d().cannon;
        if (tpl == null) tpl = WitherCannonPattern.builtinTemplate(tplId);
        if (tpl != null) {
            WitherCannon.launchTemplate(c.leader().level(), c.leader(), t.blockPosition(), tpl, t.getUUID(), faction, sharedCd);
        } else {
            String id = r.o() != null && r.o().get("pattern") instanceof com.google.gson.JsonPrimitive p ? p.getAsString() : "disc";
            WitherCannonPattern.Pattern pattern = WitherCannonPattern.Pattern.byId(id);
            WitherCannonPattern.Pattern pat = pattern == null ? WitherCannonPattern.Pattern.DISC : pattern;
            int count = Math.max(1, (int) r.required("count"));
            int height = (int) r.num("heightOffset", 0);
            int diameter = (int) r.num("diameter", pat.defaultDiameter);
            var wave = new WitherCannonPattern.Wave(pat, count, height, diameter, 0);
            WitherCannon.launchTemplate(c.leader().level(), c.leader(), t.blockPosition(),
                    new WitherCannonPattern.Template(id, id, null, java.util.List.of(wave)), t.getUUID(), faction, sharedCd);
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
        if (!c.d().army.token().allows(ORBITAL) || !WorldScope.same(t, c.leader())) return false;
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
        if (!c.d().army.token().allows(WOLVES) || !WorldScope.same(t, c.leader())) return false;
        return ArmyWeapons.launchWolves(c.leader().level(), c.leader(), t.blockPosition().below(), (int) r.num("count", WolfCannon.DEFAULT_COUNT)) > 0;
    }

    /** 本军四个池的编队号（出兵只出池里待命的：首领自己编好的队不动） */
    static Set<Integer> pools(LeaderArmy army) {
        Set<Integer> out = new java.util.TreeSet<>();
        for (String family : Squad.families(army.faction)) out.add(Squad.troopPool(army.faction, Squad.familyBot(family)));
        return out;
    }
}
