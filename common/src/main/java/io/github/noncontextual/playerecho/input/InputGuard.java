package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.core.MoveGuard;
import io.github.noncontextual.playerecho.brain.mech.GuardWorld;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.ArrayDeque;
import java.util.Locale;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.Lean;

/**
 * 输入层的后果检查（end_campaign §2.0）接在 InputTick.head 里、这一帧的键写进 travel 之前：所有技能的移动键都过这一关。
 * 推演本身在 {@link MoveGuard}；这里管门控（有移动键、3 格内有不安全落点）、缓存、档位失误、诊断与计数
 */
public final class InputGuard {
    /** 性能门的半径（格） */
    static final int NEAR = 3;
    /** 缓存：键（含朝向、计划）不变、位置变化 ≤ 0.1 格时沿用；最多沿用几 tick（地形会变：搭路、别人放块） */
    static final double CACHE_MOVE = 0.1;
    static final int CACHE_TICKS = 5;
    /**
     * 档 1 / 2 一次"要拦"的连续段里跳过检查（失误）的概率 × 每兵 mistake.scale；档 3 不跳过（完美体，作者 10-29）。
     * 数值 AI 助手代定，end_campaign §2.0（测完阶段 A 再定）
     */
    static final double SKIP_T1 = 0.10, SKIP_T2 = 0.04;
    /** 对照开关：-Dfakesoldiers.moveGuard=false 或环境变量 MOVE_GUARD_OFF 时整层不查（改前改后对比） */
    public static final boolean OFF_DEFAULT = "false".equals(SwitchRegistry.property("fakesoldiers.moveGuard")) || System.getenv("MOVE_GUARD_OFF") != null;
    public static boolean OFF = OFF_DEFAULT;
    static final int DIAG = 8;
    /** debug 类别 input：每次拦下都写一行日志（查漏填的计划落点；不开 debug，免得 debug 改变别的行为） */
    static final boolean LOG = io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on;

    private InputGuard() {}

    /** 每兵状态（放在 BotInput 上） */
    public static final class State {
        /** 本 tick 技能申请里的计划（InputWriter / Navigator 写；release 清） */
        public MoveGuard.Plan plan;
        /** A cliff-only aim precheck was deferred for the actual granted final Descend Drop. */
        boolean deferredDrop;
        /** 档位失误：这名兵的跳过概率（宿主每 tick 写）；当前这段"要拦"是不是在失误跳过、上一 tick 是否要拦 */
        public double skipP;
        /** 近战要守的脚下格高（melee_edge_1207 §2.3，宿主 Soldier.write 写 WallGuard.holdY；不在 release 清）：身体扫掠的回程代价；NaN = 不守 */
        public double holdY = Double.NaN;
        /** 诊断（debug 类别 ledge，宿主写）：holdY 为 NaN 的原因 */
        public String holdWhy;
        boolean skipping, wanted;
        /** 本 tick 因失误跳过而放行（LedgeGuard 记账） */
        public boolean skippedNow;
        /** 失误抽签的随机流：宿主（BotUnit.edgeRng，按兵种子）每 tick 和 skipP 一起写；没写过时 skipP 也是 0，不抽 */
        public java.util.Random rng;
        /** 计数（GameTest 照报）：推演次数、过门次数、拦下、失误跳过、计划落点相符放行、飞行段放行、跳坑助跑放行、缓存命中、缺计划的放行落差 */
        public int sims, gated, blocks, skips, planned, flights, leaps, bridges, cacheHits, noPlan;
        public long nanos;
        /** 本 tick 检查的简述（GameTest 逐 tick 轨迹用）；不查为 null */
        public String last;
        /** 最近几次被拦（tick 技能 原键 → 改后键 推演） */
        public final ArrayDeque<String> recent = new ArrayDeque<>();
        /** 门控缓存 */
        long gateKey = Long.MIN_VALUE;
        int gateTick;
        boolean gate;
        /** 推演缓存 */
        public MoveGuard.Keys cKeys;
        MoveGuard.Plan cPlan;
        int cApproved;
        boolean cDeferredDrop;
        float cYaw;
        boolean cGround;
        Vec3 cPos;
        public int cTick;
        public MoveGuard.Verdict cVerdict;
    }

