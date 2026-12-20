package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.deploy.GtGates;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.TargetKind;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;

public class StandbyDeploymentReproGameTests {
    private static final boolean ENABLED = "1".equals(System.getenv("PLAYERECHO_STANDBY_REPRO"));
    private static final int SAMPLES = 200;
    private static final int OVERWORLD = 0, NETHER = 1, END = 2, OTHER = 3, REMOTE_END = 4, COUNTS = 5;
    private static final ConcurrentHashMap<Integer, AtomicIntegerArray> GENERATION = new ConcurrentHashMap<>();

    static void register() {
        if (!ENABLED) return;
        ServerChunkEvents.CHUNK_GENERATE.register((world, chunk) -> {
            var dim = world.dimension();
            int index = dim == Level.OVERWORLD ? OVERWORLD : dim == Level.NETHER ? NETHER : dim == Level.END ? END : OTHER;
            var counts = GENERATION.computeIfAbsent(world.getServer().getTickCount(), tick -> new AtomicIntegerArray(COUNTS));
            counts.incrementAndGet(index);
            if (index == END && GtGates.prewarmChunk(chunk.getPos().toLong())) counts.incrementAndGet(REMOTE_END);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_standby_one_soldier_repro", structure = "fakesoldiers-gametest:arena",
            maxTicks = 650)
    public void standby_one_soldier_repro(GameTestHelper ctx) {
        if (!ENABLED) {
            ctx.succeed();
            return;
        }
        LeaderPanelGameTests.run(ctx, "gt_standby_repro", new Trial(ctx)::tick);
    }

    private static final class Trial {
        private final GameTestHelper ctx;
        private final long[] nanos = new long[SAMPLES];
        private StrikeJob gate;
        private int first = -1, generated = -1, ordered = -1, arrived = -1;
        private ServerPlayer soldier;

        private Trial(GameTestHelper ctx) {
            this.ctx = ctx;
        }

        boolean tick(ServerPlayer leader, int tick) {
            var server = leader.level().getServer();
            int now = server.getTickCount();
            var army = LeaderArmy.nul();
            var settings = NullStrike.settings(leader, army);
            if (gate == null) {
                if (tick < 3) return false;
                ctx.assertTrue(StagedBots.stagedCount(army) == 0, "fresh NULL roster");
                settings.clearGeneration();
                settings.setCount(TroopFixture.SOLDIER.bot, 1);
                settings.kind = TargetKind.SELF;
                settings.gates = settings.layers = 1;
                settings.placement = StrikeSettings.Placement.SURFACE;
                String result = NullStrike.start(leader, army);
                gate = NullStrike.jobOf(army);
                ctx.assertTrue(gate != null, "open a NULL Strike gate: " + result);
                return false;
            }
            if (first < 0) {
                ctx.assertTrue(!gate.finished && tick < 400, "deployment gate did not open");
                if (!gate.all) return false;
                ctx.assertTrue(gate.opened == 1, "exactly one deployment gate");
                first = now;
            }
            int sample = now - first;
            if (sample > 0) {
                long[] history = server.getTickTimesNanos();
                nanos[sample - 1] = history[(now - 1) % history.length];
            }
            if (sample == SAMPLES) {
                report();
                ctx.assertTrue(arrived >= 0 && gate.requested == 1 && gate.spawned == 1, "exactly one soldier must finish deployment during the sample");
                return true;
            }
            if (generated < 0 && Staging.platform(leader) == null) {
                var result = GenerationDraft.generate(leader, settings, army);
                ctx.assertTrue(result.generated() == 1, "generate exactly one soldier: " + result.text());
                generated = now;
            }
            if (generated >= 0 && ordered < 0) {
                var unit = NullArmy.units().values().stream().findFirst().orElse(null);
                soldier = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (soldier != null && soldier.isSpectator() && soldier.getTags().contains(StrikeJob.DEPLOY_TAG)) {
                    ctx.assertTrue(Staging.noChunkTickets(soldier) && soldier.isInvulnerable(), "standby protection and chunk tickets");
                    if (Staging.localSpectator()) {
                        ctx.assertTrue(soldier.level() == leader.level() && soldier.chunkPosition().equals(leader.chunkPosition())
                                && !GtGates.built(), "local spectator in the leader's chunk with no platform");
                    } else {
                        ctx.assertTrue(soldier.level().dimension() == Level.END && GtGates.built(), "legacy End platform");
                    }
                    String refusal = NullStrike.deploy(server, null, gate);
                    ctx.assertTrue(refusal == null, "start NULL Strike deployment: " + refusal);
                    ordered = now;
                }
            }
            if (ordered >= 0 && arrived < 0 && gate.spawned == 1) {
                ctx.assertTrue(soldier.level() == gate.world && !soldier.isSpectator() && !soldier.isInvulnerable()
                        && !soldier.getTags().contains(StrikeJob.DEPLOY_TAG), "deployed soldier arrived and left standby");
                arrived = now;
            }
            return false;
        }

        private void report() {
            String mode = Staging.localSpectator() ? "spectator" : "end2m";
            int[] before = new int[COUNTS], total = new int[COUNTS];
            GENERATION.forEach((tick, counts) -> {
                if (tick < first) for (int i = 0; i < COUNTS; i++) before[i] += counts.get(i);
            });
            SoldierGameTests.log("STANDBY-REPRO begin mode=%s c2me=%s first=%d pre_generated=%s", mode,
                    FabricLoader.getInstance().isModLoaded("c2me"), first, java.util.Arrays.toString(before));
            for (int i = 0; i < SAMPLES; i++) {
                int tick = first + i;
                var counts = GENERATION.get(tick);
                int[] row = new int[COUNTS];
                if (counts != null) for (int j = 0; j < COUNTS; j++) total[j] += row[j] = counts.get(j);
                SoldierGameTests.log("STANDBY-REPRO tick mode=%s sample=%d server_tick=%d ms=%.3f generated=%s",
                        mode, i, tick, nanos[i] / 1e6, java.util.Arrays.toString(row));
            }
            SoldierGameTests.log("STANDBY-REPRO summary mode=%s samples=%d generate_tick=%d deploy_tick=%d arrival_tick=%d generated=%s columns=overworld,nether,end,other,end_prewarm_subset",
                    mode, SAMPLES, generated, ordered, arrived, java.util.Arrays.toString(total));
        }
    }
}
