package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.ClientSprint;
import io.github.noncontextual.playerecho.brain.control.InventoryScreen;
import io.github.noncontextual.playerecho.brain.control.JumpKey;
import io.github.noncontextual.playerecho.brain.control.nav.BodySweep;
import io.github.noncontextual.playerecho.brain.control.UseKey;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import io.github.noncontextual.playerecho.mixin.EntityAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.VanillaPackets;
import io.github.noncontextual.playerecho.brain.mech.ClientInventory;
import io.github.noncontextual.playerecho.brain.control.route.MotionFact;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/**
 * 假人兵的输入层（docs/REALISM.md §3）：AI 在 END_SERVER_TICK 只写按键、鼠标和动作，
 * 下一 tick 由 ServerPlayerEntityMixin 在 playerTick HEAD 执行，移动、摩擦、跳跃、击退全部交给原版。
 * 每 tick AI 开始前 release() 松开所有键，AI 要继续走就每 tick 重按。
 */
public final class BotInput extends InputTable.Entry {
    public interface MovementReflexes {
        void removeGlider(UUID id);
        void tickGlider(ServerPlayer player, BotInput input);
        void acceptGliderInputs(ServerPlayer player, BotInput input, long now, boolean lookApplied, boolean moveApplied);
        boolean prepareSwimLook(ServerPlayer player, BotInput input);
        SwimKeys swimKeys(ServerPlayer player, BotInput input);
    }

    public record SwimKeys(int forward, int strafe, boolean sprint, boolean jump, boolean sneak, boolean driven) {}

    private static MovementReflexes movementReflexes;

    public static void wireMovementReflexes(MovementReflexes reflexes) {
        movementReflexes = reflexes;
    }

    static InputHost host;

    public static void wireHost(InputHost inputHost) {
        host = inputHost;
    }

    static final InputTable<BotInput> INPUTS = new InputTable<>();

    /**
     * 坚守原地（stance_v3 §3，宿主每 tick 写）：编队坚守原地、兵在自己的站点上。这一 tick 不按移动 / 疾跑键、不展开鞘翅、不用位移类物品（珍珠、烟花、风弹、紫颂果）
     * 也不放方块（不搭路、不垫高）；转头、跳、蹲、吃喝照常。被推离站点时宿主不设，命令层走回去
     */
    public boolean standLock;
    /** 坚守原地挡下移动键的 tick 数（GameTest 照报） */
    int standHolds;

    /** -1 / 0 / 1：S / 不按 / W */
    public int forward;
    /** -1 / 0 / 1：D / 不按 / A（原版 sidewaysSpeed 正方向是左） */
    public int strafe;
    /** 跳 / 疾跑 / 潜行的仲裁（O11 M5）：jump / sprint / sneak 三个字段是它这一 tick 的结果，只由 propose / proposeJump / require 写；release 清 */
    public final io.github.noncontextual.playerecho.brain.control.KeyArbiter arb = new io.github.noncontextual.playerecho.brain.control.KeyArbiter();
    /**
     * 其余通道的仲裁（O11 M5 整帧，ChannelArbiter）：forward / strafe、look / yaw / pitch、select / swap、useHeld 是它这一 tick 结果的抄本，
     * 只由 propose* / require 改（chMirror 抄回）；release 清，restore / backfill 装回那一帧
     */
    final io.github.noncontextual.playerecho.brain.control.ChannelArbiter ch = new io.github.noncontextual.playerecho.brain.control.ChannelArbiter();
    /** 此刻写输入的那一捆的认领（InputWriter 逐捆设、写完清）；旧代码段在认领之前跑，不带认领（null） */
    public io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Claim claim;
    public boolean jump;
    /** 诊断（LedgeGuard 记账）：本 tick 谁要的跳（gait / path / leap / pillar / bump / ladder / 技能 id）；release 清 */
    public String jumpBy;
    /** 起跳闸的每兵记账（LedgeGuard） */
    public final LedgeGuard.Trace ledge = new LedgeGuard.Trace();
    /** 本 tick 移动包结算前后的 fallDistance 与世界 tick（AC-FALL-9 GameTest 读） */
    public double fallBefore, fallAfter;
    public long fallTick = Long.MIN_VALUE;
    public boolean sneak;
    /** Navigator 这一 tick 在跑向坑边起跳（跳坑）：hazardAhead 的悬崖判定不拦；每 tick 清 */
    public boolean leap;
    /** Navigator 这一 tick 在搭路、潜行着往边上挪：hazardAhead 的悬崖判定不拦（只给搭路用，别的潜行一律照拦）；每 tick 清 */
    public boolean bridgeEdge;
    public boolean sprint;
    /** 诊断：本 tick 谁写的移动键（技能 id / walkTo / steer）；release 清 */
    public String moveBy;
    /** 身体扫掠改过按键的 tick 数（AC-IDLE-11，GameTest 照报） */
    public int sweeps;
    /** 原版客户端推出方块推过的次数（AC-STUCK-2，GameTest 照报）；推出速度留给之后几 tick 的审计余量 */
    public int pushes;
    double pushCarry;
    /** 靠边潜行习惯（AC-EDGE-2，习惯 edgeSneak.mode）：0 = 没有、1 = 到边点一下、2 = 靠边一直按；宿主每 tick 给 */
    public int edgeSneak;
    /**
     * 按着方向键走过边（沿边走、走过悬空窄路的拐角）时靠边习惯也按（宿主每 tick 给，按档 edgeSneak.pass）。false = 只在站在边上（没按方向键）时按：
     * O11 D1，作者录像边下 ≥ 4 格时 294 个边上 tick 潜行 0；默认 true = 改前行为
     */
    public boolean edgePass = true;
    /** 点按剩几 tick；上一 tick 在边上 */
    int edgeTapLeft;
    boolean edgeWas;
    /** 本 tick 输入层替兵按了潜行：1 = 靠边习惯、2 = 起跳闸的靠边姿态（悬在悬崖列上 / 被挤在悬崖边，LedgeGuard.posture；GameTest 照报） */
    public int edgeSneakBy;
    /** 诊断（GameTest 照报）：本 tick 靠边判定走到哪一步；不清 */
    public int edgeDiag;
    /** 挤人保护（被自己人挤在悬崖边）替兵按潜行、垫高跳因邻兵推迟的次数（AC-EDGE-4 GameTest 照报） */
    public int crowdGuard;
    /** 垫高跳因邻兵朝自己走而推迟的 tick 数（GameTest 照报） */
    public int pillarWait;
    /** 最近一次"正在搭"的服务端 tick（搭路 / 搭路越边；AC-BRIDGE-13）；让位而没按移动键的 tick 数（GameTest 照报） */
    public long buildAt = Long.MIN_VALUE / 2;   // 不能是 MIN_VALUE：now − MIN_VALUE 溢出成负数，"没搭过"会被当成"上一 tick 在搭"
    public int buildYield;
    /** 连续让位的 tick 数；放行到哪一 tick（AC-BRIDGE-13 防互等） */
    public int yieldRun;
    public long yieldRestUntil = Long.MIN_VALUE;
    /** 诊断（GameTest 照报）：本 tick 让位判定的结果：0 没按移动键、1 让了、2 放行期、3 自己在搭 / 垫高、4 不朝搭路兵或不近 */
    public int yieldDiag;
    /**
     * 诊断（research/airborne，GameTest 照报）：上层这一 tick 要求不疾跑的来源（{@link #WHY_NAMES}），release 清 0；
     * walkStop = Walk.walk 为停疾跑松了 W
     */
    public int sprintOffWhy;
    public boolean walkStop;
    public static final String[] WHY_NAMES = {"-", "caller", "path-turn", "path-drop", "path-water", "path-hazard", "path-climb", "narrow", "gait-walk", "gait-crit", "center", "direct", "path-turn45"};
    /** 诊断：本 tick 输入头的疾跑事实，位 0–3 = 前进键在哪一关被清（{@link #CUT_NAMES}），位 4 疾跑键、5 前进键（最终）、6 头前客户端疾跑、7 头后客户端疾跑、8 撞墙、9 能疾跑（饱食 / 失明） */
    public int sprintDiag;
    /** 诊断：本 tick 输入头最终按了跳时的起跳来源（jumpBy），没按跳为 null */
    public String headJumpBy;
    public static final String[] CUT_NAMES = {"-", "aim-hazard", "yield", "sweep", "stand", "ledge-stop", "guard-stop", "guard", "swim", "walk-stop", "no-forward"};
    /** 诊断：最近一次记"正在搭"时 Navigator 走的分支：1 BRIDGE 一步、2 垫高前潜行对中、3 连续搭路 */
    public int buildWhy;
    static final int YIELD_MAX = 30, YIELD_REST = 40;
    /** Navigator 这一 tick 在跟已接受路径的 WALK / ASCEND / STAIR 步；每 tick 清 */
    public boolean pathWalk;
    /** 这一 tick 的移动键来自 walkTo（面朝目的地按 W，没有路径步骤时的直走 / 跟随）：转头没到位的落差处理同跟路步（M6，ac_d1_stair3_a 丢路后按旧朝向走下侧沿） */
    boolean walkAim;
    /** 最近一次"朝向前方危险、路径方向安全、只转头"的服务端 tick：Navigator 下一 tick 不按没走近算卡住（babel_fixes_1105.md §2） */
    public long alignHold = Long.MIN_VALUE / 2;
    /** 跟路 WALK 步：朝向与路径方向差在这么多度内照常走（babel_fixes_1105.md §2） */
    static final double WALK_ALIGN = 20;
    /** 本兵这一 tick 的运动阶段（O11 §2.8 / M6）：输入层每 tick 结尾发布，战斗技能只读 {@link #motionFact} */
    public io.github.noncontextual.playerecho.brain.control.route.MotionFact motionFact = io.github.noncontextual.playerecho.brain.control.route.MotionFact.UNKNOWN;
    /** W4-F */
    int glideStallTicks;
    /** 最近一次被自己的烟花推（FireworkRocketEntityMixin 记，不扫实体）；珍珠出手的 tick 与当时的传送计数，珍珠的冷却上一 tick 在不在 */
    int rocketTick = Integer.MIN_VALUE / 2, pearlTick = Integer.MIN_VALUE / 2, pearlCount;
    boolean pearlCool;
    /** 起跳模拟上一次的结论（诊断）；转头没到位时改按 WASD 的次数 */
    public io.github.noncontextual.playerecho.brain.control.nav.JumpSim.Why jumpWhy;
    int steers;
    /** Navigator 这一 tick 在连续倒退搭路（AC-BRIDGE-5）：执行器自己在越边之前按潜行，悬崖判定不拦；每 tick 清 */
    public boolean bridgeRun;
    /** 这一 tick 在执行垫高这一步（Navigator PILLAR，含走向柱列；执行器自己的记录：让位礼让用，起跳闸用它分出 EDGE_WORK 里的垫高跳。豁免只看 leg：这一步里只有起跳 / 放块、潜行对中是 EDGE_WORK）；每 tick 清 */
    public boolean pillarJump;
    /**
     * 管腿的一方本 tick 声明的意图（docs/design/ledge_guard.md §2）：输入层的边缘安全只看这一项，不看各执行器自己的标志。
     * FREE = 自由走动（默认，所有边缘保护都管）；EDGE_WORK = 搭路 / 垫高 / 修路（执行器自己按潜行、放块，越边是本意）；
     * LEAVE = 计划内离开当前支撑（跳坑、走下去、上台阶跳、梯子、下高处、跳下、飞行段），落点格 / 飞行段在 guard.plan（后果检查按它核对）。
     * 只管这一步、这一 tick，release 清回 FREE
     */
    public LedgeGuard.Leg leg = LedgeGuard.Leg.FREE;
    /** Actual granted Descend Drop for this frame; never restored by LOD backfill. */
    io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan descendDropPlan;

    /** 声明边缘作业（LEAVE 优先：同一 tick 既要离开又在作业时按离开算） */
    public void edgeWork() {
        if (leg != LedgeGuard.Leg.LEAVE) leg = LedgeGuard.Leg.EDGE_WORK;
    }

