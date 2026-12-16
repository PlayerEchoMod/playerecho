package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GateJournal;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;

/** Run the two environments in separate JVMs, keeping only the isolated GameTest world between them. */
public class GateRestartGameTests {
    private static final String FIXTURE = "gateRecoveryRestartFixture";
    private static final BlockPos RESTORE = new BlockPos(4096, 128, 4096), KEEP = RESTORE.east();
    private static final ChunkPos OWNED = new ChunkPos(RESTORE), USER = new ChunkPos(RESTORE.east(32));

    private record Startup(boolean ownedReleased, boolean userKept) {}
    private static Startup startup;

    static void register() {
        var phase = net.minecraft.resources.Identifier.fromNamespaceAndPath("playerecho", "gate_restart_observe");
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, phase);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(phase, server -> {
            if (WorldState.root().get(FIXTURE) instanceof JsonObject fixture
                    && fixture.get("jvmStarted").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime()) {
                var world = server.overworld();
                startup = new Startup(!world.getForceLoadedChunks().contains(OWNED.toLong()), world.getForceLoadedChunks().contains(USER.toLong()));
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (WorldState.root().get(FIXTURE) instanceof JsonObject fixture
                    && fixture.get("jvmStarted").getAsLong() == ManagementFactory.getRuntimeMXBean().getStartTime()) {
                // TestRunContext$1 removes every force-load on completion. Restore the prepared ordinary-world
                // state after that test-only cleanup, then persist it for the genuinely separate next JVM.
                var world = server.overworld();
                world.setChunkForced(OWNED.x, OWNED.z, true); world.setChunkForced(USER.x, USER.z, true);
                world.save(null, true, false);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_restart_prepare", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void prepare(GameTestHelper ctx) {
        var world = ctx.getLevel();
        ctx.assertTrue(!world.getForceLoadedChunks().contains(OWNED.toLong()) && !world.getForceLoadedChunks().contains(USER.toLong()), "restart fixture must start with unforced chunks");
        ctx.assertTrue(world.isEmptyBlock(RESTORE) && world.isEmptyBlock(KEEP), "restart fixture starts in air");
        world.setChunkForced(USER.x, USER.z, true);
        ctx.assertTrue(GateJournal.prepareChunks(world, List.of(OWNED, USER)), "persist ticket ownership before force-loading");
        world.setChunkForced(OWNED.x, OWNED.z, true);
        ctx.assertTrue(GateJournal.prepare(world, Map.of(RESTORE, Blocks.OBSIDIAN.defaultBlockState(), KEEP, Blocks.OBSIDIAN.defaultBlockState())), "persist originals before placing blocks");
        world.setBlockAndUpdate(RESTORE, Blocks.OBSIDIAN.defaultBlockState());
        world.setBlockAndUpdate(KEEP, Blocks.DIAMOND_BLOCK.defaultBlockState());
        JsonObject fixture = new JsonObject();
        fixture.addProperty("jvmStarted", ManagementFactory.getRuntimeMXBean().getStartTime());
        WorldState.root().add(FIXTURE, fixture);
        world.save(null, true, false);
        ctx.assertTrue(WorldState.save(), "persist restart fixture");
        ctx.assertTrue(NullStrike.job == null, "leave an abandoned journal, with no live skill to close it during shutdown");
        SoldierGameTests.log("AC-GATE-RESTART prepare: abandoned records and world blocks flushed, JVM=%d", fixture.get("jvmStarted").getAsLong());
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_restart_verify", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void verify(GameTestHelper ctx) {
        var world = ctx.getLevel();
        ctx.assertTrue(WorldState.root().get(FIXTURE) instanceof JsonObject, "must reopen the same prepared world");
        JsonObject fixture = WorldState.root().getAsJsonObject(FIXTURE);
        ctx.assertTrue(fixture.get("jvmStarted").getAsLong() != ManagementFactory.getRuntimeMXBean().getStartTime(), "must be a different JVM, not a simulated reload");
        ctx.assertTrue(world.isEmptyBlock(RESTORE), "startup must restore abandoned gate block from actual saved chunk");
        ctx.assertTrue(world.getBlockState(KEEP).is(Blocks.DIAMOND_BLOCK), "startup must retain player's changed block");
        ctx.assertTrue(startup != null && startup.ownedReleased() && startup.userKept(), "startup before GameTest cleanup must release only the gate's owned forced chunk: " + startup);
        ctx.assertTrue(WorldState.root().getAsJsonObject(GateJournal.KEY).size() == 0 && WorldState.root().getAsJsonObject(GateJournal.CHUNKS).size() == 0 && NullStrike.job == null, "startup must retire reconciled records without reopening skill");
        world.setBlockAndUpdate(KEEP, Blocks.AIR.defaultBlockState());
        world.setChunkForced(USER.x, USER.z, false);
        world.save(null, true, false);
        WorldState.root().remove(FIXTURE); WorldState.save();
        SoldierGameTests.log("AC-GATE-RESTART verified: distinct JVM, same world, blocks restored/player edit kept, owned tickets released, skill closed");
        ctx.succeed();
    }
}
