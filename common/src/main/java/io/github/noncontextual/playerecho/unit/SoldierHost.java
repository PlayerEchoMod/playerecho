package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.move.CeilingCache;
import io.github.noncontextual.playerecho.move.ColumnClimb;
import io.github.noncontextual.playerecho.move.DescendChoice;
import io.github.noncontextual.playerecho.move.FlightPlanAdmission;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.GroundIntent;
import io.github.noncontextual.playerecho.move.LiftProbe;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.ShadowHost;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.move.TravelIntent;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.BrainHost;
import io.github.noncontextual.playerecho.brain.SkillClaims;
import io.github.noncontextual.playerecho.brain.SkillRegistry;
import io.github.noncontextual.playerecho.brain.SkillLayout;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.melee.AimTrack;
import io.github.noncontextual.playerecho.brain.skill.melee.Strafe;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.skill.idle.Idle;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.mobility.Descend;
import io.github.noncontextual.playerecho.brain.mech.DescendProbe;
import io.github.noncontextual.playerecho.brain.mech.LandingProbe;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import io.github.noncontextual.playerecho.brain.skill.TierTable;
import io.github.noncontextual.playerecho.brain.skill.melee.AxeBreak;
import io.github.noncontextual.playerecho.brain.skill.melee.Backstab;
import io.github.noncontextual.playerecho.brain.skill.melee.CritTiming;
import io.github.noncontextual.playerecho.brain.skill.melee.Crowd;
import io.github.noncontextual.playerecho.brain.skill.melee.HitBait;
import io.github.noncontextual.playerecho.brain.skill.melee.HitSelect;
import io.github.noncontextual.playerecho.brain.skill.melee.KbDisplacement;
import io.github.noncontextual.playerecho.brain.skill.melee.KeepRange;
import io.github.noncontextual.playerecho.brain.skill.melee.PCrit;
import io.github.noncontextual.playerecho.brain.skill.melee.TradeHit;
import io.github.noncontextual.playerecho.brain.skill.melee.PlainHit;
import io.github.noncontextual.playerecho.brain.skill.melee.ShieldUse;
import io.github.noncontextual.playerecho.brain.skill.melee.SprintHit;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.ranged.TridentThrow;
import io.github.noncontextual.playerecho.brain.skill.reflex.EquipmentNormalizer;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.brain.skill.reflex.OffhandSwap;
import io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact;
import io.github.noncontextual.playerecho.brain.skill.reflex.TotemSwap;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;

/**
 * 技能的 Minecraft 侧宿主（docs/SKILLS.md §11.4 C3）：技能调用 BotInput 的翻译函数，每段写下的输入转成 Intent，
 * 选格与鼠标动作一捆（同 tick 生效），其余通道各自一个 Intent（旧代码不声明它们之间的同 tick 约束）。
 * 各段顺序执行、后写覆盖先写，所以同一兵的 顺序执行段之间不经仲裁：后段写到的单通道顶掉前段的 Intent，
 * 选格 / 鼠标捆有通道重叠时合成一捆（动作按入队顺序拼接、鼠标值按拼接后的动作重算），段全部跑完由 flush 一次交出。所有段跑完后撤回旧代码的写入，
 * 由 InputWriter 只写仲裁分到的捆。
 * 子类决定包哪段旧代码（Soldier：BotUnit 三段），生命周期由所属注册表经 Life 提供。
 * C4 起已拆出的反射（TotemSwap、EquipmentNormalizer、JumpReset、ShieldReact）是纯 Java 技能；C5 起触及内近战也是（Soldier）。
 */
public abstract class SoldierHost implements UnitHost {
    public interface Observer {
        boolean trackSnapshots();
        long[] initialSnapshot();
        void snapshot(Snapshot snapshot, long[] previous, boolean first);
        Descend.Listener descent(java.util.function.Supplier<ServerPlayer> player);
        public void jrDrawn(ServerPlayer player, JumpReset.Outcome outcome);
        public void eatStarted(ServerPlayer player, Purpose purpose, float health, double distance);
        public void eatEnded(ServerPlayer player, Purpose purpose, Eat.Outcome outcome, float health, int left, int elapsed, double distance);
        public void eatHeld(ServerPlayer player, boolean moved);
        public void healTick(ServerPlayer player, boolean healing, float health, float absorption, int apples);
    }

    private static Observer observer;

    public static void wireObserver(Observer movementObserver) {
        observer = movementObserver;
    }

    /** 所属注册表（NullArmy / PlayerEcho）的生命周期；prepare 返回 DECIDE 前要调 bind */
    public interface Life {
        Prep prepare(UnitHost s);

        void fail(UnitHost s, RuntimeException ex);

        void warn(ServerPlayer leader, String message);
    }

    private static final EnumSet<BotInput.Kind> LEFT = EnumSet.of(BotInput.Kind.CLICK, BotInput.Kind.BLOCK, BotInput.Kind.OTHER);
    /** 无真人在此半径内、目标也不在 max(LOD_TARGET, 本兵射程) 内的兵按 LOD 降频决策（§2.5） */
    private static final double LOD_PLAYER = 64, LOD_TARGET = 16, GATE_NEAR = 5;

    final Life life;
    final SnapshotBuilder builder = new SnapshotBuilder();
    /** 本 tick 的快照 */
    public Snapshot snap;

    public Snapshot currentSnapshot() {
        return snap;
    }
    /** 本 tick 每个选格 / 鼠标捆带的原动作 */
    final Map<Intent, List<BotInput.Action>> queued = new IdentityHashMap<>();
    /** 本 tick 顺序执行段产出、还没交给仲裁器的 Intent */
    final List<Intent> pending = new ArrayList<>();
    public ServerPlayer p;
    Player master;
    /** release 之后、旧代码写入之前 */
    BotInput.Frame base;
    /** 上一次决策写入后的输入，LOD 回填用 */
    private BotInput.Frame last;
    /** 下高处（docs/DESCEND.md）：子类在 skills() 里建；感知由 probe 每 tick 写进快照 */
    public Descend descend;
    final DescendProbe probe = new DescendProbe();
    final io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge bowl = new io.github.noncontextual.playerecho.brain.skill.mobility.BowlRefuge();

    /** 普通近战只在触及内查准星，长矛另读手持物自己的攻击范围。 */
    static boolean meleeFacts(ServerPlayer p, BotUnit u, Snapshot.EnemyView e, Crosshair.ReachRead read,
                              SnapshotBuilder.Prepared prepared, boolean spear) {
        Boolean reach = !e.visible || read == null ? null : read.read(p, u.target);
        e.inReach = e.visible && (reach != null ? reach : BotInput.inReachSeen(p, u.target, Range.MELEE_REACH));
        var outline = e.inReach && BotInput.XHAIR_ONCE && prepared != null ? prepared.outline(p) : null;
        var hit = e.inReach || spear && e.visible
                ? (outline == null ? BotInput.crosshair(p) : BotInput.crosshairFromOutline(p, outline)) : null;
        boolean on = hit != null && (BotInput.XHAIR_ONCE ? BotInput.owns(hit, u.target) : BotInput.aimsAt(p, u.target));
        if (hit != null && InvPrint.VERIFY) InvPrint.check("hostCrosshair",
                Crosshair.sameHit(hit, BotInput.crosshair(p)) && on == BotInput.aimsAt(p, u.target), p.getName().getString());
        e.crosshair = e.inReach && on;
        e.allyInCrosshair = hit != null && !on && u.allyUnder(p, hit);
        var under = e.inReach && !on ? hit : null;
        e.crosshairEnemyId = under == null ? -1 : u.enemyUnder(p, under);
        e.enemyInCrosshair = e.crosshairEnemyId >= 0;
        e.clearTicks = under == null ? 0 : BotInput.clearBefore(p, under, u.target);
        return on;
    }

    SoldierHost(Life life) {
        this.life = life;
    }

    public void bind(ServerPlayer p, Player master) {
        this.p = p;
        this.master = master;
    }

    @Override
    public String name() {
        return p == null ? "?" : p.getName().getString();
    }

    @Override
    public Prep prepare() {
        return life.prepare(this);
    }

    @Override
    public void fail(RuntimeException ex) {
        life.fail(this, ex);
    }

    @Override
    public void snapshot(Snapshot s, long tick) {
        beginSnapshot(s);
        build(s, tick);
        endSnapshot(s);
    }

    final void beginSnapshot(Snapshot s) {
        queued.clear();
        pending.clear();
        base = BotInput.of(p).frame();
        snap = s;
        s.fight.reset();
        s.host.reset();
        if (io.github.noncontextual.playerecho.brain.core.Prof.PROF_BY_NEED) io.github.noncontextual.playerecho.brain.core.Prof.lapTag = s.need == null ? "@-" : NEED_TAGS[s.need.ordinal()];
    }

    final void endSnapshot(Snapshot s) {
        if (!(this instanceof Soldier soldier)) return;
        long ct = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        soldier.unit().finishContractFacts(s, null, soldier.unit().prepareContractFacts(s));
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:contractFacts", ct);
    }

    private static final String[] NEED_TAGS = java.util.Arrays.stream(io.github.noncontextual.playerecho.brain.core.Need.values()).map(n -> "@" + n.name()).toArray(String[]::new);

    /** 跑旧代码里不写输入的开头部分，再建快照 */
    abstract void build(Snapshot s, long tick);

    /** 上次决策时的目标（实体，不是快照） */
    abstract LivingEntity target();

    /** 旧路径写的视角没有要跟的目标（看路、环顾）：AimModel 不加跟踪漂移 */
    boolean steadyLook() {
        return target() == null;
    }

    /** 目标在此距离内始终每 tick 决策 */
    abstract double fullRateWithin();

    /**
     * BotUnit 士兵、将军：Sustain（C6 回血 / 进食）→ portalExit / postureKeep（S2a：出门、手上姿态，任何需要）→ fight（S2b：FIGHT 打法挂载，原旧近战段的位置）
     * → 指令技能 → 读打法阶段的技能。
     * 换副手（TotemSwap + EquipmentNormalizer）排在最前，跳跃卸力、见斧放盾、C5 近战（MainSlot、疾跑尾段、Strafe、ShieldUse、AimTrack）排在 fight 之后（要读打法写的 Snapshot.fight）。
     * 战斗抽签全部用这名兵自己的 rng（docs/SKILLS.md §11.4 C5）；习惯读出兵时抽好的档案（§8.6）。
     */
    public static final class Soldier extends SoldierHost {
        private int comboHits;
        private long lastComboHit = Long.MIN_VALUE / 2;
        /**
         * 锤战技能包（一套大脑 S5，design/one_brain.md §2）：所有单位都挂，锤战独有的技能按"背包里有锤"过滤；反射、基线、进食、下高处、逃生、近战段、
         * 命令段、地面近战组每样一个实例，门取两边语义的并集（锤战那一侧的条件只在有锤时起作用）
         */
        public final MacePack mace;
        /** 门（design/x1_registry_n3.md §8）：skills() 建挂载时建，技能的手门、挂载门、近战段的 sustained、外部回读都问它 */
        io.github.noncontextual.playerecho.brain.SkillGates gates;
        /** M0 探针（HolderProbe，debug 类别 m0）：视图：持有技能键 → 它服务的需要 / 角色；探针关时为空 */
        private java.util.Map<String, String> servedBy = java.util.Map.of();
        private TotemSwap totemSwap;

        private final BotUnit u;
        private final BowSight bowSight = new BowSight();
        /** 指令技能 / 补给回程 / 捡东西的寻路服务（每兵一份，每 tick 建完快照后 bind） */
        private final NavService commandNav;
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
        private io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.Checkpoint supplyCheckpoint;
        /** 4g 珍珠拉开再吃（AC-PE-1）；GameTest 读计数 */
        public io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape pearlEscape;
        /** 被网困住三选一（0.8.6 第 6 项，替换原 WebCut 挂载）；GameTest 读计数 */
        public io.github.noncontextual.playerecho.brain.skill.escape.WebEscape webEscape;
        /** 逃生决策（S4，design/one_brain.md §3）：没锤 = pearlEscape，有锤 = 风弹珍珠 / 风弹长矛；两组共用这一个挂载 */
        public io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot escape;
        private final io.github.noncontextual.playerecho.brain.mech.MaceProbe maceProbe = new io.github.noncontextual.playerecho.brain.mech.MaceProbe();
        /** 背包指纹（S1）与按它缓存的选择器扫描：0–2 快捷栏 #heal / #heal.enchanted / #food，3–5 背包主区同三项，6 胸甲或快捷栏有鞘翅 / 风弹 */
        private final InvPrint invPrint = new InvPrint();
        static final boolean THREAT_TEAMS = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapThreatTeams"));
        private static final int SCAN = 7;
        private final int[] scan = new int[SCAN];
        private long scanGen = -1;

