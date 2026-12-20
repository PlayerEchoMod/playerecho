package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.move.CeilingCache;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.BrainHost;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.SkillLayout;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.skill.melee.Strafe;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.skill.idle.Idle;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.mech.LandingProbe;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import io.github.noncontextual.playerecho.brain.skill.melee.CritTiming;
import io.github.noncontextual.playerecho.brain.skill.melee.ShieldUse;
import io.github.noncontextual.playerecho.brain.skill.melee.SprintHit;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.ranged.TridentThrow;
import io.github.noncontextual.playerecho.brain.skill.reflex.EquipmentNormalizer;
import io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

/**
 * BotUnit 士兵、将军：Sustain（C6 回血 / 进食）→ portalExit / postureKeep（S2a：出门、手上姿态，任何需要）→ fight（S2b：FIGHT 打法挂载，原旧近战段的位置）
 * → 指令技能 → 读打法阶段的技能。
 * 换副手（TotemSwap + EquipmentNormalizer）排在最前，跳跃卸力、见斧放盾、C5 近战（MainSlot、疾跑尾段、Strafe、ShieldUse、AimTrack）排在 fight 之后（要读打法写的 Snapshot.fight）。
 * 战斗抽签全部用这名兵自己的 rng（docs/SKILLS.md §11.4 C5）；习惯读出兵时抽好的档案（§8.6）。
 */
public final class Soldier extends SoldierHost {
    int comboHits;
    long lastComboHit = Long.MIN_VALUE / 2;
    /**
     * 锤战技能包（一套大脑 S5，design/one_brain.md §2）：所有单位都挂，锤战独有的技能按"背包里有锤"过滤；反射、基线、进食、下高处、逃生、近战段、
     * 命令段、地面近战组每样一个实例，门取两边语义的并集（锤战那一侧的条件只在有锤时起作用）
     */
    public final MacePack mace;
    /** 门（design/x1_registry_n3.md §8）：skills() 建挂载时建，技能的手门、挂载门、近战段的 sustained、外部回读都问它 */
    io.github.noncontextual.playerecho.brain.SkillGates gates;
    /** M0 探针（HolderProbe，debug 类别 m0）：视图：持有技能键 → 它服务的需要 / 角色；探针关时为空 */
    java.util.Map<String, String> servedBy = java.util.Map.of();
    TotemSwap totemSwap;

    final BotUnit u;
    private final BowSight bowSight = new BowSight();
    /** 指令技能 / 补给回程 / 捡东西的寻路服务（每兵一份，每 tick 建完快照后 bind） */
    final NavService commandNav;
    /** 指令技能（执行命令 / 闲置的正式候选）：门事实读赶路三者的 moving；GameTest 读 endRing.cell */
    io.github.noncontextual.playerecho.brain.skill.command.CommandSkill follow, moveTo, regroup;
    public io.github.noncontextual.playerecho.brain.skill.command.EndRing endRing;
    public MainSlot engage;

    public MainSlot engageState() {
        return engage;
    }

    public io.github.noncontextual.playerecho.brain.skill.melee.Footwork footworkState() {
        return footwork;
    }
    public SprintHit sprint;
    /** 空闲技能（拟人统计读它的小动作计数） */
    final Idle idle = new Idle();
    /** 侧移（含 AD-tap）与跳劈的实例（GameTest / 拟人统计读计数） */
    final Strafe strafe = new Strafe();
    CritTiming crit;
    /** 近战两种打法的走位状态（R4-10；GameTest 读暴击流的起跳 / 换边计数） */
    public io.github.noncontextual.playerecho.brain.skill.melee.Footwork footwork;
    /** W3 I8 */
    public CeilingCache ceiling;
    public Sustain sustain;
    /** 仪式 v2 的姿态车道（GameTest 读计数） */
    io.github.noncontextual.playerecho.brain.skill.idle.CeremonyPosture ceremonyPosture;
    /** 进食的 共用段参数（sustain 挂载的 prof；门事实 EAT_PENDING 读 feed 门用） */
    ProfParams eatProf;
    /** 防连击（pvp_skills_0806 §4）：被连 ≥ 2 下起跳、≥ 4 下交给珍珠逃生；GameTest 读计数 */
    io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak comboBreak;
    /** 残血没有开吃窗口时拉开（first_principles_1104 A2）；GameTest 读计数 */
    io.github.noncontextual.playerecho.brain.skill.sustain.RetreatGap retreat;
    public io.github.noncontextual.playerecho.brain.skill.sustain.SplashInvisibility invisibility;
    /** 增益喷溅药（pvp_skills_0806 §1，抗火 / 力量 / 迅捷，姿态）与回血做法「喷治疗」那一份（v3_contracts §6 M5-A）；GameTest 读计数 */
    io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash buff, buffHeal;
    public io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock restock;
    /** 捡需要的掉落物（first_principles_1104 S3-2 D6，服务 SUPPLY）；GameTest 读计数 */
    public io.github.noncontextual.playerecho.brain.skill.sustain.PickupNeeded pickup;
    /** 经验修补（pvp_skills_0806 §3 MendRepair）；GameTest 读计数 */
    public io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair mend;
    /** 0.8.6 弓（design/pvp_skills_0806.md §5）；GameTest 读计数 */
    io.github.noncontextual.playerecho.brain.skill.ranged.BowShot bow;
    /** FIGHT 打法挂载（s2_design S2b）：弩、等龙、游击、击退流、暴击流；共用接近原子（弓的追射、锤打法地面组也用它） */
    io.github.noncontextual.playerecho.brain.skill.style.FightSlot fight;
    io.github.noncontextual.playerecho.brain.skill.style.Approach approach;
    private ShulkerProbe shulkerProbe = new ShulkerProbe();
    public boolean ownsSupplyMenu(ServerPlayer player) { return shulkerProbe.ownsMenu(player, restock); }
    io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.Checkpoint supplyCheckpoint;
    /** 4g 珍珠拉开再吃（AC-PE-1）；GameTest 读计数 */
    public io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape pearlEscape;
    /** 被网困住三选一（0.8.6 第 6 项，替换原 WebCut 挂载）；GameTest 读计数 */
    public io.github.noncontextual.playerecho.brain.skill.escape.WebEscape webEscape;
    io.github.noncontextual.playerecho.brain.skill.sustain.Douse douse;
    /** 逃生决策（S4，design/one_brain.md §3）：没锤 = pearlEscape，有锤 = 风弹珍珠 / 风弹长矛；两组共用这一个挂载 */
    public io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot escape;
    final io.github.noncontextual.playerecho.brain.mech.MaceProbe maceProbe = new io.github.noncontextual.playerecho.brain.mech.MaceProbe();
    /** 背包指纹（S1）与按它缓存的选择器扫描：0–2 快捷栏 #heal / #heal.enchanted / #food，3–5 背包主区同三项，6 胸甲或快捷栏有鞘翅 / 风弹 */
    final InvPrint invPrint = new InvPrint();
    static final boolean THREAT_TEAMS = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapThreatTeams"));
    static final int SCAN = 7;
    final int[] scan = new int[SCAN];
    long scanGen = -1;

