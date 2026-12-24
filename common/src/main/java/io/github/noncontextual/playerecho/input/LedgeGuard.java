package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.LedgeEnvelope;
import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.mech.GuardWorld;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/**
 * 靠边安全（docs/design/ledge_guard.md）：输入层只有这一处决定"这一跳按不按"、"这一 tick 为保命按不按潜行"，只看管腿的一方声明的意图
 * （BotInput.leg：FREE / EDGE_WORK / LEAVE），不看谁要的跳、哪个执行器的标志。
 * <ul>
 * <li>起跳闸 {@link #jumpGate}：不是计划内、已核对落点的离开（LEAVE 带落点 / 飞行段）的跳，起跳包络（{@link LedgeEnvelope}：按这一帧的键推演到落地的轨迹
 * 外扩实测偏差）里有悬崖列就不按——步态连跳、空闲小跳、跳跃重置、撞墙跳、暴击跳一视同仁（作者 10-28「对峙、贴边、队形小挪、吃东西时不跳」的"贴边不跳"）。
 * 跳坑的起跳按落点核对：起跳方向偏开实测偏差那么多角度也要落在有支撑的地方，不然停在坑边不跳；垫高跳在身边有自己人挤过来时等一下。</li>
 * <li>靠边姿态 {@link #posture}：自由走动时身体中心已在悬崖列上方（挂在边上）、或被自己人朝悬崖那边挤（顺着挤的方向 PUSH_AHEAD 内碰撞箱就会悬空），按住潜行（原版潜行不会走下 / 被推下边缘）。</li>
 * </ul>
 * 同一处记账：每次起跳记下谁按的、闸怎么判的、后果检查怎么判的、有没有失误跳过；离开地面后下落超过 FALL_REPORT 格就把那次起跳一起打出来
 */
public final class LedgeGuard {
    /** -Dplayerecho.ledgeGate=false：起跳闸只判不拦、靠边姿态不按（对照用，其余同新模型）；默认开 */
    public static boolean ACT = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.ledgeGate", "true"));
    /**
     * -Dplayerecho.ledgeGate=hold：对照用的"不跳、一直潜行"实现（不是计划内带起跳的跳一律拦、着地一律按潜行），
     * 只用来证明验收 ac_ledge_roof 的跟随 / 过缺口断言会红（评审 11-14：只断言下落 = 0 时这样的实现也能过）。不能这样上线
     */
    static boolean HOLD_ALL = "hold".equalsIgnoreCase(SwitchRegistry.property("playerecho.ledgeGate", "true"));
    /**
     * 保命的潜行（{@link #posture} 与跳坑 STOP，InputTick.head 里同一个 safeSneak）压不压过仪态"禁止主动潜行"（Ceremony.Crouch.OFF）。
     * 默认压过（AI 助手代定，待作者裁决：仪态行进中的兵会在屋顶边上可见地蹲下）；-Dplayerecho.ledgeSneakOverCeremony=false 时仪态压过保命，同改前
     */
    public static boolean SNEAK_OVER_CEREMONY = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.ledgeSneakOverCeremony", "true"));
    /**
     * 包络外扩（格，身体中心到悬崖列格正方形的距离），按起跳时 MATE_R 格内的自己人数 0 / 1 / 2–3 / 4–7 / ≥ 8 分档（{@link #drift}）。
     * 数值 = 录像 15_22_21 落回同高的屋顶疾跑跳落点偏起跳方向的 p99（n = 204 / 185 / 379 / 912：1.04 / 1.35 / 1.65 / 1.83，≥ 4 取 4–6 与 ≥ 7 两档里大的）
     * 减 0.3：身体中心要进到悬崖列里 0.3（半个碰撞箱）才失去支撑。偏差里含空中自己修方向与空中被挤（验证者 11-14：两者没有分开）。
     * 人数按 MATE_R = 2 格数：ac_ledge_roof 11-14 漏网的都是起跳时 1 格内人少、空中 2–13 名自己人挤过来、横向被推出 1.4–1.8 格；p90（0.62 / 0.72 / 0.93 / 1.14）挡不住这一尾。
     * ≥ 8 一档 2.0（评审轮 11-14 补）：录像里这么挤的起跳样本少，原来并进 ≥ 4；ac_ledge_roof 13 次运行（3 个分支状态、9 个种子）里剩下的 5 次下落全是起跳时
     * 2 格内 8–16 名自己人、离悬崖列 1.68–1.86 格起跳（步态跳 / 跳坑），空中被挤得横向朝悬崖推出 1.9 格以上。2.0 = 最远那次 1.86 外留 0.14，标定只有这几次，不是分布
     */
    static final double[] DRIFT = {0.74, 1.05, 1.35, 1.53, 2.0};
    /** 数身边自己人的水平半径（格） */
    static final double MATE_R = 2.0;
    /** 疾跑跳的水平距离（格，平地疾跑起跳落回同高，SprintJump.STEADY ≈ 3.63；O11 D1 起取代手写的 3.5）：跳坑核对把 DRIFT 换成起跳方向的角度偏差 atan(DRIFT / LEAP_REACH) */
    static final double LEAP_REACH = io.github.noncontextual.playerecho.brain.control.nav.SprintJump.STEADY;
    /**
     * 被挤时顺着挤的方向看多远（格）：碰撞箱再挪这么远就悬空则按潜行。原来的挤人保护按四个轴向 0.35 看（中心离边 0.05 才按）；
     * 0.6 = 原版互推一次 0.05 格、疾跑挤过来的邻兵几 tick 能把人推出去的量级（AI 助手代定）。只看挤的方向：窄桥上前后挤不按（按了整列都慢下来，AC-BRIDGE-15）
     */
    static final double PUSH_AHEAD = 0.6;
    /** 垫高跳：身体中心多远内有悬崖列才因邻兵挤过来推迟（格，同原 AC-EDGE-1 挤人保护的 1.6） */
    static final double PILLAR_NEAR = 1.6;
    /** 下落超过几格记一次（日志 + 计数） */
    static final double FALL_REPORT = 10;
    /** 跳坑起跳连着几 tick 没过核对就让寻路作废这一步（AI 助手代定：约半秒，挤过来的邻兵通常已经挪开） */
    public static final int LEAP_WAIT = 10;
    /** jumpGate 的结果：照按 / 不跳 / 不跳且停下（跳坑没过核对：不往坑里冲） */
    static final int PASS = 0, HOLD = 1, STOP = 2;

