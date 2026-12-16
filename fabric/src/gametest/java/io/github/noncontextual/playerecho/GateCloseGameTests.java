package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GateJournal;
import io.github.noncontextual.playerecho.world.WorldState;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import java.util.List;
import java.util.Map;

/** F4 (first_principles_1104): closing a gate no longer flushes the world; records are marked closed and retired by later saves. */
public class GateCloseGameTests {
    private static final BlockPos GATE = new BlockPos(8192, 128, 8192);
    private static final ChunkPos CHUNK = new ChunkPos(GATE);

    private static JsonObject row(String key, String id) {
        return WorldState.root().getAsJsonObject(key).getAsJsonObject(id);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_gate_close", structure = "fakesoldiers-gametest:arena", maxTicks = 100)
    public void closeRetiresWithoutFlush(GameTestHelper ctx) {
        var world = ctx.getLevel();
        String block = world.dimension().identifier() + "/" + GATE.asLong(), chunk = world.dimension().identifier() + "/" + CHUNK.toLong();
        WorldState.root().remove(GateJournal.KEY); WorldState.root().remove(GateJournal.CHUNKS);
        world.setBlockAndUpdate(GATE, Blocks.AIR.defaultBlockState());

        ctx.assertTrue(GateJournal.prepareChunks(world, List.of(CHUNK)) && GateJournal.prepare(world, Map.of(GATE, Blocks.OBSIDIAN.defaultBlockState())), "open: records written");
        world.setBlockAndUpdate(GATE, Blocks.OBSIDIAN.defaultBlockState());
        ctx.assertTrue(!(GateJournal.prepare(world, Map.of(GATE, Blocks.CRYING_OBSIDIAN.defaultBlockState()))), "a live gate still owns its position");

        world.setBlockAndUpdate(GATE, Blocks.AIR.defaultBlockState());
        GateJournal.close(world, GATE); GateJournal.closeChunk(world, CHUNK);
        ctx.assertTrue(row(GateJournal.KEY, block).get("closed").getAsBoolean() && row(GateJournal.CHUNKS, chunk).get("closed").getAsBoolean(), "close marks, does not drop");

        // Autosave only queues chunk IO: the first save marks, the next one retires.
        GateJournal.retireClosed(false);
        ctx.assertTrue(row(GateJournal.KEY, block).has("saved") && row(GateJournal.CHUNKS, chunk).has("saved"), "first autosave only marks");
        GateJournal.retireClosed(false);
        ctx.assertTrue(!(WorldState.root().getAsJsonObject(GateJournal.KEY).has(block) || WorldState.root().getAsJsonObject(GateJournal.CHUNKS).has(chunk)), "second autosave retires");

        // A closed record awaiting retirement must not block a new gate at the same place; a flushing save retires at once.
        ctx.assertTrue(GateJournal.prepare(world, Map.of(GATE, Blocks.OBSIDIAN.defaultBlockState())), "fresh open");
        GateJournal.close(world, GATE);
        ctx.assertTrue(GateJournal.prepare(world, Map.of(GATE, Blocks.OBSIDIAN.defaultBlockState())), "reopen over a closed record");
        ctx.assertTrue(!(row(GateJournal.KEY, block).has("closed")), "reopened record is live again");
        GateJournal.close(world, GATE);
        GateJournal.retireClosed(true);
        ctx.assertTrue(!(WorldState.root().getAsJsonObject(GateJournal.KEY).has(block)), "flushing save retires immediately");

        // Crash before the restored chunk reached disk: the closed record still repairs the gate block on startup.
        ctx.assertTrue(GateJournal.prepare(world, Map.of(GATE, Blocks.OBSIDIAN.defaultBlockState())), "open for crash case");
        GateJournal.close(world, GATE);
        world.setBlockAndUpdate(GATE, Blocks.OBSIDIAN.defaultBlockState());
        var result = GateJournal.recover(world.getServer());
        ctx.assertTrue(result.restored() == 1 && world.isEmptyBlock(GATE), "closed record restores a gate block that never reached disk: " + result);

        WorldState.root().remove(GateJournal.KEY); WorldState.root().remove(GateJournal.CHUNKS); WorldState.save();
        ctx.succeed();
    }
}
