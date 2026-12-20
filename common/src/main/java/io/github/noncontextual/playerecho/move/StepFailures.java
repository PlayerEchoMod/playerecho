package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.route.Reservations.Resource;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.AtomResult;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom.View;
import io.github.noncontextual.playerecho.brain.core.PlaceAtom;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.input.InputSession;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;

/** 放块、挖块、垫柱的一步没做成时怎么办：记失败、放掉认领、重找，同一处失败几次就报到不了 */
final class StepFailures {
    private final PlanState plan;
    private final PathFollow follow;
    private final Supplier<AtomFailMemory> atomFails;

    StepFailures(PlanState plan, Supplier<AtomFailMemory> atomFails) {
        this.plan = plan;
        follow = plan.follow;
        this.atomFails = atomFails;
    }

    private static NullTuning TUNE() { return NullTuning.get(); }

    boolean unreachable(int now) { return now - unreachableAt <= 2; }

    boolean waitingForFace(int now) { return now - digWaitAt <= 1; }

    /** 认领这条路第一个垫柱步的列；别人占着就不认领 */
    void claimFirstPillar(ServerPlayer p, Path path, int now) {
        Path.Step first = pillarClaim == Long.MIN_VALUE ? PillarClaims.firstPillar(path) : null;
        if (first == null || PillarClaims.takenByOther(WorldScope.id(p), p.getUUID(), PillarClaims.column(first.x(), first.z()), now)) return;
        pillarClaim = PillarClaims.column(first.x(), first.z());
        PillarClaims.claim(WorldScope.id(p), p.getUUID(), pillarClaim, now);
    }

    /** 认领了一列就续期，并只让搜索在这一列垫 */
    void holdClaim(McBlockGrid g, ServerPlayer p, int now) {
        if (pillarClaim == Long.MIN_VALUE) return;
        PillarClaims.claim(WorldScope.id(p), p.getUUID(), pillarClaim, now);
        g.onlyPillar((int) (pillarClaim >> 32), (int) pillarClaim);
    }

    /** 最近垫高失败的格（McBlockGrid.noPillar；失败记忆见 PlanState.pillarBanned） */
    BlockPos badPillar;
    static final int PILLAR_BAN = 100;
    /** 自己认领的垫柱列（PillarClaims.column）；Long.MIN_VALUE = 没有 */
    private long pillarClaim = Long.MIN_VALUE;

    /** 放掉垫柱点认领：这一列垫不了（起跳空间、看门狗）或这一列找不到路 */
    void releaseClaim(ServerPlayer p) {
        if (pillarClaim == Long.MIN_VALUE) return;
        PillarClaims.release(p.getUUID());
        pillarClaim = Long.MIN_VALUE;
    }

    void banPillar(BlockPos at, int now) {
        badPillar = at.immutable();
        plan.pillarPending = now;
    }

    /** 同一处（水平 1.5 格内、同一脚高）垫柱失败几次就报到不了 */
    static final int PILLAR_GIVE_UP = 3;
    BlockPos pillarFailAt;
    int pillarFails;
    /** 最近一次报到不了的 tick */
    int unreachableAt = Integer.MIN_VALUE / 2;

    /** 一次垫柱失败：这一格 PILLAR_BAN tick 内不再垫，重找；同一处累计 PILLAR_GIVE_UP 次或 jumps（连续 3 跳没放下）就报到不了 */
    void pillarFailed(ServerPlayer p, BlockPos at, boolean jumps, int now) {
        BlockPos here = p.blockPosition();
        if (pillarFailAt != null && pillarFailAt.getY() == here.getY()
                && Math.hypot(pillarFailAt.getX() - here.getX(), pillarFailAt.getZ() - here.getZ()) <= 1.5) pillarFails++;
        else {
            pillarFailAt = here.immutable();
            pillarFails = 1;
        }
        banPillar(at, now);
        releaseClaim(p);
        plan.invalidate(PlanState.Reason.PILLAR_FAILED, now);
        if (jumps || pillarFails >= PILLAR_GIVE_UP) {
            if (InputSession.debug) ModLog.LOG.info("[nav] {} pillar given up at {} (fails {}, jumps {}): can't reach", p.getName().getString(), here.toShortString(), pillarFails, jumps);
            pillarFails = 0;
            pillarFailAt = null;
            unreachableAt = now;
            plan.invalidate(PlanState.Reason.GIVE_UP, now, p.position(), null);
        }
    }

