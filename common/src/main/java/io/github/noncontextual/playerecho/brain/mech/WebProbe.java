package io.github.noncontextual.playerecho.brain.mech;

import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.mixin.EntityAccessor;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.core.WebView;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.control.nav.BreakSpeed;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import io.github.noncontextual.playerecho.brain.core.Fluid;
import io.github.noncontextual.playerecho.brain.core.PlaceProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * WebEscape 的感知适配器（vexbot_reference §2.4，0.8.6 第 6 项）：自己脚、头两格是不是网，倒水格、准星此刻会把水放在哪 / 能不能舀到水。
 * 准星按原版物品的射线规则算（OUTLINE 形状，倒水不看液体、舀水只认水源），与兵的输入层执行右键时原版自己做的那条射线相同。
 * 只读，不改世界
 */
public final class WebProbe {
    private WebProbe() {}

    /** 收水 / 找水源的范围：身体所在格水平 ±2、竖直 −1..+3（倒水格最高在脚上 2 格） */
    private static final int SOURCE_R = 2, SOURCE_DOWN = 1, SOURCE_UP = 3;

    public record Body(BlockPos head, BlockPos feet, boolean headWeb, boolean feetWeb, boolean lava) {}

    public static Body readBody(net.minecraft.world.level.BlockGetter world, BlockPos head, BlockPos feet, boolean lava) {
        return new Body(head, feet, world.getBlockState(head).is(Blocks.COBWEB),
                world.getBlockState(feet).is(Blocks.COBWEB), lava);
    }

    public static BlockPos cutCell(ServerPlayer p, Body body) {
        if (body == null) body = readBody(p.level(), BlockPos.containing(p.getX(), p.getEyeY(), p.getZ()), p.blockPosition(), p.isInLava());
        if (body.headWeb) return body.head;
        if (body.feetWeb) return body.feet;
        if (((EntityAccessor) p).fakesoldiers$stuckSpeed().lengthSqr() == 0) return null;
        // 离眼睛最近的一张：上下两张叠着时先砍上面的，否则准星被上面那张挡住，左键一直按不到下面的
        BlockPos best = null;
        double near = Double.POSITIVE_INFINITY;
        for (BlockPos at : BlockPos.betweenClosed(p.getBoundingBox().deflate(1e-5))) {
            double d = at.distToCenterSqr(p.getEyePosition());
            if (d >= near || !p.level().getBlockState(at).is(Blocks.COBWEB)) continue;
            near = d;
            best = at.immutable();
        }
        return best;
    }

