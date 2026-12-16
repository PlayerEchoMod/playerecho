package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.BrainWorker;
import io.github.noncontextual.playerecho.brain.mt.ChunkView;
import io.github.noncontextual.playerecho.brain.mt.MtWorld;
import io.github.noncontextual.playerecho.brain.mech.LandingProbe;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.function.Supplier;

/**
 * MT-0（docs/design/perf_mt.md §6）：取区块守卫在工作线程上把死锁 / 悄悄返回 null 变成异常；ChunkView 的「工作线程语义」读数（只读预先解析的表）
 * 与原版逐格、逐条射线相同（AC-MT0-2、AC-MT0-3）
 */
public class MtGameTests {
    /** 在 BrainWorker 上跑，5 s 内必须结束；返回它抛出的异常 */
    private static Throwable onWorker(GameTestHelper ctx, String what, Runnable r) {
        Throwable[] thrown = {null};
        BrainWorker w = new BrainWorker(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                thrown[0] = t;
            }
        }, "mt-gt-" + what);
        w.start();
        try {
            w.join(5000);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        ctx.assertTrue(!w.isAlive(), what + ": worker still running after 5 s (deadlock: the guard did not fire)");
        return thrown[0];
    }

    private static void guarded(GameTestHelper ctx, String what, Runnable r) {
        Throwable t = onWorker(ctx, what, r);
        ctx.assertTrue(t instanceof IllegalStateException && t.getMessage() != null && t.getMessage().startsWith("[mt] "),
                what + " on a brain worker must throw the [mt] guard exception, got " + t);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mt0_guard", structure = "fakesoldiers-gametest:arena_open", maxTicks = 200)
    public void chunkCallsOnABrainWorkerThrowInsteadOfDeadlockingOrReadingNull(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mt0_guard", (player, tick) -> {
            var world = ctx.getLevel();
            BlockPos at = ctx.absolutePos(new BlockPos(16, 2, 16));
            int cx = at.getX() >> 4, cz = at.getZ() >> 4;
            var chunk = world.getChunkSource().getChunkNow(cx, cz);
            ctx.assertTrue(chunk != null, "fixture chunk must be loaded on the main thread");
            guarded(ctx, "getWorldChunk", () -> world.getChunkSource().getChunkNow(cx, cz));
            guarded(ctx, "getChunk", () -> world.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true));
            guarded(ctx, "getChunkFuture", () -> world.getChunkSource().getChunkFuture(cx + 400, cz, ChunkStatus.FULL, true));
            guarded(ctx, "World.getBlockState", () -> world.getBlockState(at));
            guarded(ctx, "World.raycast", () -> world.clip(new ClipContext(Vec3.atCenterOf(at), Vec3.atCenterOf(at).add(4, 0, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)));
            BlockState original = world.getBlockState(at);
            guarded(ctx, "Level.setBlock", () -> world.setBlock(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL));
            guarded(ctx, "LevelChunk.setBlockState", () -> chunk.setBlockState(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL));
            guarded(ctx, "Entity.setYRot", () -> player.setYRot(90));
            ctx.assertTrue(world.getBlockState(at) == original, "the worker must leave the fixture block untouched");
            // 预先解析好的表在工作线程上可读；表外的区块中止（MtAbort），不去问 chunk manager
            ChunkView view = ChunkView.of(world);
            view.prefetch(cx, cz);
            BlockState[] read = {null};
            Throwable ok = onWorker(ctx, "ChunkView", () -> read[0] = view.getBlockState(at));
            ctx.assertTrue(ok == null && read[0] == world.getBlockState(at), "ChunkView reads a prefetched chunk on a worker: " + ok);
            Throwable far = onWorker(ctx, "ChunkView far", () -> view.getBlockState(at.offset(16 * 400, 0, 0)));
            ctx.assertTrue(far instanceof io.github.noncontextual.playerecho.brain.mt.MtAbort, "a chunk outside the table aborts on a worker, got " + far);
            BlockPos floor = ctx.absolutePos(new BlockPos(18, 3, 18));
            for (var material : new Block[]{Blocks.GRASS_BLOCK, Blocks.BARRIER, Blocks.POWDER_SNOW}) {
                world.setBlock(floor, material.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
                player.snapTo(floor.getX() + 0.5, floor.getY() + 4, floor.getZ() + 0.5, 0, 0);
                player.setOnGround(false);
                player.setDeltaMovement(0, -0.2, 0);
                var landing = new LandingProbe();
                var chunks = LandingProbe.prepare(player, false);
                double bottom = VoidZones.bottom(world, player.getX(), player.getZ());
                boolean[] produced = {false};
                Throwable failure = onWorker(ctx, "landing", () -> produced[0] = landing.predict(player, chunks, bottom));
                ctx.assertTrue(failure == null && produced[0] == (material != Blocks.POWDER_SNOW),
                        "draft eligibility " + material + " produced=" + produced[0] + " failure=" + failure);
                var vanilla = new LandingProbe().of(player);
                ctx.assertTrue(vanilla != null && vanilla.equals(landing.of(player)), "landing differs on " + material);
            }
            // 落柱里有船：工作线程不碰实体，主线程不出草稿，落点仍算到船顶
            world.setBlock(floor, Blocks.STONE.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
            var boat = EntityType.OAK_BOAT.create(world, EntitySpawnReason.COMMAND);
            boat.snapTo(floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 0.5, 0, 0);
            world.addFreshEntity(boat);
            player.snapTo(floor.getX() + 0.5, floor.getY() + 4, floor.getZ() + 0.5, 0, 0);
            player.setOnGround(false);
            player.setDeltaMovement(0, -0.2, 0);
            ctx.assertTrue(LandingProbe.prepare(player, false) == null, "a boat in the fall column must keep the landing draft off the workers");
            var onBoat = new LandingProbe().of(player);
            ctx.assertTrue(onBoat != null && onBoat.at().y() > floor.getY() + 1.2, "landing ignores the boat: " + onBoat);
            boat.discard();
            SoldierGameTests.log("AC-MT0-2 guard getWorldChunk/getChunk/getBlockState/raycast throw on worker; ChunkView read ok, far chunk aborts");
            return true;
        });
    }

    private static final Supplier<BlockState>[] FIXTURE = fixture();

    @SuppressWarnings("unchecked")
    private static Supplier<BlockState>[] fixture() {
        return new Supplier[]{
                Blocks.AIR::defaultBlockState, Blocks.STONE::defaultBlockState, Blocks.GLASS::defaultBlockState, Blocks.GLASS_PANE::defaultBlockState,
                Blocks.OAK_FENCE::defaultBlockState, () -> Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP),
                Blocks.OAK_SLAB::defaultBlockState, Blocks.OAK_STAIRS::defaultBlockState, Blocks.COBWEB::defaultBlockState, Blocks.WATER::defaultBlockState,
                Blocks.LAVA::defaultBlockState, Blocks.CHEST::defaultBlockState, () -> Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true),
                Blocks.OAK_TRAPDOOR::defaultBlockState, Blocks.POWDER_SNOW::defaultBlockState, () -> Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3),
                Blocks.IRON_BARS::defaultBlockState, Blocks.OAK_LEAVES::defaultBlockState, Blocks.SCAFFOLDING::defaultBlockState, Blocks.HOPPER::defaultBlockState,
                Blocks.TINTED_GLASS::defaultBlockState, Blocks.COBBLESTONE_WALL::defaultBlockState, Blocks.LADDER::defaultBlockState, Blocks.SHULKER_BOX::defaultBlockState,
        };
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mt0_chunkview", structure = "fakesoldiers-gametest:arena_open", maxTicks = 300)
    public void chunkViewTableReadsMatchVanillaPerCellAndPerRay(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_mt0_chunkview", (player, tick) -> {
            var world = ctx.getLevel();
            BlockPos base = ctx.absolutePos(new BlockPos(13, 2, 13));
            int n = 0;
            for (int x = 0; x < 7; x++)
                for (int y = 0; y < 5; y++)
                    for (int z = 0; z < 7; z++, n++) {
                        BlockPos at = base.offset(x, y, z);
                        ctx.assertTrue(ctx.getBounds().contains(Vec3.atCenterOf(at)), "fixture must stay inside the arena");
                        world.setBlock(at, FIXTURE[(n * 7 + y) % FIXTURE.length].get(), Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_CLIENTS);
                    }
            ChunkView view = ChunkView.of(world);
            for (int cx = (base.getX() >> 4) - 1; cx <= ((base.getX() + 6) >> 4) + 1; cx++)
                for (int cz = (base.getZ() >> 4) - 1; cz <= ((base.getZ() + 6) >> 4) + 1; cz++) view.prefetch(cx, cz);
            int cells = 0, entities = 0;
            for (int x = -1; x <= 7; x++)
                for (int y = -1; y <= 5; y++)
                    for (int z = -1; z <= 7; z++) {
                        BlockPos at = base.offset(x, y, z);
                        ctx.assertTrue(view.getBlockState(at) == world.getBlockState(at), "block state differs at " + at.toShortString());
                        ctx.assertTrue(view.getFluidState(at) == world.getFluidState(at), "fluid state differs at " + at.toShortString());
                        if (world.getBlockState(at).hasBlockEntity()) {
                            // 原版在主线程上查不到会现建（IMMEDIATE）；先让它建好，表读法只读、拿到的必须是同一个
                            var be = world.getBlockEntity(at);
                            ctx.assertTrue(be != null && view.getBlockEntity(at) == be, "block entity differs at " + at.toShortString());
                            entities++;
                        }
                        cells++;
                    }
            // 射线：外圈网格点 → 穿过夹具的对面点，四种形状 × 流体组合；同一个上下文在 ChunkView 表上与原版 World 上各射一次
            Vec3 c = Vec3.atLowerCornerOf(base).add(3.5, 2.5, 3.5);
            ClipContext.Block[] shapes = {ClipContext.Block.OUTLINE, ClipContext.Block.COLLIDER, ClipContext.Block.VISUAL};
            ClipContext.Fluid[] fluids = {ClipContext.Fluid.NONE, ClipContext.Fluid.ANY, ClipContext.Fluid.SOURCE_ONLY};
            int rays = 0, hits = 0;
            for (double a = 0; a < Math.PI * 2; a += Math.PI / 12)
                for (double e = -1.2; e <= 1.21; e += 0.3)
                    for (double r : new double[]{2.3, 6.1}) {
                        Vec3 from = c.add(Math.cos(a) * Math.cos(e) * r, Math.sin(e) * r, Math.sin(a) * Math.cos(e) * r);
                        Vec3 to = c.add(c.subtract(from).scale(1.37)).add(0.11, -0.07, 0.05);
                        for (var s : shapes)
                            for (var f : fluids) {
                                ClipContext ray = new ClipContext(from, to, s, f, player);
                                BlockHitResult live = world.clip(ray), table = MtWorld.raycastTable(world, ray);
                                ctx.assertTrue(MtWorld.same(live, table), "ray differs " + s + "/" + f + " " + from + " -> " + to + ": live "
                                        + MtWorld.describe(live) + " table " + MtWorld.describe(table));
                                rays++;
                                if (live.getType() != net.minecraft.world.phys.HitResult.Type.MISS) hits++;
                            }
                    }
            // 准星（Entity.raycast 复刻的上下文）与 canSee（LivingEntity.canSee 复刻）
            player.snapTo(c.x - 5, base.getY() + 1, c.z - 5, 0, 0);
            int crosshairs = 0;
            for (float yaw = -180; yaw < 180; yaw += 15)
                for (float pitch = -60; pitch <= 60; pitch += 15) {
                    player.setYRot(yaw);
                    player.setXRot(pitch);
                    for (boolean fl : new boolean[]{false, true}) {
                        BlockHitResult live = (BlockHitResult) player.pick(9.0, 1f, fl);
                        BlockHitResult table = MtWorld.raycastTable(world, MtWorld.context(player, 9.0, fl));
                        ctx.assertTrue(MtWorld.same(live, table), "crosshair differs yaw=" + yaw + " pitch=" + pitch + " fluids=" + fl);
                        crosshairs++;
                    }
                }
            ArmorStand stand = EntityType.ARMOR_STAND.create(world, EntitySpawnReason.COMMAND);
            int sights = 0;
            if (stand != null) {
                world.addFreshEntity(stand);
                for (int x = -1; x <= 7; x += 2)
                    for (int z = -1; z <= 7; z += 2)
                        for (int y = 0; y <= 4; y += 2) {
                            stand.snapTo(base.getX() + x + 0.5, base.getY() + y, base.getZ() + z + 0.5, 0, 0);
                            ctx.assertTrue(player.hasLineOfSight(stand) == MtWorld.canSeeTable(player, stand), "canSee differs at " + stand.blockPosition().toShortString());
                            sights++;
                        }
                stand.discard();
            }
            ctx.assertTrue(cells > 500 && entities > 0 && rays >= 3888 && hits > rays / 4 && crosshairs >= 432 && sights > 50,
                    "coverage cells=" + cells + " blockEntities=" + entities + " rays=" + rays + " hits=" + hits + " crosshairs=" + crosshairs + " sights=" + sights);
            SoldierGameTests.log("AC-MT0-3 chunkView cells=%d blockEntities=%d rays=%d hits=%d crosshairs=%d sights=%d identical=true",
                    cells, entities, rays, hits, crosshairs, sights);
            return true;
        });
    }
}