    /** 前面几步内要挖的那一面先占住；别人占着就等，等够 DIG_FACE_PATIENCE 重找 */
    static final int DIG_FACE_LOOK = 6, DIG_FACE_TTL = 20, DIG_FACE_PATIENCE = 60;
    private int digWaitAt = Integer.MIN_VALUE / 2, digWaitSince = Integer.MIN_VALUE / 2;

    /** true = 可以挖；false = 这一 tick 等着 */
    boolean digFace(ServerPlayer p, int now) {
        var r = Reservations.get();
        Path fp = follow.path();
        if (fp != null) for (int i = follow.index() + 1, end = Math.min(fp.size(), i + DIG_FACE_LOOK); i < end; i++) {
            Path.Step s = fp.get(i);
            if (s.kind() != Moves.Kind.BREAK || s.edits() == null || s.edits().length == 0) continue;
            long e = s.edits()[0];
            var face = Reservations.Resource.of(Reservations.Kind.DIG_FACE,
                    WorldScope.id(p.level()), Moves.unpackX(e), 0, Moves.unpackZ(e));
            if (r.reserve(face, p.getUUID(), now, DIG_FACE_TTL)) return true;
            if (now - digWaitAt > 1) digWaitSince = now;
            digWaitAt = now;
            if (now - digWaitSince >= DIG_FACE_PATIENCE) plan.invalidate(PlanState.Reason.DIG_FACE, now);
            return false;
        }
        r.release(p.getUUID(), Reservations.Kind.DIG_FACE);
        return true;
    }

    /** 放块原子的耐心（被实体占着 / 点了没出方块的 tick 数）：同 PathFollow.BRIDGE_WATCH，看门狗通常同时到 */
    static final int PLACE_PATIENCE = 60;
    /** 当前的放块原子：一格一个，换格或已结束就新开 */
    private PlaceAtom placeAtom;

    PlaceAtom placing(BlockPos at, ServerPlayer p) {
        long cell = Moves.pack(at.getX(), at.getY(), at.getZ());
        if (placeAtom == null || placeAtom.cell() != cell || placeAtom.finished()) {
            int x = at.getX(), y = at.getY(), z = at.getZ();
            placeAtom = new PlaceAtom(cell, PLACE_PATIENCE, atomFails.get(), TUNE().failEdgeTicks, t -> placeCellFailed(p, x, y, z, t), null);
        }
        return placeAtom;
    }