        /** 改前 build 里的选择器扫描与柱扫描判据的物品两项，逐字搬来 */
        private static void scanInv(int[] out, ServerPlayer p) {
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
        private final io.github.noncontextual.playerecho.brain.mech.ArmorProbe armorProbe = new io.github.noncontextual.playerecho.brain.mech.ArmorProbe();
        public io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence maceDefence;
        public io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence blastDefence;
        public io.github.noncontextual.playerecho.brain.skill.web.WebPlay webPlay;
        public io.github.noncontextual.playerecho.brain.skill.web.WebGap webGap;
        private final io.github.noncontextual.playerecho.brain.skill.web.WebPlay.Listener webLog = new io.github.noncontextual.playerecho.brain.skill.web.WebPlay.Listener() {
            public void started(long t, String use, int x, int y, int z, int land) {
                if (InputSession.debug && p != null) ModLog.LOG.info("[webplay] {} start {} at {},{},{} land {}", p.getName().getString(), use, x, y, z, land);
            }
            public void ended(long t, String use, boolean placed, String why, int x, int y, int z) {
                if (InputSession.debug && p != null) ModLog.LOG.info("[webplay] {} end {} placed={} {} at {},{},{}", p.getName().getString(), use, placed, why, x, y, z);
            }
        };
        /** 防爆感知：视线缓存与暴露度回调（每兵一份） */
        private final io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.Eye blastEye = new io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.Eye();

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
            return u.spec != null && u.spec.placement().account() != null ? u.spec.placement().account() : u.rank.key;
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
        private final io.github.noncontextual.playerecho.brain.core.AttentionQueue attention = new io.github.noncontextual.playerecho.brain.core.AttentionQueue();

        Soldier(BotUnit u, Life life) {
            super(life);
            this.u = u;
            this.commandNav = new NavService(u);
            builder.delay(u.viewDelay, u.perceptionRng, u.vision);
            resetPerception();
            var reactDef = io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().skill("reaction");
            attention.refractory((int) Math.round(io.github.noncontextual.playerecho.brain.skill.TierLerp.at(t -> reactDef.tier(String.valueOf(t)),
                    u.habits.profile().required("tier.reaction")).need("refractory")));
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
            if (u.nav() != null) u.nav().clearCoarse();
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

        private void endSoldierSnapshot(Snapshot s, long tick, BotUnit.ContractFacts contract) {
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
                var reach = unseen != null || label ? null : BotInput.prepareReach(player, target, Range.MELEE_REACH);
                var terrain = new SnapshotTerrain(player);
                var chunks = LandingProbe.prepare(player, prepared.climbing());
                var fightWork = commandNav.publishFight(player, target, tick, s);
                var navWork = u.nav().prepareDraft(player, target, commandNav::fightDestination);
                double bottom = chunks == null ? Double.NaN : VoidZones.bottom(player.level(), player.getX(), player.getZ());
                boolean escrow = EquipmentEscrow.held(player);
                float attackCharge = player.getAttackStrengthScale(0);
                var mateJob = u.prepareMateCandidates(player);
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
                        long invGen = inventoryFacts(s);
                        long gear = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                        maceProbe.fillItems(s.mace, player, player.getMainHandItem(), invGen, attackCharge);
                        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:maceProbe", gear);
                        localHostFacts(s);
                        fillLeaderDistance(s);
                        long contract = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                        var contractFacts = u.prepareContractFacts(s);
                        io.github.noncontextual.playerecho.brain.core.Prof.lap("workers:contractFacts", contract);
                        ceremonyFacts(s, escrow);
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

        private record StagedSnapshot(SnapshotBuilder.Prepared prepared, Crosshair.ReachRead reach, SnapshotTerrain terrain,
                                      long invGen, int mateEpoch, List<Player> mates, BotUnit.ContractFacts contract) {}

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
                afterThreats(s, tick, built, validTerrain ? terrain.web : null);
                long contract = io.github.noncontextual.playerecho.brain.core.Prof.t0();
                u.finishContractFacts(s, validTerrain ? terrain.walls : null, built.contract());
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
                    walls = BotUnit.walledSides(feet, chunks::emptyCollision);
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
        private void commandFacts(Snapshot s, long tick, BotUnit.ContractFacts contract) {
            commandNav.bind(p, this::segment, this::marchLook, this::fightWalkLook);
            var k = s.command;
            boolean commanded = k.anchor() != null && k.mode() != io.github.noncontextual.playerecho.brain.core.CommandMode.NONE
                    && k.mode() != io.github.noncontextual.playerecho.brain.core.CommandMode.ATTACK;
            boolean portal = commanded && u.portalGate(p) != null;
            boolean ring = commanded && !s.targetFacts.defendOnly() && u.ringSite(p, k.anchor()) && EndRing.job(p, p.level().getServer().getTickCount(), u.atomFails) != null;
            // 站在门格里：载体车道 portalExit 这一 tick 要出门，不闲逛（同改前出门那一 tick 不写停顿）
            var pause = io.github.noncontextual.playerecho.brain.skill.command.Pause.of(k, portal, ring || u.inPortalFrame(p));
            // 走不回首领身边、就地驻扎等着（命令层 cantReturn：爬不上去、远处回不来）：只站着环顾，不闲逛（docs/design/climb_back.md §2 WAIT，作者「等就看得出在等，不来回走」）
            if (pause == io.github.noncontextual.playerecho.brain.skill.command.Pause.WANDER && u.command.cantReturn()) pause = io.github.noncontextual.playerecho.brain.skill.command.Pause.LOOK;
            s.idle.on = pause != io.github.noncontextual.playerecho.brain.skill.command.Pause.NONE;
            s.idle.lookOnly = pause == io.github.noncontextual.playerecho.brain.skill.command.Pause.LOOK;
            s.idle.spot = !s.idle.on ? null : s.idle.lookOnly ? s.self.pos : k.anchor();
            // 闲逛半径同改前（BotUnit.idleRadius：驻扎站格上给更小的，其余 NaN = 按习惯 regroup.followRadius）；命令参数的 radius 是跟随半径，不是闲逛半径
            s.idle.radius = contract == null ? u.idleRadius() : contract.idleRadius();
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
            ContentRegistry reg = ContentRegistry.get();
            ResolvedProfile prof = u.habits.profile();
            // B1b：瞄准误差由 AimModel 给，出手技能只取 共用段的外推（白噪声宽度置 0，§3.7.3）
            ProfParams aim = noNoise(reg.skill("aim").shared());
            // 五个主力技巧按本兵的档挂（I6，TechniqueMounts；值为 null = 显式档 0 不会）
            var tech = io.github.noncontextual.playerecho.brain.skill.TechniqueMounts.of(reg, prof);
            // B1a：换副手的反应 = 本兵的判断性反应（§3.7.4）
            OffhandSwap swap = new OffhandSwap(u.judge);
            sprint = new SprintHit(aim, tiers(reg, "sprintHit"));
            // 1b 技巧：档读本兵的 tier.<id>（§8.6），各档参数取技能 JSON；触发记进本兵的 Triggers
            var log = u.triggers;
            var engageCands = List.of(
                    // 五个主力技巧接本兵的档（I6，tier_table_mapping）：挂载时按 tier.<基本功> 取档表那一格（含小数插值）
                    new MainSlot.Candidate("critTiming", crit = new CritTiming(aim), tech.get("critTiming")),
                    new MainSlot.Candidate("sprintHit", sprint, tech.get("sprintHit")),
                    new MainSlot.Candidate("plainHit", new PlainHit(aim), reg.skill("plainHit").shared()),
                    new MainSlot.Candidate("axeBreak", new AxeBreak(aim, tiers(reg, "axeBreak"), log, tiers(reg, "reaction")), reg.skill("axeBreak").shared()),
                    new MainSlot.Candidate("hitSelect", new HitSelect(aim, tiers(reg, "hitSelect"), log, sprint), null),
                    // 机会候选按这个顺序问：同 tick 都出现时先问挨打还手（sword_092 D2）
                    new MainSlot.Candidate("tradeHit", new TradeHit(aim, tiers(reg, "tradeHit"), log, sprint), null),
                    new MainSlot.Candidate("pCrit", new PCrit(aim, tiers(reg, "pCrit"), log, sprint), null),
                    new MainSlot.Candidate("backstab", new Backstab(aim, tiers(reg, "backstab"), log, sprint), null),
                    new MainSlot.Candidate("kbDisplacement", new KbDisplacement(aim, tiers(reg, "kbDisplacement"), log, sprint), null),
                    new MainSlot.Candidate("hitBait", new HitBait(aim, tiers(reg, "hitBait"), log, sprint), null));
            // 近战出手技能共用一份"下一击"（疾跑重置档 3 按真正的下一击截，第 6 步审计 #4）
            var nextHit = new io.github.noncontextual.playerecho.brain.skill.melee.NextHit();
            long ms = u.id.getMostSignificantBits() * 31 + u.id.getLeastSignificantBits();
            footwork = new io.github.noncontextual.playerecho.brain.skill.melee.Footwork(u.sideRng, Rng.seeded(ms ^ 0x57414954L)).ceiling(ceiling = new CeilingCache(() -> p));
            // 0.9.3 F4：剑切破甲锤的切回状态同样每兵一份（跳劈 / 疾跑一击切过去，主技能槽下一 tick 切回）
            var breachSwap = new io.github.noncontextual.playerecho.brain.skill.melee.BreachSwap();
            for (var k : engageCands) if (k.skill() instanceof io.github.noncontextual.playerecho.brain.skill.melee.MeleeSkill m) m.share(nextHit).footwork(footwork).breach(breachSwap);
            strafe.footwork(footwork);
            engage = new MainSlot("engage", "engage", engageCands, prof, s -> s.fight.engage(), log).draftSelection();
            ProfParams shield = tech.get("shieldUse");
            // 后退方向看本 tick 的地形（RetreatDir，first_principles_1104 D1）：边吃边退与残血拉开共用
            java.util.function.Supplier<io.github.noncontextual.playerecho.brain.control.nav.BlockGrid> grid = () -> p == null ? null : new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
            sustain = new Sustain(sustainLog, grid, this::walkEat);
            retreat = new io.github.noncontextual.playerecho.brain.skill.sustain.RetreatGap(grid);
            // S2c §2.4
            Rng recoveryRng = Rng.seeded(ms);
            Rng smashRng = Rng.seeded(ms ^ 0x534D415348L);
            Rng slotRng = Rng.seeded(ms ^ 0x534C4F54L);
            Rng diveRng = Rng.seeded(ms ^ 0x44495645L);
            mace.create(u.judge, diveRng);
            // 锤战那一侧的两项只在有锤时起作用：滑翔顺路锤砸的钩子（钩子会抽签，没锤时不问它，免得动士兵的随机流）、
            // 关失足自救（锤兵腾空下落是正常打法，空中由 AirRecovery 管）
            // design/item_categories.md §3
            descend = new Descend(tiers(reg, "descend"), observer.descent(() -> p), new Descend.DiveHook(){
                public boolean dive(Snapshot q){return q.mace.mace >= 0 && mace.hook.dive(q);}
                public boolean pending(Snapshot q){return q.mace.mace >= 0 && mace.hook.pending(q);}
            }).stageChest(() -> true)
                    .rescues(() -> !mace.airMacro())
                    // 2b：空中恢复两视图都挂（鞘翅或风弹）；它有物品可用时失足自救不选鞘翅、风弹（AI 助手 11-05：两样都归空中恢复），珍珠 / 水 / 方块 / 转向仍归下高处
                    .rescueYieldsToAirRecovery(SkillClaims.Item.AIR_RECOVERY_GEAR.has)
                    // 赶路下高处的做法按赶路的同一个效用选（o11_decision_registry #44）
                    .chooser(descendChoice);
            pearlEscape = new io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape(new io.github.noncontextual.playerecho.brain.skill.escape.WindPearlEscape(
                    q -> q.mace.wind, q -> q.mace.pearl, q -> q.mace.height(q.self.pos.y()), new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p),
                    prof.num("escape.pearlDist", io.github.noncontextual.playerecho.brain.skill.escape.PearlPlan.DEFAULT_DIST))
                    .soldier());
            // 放网（design/web_play.md）：放块的准星与可放性问宿主（WebPlaceProbe）；打中之后网落点是反射挂载，用网拉开是拉开做法之一（兜底层 0）
            WebPlaceProbe webProbe = new WebPlaceProbe(() -> p);
            webPlay = new io.github.noncontextual.playerecho.brain.skill.web.WebPlay(webProbe, grid, tiers(reg, "webPlay"), webLog);
            webGap = new io.github.noncontextual.playerecho.brain.skill.web.WebGap(webProbe, tiers(reg, "webPlay")).listener(webLog);
            // 拉开做法的宿主（v3_contracts §6 M5-A）：士兵珍珠、锤用法两项与直飞（MacePack.attach 接）、疾跑击退（不耗道具，兜底层 1）、出一手开窗口（只回血，兜底层 3，D4）、
            // 用网拉开（兜底层 0，排在最后）
            ProfParams eat = reg.skill("eat").shared();
            escape = new io.github.noncontextual.playerecho.brain.skill.escape.EscapeSlot(pearlEscape, mace::carries)
                    .knock(new io.github.noncontextual.playerecho.brain.skill.escape.SprintKnockbackGap(grid))
                    .hit(new io.github.noncontextual.playerecho.brain.skill.sustain.HitGap(grid, eat))
                    .web(webGap);
            maceDefence = new io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence(u.judge, a -> {
                BotInput in = p == null ? null : BotInput.of(p);
                return in != null && in.aim != null ? in.aim.turnTicks(a) : 3;
            }, tiers(reg, "maceDefence"), prof, null);
            blastDefence = new io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence(u.judge, a -> {
                BotInput in = p == null ? null : BotInput.of(p);
                return in != null && in.aim != null ? in.aim.turnTicks(a) : 3;
            }, tiers(reg, "blastDefence"), grid, null).place(webProbe);
            // 逃生决策体内的两道手门（锤用法 / 直飞候选）与空中恢复的开始门问注册表（X1 第 3+5 步，design §8）；gates 在下面建挂载时建，技能只在 tick 里问
            mace.attach(descend, sustain, idle, escape, maceDefence, () -> gates.open("escape#mace"), () -> gates.open("escape#flight"),
                    () -> gates.open("recovery"));
            // 手 / 背包门（原 H1–H6 六份手写）：按声明推导（资源空闲 ∧ when，打断表的挂起），当前视图里这一条的门
            BooleanSupplier restockHands = () -> gates.open("restock");
            restock = new io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock(restockHands,
                    prof.required("supply.recoverRange"), (int) Math.round(prof.required("supply.abandonPatience")));
            // 补给盒回程 / 捡远处的东西：技能自己调 NavPort
            restock.nav(commandNav);
            // 补给被近敌挡着时步行后撤先拉开（R_RETREAT）
            retreat.supply(restock);
            // 同一情境下高机动拉开：士兵珍珠为补给扔一发甩开同速疾跑的围攻（逃生挂载 R_RETREAT，补给下先于步行后撤）
            pearlEscape.supply(restock);
            if (supplyCheckpoint != null) { restock.restore(supplyCheckpoint); supplyCheckpoint = null; }
            BooleanSupplier invisHands = () -> gates.open("invisibility");
            invisibility = new io.github.noncontextual.playerecho.brain.skill.sustain.SplashInvisibility(invisHands, (at, cause) -> {
                if (InputSession.debug && p != null) ModLog.LOG.info("[splash] {} wait {} at {}", p.getName().getString(), cause, at);
            });
            // 增益药（§1）：避险时不开始丢（P2-34，原 BuffSplash.pick 写死，现为声明的 when = !ESCAPE_SIT，M5-A 起读需要层），逃生开始时让路（打断表）。
            // 治疗药那一份是回血需要的做法（M5-A，挂载 buffHeal）：被选中才丢；两份抢同一只手，另一份取药 / 瞄准时不开始
            BooleanSupplier buffHands = () -> gates.open("buff");
            var buffParams = io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash.Params.of(reg.skill("buffSplash").json);
            buff = new io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash(buffHands, buffParams).withoutHeal();
            buffHeal = new io.github.noncontextual.playerecho.brain.skill.sustain.BuffSplash(() -> gates.open("buffHeal"), buffParams).healOnly();
            buff.peer(buffHeal);
            // 捡掉落物（S3-2 D6）：手空着、补给盒没在干活（when）
            BooleanSupplier pickupHands = () -> gates.open("pickup");
            pickup = new io.github.noncontextual.playerecho.brain.skill.sustain.PickupNeeded(pickupHands,
                    io.github.noncontextual.playerecho.brain.data.PickupRequests.Params.of(reg.skill("pickupNeeded").json));
            pickup.nav(commandNav);
            pickup.ceiling((x, y, z) -> ceiling == null ? Double.POSITIVE_INFINITY : ceiling.at(x, y, z));
            // 经验修补（pvp_skills_0806 §3）：手 / 背包被谁占着都不修；近处有敌人由技能自己让给近战
            BooleanSupplier mendHands = () -> gates.open("mend");
            mend = new io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair(mendHands, grid,
                    io.github.noncontextual.playerecho.brain.skill.sustain.MendRepair.Params.of(reg.skill("mendRepair").json), (at, cause) -> {
                if (InputSession.debug && p != null) ModLog.LOG.info("[mend] {} wait {} at {}", p.getName().getString(), cause, at);
            });
            // 0.8.6 弓：7 格外站住 / 停下拉弓时接管移动、视角、快捷栏与右键（旧近战段这些 tick 不跑）；补给、进食、拉开、下高处、逃生、喷药、捡东西在跑时不进
            bow = new io.github.noncontextual.playerecho.brain.skill.ranged.BowShot(tiers(reg, "bowShot"));
            // 每样技能一个实例；挂载由 SkillLayout 一张表登记（注册位置 = 同 band 的仲裁顺序与 tick 顺序），有锤 / 没锤两个视图各出一份挂载、门互斥
            TotemSwap totem = totemSwap = new TotemSwap(swap);
            EquipmentNormalizer normalizer = new EquipmentNormalizer(swap);
            // FIGHT 打法（s2_design S2b，取代旧近战段）：共用接近原子经寻路服务的 FightPort 一侧走（不带行军收尾）；弓的追射、锤打法地面组也接它。
            // 游击后撤按键提到 COMMAND 档（原命令段 band）：只改这名 owner 本 tick 已交的意图
            approach = new io.github.noncontextual.playerecho.brain.skill.style.Approach(commandNav);
            commandNav.raise((owner, band) -> { for (Intent it : pending) if (it.owner() == owner) it.band(band); });
            fight = io.github.noncontextual.playerecho.brain.skill.style.FightSlot.of(approach, footwork);
            bow.approach(approach);
            mace.slot.approach(approach);
            // 被网困住三选一（vexbot_reference §2.4，0.8.6 第 6 项）：替换原 WebCut 挂载（同 ESCAPE band、同注册位置、同 POSTURE 角色）。砍网仍是
            // Navigator.cutWeb 经 顺序执行段；目标在触及内时照打不脱困（D2）；三选一的抽签用自己一条流（只在被网住时抽，不动士兵流）
            var webTerrain = new io.github.noncontextual.playerecho.brain.mech.PearlTerrain(() -> p);
            var webParams = io.github.noncontextual.playerecho.brain.skill.escape.WebEscape.Params.of(reg.skill("webEscape").json);
            var cart = new TntCart(tiers(reg, TntCart.ID), new CartProbe(() -> p, u, webProbe)).approach(approach);
            maceDefence.web(new io.github.noncontextual.playerecho.brain.skill.reflex.MaceWeb(webProbe, grid, webTerrain, cart, webParams, prof, reg.skill("maceDefence").json));
            webEscape = new io.github.noncontextual.playerecho.brain.skill.escape.WebEscape(owner -> {
                boolean[] cutting = {false};
                segment(() -> cutting[0] = u.nav().webCut(p), owner);
                return cutting[0];
            }, () -> u.target != null && BotInput.inReachSeen(p, u.target, Range.MELEE_REACH), webTerrain, webParams, (t, what) -> {
                if (InputSession.debug && p != null) ModLog.LOG.info("[web] {} {}", p.getName().getString(), what);
            });
            webEscape.selfNet(() -> maceDefence.choice() == io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence.Choice.WEB);
            Rng webRng = Rng.seeded(ms ^ io.github.noncontextual.playerecho.brain.assign.WebEscapeDraw.SEED);
            JumpReset jumpReset = new JumpReset().listener(jrLog);
            // 防连击只向逃生挂载申请「要逃」，做法由它在士兵珍珠 / 风弹珍珠 / 风弹长矛里按偏好 × 档抽（作者 11-06；两视图同一条路）
            comboBreak = new io.github.noncontextual.playerecho.brain.skill.reflex.ComboBreak(escape::comboRequest);
            ProfParams combo = reg.skill("comboBreak").tier("3");
            KeepRange keepRange = new KeepRange(tiers(reg, "keepRange"), log).footwork(footwork);
            AimTrack aimTrack = new AimTrack();
            // 两列共用同一个实例（锤列也挂盾的使用，S3-2 D5；门互斥，同一时刻只有一列在跑）
            ShieldReact shieldReact = new ShieldReact();
            ShieldUse shieldUse = new ShieldUse(u.shieldRng);
            // 载体 / 姿态车道（S2a）：出门与手上姿态从旧近战段搬出，按键仍由宿主写（经 segment 交意图）；姿态的手门问注册表（HANDS 空闲）
            var portalExit = new io.github.noncontextual.playerecho.brain.skill.mobility.PortalExit(o -> {
                boolean[] leaving = {false};
                segment(() -> leaving[0] = u.portalExit(p), o);
                return leaving[0];
            });
            var postureKeep = new io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep(() -> gates.open("postureKeep"), this::postureStep);
            var crossbow = new io.github.noncontextual.playerecho.brain.skill.ranged.CrossbowHold();
            var compose = new io.github.noncontextual.playerecho.brain.skill.idle.ComposeDrive();
            ProfParams totemTier = reg.skill("totemSwap").shared();
            eatProf = eat;
            var maceHabit = mace.habits.profile();
            // S2c §2.2
            gates = new io.github.noncontextual.playerecho.brain.SkillGates(this::gateFact)
                    .prepare("lift", mace::prepareMounts)
                    .prepare("escape", mace::prepareMounts).prepare("escape", this::voidAbort)
                    .prepare("engageSlot", mace::prepareMounts).prepare("engageSlot", this::voidAbort)
                    .prepare("engageSlotEscape", mace::prepareMounts).prepare("engageSlotEscape", this::voidAbort)
                    .onAbandon("escape", escape::abort).onAbandon("engageSlot", mace.slot::abort).onAbandon("engageSlotEscape", mace.slot::abort)
                    .check();
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.CLAIM.on)
                gates.preemptLog((holder, by, fate) -> io.github.noncontextual.playerecho.brain.core.ClaimCensus.preempt(name(), snap == null ? -1 : snap.tick, holder, by, fate));
            java.util.Map<String, io.github.noncontextual.playerecho.brain.skill.Skill> skillParts = new java.util.HashMap<>();
            skillParts.put("escape", escape); skillParts.put("totem", totem); skillParts.put("maceDefence", maceDefence); skillParts.put("normalizer", normalizer);
            skillParts.put("portalExit", portalExit); skillParts.put("postureKeep", postureKeep); skillParts.put("loadout", mace.loadout); skillParts.put("descend", descend); skillParts.put("bowl", bowl);
            skillParts.put("smash", mace.smash); skillParts.put("recovery", mace.recovery); skillParts.put("slot", mace.slot); skillParts.put("buff", buff);
            skillParts.put("sustain", sustain); skillParts.put("retreat", retreat); skillParts.put("restock", restock); skillParts.put("invisibility", invisibility);
            skillParts.put("lift", mace.lift); skillParts.put("bow", bow); skillParts.put("fight", fight); skillParts.put("idle", idle);
            skillParts.put(TntCart.ID, cart);
            skillParts.put(TridentThrow.ID, new TridentThrow(tiers(reg, TridentThrow.ID)));
            skillParts.put("jumpReset", jumpReset); skillParts.put("shieldReact", shieldReact); skillParts.put("comboBreak", comboBreak); skillParts.put("engage", engage);
            skillParts.put("sprintTail", sprint.tail()); skillParts.put("keepRange", keepRange); skillParts.put("strafe", strafe);
            skillParts.put("aimTrack", aimTrack);
            skillParts.put("shieldUse", shieldUse); skillParts.put("crossbow", crossbow); skillParts.put("compose", compose); skillParts.put("pickup", pickup);
            skillParts.put("webEscape", webEscape); skillParts.put("mend", mend);
            skillParts.put("blastDefence", blastDefence);
            skillParts.put("webPlay", webPlay);
            // 指令技能：执行命令 / 闲置的正式候选，共用一份公共部分（只自卫还手、听令）与寻路服务
            var common = new io.github.noncontextual.playerecho.brain.skill.command.CommandCommon(commandNav);
            endRing = new io.github.noncontextual.playerecho.brain.skill.command.EndRing(common);
            follow = new io.github.noncontextual.playerecho.brain.skill.command.Follow(common);
            moveTo = new io.github.noncontextual.playerecho.brain.skill.command.MoveTo(common);
            regroup = new io.github.noncontextual.playerecho.brain.skill.command.Regroup(common);
            skillParts.put("endRing", endRing); skillParts.put("portalFollow", new io.github.noncontextual.playerecho.brain.skill.command.PortalFollow(common));
            skillParts.put("follow", follow); skillParts.put("moveTo", moveTo); skillParts.put("regroup", regroup);
            skillParts.put("wander", new io.github.noncontextual.playerecho.brain.skill.command.Wander(common));
            skillParts.put("stand", new io.github.noncontextual.playerecho.brain.skill.command.Stand(common));
            // 贴身间距（R6-3）：每兵一个实例，状态在实例里
            skillParts.put("crowd", new Crowd());
            // 搭桥中段是承诺锁（N3 §2.2）：命令赶路那一份在赶路技能体内（CommandSkill.commitment），追打那一份在打法体内（StyleBase.commitment，只算在走的打法）
            // M5-A：治疗药那一份是回血做法（真丢药）
            skillParts.put("buffHeal", buffHeal);
            // 仪式 v2 的姿态车道（ceremony_v2）
            ceremonyPosture = new io.github.noncontextual.playerecho.brain.skill.idle.CeremonyPosture();
            skillParts.put("ceremony", ceremonyPosture);
            // 推进契约读技能自报的进度、判卡死时调 forceEnd（技能键同 SkillClaims 的 holds / progress 行）
            gates.skills(skillParts);
            java.util.Map<String, Rng> rngParts = new java.util.HashMap<>();
            rngParts.put("unit", u.rng); rngParts.put("defence", u.defenceRng);
            rngParts.put("recovery", recoveryRng); rngParts.put("smash", smashRng); rngParts.put("slot", slotRng);
            rngParts.put("idle", u.idleRng); rngParts.put("compose", u.composeRng); rngParts.put("web", webRng);
            rngParts.put("crowd", u.crowdRng);
            // 防爆一条流（只在有爆炸威胁时抽，不动别的流）
            rngParts.put("blast", Rng.seeded(ms ^ 0xB1A57DEFL));
            // 放网一条流（只在要判的那一刀抽，不动别的流）
            rngParts.put("webPlay", Rng.seeded(ms ^ 0xC0BEB5L));
            rngParts.put("tntCart", Rng.seeded(ms ^ 0xCA471L));
            rngParts.put("tridentThrow", Rng.seeded(ms ^ 0x771DE471L));
            java.util.Map<String, ProfParams> profParts = new java.util.HashMap<>();
            profParts.put("totem", totemTier); profParts.put("eat", eat); profParts.put("combo", combo); profParts.put("shield", shield); profParts.put("aim", aim);
            profParts.put("jumpReset", tech.get("jumpReset")); profParts.put("strafe", tech.get("strafe"));
            SkillRegistry skillReg = SkillLayout.register(new SkillRegistry(MacePack::freeze),
                    SkillLayout.parts(skillParts, rngParts, profParts, java.util.Map.<String, io.github.noncontextual.playerecho.brain.data.HabitView>of("unit", prof, "mace", maceHabit), gates));
            if (io.github.noncontextual.playerecho.brain.HolderProbe.ON) servedBy = io.github.noncontextual.playerecho.brain.HolderProbe.served(skillReg);
            List<Mount> mounts = skillReg.list();
            // Keep navigation on the existing input pipeline while actual gear remains in escrow.
            mounts.replaceAll(m -> m.gated(() -> !EquipmentEscrow.held(p) || m.skill().underlying() instanceof io.github.noncontextual.playerecho.brain.skill.command.CommandSkill));
            // 推进契约判卡死后的停挂（SkillGates.benched）：这个技能的每个挂载在原地都不跑，离开那一格或到期解除
            java.util.Map<io.github.noncontextual.playerecho.brain.skill.Skill, String> keyOf = new java.util.IdentityHashMap<>();
            skillParts.forEach((k, v) -> keyOf.putIfAbsent(v, k));
            mounts.replaceAll(m -> {
                String key = keyOf.get(m.skill().underlying());
                return key == null || !SkillClaims.progress().containsKey(key) ? m : m.gated(() -> snap == null || !gates.benched(key, snap));
            });
            return mounts;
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
                if (at != null) out.submit(Intent.of(Gaze.ORIENT).put(Channel.LOOK, io.github.noncontextual.playerecho.brain.core.Aim.steady(at)));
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
            var plan = travel.intent.plan();
            var e = travel.intent.last();
            return (m0Purpose == null ? "-" : m0Purpose.name()) + (m0Dest == null ? "" : String.format(java.util.Locale.ROOT, "@%.0f,%.0f,%.0f", m0Dest.x(), m0Dest.y(), m0Dest.z()))
                    + " plan=" + (plan == null ? "-" : plan.chosen().kind() + "/" + plan.chosen().detail())
                    + " last=" + (e == null ? "-" : e.act() + ":" + (e.chosen() == null ? "-" : e.chosen()) + "@" + (tick - e.tick()) + "t" + (e.fail() == null ? "" : ":" + e.fail()))
                    + " rej=" + travel.intent.lastFail() + (travel.yielded() ? " yielded" : "");
        }

        boolean observesMace() {
            return MacePack.LIVE.get(u.id) == mace;
        }

        private void voidAbort() {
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
        private final io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.Sit slotSit = new io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.Sit();

        /** SkillClaims.Fact 的宿主读法（与表里 Fact.source 一一对应；锤战包内部的在 MacePack.gateFact） */
        private boolean gateFact(SkillClaims.Fact f) {
            long t = snap.tick;
            return switch (f) {
                case BACKPACK -> HostFetch.of(p).busy();
                case SUSTAIN -> sustain.active(t) && !walkEat();
                case EAT_WALK -> sustain.active(t) && walkEat();
                case SUSTAIN_RAW -> sustain.active();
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
                case MACE_WEB -> maceDefence.web().busy();
                case SLOT_GROUND -> mace.slot.ground();
                case SLOT_APPROACH -> mace.slot.approach();
                case CHASE_CARRY -> mace.lift.chaseCarries(snap, u.habits.profile());
                case RECOVERY -> mace.recovery.active();
                case LOADOUT -> mace.loadout.active();
                case WEB -> webEscape.busy();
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

        private void postureStep(IntentOwner owner) {
            if (snap != null && (TntCart.ID.equals(snap.primary) || TridentThrow.ID.equals(snap.primary)
                    || mace.slot.chargingRiptide())) return;
            segment(() -> u.postureStep(p), owner);
        }

        /** 边走边吃的条件（Sustain.walkEat）：命令赶路这一 tick 或上一 tick 动过腿；门事实 SUSTAIN / EAT_WALK 与 Eat 跳过 EatMove 读同一处 */
        private boolean walkEat() {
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

        /** Obstacle sensing and braking still run each decision. Reuse only the broad landing search. */
        private Vec3 routeSafety(Vec3 from, long tick) {
            var world = p.level();
            if (safetyWorld != world || tick - safetyAt >= LIFT_REGOAL || from.sub(safetyFrom).length() > 6
                    || safetyLanding != null && !FlightRoutes.stillSafe(p, from, safetyLanding)) {
                safetyLanding = FlightRoutes.safety(p);
                safetyWorld = world;
                safetyAt = tick;
                safetyFrom = from;
            }
            return safetyLanding;
        }

        /** 飞上高处的落点每隔几 tick 重选一次（飞行中不重选，FollowLift 起飞时记下自己的落点） */
        private static final int LIFT_REGOAL = 10;
        private Vec3 liftGoal;
        private final FlightPlanAdmission platformAdmission = new FlightPlanAdmission();
        private final FlightPlanAdmission crossingAdmission = new FlightPlanAdmission();
        /** O11 M0 第 2a 段：珍珠 / 风弹跳 / 地面 / 水桶由选路打分经 MoveIntent 定（TravelIntent，登记表 #40-#43） */
        private final TravelIntent travel = new TravelIntent();
        private final DescendChoice descendChoice = new DescendChoice();
        /** I9：M0 的终点与用途（起手后执行到收尾） */
        private Vec3 m0Dest;
        /** W5R-I1 */
        private boolean m0Anchor;
        private io.github.noncontextual.playerecho.brain.control.route.Situation m0Purpose;
        private io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift liftSnap;

        /** I9；W3 R3 L1；K1a */
        private io.github.noncontextual.playerecho.brain.control.route.Goals.Goal m0Goal(long tick, boolean hold) {
            var g = io.github.noncontextual.playerecho.brain.control.route.Goals.goalOf(u);
            if (g != null && g.source() == io.github.noncontextual.playerecho.brain.control.route.Goals.Source.TAKEOFF) g = u.goals.current();
            return g == null || !io.github.noncontextual.playerecho.brain.control.route.MoveIntent.goalLive(u.goals.setAt(), tick, hold) || !WorldScope.id(p).equals(g.world()) ? null : g;
        }

        /** I3 */
        private io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift liftSnap() {
            boolean active = mace.lift.active(), ground = p.onGround(), gliding = p.isFallFlying();
            String phase = active ? mace.lift.state() : "idle";
            var l = liftSnap;
            if (l == null || l.active() != active || l.onGround() != ground || l.gliding() != gliding || !l.phase().equals(phase))
                liftSnap = l = new io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Lift(active, phase, ground, gliding);
            return l;
        }
        private net.minecraft.server.level.ServerLevel platformWorld;
        private long platformCell;
        private Vec3 safetyLanding, safetyFrom;
        private long safetyAt = Long.MIN_VALUE / 2;
        private net.minecraft.server.level.ServerLevel safetyWorld;
        private Object liftTask;
        private Vec3 revokedLanding;
        private long revokeProbeAt = Long.MIN_VALUE / 2;
        /** W3 R3 L3：出走廊时存活前视的上一次结果（没轮到额度沿用） */
        private boolean probedClear = true;
        /** W3 R3 L3：战斗俯冲线（按事件重排，额度同航线规划） */
        private io.github.noncontextual.playerecho.brain.core.DiveLine diveLine;
        private final FlightPlanAdmission diveAdmission = new FlightPlanAdmission();
        private long liftGoalAt = Long.MIN_VALUE / 2;
        /** 调试（-Dplayerecho.debug）：这一 tick 跟随起飞判断的全部输入与结果（GameTest 读）；关调试时不写 */
        public String liftTrace = "-";

        /**
         * 跟随时飞上高处（MACE.md §4.11b）：首领比自己高出 VERTICAL 以上时选台面上的落点，命令层要飞（够不着、站定）时交给 FollowLift；
         * 能不能飞（有做法、落空不到 3 次）每 tick 告诉命令层，不能飞才报"到不了"
         */
        private long routeEtaAt = Long.MIN_VALUE / 2;
        private int routeEtaFor = Integer.MIN_VALUE;
        private double routeEtaT = Double.NaN;

        /** CART1211 §寻路接入：到当前目标身边最快的 tick 当量，换目标或每 ROUTE_ETA_EVERY tick 在地上重估一次 */
        private void routeEta(Snapshot s, long tick) {
            var t = s.target();
            if (t == null || s.combatDefendOnly) {
                routeEtaFor = Integer.MIN_VALUE;
                s.routeEta = Double.NaN;
                return;
            }
            if ((t.id != routeEtaFor || tick - routeEtaAt >= ROUTE_ETA_EVERY) && p.onGround()) {
                boolean wings = (s.mace.wearingElytra || s.mace.elytraHotbar >= 0 || s.mace.elytraInv >= 0) && s.mace.elytraUsable;
                routeEtaT = io.github.noncontextual.playerecho.move.TravelIntent.etaTo(p, s, u.habits.profile(), t.pos,
                        io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p), wings,
                        io.github.noncontextual.playerecho.brain.skill.style.AttackUtility.HORIZON, tick);
                routeEtaFor = t.id;
                routeEtaAt = tick;
            }
            s.routeEta = t.id == routeEtaFor ? routeEtaT : Double.NaN;
        }

        private static final int ROUTE_ETA_EVERY = 10;

        private void liftView(Snapshot s, long tick) {
            var motor = BotInput.of(p).aim;
            s.lift.flightTurnTicks = motor == null ? null : motor::turnTicks;
            var cmd = u.command;
            s.lift.returnRetries = cmd.returnRetries();
            Object task = u.movementTask(p);
            s.lift.taskKey = task;
            cmd.flightTask(task);
            s.lift.contextKey = p.level();
            s.lift.lifeKey = u.incarnation;
            if (task != liftTask) {
                if (liftTask != null) {
                    mace.lift.revoke();
                    u.nav().flightDone();
                }
                liftTask = task;
                travel.stop(u.id, tick, "task");
                revokedLanding = null; revokeProbeAt = Long.MIN_VALUE / 2;
                liftGoal = null; platformWorld = null; safetyWorld = null; LiftProbe.release(u.id);
            }
            Vec3 leader = cmd.leader();
            if (leader == null) leader = cmd.rememberedLeader(WorldScope.id(p));
            s.lift.leader = leader;
            boolean calling = BotUnit.glide.caller(u, p) != null;
            var order = u.order();
            // O11 §2.8 / K1b：交战技能已认领身体时，M0 不为 ATTACK 终点做赶路决策
            boolean combatClaimed = mace.slot.busy() || escape.busy();
            // K1a：FollowLift 准备/执行期间 navTo 暂停刷新，目标意图仍有效时保留终点
            var curGoal = u.goals.current();
            var curPurpose = curGoal == null ? null : io.github.noncontextual.playerecho.brain.control.route.MoveIntent.purpose(curGoal.source(), combatClaimed);
            boolean followOn = order != null && io.github.noncontextual.playerecho.brain.control.route.MoveIntent.followLive(order.move(), cmd.wantsLift());
            boolean intentValid = curPurpose == io.github.noncontextual.playerecho.brain.control.route.Situation.FOLLOW
                    ? followOn && (!io.github.noncontextual.playerecho.brain.control.route.MoveIntent.aimsAtAnchor(curGoal.source()) || leader != null)
                    : curPurpose == io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE && s.target() != null;
            boolean liftHold = !calling && intentValid && (mace.lift.active() || travel.pendingLift());
            // I9 / W3-1
            var goal = m0Goal(tick, liftHold);
            if (calling) goal = null;
            // W5R-I2
            if (goal != null && io.github.noncontextual.playerecho.brain.control.route.MoveIntent.aimsAtAnchor(goal.source()) && !followOn && !mace.lift.active()) goal = null;
            var purpose = goal == null ? null : io.github.noncontextual.playerecho.brain.control.route.MoveIntent.purpose(goal.source(), combatClaimed);
            if (purpose != null) {
                // W3 R3 L1；W5R-I1
                if (!mace.lift.active()) m0Anchor = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.anchorTrip(goal.source(), leader, goal.at(), s.self.pos);
                m0Dest = m0Anchor && leader != null ? leader : goal.at();
                m0Purpose = purpose;
            } else if (!mace.lift.active() && !(travel.gate != null
                    && (goal != null && goal.source() == io.github.noncontextual.playerecho.brain.control.route.Goals.Source.PORTAL || PortalFollow.inside(p)))) {
                // gate_network_1210 §11.3：走进选中的入口门时寻路目标换成门格（PORTAL），站进门框后停步不再续目标；这一程的终点照旧，不算换了任务
                m0Dest = null;
                m0Purpose = null;
            }
            boolean travelOrder = m0Dest != null;
            boolean chase = m0Purpose == io.github.noncontextual.playerecho.brain.control.route.Situation.CHASE;
            s.lift.chase = chase;
            var seenFoe = s.target();
            if (seenFoe != null && seenFoe.visible) u.roam.contact(WorldScope.id(p), seenFoe.pos);
            Vec3 dest = travelOrder ? m0Dest : leader;
            // W3-1
            s.lift.retryAllowed = travelOrder || cmd.flightRetryAllowed(tick);
            boolean retryAllowed = mace.lift.active() || s.lift.retryAllowed;
            var lift = liftSnap();
            u.nav().lift(lift);
            descendChoice.lift = lift;
            // B3-2：追敌时高台落点围着敌人本身找（攻击起点 approachPoint 可能是台边的空中）
            Vec3 platformAt = chase && s.target() != null ? s.target().pos : dest;
            boolean high = platformAt != null && platformAt.y() - p.getY() >= io.github.noncontextual.playerecho.brain.core.CommandLayer.VERTICAL;
            // 上一 tick 的短程跳标记不能带进这一 tick 的 equipped（FollowLift.method 认 glideOnly）
            s.lift.hop = false; s.lift.glideOnly = false;
            s.lift.hopOnPlan = mace.lift.hopOnPlan();
            boolean following = order != null && (order.mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.FOLLOW
                    || order.mode() == io.github.noncontextual.playerecho.brain.core.CommandLayer.Mode.REGROUP);
            // 道具只作可行性；只在背包主区的鞘翅 / 推进烟花也算（FollowLift.method，起飞前由统一前奏取，hotbar_v2 §1）
            boolean equipped = io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.method(s, s.self.pos) == io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.Method.ELYTRA
                    && u.habits.profile().num("tier.glide", 0) >= 1 && u.habits.profile().required("tier.firework") >= 1;
            // 鞘翅能用（穿着 / 快捷栏 / 背包）、过了滑翔熟练度门：没有烟花也能走纯滑翔的短程跳（作者 2026-11-17）
            boolean wings = (s.mace.wearingElytra || s.mace.elytraHotbar >= 0 || s.mace.elytraInv >= 0) && s.mace.elytraUsable
                    && u.habits.profile().num("tier.glide", 0) >= 1;
            if ((!high || !retryAllowed) && !mace.lift.active()) {
                liftGoal = null;
                platformWorld = null;
                LiftProbe.release(u.id);
            } else if (platformAt != null && !mace.lift.active()) {
                long cell = net.minecraft.core.BlockPos.containing(platformAt.x(), platformAt.y() + .01, platformAt.z()).asLong();
                if (!WorldScope.same(p, platformWorld) || cell != platformCell || tick - liftGoalAt >= LIFT_REGOAL) {
                    // B3-2b：只换了时间（同一世界、同一格）没拿到额度时留着上一次的落点（额度不决定选什么，§2.7）
                    if (!WorldScope.same(p, platformWorld) || cell != platformCell) liftGoal = null;
                    if (platformAdmission.grant(p.level(), tick)) {
                        liftGoal = LiftProbe.goal(p, platformAt, tick);
                        platformWorld = p.level();
                        platformCell = cell;
                        liftGoalAt = tick;
                    }
                }
            }
            var flight = ContentRegistry.followFlight();
            double horiz = leader == null ? 0 : leader.sub(s.self.pos).horizontalLength();
            boolean sameWorldLeader = master != null && master.isAlive() && WorldScope.same(master, p);
            s.lift.followLeader = sameWorldLeader ? master.getUUID() : null;
            boolean liveLeader = !calling && cmd.leader() != null && sameWorldLeader && cmd.hunt() == null
                    && (u.view.none() || u.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER);
            // 执行层上一次的结果先回给 M0（落地了就不再拿旧计划要航线）
            travel.observe(mace.lift.lastEnd(), u.id, tick);
            boolean hard = !chase && (cmd.wantsLift() || cmd.cantReturn()) || u.nav().flightFallback((int) tick);
            // 起飞以后执行到收尾（中途改成追敌 / 换了锚点也不撤掉正在飞的这次；§2.8 交接靠认领，不靠撤销）
            io.github.noncontextual.playerecho.brain.control.route.MeansKind chosen = travelOrder || mace.lift.active() ? travel.flight : null;
            boolean flyChosen = chosen != null, windGlide = flyChosen && travel.windGlide(), edgeGlide = chosen == io.github.noncontextual.playerecho.brain.control.route.MeansKind.ELYTRA && "hop".equals(travel.flightDetail) || chosen == io.github.noncontextual.playerecho.brain.control.route.MeansKind.WIND_GLIDE && !windGlide;
            // 航线形状（不是飞不飞）：烟花直飞 40 格以上按跟飞首领的长航线排（首领挪了重排、换了首领撤销）
            boolean longFollow = !chase && chosen == io.github.noncontextual.playerecho.brain.control.route.MeansKind.ELYTRA && horiz >= FlightRoutes.MIN_LEG;
            s.lift.longFollow = longFollow;
            s.lift.windGlide = windGlide;
            boolean preferred = dest != null && (calling && horiz >= FlightRoutes.MIN_LEG || flyChosen);
            // 选了飞的兵在地上时直接飞（C7），桥头排队、往上垫的路不挡 M0 的选择；号角召来（N20）身边有怪也起飞
            boolean flyNow = p.onGround() && flyChosen;
            boolean requested = io.github.noncontextual.playerecho.brain.core.BridgeFlight.requested(retryAllowed, following || travelOrder, equipped, calling,
                    !chase && io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets), u.nav().queued((int) tick), u.nav().climbing((int) tick), flyNow,
                    !travelOrder && hard, preferred, flyChosen);
            // 航线怎么排按选中的做法：风弹纯滑翔 → windGlide；沿口滑下 / 烟花短程跳 → 短程跳（只从坑沿 / 栏杆后起飞）；烟花直飞、号角、其余 → 常规航线
            int minLeg = calling ? FlightRoutes.MIN_LEG : windGlide ? FlightRoutes.WIND_GLIDE_LEG : edgeGlide ? FlightRoutes.MIN_LEG_GAP
                    : FlightRoutes.MIN_LEG;
            boolean track = !chase && liveLeader && following && mace.lift.canTrack(s.lift.followLeader) && p.isFallFlying()
                    && equipped && !io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets);
            // W3-8：偏离事实（只比计划，不读世界）；出了走廊 / 过期交排航线从当前位置重出
            var flownPlan = mace.lift.cruising() ? mace.lift.flownPlan() : null;
            boolean offPlan = flownPlan != null && p.isFallFlying() && flownPlan.replanWorthy(s.self.pos, tick);
            s.lift.route = u.nav().flight(p, dest, tick, requested, mace.lift.active(), calling ? 192 : 96, minLeg, equipped && chosen != io.github.noncontextual.playerecho.brain.control.route.MeansKind.WIND_GLIDE,
                    longFollow || track, track, liveLeader && !master.onGround(), offPlan);
            s.lift.plan = u.nav().flightPlan();
            travel.routed(requested && !mace.lift.active(), s.lift.route.isEmpty(), u.nav().flightPlanWhy(), s.self.pos, high && liftGoal != null, u.id, tick);
            s.lift.hop = !s.lift.route.isEmpty() && minLeg == FlightRoutes.MIN_LEG_GAP
                    && Math.hypot(s.lift.route.getLast().x() - p.getX(), s.lift.route.getLast().z() - p.getZ()) < FlightRoutes.MIN_LEG;
            // 纯滑翔（不要烟花）：沿口短程跳身上没烟花，或选中的是风弹起跳纯滑翔
            s.lift.glideOnly = s.lift.hop && !equipped || windGlide && !s.lift.route.isEmpty();
            if (InputSession.debug && tick % 20 == 0 && (flyChosen || requested || hard))
                ModLog.LOG.info("[lift] {} req={} chosen={}/{} retry={} follow={} equip={}(wear={} hot={} usable={} fw={}) engaged={} queued={} climbing={} preferred={} hard={} primary={} leader={} horiz={} minLeg={} route={} why={}",
                        p.getName().getString(), requested, chosen, travel.flightDetail, retryAllowed, following, equipped, s.mace.wearingElytra, s.mace.elytraHotbar, s.mace.elytraUsable, s.mace.fireworks,
                        io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets), u.nav().queued((int) tick), u.nav().climbing((int) tick), preferred,
                        hard, s.primary, leader, Math.round(horiz), minLeg, s.lift.route.size(), u.nav().flightPlanWhy());
            // 诊断（群 N21 过河不飞也不游）：每 tick 的起飞判断全量，GameTest 读 shadow.liftTrace；每决策一个长字符串，只在 dev diag 下拼（tick_profile.md §15 A）
            if (Dbg.diag())
                liftTrace = "req=" + requested + " retry=" + retryAllowed + " follow=" + following + " move=" + (order != null && order.move()) + " equip=" + equipped
                        + "(wear=" + s.mace.wearingElytra + " hot=" + s.mace.elytraHotbar + " usable=" + s.mace.elytraUsable + " fw=" + s.mace.fireworks
                        + " tierGlide=" + u.habits.profile().num("tier.glide", 0) + " tierFw=" + u.habits.profile().required("tier.firework") + ")"
                        + " chosen=" + chosen + "/" + travel.flightDetail + " preferred=" + preferred + "(wings=" + wings + " noRoad=" + u.nav().noRoad((int) tick) + ") hop=" + s.lift.hop
                        + " glideOnly=" + s.lift.glideOnly + " windGlide=" + windGlide + " flyNow=" + flyNow
                        + " engaged=" + io.github.noncontextual.playerecho.brain.core.FollowFlight.engaged(flight, s.targets) + " calling=" + calling
                        + " queued=" + u.nav().queued((int) tick) + " climbing=" + u.nav().climbing((int) tick) + " fallback=" + u.nav().flightFallback((int) tick)
                        + " cantReturn=" + cmd.cantReturn() + " wantsLift=" + cmd.wantsLift() + " horiz=" + Math.round(horiz * 10) / 10.0 + " road=" + u.nav().pathRemaining()
                        + " route=" + s.lift.route.size() + " routeWhy=" + u.nav().flightPlanWhy() + " lift=" + mace.lift.state() + " primary=" + s.primary;
            // A preflighted airborne entry needs a brief equip/open-wing window before fall rescue takes over.
            s.lift.airEntry = calling && BotUnit.glide.airEntry(u, tick) && !s.lift.route.isEmpty()
                    && (!mace.lift.active() || mace.lift.launching());
            if(s.lift.airEntry)BotUnit.glide.openingObserved(u,p,tick);
            // 起飞：选中鞘翅族且航线排好了（近处高台没有航线时飞到 LiftProbe 挑的台面落点）；不经 M0 的兵（号角、不在跟随活首领）照旧看命令层够不着高处
            boolean flightWanted = retryAllowed && (!travelOrder && cmd.wantsLift() || requested && (!s.lift.route.isEmpty() || flyChosen && high && liftGoal != null));
            // O11 M0（TravelIntent）：过地形手段由选路打分选、经 MoveIntent 定；不看交战（作者 §9-6：追敌 / 交战中也可扔珍珠）、
            // 不看首领高差与地面路要不要放块（旧珍珠门 LS:1118-1143 作废）；鞘翅能用的兵与没鞘翅的兵同一个决策（11-21 起鞘翅族在候选里）
            // §2.8：下砸认领了身体（FollowLift 把航线让给下砸）到落地这段不另起决策；放手时离旧计划 ≤ 2 格续用，否则重选
            travel.combat(mace.lift.yieldedAt(), BotInput.motionFact(p), u.id, tick);
            if (GroundIntent.TRACE && travel.beat(p, tick))
                ModLog.LOG.info("[m0-travel-gate] who={} t={} order={} leader={} following={} calling={} hunt={} move={} active={} retry={} ground={} yielded={} chase={} high={} platform={} target={} goal={}@{} m0={}", p.getName().getString(), tick,
                        order == null ? null : order.mode(), leader != null, following, calling, cmd.hunt() != null, order != null && order.move(), mace.lift.active(), retryAllowed, p.onGround(), travel.yielded(), chase, high, liftGoal, s.target() == null ? null : s.target().pos,
                        u.goals.current() == null ? null : u.goals.current().source(), u.goals.setAt(), m0Purpose);
            // climb_back §2 / C4 / K3：ColumnClimb 活跃段内 M0 让出决策权，不另起 TravelIntent 覆盖攀爬
            var colPhase = u.nav().columnClimb().phase();
            boolean colYield = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.yieldsToClimb(chase, wings,
                    colPhase != ColumnClimb.Phase.IDLE && colPhase != ColumnClimb.Phase.TOP && colPhase != ColumnClimb.Phase.YIELD);
            if ((!travelOrder || colYield) && !mace.lift.active())
                travel.stop(u.id, tick, GroundIntent.TRACE ? colYield ? "column:" + colPhase : goal == null ? "no-goal@" + u.goals.setAt() + (u.goals.current() == null ? "" : ":" + u.goals.current().source()) : "purpose:" + goal.source() : null);
            // gate_network_1210 §11.3：已站进选中的入口门、等原版传送时不重选（重选换成走路会把兵从门里拉出来）
            else if (!mace.lift.active() && retryAllowed && !travel.yielded() && !(travel.gate != null && PortalFollow.inside(p)) && travel.beat(p, tick) && TravelIntent.canDecide(s))
                travel.decide(p, s, u.habits.profile(), dest, leader, m0Purpose, u.nav(), io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p), wings, hard,
                        high ? liftGoal : null, lift, tick);
            // replay_fix_1121 A4
            Vec3 mouth = travel.mouthGoal(s.self.pos, tick);
            // gate_network_1210 §3：选中自家门 = 途经入口门方块，寻路放行那扇门的门方块
            Vec3 gateVia = mouth == null ? travel.gateGoal(s.self.pos, tick) : null;
            PortalFollow.ride(p, gateVia == null ? null : travel.gate.cells(), gateVia);
            Vec3 via = mouth != null ? mouth : gateVia;
            u.goals.via(via != null ? new io.github.noncontextual.playerecho.brain.control.route.Goals.Goal(io.github.noncontextual.playerecho.brain.control.route.Goals.Source.TAKEOFF,
                    WorldScope.id(p), via, 0, Float.NaN, true, false) : null);
            s.lift.windJump = travel.windJump;
            // 风弹跳的落点：首领在高处时 LiftProbe 已挑好、登记了的那格（在风弹够得着的范围内）优先，否则用打分候选的落点
            s.lift.goal = s.lift.windJump != null && s.lift.route.isEmpty()
                    ? liftGoal != null && liftGoal.sub(s.lift.windJump).horizontalLength() <= io.github.noncontextual.playerecho.brain.control.route.RouteParams.WIND_XZ ? liftGoal : s.lift.windJump
                    : s.lift.route.isEmpty() ? liftGoal : s.lift.route.getLast();
            // 短程跳自己按滑翔体前推 20 tick 查碰撞（GlideHop）；站立体按 5 tick 速度查会在着陆前把落点地面当成挡路
            // W3-8：在走廊里不读世界；出了走廊（或没有计划）才做存活前视，全服限额 RouteParams.FLIGHT_PROBES_PER_TICK
            s.lift.planFact = mace.lift.routing() && !mace.lift.hopping() && s.lift.plan != null && s.lift.plan.route().equals(s.lift.route) ? s.lift.plan.fact(s.self.pos, tick) : null;
            // W3 R4
            boolean vouched = s.lift.planFact == io.github.noncontextual.playerecho.brain.core.FlightPlan.Fact.INSIDE
                    && s.lift.plan.clearance().get((int) s.lift.plan.deviation(s.self.pos)[0]) != io.github.noncontextual.playerecho.brain.core.FlightPlan.Clearance.CENTRE;
            if (!mace.lift.routing() || mace.lift.hopping() || vouched) probedClear = true;
            else if (FlightRoutes.probeSlot(p.level(), tick)) probedClear = FlightRoutes.clear(p, s.self.pos, s.self.pos.add(s.self.vel.scale(5)));
            s.lift.routeClear = probedClear;
            // W3 R3 L3：战斗飞行（没在按航线飞）对着目标的直线计划，只在开始 / 目标挪远 / 转向 / 过期时重排
            var foe = s.target();
            if (!p.isFallFlying() || mace.lift.routing() || foe == null) diveLine = null;
            else {
                double yaw = io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(foe.pos.x() - s.self.pos.x(), foe.pos.z() - s.self.pos.z());
                boolean stale = diveLine == null || diveLine.target().sub(foe.pos).length() > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_REPLAN_MOVE
                        || Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - diveLine.yaw())) > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_REPLAN_YAW
                        || tick - diveLine.plan().planned() > io.github.noncontextual.playerecho.brain.control.route.RouteParams.DIVE_PLAN_TTL;
                if (stale && diveAdmission.grant(p.level(), tick)) diveLine = FlightRoutes.diveLine(p.level(), s.self.pos, foe.pos, yaw, tick);
            }
            s.mace.dive = diveLine;
            if (ceiling != null) BotInput.of(p).ceiling(ceiling);
            if (mace.lift.revoked()) {
                if (revokedLanding == null && tick - revokeProbeAt >= 10) {
                    revokedLanding = FlightRoutes.safety(p); revokeProbeAt = tick;
                }
                s.lift.safety = revokedLanding;
            } else {
                revokedLanding = null;
                if (!mace.lift.routing()) safetyWorld = null;
                s.lift.safety = mace.lift.routing() && !mace.lift.hopping() && (!s.lift.routeClear || io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.lowSupply(s))
                        ? routeSafety(s.self.pos, tick) : null;
            }
            s.lift.takeoff = flyChosen ? travel.takeoffWalk : null;
            s.lift.wanted = flightWanted || retryAllowed && s.lift.windJump != null;
            s.lift.overBridge = s.lift.wanted && flyChosen;
            s.lift.crossing = null;
            s.lift.crossingAdmission = false;
            s.lift.crossingVariant = travel.variant;
            if (mace.lift.crossing()) {
                // 扔的途中：同一个落点区一直给到执行层收尾（换了 = 执行层放手）；空中重解弹道仍按算力额度
                if (travelOrder && travel.crossing != null) {
                    s.lift.crossing = travel.crossing;
                    s.lift.crossingAdmission = mace.lift.crossingNeedsPlan(tick) && crossingAdmission.grant(p.level(), tick);
                }
            } else if (travelOrder && !mace.lift.active()) {
                // 选中了珍珠：落点区按算力额度建（没拿到额度下一 tick 再建，额度不改变选什么）
                if (travel.wantsBank() && crossingAdmission.grant(p.level(), tick)) travel.bank(p, leader, tick);
                if (travel.crossing != null) {
                    s.lift.crossing = travel.crossing;
                    s.lift.crossingAdmission = true;
                }
            }
            if (s.lift.crossing != null) s.lift.overBridge = true;
            // 头顶那一柱四周各留 1 格：起飞、爬升会漂一点（末地返回门实测刚走出台沿就起飞，爬到台底撞上）
            // 短程跳只要起跳开翼那 2 格（FlightRoutes.hop 规划时已查过；Case B 头顶 11 格的檐原先挡掉这里）
            // W4-E
            s.lift.clear = s.lift.goal == null || LiftProbe.openable(p, p.getBoundingBox())
                    && (s.lift.hop || s.lift.takeoff == null || Math.hypot(s.lift.takeoff.x() - p.getX(), s.lift.takeoff.z() - p.getZ()) <= LiftProbe.TAKEOFF_REACHED);
            if (io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow.ON) intentView(s, chosen, longFollow, high, calling);
            boolean canLift = mace.lift.canTry(s);
            cmd.lift(canLift);
            cmd.liftClear(s.lift.clear && liftGoal != null);
            // W5R-S1
            boolean m0Lift = travelOrder && travel.pendingLift();
            cmd.flightPreference(preferred || m0Lift, TravelIntent.liftUsable(chosen, m0Lift, equipped, wings), chosen == null && m0Lift || !s.lift.route.isEmpty(), canLift);
        }

        /**
         * O11 M0 影子（debug 类别 m0）：赶路手段的发起者（搭路改飞 / 抽签飞 / 长程必飞 / 过水先飞 / 回退飞、珍珠过沟、FollowLift 起飞、Descend）
         * 与选定时的预测 T（Primitives 同口径）。只读本 tick 已算好的结果，不改任何字段
         */
        private void intentView(Snapshot s, io.github.noncontextual.playerecho.brain.control.route.MeansKind chosen, boolean longFollow, boolean high, boolean calling) {
            var I = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.FLIGHT_CHOICE;
            var START = io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.START;
            ShadowHost.heartbeat(p);
            Vec3 at = s.self.pos;
            if (s.lift.wanted && !mace.lift.active()) {
                String why = (chosen != null ? "m0:" + chosen + " " : "") + (longFollow ? "long " : "") + (calling ? "horn " : "")
                        + (high ? "high " : "") + (u.command.wantsLift() || u.command.cantReturn() ? "fallback" : "");
                ShadowHost.initiated(p, I, START, "wanted:" + why.trim());
                Vec3 goal = s.lift.goal;
                if (goal != null) {
                    double d = goal.sub(at).horizontalLength();
                    boolean wind = io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.pick(s, goal) == io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.Method.WIND;
                    double t = wind ? io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.WIND_JUMP, 1, null)
                            + io.github.noncontextual.playerecho.brain.control.route.Primitives.walk(at, goal, null)
                            : s.lift.glideOnly ? io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.EDGE_GLIDE, d, null)
                            : io.github.noncontextual.playerecho.brain.control.route.Primitives.elytra(d, goal.y() - at.y(), null);
                    ShadowHost.chose(p, wind ? io.github.noncontextual.playerecho.brain.control.route.MeansFamily.WIND
                            : io.github.noncontextual.playerecho.brain.control.route.MeansFamily.ELYTRA, I, t, goal, 3, false, (s.lift.glideOnly ? "glideOnly " : s.lift.hop ? "hop " : "") + why.trim());
                }
            }
            if (s.lift.crossing != null && !mace.lift.active()) {
                ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.PEARL_CROSSING, START, "crossing");
                double t = io.github.noncontextual.playerecho.brain.control.route.Primitives.time(io.github.noncontextual.playerecho.brain.control.route.Primitives.Prim.AIM, 1, null)
                        + io.github.noncontextual.playerecho.brain.control.route.Primitives.pearlFlight(at, 0, s.lift.crossing.feet(), false);
                ShadowHost.chose(p, io.github.noncontextual.playerecho.brain.control.route.MeansFamily.PEARL,
                        io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.PEARL_CROSSING, t, s.lift.crossing.feet(), Math.max(2.5, s.lift.crossing.radius()), false, "crossing");
            }
            if (mace.lift.active())
                ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.FOLLOW_LIFT, START, "lift");
            if (descend != null && descend.active())
                ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.DESCEND, START, "descend");
        }

        /** 共用段瞄准参数去掉白噪声（noise* = 0），其余照旧 */
        private static ProfParams noNoise(ProfParams l) {
            return new ProfParams() {
                @Override
                public int tier() {
                    return l.tier();
                }

                @Override
                public String method() {
                    return l.method();
                }

                @Override
                public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
                    return l.dist(key);
                }

                @Override
                public double num(String key, double fallback) {
                    return key.startsWith("noise") ? 0 : l.num(key, fallback);
                }
            };
        }

        private static TierTable tiers(ContentRegistry reg, String id) {
            SkillDef d = reg.skill(id);
            return t -> d.tier(String.valueOf(t));
        }

        /** JumpReset 的触发记录：抽签进拟人统计，起跳的抽签结果交给输入层，HEAD 执行时归因（AC-C5-5a） */
        private final JumpReset.Listener jrLog = new JumpReset.Listener() {
            @Override
            public void drawn(JumpReset.Outcome o) {
                if (InputSession.stats && p != null) observer.jrDrawn(p, o);
            }

            @Override
            public void triggered(long tick, JumpReset.Outcome o) {
                if (p != null) BotInput.of(p).jrOutcome = o;
                if (InputSession.debug && p != null) ModLog.LOG.info("[jumpReset] {} jump {} at {}", p.getName().getString(), o, tick);
            }
        };

        /** Sustain 的拟人统计 */
        private final Sustain.Listener sustainLog = new Sustain.Listener() {
            @Override
            public void started(Purpose purpose, float health, double dist) {
                if (InputSession.stats && p != null) observer.eatStarted(p, purpose, health, dist);
                if (InputSession.debug && p != null)
                    ModLog.LOG.info("[eat] {} START {} hp={} abs={} food={} dist={} using={} main={}", p.getName().getString(), purpose, health,
                            p.getAbsorptionAmount(), p.getFoodData().getFoodLevel(), Math.round(dist * 100) / 100.0, p.isUsingItem(), p.getMainHandItem().getItem());
            }

            @Override
            public void ended(Purpose purpose, Eat.Outcome o, float health, int left, int k, double dist) {
                if (InputSession.stats && p != null) observer.eatEnded(p, purpose, o, health, left, k, dist);
                if (InputSession.debug && p != null && o != Eat.Outcome.FINISHED) {
                    // 11-05 实机解饿进食重按循环：补饱食度 / 饱和度 / 原版能不能吃 / 右键与快捷栏这 tick 有没有被批准
                    var hunger = p.getFoodData();
                    var main = p.getMainHandItem();
                    var food = main.get(net.minecraft.core.component.DataComponents.FOOD);
                    ModLog.LOG.info("[eat] {} {} {} left={} k={} dist={} selected={} main={} using={} food={} sat={} canEat={} usingFlag={} useTicks={} selectBy={} holdBy={}",
                            p.getName().getString(), o, purpose, left, k, Math.round(dist * 100) / 100.0, p.getInventory().getSelectedSlot(), main.getItem(),
                            p.getUseItem().getItem(), hunger.getFoodLevel(), hunger.getSaturationLevel(), food == null ? "notFood" : p.canEat(food.canAlwaysEat()),
                            p.isUsingItem(), p.getTicksUsingItem(), BotInput.of(p).selectBy, BotInput.of(p).holdBy);
                }
            }

            @Override
            public void held(boolean moved) {
                if (InputSession.stats && p != null) observer.eatHeld(p, moved);
            }

            @Override
            public void heal(boolean inHeal, float health, float absorption, int apples) {
                if (InputSession.stats && p != null) observer.healTick(p, inHeal, health, absorption, apples);
            }

            @Override
            public void activeTick() {
                if (InputSession.stats && p != null) BotInput.of(p).dbg.healTicks++;
            }
        };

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
        private long windAfter;

        void resetPerception() {
            builder.memory(u.memory.params());
            windAfter = Long.MIN_VALUE;
        }

        private void beginBuild() {
            long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            u.begin(p, master, observesMace() && mace.busy(), mace.liftMeans());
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
            afterThreats(s, tick, null, null);
        }

        private void observeBow(Snapshot s, long tick) {
            bowSight.bind(s, p, u, tick);
            if (bow != null) bow.observe(s, u.habits.profile());
        }

        private void afterThreats(Snapshot s, long tick, StagedSnapshot frame,
                                  io.github.noncontextual.playerecho.brain.mech.WebProbe.Body web) {
            boolean staged = frame != null;
            // 防爆（design/blast_defence.md §7）：看得见的爆炸物（同防锤的视图延迟）与本军轰炸区；全服没有危险爆炸物时只清表
            long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            io.github.noncontextual.playerecho.brain.perception.ExplosiveIndex.perceive(s, p, tick, builder.threatDelay(s, u.target), u.noticeFov, u.noticeFovV, blastEye);
            if (p.level() instanceof net.minecraft.server.level.ServerLevel bw) BlastZones.fill(s.blast, master, bw);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:blast", pt);
            pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            u.idleView(p, s.idle, (int) tick, staged);
            // host:facts 起点在 idleView 之后（11-12 前 host:facts 含 idleView，两段重计）
            pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:idleView", pt);
            long ft = pt;
            s.combatDefendOnly = u.combatDefendOnly();
            // 只自卫时清贴身间距 / 包抄的状态（A10，原 act 的只自卫支；打法不在只自卫下跑）
            if (s.combatDefendOnly) u.crowd.release();
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:defendOnly", ft);
            s.ringWork = EndRing.workNear(p);
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:ring", ft);
            if (!staged) localHostFacts(s);
            ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            s.host.shooterTicks = u.shooterTicks(p);
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:miningShooter", ft);
            s.host.mateNear = u.mateNear(p, staged && frame.mateEpoch() == TeamCache.epoch() ? frame.mates() : null);
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:mateNear", ft);
            // B1b：士兵 / 将军的视角经本兵的 AimModel（BotInput 换过实例时重建，状态从头开始）
            BotInput in = BotInput.of(p);
            if (in.aim == null) in.aim = u.aimModel();
            fillCombo(s, tick, in.report.hitEntity);
            s.self.abSide = io.github.noncontextual.playerecho.brain.core.AbSide.active() && io.github.noncontextual.playerecho.brain.core.AbSide.matches(
                    p.getTeam() == null ? null : p.getTeam().getName(), master == null ? null : master.getScoreboardName());
            io.github.noncontextual.playerecho.brain.core.Prof.lap("facts:aim", ft);
            pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:facts", pt);
            long invGen = staged ? frame.invGen() : inventoryFacts(s);
            s.inv.slotLock = in.slotLock;
            s.nav.handBusy |= u.building(tick, in);
            // MaceView 对所有单位填物品格（S5）；头顶 / 脚下的柱扫描、保护、目标以外看得见的人只在有锤、残血（到回血退出线以下）或珍珠拉开在跑时做（AC-PE-1）
            // 2b：空中恢复按物品挂（鞘翅或风弹），没锤带风弹的兵也要柱扫描算离地高度（胸甲 / 快捷栏两项在 scan[6]）
            boolean column = observesMace() || scan[6] != 0
                    || pearlEscape != null && (pearlEscape.active() || p.getHealth() < u.habits.profile().required("healAt.exit"));
            pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.probe(p, column);
            maceProbe.landing = probe.landing;
            if (!staged) maceProbe.fillItems(s.mace, p, p.getMainHandItem(), invGen, p.getAttackStrengthScale(0));
            maceProbe.fillRiptideWet(s.mace, p, tick);
            if (column) maceProbe.fillColumn(s.mace, p, invGen);
            s.mace.carries = mace.carries();
            long mpt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            var bag = HostFetch.of(p);
            s.mace.backpackFlex = bag.flexSlot();
            bag.snapshot(s.inv);
            s.mace.inventoryBusy = InventoryInput.inventoryBusy(p);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("probe:flexBusy", mpt);
            pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:maceProbe", pt);
            senseDescend(s, tick, u.nav());
            pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:senseDescend", pt);
            // WebEscape（0.8.6 第 6 项）：脚、头两格是不是网；被困或还有事没做完时才算倒水 / 收水的准星
            io.github.noncontextual.playerecho.brain.mech.WebProbe.fill(s, p, webEscape != null && webEscape.busy(), webEscape == null ? null : webEscape.pouring(),
                    webEscape != null && !webEscape.lavaGaveUp(p.level().getServer().getTickCount()), web);
            if (s.web.trapped && !s.web.lava) u.nav().webTrapped(p, p.level().getServer().getTickCount());
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:webProbe", pt);
            if (observesMace()) { long mt = io.github.noncontextual.playerecho.brain.core.Prof.t0(); mace.fill(s, tick); io.github.noncontextual.playerecho.brain.core.Prof.lap("host:maceFill", mt); }
            pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            s.mace.airSkillActive |= mace.lift.active() || descend.active() || escape.busy();
            liftView(s, tick); OthersView.touchingLater(p, s.mace); // PT1210 贴身名单（珍珠弹道读）
            routeEta(s, tick);
            s.attention = attention;
            if (!staged) fillLeaderDistance(s);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:liftView", pt);
            if (!staged) ceremonyFacts(s, EquipmentEscrow.held(p));
            if (!observesMace() && column) { long ot = io.github.noncontextual.playerecho.brain.core.Prof.t0(); u.othersView(p, s.mace, tick); io.github.noncontextual.playerecho.brain.core.Prof.lap("host:othersView", ot); }
            observeBow(s, tick);
            if (!observesMace()) crosshairAndCrowd(s, tick, frame);
        }

        private void fillCombo(Snapshot s, long tick, boolean hitEntity) {
            if (comboHits > 0 && tick - lastComboHit > u.habits.profile().required("escape.comboWindow")) comboHits = 0;
            if (s.self.freshHit) {
                var source = p.getLastDamageSource();
                if (source != null && source.getEntity() instanceof LivingEntity attacker
                        && attacker != p && u.hostileTo(p, attacker)) {
                    comboHits++;
                    lastComboHit = tick;
                }
            }
            if (hitEntity) comboHits = 0;
            s.self.hitsInRow = comboHits;
        }

        private void localHostFacts(Snapshot s) {
            s.self.kitClass = u.equipment.kitClass();
            long ft = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            var cmdOrder = u.order();
            // 等飞上去也算命令要动，即使命令层这时就地驻扎（AC-HOTBAR-1）。
            s.commandMove = cmdOrder != null && cmdOrder.move() || s.lift.wanted;
            s.host.boss = BotUnit.bossFacts.bossPlayer().test(p.getUUID());
            s.host.riptideOffhand = SoldierHands.wantsOffhandRiptide(p, u.habits.profile());
            int bow = SoldierHands.crossbowSlot(p);
            s.host.crossbowCharged = bow >= 0 && net.minecraft.world.item.CrossbowItem.isCharged(p.getInventory().getItem(bow));
            s.host.offhandClear = Hands.offhandClear(p);
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:order", ft);
            s.host.opening = u.nav().mining(p.level().getServer().getTickCount(), 20);
            s.host.closeEnter = u.closeEnter();
            s.host.onFire = p.isOnFire();
            ft = io.github.noncontextual.playerecho.brain.core.Prof.lap2("facts:localCombat", ft);
            // 追击留暴击先按上次的寻路器状态写，接近原子执行后再更新。
            s.host.chaseCrit = u.chaseCritGate(p);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("facts:chaseCrit", ft);
        }

        private void fillLeaderDistance(Snapshot s) {
            s.buff.leaderDist = master != null && master.isAlive() && WorldScope.same(master, p) ? p.distanceTo(master) : Double.NaN;
        }

        private long inventoryFacts(Snapshot s) {
            long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            // 背包指纹（snapshot_on_demand.md S1）：下面的选择器扫描、MaceProbe 的物品格与摔落保护只由它决定，代数没变就用上次的
            long invGen = InvPrint.ON ? invPrint.observe(p) : -1;
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile && invGen >= 0) io.github.noncontextual.playerecho.brain.core.Prof.count("s1:invSame", invGen == scanGen ? 1 : 0);
            if (invGen < 0 || invGen != scanGen) {
                scanInv(scan, p);
                scanGen = invGen;
            } else if (InvPrint.VERIFY) {
                int[] fresh = new int[SCAN];
                scanInv(fresh, p);
                InvPrint.check("invScan", java.util.Arrays.equals(fresh, scan), java.util.Arrays.toString(fresh) + " vs " + java.util.Arrays.toString(scan));
            }
            // Eat 的选择器：金苹果（普通的优先）/ 附魔金苹果 / 食物，默认 kit 的固定格优先（与输入层执行时查的同一个函数）
            if (scan[0] >= 0) s.inv.slots.put(ItemIds.HEAL, scan[0]);
            if (scan[1] >= 0) s.inv.slots.put(ItemIds.HEAL_ENCHANTED, scan[1]);
            if (scan[2] >= 0) s.inv.slots.put(ItemIds.FOOD, scan[2]);
            // 同三个选择器在背包主区的第一格（hotbar_v2 §1 inv.where：可行看整个背包，出手前由 Fetch 取上来）
            if (scan[3] >= 0) s.inv.packSlots.put(ItemIds.HEAL, scan[3]);
            if (scan[4] >= 0) s.inv.packSlots.put(ItemIds.HEAL_ENCHANTED, scan[4]);
            if (scan[5] >= 0) s.inv.packSlots.put(ItemIds.FOOD, scan[5]);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:invScan", pt);
            return invGen;
        }

        private void ceremonyFacts(Snapshot s, boolean escrow) {
            long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            s.ceasefire = u.ceasefire();
            s.stand = u.standing();
            s.standAway = u.standAway(p);
            long cpt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            CeremonyItems.fill(s.ceremony, p, u.posture(), u.forced(), u.equip(), u.inStealthStance(), u.wearingArmour(), master);
            cpt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("cer:items", cpt);
            armorProbe.fill(s.wear, p, u.equip().armorOff() || u.wearingArmour(), escrow);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("cer:wear", cpt);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:ceremony", pt);
        }

        private void crosshairAndCrowd(Snapshot s, long tick, StagedSnapshot frame) {
            long pt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            Snapshot.EnemyView e = s.target();
            if (e != null) {
                meleeFacts(p, u, e, frame == null ? null : frame.reach(), frame == null ? null : frame.prepared(), false);
                if (InputSession.stats && e.crosshair) {
                    Vec3 l = e.lead();
                    if (!BotInput.aimsAt(p, u.target, new net.minecraft.world.phys.Vec3(l.x(), l.y(), l.z()))) u.triggers.count("xh:leadShift");
                }
                // 拟人统计：准星不在目标上时分原因——插值碰撞箱上没有、真实碰撞箱上有（瞄的是服务端位置）/ 两个都没有（xh:leadShift 见上）
                if (InputSession.stats && e.inReach && !e.crosshair) {
                    u.triggers.count(Crosshair.aimsAtReal(p, u.target) ? "xh:realOnly" : "xh:none");
                    // 水平角：当前朝向 → 画出来的碰撞箱中心；瞄准点（技能的 nearestPoint）→ 画出来的中心
                    net.minecraft.world.phys.Vec3 seen = BotInput.seenBox(p, u.target).getCenter();
                    Vec3 aimPt = e.nearestPoint(s.self.eye, 1.5);
                    double bSeen = Ballistics.yawTo(seen.x - p.getX(), seen.z - p.getZ());
                    double bAim = Ballistics.yawTo(aimPt.x() - p.getX(), aimPt.z() - p.getZ());
                    u.triggers.sample("xh:lookVsSeen", Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - bSeen)));
                    u.triggers.sample("xh:aimPtVsSeen", Math.abs(net.minecraft.util.Mth.wrapDegrees(bAim - bSeen)));
                }
            }
            pt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("host:crosshair", pt);
            u.crowdView(p, s, tick);
            io.github.noncontextual.playerecho.brain.core.Prof.lap("host:crowdView", pt);
        }

        @Override
        LivingEntity target() {
            return u.target;
        }

        /** 4c：目标看不见时（走向估计位置、四处看）也不加跟踪漂移 */
        @Override
        boolean steadyLook() {
            return u.target == null || !u.targetSeen();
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
            if (p != null && u.dueAt(p.level().getServer().getTickCount())) return true;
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

    /** 逐兵追查（NavTrace，combat_nav.md §1）：起搜索那一刻本 tick 快照里的需要、主技能、兵种、kit、目标看没看见与距离档（同 StateProf 的档）、目标离地 */
    String traceCtx() {
        Snapshot s = snap;
        if (s == null) return "need=- main=- role=" + role() + " kit=- tgt=none dist=- tgd=-";
        Snapshot.EnemyView t = s.target();
        String tgt = t == null ? "none" : t.visible ? "seen" : "lost";
        String dist = t == null ? "-" : t.dist > 16 ? "far" : t.dist > 6 ? "mid" : t.inReach ? "reach" : "near";
        return "need=" + s.need + " main=" + s.primary + " role=" + role() + " kit=" + s.self.kitClass + " tgt=" + tgt + " dist=" + dist
                + " tgd=" + (t == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f", t.dist)) + " tog=" + (t == null ? "-" : t.onGround ? "1" : t.gliding ? "g" : "0");
    }

    /** 下高处的感知：寻路器的"想下去" + DescendProbe 读地形；背包界面开没开只有输入层知道 */
    void senseDescend(Snapshot s, long tick, Navigator nav) {
        int now = p.level().getServer().getTickCount();
        long dt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        nav.dropSignals(dropEmergency(s, now), descend == null || !descend.noMethod());
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:signals", dt);
        nav.traceSnap(p, now);
        if (Navigator.trace.enabled() && nav.traceHost == null) nav.traceHost = this::traceCtx;
        boolean wanted = nav.descendWanted(now, p);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:wanted", dt);
        net.minecraft.world.phys.Vec3 goal = nav.descendGoal();
        boolean active = descend != null && descend.active();
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.descend(p, wanted, goal, active);
        var motor = BotInput.of(p).aim;
        probe.turn = motor == null ? null : motor::turnTicks;
        probe.solve = descend == null || descend.solverWanted();
        probe.misses = descend == null ? java.util.List.of() : descend.pearlMisses();
        probe.fill(s.descend, p, wanted, goal, active, tick);
        dt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("desc:probe", dt);
        s.descend.screenOpen = InventoryInput.inventoryOpen(p);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("desc:screen", dt);
    }

    /** 最近一次挨近战的 tick 与攻击者（跳下规则的紧急 b） */
    private int meleeAt = Integer.MIN_VALUE;
    private net.minecraft.world.entity.Entity meleeBy;

    /**
     * 跳下规则的紧急信号（docs/NAVIGATION.md §3.4）：a 情境是 ESCAPE（低血撤退）且敌人在 escapeEnemyDist 内；
     * b hitWindow tick 内挨过近战（伤害源的直接来源就是攻击者本人）且攻击者还在触及内（站着不动就是挨连招）
     */
    private boolean dropEmergency(Snapshot s, int now) {
        var jump = ContentRegistry.get().skill("descend").json.getAsJsonObject("jump");
        if (s.self.freshHit) {
            var src = p.getLastDamageSource();
            if (src != null && src.getEntity() instanceof LivingEntity a && src.getDirectEntity() == a) {
                meleeAt = now;
                meleeBy = a;
            }
        }
        Snapshot.EnemyView t = s.target();
        boolean escape = s.situation == io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE && t != null
                && t.dist <= jump.get("escapeEnemyDist").getAsDouble();
        boolean comboed = meleeBy != null && meleeBy.isAlive() && now - meleeAt <= jump.get("hitWindow").getAsInt()
                && Crosshair.inReach(p, meleeBy, Range.MELEE_REACH);
        return escape || comboed;
    }

    /** segment 的改写通道表（按 Channel 序号，null = 没写；written 的出参，每宿主复用，用完即弃不跨调用） */
    private final Object[] segWritten = new Object[CHANNELS.length], segRewritten = new Object[CHANNELS.length];
    private static final Channel[] CHANNELS = Channel.values();

    void segment(Runnable body, IntentOwner owner) {
        BotInput in = BotInput.of(p);
        BotInput.Frame before = in.frame();
        body.run();
        List<BotInput.Action> acts = in.actionsSince(before.actions());
        Object[] w = segWritten;
        written(before, in.frame(), acts, w);
        for (Iterator<Intent> it = pending.iterator(); it.hasNext(); ) {
            Intent prev = it.next();
            if (!queued.containsKey(prev) && w[prev.channels().iterator().next().ordinal()] != null) it.remove();
        }
        Intent bundle = null;
        for (int i = 0; i < w.length; i++) {
            Object val = w[i];
            if (val == null) continue;
            Channel c = CHANNELS[i];
            if (c == Channel.HOTBAR || c == Channel.MOUSE_L || c == Channel.MOUSE_R) {
                if (bundle == null) bundle = Intent.of(owner);
                bundle.put(c, val);
            } else {
                pending.add(Intent.of(owner).put(c, val));
            }
        }
        // 仪态设了朝向时视角归仪态：旧代码「W + 转向路的方向」的 W 按它自己要看的方向换成世界方向（赶路 / 站位、NavService.walk、打法接近，hold_gaze_1108）
        BotInput.Frame after = in.frame();
        if (w[Channel.MOVE_PLANAR.ordinal()] instanceof Move && after.look() && io.github.noncontextual.playerecho.brain.core.ReturnDefenceLook.postureOwnsGaze(snap))
            io.github.noncontextual.playerecho.brain.core.ReturnDefenceLook.keepWorldDirection(pending, owner, after.yaw());
        if (bundle == null) return;
        for (Iterator<Intent> it = pending.iterator(); it.hasNext(); ) {
            Intent prev = it.next();
            if (!queued.containsKey(prev) || Collections.disjoint(prev.channels(), bundle.channels())) continue;
            if (!bundle.has(Channel.HOTBAR) && prev.has(Channel.HOTBAR)) bundle.put(Channel.HOTBAR, prev.get(Channel.HOTBAR));
            List<BotInput.Action> all = new ArrayList<>(queued.remove(prev));
            all.addAll(acts);
            acts = all;
            Object[] rw = segRewritten;
            written(before, before, acts, rw);
            for (int i = 0; i < rw.length; i++) if (rw[i] != null) bundle.put(CHANNELS[i], rw[i]);
            it.remove();
        }
        queued.put(bundle, acts);
        pending.add(bundle);
    }

    @Override
    public int hotbarTarget(Object v) {
        if (v instanceof InputWriter.Hotbar h) return h.swap() ? io.github.noncontextual.playerecho.brain.core.Arbiter.HOTBAR_F : h.select();
        if (v instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot h) return h.slot();
        if (OffhandSwap.F.equals(v)) return io.github.noncontextual.playerecho.brain.core.Arbiter.HOTBAR_F;
        if (!(v instanceof String s) || p == null) return -1;
        int k = snap == null ? -1 : snap.inv.slotOf(s);
        if (k >= 0) return k;
        return s.startsWith("#") ? BotInput.hotbar(p, it -> s.substring(1).equals(SnapshotBuilder.itemClass(it)))
                : BotInput.hotbar(p, it -> !it.isEmpty() && s.equals(SnapshotBuilder.id(it)));
    }

    @Override
    public void flush(IntentSink out) {
        for (Intent it : pending) out.submit(it);
    }

    @Override
    public void write(List<Intent> granted) {
        BotInput in = BotInput.of(p);
        in.restore(base);
        InputWriter.write(p, in, granted, queued);
        last = in.frame();
    }

    /** LOD 的每 tick 例外（远档、轻档共用）：只回填移动的 LOD 帧代替不了的状态 */
    boolean everyTick() {
        // LOD 回填不重放跳跃；爬梯需要持续按空格，并逐 tick 把身体收在梯列里。
        if(p.onClimbable())return true;
        // 下高处时每 tick 决策：落地风弹 / 水桶的出手 tick 不能被降频跳过（审计 #4）
        if (descend != null && (descend.active() || snap != null && snap.descend.wanted)) return true;
        // 进门瞬间与选中的门前 5 格内：门底框常比地面高 1 格，远档跳帧不重放跳跃会贴着底框滑过去（gn3_fixed lkK7，gate_network_1210 §11.2）
        if (p.portalProcess != null) return true;
        if (this instanceof Soldier soldier && soldier.travel.gate != null
                && soldier.travel.gate.entry().sub(new Vec3(p.getX(), p.getY(), p.getZ())).horizontalLength() <= GATE_NEAR) return true;
        return this instanceof Soldier soldier && soldier.restock != null && soldier.restock.active();
    }

    /** 寻路器在忙（轻档排除）：沿路径走、搭路、挖 / 垫、修路、脱困 */
    boolean navBusy() {
        return false;
    }

    @Override
    public boolean far() {
        if (everyTick()) return false;
        LivingEntity t = target();
        double r = fullRateWithin();
        if (t != null && t.isAlive() && WorldScope.same(t, p) && t.distanceToSqr(p) <= r * r) return false;
        for (ServerPlayer q : p.level().players()) {
            if (q.getClass() == ServerPlayer.class && q.distanceToSqr(p) <= LOD_PLAYER * LOD_PLAYER) return false;
        }
        return true;
    }

    /** 轻档的宿主侧条件（perf_1106 P2），按实体此刻：没目标、站在地上、不在鞘翅 / 水 / 岩浆 / 载具上、没在用物品、寻路器不忙（不在走路径 / 搭挖 / 脱困）；爬梯与 far 的其余例外在 everyTick */
    @Override
    public boolean light() {
        if (p == null || target() != null || everyTick()) return false;
        return p.onGround() && !p.isFallFlying() && !p.isInWater() && !p.isInLava() && !p.isPassenger() && !p.isUsingItem() && !navBusy();
    }

    @Override
    public void backfill() {
        BotInput.of(p).backfill(last, p);
    }

    /** P4-0 计数：只读实体与寻路器状态；敌对按队伍判（!isTeammate），不走 Stance（有状态） */
    @Override
    public boolean engaged() {
        if (p == null) return true;
        if (p.hurtTime > 0 || !p.onGround() || p.isFallFlying() || p.isInWater() || p.isInLava() || p.isPassenger() || p.isUsingItem() || navBusy()) return true;
        for (ServerPlayer q : p.level().players())
            if (q != p && q.isAlive() && !q.isSpectator() && q.distanceToSqr(p) <= 32 * 32 && !BotUnit.relations.friendly(p, q)) return true;
        return false;
    }

    /** a → b 之间改过的通道及其末值，写进 out（按 Channel 序号，没改的为 null） */
    private void written(BotInput.Frame a, BotInput.Frame b, List<BotInput.Action> acts, Object[] out) {
        java.util.Arrays.fill(out, null);
        if (a.forward() != b.forward() || a.strafe() != b.strafe()) out[Channel.MOVE_PLANAR.ordinal()] = new Move(b.forward(), b.strafe());
        if (a.jump() != b.jump()) out[Channel.JUMP.ordinal()] = b.jump();
        if (a.sprint() != b.sprint()) out[Channel.SPRINT.ordinal()] = b.sprint();
        if (a.sneak() != b.sneak()) out[Channel.SNEAK.ordinal()] = b.sneak();
        if (a.look() != b.look() || Float.compare(a.yaw(), b.yaw()) != 0 || Float.compare(a.pitch(), b.pitch()) != 0) {
            // 旧代码在这段里自己设的 aimSteady / aimTol（Navigator.bridgeRun）随 LOOK 带过去：InputWriter 先 restore 再写，否则这两个旗标丢掉，
            // 盯着靶子时按跟踪算 OU 漂移、容差 0 不修，搭路的偏航漂 ±40°（0.8.0 part 9）
            BotInput live = p == null ? null : BotInput.of(p);
            boolean ownSteady = live != null && live.aimSteady;
            out[Channel.LOOK.ordinal()] = new InputWriter.Look(b.look(), b.yaw(), b.pitch(), steadyLook() || ownSteady, ownSteady ? live.aimTol : 0);
        }
        if (a.select() != b.select() || a.swap() != b.swap() || a.slotLock() != b.slotLock()) {
            out[Channel.HOTBAR.ordinal()] = new InputWriter.Hotbar(b.select(), b.swap(), b.slotLock());
        }
        Button l = null, r = null;
        for (int i = 0, n = acts.size(); i < n; i++) {
            BotInput.Kind k = acts.get(i).kind();
            // 背包界面点格子不属于鼠标通道（还没有技能用它）
            if (k == BotInput.Kind.INVENTORY) continue;
            if (LEFT.contains(k)) {
                if (l != Button.CLICK) l = k == BotInput.Kind.CLICK ? Button.CLICK : k == BotInput.Kind.BLOCK ? Button.HOLD : l == null ? Button.RELEASE : l;
            } else {
                r = k == BotInput.Kind.USE ? Button.HOLD : k == BotInput.Kind.USE_ON_BLOCK ? Button.CLICK : Button.RELEASE;
            }
        }
        if (l != null) out[Channel.MOUSE_L.ordinal()] = l;
        // 旧代码只"按住右键"、这一 tick 没发动作时也要把按住写出去：basis 帧（AI 改写前）的右键永远是松的，
        // 不写出去就等于每 tick 松手——举盾会变成一闪一闪（4q，作者 10-28「盾不应该是长按吗」）
        if (r == null && b.useHeld()) r = Button.HOLD;
        if (r != null) out[Channel.MOUSE_R.ordinal()] = r;
    }

    /**
     * [slot-sit] 诊断（fix-designs R4-8，-Dplayerecho.debug 时装上，只读）：锤兵在空中、且空战在砸（MaceAir strike）或换需要后 40 tick 内，每决策 tick 一行——
     * SLOT_SIT 保留值（engageSlot 门读 !SLOT_SIT、engageSlotEscape 读 SLOT_SIT）与它的两个输入（续做中、敌压逃生），两个挂载的门 / allowed / continues，
     * 本 tick MOUSE_L 的申请与授予；出锤反射这一 tick 没出锤的原因（AirSmash.block，fix-designs R5-1：CLICK = 出了）
     */
    public static void slotSitDiag(BrainHost host, io.github.noncontextual.playerecho.brain.Brain b) {
        if (!(host instanceof Soldier sol) || sol.mace == null || sol.mace.slot == null || sol.snap == null || sol.snap.self.onGround) return;
        String air = sol.mace.air == null ? "-" : sol.mace.air.phase();
        long age = b.needAge();
        if (!"strike".equals(air) && age > 40) return;
        boolean cont = io.github.noncontextual.playerecho.brain.skill.mace.FlightMountGate.continuing(sol.mace.continuation(), sol.mace.slot.busy());
        ModLog.LOG.info("[slot-sit] {} t{} need={} age={} air={} SLOT_SIT={} continuing={} escapeSit={} smash={}{}", host.name(), sol.snap.tick, sol.snap.need, age,
                air, sol.slotSit.held(), cont, io.github.noncontextual.playerecho.brain.core.SituationTags.pressedAvoid(sol.snap),
                sol.mace.smash == null ? "-" : sol.mace.smash.block(), b.mountLine(sol.mace.slot));
    }
}
