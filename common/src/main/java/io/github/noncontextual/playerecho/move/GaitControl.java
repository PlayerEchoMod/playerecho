package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Range;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.Gait;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 步态 / 追击输入（NAVIGATION.md §5.1）：原 Navigator 的 GAIT 块（arch_split_0806 §2.4 第 2 步），每兵一份由 Navigator 持有并委托。
 * 只读本 tick 的目的地（Navigator.lastDest，由调用方传入），走路仍经 Walk.walk
 */
final class GaitControl {

    /** 步态习惯（NAVIGATION.md §5.1）；null = 旧行为（照调用方的疾跑、只在上台阶 / 撞墙 / 水里按空格），重锤指挥官用 */
    private Gait gait;
    /** 本 tick 宿主给的追打信息：目标离我而去的速度（看到的）、到目标的水平距离；本 tick 的步态情境 */
    private double radialSpeed, targetDist = Double.POSITIVE_INFINITY, leaderSpeed;
    private boolean suppressCrit;
    private Gait.Context gaitCtx;
    /** 这一趟赶路的目的地与最近一次走路的 tick（Gait.newTrip 的判定） */
    private Vec3 tripDest;
    private int lastGaitTick = Integer.MIN_VALUE / 2;
    /** 目的地还会往前挪的距离（格）：跟首领按首领速度、追打按目标离我而去的径向速度，× near.leaderLookahead（Gait.tripAhead） */
    private double tripAhead;

    void gait(Gait g) {
        gait = g;
    }

    Gait gait() {
        return gait;
    }

    /** 宿主每次 moveTo 前：追打目标时目标离我而去的速度（格 / tick，按看到的位置）与水平距离；不追打时不调 */
    void chaseInput(double radialSpeed, double targetDist) {
        this.radialSpeed = radialSpeed;
        this.targetDist = targetDist;
    }

    /** 宿主近战段每 tick：true = 这一 tick 不判追击留暴击（4i 超车途中，那一跳打不到，松疾跑只会掉速） */
    void suppressCrit(boolean on) {
        suppressCrit = on;
        if (on && gait != null) gait.cancelCrit();
    }

    /** 宿主跟随首领（无目标）时每次 moveTo 前：看到的首领水平速度（格 / tick），步态按首领还要走的路程判近远（4f）；只管这一次 moveTo */
    void travelInput(double leaderSpeed) {
        this.leaderSpeed = leaderSpeed;
    }

    /** 追击时松了疾跑、还在空中等着暴击（快照门 host.chaseCrit，NAVIGATION.md §5.1） */
    boolean critSetup(ServerPlayer p) {
        return gait != null && gait.critSet() && !p.onGround() && !noCrit(p);
    }

    /**
     * 原版打不出暴击的身体状态（水里、攀爬、骑乘；同 CritTiming.ready 的门）：这时不留暴击、已留的作废。
     * 踩水的兵一直不着地，不清的话 host.chaseCrit 一直为真，engage 偏好表只剩 critTiming，而 critTiming 在水里不可用，主技能槽谁也不选（12-01 录像斧对斧 16.8 s 不出手）
     */
    private static boolean noCrit(ServerPlayer p) {
        return p.isInWater() || p.onClimbable() || p.isPassenger();
    }

    /** 宿主每 tick 开头：着地就结束这次腾空的留暴击（交战中不走路径跟随时也要清，审计 #7） */
    void observe(ServerPlayer p) {
        if (gait != null) gait.ground(p.onGround() || noCrit(p));
    }

    /**
     * 追击留暴击的判定也在落进触及的那一 tick 做（那一 tick 近战段不再走路，stride 不会被调；审计 #6）：
     * 宿主在近战段分支之前调，按上一次的步态情境与本 tick 的追打信息
     */
    void critTick(ServerPlayer p, Vec3 lastDest) {
        if (gait == null || gaitCtx == null || suppressCrit) return;
        int setups = gait.critSetups();
        gait.critRelease(gaitCtx, p.onGround() || noCrit(p), p.getDeltaMovement().y, targetDist, Range.MELEE_REACH, closing(p, lastDest), p.level().getServer().getTickCount());
        if (InputSession.debug && gait.critSetups() > setups) {
            ModLog.LOG.info("[gait] {} chase crit setup at dist {} (entering reach)", p.getName().getString(), String.format(java.util.Locale.ROOT, "%.2f", targetDist));
        }
    }

    /** Navigator.tick 开头：步态新一趟判定与本 tick 的步态情境；消费首领速度 latch */
    void newTick(ServerPlayer p, Vec3 dest, boolean hasTarget, int now) {
        if (gait != null) {
            // 新的一趟：停下过 5 tick 以上（moveTo 没被调）或目的地挪了 3 格以上
            if (now - lastGaitTick > 5 || tripDest == null || tripDest.distanceToSqr(dest) > 9) {
                gait.newTrip();
                tripDest = dest;
            }
            lastGaitTick = now;
            gaitCtx = gait.context(hasTarget, Math.hypot(dest.x - p.getX(), dest.z - p.getZ()), hasTarget ? radialSpeed : 0,
                    !hasTarget ? leaderSpeed : 0);
            // 跟着在走的首领时还要走的路程（同 Gait 的近 / 远判定）：快到站位不起跳要按它算，不然首领一直在走时阵位总在几格内，一路都不跳；
            // 追打同理按目标离我而去的速度算（A3：追疾跑逃的人时接近点总在 5 格上下，原先恒 0 就停跳平跑）
            tripAhead = Gait.tripAhead(hasTarget, radialSpeed, leaderSpeed, Navigator.gaitParams().leaderLookahead());
        }
        leaderSpeed = 0;
    }

