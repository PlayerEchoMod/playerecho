package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.VoidPredict;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.Mt;
import io.github.noncontextual.playerecho.brain.mt.MtAbort;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

/**
 * 空中身体的落点（design/fall_rescue.md §1）：一次无输入下落推演（VoidPredict.fall，身体碰撞箱沿位移扫过的体积查方块）一直推到落地或世界底部，
 * 给 DescendProbe（groundY / fallDamage / 虚空）和 MaceProbe（锤视图的 groundY）共用——原来两个探针各自往下打 64 格的射线，超出就是 NaN，
 * 130 格的失足前 45 tick 什么都看不见。
 * 开销：每兵一份，每服务端 tick 最多算一次（两个探针同 tick 共用）。推一次 = 落地前每 tick 一次 isSpaceEmpty（130 格约 55 次）；
 * 之后每 tick 只核"身体还在推演的轨迹上"（纯算术），偏了（按了方向键、被打、撞到东西）或每 REFRESH tick（方块可能变了）才重推。
 */
public final class LandingProbe {
    /** 轨迹多偏才重推（格、格 / tick）；方块可能变了的重推间隔（tick） */
    private static final double POS_EPS = 0.02, VEL_EPS = 0.01;
    private static final int REFRESH = 10;

    private long memoTick = Long.MIN_VALUE;
    private VoidPredict.Fall memo;
    private long fromTick = Long.MIN_VALUE;
    private Vec3 fromPos, fromVel;
    private VoidPredict.Fall from;
    private ServerLevel fromWorld;
    private double fromBottom;
    /** GameTest / 计数：整段推演做了几次 */
    public int sweeps;

    private Prediction prediction;

    private record Prediction(ServerLevel world, long tick, long blocks, double bottom, Vec3 pos, Vec3 vel,
                              AABB box, VoidPredict.Fall result) {}

    /**
     * Publish the collision chunks before entering the world-read barrier.
     * 工作线程不能查实体（Lithium 的分区实体分组表是读时懒建的，几个工作线程同时读会 AIOOBE 崩服，12-03 A/B 混战 ifw8）：
     * 在主线程先看落下去可能扫到的那一柱里有没有硬碰撞实体（船、矿车、潜影贝），有就不出草稿，of() 在主线程整段推。
     */
    public static ChunkView prepare(ServerPlayer p, boolean climbing) {
        if (p.onGround() || p.isFallFlying() || p.isInWater() || p.isPassenger() || climbing) return null;
        var v = p.getDeltaMovement();
        // 无输入时水平速度每 tick ×0.91，整段水平位移 ≤ |v|·0.91/0.09
        double drift = Math.sqrt(v.x * v.x + v.z * v.z) * 10.2 + 1;
        var box = p.getBoundingBox();
        var column = new AABB(box.minX - drift, p.level().getMinY(), box.minZ - drift, box.maxX + drift, box.maxY + 1, box.maxZ + drift);
        if (!p.level().getEntities(p, column, e -> e.canBeCollidedWith(p)).isEmpty()) return null;
        ChunkView chunks = ChunkView.of(p.level());
        chunks.prefetchAround(p.getBlockX(), p.getBlockZ(), 1);
        return chunks;
    }

    /** The draft leaves the trajectory cache untouched until of() consumes it in roster order. */
    public boolean predict(ServerPlayer p, ChunkView chunks, double bottom) {
        if (chunks == null) return false;
        long start = Prof.t0();
        var world = p.level();
        long tick = world.getServer().getTickCount();
        Vec3 pos = vec(p.position()), vel = vec(p.getDeltaMovement());
        AABB box = p.getBoundingBox();
        try {
            if (reuse(world, tick, bottom, pos, vel) != null) return false;
            var collision = chunks.ordinaryCollision();
            var result = VoidPredict.fall(pos, vel, bottom, (a, step) -> {
                var swept = sweep(box, pos, a, step);
                return !collision.noBlockCollision(p, swept) || !world.noBorderCollision(p, swept);
            });
            prediction = new Prediction(world, tick, Mt.blocks, bottom, pos, vel, box, result);
            return true;
        } catch (MtAbort unavailable) {
            if (Prof.profile) {
                Prof.count("landing:serialUnavailable", 1);
                Prof.count(switch (unavailable.getMessage()) {
                    case "chunk" -> "landing:unavailable:chunk";
                    case "collision shape" -> "landing:unavailable:shape";
                    default -> "landing:unavailable:other";
                }, 1);
            }
            return false;
        } finally {
            Prof.lap("dp:landingWorker", start);
        }
    }

    /**
     * 这一服务端 tick 的落点（没在空中、在滑翔 / 水里 / 载具 / 梯子上为 null；MAX_TICKS 内既不落地也不到底部为 null）。
     * ticks 按此刻起算；at = 着地时脚的位置（虚空 = 脚第一次低于底部的位置）
     */
    public VoidPredict.Fall of(ServerPlayer p) {
        ServerLevel w = p.level();
        long tick = w.getServer().getTickCount();
        if (tick == memoTick) return memo;
        memoTick = tick;
        memo = null;
        if (p.onGround() || p.isFallFlying() || p.isInWater() || p.isPassenger() || p.onClimbable()) {
            from = null;
            return null;
        }
        Vec3 pos = vec(p.position()), vel = vec(p.getDeltaMovement());
        double bottom = VoidZones.bottom(w, pos.x(), pos.z());
        var reused = reuse(w, tick, bottom, pos, vel);
        if (reused != null) return memo = reused;
        var box0 = p.getBoundingBox();
        sweeps++;
        if (Prof.profile) Prof.count("landing:sweep", 1);
        var draft = prediction;
        prediction = null;
        boolean valid = draft != null && draft.world == w && draft.tick == tick && draft.blocks == Mt.blocks
                && draft.bottom == bottom && draft.pos.equals(pos) && draft.vel.equals(vel) && draft.box.equals(box0);
        if (Prof.profile) Prof.count(valid ? "landing:workerCommit" : "landing:serialSweep", 1);
        VoidPredict.Fall f = valid ? draft.result : VoidPredict.fall(pos, vel, bottom, (a, step) -> !w.noCollision(p, sweep(box0, pos, a, step)));
        from = f;
        fromTick = tick;
        fromPos = pos;
        fromVel = vel;
        fromWorld = w;
        fromBottom = bottom;
        return memo = f;
    }

    private VoidPredict.Fall reuse(ServerLevel world, long tick, double bottom, Vec3 pos, Vec3 vel) {
        long j = tick - fromTick;
        if (from == null || fromWorld != world || fromBottom != bottom || j <= 0 || j >= REFRESH || j >= from.ticks()) return null;
        Vec3[] at = VoidPredict.after(fromPos, fromVel, (int) j);
        if (at[0].sub(pos).length() >= POS_EPS || at[1].sub(vel).length() >= VEL_EPS) return null;
        return new VoidPredict.Fall(from.ticks() - (int) j, from.isVoid(), from.at());
    }

    private static AABB sweep(AABB box, Vec3 pos, Vec3 from, Vec3 step) {
        return box.move(from.x() - pos.x(), from.y() - pos.y(), from.z() - pos.z()).expandTowards(step.x(), step.y(), step.z());
    }

    private static Vec3 vec(net.minecraft.world.phys.Vec3 v) { return new Vec3(v.x, v.y, v.z); }
}
