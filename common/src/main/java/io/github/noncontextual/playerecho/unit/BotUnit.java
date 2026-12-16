package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.world.TargetMode;
import io.github.noncontextual.playerecho.brain.data.JsonReq;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.skill.style.CrossbowStyle;
import io.github.noncontextual.playerecho.brain.skill.style.StyleDecl;
import io.github.noncontextual.playerecho.move.LeaderBeds;
import io.github.noncontextual.playerecho.move.LeaderDeck;
import io.github.noncontextual.playerecho.move.LeaderFooting;
import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.LeaderTrails;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.RoadWork;
import io.github.noncontextual.playerecho.move.Survival;
import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.control.CrossbowAmmo;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Hands;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputGuard;
import io.github.noncontextual.playerecho.input.InputHazard;
import io.github.noncontextual.playerecho.input.InputHost;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.world.TeamCache;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.assign.CrowdDraw;
import io.github.noncontextual.playerecho.brain.core.CrowdRule;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import io.github.noncontextual.playerecho.brain.perception.PlayerIndex;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import io.github.noncontextual.playerecho.brain.control.nav.Gait;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.data.SkillDef;
import io.github.noncontextual.playerecho.brain.skill.Triggers;
import io.github.noncontextual.playerecho.brain.skill.ranged.CrossbowPlan;
import io.github.noncontextual.playerecho.brain.core.CallOut;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.core.Hearing;
import io.github.noncontextual.playerecho.brain.core.TargetMemory;
import io.github.noncontextual.playerecho.brain.perception.Seen;
import io.github.noncontextual.playerecho.brain.perception.HitCue;
import io.github.noncontextual.playerecho.brain.perception.SoundTape;
import io.github.noncontextual.playerecho.brain.core.Notice;
import io.github.noncontextual.playerecho.brain.core.ViewDelay;
import io.github.noncontextual.playerecho.brain.core.Dist;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.TargetSelector;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.control.route.Goals;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.InvPrint;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/**
 * 一名 Bot 在世界中的行动逻辑，适用于所有阵营。
 *
 * - 士兵：剑盾近战。触及内、看得见目标之后的出手（跳劈、疾跑一击、普通、斧子破盾）、侧移、举盾、瞄准由 C5 技能做
 *   （brain/skill/melee、brain/control，docs/SKILLS.md §11.4 C5）；接近、弩、等龙是 FIGHT 打法（brain/skill/style，s2_design S2b）经共用接近原子调这里的零件
 *   （NavService 的 FightPort 一侧）。待命、追猎、阵型、游击后撤窗口、跟随与追击后归队是命令层（brain/core/CommandLayer，§6.7，C7），无目标时的移动是指令技能。
 * - 带弩 + 烟花的兵（作者 Q2：看物品不看军衔；kit 里只有将军带）：多重射击弩，副手的黑色烟花当弹药，真装填、真消耗；副手打空就选快捷栏的备用烟花按 F 补上，全部打光改剑盾近战；
 *   保持 8-16 格距离压制；自己人在弹道 / 落点附近时按各自的容忍度（习惯 volley.allyRisk）决定射或横移换角度；目标贴到 5 格内换剑近战，副手换成盾，拉开到 8 格外再换回烟花。
 * - 指挥官（及人物、独立重锤手）：同一个士兵宿主，背包里有锤时锤战技能包（MacePack：空战入口、出锤、换装、落地恢复）在跑；地面上的接近与游击后撤走这里的近战段。
 * 被动行为（回血、图腾、饥饿、闲逛）见 Survival；走路见 Navigator（docs/NAVIGATION.md），挖 / 搭只是路径里的步骤。
 *
 * 背包取出生时确定的 kit 和玩家覆盖，
 * 武器、补给按类型在快捷栏里找，换武器 = 选快捷栏格；kit 缺了某样就退化（没弩近战、没剑用斧）。全部操作走 BotInput 按键：
 * 出手按原版准星（实体触及 3.0，被方块挡住无效），准星落在目标上才按左键；暴击靠真跳，下落中（fallDistance > 0）出手。
 */
public class BotUnit implements io.github.noncontextual.playerecho.brain.control.route.Goals.Holder, InputHost.Unit {
    static UnitObserver observer;
    static UnitRelations relations;
    public static UnitDirectory directory;
    static UnitBossFacts bossFacts = UnitBossFacts.NONE;

    public static void wireBossFacts(UnitBossFacts facts) {
        bossFacts = facts;
    }

    static UnitGlide glide;

    public static void wireGlide(UnitGlide tasks) {
        glide = tasks;
    }

    public Object movementTask(ServerPlayer player) {
        Object task = glide.taskOverride(this, player);
        if (task != null) return task;
        var state = orderHeard;
        return state == null ? null : state.temp() != null ? state.temp() : state.order();
    }

    public static SwimControl swimControl(ServerPlayer player) {
        BotUnit unit = directory.player(player);
        return unit == null ? null : unit.nav().swim;
    }

    public static void wireDirectory(UnitDirectory registry) {
        directory = registry;
    }

    public static void wireRelations(UnitRelations policy) {
        relations = policy;
    }

    public static void wireObserver(UnitObserver unitObserver) {
        observer = unitObserver;
    }

    private static java.util.function.BiFunction<ServerPlayer, BotUnit, ServerPlayer> deploymentFollow;
    static java.util.function.BiPredicate<ServerLevel, BlockPos> gateBlock;

    public static void wireDeploymentFacts(java.util.function.BiFunction<ServerPlayer, BotUnit, ServerPlayer> follow,
                                           java.util.function.BiPredicate<ServerLevel, BlockPos> protectsBlock) {
        deploymentFollow = follow;
        gateBlock = protectsBlock;
    }

    public String incarnation = UUID.randomUUID().toString();
    /** 非战斗抽签（散布点）仍用全局随机源 */
    private static final Rng GLOBAL = GlobalRng.INSTANCE;
    /** EndTrial 和 GameTest 使用固定种子重放生成序列。 */
    public static Long testSeed;

    public final UUID id;
    public final long bornTick, seedEpoch;
    /** 这名兵的战斗随机流（docs/SKILLS.md §11.4 C5）：种子 = hash(UUID, 出兵 tick) */
    final Rng rng;
    /** 出兵时按技能配置抽好的 perUnit 习惯（§8.6） */
    public final HabitDraw.Result habits;
    /** B1a 感知（docs/SKILLS.md §3.7.2）：本兵 reaction 档的连续视图延迟与判断性反应，感知抽签用独立随机流（不扰动战斗流） */
    public final ViewDelay viewDelay;
    public final Dist judge;
    final Rng perceptionRng;
    /** 0.8.0 part 7 防锤的随机流（独立于战斗流） */
    final Rng defenceRng;
    /** 空闲（Idle 技能）的随机流，独立于战斗流 */
    final Rng idleRng;
    /** compose 行军 / 间隙（ComposeDrive）与常态举盾分段抽签的独立随机流（AC-COMP-*，不动战斗流的抽签序列） */
    final Rng composeRng, shieldRng;
    /** R4-10 暴击流每次起跳换不换边的抽签（Footwork，独立一条流，不扰动战斗流） */
    final Rng sideRng;
    /** 走边保护档位失误的抽签（InputGuard，determinism.md §4）：原来是每个身体一个无种子 Random，同种子两次运行不同 */
    final java.util.Random edgeRng;
    /** 走过边时靠边习惯按不按（BotInput.edgePass）抽签用的每兵固定 U(0, 1) */
    private final double edgePassU;

    public double hopChance, hopLateOk;
    private final Rng hopRng;
    /**
     * 本兵的原版视野设置（竖直视角，习惯 view.fov，作者 10-26「视角宽度 90，我平时都 90」）换算出的 16:9 屏幕水平 / 竖直半角（度）：
     * "在视野里"一律按它（注意到、举盾挥手看不看得见、名牌在不在屏幕上、喊话后看见攻击者）
     */
    public final double noticeFov, noticeFovV;
    final Seen vision;
    /** 被打的 HIT_BY 经 r_judge 送达、打中别人的 XHAIR（first_principles_1104 C8'）；本 tick 送达的攻击者 / 左键落在的实体（没有为 −1） */
    private final io.github.noncontextual.playerecho.brain.core.HitReaction hits = new io.github.noncontextual.playerecho.brain.core.HitReaction();
    private int hitBy = -1, xhairHit = -1;
    /** HIT_BY 的 r_judge 抽签与 XHAIR 换不换的掷签：各一条新随机流（C8'，不改已有流的序列） */
    private final Rng hitRng, xhairRng;
    /** 本兵的技能触发记录（1b，拟人统计读） */
    public final Triggers triggers = new Triggers();
    public final UnitRank rank;
    public final UnitSpec spec;
    public final Origin origin;
    public final UUID owner;
    /** 命令层（§6.7）：待命 Hold、追猎 Hunt、阵位、游击后撤窗口、跟随 / 归队 */
    public final CommandLayer command;
    /** 小队喊话的收件箱与自己喊过的冷却（§6.10） */
    public final CallOut callOut = new CallOut();
    public final RaidFavor favor = new RaidFavor(); // UNIFY1211 §2
    /** 出兵后这几 tick 内传送门不收自己（刚从门框内部走出来） */
    public int portalGuard;
    /** 成对出门后先走到的点（LeaderArmy.stepOut）；不在走这一段为 null */
    public UnitOrders.GateStep gateStep;
    /** 本 tick 的命令视图（leader_commands §10.3，宿主准备阶段合成）；anchor = 非领袖锚点时的固定首领记录，null = 跟 master */
    public io.github.noncontextual.playerecho.brain.core.OrderView view = io.github.noncontextual.playerecho.brain.core.OrderView.NONE;
    public CommandLayer.Leader anchor;
    /** M8 目标板（route/Goals）：本兵往哪去的唯一出口；寻路器的终点只从这里读 */
    public final io.github.noncontextual.playerecho.brain.control.route.Goals goals = new io.github.noncontextual.playerecho.brain.control.route.Goals();
    /** W4 idle watch */
    public final IdleWatch idleWatch = new IdleWatch();
    /** 命令层这一 tick 的终点是什么（begin 记，travel 登记 Goal 时用）：仪式站位、牵引区回区心、到站半径、朝向 */
    private boolean goalCeremony, goalLeash;
    private double goalArrive;
    private float goalYaw = Float.NaN;

    @Override
    public io.github.noncontextual.playerecho.brain.control.route.Goals goals() {
        return goals;
    }
    /** 跟随第 N 队时过门看的那名目标编队成员（LeaderArmy.view 每 tick 设，leader_commands §4.1）；不跟随编队为 null */
    public UUID squadLead;
    private final UUID[] anchorIds = new UUID[7];
    /** 听到（§4.5，只在内存）：已听到的编队状态与序号、所在编队、排好的听到 tick（−1 = 没排） */
    public UnitOrders.State orderHeard;
    public int heardSeq, heardSquad = -1;
    /** 还没听到最新一条常驻指令时按旧指令用的点（LeaderArmy.order 下令时留的副本，听到后清掉；只在内存） */
    public UnitOrders.Pts heardPts;
    public long hearAt = -1;
    /** 领袖命令的每兵抽签（LeaderDraws）：独立随机源，出兵时抽习惯；听到命令时才再抽 */
    private final java.util.SplittableRandom cmdRng;
    /** 自由活动的漫步目的地（FreeRoam）用的随机流：和命令流分开，自由活动以外一次也不抽 */
    public final java.util.SplittableRandom roamRng;
    public final FreeRoam roam = new FreeRoam();
    public final double hearHabit, holdLeash, switchInMelee, searchRadius;
    /** 攻击（§4.2）的本兵状态：哪一次攻击、已知位置（刷新时换）、看见过没有、最后看见的 tick 与位置、搜索中心与当前搜索点 */
    private long atkId = -1;
    private UnitOrders.Pt atkKnown;
    boolean atkSeen;
    private long atkLastSeen = Long.MIN_VALUE / 2;
    private net.minecraft.world.phys.Vec3 atkBase, atkSearch;
    /** 近身时的一次掷签：0 未掷，1 换去打攻击目标，2 先打完当前对手（finishId） */
    int meleeRoll;
    int finishId = -1;
    /** 攻击目标的实体编号（听喊话时比对）；本 tick 在按追猎打它；本 tick 只打贴身与反击记录里的（还没看见、或先打完） */
    private int atkEntity = -1;
    private boolean atkHunt;
    boolean atkRestrict;
    public static final double ATTACK_ARRIVE = 4, BUSY_WITHIN = 4.5, ATTACK_SIGHT = 128, ATTACK_PROBE_NEAR = 48;
    /** 看不见攻击目标后还按追猎打它的 tick 数（之后去最后看见的位置找） */
    static final int ATTACK_LOSE_GRACE = 10;
    /** 弩打法的贴身滞回（≤ closeEnter 进入，> closeExit 退出；作者 Q5：贴身时换近战打法） */
    private final CrossbowStyle.CloseLatch closeLatch =
            new CrossbowStyle.CloseLatch(NullTuning.get().closeEnter, NullTuning.get().closeExit);
    public final Survival.State st = new Survival.State();
    private final Navigator nav;
    public final SoldierEquipment equipment;
    /** begin() 本 tick 找到的目标与派生量，供后面三段使用 */
    public LivingEntity target;
    private double dist;
    private Player master;

    /** 此刻跟随的人（Relations 用） */
    public Player masterNow() {
        return master;
    }

    /**
     * 这名兵所属的军队（独立单位不属于军队，调用方先查 standalone）：登记生成的那一刻定下，构造时收下，之后不变，不从召唤者反推
     *（design/army_model.md §4.4；作者 11-15「兵认信物不认人」：召唤者之后当不当首领都不改兵的归属）
     */
    private final UnitMembership membership;

    public String faction() {
        return membership.faction();
    }

    public boolean survivesToken() {
        return spec.placement().survivesToken(faction());
    }

    public UnitMembership membership() {
        return membership;
    }
    /** 本 tick 命令层的输出 */
    private CommandLayer.Order order;
    public final LeaderBeds beds = new LeaderBeds();
    /** 上一 tick 有没有目标（脱离交战判定、[cmd] / [regroup] 日志用） */
    private LivingEntity lastTarget;
    private final io.github.noncontextual.playerecho.brain.core.Disengage disengage = new io.github.noncontextual.playerecho.brain.core.Disengage();
    /** 本 tick 新挨的那一下的攻击者（敌人），没有为 null */
    private LivingEntity freshAttacker;
    /** 亲眼见到的首领交手：首领打的对象 / 打首领的对象（实体 id）、见到的 tick 与当时它在哪（§6.10；4c：看不见时的估计位置从这里起） */
    private int seenTargetId = -1, seenTargetTick, seenAttackerId = -1, seenAttackerTick;
    private net.minecraft.world.phys.Vec3 seenTargetPos, seenAttackerPos;
    /** 4c 目标记忆（docs/SKILLS.md §3.8.2）：当前目标最后看见 / 听到的位置、外推、遗忘；随机流独立于战斗流 */
    public final TargetMemory memory;
    private final Rng memoryRng;
    /** 追猎方位的抽签（REALISM 叙事例外第 16 行）：独立随机流，不改变已有流的序列 */
    private final Rng huntRng;
    final Rng crowdRng;
    public final CrowdRule crowd = new CrowdRule();
    /** 4c 听觉（§3.8.3）：参数、送达后有效 tick；状态（上次取声音的 tick、排队、已送达、本 tick 送达）在 ear。总开关 HearingSwitch（11-12 起默认关） */
    private final Hearing.Params hearing;
    private final int hearKeep;
    final io.github.noncontextual.playerecho.brain.core.Ear ear = new io.github.noncontextual.playerecho.brain.core.Ear();
    /** 到了估计位置开始四处看时的中心朝向 */
    private double searchYaw = Double.NaN;
    private final Dist lookHold, lookSwing, orientTicks;
    /** 被打中那一刻攻击者的位置与 tick（HIT_BY 换到看不见的攻击者时记忆从这里起） */
    private record HitFrom(net.minecraft.world.phys.Vec3 at, int tick) {}

    private final Map<Integer, HitFrom> hitFrom = new HashMap<>();
    static final int HIT_FROM_KEEP = 60;
    /** Boss 军锁定期间被别的敌人近身打中时的反应（习惯 bossLock.onHit，作者 11-19；测试可直接改）；此刻改打的那名（null = 打锁定目标） */
    public io.github.noncontextual.playerecho.brain.core.LockReact.Mode lockReact;
    private final io.github.noncontextual.playerecho.brain.core.LockReact lockDivert = new io.github.noncontextual.playerecho.brain.core.LockReact();
    private LivingEntity lockOff;
    private UUID bossLockNow;
    private int bossLockAt = Integer.MIN_VALUE;
    /** Boss 锁定组里本兵此刻打的那名（JamatoBoss.lockFor 写，换人滞回用） */
    public UUID lockedOn;
    /** 每个打中过我的敌人最近一次打中的 tick（attackedRecently 读；超过 ConstraintChain.ATTACKED_WINDOW 清掉） */
    private final Map<Integer, Integer> struckBy = new HashMap<>();
    /** 在应的呼救（first_principles_1104 C9：跑过去 / 站住转头找喊话里的攻击者，亲眼看见才采纳；有目标就不接新的） */
    private final io.github.noncontextual.playerecho.brain.core.HelpCall answer = new io.github.noncontextual.playerecho.brain.core.HelpCall();
    private io.github.noncontextual.playerecho.brain.core.HelpCall.Params helpParams;
    /** 呼救延迟的抽签：一条新随机流（C9 起收得到呼救的兵变多、有目标的不再收，不让收几声改动 rng 的序列） */
    private final Rng callRng;
    private ServerPlayer lastPlayer;

    /** 这名兵此刻的柱顶平台圈数（Crowd.platformRadius，每 tick 由宿主给 Navigator）；不是 NULL 兵按最小圈数 */
    static int platformRings(ServerPlayer p) {
        BotUnit u = directory.player(p);
        return u == null ? io.github.noncontextual.playerecho.brain.core.Crowd.PLATFORM_MIN : u.nav().platformR();
    }

    /** 上一次决策时的玩家实体（NullArmy.crowd 数人用）；还没决策过为 null */
    public ServerPlayer lastSeenPlayer() { return lastPlayer; }
    private final int calloutLook;
    private CallOut.Params calloutParams;
    /** 命令段本 tick 让兵在阵位附近闲着（Idle 技能读，快照 idle.on） */
    public boolean idleGate;
    /** 本 tick 命令层在赶路去阵位（compose 行军，AC-COMP-1） */
    public boolean marching;

