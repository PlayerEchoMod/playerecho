package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InputHazard;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.LedgeGuard;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 路径步骤执行（arch_split_0806 §2.2 / §2.4 第 5 步）：原 Navigator.execute——按 PathFollow.Drive 翻译成按键、挖、放、垫、开门、爬梯。
 * 挖掘状态在这里的挖掘原子（DigAtom）里，放块失败由放块原子（PlaceAtom，Navigator 持有、与 BridgeRun 共用）判；作废路径经 PlanState.invalidate、
 * 失败边经 PlanState.failEdge；垫柱 / 挖掘失败的规划一侧（pillarFailed、stepFailed）、进度时间戳与看路许可经 Host 回到 Navigator
 */
final class StepExecutor {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NullTuning TUNE() {
        return NullTuning.get();
    }

    /** Navigator 一侧 */
    interface Host {
        /** editTick = now（挖 / 搭 / 垫这一 tick） */
        void markEdit(int now);

        /** mineTick = now（挖这一 tick） */
        void markMine(int now);

        /** 本 tick 的目的地（Navigator.lastDest） */
        Vec3 lastDest();

        /** 本 tick 的看路许可（Navigator.grantLookFree：marchLookFree 判据 + R6-8 朝向偏离），to = 本 tick 走向的点 */
        void lookFree(boolean flat, boolean narrow, double straight, ServerPlayer p, Vec3 to, int now);

        /** 步态走位（Navigator.stride → GaitControl） */
        void stride(McBlockGrid g, ServerPlayer p, Vec3 to, boolean sprint, boolean jump, Vec3 jumpToward, double straight);

        /** 每兵习惯：离边多远开始潜行 */
        double sneakFrom();

        /** 本兵的通用失败记忆（BotUnit 构造后注入，用时现取） */
        io.github.noncontextual.playerecho.brain.core.AtomFailMemory atomFails();

        /** 挖掘原子失败的寻路一侧（Navigator.mineFailed → stepFailed） */
        void mineFailed(ServerPlayer p, int now);

        /** 这一格的放块原子（Navigator.placeAtom，与 BridgeRun 共用） */
        io.github.noncontextual.playerecho.brain.core.PlaceAtom placeAtom(BlockPos at, ServerPlayer p);

        /** 放块原子这一 tick 的结局要寻路处理（Navigator.placeEnded） */
        boolean placeEnded(ServerPlayer p, BlockPos at, io.github.noncontextual.playerecho.brain.core.PlaceAtom a, int now);

        void banPillar(BlockPos at, int now);

        void releaseClaim(ServerPlayer p);

        /** 一次垫柱失败（Navigator.pillarFailed） */
        void pillarFailed(ServerPlayer p, BlockPos at, boolean jumps, int now);
    }

    private final PlanState plan;
    private final QueueGate queue;
    private final BridgeRun runner;
    private final Host host;
    /** 跳坑起跳了、还没落地 */
    private boolean leaping;
    /** W3 R3 L3 #5：起跳那一 tick 定下的跳的方向（落点再往前 LEAP_CARRY 格）：落地前一直按前进 + 疾跑朝它 */
    private Vec3 leapAim;
    static final double LEAP_CARRY = 2;
    private BlockPos lastMine;
    /** 当前的挖掘原子（atoms_framework §7.3）：一格一个，换格或已结束就新开 */
    private io.github.noncontextual.playerecho.brain.core.DigAtom digAtom;
    private int pillarPauses, leapAborts;
    /**
     * 不疾跑跳 2 格坑起跳时沿跳的方向至少要的水平速度（实体存的速度，已乘地面摩擦 0.546；走路稳态 0.117，起跳那 tick 再加地面输入约 0.098）：
     * 0.06 起跳水平约 0.16，落回同高 12 tick 飞约 2.2 格，够 1.9（取走路一半留余量）
     */
    static final double LEAP2_SPEED = 0.06;
    /** TR1208 F4b：八向移动键一格的一半（度）：朝向偏出这么多，单按 W 已不是离要去方向最近的按键组合 */
    static final double STEER_SECTOR = 22.5;
    private io.github.noncontextual.playerecho.brain.control.nav.BuildCadence cadence = new io.github.noncontextual.playerecho.brain.control.nav.BuildCadence(0);

    private final Navigator.Host rules;

    StepExecutor(PlanState plan, QueueGate queue, BridgeRun runner, Host host, Navigator.Host rules) {
        this.rules = rules;
        this.plan = plan;
        this.queue = queue;
        this.runner = runner;
        this.host = host;
    }

    /** 每兵习惯（Navigator.building 的垫柱部分）：垫柱的歇手节奏 */
    void cadence(int rest) {
        cadence = new io.github.noncontextual.playerecho.brain.control.nav.BuildCadence(rest);
    }

    int pillarPauses() {
        return pillarPauses;
    }

