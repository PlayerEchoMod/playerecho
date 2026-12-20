package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.PerfNoTrack;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.dev.PerfTicks;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** Opt-in load fixture: armies and soldiers use the ordinary spawn, orders and tick paths. */
public class ScalePerfGameTests {
    private static final int WARM = 200, MEASURE = 480, JOIN_BATCH = 40, FRONT = 25, FIRST_SQUAD = 4;
    private static final String[] LEADERS = {"GtScaleA", "GtScaleB"};
    private static final java.lang.management.ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static Run measuring;

    static {
        TickClock.start(server -> {
            if (measuring != null && measuring.server == server) measuring.start();
        });
        TickClock.end(server -> {
            if (measuring != null && measuring.server == server) measuring.end();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_scale_perf", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2200)
    public void scalePerf(GameTestHelper ctx) {
        Integer requested = Integer.getInteger("playerecho.scaleN");
        if (requested == null) {
            ctx.succeed();
            return;
        }
        String mode = System.getProperty("playerecho.scaleMode", "melee");
        ctx.assertTrue((mode.equals("melee") || mode.equals("march")) && requested >= 0 && requested % 2 == 0,
                "expected scaleMode=melee|march and an even scaleN >= 0");
        new Run(ctx, requested, mode).setup();
    }

    private static final class Run {
        final GameTestHelper ctx;
        final MinecraftServer server;
        final int requested;
        final String mode;
        final String switches;
        final boolean march;
        final LeaderArmy[] armies;
        final ServerPlayer[] leaders = new ServerPlayer[2];
        final List<String> names = new ArrayList<>();
        final List<ServerPlayer> soldiers = new ArrayList<>();
        final List<String> checks = new ArrayList<>();
        final long[] wall = new long[MEASURE], cpu = new long[MEASURE], brain = new long[MEASURE];
        Vec3[] lastPositions;
        int next, samples, firstTick, blockedAt;
        long began = -1, startNs, startCpu, startBrain;
        Instant windowStart, windowEnd;
        UnitTracker tracker;

        Run(GameTestHelper ctx, int requested, String mode) {
            this.ctx = ctx;
            this.server = ctx.getLevel().getServer();
            this.requested = requested;
            this.mode = mode;
            march = mode.equals("march");
            SoldierGameTests.reset(ctx, 1129029);
            // The shared test reset deliberately disables LOD and enables diagnostic stats.
            BrainSystem.lod = BrainSystem.LOD_DEFAULT;
            InputSession.stats = false;
            switches = String.format(Locale.ROOT,
                    "lod=%b lodFar=%b engageTiers=%b perfNoTrack=%b perfNoWaypointRx=%b perfNoWaypointTx=%b"
                            + " perfSearchCap=%b navCap=%b perfNoWaypointRxFakes=%s stats=%b",
                    BrainSystem.lod, BrainSystem.lodFar, BrainSystem.engageTiers, PerfNoTrack.on,
                    PerfNoTrack.noWaypointRx, PerfNoTrack.noWaypointTx, NullTuning.SEARCH_CAP, NavBudget.capOn,
                    System.getProperty("playerecho.perfNoWaypointRxFakes"), InputSession.stats);
            SoldierGameTests.log("SCALE switches %s", switches);
            // GameTestServer starts at zero, unlike the default dedicated-server simulation distance.
            server.getPlayerList().setSimulationDistance(10);
            // An unconfigured test army inherits the NULL soldier roster, so both sides use the same rank.
            armies = new LeaderArmy[]{LeaderArmy.nul(), LeaderArmy.of("gt_scale")};
        }

        void setup() {
            // Same prepared terrain at every N. The route has block steps and raised strips with gaps.
            for (int z = 4; z <= (march ? 238 : 93); z++) {
                int y = floor(z);
                for (int x = 4; x <= 107; x++) {
                    int top = y + (march && z > 48 && z % 29 < 3 && x % 11 < 7 ? 1 : 0);
                    for (int h = 0; h <= top; h++) ctx.setBlock(new BlockPos(x, h, z), Blocks.STONE);
                    for (int h = top + 1; h <= 6; h++) ctx.setBlock(new BlockPos(x, h, z), Blocks.AIR);
                }
            }
            if (march) for (int side = 0; side < 2; side++) CritFixGameTests.spawn(ctx, LEADERS[side], leaderPosition(side, 0), 0);
            ctx.failIfEver(this::step);
        }

        private static int ground(int z) {
            int step = Math.floorMod(z, 56) / 8;
            return Math.max(0, 3 - Math.abs(3 - step));
        }

        private int floor(int z) { return march ? ground(z) : 0; }

        private Vec3 leaderPosition(int side, long age) {
            double z = 45.5 + age * 0.25;
            return new Vec3(30.5 + side * 53 + Math.sin(age / 45.0) * 4, ground((int) z) + 1, z);
        }

        void step() {
            long now = ctx.getTick();
            if (began < 0) {
                join(now);
                return;
            }
            long age = now - began;
            if (samples == MEASURE) {
                finish();
                return;
            }
            if (march) for (int side = 0; side < 2; side++) leaders[side].snapTo(ctx.absoluteVec(leaderPosition(side, age)));
            if (age == WARM - 1) {
                observe(0);
                measuring = this;
            } else if (samples > 0 && samples % 60 == 0) {
                observe(samples);
            }
        }

        void join(long now) {
            ctx.assertTrue(now < 1100, "joined " + soldiers.size() + " of " + names.size() + " registered soldiers");
            if (march) for (int side = 0; side < 2; side++) {
                leaders[side] = server.getPlayerList().getPlayerByName(LEADERS[side]);
                if (leaders[side] == null || leaders[side].tickCount < 3) return;
            }
            while (soldiers.size() < names.size()) {
                var p = server.getPlayerList().getPlayerByName(names.get(soldiers.size()));
                if (p == null || NullArmy.unitOf(p) == null) return;
                soldiers.add(p);
            }
            if (next < requested && blockedAt == 0) {
                int end = Math.min(requested, next + JOIN_BATCH);
                while (next < end && register()) next++;
                return;
            }
            for (var p : soldiers) {
                p.getInventory().clearContent();
                p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
                p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                p.setHealth(1024);
                Staging.clearProtection(p);
                NullArmy.unitOf(p).command.hold(false);
            }
            for (int side = 0; side < 2; side++) {
                var army = armies[side];
                if (march && !soldiers.isEmpty()) {
                    var p = leaders[side];
                    var order = new UnitOrders.Order(LeaderArmy.followOrder(), null, null, 0, 0, p.getUUID(), LEADERS[side]);
                    army.order(server, Arrays.asList(army.squads).subList(FIRST_SQUAD, FIRST_SQUAD + 5), order, server.getTickCount());
                } else if (!march) {
                    army.order(server, Arrays.asList(army.squads).subList(FIRST_SQUAD, FIRST_SQUAD + 5),
                            new UnitOrders.Order("free", null, null, 0), server.getTickCount());
                    Hostility.set(army, Hostility.Kind.ARMY, armies[1 - side].faction, Hostility.Level.ENEMY, null);
                }
            }
            lastPositions = new Vec3[soldiers.size()];
            if (UnitTracker.wanted() && !march) tracker = UnitTracker.start(ctx, null, 20, Set.of());
            began = now;
            SoldierGameTests.log("SCALE %s requested=%d joined=%d rejected_at=%d cap=%d view=%d sim=%d",
                    mode, requested, soldiers.size(), blockedAt, UnitCap.get(), server.getPlayerList().getViewDistance(),
                    server.getPlayerList().getSimulationDistance());
        }

        boolean register() {
            int side = next % 2, i = next / 2;
            double x = march ? 14.5 + side * 53 + i % FRONT * 1.35 : 56.5 + (i % FRONT - 12) * 1.35;
            double z = march ? 38.5 - i / FRONT * 1.35 : 55.5 + (side == 0 ? -1 : 1) * (2.25 + i / FRONT * 1.35);
            var pos = ctx.absoluteVec(new Vec3(x, floor((int) z) + 1, z));
            var leader = leaders[side];
            boolean ok = GtFixtures.troop(ctx.getLevel(), pos,
                    march || side == 0 ? 0 : 180, TroopFixture.SOLDIER, leader == null ? null : leader.getUUID(),
                    true, FIRST_SQUAD + i % 5, armies[side]);
            if (ok) names.add(BotSpawning.lastSpawned);
            else {
                ctx.assertTrue(NullArmy.count() >= UnitCap.get(), "spawn failed before UnitCap at " + (next + 1));
                blockedAt = next + 1;
            }
            return ok;
        }

        void observe(int ticks) {
            int alive = 0, targets = 0, moved = 0, hurt = 0;
            double zProgress = 0;
            for (int i = 0; i < soldiers.size(); i++) {
                var p = soldiers.get(i);
                var u = NullArmy.unitOf(p);
                if (p.isAlive() && u != null && p.level() == ctx.getLevel()) {
                    alive++;
                    if (BrainProbe.of(u).targetView() != null) targets++;
                    if (p.getHealth() < 1024) hurt++;
                    var pos = ctx.relativeVec(p.position());
                    if (lastPositions[i] != null) {
                        if (pos.distanceToSqr(lastPositions[i]) > 4) moved++;
                        zProgress += pos.z - lastPositions[i].z;
                    }
                    lastPositions[i] = pos;
                }
            }
            checks.add(String.format(Locale.ROOT, "%d,%d,%d,%d,%d,%.3f", ticks, alive, targets, moved, hurt, zProgress / Math.max(1, alive)));
        }

        void start() {
            if (samples == 0) {
                Prof.PROF.clear();
                Prof.COUNTS.clear();
                Prof.profile = true;
                windowStart = Instant.now();
                firstTick = server.getTickCount();
            }
            startBrain = PerfTicks.brainNanos;
            startCpu = CPU.isCurrentThreadCpuTimeSupported() ? CPU.getCurrentThreadCpuTime() : -1;
            startNs = System.nanoTime();
        }

        void end() {
            // The GameTest callback arms the recorder midway through the previous tick.
            if (startNs == 0 || samples == MEASURE) return;
            wall[samples] = System.nanoTime() - startNs;
            cpu[samples] = startCpu < 0 ? -1 : CPU.getCurrentThreadCpuTime() - startCpu;
            brain[samples] = PerfTicks.brainNanos - startBrain;
            samples++;
            startNs = 0;
            if (samples == MEASURE) {
                windowEnd = Instant.now();
                Prof.profile = false;
            }
        }

        void finish() {
            Prof.profile = false;
            measuring = null;
            observe(samples);
            Path dir = Path.of(System.getProperty("playerecho.scaleOut", "build/perf/scale"));
            String label = System.getProperty("playerecho.scaleLabel", mode + "-" + requested);
            List<String> ticks = new ArrayList<>(), sections = new ArrayList<>();
            ticks.add("server_tick,wall_ns,cpu_ns,brain_ns");
            for (int i = 0; i < samples; i++) ticks.add((firstTick + i) + "," + wall[i] + "," + cpu[i] + "," + brain[i]);
            sections.add("section,total_ns,calls");
            new TreeMap<>(Prof.PROF).forEach((name, v) -> sections.add(name + "," + v[0] + "," + v[1]));
            new TreeMap<>(Prof.COUNTS).forEach((name, v) -> sections.add("count:" + name + "," + v[0] + "," + v[1]));
            checks.add(0, "elapsed_ticks,alive,targets,moved_gt_2m,hurt,mean_forward_blocks");
            try {
                Files.createDirectories(dir);
                Files.write(dir.resolve(label + "-ticks.csv"), ticks);
                Files.write(dir.resolve(label + "-sections.csv"), sections);
                Files.write(dir.resolve(label + "-checks.csv"), checks);
                Files.write(dir.resolve(label + "-window.txt"), List.of("mode=" + mode, "requested=" + requested,
                        "joined=" + soldiers.size(), "rejected_at=" + blockedAt, "cap=" + UnitCap.get(), "warm_ticks=" + WARM,
                        "view=" + server.getPlayerList().getViewDistance(), "sim=" + server.getPlayerList().getSimulationDistance(),
                        "switches=" + switches,
                        "start=" + windowStart, "end=" + windowEnd));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            SoldierGameTests.log("SCALE %s n=%d samples=%d mean=%.3f ms brain=%.3f ms", mode, soldiers.size(), samples,
                    Arrays.stream(wall).average().orElseThrow() / 1e6, Arrays.stream(brain).average().orElseThrow() / 1e6);
            if (tracker != null) tracker.stop("ac_scale_perf");
            for (String name : LEADERS) if (march) CritFixGameTests.kill(ctx, name);
            SoldierGameTests.finish(ctx);
        }
    }
}