    /** 寻路器这一 tick 看路不需要精确朝向（compose 行军） */
    public boolean navLookFree(int now) {
        return nav.lookFreeAt == now;
    }
    /** 本 tick 的空闲只环顾、不走（归队前的停顿） */
    boolean idleLookOnly;
    /** 最近一次空手捶我的自己人 / 首领（实体 id、tick；docs/SKILLS.md §4.7 Idle 社交层）；最近一次跟敌人有关的 tick（有目标、挨敌人打） */
    int pokedBy = -1, pokedAt;
    private int lastEnemyContact = Integer.MIN_VALUE / 2;
    boolean pokedByLeader;
    /** 上一 tick 命令层是否"远处走不回来、就地驻扎"（AC-RET-1）。 */
    private boolean cantReturnPrev;
    private static final Map<UUID, Integer> CANT_RETURN_SENT = new HashMap<>();
    private static final Set<BotUnit> CANT_RETURN_PENDING = new java.util.LinkedHashSet<>();
    public static final int PATH_LOST_GAP = 40;
    /** 进入"路径丢失"时的位置：原地（≤ LOST_SAME 格）再次丢失 = 持续丢失，不再入队；走开 > LOST_MOVED 格才重新计（leader_commands §9.1.1「持续丢失不重复提醒」） */
    private net.minecraft.world.phys.Vec3 lostAt;
    static final double LOST_SAME = 2, LOST_MOVED = 4;
    /** Queue each newly lost member; simultaneous failures must not hide each other's names. */
    private void cantReturnNotice(net.minecraft.world.phys.Vec3 at, int now) {
        // 爬回去做不到（ColumnClimb 在台下等）也是回不来：命令层不收工（兵站着等），提示照发一次
        boolean cant = command.cantReturn() || nav.climbInfeasible(now);
        if (lostAt != null && at.distanceToSqr(lostAt) > LOST_MOVED * LOST_MOVED) lostAt = null;
        // 导航判不可达时会立刻重新判丢失（CommandLayer 不可达分支）：首领挪动清掉旧状态后，关在原地的兵当 tick 又丢失，这是同一次丢失（已报、未报都算）
        if (cant && !cantReturnPrev) {
            if (lostAt == null || at.distanceToSqr(lostAt) > LOST_SAME * LOST_SAME) { CANT_RETURN_PENDING.add(this); lostAt = at; }
        } else if (!cant) CANT_RETURN_PENDING.remove(this);
        cantReturnPrev = cant;
    }
    /** Called immediately before notification delivery, after command feedback has been queued. */
    public static void flushCantReturnNotices(MinecraftServer server, java.util.function.Predicate<ServerPlayer> busy,
                                       java.util.function.BiFunction<BotUnit, String, String> label,
                                       java.util.function.BiConsumer<ServerPlayer, String> notify) {
        int now = server.getTickCount();
        for (var it = CANT_RETURN_PENDING.iterator(); it.hasNext();) {
            var unit = it.next();
            var player = server.getPlayerList().getPlayer(unit.id);
            if (player == null || !player.isAlive() || player.isRemoved() || directory.player(player) != unit
                    || !unit.command.cantReturn() && !unit.nav.climbInfeasible(now) || unit.command.held()) {
                it.remove(); continue;
            }
            if (!(unit.master instanceof ServerPlayer lead) || server.getPlayerList().getPlayer(lead.getUUID()) != lead
                    || busy.test(lead)) continue;
            Integer last = CANT_RETURN_SENT.get(lead.getUUID());
            if (last != null && now >= last && now - last < PATH_LOST_GAP) continue;
            String name = player.getName().getString();
            String squad = unit.standalone() ? "独立" : label.apply(unit, name);
            notify.accept(lead, squad + "-" + name + " 路径丢失");
            CANT_RETURN_SENT.put(lead.getUUID(), now);
            it.remove();
        }
    }
    public static void clearCantReturnNotices() {
        CANT_RETURN_PENDING.clear(); CANT_RETURN_SENT.clear();
    }
    private static int pillarRest(io.github.noncontextual.playerecho.brain.data.ResolvedProfile h) {
        var node = h.habitTree().getAsJsonObject("realism");
        if (node == null || !node.has("pillarRestByTier")) return 0;
        var values = node.getAsJsonArray("pillarRestByTier");
        int tier = (int) Math.max(0, Math.min(3, Math.round(h.required("tier.bridge"))));
        return values.isEmpty() ? 0 : (int) Math.round(values.get(Math.min(tier, values.size() - 1)).getAsDouble() * h.required("realism.pillarRestK"));
    }
    final SoldierVolley volley;
    /** 对着举起的盾不射（0.9.3 F1）：已上弦的这一发拿住等盾放下的状态，同 BowShot 的那份 */
    private final io.github.noncontextual.playerecho.brain.skill.ranged.ShieldHold crossbowShield = new io.github.noncontextual.playerecho.brain.skill.ranged.ShieldHold();
    /** 目标保持与换目标（§6.10），参数读本兵的习惯 target.* */
    public final Targeting targeting;
    /** 归队（v3_contracts §7）：需要层开、命令层给 REGROUP、跟随视距圈的只自卫读，三处同一份（快照经 contractFacts 绑它） */
    public final io.github.noncontextual.playerecho.brain.core.ReturnCommitment returns = new io.github.noncontextual.playerecho.brain.core.ReturnCommitment();
    public final io.github.noncontextual.playerecho.brain.core.FollowCombatScope followCombat = new io.github.noncontextual.playerecho.brain.core.FollowCombatScope(returns);
    /** 交战目标层（FIGHT 需要的来源，v3.1 §2.2）：约束过滤与结论；感知来源仍是下面的 selectTarget */
    public final TargetLayer targets = new TargetLayer(this);
    private final ReachWatch reach = new ReachWatch();
    /** 将军横移的换向倒计时与方向 */
    private int strafe;
    private int strafeDir;
    /** 后撤的 step 原子：游击后撤窗口、弩兵贴脸后撤各一个 */
    private final io.github.noncontextual.playerecho.brain.control.StepAtom retreatStep = new io.github.noncontextual.playerecho.brain.control.StepAtom(),
            rangedStep = new io.github.noncontextual.playerecho.brain.control.StepAtom();
    /** 目标上一 tick 的位置和由此算出的每 tick 位移（看得见的信息），用来外推瞄准 */
    private UUID leadId;
    private net.minecraft.world.phys.Vec3 leadFrom;
    private net.minecraft.world.phys.Vec3 lead = net.minecraft.world.phys.Vec3.ZERO;
    /** slot：在阵型里的位置编号（包围角度、左右翼、V 字站位） */
    public BotUnit(UUID id, UnitRank rank, UUID owner, UUID hunt, int slot, long spawnTick, UnitSpec spec,
                       long epoch, UnitMembership membership, Origin origin, HabitDraw.Result resolved) {
        this.membership = java.util.Objects.requireNonNull(membership, "membership"); this.origin = java.util.Objects.requireNonNull(origin, "origin");
        // 0.6.1 前这里给游击 / 各自为战抽散布点（全局随机源两次）；散布点已由空闲站位取代（4h），照旧消耗两次，免得改变全局随机源的序列
        GLOBAL.nextDouble();
        GLOBAL.nextDouble();
        this.id = id;
        this.bornTick = spawnTick;
        this.seedEpoch = epoch;
        long seed = UnitSpec.seed(id, epoch);
        this.rng = io.github.noncontextual.playerecho.brain.core.DecisionRng.seeded(seed);
        ContentRegistry reg = ContentRegistry.get();
        this.spec = java.util.Objects.requireNonNull(spec, "spec");
        this.habits = java.util.Objects.requireNonNull(resolved, "resolved");
        this.equipment = new SoldierEquipment(habits.profile(), spec, seed);
        // 0.8.0 part 7 防锤的抽签（反应、ETA 噪声、应对、图腾）用另一条随机流，不改变战斗流的序列
        this.defenceRng = Rng.seeded(seed ^ 0x4D444546L);
        SkillDef reactDef = reg.skill("reaction");
        ProfParams react = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(t -> reactDef.tier(String.valueOf(t)), habits.profile().required("tier.reaction"));
        var rb = reg.skill("reaction").json.getAsJsonObject("base");
        this.judge = react.dist("judge");
        this.viewDelay = new ViewDelay(rb.get("observe").getAsInt() + rb.get("interp").getAsInt(), react.dist("simple"), rb.get("resampleTicks").getAsInt());
        // 视野设置每兵一次，另一条随机流（不改变已有习惯的抽签序列）
        double fov = habits.profile().need("view.fov");
        this.noticeFov = Notice.horizontalHalf(fov, Notice.ASPECT);
        this.noticeFovV = Notice.verticalHalf(fov);
        vision = new Seen(noticeFov, noticeFovV);
        this.perceptionRng = Rng.seeded(seed ^ 0xB1A5EEDL);
        // 4c：记忆与听觉的抽签用另一条随机流（不改变已有习惯与战斗、感知流的序列）
        this.crowdRng = Rng.seeded(seed ^ CrowdDraw.SEED ^ 0x5EEDL);
        this.memoryRng = Rng.seeded(seed ^ 0x4C4C4C4CL);
        this.huntRng = Rng.seeded(seed ^ 0x4B0B7L);
        this.hitRng = Rng.seeded(seed ^ 0x41B7L);
        this.xhairRng = Rng.seeded(seed ^ 0x8A12L);
        this.callRng = Rng.seeded(seed ^ 0xCA11L);
        io.github.noncontextual.playerecho.brain.data.ResolvedProfile hv = habits.profile();
        this.memory = new TargetMemory(new TargetMemory.Params((int) hv.required("memory.extrapTicks"), hv.dist("memory.forgetMean").sample(memoryRng),
                hv.required("memory.searchHazard"), hv.required("memory.arriveRadius"),
                (int) hv.required("memory.graceTicks")));
        this.hearing = new Hearing.Params(hv.required("hearing.minGain"), hv.required("hearing.sureGain"), hv.required("hearing.bearingSd"),
                hv.required("hearing.bearingPerBlock"), hv.required("hearing.distSigma"), hv.required("hearing.frontBack"));
        this.hearKeep = (int) hv.required("hearing.keepTicks");
        this.lookHold = hv.dist("memory.lookHold");
        this.lookSwing = hv.dist("memory.lookSwing");
        this.orientTicks = hv.dist("memory.orientTicks");
        // 0.6.0：准星下是自己人时忍住不点的概率（每兵一次，另一条随机流，不改变已有习惯的抽签序列）
        hv.set("attack.allyAvoid", hv.dist("attack.allyAvoid").sample(Rng.seeded(seed ^ 0xA11EL)));
        this.idleRng = Rng.seeded(seed ^ 0x1D1EL);
        this.composeRng = Rng.seeded(seed ^ 0xC0E5EL);
        this.shieldRng = Rng.seeded(seed ^ 0x5D1E1DL);
        this.sideRng = Rng.seeded(seed ^ 0x51DE5L);
        this.edgeRng = new java.util.Random(seed ^ 0xED6E5L);
        this.edgePassU = new java.util.Random(seed ^ 0xED6E5A55L).nextDouble();
        this.hopChance = io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.chance(habits.profile().required("xbowHop.rate"),
                habits.profile().num("xbowHop.tier." + (int) Math.round(habits.profile().num("tier.base", 1)), 1));
        this.hopLateOk = habits.profile().required("xbowHop.lateOk")
                * habits.profile().num("xbowHop.lateOkTier." + (int) Math.round(habits.profile().num("tier.base", 1)), 1);
        this.hopRng = Rng.seeded(seed ^ 0x40B0B0L);
        this.volley = new SoldierVolley(NullTuning.get().volleyAllyRisk.sample(rng), rng);
        // 选目标、直走 / 接足迹检查、LOD、掉落物扫描的错峰相位：按首领登记顺序轮转（P1，Stagger），起点是全服第一次登记的 tick，
        // 不跟全服绝对 tick 走（否则同一场景早几 tick 出兵就换一个相位，GameTest 按随机顺序跑时每次结果不同）
        this.phase = io.github.noncontextual.playerecho.brain.core.Stagger.next(owner, spawnTick);
        this.targeting = new Targeting(habits.profile()); retreatStep.fails(atomFails); rangedStep.fails(atomFails);
        this.strafe = 20 + rng.nextInt(40);
        this.strafeDir = rng.nextBoolean() ? 1 : -1;
        this.rank = rank;
        this.owner = owner;
        this.command = new CommandLayer(slot, home(habits.profile()), Rng.seeded(seed ^ 0x40E5L));
        this.command.returns(returns);
        this.command.startDelay(Rng.seeded(seed ^ 0x57A275L), new io.github.noncontextual.playerecho.brain.core.StartDelay.Params(
                hv.need("follow.start.median0"), hv.need("follow.start.median3"), hv.need("follow.start.sigma"),
                (int) hv.need("follow.start.min"), (int) hv.need("follow.start.max")));
        this.calloutLook = (int) habits.profile().required("callout.lookTicks");
        this.lockReact = io.github.noncontextual.playerecho.brain.core.LockReact.Mode.of(habits.profile().str("bossLock.onHit", "ignore"));
        command.hunt(hunt);
        // 步态链运行时的状态转移再用一条随机流，不扰动战斗流
        this.nav = new Navigator(phase, SoldierNavHost.NAVIGATION).gait(new Gait(Navigator.gaitParams(), habits.profile(), Rng.seeded(seed ^ GaitDraw.SEED ^ 0x5EEDL)))
                .build(new io.github.noncontextual.playerecho.brain.control.nav.Moves.Style(hv.required("build.blockSaving"), hv.required("build.climbBias"),
                        hv.required("build.digVsDetour"), hv.required("build.parkour"), hv.required("realism.routeJitter"), seed ^ 0x7017EL,
                        // R1 风险项：失手概率按 tier.bridge 档（Moves.slipForTier，待录像标定）
                        io.github.noncontextual.playerecho.brain.control.nav.Moves.slipForTier(hv.required("tier.bridge"))), hv.required("build.sneakFrom"), hv.required("build.fallRisk"))
                // 0.8.0 part 9 档位阶梯：技巧由 tier.bridge + bridgeLadder.* 定（旧 bridgeRun.sneak 照抽不读）
                .bridgeHabit(io.github.noncontextual.playerecho.brain.control.nav.BridgeLadder.resolve(hv), judge, Rng.seeded(seed ^ 0xB41DL));
        nav.atomFails = atomFails;
        // 游泳档（docs/design/swimming.md §E）：tier.swim 是层顶 tierKeys 末尾追加的键（独立随机流）；没抽到的宿主按底子
        nav.swim.tier((int) Math.round(hv.num("tier.swim", hv.num("tier.base", 2))));
        nav.stuckDigTicks((int) Math.round(hv.required("build.stuckDigTicks")));
        nav.building(hv.required("realism.queuePatience"), hv.required("realism.queueGap"), pillarRest(hv));
        nav.filing(hv.required("file.stillSpeed"), (int) Math.round(hv.required("file.stillPatience")));
        nav.roads(hv,Rng.seeded(seed ^ io.github.noncontextual.playerecho.brain.assign.RoadDraw.SEED ^ 0x5EEDL));
        // 领袖命令的每兵习惯（leader_commands §4.1、§4.2）：独立随机源，不经 Rng.of
        this.cmdRng = new java.util.SplittableRandom(seed ^ 0x1EADE5L);
        this.roamRng = new java.util.SplittableRandom(seed ^ 0xF4EE1L);
        this.hearHabit = LeaderDraws.hearHabit(cmdRng);
        this.holdLeash = LeaderDraws.leash(cmdRng);
        this.switchInMelee = LeaderDraws.switchInMelee(cmdRng);
        this.searchRadius = LeaderDraws.searchRadius(cmdRng);
        // 没路退避的抖动（nav_backoff.md §3 N1）：新加的独立随机流，排在最后，已有各流的抽数不变
        nav.navRng(Rng.seeded(seed ^ 0xBAC0FFL));
    }
    /** 这一次听到命令的延迟（tick，§4.5）：每次听到都重新抽 */
    public int hearDelay() {
        return LeaderDraws.hearDelay(cmdRng, hearHabit, habits.profile().required("tier.reaction"));
    }
    private java.util.function.Consumer<ServerPlayer> leaderSkills;

    public void leaderSkills(java.util.function.Consumer<ServerPlayer> skills) { leaderSkills = skills; }

    public boolean hasLeaderSkills() { return leaderSkills != null; }

    public void tickLeaderSkills(ServerPlayer leader) {
        if (leaderSkills != null) leaderSkills.accept(leader);
    }

    /** 冻结兵出门、换编队：下一次读视图直接读编队当前状态（到场，不是听到） */
    public void arrive() {
        orderHeard = null;
        hearAt = -1;
    }

    /** 自动点名只共享成员真正看到的位置或已送达的声音估位。 */
    public Vec3 primaryObservation(ServerPlayer p, LivingEntity target) {
        // 普通选敌照常逐 tick 运作；点名仅在四 tick 内错开取样，避免编队同步射线。
        if (((now(p) + p.getId() + target.getId()) & 3) != 0) return heard(target.getId());
        if (labelSeen(p, target) || vision.of(p, target)) return vec(target.position());
        return heard(target.getId());
    }

    /** 攻击的搜索点（锚点）；还没定就用已知位置 */
    public UnitOrders.Pt searchPt(String world) {
        net.minecraft.world.phys.Vec3 s = atkSearch != null ? atkSearch : atkBase;
        return s == null ? null : new UnitOrders.Pt(world, s.x, s.y, s.z, atkKnown == null ? 0 : atkKnown.yaw());
    }

    /**
     * 攻击（leader_commands §4.2）的本兵一侧，每 tick 在读视图时调（冻结兵不调）：t = 已听到的攻击，null = 没有攻击（清掉本兵的攻击状态）。
     * 发现：亲眼看见（在屏幕上、视线通，128 格内；已经在打它时不要求在屏幕上）。未知时沿原命令已知位置搜索。
     * 已看见的明确攻击优先当前对手，不再抽签延后接管；选目标不替换正在持有身体的空中控制器。
     * 看不见 ATTACK_LOSE_GRACE tick 后去最后看见的位置；没看见的时候只打贴身的与反击记录里的（atkRestrict），到了搜索点就在 searchRadius 内换点找
     */
    public void attackTick(ServerPlayer p, UnitMembership issuer, int squad, UnitOrders.Temp t, long now) {
        if (t == null) {
            if (atkHunt) command.hunt(null);
            atkHunt = atkRestrict = false;
            atkId = -1;
            atkEntity = finishId = -1;
            return;
        }
        if (t.id() != atkId) {
            atkId = t.id();
            atkSeen = false;
            atkLastSeen = Long.MIN_VALUE / 2;
            atkKnown = t.known();
            atkBase = atkSearch = new net.minecraft.world.phys.Vec3(atkKnown.x(), atkKnown.y(), atkKnown.z());
            meleeRoll = 0;
            finishId = -1;
        } else if (t.known() != atkKnown) {
            // 刷新：已知位置换新，兵改去新位置
            atkKnown = t.known();
            atkBase = atkSearch = new net.minecraft.world.phys.Vec3(atkKnown.x(), atkKnown.y(), atkKnown.z());
        }
        LivingEntity e = null;
        Entity found = p.level().getServer().getPlayerList().getPlayer(t.target());
        if (found == null && p.level() instanceof net.minecraft.server.level.ServerLevel w) found = w.getEntity(t.target());
        if (found instanceof LivingEntity le && TargetMode.permitsCombat(le) && le.isAlive() && !le.isRemoved() && WorldScope.same(le, p)) e = le;
        atkEntity = e == null ? -1 : e.getId();
        boolean engaging = atkHunt && now - atkLastSeen <= 1;
        // 视线检查在 prepare 里、LOD 跳过之前，每兵每 tick 都跑（审计 #12）：48 格外还没在打它时每 4 tick 查一次（按实体编号错开），近处与正在打时每 tick
        double de = e == null ? Double.MAX_VALUE : p.distanceTo(e);
        boolean probe = engaging || de <= ATTACK_PROBE_NEAR || ((now + p.getId()) & 3) == 0;
        boolean visible = e != null && probe && de <= ATTACK_SIGHT
                && vision.of(p, e) && (!t.primary() || followCombat.withinFollowCircle(vec(e.position())));
        if (visible) {
            issuer.sawAttack(squad, now);
            atkLastSeen = now;
            atkBase = e.position();
            if (!atkSeen) {
                atkSeen = true;
                meleeRoll = 1;
            }
        }
        boolean engage = e != null && atkSeen && now - atkLastSeen <= ATTACK_LOSE_GRACE;
        if (engage) {
            command.hunt(e.getUUID());
            atkHunt = true;
            atkRestrict = false;
            atkSearch = atkBase;
            return;
        }
        if (atkHunt) {
            command.hunt(null);
            atkHunt = false;
            atkSearch = atkBase;
        }
        atkRestrict = true;
        if (atkSearch != null && p.position().distanceToSqr(atkSearch) <= ATTACK_ARRIVE * ATTACK_ARRIVE) {
            double a = cmdRng.nextDouble() * Math.PI * 2, r = searchRadius * Math.sqrt(cmdRng.nextDouble());
            net.minecraft.world.phys.Vec3 next = atkBase.add(Math.cos(a) * r, 0, Math.sin(a) * r);
            atkSearch = !t.primary() || followCombat.withinFollowCircle(vec(next)) ? next : atkBase;
        }
    }

    private void roll(LivingEntity cur) {
        meleeRoll = cmdRng.nextDouble() < switchInMelee ? 1 : 2;
        finishId = meleeRoll == 2 && cur != null ? cur.getId() : -1;
    }

    /** 本兵此刻在打的目标（一套大脑 S2 起指挥官也由外壳选，同一字段） */
    public LivingEntity engagedTarget() {
        return target;
    }

    /** 听到队友喊话说的是攻击目标：喊话位置成为新的搜索点（亲眼看见才采纳） */
    private void heardAttackCallout(CallOut.Heard h) {
        if (h == null || atkId < 0 || atkHunt || h.attacker() != atkEntity) return;
        atkBase = atkSearch = new net.minecraft.world.phys.Vec3(h.at().x(), h.at().y(), h.at().z());
    }

    /** 自由活动的个人活动半径 free.roamRadius（每兵习惯，leader_commands §4.1） */
    public double roamRadius() {
        return habits.profile().required("free.roamRadius");
    }

    /** 空闲组合此刻是挂机（AFK）投入度：挂机的兵到了漫步目的地就不再取下一处 */
    public boolean idleAfk() {
        return shadow != null && shadow.idle.afk();
    }