    /** 测试 / 诊断：要助跑的跳坑因疾跑没起来而作废的次数（TODO 4zbh G3） */
    int leapAborts() {
        return leapAborts;
    }

    /** Navigator.digging */
    long digging() {
        return digAtom != null && !digAtom.finished() ? digAtom.cell() : Long.MIN_VALUE;
    }

    /** tick 开头（Navigator.tick 原位调）：落地清掉跳坑标记，还在空中就续按跳坑放行 */
    void carryLeap(ServerPlayer p) {
        if (p.onGround() || p.isInWater()) { leaping = false; leapAim = null; }
        else if (leaping) {
            BotInput.of(p).leap = true;
            BotInput.of(p).leave(null);
            // 起了跳就跳完（knockout #5：跳顶以后没人按前进，14 tick 只剩空气阻力 × 0.91，4 格坑差 0.5 格落空）
            if (leapAim != null) Walk.walk(p, leapAim, true, false, false);
        }
    }

    /** 走上一级的那一步：下一步就是（ASCEND / STAIR），或下一步同高平走、再下一步同向上一级；否则 null */
    static Path.Step upAhead(PathFollow f, Path.Step cur, Path.Step nxt) {
        if (nxt.kind() == Moves.Kind.ASCEND || nxt.kind() == Moves.Kind.STAIR) return nxt;
        if (nxt.kind() != Moves.Kind.WALK || nxt.y() != cur.y() || f.remaining() < 2) return null;
        Path.Step a = f.ahead(2);
        if (a.kind() != Moves.Kind.ASCEND && a.kind() != Moves.Kind.STAIR) return null;
        return a.x() - nxt.x() == nxt.x() - cur.x() && a.z() - nxt.z() == nxt.z() - cur.z() ? a : null;
    }

