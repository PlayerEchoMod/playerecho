package io.github.noncontextual.playerecho.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

import java.util.LinkedHashMap;

/** TAIL1226 */
public final class SpentLava {
    private record Source(ServerLevel world, BlockPos pos) {}
    private record Check(long next, long expires) {}
    private static final LinkedHashMap<Source, Check> PENDING = new LinkedHashMap<>();
    private static final int QUIET = 100, INTERVAL = 20, BUDGET = 4;

    private SpentLava() {}

    public static void begin(ServerLevel world, BlockPos pos) {
        long now = world.getGameTime();
        PENDING.put(new Source(world, pos.immutable()), new Check(now + INTERVAL, now + QUIET));
    }

    public static void cancel(ServerLevel world, BlockPos pos) {
        PENDING.remove(new Source(world, pos));
    }

    public static void changing(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (chunk.getLevel() instanceof ServerLevel world && world.getServer().isSameThread()
                && !PENDING.isEmpty() && state != Blocks.LAVA.defaultBlockState()) cancel(world, pos);
    }

    public static void tick(MinecraftServer server) {
        for (int i = 0; i < BUDGET && !PENDING.isEmpty(); i++) {
            var first = PENDING.firstEntry();
            Source source = first.getKey();
            ServerLevel world = source.world;
            BlockPos pos = source.pos;
            long now = world.getGameTime();
            Check check = first.getValue();
            if (now < check.next) return;
            PENDING.pollFirstEntry();
            boolean loaded = world.hasChunkAt(pos);
            boolean busy = !loaded || !world.getEntitiesOfClass(LivingEntity.class, new AABB(pos).inflate(12),
                    e -> e.isAlive() && !e.isSpectator() && (e instanceof Player || e.isInLava()
                            || e instanceof Mob mob && mob.getTarget() != null)).isEmpty();
            if (busy || now < check.expires) {
                PENDING.put(source, new Check(now + INTERVAL, busy ? now + QUIET : check.expires));
            } else if (world.getBlockState(pos) == Blocks.LAVA.defaultBlockState()) {
                world.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
        }
    }

    public static void runtimeStopped() {
        PENDING.clear();
    }
}
