package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;

import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import io.github.noncontextual.playerecho.brain.core.WaterFlow;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * PlaceProbe 的 Minecraft 一侧（design/web_play.md §4）：可放性按原版（空气、可替换方块算空），点击点按原版右键的准星规则（OUTLINE 射线先碰到的面、
 * 方块触及内、前面有活体挡着就落在活体上），placesNow 直接问输入层的客户端准星（Sight.crosshair，与右键执行时同一条规则）。
 * 放在根包里只为读 BotInput 的包内准星，不改 BotInput
 */
final class WebPlaceProbe implements PlaceProbe {
    /** 每个面试几个点：中心与四个内缩角（离棱 0.15）；邻格是实心方块或蛛网时整面都是轮廓 */
    private static final double[][] SPOTS = {{0.5, 0.5}, {0.15, 0.15}, {0.85, 0.15}, {0.15, 0.85}, {0.85, 0.85}};
    /** 触及余量（格）：点击点离眼睛 ≤ 方块触及 − 它（转头还没完全到位时准星落点会偏一点） */
    private static final double REACH_SLACK = 0.15;

    private final Supplier<ServerPlayer> body;

    WebPlaceProbe(Supplier<ServerPlayer> body) {
        this.body = body;
    }

    @Override
    public int cell(int x, int y, int z) {
        ServerPlayer p = body.get();
        if (p == null) return BLOCKED;
        ServerLevel w = p.level();
        BlockPos at = new BlockPos(x, y, z);
        if (!w.hasChunkAt(at)) return BLOCKED;
        BlockState s = w.getBlockState(at);
        if (s.is(Blocks.COBWEB)) return WEB;
        return s.isAir() || s.canBeReplaced() ? EMPTY : BLOCKED;
    }