    public static void fill(Snapshot s, ServerPlayer p, Vec3 pouring, boolean lavaPearl, Body prepared) {
        WebView v = s.web;
        ServerLevel w = p.level();
        Body body = prepared == null ? readBody(w, BlockPos.containing(p.getX(), p.getEyeY(), p.getZ()),
                p.blockPosition(), p.isInLava()) : prepared;
        BlockPos head = body.head, feet = body.feet;
        boolean h = body.headWeb, f = body.feetWeb;
        v.lava = body.lava;
        BlockPos cut = cutCell(p, body);
        v.trapped = cut != null || v.lava && lavaPearl;
        v.headWeb = h;
        v.feetWeb = f;
        // 头格先：同 Navigator.cutWeb（准星从眼睛出发先碰到头格那张）
        v.cutCell = cut == null ? null : cell(cut);
        v.cutTicks = 0;
        if (v.cutCell != null) {
            var tool = s.inv.where(s.inv.has(ItemIds.SHEARS) ? ItemIds.SHEARS : ItemIds.SWORD);
            if (tool.has()) {
                float speed = McBlockGrid.breakDelta(p, p.getInventory().getItem(tool.slot()), Blocks.COBWEB.defaultBlockState());
                int hold = BreakSpeed.holdTicks(speed);
                v.cutTicks = hold > io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav.maxBreakTicks() ? 0 : h && f ? 2 * hold : hold;
            }
        }
        if (!v.trapped && pouring == null) {
            v.clearDetail();
            return;
        }
        v.waterAllowed = !Boolean.TRUE.equals(w.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, p.blockPosition()));
        // WATER1226
        BlockPos pour = null;
        net.minecraft.world.phys.Vec3 aim = null;
        v.falls = false;
        Vec3 feed = null;
        if (h || f || cut != null && cut.getY() <= feet.getY()) {
            BlockPos top = h ? head : f ? feet : cut;
            BlockPos up = top.above();
            BlockState above = w.getBlockState(up);
            if (above.getFluidState().is(FluidTags.WATER) && (up.equals(head) || s.self.inWater)) feed = cell(up);
            if (above.isAir()) {
                pour = up;
                // 眼睛在网里：瞄脚底中心（竖直占优，命中面取反 = 朝上）；头格空：瞄脚格网的顶面中心
                aim = h ? new net.minecraft.world.phys.Vec3(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5) : new net.minecraft.world.phys.Vec3(top.getX() + 0.5, top.getY() + 1.0, top.getZ() + 0.5);
            } else if (h) {
                // WATER1226
                net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
                for (Direction d : SIDES) {
                    BlockPos side = head.relative(d);
                    if (!open(w, side)) continue;
                    pour = side;
                    aim = eye.add(-2.0 * d.getStepX(), 0, -2.0 * d.getStepZ());
                    v.falls = falls(w, side);
                    if (!v.falls) break;
                }
            }
        }
        v.feed(feed, s.tick);
        BlockPos target = pouring != null ? BlockPos.containing(pouring.x(), pouring.y(), pouring.z()) : pour;
        BlockPos facing = target != null ? bucketTarget(p) : null;
        if (pouring == null && h && head.above().equals(pour) && facing != null && facing.getY() == head.getY()
                && facing.distManhattan(head) == 1 && open(w, facing)) {
            boolean drops = falls(w, facing);
            if (v.steps(cell(facing), drops) <= v.steps(cell(pour), false)) {
                target = pour = facing;
                aim = p.getEyePosition().add(p.getViewVector(1.0f));
                v.falls = drops;
            }
        }
        v.waterCell = pour == null ? null : cell(pour);
        v.waterAim = aim == null ? null : new Vec3(aim.x, aim.y, aim.z);
        v.waterAimed = target != null && target.equals(facing);
        v.waterPlaced = pouring != null && w.getFluidState(target).is(FluidTags.WATER);
        boolean pickup = pouring != null && s.inv.slotOf(ItemIds.BUCKET) >= 0;
        v.source = pickup ? source(w, p, target) : null;
        v.drainAimed = pickup && v.source != null && BlockPos.containing(v.source.x(), v.source.y(), v.source.z()).equals(drainTarget(p));
    }

    /** 按此刻的朝向用水桶右键，原版 BucketItem 放水的那一格：命中格是可含水方块就是它本身，否则沿命中面外移一格；没命中为 null */
    public static BlockPos bucketTarget(ServerPlayer p) {
        BlockHitResult hit = ray(p, ClipContext.Fluid.NONE);
        if (hit == null) return null;
        BlockState st = p.level().getBlockState(hit.getBlockPos());
        return st.getBlock() instanceof LiquidBlockContainer ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
    }

    /** 按此刻的朝向用空桶右键会舀到的水源格；舀不到为 null */
    public static BlockPos drainTarget(ServerPlayer p) {
        BlockHitResult hit = ray(p, ClipContext.Fluid.SOURCE_ONLY);
        return hit != null && matches(p, hit.getBlockPos(), Fluid.WATER) ? hit.getBlockPos() : null;
    }

    private static boolean matches(ServerPlayer p, BlockPos pos, Fluid kind) {
        FluidState fs = p.level().getFluidState(pos);
        return fs.is(kind == Fluid.WATER ? FluidTags.WATER : FluidTags.LAVA) && fs.isSource();
    }

    public static PlaceProbe.Drain drain(ServerPlayer p, BlockPos at, Fluid kind) {
        BlockHitResult hit = ray(p, ClipContext.Fluid.SOURCE_ONLY);
        if (hit == null) return PlaceProbe.Drain.WAIT;
        if (at.equals(hit.getBlockPos()))
            return matches(p, at, kind) ? PlaceProbe.Drain.AIMED : PlaceProbe.Drain.GONE;
        return at.equals(hit.getBlockPos().relative(hit.getDirection())) && !matches(p, at, kind)
                ? PlaceProbe.Drain.GONE : PlaceProbe.Drain.WAIT;
    }

    private static BlockHitResult ray(ServerPlayer p, ClipContext.Fluid fluids) {
        net.minecraft.world.phys.Vec3 from = p.getEyePosition();
        net.minecraft.world.phys.Vec3 to = from.add(p.getViewVector(1.0f).scale(p.blockInteractionRange()));
        BlockHitResult hit = MtWorld.raycast(p.level(), new ClipContext(from, to, ClipContext.Block.OUTLINE, fluids, p));
        return hit.getType() == HitResult.Type.MISS ? null : hit;
    }

    /** 身边最近的静止水源（正在倒的那一格是水源时就是它） */
    private static Vec3 source(ServerLevel w, ServerPlayer p, BlockPos prefer) {
        if (prefer != null && still(w, prefer)) return cell(prefer);
        BlockPos at = p.blockPosition();
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        BlockPos best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-SOURCE_R, -SOURCE_DOWN, -SOURCE_R), at.offset(SOURCE_R, SOURCE_UP, SOURCE_R))) {
            if (!still(w, q)) continue;
            double d = q.getCenter().distanceToSqr(eye);
            if (d < bestD) {
                bestD = d;
                best = q.immutable();
            }
        }
        return best == null ? null : cell(best);
    }

    /** 侧面倒水先试的方向：倒水格下面有地（水当场往两边流）的那一侧优先，其余按这个顺序 */
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    private static boolean falls(ServerLevel w, BlockPos source) {
        BlockState below = w.getBlockState(source.below());
        return below.isAir() || below.is(Blocks.COBWEB) || below.is(Blocks.FIRE);
    }

    private static boolean open(ServerLevel w, BlockPos q) {
        return w.getBlockState(q).isAir();
    }

    private static boolean still(ServerLevel w, BlockPos q) {
        FluidState fs = w.getFluidState(q);
        return fs.is(FluidTags.WATER) && fs.isSource();
    }

    private static Vec3 cell(BlockPos q) {
        return new Vec3(q.getX(), q.getY(), q.getZ());
    }
}
