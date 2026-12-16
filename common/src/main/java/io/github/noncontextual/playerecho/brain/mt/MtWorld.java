package io.github.noncontextual.playerecho.brain.mt;

import io.github.noncontextual.playerecho.brain.core.MtGuard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * 大脑里的世界射线都从这里走（perf_mt.md §3.4、§6 MT-0）：Visibility 视线、MacePack 矛线的 canSee、BotInput 准星的方块射线、MaceProbe 的柱扫描。
 * brainThreads = 0：原样调原版。≥ 1 且在主线程：仍调原版（结果与今天逐次相同），verify 时另按工作线程语义在 ChunkView 上射一次比对；
 * 在 BrainWorker 上：只在 ChunkView 上射（查不到区块 → MtAbort）。两段在区块视图上重写的判定（Entity.raycast、LivingEntity.canSee），行为对齐 1.21.11 原版。
 */
public final class MtWorld {
    private MtWorld() {}

    public static BlockHitResult raycast(Level w, ClipContext ctx) {
        if (!Mt.on) return liveClip(w, ctx);
        if (MtGuard.onWorker()) return ChunkView.of(w).clip(ctx);
        BlockHitResult live = liveClip(w, ctx);
        if (Mt.verify) verify("ray", w, ctx, live);
        return live;
    }

    /** 主线程的原版射线：服务端世界经 {@link ChunkMemo} 调同一个 BlockGetter.clip（逐格算法不变，只省掉逐格重复的区块查找） */
    private static BlockHitResult liveClip(Level w, ClipContext ctx) {
        if (!(w instanceof net.minecraft.server.level.ServerLevel)) return w.clip(ctx);
        return new ChunkMemo(w).clip(ctx);
    }

    /**
     * 原版射线用的方块读取口（javap 1.21.11：Level 只覆写 BlockGetter 的 getBlockState / getFluidState / getBlockEntity；
     * 前两个 = 界外 VOID_AIR / 空流体，界内 getChunk(x >> 4, z >> 4) 再读区块）。这里同样判界，只记住上一次的区块对象：
     * 一次射线在主线程上做完，中途区块不会换对象。方块实体、高度原样转给世界。
     * 与原版的唯一差别（FREEZE1212）：没加载的区块不现场加载，按 VOID_AIR / 空流体读（getChunkNow）。原版 getChunk 会在主线程同步读盘 / 生成，
     * 高空长坠落时珍珠弹道推演每 tick 伸进远处区块，服务器线程卡在区块加载里（4064 高世界实测 15 / 25 次抽样）
     */
    private static final class ChunkMemo implements net.minecraft.world.level.BlockGetter {
        private final Level w;
        private long key = Long.MIN_VALUE;
        private net.minecraft.world.level.chunk.LevelChunk chunk;

        ChunkMemo(Level w) {
            this.w = w;
        }

        private net.minecraft.world.level.chunk.LevelChunk chunk(net.minecraft.core.BlockPos p) {
            int cx = net.minecraft.core.SectionPos.blockToSectionCoord(p.getX()), cz = net.minecraft.core.SectionPos.blockToSectionCoord(p.getZ());
            long k = net.minecraft.world.level.ChunkPos.asLong(cx, cz);
            if (k != key) {
                chunk = ((net.minecraft.server.level.ServerLevel) w).getChunkSource().getChunkNow(cx, cz);
                key = k;
            }
            return chunk;
        }

        @Override
        public net.minecraft.world.level.block.state.BlockState getBlockState(net.minecraft.core.BlockPos p) {
            var c = w.isInValidBounds(p) ? chunk(p) : null;
            return c != null ? c.getBlockState(p) : net.minecraft.world.level.block.Blocks.VOID_AIR.defaultBlockState();
        }

        @Override
        public net.minecraft.world.level.material.FluidState getFluidState(net.minecraft.core.BlockPos p) {
            var c = w.isInValidBounds(p) ? chunk(p) : null;
            return c != null ? c.getFluidState(p) : net.minecraft.world.level.material.Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(net.minecraft.core.BlockPos p) {
            return chunk(p) == null ? null : w.getBlockEntity(p);
        }


        @Override
        public int getHeight() {
            return w.getHeight();
        }

        @Override
        public int getMinY() {
            return w.getMinY();
        }
    }

