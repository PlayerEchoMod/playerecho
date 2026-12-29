package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.deploy.EntryScene;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.BossGatePresets;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateFacing;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonObject;
import net.minecraft.commands.CommandSourceStack;
import io.github.noncontextual.playerecho.boss.JamatoBoss.Phase;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 通用角色 / 阵营首领召唤（ClownPierce、LettuceK/Law、SpokeIsHere/Spoke、Wemmbu、FlameFrags）。
 * - 阵营首领（army != "none"）：占对应阵营的 LeaderArmy，支持地狱门 / 沉思号角进场、秒换图腾、预备队上限、完整多配方技能（增援/突袭/反重锤/凋零炮/TNT矿车轰炸）；
 * - 独立角色（army == "none"）：Wemmbu / FlameFrags，实战从自身背包与潜影盒真实消耗轨道炮 / 狼炮钓竿（没竿不放）。
 * 运行状态不落盘，停服由 forget() 清理；多角色可同时在场。
 */
public final class BossSummons {
    private BossSummons() {}

    /** squad = 召唤用的编队（位置行已按门技能的首批人数拆成在场 / 待命两部分）；plan = 编制原样（剩余数从它的总数 count 起算，ontology §9.1） */
    public record Spec(FactionTemplate template, FactionTemplate.Squad squad, FactionTemplate.Squad plan, double front, String deploy, int gates,
                       int abilityCooldown, int wolfCount, double targetRadius) {
        public String id() { return template.id(); }
        public String name() { return template.name(); }
        public String leaderName() {
            var bot = spawnLeader() ? Players.bot(null, squad.commander().value().bot()) : null;
            return bot == null ? null : bot.nick();
        }
        public List<String> aliases() { return template.aliases(); }
        public String army() { return template.army(); }
        /** 召唤期间这支军队用哪位领袖的信物（军队文件 leaders 的 id）；空 = 不换 */
        public String preset() { return squad.preset() == null ? "" : squad.preset(); }
        public boolean spawnLeader() { return squad.commander() != null; }

        public Map<String, Integer> allocation(boolean reserve) {
            var out = new LinkedHashMap<String, Integer>();
            // 预备部分按编制里的行 id 记（模板技能 positions 写的就是它）
            for (var p : squad.positions()) if (!p.leads() && p.reserveOnly() == reserve) out.put(Position.baseId(p.id()), p.count());
            return out;
        }

        public List<String> recipes() {
            return spawnLeader() ? squad.skills().stream().map(FactionTemplate.Skill::id).toList() : List.of();
        }
        public String ability() {
            return recipes().stream().filter(skill -> "orbitalCannon".equals(skill) || "wolfCannon".equals(skill)).findFirst().orElse("");
        }

        FactionTemplate.Mode leaderMode() {
            return spawnLeader() ? squad.arrival(squad.commander()).mode() : FactionTemplate.Mode.INSTANT;
        }

        FactionTemplate.Mode memberMode() {
            return squad.entrance().resolvedMode(leaderMode());
        }

        public FactionDefs.EntrySheet leaderSheet() {
            return (spawnLeader() ? squad.arrival(squad.commander()) : FactionTemplateLoader.entrance(Mode.INSTANT)).sheet(leaderMode());
        }

    }

    public static class Instance {
        BotSpawning.Birth leaderUnit;
        UUID instance;
        final Spec spec;
        UUID id;
        String leaderName;
        public final LeaderArmy army; // null for solo pseudo-leaders (Wemmbu / FlameFrags)
        public final AutoSkills.Driver driver;
        final ServerLevel world;
        final BlockPos anchor;
        final BlockPos gate;
        final UnitOrders.Pt out;
        final float face;
        final String prevEra;
        final UUID summoner;
        UUID owner;
        String key;
        int squad = Squad.BOSS_SQUAD;

        boolean friendly() { return army != null && (FactionDefs.personalArmy(army.faction) || subordinate()); }

        boolean hostile() { return !friendly() && alliance != Alliance.PLAYER; }

        boolean privateArmy() { return friendly() || FactionDefs.customArmy(army.faction); }

        /** generation_1206 G2.4：Dev 召进来的首领带的从属军 */
        boolean subordinate() { return army != null && FactionDefs.subordinateArmy(army.faction); }
        SummonLedger ledger;
        int releaseUntil;
        int stageUntil;
        public Phase phase;
        int phaseAt;
        boolean tokenIssued;
        public boolean attacking;
        boolean retried;
        /** 首领门开不出来，改直接入场 */
        boolean gateless;
        boolean troopsOpened;
        Map<String, Integer> pendingBurst = Map.of();
        BlockPos burstCentre;
        boolean seenOnline;
        GateBatches.Batch bossBatch;
        GateBatches.Batch tntBatch;
        final List<GateWave> waves = new ArrayList<>();
        /** 轨道炮潜影盒补给的进度（CannonRods） */
        final CannonRods.Box box = new CannonRods.Box();
        int abilityStep;
        int nextRecipe = -1;
        /** 分波入场走到第几波（1 起）；0 = 还没入场 */
        int wave;
        UnitOrders.March march;
        Alliance alliance = Alliance.FFA;
        boolean toppingUp;
        final Map<String, Integer> readyAt = new HashMap<>();
        final ArrayDeque<BotSpawning.Birth> stagedReserve = new ArrayDeque<>();

        Instance(Spec spec, LeaderArmy army, ServerLevel world, BlockPos anchor, BlockPos gate, UnitOrders.Pt out,
                 float face, String prevEra, UUID target, UUID summoner, Phase initialPhase, int now) {
            this.spec = spec;
            this.key = spec.id();
            this.leaderName = spec.spawnLeader() ? spec.leaderName() : spec.name();
            this.id = spec.spawnLeader() && leaderName != null ? UUIDUtil.createOfflinePlayerUUID(leaderName) : UUID.randomUUID();
            this.army = army;
            this.driver = new AutoSkills.Driver(army, true);
            if (army != null && initialPhase != Phase.FIGHT) army.resetSkillCooldowns();
            this.driver.target = target;
            this.driver.quietUntil = now + 200; // 开局 10 秒重武器静默期（同 JamatoBoss cannonQuiet 思路）
            if (initialPhase != Phase.FIGHT) AutoSkills.quietCannon(this.driver, now);
            this.world = world;
            this.anchor = anchor;
            this.gate = gate;
            this.out = out;
            this.face = face;
            this.prevEra = prevEra;
            this.summoner = summoner;
            this.phase = initialPhase;
            this.phaseAt = now;
        }

        boolean over() {
            return phase == Phase.OVER;
        }
    }

    private static final Map<String, Spec> SPECS = new LinkedHashMap<>();
    static final Map<String, Instance> ACTIVE = new LinkedHashMap<>();
    private static final Map<String, Instance> PLAYER_AUTO = new LinkedHashMap<>();

    /** faction_templates §玩家自动化：持信物的玩家开着自动化时，按所属阵营内置模板的首领技能放技能；没有可用模板返回 false */
    public static boolean playerAutomation(MinecraftServer server, LeaderArmy army, ServerPlayer leader) {
        Spec spec = specForArmy(army);
        if (spec == null) return false;
        int now = server.getTickCount();
        Instance inst = PLAYER_AUTO.get(army.faction);
        if (inst == null || inst.spec != spec || !io.github.noncontextual.playerecho.brain.mt.WorldScope.same(leader, inst.world)) {
            BlockPos at = leader.blockPosition();
            var out = new UnitOrders.Pt(io.github.noncontextual.playerecho.brain.mt.WorldScope.id(leader), leader.getX(), leader.getY(), leader.getZ(), leader.getYRot());
            inst = new Instance(spec, army, leader.level(), at, at, out, leader.getYRot(), "", null, leader.getUUID(), Phase.FIGHT, now);
            inst.owner = leader.getUUID();
            PLAYER_AUTO.put(army.faction, inst);
        }
        LeaderSkillDriver.templateSkills(server, inst, leader, now);
        return true;
    }