    /**
     * 这一帧的键过检查；返回要用的键（不改返回 null）。sprinting = 客户端疾跑标志（travel 用的那份）
     */
    static MoveGuard.Keys check(ServerPlayer p, BotInput in, int fwd, int str, boolean jump, boolean sprintKey, boolean sneak) {
        State s = in.guard;
        MoveGuard.Keys k = new MoveGuard.Keys(fwd, str, jump, sprintKey, sneak);
        boolean deferred = s.deferredDrop;
        boolean wanted = false;
        s.last = null;
        s.skippedNow = false;
        McBlockGrid g = null;
        try {
            if (!k.moves()) return null;
            if (OFF || p.isPassenger() || p.isFallFlying() || p.getAbilities().flying || p.isInWater() || p.isInLava() || p.onClimbable()
                    || p.isSpectator() || p.hasEffect(MobEffects.LEVITATION) || p.hasEffect(MobEffects.SLOW_FALLING))
                return deferred ? stopDeferred(s, k, "unavailable") : null;
            MoveGuard.Plan plan = s.plan;
            if (deferred && (plan == null || plan.land() == null || plan != in.descendDropPlan)) return stopDeferred(s, k, "planChanged");
            if (plan != null && plan.flight()) {
                s.flights++;
                return null;
            }
            // 搭路（倒退搭路、阶梯、斜搭、越边挂着）：执行器按技法自己点潜行、在越边那一 tick 放块，悬崖判定本来就放行它（hazardAhead）；
            // 推演里没有"这一 tick 之后放下的块"和技法的潜行节奏，按普通移动查会把每一步都拦下（int087 Q5：AC-BRIDGE-5 / 8 / 10 / far）
            if (in.leg == LedgeGuard.Leg.EDGE_WORK) {
                if (deferred) return stopDeferred(s, k, "edgeWork");
                s.bridges++;
                return null;
            }
            // 跳坑（路径规划出的 leap）的助跑与空中：不推演否决（助跑最后一拍的"按 1 tick 再滑到停"会被推演成滑进坑里）；朝向不对由执行处先转头（babel_fixes_1105.md §1）。
            // 起跳那一 tick 由起跳闸按落点核对（LedgeGuard.leapSafe，偏开实测偏差的角度也要落在有支撑处，不然停在坑边）
            if (in.leaping()) {
                if (deferred) return stopDeferred(s, k, "leap");
                s.leaps++;
                return null;
            }
            int now = p.level().getServer().getTickCount();
            var nav = io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav;
            long gk = p.blockPosition().asLong();
            // The existing cliff probe is already a positive danger witness: no second nearby scan.
            if (!deferred && (gk != s.gateKey || now - s.gateTick >= CACHE_TICKS)) {
                // 7 × 7 列逐列 standable（JFR law215：约 1.4 ms / tick，几乎全在活世界的碰撞查询）：§15 B 走共享几何记忆
                g = EdgeYield.probeGrid(p);
                s.gate = GuardWorld.unsafeNear(g, p.getX(), p.getY(), p.getZ(), NEAR, nav.maxFall());
                s.gateKey = gk;
                s.gateTick = now;
            }
            if (!deferred && !s.gate) return null;
            s.gated++;
            if (in.approvedFall > nav.maxFall() && plan == null) s.noPlan++;
            MoveGuard.Verdict v;
            Vec3 pos = p.position();
            if (s.cVerdict != null && deferred == s.cDeferredDrop && k.equals(s.cKeys) && plan == s.cPlan && in.approvedFall == s.cApproved && p.getYRot() == s.cYaw && p.onGround() == s.cGround
                    && now - s.cTick <= CACHE_TICKS && pos.distanceToSqr(s.cPos) <= CACHE_MOVE * CACHE_MOVE) {
                v = s.cVerdict;
                s.cacheHits++;
            } else {
                long t0 = System.nanoTime();
                if (g == null) g = EdgeYield.probeGrid(p);
                v = deferred ? MoveGuard.guardDrop(new GuardWorld(p, g), body(p, in), k, plan, nav.maxFall(), in.approvedFall)
                        : MoveGuard.guard(new GuardWorld(p, g), body(p, in), k, plan, nav.maxFall(), in.approvedFall);
                s.nanos += System.nanoTime() - t0;
                s.sims++;
                s.cVerdict = v;
                s.cKeys = k;
                s.cPlan = plan;
                s.cApproved = in.approvedFall;
                s.cDeferredDrop = deferred;
                s.cYaw = p.getYRot();
                s.cGround = p.onGround();
                s.cPos = pos;
                s.cTick = now;
            }
            s.last = (deferred ? "dropChecked " : "") + k + ">" + v.keys() + " " + v.before() + (v.changed() ? " after " + v.after() : "");
            if (!v.changed()) {
                if (plan != null && !v.before().safe()) s.planned++;
                return null;
            }
            wanted = true;
            // 档 1 / 2 的失误：一段连续"要拦"开头抽一次，抽中这一段都不拦
            if (!deferred && !s.wanted) s.skipping = s.skipP > 0 && s.rng != null && s.rng.nextDouble() < s.skipP;
            // 失误照作者 10-29「手误可以给低级 bot 复制」：抽中的这一段不拦，后果要命的也一样（要不要对要命的后果例外待作者裁决，ledge_guard §5）
            if (!deferred && s.skipping) {
                s.skips++;
                s.skippedNow = true;
                return null;
            }
            s.blocks++;
            String line = String.format(Locale.ROOT, "t%d %s %s -> %s sim %s%s", now, in.moveBy == null ? "-" : in.moveBy, k, v.keys(), v.before(),
                    plan == null ? "" : " plan " + plan.why() + "@" + fmt(plan.land()));
            if (s.recent.size() >= DIAG) s.recent.pollFirst();
            s.recent.addLast(line);
            if (InputSession.debug || LOG) ModLog.LOG.info("[moveGuard] {} {} bridge={}/{} pillar={} leap={} descend={} approved={}", p.getName().getString(), line,
                    in.bridgeRun, in.bridgeEdge, in.pillarJump, in.leap, in.leg, in.approvedFall);
            return v.keys();
        } finally {
            s.wanted = !deferred && wanted;
            if (g != null && Lean.INPUT) g.memoClose();
        }
    }