    /** 声明计划内离开；plan = 落点格 / 飞行段（null = 没有落点：照普通移动查后果，只免靠边姿态） */
    public void leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan plan) {
        leg = LedgeGuard.Leg.LEAVE;
        if (plan != null) guard.plan = plan;
        if (LedgeGuard.tracing()) legWhy = plan != null ? plan.why() : caller();
    }

    /** 诊断（LedgeGuard.TRACE 时）：谁声明的 LEAVE */
    String legWhy;
    /** 诊断（LedgeGuard 记账）：本 tick 移动键是否生效（界面开着时原版松开全部移动键） */
    public boolean keysNow = true;

    /**
     * 这一 tick 的离开是从当前支撑上走 / 跑出去（走下去、预下落、下高处、跳下、跳坑助跑、飞行段）；上台阶跳（path.up）不算——它的离开是那一跳，
     * 起跳之前还站在自己的支撑上，靠边潜行与靠边姿态照常
     */
    boolean leavesSupport() {
        return leg == LedgeGuard.Leg.LEAVE && (guard.plan == null || !"path.up".equals(guard.plan.why()));
    }

    /** 这一 tick 是寻路的跳坑（助跑、起跳或已起跳还没落地） */
    boolean leaping() {
        return leg == LedgeGuard.Leg.LEAVE && leap;
    }
    /** 这一 tick 在搭上首领旁边那格（AC-BRIDGE-4）：悬崖判定的下落上限按 1 格（柱林里往低 2–3 格的别人柱顶上走会被挤下去）；HEAD 复查沿用上一 tick 的值 */
    public boolean climbTrip, lastClimbTrip;
    /** 本 tick 转过鼠标；没转就保持当前朝向 */
    public boolean look;
    /** 诊断（GameTest 照报，AC-RET-1）：本 tick 谁写的视角（技能 id）、转头前的目标偏航；不清 */
    public String lookBy = "-";
    public float wantYaw;
    public float yaw;
    public float pitch;
    /** 本 tick 要选的快捷栏格 0–8，-1 = 不动（选格是持续状态，不用每 tick 重按） */
    public int select = -1;
    /** 本 tick 选格 / F 的申请方（InputWriter 写技能 id）与旧代码 hold() 的调用处；release 清，HEAD 交给频闪审计 */
    public String selectBy, holdBy;
    /** 快捷栏频闪审计（AC-HOTBAR-1） */
    public final HotbarAudit hotbar = new HotbarAudit();
    /** 这一 tick 处理数字键之前的主手物品（AC-CRIT-4：同 tick 切锤时的来源武器） */
    String srcItem = "-";
    /** 本 tick 按 F */
    public boolean swap;
    /** 换副手按键序列进行中：这几 tick 里 AI 的 hold() 不能抢选格 */
    public int slotLock, slotLockBand = Integer.MAX_VALUE; public String slotLockBy; // SHORT1211 §4
    int drawSlot = -1;
    String drawItem;
    boolean drawFire;
    private ItemStack drawingItem = ItemStack.EMPTY;
    /** 客户端点空后的 attackCooldown：左键一直按着（在挖方块）时这几 tick 左键和挖方块都不响应，松开即清零 */
    private int missLock;
    /** MinecraftClient.tick 在快捷栏按键之前选中本 tick 的准星目标。 */
    private HitResult tickCrosshair;
    private AttackRange tickAttackRange;
    private boolean handlingInputs;
    /** 本 tick 的空格由 JumpReset 发出（拟人统计用） */
    public boolean jrJump;
    /** JumpReset 最近一次申请起跳时的抽签结果（Listener.triggered 写，拟人统计用） */
    public JumpReset.Outcome jrOutcome;
    /** B1b 转头模型（docs/SKILLS.md §3.7.3）；null = 瞬间转到（重锤指挥官、真人旁路） */
    public io.github.noncontextual.playerecho.brain.control.AimModel aim;
    /** 本 tick 视角申请的目标角半径（&gt; 0 = AimModel 做视觉修正）与是否不跟目标（不加跟踪漂移）；release 清零，见 Aim */
    public double aimTol;
    public boolean aimSteady;
    /** 本 tick 视角申请的目标碰撞箱范围（F6c，AimModel 的视觉修正按它判）；null = 按 aimTol 的圆；release 清掉 */
    io.github.noncontextual.playerecho.brain.core.Aim.Box aimBox;
    /** Navigator 跟着困住时的跳下路径时，hazardAhead 放行的下落上限（0 = 用 maxFall）；只在 Navigator.execute 期间非 0 */
    public int fallLimit;
    /** 本 tick Navigator 放行过的落差（0 = 没放行），下一 tick HEAD 复查危险时用；release 清零，LOD 回填时恢复成上一次决策的值 */
    public int approvedFall, lastApprovedFall;
    /**
     * R1126 I1：Navigator.moveTo 写出水仍需放块或挖掘、Unstick 挖出中、剩余路步有 edits 及写入 tick；
     * 不在 release 清，LOD 回填时续上写入 tick
     */
    public int navHandAt = Integer.MIN_VALUE;
    public boolean navExitWork, navDigging, navEdits;

    /** R1126 I1：Snapshot.nav.handBusy */
    public static boolean navHandBusy(ServerPlayer p, long now) {
        BotInput in = active(p);
        return in != null && navHandBusy(in.navHandAt, now, in.navExitWork, in.navDigging, in.navEdits);
    }

    /** R1126 I1：写入 tick 早于上一 tick 为过期 */
    public static boolean navHandBusy(int at, long now, boolean exitWork, boolean digging, boolean edits) {
        if (at < now - 1) return false;
        return exitWork || digging || edits;
    }

    /** R1126 I1：LOD 不决策的 tick 续上一次决策写的占手输入（同 lastApprovedFall） */
    public static int navHandCarry(int at, int now) {
        return at >= now - 1 ? now : at;
    }

    /** R1126 I1：路径第 index 步之后还有放块 / 挖掘 */
    public static boolean editsAfter(io.github.noncontextual.playerecho.brain.control.nav.Path path, int index) {
        if (path == null) return false;
        for (int i = index + 1; i < path.size(); i++) {
            long[] e = path.get(i).edits();
            if (e != null && e.length > 0) return true;
        }
        return false;
    }
    /** 本 tick 是短程跳朝坑沿走下去开翼（FollowLift 计划 {@link io.github.noncontextual.playerecho.brain.skill.mace.FollowLift#HOP_WALK_OFF}，作者 2026-11-17）：前方悬崖不拦；release 清掉 */
    boolean hopLaunch;
    /** 本 tick 按住右键（自动重复，受 itemUseCooldown 限制）；use() 是一次按下 */
    public boolean useHeld;
    /** 输入层的后果检查（end_campaign §2.0）：本 tick 的计划落点 / 飞行段、计数与最近被拦的记录 */
    public final InputGuard.State guard = new InputGuard.State();
    private final VanillaPackets packets = new VanillaPackets();
    private final io.github.noncontextual.playerecho.brain.mech.ClientMotion motion = new io.github.noncontextual.playerecho.brain.mech.ClientMotion();
    private boolean rightDown;
    private Input lastPlayerInput = Input.EMPTY;
    public final io.github.noncontextual.playerecho.brain.mech.ClientBlockBreaking mining = new io.github.noncontextual.playerecho.brain.mech.ClientBlockBreaking();
    /** W3 R3 L3：上一次执行输入的 tick 左键按着挖（backfill 续按用） */
    boolean miningHeld;
    /** W3 R3 L3：宿主的 Ceiling.at 按格缓存（SoldierHost 那份，同 Footwork）；只在执行层要按「为了上去」的跳时问 */
    private io.github.noncontextual.playerecho.brain.core.Ceiling ceiling = io.github.noncontextual.playerecho.brain.core.Ceiling.OPEN;
    /** 路径 / 撞墙的跳要把脚抬过一整格：真实一跳（顶头截断后）的峰值够不着这么高，跳了只碰头、不前进 */
    static final double CLIMB_HOP_RISE = 1.0;

    public void ceiling(io.github.noncontextual.playerecho.brain.core.Ceiling c) {
        ceiling = c == null ? io.github.noncontextual.playerecho.brain.core.Ceiling.OPEN : c;
    }

    /** W3 R3 L3：这一跳（Primitives.jump，按头顶截断）能把脚抬过 CLIMB_HOP_RISE：值得为上去而跳 */
    public boolean hopPays(ServerPlayer p) {
        if (ceiling == io.github.noncontextual.playerecho.brain.core.Ceiling.OPEN) return true;
        double top = ceiling.at(Mth.floor(p.getX()), Mth.floor(p.getY() + 1e-6), Mth.floor(p.getZ()));
        return Double.isInfinite(top) || io.github.noncontextual.playerecho.brain.control.route.Primitives.jump(top - p.getY()).peak() >= CLIMB_HOP_RISE;
    }
    private final UseKey useKey = new UseKey();
    private final JumpKey jumpKey = new JumpKey();
    final InventoryScreen screen = new InventoryScreen();
    /** 背包 / 容器事务（invTxn 原子，first_principles_1104 S2-6） */
    public final io.github.noncontextual.playerecho.brain.control.InvTxnRunner txns = new io.github.noncontextual.playerecho.brain.control.InvTxnRunner();
    /** 这一 tick 由游泳驾驶接管（SwimControl.drive）：竖直由它按俯仰 / 跳 / 潜行管，SwimRule 不替它按跳；release 清 */
    public boolean swimDriven;
    /** 水中交战：上一 tick 客户端是否在疾跑、出招掉出疾跑后到哪一 tick 前不再按疾跑（design/threat_1201.md §5） */
    public boolean waterSprintWas;
    public long waterSprintAfter = Long.MIN_VALUE;
    public boolean swimSurfacing;
    public boolean atAirPocket;
    public Vec3 swimEscapeAim;
    public boolean airRescuing;
    private long airCheckedAt = Long.MIN_VALUE;
    /** 游泳驾驶没接管时、因为气不够被换气反射接管的 tick 数（SwimControl.airReflex，GameTest 读） */
    int airReflexTicks;
    /** 水下换气替兵按跳的 tick 数（SwimRule，GameTest 读） */
    public int surfaceJumps;
    /** 本 tick 开头的菜单 syncId（容器事务校验"本 tick 刚打开"用） */
    int menuAtHead;
    /** 被误开的界面挡掉、下一 tick 以潜行重发的右键（S2-6 误触；容器守卫 S2-3 负责潜行） */
    final List<Action> reissue = new ArrayList<>();
    /** 误开界面当 tick 关掉的次数、跑过事务的 tick 数、成功的玩家背包 / 容器事务数（GameTest 读：档 3 界面不会在 tick 末开着） */
    public int strayCloses, txnTicks, playerTxnsDone, containerTxnsDone;
    /** GameTest 用：≥ 0 时代替本兵的 inv.stepGap（不是本 mod 兵的测试玩家也能跑低档节奏） */
    public int stepGapForTests = -1;
    private final List<Action> actions = new ArrayList<>();
    /** 本 tick 显式"开这个方块"的那次右键（openBlock）：容器守卫不替它按潜行（S2-3）；HEAD 用完即清 */
    private Action openUse;
    /** 右键意外打开过界面的方块（S2-3）：屏蔽期内对它右键一律潜行；以及最近一次被方块接受的右键（位置、服务端 tick） */
    long lastBlockUse, lastBlockUseAt = Long.MIN_VALUE / 2;
    /** 容器守卫替右键按了潜行的次数、为等潜行生效推迟右键的次数（GameTest 读） */
    public int menuSneaks, menuDeferred;

    private ServerLevel headWorld;
    /** HEAD 实际写入 travel 的输入（已乘客户端系数），给审计器用 */
    public int appliedForward;
    /** 客户端疾跑标志与 START / STOP 包语义；服务端标志只照包变（见 ClientSprint） */
    public final ClientSprint sprinting = new ClientSprint();
    private boolean sprintSynced;
    /** 上一次 HEAD 的服务端 tick 与实体标志字节：标志字节变过，服务端就会把疾跑标志同步回客户端 */
    private int headTick;
    private byte flags;
    /** 本 tick travel 用的疾跑标志（客户端的），给审计器用 */
    public boolean travelSprint;
    /** HEAD 已把服务端标志换成 travelSprint、TAIL 还没换回 */
    private boolean travelling;
    /** 正在 click 里跑 PlayerEntity.attack 的兵：服务端对它自身的减速由 mixin 拦掉 */
    private static ServerPlayer clientAttacker;
    public final AuditState audit = new AuditState();
    /** 临时诊断计数（debug） */
    private static InputObserver observer;
    public static String miningSource;

    public static void wireObserver(InputObserver inputObserver) {
        observer = inputObserver;
    }

    public final DebugStats dbg = new DebugStats();
    /** 甩准星左键打中实体的次数、最近一次的服务端 tick、那一下服务端是否疾跑满蓄力（只有这时有朝向决定的附加击退）；GameTest AC-1b-14 读 */
    public int flicks, lastFlickTick = Integer.MIN_VALUE;
    public boolean lastFlickSprint;
    /** 本 tick HEAD 每个动作执行 / 丢弃的结果，END 进快照（docs/SKILLS.md §3.6）；只记录，不影响执行 */
    public final Snapshot.ActionReport report = new Snapshot.ActionReport();

    /**
     * 动作按客户端 handleInputEvents 的处理顺序排列：松右键、全部左键、全部右键（照入队顺序；USE / USE_ON_BLOCK 都是一次
     * doItemUse 的按下，不再分先后）、挖方块。INVENTORY = 背包界面里点格子，发生在帧里，先于这一 tick 的按键处理。
     */
    public enum Kind {
        KEY, STOP_USE, CLICK, USE, USE_ON_BLOCK, BLOCK, OTHER, INVENTORY;

        public int rank() {
            return this == USE_ON_BLOCK ? USE.ordinal() : ordinal();
        }
    }

    public record Action(Kind kind, Consumer<ServerPlayer> run) {}

    public enum ItemGesture { HOLD, BORROW, CONSUME }

    private record ItemRequest(ServerPlayer player, int tick, String source, Consumer<ItemFrame> run) {}
    private ItemRequest itemRequest;
    private boolean splashRefused;

    public static void proposeItemFrame(ServerPlayer player, String source, Consumer<ItemFrame> run) {
        BotInput in = active(player);
        if (in != null) in.itemRequest = new ItemRequest(player, player.level().getServer().getTickCount(), source, run);
    }

    public final class ItemFrame {
        private final ServerPlayer player;
        private final String source;
        private final boolean handsFree;
        private final int selectedBeforeKeys;

        private ItemFrame(ServerPlayer player, String source, boolean handsFree, int selectedBeforeKeys) {
            this.player = player;
            this.source = source;
            this.handsFree = handsFree;
            this.selectedBeforeKeys = selectedBeforeKeys;
        }

        public boolean swing(int slot, ItemGesture gesture) {
            return swing(slot, gesture, () -> true);
        }

        public boolean swing(int slot, ItemGesture gesture, java.util.function.BooleanSupplier effect) {
            if (!handsFree || slot < 0 || slot >= 36 || !ch.claimItemGesture(source, selectedBeforeKeys)) return false;
            var inv = player.getInventory();
            int previous = inv.getSelectedSlot();
            ItemStack original = inv.getItem(slot);
            ItemStack expected = original.copy();
            if (slot < 9) selectSlot(player, slot);
            else ClientInventory.click(player, slot, previous, ClickType.SWAP);
            if (slot < 9 && inv.getSelectedSlot() != slot || slot >= 9 && original == inv.getItem(slot)) return false;
            boolean used = false;
            try {
                if (!ItemStack.matches(expected, player.getMainHandItem())) return false;
                used = effect.getAsBoolean();
                if (used) {
                    player.swing(InteractionHand.MAIN_HAND, true);
                    if (gesture == ItemGesture.CONSUME) player.getMainHandItem().shrink(1);
                }
                return used;
            } finally {
                if (!used || gesture != ItemGesture.HOLD) {
                    if (slot < 9) selectSlot(player, previous);
                    else ClientInventory.click(player, slot, previous, ClickType.SWAP);
                }
            }
        }
    }

    /** 这一 tick 的按键归 ElytraNet（§2.9） */
    public boolean netActive;
    public boolean awaitFlightResume;
    public long flightResumeWrittenAt=Long.MIN_VALUE;

    /** §2.9 反射接管这一 tick：丢掉大脑写的界面请求、动作、选格、右键与移动键（反射随后自己写） */
    public void netTakeover() {
        descendDropPlan = null;
        guard.deferredDrop = false;
        // 大脑这一 tick 要开 / 关背包的请求也作废：开界面那一 tick 右键（放烟花）作废，大脑一直要换装时烟花一发都放不出去（endtrial 种子 2 一次）
        screen.cancelRequests();
        drawSlot = -1;
        actions.clear();
        ch.load(0, 0, look, yaw, pitch, -1, false, false);
        chMirror();
        jump = false;
        sneak = false;
        sprint = false;
        arb.load(false, false, false);
    }

    public InventoryScreen screen() {
        return screen;
    }

    /** AI 本 tick 截至此刻写下的输入，影子比对用（docs/SKILLS.md §11.4 C1a）；actions = 动作队列长度 */
    public record Frame(int forward, int strafe, boolean jump, boolean sneak, boolean sprint, boolean look, float yaw, float pitch,
                        int select, boolean swap, int slotLock, boolean useHeld, int drawHoldSlot, String drawItem, int actions) {}

    private BotInput() {}

    public static BotInput of(ServerPlayer p) {
        return of(p.getUUID());
    }

    public static BotInput of(UUID id) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("BotInput.of");
        return INPUTS.of(id, BotInput::new);
    }

    public static void remove(UUID id) {
        movementReflexes.removeGlider(id);
        INPUTS.remove(id);
    }

    /** A world transfer cancels old input, while native inventory and audit counters stay intact. */
    public void relocated(ServerPlayer p) {
        netTakeover(); release(p); report.reset(); aim = null; slotLock = 0; slotLockBand = Integer.MAX_VALUE; slotLockBy = null;
        MenuGuard.forget(host.unit(p)); lastBlockUseAt = Long.MIN_VALUE / 2; openUse = null; reissue.clear();
        edgeWas = false; edgeTapLeft = yieldRun = 0;
        yieldRestUntil = buildAt = Long.MIN_VALUE / 2;
        lastClimbTrip = netActive = false;
    }

    public static void clear() {
        INPUTS.clear();
        EdgeYield.clear();  // 同一 JVM 再开世界时 tick 从 0 计，旧值会让 perfYieldIdle 一直不跳过
    }

    /** 松开所有键，标记这名兵本 tick 由 AI 接管 */
    public void release(ServerPlayer p) {
        ch.clear();
        claim = null;
        chMirror();
        jump = false;
        arb.clear();
        echoJumpDir = null;
        jumpBy = null;
        sprintOffWhy = 0;
        walkStop = false;
        sneak = false;
        leap = false;
        bridgeEdge = false;
        bridgeRun = false;
        pillarJump = false;
        leg = LedgeGuard.Leg.FREE;
        legWhy = null;
        pathWalk = false;
        walkAim = false;
        lastClimbTrip = climbTrip;
        climbTrip = false;
        edgeSneakBy = 0;
        sprint = false;
        moveBy = null;
        swimDriven = false;
        swimSurfacing = false;
        atAirPocket = false;
        swimEscapeAim = null;
        airRescuing = false;
        airCheckedAt = Long.MIN_VALUE;
        drawSlot = -1;
        aimTol = 0;
        aimSteady = false;
        aimBox = null;
        selectBy = holdBy = null;
        approvedFall = 0;
        descendDropPlan = null;
        guard.deferredDrop = false;
        hopLaunch = false;
        guard.plan = null;
        flightResumeWrittenAt = Long.MIN_VALUE;
        if (slotLock > 0 && --slotLock == 0) { slotLockBand = Integer.MAX_VALUE; slotLockBy = null; }
        stamp = p.level().getServer().getTickCount();
    }

    public Frame frame() {
        return new Frame(forward, strafe, jump, sneak, sprint, look, yaw, pitch, select, swap, slotLock, useHeld,
                drawFire ? -1 : drawSlot, drawFire || drawSlot < 0 ? null : drawItem, actions.size());
    }

    int actionCount(){return actions.size();}
    /** Retract only this unexecuted intent's exact action objects, preserving unrelated operations. */
    public void rejectUnexecutedUse(List<Action> owned){
        if(actions.removeIf(action->owned.stream().anyMatch(candidate->candidate==action)))proposeUseHeld("rejectUse",false);
    }

    /** 动作队列第 from 个起的动作 */
    public List<Action> actionsSince(int from) {
        return new ArrayList<>(actions.subList(from, actions.size()));
    }

    /**
     * 撤回前那次带方向的跳的方向（旧路径写的键经帧差变成意图、InputWriter 再写回时，跳只剩一个布尔值；方向从这里带回去，对齐闸才拦得到）；
     * restore 记、release 清
     */
    double[] echoJumpDir;

    /** 撤回 f 之后 AI 写下的全部输入（键位、选格、动作队列），仲裁后再由 InputWriter 写回 */
    public void restore(Frame f) {
        echoJumpDir = arb.directed() ? new double[]{arb.dirX(), arb.dirZ()} : null;
        jump = f.jump();
        sneak = f.sneak();
        sprint = f.sprint();
        arb.load(jump, sprint, sneak);
        ch.load(f.forward(), f.strafe(), f.look(), f.yaw(), f.pitch(), f.select(), f.swap(), f.useHeld());
        chMirror();
        slotLock = f.slotLock(); slotLockBand = Integer.MAX_VALUE; slotLockBy = null;
        actions.subList(f.actions(), actions.size()).clear();
    }

    /** LOD 不决策的 tick：按上一帧回填移动键、疾跑、潜行和视角（docs/SKILLS.md §2.5）；跳、选格、动作不回填 */
    public void backfill(Frame f, ServerPlayer player) {
        approvedFall = lastApprovedFall;
        navHandAt = navHandCarry(navHandAt, player.level().getServer().getTickCount());
        // W3 R3 L3：按着左键挖到一半（上一次执行的 tick 按着、方块还没碎）：不决策的 tick 照按，进度不清（远档每 4 tick 决策一次，原来挖不碎任何方块）
        if (miningHeld && mining.breaking()) proposeHoldAttack(player, "lodHold");
        sneak = f.sneak();
        sprint = f.sprint();
        arb.load(jump, sprint, sneak);
        ch.load(f.forward(), f.strafe(), f.look(), f.yaw(), f.pitch(), select, swap, f.useHeld());
        chMirror();
        drawSlot = f.drawHoldSlot();
        drawItem = f.drawItem();
        drawFire = false;
    }

    /** 动作在下一 tick 移动之前执行（真人客户端先处理点击再移动） */
    public void act(Kind kind, Consumer<ServerPlayer> action) {
        actions.add(new Action(kind, action));
    }

    /**
     * 仲裁后重放旧段动作（InputWriter）：重放的是新的 Action 对象，原来那次"开这个方块"（openBlock）的身份要跟过去，
     * 否则容器守卫把开门当成误触、替它按潜行推迟，潜行右键又不开门（11-08 ac_dig_wooden_door_opens：交战中开门的路 270 tick 门没开过）
     */
    void replay(Action a) {
        boolean open = a == openUse;
        act(a.kind(), a.run());
        if (open) openUse = actions.getLast();
    }

    /** 本 tick HEAD 的执行回报（同一对象，每个 HEAD 清空重写） */
    public static Snapshot.ActionReport report(ServerPlayer p) {
        return of(p).report;
    }

    /** 兵自己感知到的疾跑（客户端标志）；没被接管时就是服务端标志 */
    public static boolean clientSprinting(ServerPlayer p) {
        BotInput in = active(p);
        return in != null && in.sprintSynced ? in.sprinting.client() : p.isSprinting();
    }

    public static BotInput active(ServerPlayer p) {
        // Carpet 假人是 ServerPlayerEntity 的子类；真人永远不接管
        if (p.getClass() == ServerPlayer.class) return null;
        // perf_1106 P3d：受控兵读玩家对象上的缓存，不查 UUID 表（InputTable）
        return INPUTS.active((InputTable.Slot) p, p.getUUID(), p.level().getServer().getTickCount());
    }

    // ---------------- AI 侧：把意图翻译成按键 ----------------

    /*
     * 通道提议（O11 M5 整帧仲裁，ChannelArbiter）：main 代码只经 propose* / require 写移动向量、视角、快捷栏、右键，提议带提议方名字，
     * 认领由 InputWriter 逐捆设在 claim 上。下面不带名字的 face / look / hold / use / steer / walkTo… 只给 GameTest 测试台直接驱动输入
     * （ArchitectureGuardTest M5.calls：main 里不许调）
     */

    /** 移动向量提议（forward / strafe ∈ −1..1） */
    public void proposeMove(String by, int forward, int strafe) {
        chSync();
        ch.proposeMove(claim, by, forward, strafe);
        chMirror();
    }

    /** 只改前后键，左右键照现在的提议 */
    public void proposeForward(String by, int forward) {
        proposeMove(by, forward, strafe);
    }

    /** 视角目标提议（转动模型之前）；look = false 撤掉这一 tick 的转头 */
    public void proposeLook(String by, boolean look, float yaw, float pitch) {
        chSync();
        ch.proposeLook(claim, by, look, yaw, pitch);
        chMirror();
    }

    /** 数字键选格提议（不看换副手的选格锁；要看锁的走 proposeHold）；返回收下了 */
    public boolean proposeSelect(String by, int slot) {
        chSync();
        boolean ok = ch.proposeSelect(claim, by, slot);
        chMirror();
        return ok;
    }

    /** 快捷栏整格提议（旧代码段帧差回写：选格、F、选格锁一起） */
    void proposeHotbar(String by, int slot, boolean swap, int lock) {
        chSync();
        if (ch.proposeSelect(claim, by, slot) && ch.proposeSwap(claim, by, swap)) { slotLock = lock; slotLockBand = Integer.MAX_VALUE; slotLockBy = null; }
        chMirror();
    }

    /** F 提议：收下了就锁选格 lock tick（换副手序列，锁内 hold() 不抢） */
    public void proposeSwap(String by, int lock) {
        chSync();
        if (ch.proposeSwap(claim, by, true)) { slotLock = lock; slotLockBand = Integer.MAX_VALUE; slotLockBy = null; }
        chMirror();
    }

    /** 右键按住 / 松开提议 */
    public void proposeUseHeld(String by, boolean held) {
        chSync();
        ch.proposeUse(claim, by, held);
        chMirror();
    }

    /** 安全约束（MUST / MUST_NOT）：不提议，压过提议 */
    public void require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch c, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need n, String source) {
        chSync();
        ch.require(c, n, source);
        chMirror();
    }

    /** 帧字段 → 仲裁器（直接写过字段的测试台 / 结算段，最后一次赋值照旧算数） */
    private void chSync() {
        ch.sync(forward, strafe, look, yaw, pitch, select, swap, useHeld);
    }

    private void chMirror() {
        forward = ch.forward();
        strafe = ch.strafe();
        look = ch.look();
        yaw = ch.yaw();
        pitch = ch.pitch();
        select = ch.select();
        swap = ch.swap();
        useHeld = ch.use();
    }

    public static void proposeFace(ServerPlayer p, String by, Vec3 at) {
        proposeFace(p, by, at, 0);
    }

    public static void proposeFace(ServerPlayer p, String by, Vec3 at, double tolDeg) {
        Vec3 d = at.subtract(p.getEyePosition());
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        float[] a = io.github.noncontextual.playerecho.brain.control.AimModel.nearPole(p.getYRot(), (float) Ballistics.yawTo(d.x, d.z),
                (float) -Math.toDegrees(Math.atan2(d.y, h)), tolDeg);
        proposeLook(p, by, a[0], a[1]);
    }

    public static void proposeLook(ServerPlayer p, String by, float yaw, float pitch) {
        of(p).proposeLook(by, true, yaw, Mth.clamp(pitch, -90f, 90f));
    }

    public static void face(ServerPlayer p, Vec3 at) {
        proposeFace(p, null, at, 0);
    }

    public static void face(ServerPlayer p, Vec3 at, double tolDeg) {
        proposeFace(p, null, at, tolDeg);
    }

    public static void look(ServerPlayer p, float yaw, float pitch) {
        proposeLook(p, null, yaw, pitch);
    }

    /** 仲裁结果写完之后（InputWriter）：目标朝向经 AimModel 换成本 tick 实际转到的朝向，世界方向的移动按它量化 */
    public void commitLook(ServerPlayer p) {
        if (p.isInWater()) prepareAirLook(p, p.level().getServer().getTickCount());
        if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on && p.getName().getString().startsWith("____")) ModLog.LOG.info("[r3l5-look] {} t{} look={} by={} yaw={} pitch={} cur={} sel={} selBy={} claim={}", p.getName().getString(), p.level().getServer().getTickCount(), look, ch.by(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.LOOK), yaw, pitch, p.getYRot(), select, ch.by(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.HOTBAR), ch.claimOf(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.LOOK));
        if (aim == null || !look) return;
        wantYaw = yaw;
        float[] r = aim.step(p.getYRot(), p.getXRot(), yaw, pitch, aimTol, aimSteady, aimBox);
        chSync();
        ch.turned(r[0], r[1]);
        chMirror();
    }

    private boolean prepareAirLook(ServerPlayer p, int tick) {
        if (airCheckedAt == tick) return false;
        airCheckedAt = tick;
        airRescuing = false;
        if (!swimDriven) swimSurfacing = false;
        return movementReflexes.prepareSwimLook(p, this);
    }

    /** 本 tick 生效的朝向：转过鼠标取目标值，否则取当前值 */
    float aimYaw(ServerPlayer p) {
        return look ? yaw : p.getYRot();
    }

    /** 提议按 / 松一个键（O11 M5，KeyArbiter）：别处只经 propose / proposeJump / require 改 jump / sprint / sneak */
    public void propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key k, String source, boolean press) {
        arb.propose(k, source, press);
        mirror();
    }

    /** 带方向的跳（朝 (dx, dz) 走时要的跳）：着地时过仲裁的对齐闸 */
    public void proposeJump(String source, double dx, double dz) {
        arb.proposeJump(source, dx, dz);
        mirror();
    }

    /** 带方向与高差的跳（(dx, dy, dz) = 要去的点相对脚）：起跳模拟按它核落点高低 */
    public void proposeJump(String source, double dx, double dy, double dz) {
        arb.proposeJump(source, dx, dy, dz);
        mirror();
    }

    /** 安全约束（MUST / MUST_NOT）：不按键，压过提议 */
    public void require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key k, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need n, String source) {
        arb.require(k, n, source);
        mirror();
    }

    private void mirror() {
        jump = arb.on(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP);
        sprint = arb.on(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT);
        sneak = arb.on(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK);
    }

    /** 面朝 dest 按 W；前方是传送门 / 危险格 / 高边就不按（InputHazard.hazardAhead）；撞墙在地面就按空格 */
    public static void walkTo(ServerPlayer p, Vec3 dest, boolean sprint) {
        proposeWalk(p, null, dest, sprint);
    }

    public static void proposeWalk(ServerPlayer p, String by, Vec3 dest, boolean sprint) {
        Vec3 to = dest.subtract(p.position());
        double h2 = to.x * to.x + to.z * to.z;
        if (h2 < 1e-6) return;
        proposeFace(p, by, dest.add(0, 1.0, 0));
        if (to.y > 3.5 && h2 < 0.64 || InputHazard.hazardAhead(p, to.x, to.z)) return;
        BotInput in = of(p);
        in.proposeForward(by, 1); in.moveBy = "walkTo"; in.walkAim = true;
        in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "walkTo", sprint && !(to.y > 3.5 && h2 < 2.25));
        if (p.horizontalCollision && p.onGround() && !InputHazard.avoidAhead(p, to.x, to.z) && in.hopPays(p)) bump(in, to.x, to.z);
    }

    /** 撞墙就跳（walkTo / steer 的兜底） */
    private static void bump(BotInput in, double dx, double dz) {
        in.proposeJump("bump", dx, dz);
        if (in.jumpBy == null) in.jumpBy = "bump";
    }

    /**
     * 朝世界方向 dir 移动，但不转头：按当前朝向把 dir 量化成八方向 WASD 组合；那个方向前方是传送门 / 危险格 / 高边就不按。
     * 调用前先 face，否则按的是上一个朝向的键。
     */
    static void steer(ServerPlayer p, Vec3 dir) {
        proposeSteer(p, null, dir);
    }

    public static void proposeSteer(ServerPlayer p, String by, Vec3 dir) {
        BotInput in = of(p);
        float rad = in.aimYaw(p) * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(rad), fz = Mth.cos(rad);
        int k = movementToward(dir.x, dir.z, fx, fz);
        int fk = BodySweep.forward(k), sk = BodySweep.strafe(k);
        if (fk == 0 && sk == 0) return;
        // 按下的键实际走的世界方向：前 (fx, fz)、左 (fz, -fx)
        if (InputHazard.hazardAhead(p, fk * fx + sk * fz, fk * fz - sk * fx)) return;
        in.proposeMove(by, fk, sk);
        if (in.moveBy == null) in.moveBy = "steer";
        if (in.forward > 0 && p.horizontalCollision && p.onGround() && !InputHazard.avoidAhead(p, dir.x, dir.z) && in.hopPays(p)) bump(in, dir.x, dir.z);
    }

    private static int movementToward(double dx, double dz, double fx, double fz) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return BodySweep.pack(0, 0);
        double f = (dx * fx + dz * fz) / len, s = (dx * fz - dz * fx) / len;
        return BodySweep.pack(f > 0.383 ? 1 : f < -0.383 ? -1 : 0, s > 0.383 ? 1 : s < -0.383 ? -1 : 0);
    }

    public static int movementToward(double dx, double dz, float yaw) {
        float rad = yaw * Mth.DEG_TO_RAD;
        return movementToward(dx, dz, -Mth.sin(rad), Mth.cos(rad));
    }

    public void proposeSwimDrift(ServerPlayer p, double dx, double dz) {
        if (ch.by(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.MOVE) != null) return;
        int k = movementToward(dx, dz, aimYaw(p));
        proposeMove("swim", BodySweep.forward(k), BodySweep.strafe(k));
        moveBy = "swim";
    }

    /** 数字键选格 */
    public static void hold(ServerPlayer p, int slot) {
        proposeHold(p, null, slot);
    }

    /** 数字键选格提议；换副手的选格锁内不抢 */
    public static void proposeHold(ServerPlayer p, String by, int slot) {
        BotInput in = of(p);
        if (slot < 0 || in.slotLock != 0) return;
        in.proposeSelect(by, slot);
        if (slot != p.getInventory().getSelectedSlot()) in.holdBy = caller();
    }

    /** 频闪审计的申请方：BotInput / InputWriter 之外的第一个调用处 */
    private static String caller() {
        return StackWalker.getInstance().walk(s -> s.filter(f -> !f.getClassName().equals(BotInput.class.getName())
                && !f.getClassName().equals(InputWriter.class.getName())).findFirst()
                .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + ":" + f.getLineNumber()).orElse("?"));
    }

    /** 快捷栏里第一格满足 match 的物品，没有返回 -1 */
    public static int hotbar(ServerPlayer p, Predicate<ItemStack> match) {
        for (int i = 0; i < 9; i++) if (match.test(p.getInventory().getItem(i))) return i;
        return -1;
    }

    /** 左键：下一 tick 按当时的准星出手 */
    public static void attack(ServerPlayer p) {
        if (InputSession.stats) of(p).dbg.queued++;
        of(p).act(Kind.CLICK, BotInput::click);
    }

    /**
     * 只挥空的左键（Intent.airSwing，仪式 v2）：下一 tick 执行时按当时的准星再看一次，准星下什么都没有（MISS）才点；
     * 准星下有实体（绝不打到人）、有方块（不开挖）或手上是穿刺武器（刺击不看准星）都不点
     */
    static void airSwing(ServerPlayer p) {
        if (InputSession.stats) of(p).dbg.queued++;
        of(p).act(Kind.CLICK, q -> {
            if (q.getMainHandItem().get(DataComponents.PIERCING_WEAPON) != null) return;
            if (inputCrosshair(q).getType() != HitResult.Type.MISS) return;
            click(q);
        });
    }

    /**
     * 甩准星左键（docs/SKILLS.md §4.7 KbDisplacement）：下一 tick 的准星按"朝向 at"判定（真人在两 tick 之间把鼠标甩到目标），
     * 服务端结算仍用上一 tick 末的 yaw（攻击包不带朝向，击退方向取 getYaw）。
     */
    static void attackFlick(ServerPlayer p, Vec3 at) {
        if (InputSession.stats) of(p).dbg.queued++;
        of(p).act(Kind.CLICK, q -> click(q, at));
    }

    /** 从眼睛看向 at 的 yaw / pitch（原版约定） */
    public static float[] rotationTo(ServerPlayer p, Vec3 at) {
        Vec3 d = at.subtract(p.getEyePosition());
        double h = Math.sqrt(d.x * d.x + d.z * d.z);
        return new float[]{(float) Ballistics.yawTo(d.x, d.z), Mth.clamp((float) -Math.toDegrees(Math.atan2(d.y, h)), -90f, 90f)};
    }

    /** 朝向换成 (yaw, pitch) 时的准星；判定完恢复原朝向。准星射线用 getRotationVec(1)，LivingEntity 取的是 headYaw，所以一起换 */
    public static HitResult crosshairAt(ServerPlayer p, float yaw, float pitch) {
        return crosshairAt(p, yaw, pitch, p.getActiveItem().get(DataComponents.ATTACK_RANGE));
    }

    private static HitResult crosshairAt(ServerPlayer p, float yaw, float pitch, AttackRange range) {
        float y0 = p.getYRot(), h0 = p.getYHeadRot(), x0 = p.getXRot();
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
        try {
            return crosshair(p, range);
        } finally {
            p.setYRot(y0);
            p.setYHeadRot(h0);
            p.setXRot(x0);
        }
    }

    /**
     * 右键按下一次（doItemUse）：吃东西、举盾、拉弩、发射，准星对着实体或方块时先和它们交互。吃、举盾这类开始用物品之后
     * 服务端一直用到松右键。先试主手、再试副手，第一只手被接受就停：要举副手盾，主手得拿着右键没反应的东西。
     * 同一 tick 调几次就按几次（handleInputEvents 的 wasPressed 循环不看 itemUseCooldown），按入队顺序逐次执行，
     * 每次执行时重新取手上的物品：主手珍珠扔出后进了冷却，第二次按下主手返回 PASS，落到副手（IPC 珍珠风弹）。
     * 同 tick 的数字键选格在全部点击之前生效，两次按下之间换不了格。
     */
    public static void use(ServerPlayer p) {
        proposeUse(p, null);
    }

    public static void proposeUse(ServerPlayer p, String by) {
        of(p).proposeUseHeld(by, true);
        of(p).act(Kind.USE, BotInput::doItemUse);
    }

    /** 按住右键：itemUseCooldown（每次 doItemUse 设 4）归零且没在用物品时自动再用一次；每 tick 要继续按住就重调 */
    public static void holdUse(ServerPlayer p) {
        proposeHoldUse(p, null);
    }

    public static void proposeHoldUse(ServerPlayer p, String by) {
        of(p).proposeUseHeld(by, true);
    }

    /** Rechecked in the native input phase, after selection keys and before any use packet. */
    private static boolean idleShieldSafe(ServerPlayer p) {
        return InputSnapshotFacts.idleShieldHands(p) && !of(p).mining.breaking()
                && (p.isUsingItem() || crosshair(p).getType() == HitResult.Type.MISS);
    }

    public static void holdIdleShield(ServerPlayer p) {
        var in = of(p);
        in.proposeUseHeld("idleShield", true);
        in.act(Kind.KEY, q -> { if (!idleShieldSafe(q)) in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "idleShield"); });
        // Suppress the unguarded initial-use path even if the ray or inventory changed after planning.
        in.act(Kind.USE, q -> { if (in.useHeld && idleShieldSafe(q)) doItemUse(q); });
    }

    /** 坚守原地时不用的物品（会让脚离开站点的）：珍珠、烟花、风弹、紫颂果、方块 */
    public static boolean standBlocks(ItemStack s) {
        return s.is(net.minecraft.world.item.Items.ENDER_PEARL) || ItemCaps.firework(s) || s.is(net.minecraft.world.item.Items.WIND_CHARGE)
                || s.is(net.minecraft.world.item.Items.CHORUS_FRUIT) || s.getItem() instanceof net.minecraft.world.item.BlockItem;
    }

    /**
     * 照 1.21.11 MinecraftClient.doItemUse：在挖方块就什么都不做（也不设 itemUseCooldown）；否则每只手依次试
     * 准星上的实体（interactAt，不接受再 interact）→ 准星上的方块 → 手上的物品，SUCCESS 就停，方块返回 FAIL 也停。
     * 结果取服务端那次处理的；挥手照 SwingSource：CLIENT 是客户端发挥手包，SERVER 是服务端自己挥。
     * 船上按着移动键时客户端也直接返回，兵不坐船，没模拟。
     */
    private static void doItemUse(ServerPlayer q) {
        if (of(q).mining.breaking()) return;
        BotInput in = INPUTS.get(q.getUUID());
        if (in != null) in.useKey.used();
        ServerLevel w = q.level();
        HitResult hit = inputCrosshair(q);
        boolean refused = false;
        for (InteractionHand h : InteractionHand.values()) {
            ItemStack s = q.getItemInHand(h);
            if (q.isFallFlying() && ItemCaps.firework(s) && !ItemCaps.flightFirework(s)) continue;
            if (in != null && in.standLock && standBlocks(s)) continue;
            if (!s.isItemEnabled(w.enabledFeatures())) return;
            if (hit instanceof EntityHitResult eh) {
                Entity e = eh.getEntity();
                if (!w.getWorldBorder().isWithinBounds(e.blockPosition())) return;
                if (!e.isRemoved() && q.isWithinEntityInteractionRange(seenBox(q, e), 0)) {
                    InteractionResult r = in.packets.interact(q, () -> q.connection.handleInteract(
                            ServerboundInteractPacket.createInteractionPacket(e, q.isShiftKeyDown(), h, eh.getLocation().subtract(clientPosition(q, e)))));
                    if (!r.consumesAction()) r = in.packets.interact(q, () -> q.connection.handleInteract(
                            ServerboundInteractPacket.createInteractionPacket(e, q.isShiftKeyDown(), h)));
                    if (r instanceof InteractionResult.Success ok) {
                        swing(q, h, ok);
                        return;
                    }
                }
            } else if (hit instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK) {
                if (s.getItem() instanceof net.minecraft.world.item.BlockItem && !host.placeAllowed(q)) continue;
                if (!w.getWorldBorder().isWithinBounds(bh.getBlockPos())) return;
                InteractionResult r = in.packets.interact(q, () -> q.connection.handleUseItemOn(
                        new ServerboundUseItemOnPacket(h, bh, in.packets.nextSequence())));
                if (r instanceof InteractionResult.Success ok) {
                    in.lastBlockUse = bh.getBlockPos().asLong();
                    in.lastBlockUseAt = w.getServer().getTickCount();
                    swing(q, h, ok);
                    return;
                }
                if (r instanceof InteractionResult.Fail) return;
            }
            if (!host.splashAllowed(q, s)) { refused = true; continue; }
            if (!s.isEmpty() && !q.isSpectator()
                    && in.packets.interact(q, () -> q.connection.handleUseItem(
                            new ServerboundUseItemPacket(h, in.packets.nextSequence(), q.getYRot(), q.getXRot()))) instanceof InteractionResult.Success ok) {
                swing(q, h, ok);
                return;
            }
        }
        if (in != null) in.splashRefused = refused;
    }

    private static Vec3 clientPosition(ServerPlayer player, Entity entity) {
        AABB seen = seenBox(player, entity), actual = entity.getBoundingBox();
        return entity.position().add(seen.minX - actual.minX, seen.minY - actual.minY, seen.minZ - actual.minZ);
    }

    private static void swing(ServerPlayer q, InteractionHand h, InteractionResult.Success ok) {
        if (ok.swingSource() == InteractionResult.SwingSource.NONE) return;
        BotInput in = INPUTS.get(q.getUUID());
        if (in != null) in.report.swung = true;
        // 客户端挥手包到服务端走 swingHand(Hand)，会重置攻击冷却；服务端自己挥手不会
        if (ok.swingSource() == InteractionResult.SwingSource.CLIENT) q.connection.handleAnimate(new ServerboundSwingPacket(h));
    }

    boolean inventoryActionQueued() {
        for (Action action : actions) if (action.kind == Kind.INVENTORY) return true;
        return false;
    }

    /** 调试：等着执行的事务因为反射接管 / 装备托管这一 tick 不做时打过一行的那笔（同一笔只打一次） */
    private Object txnHeldLogged;

    /** 调试（[txn]）：本 tick HEAD 里玩家背包事务的去向：被反射接管 / 装备托管挡着、或这一 tick 结束了（结果） */
    private static void txnDebug(ServerPlayer p, BotInput in, io.github.noncontextual.playerecho.brain.core.InvTxn t, boolean allowed,
            io.github.noncontextual.playerecho.brain.control.InvTxnRunner.Tick played) {
        if (!allowed && !t.finished() && t.menu() == io.github.noncontextual.playerecho.brain.core.InvTxn.Menu.PLAYER && in.txnHeldLogged != t) {
            in.txnHeldLogged = t;
            ModLog.LOG.info("[txn] {} heldBack {} netActive={} escrow={}", p.getName().getString(), t, in.netActive, host.equipmentHeld(p));
        }
        if (t.finished())
            ModLog.LOG.info("[txn] {} end {} result={} opened={} closed={} menu={} cursor={} selected={}", p.getName().getString(), t, t.result(),
                    played.opened(), played.closed(), InventoryTxnHands.menuName(p), p.containerMenu.getCarried(), p.getInventory().getSelectedSlot());
    }

    /** 每兵 inv.stepGap（S2-6 节奏，档 3 = 0）；不是本 mod 的兵为 0 */
    private static int stepGap(ServerPlayer p) {
        if (of(p).stepGapForTests >= 0) return of(p).stepGapForTests;
        var unit = host.unit(p);
        return unit == null ? 0 : (int) Math.max(0, Math.round(unit.inputHabits().required("inv.stepGap")));
    }

    /** 当前菜单不是玩家背包、也不是本兵自己的补给盒：误开的界面（S2-3 / S2-6） */
    private static boolean strayMenu(ServerPlayer p) {
        if (p.containerMenu == p.inventoryMenu) return false;
        var unit = host.unit(p);
        return unit != null && !unit.ownsSupplyMenu(p);
    }

    void closeInventoryMenu(ServerPlayer p) {
        p.connection.handleContainerClose(new ServerboundContainerClosePacket(p.containerMenu.containerId));
        screen.txnClosed();
        missLock = 10000;
    }

    /** 松开右键（原版松手：先落下"按着"的状态，再发 RELEASE_USE_ITEM；不落状态的话按住自动重复还会再按一次） */
    public static void stopUsing(ServerPlayer p) {
        proposeStopUse(p, null);
    }

    public static void proposeStopUse(ServerPlayer p, String by) {
        of(p).proposeUseHeld(by, false);
        of(p).act(Kind.STOP_USE, q -> {
            if (q.isUsingItem()) of(q).packets.action(q, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN);
        });
    }

    /** 右键准星对着的方块面（放方块）：和 use 一样是一次 doItemUse，只是调用方的意图不同（影子比对里是单击，不是按住） */
    public static void useOnBlock(ServerPlayer p) {
        proposeUseOnBlock(p, null);
    }

    public static void proposeUseOnBlock(ServerPlayer p, String by) {
        of(p).proposeUseHeld(by, true);
        of(p).act(Kind.USE_ON_BLOCK, BotInput::doItemUse);
    }

    /** 本意就是右键开准星下这个方块（补给盒 OPEN、开门）：同 useOnBlock，但容器守卫不替它按潜行（S2-3） */
    public static void openBlock(ServerPlayer p) {
        proposeOpenBlock(p, null);
    }

    public static void proposeOpenBlock(ServerPlayer p, String by) {
        BotInput in = of(p);
        proposeUseOnBlock(p, by);
        in.openUse = in.actions.getLast();
    }

    /**
     * 容器守卫（first_principles_1104 S2-3，A12）：这个方块右键会被它自己吃掉（MenuGuard）或在本兵的意外界面屏蔽期内。
     * 不是本 mod 的兵（真人旁路）不管
     */
    private static boolean menuGuarded(ServerPlayer p, BotInput in, BlockPos pos, long now) {
        return host.unit(p) != null && (MenuGuard.banned(p, pos, now) || MenuGuard.interactive(p.level(), pos));
    }

    /** 感知用（Snapshot.self.crosshairInteractive）：此刻准星在方块触及内落在受守卫的方块上；只射方块，不扫实体 */
    public static boolean crosshairInteractive(ServerPlayer p) {
        return io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(p, p.blockInteractionRange(), false) instanceof BlockHitResult hit
                && crosshairInteractive(p, hit);
    }

    static boolean crosshairInteractive(ServerPlayer p, BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        BotInput in = INPUTS.get(p.getUUID());
        return in != null && menuGuarded(p, in, hit.getBlockPos(), p.level().getServer().getTickCount());
    }

    /**
     * 左键被锁着（原版关界面后 attackCooldown = 10000，按住左键时不会清，松开一 tick 才清；挖完 / 打空后的 10 tick 也在这里）：
     * 想按住左键挖的调用方这一 tick 先松开，下一 tick 再按（4r 换镐关背包后一直按着，挖不动，0.7.2 ac_dig_*）
     */
    public static boolean attackLocked(ServerPlayer p) {
        return of(p).missLock > 100;
    }

    /** Navigator supplies only a held mouse key; pick, selected tool and progress are evaluated at input time. */
    public static void holdAttack(ServerPlayer p) {
        proposeHoldAttack(p, null);
    }

    /** 左键按住（挖）提议：动作队列里按当时的准星执行；source 只作诊断，物品来源追踪照旧取调用处 */
    public static void proposeHoldAttack(ServerPlayer p, String source) {
        String by = observer.itemSource();
        of(p).act(Kind.BLOCK, q -> {
            BotInput in = of(q);
            if (q.getMainHandItem().has(DataComponents.PIERCING_WEAPON)) return;
            // 坚守原地在站点上不挖（作者 11-08，同 standLock 的不走不飞）；「地形破坏」不允许也不挖
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-hold] {} t{} lock={} dig={} xh={} main={}", q.getName().getString(), q.level().getServer().getTickCount(), in.standLock, host.digAllowed(q), inputCrosshair(q) instanceof net.minecraft.world.phys.BlockHitResult bq ? bq.getBlockPos().toShortString() : "-", q.getMainHandItem().getItem());
            if (in.standLock || !host.digAllowed(q)) { in.mining.cancel(q, in.packets); return; }
            miningSource = by;
            try {
                if (in.mining.update(q, inputCrosshair(q), in.packets)) swing(q);
            } finally {
                miningSource = null;
            }
        });
    }

    /** 当前朝向的准星正落在 target 上（动作在转头之前执行，所以这就是下一 tick 出手时的准星） */
    public static boolean aimsAt(ServerPlayer p, Entity target) {
        return owns(crosshair(p), target);
    }

    /** aimsAt 的判据拆出来：准星结果 hit 落在 target（按 Crosshair.hitOwner 归属）上 */
    public static boolean owns(HitResult hit, Entity target) {
        return hit instanceof EntityHitResult eh && Crosshair.hitOwner(eh.getEntity()) == target;
    }

    /**
     * 准星结果 hit 停在一格可先清除的方块（{@link #clearTicks}：草 / 花 / 持剑时的蛛网）上，视线越过它、在实体触及内落在 target 画出来的碰撞箱上：原版左键先打到这一格
     * （作者 11-19「先把草劈掉再打」「敌人躲在两格的蜘蛛网里，要会用剑剪掉其中一格，然后砍」）。返回清掉它要几 tick，没有为 0。
     * 只读已算好的准星结果、一次方块状态与 target 的碰撞箱，不另做方块射线
     */
    public static int clearBefore(ServerPlayer p, HitResult hit, Entity target) {
        if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) return 0;
        int ticks = clearTicks(p, b.getBlockPos());
        if (ticks <= 0) return 0;
        // 已经按住在剪这一格：接着剪，不再要求射线越过它落到人身上（瞄点跟着人晃，射线擦着碰撞箱边断一 tick，松手进度就清零）
        BotInput in = INPUTS.get(p.getUUID());
        if (in != null && in.mining.breakingAt(b.getBlockPos())) return ticks;
        Vec3 eye = p.getEyePosition(1f), end = eye.add(p.getViewVector(1f).scale(p.entityInteractionRange()));
        for (AABB box : CROSSHAIR.hitBoxes(p, target)) if (box.contains(eye) || box.clip(eye, end).isPresent()) return ticks;
        return 0;
    }

    /** 草花一下清掉；蛛网按当前主手和姿态判断，落地后重评。换工具仍由近战技能决定。 */
    public static int clearTicks(ServerPlayer p, BlockPos at) {
        net.minecraft.world.level.Level w = p.level();
        net.minecraft.world.level.BlockGetter v = io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker() ? io.github.noncontextual.playerecho.brain.mt.ChunkView.of(w) : w;
        net.minecraft.world.level.block.state.BlockState s = v.getBlockState(at);
        if (McBlockGrid.cuttable(s)) return 1;
        if (!s.is(net.minecraft.world.level.block.Blocks.COBWEB) || p.isCreative()) return 0;
        BotInput in = INPUTS.get(p.getUUID());
        if (in != null && in.standLock || !host.digAllowed(p)) return 0;
        int ticks = io.github.noncontextual.playerecho.brain.control.nav.BreakSpeed.holdTicks(s.getDestroyProgress(p, v, at));
        return ticks <= io.github.noncontextual.playerecho.brain.core.WebView.QUICK_TICKS ? ticks : 0;
    }

    /** 左键一下就劈掉的植物（高草、矮草、花、蕨、枯灌木……）：PlantBlock、硬度 0、不挡路、不含水；原版生存模式 START_DESTROY_BLOCK 当场破坏 */
    static boolean cuttable(net.minecraft.world.level.Level w, BlockPos at) {
        return McBlockGrid.cuttable(io.github.noncontextual.playerecho.brain.core.MtGuard.onWorker()
                ? io.github.noncontextual.playerecho.brain.mt.ChunkView.of(w).getBlockState(at) : w.getBlockState(at));
    }


    /** S5（snapshot_on_demand.md）：同一次建快照里同一个兵的 crosshair(p) 只算一次（-Dplayerecho.snapXhairOnce，默认开） */
    /** 调试开关：false = 准星按实体当前碰撞箱判定（B1a 之前的写法，对照用；/playerecho dev seenbox） */
    public static boolean seenHitboxes = true;

    private static final Crosshair CROSSHAIR = new Crosshair(p -> active(p) != null && seenHitboxes, (player, eye, end, maxSq, reach) -> host.traceCrosshair(player, eye, end, maxSq, reach));

    public static final boolean XHAIR_ONCE = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.snapXhairOnce"));

    /** 当前物品的客户端准星；点击用 inputCrosshair 保存的切格前结果（docs/SKILLS.md §2.1）。 */
    public static HitResult crosshair(ServerPlayer p) {
        return crosshair(p, p.getActiveItem().get(DataComponents.ATTACK_RANGE));
    }

    public static HitResult crosshairFromOutline(ServerPlayer p, BlockHitResult blockDraft) {
        return CROSSHAIR.pick(p, p.getActiveItem().get(DataComponents.ATTACK_RANGE), blockDraft);
    }

    private static HitResult inputCrosshair(ServerPlayer p) {
        BotInput in = INPUTS.get(p.getUUID());
        return in != null && in.handlingInputs && in.tickCrosshair != null ? in.tickCrosshair : crosshair(p);
    }

    private static HitResult crosshair(ServerPlayer p, AttackRange range) {
        return CROSSHAIR.pick(p, range);
    }

    public static boolean aimsAt(ServerPlayer p, Entity target, Vec3 shift) {
        return CROSSHAIR.aimsAt(p, target, shift);
    }

    public static Crosshair.ReachRead prepareReach(ServerPlayer p, LivingEntity target, double reach) {
        return CROSSHAIR.prepareReach(p, target, reach);
    }

    public static boolean inReachSeen(ServerPlayer p, Entity target, double reach) {
        return CROSSHAIR.inReachSeen(p, target, reach);
    }

    public static boolean seenBoxQuiet(ServerPlayer p, Entity e) {
        return CROSSHAIR.seenBoxQuiet(p, e);
    }

    public static AABB seenBox(ServerPlayer p, Entity e) {
        return CROSSHAIR.seenBox(p, e);
    }

    /**
     * 左键通过客户端门槛后，穿刺武器走 STAB；普通攻击用本 tick 的准星，点空设 attackCooldown = 10。随后发挥手包：
     * 服务端 onHandSwing → ServerPlayerEntity.swingHand(Hand) 会 resetTicksSince，所以点空也会清掉服务端攻击冷却。
     */
    public static void click(ServerPlayer p) {
        click(p, null);
    }

    /** flickAt ≠ null：准星按看向 flickAt 的朝向判定（attackFlick），审计器的朝向检查用同一朝向 */
    public static void click(ServerPlayer p, Vec3 flickAt) {
        BotInput self = INPUTS.get(p.getUUID());
        if (!canClick(p, self)) return;
        var piercing = p.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
        if (piercing != null && !p.isSpectator()) {
            // onPlayerAction(STAB)，随后 onHandSwing；刺击不使用准星，也不走普通 attack。
            of(p).packets.action(p, ServerboundPlayerActionPacket.Action.STAB, BlockPos.ZERO, Direction.DOWN);
            if (self != null) self.sprinting.serverIs(p.isSprinting());
            swing(p);
            return;
        }
        float[] flick = flickAt == null ? null : rotationTo(p, flickAt);
        AttackRange range = self != null && self.handlingInputs ? self.tickAttackRange
                : p.getActiveItem().get(DataComponents.ATTACK_RANGE);
        HitResult hit = flick == null ? inputCrosshair(p) : crosshairAt(p, flick[0], flick[1], range);
        if (self != null) self.audit.attackHit = hit;
        DebugStats dbg = InputSession.stats && INPUTS.containsKey(p.getUUID()) ? INPUTS.get(p.getUUID()).dbg : null;
        if (hit instanceof EntityHitResult eh) {
            Entity e = eh.getEntity();
            LivingEntity le = e instanceof LivingEntity l ? l : null;
            float hp = le == null ? 0 : le.getHealth() + le.getAbsorptionAmount();
            boolean blocking = le != null && le.isBlocking();
            if (dbg != null) dbg.beforeAttack(p, e);
            if (flick != null) {
                observer.flick(p, e);
                if (self != null) {
                    self.lastFlickSprint = p.isSprinting() && p.getAttackStrengthScale(0.5f) > 0.9f;
                    self.flicks++;
                    self.lastFlickTick = p.level().getServer().getTickCount();
                }
            }
            observer.criticalAttack(p, e, self != null ? self.srcItem : "-");
            boolean sprintHit = observer.beforeAttack(p, e);
            BotInput in = INPUTS.get(p.getUUID());
            if (in != null) {
                in.report.hitEntity = true;
                in.report.hitId = e.getId();
            }
            // 客户端本地也跑一遍 PlayerEntity.attack：目标在客户端 clientDamage 为真（别的玩家在客户端是 OtherClientPlayerEntity）时
            // knockbackTarget，强度 = 击退属性 / 2（客户端世界不算附魔）+ 疾跑且蓄力 > 0.9 时 0.5，> 0 就自身水平速度 ×0.6、清自己的疾跑
            boolean clientDamage = e instanceof Player || e.hurtClient(p.damageSources().playerAttack(p));
            boolean sprinting = in != null ? in.sprinting.client() : p.isSprinting();
            boolean clientKb = clientDamage && (p.getAttributeValue(Attributes.ATTACK_KNOCKBACK) > 0
                    || sprinting && p.getAttackStrengthScale(0.5f) > 0.9f);
            if (in != null) clientAttacker = p;
            // 客户端按插值碰撞箱判中、发出攻击包；服务端 onPlayerInteractEntity 用真实碰撞箱验距离（触及 + 3.0），不过就丢弃，等于打空
            try {
                p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(e, p.isShiftKeyDown()));
            } finally {
                clientAttacker = null;
            }
            if (in != null) {
                // 与重锤 postHit 的反弹（只改竖直速度）可交换，放在 attack 之后
                if (clientKb) p.setDeltaMovement(p.getDeltaMovement().multiply(0.6, 1, 0.6));
                in.sprinting.clientHit(clientDamage, clientKb);
                in.sprinting.serverIs(p.isSprinting());
            }
            if (dbg != null && le != null) dbg.afterAttack(le, hp, blocking);
            observer.afterAttack(p, sprintHit);
        } else if (hit.getType() == HitResult.Type.MISS) {
            BotInput in = INPUTS.get(p.getUUID());
            if (in != null && !p.isCreative()) in.missLock = 10;
            if (dbg != null) dbg.whiff++;
        } else {
            // 挡在准星上的草 / 花照原版一下劈掉（作者 11-19）：不算地形破坏，坚守原地与「地形破坏」关着也劈
            if (hit instanceof BlockHitResult block && (!of(p).standLock && host.digAllowed(p) || cuttable(p.level(), block.getBlockPos())))
                of(p).mining.start(p, block, of(p).packets);
            if (dbg != null) dbg.blockHit++;
        }
        if (self != null) self.audit.attackHit = null;
        if (!p.isSpectator()) swing(p);
    }

    private static boolean canClick(ServerPlayer p, BotInput in) {
        ItemStack stack = p.getMainHandItem();
        return !p.isUsingItem() && (in == null || in.missLock == 0)
                && !(p.isPassenger() && (in != null ? in.forward != 0 || in.strafe != 0
                : p.getLastClientInput().forward() || p.getLastClientInput().backward() || p.getLastClientInput().left() || p.getLastClientInput().right()))
                && stack.isItemEnabled(p.level().enabledFeatures()) && !p.cannotAttackWithItem(stack, 0);
    }

    /** 服务端 knockbackTarget 对攻击方的 ×0.6 减速真人客户端收不到：兵左键出手时拦掉，由 click 按客户端规则补 */
    public static boolean clientSideSlowdown(Player self) {
        return self == clientAttacker;
    }

    /** 客户端挥手发 HandSwingC2SPacket，服务端 onHandSwing 调 swingHand(Hand)：广播动画并重置攻击冷却 */
    static void swing(ServerPlayer p) {
        BotInput in = INPUTS.get(p.getUUID());
        if (in != null) in.report.swung = true;
        observer.swing(p);
        p.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }

    /** Native enchantment callback; exposes only the player's own applied impulse. */
    public static void vanillaLunge(Entity entity,double magnitude){
        if(entity instanceof ServerPlayer player){BotInput in=active(player);if(in!=null)in.report.lungeImpulse+=magnitude;}
    }

    /** 照 ServerPlayNetworkHandler.onUpdateSelectedSlot */
    /** 换下手里这把弓去哪一格：先挑放着别的东西的格，没有就挑旁边一格 */
    static int otherSlot(ServerPlayer p) {
        var inv = p.getInventory();
        int cur = inv.getSelectedSlot();
        for (int i = 1; i < 9; i++) {
            int k = (cur + i) % 9;
            if (!inv.getItem(k).isEmpty() && !ItemStack.isSameItem(inv.getItem(k), inv.getItem(cur))) return k;
        }
        return (cur + 1) % 9;
    }

    public static void selectSlot(ServerPlayer p, int slot) {
        if (p.getInventory().getSelectedSlot() != slot) p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(slot));
    }

    private static void swapHands(ServerPlayer p) {
        of(p).packets.action(p, ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN);
    }

    /** Q / Ctrl-Q, processed with the other hotbar keys before mouse input. */
    public static void dropSelected(ServerPlayer p, boolean all) {
        of(p).act(Kind.KEY, q -> of(q).packets.action(q, all ? ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                : ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN));
    }

    // ---------------- 输入层：playerTick HEAD / TAIL ----------------

    public static void beforeTick(ServerPlayer p) {
        BotInput in = active(p);
        if (in == null) return;
        long t = observer.startTiming();
        if (t != 0) in.parked = parked(in);
        // 注入点在 playerTick 的 try 里，异常会被包成 CrashException 让整个服务器崩溃；这里只丢掉这名兵的输入
        try {
            head(p, in);
        } catch (RuntimeException ex) {
            drop(p, in, ex);
        } finally {
            publishMotion(p, in);
            in.handlingInputs = false;
            in.tickCrosshair = null;
            in.tickAttackRange = null;
            in.audit.attackHit = null;
            if (t != 0 && in.parked) observer.timed(InputObserver.Phase.S_IN_IDLE, t, true);
        }
    }

    /** 画像（tick_profile.md §15 E）：这一 tick 大脑没给任何键、转头、动作、选格、换手、事务（待命 / 闲着站着的兵）；只在画像开着时算 */
    boolean parked;

    private static boolean parked(BotInput in) {
        return in.forward == 0 && in.strafe == 0 && !in.jump && !in.sneak && !in.sprint && !in.look && !in.useHeld && in.select < 0 && !in.swap
                && in.actions.isEmpty() && in.reissue.isEmpty() && !in.txns.busy();
    }

    private static void drop(ServerPlayer p, BotInput in, RuntimeException ex) {
        ModLog.LOG.error("{} 输入层出错，丢弃这名兵的输入", p.getName().getString(), ex);
        INPUTS.remove(p.getUUID());
        // 服务端标志停在客户端的 travel 值上，下次接管会把它当成服务端值
        endTravel(p, in);
    }

    private static void head(ServerPlayer p, BotInput in) {
        int now = beginHead(p, in);
        InventoryScreen.Phase phase = applyHeadActions(p, in, now);
        applyHeadMovement(p, in, now, phase);
    }

    private static int beginHead(ServerPlayer p, BotInput in) {
        var connection = (io.github.noncontextual.playerecho.mixin.ServerPlayNetworkHandlerAccessor) p.connection;
        // ClientPlayNetworkHandler.onPlayerPositionLook: acknowledge our own correction before new inputs.
        if (connection.fakesoldiers$pendingPosition() != null) {
            p.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(connection.fakesoldiers$teleportId()));
        }
        // 带锤指挥官的鞘翅兜底反射（end_campaign §2.9）：在大脑写完这一 tick 的按键之后、按键生效之前，需要时整 tick 接管
        in.netActive = false;
        if (host.equipmentHeld(p)) {
            // Keep native movement keys, but no reflection, inventory, left/right click or hand selection while naked.
            in.actions.clear(); in.screen.cancelRequests();
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "escrow");
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.HOTBAR, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "escrow");
            in.slotLock = 0; in.slotLockBand = Integer.MAX_VALUE; in.slotLockBy = null;
        } else {
            long te = observer.startTiming();
            movementReflexes.tickGlider(p, in);
            observer.timed(InputObserver.Phase.IN_ELYTRA, te, true);
            host.acknowledgeRoute(p, in);
        }
        if (!p.connection.hasClientLoaded() && p.isAlive() && !p.isChangingDimension()
                && p.level().hasChunkAt(p.blockPosition())) {
            p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        }
        in.tickAttackRange = p.getActiveItem().get(DataComponents.ATTACK_RANGE);
        // 无点击 / 右键时不射线；有输入时结果在切格、F 和界面动作之前固定。
        in.tickCrosshair = in.useHeld || !in.reissue.isEmpty() || in.actions.stream().anyMatch(a -> a.kind == Kind.CLICK || a.kind == Kind.BLOCK || a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK)
                ? crosshair(p, in.tickAttackRange) : null;
        in.handlingInputs = true;
        in.motion.begin(p);
        in.headWorld = p.level();
        if (Dbg.diag()) {
            long ta = observer.startTiming();
            observer.physicsHead(p, in);
            observer.timed(InputObserver.Phase.IN_AUDIT, ta, true);
        }
        int now = p.level().getServer().getTickCount();
        byte flags = p.getEntityData().get(EntityAccessor.fakesoldiers$flags());
        if (!in.sprintSynced || in.headTick != now - 1) {
            // 刚接管或接管断过：两边从服务端当前值开始
            in.sprinting.reset(p.isSprinting());
            in.sprintSynced = true;
        } else {
            // 服务端标志被包以外的代码改过（攻击、刺击、Staging）：照实记下，客户端标志不跟着变
            in.sprinting.serverIs(p.isSprinting());
            // 上一 tick 里标志字节变过：同步包在这一 tick 的输入处理之前到达，客户端疾跑标志被服务端值覆盖
            if (flags != in.flags) in.sprinting.trackerSync();
        }
        in.headTick = now;
        in.flags = flags;
        return now;
    }

    private static InventoryScreen.Phase applyHeadActions(ServerPlayer p, BotInput in, int now) {
        Snapshot.ActionReport rep = in.report;
        rep.reset();
        // MinecraftClient.tick：itemUseCooldown 先减 1；界面在按键处理前后开关
        in.useKey.tick();
        in.screen.observeContainer(p.containerMenu == p.inventoryMenu ? -1 : p.containerMenu.containerId);
        // 上一 tick 之后在输入层以外开出来的别人的界面（不是本兵右键误开的，那种在动作循环里当 tick 就关了）：开头当场关掉再接着做本 tick 的事
        if (strayMenu(p)) {
            InventoryInput.closeStray(p, in, now, null);
            in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "strayMenu");
            // Never click an unowned menu or reopen it with the previous frame's right-click.
            in.actions.removeIf(a -> a.kind == Kind.INVENTORY || a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK);
        }
        in.menuAtHead = p.containerMenu.containerId;
        // 背包事务（invTxn）：玩家背包事务在输入阶段开、点、关（stepGap = 0 时同一 tick 做完）；反射接管 / 装备托管的 tick 不做
        boolean txnAllowed = !in.netActive && !host.equipmentHeld(p);
        InventoryTxnHands hands = new InventoryTxnHands(p, in, host, in.menuAtHead);
        int gap = in.txns.busy() ? stepGap(p) : 0;
        boolean txnClosed = false;
        InventoryScreen.Phase ph;
        var playerTxn = in.txns.current();
        var played = txnAllowed && in.txns.pending(io.github.noncontextual.playerecho.brain.core.InvTxn.Menu.PLAYER)
                ? in.txns.step(hands, now, gap) : io.github.noncontextual.playerecho.brain.control.InvTxnRunner.Tick.NONE;
        if (played.opened() && played.closed()) ph = InventoryScreen.Phase.FLASH;
        else if (played.opened()) ph = InventoryScreen.Phase.OPENING;
        else if (played.closed()) {
            ph = InventoryScreen.Phase.CLOSED_JUST;
            txnClosed = true;
        } else if (played.openAtEnd()) ph = InventoryScreen.Phase.OPEN;
        else ph = in.screen.advance();
        if (played.ran()) in.txnTicks++;
        if (InputSession.debug && playerTxn != null) txnDebug(p, in, playerTxn, txnAllowed, played);
        if (played.closed() && playerTxn != null && playerTxn.finished() && playerTxn.result().done()) in.playerTxnsDone++;
        boolean acts = InventoryScreen.acts(ph);
        boolean acted = in.select >= 0 || in.swap || !in.actions.isEmpty();
        List<Action> todo = new ArrayList<>(in.actions);
        // 上一 tick 被误开界面挡下的右键（S2-6）：这一 tick 大脑没再发右键就照原样重发（容器守卫按潜行）
        List<Action> carried = new ArrayList<>();
        if (!in.reissue.isEmpty()) {
            if (todo.stream().noneMatch(a -> a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK)) carried.addAll(in.reissue);
            todo.addAll(carried);
            in.reissue.clear();
        }
        if (in.useHeld && !in.rightDown && todo.stream().noneMatch(a -> a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK)) {
            todo.add(new Action(Kind.USE, BotInput::doItemUse));
        }
        in.rightDown = acts && in.useHeld;
        in.actions.clear();
        // 容器守卫（S2-3）：这一 tick 会发出右键、意图不是"开这个方块"、准星落在受守卫的方块上 → 按住潜行（原版潜行右键跳过方块交互，物品照用）。
        // 潜行要等移动包（本 tick 动作之后才发）到了服务端才算数：没在潜行就先只按潜行，右键推迟到下一 tick
        Action open = in.openUse;
        in.openUse = null;
        boolean deferUse = false;
        // 规则本身在 use 原子（UseAtom.guard，atoms_framework §5 第 2 步），这里只执行
        var menuGuard = io.github.noncontextual.playerecho.brain.core.UseAtom.guard(
                acts && (todo.stream().anyMatch(a -> a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK) || in.useHeld && !p.isUsingItem()),
                todo.stream().anyMatch(a -> a == open),
                () -> in.tickCrosshair instanceof BlockHitResult gbh && gbh.getType() == HitResult.Type.BLOCK && menuGuarded(p, in, gbh.getBlockPos(), now),
                p.isShiftKeyDown());
        if (menuGuard != io.github.noncontextual.playerecho.brain.core.UseAtom.Guard.NONE) {
            in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "menuGuard");
            in.menuSneaks++;
            if (menuGuard == io.github.noncontextual.playerecho.brain.core.UseAtom.Guard.SNEAK_DEFER) {
                deferUse = true;
                in.menuDeferred++;
                in.rightDown = false;
                if (todo.removeIf(a -> a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK)) note(rep, Kind.USE, Snapshot.Outcome.DROPPED_OTHER);
                // 误触重发的右键等潜行生效再按，不丢（S2-6）
                in.reissue.addAll(carried);
            }
        }
        todo.sort(Comparator.comparingInt(a -> a.kind.rank()));
        // 界面里点格子发生在上一 tick 之后的帧里，先于这一 tick 的按键处理；关界面在点格子之后，照 onCloseHandledScreen 退回光标和合成格
        if (InventoryScreen.clicksSlots(ph)) {
            for (Action a : todo) if (a.kind == Kind.INVENTORY) a.run.accept(p);
        }
        if (ph == InventoryScreen.Phase.CLOSED_JUST && !txnClosed) {
            p.connection.handleContainerClose(new ServerboundContainerClosePacket(p.containerMenu.containerId));
            if (in.netActive) InventoryInput.reconcileRescueMenu(p);
            in.missLock = 10000;
        }
        in.srcItem = String.valueOf(SnapshotBuilder.id(p.getMainHandItem()));
        int selectedBeforeKeys = p.getInventory().getSelectedSlot();
        if (in.select >= 0 && InventoryScreen.selects(ph)) {
            selectSlot(p, in.select);
            rep.select = Snapshot.Outcome.EXECUTED;
        }
        if (in.swap && acts && !p.isSpectator()) HostFetch.of(p).observeTransaction(() -> swapHands(p));
        in.hotbar.observe(now, HotbarAudit.item(in.srcItem.equals("null") ? null : in.srcItem), HotbarAudit.item(SnapshotBuilder.id(p.getMainHandItem())),
                in.selectBy == null ? "?" : in.selectBy, p);
        if (acts) for (Action a : todo) if (a.kind == Kind.KEY) a.run.accept(p);
        // handleInputEvents 617: selection and F/Q may have stopped the active item already.
        boolean using = p.isUsingItem();
        boolean requestedDraw = acts && in.drawSlot == p.getInventory().getSelectedSlot() && in.drawItem != null
                && in.drawItem.equals(SnapshotBuilder.id(p.getMainHandItem()));
        if (requestedDraw && !in.drawFire) in.drawingItem = p.getMainHandItem();
        boolean managedDraw = using && p.getUsedItemHand() == InteractionHand.MAIN_HAND && !in.drawingItem.isEmpty()
                && p.getUseItem() == in.drawingItem;
        // 没人要的拉弓（P-121，12-03 定：不想射就换格子）：手里已经换掉了照原版停；还拿着弓就真切一格（原版换格即停用），
        // 切不了（锁格、开着界面）就接着拉着，不凭空收弓
        boolean stuckDraw = false;
        if (managedDraw && !requestedDraw) {
            if (p.getMainHandItem() != in.drawingItem) p.stopUsingItem();
            else if (in.slotLock == 0 && InventoryScreen.selects(ph) && !p.isSpectator()) selectSlot(p, otherSlot(p));
            using = p.isUsingItem();
            stuckDraw = using;
        }
        in.drawSlot = -1;
        // 切不了格就一直按着右键：松开等于放箭
        boolean keepDrawing = managedDraw && (requestedDraw && !in.drawFire || stuckDraw);
        if (keepDrawing) todo.removeIf(action -> action.kind == Kind.STOP_USE);
        in.audit.usingAtMouse = using;
        if (!keepDrawing && acts && using && !in.useHeld && todo.stream().noneMatch(a -> a.kind == Kind.STOP_USE)) {
            todo.addFirst(new Action(Kind.STOP_USE, q -> in.packets.action(q, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN)));
        }
        // 打开那一 tick：unpressAll 之后右键没按着，handleInputEvents 稍后 stopUsingItem
        if (!keepDrawing && (ph == InventoryScreen.Phase.OPENING || ph == InventoryScreen.Phase.FLASH) && p.isUsingItem()) in.packets.action(p, ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN);
        if (InputSession.stats) observer.headBeforeActions(p, InventoryScreen.moves(ph) && in.jump, in.jrJump, in.jrOutcome);
        in.jrJump = false;
        boolean held = false;
        for (Action a : todo) {
            if (a.kind == Kind.INVENTORY || a.kind == Kind.KEY) continue;
            if (!acts && a.kind != Kind.OTHER) {
                note(rep, a.kind, Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            if (a.kind == Kind.BLOCK) held = true;
            if (using && a.kind != Kind.STOP_USE && a.kind != Kind.OTHER) {
                if (InputSession.stats && a.kind == Kind.CLICK) in.dbg.swUsing++;
                note(rep, a.kind, Snapshot.Outcome.DROPPED_USING);
                continue;
            }
            if (in.missLock > 0 && (a.kind == Kind.CLICK || a.kind == Kind.BLOCK)) {
                if (InputSession.stats && a.kind == Kind.CLICK) in.dbg.swMiss++;
                note(rep, a.kind, Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            if (a.kind == Kind.CLICK && !canClick(p, in)) {
                note(rep, a.kind, Snapshot.Outcome.DROPPED_OTHER);
                continue;
            }
            in.splashRefused = false;
            a.run.accept(p);
            note(rep, a.kind, in.splashRefused ? Snapshot.Outcome.DROPPED_OTHER : Snapshot.Outcome.EXECUTED);
            // 这一下右键误开了别人的界面：当 tick 关掉，接着做本 tick 剩下的动作，这一下留到下一 tick 潜行重发（S2-6）
            // 显式"开这个方块"（openUse）不算误触：本意就是开，属于别人的界面照旧在下一 tick 开头关掉并记入屏蔽表
            if ((a.kind == Kind.USE || a.kind == Kind.USE_ON_BLOCK) && a != open && strayMenu(p)) InventoryInput.closeStray(p, in, now, a);
        }
        // 按下循环之后：按住右键的自动重复看此刻（按下处理完）是否在用物品
        if (acts && !deferUse && in.useKey.repeats(in.useHeld, p.isUsingItem())) {
            doItemUse(p);
            if (strayMenu(p)) InventoryInput.closeStray(p, in, now, new Action(Kind.USE, BotInput::doItemUse));
        }
        // 容器事务（补给盒"开→取→关"）：盒子由本 tick 的方块右键同步打开，紧接着在同一 tick 点完、关上
        if (txnAllowed && in.txns.pending(io.github.noncontextual.playerecho.brain.core.InvTxn.Menu.CONTAINER)) {
            var boxTxn = in.txns.current();
            var boxTick = in.txns.step(hands, now, gap);
            if (boxTick.ran()) in.txnTicks++;
            if (boxTick.closed() && boxTxn.finished() && boxTxn.result().done()) in.containerTxnsDone++;
        }
        var request = in.itemRequest;
        in.itemRequest = null;
        if (request != null && request.player() == p && now - request.tick() <= 1 && p.isAlive()) {
            boolean free = ph == InventoryScreen.Phase.CLOSED && !in.netActive && !host.equipmentHeld(p)
                    && !p.isSpectator() && !p.isUsingItem() && p.containerMenu == p.inventoryMenu
                    && p.containerMenu.getCarried().isEmpty() && in.slotLock == 0
                    && !in.txns.busy() && todo.isEmpty();
            request.run().accept(in.new ItemFrame(p, request.source(), free, selectedBeforeKeys));
        }
        in.miningHeld = held && acts;
        if (!held || !acts || p.isUsingItem() || in.missLock > 0 || in.standLock || !host.digAllowed(p)) in.mining.cancel(p, in.packets);
        if (p.getUseItem() != in.drawingItem) in.drawingItem = ItemStack.EMPTY;
        rep.selectedSlot = p.getInventory().getSelectedSlot();
        ItemStack main = p.getMainHandItem();
        rep.selectedItem = SnapshotBuilder.id(main);
        if (InputSession.stats) observer.headAfterActions(p, String.valueOf(rep.selectedItem));
        rep.useTicks = p.getTicksUsingItem();
        // handleInputEvents 末尾 handleBlockBreaking(左键按着)：没按着就把 attackCooldown 清零，之后 tick() 再减 1
        // 界面开着时不跑 handleInputEvents，关闭时重新锁上
        if (!acts || !held) in.missLock = 0;
        else if (in.missLock > 0) in.missLock--;
        if (Dbg.diag() && acted) observer.physicsItems(p, in, "动作后");
        if (Dbg.diag()) {
            observer.physicsArm(in);
            observer.physicsSprint(p, in);
        }
        return ph;
    }

    private static void applyHeadMovement(ServerPlayer p, BotInput in, int now, InventoryScreen.Phase ph) {
        long tEdge = observer.startTiming();
        boolean keys = InventoryScreen.moves(ph);
        if (keys && !in.netActive && in.prepareAirLook(p, now)) in.commitLook(p);
        boolean flightLookApplied=in.look&&InventoryScreen.looks(ph);
        if (flightLookApplied) {
            p.setYRot(in.yaw);
            p.setXRot(in.pitch);
        }
        // 界面开着时 Keyboard.onKey 不登记按下，打开时 unpressAll：移动、跳、潜行、疾跑键全松
        in.keysNow = keys;
        int fwd = keys ? in.forward : 0, str = keys ? in.strafe : 0;
        int cut = fwd > 0 ? 0 : in.walkStop ? 9 : 10;
        in.edgeDiag = !keys ? 1 : !p.onGround() ? 2 : 0;
        if (keys && p.onGround() && !p.isInWater() && !p.isPassenger()) EdgeYield.edgeSneak(p, in, fwd, str);
        // 离地 / 进水：点一下的习惯重新上膛，落到边上再点（空中不跑 edgeSneak，上一 tick 在边上的标记会一直留着）
        else in.edgeWas = false;
        // 转头有了速度（AimModel）：按键是对着转向前的目标朝向算的，实际走的方向可能偏开，前方危险就不按（B1b）
        in.guard.deferredDrop = false;
        if (in.aim != null && (fwd != 0 || str != 0)) {
            float rad = p.getYRot() * Mth.DEG_TO_RAD;
            double fx = -Mth.sin(rad), fz = Mth.cos(rad);
            in.fallLimit = in.approvedFall;
            boolean hazard;
            try {
                boolean checkedDrop = !InputGuard.OFF && in.descendDropPlan != null && in.descendDropPlan == in.guard.plan
                        && in.look && fwd == 1 && str == 0 && Math.abs(Mth.wrapDegrees(p.getYRot() - in.wantYaw)) < 30;
                hazard = InputHazard.hazardAhead(p, fwd * fx + str * fz, fwd * fz - str * fx, checkedDrop);
            } finally {
                in.fallLimit = 0;
            }
            // 跟路 WALK 步、只是当前朝向的前方危险而路径方向（目标偏航）安全：转到 WALK_ALIGN 内照常走，没到位本 tick 只转头、不算卡住（§2）；
            // 路径方向本身危险照旧松键
            boolean pathSafe = false;
            if (hazard && (in.pathWalk || STEER && in.walkAim) && in.look) {
                float wr = in.wantYaw * Mth.DEG_TO_RAD;
                double wx = -Mth.sin(wr), wz = Mth.cos(wr);
                in.fallLimit = in.approvedFall;
                try {
                    pathSafe = !InputHazard.hazardAhead(p, fwd * wx + str * wz, fwd * wz - str * wx);
                } finally {
                    in.fallLimit = 0;
                }
            }
            // 跟路步、朝向偏出 WALK_ALIGN、沿当前朝向前面是路上没有的 ≥ 2 格落差（没到摔伤，hazardAhead 不拦）而路径方向没有：同样只转头。
            // AimModel 转得慢时按着 W 沿旧朝向走，会从 3 格宽台阶侧面走下去（fix/d1-exec，ac_d1_stair3_b t=159–168：偏 90° 疾跑出东沿）
            if (!hazard && (in.pathWalk || STEER && in.walkAim) && in.look && !io.github.noncontextual.playerecho.brain.control.nav.PathFollow.aligned(p.getYRot(), in.wantYaw, WALK_ALIGN) && p.onGround()) {
                float wr = in.wantYaw * Mth.DEG_TO_RAD;
                double wx = -Mth.sin(wr), wz = Mth.cos(wr);
                double ax = fwd * fx + str * fz, az = fwd * fz - str * fx, al = Math.hypot(ax, az), bx = fwd * wx + str * wz, bz = fwd * wz - str * wx, bl = Math.hypot(bx, bz);
                int y = Mth.floor(p.getY() + 0.01);
                var g = EdgeYield.probeGrid(p);
                try {
                    // 改 WASD 时（STEER）落差 ≥ 1 格就算：沿旧朝向从第一级台阶侧面走下去也是偏（ac_d1_stair3 残留）；路径方向同样有 1 格落差（台阶下行）时照走。
                    // 不改 WASD 时落差 ≥ 2 格（maxFall 传 1）
                    // 路径方向是 1 格下行、旧朝向前面却是 ≥ 2 格落差（下台阶时朝向还偏着、沿台阶这一级的侧面走出去）：落差更深的那边同样只转头（11-21 o11/reds ac_d1_stair3_c 盐 6 t=103–119：
                    // 在第 2 级要回第 1 级，朝向偏 50–70° 疾跑出西沿，3 → 1）
                    int mf = STEER ? 0 : 1;
                    pathSafe = al > 1e-6 && bl > 1e-6
                            && (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), ax / al, az / al, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, mf, mf)
                                && !io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), bx / bl, bz / bl, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, mf, mf)
                            || STEER && io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), ax / al, az / al, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 1, 1)
                                && !io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), bx / bl, bz / bl, io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 1, 1));
                } finally {
                    if (Lean.INPUT) g.memoClose();
                }
                hazard = pathSafe;
            }
            if (pathSafe && io.github.noncontextual.playerecho.brain.control.nav.PathFollow.aligned(p.getYRot(), in.wantYaw, WALK_ALIGN)) hazard = false;
            else if (pathSafe) {
                in.alignHold = p.level().getServer().getTickCount();
                // 转头没到位：按当前朝向换算出最接近路径方向的 WASD 组合（不是只按 W），那个方向前面没有落差 / 危险就照它走（O11 M6，ac_d1_stair3 残留）
                int k = STEER ? steerKeys(p, in, fwd, str) : -1;
                if (k >= 0) {
                    fwd = k / 3 - 1;
                    str = k % 3 - 1;
                    hazard = false;
                    in.steers++;
                }
            }
            if (hazard) {
                if (InputSession.debug) ModLog.LOG.info("[aim] {} keys held back: hazard along the faced direction yaw={}{}", p.getName().getString(), p.getYRot(), pathSafe ? " (turning)" : "");
                if (fwd > 0) cut = 1;
                fwd = 0;
                str = 0;
            }
        }
        // 搭方块时不挤人（AC-BRIDGE-13）：自己在搭就记下；没在搭、这一 tick 要朝一名正在搭的自己人走、离它不到自己的让位间距 → 不按移动键
        long nowTick = p.level().getServer().getTickCount();
        // 只算搭路（搭路 / 搭路越边）：垫高的柱子列本来按阵位错开、两两不共边（AC-BRIDGE-4），相邻柱子的兵互相让会都垫不上去
        //（0.8.1 首版算上垫高跳，AC-BRIDGE-6 只上去 2 / 5）；垫高跳的挤人由起跳闸（LedgeGuard.jumpGate 的垫高一条）管
        if (in.bridgeRun || in.bridgeEdge) EdgeYield.anyBuildAt = Math.max(EdgeYield.anyBuildAt, in.buildAt = nowTick);
        // 连续让了 YIELD_MAX tick 还没让开（对方一直在搭、或两边都在等）就放行 YIELD_REST tick：柱顶上一名在搭上去格、旁边一名要进自己的格时，
        // 一直让会让后者永远到不了（0.8.1 首版 AC-BRIDGE-6 只上去 3 / 5）
        // 自己在搭 / 在垫高这一步（含走向柱列）不让：让位是执行器之间的礼让，看执行器自己的记录，不看安全意图（走向柱列那一 tick 是 FREE）
        boolean building = in.leg == LedgeGuard.Leg.EDGE_WORK || in.pillarJump;
        boolean yielding = nowTick >= in.yieldRestUntil && !building
                && !(in.leap && !p.onGround()) && (fwd != 0 || str != 0)
                && EdgeYield.yieldToBuilder(p, fwd, str, nowTick);
        in.yieldDiag = fwd == 0 && str == 0 ? 0 : yielding ? 1 : nowTick < in.yieldRestUntil ? 2 : building ? 3 : 4;
        if (yielding) {
            if (fwd > 0) cut = 2;
            fwd = 0;
            str = 0;
            // 让掉助跑也要让掉起跳；已经升空的跳坑不能中途断掉前进。
            if (in.leap) {
                in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "yield");
                in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "yield");
            }
            in.buildYield++;
            boolean groundedLeap = in.leap && p.onGround();
            if (EdgeYield.yieldReleases(++in.yieldRun, groundedLeap)) {
                in.yieldRestUntil = nowTick + YIELD_REST;
                in.yieldRun = 0;
            } else if (groundedLeap) in.yieldRun = Math.min(in.yieldRun, YIELD_MAX + 1);
        } else if (fwd != 0 || str != 0) in.yieldRun = 0;
        // 身体扫掠（AC-IDLE-11）：按这组键 1 tick 再滑到停，碰撞箱会擦进危险格就换一组不擦的键（只在地面上；跳坑冲刺不管）
        if (keys && p.onGround() && !in.leap && !p.isPassenger() && !p.isInWater()
                && (fwd != 0 || str != 0 || p.getDeltaMovement().horizontalDistanceSqr() > 1e-4)) {
            int k = InputHazard.sweepKeys(p, in, fwd, str);
            int f2 = io.github.noncontextual.playerecho.brain.control.nav.BodySweep.forward(k), s2 = io.github.noncontextual.playerecho.brain.control.nav.BodySweep.strafe(k);
            if (f2 != fwd || s2 != str) {
                in.sweeps++;
                if (InputSession.debug) ModLog.LOG.info("[sweep] {} keys {}/{} -> {}/{} at {}", p.getName().getString(), fwd, str, f2, s2, p.position());
                if (fwd > 0 && f2 <= 0) cut = 3;
                fwd = f2;
                str = s2;
            }
        }
        boolean jump = keys && in.jump, sneak = keys && in.sneak, sprintKey = keys && in.sprint;
        // 带方向的跳过对齐闸（KeyArbiter.gate）：按这一 tick 已转到的朝向、当前速度
        // 起跳闸按原版运动模拟（JumpSim，三档速度都落在要去的格上才跳）；模拟只在真有一个带方向的着地跳待放行时才跑。
        // 跳坑（leap）不过：它的起跳点由 SprintJump.gap4 规划、落点由 LedgeGuard.leapSafe 核，4 格坑的 0.85 档本来就跳不过（ac_d1_gap4_mid / far）
        final int jf = fwd, js = str;
        final boolean jsp = sprintKey, jsn = sneak;
        jump = in.arb.gate(jump, p.onGround(), p.getDeltaMovement().x, p.getDeltaMovement().z, p.horizontalCollision,
                !in.leap ? (rx, ry, rz) -> jumpVerdict(p, in, jf, js, jsp, jsn, rx, ry, rz) : null);
        if (keys && in.standLock && (fwd != 0 || str != 0 || sprintKey)) {
            if (fwd > 0) cut = 4;
            fwd = 0;
            str = 0;
            sprintKey = false;
            in.standHolds++;
        }
        // 靠边姿态与起跳闸（LedgeGuard，docs/design/ledge_guard.md）：后果检查之前定潜行与跳，后果检查按这组键推演。
        // safeSneak = 这一 tick 为保命按的潜行，只有一个来源变量：挂边 / 被挤（posture）与跳坑没过核对停在坑边（STOP）同一条规则，和仪态的取舍也只在下面一处
        boolean safeSneak = false;
        in.ledge.legNow = in.leg;
        if (keys && !in.netActive) {
            safeSneak = LedgeGuard.posture(p, in, fwd, str, jump);
            sneak |= safeSneak;
            int verdict = LedgeGuard.jumpGate(p, in, fwd, str, jump, sprintKey, sneak);
            if (verdict != LedgeGuard.PASS) {
                LedgeGuard.held(in);
                jump = false;
                // 跳坑起跳没过核对：不跳也不往坑里冲，停在边上（潜行着，带着助跑的冲势不按潜行会滑进坑里）等下一 tick 再核对 / 路径重找
                if (verdict == LedgeGuard.STOP) {
                    if (fwd > 0) cut = 5;
                    fwd = str = 0;
                    sprintKey = false;
                    sneak = safeSneak = true;
                }
            }
        }
        observer.timed(InputObserver.Phase.IN_EDGE, tEdge, true);
        // 输入层的后果检查（end_campaign §2.0）：按这一帧的键推演到落地，会掉进虚空 / 摔伤 / 碰进危险格就依次去掉跳、疾跑、前进、侧移
        // 反射接管时不过后果检查（§2.0 对 §2.9 放行：已经在虚空上方，移动键全松，只按空格展开）
        if (keys && !in.netActive) {
            long tg = observer.startTiming();
            // 可开翼的空中空格升沿交原版展开。预测只检验会改变身体运动的输入，方向键仍照常核对。
            boolean glidePress = jump && !in.jumpKey.last() && canStartFallFlying(p, in);
            io.github.noncontextual.playerecho.brain.core.MoveGuard.Keys g = InputGuard.check(p, in, fwd, str, jump && !glidePress, sprintKey, sneak);
            observer.timed(InputObserver.Phase.IN_GUARD, tg, true);
            if (g != null) {
                if (fwd > 0 && (g.stopSprint() || g.forward() <= 0)) cut = g.stopSprint() ? 6 : 7;
                fwd = g.stopSprint() ? 0 : g.forward();
                str = g.strafe();
                jump = glidePress || g.jump();
                sprintKey = g.sprint();
            }
        }
        // water_exit.md §9
        InputHost.Unit postureUnit = host.unit(p);
        if (keys && !in.netActive && postureUnit != null && p.isInLava() && !p.isPassenger()) {
            Vec3 shore = postureUnit.lavaBank(p, now);
            if (shore != null) {
                int k = movementToward(shore.x - p.getX(), shore.z - p.getZ(), p.getYRot());
                fwd = BodySweep.forward(k);
                str = BodySweep.strafe(k);
            }
            jump = true;
            sneak = false;
        } else if (postureUnit != null && !p.isInLava()) postureUnit.clearLavaBank();
        // water_exit.md §3、§9
        if (keys && !in.netActive && (in.swimSurfacing || in.atAirPocket) && p.isInWater()) {
            jump = p.isUnderWater();
            if (in.atAirPocket) fwd = str = 0;
            else if (p.isSwimming() && in.sprinting.client() && fwd > 0) fwd = 0;
            sprintKey = sneak = false;
            in.airReflexTicks++;
        } else if (keys && !in.netActive && in.airRescuing) {
            SwimKeys rk = movementReflexes.swimKeys(p, in);
            if (fwd > 0 && rk.forward() <= 0) cut = 8;
            fwd = rk.forward();
            str = rk.strafe();
            sprintKey = rk.sprint();
            sneak = rk.sneak();
            jump = rk.jump();
            if (rk.driven()) in.swimDriven = true;
            in.airReflexTicks++;
        }
        // 水下换气（SwimRule）：整个人在水下又没按跳 / 潜行时按住跳往上游，不在水下原地待着
        if (keys && !in.netActive && !in.swimDriven && io.github.noncontextual.playerecho.brain.control.nav.SwimRule.surfaceForAir(p.isUnderWater(), jump, sneak, p.isFallFlying(), p.isPassenger())) {
            jump = true;
            in.surfaceJumps++;
        }
        // 仪态的「禁止主动跳 / 潜行」也压过上面结算段里后加的键（换气 / 后果检查 / 边缘）：仪态向仲裁提，仲裁定（KeyArbiter.release / settle）
        var keyPosture = postureUnit == null ? null : postureUnit.keyPosture();
        in.arb.release(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, keyPosture != null && keyPosture.jump() == io.github.noncontextual.playerecho.brain.core.Ceremony.Jump.OFF);
        in.arb.release(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, keyPosture != null && keyPosture.crouch() == io.github.noncontextual.playerecho.brain.core.Ceremony.Crouch.OFF);
        jump = in.arb.settle(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, jump);
        sneak = in.arb.settle(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, sneak);
        // 保命的潜行（挂边、被挤向悬崖、跳坑停在坑边）与仪态"禁止主动潜行"的取舍（待作者裁决，ledge_guard §4）：默认保命的压过仪态；
        // -Dplayerecho.ledgeSneakOverCeremony=false 时仪态压过保命（同改前），两种来源一起让
        if (safeSneak && LedgeGuard.SNEAK_OVER_CEREMONY) sneak = true;
        // ClientPlayerEntity.tickMovement：input.tick() 之后、疾跑判定之前，碰撞箱四个角点各推一次（AC-STUCK-2，客户端物理，服务端没有）
        long tp = observer.startTiming();
        int pushed = io.github.noncontextual.playerecho.brain.mech.ClientPush.apply(p);
        observer.timed(InputObserver.Phase.IN_PUSH, tp, true);
        in.pushes += pushed;
        // 推出给的速度会带到之后几 tick（撞墙时位移被挡、速度还在）：审计上限按 0.91 / tick 衰减地多留一份
        if (Dbg.diag() && in.pushCarry > 1e-3) in.audit.armB += in.pushCarry;
        in.pushCarry = pushed > 0 ? io.github.noncontextual.playerecho.brain.mech.ClientPush.SPEED * pushed : in.pushCarry * 0.91;
        // 审计：推出把一个水平分量设成 ±0.1，速度上限最多多 0.1 / 次（这一份在 arm 之后发生，直接记进本 tick travel 用的那份）
        if (pushed > 0 && Dbg.diag()) in.audit.armB += io.github.noncontextual.playerecho.brain.mech.ClientPush.SPEED * pushed;
        if (pushed > 0 && InputSession.debug) {
            ModLog.LOG.info("[push] {} pushed out x{} at {} ground={}", p.getName().getString(), pushed, p.position(), p.onGround());
        }
        // 用物品只挡开始疾跑，不停止疾跑（shouldStopSprinting 里没有 isBlockedFromSprinting）
        boolean blocked = p.isUsingItem() && !p.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).canSprint();
        // ClientPlayerEntity.shouldStopSprinting does not inspect the sprint key (INPUT.md).
        boolean sprintBefore = in.sprinting.client();
        sprintRules(p, in.sprinting, sprintKey, sneak, fwd > 0, blocked);
        in.sprintDiag = cut | (sprintKey ? 16 : 0) | (fwd > 0 ? 32 : 0) | (sprintBefore ? 64 : 0) | (in.sprinting.client() ? 128 : 0)
                | (p.horizontalCollision && !p.minorHorizontalCollision ? 256 : 0) | (p.getFoodData().hasEnoughFood() ? 512 : 0) | Math.min(in.sprintOffWhy, 15) << 10;
        in.headJumpBy = jump ? (in.jumpBy == null ? "?" : in.jumpBy) : null;
        // travel 是客户端算的，用客户端标志；服务端标志在 TAIL 照包语义恢复
        in.travelSprint = in.sprinting.client();
        sprintFlag(p, in.travelSprint);
        in.travelling = true;

        MovementAxes.apply(p, fwd, str);
        in.appliedForward = fwd;
        if (jump && p.onGround() && io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-jump] {} t{} by={} fwd={}", p.getName().getString(), now, in.arb.by(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP), fwd);
        p.setJumping(jump);
        LedgeGuard.takeoff(p, in, fwd, str, jump, sneak, sprintKey, now);
        // 鞘翅展开（START_FALL_FLYING）只在按下空格的那一 tick：上一 tick 没按、不在攀爬，PlayerEntity.checkGliding 能开就开
        if (in.jumpKey.press(jump) && canStartFallFlying(p, in)) {
            p.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
        Input input = new Input(fwd > 0, fwd < 0, str > 0, str < 0, jump, sneak, sprintKey);
        if (!input.equals(in.lastPlayerInput)) {
            p.connection.handlePlayerInput(new ServerboundPlayerInputPacket(input));
            in.lastPlayerInput = input;
        }
        // A native rescue lease is acknowledged only after the real look and movement writes above.
        movementReflexes.acceptGliderInputs(p,in,now,flightLookApplied,keys&&fwd==in.forward&&str==in.strafe
                &&jump==in.jump&&WorldScope.same(p, in.headWorld));
        // ClientPlayerEntity.tickMovement 702–730: descending in fluid is client travel glue.
        if (p.isInWater() && sneak && p.isAffectedByFluids()) {
            ((io.github.noncontextual.playerecho.mixin.LivingEntityAccessor) p).fakesoldiers$knockDownwards();
        }
        if (io.github.noncontextual.playerecho.brain.Digest.on) digestHead(p, in, now, input, pushed, flightLookApplied);
    }

    /** 珍珠飞多久还没传送就当它没了（tick） */
    static final int PEARL_FLIGHT_MAX = 100;
    /** 冷却查询用的珍珠（类加载时不碰物品注册表：单测里 BotInput 也会被加载） */
    private static final class Pearl {
        static final net.minecraft.world.item.ItemStack STACK = new net.minecraft.world.item.ItemStack(Items.ENDER_PEARL);
    }

    /** 战斗技能读本兵这一 tick 的运动阶段（没在输入层里的玩家为 UNKNOWN） */
    public static io.github.noncontextual.playerecho.brain.control.route.MotionFact motionFact(ServerPlayer p) {
        BotInput in = of(p.getUUID());
        return in == null ? io.github.noncontextual.playerecho.brain.control.route.MotionFact.UNKNOWN : in.motionFact;
    }

    /** FireworkRocketEntityMixin：自己的烟花这一 tick 推了这名玩家 */
    public static void rocketed(ServerPlayer p) {
        BotInput in = active(p);
        if (in != null) in.rocketTick = p.level().getServer().getTickCount();
    }

    /** 由现有状态定阶段（不扫方块 / 实体，碰撞只读实体字段）：烟花推进 &gt; 滑翔 &gt; 珍珠在飞 &gt; 游泳 &gt; 地面 &gt; 起跳（上升）&gt; 下落 */
    static void publishMotion(ServerPlayer p, BotInput in) {
        int now = p.level().getServer().getTickCount();
        boolean cool = p.getCooldowns().isOnCooldown(Pearl.STACK);
        int count = io.github.noncontextual.playerecho.brain.perception.PearlTeleports.count(p.getUUID());
        if (cool && !in.pearlCool) {
            in.pearlTick = now;
            in.pearlCount = count;
        }
        in.pearlCool = cool;
        boolean pearl = count == in.pearlCount && now - in.pearlTick <= PEARL_FLIGHT_MAX;
        if (!pearl) in.pearlTick = Integer.MIN_VALUE / 2;
        Vec3 v = p.getDeltaMovement();
        MotionFact.Phase phase =
                p.isFallFlying() ? now - in.rocketTick <= 1 ? MotionFact.Phase.ROCKET : MotionFact.Phase.GLIDE
                        : pearl ? MotionFact.Phase.PEARL_IN_FLIGHT
                        : p.isInWater() && (p.isSwimming() || !p.onGround()) ? MotionFact.Phase.SWIMMING
                        : p.onGround() || p.onClimbable() || p.isPassenger() ? MotionFact.Phase.GROUND
                        : v.y > 0 ? MotionFact.Phase.LAUNCH : MotionFact.Phase.FALLING;
        // W4-F
        boolean stalled = p.isFallFlying() && p.horizontalCollision && v.length() < io.github.noncontextual.playerecho.brain.control.route.Primitives.GLIDE_STALL_SPEED;
        in.glideStallTicks = stalled ? in.glideStallTicks + 1 : 0;
        in.motionFact = new MotionFact(phase, now, new io.github.noncontextual.playerecho.brain.core.Vec3(p.getX(), p.getY(), p.getZ()),
                new io.github.noncontextual.playerecho.brain.core.Vec3(v.x, v.y, v.z), null, in.glideStallTicks >= io.github.noncontextual.playerecho.brain.control.route.Primitives.GLIDE_STALL_TICKS);
    }

    /** 转头没到位时改按 WASD 组合（-Dplayerecho.steer=false 关：只转头不走，同 fix/d1-exec） */
    static final boolean STEER = !"false".equals(SwitchRegistry.property("playerecho.steer"));

    /** 带方向的跳过闸：按这一 tick 的键（含跳）推演，结论分 OK / SOFT（偏了但不掉）/ HARD（掉下路、摔伤、虚空、危险） */
    private static int jumpVerdict(ServerPlayer p, BotInput in, int fwd, int str, boolean sprintKey, boolean sneak, double rx, double ry, double rz) {
        var g = EdgeYield.probeGrid(p);
        try {
            var v = io.github.noncontextual.playerecho.brain.control.nav.JumpSim.check(new io.github.noncontextual.playerecho.brain.mech.GuardWorld(p, g), InputGuard.body(p, in),
                    new io.github.noncontextual.playerecho.brain.core.MoveGuard.Keys(fwd, str, true, sprintKey, sneak), rx, ry, rz);
            in.jumpWhy = v.why();
            return switch (v.why()) {
                case OK -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.OK;
                case OFF_LANE, BEHIND, EDGE -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.SOFT;
                default -> io.github.noncontextual.playerecho.brain.control.KeyArbiter.HARD;
            };
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * 当前朝向下最接近 (fwd, str) 在目标朝向 wantYaw 里那个方向的 WASD 组合，编码 (f + 1) × 3 + (s + 1)；和要去的方向夹角 &gt; 67.5° 或那个方向前面
     * 有 ≥ 1 格落差 / 危险时返回 −1
     */
    private static int steerKeys(ServerPlayer p, BotInput in, int fwd, int str) {
        float rad = p.getYRot() * Mth.DEG_TO_RAD, wr = in.wantYaw * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(rad), fz = Mth.cos(rad), wx = -Mth.sin(wr), wz = Mth.cos(wr);
        double bx = fwd * wx + str * wz, bz = fwd * wz - str * wx, bl = Math.hypot(bx, bz);
        if (bl < 1e-6) return -1;
        int best = -1;
        double bestDot = Math.cos(Math.toRadians(67.5));
        // 不往后退（S 组合把身体往回带，下一 tick 又要转回来）
        for (int f = 0; f <= 1; f++)
            for (int s2 = -1; s2 <= 1; s2++) {
                if (f == 0 && s2 == 0) continue;
                double cx = f * fx + s2 * fz, cz = f * fz - s2 * fx, cl = Math.hypot(cx, cz);
                double dot = (cx * bx + cz * bz) / (cl * bl);
                if (dot > bestDot + 1e-9) {
                    bestDot = dot;
                    best = (f + 1) * 3 + s2 + 1;
                }
            }
        if (best < 0) return -1;
        int f = best / 3 - 1, s2 = best % 3 - 1;
        double cx = f * fx + s2 * fz, cz = f * fz - s2 * fx, cl = Math.hypot(cx, cz);
        if (InputHazard.hazardAhead(p, cx, cz)) return -1;
        var g = EdgeYield.probeGrid(p);
        try {
            int y = Mth.floor(p.getY() + 0.01);
            // 两倍前探：一格宽的路上斜着的组合会把身体带到沿上（ac_d1_edge_pass_no_sneak 挂边的习惯潜行 1 tick）
            if (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, p.getX(), y, p.getZ(), cx / cl, cz / cl, 2 * io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.AHEAD, 0, 0)) return -1;
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
        return best;
    }

    private static boolean canStartFallFlying(ServerPlayer p, BotInput in) {
        return !in.standLock && !p.onGround() && !p.isFallFlying() && !p.onClimbable() && !p.isInWater()
                && !p.getAbilities().flying && ((io.github.noncontextual.playerecho.mixin.LivingEntityAccessor) p).fakesoldiers$canGlide();
    }

    /** 输入摘要 I h 行（-Pdigest，tick_profile.md §15 B 逐位相同的证据）：这一 tick 最终的移动输入、朝向、速度、选格与动作结果 */
    private static void digestHead(ServerPlayer p, BotInput in, int now, Input input, int pushed, boolean looked) {
        Snapshot.ActionReport r = in.report;
        Vec3 v = p.getDeltaMovement();
        StringBuilder b = new StringBuilder(160).append("h ")
                .append(input.forward() ? 'F' : '-').append(input.backward() ? 'B' : '-').append(input.left() ? 'L' : '-').append(input.right() ? 'R' : '-')
                .append(input.jump() ? 'J' : '-').append(input.shift() ? 'S' : '-').append(input.sprint() ? 'P' : '-')
                .append(' ').append(Integer.toHexString(Float.floatToRawIntBits(p.xxa))).append(',').append(Integer.toHexString(Float.floatToRawIntBits(p.zza)))
                .append(' ').append(Integer.toHexString(Float.floatToRawIntBits(p.getYRot()))).append(',').append(Integer.toHexString(Float.floatToRawIntBits(p.getXRot())))
                .append(looked ? " L" : " -").append(in.travelSprint ? 'S' : '-').append(p.isSprinting() ? 's' : '-')
                .append(' ').append(Long.toHexString(Double.doubleToRawLongBits(v.x))).append(',').append(Long.toHexString(Double.doubleToRawLongBits(v.y)))
                .append(',').append(Long.toHexString(Double.doubleToRawLongBits(v.z)))
                .append(" sel=").append(p.getInventory().getSelectedSlot()).append(" att=").append(r.attack).append(" use=").append(r.use).append(" sel=").append(r.select)
                .append(" hit=").append(r.hitId).append(" push=").append(pushed).append(" menu=").append(p.containerMenu.containerId)
                .append(" using=").append(p.isUsingItem() ? p.getUseItemRemainingTicks() : -1);
        io.github.noncontextual.playerecho.brain.Digest.input(p.getName().getString(), now, b.toString());
    }

    /** 输入摘要 I t 行：移动包结算之后的位置、摔落距离、着地、撞墙 */
    private static void digestTail(ServerPlayer p) {
        StringBuilder b = new StringBuilder(96).append("t ")
                .append(Long.toHexString(Double.doubleToRawLongBits(p.getX()))).append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getY())))
                .append(',').append(Long.toHexString(Double.doubleToRawLongBits(p.getZ())))
                .append(" fall=").append(Long.toHexString(Double.doubleToRawLongBits(p.fallDistance))).append(p.onGround() ? " G" : " -")
                .append(p.horizontalCollision ? 'C' : '-').append(p.isSprinting() ? 'S' : '-').append(" hp=").append(Float.floatToRawIntBits(p.getHealth()));
        io.github.noncontextual.playerecho.brain.Digest.input(p.getName().getString(), p.level().getServer().getTickCount(), b.toString());
    }

    /** 同 tick 多个同类动作时，执行过一次就算执行 */
    private static void note(Snapshot.ActionReport r, Kind kind, Snapshot.Outcome o) {
        if (kind == Kind.CLICK && r.attack != Snapshot.Outcome.EXECUTED) r.attack = o;
        else if (kind == Kind.USE && r.use != Snapshot.Outcome.EXECUTED) r.use = o;
    }

    /**
     * 照 ClientPlayerEntity.tickMovement 的疾跑段、canStartSprinting / shouldStopSprinting / shouldStopSwimSprinting（1.21.11），
     * 作用在客户端标志上。潜行姿态在 HEAD 时还是上一 tick 的（服务端 updatePose 在之后），与客户端在 input.tick() 之前算姿态一致。
     */
    private static void sprintRules(ServerPlayer p, ClientSprint cs, boolean sprintKey, boolean sneakKey, boolean hasForward, boolean blocked) {
        boolean flying = p.getAbilities().flying;
        Entity vehicle = p.getVehicle();
        boolean canSprint = !p.hasEffect(MobEffects.BLINDNESS)
                && (vehicle != null ? vehicle.canSprint() && vehicle.getControllingPassenger() == p
                        : p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly)
                && (flying || !p.isInShallowWater());
        boolean slowed = p.isCrouching() || p.isVisuallyCrawling();
        boolean startable = hasForward && canSprint && !blocked
                && (!p.isFallFlying() || p.isUnderWater()) && (!slowed || p.isUnderWater());
        boolean stop = p.isSwimming()
                ? p.hasEffect(MobEffects.BLINDNESS)
                        || !(p.getFoodData().hasEnoughFood() || p.getAbilities().mayfly) || !p.isInWater() || !hasForward && !p.onGround() && !sneakKey
                : !canSprint || !hasForward || p.horizontalCollision && !p.minorHorizontalCollision;
        cs.tick(startable, sprintKey, stop);
    }

    /** 只在值变了才改：setSprinting(true) 每次都重挂疾跑速度修饰符，移速属性被标记同步，每个同步周期多发一个属性包 */
    private static void sprintFlag(ServerPlayer p, boolean sprinting) {
        if (p.isSprinting() != sprinting) p.setSprinting(sprinting);
    }

    /**
     * tick 末 sendSprintingPacket，服务端下一 tick 起照包里的状态。travel 期间服务端标志被 knockbackTarget 清掉（蓄力刺击）
     * 也是服务端真实发生的，照实记下，不能被换回的值盖掉。
     */
    private static void endTravel(ServerPlayer p, BotInput in) {
        if (!in.travelling) return;
        in.travelling = false;
        if (in.travelSprint && !p.isSprinting()) in.sprinting.serverIs(false);
        sprintFlag(p, in.sprinting.server());
        ClientSprint.Packet packet = in.sprinting.send();
        if (packet != ClientSprint.Packet.NONE) p.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(p,
                packet == ClientSprint.Packet.START ? ServerboundPlayerCommandPacket.Action.START_SPRINTING : ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
    }

    /** Send the travelled position through onPlayerMove for fall settlement and throw movement inheritance. */
    public static void afterTick(ServerPlayer p) {
        BotInput in = active(p);
        if (in == null) return;
        if (!WorldScope.same(p, in.headWorld)) {
            // 换了维度：下落不结算，服务端标志照样换回
            endTravel(p, in);
            return;
        }
        long t = observer.startTiming();
        try {
            tail(p, in);
        } catch (RuntimeException ex) {
            drop(p, in, ex);
        }
        if (t != 0 && in.parked) observer.timed(InputObserver.Phase.S_IN_IDLE, t, false);
        if (InputSession.stats) observer.afterMove(p);
    }

    /** [fall] 的限频：签名 = 着地、撞墙、刚进下落、摔落距离减少；N = 5 tick（一次 10 格下落约 20 tick，留 4–5 行与落地那一行） */
    static final int FALL_EVERY = 5;
    private static final Dbg.Gate FALL_LOG = new Dbg.Gate(FALL_EVERY);

    private static void tail(ServerPlayer p, BotInput in) {
        // 审计按 travel 时的移速（客户端疾跑标志）推上限，在恢复服务端标志之前
        if (Dbg.diag()) {
            long ta = observer.startTiming();
            observer.physicsTail(p, in);
            observer.timed(InputObserver.Phase.IN_AUDIT, ta, false);
        } else in.audit.reset();
        endTravel(p, in);
        double fallBefore = p.fallDistance;
        long ts = observer.startTiming();
        in.motion.send(p);
        observer.timed(InputObserver.Phase.IN_SEND, ts, true);
        LedgeGuard.afterMove(p, in, p.level().getServer().getTickCount());
        in.fallBefore = fallBefore;
        in.fallAfter = p.fallDistance;
        in.fallTick = p.level().getGameTime();
        // 4m 现场追查（作者 10-28：2 格坎 fall=4.03，GameTest 同地形复现不出）：摔落距离过 2.5 时记下包前后的值。
        // 限频（tick_profile.md §15 A）：一次下落里逐 tick 一行（实机 3.4 行 / tick）→ 进入下落、着地 / 撞墙变化、摔落距离没有照常增加
        // （减少或清零 = 结算 / 落地）那一 tick 照打，其余最多每 FALL_EVERY tick 一行；中间压掉的行数附在下一行行尾
        if (InputSession.debug && (p.fallDistance > 2.5 || fallBefore > 2.5)) {
            long sig = Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(0, p.onGround()), p.horizontalCollision), fallBefore <= 2.5), p.fallDistance < fallBefore);
            if (FALL_LOG.pass(p, sig, p.level().getGameTime()))
                ModLog.LOG.info("[fall] {} y={} vy={} ground={} hcol={} fall {}->{} pos={}{}", p.getName().getString(),
                        String.format(java.util.Locale.ROOT, "%.3f", p.getY()), String.format(java.util.Locale.ROOT, "%.3f", p.getDeltaMovement().y),
                        p.onGround(), p.horizontalCollision, String.format(java.util.Locale.ROOT, "%.3f", fallBefore),
                        String.format(java.util.Locale.ROOT, "%.3f", p.fallDistance), p.blockPosition().toShortString(), FALL_LOG.suffix());
        }
        if (Dbg.diag()) observer.physicsSprintSent(p, in);
        if (io.github.noncontextual.playerecho.brain.Digest.on) digestTail(p);
    }
}