    /** 放块原子的观察：目标格已有方块、身上有方块、别的活体占着这一格 */
    static View placeView(ServerPlayer p, BlockPos at) {
        ServerLevel w = p.level();
        BlockState s = w.getBlockState(at);
        boolean occupied = !w.getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(at), e -> e != p && e.isAlive() && !e.isSpectator()).isEmpty();
        return new View(!s.isAir() && !s.canBeReplaced(), ItemFacts.blockCount(p) > 0, occupied);
    }

    /** 被实体占着的格从哪边都放不下：整格记失败，它的碰撞箱盖到的格一起记 */
    private void placeCellFailed(ServerPlayer p, int x, int y, int z, int now) {
        plan.fails.failCell(Moves.pack(x, y, z), now + TUNE().failEdgeTicks);
        var cellBox = new net.minecraft.world.phys.AABB(x, y, z, x + 1, y + 1, z + 1);
        for (var e : p.level().getEntities(p, cellBox, e -> !e.isSpectator() && e.isAlive())) {
            var b = e.getBoundingBox();
            for (int bx = Mth.floor(b.minX); bx <= Mth.floor(b.maxX - 1e-7); bx++)
                for (int by = Mth.floor(b.minY); by <= Mth.floor(b.maxY - 1e-7); by++)
                    for (int bz = Mth.floor(b.minZ); bz <= Mth.floor(b.maxZ - 1e-7); bz++)
                        plan.fails.failCell(Moves.pack(bx, by, bz), now + TUNE().failEdgeTicks);
        }
    }

    /** path 里 from 之后第一个要改 cell 这一格的步的下标；没有 -1 */
    static int editStep(Path path, int from, long cell) {
        for (int k = from + 1; path != null && k < path.size(); k++) {
            long[] e = path.get(k).edits();
            if (e != null && java.util.Arrays.stream(e).anyMatch(v -> v == cell)) return k;
        }
        return -1;
    }

    /** 放块的耐心到了：放掉桥头认领，失败边记在要放这一格的那一步上，重找 */
    private void placeGaveUp(ServerPlayer p, BlockPos at, int now) {
        if (InputSession.debug) ModLog.LOG.info("[nav] {} place {} failed: {}", p.getName().getString(), at.toShortString(), placeAtom == null ? "-" : placeAtom.result());
        BridgeQueue.release(p.getUUID());
        Path fp = follow.path();
        Path.Step here = null, next = null;
        if (fp != null) {
            int i = follow.index();
            here = fp.get(Math.min(fp.size() - 1, i));
            next = fp.get(Math.min(fp.size() - 1, i + 1));
            int k = editStep(fp, i, Moves.pack(at.getX(), at.getY(), at.getZ()));
            if (k > 0) {
                here = fp.get(k - 1);
                next = fp.get(k);
            }
        }
        plan.invalidate(PlanState.Reason.PLACE_GAVE_UP, now);
        stepFailed(p, here, next, now);
    }

    /** 这一格刚失败过：失败格也让规划知道，重找，不计失败次数 */
    private void placeRecentlyFailed(BlockPos at, int now) {
        plan.fails.failCell(Moves.pack(at.getX(), at.getY(), at.getZ()), now + TUNE().failEdgeTicks);
        plan.invalidate(PlanState.Reason.PLACE_RECENT, now);
    }

    /** 处理放块原子的失败；true = 调用方这一 tick 不再做别的 */
    boolean placeEnded(ServerPlayer p, BlockPos at, PlaceAtom a, int now) {
        var r = a.result();
        if (r == null || r.done()) return false;
        if (r.kind() == AtomResult.Kind.FAILED) {
            placeGaveUp(p, at, now);
            return true;
        }
        if ("failedRecently".equals(r.reason())) {
            placeRecentlyFailed(at, now);
            return true;
        }
        return false;
    }

    /** 挖块失败：当前这一步记失败边并计一次 */
    void mineFailed(ServerPlayer p, int now) {
        Path fp = follow.path();
        if (fp == null) {
            stepFailed(p, null, null, now);
            return;
        }
        stepFailed(p, fp.get(follow.index()), fp.get(Math.min(fp.size() - 1, follow.index() + 1)), now);
    }

    /** here → next 记失败边（here 为 null 时只计数）；同一脚格、同一目标累计 failLimit 次就报到不了 */
    void stepFailed(ServerPlayer p, Path.Step here, Path.Step next, int now) {
        plan.failEdge(here, next, now + TUNE().failEdgeTicks);
        PathSearch.Goal gl = plan.asked != null ? plan.asked : plan.goal;
        if (gl == null) return;
        long at = Moves.pack(p.getBlockX(), Mth.floor(p.getY() + 0.01), p.getBlockZ());
        if (!plan.fails.count(at, gl.x(), gl.y(), gl.z(), NullTuning.get().nav.goalMoved(), TUNE().failLimit)) return;
        // 只有往上去的目标报到不了：命令层收到后会原地等首领
        if (gl.y() - p.getY() <= 1.5) return;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} failed {} times at {} toward {},{},{}: can't reach", p.getName().getString(), TUNE().failLimit,
                p.blockPosition().toShortString(), gl.x(), gl.y(), gl.z());
        unreachableAt = now;
        plan.invalidate(PlanState.Reason.GIVE_UP, now, p.position(), null);
    }
}