    @Override
    public Vec3 face(int x, int y, int z, Vec3 eyeAt) {
        ServerPlayer p = body.get();
        if (p == null) return null;
        ServerLevel w = p.level();
        net.minecraft.world.phys.Vec3 eye = new net.minecraft.world.phys.Vec3(eyeAt.x(), eyeAt.y(), eyeAt.z());
        BlockPos cell = new BlockPos(x, y, z);
        double reach = p.blockInteractionRange() - REACH_SLACK;
        net.minecraft.world.phys.Vec3 best = null;
        double bestD = Double.POSITIVE_INFINITY;
        // 先地面（朝上那一面）：打对手脚下、落点都是点它脚下方块的顶面；其余邻格按原版右键同样放得进来
        for (Direction d : new Direction[]{Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP}) {
            BlockPos n = cell.relative(d);
            BlockState ns = w.getBlockState(n);
            if (!(ns.is(Blocks.COBWEB) || ns.isCollisionShapeFullBlock(w, n)) || w.getBlockEntity(n) != null) continue;
            Direction side = d.getOpposite();
            for (double[] sp : SPOTS) {
                net.minecraft.world.phys.Vec3 pt = spot(cell, d, sp[0], sp[1]);
                if (!pt.closerThan(eye, reach)) continue;
                net.minecraft.world.phys.Vec3 past = pt.add(pt.subtract(eye).normalize().scale(0.05));
                BlockHitResult hit = w.clip(new ClipContext(eye, past, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(n) || hit.getDirection() != side) continue;
                if (occluded(p, w, eye, hit.getLocation())) continue;
                double dd = pt.distanceToSqr(eye) + (sp[0] == 0.5 ? 0 : 0.05);
                if (dd < bestD) {
                    bestD = dd;
                    best = pt;
                }
            }
            if (best != null && d == Direction.DOWN) break;
        }
        return best == null ? null : new Vec3(best.x, best.y, best.z);
    }

    /** cell 朝 d 那个邻格上贴着 cell 的面里的一点（u、v 是面内两轴的 0–1 坐标） */
    private static net.minecraft.world.phys.Vec3 spot(BlockPos cell, Direction d, double u, double v) {
        double cx = cell.getX(), cy = cell.getY(), cz = cell.getZ();
        return switch (d.getAxis()) {
            case Y -> new net.minecraft.world.phys.Vec3(cx + u, cy + (d == Direction.DOWN ? 0 : 1), cz + v);
            case X -> new net.minecraft.world.phys.Vec3(cx + (d == Direction.WEST ? 0 : 1), cy + u, cz + v);
            case Z -> new net.minecraft.world.phys.Vec3(cx + u, cy + v, cz + (d == Direction.NORTH ? 0 : 1));
        };
    }

    /** 眼睛到点击点之间有活体（客户端准星会落在它身上）：原版准星先找方块再在这段里找实体 */
    private static boolean occluded(ServerPlayer p, ServerLevel w, net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 at) {
        AABB span = new AABB(eye, at).inflate(0.5);
        for (Entity e : w.getEntities(p, span, q -> q instanceof LivingEntity && q.isAlive() && !q.isSpectator())) {
            AABB b = Sight.seenBox(p, e).inflate(e.getPickRadius());
            if (b.contains(eye) || b.clip(eye, at).isPresent()) return true;
        }
        return false;
    }

    @Override
    public boolean placesNow(int x, int y, int z) {
        ServerPlayer p = body.get();
        if (p == null) return false;
        if (!(Sight.crosshair(p) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        ServerLevel w = p.level();
        BlockPos clicked = hit.getBlockPos();
        BlockPos into = w.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(hit.getDirection());
        return into.getX() == x && into.getY() == y && into.getZ() == z;
    }

    @Override
    public boolean placeAllowed() {
        ServerPlayer p = body.get();
        return p != null && McBlockGrid.placeAllowed.test(p);
    }

    // roster_sustain_1223
    private static final io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget WATER =
            new io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget();
    private long lastSearch = io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget.NEVER;
    private static long coverTick;
    private static int coverUsed;

    @Override
    public boolean coverBudget() {
        ServerPlayer p = body.get();
        if (p == null) return false;
        long tick = p.level().getServer().getTickCount();
        synchronized (WebPlaceProbe.class) {
            if (coverTick != tick) {
                coverTick = tick;
                coverUsed = 0;
            }
            if (coverUsed >= 2) return false;
            coverUsed++;
            return true;
        }
    }

    @Override
    public Vec3 nearbyWater() {
        ServerPlayer p = body.get();
        if (!search(p)) return null;
        Vec3 feet = new Vec3(p.getX(), p.getY(), p.getZ());
        return source(p, feet, new Vec3(p.getX(), p.getEyeY(), p.getZ()), 0);
    }

    private boolean search(ServerPlayer p) {
        if (p == null || !placeAllowed()) return false;
        int now = p.level().getServer().getTickCount();
        synchronized (WATER) {
            if (!WATER.acquire(p.getUUID(), now, lastSearch)) return false;
        }
        lastSearch = now;
        return true;
    }

    @Override
    public boolean poursNow(Vec3 cell) {
        ServerPlayer p = body.get();
        if (p == null || !placeAllowed()) return false;
        return bucketBudget(p) && BlockPos.containing(cell.x(), cell.y(), cell.z()).equals(io.github.noncontextual.playerecho.brain.mech.WebProbe.bucketTarget(p));
    }

    private static boolean bucketBudget(ServerPlayer p) {
        var budget = io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget.SERVER;
        return budget.acquire(p.getUUID(), p.level().getServer().getTickCount(),
                io.github.noncontextual.playerecho.brain.control.nav.FluidSearchBudget.NEVER);
    }

    @Override
    public Object dimension() {
        ServerPlayer p = body.get();
        return p == null ? null : p.level().dimension();
    }

    @Override
    public Drain drain(Vec3 cell, Fluid kind) {
        ServerPlayer p = body.get();
        if (p == null || !placeAllowed() || !bucketBudget(p)) return Drain.WAIT;
        BlockPos at = BlockPos.containing(cell.x(), cell.y(), cell.z());
        if (!p.level().hasChunkAt(at)) return Drain.WAIT;
        return io.github.noncontextual.playerecho.brain.mech.WebProbe.drain(p, at, kind);
    }

    @Override
    public boolean drainsNow(Vec3 source) {
        ServerPlayer p = body.get();
        if (p == null || !placeAllowed()) return false;
        BlockPos at = BlockPos.containing(source.x(), source.y(), source.z());
        return p.level().hasChunkAt(at) && p.level().getBlockState(at).is(Blocks.WATER)
                && at.equals(io.github.noncontextual.playerecho.brain.mech.WebProbe.drainTarget(p));
    }

    @Override
    public Vec3 drainSpot(Vec3 pos, Vec3 eyeAt) {
        ServerPlayer p = body.get();
        return search(p) ? source(p, pos, eyeAt, 1) : null;
    }

    private static Vec3 source(ServerPlayer p, Vec3 pos, Vec3 eyeAt, int height) {
        if (p == null || pos == null || eyeAt == null) return null;
        ServerLevel w = p.level();
        net.minecraft.world.phys.Vec3 eye = new net.minecraft.world.phys.Vec3(eyeAt.x(), eyeAt.y(), eyeAt.z());
        double reach = p.blockInteractionRange() - REACH_SLACK;
        int bx = (int) Math.floor(pos.x()), by = (int) Math.floor(pos.y()), bz = (int) Math.floor(pos.z());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        Vec3 best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (int dy = 0; dy <= height; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (height > 0 && WaterFlow.updates(new Vec3(bx + dx, by + dy, bz + dz), pos, false) != 1) continue;
                    m.set(bx + dx, by + dy, bz + dz);
                    if (!w.hasChunkAt(m)) continue;
                    var state = w.getBlockState(m);
                    if (!state.is(Blocks.WATER)) continue;
                    var fs = state.getFluidState();
                    if (!fs.isSource() || !fs.is(net.minecraft.tags.FluidTags.WATER)) continue;
                    net.minecraft.world.phys.Vec3 pt = new net.minecraft.world.phys.Vec3(m.getX() + 0.5, m.getY() + 0.5, m.getZ() + 0.5);
                    if (!pt.closerThan(eye, reach)) continue;
                    BlockHitResult hit = io.github.noncontextual.playerecho.brain.mt.MtWorld.raycast(w, new ClipContext(eye, pt, ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, p));
                    if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(m)) continue;
                    if (height == 0) return new Vec3(pt.x, pt.y, pt.z);
                    double dd = pt.distanceToSqr(eye);
                    if (dd < bestD) {
                        bestD = dd;
                        best = new Vec3(pt.x, pt.y, pt.z);
                    }
                }
            }
        }
        return best;
    }
}