    void execute(McBlockGrid g, ServerPlayer p, Survival.State st, ServerLevel w, PathFollow.Drive d, boolean sprint, int now) {
        if ((d.action == PathFollow.Action.BRIDGE || d.action == PathFollow.Action.PILLAR) && !rules.placeAllowed(p)) {
            plan.invalidate(PlanState.Reason.TERRAIN_PERMISSIONS, now);
            return;
        }
        if (d.action == PathFollow.Action.MINE || d.action == PathFollow.Action.BRIDGE || d.action == PathFollow.Action.PILLAR) host.markEdit(now);
        if (d.action == PathFollow.Action.MINE) host.markMine(now);
        Vec3 aim = new Vec3(d.aimX, d.aimY, d.aimZ);
        if (d.climb) {
            BotInput in = BotInput.of(p);
            in.leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.path(
                    new io.github.noncontextual.playerecho.brain.core.Vec3(d.aimX, d.aimY, d.aimZ), "path.ladder"));
            BlockPos at=BlockPos.containing(d.aimX,d.aimY,d.aimZ);
            var chunk=w.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4);
            var ladder=chunk==null?Blocks.AIR.defaultBlockState():chunk.getBlockState(at);
            if(!ladder.is(Blocks.LADDER)){
                at=p.blockPosition();chunk=w.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4);
                ladder=chunk==null?Blocks.AIR.defaultBlockState():chunk.getBlockState(at);
            }
            // 看向梯墙而非正上方；水平对中与爬升分开，避免近极点保留的旧朝向把人带出梯列。
            double centerX=d.aimX,centerZ=d.aimZ;
            if(ladder.is(Blocks.LADDER)){
                var wall=ladder.getValue(net.minecraft.world.level.block.LadderBlock.FACING).getOpposite();
                BotInput.proposeFace(p, "step", new Vec3(at.getX()+.5+wall.getStepX(),p.getEyeY(),at.getZ()+.5+wall.getStepZ()));
                // 下行先离开梯子顶部的薄碰撞面；中心容差不能让脚一直压在顶缘上。
                if(d.down){centerX-=wall.getStepX()*.15;centerZ-=wall.getStepZ()*.15;}
            }else BotInput.proposeFace(p, "step", new Vec3(d.aimX,p.getEyeY(),d.aimZ));
            in.proposeMove("ladder", 0, 0);in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "ladder", false);in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "ladder", false);
            // 进入梯列时的横向余速会把人带出边缘，用速度反馈提前反向纠偏。
            double dx=2*(centerX-p.getX())-3*p.getDeltaMovement().x,dz=2*(centerZ-p.getZ())-3*p.getDeltaMovement().z;
            if(Math.hypot(dx,dz)>.12)BotInput.proposeSteer(p, "step", new Vec3(dx,0,dz));
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "ladder", d.jump);
            if(d.jump)in.jumpBy="ladder";
            return;
        }
        BlockPos at = new BlockPos(d.ax, d.ay, d.az);
        // 跳坑起跳后到落地前路径重找了（下一步不再是 PARKOUR）：照旧按跳坑放行悬崖判定，不在空中松 W 掉进坑里
        //（0.8.1 AC-BRIDGE-13：起跳后 6 tick 重找、空中 hazardAhead 吞掉 W，从 9.4 格摔下）
        if (p.onGround()) leaping = false;
        if (d.leap) leaping = true;
        else if (leaping && d.action == PathFollow.Action.NONE) {
            BotInput.of(p).leap = true;
            BotInput.of(p).leave(null);
        }
        switch (d.action) {
            case NONE -> {
                // 计划内的离地（end_campaign §2.0，ledge_guard §2）：这一步是离开当前支撑的那一步才声明 LEAVE（不是整条路）。跳坑的落点 = 下一个路点、
                // 走下去的落点 = DESCEND 那一格（预下落段是再下一步，R5-9），输入层核对推演落点；预下落段没有落点格时只免靠边姿态
                if (d.leap) BotInput.of(p).leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.path(
                        new io.github.noncontextual.playerecho.brain.core.Vec3(d.aimX, d.aimY, d.aimZ), "path.leap"));
                else if (d.dropPlan) BotInput.of(p).leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.path(
                        new io.github.noncontextual.playerecho.brain.core.Vec3(d.landX, d.landY, d.landZ), io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.PATH_DOWN));
                // 路径要求的上跳（上 1 格、跳上邻柱）落点 = 下一个路点：同样带计划落点，输入层按落点格核对（AC-BRIDGE-14：柱顶跳上台边那一步）
                else if (d.jump && d.aimY > p.getY() + 0.5) BotInput.of(p).leave(io.github.noncontextual.playerecho.brain.core.MoveGuard.Plan.path(
                        new io.github.noncontextual.playerecho.brain.core.Vec3(d.aimX, d.aimY, d.aimZ), "path.up"));
                else if (d.down) BotInput.of(p).leave(null);
                if (d.leap) {
                    // 跳坑：疾跑着冲到边上起跳，不让步态链改成走路或提前起跳
                    BotInput.of(p).leap = true;
                    // 4 格坑助跑不成（PathFollow.gap4Ahead / SprintJump.gap4：没在疾跑、太近、相位不对）：停在坑边，这一跳作废、记失败边重找（同下面的没疾跑）
                    if (d.leapAbort && p.onGround()) {
                        BotInput in = BotInput.of(p);
                        in.leap = false;
                        in.proposeMove("leapAbort", 0, 0);
                        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "leapAbort");
                        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "leapAbort");
                        leaping = false;
                        leapAborts++;
                        plan.failEdge(plan.follow.path().get(d.leapFrom), plan.follow.path().get(d.leapFrom + 1), now + TUNE().failEdgeTicks);
                        plan.invalidate(PlanState.Reason.LEAP_NO_SPRINT, now);
                        return;
                    }
                    // 起跳方向没对准：只转头，不按前进 / 跳 / 疾跑
                    if (p.onGround() && !PathFollow.aligned(p.getYRot(), Ballistics.yawTo(aim.x - p.getX(), aim.z - p.getZ()), Navigator.LEAP_ALIGN)) {
                        BotInput.proposeFace(p, "step", aim.add(0, 1.0, 0));
                        return;
                    }
                    // 到了起跳点速度不够这个坑（TODO 4zbh G3，运动学见 Moves.parkour）：3 格坑要疾跑；2 格坑不疾跑时沿跳的方向要有 LEAP2_SPEED（站着起跳跳不过）。
                    // 不够就不按前进跳进坑里，这一步作废、记失败边重找（饿、刚从潜行让位里出来、别人的路径）
                    // 11-13：没在疾跑时 2 格坑也不跳（原来沿跳的方向有 LEAP2_SPEED 就放行，实测 0.16 格 / tick 起跳、撞在对面方块侧面掉坑，AC-PARKOUR-HUNGRY-1 ②）
                    Path.Step from = plan.follow.path().get(plan.follow.index()), to = plan.follow.path().get(Math.min(plan.follow.path().size() - 1, plan.follow.index() + 1));
                    int gap = Math.max(Math.abs(to.x() - from.x()), Math.abs(to.z() - from.z())) - 1;
                    double along = (p.getDeltaMovement().x * Integer.signum(to.x() - from.x()) + p.getDeltaMovement().z * Integer.signum(to.z() - from.z()));
                    if (d.jump && p.onGround() && !BotInput.of(p).sprinting.client() && gap >= 2) {
                        BotInput in = BotInput.of(p);
                        in.leap = false;
                        in.proposeMove("leapAbort", 0, 0);
                        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST_NOT, "leapAbort");
                        in.require(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, io.github.noncontextual.playerecho.brain.control.KeyArbiter.Need.MUST, "leapAbort");
                        leaping = false;
                        leapAborts++;
                        plan.failEdge(from, to, now + TUNE().failEdgeTicks);
                        plan.invalidate(PlanState.Reason.LEAP_NO_SPRINT, now);
                        return;
                    }
                    // 起跳闸连着 LEAP_WAIT tick 没让这一跳过落点核对（挤着、偏着、落点窄）：这一步作废、记失败边重找（搭过去或绕路），不在坑边一直等
                    if (BotInput.of(p).ledge.leapHeldRun >= LedgeGuard.LEAP_WAIT) {
                        BotInput.of(p).ledge.leapHeldRun = 0;
                        leaping = false;
                        plan.failEdge(from, to, now + TUNE().failEdgeTicks);
                        plan.invalidate(PlanState.Reason.LEAP_UNSAFE, now);
                        return;
                    }
                    if (d.jump) {
                        BotInput.of(p).jumpBy = "leap";
                        double lx = aim.x - p.getX(), lz = aim.z - p.getZ(), ll = Math.max(1e-6, Math.hypot(lx, lz));
                        leapAim = new Vec3(aim.x + lx / ll * LEAP_CARRY, aim.y, aim.z + lz / ll * LEAP_CARRY);
                    }
                    Walk.walk(p, aim, true, d.jump, false);
                    BotInput.of(p).leap = true;
                    return;
                }
                // 退到 4 格坑的起步点了：松开按键站住（PathFollow 等速度落下来再转身起跑）
                if (d.backing && !d.forward) return;
                // TR1208 F4b（trench_1208.md §8）
                if (d.brake) {
                    BotInput in = BotInput.of(p);
                    BotInput.proposeFace(p, "step", aim.add(0, 1.0, 0));
                    in.proposeMove("brake", 0, 0);
                    in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "brake", false);
                    in.sprintOffWhy = 2;
                    return;
                }
                double ux = aim.x - p.getX(), uz = aim.z - p.getZ();
                if (d.jumpUp && p.onGround() && !PathFollow.aligned(p.getYRot(), Ballistics.yawTo(ux, uz), STEER_SECTOR)) {
                    BotInput in = BotInput.of(p);
                    in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "upTurn", false);
                    in.sprintOffWhy = 2;
                    BotInput.proposeSteer(p, "upTurn", new Vec3(ux, 0, uz));
                    BotInput.proposeFace(p, "step", aim.add(0, 1.0, 0));
                    if (d.jump) {
                        in.proposeJump("path", ux, aim.y - p.getY(), uz);
                        in.jumpBy = "path";
                    }
                    return;
                }
                // 朝下一个路点的方向会让碰撞箱整个悬空（被挤到格边外、斜着切角）：先回到当前路点的格中心再走，不在原地一直被悬崖判定拦着
                // （GameTest ac_bridge_noblocks：站在台边外 0.19 格、斜着朝天然桥走，按键每 tick 被拦、重找还是同一条路）
                Path.Step here = plan.follow.path().get(plan.follow.index());
                Vec3 center = new Vec3(here.x() + 0.5, here.y(), here.z() + 0.5);
                if (p.onGround() && InputHazard.hazardAhead(p, aim.x - p.getX(), aim.z - p.getZ()) && center.distanceToSqr(p.getX(), here.y(), p.getZ()) > 0.04
                        && !InputHazard.hazardAhead(p, center.x - p.getX(), center.z - p.getZ())) {
                    BotInput.of(p).sprintOffWhy = 10;
                    Walk.walk(p, center, false, false, false);
                    return;
                }
                // 窄地单列过（end_campaign §2.1）：前一名接近身体与刹车余量时才等；在窄地上不做步态起跳（路径要求的上台阶照跳），
                // 身边 3 格内有自己人时不疾跑（O11 D1：一个人走窄路照常疾跑，作者 #6 虚空窄路疾跑 0.99）
                // 只在平着走的一段排单列（下一步是同高的 WALK）：上台阶、跳上邻柱不是过桥（AC-BRIDGE-14 G1：柱顶跳上台边的一步被当成窄桥，排队 140 tick）
                Path.Step cur = plan.follow.path().get(plan.follow.index()), nxt = plan.follow.path().get(Math.min(plan.follow.path().size() - 1, plan.follow.index() + 1));
                if (nxt.kind() != Moves.Kind.WALK || nxt.y() != cur.y()) queue.notNarrow();
                else if (queue.singleFile(g, p, aim.x - p.getX(), aim.z - p.getZ(), plan.follow.path(), plan.follow.index(), now)) return;
                if (queue.narrow()) {
                    if (queue.narrowCrowded()) {
                        d.sprint = false;
                        d.noSprint = 7;
                    }
                    // Reach the supported entrance before following a farther point around its corner.
                    aim = new Vec3(nxt.x()+0.5,g.standY(nxt.x(),nxt.y(),nxt.z()),nxt.z()+0.5);
                }
                int run = d.jump || d.sneak || d.backing || queue.narrow() ? 0 : plan.follow.straightRun(8);
                // compose 行军（AC-COMP-1）：看路不需要精确朝向时看路的申请降到 BASELINE（判据与直走共用 Navigator.marchLookFree）
                host.lookFree(!d.down && !d.jump && !d.sneak, queue.narrow(), run, p, aim, now);
                Path.Step end = run == 0 ? null : plan.follow.ahead(run);
                BotInput.of(p).pathWalk = nxt.kind() == Moves.Kind.WALK || nxt.kind() == Moves.Kind.ASCEND || nxt.kind() == Moves.Kind.STAIR;
                if (sprint && !d.sprint) BotInput.of(p).sprintOffWhy = d.noSprint == 0 ? 1 : d.noSprint;
                // 路上的下一级台阶（下一步，或同向平走一步之后的那一步）：按速度提前起跳（StepUp），不等到离它 1.3 格（疾跑时那时已来不及，先撞正面丢疾跑）
                if (!d.jump && !d.sneak && !queue.narrow() && p.onGround() && !p.isInWater() && !p.horizontalCollision) {
                    Path.Step up = upAhead(plan.follow, cur, nxt);
                    if (up != null) {
                        double sx = up.x() + 0.5 - p.getX(), sz = up.z() + 0.5 - p.getZ(), sd = Math.hypot(sx, sz);
                        Vec3 v = p.getDeltaMovement();
                        if (sd > 1e-6 && io.github.noncontextual.playerecho.brain.control.nav.StepUp.jumpNow(g, p.getX(), p.getY(), p.getZ(), sx, sz,
                                (v.x * sx + v.z * sz) / sd, BotInput.clientSprinting(p), sd + 1)) d.jump = true;
                    }
                }
                host.stride(g, p, aim, sprint && d.sprint, d.jump, end == null ? null : new Vec3(end.x() + 0.5, end.y(), end.z() + 0.5), run);
            }
            case OPEN -> {
                BlockState s = w.getBlockState(at);
                McBlockGrid.forget(w, at);
                McBlockGrid.forget(w, at.above());
                McBlockGrid.forget(w, at.below());
                if (open(s)) {
                    Walk.walk(p, aim, false, d.jump, false);
                    return;
                }
                if (p.isUsingItem()) {
                    BotInput.proposeStopUse(p, "step");
                    return;
                }
                if (d.forward) {
                    Walk.walk(p, aim, false, d.jump, false);
                    return;
                }
                BotInput.proposeFace(p, "step", Vec3.atCenterOf(at));
                // 关着才点：开着的门再右键会关上
                if (BotInput.crosshair(p) instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK
                        && (bh.getBlockPos().equals(at) || bh.getBlockPos().equals(at.above()) || bh.getBlockPos().equals(at.below()))) {
                    BotInput.proposeOpenBlock(p, "step");
                }
            }
            case MINE -> {
                // 准星先落在哪一块要挖的格上就先挖哪一块（E2，作者 11-08；真人挖台阶时人站偏、视线先碰到下面那块就先挖它。原来固定上面先挖，
                // 准星被下面那块挡住时挖掘原子 notBroken / notAimed，同一条路反复重找，research/dig_1108 §3.4）
                BlockPos mine = crosshairEdit(w, p, at);
                if (io.github.noncontextual.playerecho.brain.core.DebugCat.INPUT.on) ModLog.LOG.info("[r3l5-mine] {} t{} mine={} state={} reach={} xh={} sel={} atom={}", p.getName().getString(), now, mine.toShortString(), w.getBlockState(mine).getBlock(), p.isWithinBlockInteractionRange(mine, 0), BotInput.crosshair(p) instanceof BlockHitResult bhx ? bhx.getBlockPos().toShortString() : "-", p.getInventory().getSelectedSlot(), digAtom == null ? null : digAtom.result());
                McBlockGrid.forget(w, mine);
                if (InputSession.debug && !mine.equals(lastMine)) {
                    ModLog.LOG.info("[nav] {} mine {} {}", p.getName().getString(), mine.toShortString(), w.getBlockState(mine).getBlock());
                }
                lastMine = mine;
                if (w.getBlockState(mine).isAir()) {
                    // 刚挖掉（分类缓存还是旧的，上面已经 forget）：下一 tick 按新的格子接着走，不当成挖不动
                    return;
                }
                // D1（nav_batch3 §3）：路到手之后队友才把块放在要挖的格上（或这是自己还在跑的那条路垫的）：不挖，作废这条路马上重找（规划按不挖名单绕开）
                if (AllyBlocks.protects(rules, p, mine, now, "nav:keepAlly:exec")) {
                    if (InputSession.debug) ModLog.LOG.info("[nav] {} keeps ally block {}, replan", p.getName().getString(), mine.toShortString());
                    plan.invalidate(PlanState.Reason.ALLY_BLOCK, now);
                    return;
                }
                if (!rules.digAllowed(p) || g.breakTicks(mine.getX(), mine.getY(), mine.getZ()) == io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK) {
                    if (InputSession.debug) ModLog.LOG.info("[nav] {} cannot mine {} ({}), wait", p.getName().getString(), mine.toShortString(), w.getBlockState(mine));
                    plan.invalidate(PlanState.Reason.CANNOT_MINE, now);
                } else if (!p.isWithinBlockInteractionRange(mine, 0)) {
                    // 够不着：挖掘原子前提不成立（结束掉，走近后重开）
                    if (digAtom != null && digAtom.cell() == Moves.pack(mine.getX(), mine.getY(), mine.getZ()))
                        digAtom.tick(new io.github.noncontextual.playerecho.brain.core.DigAtom.View(false, false, false, false), now);
                    Walk.walk(p, Vec3.atBottomCenterOf(mine), false, d.jump, false);
                } else {
                    BlockState state = w.getBlockState(mine);
                    int best = MiningInput.selectTool(p, state, now);
                    if (best < 0) {
                        // 更快的工具正在从背包取上来（E1）：先对准，不按左键、不开挖掘原子（耐心从按下左键起算）
                        BotInput.proposeFace(p, "step", MiningInput.aim(w, mine));
                        return;
                    }
                    float speed = ItemCaps.digSpeed(p, p.getInventory().getItem(best), state);
                    BotInput.proposeFace(p, "step", MiningInput.aim(w, mine));
                    if (InputSession.debug && now % 5 == 0) ModLog.LOG.info("[nav] {} mining {} slot={} item={} delta={} crosshair={} locked={}", p.getName().getString(), mine.toShortString(), best,
                            p.getInventory().getItem(best).getItem(), speed, BotInput.crosshair(p) instanceof BlockHitResult bh0 ? bh0.getBlockPos().toShortString() : "-", BotInput.attackLocked(p));
                    long cell = Moves.pack(mine.getX(), mine.getY(), mine.getZ());
                    if (digAtom == null || digAtom.cell() != cell || digAtom.finished()) {
                        // 预计破坏 tick：规划估的（站地上）与此刻手上最快工具按现在姿态算的取大（水里 / 空中慢是正常的，耐心随之放宽）；
                        // 身上有挖掘疲劳时只按规划估——真人看得见这个效果、知道挖不动会换路，不该因此把耐心撑到几千 tick
                        boolean fatigued = p.hasEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE);
                        int expect = Math.max(g.breakTicks(mine.getX(), mine.getY(), mine.getZ()), fatigued || speed <= 0 ? 0 : (int) Math.ceil(1 / speed));
                        digAtom = new io.github.noncontextual.playerecho.brain.core.DigAtom(cell, io.github.noncontextual.playerecho.brain.core.DigAtom.patience(expect), 2 * P().stuckTicks(), true,
                                host.atomFails(), TUNE().failEdgeTicks, t -> host.mineFailed(p, t), null);
                    }
                    boolean aimed = BotInput.crosshair(p) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(mine);
                    // 刚关了背包（换镐）时左键被锁：原版要松一下左键才解锁，这一 tick 不按
                    if (digAtom.tick(new io.github.noncontextual.playerecho.brain.core.DigAtom.View(false, true, aimed, BotInput.attackLocked(p)), now)) {
                        BotInput.proposeHoldAttack(p, "step");
                    } else if (digAtom.finished() && !digAtom.result().done()) {
                        // 准星一直对不上（有人 / 别的方块挡着，S3-1 B2）或挖了预计 × 1.5 + 10 tick 还在：失败边已由原子写好，马上换路，
                        // 不再等 giveUpTicks 后重来同一步；"刚失败过"（失败记忆别处写的）只记边不计次
                        if (InputSession.debug) ModLog.LOG.info("[nav] {} dig {} ended {}, replan", p.getName().getString(), mine.toShortString(), digAtom.result());
                        if ("failedRecently".equals(digAtom.result().reason())) {
                            Path fp = plan.follow.path();
                            Path.Step here = fp.get(plan.follow.index()), next = fp.get(Math.min(fp.size() - 1, plan.follow.index() + 1));
                            plan.failEdge(here, next, now + TUNE().failEdgeTicks);
                        }
                        plan.invalidate(PlanState.Reason.DIG_FAILED, now);
                    }
                }
            }

            case BRIDGE -> {
                McBlockGrid.forget(w, at);
                if (Navigator.BRIDGE_RUN && (d.runLen >= 2 || runner.active(now, d))) {
                    runner.run(p, d.runDx, d.runDz, at, now);
                    return;
                }
                BotInput.proposeFace(p, "step", aim);
                var placing = host.placeAtom(at, p);
                boolean clicked = placing.tick(Navigator.placeView(p, at), now, () -> Survival.place(p, at));
                BotInput in = BotInput.of(p);
                // 朝要放的那格走到边上（能看见自己脚下那块的侧面）；离边 sneakFrom 以内按潜行（原版潜行不会走下边缘），更远照常走；
                // 放块那格已经在脚下这一列（阶梯的上一块）就不再往前走
                Vec3 toward = Vec3.atBottomCenterOf(at).subtract(p.position());
                double edge = Math.max(Math.abs(toward.x), Math.abs(toward.z)) - 0.5;
                boolean over = p.getBlockX() == at.getX() && p.getBlockZ() == at.getZ();
                // 走位按键的悬崖判定看前方 0.6 格，所以离边 0.65 以内一律潜行（不然按键被拦、走不到边）
                in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "bridge", edge <= Math.max(host.sneakFrom(), 0.65) || !p.onGround());
                in.bridgeEdge = true;
                in.edgeWork();
                in.buildWhy = 1;
                in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "bridge", false);
                // 放块失败 / 刚失败过：已交给重找，这一 tick 不再往边上走（潜行照按）
                if (host.placeEnded(p, at, placing, now)) return;
                if (!clicked && !over) BotInput.proposeSteer(p, "step", new Vec3(toward.x, 0, toward.z));
            }
            case PILLAR -> {
                McBlockGrid.forget(w, at);
                // 放块原子的失败记忆前提（atoms_framework §7.3）：这一格刚放失败过就不再原样垫，禁垫这一格、重找。垫高的节奏与耐心仍在
                // Survival.pillarAt（3 次起跳）与 PILLAR_WATCH 看门狗里
                if (host.atomFails() != null && host.atomFails().blocked(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.PLACE, Moves.pack(at.getX(), at.getY(), at.getZ()), now)) {
                    host.banPillar(at, now);
                    host.releaseClaim(p);
                    plan.invalidate(PlanState.Reason.PILLAR_BANNED, now);
                    return;
                }
                boolean resting = cadence.pause(p.onGround(), now);
                BotInput.of(p).pillarJump = true;
                // 边缘作业只在真正作业的分支声明（潜行对中、起跳 / 放块，ledge_guard §2）：走向柱列、半空被推出后往回拉是普通移动，
                // 照 FREE 过后果检查、靠边潜行习惯与靠边姿态（整段声明时这两支悄悄绕过了全部边缘保护，评审 11-14）
                // 垫在自己脚下：脚所在的格就是要垫的那一列就直接垫，不先潜行对中（身体偏一点照样落在新方块上）；
                // 不在那一列才走过去（4o①：潜行对中 0.25 格会来回蹭）
                boolean column = p.getBlockX() == at.getX() && p.getBlockZ() == at.getZ();
                if (InputSession.debug && now % 5 == 0) ModLog.LOG.info("[nav] {} pillar at={} column={} ground={} y={} pitch={}", p.getName().getString(),
                        at.toShortString(), column, p.onGround(), String.format(java.util.Locale.ROOT, "%.2f", p.getY()), String.format(java.util.Locale.ROOT, "%.0f", p.getXRot()));
                double offX = p.getX() - (at.getX() + 0.5), offZ = p.getZ() - (at.getZ() + 0.5);
                boolean offCenter = Math.abs(offX) > Navigator.PILLAR_CENTER || Math.abs(offZ) > Navigator.PILLAR_CENTER;
                if (column && p.onGround() && (offCenter || headBlockedBeside(g, p, at)) && Survival.pillarIdle(st)) {
                    // 碰撞箱跨进了邻列：邻列头顶上方有方块时起跳只有 0.2 格、永远放不下（AC-STUCK-3，录像 9 名兵原地小跳）；邻列有人时跳起来被挤出这一列
                    // （AC-EDGE-1）。先潜行挪回这一列中间（碰撞箱整个在这一列里）再起跳
                    BotInput in = BotInput.of(p);
                    in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SNEAK, "pillarCenter", true);
                    in.bridgeEdge = true;
                    in.edgeWork();
                    in.buildWhy = 2;
                    in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "pillarCenter", false);
                    BotInput.proposeSteer(p, "step", new Vec3(at.getX() + 0.5 - p.getX(), 0, at.getZ() + 0.5 - p.getZ()));
                } else if (!column && p.onGround()) {
                    Walk.walk(p, aim, false, false, false);
                } else if (!column) {
                    // 半空被推出了这一列：空中往回拉（原版空中也能按方向键），落不回来下一步就会重找。垫高时低头 90°，准星的偏航对瞄准无关紧要：
                    // 偏航留在当前值，方向键按当前朝向量化（转头有速度，按转向目标量化会往反方向推，录像外 GameTest i0rz 被推出柱子）
                    Survival.pillarAt(p, st, at);
                    BotInput.proposeLook(p, "step", p.getYRot(), BotInput.of(p).look ? BotInput.of(p).pitch : p.getXRot());
                    BotInput.proposeSteer(p, "step", Vec3.atBottomCenterOf(at).subtract(p.position()));
                } else if (p.onGround() && Survival.pillarIdle(st) && resting) {
                    pillarPauses++;
                    Survival.aimPillar(p, at);
                } else if (!Moves.NO_JUMP_ROOM && p.onGround() && Survival.pillarIdle(st) && !jumpRoom(w, p)) {
                    // 起跳空间不够（end_campaign §2.1b）：不起跳。头顶几格从网格缓存里清掉再重找——挖得开就带挖开的垫高（①），
                    // 不然去旁边头顶空的列（②）；这一列记一次垫柱失败，同一处 3 次交给命令层"到不了"（③）
                    if (InputSession.debug) ModLog.LOG.info("[nav] {} pillar: no jump room at {}", p.getName().getString(), at.toShortString());
                    for (int k = 1; k <= 3; k++) McBlockGrid.forget(w, at.above(k));
                    host.pillarFailed(p, at, false, now);
                } else {
                    // 垫高本身：在这一列上起跳、空中放块
                    BotInput.of(p).edgeWork();
                    if (!Survival.pillarAt(p, st, at)) {
                        // 同一处连续 3 次起跳都没放下方块（Survival.pillarFails）：不再原地跳，交给命令层"到不了"（end_campaign §2.1b ③）
                        if (InputSession.debug) ModLog.LOG.info("[nav] {} pillar gave up at {}", p.getName().getString(), at.toShortString());
                        if (host.atomFails() != null) host.atomFails().fail(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.PLACE, Moves.pack(at.getX(), at.getY(), at.getZ()), now + TUNE().failEdgeTicks);
                        host.pillarFailed(p, at, true, now);
                    }
                }
            }
        }
    }

    /**
     * 原地起跳够不够得着垫块高度（end_campaign §2.1b）：碰撞箱往上加起跳顶点 1.25 格（脚上方约 3 格）内没有碰撞。
     * 只看自己这一列的方块（与 McBlockGrid 同一套碰撞），不算别的兵
     */
    private static boolean jumpRoom(ServerLevel w, ServerPlayer p) {
        net.minecraft.world.phys.AABB b = p.getBoundingBox();
        return w.noCollision(p, new net.minecraft.world.phys.AABB(b.minX, b.maxY, b.minZ, b.maxX, b.maxY + JUMP_APEX, b.maxZ));
    }

    static final double JUMP_APEX = 1.25;

    /**
     * 准星此刻落在的方块是下一步还没挖开的格之一（BREAK 的全部格、带挖头顶的 PILLAR 的挖开格）：返回它，否则返回 planned。
     * 只换成同一步里本来就要挖的格，顺序变、要挖的格不变
     */
    private BlockPos crosshairEdit(ServerLevel w, ServerPlayer p, BlockPos planned) {
        if (!(BotInput.crosshair(p) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return planned;
        BlockPos q = hit.getBlockPos();
        if (q.equals(planned) || plan.follow.path() == null) return planned;
        Path fp = plan.follow.path();
        int i = Math.min(fp.size() - 1, plan.follow.index() + 1);
        Path.Step next = fp.get(i);
        if (next.edits() == null || next.kind() != Moves.Kind.BREAK && next.kind() != Moves.Kind.PILLAR) return planned;
        long key = Moves.pack(q.getX(), q.getY(), q.getZ());
        for (int k = next.kind() == Moves.Kind.PILLAR ? 1 : 0; k < next.edits().length; k++)
            if (next.edits()[k] == key && !w.getBlockState(q).isAir()) return q;
        return planned;
    }

    private static boolean open(BlockState s) {
        if (s.getBlock() instanceof DoorBlock) return s.getValue(DoorBlock.OPEN);
        if (s.getBlock() instanceof FenceGateBlock) return s.getValue(FenceGateBlock.OPEN);
        return true;
    }

    /**
     * 站在 base 上方垫高时，碰撞箱跨进的邻列（不含 base 这一列）在跳起后头的高度（脚 + 2）有挡头的方块（AC-STUCK-3）。
     * 碰撞箱半宽 0.3，原地跳要升过 1 格，头顶到脚 + 2.8，所以看脚 + 2 那一格
     */
    private static boolean headBlockedBeside(McBlockGrid g, ServerPlayer p, BlockPos base) {
        var b = p.getBoundingBox();
        int head = Mth.floor(p.getY() + 0.01) + 2;
        for (int bx = Mth.floor(b.minX + 1e-4); bx <= Mth.floor(b.maxX - 1e-4); bx++) {
            for (int bz = Mth.floor(b.minZ + 1e-4); bz <= Mth.floor(b.maxZ - 1e-4); bz++) {
                if (bx == base.getX() && bz == base.getZ()) continue;
                if (!Cell.head(g.cell(bx, head, bz))) return true;
            }
        }
        return false;
    }
}