    private static MoveGuard.Keys stopDeferred(State s, MoveGuard.Keys k, String reason) {
        s.blocks++;
        s.last = "dropHeld " + reason;
        return new MoveGuard.Keys(0, 0, false, false, k.sneak());
    }

    private static String fmt(io.github.noncontextual.playerecho.brain.core.Vec3 v) {
        return v == null ? "-" : String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)", v.x(), v.y(), v.z());
    }

    /** 移动速度属性（含药水效果），去掉疾跑的 ×1.3 */
    public static double baseSpeed(ServerPlayer p) {
        double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        return p.isSprinting() ? speed / 1.3 : speed;
    }

    /** 推演用的身体：自己的位置、速度、着地、已摔距离、本 tick travel 的朝向（客户端本地预测自己的移动，没有感知延迟） */
    static MoveGuard.Body body(ServerPlayer p, BotInput in) {
        Vec3 v = p.getDeltaMovement();
        double speed = baseSpeed(p);
        double inputK = p.isUsingItem() ? p.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT).speedMultiplier() : 1;
        // 位置按碰撞箱取：原版移动从碰撞箱出发（移动包回放后碰撞箱可能还停在上一处，GameTest ac_move_guard_1 实测落在桥头外 0.06 格的"空中"）
        net.minecraft.world.phys.AABB b = p.getBoundingBox();
        return new MoveGuard.Body((b.minX + b.maxX) / 2, b.minY, (b.minZ + b.maxZ) / 2, v.x, v.y, v.z, p.onGround(), p.fallDistance, p.getYRot(),
                in.sprinting.client(), speed, inputK, p.getAttributeValue(Attributes.SNEAKING_SPEED));
    }

    /** /playerecho unit &lt;兵&gt; why 的一行 */
    public static String why(BotInput in) {
        State s = in.guard;
        return String.format(Locale.ROOT, "后果检查：拦 %d 次（失误跳过 %d、计划落点相符放行 %d、飞行段 %d、搭路 %d、缺计划 %d）；推演 %d 次 / 过门 %d 次 / 缓存 %d；最近：%s",
                s.blocks, s.skips, s.planned, s.flights, s.bridges, s.noPlan, s.sims, s.gated, s.cacheHits, s.recent.isEmpty() ? "无" : String.join(" | ", s.recent));
    }

    /** 档位失误的跳过概率（宿主每 tick 给）：档按 tier.base 四舍五入 */
    public static double skipChance(double tier, double mistakeScale) {
        long t = Math.round(tier);
        double base = t >= 3 ? 0 : t == 2 ? SKIP_T2 : SKIP_T1;
        return Math.max(0, Math.min(1, base * Math.max(0, mistakeScale)));
    }
}