    /** 固定锚点的"首领"身份（1 驻扎点 / 2 自由活动中心 / 3 就地点 / 4 漫步目的地 / 5 搜索点 / 6 追猎方向），每兵一个，CommandLayer 换锚点时据此清掉旧的最后位置 */
    public UUID anchorId(int kind) {
        if (anchorIds[kind] == null) anchorIds[kind] = UUID.nameUUIDFromBytes((kind + ":" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return anchorIds[kind];
    }

    /**
     * 过门跟实际领袖锚点（含玩家、Boss、指定玩家）；跟随第 N 队保留该队的出门成员；其余固定锚点不过门（C11）。
     * 追猎中（锁定的或只知方向的）不跟首领过门：只知方向时命令层锚点是搜索点、anchor 字段为空，不能按跟首领算
     */
    public UUID portalLead() {
        if (command.hunt() != null) return null;
        var stealthTarget = lastPlayer == null ? null : deploymentFollow.apply(lastPlayer, this);
        if (stealthTarget != null) return stealthTarget.getUUID();
        return view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER ? master == null ? null : master.getUUID() : squadLead;
    }

    /** 命令层的锚点：固定点（待命、集合、漫步起点、就地点），否则跟随的人 */
    private UUID anchorUuid(Player master) {
        return anchor != null ? anchor.id() : master == null ? null : master.getUUID();
    }

    private CommandLayer.Leader anchorView(ServerPlayer p, Player master) {
        if (anchor != null) return anchor.world().equals(WorldScope.id(p)) ? anchor : null;
        return leaderView(p, master);
    }

    /** 空闲站位（4h，docs/COLLAB.md §10）：r = home.base + 出兵时抽的 home.extra；站定时自己换方位的概率按 idle.style */
    public static CommandLayer.Home home(HabitView h) {
        return new CommandLayer.Home(h.required("home.base") + h.required("home.extra"), h.required("home.settleLo"), h.required("home.settleHi"),
                (int) h.required("home.rerollAfter"), h.num("home.relocate." + h.str("idle.style", "lookAround"), 0), h.num("home.disconnect", CommandLayer.Home.DISCONNECT));
    }

    /** 独立重锤手（UnitSpec.FIGHTER）：不进编队、不收命令，跟随自己的 owner */
    public boolean standalone() {
        return spec.placement().standalone();
    }

    /** 习惯解析层的键：soldier / general / commander / wraith，人物为规格里的（slicee） */
    public String profile() {
        return spec.profile();
    }

    @Override public io.github.noncontextual.playerecho.brain.data.HabitView inputHabits() { return habits.profile(); }

    @Override public boolean loadoutActive() { return shadow != null && shadow.mace.loadout.active(); }

    @Override public int heldSlot() { return shadow == null || shadow.snap == null ? -1 : shadow.snap.heldSlot(); }

    @Override public boolean ownsSupplyMenu(ServerPlayer player) { return shadow != null && shadow.ownsSupplyMenu(player); }

    @Override public net.minecraft.world.phys.Vec3 lavaBank(ServerPlayer player, int tick) { return nav().lavaShore.bank(player, tick); }

    @Override public void clearLavaBank() { nav().lavaShore.clear(); }

    @Override public io.github.noncontextual.playerecho.brain.core.Ceremony keyPosture() { return forced() == null ? posture() : null; }

    public Navigator nav() {
        return nav;
    }

    public CommandLayer.Order order() {
        return order;
    }

    /** BrainSystem 驱动的大脑：所有单位一个士兵宿主（一套大脑 S5），锤战技能包挂在里面、按背包里有没有锤过滤 */
    public Brain brain(SoldierHost.Life life) {
        shadow = new SoldierHost.Soldier(this, life);
        return new Brain(shadow, atomFails);
    }

    /** 本兵的通用失败记忆（atoms_framework §7.1）：大脑与 Navigator 共用一份 */
    public final io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails = new io.github.noncontextual.playerecho.brain.core.AtomFailMemory();
    @Override public io.github.noncontextual.playerecho.brain.core.AtomFailMemory fails() { return atomFails; }

    /** 本单位的宿主 */
    public SoldierHost.Soldier shadow;
    /** 按兵错相的相位（0..Stagger.SPAN−1），各周期判定都按 (tick + phase) % 周期 */
    public final int phase;

    /** Forget spatial observations after a real world transfer, retaining this unit and its draws. */
    public void relocated(ServerPlayer player) {
        TargetSelector.relocated(atomFails); targeting.simple.relocated(); memory.track(-1); hits.clear(); targeting.threat.clear(); hitBy = xhairHit = -1; callOut.relocated();
        // Discovery is local to a world; a persistent attack order does not preserve sight authorization.
        if (atkHunt) command.hunt(null);
        atkHunt = atkRestrict = atkSeen = false;
        atkId = -1; atkEntity = finishId = -1; atkLastSeen = Long.MIN_VALUE / 2;
        atkKnown = null; atkBase = atkSearch = null; meleeRoll = 0;
        huntDirNext = 0;
        target = lastTarget = freshAttacker = huntUnknown = lockOff = null;
        lockDivert.clear();
        bossLockNow = null;
        bossLockAt = Integer.MIN_VALUE;
        seenTargetId = seenAttackerId = -1;
        reach.reset();
        seenTargetPos = seenAttackerPos = leadFrom = null; leadId = null; lead = net.minecraft.world.phys.Vec3.ZERO;
        targets.sight.clear(); hitFrom.clear(); struckBy.clear(); ear.reset();
        answer.clear();
        if (shadow != null) shadow.resetPerception();
        searchYaw = huntDir = Double.NaN;
        order = null; hostAirBusy = false;
        nav.flightDone(); command.travelArrived(); arrive();
        BotInput.of(player).relocated(player);
    }

    /** 本兵编队的按键与朝向（stance_v3 §4、§5；begin 每 tick 写，独立兵为默认）：设了一直生效 */
    private io.github.noncontextual.playerecho.brain.core.Ceremony posture = io.github.noncontextual.playerecho.brain.core.Ceremony.DEFAULT;
    /** 仪式阵型里的编号与同组人数（NullArmy.assignSlots 每 tick 给；不在阵型里为 −1 / 0） */
    public int ceremonySlot = -1, ceremonyCount;
    /** 仪式阵型的到站半径（格，AI 助手代定 11-07：同驻扎站格 HOLD_FOLLOW_RADIUS 的 1 格） */
    static final double FORMATION_RADIUS = 1.0;

    /** 这名兵待做的强制动作（宿主每 tick 从首领军队读）；没有为 null */
    private UnitOrders.ForcedOrder forced;

    public UnitOrders.ForcedOrder forced() {
        return forced;
    }

    /** 本兵的有效仪态（编队的装备，隐身投送期间是那一层 脱甲 + 空手；宿主每 tick 从首领军队读） */
    private io.github.noncontextual.playerecho.brain.core.Ceremony.Equip equip = io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.DEFAULT;

    public io.github.noncontextual.playerecho.brain.core.Ceremony.Equip equip() {
        return equip;
    }

    /** 背包里有盔甲等着按「穿甲」那一段穿上（装备设回穿、隐身投送显装后）；姿态车道穿完（或穿不了）就清；下一条命新宿主从头算 */
    private boolean wearArmour, lastArmorOff;
    /**
     * 先穿盔甲后拿盾（群友 11-13、作者点头）：从「盔甲脱 + 空手」回到「穿 + 手照常」（隐身显装、一键预设设回来）时，穿甲那一段里手先空着，
     * 穿完才把手交还（宿主照常拿武器和盾）。穿到一半有了交战目标就当场交还。上一 tick 的装备是不是两手都空（lastHandsEmpty）
     */
    private boolean wearHandsLast, lastHandsEmpty;

    public boolean hasFightTarget() {
        return target != null;
    }

    public boolean wearingArmour() {
        return wearArmour;
    }

    /**
     * 隐身投送出发时给这名兵的仪态 脱甲 + 空手（作者 11-08「隐身期间脱甲空手不也是仪态层吗？」）：号角左键显装（StealthDeployment 显装那一刻）、
     * 首领给它的编队下了新仪态（LeaderArmy.postureApplied 晚于出发）、隐身没了，三者先到哪个就换回编队的仪态（脱 → 穿 走穿甲那一段）
     */
    private boolean stealthStance;
    /** 出发那一刻的仪态序号（LeaderArmy.postureSeq）：编队之后被下过仪态 = 首领换了 */
    private long stealthSince;

    public void stealthStance() {
        stealthStance = true;
        stealthSince = directory.postureSequence();
        // 托管期间宿主待命、begin 不跑，看不到这份 脱甲：在这里记上，换回编队仪态的第一个 begin 才认得出「脱 → 穿」、走穿甲那一段
        // （改前 lastArmorOff 停在出发前的 false，显装后 wearArmour 不开，背包里的盔甲没人穿，只剩补位偶尔补一件）
        equip = io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.STRIPPED;
        lastArmorOff = true;
        lastHandsEmpty = true;
    }

    public void endStealthStance() {
        stealthStance = false;
    }

    public boolean inStealthStance() {
        return stealthStance;
    }

    /** 本兵编队的按键与朝向（stance_v3，不为 null） */
    public io.github.noncontextual.playerecho.brain.core.Ceremony posture() {
        return posture;
    }

    /** 仪态管着手（主 / 副手设了物品，或按着左 / 右键；隐身投送那一层开打时手不归它）：宿主的收手持物、拿回近战武器、装弩让路 */
    public boolean postureHands() {
        // An immediate splash order owns the hand even when the standing posture is default.
        if (forced != null && forced.kind().splash()) return true;
        if (stealthStance && target != null) return posture.key() != null;
        return equip.main() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT || equip.off() != io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT
                || posture.key() != null;
    }

    /** 锤战技能包的空中技能占着（begin 每 tick 写）：追打时不缩距离也算进展，不按不可达丢目标 */
    private boolean hostAirBusy;
    /** W4 R2 L6：锤战包报的「有可行的拉升手段」（上一 tick 快照） */
    private boolean hostLiftMeans;
    private boolean dragonWaiting;
    /** 命令段本 tick 走了哪一支（诊断：listen / portal / move / wander / pause / none；没进命令段为 busy）与那一 tick */
    public String followBranch = "busy";
    public long followBranchTick = -1;

    /** MT-0 声音粗筛的键（perf_mt.md §2.1 第 3 行）：上次听到哪个 tick、录音带写过几条、耳朵位置、队伍代号；只读 */
    void mtSoundKey(io.github.noncontextual.playerecho.brain.mt.MtKey k, ServerPlayer p) {
        net.minecraft.world.phys.Vec3 ear = p.getEyePosition();
        k.l("polled", this.ear.polled()).l("tape", io.github.noncontextual.playerecho.brain.perception.SoundTape.recorded())
                .d("ear", ear.x).d("ear", ear.y).d("ear", ear.z).l("epoch", TeamCache.epoch());
    }

    /** MT-0 候选敌我表的键（enemyOf = 队伍 + Stance：编队视图、攻击限制、补刀目标、追猎）；只读 */
    void mtStanceKey(io.github.noncontextual.playerecho.brain.mt.MtKey k, ServerPlayer p, double radius) {
        UUID h = command.hunt();
        k.l("epoch", TeamCache.epoch()).l("view", view == null ? 0 : view.hashCode()).b("atkRestrict", atkRestrict).l("finishId", finishId)
                .l("hunt", h == null ? 0 : h.getMostSignificantBits()).l("hunt", h == null ? 0 : h.getLeastSignificantBits()).o("huntUnknown", huntUnknown)
                .d("pos", p.getX()).d("pos", p.getY()).d("pos", p.getZ()).d("radius", radius);
    }

    /** 锤兵宿主读的敌我：可打判定，或命令层锁定的追猎目标（锁定的可以是任何活体，AC-END-6） */
    public boolean hostileTo(ServerPlayer p, LivingEntity e) {
        UUID h = command.hunt();
        return enemyOf(p, e) || h != null && h.equals(e.getUUID()) && Stance.lockable(p, e);
    }

    /** 锤战技能读的身边的人（MaceView.others / allies，含刚看不见的短时记忆）；视野按本兵的 view.fov */
    private final OthersView othersSeen = new OthersView();

    void othersForHost(ServerPlayer p, LivingEntity target, io.github.noncontextual.playerecho.brain.core.MaceView m, long tick, boolean fastLos) {
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.others(p, "mace", target, fastLos, this);
        othersSeen.fill(p, target, m, tick, fastLos, e -> enemyOf(p, e), e -> hostileTo(p, e),
                (e, priority) -> vision.of(p, e, priority ? 1 : Seen.TARGET_TTL, priority));
    }

    // 下面四段按顺序调用 = 原来的一次 tick；BrainSystem 经 SoldierHost 逐段调用（C5 起战斗抽签用每兵 rng，不再要求与旧代码同序）

    /** 找目标、观察自身；不写输入。mace = 本 tick 背包里有锤，airBusy = 锤战包的空中技能占着（命令层按交战算） */
    void begin(ServerPlayer p, Player master, boolean airBusy, boolean liftMeans) {
        long bt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (InputSession.stats) {
            // 上一 tick 的步态 / 空闲结果（门在下面清零之前还是上一 tick 的）
            int t = p.level().getServer().getTickCount();
            Gait g = nav.gait();
            observer.move(p, target == null && t - lastEnemyContact >= 100, idleGate, g != null && g.context() == Gait.Context.CHASE && !engagedPrev(t), nav.critSetup(p),
                    g == null ? 0 : g.critSetups(), habits.profile().str("gait.style", "-"), habits.profile().str("idle.style", "-"),
                    shadow == null ? null : shadow.idle.counts());
        }
        if ((p.tickCount % 10) == 0 && !EquipmentEscrow.recovery(p).isEmpty() && !io.github.noncontextual.playerecho.input.InventoryInput.inventoryBusy(p))
            EquipmentEscrow.returnHornPack(p, incarnation);
        nav.observe(p);
        nav.suppressCrit(false);
        this.master = master; this.lastPlayer = p;
        var previous = seen(target);
        vision.camera(Seen.Camera.choose(habits.profile().num("tier.base", 2) >= 2, p.isUsingItem() && ItemCaps.food(p.getUseItem()) || shadow != null && shadow.snap != null && (shadow.snap.need == io.github.noncontextual.playerecho.brain.core.Need.HEAL || shadow.snap.need == io.github.noncontextual.playerecho.brain.core.Need.AVOID) && !p.isBlocking(), p.isFallFlying() || airBusy || Seen.Camera.aerial(previous, liftMeans)));
        // 编队的按键与朝向（stance_v3 §4、§5）：建快照、阵型读这一份
        posture = standalone() ? io.github.noncontextual.playerecho.brain.core.Ceremony.DEFAULT : directory.ceremonyFor(p.getName().getString());
        // 即时指令（喷隐身）：做完 / 没事可做的那一单删掉，兵照常
        forced = standalone() ? null : directory.forcedFor(p.getName().getString());
        var squadEquip = standalone() ? io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.DEFAULT : directory.equipFor(p.getName().getString());
        // 隐身投送出发时的仪态 脱甲 + 空手：托管着装备时一直在（显装由 StealthDeployment 去掉它）；不托管了，隐身没了或首领给编队下了新仪态就换回编队的仪态
        if (stealthStance && !EquipmentEscrow.held(p) && (!p.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY)
                || directory.postureSetFor(p.getName().getString()) > stealthSince)) stealthStance = false;
        var baseEquip = stealthStance ? io.github.noncontextual.playerecho.brain.core.Ceremony.Equip.STRIPPED : squadEquip;
        var holdDefault = io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.DEFAULT;
        // 装备从盔甲脱设回穿：走穿甲那一段（每兵随机等待、一次一件），不交给补位当场穿
        if (lastArmorOff && !baseEquip.armorOff()) {
            wearArmour = true;
            wearHandsLast = lastHandsEmpty && baseEquip.main() == holdDefault && baseEquip.off() == holdDefault;
        }
        lastArmorOff = baseEquip.armorOff();
        lastHandsEmpty = baseEquip.handsEmpty();
        if (wearArmour && shadow != null && shadow.ceremonyPosture != null && shadow.ceremonyPosture.wearDone()) wearArmour = false;
        if (!wearArmour || target != null) wearHandsLast = false;
        equip = wearHandsLast ? new io.github.noncontextual.playerecho.brain.core.Ceremony.Equip(false, io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.EMPTY,
                io.github.noncontextual.playerecho.brain.core.Ceremony.Hold.EMPTY) : baseEquip;
        if (forced != null && shadow != null && shadow.ceremonyPosture != null && shadow.ceremonyPosture.forcedDone(forced.id())) {
            directory.forcedDone(p.getName().getString(), forced.id());
            forced = directory.forcedFor(p.getName().getString());
        }
        // 游击：C5 技能出手（上一 tick 在交战、本 tick HEAD 左键执行了）之后后撤 15–29 tick（命令层的窗口）
        command.beginTick(directory.formation().kind, engagedPrev(p.level().getServer().getTickCount()), BotInput.of(p).report.attack == Snapshot.Outcome.EXECUTED, rng);
        hostAirBusy = airBusy;
        hostLiftMeans = liftMeans;
        followBranch = "busy";
        idleGate = idleLookOnly = marching = false;
        volley.tick();
        Survival.observe(p, st);
        int now = p.level().getServer().getTickCount();
        // 本 tick 新挨的这一下的来源（摔落、岩浆等没有攻击者；不用 getAttacker：它会留着 100 tick 前打过我的人）
        freshAttacker = null;
        hitBy = xhairHit = -1;
        if (EquipmentEscrow.held(p)) {
            // Only the lifecycle-validated stealth approach reaches DECIDE while escrowed.（目标层的 EscrowBody：托管中不出目标）
            target = targets.select(p, master); lastTarget = null; answer.clear();
            boolean move = master != null && !StealthArrival.near(p.getX(), p.getY(), p.getZ(), master.getX(), master.getY(), master.getZ());
            order = new CommandLayer.Order(CommandLayer.Mode.FOLLOW, master == null ? null : vec(master.position()), move, false, false);
            return;
        }
        if (st.freshHit) {
            DamageSource src = p.getLastDamageSource();
            if (src != null && src.getEntity() instanceof LivingEntity a && enemyOf(p, a)) freshAttacker = a;
        }
        if (freshAttacker != null) { struckBy.put(freshAttacker.getId(), now); targeting.threat.hit(freshAttacker.getId(), st.lastDrop, now); }
        // 受击那一刻攻击者在哪（受击方向、挨打声给的），之后它躲到墙后也只知道这一刻的位置（一审 #7）；preview.17 换简化选目标时随旧块删掉了写入、读处还在，11-05 夜恢复（AI 助手代定）
        if (freshAttacker != null) {
            var at = HitCue.at(p, p.getLastDamageSource(), freshAttacker);
            hitFrom.put(freshAttacker.getId(), new HitFrom(at, now));
            shadow.builder.cue(freshAttacker.getId(), now, vec(at));
        }
        hitFrom.values().removeIf(f -> now - f.tick() > HIT_FROM_KEEP);
        struckBy.values().removeIf(at -> now - at > io.github.noncontextual.playerecho.brain.core.ConstraintChain.ATTACKED_WINDOW);
        // C2：被敌人打中就喊给附近队友（CallOut 自带半径、延迟与冷却；§6.10）
        if (freshAttacker != null) shout(p, freshAttacker, now);
        // C8'（P-82）：受击经 1 + r_judge 送达选目标；锤空中技能占着时落地再送；受击记录（hitFrom）过期的作废。投射物的 getAttacker 是射手
        if (freshAttacker != null) hits.hit(freshAttacker.getId(), now, (int) Math.max(0, Math.round(judge.sample(hitRng))));
        hitBy = hits.deliver(now, airBusy, hitFrom::containsKey);
        // 本 tick HEAD 执行的左键落在了谁身上（ActionReport，打中了谁自己知道）
        Snapshot.ActionReport rep = BotInput.report(p);
        if (!airBusy && rep.hitEntity) xhairHit = rep.hitId;
        io.github.noncontextual.playerecho.brain.core.Prof.lap("begin:pre", bt);
        long st0 = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        target = targets.select(p, master);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("host:selectTarget", st0);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        if (target != null || freshAttacker != null) lastEnemyContact = now;
        // 宿主取物请求（hotbar_v2 §2，取代 4r 背包快取）：在做的取物每 tick 重交，取来的挖掘工具挖完换回
        HostFetch bag = HostFetch.of(p);
        bag.observe(p);
        if (!shadow.mace.loadout.active()) bag.tick(now);
        // 脱离交战：清掉追击时的路径（可能带挖 / 搭步骤），归队重新规划、不改地形
        if (disengage.tick(lastTarget != null, target != null, nav.bridging(now))) nav.disengage("targetLost");
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("begin:bag", bt);
        command.spots(IdleFacts.spots(p));
        command.grounded(p.onGround());
        command.nav(nav.queued(now) || nav.climbQueued(now), nav.returnBlocked(now), nav.climbing(now));
        if (Navigator.trace.enabled() && now % 20 == 0) Navigator.trace.event(p, now, "K order=" + order + " homing=" + command.homing() + " cant=" + command.cantReturn() + " retryAt=" + command.retryAt()
                + " climb=" + command.climbDebug() + " branch=" + followBranch + " climbQ=" + nav.climbQueued(now)
                + " anchorFixed=" + (anchor != null) + " leaderSettled=" + (master != null && LeaderFooting.settled(master, now))
                + " leaderGround=" + (master != null && master.onGround()));
        command.edits(command.groundEdits());
        nav.holdCell(holdCell);
        BotInput.of(p).edgeSneak = switch (habits.profile().str("edgeSneak.mode", "none")) {
            case "tap" -> 1;
            case "hold" -> 2;
            default -> 0;
        };
        // 走过边时也按的概率按档（edgeSneak.pass.<tier.base>，O11 D1）：每兵一个固定的 U(0, 1) 和它比
        BotInput.of(p).edgePass = edgePassU < habits.profile().num("edgeSneak.pass." + (int) Math.round(habits.profile().num("tier.base", 1)), 1);
        BotInput.of(p).guard.skipP = InputGuard.skipChance(habits.profile().num("tier.base", 1), habits.profile().required("mistake.scale"));
        BotInput.of(p).guard.rng = edgeRng;
        int retries = command.returnRetries();
        // 牵引区出界的这一段归队回区心（驻扎点 / 巡逻路线上最近的点 / 活动点），不回阵位（v3_contracts §7 作者裁定续）；其余归队照旧回阵位
        goalLeash = targets.leash.active() && returns.active() && returns.reason() == io.github.noncontextual.playerecho.brain.core.ReturnCommitment.Reason.OUT_OF_SCOPE;
        command.returnTo(goalLeash ? targets.leash.centre() : null);
        command.startReaction(habits.profile().required("tier.reaction"),
                p.onGround() && !p.isInWater() && !p.isInLava() && !p.isOnFire() && !st.freshHit);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("begin:cmdPre", bt);
        CommandLayer.Leader cmdAt = cmdAnchor(p, master);
        CommandLayer.Params cmdParams = commandParams();
        // 仪式阵型（ceremony_v2 11-07 第 6 条）：跟随首领（没有固定锚点、不在追猎）时锚点 = 首领 + 阵型偏移，按精确站格走；不改寻路
        var station = cmdAt == null || anchor != null || huntUnknown != null || ceremonySlot < 0 ? null
                : io.github.noncontextual.playerecho.brain.core.CeremonyFormation.offset(posture.formation(), ceremonySlot, ceremonyCount, posture.spacing(), cmdAt.yaw());
        if (station != null) {
            cmdAt = new CommandLayer.Leader(cmdAt.id(), cmdAt.world(), cmdAt.pos().add(station), cmdAt.yaw());
            cmdParams = new CommandLayer.Params(Math.min(cmdParams.followRadius(), FORMATION_RADIUS), cmdParams.regroupDelay(), cmdParams.homeArrive(), true);
        }
        // 跟随站格（docs/design/stand_cells.md）：跟着首领、空闲站位类阵型、没有固定锚点 / 仪式站位 / 追猎时，锚点换成这名兵独占的一格；
        // 没分到格（首领身边和足迹上都排满了、或这名兵各格都到不了）照旧用空闲站位
        standCell = null;
        if (LeaderStands.ON && station == null && anchor == null && cmdAt != null && master != null && huntUnknown == null
                && CommandLayer.homeFormation(directory.formation().kind)) {
            standCell = LeaderStands.cell(p.level().getServer(), master.getUUID(), WorldScope.id(p), p, command.homePreferred(),
                    command.groundEdits() && McBlockGrid.placeAllowed.test(p) && io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p) > STAND_BUILD_RESERVE);
            if (standCell != null) {
                standGap = LeaderStands.gap(master.getUUID(), p.getUUID());
                // 到站半径照习惯 home.arrive（默认 0.3；测试把它放到 8 = 在附近就算到）；离格心超过闲逛最远处 + STAND_SLACK 才走回去，至少比到站半径大 0.2
                double arrive = cmdParams.homeArrive();
                cmdParams = new CommandLayer.Params(Math.max(standLeave(), Math.max(arrive + 0.2, STAND_LEAVE_MIN)), cmdParams.regroupDelay(), arrive, true,
                        standCell.centre(), standCell.kind() == io.github.noncontextual.playerecho.brain.control.nav.StandCells.Kind.BUILD);
            }
        }
        command.wet = p.isInWater() && !p.onGround() && !p.isFallFlying() || p.isUnderWater();
        goalCeremony = station != null;
        goalArrive = cmdParams.inCell() ? cmdParams.homeArrive() : cmdParams.followRadius();
        goalYaw = station != null && cmdAt != null ? cmdAt.yaw() : Float.NaN;
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("begin:anchor", bt);
        logAnchor = cmdAt;
        int crowdN = directory.crowd(owner, WorldScope.id(p), now);
        crowdCount = crowdN;
        double crowdScale = io.github.noncontextual.playerecho.brain.core.Crowd.scale(crowdN);
        command.crowd(crowdScale, habits.profile().required("home.base"));
        nav.crowd(crowdScale, io.github.noncontextual.playerecho.brain.core.Crowd.platformRadius(crowdN));
        order = command.update(now, directory.formation().kind, cmdAnchorId(master), cmdAt, WorldScope.id(p),
                vec(p.position()), target != null && !combatDefendOnly() && !targetAir || airBusy, cmdParams,
                view.anchor() == OrderView.Anchor.ROUTE);
        String settled = command.takeSettle();   // BF1127 G5
        if (settled != null && InputSession.debug) ModLog.LOG.info("[settle] {} t{} {}", p.getName().getString(), now, settled);
        String respot = command.takeRespot();   // BF1129 #3
        if (respot != null && InputSession.debug) ModLog.LOG.info("[respot] {} t{} {}", p.getName().getString(), now, respot);
        if (command.returnRetries() != retries) nav.retryFollow();
        if (beds.leader != null) {
            boolean idle = target == null && view.attack() == null && command.hunt() == null && now - lastEnemyContact > 20
                    && !airBusy && !shadow.mobilityCommitted() && !shadow.sustain.active() && !shadow.restock.active()
                    && !st.freshHit && p.hurtTime == 0 && p.getHealth() > p.getMaxHealth() / 2
                    && !p.isOnFire() && !p.isInWater() && !p.isInLava() && !p.isFallFlying() && !p.isPassenger() && !p.isUsingItem();
            order = beds.walk(p, order, idle, now);
        }
        // 到不了这一格：封掉它、下一 tick 换一格；寻路器为这一格攒的「走不通」（放弃、原地等）一起作废，新格是一次新的寻路请求
        if (standCell != null && command.cellStalled()) {
            LeaderStands.unreachable(master.getUUID(), p.getUUID(), now);
            nav.retryFollow();
        }
        cantReturnNotice(p.position(), now);
        logCommand(p, now);
        bt = io.github.noncontextual.playerecho.brain.core.Prof.lap2("begin:cmdUpdate", bt);
        if (InputSession.stats) {
            BotInput.of(p).dbg.observe(p, target);
            observer.end(p);
        }
        track(targetSeen() ? target : null);
        // 4c：看不见的目标按估计位置算距离（将军远近、贴身判定用兵知道的信息）
        Vec3 belief = unseenBelief();
        dist = target == null ? Double.MAX_VALUE : belief != null ? Math.sqrt(p.position().distanceToSqr(belief.x(), belief.y(), belief.z()))
                : p.distanceTo(target);
        closeLatch.update(dist);
        io.github.noncontextual.playerecho.brain.core.Prof.lap("begin:post", bt);
        if (observer.scanEnabled()) observer.threatCandidates(this, p, now);
    }

    /** Explicit attack, retained legal target, then nearest legally perceived candidate from all sources. 目标层的感知来源（TargetLayer.select 调，约束问 targets） */
    public LivingEntity selectTarget(ServerPlayer p) {
        if (!observer.scanEnabled()) return selectTarget0(p);
        long t = System.nanoTime();
        int before = targeting.current();
        probeOffered = probeVis = probeRays = 0;
        probeScanned = false;
        LivingEntity r = selectTarget0(p);
        long ns = System.nanoTime() - t;
        String branch = targeting.source() == SimpleTargetPolicy.Source.EXPLICIT ? "hunt" : probeScanned ? "scan" : r != null ? "retained" : "none";
        observer.select(branch, probeOffered, probeRays, probeVis, ns, targeting.current() != before, observer.distance(p, r), String.valueOf(targeting.source()));
        return r;
    }

    /** G2 测量（ScanProbe）：本次选目标进 Scan 的候选、验视线的次数、投的射线、有没有扫描 */
    private int probeOffered, probeVis, probeRays;
    private boolean probeScanned;

    private LivingEntity selectTarget0(ServerPlayer p) {
        int now = p.level().getServer().getTickCount();
        // 地面优先（design/ground_first.md）：步兵、没有会用的远程或拉升手段才分类候选；一 tick 定一次
        groundFirst = GROUND_FIRST && io.github.noncontextual.playerecho.brain.core.GroundFirst.infantry(SoldierNavHost.inFlight(p), hostAirBusy)
                && !io.github.noncontextual.playerecho.brain.core.GroundFirst.means(SoldierHands.hasAmmo(p), hostLiftMeans);
        // 在应的呼救不在此清：跑过去 / 转头找攻击者要持续到 HelpCall 的耐心用完（C2 / C9；原每 tick 清空使喊话只活一 tick）
        // Sounds update an already known target or an explicit hunt; they never acquire an unrelated enemy.
        // 听觉总开关（hearing_off.md，作者 11-12 默认关）：关着时不取、不遍历声音、不抽数，听到过的全清
        boolean wantsSound = targeting.current() >= 0 || command.hunt() != null;
        if (!io.github.noncontextual.playerecho.brain.perception.HearingSwitch.on()) {
            ear.off(now);
            if (wantsSound && observer.scanEnabled()) observer.soundsOff();
        } else if (wantsSound) listenSounds(p, now);
        else ear.idle(now);
        // Boss 战锁定（JamatoBoss.lockFor）：本场的目标当追猎目标，位置一直知道，不看视线、不忘
        // 锁定期间被别的敌人近身打中：按本兵的偏好改打它（lockReaction），改打的那名走同一条追猎分支
        UUID bossLock = bossLock(p);
        LivingEntity h = lockOff != null ? lockOff : MaceKit.huntTarget(p, bossLock != null ? bossLock : command.hunt());
        if (h != huntUnknown) huntDir = Double.NaN;
        huntUnknown = null;
        boolean locked = bossLock != null && lockOff == null && h != null;
        LivingEntity d = reach.divert = locked ? reach.divert : null;
        if (d != null && !(d.isAlive() && enemyOf(p, d) && !targeting.simple.marked(d.getId(), now) && canHunt(p, d, now, false))) d = reach.divert = null;
        if (d != null || h != null && canHunt(p, h, now, locked)) {
            LivingEntity chosen = d != null ? d : h;
            huntDir = Double.NaN;
            commitTarget(p, now, new SimpleTargetPolicy.Choice(chosen.getId(), SimpleTargetPolicy.Source.EXPLICIT), chosen, locked && d == null);
            if (locked) watchReach(p, chosen, d == null, now);
            return chosen;
        }
        huntDirection(p, combatDefendOnly() && !followCombat.explicit(h == null ? null : h.getUUID()) ? null : h, now);
        TargetSelector.Params tp = targeting.params();
        leaderTarget = seen(seenTargetId, seenTargetTick, now);
        leaderAttacker = seen(seenAttackerId, seenAttackerTick, now);
        LivingEntity cur = current(p, tp);
        // 同一追猎目标已经过退出线和遗忘判定，不能在保留分支再掷一次。
        boolean tried = cur != null && cur == h && targeting.source() == SimpleTargetPolicy.Source.EXPLICIT;
        boolean allowed = cur != null && !tried && targets.allows(p, cur, true);
        boolean searching = allowed && !targets.sight.visual(cur.getId()) && !ear.heardNow(cur.getId()) && freshAttacker != cur;
        boolean arrived = searching && arrivedAt(p, now);
        boolean forgot = searching && !hostAirBusy && memory.lost(now, memoryRng, named(cur, bossLock), arrived);
        boolean curAir = allowed && airRestricted(p, cur, now);
        boolean unreachable = allowed && stalledPursuit(p, cur, curAir, now, tp);
        if (unreachable) targeting.simple.rejectCurrent(now);
        boolean valid = allowed && !forgot && !unreachable && targets.worth(p, cur);
        boolean retain = targeting.simple.airHold.retain(valid ? cur.getId() : -1, now, curAir);
        int before = targeting.current();
        int[] rays = {0};
        CallOut.Heard heard = callOut.poll(now);
        heardAttackCallout(heard);
        CallOut.Heard acquiringCall = listen(p, heard, retain ? cur : null, now, tp);
        long acquired = targeting.simple.lastAcquiredTick();
        int threatTo = !retain || hostAirBusy ? -1 : targeting.threat.challenger(cur.getId(), now, acquired == Long.MIN_VALUE ? Long.MAX_VALUE : now - acquired,
                t -> hitFrom.containsKey(t) ? p.position().distanceTo(hitFrom.get(t).at()) : Double.MAX_VALUE, t -> threatLegal(p, t, now));
        SimpleTargetPolicy.Choice found = retain && threatTo < 0 && arrived ? nearestAcquisition(p, now, tp, rays, acquiringCall) : null, instead = found == null || found.id() < 0 || found.id() == cur.getId() || p.level().getEntity(found.id()) instanceof LivingEntity alt && bodySeen(p, alt) ? found : null; // SR1210 TURN1212
        var choice = SimpleTargetPolicy.chooseNearest(() -> -1,
                () -> retain && threatTo < 0 && (instead == null || instead.id() < 0 || instead.id() == before) ? before : -1,
                () -> threatTo >= 0 ? new SimpleTargetPolicy.Choice(threatTo, SimpleTargetPolicy.Source.HIT_BY) : instead != null ? instead : nearestAcquisition(p, now, tp, rays, acquiringCall));
        probeRays = rays[0];
        LivingEntity chosen = choice.id() >= 0 && p.level().getEntity(choice.id()) instanceof LivingEntity e ? e : null;
        int id = commitTarget(p, now, choice, chosen, false);
        targetAir = chosen != null && (chosen == cur ? curAir : airRestricted(p, chosen, now));
        crowd.release();
        reach.forget(id);
        if (InputSession.stats) {
            observer.selected(p, id, id != before ? id < 0 ? "drop" : "acquire" : null);
            if (before < 0 && chosen != null) observer.acquired(p, p.distanceTo(chosen), targets.sight.body(id) ? 0 : targets.sight.visual(id) ? 1 : 2);
        }
        return chosen;
    }