    public static void stopPlayerAutomation(String faction) {
        PLAYER_AUTO.remove(faction);
    }

    /** 军队当前领袖的召唤计划（同军队不同领袖的配方不同：NULL 的 Spoke 与 JamatoP）；JamatoP 走自己的配方表，返回 null */
    private static Spec specForArmy(LeaderArmy army) {
        String era = army.preset() == null ? null : army.preset().id();
        for (FactionTemplate template : FactionTemplateLoader.builtins()) {
            if (JamatoBoss.isTemplate(template)) continue;
            for (var squad : template.squads()) {
                if (squad.commander() == null || squad.skills().isEmpty()) continue;
                Spec spec = spec(template, squad);
                if (army.faction.equals(spec.army()) && (era == null || era.equals(squad.preset()))) return spec;
            }
        }
        return null;
    }

    public static boolean ownsToken(UUID holder, String name) {
        Spec s = spec(name);
        return s != null && s.leaderName() != null && holder.equals(UUIDUtil.createOfflinePlayerUUID(s.leaderName()));
    }

    private static int specPacks = -1;

    public static synchronized Spec spec(String id) {
        if (specPacks != io.github.noncontextual.playerecho.brain.data.ContentRegistry.packVersion()) {
            SPECS.clear();
            specPacks = io.github.noncontextual.playerecho.brain.data.ContentRegistry.packVersion();
        }
        String key = id.toLowerCase(Locale.ROOT);
        if (SPECS.containsKey(key)) return SPECS.get(key);
        Spec loaded = load(key);
        if (loaded != null) SPECS.put(key, loaded);
        return loaded;
    }

    private static Spec load(String id) {
        FactionTemplate template = FactionTemplateLoader.builtin(id);
        return template == null ? null : spec(template, template.squads().getFirst());
    }

    static Spec spec(FactionTemplate template, FactionTemplate.Squad squad) {
        var leader = squad.commander();
        var entrance = squad.entrance().settings();
        JsonObject defaults = JamatoBoss.defaults().getAsJsonObject("summon");
        var plan = squad;
        squad = squad.withPositions(summonRows(template, squad));
        return new Spec(template, squad, plan, JsonReq.required(leader == null ? entrance : squad.arrival(leader).settings(), defaults, "front"),
                JsonReq.stringOr(entrance, SettingKey.DEPLOY.save, "surge"), (int) JsonReq.required(entrance, defaults, SettingKey.GATES.save),
                Math.max(100, (int) JsonReq.required(template.settings(), defaults, "abilityCooldown")),
                Math.max(1, (int) JsonReq.required(template.settings(), defaults, "wolfCount")),
                Math.max(16, JsonReq.required(template.settings(), defaults, "targetRadius")));
    }

    /**
     * 召唤时实际生成的行（Spec.squad 与名额分配共用）：每支 Bot 首领的军队，有没有补兵门技能，首批都按 §9.4 = 在场 + 待命目标，
     * 再拆成在场 / 待命两段；总数里其余的只是 GateSkillRunner 的剩余数，不预先抽身份、装备和皮肤
     */
    static List<Position> summonRows(FactionTemplate template, FactionTemplate.Squad squad) {
        return summonRows(squad.positions());
    }

    static List<Position> summonRows(List<Position> positions) {
        return Position.split(GateSkillRunner.deployRows(positions));
    }

    /** 别名解析：如 Law -> lettucek, Spoke -> spokeishere */
    public static String resolveAlias(String query, Map<String, String> bosses) {
        for (var e : bosses.entrySet()) {
            String id = e.getValue();
            if ("jamatop".equals(id)) continue;
            Spec s = spec(id);
            if (s == null) continue;
            for (String a : s.aliases()) if (a.equalsIgnoreCase(query)) return id;
        }
        return null;
    }

    private static Instance deployment(BotUnit unit) {
        var inst = SummonLedger.deployment(unit.incarnation);
        if (inst == null || inst.phase != Phase.FIGHT || inst.army != LeaderArmy.ofUnit(unit)) return null;
        if (inst.army.leader != null && !inst.army.leader.equals(inst.id)) {
            var commander = SummonLedger.commander(inst.army.leader);
            if (commander == null || commander.army != inst.army) return null;
        }
        return inst;
    }

    static io.github.noncontextual.playerecho.weapons.WitherCannonPattern.Template cannon(BotUnit unit) {
        var inst = deployment(unit);
        return inst == null ? null : inst.driver.cannon;
    }

    public static UnitOrders.March march(BotUnit unit, UUID leader) {
        if (unit.command.held()) return null;
        var inst = deployment(unit);
        if (inst == null || inst.march == null || unit.id.equals(inst.id)) return null;
        return inst.id.equals(leader) || inst.privateArmy() && leader != null && leader.equals(inst.army.leader)
                ? inst.march : null;
    }

    public static boolean isBoss(UUID uuid) {
        var b = SummonLedger.commander(uuid);
        return b != null && (!b.friendly() || b.subordinate());
    }

    public static JamatoBoss.Boss jamato() {
        return ACTIVE.get("jamatop") instanceof JamatoBoss.Boss boss ? boss : null;
    }

    static void ordinaryTotemPopped(ServerPlayer player) {
        GateSkillRunner.popped(player.getUUID());
    }

    public static String tokenCarrier(LeaderArmy army) {
        if (army == null) return null;
        for (Instance inst : ACTIVE.values()) if (!inst.over() && !inst.friendly() && inst.army == army && inst.spec.spawnLeader()) return "boss " + inst.leaderName;
        return null;
    }

    public static boolean jamatoRecall(LeaderArmy army) {
        return ACTIVE.values().stream().anyMatch(b -> b.army == army && !b.over() && JamatoBoss.isTemplate(b.spec.template()));
    }