    private LedgeGuard() {}

    /** 管腿的一方本 tick 声明的意图（design §2）：自由走动 / 边缘作业（搭路、垫高、修路）/ 计划内离开（跳坑、走下去、上台阶跳、梯子、下高处、跳下、飞行段） */
    public enum Leg { FREE, EDGE_WORK, LEAVE }

    /** 每兵的记账（放在 BotInput 上） */
    public static final class Trace {
        public Leg legNow = Leg.FREE;
        /** 本 tick 闸判过没有、包络里有没有悬崖列、身边几名自己人 */
        public boolean gateRan, gateHit;
        int gateMates;
        /** 最近一次起跳 */
        int toTick = Integer.MIN_VALUE, toMates, toApproved;
        String toBy = "?", toGuard;
        Leg toLeg = Leg.FREE;
        boolean toHit, toRan, toGate, toSkip, toSprint;
        double toX, toY, toZ, toVx, toVz;
        /** 离地：最近着地时的脚高、离地 tick、那时的意图、是不是这一 tick 起跳离的地；这段腾空报过没有 */
        double groundY = Double.NaN;
        boolean air, airJump, reported;
        int airTick;
        Leg airLeg = Leg.FREE;
        /** 跳坑起跳连着没过核对的 tick 数（StepExecutor 到 LEAP_WAIT 就作废这一步重找） */
        public int leapHeldRun;
        /** 起跳次数、闸拦下的次数、挂边潜行 tick、下落次数（GameTest 照报） */
        public int takeoffs, holds, hangs, falls;
        /** TRACE 开时：最近 RING tick 的按键与身体（下落时一起打出来） */
        final String[] ring = new String[RING];
        int ringAt;
        /** 最近一次受伤的 tick、离地那一 tick 写移动键的一方（自由下台计数用，melee_edge_1207 §6） */
        int hurtAt = Integer.MIN_VALUE;
        String airBy;
        /** 飞行段申请触地防滑的那一 tick（InputWriter 写，{@link #touchdownClip} 读） */
        int clipAt = Integer.MIN_VALUE;
    }

    /** 诊断（GameTest 设）：每兵逐 tick 记最近 RING tick 的按键、速度、离悬崖列的距离、身边人数，下落时打出来；平时关（这一项每兵每 tick 一次查询） */
    public static boolean TRACE;
    static final int RING = 48;
    /** 自由下台：FREE 离地、落点比离地处低这么多格以上（melee_edge_1207 §6）；离地前 KNOCK_WINDOW tick 内或空中受过伤的算被打下去 */
    static final double DROP_REPORT = 1.5;
    static final int KNOCK_WINDOW = 10, DROP_TAIL = 20;

    static boolean tracing() {
        return TRACE || io.github.noncontextual.playerecho.brain.core.DebugCat.LEDGE.on;
    }

