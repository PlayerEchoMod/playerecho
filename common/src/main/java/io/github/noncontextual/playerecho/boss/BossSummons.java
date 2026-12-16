package io.github.noncontextual.playerecho.boss;

import net.minecraft.core.UUIDUtil;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Positions;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Roster;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.BossGatePresets;
import io.github.noncontextual.playerecho.deploy.EntryActions;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateFacing;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.deploy.StealthSites;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.deploy.TntDeployment;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.MobOrbitalConfig;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.WitherCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.world.SkyDrop;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.world.SettingKey;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import com.google.gson.JsonObject;
import net.minecraft.commands.CommandSourceStack;
import io.github.noncontextual.playerecho.boss.JamatoBoss.Phase;
import io.github.noncontextual.playerecho.boss.FactionTemplate.Mode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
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

    public record Spec(FactionTemplate template, FactionTemplate.Squad squad, double front, String deploy, int gates,
                       int abilityCooldown, int wolfCount, double targetRadius) {
        public String id() { return template.id(); }
        public String name() { return template.name(); }
        public String leaderName() {
            var bot = spawnLeader() ? Players.bot(null, squad.commander().value().bot()) : null;
            return bot == null ? null : bot.nick();
        }
        public List<String> aliases() { return template.aliases(); }
        public String army() { return template.army(); }
        public String era() { return squad.era() == null ? "" : squad.era(); }
        public FactionDefs.Era period() { return FactionDefs.era(army(), squad.era()); }
        public boolean solo() { return template.solo(); }
        public boolean spawnLeader() { return squad.commander() != null; }

        public Map<String, Integer> allocation(boolean reserve) {
            var out = new LinkedHashMap<String, Integer>();
            for (var p : squad.positions()) if (!p.leads() && p.value().reserve() == reserve) out.put(p.id(), p.count());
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
        NullArmy.Birth leaderUnit;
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
        boolean troopsOpened;
        boolean seenOnline;
        GateBatches.Batch bossBatch;
        GateBatches.Batch tntBatch;
        List<MinecartTNT> dropCarts = List.of();
        final List<GateWave> waves = new ArrayList<>();
        // Wemmbu 放潜影盒补给状态机（0=无, 1=已放待开, 2=已取待挖回）；记下维度、方块实体身份与原盒模板，防误拆替换盒或异维度同坐标盒
        ServerLevel boxWorld;
        BlockPos boxPos;
        net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity boxBe;
        ItemStack boxTemplate;
        int boxStage;
        int boxAt;
        int abilityStep;
        int nextRecipe = -1;
        boolean toppingUp;
        final Map<String, Integer> readyAt = new HashMap<>();
        final ArrayDeque<NullArmy.Birth> stagedReserve = new ArrayDeque<>();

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
            Instance current = inst;
            inst.driver.reserve = counts -> reserveNames(server, current, counts);
            PLAYER_AUTO.put(army.faction, inst);
        }
        templateSkills(server, inst, leader, now);
        return true;
    }

    public static void stopPlayerAutomation(String faction) {
        PLAYER_AUTO.remove(faction);
    }

    /** 军队当前时期的首领模板（同阵营不同时期的首领技能不同：NULL 的 Spoke 与 JamatoP）；JamatoP 走自己的配方表，返回 null */
    private static Spec specForArmy(LeaderArmy army) {
        String era = army.era() == null ? null : army.era().id();
        for (FactionTemplate template : FactionTemplateLoader.builtins()) {
            if (JamatoBoss.isTemplate(template)) continue;
            for (var squad : template.squads()) {
                if (squad.commander() == null || squad.skills().isEmpty()) continue;
                Spec spec = spec(template, squad);
                if (army.faction.equals(spec.army()) && (era == null || era.equals(squad.era()))) return spec;
            }
        }
        return null;
    }

    public static boolean ownsToken(UUID holder, String name) {
        Spec s = spec(name);
        return s != null && s.leaderName() != null && holder.equals(UUIDUtil.createOfflinePlayerUUID(s.leaderName()));
    }

    public static synchronized Spec spec(String id) {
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
        return new Spec(template, squad, JsonReq.required(leader == null ? entrance : squad.arrival(leader).settings(), defaults, "front"),
                JsonReq.stringOr(entrance, SettingKey.DEPLOY.save, "surge"), (int) JsonReq.required(entrance, defaults, SettingKey.GATES.save),
                Math.max(100, (int) JsonReq.required(template.settings(), defaults, "abilityCooldown")),
                Math.max(1, (int) JsonReq.required(template.settings(), defaults, "wolfCount")),
                Math.max(16, JsonReq.required(template.settings(), defaults, "targetRadius")));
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

    public static boolean isBoss(UUID uuid) {
        if (uuid == null) return false;
        for (Instance b : ACTIVE.values())
            if (!b.over() && (!b.friendly() || b.subordinate()) && (!b.spec.solo() || b.subordinate()) && b.spec.spawnLeader() && b.id.equals(uuid)) return true;
        return false;
    }

    public static JamatoBoss.Boss jamato() {
        return ACTIVE.get("jamatop") instanceof JamatoBoss.Boss boss ? boss : null;
    }

    static void ordinaryTotemPopped(ServerPlayer player) {
        for (Instance inst : ACTIVE.values()) {
            if (inst instanceof JamatoBoss.Boss boss && !inst.over() && inst.id.equals(player.getUUID())) {
                boss.pops++;
                return;
            }
        }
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

    public static boolean isBossArmy(String faction) {
        if (faction == null) return false;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.army != null && b.army.faction.equals(faction)) return true;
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
        boolean aBoss = BossSummons.leads(army);
        if (!aBoss) return false;
        LeaderArmy o = LeaderArmy.byId(other);
        return o != null && BossSummons.leads(o);
    }

    public static boolean hostilePlayer(LeaderArmy army, Entity entity) {
        if (!(entity instanceof ServerPlayer player)) return false;
        for (Instance b : ACTIVE.values()) {
            if (b.over() || b.friendly() || b.army != army) continue;
            return !player.getUUID().equals(b.id) && army.legalPlayerTarget(b.world.getServer(), player);
        }
        return false;
    }

    /** 独立敌方召唤角色（Wemmbu / FlameFrags）：一人军队，敌人表是所有人（relations_1207 §2 第 3 层，由 Relations 给出） */
    public static boolean soloSummon(UUID id) {
        if (id == null) return false;
        for (Instance b : ACTIVE.values()) if (!b.over() && !b.friendly() && b.spec.solo() && id.equals(b.id)) return true;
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
            boolean match = b.spec.solo()
                    ? (u.standalone() && b.id.equals(p.getUUID()))
                    : (!u.standalone() && LeaderArmy.ofUnit(u) == b.army
                    && (!b.privateArmy() || b.army.squadOf(p.getScoreboardName().toLowerCase(Locale.ROOT)) == b.squad));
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
    public static Receipt preset(String id, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh, java.util.function.Consumer<String> reply) {
        var raw = FactionTemplateLoader.builtin(id.toLowerCase(Locale.ROOT));
        var template = raw == null ? null : raw.effective(src.getPlayer() == null ? null : src.getPlayer().getUUID());
        String no = !JamatoBoss.enabled() ? "boss 已在服务器关闭（-Dplayerecho.boss=false）" : raw == null ? "找不到召唤配置 " + id
                : template.size() > FactionTemplateLoader.MAX_MEMBERS || template.size() == 0 ? "覆盖后人数须为 1–700" : null;
        var result = no == null ? submit(template, null, src, at, target, fresh, reply) : Receipt.refused(no);
        if (result.problem() != null) reply.accept(result.problem());
        return result;
    }

    private static boolean sameLeader(Instance inst, UUID owner, FactionTemplate.Squad squad) {
        return inst != null && !inst.over() && inst.army != null && inst.spec.spawnLeader()
                && java.util.Objects.equals(owner, inst.owner) && inst.spec.squad().equals(squad)
                && inst.ledger.owns(inst.leaderName);
    }

    private static boolean topUp(Instance inst, List<SummonLedger.Slot> slots, java.util.function.Consumer<String> reply) {
        if (inst.phase != Phase.FIGHT || inst.toppingUp) {
            reply.accept("该编队仍在加载");
            return false;
        }
        String error = nameProblem(inst.world.getServer(), inst.owner, inst.spec, slots);
        if (error == null) error = prepare(inst, slots);
        if (error != null) { reply.accept(error); return false; }
        if (!inst.stagedReserve.isEmpty()) {
            inst.toppingUp = true;
            SummonStaging.queue(inst, inst.army, inst.stagedReserve, member -> stage(inst, member), inst.ledger::disbanded, 2);
        }
        reply.accept(inst.spec.name() + " 补齐到满编，新增待命 " + inst.stagedReserve.size() + " 名");
        return true;
    }

    private static boolean summon(Spec s, CommandSourceStack src, Vec3 at, ServerPlayer target, boolean fresh,
                                  LeaderArmy chosenArmy, Assignment assignment, java.util.function.Consumer<String> reply) {
        var key = assignment.group().key();
        var slots = assignment.slots();
        if (!JamatoBoss.enabled()) { reply.accept("Boss 召唤已在服务器关闭"); return false; }
        boolean friendly = chosenArmy != null && (FactionDefs.personalArmy(chosenArmy.faction) || FactionDefs.subordinateArmy(chosenArmy.faction));
        UUID owner = src.getPlayer() != null ? src.getPlayer().getUUID() : null;
        Instance active = ACTIVE.get(key);
        if (active != null && !active.over()) {
            if (!fresh && sameLeader(active, owner, s.squad())) return topUp(active, slots, reply);
            reply.accept(s.name() + " 已在场：先 /playerecho summon " + s.name() + " remove");
            return false;
        }
        MinecraftServer server = src.getServer();
        String problem = Positions.check(s.squad().positions(), s.period(), owner, new java.util.HashSet<>());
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

        boolean solo = s.solo() && !friendly;
        LeaderArmy army = solo ? LeaderArmy.nul() : chosenArmy != null ? chosenArmy : LeaderArmy.of(s.army());
        int surviving = !solo && chosenArmy == null ? NullArmy.strength(army) : 0;
        boolean takeover = surviving > 0;
        String prevEra = chosenArmy == null ? army.era().id() : "";
        int squadNumber = chosenArmy == null ? 0 : freeSquad(army);
        if (squadNumber < 0) { reply.accept("没有空闲编队"); return false; }
        if (s.solo() && !friendly) {
            if (fresh) { reply.accept("独立角色没有残部"); return false; }
            if (NullArmy.regularRoom() == 0) { reply.accept("Bot 数量已达上限"); return false; }
            // 单人 Boss 也经待命区：生成进待命区，上线后按入场单子登场（deploy_1206 裁决 2，DEP1206 第 3 轮）
            String no = Staging.prepare(world, gatePos);
            if (no != null) { reply.accept(no); return false; }
        } else {
            if (chosenArmy == null && leads(army)) {
                reply.accept(army.label() + " 已有首领 Boss 在场");
                return false;
            }
            String taken = chosenArmy == null ? Tokens.carriedBy(server, army) : null;
            if (taken != null) {
                reply.accept(army.label() + " 的信物在 " + taken + " 身上，不能召唤");
                return false;
            }
            if ("jamatop".equals(s.id()) && target != null && !army.legalPlayerTarget(server, target)) {
                reply.accept("指定目标必须是存活的敌方玩家或 Bot，且处于生存或冒险模式");
                return false;
            }
            // 硬规则（作者 11-24）：所有阵营 Boss 第一次直接把全部随行 + 预备队生成上待命平台，再出兵到面前，后续不许再生成
            String no = Staging.prepare(world, at.x, at.z);
            if (no != null) { reply.accept(no); return false; }
            if (!fresh && NullArmy.regularRoom() == 0) { reply.accept("Bot 数量已达上限"); return false; }
        }
        boolean gateEntrance = s.leaderMode() == Mode.PORTAL;
        String blocked = nameProblem(server, owner, s, slots);
        if (blocked != null) { reply.accept(blocked); return false; }
        NullArmy.Birth leaderUnit = null;
        String leaderName = s.name();
        if (commander != null) {
            var address = new Placement.Address(s.id(), instance, group, commander.id(), 0);
            var b = NullArmy.resolvePosition(server, army, owner, commander, s.period(), address, s.solo() && !friendly);
            if (b == null) { reply.accept("首领名字已占用或用尽"); return false; }
            leaderName = b.name();
            leaderUnit = NullArmy.freeze(server, UUIDUtil.createOfflinePlayerUUID(leaderName), b);
            if (leaderUnit == null) { reply.accept("首领装备不可用"); return false; }
        }
        if (solo) {
            var site = stagedSite(world, gatePos);
            boolean ok = NullArmy.enlist(site.world(), site.pos(), yaw + 180, leaderUnit,
                    new NullArmy.Enlist(LeaderArmy.nul(), -1, null, true, target == null ? null : target.getUUID()));
            if (!ok) { reply.accept(s.name() + " 生成失败"); return false; }
            var inst = new Instance(s, null, world, anchor, gatePos, new UnitOrders.Pt(WorldScope.id(world), spawnPos.x, spawnPos.y, spawnPos.z, yaw + 180), yaw, "",
                    target == null ? null : target.getUUID(), summonerId, Phase.STAGE, server.getTickCount());
            inst.leaderName = leaderName;
            inst.id = leaderUnit.actor();
            inst.ledger = new SummonLedger(s.name(), src.getPlayer() == null ? null : src.getPlayer().getUUID(), 1);
            inst.ledger.accepted(inst.spec.squad().commander().id(), 0, NullArmy.lastSpawned);
            inst.key = key;
            ACTIVE.put(key, inst);
            reply.accept(s.name() + " 召唤已提交，完成后在聊天栏报告实际人数");
            return true;
        }

        UUID targetId = target == null ? null : target.getUUID();
        int now = server.getTickCount();
        Instance inst = JamatoBoss.isTemplate(s.template()) && s.recipes().contains(AutoSkills.POP_WAVE)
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
            if (!NullArmy.reserve(server, army, leaderUnit)) { reply.accept("首领名字已占用"); return false; }
            inst.stagedReserve.add(leaderUnit);
        }
        String error = prepare(inst, slots);
        if (error != null) { reply.accept(error); return false; }
        if (fresh) NullArmy.disband(server, army, true);
        if (chosenArmy == null) {
            army.resetOrders();
            if (!s.spawnLeader()) activeFree(army);
            if (!s.era().isEmpty()) army.changeEra(server, s.era());
        }
        for (int i = slots.size() + (s.spawnLeader() ? 1 : 0); i < s.squad().size(); i++) inst.ledger.missing(s.name(), "已达 Bot 上限");
        inst.driver.reserve = wanted -> reserveNames(server, inst, wanted);
        if (inst instanceof JamatoBoss.Boss jamato) jamato.reserveTotal = inst.stagedReserve.size() - 1;

        Squad sq = army.squads[inst.squad];
        UnitOrders.Pt bossSpot = gateEntrance ? outPt : new UnitOrders.Pt(WorldScope.id(world), spawnPos.x, spawnPos.y, spawnPos.z, yaw + 180);
        sq.set(new UnitOrders.State(LeaderOrderSpec.get().defStance(), new UnitOrders.Order("hold", bossSpot, null, army.id()), null));
        if (inst.subordinate()) followCommander(inst, Squad.BOSS_SQUAD);
        ACTIVE.put(key, inst);
        if (inst instanceof JamatoBoss.Boss jamato && !inst.privateArmy()) JamatoBoss.prepare(jamato);
        int cadence = Math.clamp((int) JsonReq.numberOr(s.squad().entrance().settings(), "spawnEvery", 2), 1, 20);
        inst.stageUntil = now + Math.max(600, cadence * inst.stagedReserve.size() + 400);
        SummonStaging.queue(inst, army, inst.stagedReserve, member -> stage(inst, member), inst.ledger::disbanded, cadence);
        if (takeover) {
            String action = s.spawnLeader() ? "重新登场并接管" : "军队接管";
            reply.accept(s.name() + "（" + army.label() + "）：" + action + "残余 " + surviving + " 名 Bot，将按模板补齐到满编");
        } else {
            String hint = !s.spawnLeader() ? "全军加载完后分散入场"
                    : gateEntrance ? "门将开在 " + gatePos.toShortString() : "全军加载完后本人登场并吹号出兵";
            reply.accept(s.name() + "（" + army.label() + "）：" + hint + "，完成后在聊天栏报告实际人数");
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

    private static int removeOne(String key, MinecraftServer server) {
        Instance inst = ACTIVE.remove(key);
        if (inst == null) return 0;
        WitherCannon.cancelSalvos(inst.id);
        SummonStaging.cancel(inst);
        if (inst.army == null) return removeLeader(server, inst);
        if (inst.privateArmy()) {
            inst.waves.forEach(GateWave::abort);
            GateBatches.demolish(inst.bossBatch);
            int sent = removeLeader(server, inst);
            for (String name : inst.ledger.names()) if (NullArmy.sendOff(server, name)) sent++;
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
        int n = removeLeader(server, inst) + NullArmy.disband(server, army, true);
        Tokens.released(server, army.faction, inst.id);
        if (inst instanceof JamatoBoss.Boss jamato) JamatoBoss.restore(jamato);
        if (!inst.prevEra.isEmpty()) army.changeEra(server, inst.prevEra);
        WorldState.markDirty();
        return n;
    }

    private static int removeLeader(MinecraftServer server, Instance inst) {
        return inst.spec.spawnLeader() && inst.ledger.owns(inst.leaderName) && NullArmy.sendOff(server, inst.leaderName) ? 1 : 0;
    }

    public static boolean isActive(String id) {
        return id != null && live(id).findAny().isPresent();
    }

    /** 该模板各队实例名下仍在场或待上线的 Bot 数 */
    public static int fielded(String id) {
        return live(id).mapToInt(inst -> inst.ledger.names().size()).sum();
    }

    private static java.util.stream.Stream<Instance> live(String id) {
        String root = id.toLowerCase(Locale.ROOT);
        return ACTIVE.entrySet().stream().filter(e -> (e.getKey().equals(root) || e.getKey().startsWith(root + "/")) && !e.getValue().over())
                .map(Map.Entry::getValue);
    }

    /** WCTARGET1213：在场首领（含友方、独立召唤角色）的身份 */
    public static List<UUID> leaderIds() {
        List<UUID> out = new ArrayList<>();
        for (Instance inst : ACTIVE.values()) if (!inst.over() && inst.spec.spawnLeader() && inst.id != null) out.add(inst.id);
        return out;
    }

    public record Preview(FactionTemplate template, int available, String problem) {}

    public static Preview inspect(FactionTemplate raw, LeaderArmy army, UUID owner, ServerPlayer custom) {
        var template = raw.effective(owner);
        String problem = custom == null ? null : templateProblem(custom, template, template.id(), owner);
        var receiver = army == null ? LeaderArmy.byId(template.army()) : army;
        int personal = receiver == null ? NullArmy.MAX_FIGHTERS : NullArmy.personalRoom(receiver);
        var counts = preview(template, army, owner, NullArmy.regularRoom(), personal, army == null ? template.id() : null);
        return new Preview(template, counts.total(), problem);
    }

    public static GenerationDraft.Preview devPreview(ServerPlayer player, LeaderArmy army, FactionTemplate template, int room, int personal) {
        template = template.effective(player.getUUID());
        if (devProblem(player, army, template) != null) return new GenerationDraft.Preview(0, 0);
        var owner = player.getUUID();
        return allocate(template, groups(template, owner, template.id() + "@" + owner, false), owner,
                new LinkedHashMap<>(), room, personal, true).counts();
    }

    static GenerationDraft.Preview preview(FactionTemplate template, LeaderArmy army, UUID owner,
                                             int capacity, int personal, String root) {
        var groups = groups(template, owner, root == null ? template.id() : root, root == null);
        var members = army == null ? new LinkedHashMap<String, NullArmy.SummonMember>() : NullArmy.summonMembers(army, null);
        return allocate(template, groups, owner, members, capacity, personal, false).counts();
    }

    public enum Cap { LEADER, REGULAR, PERSONAL }

    /** 逐行明细：需求 = 行人数，抵扣 = 残部或本实例已有，新增 = 本次生成，room = 本行所受上限打开时的余量 */
    public record Line(int squad, Position row, String bot, int credit, int added, Cap cap, int room) {
        public int need() { return row.count(); }
        public int gap() { return Math.max(0, need() - credit - added); }
    }

    public record Outlook(FactionTemplate template, List<Line> lines, int added) {}

    /** 目录汇总、操作预览和逐行预览共用：与 submit 同一组实例键、接收军队和 allocate，不抽样、不占名 */
    public static Outlook outlook(FactionTemplate raw, ServerPlayer player, boolean join) {
        UUID owner = player.getUUID();
        var template = raw.effective(owner);
        boolean builtin = !join && FactionTemplateLoader.builtin(template.id()) != null;
        LeaderArmy receiver = join ? LeaderArmy.byId(FactionDefs.personalArmy(owner)) : template.solo() ? LeaderArmy.nul() : LeaderArmy.byId(template.army());
        var groups = groups(template, owner, template.id() + (join ? "@" + owner : ""), builtin);
        var members = builtin && !template.solo() && receiver != null ? NullArmy.summonMembers(receiver, null)
                : new LinkedHashMap<String, NullArmy.SummonMember>();
        int regular = NullArmy.regularRoom(), personal = receiver == null ? NullArmy.MAX_FIGHTERS : NullArmy.personalRoom(receiver);
        var plan = allocate(template, groups, owner, members, regular, personal, join);
        var lines = new ArrayList<Line>();
        for (var group : groups) {
            var slots = plan.assignments().stream().filter(a -> a.group() == group).findFirst().map(Assignment::slots).orElse(null);
            var squad = group.squad();
            var era = FactionDefs.era(template.army(), squad.era());
            var leader = squad.commander();
            if (leader != null) lines.add(new Line(group.number(), leader, Positions.ref(leader, era), group.active() == null ? 0 : 1,
                    group.active() == null && slots != null ? 1 : 0, Cap.LEADER, regular));
            for (boolean reserve : List.of(false, true))
                for (var row : squad.positions()) {
                    if (row.leads() || row.value().reserve() != reserve || row.count() == 0) continue;
                    var mine = slots == null ? List.<SummonLedger.Slot>of() : slots.stream().filter(s -> s.row().id().equals(row.id())).toList();
                    int reused = (int) mine.stream().filter(s -> s.remnant() != null).count();
                    int held = group.active() == null ? 0 : group.active().ledger.held(row.id());
                    boolean aux = row.aux() != null;
                    lines.add(new Line(group.number(), row, Positions.ref(row, era), reused + held, mine.size() - reused,
                            aux ? Cap.PERSONAL : Cap.REGULAR, aux ? personal : regular));
                }
        }
        return new Outlook(template, List.copyOf(lines), plan.counts().total());
    }

    private record Assignment(Group group, List<SummonLedger.Slot> slots) {}
    private record Plan(List<Assignment> assignments, GenerationDraft.Preview counts) {}

    private static Plan allocate(FactionTemplate template, List<Group> groups, UUID owner,
                                 Map<String, NullArmy.SummonMember> members, int capacity, int personal, boolean dev) {
        var result = new ArrayList<Assignment>();
        int leaders = Math.min(capacity, (int) groups.stream().filter(Group::needsLeader).count());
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
                available = army == null ? NullArmy.MAX_FIGHTERS : NullArmy.personalRoom(army);
            }
            var era = FactionDefs.era(template.army(), squad.era());
            int room = capacity - regular - named;
            var slots = inst == null
                    ? SummonLedger.allocate(squad.positions(), era, owner, members, room, available)
                    : inst.ledger.vacancies(squad.positions(), era, owner, room, available);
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
            result.add(new Assignment(group, slots));
        }
        return new Plan(result, new GenerationDraft.Preview(regular, named, personal - shared));
    }

    public static int hostileSummons() {
        return (int) ACTIVE.values().stream().filter(inst -> !inst.friendly()).map(inst -> inst.spec.id()).distinct().count();
    }

    public static int removeAll(MinecraftServer server) {
        int n = 0;
        for (Instance inst : List.copyOf(ACTIVE.values())) if (!inst.friendly()) n += remove(inst.key, server);
        return n;
    }

    public static void forget() {
        ACTIVE.clear();
        SummonStaging.clear();
    }

    public static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        SummonStaging.tick(now);
        UnderscoreCannon.tick(server);
        if (ACTIVE.isEmpty()) return;
        for (Instance inst : List.copyOf(ACTIVE.values())) {
            if (inst.over()) {
                if (inst.releaseUntil > 0) {
                    if (drainStaged(server, inst.army, inst.world, inst.anchor, inst.id, inst.releaseUntil,
                            inst.ledger.names(), inst.spec.army(), inst.friendly())) {
                        inst.releaseUntil = 0;
                        inst.ledger.report(server, inst.stagedReserve, Map.of(), true);
                    } else continue;
                }
                // 势力全员阵亡（或独立角色阵亡）即彻底清理为不在场
                if (inst.army == null || inst.privateArmy() || NullArmy.strength(inst.army) == 0) {
                    if (inst.army != null && !inst.privateArmy() && (inst.army.leader == null || inst.army.leader.equals(inst.id)))
                        Tokens.released(server, inst.army.faction, inst.id);
                    ACTIVE.remove(inst.key);
                }
                continue;
            }
            ServerPlayer self = inst.spec.spawnLeader() ? server.getPlayerList().getPlayer(inst.id) : null;
            if (inst.army != null) {
                tickFaction(server, inst, self, now);
            } else {
                if (self != null) inst.seenOnline = true;
                if (self == null) {
                    if (inst.seenOnline || now - inst.phaseAt > 100) {
                        finish(server, inst, inst.seenOnline);
                        ACTIVE.remove(inst.key);
                    }
                    continue;
                }
                if (!self.isAlive()) {
                    finish(server, inst, true);
                    ACTIVE.remove(inst.key);
                    continue;
                }
                if (inst.phase == Phase.STAGE) {
                    var unit = NullArmy.unitOf(self);
                    if (unit != null && arriveLeader(inst, self, unit)) {
                        inst.phase = Phase.FIGHT;
                        inst.phaseAt = now;
                        AutoSkills.quietCannon(inst.driver, now);
                    } else if (now - inst.phaseAt > 600) {
                        ModLog.LOG.warn("[boss] {} 没能从待命区登场，收尾放弃", inst.spec.name());
                        finish(server, inst, false);
                        ACTIVE.remove(inst.key);
                    }
                    continue;
                }
                if (NullArmy.unitOf(self) != null) inst.ledger.report(server, inst.stagedReserve, Map.of(), true);
                invokeLeaderSkills(server, inst, self);
            }
        }
    }

    /** 统一收尾（Boss 或伪领袖阵亡 / 登场放弃）：关残留门、清锁定组、释放信物占用、全服播报 */
    private static void finish(MinecraftServer server, Instance inst, boolean announce) {
        if (inst.over()) return;
        inst.phase = Phase.OVER;
        SummonStaging.cancel(inst);
        inst.driver.group.clear();
        inst.driver.target = null;
        inst.driver.track(null);
        GateBatches.demolish(inst.bossBatch);
        GateBatches.demolish(inst.tntBatch);
        inst.tntBatch = null;
        if (inst.boxPos != null) {
            // 若阵亡时地上还放着补给潜影盒，清理掉状态引用（保留方块在地上可被玩家拾取/破坏，不凭空吞掉）
            inst.boxWorld = null;
            inst.boxPos = null;
            inst.boxBe = null;
            inst.boxTemplate = null;
            inst.boxStage = 0;
        }
        if (inst.army != null && !inst.privateArmy()) {
            // 结束了的波次留下的门已不在 GateWave 里：按军队把留着的门一并拆掉（12-10 审阅 #4）
            for (GateBatches.Batch g : GateBatches.autos(inst.army)) if (g.kept()) GateBatches.demolish(g);
            GateWave.drop(inst.army);
            if (!announce) removeLeader(server, inst);
            inst.releaseUntil = server.getTickCount() + 600;
            activeFree(inst.army);
            if (inst.army.leader == null || inst.army.leader.equals(inst.id))
                Tokens.released(server, inst.army.faction, inst.id);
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
            followCommander(inst, inst.squad);
        }
    }

    static boolean drainStaged(MinecraftServer server, LeaderArmy army, ServerLevel world, BlockPos anchor,
                               UUID leader, int deadline, java.util.Collection<String> names, String faction, boolean friendly) {
        if (server.getTickCount() >= deadline) return true;
        if (!friendly && !FactionDefs.customArmy(army.faction) && army.leader != null && !army.leader.equals(leader)) return true;
        if (names.stream().anyMatch(NullArmy::stagedPending)) return false;
        var held = new ArrayList<ServerPlayer>();
        for (String name : names) {
            var unit = NullArmy.units().get(name);
            if (unit == null || !unit.command.held() || leader.equals(unit.id)) continue;
            var bot = server.getPlayerList().getPlayer(unit.id);
            if (bot != null && bot.isAlive() && !io.github.noncontextual.playerecho.kits.EquipmentEscrow.held(bot)) held.add(bot);
        }
        if (held.isEmpty()) return true;
        return deployPicked(world, anchor, held, null, faction, FactionDefs.EntrySheet.of(FactionDefs.EntryPath.HORN)) == held.size();
    }

    static void activeFree(LeaderArmy army) {
        for (Squad squad : army.squads) {
            if (squad.no == Squad.BOSS_SQUAD) continue;
            squad.set(new UnitOrders.State("active", new UnitOrders.Order("free", null, null, army.id()), null));
        }
    }

    /** 统一目标组同步（真 Boss 与伪领袖 Wemmbu/FlameFrags 共用 AutoSkills.Driver） */
    private static ServerPlayer syncDriver(MinecraftServer server, Instance inst, ServerPlayer self) {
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

    private static void itemFrame(Instance inst, ServerPlayer self, java.util.function.Consumer<BotInput.ItemFrame> action) {
        BotInput.proposeItemFrame(self, inst.spec.id(), frame -> {
            if (ACTIVE.get(inst.key) == inst && !inst.over()) action.accept(frame);
        });
    }

    private static void tickFaction(MinecraftServer server, Instance inst, ServerPlayer self, int now) {
        if (self != null) inst.seenOnline = true;
        inst.ledger.observe();
        if (inst.toppingUp && self != null && self.isAlive() && inst.stagedReserve.isEmpty()
                && inst.ledger.names().stream().noneMatch(NullArmy::stagedPending)) {
            inst.toppingUp = false;
            dispatchRows(server, inst, self, self.blockPosition(), inst.spec.allocation(false));
        }
        if (inst.spec.spawnLeader() && inst.seenOnline && (self == null || !self.isAlive())) {
            finish(server, inst, true);
            return;
        }
        BotUnit u = self == null ? null : NullArmy.unitOf(self);
        if (u != null && (!inst.privateArmy() || inst.subordinate()) && !inst.tokenIssued) {
            ItemStack tok = Tokens.issue(server, inst.army);
            if (!tok.isEmpty()) {
                boolean room = self.getInventory().add(tok);
                if (!room && inst.subordinate()) {
                    Tokens.heldWithoutItem(server, self, inst.army);
                    ModLog.LOG.info("[summon] {} 背包没有空格，从属军 {} 的信物只记归属", inst.leaderName, inst.army.faction);
                } else if (!room) self.getInventory().setItem(35, tok);
                inst.tokenIssued = true;
            }
        }
        if (u != null && inst.tokenIssued) refill(self);
        if (inst instanceof JamatoBoss.Boss jamato && !inst.privateArmy()) JamatoBoss.refresh(server, jamato, self, now);

        if (inst.phase != Phase.FIGHT) {
            switch (inst.phase) {
                case STAGE -> {
                    if ((!inst.spec.spawnLeader() || u != null) && inst.stagedReserve.isEmpty()
                            && inst.ledger.names().stream().noneMatch(NullArmy::stagedPending) || now > inst.stageUntil) {
                        SummonStaging.cancel(inst);
                        if (!inst.spec.spawnLeader()) {
                            enterMembers(server, inst, null, now);
                        } else if (inst.spec.leaderMode() == Mode.PORTAL) {
                            try { bossGate(server, inst, StrikeSettings.Placement.SURFACE); }
                            catch (IllegalArgumentException full) { ModLog.LOG.warn("[boss] {} 出场门开不了：{}", inst.spec.name(), full.getMessage()); }
                            inst.phase = Phase.BOSS_GATE;
                            inst.phaseAt = now;
                        } else if (self != null && u != null) {
                            if (arriveLeader(inst, self, u)) leaderArrived(inst, now);
                        } else if (now - inst.phaseAt > 600) {
                            ModLog.LOG.warn("[boss] {} 非门登场超时且本人未上线，收尾放弃", inst.spec.name());
                            finish(server, inst, false);
                        }
                    }
                    return;
                }
                case BOSS_GATE -> {
                    if (u != null && !u.command.held()) {
                        leaderArrived(inst, now);
                    } else if ((u == null || u.command.held()) && !inst.retried
                            && (inst.bossBatch == null || (inst.bossBatch.job.finished && inst.bossBatch.job.gateCount() == 0))) {
                        inst.retried = true;
                        try { bossGate(server, inst, StrikeSettings.Placement.AIR); }
                        catch (IllegalArgumentException full) { ModLog.LOG.warn("[boss] {} 浮空出场门开不了：{}", inst.spec.name(), full.getMessage()); }
                    } else if (now - inst.phaseAt > 1200) {
                        ModLog.LOG.warn("[boss] {} 一分钟没从门里出来，登场放弃", inst.spec.name());
                        finish(server, inst, false);
                    }
                    return;
                }
                case TROOPS -> {
                    // 领袖出场后统一等 3 秒（60 tick）再开始出兵
                    if (!inst.troopsOpened) {
                        if (!(inst instanceof JamatoBoss.Boss) && now - inst.phaseAt < 60) return;
                        if (self != null && (inst.ledger.names().stream().noneMatch(NullArmy::stagedPending) || now - inst.phaseAt > 600)) {
                            if (inst.spec.memberMode() == Mode.PORTAL) {
                                enterMembers(server, inst, self, now);
                            } else if (now - inst.phaseAt >= 160) {
                                enterMembers(server, inst, self, now);
                            } else {
                                itemFrame(inst, self, frame -> {
                                    FactionDefs.HornDef horn = FactionDefs.horn(inst.spec.army());
                                    int slot = hornSlot(self);
                                    if ((inst.spec.leaderMode() == Mode.HORN || inst.spec.memberMode() == Mode.AIRDROP)
                                            && slot >= 0 && !self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))
                                            && !blowHeldHorn(self, horn, slot, frame)) return;
                                    enterMembers(server, inst, self, now);
                                });
                            }
                        }
                        return;
                    }
                    if (inst.bossBatch != null && GateBatches.of(inst.bossBatch.job) != null && !inst.bossBatch.job.closing
                            && (inst.waves.stream().allMatch(w -> w.closing() || !GateWave.live().contains(w)))) {
                        GateBatches.close(inst.bossBatch);
                    }
                    if (inst.waves.stream().noneMatch(GateWave.live()::contains) || now - inst.phaseAt > 2400) {
                        if (inst.bossBatch != null && GateBatches.of(inst.bossBatch.job) != null && !inst.bossBatch.job.closing)
                            GateBatches.close(inst.bossBatch);
                        troopsFighting(server, inst, now);
                    }
                    return;
                }
                default -> { return; }
            }
        }

        if (!inst.spec.spawnLeader()) {
            if (inst.friendly() || FactionDefs.customArmy(inst.army.faction) && fieldMember(server, inst) == null) ACTIVE.remove(inst.key);
            else if (now % 20 == 0) tickLeaderlessCombat(server, inst, now);
            return;
        }
        invokeLeaderSkills(server, inst, self);
    }

    private static void invokeLeaderSkills(MinecraftServer server, Instance inst, ServerPlayer self) {
        var unit = self == null ? null : NullArmy.unitOf(self);
        if (unit == null || !self.isAlive()) return;
        if (!unit.hasLeaderSkills()) {
            unit.leaderSkills(player -> {
                int tick = server.getTickCount();
                if (inst.phase != Phase.FIGHT || ACTIVE.get(inst.key) != inst) return;
                if (inst instanceof JamatoBoss.Boss jamato) JamatoBoss.skills(server, jamato, player, tick);
                else if (!inst.spec.ability().isEmpty()) tickSolo(server, inst, player, tick);
                else templateSkills(server, inst, player, tick);
            });
        }
        unit.tickLeaderSkills(self);
    }

    private static boolean arriveLeader(Instance inst, ServerPlayer self, BotUnit unit) {
        Vec3 spot = groundAt(inst.world, inst.out.x(), inst.out.y(), inst.out.z());
        return arrive(inst.world, self, unit, spot, inst.out.yaw(), inst.spec.army(), inst.spec.leaderSheet());
    }

    /** 从待命区按入场单子到落点：号角单子走隐身 / 空降（参数读本阵营号角），其余直接登场（DEP1206 第 3 轮） */
    private static boolean arrive(ServerLevel world, ServerPlayer bot, BotUnit unit, Vec3 ground, float yaw, String faction, FactionDefs.EntrySheet sheet) {
        if (sheet.path() != FactionDefs.EntryPath.HORN) return placeInstant(world, bot, unit, ground, yaw, sheet.invisibility(faction));
        var horn = FactionDefs.horn(faction);
        return StealthDeployment.arriveAtGround(bot, unit, world, ground, yaw, horn.airdrop() ? horn.dropHeight() : 0,
                horn.slowFallTicks(), sheet.invisibility(faction));
    }

    private static boolean placeInstant(ServerLevel world, ServerPlayer self, BotUnit unit, Vec3 spot, float yaw, int invisibilityTicks) {
        if (!EntryActions.relocate(self, world, spot, yaw)) return false;
        EntryActions.conceal(self, unit, invisibilityTicks);
        EntryActions.leaveStaging(self, unit);
        Staging.clearProtection(self);
        return true;
    }

    private static void leaderArrived(Instance inst, int now) {
        if (inst instanceof JamatoBoss.Boss jamato) jamato.outAt = now;
        if (inst.privateArmy() && !inst.friendly() && inst.army.leader == null) {
            inst.army.leader = inst.id;
            WorldState.markDirty();
        }
        inst.phase = Phase.TROOPS;
        inst.phaseAt = now;
    }

    private static void enterMembers(MinecraftServer server, Instance inst, ServerPlayer leader, int now) {
        inst.troopsOpened = true;
        var rows = inst.ledger.entrance(inst.spec.allocation(false));
        dispatchRows(server, inst, leader, leader == null ? inst.gate : inst.anchor, rows);
        if (inst.waves.isEmpty()) troopsFighting(server, inst, now);
        else {
            inst.phase = Phase.TROOPS;
            inst.phaseAt = now;
        }
    }

    private static List<JamatoBoss.Recipe> abilityRows(Instance inst) {
        var out = new ArrayList<JamatoBoss.Recipe>();
        if (inst.spec.spawnLeader() || inst.friendly())
            for (var skill : inst.spec.squad().skills()) if (AutoSkills.isAbility(skill.id())) out.add(JamatoBoss.recipe(skill));
        return out;
    }

    /** 模板首领技能的唯一入口：Boss 召唤与玩家自动化都从这里进 */
    private static void templateSkills(MinecraftServer server, Instance inst, ServerPlayer self, int now) {
        tickLeaderSkills(server, inst, self, now);
    }

    private static void tickLeaderSkills(MinecraftServer server, Instance inst, ServerPlayer self, int now) {
        // TNT 矿车浮空地狱门全部开齐后，立即触发原版 TntBombard 从全阵列门内喷射矿车
        if (inst.tntBatch != null) {
            if (GateBatches.of(inst.tntBatch.job) == null || inst.tntBatch.job.finished) {
                inst.tntBatch = null;
            } else if (inst.tntBatch.job.all && inst.tntBatch.job.gateCount() > 0 && !inst.tntBatch.job.closing) {
                var res = TntDeployment.fire(self, inst.tntBatch.job, inst.world.random.nextLong());
                if (res.ok()) ModLog.LOG.info("[boss] {} TNT 矿车下界门轰炸启动：{}", inst.spec.name(), res);
                inst.tntBatch = null;
            }
        }
        // faction_templates §统一自动化 1：开门 / 凋零炮 / 反锤门等能力行走 AutoSkills 同一个判定 + 分派（JamatoP 同款），只换成本模板的技能行
        List<JamatoBoss.Recipe> rows = abilityRows(inst);
        if (!rows.isEmpty()) {
            inst.driver.presetId = inst.spec.id();
            inst.driver.heavyBusy = () -> tntBusy(inst, self);
            if (inst.driver.reserve == null && inst.privateArmy() && NullArmy.unitOf(self) != null)
                inst.driver.reserve = counts -> reserveNames(server, inst, counts);
            AutoSkills.step(server, inst.driver, self, JamatoBoss.data().withRecipes(rows));
        }
        if (inst.nextRecipe >= 0) {
            int start = inst.nextRecipe;
            inst.nextRecipe = -1;
            ServerPlayer enemy = inst.driver.current == null ? null : server.getPlayerList().getPlayer(inst.driver.current);
            if (enemy != null && WorldScope.same(self, enemy) && AutoSkills.legalTarget(server, inst.driver, self, enemy))
                tryRecipes(server, inst, self, enemy, now, start);
            return;
        }
        if (now % 20 != 0) return;
        ServerPlayer enemy = syncDriver(server, inst, self);
        if (!inst.friendly() && inst.army != null && inst.spec.squad().after() == FactionTemplate.After.ATTACK) // SOLONPE1213
            desire(server, inst, self, enemy, now);
        if (enemy != null && now >= inst.driver.restUntil) tryRecipes(server, inst, self, enemy, now, 0);
    }

    private static void troopsFighting(MinecraftServer server, Instance inst, int now) {
        var expected = inst.spec.allocation(false);
        if (inst.spec.spawnLeader()) expected.put(inst.spec.squad().commander().id(), 1);
        inst.ledger.report(server, inst.stagedReserve, expected, false);
        if (inst.privateArmy()) {
            for (String member : inst.ledger.names()) {
                var unit = NullArmy.units().get(member);
                if (unit != null && !unit.command.held() && !(inst.subordinate() && unit.id.equals(inst.id))) inst.army.move(member, inst.squad);
            }
            Squad squad = inst.army.squads[inst.squad];
            boolean follow = inst.friendly() || inst.spec.squad().after() == FactionTemplate.After.FOLLOW;
            squad.set(new UnitOrders.State(follow ? LeaderOrderSpec.get().defStance() : "active",
                    new UnitOrders.Order(follow ? "follow" : "free", null, null, inst.army.id()), null));
        }
        inst.phase = Phase.FIGHT;
        inst.phaseAt = now;
        inst.driver.restUntil = now + 60;
        inst.driver.quietUntil = now + 80;
        AutoSkills.quietCannon(inst.driver, now);
        if (inst instanceof JamatoBoss.Boss jamato) {
            jamato.troopsAt = now;
            jamato.troopGates = inst.waves.stream().mapToInt(w -> w.gates).sum();
            inst.driver.restUntil = 0;
        }
    }

    private static void tickLeaderlessCombat(MinecraftServer server, Instance inst, int now) {
        ServerPlayer field = fieldMember(server, inst);
        if (field == null) finish(server, inst, false);
        else desire(server, inst, field, syncDriver(server, inst, field), now);
    }

    private static ServerPlayer fieldMember(MinecraftServer server, Instance inst) {
        for (String name : inst.army.members.keySet()) {
            BotUnit unit = NullArmy.units().get(name);
            if (unit == null || unit.command.held()) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(unit.id);
            if (player != null && player.isAlive()) return player;
        }
        return null;
    }

    private static void tryRecipes(MinecraftServer server, Instance inst, ServerPlayer self, ServerPlayer enemy, int now, int start) {
        List<String> recipes = inst.spec.recipes();
        for (int i = start; i < recipes.size(); i++) {
            String recipe = recipes.get(i);
            if (AutoSkills.isAbility(recipe) || now < inst.readyAt.getOrDefault(recipe, 0) || inst.army != null && !inst.army.skillReady(recipe, now)) continue;
            int cd = fireRecipe(server, inst, self, enemy, recipe, now);
            if (cd == HAND_RECIPE && NullArmy.unitOf(self) == null) {
                int done = humanHandRecipe(server, inst, self, enemy, recipe, now);
                if (done > 0) { recordRecipe(inst, recipe, done, now); return; }
                continue;
            }
            if (cd == HAND_RECIPE) {
                int next = i + 1;
                inst.nextRecipe = next;
                itemFrame(inst, self, frame -> {
                    if (!enemy.isAlive() || !WorldScope.same(self, enemy) || !AutoSkills.legalTarget(server, inst.driver, self, enemy)) return;
                    if (inst.army != null && !inst.army.skillReady(recipe, server.getTickCount())) return;
                    int done = fireHandRecipe(server, inst, self, enemy, recipe, server.getTickCount(), frame);
                    if (done > 0) recordRecipe(inst, recipe, done, server.getTickCount());
                });
                return;
            }
            if (cd > 0) {
                recordRecipe(inst, recipe, cd, now);
                return;
            }
        }
    }

    private static void recordRecipe(Instance inst, String recipe, int cooldown, int now) {
        double scale = JamatoBoss.data().cooldownFactor(inst.driver.enemies);
        inst.nextRecipe = -1;
        int ready = now + Math.max(60, (int) Math.round(cooldown * scale));
        inst.readyAt.put(recipe, ready);
        if (inst.army != null) inst.army.skillUsed(recipe, ready);
        inst.driver.restUntil = now + 60;
        inst.abilityStep++;
    }

    /** 与 JamatoBoss.desire 同规格：有敌则追打，全敌清空时优雅撤掉攻击令、就地驻扎 */
    private static void desire(MinecraftServer server, Instance inst, ServerPlayer self, ServerPlayer enemy, int now) {
        Squad sq = inst.army.squads[inst.squad];
        UnitOrders.Temp temp = sq.state.temp();
        if (enemy != null && enemy.isAlive() && WorldScope.same(enemy, self)) {
            if (temp == null || !temp.target().equals(enemy.getUUID())) inst.army.attack(List.of(sq), enemy, now, false);
            inst.attacking = true;
            return;
        }
        if (!inst.attacking) return;
        inst.attacking = false;
        if (temp != null) inst.army.revert(server, sq);
        sq.set(new UnitOrders.State(sq.state.stance(), new UnitOrders.Order("hold", UnitOrders.Pt.at(self, self.getYRot()), null, inst.army.id()), null));
    }

    private static final int HAND_RECIPE = -1;
    /** faction_templates §统一自动化：重炮错开 */
    private static final int HEAVY_GAP = 200;

    private static int fireRecipe(MinecraftServer server, Instance inst, ServerPlayer self, ServerPlayer enemy, String recipe, int now) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        boolean enemyElevated = enemy.isFallFlying() || (enemy.getY() - self.getY() >= 5);
        return switch (recipe) {
            case "tntMinecart" -> {
                if (now < inst.driver.quietUntil || d < 8 || d > 64
                        || now - inst.driver.lastHeavy < HEAVY_GAP) yield 0;
                if (inst.army.era().has(FactionDefs.Feature.NETHER_GATE) && inst.army.era().has(FactionDefs.Feature.TNT_MINECART)) {
                    if (tntGateBusy(inst, self)) yield 0;
                    BossGatePresets.Preset preset = BossGatePresets.of(inst.spec.id(), BossGatePresets.Kind.BOMBARD_RING);
                    StrikeSettings s = preset.toSettings();
                    if (enemyElevated) s.hoverHeight = StrikeSettings.HoverHeight.VERY_HIGH;
                    try {
                        inst.tntBatch = GateBatches.openAuto(server, null, inst.army, enemy.level(), enemy.blockPosition(), s,
                                GateBatches.AutoOrder.deploy(() -> {}, java.util.Set.of()).lingering(220).waiting(220), inst.face);
                        yield inst.spec.abilityCooldown();
                    } catch (IllegalArgumentException full) {
                        ModLog.LOG.warn("[boss] {} TNT 矿车浮空门开不了：{}", inst.spec.name(), full.getMessage());
                        yield 0;
                    }
                }
                inst.dropCarts = dropMinecartBarrage(enemy.level(), enemy.blockPosition(), 6);
                yield inst.dropCarts.isEmpty() ? 0 : inst.spec.abilityCooldown();
            }
            case "mobOrbital", "hornReinforce", "hornRaid", "cinderReinforce", "cinderRaid" -> HAND_RECIPE;
            default -> 0;
        };
    }

    private static boolean tntBusy(Instance inst, ServerPlayer self) {
        if (tntGateBusy(inst, self)) return true;
        var last = TntBombard.last(self.getUUID());
        return last != null && last.live() > 0 || inst.dropCarts.stream().anyMatch(cart -> !cart.isRemoved());
    }

    private static boolean tntGateBusy(Instance inst, ServerPlayer self) {
        return inst.tntBatch != null || TntBombard.running(self) || TntBombard.cooldownLeft(self) > 0;
    }

    private static int fireHandRecipe(MinecraftServer server, Instance inst, ServerPlayer self,
                                      ServerPlayer enemy, String recipe, int now, BotInput.ItemFrame frame) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        return switch (recipe) {
            case "mobOrbital" -> {
                if (now < inst.driver.quietUntil || d < 10 || d > 96) yield 0;
                if (enemy.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) yield 0;
                int rodSlot = findMobOrbitalRod(self);
                if (rodSlot < 0) yield 0;
                MobOrbitalConfig cfg = new MobOrbitalConfig();
                cfg.adjust("minecraft:warden", 4);
                BlockPos base = enemy.blockPosition().above();
                Vec3 spawnOrigin = new Vec3(base.getX() + 0.5,
                        Math.min(base.getY() + SkyDrop.HEIGHT, enemy.level().getMaxY() - 2),
                        base.getZ() + 0.5);
                String teamName = self.getTeam() == null ? null : self.getTeam().getName();
                if (!frame.swing(rodSlot, BotInput.ItemGesture.CONSUME, () -> MobOrbital.drop(enemy.level(), spawnOrigin, cfg, teamName) > 0)) yield 0;
                self.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 1, 1);
                ModLog.LOG.info("[boss] {} Mob Orbital -> {}", inst.spec.name(), enemy.getName().getString());
                yield 600;
            }
            case "hornReinforce", "cinderReinforce", "hornRaid", "cinderRaid" -> {
                boolean raid = recipe.endsWith("Raid");
                if (raid ? d < 18 || d > 64 : nearbyAllies(server, inst, self, 20) >= 10) yield 0;
                var reserve = reserveNames(server, inst, inst.spec.allocation(true)).stream().limit(6)
                        .map(name -> server.getPlayerList().getPlayerByName(name)).filter(java.util.Objects::nonNull).toList();
                if (reserve.isEmpty()) yield 0;
                FactionDefs.HornDef horn = FactionDefs.horn(inst.spec.army());
                int slot = hornSlot(self);
                if (slot < 0 || self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))) yield 0;
                if (!blowHeldHorn(self, horn, slot, frame)) {
                    // Busy hands can persist across the 20-tick recipe cadence. Retry this operation while the target is still valid.
                    if (now % 20 != 19) inst.nextRecipe = inst.spec.recipes().indexOf(recipe);
                    yield 0;
                }
                var centre = raid ? enemy.position() : self.position();
                var ground = groundAt(inst.world, centre.x, centre.y, centre.z);
                var groups = new LinkedHashMap<FactionDefs.EntrySheet, List<ServerPlayer>>();
                for (var bot : reserve) {
                    String name = bot.getScoreboardName().toLowerCase(Locale.ROOT);
                    var seat = NullArmy.placement(name);
                    String row = inst.ledger != null ? inst.ledger.row(name)
                            : seat == null || seat.address() == null ? null : seat.address().row();
                    var squad = inst.spec.squad();
                    var arrival = row == null ? squad.entrance() : squad.entrances().getOrDefault(row, squad.entrance());
                    groups.computeIfAbsent(arrival.sheet(inst.spec.leaderMode()), ignored -> new ArrayList<>()).add(bot);
                }
                int sent = 0;
                for (var group : groups.entrySet())
                    sent += deployPicked(inst.world, BlockPos.containing(ground), group.getValue(), self, inst.spec.army(), group.getKey());
                yield sent > 0
                        ? (raid ? 900 : 700) : 0;
            }
            default -> 0;
        };
    }

    /** faction_templates §统一自动化 2 / 4：真人首领的物品技能走手动入口，背包里有这件物品就放，不动手上 */
    private static int humanHandRecipe(MinecraftServer server, Instance inst, ServerPlayer self, ServerPlayer enemy, String recipe, int now) {
        double d = Math.sqrt(enemy.distanceToSqr(self));
        return switch (recipe) {
            case "hornReinforce", "cinderReinforce", "hornRaid", "cinderRaid" -> {
                boolean raid = recipe.endsWith("Raid");
                if (raid ? d < 18 || d > 64 : nearbyAllies(server, inst, self, 20) >= 10) yield 0;
                yield io.github.noncontextual.playerecho.army.HornControl.blowFromInventory(self, inst.army) ? (raid ? 900 : 700) : 0;
            }
            default -> 0;
        };
    }

    private static String nameProblem(MinecraftServer server, UUID owner, Spec spec, List<SummonLedger.Slot> slots) {
        for (var slot : slots) {
            if (slot.remnant() != null) continue;
            var bot = Players.bot(owner, Positions.ref(slot.row(), spec.period()));
            if (bot.nick() != null && NullArmy.nameTaken(server, bot.nick())) return bot.nick() + " 已在场或待上线";
        }
        return null;
    }

    private static String prepare(Instance inst, List<SummonLedger.Slot> slots) {
        var server = inst.world.getServer();
        boolean ready = false;
        try {
            for (var slot : slots) {
                if (slot.remnant() != null) {
                    inst.ledger.inherit(slot);
                    continue;
                }
                var row = slot.row();
                var address = new Placement.Address(inst.spec.id(), inst.instance, inst.ledger.group(), row.id(), slot.index());
                var b = NullArmy.resolvePosition(server, inst.army, inst.owner, row, inst.spec.period(), address, false);
                if (b == null) return row.id() + " 名字已占用或用尽";
                var birth = NullArmy.freeze(server, NullArmy.actor(inst.army, b), b);
                if (birth == null || !NullArmy.reserve(server, inst.army, birth)) return row.id() + " 装备或名字不可用";
                inst.stagedReserve.add(birth);
            }
            inst.ledger.observe();
            ready = true;
            return null;
        } finally {
            if (!ready) {
                inst.stagedReserve.forEach(NullArmy::release);
                inst.stagedReserve.clear();
            }
        }
    }

    /** 从属军这一队跟随总指挥（generation_1206 G2.4）：首领在 BOSS_SQUAD 跟总指挥，首领倒下后成员也跟总指挥 */
    private static void followCommander(Instance inst, int squad) {
        String name = Tokens.holderName(FactionDefs.personalArmy(inst.owner));
        inst.army.squads[squad].set(new UnitOrders.State(LeaderOrderSpec.get().defStance(),
                new UnitOrders.Order("follow", null, null, inst.army.id(), 0, inst.owner, name), null));
        WorldState.markDirty();
    }

    private static int freeSquad(LeaderArmy army) {
        for (int slot = 1; slot <= Squad.NUMBERED; slot++) {
            int candidate = slot;
            if (army.freeSquad(slot) && ACTIVE.values().stream().noneMatch(inst -> inst.army == army && inst.squad == candidate))
                return slot;
        }
        return -1;
    }

    private static void stage(Instance inst, NullArmy.Birth birth) {
        String row = birth.placement().address().row();
        try {
            var site = stagedSite(inst.world, inst.gate);
            int squad = birth.placement().leader() ? inst.subordinate() ? Squad.BOSS_SQUAD : inst.squad : -1;
            String name = NullArmy.stageBirth(site.world(), site.pos(), inst.army, inst.owner, birth, squad);
            if (name == null) inst.ledger.missing(row, "生成被拒绝");
            else inst.ledger.accepted(row, birth.placement().address().index(), name);
        } catch (RuntimeException failure) {
            inst.ledger.missing(row, "生成失败");
            ModLog.LOG.warn("[summon] {} 待命生成失败", row, failure);
        } finally {
            NullArmy.release(birth);
        }
    }

    private record StageSite(ServerLevel world, Vec3 pos) {}

    private static StageSite stagedSite(ServerLevel world, BlockPos near) {
        return new StageSite(Staging.world(world), Staging.nextCell(world, near));
    }

    public static List<JamatoBoss.Summonable> presetKinds() {
        return JamatoBoss.kinds().stream().sorted(Comparator.comparing(kind -> {
            Spec config = "jamatop".equals(kind.id()) ? null : spec(kind.id());
            return config != null && config.solo();
        })).toList();
    }

    public static String summonCustom(ServerPlayer player, String id) {
        return summonCustom(player, id, null).problem();
    }

    /** 自建敌军：按本人 UUID 重取原模板再验，敌对关系在提交时才写 */
    public static Receipt summonCustom(ServerPlayer player, String id, java.util.function.Consumer<String> reply) {
        if (!Perm.op(player)) return Receipt.refused(Perm.OPS_ONLY);
        var template = CustomFactions.list(player.getUUID()).stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
        if (template == null) return Receipt.refused("阵营已删除");
        template = template.effective(player.getUUID());
        String problem = templateProblem(player, template, template.id(), player.getUUID());
        if (problem != null) return Receipt.refused(problem);
        UUID requester = player.getUUID();
        var army = LeaderArmy.of(template.army());
        Hostility.set(army, Hostility.Kind.PLAYER, requester.toString(), Hostility.Level.ENEMY, player.getScoreboardName());
        army.declareHostile(FactionDefs.personalArmy(requester));
        for (LeaderArmy other : LeaderArmy.all()) if (other.ledBy(requester)) army.declareHostile(other.faction);
        return submit(template, army, player.createCommandSourceStack(), player.position(), null, false, reply);
    }

    public static String customProblem(ServerPlayer player, FactionTemplate template) {
        return templateProblem(player, template.effective(player.getUUID()), template.id(), player.getUUID());
    }

    private static String templateProblem(ServerPlayer player, FactionTemplate template, String key, UUID owner) {
        if (!JamatoBoss.enabled()) return "Boss 召唤已在服务器关闭";

        if (template.size() > FactionTemplateLoader.MAX_MEMBERS) return "覆盖后人数超过 700";
        if (template.size() == 0) return "阵营中还没有 Bot";
        if (NullArmy.regularRoom() == 0) return "Bot 数量已达上限";
        var names = new java.util.HashSet<String>();
        for (int i = 0; i < template.squads().size(); i++) {
            var squad = template.squads().get(i);
            var current = ACTIVE.get(key + "/" + (i + 1));
            boolean same = sameLeader(current, owner, squad);
            if (current != null && !current.over() && !same) return "该模板的 Bot 已在场";
            var added = new java.util.HashSet<String>();
            var problem = Positions.check(squad.positions(), FactionDefs.era(template.army(), squad.era()), owner, added);
            if (problem != null) return problem;
            for (String name : added) {
                if (!names.add(name)) return "固定名重复：" + name;
                if (NullArmy.nameTaken(player.level().getServer(), name) && !(same && current.ledger.owns(name)))
                    return name + " 已在场或待上线";
            }
        }
        return null;
    }

    private static String devProblem(ServerPlayer player, LeaderArmy army, FactionTemplate template) {
        if (army == null || !Roster.of(army, player).unrestricted()) return "需要自己的开发者图腾";
        return templateProblem(player, template, template.id() + "@" + player.getUUID(), player.getUUID());
    }

    public static GenerationDraft.Submission submitDevTemplate(ServerPlayer player, LeaderArmy army, FactionTemplate template) {
        template = template.effective(player.getUUID());
        String problem = devProblem(player, army, template);
        return problem == null ? submit(template, army, player.createCommandSourceStack(), player.position(), null, false, null).submission()
                : new GenerationDraft.Submission(0, problem);
    }

    /** 并入本人携带的有效个人军队；不取手里别的信物 */
    public static String joinProblem(ServerPlayer player, FactionTemplate raw) {
        return devProblem(player, LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID())), raw.effective(player.getUUID()));
    }

    public static Receipt join(ServerPlayer player, FactionTemplate raw, java.util.function.Consumer<String> reply) {
        String problem = joinProblem(player, raw);
        return problem != null ? Receipt.refused(problem) : submit(raw.effective(player.getUUID()), LeaderArmy.byId(FactionDefs.personalArmy(player.getUUID())),
                player.createCommandSourceStack(), player.position(), null, false, reply);
    }

    /** 一次提交的逐队回执：members 是进入队列的人数，不等于已上线 */
    public record Receipt(int squads, int failed, int members, String problem) {
        static Receipt refused(String problem) { return new Receipt(0, 0, 0, problem); }

        GenerationDraft.Submission submission() { return new GenerationDraft.Submission(members, problem); }
    }

    private record Group(int number, String key, FactionTemplate.Squad squad, Instance active) {
        boolean needsLeader() { return squad.commander() != null && active == null; }
    }

    private static List<Group> groups(FactionTemplate template, UUID owner, String root, boolean builtin) {
        var groups = new ArrayList<Group>();
        for (int i = 0; i < template.squads().size(); i++) {
            var squad = template.squads().get(i);
            if (squad.size() == 0) continue;
            String key = builtin && i == 0 ? root : root + "/" + (i + 1);
            var current = ACTIVE.get(key);
            groups.add(new Group(i + 1, key, squad, sameLeader(current, owner, squad) ? current : null));
        }
        return groups;
    }

    private static Receipt submit(FactionTemplate template, LeaderArmy army, CommandSourceStack src, Vec3 centre, ServerPlayer target, boolean fresh,
                                  java.util.function.Consumer<String> reply) {
        boolean builtin = army == null;
        UUID owner = src.getPlayer() == null ? null : src.getPlayer().getUUID();
        boolean personal = !builtin && FactionDefs.personalArmy(army.faction);
        String root = template.id() + (personal ? "@" + owner : "");
        var failures = new ArrayList<String>();
        int submitted = 0, members = 0;
        var groups = groups(template, owner, root, builtin);
        var receiver = builtin ? template.solo() ? LeaderArmy.nul() : LeaderArmy.of(template.army()) : army;
        var remnants = builtin && !template.solo() ? NullArmy.summonMembers(receiver, null)
                : new LinkedHashMap<String, NullArmy.SummonMember>();
        int capacity = NullArmy.regularRoom();
        if (fresh) {
            capacity += (int) remnants.values().stream().filter(m -> !m.placement().personalSlot()).count();
            remnants.clear();
        }
        var plan = allocate(template, groups, owner, remnants, capacity,
                fresh ? NullArmy.MAX_FIGHTERS : NullArmy.personalRoom(receiver), personal);
        for (var assignment : plan.assignments()) {
            var group = assignment.group();
            int number = group.number(), i = number - 1;
            int[] facing = GateFacing.front(src.getRotation().y);
            int spread = i == 0 ? 0 : (i + 1) / 2 * (i % 2 == 0 ? -6 : 6);
            Vec3 at = centre.add(facing[1] * spread, 0, -facing[0] * spread);
            LeaderArmy joins = personal && group.squad().commander() != null ? LeaderArmy.subordinate(army, owner, template.id() + "/" + number)
                    : builtin && submitted > 0 && !template.solo() ? LeaderArmy.of(template.army()) : army;
            var messages = new ArrayList<String>();
            boolean ok = summon(spec(template, group.squad()), src, at, target, fresh && submitted == 0, joins,
                    assignment, messages::add);
            if (ok) {
                submitted++;
                var instance = ACTIVE.get(group.key());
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
        if (submitted == 0) return new Receipt(0, failed, 0, failures.isEmpty() ? "阵营中还没有 Bot" : String.join("；", failures));
        if (!failures.isEmpty()) {
            var message = String.join("；", failures);
            if (reply != null) reply.accept(message);
            else src.getPlayer().sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
        }
        return new Receipt(submitted, failed, members, null);
    }

    private static void bossGate(MinecraftServer server, Instance inst, StrikeSettings.Placement placement) {
        StrikeSettings s = BossGatePresets.of(inst.spec.id(), BossGatePresets.Kind.BOSS_ENTRANCE)
                .toSettings(1, placement);
        if (inst instanceof JamatoBoss.Boss) s.closeInterval = Math.max(1, (int) JamatoBoss.data().entry().required(SettingKey.CLOSE_INTERVAL.save));
        inst.bossBatch = GateBatches.openAuto(server, null, inst.army, inst.world, inst.anchor, s,
                GateBatches.AutoOrder.deploy(() -> {
                    if (!inst.ledger.owns(inst.leaderName) && !NullArmy.nameTaken(server, inst.leaderName))
                        stage(inst, inst.leaderUnit);
                }, java.util.Set.of(inst.subordinate() ? Squad.BOSS_SQUAD : inst.squad)).lingering(36000).waiting(1200), inst.face);
        GateWave.window(inst.bossBatch.job, inst.anchor.getY(), s);
    }

    private static void dispatchRows(MinecraftServer server, Instance inst, ServerPlayer leader, BlockPos centre, Map<String, Integer> rows) {
        var squad = inst.spec.squad();
        var groups = new LinkedHashMap<FactionTemplate.Entrance, Map<String, Integer>>();
        for (var row : squad.positions()) {
            if (rows.getOrDefault(row.id(), 0) <= 0) continue;
            groups.computeIfAbsent(squad.arrival(row), unused -> new LinkedHashMap<>()).put(row.id(), rows.get(row.id()));
        }
        inst.waves.removeIf(w -> !GateWave.live().contains(w));
        for (var group : groups.entrySet()) {
            var arrival = group.getKey();
            var selected = inst.ledger.staged(server, group.getValue());
            if (selected.isEmpty()) continue;
            var mode = arrival.resolvedMode(inst.spec.leaderMode());
            if (mode == Mode.PORTAL) {
                var host = leader != null ? leader : inst.summoner == null ? null : server.getPlayerList().getPlayer(inst.summoner);
                if (host != null) troopGates(server, inst, host, selected, arrival.settings());
            } else {
                var entry = arrival.sheet(inst.spec.leaderMode());
                deployPicked(inst.world, centre, selected, leader, inst.spec.army(), entry);
            }
        }
    }

    private static void troopGates(MinecraftServer server, Instance inst, ServerPlayer boss, List<ServerPlayer> selected, JsonObject entry) {
        int total = Math.max(1, (int) JsonReq.numberOr(entry, SettingKey.GATES.save, inst.spec.gates()));
        int k = Math.max(1, Math.min(total, (int) JsonReq.numberOr(entry, "batches", 3)));
        List<int[]> offs = AutoSkills.centres(k, JsonReq.numberOr(entry, "minRadius", 8),
                JsonReq.numberOr(entry, "maxRadius", 20), JsonReq.numberOr(entry, "spacing", 10));
        List<Integer> gates = AutoSkills.even(total, offs.size());
        boolean floating = JsonReq.numberOr(entry, "floating", 1) > 0 && offs.size() > 1 && grounded(server, inst);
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
        if (wave != null) inst.waves.add(wave);
        ModLog.LOG.info("[boss] {} 出兵预设门 {} 座分 {} 批，中心 {}", inst.spec.name(), total, offs.size(), inst.anchor.toShortString());
    }

    private static boolean grounded(MinecraftServer server, Instance inst) {
        ServerPlayer q = inst.summoner == null ? null : server.getPlayerList().getPlayer(inst.summoner);
        return q == null || q.onGround() && !q.isInWater();
    }

    private static List<String> reserveNames(MinecraftServer server, Instance inst, Map<String, Integer> counts) {
        var requested = new LinkedHashMap<String, Integer>();
        for (var row : inst.spec.squad().positions()) {
            if (row.value().reserve() && counts.containsKey(row.id()))
                requested.put(row.id(), Math.min(counts.get(row.id()), row.count()));
        }
        if (inst.ledger == null) return inst.army.standbyNames(inst.spec.squad().positions(), requested, inst.owner);
        return inst.ledger.staged(server, requested).stream()
                .map(bot -> bot.getScoreboardName().toLowerCase(Locale.ROOT)).toList();
    }

    private static int hornSlot(ServerPlayer self) {
        var inv = self.getInventory();
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.is(Items.GOAT_HORN)) continue;
            if (SpokeSupplies.markedHorn(st)) { slot = i; break; }
            if (slot < 0) slot = i;
        }
        return slot;
    }

    private static boolean blowHeldHorn(ServerPlayer self, FactionDefs.HornDef horn, int slot, BotInput.ItemFrame frame) {
        if (slot < 0 || self.getCooldowns().isOnCooldown(self.getInventory().getItem(slot))) return false;
        if (!frame.swing(slot, BotInput.ItemGesture.HOLD)) return false;
        int idx = switch (horn.variant()) {
            case "call" -> 5;
            case "dream" -> 7;
            default -> 0; // ponder
        };
        if (idx < SoundEvents.GOAT_HORN_SOUND_VARIANTS.size()) {
            var world = self.level();
            world.playSound(null, self.getX(), self.getY(), self.getZ(),
                    SoundEvents.GOAT_HORN_SOUND_VARIANTS.get(idx).value(), SoundSource.RECORDS, 16.0f, 1.0f);
        }
        self.getCooldowns().addCooldown(self.getMainHandItem(), 140);
        return true;
    }

    /** 首批、增援与突袭共用同一套号角入场仪态。 */
    private static int deployPicked(ServerLevel world, BlockPos centre, List<ServerPlayer> picked, ServerPlayer boss,
                                    String faction, FactionDefs.EntrySheet sheet) {
        var horn = FactionDefs.horn(faction);
        if (picked.isEmpty()) return 0;
        List<Vec3> sites = StealthSites.find(world, centre, picked.size(), boss == null ? picked.getFirst() : boss,
                new StealthSites.Spacing(horn.spacing(), horn.rings()));
        Vec3 centerVec = Vec3.atCenterOf(centre);
        int sent = 0;
        for (int i = 0; i < picked.size(); i++) {
            ServerPlayer bot = picked.get(i);
            BotUnit u = NullArmy.unitOf(bot);
            if (u == null) continue;
            // DEP1206 B2：落点一律经安全检查，排不下的留在待命区
            if (i >= sites.size()) break;
            Vec3 ground = sites.get(i);
            float yaw = (float) Ballistics.yawTo(centerVec.x - ground.x, centerVec.z - ground.z, Ballistics.YawFormat.TELEPORT);
            if (arrive(world, bot, u, ground, yaw, faction, sheet)) sent++;
        }
        return sent;
    }

    private static int nearbyAllies(MinecraftServer server, Instance inst, ServerPlayer self, double radius) {
        int near = 0;
        double r2 = radius * radius;
        for (String n : inst.army.members.keySet()) {
            ServerPlayer m = BotProfiles.online(server, n);
            if (m != null && m != self && m.isAlive() && WorldScope.same(m, self) && m.distanceToSqr(self) <= r2) near++;
        }
        return near;
    }

    /** 接入 TntBombard.TAG，受开发者面板「TNT 矿车破坏地形」与「掉落物」开关控制 */
    private static List<MinecartTNT> dropMinecartBarrage(ServerLevel world, BlockPos centre, int count) {
        List<MinecartTNT> carts = new ArrayList<>(count);
        double y = Math.min(world.getMaxY() - 2, centre.getY() + 14);
        for (int i = 0; i < count; i++) {
            double a = 2 * Math.PI * i / count;
            double x = centre.getX() + 0.5 + 3.0 * Math.cos(a);
            double z = centre.getZ() + 0.5 + 3.0 * Math.sin(a);
            MinecartTNT cart = EntityType.TNT_MINECART.create(world, EntitySpawnReason.MOB_SUMMONED);
            if (cart == null) continue;
            cart.snapTo(x, y, z, 0f, 0f);
            cart.setDeltaMovement(0, -1.2, 0);
            cart.addTag(TntBombard.TAG);
            cart.primeFuse(null);
            if (world.addFreshEntity(cart)) carts.add(cart);
        }
        return carts;
    }

    /** 伪领袖（Wemmbu / FlameFrags）：复用 AutoSkills.Driver 锁定组、静默期与多敌缩放，真实消耗背包钓竿；Wemmbu 散竿用完时放潜影盒补给再挖回 */
    private static void tickSolo(MinecraftServer server, Instance inst, ServerPlayer self, int now) {
        // Wemmbu 放盒补给状态机每 tick 推进（放盒 → 等 15t 取竿 → 等 20t 挖回潜影盒）
        if (inst.boxStage > 0) {
            if (now - inst.boxAt >= (inst.boxStage == 1 ? 15 : 20))
                itemFrame(inst, self, frame -> tickBoxResupply(inst, self, server.getTickCount(), frame));
            return;
        }
        if (now % 10 != 0) return;
        ServerPlayer enemy = syncDriver(server, inst, self);
        BotUnit unit = NullArmy.unitOf(self);
        if (unit != null) unit.command.hunt(enemy == null ? null : enemy.getUUID());
        itemFrame(inst, self, frame -> {
            ServerPlayer target = enemy != null && enemy.isAlive() && WorldScope.same(self, enemy)
                    && AutoSkills.legalTarget(server, inst.driver, self, enemy) ? enemy : null;
            soloItemAction(server, inst, self, target, server.getTickCount(), frame);
        });
    }

    private static void soloItemAction(MinecraftServer server, Instance inst, ServerPlayer self,
                                       ServerPlayer enemy, int now, BotInput.ItemFrame frame) {
        if (inst.army != null && !inst.army.allowsSkill(inst.spec.ability())) return;
        if ("orbitalCannon".equals(inst.spec.ability()) && countLooseOrbitalRods(self) == 0 && findOrbitalShulker(self) >= 0) {
            if (!self.isFallFlying() && (enemy == null || enemy.distanceToSqr(self) >= 6 * 6)) {
                if (startBoxResupply(inst, self, now, frame)) return;
            }
        }
        if (enemy == null || now < inst.driver.quietUntil || now < inst.driver.restUntil
                || now < inst.readyAt.getOrDefault(inst.spec.ability(), 0)) return;
        double d2 = enemy.distanceToSqr(self);
        boolean fired = switch (inst.spec.ability()) {
            case "orbitalCannon" -> {
                String mode = AutoSkills.orbitalMode(server, self, enemy, m -> orbitalRodSlot(self, m) >= 0);
                if (mode == null) yield false;
                int slot = orbitalRodSlot(self, mode);
                if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                        () -> OrbitalCannon.launch(enemy.level(), self, enemy.blockPosition().below(), mode).spawned > 0)) yield false;
                playBreak(self);
                ModLog.LOG.info("[summon] {} consumed {} rod -> {}", inst.spec.name(), mode, enemy.getName().getString());
                yield true;
            }
            case "wolfCannon" -> {
                if (d2 > 48 * 48) yield false;
                int slot = wolfRodSlot(self);
                if (slot < 0) yield false;
                int count = WolfCannon.count(self.getInventory().getItem(slot));
                if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                        () -> ArmyWeapons.launchWolves(enemy.level(), self, enemy.blockPosition().below(), count) > 0)) yield false;
                playBreak(self);
                ModLog.LOG.info("[summon] {} consumed Wolf Cannon ({}) -> {}", inst.spec.name(), count, enemy.getName().getString());
                yield true;
            }
            default -> false;
        };
        if (fired) {
            double cdScale = JamatoBoss.data().cooldownFactor(inst.driver.enemies);
            inst.readyAt.put(inst.spec.ability(), now + Math.max(80, (int) Math.round(inst.spec.abilityCooldown() * cdScale)));
            inst.driver.restUntil = now + 40;
            inst.abilityStep++;
        }
    }

    private static int findMobOrbitalRod(ServerPlayer self) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) if (MobOrbital.isRod(inv.getItem(i))) return i;
        return -1;
    }

    private static int countLooseOrbitalRods(ServerPlayer self) {
        var inv = self.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) if (OrbitalCannon.isRod(inv.getItem(i))) n++;
        return n;
    }

    private static int findOrbitalShulker(ServerPlayer self) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack box = inv.getItem(i);
            if (!SupplyMarks.box(box)) continue;
            for (ItemStack inner : SupplyMarks.boxContentsCopy(box))
                if (OrbitalCannon.isRod(inner)) return i;
        }
        return -1;
    }

    /** Wemmbu 原版补给第 1 步：在脚边找合法空位，切手持原色潜影盒挥手放到世界上 */
    private static boolean startBoxResupply(Instance inst, ServerPlayer self, int now, BotInput.ItemFrame frame) {
        int slot = findOrbitalShulker(self);
        if (slot < 0) return false;
        ServerLevel world = self.level();
        BlockPos pos = findBoxPos(world, self.blockPosition());
        if (pos == null) return false;
        ItemStack box = self.getInventory().getItem(slot).copy();
        if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                () -> world.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.SHULKER_BOX.defaultBlockState()))) return false;
        net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity placedBe = null;
        if (world.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity be) {
            List<ItemStack> items = SupplyMarks.boxContentsCopy(box);
            for (int i = 0; i < Math.min(items.size(), be.getContainerSize()); i++) be.setItem(i, items.get(i).copy());
            be.setChanged();
            placedBe = be;
        }
        world.playSound(null, pos, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 1.0f, 0.8f);
        inst.boxWorld = world;
        inst.boxPos = pos;
        inst.boxBe = placedBe;
        inst.boxTemplate = box;
        inst.boxStage = 1;
        inst.boxAt = now;
        ModLog.LOG.info("[summon] {} 放下轨道炮潜影盒补给 @ {}", inst.spec.name(), pos.toShortString());
        return true;
    }

    /** Wemmbu 原版补给第 2/3 步：打开取出最多 4 根（2 Stab + 2 Nuke），随后安全切镐挖回潜影盒 */
    private static void tickBoxResupply(Instance inst, ServerPlayer self, int now, BotInput.ItemFrame frame) {
        ServerLevel world = self.level();
        BlockPos pos = inst.boxPos;
        if (pos == null || inst.boxWorld != world || self.distanceToSqr(Vec3.atCenterOf(pos)) > 10 * 10
                || !(world.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity be)
                || (inst.boxBe != null && be != inst.boxBe)) {
            inst.boxWorld = null;
            inst.boxPos = null;
            inst.boxBe = null;
            inst.boxTemplate = null;
            inst.boxStage = 0;
            return;
        }
        if (inst.boxStage == 1 && now - inst.boxAt >= 15) {
            if (!frame.swing(self.getInventory().getSelectedSlot(), BotInput.ItemGesture.BORROW)) return;
            world.playSound(null, pos, SoundEvents.SHULKER_BOX_OPEN, SoundSource.BLOCKS, 0.8f, 1.0f);
            int wantStab = 2, wantNuke = 2, took = 0;
            var inv = self.getInventory();
            for (int i = 0; i < be.getContainerSize() && (wantStab > 0 || wantNuke > 0); i++) {
                ItemStack s = be.getItem(i);
                if (!OrbitalCannon.isRod(s)) continue;
                String m = OrbitalCannon.mode(s);
                if (OrbitalCannon.STAB.equals(m) && wantStab > 0 || OrbitalCannon.NUKE.equals(m) && wantNuke > 0) {
                    int empty = inv.getFreeSlot();
                    if (empty < 0) break;
                    inv.setItem(empty, s.copy());
                    be.setItem(i, ItemStack.EMPTY);
                    if (OrbitalCannon.STAB.equals(m)) wantStab--; else wantNuke--;
                    took++;
                }
            }
            be.setChanged();
            inst.boxStage = 2;
            inst.boxAt = now;
            ModLog.LOG.info("[summon] {} 从潜影盒取出 {} 根轨道炮", inst.spec.name(), took);
        } else if (inst.boxStage == 2 && now - inst.boxAt >= 20) {
            // 安全切镐挥手挖回潜影盒（绝不把主手胸甲/武器换进背包），确认方块移除成功后再保留原盒组件收回
            var inv = self.getInventory();
            int pick = -1;
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) { pick = i; break; }
            if (!frame.swing(pick >= 0 ? pick : inv.getSelectedSlot(), BotInput.ItemGesture.BORROW)) return;
            List<ItemStack> rem = new ArrayList<>();
            boolean hasAny = false;
            for (int i = 0; i < be.getContainerSize(); i++) {
                ItemStack st = be.getItem(i).copy();
                if (!st.isEmpty()) hasAny = true;
                rem.add(st);
            }
            if (world.removeBlock(pos, false)) {
                world.playSound(null, pos, SoundEvents.STONE_BREAK, SoundSource.BLOCKS, 1.0f, 0.8f);
                ItemStack reclaimed = inst.boxTemplate != null && !inst.boxTemplate.isEmpty()
                        ? inst.boxTemplate.copyWithCount(1) : new ItemStack(Items.SHULKER_BOX);
                if (hasAny) reclaimed.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(rem));
                else reclaimed.remove(DataComponents.CONTAINER);
                if (!inv.add(reclaimed)) self.drop(reclaimed, false);
                ModLog.LOG.info("[summon] {} 挖回轨道炮潜影盒", inst.spec.name());
            }
            inst.boxWorld = null;
            inst.boxPos = null;
            inst.boxBe = null;
            inst.boxTemplate = null;
            inst.boxStage = 0;
        }
    }

    private static BlockPos findBoxPos(ServerLevel world, BlockPos origin) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, -1}}) {
            BlockPos p = origin.offset(d[0], 0, d[1]);
            if (world.isEmptyBlock(p) && !world.getBlockState(p.below()).getCollisionShape(world, p.below()).isEmpty()) return p;
        }
        return null;
    }

    private static int orbitalRodSlot(ServerPlayer self, String mode) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (OrbitalCannon.isRod(s) && mode.equals(OrbitalCannon.mode(s))) return i;
        }
        return -1;
    }

    private static int wolfRodSlot(ServerPlayer self) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) {
            if (WolfCannon.isRod(inv.getItem(i))) return i;
        }
        return -1;
    }

    private static void playBreak(ServerPlayer p) {
        var world = p.level();
        world.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 0.8f, 0.8f + world.random.nextFloat() * 0.4f);
    }

    private static Vec3 groundAt(ServerLevel world, double x, double y, double z) {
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