    public static boolean leads(LeaderArmy army) {
        if (army == null) return false;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.army == army) return true;
        return false;
    }

    /** 在场 Boss 军的召唤模板给成员的能力授权（settings.memberGrants，ontology §5.1）；faction 不是在场 Boss 军为 null */
    public static java.util.Set<String> memberGrants(String faction) {
        java.util.Set<String> out = null;
        if (faction != null) for (Instance b : ACTIVE.values())
            if (!b.over() && !b.friendly() && b.army != null && b.army.faction.equals(faction)) {
                if (out == null) out = new java.util.HashSet<>();
                out.addAll(b.spec.template().memberGrants());
            }
        return out;
    }

    public static boolean isBossArmy(String faction) {
        if (faction == null) return false;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.army != null && b.army.faction.equals(faction)) return true;
        return false;
    }

    /** 生成敌军界面的阵营同盟分组：同色互为友方、不同色互打；PLAYER 与召唤者及玩家麾下军队同盟 */
    public enum Alliance {
        FFA("各自为战"), PLAYER("友方（和我一队）"), RED("红队"), BLUE("蓝队"), GREEN("绿队"), YELLOW("黄队"), PURPLE("紫队");

        public final String label;

        Alliance(String label) {
            this.label = label;
        }

        public Alliance step(int delta) {
            var all = values();
            return all[(ordinal() + delta + all.length) % all.length];
        }
    }

    private static final Map<String, Alliance> PLANNED_ALLIANCE = new HashMap<>();

    /** 内置阵营卡片上选的分组，按军队记：玩家自己带的这支军队也算这一组（自己的 NULL 和 agyl 同选红队 = 同盟） */
    private static final Map<String, Alliance> ARMY_ALLIANCE = new java.util.concurrent.ConcurrentHashMap<>();

    public static Alliance allianceOfKey(String key) {
        if (key == null) return Alliance.FFA;
        for (Instance b : ACTIVE.values()) {
            if (!b.over() && !b.friendly() && (key.equals(b.key) || key.equals(b.spec.id()))) return b.alliance;
        }
        return PLANNED_ALLIANCE.getOrDefault(key, Alliance.FFA);
    }

    public static void setAlliance(String key, Alliance alliance) {
        if (key == null || alliance == null) return;
        if (alliance == Alliance.FFA) PLANNED_ALLIANCE.remove(key);
        else PLANNED_ALLIANCE.put(key, alliance);
        var preset = FactionTemplateLoader.builtin(key);
        if (preset != null && alliance == Alliance.FFA) ARMY_ALLIANCE.remove(preset.army());
        else if (preset != null) ARMY_ALLIANCE.put(preset.army(), alliance);
        for (Instance b : ACTIVE.values()) {
            if (!b.over() && !b.friendly() && (key.equals(b.key) || key.equals(b.spec.id()))) b.alliance = alliance;
        }
    }

    private static Instance bossInstance(LeaderArmy army) {
        if (army == null) return null;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.army == army) return b;
        return null;
    }

    /** 同盟关系：同色（非各自为战）的两支 Boss 军互为友方；PLAYER 分组与玩家及其麾下军队互为友方 */
    public static boolean allied(LeaderArmy a, Entity e) {
        if (a == null || e == null) return false;
        Instance ia = bossInstance(a);
        BotUnit eu = e instanceof ServerPlayer sp ? NullArmy.unitOf(sp) : null;
        LeaderArmy eb = eu != null && !eu.standalone() ? LeaderArmy.ofUnit(eu) : null;
        Instance ib = eb == null ? null : bossInstance(eb);
        if (ia != null && ib != null) return ia.alliance != Alliance.FFA && ia.alliance == ib.alliance;
        if (ia != null && ia.alliance == Alliance.PLAYER) {
            if (e instanceof ServerPlayer sp && eu == null) return true;
            if (eb != null && ib == null) return true;
        }
        if (ib != null && ib.alliance == Alliance.PLAYER && ia == null) return true;
        if (ia != null) return sameColour(ia.alliance, eb, e);
        return ib != null && sameColour(ib.alliance, a, null);
    }

    /** 颜色分组：other 是玩家带的军队（null = 真人 e，看他带的那几支），它那张阵营卡片选了同一种颜色 */
    private static boolean sameColour(Alliance colour, LeaderArmy other, Entity e) {
        if (colour == Alliance.FFA || colour == Alliance.PLAYER || ARMY_ALLIANCE.isEmpty()) return false;
        if (other != null) return ARMY_ALLIANCE.get(other.faction) == colour;
        for (LeaderArmy a : LeaderArmy.all()) if (ARMY_ALLIANCE.get(a.faction) == colour && a.ledBy(e.getUUID())) return true;
        return false;
    }

    /** 场上存在多支 Boss 军（含 JamatoP 与 BossSummons 各阵营首领）时，所有不同 Boss 军之间自动互相敌对 */
    static boolean hasHostileArmies() {
        int live = 0;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.army != null) live++;
        return live >= 2;
    }

    static boolean hostileArmy(LeaderArmy army, String other) {
        if (army == null || other == null || army.faction.equals(other)) return false;
        Instance ia = bossInstance(army);
        if (ia == null) return false;
        LeaderArmy o = LeaderArmy.byId(other);
        Instance ib = bossInstance(o);
        if (ib == null) return false;
        return ia.alliance == Alliance.FFA || ia.alliance != ib.alliance;
    }

    public static boolean hostilePlayer(LeaderArmy army, Entity entity) {
        if (!(entity instanceof ServerPlayer player)) return false;
        for (Instance b : ACTIVE.values()) {
            if (b.over() || b.friendly() || b.army != army) continue;
            if (b.alliance == Alliance.PLAYER) return false;
            if (allied(army, entity)) return false;
            return !player.getUUID().equals(b.id) && army.primaryPick.legalPlayerTarget(b.world.getServer(), player);
        }
        return false;
    }

    /** 目标阵亡 / 下线：同步从所有 Boss 与伪领袖的锁定组与点名中移出 */
    public static void targetGone(UUID target) {
        if (target == null) return;
        for (Instance b : ACTIVE.values()) {
            b.driver.group.remove(target);
            if (target.equals(b.driver.target)) b.driver.target = null;
            if (target.equals(b.driver.current)) {
                if (b instanceof JamatoBoss.Boss jamato) JamatoBoss.releaseCurrent(jamato);
                else b.driver.track(null);
            }
        }
    }

    /** Boss 军锁定组里的目标不因脱离视野而进入 REGROUP */
    public static boolean locks(LeaderArmy army, UUID target) {
        if (army == null || target == null) return false;
        for (Instance b : ACTIVE.values()) {
            if (!b.over() && !b.friendly() && b.phase == Phase.FIGHT && b.army == army && b.driver.group.contains(target)) return true;
        }
        return false;
    }

    /**
     * 与 JamatoBoss.lockFor 同规格（多目标锁定组 + MELEE_REACH 滞回）：
     * 乱斗时每个 Bot 各自锁 driver.group 里离自己最近的敌方，而不是全军死盯 Boss 选的那 1 个人；
     * 伪领袖（Wemmbu / FlameFrags）同样复用这套锁定组。
     */
    static UUID lockFor(BotUnit u, ServerPlayer p) {
        if (u == null || p == null || u.command.held()) return null;
        for (Instance b : ACTIVE.values()) {
            if (b.over() || b.friendly() || b.phase != Phase.FIGHT || b.driver.group.isEmpty()) continue;
            boolean match = !u.standalone() && LeaderArmy.ofUnit(u) == b.army
                    && (!b.privateArmy() || b.army.squadOf(p.getScoreboardName().toLowerCase(Locale.ROOT)) == b.squad);
            if (!match) continue;
            var players = b.world.getServer().getPlayerList();
            ServerPlayer best = null, kept = null;
            double bd = Double.POSITIVE_INFINITY, kd = Double.POSITIVE_INFINITY;
            for (UUID id : b.driver.group) {
                ServerPlayer q = players.getPlayer(id);
                if (q == null || !q.isAlive() || !Relations.targetablePlayer(q) || !WorldScope.same(q, p)) continue;
                double d = q.distanceTo(p);
                if (d < bd) { bd = d; best = q; }
                if (id.equals(u.lockedOn)) { kept = q; kd = d; }
            }
            if (kept != null && kd <= bd + Range.MELEE_REACH) best = kept;
            return best == null ? null : best.getUUID();
        }
        return null;
    }

    /** 阵营首领 Boss 副手秒换图腾（普通图腾先，信物最后） */
    public static void refill(ServerPlayer p) {
        if (p == null || !p.isAlive() || !isBoss(p.getUUID())) return;
        var inv = p.getInventory();
        ItemStack off = p.getOffhandItem();
        if (ItemCaps.totem(off)) return;
        int ordinary = -1, token = -1;
        for (int i = 0; i < 36 && ordinary < 0; i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.totem(s)) ordinary = i;
            else if (token < 0 && s.is(Items.TOTEM_OF_UNDYING) && Tokens.isToken(s)) token = i;
        }
        int from = ordinary >= 0 ? ordinary : token;
        if (from < 0) return;
        p.setItemInHand(InteractionHand.OFF_HAND, inv.getItem(from));
        inv.setItem(from, off);
    }

    static boolean summon(String id, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, java.util.function.Consumer<String> reply) {
        return preset(id, src, at, target, fresh, reply).problem() == null;
    }

    /** 预设阵营按模板逐队提交（单队也走 submit 的逐队循环）；拒绝原因也经 reply 报出 */
    public static SummonRequests.Receipt preset(String id, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, java.util.function.Consumer<String> reply) {
        return preset(id, src, at, target, fresh, reply, Map.of());
    }

    public static SummonRequests.Receipt preset(String id, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, java.util.function.Consumer<String> reply, java.util.Map<Integer, SummonTactics> tactics) {
        var raw = FactionTemplateLoader.builtin(id.toLowerCase(Locale.ROOT));
        var template = raw == null ? null : raw.effective(src.getPlayer() == null ? null : src.getPlayer().getUUID());
        String no = !JamatoBoss.enabled() ? "boss 已在服务器关闭（-Dplayerecho.boss=false）" : raw == null ? "找不到召唤配置 " + id
                : template.size() > FactionTemplateLoader.MAX_MEMBERS || template.size() == 0 ? "覆盖后人数须为 1–700" : null;
        var result = no == null ? SummonRequests.submitEnemy(template, src, at, target, fresh, reply, tactics) : SummonRequests.Receipt.refused(no);
        if (result.problem() != null) reply.accept(result.problem());
        return result;
    }

    static boolean sameLeader(Instance inst, UUID owner, FactionTemplate.Squad squad) {
        return inst != null && !inst.over() && inst.army != null && inst.spec.spawnLeader()
                && java.util.Objects.equals(owner, inst.owner) && inst.spec.plan().equals(squad)
                && inst.ledger.owns(inst.leaderName);
    }

    private static boolean topUp(Instance inst, List<SummonLedger.Slot> slots, java.util.function.Consumer<String> reply) {
        if (inst.phase != Phase.FIGHT || inst.toppingUp) {
            reply.accept("该编队仍在加载");
            return false;
        }
        var eligible = SummonRequests.skipTaken(inst.world.getServer(), inst.owner, slots);
        String error = SummonRequests.prepare(inst, eligible);
        if (error != null) { reply.accept(error); return false; }
        if (!inst.stagedReserve.isEmpty()) {
            inst.toppingUp = true;
            SummonStaging.queue(inst, inst.army, inst.stagedReserve, member -> SummonRequests.stage(inst, member), inst.ledger::disbanded, 2);
        }
        reply.accept(inst.spec.name() + " 补齐到满编，新增待命 " + inst.stagedReserve.size() + " 名");
        return true;
    }

    private static boolean summon(Spec s, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh,
                                  LeaderArmy chosenArmy, SummonOutlook.Assignment assignment, java.util.function.Consumer<String> reply) {
        var key = assignment.group().key();
        var slots = assignment.slots();
        if (!JamatoBoss.enabled()) { reply.accept("Boss 召唤已在服务器关闭"); return false; }
        boolean friendly = chosenArmy != null && (FactionDefs.personalArmy(chosenArmy.faction) || FactionDefs.subordinateArmy(chosenArmy.faction));
        UUID owner = src.getPlayer() != null ? src.getPlayer().getUUID() : null;
        Instance active = ACTIVE.get(key);
        if (active != null && !active.over()) {
            if (!fresh && sameLeader(active, owner, s.plan())) return topUp(active, slots, reply);
            reply.accept(s.name() + " 已在场：先 /playerecho summon " + s.name() + " remove");
            return false;
        }
        MinecraftServer server = src.getServer();
        String problem = Positions.check(s.squad().positions(), owner, new java.util.HashSet<>());
        if (problem != null) { reply.accept(problem); return false; }
        var commander = s.squad().commander();
        UUID instance = UUID.randomUUID();
        int group = assignment.group().number();
        ServerLevel world = src.getLevel();
        float yaw = src.getRotation().y;
        if (target != null && WorldScope.same(target, world)) {
            at = target.position();
            yaw = target.getYRot();
        }
        int[] f = GateFacing.front(yaw);
        Vec3 spawnPos = groundAt(world, at.x + f[0] * s.front(), at.y, at.z + f[1] * s.front());
        BlockPos anchor = BlockPos.containing(at);
        BlockPos gatePos = BlockPos.containing(at.x + f[0] * s.front(), at.y, at.z + f[1] * s.front());
        double walkOut = s.spawnLeader() ? JsonReq.numberOr(s.squad().arrival(s.squad().commander()).settings(), "walkOut", 3) : 3;
        double back = Math.max(1, s.front() - walkOut);
        UnitOrders.Pt outPt = new UnitOrders.Pt(WorldScope.id(world), at.x + f[0] * back, at.y, at.z + f[1] * back, yaw + 180);
        UUID summonerId = target != null ? target.getUUID() : (src.getPlayer() == null ? null : src.getPlayer().getUUID());

        LeaderArmy army = chosenArmy != null ? chosenArmy : LeaderArmy.of(s.army());
        int surviving = chosenArmy == null ? NullArmy.strength(army) : 0;
        boolean takeover = surviving > 0;
        String prevEra = chosenArmy == null ? army.preset().id() : "";
        int squadNumber = chosenArmy == null ? 0 : SummonRequests.freeSquad(army);
        if (squadNumber < 0) { reply.accept("没有空闲编队"); return false; }
        {
            if (chosenArmy == null && leads(army)) {
                reply.accept(army.label() + " 已有首领 Boss 在场");
                return false;
            }
            String taken = chosenArmy == null ? Tokens.carriedBy(server, army) : null;
            if (taken != null) {
                reply.accept(army.label() + " 的信物在 " + taken + " 身上，不能召唤");
                return false;
            }
            if ("jamatop".equals(s.id()) && target != null && !army.primaryPick.legalPlayerTarget(server, target)) {
                reply.accept("指定目标必须是存活的敌方玩家或 Bot，且处于生存或冒险模式");
                return false;
            }
            // 硬规则（作者 11-24）：所有阵营 Boss 第一次直接把全部随行 + 预备队生成上待命平台，再出兵到面前，后续不许再生成
            String no = Staging.prepare(world, at.x, at.z);
            if (no != null) { reply.accept(no); return false; }
            if (!fresh && BotSpawning.regularRoom() == 0) { reply.accept("Bot 数量已达上限"); return false; }
        }
        boolean gateEntrance = s.leaderMode() == Mode.PORTAL;
        int allocated = slots.size();
        slots = SummonRequests.skipTaken(server, owner, slots);
        BotSpawning.Birth leaderUnit = null;
        String leaderName = s.name();
        if (commander != null) {
            var address = new Placement.Address(s.id(), instance, group, commander.id(), 0);
            var b = BotSpawning.resolvePosition(server, army, owner, commander, address, false, false, false);
            if (b == null) { reply.accept("首领名字已占用或用尽"); return false; }
            leaderName = b.name();
            leaderUnit = BotSpawning.freeze(server, UUIDUtil.createOfflinePlayerUUID(leaderName), b);
            if (leaderUnit == null) { reply.accept("首领装备不可用"); return false; }
        }
        UUID targetId = target == null ? null : target.getUUID();
        int now = server.getTickCount();
        Instance inst = JamatoBoss.isTemplate(s.template())
                ? new JamatoBoss.Boss(s, army, world, anchor, gatePos, outPt, yaw, prevEra, targetId, summonerId, now)
                : new Instance(s, army, world, anchor, gatePos, outPt, yaw, prevEra, targetId, summonerId, Phase.STAGE, now);
        inst.key = key;
        inst.owner = owner;
        inst.leaderName = leaderName;
        inst.leaderUnit = leaderUnit;
        inst.instance = instance;
        if (s.spawnLeader()) inst.id = leaderUnit.actor();
        if (chosenArmy != null) inst.squad = squadNumber;
        inst.ledger = new SummonLedger(s.name(), owner, group, s.squad().size());
        if (leaderUnit != null) {
            if (!BotSpawning.reserve(server, army, leaderUnit)) { reply.accept("首领名字已占用"); return false; }
            inst.stagedReserve.add(leaderUnit);
        }
        String error = SummonRequests.prepare(inst, slots);
        if (error != null) { reply.accept(error); return false; }
        if (fresh) Dismissal.disband(server, army, true);
        if (chosenArmy == null) {
            army.resetOrders();
            if (!s.spawnLeader()) activeFree(army);
            if (!s.preset().isEmpty()) army.changePreset(server, s.preset());
        }
        for (int i = slots.size(); i < allocated; i++) inst.ledger.missing(s.name(), "已在场或待上线");
        for (int i = allocated + (s.spawnLeader() ? 1 : 0); i < s.squad().size(); i++) inst.ledger.missing(s.name(), "已达 Bot 上限");
        if (inst instanceof JamatoBoss.Boss jamato) jamato.reserveTotal = inst.stagedReserve.size() - 1;

        Squad sq = army.squads[inst.squad];
        UnitOrders.Pt bossSpot = gateEntrance ? outPt : new UnitOrders.Pt(WorldScope.id(world), spawnPos.x, spawnPos.y, spawnPos.z, yaw + 180);
        sq.set(new UnitOrders.State(LeaderOrderSpec.get().defStance(), new UnitOrders.Order("hold", bossSpot, null, army.id()), null));
        if (inst.subordinate()) SummonRequests.followCommander(inst, Squad.BOSS_SQUAD);
        inst.alliance = PLANNED_ALLIANCE.getOrDefault(key, PLANNED_ALLIANCE.getOrDefault(s.id(), Alliance.FFA));
        detach(key);
        ACTIVE.put(key, inst);
        inst.ledger.bind(inst);
        if (inst instanceof JamatoBoss.Boss jamato && !inst.privateArmy()) JamatoBoss.prepare(jamato);
        int cadence = Math.clamp((int) JsonReq.numberOr(s.squad().entrance().settings(), "spawnEvery", 2), 1, 20);
        inst.stageUntil = now + Math.max(600, cadence * inst.stagedReserve.size() + 400);
        SummonStaging.queue(inst, army, inst.stagedReserve, member -> SummonRequests.stage(inst, member), inst.ledger::disbanded, cadence);
        if (!inst.privateArmy() || inst.subordinate()) GateSkillRunner.start(inst, now);
        if (takeover) {
            String action = s.spawnLeader() ? "重新登场并接管" : "军队接管";
            reply.accept(s.name() + "（" + army.label() + "）：" + action + "残余 " + surviving + " 名 Bot，将按模板补齐到满编");
        } else {
            String hint = !s.spawnLeader() ? "全军加载完后分散入场"
                    : gateEntrance ? "门将开在 " + gatePos.toShortString()
                    : s.leaderMode() == Mode.HORN && !FactionDefs.deployFromTokenPanel(s.army())
                            ? "全军加载完后本人登场并吹号出兵" : "全军加载完后本人登场并出兵";
            reply.accept(s.name() + "（" + army.label() + "）：" + hint + "，完成后在快捷栏上方报告实际人数");
        }
        return true;
    }

    public static int remove(String id, MinecraftServer server) {
        String root = id.toLowerCase(Locale.ROOT);
        int removed = 0;
        for (String key : List.copyOf(ACTIVE.keySet()))
            if (key.startsWith(root + "/")) removed += removeOne(key, server);
        return removed + removeOne(root, server);
    }

    static Instance detach(String key) {
        Instance inst = ACTIVE.remove(key);
        if (inst != null) inst.ledger.unbind();
        return inst;
    }

    private static int removeOne(String key, MinecraftServer server) {
        Instance inst = detach(key);
        if (inst == null) return 0;
        GateSkillRunner.ended(inst);
        WitherCannon.cancelSalvos(inst.id);
        SummonStaging.cancel(inst);
        if (inst.army == null) return removeLeader(server, inst);
        if (inst.privateArmy()) {
            inst.waves.forEach(GateWave::abort);
            GateBatches.demolish(inst.bossBatch);
            int sent = removeLeader(server, inst);
            for (String name : inst.ledger.names()) if (Dismissal.sendOff(server, name)) sent++;
            return sent;
        }
        LeaderArmy army = inst.army;
        // 换主保护（同 JamatoBoss）：若军队已被其他玩家或另一场活跃 Boss 接管，只清旧实例与旧 Boss 本人，绝不遣散现役军队
        boolean transferred = (army.leader != null && !army.leader.equals(inst.id))
                || leads(army);
        if (transferred) {
            return removeLeader(server, inst);
        }
        for (GateBatches.Batch g : GateBatches.autos(army)) GateBatches.demolish(g);
        GateWave.drop(army);
        ServerPlayer p = server.getPlayerList().getPlayer(inst.id);
        if (p != null) for (int i = 0; i < p.getInventory().getContainerSize(); i++)
            if (Tokens.isToken(p.getInventory().getItem(i))) p.getInventory().setItem(i, ItemStack.EMPTY);
        int n = removeLeader(server, inst) + Dismissal.disband(server, army, true);
        Tokens.released(server, army.faction, inst.id);
        if (inst instanceof JamatoBoss.Boss jamato) JamatoBoss.restore(jamato);
        if (!inst.prevEra.isEmpty()) army.changePreset(server, inst.prevEra);
        WorldState.markDirty();
        return n;
    }

    private static int removeLeader(MinecraftServer server, Instance inst) {
        return inst.spec.spawnLeader() && inst.ledger.owns(inst.leaderName) && Dismissal.sendOff(server, inst.leaderName) ? 1 : 0;
    }

    public static boolean isActive(String id) {
        return id != null && live(id).findAny().isPresent();
    }

    /** 该模板各队实例名下仍在场或待上线的 Bot 数 */
    public static int fielded(String id) {
        return live(id).mapToInt(inst -> inst.ledger.names().size()).sum();
    }

    static java.util.stream.Stream<Instance> live(String id) {
        String root = id.toLowerCase(Locale.ROOT);
        return ACTIVE.entrySet().stream().filter(e -> (e.getKey().equals(root) || e.getKey().startsWith(root + "/")) && !e.getValue().over())
                .map(Map.Entry::getValue);
    }

    static SummonOutlook.Plan allocate(FactionTemplate template, List<SummonRequests.Group> groups, UUID owner,
                                 Map<String, NullArmy.SummonMember> members, int capacity, int personal, boolean dev) {
        var result = new ArrayList<SummonOutlook.Assignment>();
        int leaders = Math.min(capacity, (int) groups.stream().filter(SummonRequests.Group::needsLeader).count());
        int regular = leaders, named = 0, shared = personal;
        for (var group : groups) {
            var squad = group.squad();
            var inst = group.active();
            if (group.needsLeader() && leaders-- <= 0) continue;
            if (inst != null && (inst.phase != Phase.FIGHT || inst.toppingUp)) continue;
            boolean subordinate = dev && squad.commander() != null;
            int available = shared;
            if (subordinate) {
                var army = LeaderArmy.byId(FactionDefs.subordinateArmy(owner, template.id() + "/" + group.number()));
                available = army == null ? NullArmy.MAX_FIGHTERS : BotSpawning.personalRoom(army);
            }
            int room = capacity - regular - named;
            var rows = summonRows(template, squad);
            var slots = inst == null
                    ? SummonLedger.allocate(rows, owner, members, room, available)
                    : inst.ledger.vacancies(rows, owner, room, available);
            for (var slot : slots) {
                if (slot.remnant() != null) {
                    var member = members.get(slot.remnant());
                    members.values().removeIf(other -> member.life().equals(other.life()));
                } else if (slot.row().aux() == null) regular++;
                else {
                    named++;
                    if (!subordinate) shared--;
                }
            }
            result.add(new SummonOutlook.Assignment(group, slots));
        }
        return new SummonOutlook.Plan(result, new GenerationDraft.Preview(regular, named, personal - shared));
    }

    public static int hostileSummons() {
        return (int) ACTIVE.values().stream().filter(Instance::hostile).map(inst -> inst.spec.id()).distinct().count();
    }

    public static int removeAll(MinecraftServer server) {
        int n = 0;
        for (Instance inst : List.copyOf(ACTIVE.values())) if (inst.hostile()) n += removeOne(inst.key, server);
        return n;
    }

    public static void forget() {
        ACTIVE.values().forEach(inst -> inst.ledger.unbind());
        ACTIVE.clear();
        PLANNED_ALLIANCE.clear();
        ARMY_ALLIANCE.clear();
        SummonStaging.clear();
    }

    public static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        SummonStaging.tick(now);
        UnderscoreCannon.tick(server);
        CannonRods.tick(server);
        if (ACTIVE.isEmpty()) return;
        for (Instance inst : List.copyOf(ACTIVE.values())) {
            if (inst.over()) {
                GateSkillRunner.tick(server, inst, null, now);
                if (inst.releaseUntil > 0) {
                    if (drainStaged(server, inst.army, inst.world, inst.anchor, inst.id, inst.releaseUntil,
                            inst.ledger.names(), inst.spec.army(), inst.friendly(),
                            inst.spec.memberMode() == Mode.PORTAL ? FactionDefs.EntryPath.INSTANT : FactionDefs.EntryPath.HORN)) {
                        inst.releaseUntil = 0;
                        inst.ledger.report(server, inst.stagedReserve, Map.of(), true);
                    } else continue;
                }
                // 势力全员阵亡（或独立角色阵亡）即彻底清理为不在场
                if (inst.army == null || inst.privateArmy() || NullArmy.strength(inst.army) == 0) {
                    if (inst.army != null && !inst.privateArmy() && (inst.army.leader == null || inst.army.leader.equals(inst.id)))
                        Tokens.released(server, inst.army.faction, inst.id);
                    detach(inst.key);
                    GateSkillRunner.ended(inst);
                }
                continue;
            }
            ServerPlayer self = inst.spec.spawnLeader() ? server.getPlayerList().getPlayer(inst.id) : null;
            if (inst.army != null) {
                LeaderSkillDriver.tickFaction(server, inst, self, now);
            } else {
                if (self != null) inst.seenOnline = true;
                if (self == null) {
                    if (inst.seenOnline || now - inst.phaseAt > 100) {
                        finish(server, inst, inst.seenOnline);
                        detach(inst.key);
                    }
                    continue;
                }
                if (!self.isAlive()) {
                    finish(server, inst, true);
                    detach(inst.key);
                    continue;
                }
                if (inst.phase == Phase.STAGE) {
                    var unit = NullArmy.unitOf(self);
                    if (unit != null && LeaderSkillDriver.arriveLeader(inst, self, unit)) {
                        inst.phase = Phase.FIGHT;
                        inst.phaseAt = now;
                        AutoSkills.quietCannon(inst.driver, now);
                    } else if (now - inst.phaseAt > 600) {
                        ModLog.LOG.warn("[boss] {} 没能从待命区登场，收尾放弃", inst.spec.name());
                        finish(server, inst, false);
                        detach(inst.key);
                    }
                    continue;
                }
                if (NullArmy.unitOf(self) != null) inst.ledger.report(server, inst.stagedReserve, Map.of(), true);
                LeaderSkillDriver.invokeLeaderSkills(server, inst, self);
            }
        }
    }

    /** 统一收尾（Boss 或伪领袖阵亡 / 登场放弃）：关残留门、清锁定组、释放信物占用、全服播报 */
    static void finish(MinecraftServer server, Instance inst, boolean announce) {
        EntryScene.end(inst);
        if (inst.over()) return;
        inst.phase = Phase.OVER;
        inst.ledger.unbind();
        SummonStaging.cancel(inst);
        inst.driver.group.clear();
        inst.driver.target = null;
        inst.driver.track(null);
        GateBatches.demolish(inst.bossBatch);
        GateBatches.demolish(inst.tntBatch);
        inst.tntBatch = null;
        // 若阵亡时地上还放着补给潜影盒，清理掉状态引用（保留方块在地上可被玩家拾取/破坏，不凭空吞掉）
        inst.box.clear();
        if (inst.army != null && !inst.privateArmy()) {
            // 结束了的波次留下的门已不在 GateWave 里：按军队把留着的门一并拆掉（12-10 审阅 #4）
            for (GateBatches.Batch g : GateBatches.autos(inst.army)) if (g.kept()) GateBatches.demolish(g);
            GateWave.drop(inst.army);
            if (!announce) removeLeader(server, inst);
            inst.releaseUntil = server.getTickCount() + 600;
            activeFree(inst.army);
            if (inst.army.leader == null || inst.army.leader.equals(inst.id))
                Tokens.leaderGone(server, inst.army.faction, inst.id, announce);
        }
        if (inst.army != null && inst.privateArmy()) {
            inst.waves.forEach(GateWave::abort);
            if (!announce) removeLeader(server, inst);
            inst.releaseUntil = server.getTickCount() + 600;
        }
        if (inst.army == null) inst.ledger.report(server, inst.stagedReserve, Map.of(), true);
        if (announce) {
            String tag = inst.army != null ? "[" + inst.army.label() + "] " : "[PlayerEcho] ";
            ModLog.LOG.info("[boss] {}{} 倒下，收尾完成", tag, inst.leaderName); // QUIETCAST1213
        }
        if (inst.subordinate()) {
            Tokens.released(server, inst.army.faction, inst.id);
            SummonRequests.followCommander(inst, inst.squad);
        }
    }

    static boolean drainStaged(MinecraftServer server, LeaderArmy army, ServerLevel world, BlockPos anchor,
                               UUID leader, int deadline, java.util.Collection<String> names, String faction, boolean friendly,
                               FactionDefs.EntryPath path) {
        if (server.getTickCount() >= deadline) return true;
        if (!friendly && !FactionDefs.customArmy(army.faction) && army.leader != null && !army.leader.equals(leader)) return true;
        if (names.stream().anyMatch(StagedBots::stagedPending)) return false;
        var held = new ArrayList<ServerPlayer>();
        for (String name : names) {
            var unit = NullArmy.units().get(name);
            if (unit == null || !unit.command.held() || leader.equals(unit.id)) continue;
            var bot = server.getPlayerList().getPlayer(unit.id);
            if (bot != null && bot.isAlive() && !io.github.noncontextual.playerecho.kits.EquipmentEscrow.held(bot)) held.add(bot);
        }
        if (held.isEmpty()) return true;
        return SoloBots.deployPicked(world, anchor, held, null, faction, FactionDefs.EntrySheet.of(path)) == held.size();
    }

    static void activeFree(LeaderArmy army) {
        for (Squad squad : army.squads) {
            if (squad.no == Squad.BOSS_SQUAD) continue;
            squad.set(new UnitOrders.State("active", new UnitOrders.Order("free", null, null, army.id()), null));
        }
    }

    /** 统一目标组同步（真 Boss 与伪领袖 Wemmbu/FlameFrags 共用 AutoSkills.Driver） */
    static ServerPlayer syncDriver(MinecraftServer server, Instance inst, ServerPlayer self) {
        inst.driver.group.removeIf(id -> {
            var q = server.getPlayerList().getPlayer(id);
            return !AutoSkills.legalTarget(server, inst.driver, self, q) || !WorldScope.same(q, self);
        });
        List<ServerPlayer> enemies = AutoSkills.enemies(server, inst.army, self, inst.spec.targetRadius());
        inst.driver.enemies = Math.max(1, (int) enemies.stream().filter(p -> NullArmy.unitOf(p) == null || isBoss(p.getUUID())).count());
        ServerPlayer picked = AutoSkills.pick(server, inst.driver, self, enemies);
        inst.driver.track(picked);
        return picked;
    }

    static void itemFrame(Instance inst, ServerPlayer self, java.util.function.Consumer<BotInput.ItemFrame> action) {
        BotInput.proposeItemFrame(self, inst.spec.id(), frame -> {
            if (ACTIVE.get(inst.key) == inst && !inst.over()) action.accept(frame);
        });
    }

    /** 编制写的常驻指令与交战姿态（protocols_1217 §4）：兵入场后套到他们所在的编队；没写的保持入场后动作给的 */
    static void plannedOrders(Instance inst) {
        var plan = inst.spec.squad();
        if (plan.order() == null && plan.stance() == null) return;
        UnitOrders.Order order = plan.order() == null ? null : Squad.readOrder(plan.order());
        var squads = new java.util.TreeSet<Integer>();
        for (String member : inst.ledger.names()) {
            int n = inst.army.squadOf(member);
            if (n > 0 && n != Squad.BOSS_SQUAD && !member.equalsIgnoreCase(inst.leaderName)) squads.add(n);
        }
        for (int n : squads) {
            Squad sq = inst.army.squads[n];
            sq.set(new UnitOrders.State(plan.stance() != null ? plan.stance() : sq.state.stance(),
                    order != null ? order.withAnchor(inst.army.id()) : sq.state.order(), null));
        }
    }

    static SummonRequests.Receipt submit(FactionTemplate template, LeaderArmy army, CommandSourceStack src, Vec3 centre, ServerPlayer target, boolean fresh,
                                  java.util.function.Consumer<String> reply) {
        return submit(template, army, src, centre, target, fresh, reply, Map.of());
    }

    static SummonRequests.Receipt submit(FactionTemplate template, LeaderArmy army, CommandSourceStack src, Vec3 centre, ServerPlayer target, boolean fresh,
                                  java.util.function.Consumer<String> reply, java.util.Map<Integer, SummonTactics> tactics) {
        boolean builtin = army == null;
        UUID owner = src.getPlayer() == null ? null : src.getPlayer().getUUID();
        boolean personal = !builtin && FactionDefs.personalArmy(army.faction);
        String root = template.id() + (personal ? "@" + owner : "");
        var failures = new ArrayList<String>();
        int submitted = 0, members = 0;
        var groups = SummonRequests.groups(template, owner, root, builtin);
        var receiver = builtin ? LeaderArmy.of(template.army()) : army;
        var remnants = builtin ? NullArmy.summonMembers(receiver, null)
                : new LinkedHashMap<String, NullArmy.SummonMember>();
        int capacity = BotSpawning.regularRoom();
        if (fresh) {
            capacity += (int) remnants.values().stream().filter(m -> !m.placement().personalSlot()).count();
            remnants.clear();
        }
        var plan = allocate(template, groups, owner, remnants, capacity,
                fresh ? NullArmy.MAX_FIGHTERS : BotSpawning.personalRoom(receiver), personal);
        for (var assignment : plan.assignments()) {
            var group = assignment.group();
            int number = group.number(), i = number - 1;
            int[] facing = GateFacing.front(src.getRotation().y);
            int spread = i == 0 ? 0 : (i + 1) / 2 * (i % 2 == 0 ? -6 : 6);
            Vec3 at = centre.add(facing[1] * spread, 0, -facing[0] * spread);
            LeaderArmy joins = personal && group.squad().commander() != null ? LeaderArmy.subordinate(army, owner, template.id() + "/" + number)
                    : builtin && submitted > 0 ? LeaderArmy.of(template.army()) : army;
            var messages = new ArrayList<String>();
            boolean ok = summon(spec(template, group.squad()), src, at, target, fresh && submitted == 0, joins,
                    assignment, messages::add);
            if (ok) {
                submitted++;
                var instance = ACTIVE.get(group.key());
                if (!personal && group.active() == null && tactics.containsKey(number)) {
                    var selected = tactics.get(number);
                    if (SummonTactics.canCannon(template, group.squad())) instance.driver.cannon = selected.cannon();
                    if (selected.marching() && SummonTactics.canForm(group.squad()))
                        instance.march = new UnitOrders.March(instance.id, selected.formation());
                }
                if (instance.army != null && (FactionDefs.subordinateArmy(instance.army.faction)
                        || FactionDefs.customArmy(instance.army.faction))) {
                    instance.army.represent(template.permissions(group.squad()));
                }
                members += instance.army == null ? 1 : instance.stagedReserve.size();
                if (reply != null) messages.forEach(reply);
            } else for (String message : messages)
                failures.add(groups.size() == 1 ? message : "编队 " + number + "：" + message);
        }
        if (groups.size() > plan.assignments().size()) failures.add("编队仍在加载或 Bot 数量已达上限");
        int failed = groups.size() - submitted;
        if (submitted == 0) return new SummonRequests.Receipt(0, failed, 0, failures.isEmpty() ? "阵营中还没有 Bot" : String.join("；", failures));
        if (!failures.isEmpty()) {
            var message = String.join("；", failures);
            if (reply != null) reply.accept(message);
            else if (src.getPlayer() != null) io.github.noncontextual.playerecho.army.LeaderNotify.actionBar(src.getPlayer(), message);
        }
        return new SummonRequests.Receipt(submitted, failed, members, null);
    }

    static void bossGate(MinecraftServer server, Instance inst, StrikeSettings.Placement placement) {
        StrikeSettings s = BossGatePresets.of(inst.spec.id(), BossGatePresets.Kind.BOSS_ENTRANCE)
                .toSettings(1, placement);
        if (inst instanceof JamatoBoss.Boss) s.closeInterval = Math.max(1, (int) JamatoBoss.data().entry().required(SettingKey.CLOSE_INTERVAL.save));
        inst.bossBatch = GateBatches.openAuto(server, null, inst.army, inst.world, inst.anchor, s,
                GateBatches.AutoOrder.deploy(() -> {
                    if (!inst.ledger.owns(inst.leaderName) && !BotSpawning.nameTaken(server, inst.leaderName))
                        SummonRequests.stage(inst, inst.leaderUnit);
                }, java.util.Set.of(inst.subordinate() ? Squad.BOSS_SQUAD : inst.squad)).lingering(36000).waiting(1200), inst.face);
        GateWave.window(inst.bossBatch.job, inst.anchor.getY(), s);
    }

    static void dispatchRows(MinecraftServer server, Instance inst, ServerPlayer leader, BlockPos centre, Map<String, Integer> rows) {
        var squad = inst.spec.squad();
        var groups = new LinkedHashMap<FactionTemplate.Entrance, Map<String, Integer>>();
        for (var row : squad.positions()) {
            if (rows.getOrDefault(row.id(), 0) <= 0) continue;
            groups.computeIfAbsent(squad.arrival(row), unused -> new LinkedHashMap<>()).put(row.id(), rows.get(row.id()));
        }
        inst.waves.removeIf(w -> !GateWave.live().contains(w));
        var ride = FactionDefs.horn(inst.spec.army()).ride();
        int room = ride instanceof FactionDefs.BurstRide burst ? burst.perTick() : Integer.MAX_VALUE;
        var pending = new LinkedHashMap<String, Integer>();
        for (var group : groups.entrySet()) {
            var arrival = group.getKey();
            if (ride instanceof FactionDefs.BurstRide && arrival.sheet(inst.spec.leaderMode()).path() == FactionDefs.EntryPath.HORN) {
                for (var row : group.getValue().entrySet()) {
                    int take = Math.min(room, row.getValue());
                    if (take < row.getValue()) pending.put(row.getKey(), row.getValue() - take);
                    row.setValue(take);
                    room -= take;
                }
            }
            var selected = inst.ledger.staged(server, group.getValue());
            if (selected.isEmpty()) continue;
            if (inst.phase == Phase.FIGHT && inst.privateArmy()) {
                for (var bot : selected) inst.army.move(bot.getScoreboardName().toLowerCase(Locale.ROOT), inst.squad);
            }
            var mode = arrival.resolvedMode(inst.spec.leaderMode());
            if (mode == Mode.PORTAL) {
                var host = leader != null ? leader : inst.summoner == null ? null : server.getPlayerList().getPlayer(inst.summoner);
                if (host != null && WorldScope.same(host, inst.world)) troopGates(server, inst, host, selected, arrival.settings());
                else enterVisibly(inst, selected, host);
            } else {
                var entry = arrival.sheet(inst.spec.leaderMode());
                SoloBots.deployPicked(inst.world, centre, selected, leader, inst.spec.army(), entry, inst.out.yaw());
            }
        }
        inst.pendingBurst = pending;
        inst.burstCentre = centre;
    }

    static void troopGates(MinecraftServer server, Instance inst, ServerPlayer boss, List<ServerPlayer> selected, JsonObject entry) {
        int total = Math.max(1, (int) JsonReq.numberOr(entry, SettingKey.GATES.save, inst.spec.gates()));
        int k = Math.max(1, Math.min(total, (int) JsonReq.numberOr(entry, "batches", 3)));
        List<int[]> offs = AutoSkills.centres(k, JsonReq.numberOr(entry, "minRadius", 8),
                JsonReq.numberOr(entry, "maxRadius", 20), JsonReq.numberOr(entry, "spacing", 10));
        List<Integer> gates = AutoSkills.even(total, offs.size());
        boolean floating = JsonReq.numberOr(entry, "floating", 1) > 0 && offs.size() > 1 && SoloBots.nearGround(inst.world, inst.anchor);
        List<BlockPos> centres = new ArrayList<>();
        List<StrikeSettings> settings = new ArrayList<>();
        for (int i = 0; i < offs.size(); i++) {
            boolean air = floating && i == offs.size() - 1;
            BossGatePresets.Preset preset = BossGatePresets.pickEntranceBatch(inst.spec.id(), air, inst.driver.enemies);
            StrikeSettings s = preset.toSettings(gates.get(i), air ? StrikeSettings.Placement.AIR : preset.placement());
            s.interval = Math.max(1, (int) JsonReq.numberOr(entry, SettingKey.INTERVAL.save, s.interval));
            s.closeInterval = Math.max(1, (int) JsonReq.numberOr(entry, SettingKey.CLOSE_INTERVAL.save, s.closeInterval));
            s.deploy = "pairs".equals(JsonReq.stringOr(entry, SettingKey.DEPLOY.save, inst.spec.deploy())) ? StrikeSettings.Deploy.PAIRS : StrikeSettings.Deploy.SURGE;
            centres.add(inst.anchor.offset(offs.get(i)[0], 0, offs.get(i)[1]));
            settings.add(s);
        }
        var names = selected.stream().map(bot -> bot.getScoreboardName().toLowerCase(Locale.ROOT)).toList();
        var wave = GateWave.open(server, inst.army, boss, centres, settings, names,
                (int) JsonReq.numberOr(entry, "jitter", 5), "出场", (int) JsonReq.numberOr(entry, "linger", 20), Integer.MAX_VALUE);
        if (wave == null) {
            enterVisibly(inst, selected, boss);
            return;
        }
        wave.nothing = () -> enterVisibly(inst, selected, boss);
        inst.waves.add(wave);
        ModLog.LOG.info("[boss] {} 出兵预设门 {} 座分 {} 批，中心 {}", inst.spec.name(), total, offs.size(), inst.anchor.toShortString());
    }

    static boolean gateFailed(GateBatches.Batch batch) {
        return batch == null || batch.job.finished && batch.job.gateCount() == 0;
    }

    /** 该走门的兵没有门可走：不隐身，直接落在出场点附近 */
    private static void enterVisibly(Instance inst, List<ServerPlayer> selected, ServerPlayer boss) {
        var held = selected.stream().filter(bot -> {
            BotUnit u = NullArmy.unitOf(bot);
            return u != null && u.command.held() && bot.isAlive() && !bot.isRemoved();
        }).toList();
        int sent = SoloBots.deployPicked(inst.world, inst.anchor, held, boss, inst.spec.army(), FactionDefs.EntrySheet.of(FactionDefs.EntryPath.INSTANT));
        ModLog.LOG.warn("[boss] {} 没有门可走，{}/{} 名直接入场", inst.spec.name(), sent, held.size());
    }

    static Vec3 groundAt(ServerLevel world, double x, double y, double z) {
        int bx = BlockPos.containing(x, y, z).getX(), bz = BlockPos.containing(x, y, z).getZ();
        int top = Math.min(world.getMaxY() - 2, (int) Math.floor(y) + 6);
        int bot = Math.max(world.getMinY() + 1, (int) Math.floor(y) - 32);
        for (int yy = top; yy >= bot; yy--) {
            BlockPos feet = new BlockPos(bx, yy, bz);
            if (world.getBlockState(feet).getCollisionShape(world, feet).isEmpty()
                    && world.getBlockState(feet.above()).getCollisionShape(world, feet.above()).isEmpty()
                    && !world.getBlockState(feet.below()).getCollisionShape(world, feet.below()).isEmpty()) {
                return new Vec3(x, yy, z);
            }
        }
        return new Vec3(x, y, z);
    }
}