    // ---------------- 全服计数（GameTest 照报） ----------------

    /** 起跳：来源/意图 → {起跳次数, 其中包络里有悬崖列（只判不拦时）, 被拦下} */
    private static final Map<String, int[]> TAKEOFF = new TreeMap<>();
    /** 下落 > FALL_REPORT：来源/意图 → 次数 */
    private static final Map<String, Integer> FALLS = new TreeMap<>();
    /** 自由下台（≥ DROP_REPORT）：原因/来源 → 次数 */
    private static final Map<String, Integer> DROPS = new TreeMap<>();
    static int falls, fallsFree, blocked, leapHolds, pillarHolds, hangSneaks, crowdSneaks;

    public static void resetStats() {
        TAKEOFF.clear();
        FALLS.clear();
        DROPS.clear();
        falls = fallsFree = blocked = leapHolds = pillarHolds = hangSneaks = crowdSneaks = 0;
    }

    public static String report() {
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "falls>%.0f %d (not LEAVE %d), act=%s, gate holds %d (leap %d, pillar %d), posture sneak ticks hanging %d / crowded %d; takeoffs by source/leg [n, envelope hit, held]:",
                FALL_REPORT, falls, fallsFree, ACT, blocked, leapHolds, pillarHolds, hangSneaks, crowdSneaks));
        TAKEOFF.forEach((k, v) -> b.append(' ').append(k).append('=').append(v[0]).append('/').append(v[1]).append('/').append(v[2]));
        b.append("; falls by source/leg:");
        FALLS.forEach((k, v) -> b.append(' ').append(k).append('=').append(v));
        b.append("; FREE drops by cause:");
        DROPS.forEach((k, v) -> b.append(' ').append(k).append('=').append(v));
        return b.toString();
    }

    // ---------------- 靠边姿态 ----------------

    /**
     * InputTick.head、起跳闸之前：这一 tick 为保命要不要按住潜行（返回 true = 要；与跳坑 STOP 的潜行同是 InputTick.head 的 safeSneak，和仪态的取舍见 SNEAK_OVER_CEREMONY）。
     * 挂边：照这一 tick 的速度碰撞箱会整个离开支撑（{@link #hanging}），且这一 tick 不是声明过的边缘作业 / 离开正按着键在做；
     * 被挤：自己人朝悬崖那边挤我（{@link #pushedOff}）（离开那一步正按着键时不管）。
     * 声明了 LEAVE / EDGE_WORK 但这一 tick 没按移动键、没跳（跳坑前只转头、搭路停一拍、排队等）= 这一 tick 没在离开，照自由走动保护
     * （ac_ledge_roof 11-14：挂在边上的兵下一步是跳坑、先原地转头的那一 tick 松了潜行，滑进坑里）。
     * 位置按碰撞箱取（移动包回放后碰撞箱可能还停在上一处，同 InputGuard.body）。每兵每 tick：1–4 列 dropColumn + 一次玩家网格查询；被挤着时每名挤我的邻兵一次 cliffAhead
     */
    static boolean posture(ServerPlayer p, BotInput in, int fwd, int str, boolean jump) {
        if (!ACT || !p.onGround() || p.isInWater() || p.isPassenger() || p.onClimbable()) return false;
        if (HOLD_ALL) return true;
        // 上台阶跳（path.up）的离开是那一跳：起跳之前还在自己的支撑上朝台阶走，靠边保护照常（AC-MOVE-GUARD-1：桥头侧向跳上台阶）
        boolean acting = (in.leg == Leg.EDGE_WORK || in.leavesSupport()) && (fwd != 0 || str != 0 || jump);
        if (acting && in.leg == Leg.LEAVE) return false;
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        int y = Mth.floor(p.getY() + 0.01);
        net.minecraft.world.phys.AABB box = p.getBoundingBox();
        double x = (box.minX + box.maxX) / 2, z = (box.minZ + box.maxZ) / 2;
        McBlockGrid g = EdgeYield.probeGrid(p);
        try {
            boolean hang = !acting && hanging(g, p, x, z, y, fwd, str, nav);
            boolean crowd = !hang && pushedOff(p, g, x, y, z, nav);
            // 脚下没有方块（站在别的实体头上，同 edgeSneak，ac_m3_crowd 审计）不是挂在边上；只在要按的时候才查（平地上的兵每 tick 只多一列 dropColumn 与一次网格查询）
            if (!hang && !crowd || !onBlocks(g, x, y, z, nav.maxFallWater()) && !onBlocks(g, p.getX(), y, p.getZ(), nav.maxFallWater())) return false;
            in.edgeSneakBy = 2;
            if (hang) {
                in.ledge.hangs++;
                hangSneaks++;
            } else {
                in.crowdGuard++;
                crowdSneaks++;
            }
            return true;
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * EDGE1223（ledge_guard §4.1）：只看余速、或余速加按键，任一会把碰撞箱这一 tick 整个带出支撑，或只剩不到 1e-4 的一条边压着。碰撞箱中心与实体位置两个都看
     * （移动包回放后两者可能差一 tick 的位移）
     */
    private static boolean hanging(McBlockGrid g, ServerPlayer p, double bx, double bz, int y, int fwd, int str, io.github.noncontextual.playerecho.brain.data.NavParams nav) {
        // 原版 travel：位移 = 余速 + 按键加速。按键朝里时不拿它抵余速（刚松潜行那一 tick 移动输入只有 0.3 倍），两种各查一次
        double vx = p.getDeltaMovement().x, vz = p.getDeltaMovement().z;
        if (leaves(g, p, bx, bz, y, vx, vz, nav)) return true;
        if (fwd == 0 && str == 0) return false;
        double yaw = Math.toRadians(p.getYRot()), acc = p.getSpeed() / Math.hypot(fwd, str);
        return leaves(g, p, bx, bz, y, vx + acc * (str * Math.cos(yaw) - fwd * Math.sin(yaw)), vz + acc * (fwd * Math.cos(yaw) + str * Math.sin(yaw)), nav);
    }

    private static boolean leaves(McBlockGrid g, ServerPlayer p, double bx, double bz, int y, double vx, double vz, io.github.noncontextual.playerecho.brain.data.NavParams nav) {
        double hv = Math.hypot(vx, vz);
        return slides(g, bx, y, bz, vx, vz, hv, nav) || slides(g, p.getX(), y, p.getZ(), vx, vz, hv, nav);
    }

    /** 从 (x, z) 沿 (vx, vz) 滑 reach 格，中途碰撞箱会整个悬空；几乎不动时只看此刻压没压着 */
    private static boolean slides(McBlockGrid g, double x, int y, double z, double vx, double vz, double reach, io.github.noncontextual.playerecho.brain.data.NavParams nav) {
        double hv = Math.hypot(vx, vz);
        if (hv < STILL) return !io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.supportedAt(g, x, y, z, nav.maxFall(), nav.maxFallWater());
        return io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, x, y, z, vx / hv, vz / hv, reach, nav.maxFall(), nav.maxFallWater());
    }

    /** 原版把小于它的水平速度当 0（LivingEntity.aiStep） */
    static final double STILL = 0.003;
    /** 防滑申请（Trace.clipAt）看几 tick 的滑行：技能在预计两次移动内触地时才申请（role_travel.md 11-03） */
    static final int CLIP_TICKS = 2;

    /**
     * 飞行收尾的防滑申请（EDGE1223）：空中、将要触地，照水平速度滑 CLIP_TICKS tick 会出沿才按潜行；着地以后归 {@link #posture}。
     * 只在技能申请的那几 tick 查
     */
    static boolean touchdownClip(ServerPlayer p, BotInput in) {
        if (!ACT || in.ledge.clipAt != in.stamp || p.onGround() || p.isInWater() || p.isPassenger()) return false;
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        var v = p.getDeltaMovement();
        McBlockGrid g = EdgeYield.probeGrid(p);
        try {
            int bx = Mth.floor(p.getX()), bz = Mth.floor(p.getZ()), y = Mth.floor(p.getY() + 0.01), low = y - 1 - (int) Math.ceil(Math.max(1.5, -v.y * CLIP_TICKS));
            while (y >= low && !io.github.noncontextual.playerecho.brain.control.nav.Moves.standable(g, bx, y, bz)) y--;
            return y < low || slides(g, p.getX(), y, p.getZ(), v.x, v.z, CLIP_TICKS * Math.hypot(v.x, v.z), nav);
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * 站在方块上（不是站在别的实体头上）：碰撞箱每边外扩 TOUCH 后四角压着的列里有一列脚下紧贴着方块。
     * 外扩是因为原版潜行贴边会一直挪到碰撞箱和方块只剩不到 1e-4 的重叠（ac_ledge_roof 11-14：身体中心在悬崖列上、碰撞箱贴着格边挂着、着地，
     * 按 EdgeSupport.supportedAt 的内缩四角判成"脚下没东西"，靠边潜行全被跳过、松开潜行就掉下去，3 个种子 1200 tick 里 11 次）
     */
    static boolean onBlocks(io.github.noncontextual.playerecho.brain.control.nav.BlockGrid g, double x, int y, double z, int maxFallWater) {
        for (double cx : new double[]{x - MoveGuard.HALF - TOUCH, x + MoveGuard.HALF + TOUCH})
            for (double cz : new double[]{z - MoveGuard.HALF - TOUCH, z + MoveGuard.HALF + TOUCH})
                if (!io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.dropColumn(g, Mth.floor(cx), y, Mth.floor(cz), 0, maxFallWater)) return true;
        return false;
    }

    /** onBlocks 的外扩（格） */
    static final double TOUCH = 1e-3;

    /**
     * 有自己人在挤我：碰撞箱和我的相交（原版 LivingEntity.tickCramming 每 tick 互推，地上有潜行卡边挡着，空中没有），或在 0.9 格内、水平速度朝我 &gt; 0.02 格 / tick
     * （0.8.0 part 12 ac_bridge_6：垫高跳离地后连推 3 tick、水平速度到 0.14，跳到顶时出了这一列）。站着不动、没相交的邻兵不算（两个都潜行贴在边上时谁也挪不开，
     * 拦了会互相等死）。看的是看得见的位置与移动；候选来自本 tick 的玩家网格
     */
    /**
     * 有自己人在挤我（{@link #pushed} 的判据），且顺着它挤我的方向（它到我的连线）碰撞箱再挪 PUSH_AHEAD 就悬空（EdgeSupport.cliffAhead）
     */
    static boolean pushedOff(ServerPlayer p, McBlockGrid g, double x, int y, double z, io.github.noncontextual.playerecho.brain.data.NavParams nav) {
        boolean[] out = {false};
        var box = p.getBoundingBox().expandTowards(0, 1.25, 0);
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.queryHorizontal((ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), 1.5, 1.5, e -> {
            if (out[0] || !(e.ref() instanceof ServerPlayer o) || o == p || o.isSpectator() || Math.abs(o.getY() - p.getY()) >= 1.5 || !BotInput.host.friendly(p, o)) return;
            double dx = p.getX() - o.getX(), dz = p.getZ() - o.getZ(), len = Math.hypot(dx, dz);
            boolean touching = o.getBoundingBox().intersects(box);
            if (!touching && (Math.max(Math.abs(dx), Math.abs(dz)) >= 0.9 || len < 1e-6 || (o.getDeltaMovement().x * dx + o.getDeltaMovement().z * dz) / len <= 0.02)) return;
            if (len < 1e-6) {
                // 正好重在一起：原版按实体编号定推开的方向，看不出来，按它的速度方向算
                dx = o.getDeltaMovement().x;
                dz = o.getDeltaMovement().z;
                len = Math.hypot(dx, dz);
                if (len < 1e-6) return;
            }
            if (io.github.noncontextual.playerecho.brain.control.nav.EdgeSupport.cliffAhead(g, x, y, z, dx / len, dz / len, PUSH_AHEAD, nav.maxFall(), nav.maxFallWater())) out[0] = true;
        });
        return out[0];
    }

    static boolean pushed(ServerPlayer p) {
        boolean[] out = {false};
        var box = p.getBoundingBox().expandTowards(0, 1.25, 0);
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.queryHorizontal((ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), 1.5, 1.5, e -> {
            if (out[0] || !(e.ref() instanceof ServerPlayer o) || o == p || o.isSpectator() || Math.abs(o.getY() - p.getY()) >= 1.5 || !BotInput.host.friendly(p, o)) return;
            if (o.getBoundingBox().intersects(box)) {
                out[0] = true;
                return;
            }
            double dx = o.getX() - p.getX(), dz = o.getZ() - p.getZ();
            if (Math.max(Math.abs(dx), Math.abs(dz)) >= 0.9) return;
            double len = Math.hypot(dx, dz);
            if (len > 1e-6 && -(o.getDeltaMovement().x * dx + o.getDeltaMovement().z * dz) / len > 0.02) out[0] = true;
        });
        return out[0];
    }

    // ---------------- 起跳闸 ----------------

    /**
     * InputTick.head、后果检查之前：这一帧要按跳、人在地上（原版这一 tick 会起跳）时判。返回 PASS / HOLD / STOP。
     * <ul>
     * <li>LEAVE 带落点 / 飞行段、且计划本来就带起跳（{@link #jumpPlanned}）：飞行段与上台阶、梯子照按（后果检查按落点格核对）；跳坑起跳按 {@link #leapSafe} 核对，不过 = STOP（停在坑边）。</li>
     * <li>EDGE_WORK 的垫高跳：被挤着且 PILLAR_NEAR 内有悬崖列时 HOLD（等邻兵挪开再跳）。</li>
     * <li>其余（FREE、EDGE_WORK 的别的跳、没落点或走下去的 LEAVE 上冒出来的跳）：包络里有悬崖列就 HOLD。</li>
     * </ul>
     * 只在起跳的 tick 算：一次推演（≤ 20 tick）加轨迹外扩 margin 扫到的列（每列一次 dropColumn，走共享几何记忆）、一次玩家网格查询
     */
    static int jumpGate(ServerPlayer p, BotInput in, int fwd, int str, boolean jump, boolean sprintKey, boolean sneak) {
        Trace t = in.ledge;
        t.gateRan = t.gateHit = false;
        if (!jump || !p.onGround() || p.isInWater() || p.isInLava() || p.isPassenger() || p.onClimbable() || p.isFallFlying() || p.getAbilities().flying || in.netActive) return PASS;
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        if (in.leg == Leg.LEAVE && jumpPlanned(in.guard.plan) && !in.leaping()) return PASS;
        if (HOLD_ALL) return HOLD;
        McBlockGrid g = EdgeYield.probeGrid(p);
        try {
            int y = Mth.floor(p.getY() + 0.01);
            if (in.leg == Leg.EDGE_WORK && in.pillarJump) {
                if (!pushed(p) || LedgeEnvelope.nearest(g, p.getX(), y, p.getZ(), PILLAR_NEAR, nav.maxFall(), nav.maxFallWater()) > PILLAR_NEAR) return PASS;
                pillarHolds++;
                in.pillarWait++;
                in.crowdGuard++;
                return ACT ? HOLD : PASS;
            }
            int mates = mates(p);
            double drift = drift(mates);
            MoveGuard.Body b = InputGuard.body(p, in);
            MoveGuard.Keys k = new MoveGuard.Keys(fwd, str, true, sprintKey, sneak);
            GuardWorld w = new GuardWorld(p, g);
            t.gateRan = true;
            t.gateMates = mates;
            if (in.leaping()) {
                double yawErr = Math.toDegrees(Math.atan2(drift, LEAP_REACH));
                if (leapSafe(w, b, k, yawErr, nav.maxFall())) {
                    t.leapHeldRun = 0;
                    return PASS;
                }
                t.gateHit = true;
                leapHolds++;
                if (ACT) t.leapHeldRun++;
                if (InputSession.debug) ModLog.LOG.info("[ledge] {} leap held at the edge: a takeoff {} deg off lands unsafe (mates {})", p.getName().getString(),
                        String.format(Locale.ROOT, "%.0f", yawErr), mates);
                return ACT ? STOP : PASS;
            }
            double[] xs = new double[MoveGuard.HORIZON + 1], zs = new double[MoveGuard.HORIZON + 1];
            int n = MoveGuard.flight(w, b, k, nav.maxFall(), xs, zs);
            long hit = LedgeEnvelope.hit(g, y, xs, zs, n, drift, nav.maxFall(), nav.maxFallWater());
            t.gateHit = hit != LedgeEnvelope.NONE;
            if (!t.gateHit) return PASS;
            blocked++;
            if (InputSession.debug) ModLog.LOG.info("[ledge] {} jump {} by {}: drop column {},{} within {} of the flight (mates {})", p.getName().getString(),
                    ACT ? "held back" : "seen", in.jumpBy, LedgeEnvelope.unpackX(hit), LedgeEnvelope.unpackZ(hit), drift, mates);
            return ACT ? HOLD : PASS;
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /**
     * 计划里的离开本来就带起跳：上台阶 / 跳上邻柱（path.up）、梯子、飞行段（风弹、鞘翅起飞、锤兵升空）。走下去（path.down）与下高处的落点（descend.*）是走下边缘，
     * 这一步上冒出来的跳（步态连跳、撞墙跳）不是计划的一部分，照自由走动的包络判（ac_ledge_roof 11-14 种子 2：走下去那一步上步态起跳，落在边上滑下去）
     */
    static boolean jumpPlanned(MoveGuard.Plan plan) {
        if (plan == null) return false;
        if (plan.flight()) return true;
        String why = plan.why();
        return !MoveGuard.Plan.PATH_DOWN.equals(why) && (why == null || !why.startsWith("descend."));
    }

    /**
     * 跳坑起跳核对（design §3.2）：按这一帧的键、照朝向和左右各偏 yawErr 度推演（空中一直按住；实际执行时空中还会朝落点修方向，这里不算，偏保守），
     * 三条都落在有支撑、不摔伤的地方才跳。yawErr 由实测横向偏差折算，挤着的时候更大
     */
    static boolean leapSafe(MoveGuard.World w, MoveGuard.Body b, MoveGuard.Keys k, double yawErr, int maxFall) {
        for (double off : new double[]{0, -yawErr, yawErr}) {
            MoveGuard.Body bb = new MoveGuard.Body(b.x(), b.y(), b.z(), b.vx(), b.vy(), b.vz(), b.onGround(), b.fall(), (float) (b.yaw() + off), b.sprinting(), b.speed(), b.inputK(), b.sneakK());
            if (!MoveGuard.simulate(w, bb, k, true, maxFall).safe()) return false;
        }
        return true;
    }

    /** 起跳包络外扩：按 MATE_R 格内自己人数分档 */
    static double drift(int mates) {
        return DRIFT[mates <= 1 ? mates : mates <= 3 ? 2 : mates <= 7 ? 3 : 4];
    }

    /** 身边（水平 MATE_R 格、高差 1.5 内）的自己人数：本 tick 的玩家网格（PlayerIndex，全服每 tick 建一次），不逐个遍历玩家 */
    static int mates(ServerPlayer p) {
        int[] n = {0};
        io.github.noncontextual.playerecho.brain.perception.PlayerIndex.queryHorizontal((ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), MATE_R, 1.5, e -> {
            if (e.ref() != p && e.ref() instanceof ServerPlayer o && BotInput.host.friendly(p, o)) n[0]++;
        });
        return n[0];
    }

    // ---------------- 记账 ----------------

    /** InputTick.head 写 setJumping 的地方：这一 tick 真的起跳（按着跳、在地上）就记下这次起跳 */
    static void takeoff(ServerPlayer p, BotInput in, int fwd, int str, boolean jump, boolean sneak, boolean sprintKey, int now) {
        if (tracing()) record(p, in, fwd, str, jump, sneak, sprintKey, now);
        if (!jump || !p.onGround() || p.isInWater() || p.isInLava() || p.isPassenger() || p.onClimbable()) return;
        Trace t = in.ledge;
        t.takeoffs++;
        t.toTick = now;
        t.toBy = in.jumpBy == null ? "?" : in.jumpBy;
        t.toLeg = t.legNow;
        t.toRan = t.gateRan;
        t.toHit = t.gateHit;
        t.toMates = t.gateRan ? t.gateMates : -1;
        t.toGuard = in.guard.last;
        t.toGate = in.guard.gate;
        t.toSkip = in.guard.skippedNow;
        t.toApproved = in.approvedFall;
        t.toSprint = in.sprinting.client();
        t.toX = p.getX();
        t.toY = p.getY();
        t.toZ = p.getZ();
        t.toVx = p.getDeltaMovement().x;
        t.toVz = p.getDeltaMovement().z;
        int[] c = TAKEOFF.computeIfAbsent(t.toBy + "/" + t.toLeg.name().charAt(0), k -> new int[3]);
        c[0]++;
        if (t.gateHit) c[1]++;
    }

    private static void record(ServerPlayer p, BotInput in, int fwd, int str, boolean jump, boolean sneak, boolean sprintKey, int now) {
        var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
        double d = nearest(p, nav);
        Trace t = in.ledge;
        int overlap = p.level().getEntities(p, p.getBoundingBox().inflate(0.05), e -> e.isPushable() && !e.isSpectator()).size();
        t.ring[t.ringAt++ % RING] = String.format(Locale.ROOT, "t%d %.2f,%.2f v%.2f,%.2f,%.2f g%s k%d/%d%s%s%s pre %d/%d yaw %.0f pose%s by %s leg %s edge %.2f mates %d push %d ovl %d hurt %d hold %s sw %d guard %s%s refused %s approved %d",
                now, p.getX(), p.getZ(), p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, p.onGround() ? "1" : "0", fwd, str, jump ? " J" : "", sneak ? " N" : "", sprintKey ? " R" : "",
                in.forward, in.strafe, p.getYRot(), p.isCrouching() ? "N" : "-", in.moveBy + (in.keysNow ? "" : " SCREEN") + (in.netActive ? " NET" : ""),
                t.legNow.name().charAt(0) + (in.legWhy == null ? "" : ":" + in.legWhy), d, mates(p), in.pushes, overlap, p.hurtTime,
                Double.isNaN(in.guard.holdY) ? "-(" + in.guard.holdWhy + ")" : String.format(Locale.ROOT, "%.0f", in.guard.holdY), in.sweeps, in.guard.last, in.guard.skippedNow ? " SKIP" : "",
                in.walkRefused, in.approvedFall);
    }

    private static double nearest(ServerPlayer p, io.github.noncontextual.playerecho.brain.data.NavParams nav) {
        McBlockGrid g = EdgeYield.probeGrid(p);
        try {
            return LedgeEnvelope.nearest(g, p.getX(), Mth.floor(p.getY() + 0.01), p.getZ(), 2, nav.maxFall(), nav.maxFallWater());
        } finally {
            if (Lean.INPUT) g.memoClose();
        }
    }

    /** 拦下的那一跳也按来源记（InputTick.head 在闸拦下时调） */
    static void held(BotInput in) {
        in.ledge.holds++;
        TAKEOFF.computeIfAbsent((in.jumpBy == null ? "?" : in.jumpBy) + "/" + in.ledge.legNow.name().charAt(0), k -> new int[3])[2]++;
    }

    /** InputTick.tail 移动包结算之后：着地刷新脚高；离地后比最近着地处低 FALL_REPORT 格以上就报一次 */
    static void afterMove(ServerPlayer p, BotInput in, int now) {
        Trace t = in.ledge;
        if (p.hurtTime >= 9) t.hurtAt = now;
        if (p.onGround() || p.isInWater() || p.onClimbable() || p.isPassenger() || p.getAbilities().flying) {
            if (t.air && p.onGround() && t.airLeg == Leg.FREE && t.groundY - p.getY() > DROP_REPORT) drop(p, in, t, now);
            t.groundY = p.getY();
            t.air = t.reported = false;
            return;
        }
        if (!t.air) {
            t.air = true;
            t.airTick = now;
            t.airLeg = t.legNow;
            t.airJump = t.toTick == now;
            t.airBy = in.moveBy;

        }
        if (t.reported || Double.isNaN(t.groundY) || t.groundY - p.getY() <= FALL_REPORT) return;
        t.reported = true;
        t.falls++;
        falls++;
        if (t.airLeg != Leg.LEAVE) fallsFree++;
        String src = t.airJump ? "jump:" + t.toBy : "walkoff:" + (in.moveBy == null ? "-" : in.moveBy);
        FALLS.merge(src + "/" + t.airLeg.name().charAt(0), 1, Integer::sum);
        ModLog.LOG.info(String.format(Locale.ROOT,
                "[ledge] fall %s >%.0f left ground t=%d (%d ago) %s leg=%s at %.2f,%.2f,%.2f%s glide=%s",
                p.getName().getString(), FALL_REPORT, t.airTick, now - t.airTick, src, t.airLeg, p.getX(), t.groundY, p.getZ(),
                t.airJump ? String.format(Locale.ROOT, " | takeoff %.2f,%.2f,%.2f v=%.2f,%.2f sprint=%s mates=%d envelope=%s/%s guardGate=%s guard=%s skip=%s approvedFall=%d",
                        t.toX, t.toY, t.toZ, t.toVx, t.toVz, t.toSprint, t.toMates, t.toRan ? "ran" : "-", t.toHit ? "HIT" : "clear", t.toGate, t.toGuard, t.toSkip, t.toApproved) : "",
                p.isFallFlying()));
        if (tracing()) ModLog.LOG.info("[ledge] trace {}:{}", p.getName().getString(), recent(p));
    }

    /** 诊断开着时（debug 类别 ledge）最近 RING tick 的按键与靠边判断 */
    public static String recent(ServerPlayer p) {
        Trace t = BotInput.of(p).ledge;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < RING; i++) {
            String s = t.ring[(t.ringAt + i) % RING];
            if (s != null) b.append(" || ").append(s);
        }
        return b.toString();
    }

    /** 自由下台一次（melee_edge_1207 §6）：按原因记数；诊断开着时打一行，带离地前后的逐 tick 记录 */
    private static void drop(ServerPlayer p, BotInput in, Trace t, int now) {
        String cause = t.hurtAt >= t.airTick - KNOCK_WINDOW ? "knock" : t.airJump ? "jump:" + t.toBy : "walk:" + (t.airBy == null ? "-" : t.airBy);
        DROPS.merge(cause, 1, Integer::sum);
        if (!tracing()) return;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < RING; i++) {
            String s = t.ring[(t.ringAt + i) % RING];
            if (s != null && Integer.parseInt(s.substring(1, s.indexOf(' '))) >= t.airTick - DROP_TAIL) b.append(" || ").append(s);
        }
        ModLog.LOG.info(String.format(Locale.ROOT, "[ledge] drop %s depth=%.2f cause=%s left t=%d air %d hurt %d ago at %.2f,%.2f,%.2f hold=%s trace:%s",
                p.getName().getString(), t.groundY - p.getY(), cause, t.airTick, now - t.airTick, t.hurtAt == Integer.MIN_VALUE ? -1 : now - t.hurtAt,
                p.getX(), p.getY(), p.getZ(), Double.isNaN(in.guard.holdY) ? "-" : String.format(Locale.ROOT, "%.0f", in.guard.holdY), b));
    }
}
