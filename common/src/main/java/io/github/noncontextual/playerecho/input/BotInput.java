package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.ClientSprint;
import io.github.noncontextual.playerecho.brain.control.InventoryScreen;
import io.github.noncontextual.playerecho.brain.control.JumpKey;
import io.github.noncontextual.playerecho.brain.control.nav.BodySweep;
import io.github.noncontextual.playerecho.brain.control.UseKey;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.reflex.JumpReset;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.VanillaPackets;
import io.github.noncontextual.playerecho.brain.mech.ClientInventory;
import io.github.noncontextual.playerecho.brain.control.route.MotionFact;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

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

    static MovementReflexes movementReflexes;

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
    public String selectBy, holdBy, walkRefused;
    final WieldLog wield = new WieldLog();
    /** 快捷栏频闪审计（AC-HOTBAR-1） */
    public final HotbarAudit hotbar = new HotbarAudit();
    /** 这一 tick 处理数字键之前的主手物品（AC-CRIT-4：同 tick 切锤时的来源武器） */
    String srcItem = "-";
    /** 本 tick 按 F */
    public boolean swap;
    /** 换副手按键序列进行中：这几 tick 里 AI 的 hold() 不能抢选格 */
    public int slotLock, slotLockBand = Integer.MAX_VALUE; public String slotLockBy; // SHORT1211 §4
    int drawSlot = -1; String drawItem; boolean drawFire;
    ItemStack drawingItem = ItemStack.EMPTY;
    /** 客户端点空后的 attackCooldown：左键一直按着（在挖方块）时这几 tick 左键和挖方块都不响应，松开即清零 */
    int missLock;
    /** MinecraftClient.tick 在快捷栏按键之前选中本 tick 的准星目标。 */
    HitResult tickCrosshair;
    AttackRange tickAttackRange;
    boolean handlingInputs;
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
    final VanillaPackets packets = new VanillaPackets();
    final io.github.noncontextual.playerecho.brain.mech.ClientMotion motion = new io.github.noncontextual.playerecho.brain.mech.ClientMotion();
    boolean rightDown;
    Input lastPlayerInput = Input.EMPTY;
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
    final UseKey useKey = new UseKey();
    final JumpKey jumpKey = new JumpKey();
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
    final List<Action> actions = new ArrayList<>();
    /** 本 tick 显式"开这个方块"的那次右键（openBlock）：容器守卫不替它按潜行（S2-3）；HEAD 用完即清 */
    Action openUse;
    /** 右键意外打开过界面的方块（S2-3）：屏蔽期内对它右键一律潜行；以及最近一次被方块接受的右键（位置、服务端 tick） */
    long lastBlockUse, lastBlockUseAt = Long.MIN_VALUE / 2;
    /** 容器守卫替右键按了潜行的次数、为等潜行生效推迟右键的次数（GameTest 读） */
    public int menuSneaks, menuDeferred;

    ServerLevel headWorld;
    /** HEAD 实际写入 travel 的输入（已乘客户端系数），给审计器用 */
    public int appliedForward;
    /** 客户端疾跑标志与 START / STOP 包语义；服务端标志只照包变（见 ClientSprint） */
    public final ClientSprint sprinting = new ClientSprint();
    boolean sprintSynced;
    /** 上一次 HEAD 的服务端 tick 与实体标志字节：标志字节变过，服务端就会把疾跑标志同步回客户端 */
    int headTick;
    byte flags;
    /** 本 tick travel 用的疾跑标志（客户端的），给审计器用 */
    public boolean travelSprint;
    /** HEAD 已把服务端标志换成 travelSprint、TAIL 还没换回 */
    boolean travelling;
    public final AuditState audit = new AuditState();
    /** 临时诊断计数（debug） */
    static InputObserver observer;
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

    record ItemRequest(ServerPlayer player, int tick, String source, Consumer<ItemFrame> run) {}
    ItemRequest itemRequest;
    boolean splashRefused;

    public static void proposeItemFrame(ServerPlayer player, String source, Consumer<ItemFrame> run) {
        BotInput in = active(player);
        if (in != null) in.itemRequest = new ItemRequest(player, player.level().getServer().getTickCount(), source, run);
    }

    public final class ItemFrame {
        private final ServerPlayer player;
        private final String source;
        private final boolean handsFree;
        private final int selectedBeforeKeys;

        ItemFrame(ServerPlayer player, String source, boolean handsFree, int selectedBeforeKeys) {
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

    BotInput() {}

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
        selectBy = holdBy = wield.holdRefused = walkRefused = null;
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
        drawSlot = f.drawHoldSlot(); drawItem = f.drawItem(); drawFire = false;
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
        if (aim == null || !look) return;
        wantYaw = yaw;
        float[] r = aim.step(p.getYRot(), p.getXRot(), yaw, pitch, aimTol, aimSteady, aimBox);
        chSync();
        ch.turned(r[0], r[1]);
        chMirror();
    }

    boolean prepareAirLook(ServerPlayer p, int tick) {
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
        BotInput in = of(p);
        if (to.y > 3.5 && h2 < 0.64 || InputHazard.hazardAhead(p, to.x, to.z)) { in.walkRefused = to.y > 3.5 && h2 < 0.64 ? "overhead" : "hazard"; return; }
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

    static int movementToward(double dx, double dz, double fx, double fz) {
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
        if (slot < 0 || in.slotLock != 0) { in.wield.holdRefused = slot < 0 ? "none on hotbar" : "slotLock " + in.slotLock + " by " + in.slotLockBy; return; }
        in.proposeSelect(by, slot);
        if (slot != p.getInventory().getSelectedSlot()) in.holdBy = caller();
    }

    /** 频闪审计的申请方：BotInput / InputWriter 之外的第一个调用处 */
    private static String caller() {
        return StackWalker.getInstance().walk(s -> s.filter(f -> !f.getClassName().equals(BotInput.class.getName())
                && !f.getClassName().equals(InputWriter.class.getName()) && !f.getClassName().equals(Hands.class.getName())).findFirst()
                .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + ":" + f.getLineNumber()).orElse("?"));
    }

    /** 快捷栏里第一格满足 match 的物品，没有返回 -1 */
    public static int hotbar(ServerPlayer p, Predicate<ItemStack> match) {
        for (int i = 0; i < 9; i++) if (match.test(p.getInventory().getItem(i))) return i;
        return -1;
    }

    /** 左键：下一 tick 按当时的准星出手 */
    public static void attack(ServerPlayer p) {
        attackHolding(p, null, WieldLog.ANY);
    }

    /**
     * 只挥空的左键（Intent.airSwing，仪式 v2）：下一 tick 执行时按当时的准星再看一次，准星下什么都没有（MISS）才点；
     * 准星下有实体（绝不打到人）、有方块（不开挖）或手上是穿刺武器（刺击不看准星）都不点
     */
    static void airSwing(ServerPlayer p) {
        if (InputSession.stats) of(p).dbg.queued++;
        of(p).act(Kind.CLICK, q -> {
            if (q.getMainHandItem().get(DataComponents.PIERCING_WEAPON) != null) return;
            if (Sight.inputCrosshair(q).getType() != HitResult.Type.MISS) return;
            Mouse.click(q);
        });
    }

    /**
     * 甩准星左键（docs/SKILLS.md §4.7 KbDisplacement）：下一 tick 的准星按"朝向 at"判定（真人在两 tick 之间把鼠标甩到目标），
     * 服务端结算仍用上一 tick 末的 yaw（攻击包不带朝向，击退方向取 getYaw）。
     */
    /** 出手要的手持物：执行这一下时主手不满足 hand 就不点（出手捆的换手没换成，不拿错的东西挥） */
    static void attackHolding(ServerPlayer p, Vec3 flickAt, WieldLog.Want hand) {
        if (InputSession.stats) of(p).dbg.queued++;
        of(p).act(Kind.CLICK, q -> { if (hand.ok().test(q.getMainHandItem())) Mouse.click(q, flickAt); else of(q).wield.swallowed(q, of(q), hand.what()); });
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
        of(p).act(Kind.USE, Mouse::doItemUse);
    }

    /** 按住右键：itemUseCooldown（每次 doItemUse 设 4）归零且没在用物品时自动再用一次；每 tick 要继续按住就重调 */
    public static void holdUse(ServerPlayer p) {
        proposeHoldUse(p, null);
    }

    public static void proposeHoldUse(ServerPlayer p, String by) {
        of(p).proposeUseHeld(by, true);
    }

    public static void holdIdleShield(ServerPlayer p) {
        var in = of(p);
        in.proposeUseHeld("idleShield", true);
        in.act(Kind.KEY, q -> { if (!Mouse.idleShieldSafe(q)) in.require(io.github.noncontextual.playerecho.brain.control.ChannelArbiter.Ch.USE, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "idleShield"); });
        // Suppress the unguarded initial-use path even if the ray or inventory changed after planning.
        in.act(Kind.USE, q -> { if (in.useHeld && Mouse.idleShieldSafe(q)) Mouse.doItemUse(q); });
    }

    boolean inventoryActionQueued() {
        for (Action action : actions) if (action.kind == Kind.INVENTORY) return true;
        return false;
    }

    /** 调试：等着执行的事务因为反射接管 / 装备托管这一 tick 不做时打过一行的那笔（同一笔只打一次） */
    private Object txnHeldLogged;

    /** 调试（[txn]）：本 tick HEAD 里玩家背包事务的去向：被反射接管 / 装备托管挡着、或这一 tick 结束了（结果） */
    static void txnDebug(ServerPlayer p, BotInput in, io.github.noncontextual.playerecho.brain.core.InvTxn t, boolean allowed,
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
    static int stepGap(ServerPlayer p) {
        if (of(p).stepGapForTests >= 0) return of(p).stepGapForTests;
        var unit = host.unit(p);
        return unit == null ? 0 : (int) Math.max(0, Math.round(unit.inputHabits().required("inv.stepGap")));
    }

    /** 当前菜单不是玩家背包、也不是本兵自己的补给盒：误开的界面（S2-3 / S2-6） */
    static boolean strayMenu(ServerPlayer p) {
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
        of(p).act(Kind.USE_ON_BLOCK, Mouse::doItemUse);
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
            if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-hold] {} t{} lock={} dig={} xh={} main={}", q.getName().getString(), q.level().getServer().getTickCount(), in.standLock, host.digAllowed(q), Sight.inputCrosshair(q) instanceof net.minecraft.world.phys.BlockHitResult bq ? bq.getBlockPos().toShortString() : "-", q.getMainHandItem().getItem());
            if (in.standLock || !host.digAllowed(q)) { in.mining.cancel(q, in.packets); return; }
            miningSource = by;
            try {
                if (in.mining.update(q, Sight.inputCrosshair(q), in.packets)) Mouse.swing(q);
            } finally {
                miningSource = null;
            }
        });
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

    /** 蓄力申请落在哪只手：主手那件优先（原版右键先试主手），其次副手 */
    static InteractionHand drawHand(String item, String main, String off) {
        return item == null ? null : item.equals(main) ? InteractionHand.MAIN_HAND : item.equals(off) ? InteractionHand.OFF_HAND : null;
    }

    static void swapHands(ServerPlayer p) {
        of(p).packets.action(p, ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN);
    }

    /** Q / Ctrl-Q, processed with the other hotbar keys before mouse input. */
    public static void dropSelected(ServerPlayer p, boolean all) {
        of(p).act(Kind.KEY, q -> of(q).packets.action(q, all ? ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                : ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN));
    }


    /** 画像（tick_profile.md §15 E）：这一 tick 大脑没给任何键、转头、动作、选格、换手、事务（待命 / 闲着站着的兵）；只在画像开着时算 */
    boolean parked;

}