    /** 仇恨换目标的候选：知道它在哪（受击位置记录在）、是敌人、战斗设置允许打、值得打、不是受限空中目标 */
    private boolean threatLegal(ServerPlayer p, int id, int now) {
        return hitFrom.containsKey(id) && p.level().getEntity(id) instanceof LivingEntity e && e.isAlive() && enemyOf(p, e) && !targeting.simple.marked(id, now) && targets.allows(p, e, true) && targets.worth(p, e) && !airRestricted(p, e, now);
    }

    private boolean stalledPursuit(ServerPlayer p, LivingEntity cur, boolean curAir, int now, TargetSelector.Params tp) {
        return stallTicks(p, cur, targets.sight.visual(cur.getId()), curAir, now) >= tp.forgetTicks() && !SoldierHands.hasAmmo(p);
    }

    /** 离上一次朝 cur 有进展过了多少 tick；known = 兵此刻知道它在哪（看得见本人或名牌，或 Boss 锁定给的位置） */
    private int stallTicks(ServerPlayer p, LivingEntity cur, boolean known, boolean curAir, int now) {
        // 不可达只按知道它在哪时的进展判（看不见时离它多远是兵不知道的信息，那段时间交给遗忘）
        // 在挖 / 搭着往它那边开路也算进展（0.7.2：挖铁栏杆、搭桥要几十 tick 距离不变，原来会被判成够不着丢掉目标）
        // 4l：绕向包围方位时离它的距离本来就不缩短；它看得见地在逃（离我而去 ≥ 0.1 格 / tick）时追不近是比速度，不是路不通——都算进展
        // 受限空中目标不追（地面优先），不追就谈不上进展，不计不可达
        return reach.stall(cur.getId(), p.distanceTo(cur), nav.pathId(), nav.pathRemaining(), !known || hostAirBusy || curAir || Crosshair.inReach(p, cur, Range.MELEE_REACH)
                || nav.editing((int) now, 20) || targets.sight.body(cur.getId()) && receding(p, cur) >= 0.1 || shadow != null && shadow.bow != null && shadow.bow.engagedWithin(now, 1), now); // BF1127 #5
    }

    /** Boss 锁定（及因它改打的那名）位置一直知道，看不见也照算没进展；弩上了弹且看得见它的算在打（ReachWatch.scan） */
    private void watchReach(ServerPlayer p, LivingEntity t, boolean lock, int now) {
        int stall = stallTicks(p, t, (lock || targets.sight.visual(t.getId())) && !(targets.sight.body(t.getId()) && SoldierHands.hasAmmo(p)), hostAirBusy || airRestricted(p, t, now), now);
        if (reach.scan(p, t, stall >= ReachWatch.STALL || targeting.simple.marked(t.getId(), now), now,
                e -> enemyOf(p, e) && !targeting.simple.marked(e.getId(), now) && targets.allows(p, e, false) && targets.worth(p, e) && !airRestricted(p, e, now), e -> bodySeen(p, e)))
            targeting.simple.rejectCurrent(now);
    }

    private record KnownTarget(UUID uuid, Vec3 at, long observedAt) {}
    private record TargetOffer(LivingEntity entity, Vec3 at, long observedAt, SimpleTargetPolicy.Source source, boolean contact, int scanIndex, double coarseDistance) {}
    private final Map<Integer, KnownTarget> acquisitionKnown = new HashMap<>();
    private net.minecraft.server.level.ServerLevel acquisitionWorld;

    private void offerTarget(Map<Integer, TargetOffer> offers, LivingEntity e, Vec3 at, long observedAt, SimpleTargetPolicy.Source source, boolean contact, int scanIndex) {
        if (e == null || at == null) return;
        TargetOffer old = offers.get(e.getId());
        if (old != null) {
            int scanned = scanIndex >= 0 ? scanIndex : old.scanIndex();
            // A coarse spatial identity is not a newer observation of an unseen attacker.
            if (old.contact() || !contact && old.observedAt() >= observedAt) {
                offers.put(e.getId(), new TargetOffer(old.entity(), old.at(), old.observedAt(), old.source(), old.contact(), scanned, old.coarseDistance()));
                return;
            }
            scanIndex = scanned;
        }
        offers.put(e.getId(), new TargetOffer(e, at, observedAt, source, contact, scanIndex, Double.NaN));
    }

    /** Coarse spatial candidates have no observed position until perception succeeds. */
    private void offerSpatialTarget(Map<Integer, TargetOffer> offers, LivingEntity e, int scanIndex, double distanceSquared) {
        TargetOffer old = offers.get(e.getId());
        offers.put(e.getId(), old == null
                ? new TargetOffer(e, null, Long.MIN_VALUE, SimpleTargetPolicy.Source.NEAREST, false, scanIndex, distanceSquared)
                : new TargetOffer(old.entity(), old.at(), old.observedAt(), old.source(), old.contact(), scanIndex, distanceSquared));
    }