    /** 改前 build 里的选择器扫描与柱扫描判据的物品两项，逐字搬来 */
    static void scanInv(int[] out, ServerPlayer p) {
        out[0] = Survival.healSlot(p);
        out[1] = Survival.enchantedAppleSlot(p);
        out[2] = Survival.foodSlot(p);
        out[3] = Survival.healPackSlot(p);
        out[4] = Survival.packSlot(p, ItemCaps::enchantedApple);
        out[5] = Survival.packSlot(p, ItemCaps::food);
        out[6] = ItemCaps.glider(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))
                || java.util.stream.IntStream.range(0, 9).anyMatch(i -> ItemCaps.glider(p.getInventory().getItem(i))
                        || p.getInventory().getItem(i).is(net.minecraft.world.item.Items.WIND_CHARGE)) ? 1 : 0;
    }
    final io.github.noncontextual.playerecho.brain.mech.ArmorProbe armorProbe = new io.github.noncontextual.playerecho.brain.mech.ArmorProbe();
    public io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence maceDefence;
    public io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence blastDefence;
    public io.github.noncontextual.playerecho.brain.skill.web.WebPlay webPlay;
    public io.github.noncontextual.playerecho.brain.skill.web.WebGap webGap;
    final io.github.noncontextual.playerecho.brain.skill.web.WebPlay.Listener webLog = new io.github.noncontextual.playerecho.brain.skill.web.WebPlay.Listener() {
        public void started(long t, String use, int x, int y, int z, int land) {
            if (InputSession.debug && p != null) ModLog.LOG.info("[webplay] {} start {} at {},{},{} land {}", p.getName().getString(), use, x, y, z, land);
        }
        public void ended(long t, String use, boolean placed, String why, int x, int y, int z) {
            if (InputSession.debug && p != null) ModLog.LOG.info("[webplay] {} end {} placed={} {} at {},{},{}", p.getName().getString(), use, placed, why, x, y, z);
        }
    };
    /** 防爆感知：视线缓存与暴露度回调（每兵一份） */
    final io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.Eye blastEye = new io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.Eye();

    @Override
    public boolean flightOwnerCanRespond(Snapshot s, io.github.noncontextual.playerecho.brain.core.Need need) {
        return mace.lift.routeCanRespond(s, u.habits.profile(), need);
    }

    /** S2c §2.10 */
    @Override
    public io.github.noncontextual.playerecho.brain.data.HabitView habits() {
        return u.habits.profile();
    }

    public BotUnit unit() {
        return u;
    }

    @Override
    public boolean frameDecisions() { return true; }

    @Override
    public String role() {
        return u.spec.placement().account() != null ? u.spec.placement().account() : u.spec.bot();
    }

    /** 共用接近原子（宿主读上一 tick 的交战，B7）；大脑还没建好为 null */
    io.github.noncontextual.playerecho.brain.skill.style.Approach approach() {
        return approach;
    }

    @Override
    public void mtFork(io.github.noncontextual.playerecho.brain.mt.MtBuffer buf, long tick, boolean predict) {
        MtSense.fork(this, buf, tick, predict);
    }

    @Override
    public String decisionDigest() {
        return MtSense.trace(this);
    }

    /** ATTN1211 串行注意（不应期按 tier.reaction，reaction.json refractory） */
    final io.github.noncontextual.playerecho.brain.core.AttentionQueue attention = new io.github.noncontextual.playerecho.brain.core.AttentionQueue();

    /** 串行注意的不应期（tick）；完全体为 0 */
    private final int refractory;

    Soldier(BotUnit u, Life life) {
        super(life);
        this.u = u;
        this.commandNav = new NavService(u);
        builder.delay(u.viewDelay, u.perceptionRng, u.vision);
        resetPerception();
        var reactDef = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("reaction");
        refractory = (int) Math.round(io.github.noncontextual.playerecho.brain.skill.TierLerp.at(t -> reactDef.tier(String.valueOf(t)),
                u.habits.profile().required("tier.reaction")).need("refractory"));
        builder.phase(u.phase);
        this.mace = new MacePack(u);
    }

    private net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> boundWorld;

    @Override
    public io.github.noncontextual.playerecho.brain.BrainHost replacement() {
        boolean moved = p != null && boundWorld != null && !WorldScope.is(p, boundWorld);
        if (!moved && !rebuild) return this;
        if (moved) u.relocated(p);
        return rebuilt();
    }

    /** 换一套新大脑（同一身体、同一命令与目标）：跨维度、决策异常、推进契约硬结束后仍占着身体共用这一条 */
    private Soldier rebuilt() {
        removed();
        if (u.nav() != null) u.nav().coarseTrunk.clearCoarse();
        Soldier next = new Soldier(u, life);
        next.faults = faults;
        next.faultAt = faultAt;
        next.shulkerProbe = shulkerProbe;
        if (restock != null && restock.working()) next.supplyCheckpoint = restock.checkpoint();
        return u.shadow = next;
    }

    /** 决策异常的兜底（x1 §4 第 4 步）：FAULT_WINDOW tick 内第 FAULT_LIMIT + 1 次才注销，之前每次重建大脑 */
    static final int FAULT_WINDOW = 200, FAULT_LIMIT = 3;
    private int faults;
    private long faultAt = Long.MIN_VALUE / 2;
    /** 下一 tick 开头换新大脑（推进契约硬结束后仍占着身体） */
    private boolean rebuild;

    /** Same-world staging also ends airborne owners; HOLD itself only pauses their decisions. */
    public void returnedToStaging() {
        rebuild = true;
    }

    @Override
    public io.github.noncontextual.playerecho.brain.BrainHost recover(RuntimeException ex) {
        long now = p == null ? faultAt : p.level().getServer().getTickCount();
        faults = now - faultAt <= FAULT_WINDOW ? faults + 1 : 1;
        faultAt = now;
        if (p == null || faults > FAULT_LIMIT) {
            ServerPlayer leader = p == null || u.owner == null ? null : p.level().getServer().getPlayerList().getPlayer(u.owner);
            fail(ex);
            if (leader != null) life.warn(leader, name() + " 连续出错，已停止行动");
            return null;
        }
        ModLog.LOG.error("NULL {} 行动出错，重建大脑（{} tick 内第 {} 次）", name(), FAULT_WINDOW, faults, ex);
        return rebuilt();
    }

    @Override
    public void bind(ServerPlayer p, Player master) {
        super.bind(p, master);
        mace.bind(p, master);
        if (boundWorld == null) boundWorld = p.level().dimension();
    }

    @Override
    public Prep prepare() {
        Prep r = super.prepare();
        if (r == Prep.GONE) MacePack.LIVE.remove(u.id, mace);
        else u.idleWatch.tick(this, r == Prep.HOLD);
        return r;
    }

    @Override
    public void fail(RuntimeException ex) {
        MacePack.LIVE.remove(u.id, mace);
        super.fail(ex);
    }

    @Override
    public void removed() {
        MacePack.LIVE.remove(u.id, mace);
    }

    /** 上线、建好大脑那一刻按物品先登记一次：第一次决策之前 LIVE 里就有它（S2 的锤兵宿主在构造时登记） */
    public void prime(ServerPlayer p) {
        if (MacePack.carries(p)) MacePack.LIVE.put(u.id, mace);
    }

    @Override
    public void snapshot(Snapshot s, long tick) {
        beginSoldierSnapshot(s);
        super.snapshot(s, tick);
        endSoldierSnapshot(s, tick, null);
    }

    private void beginSoldierSnapshot(Snapshot s) {
        long ht = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        mace.physicalCarries(MacePack.carries(p));
        if (mace.carries()) mace.enter();
        else if (!mace.occupied()) MacePack.LIVE.remove(u.id, mace);
        mace.snap = s;
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:carries", ht);
    }

    private void endSoldierSnapshot(Snapshot s, long tick, CombatScope.ContractFacts contract) {
        long ht = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        shulkerProbe.fill(s.restock, p, restock, s.inv.version);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:shulker", ht);
        ht = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        commandFacts(s, tick, contract);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:commandFacts", ht);
        io.github.noncontextual.playerecho.brain.core.Prof.lapTag = null;
        if (observer.trackSnapshots()) {
            if (chg == null) chg = observer.initialSnapshot();
            observer.snapshot(s, chg, chgFirst);
            chgFirst = false;
        }
    }

    @Override
    public SnapshotWork prepareSnapshot(Snapshot s, long tick) {
        if (InvPrint.VERIFY) return null;
        beginSoldierSnapshot(s);
        beginSnapshot(s);
        try {
            beginBuild();
            var player = p;
            var target = u.target;
            var report = BotInput.of(player).report;
            var unseen = u.unseenBelief();
            boolean label = u.targetLabelOnly(), hit = u.st.freshHit;
            float maxHit = u.st.maxHit;
            var team = THREAT_TEAMS ? TeamCache.team(player) : null;
            var prepared = builder.prepare(s, tick, player, target, e -> u.hostileTo(player, e),
                    team, TeamCache.epoch(), TeamCache.LOOKUP);
            var reach = unseen != null || label ? null : Sight.prepareReach(player, target, Range.MELEE_REACH);
            var terrain = new SnapshotTerrain(player);
            var chunks = LandingProbe.prepare(player, prepared.climbing());
            var fightWork = commandNav.publishFight(player, target, tick, s);
            var navWork = u.nav().prepareDraft(player, target, commandNav::fightDestination);
            double bottom = chunks == null ? Double.NaN : VoidZones.bottom(player.level(), player.getX(), player.getZ());
            boolean escrow = EquipmentEscrow.held(player);
            float attackCharge = player.getAttackStrengthScale(0);
            var mateJob = u.meleeKeys.prepareMateCandidates(player);
            boolean blast = io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.prepare(player);
            int mateEpoch = TeamCache.epoch();
            return new SnapshotWork() {
                private StagedSnapshot built;

                @Override
                public void build() {
                    long buildStart = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                    builder.buildPrepared(s, tick, player, target, hit, maxHit, report, Range.MELEE_REACH,
                            unseen, label, prepared);
                    IdleFacts.idleInventory(player, s.idle);
                    terrain.compute();
                    if (reach != null) reach.compute();
                    io.github.noncontextual.playerecho.brain.core.Prof.lap("host:build", buildStart);
                    probe.landing.predict(player, chunks, bottom);
                    if (fightWork != null) fightWork.run();
                    if (navWork != null) navWork.run();
                    long invGen = soldierFacts.inventoryFacts(s);
                    long gear = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                    maceProbe.fillItems(s.mace, player, player.getMainHandItem(), invGen, attackCharge);
                    io.github.noncontextual.playerecho.brain.core.Prof.lap("host:maceProbe", gear);
                    soldierFacts.localHostFacts(s);
                    soldierFacts.fillLeaderDistance(s);
                    long contract = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                    var contractFacts = u.combatScope.prepareContractFacts(s);
                    io.github.noncontextual.playerecho.brain.core.Prof.lap("workers:contractFacts", contract);
                    soldierFacts.ceremonyFacts(s, escrow);
                    if (blast) io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.draft(s, player, tick,
                            builder.threatDelay(s, target), u.noticeFov, blastEye);
                    long mates = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                    var candidates = mateJob == null ? null : mateJob.get();
                    io.github.noncontextual.playerecho.brain.core.Prof.lap("facts:mateCandidates", mates);
                    built = new StagedSnapshot(prepared, reach, terrain, invGen, mateEpoch, candidates, contractFacts);
                }

                @Override
                public void commit() {
                    commitSnapshot(s, tick, built);
                }
            };
        } finally {
            io.github.noncontextual.playerecho.brain.core.Prof.lapTag = null;
        }
    }

    record StagedSnapshot(SnapshotBuilder.Prepared prepared, Crosshair.ReachRead reach, SnapshotTerrain terrain,
                                  long invGen, int mateEpoch, List<Player> mates, CombatScope.ContractFacts contract) {}

    private void commitSnapshot(Snapshot s, long tick, StagedSnapshot built) {
        if (io.github.noncontextual.playerecho.brain.core.Prof.PROF_BY_NEED)
            io.github.noncontextual.playerecho.brain.core.Prof.lapTag = s.need == null ? "@-" : NEED_TAGS[s.need.ordinal()];
        try {
            var terrain = built.terrain();
            builder.finishGeometry(s, p, built.prepared());
            boolean validTerrain = terrain.valid(p);
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) {
                io.github.noncontextual.playerecho.brain.core.Prof.count(validTerrain && terrain.web != null ? "snapshotWeb:commit" : "snapshotWeb:recompute", 1);
                io.github.noncontextual.playerecho.brain.core.Prof.count(validTerrain && terrain.walls != null ? "snapshotWalls:commit" : "snapshotWalls:recompute", 1);
            }
            builder.flushDiagnostics();
            soldierFacts.afterThreats(s, tick, built, validTerrain ? terrain.web : null);
            long contract = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            u.combatScope.finishContractFacts(s, validTerrain ? terrain.walls : null, built.contract());
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:contractFacts", contract);
            endSoldierSnapshot(s, tick, built.contract());
        } finally {
            io.github.noncontextual.playerecho.brain.core.Prof.lapTag = null;
        }
    }

    private static final class SnapshotTerrain {
        private final net.minecraft.core.BlockPos feet, head;
        private final net.minecraft.server.level.ServerLevel world;
        private final io.github.noncontextual.playerecho.brain.mt.ChunkView chunks;
        private final long blocks = io.github.noncontextual.playerecho.brain.mt.Mt.blocks;
        private final boolean lava;
        private io.github.noncontextual.playerecho.brain.mech.WebProbe.Body web;
        private Integer walls;

        SnapshotTerrain(ServerPlayer player) {
            world = player.level();
            feet = player.blockPosition();
            head = head(player);
            lava = player.isInLava();
            chunks = io.github.noncontextual.playerecho.brain.mt.ChunkView.of(world);
            chunks.prefetchBox(feet.getX() - 1, feet.getZ() - 1, feet.getX() + 1, feet.getZ() + 1);
        }

        private static net.minecraft.core.BlockPos head(ServerPlayer player) {
            return net.minecraft.core.BlockPos.containing(player.getX(), player.getEyeY(), player.getZ());
        }

        void compute() {
            long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            try {
                web = io.github.noncontextual.playerecho.brain.mech.WebProbe.readBody(chunks, head, feet, lava);
                walls = CombatScope.walledSides(feet, chunks::emptyCollision);
            } catch (io.github.noncontextual.playerecho.brain.mt.MtAbort unavailable) {
                walls = null;
            } finally {
                io.github.noncontextual.playerecho.brain.core.Prof.lap("workers:snapshotTerrain", start);
            }
        }

        boolean valid(ServerPlayer player) {
            return WorldScope.same(player, world) && blocks == io.github.noncontextual.playerecho.brain.mt.Mt.blocks
                    && feet.equals(player.blockPosition()) && head.equals(head(player)) && lava == player.isInLava();
        }
    }

    /** 变化率测量（SnapChange，debug 类别 snap）：上一次决策的各组哈希 */
    private long[] chg;
    private boolean chgFirst = true;

    /**
     * 指令技能的宿主一侧：寻路服务绑这一 tick 的身体、segment 与赶路收尾（行军看路）；停顿按命令参数写进 Snapshot.idle
     * （Pause.of 一处判据，技能跑之前就定了，修 B4）；闲着的仪式就绪按它判
     */
    private void commandFacts(Snapshot s, long tick, CombatScope.ContractFacts contract) {
        commandNav.bind(p, this::segment, this::marchLook, this::fightWalkLook);
        var k = s.command;
        boolean commanded = k.anchor() != null && k.mode() != io.github.noncontextual.playerecho.brain.core.CommandMode.NONE
                && k.mode() != io.github.noncontextual.playerecho.brain.core.CommandMode.ATTACK;
        boolean portal = commanded && u.portalGate(p) != null;
        boolean ring = commanded && !s.targetFacts.defendOnly() && u.buildSites.ringSite(p, k.anchor()) && EndRing.job(p, p.level().getServer().getTickCount(), u.atomFails) != null;
        // 站在门格里：载体车道 portalExit 这一 tick 要出门，不闲逛（同改前出门那一 tick 不写停顿）
        var pause = io.github.noncontextual.playerecho.brain.skill.command.Pause.of(k, portal, ring || u.inPortalFrame(p));
        // 走不回首领身边、就地驻扎等着（命令层 cantReturn：爬不上去、远处回不来）：只站着环顾，不闲逛（docs/design/climb_back.md §2 WAIT，作者「等就看得出在等，不来回走」）
        if (pause == io.github.noncontextual.playerecho.brain.skill.command.Pause.WANDER && u.command.returnTries.cantReturn()) pause = io.github.noncontextual.playerecho.brain.skill.command.Pause.LOOK;
        s.idle.on = pause != io.github.noncontextual.playerecho.brain.skill.command.Pause.NONE;
        s.idle.lookOnly = pause == io.github.noncontextual.playerecho.brain.skill.command.Pause.LOOK;
        s.idle.spot = !s.idle.on ? null : s.idle.lookOnly ? s.self.pos : k.anchor();
        // 闲逛半径同改前（BotUnit.idleRadius：驻扎站格上给更小的，其余 NaN = 按习惯 regroup.followRadius）；命令参数的 radius 是跟随半径，不是闲逛半径
        s.idle.radius = contract == null ? u.holdSpot.idleRadius() : contract.idleRadius();
    }

    /*
     * 挂载角色（brain_model §9 N1 不一致率观测；§10 N2 门控开时 NEED 类不服务当前需要即不跑，门关时不改任何门与顺序）。依据：
     *   totemSwap / maceDefence / shieldReact / jumpReset   REFLEX       §1 规则 4、§4 反射层：图腾换手、防锤、见斧放盾、受击跳
     *   equipmentNormalizer                               POSTURE      装备不变量（副手 home、主手回武器），姿态 / 维持（N2 细则角色补全）
     *   eat (Sustain)                                     NEED{HEAL}   §5 回血技能
     *   retreatGap                                        NEED{AVOID, HEAL, SUPPLY} 步行后撤：避险 / 回血「拉开再吃」、补给「拉开再开盒」的兜底做法（v3_contracts §6 M5-A）
     *   shulkerRestock                                    NEED{SUPPLY} §9 supplyDue = 补给
     *   splashInvisibility                                POSTURE      续药 / 隐身维持（§10 第 4 条，N2 细则角色补全）
     *   followLift（士兵列 liftMount、锤列 maceLiftMount）  NEED{COMMAND} 跟随时飞上高处 [?起飞后属滑翔载体]
     *   descend                                           CARRIER      §1b 下落 / 滑翔载体，含虚空自救 [?自救部分属 REFLEX]
     *   bowlRefuge                                        CONSTRAINT   碗内站位（§10 第 3 条约束，N2 细则角色补全）
     *   escape（EscapeSlot）                               NEED{AVOID}  珍珠 / 风弹逃生
     *   portalExit                                        BACKGROUND   载体车道：出传送门（S2a，任何需要；出门那一 tick 持腿）
     *   postureKeep                                       BACKGROUND   姿态车道：预装弩、松开不该按着的右键、无目标收弩（S2a，任何需要；手空闲才做）
     *   fight（FightSlot：弩 / 等龙 / 游击 / 击退流 / 暴击流）  NEED{FIGHT}  打法挂载（S2b，原旧近战段的位置）
     *   endRing / portalFollow / follow / moveTo / regroup  NEED{COMMAND}（门边平台另服务 IDLE）指令技能，正式候选
     *   stand / wander                                    NEED{IDLE}   站住（起步 / 停顿 / 站门里）、漫步；补给盒回程 / 捡东西由那两个技能自调 NavPort
     *   idle                                              NEED{IDLE}
     *   engage / sprintHit:tail / keepRange / strafe / aimTrack  NEED{FIGHT} 打的技能与并行原子
     *   shieldUse / crossbowHold                          POSTURE      持盾、持弩待发（§10 第 4 条，N2 细则角色补全）
     *   composeDrive                                      BACKGROUND   §4 感知与注意：身体空闲时环顾、行军偏移 [?]
     *   loadout（两列，原锤列 maceLoadout）                 POSTURE      背包整理 / 应急拿武器（v3_contracts §9）
     *   锤列 engageSlot（逃生情境挂载 escapeSlotMount）     NEED{AVOID}  [?同一技能平时挂载记 FIGHT]
     *   锤列 engageSlot（平时挂载）                          NEED{FIGHT}
     *   锤列 airSmash                                     REFLEX       出锤反射常驻（fix-designs R5-1）
     *   锤列 airRecovery                                  CARRIER      空中回正 = 滑翔 / 下落载体的保命
     * [?] = 拿不准，待 N1 数据与复审
     */
    // N1 校准（11-04 need_observe 不一致表）：避险做法（珍珠 / 风弹拉开、碗站位）也服务回血（制造窗口，S2-1）；地面 / 锤兵交战在回血无窗口时
    // 照打（S2-1 A1）故服务 打+回血；吃除回血外也有战前吃附魔苹果（BUFF）故服务 回血+打；视角跟踪是注意力，归并行层；
    // 补给盒在低血时只取回血物（ShulkerRestock.calm 自带），故补给也服务回血（N2 门控开回归：低血补给取苹果 2 项）
    // 角色常量与登记在 SkillLayout（一张表）

    @Override
    public List<Mount> skills() {
        return wiring.mounts();
    }

    private enum Gaze implements IntentOwner {
        ORIENT;
        public Band band() { return Band.MAIN; }
        public int regOrder() { return Integer.MAX_VALUE; }
        public void denied(Intent intent) {}
    }

    @Override
    public void flush(IntentSink out) {
        super.flush(out);
        if (snap != null && !mobilityCommitted() && !EquipmentEscrow.held(p)) {
            Vec3 at = u.orient(snap);
            if (at != null) out.submit(Intent.of(Gaze.ORIENT).put(Channel.LOOK, u.memory.tracked(snap.tick) ? io.github.noncontextual.playerecho.brain.core.Aim.track(at, 0) : io.github.noncontextual.playerecho.brain.core.Aim.steady(at)));
        }
        if (snap != null && footwork != null && footwork.waitTick() == snap.tick)
            footwork.flushWait(snap.tick, mobilityCommitted(), out);
        long wt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        watchProgress();
        io.github.noncontextual.playerecho.brain.core.Prof.lap("flush:watch", wt);
        if (io.github.noncontextual.playerecho.brain.HolderProbe.ON) holderProbe();
    }

    public boolean mobilityCommitted() {
        return mace.busy() || mace.lift.active() || mace.recovery.active()
                || descend.active() || escape.busy() || pearlEscape.active() || webEscape.busy();
    }

    /**
     * 推进契约（x1 §4 第 4 步）：技能跑完后让注册表判卡死。每一次判定都打 [stall]（不只 debug：作者要的证据）并记失败记忆
     * （LEGS / CARRIER 各一条，键 = 所在方块）；硬结束后仍占着身体的，下一 tick 换新大脑
     */
    private void watchProgress() {
        if (snap == null || p == null || gates == null) return;
        var w = gates.watch(snap);
        for (var st : w.stalls()) {
            // 带上寻路器此刻在做什么（爬回去的阶段、垫柱 / 等待计时、路径），停挂的原因不用再开 debug 重跑
            int nt = p.level().getServer().getTickCount();
            ModLog.LOG.warn("[stall] {} {} held {} {} | column {} | {}", name(), st.skill(), st.resources(), st.ticks(), u.nav().columnDebug(), u.nav().pillarDebug(nt));
            int until = (int) (snap.tick + io.github.noncontextual.playerecho.brain.SkillGates.BENCH);
            for (SkillClaims.Resource r : st.resources())
                if (SkillClaims.BODY.contains(r)) u.atomFails.fail(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.valueOf(r.name()), st.block(), until);
        }
        if (w.stuck() != null) {
            ModLog.LOG.warn("[stall] {} {} still held after forceEnd, rebuilding brain", name(), w.stuck());
            rebuild = true;
        }
    }

    /** M0 探针：本决策 tick 的当前需要与 LEGS / CARRIER / LOOK 的持有技能、它服务什么（HolderProbe 汇总）；只读 */
    private void holderProbe() {
        if (snap == null || p == null || gates == null || snap.need == null) return;
        io.github.noncontextual.playerecho.brain.HolderProbe.unitTick();
        for (SkillClaims.Resource r : io.github.noncontextual.playerecho.brain.HolderProbe.RESOURCES) {
            String k = gates.holder(r);
            if (k != null) io.github.noncontextual.playerecho.brain.HolderProbe.hold(snap.need, r, k,
                    SkillClaims.HOST.equals(k) ? "host" : servedBy.getOrDefault(k, "?"));
        }
    }

    /** W4 idle watch：当前视图里持有 r 的技能键；大脑没建好为 ? */
    String holder(SkillClaims.Resource r) {
        if (gates == null) return "?";
        String k = gates.holder(r);
        return k == null ? "-" : k;
    }

    /** W4 idle watch：M0 赶路的用途与终点、当前计划、环形记录最新一行、上一次失败、交接中 */
    String m0Idle(long tick) {
        var plan = flightIntake.travel.intent.plan();
        var e = flightIntake.travel.intent.last();
        return (flightIntake.m0Purpose == null ? "-" : flightIntake.m0Purpose.name()) + (flightIntake.m0Dest == null ? "" : String.format(java.util.Locale.ROOT, "@%.0f,%.0f,%.0f", flightIntake.m0Dest.x(), flightIntake.m0Dest.y(), flightIntake.m0Dest.z()))
                + " plan=" + (plan == null ? "-" : plan.chosen().kind() + "/" + plan.chosen().detail())
                + " last=" + (e == null ? "-" : e.act() + ":" + (e.chosen() == null ? "-" : e.chosen()) + "@" + (tick - e.tick()) + "t" + (e.fail() == null ? "" : ":" + e.fail()))
                + " rej=" + flightIntake.travel.intent.lastFail() + (flightIntake.travel.yielded() ? " yielded" : "");
    }

    boolean observesMace() {
        return MacePack.LIVE.get(u.id) == mace;
    }

    void voidAbort() {
        if (descend.voidActive() && !mace.continuationActive()) {
            mace.slot.abort();
            if (observesMace()) escape.abort();
        }
    }

    /** 外部回读（鞘翅接网、俯冲交接）：当前视图里除这些技能键外有没有谁持有 r；大脑还没建好或没有快照时为假 */
    boolean holdsExcept(SkillClaims.Resource r, String... skills) {
        return gates != null && snap != null && p != null && gates.anyHolds(r, skills);
    }

    /** 锤列两个 Engage 挂载的分流键（门表事实 SLOT_SIT）：续做中保留开始时的值（fix-designs C4） */
    final io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.Sit slotSit = new io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.Sit();

    /** SkillClaims.Fact 的宿主读法（与表里 Fact.source 一一对应；锤战包内部的在 MacePack.gateFact） */
    boolean gateFact(SkillClaims.Fact f) {
        long t = snap.tick;
        return switch (f) {
            case BACKPACK -> HostFetch.of(p).busy();
            case SUSTAIN -> sustain.active(t) && !walkEat();
            case EAT_WALK -> sustain.active(t) && walkEat();
            case SUSTAIN_RAW -> sustain.active();
            case SUSTAIN_HEAL -> sustain.healing(t);
            case EAT_PENDING -> Sustain.feedPending(snap, eatProf);
            case RETREAT -> retreat.active(t);
            case RESTOCK -> restock.active();
            case RESTOCK_WORKING -> restock.working();
            case INVIS -> invisibility.active(t);
            case BUFF -> buff.active(t) || buffHeal.active(t);
            case HEAL_PENDING -> buffHeal.healPending(t);
            case MEND -> mend.active(t);
            case PICKUP -> pickup.active();
            case BOW -> bow.holding(t);
            case LIFT -> mace.lift.holdsBody();
            case LIFT_ACTIVE -> mace.lift.active();
            case LIFT_LAUNCHING -> mace.lift.launching();
            case LIFT_ROUTING -> mace.lift.routing();
            case LIFT_REVOKED -> mace.lift.revoked();
            case LIFT_CUT -> mace.lift.cutFalling();
            case CROSSING_LANDING_SAFE -> mace.lift.crossingLandingSafe(snap);
            case DESCEND -> descend.active();
            case DESCEND_VOID -> descend.voidActive();
            case DESCEND_RESCUE -> descend.rescuing();
            case ESCAPE -> escape.busy();
            case ESCAPE_WIND_LAUNCH -> escape.windLaunching();
            case PEARL -> pearlEscape.active();
            case SLOT -> mace.slot.busy();
            case SLOT_PREPARING -> mace.slot.preparing();
            case MACE_WEB -> maceDefence.web().busy();
            case SLOT_GROUND -> mace.slot.ground();
            case SLOT_APPROACH -> mace.slot.approach();
            case CHASE_CARRY -> mace.lift.chaseCarries(snap, u.habits.profile());
            case RECOVERY -> mace.recovery.active();
            case LOADOUT -> mace.loadout.active();
            case WEB -> webEscape.busy();
            case DOUSE -> douse.busy();
            case TOTEM -> totemSwap != null && totemSwap.swapping(t);
            case ON_GROUND -> snap.self.onGround;
            case GLIDING -> snap.self.gliding;
            case HAS_TARGET -> u.target != null;
            case VOID_FALL -> snap.descend.voidFall;
            case GLIDE_VOID -> snap.descend.glideVoid;
            case AIR_ENTRY -> snap.lift.airEntry;
            case RESCUE_NEEDED -> Descend.rescueNeeded(snap);
            case ESCAPE_SIT -> io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(snap);
            case SLOT_SIT -> slotSit.of(io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.continuing(mace.continuation(), mace.slot.busy()),
                    io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(snap));
            case ELYTRA_NET -> ElytraNet.active(p);
            case FOLLOWING -> follow.moving(t);
            case MOVING_TO -> moveTo.moving(t);
            case REGROUPING -> regroup.moving(t);
            case PORTAL_EXIT -> u.leavingPortal(p.level().getServer().getTickCount());
            case FIGHTING -> fight.holding(t);
            case CARRIES, CONT_ACTIVE, CONT_AIR, CONT_FOLLOW, CONT_DIRECT, TAKEOVER, LEDGER, ROUTE_FOLLOW, ROUTE_DESCEND -> mace.gateFact(f);
        };
    }

    void postureStep(IntentOwner owner) {
        if (snap != null && (TntCart.ID.equals(snap.primary) || TridentThrow.ID.equals(snap.primary)
                || mace.slot.chargingRiptide())) return;
        segment(() -> u.postureStep(p), owner);
    }

    /** 边走边吃的条件（Sustain.walkEat）：命令赶路这一 tick 或上一 tick 动过腿；门事实 SUSTAIN / EAT_WALK 与 Eat 跳过 EatMove 读同一处 */
    boolean walkEat() {
        long t = snap.tick;
        return Sustain.walkEat(follow != null && follow.moving(t) || moveTo != null && moveTo.moving(t) || regroup != null && regroup.moving(t), snap);
    }

    /**
     * compose 行军（AC-COMP-1，design/compose_4w_design.md §7 第 1 条）：寻路器这一 tick 看路不需要精确朝向时，命令段的 LOOK 降到 BASELINE −1
     * （ComposeDrive 的环顾在 BASELINE 0 压过它），按 W 换成看路方向的世界方向移动（输入层按本 tick 实际朝向量化成 WASD，转头时疾跑仍有前进分量）
     */
    private void marchLook(IntentOwner owner) {
        boolean free = u.marching && p != null && u.navLookFree(p.level().getServer().getTickCount());
        snap.host.marching = u.marching;
        snap.host.navLookFree = free;
        // The snapshot precedes command execution; also reject jumps/use just requested this tick.
        snap.self.travelGazeSafe &= pending.stream().noneMatch(it -> Boolean.TRUE.equals(it.get(Channel.JUMP))
                || Boolean.TRUE.equals(it.get(Channel.SNEAK)) || it.has(Channel.MOUSE_L) || it.has(Channel.MOUSE_R));
        float yaw = pendingLookYaw(owner);
        io.github.noncontextual.playerecho.brain.core.ReturnDefenceLook.apply(snap, pending, owner, yaw);
        if (!free || !io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive.on(u.habits.profile())) return;
        snap.host.navYaw = yaw;
        downgradeWalkLook(owner, yaw);
    }

    private void fightWalkLook(IntentOwner owner) {
        if (p == null) return;
        if (p.isInWater()) {
            var in = BotInput.of(p);
            var target = snap.target();
            if (!io.github.noncontextual.playerecho.brain.control.nav.SwimRule.canTrackOnFoot(
                    target != null && target.visible, p.isUnderWater(), p.isSwimming(), in.swimDriven,
                    in.swimSurfacing, in.airRescuing || in.swimEscapeAim != null)) return;
        }
        int now = p.level().getServer().getTickCount();
        if (u.nav().editing(now, 1) || u.nav().climbing(now) || u.nav().bridging(now)) return;
        downgradeWalkLook(owner, pendingLookYaw(owner));
    }

    private float pendingLookYaw(IntentOwner owner) {
        InputWriter.Look look = null;
        for (Intent it : pending) if (it.owner() == owner && it.channels().size() == 1 && it.get(Channel.LOOK) instanceof InputWriter.Look l) look = l;
        return look != null && look.look() ? look.yaw() : BotInput.of(p).yaw;
    }

    private void downgradeWalkLook(IntentOwner owner, float yaw) {
        for (Intent it : pending) {
            if (it.owner() != owner || it.channels().size() != 1) continue;
            if (it.has(Channel.LOOK) && it.subPriority() <= 0) it.band(Band.BASELINE).subPriority(-1);
            else if (it.get(Channel.MOVE_PLANAR) instanceof Move m && m.forward() > 0 && m.strafe() == 0) {
                double r = Math.toRadians(yaw);
                it.put(Channel.MOVE_PLANAR, new io.github.noncontextual.playerecho.brain.core.Steer(-Math.sin(r), Math.cos(r)));
            }
        }
    }

    /** 赶路里要不要飞、怎么飞：选手段、排航线、挑落点，写进快照的 lift 视图 */
    public final FlightIntake flightIntake = new FlightIntake(this);

    /** 把技能、打法和反射接成这名 Bot 的挂载表 */
    final SkillWiring wiring = new SkillWiring(this);

    /** 情境层阈值：读这名兵抽完的习惯（回血线每兵抽，§8.6），kitReach 现在固定为剑的 3.0 */
    @Override
    public SituationLayer.Thresholds thresholds() {
        ResolvedProfile h = u.habits.profile();
        var geometry = ContentRegistry.get().geometry;
        SituationLayer.Thresholds th = thresholdsCache;
        if (th != null && h == thresholdsProfile && h.revision() == thresholdsRevision && th.geo() == geometry) return th;
        th = new SituationLayer.Thresholds(h.required("retreatHp.enter"), h.required("retreatHp.exit"), h.required("healAt.enter"),
                h.required("healAt.exit"), (int) h.required("escapeExtraTrigger.hitsInRow"), Range.MELEE_REACH, geometry);
        thresholdsProfile = h;
        thresholdsRevision = h.revision();
        return thresholdsCache = th;
    }

    /** thresholds() 的缓存：同一档案对象、同一修订号、同一份几何表时结果不变 */
    private SituationLayer.Thresholds thresholdsCache;
    private ResolvedProfile thresholdsProfile;
    private long thresholdsRevision;

    private final List<io.github.noncontextual.playerecho.brain.core.Hearing.Sound> bursts = new ArrayList<>();
    long windAfter, aimRevision = -1;

    void resetPerception() {
        builder.memory(u.memory.params());
        builder.fromBehind(id -> u.target != null && u.target.getId() == id && u.memory.tracked(u.target.level().getServer().getTickCount())
                || p != null && io.github.noncontextual.playerecho.brain.data.Perfect.on(u.habits.profile()) && u.targets.overhead(p, id));
        windAfter = Long.MIN_VALUE;
    }

    private void beginBuild() {
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        u.begin(p, master, observesMace() && mace.busy(), mace.liftMeans());
        boolean perfect = io.github.noncontextual.playerecho.brain.data.Perfect.on(u.habits.profile());
        u.viewDelay.instant = perfect;
        attention.refractory(perfect ? 0 : refractory);
        long now = p.level().getServer().getTickCount();
        var wind = io.github.noncontextual.playerecho.brain.perception.HitCue.wind(p, u.vision,
                windAfter == Long.MIN_VALUE ? now - 1 : windAfter, bursts);
        windAfter = now;
        if (wind != null) builder.wind(now, wind);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:begin", pt);
        builder.dragonStrike(mace.netStrikeObservationNeeded(), u.incarnation);
        var hv = u.habits.profile();
        boolean renew = hv.required("invisibility.renew") > 0;
        builder.invisibility(renew ? hv.required("supply.invisValue") : 0, renew ? (int) hv.required("supply.invisKeep") : 0);
    }

    @Override
    void build(Snapshot s, long tick) {
        beginBuild();
        long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.inv(p);
        builder.build(s, tick, p, u.target, u.st.freshHit, u.st.maxHit, BotInput.of(p).report, Range.MELEE_REACH, u.unseenBelief(),
                u.targetLabelOnly());
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:build", pt);
        pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.threat(p, u, builder.threatDelay(s, u.target));
        // S6：hostileTo 对本队队员恒假（BotUnit.hostileTo 两支都先判 !teammate），威胁扫描改查不含本队的分队索引；-Dplayerecho.snapThreatTeams=false 回改前
        net.minecraft.world.scores.PlayerTeam ownTeam = THREAT_TEAMS ? TeamCache.team(p) : null;
        if (ownTeam != null && InvPrint.VERIFY) {
            var full = new java.util.ArrayList<Snapshot.ThreatView>();
            builder.threats(s, p, tick, u.target, e -> u.hostileTo(p, e), ownTeam, TeamCache.epoch(), TeamCache.LOOKUP);
            full.addAll(s.threats); full.addAll(s.groundThreats);
            int nt = s.threats.size();
            builder.threats(s, p, tick, u.target, e -> u.hostileTo(p, e));
            boolean same = nt == s.threats.size() && full.size() == s.threats.size() + s.groundThreats.size();
            for (int i = 0; same && i < full.size(); i++) {
                var a = full.get(i);
                var b = i < nt ? s.threats.get(i) : s.groundThreats.get(i - nt);
                same = a.id == b.id && a.frame == b.frame && a.visible == b.visible;
            }
            InvPrint.check("threats", same, p.getName().getString());
        } else builder.threats(s, p, tick, u.target, e -> u.hostileTo(p, e), ownTeam, TeamCache.epoch(), TeamCache.LOOKUP);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:threats", pt);
        soldierFacts.afterThreats(s, tick, null, null);
    }

    void observeBow(Snapshot s, long tick) {
        bowSight.bind(s, p, u, tick);
        if (bow != null) bow.observe(s, u.habits.profile());
    }

    /** 每 tick 写进快照的事实：连击、背包、仪式、准星、人群 */
    final SoldierFacts soldierFacts = new SoldierFacts(this);

    @Override
    LivingEntity target() {
        return u.target;
    }

    /** 4c：目标看不见时（走向估计位置、四处看）也不加跟踪漂移；F5 里看得到的当活动目标跟，否则它一动甩动就从头来（F5-1218） */
    @Override
    boolean steadyLook() {
        return u.target == null || !u.targetSeen() && !u.memory.tracked(p.level().getServer().getTickCount());
    }

    /** LOD：有到期事件（喊话到达、找喊话里的攻击者、归队停顿结束）的 tick 照常决策，绝对 tick 的期限不被降频拉长 */
    @Override
    boolean everyTick() {
        // 有锤的单位每 tick 决策（同 S2 的锤兵宿主）；交战分档另按 perTick + 锤的空战条件判（engage_tiers.md §7）
        return observesMace() || perTick();
    }

    /** everyTick 去掉「有锤」一条：托管、梯子路径、锤的起飞续航、到期事件、仪式车道、下高处、补给盒、爬梯 */
    boolean perTick() {
        if (p != null && EquipmentEscrow.held(p)) return true;
        if (u.nav().ladderControl(p)) return true;
        // 起飞、烟花出手和着陆换甲不能由只回填移动的 LOD 帧代替。
        if (mace != null && (mace.continuationActive() || mace.lift.active())) return true;
        if (p != null && u.calloutAnswer.dueAt(p.level().getServer().getTickCount())) return true;
        // 仪式车道在做背包活 / 等一次性动作的回报：每 tick 决策（降频时跨 tick 的事务过 STALE 被放弃，ceremony_v2 GameTest 11-06）
        if (ceremonyPosture != null && ceremonyPosture.everyTick()) return true;
        // 放网（design/web_play.md §8）：转头对面、右键、切回要每 tick
        if (webPlay != null && webPlay.active()) return true;
        return super.everyTick();
    }

    @Override
    boolean navBusy() {
        return u.nav().busy(p.level().getServer().getTickCount());
    }

    @Override
    public void write(List<Intent> granted) {
        // 撞墙松键（pvp_skills_0806 §4）：仲裁之后、写输入之前过滤近战中的前进键
        if (u.beds.sleeping() && p.isSleeping()) {
            BotInput.of(p).restore(base);
            return;
        }
        if (snap != null && (snap.inv.releasePrefetch || snap.inv.forgetLoan >= 0)) HostFetch.of(p).settle(snap.inv);
        if (snap != null) io.github.noncontextual.playerecho.brain.skill.melee.WallGuard.apply(snap, granted);
        BotInput.of(p).guard.holdY = io.github.noncontextual.playerecho.brain.skill.melee.WallGuard.holdY(snap, granted);
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.LEDGE.on) BotInput.of(p).guard.holdWhy = io.github.noncontextual.playerecho.brain.skill.melee.WallGuard.holdWhy(snap, granted);
        if (observesMace()) {
            String look = "-";
            for (Intent it : granted)
                if (it.has(Channel.LOOK)) look = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
            mace.lookOwner = look;
        }
        super.write(granted);
        mace.confirmVoidTakeover(granted);
    }

    /** 将军的弩射程比 LOD_TARGET 远；不按军衔分，士兵也按这个距离 */
    @Override
    double fullRateWithin() {
        return Math.max(LOD_TARGET, NullTuning.get().rangedShootWithin);
    }

    /** 交战分档（engage_tiers.md）：每兵的注意力状态、复用的事实与索引回调 */
    final io.github.noncontextual.playerecho.brain.core.Attention.State attnState = new io.github.noncontextual.playerecho.brain.core.Attention.State();
    final io.github.noncontextual.playerecho.brain.core.Attention.Facts attnFacts = new io.github.noncontextual.playerecho.brain.core.Attention.Facts();
    final java.util.function.Consumer<LivingEntity> attnScanner = e -> AttentionProbe.scanOne(this, e);

    @Override
    public io.github.noncontextual.playerecho.brain.core.Attention.Reason attention(long tick, int phase, boolean busy, boolean airSkill) {
        return AttentionProbe.probe(this, tick, phase, busy, airSkill);
    }

}