    /** 本 tick 没有追打目标（Navigator.tick 里原位调） */
    void noTarget() {
        targetDist = Double.POSITIVE_INFINITY;
    }

    /**
     * 步态（NAVIGATION.md §5.1）：走向 to，疾跑与否、连跳与否由本兵的步态链定。jumpToward 非空 = 朝它有一段直路（straight 格），可以考虑起跳。
     * 硬限制：在地面、不在水里、没撞墙、没在用物品、路径这一 tick 没要求别的跳，且起跳方向、当前朝向、当前速度方向三条线前方都不 BLOCKED；
     * 其余（直路格数、朝向偏差、头顶低不低）交给 Gait 的起跳 logistic。jump = 路径要求的跳（上台阶、撞墙）照按。追击时在下落段按习惯松疾跑留暴击
     */
    record Body(Vec3 position, Vec3 velocity, float yaw, boolean clientSprint, boolean step, boolean gait) {
        static Body read(ServerPlayer player) {
            boolean step = player.onGround() && !player.isInWater() && !player.horizontalCollision;
            return new Body(player.position(), player.getDeltaMovement(), player.getYRot(),
                    BotInput.clientSprinting(player), step, step && !player.isUsingItem());
        }
    }

    record JumpGeometry(Body body, Vec3 toward, int ahead, boolean step, Gait.Clearance clearance, double angle) {
        static JumpGeometry compute(McBlockGrid grid, Body body, Vec3 toward, int ahead) {
            Vec3 pos = body.position;
            Vec3 velocity = body.velocity;
            double dx = toward.x - pos.x, dz = toward.z - pos.z, distance = Math.hypot(dx, dz);
            double ux = dx / Math.max(1e-6, distance), uz = dz / Math.max(1e-6, distance);
            boolean step = io.github.noncontextual.playerecho.brain.control.nav.StepUp.jumpNow(grid, pos.x, pos.y, pos.z,
                    ux, uz, velocity.x * ux + velocity.z * uz, body.clientSprint, distance);
            double bearing = Ballistics.yawTo(dx, dz);
            var clear = body.gait && distance >= 1 ? GaitControl.clearance(grid, pos, velocity, body.yaw, dx, dz, ahead) : null;
            return new JumpGeometry(body, toward, ahead, step, clear, Math.abs(Mth.wrapDegrees(bearing - body.yaw)));
        }
    }

    private static Gait.Clearance clearance(McBlockGrid grid, Vec3 pos, Vec3 velocity, float yawDegrees, double dx, double dz, int ahead) {
        double yaw = yawDegrees * Mth.DEG_TO_RAD;
        var toward = Gait.clearAhead(grid, pos.x, pos.y, pos.z, dx, dz, ahead);
        var facing = Gait.clearAhead(grid, pos.x, pos.y, pos.z, -Mth.sin(yaw), Mth.cos(yaw), ahead);
        var moving = Math.hypot(velocity.x, velocity.z) < 0.05 ? Gait.Clearance.OPEN
                : Gait.clearAhead(grid, pos.x, pos.y, pos.z, velocity.x, velocity.z, ahead);
        double tx = velocity.x - Mth.sin(yaw) * 0.2, tz = velocity.z + Mth.cos(yaw) * 0.2;
        var launch = Gait.clearAhead(grid, pos.x, pos.y, pos.z, tx, tz, ahead);
        if (toward == Gait.Clearance.BLOCKED || facing == Gait.Clearance.BLOCKED
                || moving == Gait.Clearance.BLOCKED || launch == Gait.Clearance.BLOCKED) return Gait.Clearance.BLOCKED;
        if (toward == Gait.Clearance.LOW || facing == Gait.Clearance.LOW
                || moving == Gait.Clearance.LOW || launch == Gait.Clearance.LOW) return Gait.Clearance.LOW;
        return Gait.Clearance.OPEN;
    }