    /** Merge known clues and bounded spatial identities, then spend visibility rays in distance order. */
    private SimpleTargetPolicy.Choice nearestAcquisition(ServerPlayer p, int now, TargetSelector.Params tp, int[] rays, CallOut.Heard heardCall) {
        var world = p.level();
        boolean probe = observer.scanEnabled();
        if (acquisitionWorld != world) { acquisitionKnown.clear(); acquisitionWorld = world; }
        Map<Integer, TargetOffer> offers = new java.util.LinkedHashMap<>();
        if (world.getEntity(hitBy) instanceof LivingEntity e && hitFrom.containsKey(hitBy))
            offerTarget(offers, e, vec(hitFrom.get(hitBy).at()), hitFrom.get(hitBy).tick(), SimpleTargetPolicy.Source.HIT_BY, true, -1);
        if (world.getEntity(xhairHit) instanceof LivingEntity e && bodySeen(p, e)) {
            WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
            offerTarget(offers, e, new Vec3(f.x, f.y, f.z), f.tick, SimpleTargetPolicy.Source.XHAIR, false, -1);
        }
        double assist = Math.max(tp.acquireRange(), tp.assistRange());
        if (leaderTarget != null && seenTargetPos != null && p.position().distanceToSqr(seenTargetPos) <= assist * assist)
            offerTarget(offers, leaderTarget, vec(seenTargetPos), seenTargetTick, SimpleTargetPolicy.Source.LEADER, false, -1);
        if (leaderAttacker != null && seenAttackerPos != null && p.position().distanceToSqr(seenAttackerPos) <= assist * assist)
            offerTarget(offers, leaderAttacker, vec(seenAttackerPos), seenAttackerTick, SimpleTargetPolicy.Source.LEADER, false, -1);
        if (heardCall != null && world.getEntity(heardCall.attacker()) instanceof LivingEntity e
                && Notice.onScreen(vec(p.getEyePosition()), p.getYRot(), p.getXRot(),
                        new Vec3(heardCall.at().x(), heardCall.at().y() + e.getEyeHeight(), heardCall.at().z()), noticeFov, noticeFovV))
            offerTarget(offers, e, heardCall.at(), heardCall.due(), SimpleTargetPolicy.Source.CALLOUT, false, -1);
        double radius = SimpleTargetPolicy.scanRadius(now, phase, tp.acquireRange());
        if (radius <= 0 && offers.isEmpty()) return new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE);
        for (var known : acquisitionKnown.entrySet()) {
            Vec3 at = known.getValue().at();
            if (world.getEntity(known.getKey()) instanceof LivingEntity e && e.getUUID().equals(known.getValue().uuid())
                    && p.position().distanceToSqr(at.x(), at.y(), at.z()) <= tp.acquireRange() * tp.acquireRange())
                offerTarget(offers, e, at, known.getValue().observedAt(), SimpleTargetPolicy.Source.NEAREST, false, -1);
        }
        SimpleTargetPolicy.Scan scan = radius > 0 ? targeting.simple.scan(radius) : null;
        if (scan != null) {
            probeScanned = true;
            scan.begin(radius * radius);
            java.util.function.Consumer<LivingEntity> offer = e -> {
                if (e == huntUnknown || !enemyOf(p, e) || targeting.simple.marked(e.getId(), now)) return;
                if (probe) { probeOffered++; observer.offered(p.distanceTo(e)); }
                scan.offer(e.getId(), p.distanceToSqr(e));
            };
            PlayerIndex.query(world, p.getX(), p.getY(), p.getZ(), radius, offer::accept);
            io.github.noncontextual.playerecho.brain.perception.MobIndex.box(world, p.getBoundingBox().inflate(Math.min(radius, MOB_RANGE)), e -> enemyOf(p, e), offer);
            for (int i = 0; i < scan.size(); i++) {
                if (!(world.getEntity(scan.id(i)) instanceof LivingEntity e)) continue;
                offerSpatialTarget(offers, e, i, scan.distanceSquared(i));
            }
            if (scan.size() == 0) scan.reset();
        }
        var ordered = new SimpleTargetPolicy.Candidates();
        for (var e : offers.values()) ordered.offer(e.entity().getId(), e.at() == null ? e.coarseDistance()
                : p.position().distanceToSqr(e.at().x(), e.at().y(), e.at().z()) * favor.scale(e.entity(), now), e.source());
        boolean[] examined = new boolean[SimpleTargetPolicy.Scan.CAP];
        var viable = new SimpleTargetPolicy.Candidates();
        for (int i = 0; i < ordered.size(); i++) {
            TargetOffer offered = offers.get(ordered.get(i).id());
            LivingEntity e = offered.entity();
            boolean legal = e.isAlive() && enemyOf(p, e) && !targeting.simple.marked(e.getId(), now);
            if (legal && !offered.contact() && !targets.sight.bodies.containsKey(e.getId())
                    && io.github.noncontextual.playerecho.brain.perception.LosCache.needsCast(p, e, Seen.SCAN_TTL) && rays[0] >= SCAN_RAYS) continue;
            if (offered.scanIndex() >= 0) examined[offered.scanIndex()] = true;
            if (legal && !offered.contact() && !targets.worth(p, e)) continue;
            boolean visible = legal && (offered.contact() ? !targets.defendOnly(e.getUUID()) || bodySeen(p, e) : simpleVisible(p, e, now, rays));
            legal = visible && targets.allows(p, e, false) && (offered.contact() || targets.acquirable(p, e)) && !airRestricted(p, e, now);
            if (!legal) { acquisitionKnown.remove(e.getId()); continue; }
            Vec3 at = offered.at();
            if (!offered.contact()) {
                WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
                at = new Vec3(f.x, f.y, f.z);
                rememberAcquisition(p, e, at, f.tick);
            }
            if (probe) probeVis++;
            viable.offer(e.getId(), p.position().distanceToSqr(at.x(), at.y(), at.z()) * favor.scale(e, now), offered.source());
        }
        if (scan != null) for (int i = 0; i < scan.size() && examined[i]; i++) scan.examined(i);
        if (viable.size() == 0) return new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE);
        var picked = viable.get(0);
        if (picked.source() == SimpleTargetPolicy.Source.CALLOUT) observer.commandEvent(p, UnitObserver.Cmd.SEEN);
        if (leaderAttacker != null && picked.id() == leaderAttacker.getId()) leaderAttackerPicks++;
        return new SimpleTargetPolicy.Choice(picked.id(), picked.source());
    }

    private void rememberAcquisition(ServerPlayer p, LivingEntity e, Vec3 at, long observedAt) {
        acquisitionKnown.put(e.getId(), new KnownTarget(e.getUUID(), at, observedAt));
        if (acquisitionKnown.size() <= SimpleTargetPolicy.Scan.CAP) return;
        Vec3 self = vec(p.position());
        var farthest = acquisitionKnown.entrySet().stream().max(java.util.Comparator.comparingDouble(k -> self.sub(k.getValue().at()).length())).orElseThrow();
        acquisitionKnown.remove(farthest.getKey());
    }

    public int leaderAttackerPicks;

    private boolean simpleVisible(ServerPlayer p, LivingEntity e, int now, int[] rays) {
        // 隔墙看得见名牌也算知道它在哪（SKILLS §3.8，同旧路径 acquirable 第一步）：简化选目标原来只问视线，墙后挂名牌的靶子永远选不上
        //（ac_dig_wall / ac_dig_3 / ac_stuck_dirt_ring 兵在起点不动，接手时即红，11-05）
        return labelSeen(p, e) || noticed(p, e, now, rays);
    }

    /** 地面优先总开关（A/B 对照：-Dplayerecho.groundFirst=false 关） */
    static final boolean GROUND_FIRST = !"false".equals(SwitchRegistry.property("playerecho.groundFirst"));
    /** 本 tick 本兵按地面优先分类候选（步兵、没有会用的远程或拉升手段，selectTarget 开头定）；本 tick 选中的目标对它是受限空中目标 */
    private boolean groundFirst, targetAir;

    /** 目标层结论读（TargetFacts.air）：当前目标是受限空中目标 */
    public boolean targetAirRestricted() {
        return targetAir && target != null;
    }

    /**
     * 这名敌人对本兵是不是受限空中目标（GroundFirst）：只用延迟视图（WorldTape 的 t − OBSERVE 帧，与快照 EnemyView.onGround / gliding 同源）
     * 与看得见的地形；步兵、没有远程或拉升手段时才分类；攻击指令的目标不受限（指令优先）
     */
    private boolean airRestricted(ServerPlayer p, LivingEntity e, int now) {
        if (!groundFirst || e.getUUID().equals(view.attack())) return false;
        if (!bodySeen(p, e)) return false;
        WorldTape.Frame f = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
        if (!f.gliding && (f.onGround || f.y - p.getY() <= io.github.noncontextual.playerecho.brain.core.GroundFirst.ABOVE)) return false;
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        if (Snapshot.EnemyView.boxDistance(new Vec3(eye.x, eye.y, eye.z), new Vec3(f.x, f.y, f.z), e.getBbWidth() / 2, e.getBbHeight()) <= Range.MELEE_REACH) return false;
        if (f.gliding) return true;
        var w = p.level();
        int bx = Mth.floor(f.x), by = Mth.floor(f.y), bz = Mth.floor(f.z);
        boolean standable = false;
        var at = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int k = 0; k <= (int) io.github.noncontextual.playerecho.brain.core.GroundFirst.BELOW && !standable; k++) {
            at.set(bx, by - k, bz);
            var st = w.getBlockState(at);
            standable = !st.getCollisionShape(w, at).isEmpty() || !st.getFluidState().isEmpty();
        }
        if (standable) return false;
        // 连续不着地帧数：往回数到 AIR_TICKS。录像带从第一次有人看它才开始记：记下的每一帧都不着地、往前没有了的，按一直在天上算
        //（第一眼就在高处、脚下没地的多半是飞的；被击飞是在看着它的时候发生的，录像带里有着地的那一帧）
        int airborne = 1;
        while (airborne < io.github.noncontextual.playerecho.brain.core.GroundFirst.AIR_TICKS) {
            WorldTape.Frame g = WorldTape.at(e, now, f.tick - airborne);
            if (g.tick != f.tick - airborne) {
                airborne = io.github.noncontextual.playerecho.brain.core.GroundFirst.AIR_TICKS;
                break;
            }
            if (g.onGround) break;
            airborne++;
        }
        return io.github.noncontextual.playerecho.brain.core.GroundFirst.air(false, false, airborne, f.y - p.getY(), false);
    }

    /** 未锁定的追猎目标只提供带误差的水平方位。 */
    private LivingEntity huntUnknown;
    private double huntDir = Double.NaN;
    private int huntDirNext;
    /** 方位误差 σ（度）与搜索点的距离（格，不暴露真实距离）：AI 助手 11-01 代定 */
    static final double HUNT_BEARING_SD = 10, HUNT_SEARCH = 16;

    /**
     * 本 tick 的 Boss 锁定目标（JamatoBoss.lockFor）与改打的那名（lockReaction，写进 lockOff），一 tick 算一次：跟随视距圈 / 牵引区在选目标之前就按它放行
     * （scopeExempt），选目标再用同一份，两处不差一 tick
     */
    private UUID bossLock(ServerPlayer p) {
        int now = now(p);
        if (bossLockAt != now) {
            bossLockAt = now;
            bossLockNow = bossFacts.lockedTarget().apply(this, p);
            lockOff = lockReaction(p, bossLockNow);
        }
        return bossLockNow;
    }

    /**
     * Boss 锁定期间被别的敌人近身打中时改打谁（LockReact，作者 11-19 三种偏好）：候选只从受击记录 hitFrom 里取（不扫实体），
     * 近身 = BUSY_WITHIN（同召来途中「反击记录里且在这个距离内可打」，Stance），还手的时限 = hitFrom 的保留期 HIT_FROM_KEEP。没锁定时清掉
     */
    private LivingEntity lockReaction(ServerPlayer p, UUID lock) {
        if (lock == null || lockReact == io.github.noncontextual.playerecho.brain.core.LockReact.Mode.IGNORE) {
            lockDivert.clear();
            return null;
        }
        var world = p.level();
        double near = BUSY_WITHIN * BUSY_WITHIN, best = near;
        int cand = -1;
        for (int id : hitFrom.keySet())
            if (world.getEntity(id) instanceof LivingEntity e && e.isAlive() && !e.getUUID().equals(lock) && enemyOf(p, e) && p.distanceToSqr(e) <= best) {
                best = p.distanceToSqr(e);
                cand = id;
            }
        LivingEntity cur = world.getEntity(lockDivert.current()) instanceof LivingEntity e && e.isAlive() && enemyOf(p, e) ? e : null;
        int id = lockDivert.step(lockReact, cur != null && p.distanceToSqr(cur) <= near, cur != null && hitFrom.containsKey(cur.getId()), cand);
        return id >= 0 && world.getEntity(id) instanceof LivingEntity e ? e : null;
    }

    private boolean arrivedAt(ServerPlayer p, int now) {
        return nav.mining(now, 20) || hostAirBusy ? memory.arrived() : memory.arrivedAt(now, vec(p.position()));
    }

    /** 候选只采集本 tick 的分实体证据，不改锁定、记忆或转向。 */
    private boolean canHunt(ServerPlayer p, LivingEntity h, int now, boolean boss) {
        boolean fresh = bodySeen(p, h) || labelSeen(p, h) || ear.heardNow(h.getId()) || freshAttacker == h || boss;
        return targeting.simple.hunt(h.getId(), fresh, targets.allows(p, h, true),
                () -> memory.lost(now, memoryRng, named(h, bossLock(p)), arrivedAt(p, now)));
    }

    /** 目标是不是还在生效的命令点名的（攻击令 / 首要目标的已听到指令、Boss 锁定）：TargetMemory.lost 的 named（W3 R3 L6） */
    private boolean named(LivingEntity e, UUID bossLock) {
        UUID id = e.getUUID();
        return id.equals(view.attack()) || id.equals(bossLock);
    }

    /** 没锁定的追猎目标：同维度时每 max(10, 一次判断性反应) tick 重估一次大致方位（真实方位 + N(0, σ)）；没有追猎时清掉 */
    private void huntDirection(ServerPlayer p, LivingEntity h, int now) {
        if (h == null) {
            huntDir = Double.NaN;
            return;
        }
        huntUnknown = h;
        if (Double.isNaN(huntDir) || now >= huntDirNext) {
            huntDir = Math.atan2(h.getZ() - p.getZ(), h.getX() - p.getX()) + Math.toRadians(HUNT_BEARING_SD) * huntRng.nextGaussian();
            huntDirNext = now + (int) Math.max(10, Math.round(judge.sample(huntRng)));
        }
    }

    /** 命令层的锚点：没锁定的追猎目标在时 = 本兵位置 + 大致方位 × HUNT_SEARCH（往那边搜），否则照常 */
    private UUID cmdAnchorId(Player master) {
        return huntUnknown != null && !Double.isNaN(huntDir) ? anchorId(6) : anchorUuid(master);
    }

    private CommandLayer.Leader cmdAnchor(ServerPlayer p, Player master) {
        if (huntUnknown == null || Double.isNaN(huntDir)) return anchorView(p, master);
        float yaw = (float) Math.toDegrees(huntDir) - 90;
        return new CommandLayer.Leader(anchorId(6), WorldScope.id(p), new Vec3(p.getX() + Math.cos(huntDir) * HUNT_SEARCH, p.getY(), p.getZ() + Math.sin(huntDir) * HUNT_SEARCH), yaw);
    }

    /** 没锁定的追猎目标此刻的大致方位（弧度，测试读）；NaN = 没有 */
    public double huntBearing() {
        return huntUnknown == null ? Double.NaN : huntDir;
    }

    /** 5b 的宿主适配：仅查询共享网格，队友关系与 idleView 一致。 */
    private boolean crowdMate(ServerPlayer p, LivingEntity e) {
        if (Lean.BRAIN) return e != p && IdleFacts.notEnemyMember(p, e, relations.friendly(p, this, e));
        return e != p && !enemyOf(p, e) && relations.friendly(p, this, e);
    }

    private boolean crowdMelee() {
        // 指挥官（锤）也吃防扎堆的换目标（S2）；士兵按近战武器类别
        return closeLatch.close() || !crossbowSelected();
    }

    /** R6-3（作者 11-06「恢复这个功能」）：贴身间距事实写进快照 s.crowd，Crowd 技能读；按 df35ad34 删前实现恢复 */
    void crowdView(ServerPlayer p, Snapshot s, long tick) {
        var t = s.target();
        crowd.target(t == null ? -1 : t.id);
        boolean eligible = t != null && t.visible && targetSeen() && crowdMelee();
        if (!eligible || t.inReach || freshAttacker == target) crowd.release();
        Vec3 self = s.self.pos, at = t == null ? self : t.pos;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, at);
        var nearest = new CrowdRule.Mate[1];
        if (eligible && d <= 4.5 && crowd.needsMate(tick)) {
            PlayerIndex.queryHorizontal(p.level(), self.x(), self.y(), self.z(), crowd.queryRadius(), 1.5, e -> {
                if (!crowdMate(p, e.ref())) return;
                var m = new CrowdRule.Mate(e.id(), new Vec3(e.x(), e.y(), e.z()), e.ref().getYRot());
                if (crowd.mate() >= 0 && e.id() == crowd.mate()) nearest[0] = m;
                else if (CrowdRule.sameTarget(self, at, m)
                        && (nearest[0] == null || nearest[0].id() != crowd.mate()
                        && io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, m.pos()) < io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, nearest[0].pos()))) nearest[0] = m;
            });
        }
        crowd.spacing(tick, self, at, eligible && d <= 4.5, t != null && t.allyInCrosshair, nearest[0], habits.profile(),
                () -> (int) Math.max(0, Math.round(judge.sample(crowdRng))), crowdRng, s.crowd);
        s.crowd.ringWait = crowd.waiting();
        s.crowd.ringRadius = habits.profile().num("crowd.ringRadius", 5);
    }

    /**
     * 驻扎到了自己的站格（leader_commands §4.12，作者 10-31「多人队伍驻扎的话会拥挤」）：闲逛只在站格 HOLD_IDLE_RADIUS 内（落点 0.5–0.8 格），
     * 离站格超过 HOLD_FOLLOW_RADIUS 就走回去；跟随我时照旧按习惯的 regroup.followRadius（默认 2.5）。两个值 AI 助手代定；
     * HOLD_FOLLOW_RADIUS 1.2 → 1.0（fix-designs R3-13，AI 助手代定（11-05 夜，作者授权）：与验收线「站格 1 格内」一致，闲逛落点 ≤ 0.8 不受影响）
     */
    public static final double HOLD_IDLE_RADIUS = 1.5, HOLD_FOLLOW_RADIUS = 1.0;

    /**
     * 跟随站格（StandCells）上闲逛与被挤开（作者 11-14「闲置别挤」）：两名邻兵各朝对方逛 w，最近还隔「格距 − 2w」，要 ≥ STAND_CLEAR（0.8，挤的口径），
     * 所以闲逛最远 w = (格距 − STAND_CLEAR) / 2：隔 2.0 逛 0.6、斜邻 1.41 逛 0.3、相邻 1.0 只剩 Idle 的最小落点 STAND_WANDER_MIN（只站着看、跳、蹲）；
     * 隔得远的照跟随半径习惯（扣掉 Idle 落点余量 IDLE_WALK_MARGIN）逛，空闲的跑跳、来回跑照旧（AC-IDLE-19）。离格心超过 w + STAND_SLACK 才走回去
     *（不低于 STAND_LEAVE_MIN：11-14 实测 0.55 时密台面上一人走回去顶开邻格、一圈圈传开）。AI 助手代定
     */
    static final double STAND_CLEAR = 0.8, STAND_WANDER_MIN = 0.2, IDLE_WALK_MARGIN = 0.7, STAND_SLACK = 0.25, STAND_LEAVE_MIN = 0.6;
    /** 搭出去站（StandCells BUILD）是可搭可不搭的活：方块多于这么多才算会搭，留给真要搭的路（同可选路活 RoadWork 的留底 8 块，AC-ROAD reserve） */
    static final int STAND_BUILD_RESERVE = 8;
    /** 这名兵的站格离最近的别人的格多远（LeaderStands.gap） */
    double standGap = Double.NaN;

    /**
     * 离格心多远才走回去：闲逛最远处再加 Idle 自己留的落点余量（IDLE_WALK_MARGIN，闲逛的跑跳会冲过落点；同不分格时的跟随半径 2.5 = 落点 1.8 + 0.7），
     * 但两名邻兵都偏到这么远时还要隔 ≥ STAND_CLEAR − 2 × STAND_SLACK：邻格近时只加 STAND_SLACK。11-15 只加 0.25 时空闲走中起跳 0 次（AC-IDLE-13：跑跳冲出 2.05 就被叫回去）
     */
    double standLeave() {
        double g = Double.isNaN(standGap) ? io.github.noncontextual.playerecho.brain.control.nav.StandCells.GAP_MAX : standGap;
        return Math.min(standWander() + IDLE_WALK_MARGIN, Math.max(standWander(), (g - STAND_CLEAR) / 2) + STAND_SLACK);
    }

    /** 跟随站格上闲逛最远离格心多远（见 STAND_CLEAR） */
    double standWander() {
        double g = Double.isNaN(standGap) ? io.github.noncontextual.playerecho.brain.control.nav.StandCells.GAP_MAX : standGap;
        return Math.max(STAND_WANDER_MIN, Math.min(habits.profile().required("regroup.followRadius") - IDLE_WALK_MARGIN, (g - STAND_CLEAR) / 2));
    }

    /** 本 tick 分到的跟随站格（LeaderStands）；没有为 null */
    public io.github.noncontextual.playerecho.brain.control.nav.StandCells.Slot standCell;

    /** 本 tick 的锚点是驻扎的每兵站格（LeaderArmy.view 每 tick 写）；holdingCell = 已经到了、受拴绳 */
    public boolean holdCell;

    public boolean holdingCell() {
        return holdCell && view.leashAt() != null && anchor != null;
    }

    /** 编队交战姿态是停火（stance_v3 §2）：只打首要目标、不躲不撤、不应呼救 */
    public boolean ceasefire() {
        return view != null && view.gate() == io.github.noncontextual.playerecho.brain.core.OrderView.Gate.CEASEFIRE;
    }

    /** 编队移动命令是坚守原地（stance_v3 §3） */
    public boolean standing() {
        return view != null && view.station() == io.github.noncontextual.playerecho.brain.core.OrderView.Station.STAND;
    }

    /** 坚守原地且被推离了自己的站点（水平 > HOLD_FOLLOW_RADIUS，同站格的「要走回去」）：只有这时脚可以动，命令层走回去 */
    public boolean standAway(ServerPlayer p) {
        if (!standing() || anchor == null) return false;
        double dx = p.getX() - anchor.pos().x(), dz = p.getZ() - anchor.pos().z();
        return dx * dx + dz * dz > HOLD_FOLLOW_RADIUS * HOLD_FOLLOW_RADIUS;
    }

    /** 本兵站格离最近队友站格的水平距离（分格时算，LeaderArmy.view 每 tick 写）；NaN = 不是分到的站格 */
    public double holdGap = Double.NaN;

    /**
     * 站格挤时缩小闲逛半径（11-01，AC-HOLD-SPREAD-1 台面 8 人）：格距 ≥ HoldCells.SPACING 照旧 HOLD_IDLE_RADIUS（落点 0.5–0.8 格）；
     * 格距每少 0.1 半径少 0.3，到 2.0 时落点 ≤ 0.2 格，下限 0.9（落点 ≤ 0.2 格）。系数 AI 助手代定
     */
    double idleRadius() {
        // 跟随站格：落点最远 standWander（Idle 的半径要加回它扣的落点余量）
        if (standCell != null) return standWander() + IDLE_WALK_MARGIN;
        if (!holdingCell()) return Double.NaN;
        if (Double.isNaN(holdGap) || holdGap >= io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING) return HOLD_IDLE_RADIUS;
        return Math.max(0.9, HOLD_IDLE_RADIUS - 3.0 * (io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING - holdGap));
    }

    /** 离站格多远走回去：同 idleRadius 按格距缩（格距 2.2 起 1.0，约 2.07 及以下到下限 0.6；站格挤时被推开、闲逛转身留下的偏移不攒到 1.0 才回） */
    double holdFollowRadius() {
        if (Double.isNaN(holdGap) || holdGap >= io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING) return HOLD_FOLLOW_RADIUS;
        return Math.max(0.6, HOLD_FOLLOW_RADIUS - 3.0 * (io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING - holdGap));
    }

    io.github.noncontextual.playerecho.brain.core.Vec3 idleSpot() {
        if (!idleGate) return null;
        return idleLookOnly || order.dest() == null ? vec(lastPlayer.position()) : order.dest();
    }

    /** 拟人统计：当前目标被放弃的原因（死亡 / 离开、超出放弃半径、看不见太久、不可达） */
    private String dropWhy(int before, boolean unreachable) {
        if (unreachable) return "unreachable";
        if (!(lastPlayer.level().getEntity(before) instanceof LivingEntity e) || !e.isAlive()) return "gone";
        return lastPlayer.distanceTo(e) > targeting.params().dropRange() ? "far" : "unseen";
    }

    /** B1b：按本兵抽到的 aim 档、速度系数与灵敏度建 AimModel（docs/SKILLS.md §3.7.3）；随机流独立于战斗流 */
    public io.github.noncontextual.playerecho.brain.control.AimModel aimModel() {
        SkillDef d = ContentRegistry.get().skill("aim");
        ProfParams t = io.github.noncontextual.playerecho.brain.skill.TierLerp.at(q -> d.tier(String.valueOf(q)), habits.profile().required("tier.aim"));
        var b = d.json.getAsJsonObject("base");
        HabitView h = habits.profile();
        var params = new io.github.noncontextual.playerecho.brain.control.AimModel.Params(t.need("a"), t.need("b"), b.get("w").getAsDouble(),
                b.get("over").getAsDouble(), t.need("sdAlong"), t.need("sdCross"), t.need("floor"), t.need("tau"),
                t.need("ouDeg"), b.get("ouTheta").getAsDouble(), b.get("trackGain").getAsDouble(), b.get("throwDeg").getAsDouble(),
                h.required("aim.speed"), io.github.noncontextual.playerecho.brain.control.AimModel.quantum(h.required("aim.sensitivity")),
                io.github.noncontextual.playerecho.brain.control.AimModel.FB_DELAY, t.need("pursuitGain"));
        return new io.github.noncontextual.playerecho.brain.control.AimModel(params, Rng.seeded(id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ 0xA1A1A1L));
    }

    /** 本兵的一次判断性反应（tick） */
    int judgeTicks() {
        return (int) Math.max(0, Math.round(judge.sample(perceptionRng)));
    }

    /**
     * "注意到"（§3.7.2）：e 在 t − 2 帧相对本兵 t − 2 帧朝向的视野半角内，且 r_judge tick 前也在。两边都读 WorldTape，
     * 第一次读到的实体只有当前帧，按当前帧算
     */
    private boolean noticed(ServerPlayer p, LivingEntity e, long now, int[] rays) {
        if (!vision.inCone(p, e)) return false;
        if (p.distanceTo(e) > NEAR_SIGHT || e.isShiftKeyDown()) {
            long frame = now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE;
            int r = judgeTicks();
            if (!onScreenAt(p, e, now, frame) || !onScreenAt(p, e, now, frame - r)) return false;
        }
        if (!targets.sight.bodies.containsKey(e.getId()) && io.github.noncontextual.playerecho.brain.perception.LosCache.needsCast(p, e, Seen.SCAN_TTL)
                && rays[0]++ >= SCAN_RAYS) return false;
        return bodySeen(p, e);
    }

    private boolean onScreenAt(ServerPlayer p, LivingEntity e, long now, long frame) {
        return vision.inCone(WorldTape.at(p, now, frame), WorldTape.at(e, now, frame));
    }

    /** 记忆里的实体：leaderMemoryTicks 内见到的，否则 null */
    private LivingEntity seen(int id, int tick, int now) {
        if (id < 0 || now - tick > targeting.leaderMemory()) return null;
        return lastPlayer.level().getEntity(id) instanceof LivingEntity l ? l : null;
    }

    /** 本兵现在跟的首领（NullArmy 在首领出手 / 挨打时据此找它的兵） */
    public UUID masterId() {
        return master == null ? null : master.getUUID();
    }

    /** 已记住首领与 other 的这次交手（同一对象 10 tick 内不重复做视线检查） */
    public boolean sawRecently(boolean attacker, int other, int now) {
        return attacker ? seenAttackerId == other && now - seenAttackerTick < 10 : seenTargetId == other && now - seenTargetTick < 10;
    }

    /** 首领出手 / 挨打的那一刻本兵看得见首领或对方（NullArmy.leaderEvent 做的视线检查）：记下对方与它当时的位置，leaderMemoryTicks 内有效 */
    public void sawLeaderFight(boolean attacker, int other, net.minecraft.world.phys.Vec3 at, int now) {
        if (attacker) {
            seenAttackerId = other;
            seenAttackerTick = now;
            seenAttackerPos = at;
        } else {
            seenTargetId = other;
            seenTargetTick = now;
            seenTargetPos = at;
        }
    }

    public double assistDrop() {
        return targeting.params().assistDrop();
    }

    /**
     * 呼救（§6.10 小队喊话 + first_principles_1104 C9 首领呼救，同一条规则）：送到时没有目标（也没在应别的攻击者）才接，有目标的作废、不排队；
     * 接了就记下喊话那一刻攻击者的位置——远的跑过去（CommandSkill 读 calloutRun），近的 / 跑到了站住转头看（无目标时由 follow 转头），找到耐心用完；
     * 返回仍在应答的已知位置线索；获取回调先按该位置做屏幕角度门，合并后再按距离消耗视线预算（CALLOUT）
     */
    private CallOut.Heard listen(ServerPlayer p, CallOut.Heard h, LivingEntity cur, int now, TargetSelector.Params tp) {
        Vec3 self = vec(p.position());
        if (answer.offer(h, cur != null, self, now, helpParams())) observer.commandEvent(p, UnitObserver.Cmd.HEARD);
        CallOut.Heard a = answer.active(cur != null, self, now, helpParams());
        if (a == null) return null;
        Entity e = p.level().getEntity(a.attacker());
        if (!(e instanceof LivingEntity l) || !enemyOf(p, l)) { answer.drop(); return null; }
        return self.sub(a.at()).length() <= tp.dropRange() ? a : null;
    }

    /** 呼救的接收参数（习惯 callout.*） */
    private io.github.noncontextual.playerecho.brain.core.HelpCall.Params helpParams() {
        if (helpParams == null) {
            HabitView h = habits.profile();
            helpParams = new io.github.noncontextual.playerecho.brain.core.HelpCall.Params(calloutLook, h.required("callout.runBeyond"), h.required("callout.arriveWithin"),
                    h.required("callout.answerSpeed"));
        }
        return helpParams;
    }

    /** 喊的那一刻收不收攻击者 attacker 的呼救（NullArmy.helpCall 筛接收者）：没有目标、没在应别人的 */
    public boolean acceptsCall(int attacker) {
        return io.github.noncontextual.playerecho.brain.core.HelpCall.accepts(targeting.current() >= 0, answer.attacker(), attacker);
    }

    public Rng callRng() {
        return callRng;
    }

    /** 呼救半径按谁的视距算：在线、同维度的首领，否则自己（假人 = 服务端视距） */
    public ServerPlayer callViewer(ServerPlayer p) {
        return master instanceof ServerPlayer m && WorldScope.same(m, p) ? m : p;
    }

    /**
     * 跟随视距圈 / 牵引区对谁放行（同攻击指令的目标，FollowCombatScope.explicit / LeashZoneBand.exempt）：攻击指令的目标，否则在应 / 应过后仍是目标的呼救攻击者
     * （作者 11-07：呼救不看小队命令与牵引区）
     */
    UUID scopeExempt(ServerPlayer p) {
        UUID bossLock = bossLock(p);
        // 作者 11-20（Goals.BOSS_SCOPE，B3-2 起默认开）：小兵跟着 Boss 用和真人首领同一套跟随视距圈，锁定目标不再放行；Boss 本人不限距离
        // Boss 军打起来时的攻击指令（JamatoBoss 驱动的 attack temp）也是锁定的一部分，同样不放行；呼救的攻击者照旧放行（作者 11-07）
        if (bossLock != null && Goals.BOSS_SCOPE && !bossFacts.bossPlayer().test(p.getUUID())) {
            int id = answer.exempt(targeting.current());
            UUID call = id >= 0 && p.level().getEntity(id) instanceof LivingEntity l ? l.getUUID() : null;
            return call == null || call.equals(bossLock) || call.equals(view.attack()) ? null : call;
        }
        if (bossLock != null) return lockOff != null ? lockOff.getUUID() : reach.divert != null ? reach.divert.getUUID() : bossLock;
        UnitOrders.Temp heard = orderHeard == null ? null : orderHeard.temp();
        if (view.attack() != null && (heard == null || !heard.primary())) return view.attack();
        int id = answer.exempt(targeting.current());
        return id >= 0 && p.level().getEntity(id) instanceof LivingEntity l ? l.getUUID() : null;
    }

    /** 应呼救要跑去的点（喊话那一刻攻击者的位置）；站住看 / 没在应 / 只自卫为 null（NavService.calloutRun） */
    Vec3 calloutRun() {
        return answer.runTo();
    }

    /** 应呼救跑过去（疾跑，不挂首领行程与足迹：目的地不是首领脚下） */
    void runToCall(ServerPlayer p, net.minecraft.world.phys.Vec3 dest) {
        followBranch = "answer";
        marching = true;
        move(p, goal(p, Goals.Source.CALLOUT, dest, 2, true, false), true, null);
    }

    /** 正在找喊话里的攻击者（测试读，AC-BRAIN-3） */
    public boolean listeningCallout() {
        return answer.call() != null;
    }

    /** 本 tick 有到期事件（喊话到达、正在找喊话里的攻击者、归队停顿结束）：LOD 降频时也叫醒决策 */
    boolean dueAt(long now) {
        return command.wakeAt() == now || memory.orienting(now);
    }

    private static final Dbg.Gate CALLOUTS = Dbg.Gate.strict(100);

    /** 被敌人 a 打中：把它喊给附近的队友（§6.10） */
    private void shout(ServerPlayer p, LivingEntity a, int now) {
        int n = directory.shout(this, p, a, now);
        if (n > 0) {
            observer.commandEvent(p, UnitObserver.Cmd.SHOUT);
            // 同一兵被同一人连打只每 100 tick 打一行（0.8.9 实机 4256 行同一对，TODO 4zal）
            String suffix = InputSession.debug ? CALLOUTS.line(p.getUUID(), a.getName().getString(), now) : null;
            if (suffix != null) ModLog.LOG.info("[callout] {} hit by {} -> {} squadmates{}", p.getName().getString(), a.getName().getString(), n, suffix);
        }
    }

    /** 可打判定（leader_commands §3）：基本 ∧ ¬友军 ∧（姿态门槛 ∨ 反击 ∨ 攻击目标），攻击期间的限制另见 Stance（牵引区在目标层 LeashZoneBand）；无首领的兵按 isEnemy */
    public static boolean enemyOf(ServerPlayer p, Entity e) {
        if (!(e != p && e instanceof LivingEntity l && !e.isRemoved() && WorldScope.same(e, p) && l.isAlive())) return false;
        BotUnit u = directory.player(p);
        if (u != null && !u.standalone() && relations.ownPet(p, e))
            return Stance.counterOnly(p, l, u) && Stance.reachable(p, l, u);
        // 自己人永远不是目标（Relations）。独立单位（陪练、独立重锤手）的 owner 不算：它们可以被派去打自己的召唤者，只看记分板同队（同改前）
        if (u != null && u.standalone() || !directory.leaderImmune() ? TeamCache.teammate(p, e) : relations.friendly(p, u, e)) return false;
        return Stance.attackable(p, l, u) && Stance.reachable(p, l, u);
    }

    /** 本 tick 的首领目标 / 攻击者（selectTarget 开头算） */
    private LivingEntity leaderTarget, leaderAttacker;

    private boolean leaderMarked(Entity e) {
        return e != null && (e == leaderTarget || e == leaderAttacker);
    }

    /** 准星下是另一名活着的、约束允许打的敌人：它的实体 id，否则 −1（C8' Q3） */
    int enemyUnder(ServerPlayer p, net.minecraft.world.phys.HitResult h) {
        return h instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity() instanceof LivingEntity l && l != target && l.isAlive()
                && enemyOf(p, l) && targets.allows(p, l, false) ? l.getId() : -1;
    }

    /**
     * 准星下是自己人（0.6.0，AC-FF）：落在一个活着、不是敌人的活体上（同队士兵、首领、中立生物）。按兵的客户端画出来的碰撞箱判
     * （BotInput.crosshair，同出手），兵看得见
     */
    boolean allyUnder(ServerPlayer p, net.minecraft.world.phys.HitResult h) {
        return h instanceof net.minecraft.world.phys.EntityHitResult eh && eh.getEntity() instanceof LivingEntity l && l != target && l.isAlive()
                && !enemyOf(p, l);
    }

    private boolean bodySeen(ServerPlayer p, LivingEntity e) {
        boolean current = e.getId() == targeting.current();
        return targets.sight.bodies.computeIfAbsent(e.getId(), i -> vision.of(p, e, current ? Seen.TARGET_TTL : Seen.SCAN_TTL, current));
    }

    /**
     * 4g 珍珠拉开（AC-PE-1）：目标以外 16 格内看得见的敌人写进 MaceView.others（位置读录像带的延迟视图），逃生连招按敌群挑扔向。
     * 只在残血时由宿主调（平时不查）
     */
    void othersView(ServerPlayer p, io.github.noncontextual.playerecho.brain.core.MaceView m, long tick) {
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.others(p, "column", target, false, this);
        net.minecraft.server.level.ServerLevel w = p.level();
        List<LivingEntity> found = new ArrayList<>();
        PlayerIndex.query(w, p.getX(), p.getY(), p.getZ(), 16, e -> { if (enemyOf(p, e)) found.add(e); });
        io.github.noncontextual.playerecho.brain.perception.MobIndex.box(w, p.getBoundingBox().inflate(16), e -> enemyOf(p, e), found::add);
        Vec3 me = vec(p.position());
        for (LivingEntity e : found) {
            if (e == target || !e.isAlive() || e.distanceToSqr(p) > 256 || !bodySeen(p, e)) continue;
            WorldTape.Frame f = WorldTape.at(e, tick, tick - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
            Snapshot.EnemyView v = new Snapshot.EnemyView();
            v.id = e.getId();
            v.visible = true;
            v.pos = new Vec3(f.x, f.y, f.z);
            v.eye = new Vec3(f.x, f.y + f.eyeHeight, f.z);
            v.dist = v.pos.sub(me).length();
            v.dy = f.y - p.getY();
            m.others.add(v);
        }
    }

    /** 敌对生物（不在玩家索引里）的查询半径（§3.9）：作者 10-26「视距 ×4」，0.6.0 只乘了玩家，这里漏乘；0.8.3 第 6c 步补成 36 × 4（I7，AC-PARAM-15①） */
    public static final double MOB_RANGE = 144;
    /** 近距离正面发现不额外等待两帧。 */
    public static final double NEAR_SIGHT = 16;
    /** 一次扫描（一次 selectTarget）里获取最多问几次视线，按距离从近到远 */
    static final int SCAN_RAYS = 4;

    /** 位置线索适配器：规则只在新感知层 Visibility（SKILLS §3.10），身体快照另查 LOS。 */
    private boolean labelSeen(ServerPlayer p, LivingEntity e) {
        if (!io.github.noncontextual.playerecho.brain.perception.Visibility.position(p, e, noticeFov, noticeFovV)) return false;
        targets.sight.labels.add(e.getId());
        return true;
    }

    /**
     * 当前目标还在不在候选里：死亡、离开、不再敌对的不在；看得见时照旧按实体当前距离比放弃半径；4c 起看不见时按估计位置的距离比
     * （它其实跑到了哪兵不知道）
     */
    private LivingEntity current(ServerPlayer p, TargetSelector.Params tp) {
        if (targeting.current() < 0) return null;
        Entity e = p.level().getEntity(targeting.current());
        if (!(e instanceof LivingEntity l) || !enemyOf(p, l)) return null;
        double drop = leaderMarked(l) ? tp.assistDrop() : tp.dropRange();
        if (bodySeen(p, l) || labelSeen(p, l)) return p.distanceTo(l) <= drop ? l : null;
        if (memory.id() != l.getId() || !memory.known()) return null;
        Vec3 b = memory.belief(p.level().getServer().getTickCount());
        return Math.sqrt(p.position().distanceToSqr(b.x(), b.y(), b.z())) <= drop ? l : null;
    }

    /** 首领先验里亲眼见到交手那一刻它在哪（看不见时比较距离用，一审 #6） */
    private net.minecraft.world.phys.Vec3 leaderSeenAt(LivingEntity e) {
        if (e.getId() == seenTargetId && seenTargetPos != null) return seenTargetPos;
        return e.getId() == seenAttackerId ? seenAttackerPos : null;
    }

    /** 送达过、还没过期的听觉里 id 的估计位置，没有为 null */
    private Vec3 heard(int id) {
        return ear.at(id);
    }

    /**
     * 4c 听觉（§3.8.3），只在听觉开着时调：取上次以来的声音，是敌人发出的、听得到的就按本兵此刻的位置与朝向加误差，经一次判断性反应排队；
     * 到期的送达（同一发出者留最新一次），过期的丢掉（Ear.listen，逐条与搬出前相同；抽数：反应走感知流、误差走记忆流）
     */
    private void listenSounds(ServerPlayer p, int now) {
        if (io.github.noncontextual.playerecho.brain.mt.Mt.on) MtSense.sound(p, this);
        net.minecraft.server.level.ServerLevel w = p.level();
        boolean probe = observer.scanEnabled() && ear.polled() != Long.MIN_VALUE;
        long t0 = probe ? System.nanoTime() : 0;
        int delivered = ear.listen(now, (after, out) -> SoundTape.since(w, after, out), p.getId(), vec(p.getEyePosition()), p.getYRot(), this::judgeTicks,
                hearing, hearKeep, memoryRng, id -> w.getEntity(id) instanceof LivingEntity e && enemyOf(p, e));
        if (probe) observer.sounds(ear.lastTotal(), ear.lastAudible(), System.nanoTime() - t0);
        for (int i = 0; i < delivered; i++) observer.commandEvent(p, UnitObserver.Cmd.SOUND);
    }

    void dropTarget(ServerPlayer p) {
        commitTarget(p, now(p), new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE), null, false);
    }

    /** 唯一提交点。追猎、保留、换人和失去目标共用同一身份与搜索状态。 */
    private int commitTarget(ServerPlayer p, int now, SimpleTargetPolicy.Choice choice, LivingEntity e, boolean boss) {
        if (e == null && choice.id() >= 0) choice = new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE);
        boolean changed = choice.id() != targeting.current();
        int id = targeting.simple.commit(now, choice, memory);
        targetAir = false;
        if (changed) {
            glanceUntil = Integer.MIN_VALUE;
            labelAt = Integer.MIN_VALUE / 2;
            offScreenSince = now;
            searchYaw = Double.NaN;
        }
        if (e == null) return id;
        if (bodySeen(p, e) || targets.sight.labels.contains(id) || labelSeen(p, e)) {
            if (!targets.sight.body(id)) labelAt = now;
            targets.rememberVisible(p, e, now);
        } else {
            memory.unseen();
            if (boss) memory.bossLock(now, vec(e.position()));
            else if (changed && choice.source() != SimpleTargetPolicy.Source.EXPLICIT) acquiredUnseen(p, id, e, now);
            else if (ear.heardNow(id)) memory.heard(now, heard(id));
            else {
                cue(e, now);
                if (!hostAirBusy && freshAttacker != e) memory.searched(now);
            }
            if (!nav.mining(now, 20) && !hostAirBusy) memory.arrive(now, vec(p.position()));
        }
        if (!boss && e instanceof ServerPlayer player && !player.getEnderPearls().isEmpty() && enemyOf(p, e))
            HitCue.flyingPearl(p, player, vision, memory, now);
        return id;
    }

    private void acquiredUnseen(ServerPlayer p, int id, LivingEntity e, int now) {
        Vec3 h = heard(id);
        if (h != null) {
            memory.heard(now, h);
            observer.commandEvent(p, UnitObserver.Cmd.SOUND_ACQUIRE);
            if (InputSession.debug) ModLog.LOG.info("[target] {} acquires {} by sound at ~{}", p.getName().getString(), e.getName().getString(),
                    Math.round(Math.sqrt(p.position().distanceToSqr(h.x(), h.y(), h.z())) * 10) / 10.0);
        } else if (id == seenTargetId && seenTargetPos != null) memory.heard(now, vec(seenTargetPos));
        else if (id == seenAttackerId && seenAttackerPos != null) memory.heard(now, vec(seenAttackerPos));
        else if (hitFrom.containsKey(id)) {
            // 换到看不见的攻击者（HIT_BY）：从它打中我那一刻的位置开始
            memory.heard(now, vec(hitFrom.get(id).at()));
        } else {
            KnownTarget known = acquisitionKnown.get(id);
            if (known != null && known.uuid().equals(e.getUUID())) memory.heard(known.observedAt(), known.at());
        }
    }

    /** 4c：当前目标此刻看不见时兵以为它在哪（快照与走位用）；看得见、没有目标或不知道为 null */
    Vec3 unseenBelief() {
        if (target == null || targetSeen() || memory.id() != target.getId() || !memory.known()) return null;
        return memory.belief(lastPlayer.level().getServer().getTickCount());
    }

    /** 本 tick 的目标看得见（没有目标为 false） */
    public boolean targetSeen() {
        return target != null && targets.sight.body(target.getId());
    }

    /** 本 tick 的目标只看得见名牌（隔墙）：位置照常（延迟视图），身体上的线索没有 */
    public boolean targetLabelOnly() {
        return target != null && !targetSeen() && targets.sight.labels.contains(target.getId());
    }

    /** 这一 tick 在出门（载体车道 portalExit）：指令技能这一 tick 不动（同改前出门那一 tick 命令段不跟随） */
    private int leftPortalAt = Integer.MIN_VALUE;

    boolean leavingPortal(int now) {
        return leftPortalAt == now;
    }

    /** 身体站在传送门格里（出门的前提，Navigator.leavePortal 同一判据）：建快照时用来让停顿不在这一 tick 闲逛 */
    boolean inPortalFrame(ServerPlayer p) {
        return InputHazard.inPortal(new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false), p);
    }

    /** 只自卫通常不出门；已到达的原生回程须先走出框，否则异维首领会让冷却永远续期。 */
    boolean portalExit(ServerPlayer p) {
        if ((combatDefendOnly() && !PortalFollow.canLeaveReturn(p, this)) || !nav.leavePortal(p)) return false;
        leftPortalAt = now(p);
        return true;
    }

    /** 姿态车道 postureKeep（S2a，原 act 头三行）：在装弩的 tick 不松手持物、不拿回近战武器；仪态管着手时手归它，不收手持物、不松用物品、不装弩（stance_v3 §4） */
    void postureStep(ServerPlayer p) {
        if (postureHands()) return;
        if (target == null && preloadCrossbow(p)) return;
        if (target == null || !crossbowSelected()) SoldierHands.releaseStray(p);
        if (target == null && ItemCaps.crossbow(p.getMainHandItem()) && !p.isUsingItem()) SoldierHands.holdWeapon(p, habits.profile());
    }

    // ---- 打法的宿主零件（s2_design S2b：共用接近原子经 NavService 的 FightPort 调，按键交成打法的意图；次序由接近原子按改前 act() 定）----

    boolean crossbowSelected() {
        return shadow != null && shadow.snap != null && CrossbowStyle.ID.equals(shadow.snap.primary);
    }

    /** W4-B */
    double closeEnter() {
        return NullTuning.get().closeEnter;
    }

    /** W4-B */
    int shooterTicks(ServerPlayer p) {
        return closeLatch.close() || !usesCrossbow() ? Integer.MAX_VALUE : SoldierHands.crossbowTicks(p);
    }

    /** 上一 tick 有打法在触及内交战（B7，接近原子记）：游击窗口、步态统计读 */
    private boolean engagedPrev(int now) {
        var a = shadow == null ? null : shadow.approach();
        return a != null && a.wasEngaged(now);
    }

    /** 带目标脱困（A14，朝目标的估计位置挖 / 跳出） */
    boolean fightUnstick(ServerPlayer p) {
        return target != null && nav.unstick(p, seenPos(target));
    }

    /** 追龙环格（A15） */
    boolean fightRing(ServerPlayer p) {
        return target != null && ringStep(p);
    }

    /** 等高空龙（A16）：首次放下追击路径、拿近战武器；离命令目的地 &gt; 8 格先走过去（不追龙的投影），否则看着龙 */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step dragonWaitStep(ServerPlayer p, boolean maceStyle) {
        if (!dragonWaiting) nav.disengage("dragonWait");
        dragonWaiting = true;
        if (!maceStyle) SoldierHands.holdWeapon(p, habits.profile());
        // 等龙不能把还在进岛 / 归队的兵钉在出生平台；这里只走自己命令的已知目的地，不追龙的投影。
        if (order != null && order.dest() != null && p.distanceToSqr(pos(order.dest())) > 64) {
            nav.leaderTrip(order.exact(), null, -1);
            move(p, goal(p, Goals.Source.DRAGON_WAIT, pos(order.dest()), 8, true, order.exact()), false, null);
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(null);
        }
        BotInput.proposeFace(p, "soldier", aim(target));
        followBranch = "dragonWait";
        return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
    }

    /** 近战族的接近与交战（A23–A30） */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step meleeStep(ServerPlayer p, boolean skirmish, boolean wasEngaged, boolean ordinary, boolean maceStyle, Boolean ray, FightMotion motion, Integer weapon) {
        dragonWaiting = false;
        return melee(p, target, skirmish, wasEngaged, false, ordinary, maceStyle, ray, motion, weapon);
    }

    /** 弩打法（A17–A21） */
    io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step rangedStep(ServerPlayer p, boolean wasEngaged, boolean maceStyle,
                                                                       FightMotion motion, Integer weapon) {
        dragonWaiting = false;
        return ranged(p, target, dist, wasEngaged, maceStyle, motion, weapon);
    }

    /** 游击后撤按键（A31） */
    void retreatStep(ServerPlayer p) {
        if (target != null && !combatDefendOnly()) retreatKeys(p, target);
    }

    /** 寻路器这一 tick 在故意等（桥头排队、等让路、找不到路原地等）或在挖 / 搭（推进契约的 STEP） */
    boolean navWorking(ServerPlayer p) {
        int now = now(p);
        return nav.queued(now) || nav.waiting(now) || nav.editing(now, 1) || nav.waitingNoPath(now);
    }

    /** 门边作战平台（end_campaign §2.6）：这一 tick 在搭的环格与开始搭它的 tick */
    private net.minecraft.core.BlockPos ringCell;
    private int ringSince;

    /**
     * 门边作战平台（end_campaign §2.6 第 1 条）：首领在门边（跟随的目的地离返回门 DEST_ZONE 内）或在追龙、此刻够不着它（近战不在触及内，
     * 将军看不见它或在射程外）时，领一段弧补环格：寻路器精确目标走上那一格（下面空着就搭）。同一格 STALL tick 没搭上就对自己封掉。没活返回 false
     */
    private boolean ringStep(ServerPlayer p) {
        boolean dragon = target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon;
        if (target != null && !dragon) return false;
        if (dragon && (crossbowSelected() ? io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, target) && dist <= NullTuning.get().rangedShootWithin : BotInput.inReachSeen(p, target, Range.MELEE_REACH + 1))) return false;
        if (target == null) {
            if (order == null || order.dest() == null || order.mode() != CommandLayer.Mode.FOLLOW && order.mode() != CommandLayer.Mode.REGROUP) return false;
            if (!ringSite(p, order.dest())) return false;
        }
        int now = now(p);
        EndRing.Stance entry = EndRing.entry(p, this);
        if (entry != null) {
            ringCell = null;
            SoldierHands.lowerShield(p);
            ringWalk(p, entry.dest());
            return true;
        }
        var cell = EndRing.job(p, now, atomFails);
        if (cell == null) {
            ringCell = null;
            return false;
        }
        if (!cell.equals(ringCell)) {
            ringCell = cell;
            ringSince = now;
        } else if (now - ringSince > EndRing.STALL) {
            banBuildCell(p, cell, false);
            ringCell = null;
            return false;
        }
        SoldierHands.lowerShield(p);
        ringBuild(p, cell);
        return true;
    }

    net.minecraft.world.phys.Vec3 ringEntry(ServerPlayer player) {
        EndRing.Stance entry = EndRing.entry(player, this);
        return entry == null ? null : entry.dest();
    }

    BlockPos ringJob(ServerPlayer player) {
        return EndRing.job(player, player.level().getServer().getTickCount(), atomFails);
    }

    int ringStall() {
        return EndRing.STALL;
    }

    void banBuildCell(ServerPlayer player, BlockPos cell, boolean deck) {
        EndRing.buildFailed(player, atomFails, cell, deck, player.level().getServer().getTickCount());
    }

    /** 已有碗沿入口只走路；不能继承上一段首领行程的挖放授权。 */
    void ringWalk(ServerPlayer p, net.minecraft.world.phys.Vec3 entry) {
        followBranch = "ringEntry";
        nav.retarget(true);
        // 半径2会把坑壁前的身体当成已到达，必须实际跃上这一格；仍只寻步行路。
        nav.leaderTrip(true, null, -1);
        nav.stuckDig(false);
        navTo(p, goal(p, Goals.Source.RING_ENTRY, entry, 0, false, true), false, null, null, false);
    }

    /** 跟随的目的地在返回门 DEST_ZONE 内（门边平台收活；旧 ringStep 与 v3 EndRing 技能共用） */
    boolean ringSite(ServerPlayer p, Vec3 dest) {
        EndRing.Site site = EndRing.site(p.level());
        if (site != null && Math.hypot(dest.x() - (site.ox() + 0.5), dest.z() - (site.oz() + 0.5)) <= EndRing.DEST_ZONE) return true;
        // 首领身边的台面（LeaderDeck）：站到首领那一层的兵补身边的缝，同一个指令技能执行
        return deckSite(p);
    }

    /** 同一首领、同一世界的兵数（begin 每 tick 写，LeaderDeck 判断台面够不够站用） */
    private int crowdCount;

    private boolean deckSite(ServerPlayer p) {
        // 飞上来的收尾还没做完（手里拿着鞘翅等着换回胸甲）时不领补缝的活：补缝要切到方块格，和收尾抢快捷栏（AC-HOTBAR-1 实测 鞘翅 ↔ 末地石 频闪 1 次）
        if (shadow != null && shadow.mace != null && shadow.mace.lift.active()) return false;
        // 手上有往上搭的名额 / 在圈上等名额的兵在垫柱子，不领拓宽的活
        if (LeaderDeck.WIDE && (nav.climbSlotHeld() || nav.climbWaitingOnRing())) return false;
        return SoldierNavHost.casualBuild(orderHeard) && LeaderDeck.site(p, master, nav.platformR());
    }

    /**
     * 补脚边的一格台面（LeaderDeck 领的脚格 cell，紧挨着自己站的格）：潜行挪到自己这一格朝那边的边上，手上拿方块，
     * 对着要放的那一格（脚下那一层）看过去，站稳了就放。放法同 RoadWork（原版贴着脚下那块的侧面放）
     */
    void deckBuild(ServerPlayer p, net.minecraft.core.BlockPos cell) {
        followBranch = "deck";
        goals.set(goal(p, Goals.Source.DECK, net.minecraft.world.phys.Vec3.atBottomCenterOf(cell), 0, false, true), now(p));
        // 一次只干一样搭的活：路边的可选路活（RoadWork）让给补台面，放掉它的桥头认领（不放的话 deck 这一路不调寻路，路活的「目的地挪了 / 不安全就取消」
        // 一直不跑，认领一直挡着别人；11-15 AC-ROAD-BOUNDARY：首领传走后补台面接手，路活 3 tick 内没取消）
        nav.cancelRoadWork(); deckActiveAt = now(p);
        net.minecraft.core.BlockPos at = cell.below();
        // 同寻路执行器搭一格的做法（StepExecutor BRIDGE）：潜行朝要放的那格一直走（原版潜行不会走下边缘，身体自己停在探出去的位置，
        // 眼睛过了边才看得见脚下那块的侧面），每 tick 试着放，放上了就不再往前
        BotInput.proposeFace(p, "soldier", net.minecraft.world.phys.Vec3.atCenterOf(at));
        boolean clicked = Survival.place(p, at);
        BotInput input = BotInput.of(p);
        input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "deckBuild", true);
        input.bridgeEdge = true;
        input.edgeWork();
        input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "deckBuild", false);
        LeaderDeck.ticks++;
        if (p.getDeltaMovement().horizontalDistanceSqr() > 0.0004) LeaderDeck.moving++;
        if (clicked) LeaderDeck.built++;
        else BotInput.proposeSteer(p, "soldier", new net.minecraft.world.phys.Vec3(at.getX() + 0.5 - p.getX(), 0, at.getZ() + 0.5 - p.getZ()));
    }

    /** 这名兵现在该补的台面缝（脚格）；没活为 null */
    net.minecraft.core.BlockPos deckJob(ServerPlayer p) {
        long t = now(p);
        // 没活时隔一轮再问，有活时每 tick 续领。
        if (!deckSite(p) || t < deckRetryAt) return null;
        net.minecraft.core.BlockPos cell = LeaderDeck.job(p, master, nav.platformR(), crowdCount, atomFails, t);
        if (cell == null) deckRetryAt = t + LeaderDeck.RETRY; else deckActiveAt = t;
        return cell;
    }
    private long deckRetryAt = Long.MIN_VALUE, deckActiveAt = Long.MIN_VALUE;
    boolean building(long tick, BotInput in) { return tick - deckActiveAt <= 2 || LeaderDeck.handBusy(tick, in.buildAt, deckRetryAt); }

    /** 精确目标走上这一环格，下面空着就搭 */
    void ringBuild(ServerPlayer p, net.minecraft.core.BlockPos cell) {
        followBranch = "ring"; deckActiveAt = now(p);
        nav.fixedConstructionGoal(cell, now(p));
        nav.leaderTrip(true, null, -1);
        navTo(p, goal(p, Goals.Source.RING_BUILD, new net.minecraft.world.phys.Vec3(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5), 0, false, true), false, null, null, true);
    }

    // ---- 跟随的宿主零件（指令技能经 NavService 用，v3_contracts §2 WS-D） ----

    /** 站在阵位上不走时也登记首领的足迹：首领起步之前走过的格也要记着；返回足迹（赶路时挂） */
    io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail footprints(ServerPlayer p) {
        followBranchTick = now(p);
        return LeaderTrails.of(p.level().getServer(), anchorUuid(master));
    }

    /** 听到喊话时攻击者的位置（脚底）；没在听为 null */
    Vec3 calloutAt() {
        return answer.call() == null ? null : answer.call().at();
    }

    void faceCallout(ServerPlayer p, Vec3 at) {
        followBranch = "listen";
        BotInput.proposeFace(p, "soldier", pos(at));
    }

    /**
     * 首领过了门（AC-PORTAL-1）：轮到自己出发就走进同一扇门，进了门站着等原版传送。
     * R16：只有领袖锚点（交战 + 跟随）才跟过门；待命、集合、漫步中的兵不因 owner 过门被带走。不跟为 null
     */
    net.minecraft.world.phys.Vec3 portalGate(ServerPlayer p) {
        UUID lead = EquipmentEscrow.held(p) ? null : portalLead();
        return lead != null && order != null && (order.mode() == CommandLayer.Mode.FOLLOW || order.mode() == CommandLayer.Mode.REGROUP)
                ? PortalFollow.orRide(p, PortalFollow.target(p, lead, habits.profile(), true)) : PortalFollow.orRide(p, null);
    }

    void enterPortal(ServerPlayer p, net.minecraft.world.phys.Vec3 gate) {
        followBranch = "portal";
        nav.leaderTrip(true, null, -1);
        move(p, goal(p, Goals.Source.PORTAL, gate, 0, false, true), false, null);
    }

    /** 按命令赶路去阵位 dest：行军步态与看路、首领行程、首领足迹（追猎不挂）、接力目的地（跟随首领时） */
    void travel(ServerPlayer p, net.minecraft.world.phys.Vec3 dest, boolean sprint, io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail trail) {
        if (beds.travelling()) {
            followBranch = "bed";
            marching = true;
            nav.leaderTrip(true, null, -1);
            nav.stuckDig(false);
            nav.trail(null);
            navTo(p, commandGoal(p, dest, false), false, null, null, false);
            return;
        }
        followBranch = "move";
        marching = true;
        nav.lookFreeAir = habits.profile().num("tier.base", 1) >= 3;
        nav.travelInput(command.leaderSpeed());
        nav.leaderTrip(order.exact(), anchor != null ? net.minecraft.core.BlockPos.containing(anchor.pos().x(), anchor.pos().y() + 0.01, anchor.pos().z())
                : master == null || !WorldScope.same(master, p) ? null : net.minecraft.core.BlockPos.containing(leaderAt(p, master).add(0, 0.01, 0)), command.climbK());
        // 首领足迹只在去首领身边时用（R2）；追猎时目的地是对猎物的估计位置，跟首领的足迹会被带偏、且挂了足迹的旧路走过一半才换
        //（AC-BRAIN-7 追猎净位移 12.6 → 3.1 格、偏角 13° → 40°，11-05）
        if (command.hunt() == null) nav.trail(trail);
        // 接力跟随（relay_follow.md §2b）：只换跟随首领时的目的地；开关关时不进
        net.minecraft.world.phys.Vec3 own = dest;
        if (io.github.noncontextual.playerecho.brain.control.nav.RelayTiers.ENABLED && command.hunt() == null && order.mode() == CommandLayer.Mode.FOLLOW)
            dest = RelayFollow.dest(this, p, anchorUuid(master), dest, now(p));
        // 去自己的跟随站格：命令层说不疾跑（就在跟前，疾跑停下会滑进邻格）就走过去
        if (standCell != null && !order.sprint()) sprint = false;
        move(p, dest.equals(own) ? commandGoal(p, dest, true) : goal(p, Goals.Source.RELAY, dest, 2, true, false), sprint, null);
    }

    /** 停顿状态（Idle 读 idle.on / idleLookOnly）：WANDER = 在阵位附近闲着，LOOK = 原地只环顾 */
    void followPause(io.github.noncontextual.playerecho.brain.skill.command.Pause pause, String why) {
        followBranch = why;
        switch (pause) {
            case WANDER -> idleGate = true;
            case LOOK -> idleGate = idleLookOnly = true;
            case NONE -> { }
        }
    }

    /** 游击后撤窗口：举盾面朝目标按 S 后撤（用物品时原版输入 ×0.2）；方向经 RetreatDir 避开身后的墙 / 悬崖 */
    private void retreatKeys(ServerPlayer p, LivingEntity target) {
        SoldierHands.holdWeapon(p, habits.profile());
        SoldierHands.raiseShield(p);
        BotInput.proposeFace(p, "soldier", aim(target));
        BotInput.proposeSteer(p, "soldier", retreatDir(p, p.position().subtract(seenPos(target)), retreatStep));
    }

    /**
     * 公用"往哪退"（first_principles_1104 D1）：远离向量 away 两侧 ±90° 里取能走 2 格、不落崖、不进危险格且最接近远离的方向（StepAtom → RetreatDir）；
     * 全堵改横移（沿本兵的横移方向）；原地卡住时 StepAtom 封掉当前方向换一个。step 每处用法一个（游击后撤 / 弩兵后撤）
     */
    private net.minecraft.world.phys.Vec3 retreatDir(ServerPlayer p, net.minecraft.world.phys.Vec3 away, io.github.noncontextual.playerecho.brain.control.StepAtom step) {
        var g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
        var d = step.away(g, vec(p.position()), away.x, away.z, now(p), strafeDir);
        return new net.minecraft.world.phys.Vec3(d.dx(), 0, d.dz());
    }

    // ---------------- 弩打法：烟花弩 ----------------

    /** 原版药箭的速度（弩 3.15 格 / tick），提前量按它算 */
    private static final double BOLT_SPEED = 3.15;

    /**
     * 射程内、看得见、在空中拿锤或在滑翔、身上没有缓降的敌方玩家（快照里已有的空中锤手表 threats，SnapshotBuilder.threatKind）；没有为 null。
     * 每兵每 tick 只看那张表（几个元素），不另扫实体
     */
    private LivingEntity slowFallTarget(ServerPlayer p) {
        if (shadow == null || shadow.snap == null) return null;
        LivingEntity best = null;
        double bestD = NullTuning.get().rangedShootWithin;
        for (var t : shadow.snap.threats) {
            if (!t.visible || t.onGround) continue;
            if (!(p.level().getEntity(t.id) instanceof LivingEntity e) || !e.isAlive()) continue;
            if (!vision.of(p, e) || io.github.noncontextual.playerecho.brain.perception.Visibility.slowFallParticles(e)) continue;
            double d = p.distanceTo(e);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    /**
     * 对空中锤手射缓降箭：弩装着缓降箭就带提前量对准他发。没上弦时缓降箭从背包装（原版扫描顺序，CrossbowAmmo）：副手先空出弹药
     *（Hands.clearOffhand，星烟花换回图腾 / 盾），缓降箭还不是第一支就开背包把它和第一支互换（射完不换回），都好了才选弩上弦。
     * 返回 null = 这一 tick 不归这里，照常的弩分支
     */
    private io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step slowFallShot(ServerPlayer p, int slot, ItemStack bow) {
        LivingEntity mace = slowFallTarget(p);
        boolean charged = CrossbowItem.isCharged(bow), loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        var plan = mace == null || charged ? null : SoldierHands.slowFallLoad(p, slot);
        var load = plan == null ? null : plan.load();
        // 5 tick 内副手不放弩的弹药（不在弩分支了就自然回到烟花）
        if (load != null && load != CrossbowAmmo.Load.NONE) Hands.clearOffhand(p, "soldier", ProjectileWeaponItem.ARROW_OR_FIREWORK, Band.MAIN, 5);
        if (mace == null || charged && !SoldierHands.boltIsSlowFall(bow) || load == CrossbowAmmo.Load.NONE) return null;
        SoldierHands.lowerShield(p);
        if (!loading && plan != null) SoldierHands.prepareSlowFall(p, plan, slot, shadow == null ? null : shadow.snap, habits.profile());
        // 等换好时不按选格：副手换物要用快捷栏（F25）
        boolean ready = charged || loading || load == CrossbowAmmo.Load.READY;
        if (ready) Hands.hold(p, "soldier", slot);
        net.minecraft.world.phys.Vec3 at = mace.getBoundingBox().getCenter();
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition().add(0, -Ballistics.ARROW_EYE_DROP, 0);
        double flight = eye.distanceTo(at) / BOLT_SPEED;
        net.minecraft.world.phys.Vec3 intercept = at.add(mace.getDeltaMovement().scale(flight));
        net.minecraft.world.phys.Vec3 launch = intercept.add(0, Ballistics.ARROW_GRAVITY * flight * Math.max(0, flight - 1) * .5, 0);
        BotInput.proposeFace(p, "soldier", launch.add(0, Ballistics.ARROW_EYE_DROP, 0));
        if (!charged) {
            if (!ready) return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
            if (p.isUsingItem()) {
                if (ItemCaps.crossbow(p.getUseItem()) && p.getTicksUsingItem() >= CrossbowItem.getChargeDuration(bow, p)) BotInput.proposeStopUse(p, "soldier");
            } else BotInput.proposeUse(p, "soldier");
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
        }
        net.minecraft.world.phys.Vec3 to = launch.subtract(eye).normalize();
        double angle = Math.atan2(mace.getBbWidth() * .5, eye.distanceTo(intercept));
        if (volley.ready() && p.getViewVector(1f).dot(to) > Math.cos(angle)
                && crossbowShield(p, mace, p.distanceTo(mace), true, true) == CrossbowPlan.Shield.CLEAR
                && volley.canFire(p, mace, bow, intercept, strafeDir)) {
            BotInput.proposeUse(p, "soldier");
            volley.fired();
            if (InputSession.debug) ModLog.LOG.info("[slowfall] {} shoots a slow-falling bolt at {}", p.getName().getString(), mace.getName().getString());
        }
        return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
    }

    /** 走接近点 / 看路赶路 = walk；站定（面朝、太近后撤、暂停射击时横移）对准齐射 = stand；打不了的那一 tick 顺手近战（裁决 5） */
    private io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step ranged(ServerPlayer p, LivingEntity target, double d,
                                                                           boolean wasEngaged, boolean maceStyle, FightMotion motion, Integer weapon) {
        int slot = SoldierHands.crossbowSlot(p);
        if (slot < 0 && ItemCaps.crossbow(p.getOffhandItem())) {
            Hands.swapOffhandToHand(p, "soldier", -1);
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
        }
        if (slot < 0) return melee(p, target, false, wasEngaged, false, false, maceStyle, null, motion, weapon);
        ItemStack bow = p.getInventory().getItem(slot);
        var slowFall = slowFallShot(p, slot, bow);
        if (slowFall != null) return slowFall;
        boolean see = vision.of(p, target);
        boolean charged = CrossbowItem.isCharged(bow);
        CrossbowPlan.Shield shield = crossbowShield(p, target, d, charged, see && d <= NullTuning.get().rangedShootWithin && volley.ready());
        boolean loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        CrossbowPlan plan = CrossbowPlan.choose(charged,
                loading, !p.getProjectile(bow).isEmpty(),
                canPrepareRockets(p), see, d, NullTuning.get().rangedShootWithin, volley.cooldown(), volley.holdTicks(), shield);
        int toFire = CrossbowPlan.ticksToFire(see, d, NullTuning.get().rangedShootWithin, volley.cooldown(), volley.holdTicks(), shield);
        // 拒射当帧就要横移。下一 tick 开头 volley.tick() 已经扣掉一格等待时间。
        if (plan == CrossbowPlan.SHOT) crossbow(p, target, shield == CrossbowPlan.Shield.CLEAR);
        boolean changingAngle = CrossbowPlan.changeAngle(charged, see, d, NullTuning.get().rangedShootWithin, volley.holdTicks(), shield);
        if (changingAngle) toFire = volley.holdTicks();
        if (plan == CrossbowPlan.MELEE && !changingAngle && !(charged && CrossbowStyle.keepPosition(shadow.snap, toFire))) {
            SoldierHands.releaseStray(p);
            var step = melee(p, target, false, wasEngaged, charged, false, maceStyle, null, motion, weapon);
            if (charged && step.walk()) loadedHop(p, p.getDeltaMovement(), false, toFire);
            return step;
        }
        SoldierHands.lowerShield(p);
        var approach = motion == null ? null : motion.approach;
        // 等副手弹药时让出选格，走位同装填，已在射位就不再起跑追人。
        if (plan != CrossbowPlan.AMMO) Hands.hold(p, "soldier", slot);
        boolean walking = !changingAngle && (!see || d > NullTuning.get().rangedApproachBeyond);
        if (walking) {
            // 赶路时看路
            chaseInput(p, target, motion);
            move(p, goal(p, Goals.Source.ATTACK, approach == null ? approachPoint(p, target) : approach, Range.MELEE_REACH, true, false), true, target);
            if (charged) loadedHop(p, p.getDeltaMovement(), false, toFire);
        } else {
            BotInput.proposeFace(p, "soldier", target.getBoundingBox().getCenter());
            net.minecraft.world.phys.Vec3 to = target.position().subtract(p.position());
            Snapshot.EnemyView observation = see ? seen(target) : null;
            net.minecraft.world.phys.Vec3 steer = null;
            boolean chargePressure = StyleDecl.CROSSBOW.tier(habits.profile()) >= 2 && loading && observation != null && observation.visible && d < 17
                    && pos(observation.estVel).dot(to) < -.08 * d;
            if (d < NullTuning.get().rangedBackOffWithin || chargePressure) {
                // 面朝目标按 S 后撤
                BotInput.proposeSteer(p, "soldier", steer = retreatDir(p, to.reverse(), rangedStep));
            } else if (changingAngle) {
                BotInput.proposeSteer(p, "soldier", steer = retreatDir(p, new net.minecraft.world.phys.Vec3(-to.z, 0, to.x).scale(volley.side()), rangedStep));
            }
            if (charged && steer != null) loadedHop(p, steer, true, toFire);
        }
        if (plan == CrossbowPlan.RELOAD) crossbow(p, target, false);
        return walking ? io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(null) : io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(null);
    }

    private void loadedHop(ServerPlayer p, net.minecraft.world.phys.Vec3 dir, boolean standOff, int toFire) {
        ItemStack main = p.getMainHandItem();
        if (hopChance <= 0 || !ItemCaps.crossbow(main) || !CrossbowItem.isCharged(main)) return;
        double chance = io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.weighed(hopChance,
                io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.late(io.github.noncontextual.playerecho.brain.control.route.Primitives.JUMP, toFire), hopLateOk);
        if (!io.github.noncontextual.playerecho.brain.skill.ranged.LoadedHop.hop(true, p.isUsingItem(), p.onGround(),
                p.isInWater() || p.isInLava(), chance, hopRng.nextDouble())) return;
        BotInput in = BotInput.of(p);
        if (in.jump || dir == null || Math.hypot(dir.x, dir.z) < 0.05 || in.forward == 0 && in.strafe == 0) return;
        in.proposeJump("xbowHop", dir.x, dir.z);
        if (in.jumpBy == null) in.jumpBy = "xbowHop";
    }

    /**
     * 对着举起的盾不射（0.9.3 F1 11-11 修订，同 BowShot 一条判断 ShieldFront.raisedAt、同一份 ShieldHold 逻辑）：没上弦时盾正对着举着，近处（≤ shieldDrawRange）
     * 或退避期里不开始上弦（AWAY），远处照常上弦；已上弦、本来这一 tick 能发时按 ShieldHold 拿住等盾放下（HOLD），拿满本发 shieldHold 还举着改近战
     * （AWAY，弩保持上弦，盾放下后再发）。弩恒档 3（StyleDecl.CROSSBOW），参数读 crossbowVolley.json 档 3（经 inherit 读 bowShot.json 档 3）
     */
    private CrossbowPlan.Shield crossbowShield(ServerPlayer p, LivingEntity target, double d, boolean charged, boolean window) {
        Snapshot.EnemyView e = seen(target);
        boolean raised = io.github.noncontextual.playerecho.brain.core.ShieldFront.raisedAt(e, vec(p.position()));
        var params = crossbowParams();
        if (!charged) {
            crossbowShield.reset();
            return crossbowShield.blocksStart(now(p), target.getId(), raised, d, params) ? CrossbowPlan.Shield.AWAY : CrossbowPlan.Shield.CLEAR;
        }
        if (!window) return CrossbowPlan.Shield.CLEAR;
        return switch (crossbowShield.ready(now(p), target.getId(), raised, params, rng)) {
            case FIRE -> CrossbowPlan.Shield.CLEAR;
            case HOLD -> CrossbowPlan.Shield.HOLD;
            case AWAY -> CrossbowPlan.Shield.AWAY;
        };
    }

    /** Offhand preparation must not compete with an observed life-saving totem demand. */
    private boolean canPrepareRockets(ServerPlayer p) {
        return !ItemCaps.combatFirework(p.getOffhandItem()) && SoldierHands.hasRockets(p) && !io.github.noncontextual.playerecho.brain.skill.reflex.TotemDemand.wants(
                p.getHealth() + p.getAbsorptionAmount(), st.maxHit, ItemCaps.totem(p.getOffhandItem()),
                ContentRegistry.get().skill("totemSwap").shared(), habits.profile());
    }

    /** Load only through real right-button use, in a quiet default idle window (walking allowed, any rank: owner Q6 / Q2). */
    private boolean preloadCrossbow(ServerPlayer p) {
        if (!usesCrossbow()) return false;
        int slot = SoldierHands.crossbowSlot(p);
        if (slot < 0 || !preloadWindow(p).open()) return false;
        ItemStack bow = p.getInventory().getItem(slot);
        if (CrossbowItem.isCharged(bow)) return false;
        SoldierHands.lowerShield(p);
        boolean loading = p.isUsingItem() && ItemCaps.crossbow(p.getUseItem());
        if (!loading && canPrepareRockets(p)) return true;
        if (!loading && p.getProjectile(bow).isEmpty()) return false;
        Hands.hold(p, "soldier", slot);
        crossbow(p, null, false);
        return true;
    }

    private boolean usesCrossbow() {
        var h = habits.profile();
        return StyleDecl.CROSSBOW.tier(h) > 0 && StyleDecl.CROSSBOW.preference(h) > 0;
    }

    private ProfParams crossbowParams() {
        var definition = ContentRegistry.get().skill("crossbowVolley");
        return io.github.noncontextual.playerecho.brain.skill.TierLerp.of(i -> definition.tier(Integer.toString(i)),
                habits.profile(), "crossbowVolley", 3, 3);
    }

    private io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep.Preload preloadWindow(ServerPlayer p) {
        return new io.github.noncontextual.playerecho.brain.skill.reflex.PostureKeep.Preload(order == null || order.mode() != CommandLayer.Mode.FOLLOW,
                command.starting() || command.cantReturn() || command.wantsLift(), now(p) - lastEnemyContact < 100,
                !p.onGround() || p.isInWater() || p.isInLava() || p.isOnFire() || p.isFallFlying() || p.onClimbable() || p.isPassenger(),
                p.getHealth() < p.getMaxHealth() || p.getFoodData().getFoodLevel() < 20, p.hurtTime > 0 || st.freshHit, shadow.snap.idle.enemyNear,
                p.isUsingItem() && !ItemCaps.crossbow(p.getUseItem()) && !ItemCaps.shield(p.getUseItem()), EquipmentEscrow.held(p), io.github.noncontextual.playerecho.input.InventoryInput.inventoryBusy(p),
                postureHands());
    }

    /**
     * 原版弩：没装填就按住右键，拉满（快速装填 III 10 tick）松手装填，弹药取副手的烟花；
     * 装好后准星对着目标、节奏到了（VOLLEY_COOLDOWN）就右键发射，多重射击一发三支、耗一支。
     */
    private void crossbow(ServerPlayer p, LivingEntity target, boolean shoot) {
        ItemStack bow = p.getMainHandItem();
        if (!ItemCaps.crossbow(bow)) return;
        if (p.isUsingItem()) {
            if (ItemCaps.crossbow(p.getUseItem()) && p.getTicksUsingItem() >= CrossbowItem.getChargeDuration(bow, p)) BotInput.proposeStopUse(p, "soldier");
        } else if (!CrossbowItem.isCharged(bow)) {
            if (!p.getProjectile(bow).isEmpty()) BotInput.proposeUse(p, "soldier");
        } else if (shoot && volley.ready() && aimed(p, target)) {
            if (!volley.canFire(p, target, bow, target.getBoundingBox().getCenter(), strafeDir)) return;
            BotInput.proposeUse(p, "soldier");
            volley.fired();
        }
    }

    /** 当前朝向落在本兵可接受的开火窗口内。 */
    private boolean aimed(ServerPlayer p, LivingEntity target) {
        net.minecraft.world.phys.Vec3 to = target.getBoundingBox().getCenter().subtract(p.getEyePosition()).normalize();
        var params = crossbowParams();
        return params != null && p.getViewVector(1f).dot(to) > params.need("aimDot", () -> CrossbowAim.DEFAULT);
    }

    private static final class CrossbowAim {
        static final double DEFAULT = JsonReq.num(JsonReq.resource("/fakesoldiers/skills/crossbowVolley.json"), "tiers.3.aimDot");
    }

    // ---------------- 剑盾近战（触及外的部分） ----------------

    /**
     * 近战族的阶段（返回值写进 Snapshot.fight）：游击后撤窗口（只游击打法，按键由打法交）→ 看不见去找 → 栖龙站位 → 接近；在触及内且看得见 = 交战，
     * 出手 / 侧移 / 举盾 / 瞄准归零件。隔着墙够得着也打不到（准星被方块挡住）：先绕过去 / 挖进去，不对着墙挥空。
     */
    private io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step melee(ServerPlayer p, LivingEntity target, boolean skirmish,
                                                                             boolean wasEngaged, boolean keepLoadedBow, boolean ordinary, boolean maceStyle) {
        return melee(p, target, skirmish, wasEngaged, keepLoadedBow, ordinary, maceStyle, null, null, null);
    }

    private io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step melee(ServerPlayer p, LivingEntity target, boolean skirmish,
                                                                             boolean wasEngaged, boolean keepLoadedBow, boolean ordinary, boolean maceStyle, Boolean ray,
                                                                             FightMotion motion, Integer weapon) {
        long factsTime = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        float cd = p.getAttackStrengthScale(0.5f);
        double d = motion == null ? p.distanceTo(target) : motion.distance;
        io.github.noncontextual.playerecho.brain.core.Prof.lap("fight:bodyFacts", factsTime);
        if (keepLoadedBow && ItemCaps.crossbow(p.getMainHandItem())) Hands.hold(p, "soldier", p.getInventory().getSelectedSlot());
        // 游击后撤窗口（命令层只在游击阵型开窗口）：按键由游击打法这一 tick 交（retreatStep）
        if (skirmish && command.retreating()) return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.RETREAT);
        if (!targetSeen()) {
            if (!maceStyle && !keepLoadedBow && !planDigging) SoldierHands.holdWeapon(p, habits.profile(), weapon); // W3 R3 L5 A
            if (cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
            return seek(p, target) ? io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.SEEK) : io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.SEEK);
        }
        io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step front = dragonFront(p, target, cd, maceStyle);
        if (front != null) return front;
        long chaseTime = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        chaseInput(p, target, motion);
        boolean reach = BotInput.inReachSeen(p, target, Range.MELEE_REACH) && ((ray != null ? ray : io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, target))
                || shadow.snap != null && shadow.snap.bodyExposed(target.getId()));
        io.github.noncontextual.playerecho.brain.core.Prof.lap("fight:chaseAndReach", chaseTime);
        if (!maceStyle && keepLoadedBow && reach) SoldierHands.holdWeapon(p, habits.profile(), weapon);
        nav.suppressCrit(false);
        // 只在接近段（上一 tick 还没在触及内交战）判留暴击：交战中自己跳劈的下落不算追击的最后一跳
        if (!wasEngaged) nav.critTick(p);
        if (!reach) {
            if (!maceStyle && !keepLoadedBow && !planDigging) SoldierHands.holdWeapon(p, habits.profile(), weapon); // W3 R3 L5 A
            if (cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
            if (ordinary && !maceStyle && !standing() && shadow.snap.target() != null
                    && shadow.snap.target().id == target.getId()
                    && shadow.footwork.waitForOpening(shadow.snap, habits.profile(),
                        shadow.engage.current() != null && !(shadow.engage.current().skill == shadow.sprint && shadow.footwork.knock(shadow.snap.tick))
                            && !io.github.noncontextual.playerecho.brain.skill.melee.PlainHit.holdingOnly(shadow.engage.current(), shadow.snap)
                        || shadow.sprint.pendingFootwork() || shadow.mobilityCommitted()
                        || nav.bridging((int)shadow.snap.tick) || nav.climbing((int)shadow.snap.tick))) {
                BotInput.proposeFace(p, "soldier", aim(target));
                return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
            }
            net.minecraft.world.phys.Vec3 dest = motion != null ? motion.meleePoint()
                    : d > 4 ? approachPoint(p, target) : seenPos(target);
            move(p, goal(p, Goals.Source.ATTACK, dest, Range.MELEE_REACH, true, false), !p.isUsingItem(), target);
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
        }
        return new io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.ENGAGE, false, false);
    }

    /**
     * 栖息的龙打头（end_campaign §2.7）：站在龙身体正前方的扇区、不进两侧翅膀的推飞区（外扩 1 格，DragonFront.launchZone）、够得着就照常交战（瞄准点快照里优先头 / 脖子）；
     * 在翅膀范围里或扇区外、或这里够不着时，先走到 DragonStance.spot 再打，到了还够不着就看着它等（故意站着）。不适用返回 null
     */
    private io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step dragonFront(ServerPlayer p, LivingEntity target, float cd, boolean maceStyle) {
        if (!(target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon d) || !io.github.noncontextual.playerecho.brain.mech.BowlProbe.perched(d)) return null;
        boolean bad = DragonStance.bad(p, d), reach = BotInput.inReachSeen(p, target, Range.MELEE_REACH) && io.github.noncontextual.playerecho.brain.perception.LosCache.clearRay(p, target);
        if (!bad && reach) return null;
        net.minecraft.world.phys.Vec3 spot = DragonStance.spot(p, d, Range.MELEE_REACH);
        if (spot == null) return null;
        if (!maceStyle) SoldierHands.holdWeapon(p, habits.profile());
        if (cd >= NullTuning.get().cooldownTarget) SoldierHands.lowerShield(p);
        if (!bad && Math.hypot(spot.x - p.getX(), spot.z - p.getZ()) < 0.6) {
            BotInput.proposeFace(p, "soldier", aim(target));
            return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.stand(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
        }
        // 不过门边站位的收半径（EndRing.stance）：头前的站位常在离中心 7–8 格，收到 6.5 会落回推飞区里（11-01 种子 1：近战整局只打中 16 次）
        navTo(p, goal(p, Goals.Source.ATTACK, spot, 0.6, false, false), false, target, seenPos(target), false);
        return io.github.noncontextual.playerecho.brain.skill.style.FightPort.Step.walk(io.github.noncontextual.playerecho.brain.core.Snapshot.FightView.Phase.APPROACH);
    }

    /** 目标看到的速度在"我 → 它"方向上的分量（格 / tick，正 = 离我而去） */
    private double receding(ServerPlayer p, LivingEntity t) {
        Snapshot.EnemyView e = seen(t);
        if (e == null) return 0;
        net.minecraft.world.phys.Vec3 at = seenPos(t);
        double dx = at.x - p.getX(), dz = at.z - p.getZ(), h = Math.hypot(dx, dz);
        Vec3 v = e.lead();
        return h < 1e-6 ? 0 : (v.x() * dx + v.z() * dz) / h;
    }

    /**
     * 步态的追打信息（docs/NAVIGATION.md §5.1）：按看到的位置（B1a 延迟视图）算目标离我而去的速度与水平距离，
     * Navigator 据此判追击（目标在拉开）并在追击的最后一跳留暴击
     */
    record FightMotion(net.minecraft.world.phys.Vec3 self, net.minecraft.world.phys.Vec3 actual,
                       net.minecraft.world.phys.Vec3 seen, net.minecraft.world.phys.Vec3 velocity,
                       io.github.noncontextual.playerecho.brain.core.FormationKind formation, int slot, double distance, double radial, double horizontal,
                       net.minecraft.world.phys.Vec3 approach) {
        net.minecraft.world.phys.Vec3 meleePoint() { return distance > 4 ? approach : seen; }
    }

    java.util.function.Supplier<FightMotion> prepareFightMotion(ServerPlayer p, LivingEntity target, Snapshot s) {
        if (target == null) return () -> null;
        var self = p.position();
        var actual = target.position();
        var velocity = lead;
        var formation = directory.formation().kind;
        int slot = command.slot(), id = target.getId();
        return () -> {
            Snapshot.EnemyView view = s.target();
            boolean matched = view != null && view.id == id;
            return fightMotion(self, actual, matched ? pos(view.pos) : actual, matched ? pos(view.lead()) : velocity, formation, slot);
        };
    }

    boolean validFightMotion(ServerPlayer p, LivingEntity target, FightMotion motion) {
        var view = seen(target);
        return motion != null && p.position().equals(motion.self) && target.position().equals(motion.actual)
                && seenPos(target).equals(motion.seen) && (view == null ? lead : pos(view.lead())).equals(motion.velocity)
                && directory.formation().kind == motion.formation && command.slot() == motion.slot;
    }

    private static FightMotion fightMotion(net.minecraft.world.phys.Vec3 self, net.minecraft.world.phys.Vec3 actual,
                                           net.minecraft.world.phys.Vec3 seen, net.minecraft.world.phys.Vec3 velocity,
                                           io.github.noncontextual.playerecho.brain.core.FormationKind formation, int slot) {
        double dx = seen.x - self.x, dz = seen.z - self.z, h = Math.hypot(dx, dz);
        float ax = (float) (self.x - actual.x), ay = (float) (self.y - actual.y), az = (float) (self.z - actual.z);
        float distance = net.minecraft.util.Mth.sqrt(ax * ax + ay * ay + az * az);
        var approach = pos(CommandLayer.approachPoint(formation, vec(self), vec(seen), slot));
        return new FightMotion(self, actual, seen, velocity, formation, slot, distance,
                h < 1e-6 ? 0 : (velocity.x * dx + velocity.z * dz) / h, h, approach);
    }

    private void chaseInput(ServerPlayer p, LivingEntity t, FightMotion motion) {
        if (motion != null) {
            nav.chaseInput(motion.radial, motion.horizontal);
            return;
        }
        chaseInput(p, t);
    }

    private void chaseInput(ServerPlayer p, LivingEntity t) {
        Snapshot.EnemyView e = seen(t);
        net.minecraft.world.phys.Vec3 at = seenPos(t);
        double dx = at.x - p.getX(), dz = at.z - p.getZ(), h = Math.hypot(dx, dz);
        net.minecraft.world.phys.Vec3 v = e != null ? pos(e.lead()) : lead;
        nav.chaseInput(h < 1e-6 ? 0 : (v.x * dx + v.z * dz) / h, h);
    }

    /**
     * 空闲的感知（快照 idle，docs/SKILLS.md §4.7 Idle）：快捷栏哪些格有东西；这一 tick 谁空手捶了我；附近有没有敌人；
     * 没有目标时再看 8 格内看得见的自己人（含首领），最近的 4 个，各自看起来闲不闲（几乎没动、没挥手、没用物品、没挨打）、在不在我的触及内、准星在不在他身上
     */
    void idleView(ServerPlayer p, Snapshot.IdleView v, int now, boolean inventoryPrepared) {
        IdleFacts.idleViewFor(p, v, target != null, target != null || now - lastEnemyContact < 100, master, directory.leader(this), idleScan, inventoryPrepared);
        long it = io.github.noncontextual.playerecho.brain.core.Prof.t0();
        v.greetingSafe = !nav.editing(now, 8) && !nav.bridging(now) && !nav.climbing(now) && !BotInput.of(p).mining.breaking();
        // LOD 降频时每 4 tick 才建一次快照：事件留 8 tick（Idle 的连续空闲间隔），过期作废（审计 #11）
        if (pokedBy >= 0 && now - pokedAt <= 8) {
            v.hitBy = pokedBy;
            v.hitByLeader = pokedByLeader;
            pokedBy = -1;
        }
        io.github.noncontextual.playerecho.brain.core.Prof.lap("idle:greetSafe", it);
    }

    /** 本兵这一 tick 的待机扫描（IdleScan，S2 / S3）：host.mateNear 照它重放 */
    private final IdleScan idleScan = new IdleScan();

    /** 快照事实 host.mateNear：8 格内有看得见、活着的自己人（判据同 idleViewFor 收 mates，有目标时也算） */
    boolean mateNear(ServerPlayer p) {
        // S3：同一快照里待机扫描已经按同一判据收过近处自己人并问过一部分视线，照索引次序重放（没问过的照旧问 LosCache）
        if (IdleScan.MATE_NEAR && idleScan.valid(p, p.level().getServer().getTickCount())) {
            if (io.github.noncontextual.playerecho.brain.core.Prof.profile) io.github.noncontextual.playerecho.brain.core.Prof.count("s3:replay", 1);
            boolean any = idleScan.mateNear(p, IdleFacts.IDLE_MATE_LOS_TTL);
            if (InvPrint.VERIFY) InvPrint.check("mateNear", any == mateNearScan(p), p.getName().getString());
            return any;
        }
        return mateNearScan(p);
    }

    java.util.function.Supplier<List<Player>> prepareMateCandidates(ServerPlayer p) {
        if (!Lean.BRAIN || standing() || target == null) return null;
        var possible = relations.possibleFriends(p, this, master, owner);
        if (possible == null) return null;
        var query = PlayerIndex.snapshotMates(p.level(), p.getX(), p.getY(), p.getZ());
        return () -> {
            var candidates = new ArrayList<Player>();
            query.collect(e -> {
                if (e instanceof Player ally && ally != p && p.distanceTo(ally) <= 8 && possible.test(ally)) candidates.add(ally);
            });
            return candidates;
        };
    }

    boolean mateNear(ServerPlayer p, List<Player> candidates) {
        if (candidates == null) return mateNear(p);
        for (Player e : candidates) {
            if (IdleFacts.mate(p, e, master, owner) && p.distanceTo(e) <= 8
                    && io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(p, e, IdleFacts.IDLE_MATE_LOS_TTL, false)) return true;
        }
        return false;
    }

    /** 改前的 mateNear（S3 关时、或这一 tick 没做待机扫描时） */
    private boolean mateNearScan(ServerPlayer p) {
        boolean[] any = {false};
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.query(p.level(), p.getX(), p.getY(), p.getZ(), 8.5, le -> {
            if (!any[0] && le instanceof Player e && IdleFacts.mate(p, e, master, owner) && p.distanceTo(e) <= 8
                    && io.github.noncontextual.playerecho.brain.perception.LosCache.canSee(p, e, IdleFacts.IDLE_MATE_LOS_TTL, false)) any[0] = true;
        });
        return any[0];
    }

    /** 快照门 host.chaseCrit：追击时松了疾跑、在空中等着暴击 */
    boolean chaseCritGate(ServerPlayer p) {
        return nav.critSetup(p);
    }

    Vec3 orient(Snapshot s) {
        int now = (int) s.tick;
        if (planDigging || nav.climbing(now) || nav.bridging(now)) return null;
        Vec3 at = memory.orientation(s, noticeFov, noticeFovV);
        if (at != null && !memory.orienting(now)) {
            int until = now + (int) Math.round(orientTicks.sample(memoryRng));
            memory.holdOrientation(at, until, until + (int) Math.round(lookHold.sample(memoryRng)));
        }
        return at;
    }

    private void cue(LivingEntity e, int now) {
        var at = HitCue.unseenCue(lastPlayer, e, freshAttacker == e ? hitFrom.get(e.getId()).at() : null, now);
        if (at != null && (freshAttacker == e || !memory.recent(now) || at.sub(memory.belief(now)).length() > 1.5)) { if (freshAttacker == e) memory.heardHit(now, at); else memory.heard(now, at); searchYaw = Double.NaN; }
    }

    /** 4c 目标看不见（SKILLS §3.8.4）：定向 → 走向估计位置 → 到了围着估计方向四处看；true = 这一 tick 在走 */
    private boolean seek(ServerPlayer p, LivingEntity t) {
        int now = now(p);
        net.minecraft.world.phys.Vec3 at = seenPos(t);
        if (memory.orienting(now) && !memory.arrived() && !nav.climbing(now)) return false;
        if (!memory.arrived() || nav.climbing(now)) { // 垫脚起跳时短暂够高，不能转头搜索打断脚下放块
            searchYaw = Double.NaN;
            // 边走边看一眼：它（名牌或估计位置）离开屏幕超过 GLANCE_AFTER tick 就停下转头看，看到它回到屏幕上（最多 GLANCE_TICKS）再走
            // （走路时视线朝路，名牌会出屏幕；真人会回头确认，名牌回到屏幕上就又知道它在哪了）
            net.minecraft.world.phys.Vec3 look = at.add(0, p.getEyeHeight(), 0);
            boolean onScreen = Notice.onScreen(vec(p.getEyePosition()), p.getYRot(), p.getXRot(), vec(look), noticeFov, noticeFovV);
            // 只对刚才还靠名牌跟着的目标回头看（潜行 / 隐身的看不到名牌，回头也没用，照旧去估计位置找）；看到它回到屏幕上为止，最多 GLANCE_TICKS
            boolean viaLabel = now - labelAt <= LABEL_RECENT;
            if (now < glanceUntil && !onScreen && viaLabel && !planDigging) { // W3 R3 L5 A
                BotInput.proposeFace(p, "soldier", look);
                return false;
            }
            glanceUntil = Integer.MIN_VALUE;
            if (onScreen) offScreenSince = now;
            else if (viaLabel && now - offScreenSince >= GLANCE_AFTER) {
                glanceUntil = now + GLANCE_TICKS;
                offScreenSince = now;
            }
            move(p, goal(p, Goals.Source.ATTACK, at, Range.MELEE_REACH, true, false), !p.isUsingItem(), t);
            return true;
        }
        if (Navigator.trace.enabled() && Double.isNaN(searchYaw)) Navigator.trace.event(p, now, String.format(java.util.Locale.ROOT, "V arrived tid=%d at=%.1f,%.1f,%.1f real=%.1f",
                t.getId(), at.x, at.y, at.z, t.position().distanceTo(p.position())));
        // F19 / F32
        searchYaw = Math.hypot(at.x - p.getX(), at.z - p.getZ()) > 0.1 ? io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(at.x - p.getX(), at.z - p.getZ()) : Double.isNaN(searchYaw) ? p.getYRot() : searchYaw; // BEHIND1214
        double yaw = memory.lookDue(now)
                ? memory.lookYaw(now, searchYaw, (int) Math.round(lookHold.sample(memoryRng)), lookSwing.sample(memoryRng))
                : memory.lookYaw(now, searchYaw, 1, 0);
        BotInput.proposeLook(p, "soldier", (float) yaw, memory.searchPitch(at.y > p.getY() || memory.remembersMace(now), noticeFovV));
        return false;
    }

    /** 找看不见的目标时回头看一眼：离开屏幕多久后看、看几 tick（推理） */
    static final int GLANCE_AFTER = 15, GLANCE_TICKS = 8, LABEL_RECENT = 60;
    private int offScreenSince, glanceUntil = Integer.MIN_VALUE, labelAt = Integer.MIN_VALUE / 2;

    private static int now(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }

    /** W3 R3 L5 A：上一次走路线时那一步在挖 */
    private boolean planDigging;

    /** 记下目标每 tick 的位移；换目标或跳变（传送）就清零 */
    private void track(LivingEntity target) {
        if (target == null) {
            leadId = null;
            return;
        }
        net.minecraft.world.phys.Vec3 pos = target.position();
        lead = target.getUUID().equals(leadId) && leadFrom != null ? pos.subtract(leadFrom) : net.minecraft.world.phys.Vec3.ZERO;
        if (lead.lengthSqr() > 1.0) lead = net.minecraft.world.phys.Vec3.ZERO;
        leadId = target.getUUID();
        leadFrom = pos;
    }

    /**
     * 瞄准点：这次转头下一 tick 生效，用它出手最早再下一 tick；那时对手已走了 1–2 tick（看它在自己之前还是之后 tick），
     * 所以按位移外推 1.5 tick。
     */
    private net.minecraft.world.phys.Vec3 aim(LivingEntity target) {
        Snapshot.EnemyView e = seen(target);
        if (e != null) return new net.minecraft.world.phys.Vec3(e.eye.x(), e.eye.y(), e.eye.z()).add(pos(e.lead()).scale(e.viewDelay + NullTuning.get().aimLeadTicks));
        if (target == this.target && !targetSeen()) return seenPos(target).add(0, Ballistics.EYE, 0);
        return target.getEyePosition().add(lead.scale(NullTuning.get().aimLeadTicks));
    }

    /** 本 tick 快照里的这名目标（B1a 延迟视图）；不是快照目标时为 null（将军远程段按作者裁定不改） */
    private Snapshot.EnemyView seen(LivingEntity t) {
        Snapshot.EnemyView e = shadow == null || shadow.snap == null ? null : shadow.snap.target();
        return e != null && t != null && e.id == t.getId() ? e : null;
    }

    /** 看到的目标位置（延迟视图）；失视时只用记忆。 */
    private net.minecraft.world.phys.Vec3 seenPos(LivingEntity t) {
        Snapshot.EnemyView e = seen(t);
        if (e != null) return pos(e.pos);
        if (t == target && !targetSeen()) {
            Vec3 known = unseenBelief();
            return known == null ? lastPlayer.position() : pos(known);
        }
        return t.position();
    }

    private double seenDist() {
        Snapshot.EnemyView e = seen(target);
        return e == null ? dist : e.dist;
    }

    /** 走向 dest（Navigator：直线 → A* → 原地等）；追打 target 时第一阶段找不到路才挖 / 搭（受「改地形」开关控制；锤兵改不改由 M0 选没选飞定，W5-MACE-1） */
    private void move(ServerPlayer p, Goals.Goal g, boolean sprint, LivingEntity target) {
        if (target != null && combatDefendOnly()) return;
        net.minecraft.world.phys.Vec3 dest = pos(g.at());
        // 门边（end_campaign §2.6 第 2 条）：跟随站位与追龙收进站立面内侧；已在站立面上的不为走位改地形（不再各搭各的窄桥）
        EndRing.Stance s = EndRing.stance(p, dest, target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon, this);
        if (s != null) {
            nav.retarget(s.inside());
            navTo(p, new Goals.Goal(Goals.Source.END_STANCE, g.world(), vec(s.dest()), g.radius(), g.yaw(), false, g.exact()), sprint && !s.inside(), target,
                    target == null ? null : seenPos(target), !EquipmentEscrow.held(p) && !s.inside() && command.groundEdits());
            return;
        }
        // 卡住兜底（D，作者 11-08）：锤兵交战中也朝目标挖出来，门边站位、装备托管中、坚守原地在站点上不做
        nav.stuckDig(!EquipmentEscrow.held(p) && !BotInput.of(p).standLock);
        navTo(p, g, sprint, target, target == null ? null : seenPos(target), !EquipmentEscrow.held(p) && command.groundEdits());
    }

    /**
     * M8 单一出口（route/Goals）：先把终点登记到目标板，寻路器的终点只从 Goals.goalOf 读。各终点的计算本轮还留在原处（Goals 类注释列了生产者）
     */
    void navTo(ServerPlayer p, Goals.Goal g, boolean sprint, LivingEntity target, net.minecraft.world.phys.Vec3 targetSeen, boolean edits) {
        goals.set(g, now(p));
        Goals.Goal use = Goals.goalOf(this);
        boolean via = use.source() == Goals.Source.TAKEOFF && nav.exactTrip(); // replay_fix_1121 A4
        nav.moveTo(p, st, new net.minecraft.world.phys.Vec3(use.at().x(), use.at().y(), use.at().z()), sprint, via ? null : target, via ? null : targetSeen, edits);
        planDigging = nav.mining(now(p), 0);
    }

    static Goals.Goal goal(ServerPlayer p, Goals.Source s, net.minecraft.world.phys.Vec3 at, double radius, boolean replaceable, boolean exact) {
        return new Goals.Goal(s, WorldScope.id(p), vec(at), radius, Float.NaN, replaceable, exact);
    }

    /**
     * 命令层这一 tick 的终点（order.dest，经 CommandSkill.walk → NavService.travel 来）是哪一种：判断次序同命令层的锚点来源
     *（首领睡觉 &gt; 成对出门迈出点 &gt; 跟随站格 &gt; 仪式站位 &gt; 追猎 &gt; 牵引区回区心 &gt; 固定锚点（巡逻 / 守格 / 驻扎）&gt; 归队 / 跟随）
     */
    private Goals.Goal commandGoal(ServerPlayer p, net.minecraft.world.phys.Vec3 dest, boolean marching) {
        Goals.Source s;
        double r = goalArrive;
        float yaw = Float.NaN;
        boolean replaceable = true;
        if (!marching) s = Goals.Source.BED;
        else if (gateStep != null) {
            s = Goals.Source.GATE_STEP;
            r = UnitOrders.GateStep.ARRIVE;
            yaw = gateStep.at().yaw();
            replaceable = false;
        } else if (standCell != null) {
            s = Goals.Source.STAND_CELL;
            replaceable = false;
        } else if (goalCeremony) {
            s = Goals.Source.CEREMONY;
            yaw = goalYaw;
            replaceable = false;
        } else if (command.hunt() != null) s = Goals.Source.HUNT;
        else if (goalLeash) s = Goals.Source.LEASH_RETURN;
        else if (anchor != null) s = view.anchor() == OrderView.Anchor.ROUTE ? Goals.Source.PATROL : holdCell ? Goals.Source.HOLD_CELL : Goals.Source.STATION;
        else s = order.mode() == CommandLayer.Mode.REGROUP ? Goals.Source.REGROUP : Goals.Source.FOLLOW;
        boolean exact = order != null && order.exact();
        return new Goals.Goal(s, WorldScope.id(p), vec(dest), exact ? 0 : r, yaw, replaceable && !exact, exact);
    }

    // ---------------- 命令层（§6.7） ----------------

    /** 接敌时先走向的点（命令层的阵型几何）：各阵型从不同方向靠近，离目标近了再直扑 */
    private net.minecraft.world.phys.Vec3 approachPoint(ServerPlayer p, LivingEntity target) {
        return pos(command.approachPoint(directory.formation().kind, vec(p.position()), vec(seenPos(target))));
    }

    /** 首领在线且与自己同维度时的位置与朝向，否则 null；不会飞的兵只认首领最后站稳的高度（LeaderFooting） */
    private static CommandLayer.Leader leaderView(ServerPlayer p, Player master) {
        if (master == null || !WorldScope.same(master, p)) return null;
        return new CommandLayer.Leader(master.getUUID(), WorldScope.id(p), vec(leaderAt(p, master)), master.getYRot());
    }

    /**
     * 跟随路上竖直判断用的首领位置（唯一来源，TODO 4zbg）：x / z 照实时，y 按 LeaderFooting 站稳高度。只有此刻在飞的兵（滑翔中、FollowLift 在起飞 / 飞行）照实时 y；
     * 带滑翔物但没在飞的兵按走路的兵算（11-12 协调者按实测改判：柱顶 / 悬空场景里它们并不起飞、照样垫柱，原「带滑翔物照实时 y」的 AI 助手代定作废，
     * docs/design/nav_backoff.md §10）
     */
    private static net.minecraft.world.phys.Vec3 leaderAt(ServerPlayer p, Player master) {
        net.minecraft.world.phys.Vec3 at = master.position();
        boolean flying = SoldierNavHost.inFlight(p);
        if (flying) return at;
        long now = p.level().getServer().getTickCount();
        double fy = LeaderFooting.footY(master, now);
        boolean settled = !FOLLOW_SETTLED || LeaderFooting.settled(master, now);
        double gy = settled ? Double.NaN : p.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(at.x), Mth.floor(at.z));
        return new net.minecraft.world.phys.Vec3(at.x, LeaderFooting.followY(flying, at.y, fy, settled, gy, p.getY()), at.z);
    }

    /** 对照（A/B）：-Dplayerecho.followSettled=false 关掉 N6（首领没站稳时照旧按最后站稳的高度跟） */
    public static boolean FOLLOW_SETTLED = !"false".equals(SwitchRegistry.property("playerecho.followSettled"));

    /** 只自卫（跟随视距圈或牵引区，v3_contracts §7）：当前目标是只自卫放行的，或没有目标时处在只自卫 */
    public boolean combatDefendOnly() { return targets.defendOnly(target == null ? null : target.getUUID()); }

    /** v3 契约 C0 过渡适配器（v3_contracts §1.1 / §1.3）：把现行选目标与命令结果写成契约类型，行为零变化；M2 / M4 各自替换 */
    record ContractFacts(io.github.noncontextual.playerecho.brain.core.TargetFacts target,
                         io.github.noncontextual.playerecho.brain.core.CommandParams command, HabitView habit,
                         boolean leaderElsewhere, boolean outOfScope, int hitAgo, Vec3 leashCentre, double idleRadius) {}

    ContractFacts prepareContractFacts(Snapshot s) {
        var target = targets.facts();
        ServerPlayer p = lastPlayer;
        boolean leaderElsewhere = p != null && master != null && view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.LEADER
                && !WorldScope.same(master, p) && !followCombat.released(); // BF1128 #3
        var t = s.target();
        int hitAgo = p == null || t == null ? Integer.MAX_VALUE : io.github.noncontextual.playerecho.brain.core.SituationTags.hitAgo(struckBy, t.id, now(p));
        Vec3 leashCentre = targets.leash.active() ? targets.leash.centre() : null;
        double radius = idleRadius();
        // M4：命令的一半由命令层给（CommandLayer.params，v3_contracts §1.3）；听令停顿只在不是只自卫时（同旧 follow 的听令分支）
        var params = command.params(order, view.anchor(), view.station(), command.hunt() != null || huntUnknown != null && !Double.isNaN(huntDir),
                answer.call() != null && !combatDefendOnly(), directory.formation().kind, holdingCell() ? radius : commandParams().followRadius());
        return new ContractFacts(target, params, habits.profile(), leaderElsewhere, targets.outOfScope(), hitAgo, leashCentre, radius);
    }

    void finishContractFacts(Snapshot s, Integer preparedWalls, ContractFacts facts) {
        s.ret = returns;
        s.targetFacts = facts.target;
        if (observer.scanEnabled()) observer.threatSet(id, s);
        s.situationState.bind(facts.habit);
        ServerPlayer p = lastPlayer;
        s.leaderElsewhere = facts.leaderElsewhere;
        s.walledSides = preparedWalls != null ? preparedWalls : p == null ? 0 : walledSides(p);
        s.outOfScope = facts.outOfScope;
        s.targetHitAgo = facts.hitAgo;
        s.leashCentre = facts.leashCentre;
        s.command = facts.command;
        if (p != null) followCombat.arrived(vec(p.position()), s.command.anchor(), p.onGround());
    }

    /** 身体四周（东南西北）脚那格与头那格都有碰撞箱的方向数：情境 trapped（被围） */
    static int walledSides(ServerPlayer p) {
        var w = p.level();
        return walledSides(p.blockPosition(), pos -> w.getBlockState(pos).getCollisionShape(w, pos).isEmpty());
    }

    static int walledSides(net.minecraft.core.BlockPos feet, java.util.function.Predicate<net.minecraft.core.BlockPos> empty) {
        int n = 0;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            net.minecraft.core.BlockPos f = feet.relative(d), h = f.above();
            if (!empty.test(f) && !empty.test(h)) n++;
        }
        return n;
    }

    /** 目标层读：本 tick 新挨的那一下的攻击者；选中当前目标的来源；攻击指令的目标还没亲眼看见时的实体编号（没有为 -1） */
    public LivingEntity freshAttacker() {
        return freshAttacker;
    }

    io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy.Source targetHow() {
        return targeting.simple.source();
    }

    int unseenAttackEntity() {
        return atkId >= 0 && !atkSeen ? atkEntity : -1;
    }

    public double scopeRadius(int viewChunks) {
        return io.github.noncontextual.playerecho.brain.core.FollowCombatScope.radius(viewChunks);
    }

    /** 跟随视距圈的输入（目标层每 tick 在选目标前调） */
    void updateFollowCombat(ServerPlayer p, Player master) {
        UnitOrders.Order heard = orderHeard == null ? null : orderHeard.order();
        UUID lead = master != null ? master.getUUID() : directory.leader(this);
        boolean live = master instanceof ServerPlayer && WorldScope.same(master, p)
                && p.level().getServer().getPlayerList().getPlayer(master.getUUID()) == master;
        double radius = live ? scopeRadius(io.github.noncontextual.playerecho.brain.perception.Visibility.viewChunks((ServerPlayer) master, p.level())) : 0;
        followCombat.update(heard, lead, WorldScope.id(p), heard != null && "follow".equals(heard.type()), vec(p.position()),
                live ? vec(master.position()) : null, radius, scopeExempt(p), commandParams().followRadius(), now(p), (long) habits.profile().required("follow.absentFree"), (long) habits.profile().required("follow.jumpGrace")); // BF1128 #3
    }

    /**
     * Use only evidence already acquired by the existing vision/hearing/damage path, never hidden current coordinates.
     * 目标层的约束要位置 / 够不够得着时才求（原 scopeAllowed 的取证半边；过滤本身在 ConstraintChain）
     */
    void scopeEvidence(ServerPlayer p, LivingEntity e, TargetLayer.Evidence out) {
        int id = e.getId(), now = now(p);
        boolean visual = targets.sight.visual(id);
        Vec3 known = null;
        if (visual) {
            WorldTape.Frame frame = WorldTape.at(e, now, now - io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.OBSERVE);
            known = new Vec3(frame.x, frame.y, frame.z);
        } else if (memory.id() == id && memory.known()) known = memory.belief(now);
        if (known == null) known = heard(id);
        if (known == null && hitFrom.containsKey(id)) known = vec(hitFrom.get(id).at());
        if (known == null && leaderMarked(e)) { net.minecraft.world.phys.Vec3 at = leaderSeenAt(e); if (at != null) known = vec(at); }
        out.known = known;
        out.close = targets.sight.body(id) && BotInput.inReachSeen(p, e, Range.MELEE_REACH);
        out.attacked = attackedRecently(p, e);
    }

    /**
     * 近期打过我（fix-designs R3-6，唯一定义；只自卫放行 = 够得着 ∧ 这一条，ConstraintChain.DefendOnly）：ConstraintChain.ATTACKED_WINDOW tick 内打中过我。
     * 来源：本兵记的受击来源（struckBy，每个攻击者一条，本 tick 的 freshAttacker 当 tick 记进去）、受击位置记录（hitFrom）、原版受击记录
     * （getAttacker 只留最近一个，窗口按 getLastAttackedTime 算；补上没记 freshAttacker 的那一下，如托管中挨的）
     */
    boolean attackedRecently(ServerPlayer p, LivingEntity e) {
        int now = now(p), window = io.github.noncontextual.playerecho.brain.core.ConstraintChain.ATTACKED_WINDOW;
        Integer at = struckBy.get(e.getId());
        if (at != null && now - at <= window) return true;
        HitFrom h = hitFrom.get(e.getId());
        if (h != null && now - h.tick() <= window) return true;
        return p.getLastHurtByMob() == e && p.tickCount - p.getLastHurtByMobTimestamp() <= window;
    }

    /** 牵引区：回到区心多近算回来了（解除只自卫承诺）= 命令层归队到达用的跟随半径 */
    public double returnArrive() {
        return commandParams().followRadius();
    }

    private CommandLayer.Params commandParams() {
        HabitView h = habits.profile();
        double follow = h.required("regroup.followRadius");
        // 追猎往大致方向搜：锚点就是搜索点本身（不加阵型站位偏移，否则横着偏出去）
        boolean hunting = huntUnknown != null && !Double.isNaN(huntDir);
        return new CommandLayer.Params(holdCell ? Math.min(follow, holdFollowRadius()) : follow, (int) h.required("regroup.delay"), h.required("home.arrive"), holdCell && anchor != null || hunting);
    }

    /** 这一 tick 给命令层的锚点（[cmd] 行；没有为 null） */
    CommandLayer.Leader logAnchor;

    private void logCommand(ServerPlayer p, int now) {
        CommandLog.regroup(this, p, now);
        lastTarget = target;
        CommandLog.line(this, p, now);
    }

    static Vec3 vec(net.minecraft.world.phys.Vec3 v) {
        return new Vec3(v.x, v.y, v.z);
    }

    private static net.minecraft.world.phys.Vec3 pos(Vec3 v) {
        return new net.minecraft.world.phys.Vec3(v.x(), v.y(), v.z());
    }

    /** TargetSelector 加上从习惯读出的参数 */
    public static final class Targeting {
        private final TargetSelector.Params params;
        final SimpleTargetPolicy simple;
        private final int leaderMemory;
        final io.github.noncontextual.playerecho.brain.core.ThreatTable threat;

        Targeting(HabitView h) {
            double[] edges = new double[4], p = new double[5];
            for (int i = 0; i < edges.length; i++) edges[i] = need(h, "target.switchByDelta.edges." + i);
            for (int i = 0; i < p.length; i++) p[i] = need(h, "target.switchByDelta.p." + i);
            params = new TargetSelector.Params(need(h, "target.acquireRange"), need(h, "target.dropRange"), (int) need(h, "target.unseenTicks"),
                    (int) need(h, "target.forgetTicks"), (int) need(h, "target.considerEvery"), need(h, "target.considerMinDelta"),
                    need(h, "target.hitRadius"), edges, p, need(h, "target.assistRange"), need(h, "callout.busyWithin"), h.dist("target.leaderBonus"));
            leaderMemory = (int) need(h, "target.leaderMemoryTicks");
            threat = new io.github.noncontextual.playerecho.brain.core.ThreatTable(io.github.noncontextual.playerecho.brain.core.ThreatTable.Params.read(k -> need(h, "target.threat." + k)));
            simple = new SimpleTargetPolicy(params.forgetTicks());
        }

        int leaderMemory() { return leaderMemory; }

        private static double need(HabitView h, String path) {
            double v = h.num(path, Double.NaN);
            if (Double.isNaN(v)) throw new IllegalStateException("missing habit " + path);
            return v;
        }

        TargetSelector.Params params() { return params; }

        public int current() { return simple.current(); }

        public SimpleTargetPolicy.Source source() { return simple.source(); }

        public SimpleTargetPolicy.Source lastAcquiredSource() { return simple.lastAcquiredSource(); }

        public long lastAcquiredTick() { return simple.lastAcquiredTick(); }
    }

    /** 小队喊话的参数（习惯 callout.*） */
    public CallOut.Params calloutParams() {
        if (calloutParams == null) {
            HabitView h = habits.profile();
            // 半径不是习惯：每次喊由 NullArmy.helpCall 按玩家视距的 80% 算（C9，作者 11-07；原 callout.radius 12 格）
            calloutParams = new CallOut.Params(0, h.dist("callout.delay"), (int) h.required("callout.cooldown"));
        }
        return calloutParams;
    }

    static double horizontal(net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