    /** = p.raycast(maxDistance, 1f, includeFluids)（Entity.raycast，ServerPlayerEntity / PlayerEntity 不覆写） */
    public static HitResult raycast(Entity p, double maxDistance, boolean includeFluids) {
        if (!Mt.on) return p.pick(maxDistance, 1f, includeFluids);
        MtBuffer b = Mt.consumer();
        if (b != null) {
            int i = b.nextCall(MtKernel.XHAIR);
            if (b.sampled) Mt.consume(b, MtKernel.XHAIR, i, xhairKey(SCRATCH.clear(), p, maxDistance, includeFluids));
            b.record(MtKernel.XHAIR, i, maxDistance, includeFluids ? 1 : 0);
        }
        if (MtGuard.onWorker()) return ChunkView.of(p.level()).clip(context(p, maxDistance, includeFluids));
        HitResult live = p.pick(maxDistance, 1f, includeFluids);
        if (Mt.verify) verify("xhair", p.level(), context(p, maxDistance, includeFluids), (BlockHitResult) live);
        return live;
    }

    /** Entity.raycast 里建的那个上下文（相机位置、朝向向量 × 距离、OUTLINE） */
    public static ClipContext context(Entity p, double maxDistance, boolean includeFluids) {
        Vec3 eye = p.getEyePosition(1f), rot = p.getViewVector(1f);
        Vec3 end = eye.add(rot.x * maxDistance, rot.y * maxDistance, rot.z * maxDistance);
        return new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                includeFluids ? ClipContext.Fluid.ANY : ClipContext.Fluid.NONE, p);
    }

    public static final class OutlineRead {
        private final Level world;
        private final ChunkView chunks;
        private final Vec3 eye, direction;
        private final double distance;
        private final long blocks = Mt.blocks;
        private BlockHitResult result;

        public OutlineRead(Entity p, double distance) {
            world = p.level();
            chunks = ChunkView.of(world);
            eye = p.getEyePosition(1f);
            direction = p.getViewVector(1f);
            this.distance = distance;
            var end = end();
            int minX = net.minecraft.util.Mth.floor(Math.min(eye.x, end.x));
            int maxX = net.minecraft.util.Mth.floor(Math.max(eye.x, end.x));
            int minZ = net.minecraft.util.Mth.floor(Math.min(eye.z, end.z));
            int maxZ = net.minecraft.util.Mth.floor(Math.max(eye.z, end.z));
            chunks.prefetchBox(minX, minZ, maxX, maxZ);
        }

        private Vec3 end() {
            return eye.add(direction.x * distance, direction.y * distance, direction.z * distance);
        }