    void stride(McBlockGrid g, ServerPlayer p, Vec3 to, boolean sprint, boolean jump, Vec3 jumpToward, double straight, Vec3 lastDest,
                JumpGeometry geometry) {
        // W3 R3 L3：两格高的巷道里撞墙 / 上台阶的跳顶头截断到 0.2 格，抬不过去，跳了只碰头（ac_rfa_cave 洞底撞顶跳 9–19 次）
        if (jump && p.onGround() && !p.isInWater() && !p.onClimbable() && !BotInput.of(p).hopPays(p)) jump = false;
        if (gait == null) {
            Walk.walk(p, to, sprint, jump, false);
            return;
        }
        boolean ground = p.onGround();
        Gait.Jump opp = Gait.Jump.NONE;
        // 快到目的地了不起跳：一次疾跑跳水平约 4 格，离目的地不到这么远时跳了会冲过站位，落地站在外面（AC-HOME-1：4x 之后兵平均比自己的站位远 1–3 格）
        boolean roomToJump = lastDest == null || Gait.roomToJump(Math.hypot(lastDest.x - p.getX(), lastDest.z - p.getZ()), tripAhead);
        if (jumpToward != null && roomToJump && ground && !jump && !p.isInWater() && !p.horizontalCollision && !p.isUsingItem()) {
            // 起跳加速度沿下一 tick 的朝向，惯性沿当前速度：起跳方向、当前朝向、当前速度方向三条线都要安全（审计 #8）
            double dx = jumpToward.x - p.getX(), dz = jumpToward.z - p.getZ();
            int ahead = Navigator.gaitParams().aheadBlocks();
            if (geometry != null && geometry.clearance != null && geometry.ahead == ahead && geometry.toward.equals(jumpToward)) {
                opp = new Gait.Jump(geometry.clearance, straight, geometry.angle);
            } else {
                double bearing = Ballistics.yawTo(dx, dz);
                var clear = clearance(g, p.position(), p.getDeltaMovement(), p.getYRot(), dx, dz, ahead);
                opp = new Gait.Jump(clear, straight, Math.abs(Mth.wrapDegrees(bearing - p.getYRot())));
            }
        }
        int setups = gait.critSetups();
        if (!suppressCrit) gait.critRelease(gaitCtx, ground || noCrit(p), p.getDeltaMovement().y, targetDist, Range.MELEE_REACH, closing(p, lastDest), p.level().getServer().getTickCount());
        if (InputSession.debug && gait.critSetups() > setups) {
            ModLog.LOG.info("[gait] {} chase crit setup at dist {}", p.getName().getString(), String.format(java.util.Locale.ROOT, "%.2f", targetDist));
        }
        Gait.Out o = gait.tick(gaitCtx, sprint, ground, opp);
        // 追击跑不快的过程数据（AC-GAIT-3，11-05 夜：追击水平速度只有 0.10–0.15）：每 10 tick 采样一次（实机 4 行 / tick）；
        // 限频（tick_profile.md §15 A）：疾跑 / 跳的输入与步态输出、有没有起跳方向、原版疾跑标志、饿不饿（food ≤ 6 跑不了）没变的采样最多每 CHASE_EVERY tick 一行
        int now = InputSession.debug ? p.level().getServer().getTickCount() : 1;
        if (InputSession.debug && now % 10 == 0) {
            long sig = Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(Dbg.sig(0, sprint), o.sprint), jump), o.jump), jumpToward != null), p.isSprinting()),
                    p.getFoodData().getFoodLevel() > 6);
            if (CHASE_LOG.pass(p, sig, now)) {
                Vec3 v = p.getDeltaMovement();
                ModLog.LOG.info("[gait-chase] {} sprintIn={} gaitSprint={} jumpIn={} gaitJump={} jumpToward={} opp={} ground={} food={} vanillaSprinting={} hv={} dist={}{}",
                        p.getName().getString(), sprint, o.sprint, jump, o.jump, jumpToward != null, opp, ground, p.getFoodData().getFoodLevel(), p.isSprinting(),
                        String.format(java.util.Locale.ROOT, "%.3f", Math.hypot(v.x, v.z)), String.format(java.util.Locale.ROOT, "%.2f", targetDist), CHASE_LOG.suffix());
            }
        }
        if (o.jump && !jump) BotInput.of(p).jumpBy = "gait";
        else if (jump) BotInput.of(p).jumpBy = "path";
        BotInput bi = BotInput.of(p);
        if (!sprint && bi.sprintOffWhy == 0) bi.sprintOffWhy = 1;
        else if (sprint && !o.sprint) bi.sprintOffWhy = gait.critSet() ? 9 : 8;
        Walk.walk(p, to, sprint && o.sprint, jump || o.jump, false, gait.critSet());
    }

    /** [gait-chase] 的限频：N = 40 tick（2 秒，同一状态下每兵每 2 秒至少一行速度 / 距离样本） */
    static final int CHASE_EVERY = 40;
    private static final Dbg.Gate CHASE_LOG = new Dbg.Gate(CHASE_EVERY);

    /** 我朝目标的水平速度 − 目标离我而去的速度（格 / tick，正 = 在拉近）；不追打目标时 0 */
    private double closing(ServerPlayer p, Vec3 lastDest) {
        if (!Double.isFinite(targetDist) || lastDest == null) return 0;
        double dx = lastDest.x - p.getX(), dz = lastDest.z - p.getZ(), h = Math.hypot(dx, dz);
        Vec3 v = p.getDeltaMovement();
        return (h < 1e-6 ? 0 : (v.x * dx + v.z * dz) / h) - radialSpeed;
    }
}
