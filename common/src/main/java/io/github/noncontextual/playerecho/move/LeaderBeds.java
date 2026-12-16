package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;

/**
 * A temporary navigation destination. Vanilla owns the occupied flag and the sleeping player.
 * 走去床边的这一段，床头格登记在 M7 预约表（BED，每兵一张、CLAIM tick 不续即失效）；睡下以后放掉，由原版 OCCUPIED 挡别人。
 */
public final class LeaderBeds {
    private static final int RADIUS = 32, CLAIM = 200;
    private static final Reservations R = Reservations.get();
    private record Bed(ServerLevel world, BlockPos pos) {
        Reservations.Resource res() {
            return Reservations.Resource.of(Reservations.Kind.BED, WorldScope.id(world), pos.getX(), pos.getY(), pos.getZ());
        }
    }
    private static int searchedAt = Integer.MIN_VALUE;
    public Player leader;
    private UUID owner;
    private Bed bed;
    private BlockPos approach, missed;
    private int retryAt, expires;
    private boolean asleep;

    public static void clear() {
        R.clear(Reservations.Kind.BED);
        searchedAt = Integer.MIN_VALUE;
    }

    public boolean sleeping() { return asleep; }
    public boolean travelling() { return bed != null && !asleep; }

    public void release(ServerPlayer p) {
        if (bed == null) return;
        if (asleep && p != null && p.isSleeping() && p.getSleepingPos().filter(bed.pos()::equals).isPresent()) p.stopSleepInBed(true, true);
        unclaim();
        bed = null;
        asleep = false;
    }

    public CommandLayer.Order walk(ServerPlayer p, CommandLayer.Order original, boolean idle, int now) {
        if (leader == null || !idle || !WorldScope.same(leader, p) || !leader.isSleeping()) {
            release(p);
            return original;
        }
        ServerLevel world = p.level();
        if (bed != null && (bed.world() != world || (asleep ? !p.isSleeping()
                : now >= expires || !free(world, bed.pos()) || p.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(bed.pos())) > RADIUS * RADIUS))) {
            missed = bed.pos();
            release(p);
            retryAt = now + 40;
        }
        if (bed == null) {
            if (p.isSleeping() || !p.onGround() || now < retryAt || searchedAt == now) return original;
            searchedAt = now;
            retryAt = now + 400;
            var origin = p.blockPosition();
            var previous = missed;
            missed = null;
            var best = world.getPoiManager().getInRange(e -> e.is(PoiTypes.HOME), origin, RADIUS,
                            PoiManager.Occupancy.HAS_SPACE)
                    .map(poi -> poi.getPos()).filter(pos -> !pos.equals(previous) && p.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) <= RADIUS * RADIUS
                            && world.hasChunkAt(pos) && free(world, pos) && !reserved(world, pos, now))
                    .min(Comparator.comparingDouble(pos -> p.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos))));
            if (best.isEmpty()) return original;
            BlockPos head = best.get();
            approach = approach(p, origin, head);
            if (approach == null) {
                missed = head;
                return original;
            }
            bed = new Bed(world, head.immutable());
            owner = p.getUUID();
            // 改前 expires = now + CLAIM、now >= expires 失效：持有到 now + CLAIM − 1；不续
            R.claim(bed.res(), owner, Reservations.NO_CELL, now, CLAIM - 1);
            expires = now + CLAIM;
        }
        if (!asleep && p.onGround() && p.distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(approach)) <= 1) {
            var grid = new McBlockGrid(p, pos -> false, false);
            if (NavGeometry.safeSpot(grid, p.getX(), p.getY(), p.getZ())) p.startSleepInBed(bed.pos());
            asleep = p.isSleeping();
            // 睡下了：原版 OCCUPIED 挡别人；改前别人查到「这张已睡」就把认领撤掉，这里睡下时就撤
            if (asleep) unclaim();
            if (!asleep) {
                missed = bed.pos();
                release(p);
                return original;
            }
        }
        BotInput.of(p).standLock = false;
        return new CommandLayer.Order(CommandLayer.Mode.FOLLOW,
                asleep ? null : new Vec3(approach.getX() + .5, approach.getY(), approach.getZ() + .5), !asleep, false, true);
    }

    private static boolean free(ServerLevel world, BlockPos pos) {
        var state = world.getBlockState(pos);
        return state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD && !state.getValue(BedBlock.OCCUPIED)
                && world.getBlockState(pos.above()).getCollisionShape(world, pos.above()).isEmpty();
    }

    /** 撤这名兵自己的床位认领（每兵至多一张；被别人覆盖过的已不在它名下，不动别人的） */
    private void unclaim() {
        if (owner != null) R.release(owner, Reservations.Kind.BED);
    }

    /** 别人正走去这张床（睡下的已撤、走去的人不续 CLAIM tick 后失效） */
    private static boolean reserved(ServerLevel world, BlockPos pos, int now) {
        return R.holder(new Bed(world, pos).res(), now) != null;
    }

    private static BlockPos approach(ServerPlayer p, BlockPos start, BlockPos head) {
        var grid = new McBlockGrid(p, pos -> false, false);
        var params = NullTuning.get().nav.withMaxFall(1);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos a = head.relative(side);
            if (!Moves.standable(grid, a.getX(), a.getY(), a.getZ())
                    || !NavGeometry.safeSpot(grid, a.getX() + .5, a.getY(), a.getZ() + .5)) continue;
            var route = new PathSearch(grid, params, start.getX(), start.getY(), start.getZ(),
                    new PathSearch.Goal(a.getX(), a.getY(), a.getZ(), 0), false);
            route.step(96);
            if (route.status() == PathSearch.Status.FOUND) return a;
        }
        return null;
    }
}