        public void compute() {
            long start = io.github.noncontextual.playerecho.brain.core.Prof.t0();
            try {
                result = chunks.ordinaryCollision().clip(new ClipContext(eye, end(),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
            } catch (MtAbort unavailable) {
                result = null;
            } finally {
                io.github.noncontextual.playerecho.brain.core.Prof.lap("workers:snapshotOutline", start);
            }
        }

        public BlockHitResult hit(Entity p, double reach) {
            return result != null && distance == reach && blocks == Mt.blocks && WorldScope.same(p, world)
                    && eye.equals(p.getEyePosition(1f)) && direction.equals(p.getViewVector(1f)) ? result : null;
        }
    }

    /** = p.canSee(e)（LivingEntity.canSee(Entity)：COLLIDER、不看流体、到对方眼高、超过 128 格看不见） */
    public static boolean canSee(LivingEntity p, Entity e) {
        if (!Mt.on) return p.hasLineOfSight(e);
        if (MtGuard.onWorker()) return canSeeOn(ChunkView.of(p.level()), p, e);
        boolean live = p.hasLineOfSight(e);
        if (Mt.verify) {
            try {
                boolean table = canSeeOn(ChunkView.of(p.level()), p, e);
                Mt.verified("canSee", table == live, live, table);
            } catch (MtAbort a) {
                Mt.aborted("canSee", a);
            }
        }
        return live;
    }

    /** canSee 的工作线程语义版本（GameTest 比对用） */
    public static boolean canSeeTable(LivingEntity p, Entity e) {
        return canSeeOn(ChunkView.of(p.level()), p, e);
    }

    static boolean canSeeOn(ChunkView view, LivingEntity p, Entity e) {
        if (!WorldScope.same(e, p)) return false;
        Vec3 from = new Vec3(p.getX(), p.getEyeY(), p.getZ()), to = new Vec3(e.getX(), e.getEyeY(), e.getZ());
        if (to.distanceTo(from) > 128.0) return false;
        return view.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    /** 同一个上下文按工作线程语义（只读 ChunkView 表）射一次；GameTest 与 verify 用 */
    public static BlockHitResult raycastTable(Level w, ClipContext ctx) {
        return ChunkView.of(w).clip(ctx);
    }

    private static void verify(String what, Level w, ClipContext ctx, BlockHitResult live) {
        try {
            BlockHitResult table = raycastTable(w, ctx);
            Mt.verified(what, same(live, table), describe(live), describe(table));
        } catch (MtAbort a) {
            Mt.aborted(what, a);
        }
    }

    /** 两次方块射线结果逐项相同：类型、命中点、方块、面、是否在方块里 */
    public static boolean same(BlockHitResult a, BlockHitResult b) {
        return a.getType() == b.getType() && a.getLocation().equals(b.getLocation()) && a.getBlockPos().equals(b.getBlockPos())
                && a.getDirection() == b.getDirection() && a.isInside() == b.isInside() && a.isWorldBorderHit() == b.isWorldBorderHit();
    }

    public static String describe(BlockHitResult r) {
        return r.getType() + "@" + r.getLocation() + " " + r.getBlockPos().toShortString() + " " + r.getDirection() + (r.isInside() ? " inside" : "");
    }

    // ---- MT-0 预测：XHAIR（按本 tick 第几次调用）、RAY（按目标） ----
    private static final MtKey SCRATCH = new MtKey();

    static MtKey xhairKey(MtKey k, Entity p, double maxDistance, boolean includeFluids) {
        Vec3 eye = p.getEyePosition(1f);
        return k.l("entity", p.getId()).d("eye", eye.x).d("eye", eye.y).d("eye", eye.z).f("yaw", p.getYRot()).f("pitch", p.getXRot())
                .d("reach", maxDistance).b("fluids", includeFluids).l("blocks", Mt.blocks);
    }

    /** fork：照上一 tick 这名兵的各次准星射线（距离、流体），按此刻的姿态写预计键 */
    public static void forkXhair(MtBuffer b, Entity p, long tick) {
        for (MtBuffer.Rec r : b.recorded(MtKernel.XHAIR))
            xhairKey(b.put(MtKernel.XHAIR, r.at, MtBuffer.PREDICTED, tick), p, r.args[0], r.args[1] != 0);
    }

    static MtKey rayKey(MtKey k, LivingEntity observer, LivingEntity target) {
        Vec3 a = observer.getEyePosition(), t = target.getEyePosition();
        return k.l("observer", observer.getId()).d("observerEye", a.x).d("observerEye", a.y).d("observerEye", a.z)
                .d("targetEye", t.x).d("targetEye", t.y).d("targetEye", t.z).l("blocks", Mt.blocks);
    }

    /** LosCache 真射一条的那一行（Visibility.raycast 之前）调：K-RAY 的消费点 */
    public static void ray(LivingEntity observer, LivingEntity target) {
        MtBuffer b = Mt.consumer();
        if (b == null) return;
        if (b.sampled) Mt.consume(b, MtKernel.RAY, target, rayKey(SCRATCH.clear(), observer, target));
        b.record(MtKernel.RAY, target);
    }

    /** fork：上一 tick 这名兵真射过的目标，按此刻两边的眼位写预计键 */
    public static void forkRay(MtBuffer b, LivingEntity observer, long tick) {
        for (MtBuffer.Rec r : b.recorded(MtKernel.RAY))
            if (r.at instanceof LivingEntity t) rayKey(b.put(MtKernel.RAY, t, MtBuffer.PREDICTED, tick), observer, t);
    }
}
