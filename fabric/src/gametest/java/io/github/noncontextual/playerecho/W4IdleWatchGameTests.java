package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.IdleWatch;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.InputSession;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** W4 idle watch（docs/coding_loop.md「W4 idle watch 落地」） */
public class W4IdleWatchGameTests {
    static final int SPAWN_AT = 3, IDLE_WINDOW = IdleWatch.IDLE + 3 * IdleWatch.EVERY + 100, END_WINDOW = 400;
    static final String[] FIELDS = {" need=", " primary=", " claims=", " order=", " goal=", " m0=", " nav=", " target=", " lift=", " supply=", " invis=", " lod=", " leader="};

    /** 关在基岩笼里（首领 30 格外）的兵在 30 s 后打 [idle]，放出来后打 [idle-end]；站在首领身边站位上的兵至多一行，带 why=station */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idlewatch", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1700)
    public void aCagedSoldierLogsIdleAndAStationedOneDoesNot(GameTestHelper ctx) {
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        var oldTap = GtInput.tap;
        boolean oldTerrain = LeaderArmy.nul().terrain, oldDebug = InputSession.debug;
        Runnable restore = () -> { GtInput.tap = oldTap; LeaderArmy.nul().terrain = oldTerrain; InputSession.debug = oldDebug; };
        String[] caged = {null}, stationed = {null};
        int[] start = {-1}, idleAt = {-1};
        boolean[] sawStation = {false};
        Vec3[] stationFrom = {null};
        double[] stationDrift = {0};
        LeaderPanelGameTests.run(ctx, "gt_w4_idlew", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                if (tick == 0) {
                    SoldierGameTests.arena(ctx, 8);
                    for (int x = 39; x <= 41; x++) for (int y = 0; y <= 3; y++) for (int z = 9; z <= 11; z++)
                        ctx.setBlock(new BlockPos(x, y, z), x == 40 && z == 10 && (y == 1 || y == 2) ? Blocks.AIR : Blocks.BEDROCK);
                    LeaderArmy.nul().terrain = false;
                    InputSession.debug = true;
                    GtInput.tap = lines::add;
                    return false;
                }
                if (tick == SPAWN_AT || tick == SPAWN_AT + 1) {
                    Vec3 at = ctx.absoluteVec(tick == SPAWN_AT ? new Vec3(40.5, 1, 10.5) : new Vec3(12.5, 1, 10.5));
                    ctx.assertTrue(GtFixtures.troop(world, at, 90, TroopFixture.SOLDIER, leader.getUUID(), false), "spawn");
                    return false;
                }
                if (caged[0] == null || stationed[0] == null) {
                    for (var e : NullArmy.units().entrySet()) {
                        ServerPlayer q = server.getPlayerList().getPlayer(e.getValue().id);
                        if (q == null || q.distanceToSqr(leader) > 40 * 40) continue;
                        if (q.distanceToSqr(leader) > 20 * 20) caged[0] = e.getKey();
                        else stationed[0] = e.getKey();
                    }
                    ctx.assertTrue(tick < 200, "both soldiers present: caged=" + caged[0] + " stationed=" + stationed[0] + " units=" + NullArmy.units().keySet());
                    if (caged[0] != null && stationed[0] != null) SoldierGameTests.log("W4-IDLEWATCH caged=%s stationed=%s", caged[0], stationed[0]);
                    return false;
                }
                ServerPlayer a = server.getPlayerList().getPlayerByName(caged[0]), b = server.getPlayerList().getPlayerByName(stationed[0]);
                BotUnit ua = NullArmy.units().get(caged[0]), ub = NullArmy.units().get(stationed[0]);
                if (a == null || b == null || ua == null || ub == null || a.tickCount < 3 || b.tickCount < 3) return false;
                if (start[0] < 0) {
                    a.getInventory().clearContent();
                    b.getInventory().clearContent();
                    ub.habits.profile().override("idle.style", "stand");
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(r.ok(), "follow order: " + r.text());
                    start[0] = tick;
                    return false;
                }
                int t = tick - start[0];
                if ("station".equals(GtInput.idleReason.get(ub.idleWatch))) {
                    sawStation[0] = true;
                    if (stationFrom[0] == null) stationFrom[0] = b.position();
                }
                if (stationFrom[0] != null) stationDrift[0] = Math.max(stationDrift[0], Math.hypot(b.getX() - stationFrom[0].x, b.getZ() - stationFrom[0].z));
                String idle = find(lines, "[idle] " + caged[0] + " ");
                if (idleAt[0] < 0) {
                    if (idle == null) {
                        ctx.assertTrue(t < IDLE_WINDOW, "[idle] for the caged soldier within " + IDLE_WINDOW + " ticks; lines=" + lines);
                        return false;
                    }
                    idleAt[0] = t;
                    SoldierGameTests.log("W4-IDLEWATCH t%d %s", t, idle);
                    for (String f : FIELDS) ctx.assertTrue(idle.contains(f), "field" + f + " in " + idle);
                    ctx.assertTrue(t >= IdleWatch.IDLE, "not before 30 s: t" + t);
                    double leaderDist = Double.parseDouble(idle.substring(idle.indexOf(" leader=") + 8).split(" ")[0]);
                    ctx.assertTrue(leaderDist > 25 && leaderDist < 35, "leader distance ~30: " + leaderDist);
                    ctx.assertTrue(!idle.contains(" goal=-"), "the caged soldier has a goal: " + idle);
                    ctx.assertTrue(!idle.contains(" why="), "the caged soldier is not tagged: " + idle);
                    stationOk(ctx, lines, stationed[0]);
                    ctx.assertTrue(sawStation[0], "the stationed soldier was seen as deliberate (station); last=" + GtInput.idleReason.get(ub.idleWatch) + " order=" + ub.order());
                    SoldierGameTests.log("W4-IDLEWATCH stationed %s drift=%.2f since station", stationed[0], stationDrift[0]);
                    for (int y = 1; y <= 2; y++) ctx.setBlock(new BlockPos(39, y, 10), Blocks.AIR);
                    return false;
                }
                String end = find(lines, "[idle-end] " + caged[0] + " ");
                if (end == null) {
                    ctx.assertTrue(t - idleAt[0] < END_WINDOW, "[idle-end] within " + END_WINDOW + " ticks of opening the cage; at " + ctx.relativeVec(a.position()));
                    return false;
                }
                SoldierGameTests.log("W4-IDLEWATCH t%d %s", t, end);
                stationOk(ctx, lines, stationed[0]);
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    /** 站位上的兵：至多一行，带 why=station */
    private static void stationOk(GameTestHelper ctx, List<String> lines, String name) {
        String prefix = "[idle] " + name + " ";
        int n = 0;
        synchronized (lines) {
            for (String l : lines)
                if (l.regionMatches(true, 0, prefix, 0, prefix.length())) {
                    n++;
                    ctx.assertTrue(l.endsWith(" why=station"), "the stationed soldier's line is tagged: " + l);
                }
        }
        ctx.assertTrue(n <= 1, "the stationed soldier logs at most once: " + n);
    }

    private static String find(List<String> lines, String prefix) {
        synchronized (lines) {
            for (String l : lines) if (l.regionMatches(true, 0, prefix, 0, prefix.length())) return l;
        }
        return null;
    }

    // ---------------- 开销 ----------------

    static final int COST_SETTLE = 200, COST_PHASE = 400;
    private static volatile Cost COST;

    static {
        TickClock.start(s -> { var c = COST; if (c != null) c.t0 = System.nanoTime(); });
        TickClock.end(s -> { var c = COST; if (c != null && c.t0 != 0 && c.phase >= 0) { c.ms[c.phase] += (System.nanoTime() - c.t0) / 1e6; c.n[c.phase]++; } });
    }

    private static final class Cost {
        volatile long t0;
        volatile int phase = -1;
        final double[] ms = new double[3];
        final int[] n = new int[3];
        final long[] nanos = new long[3], calls = new long[3];
    }

    /** 只量不判：N 名（-Dplayerecho.gtIdleN，默认 300）跟着站定的首领；InputSession.debug 开，三段各 COST_PHASE tick：TickClock ms/tick（含其余调试日志）与看门狗自身 ns */
    @GameTest(environment = "fakesoldiers-gametest:ac_w4_idlewatch_cost", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000, required = false)
    public void idleWatchCost(GameTestHelper ctx) {
        final int n = Integer.getInteger("playerecho.gtIdleN", 300);
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        var oldTap = GtInput.tap;
        boolean oldDebug = InputSession.debug;
        Cost c = new Cost();
        Runnable restore = () -> { COST = null; GtInput.tap = oldTap; InputSession.debug = oldDebug; GtInput.measure = false; };
        int[] spawned = {0}, cell = {0}, ready = {-1};
        LeaderPanelGameTests.run(ctx, "gt_w4_idlec", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                Vec3 centre = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
                if (tick == 0) {
                    SoldierGameTests.arena(ctx, 8);
                    GtInput.tap = lines::add;
                    return false;
                }
                if (leader.position().distanceToSqr(centre) > 1e-4) leader.teleportTo(world, centre.x, centre.y, centre.z, Set.of(), 0, 0, false);
                if (spawned[0] < n) {
                    for (int k = 0; k < 20 && spawned[0] < n; k++) {
                        int i = cell[0]++, gx = i % 19, gz = i / 19;
                        if (gx == 9 && gz == 9) continue;
                        Vec3 at = ctx.absoluteVec(new Vec3(13.5 + gx * 3, 1, 13.5 + gz * 3));
                        GtFixtures.troop(world, at, 0, TroopFixture.SOLDIER, leader.getUUID(), false);
                        spawned[0]++;
                    }
                    return false;
                }
                if (ready[0] < 0) {
                    ready[0] = tick;
                    var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "order", "follow").at("all"));
                    ctx.assertTrue(r.ok(), "follow order: " + r.text());
                    SoldierGameTests.log("W4-IDLEWATCH-COST n=%d units=%d", n, NullArmy.units().size());
                    COST = c;
                    return false;
                }
                int t = tick - ready[0] - COST_SETTLE;
                if (t < 0) return false;
                int ph = t / COST_PHASE;
                if (t % COST_PHASE == 0 && ph > 0 && ph <= 3) { c.nanos[ph - 1] = GtInput.nanos; c.calls[ph - 1] = GtInput.calls; }
                if (ph >= 3) {
                    restore.run();
                    StringBuilder b = new StringBuilder();
                    for (int k = 0; k < 3; k++)
                        b.append(String.format(java.util.Locale.ROOT, " %s=%.2fms/tick(n=%d) watch=%.0fns/call %.2fus/tick", "p" + (k + 1), c.ms[k] / Math.max(1, c.n[k]), c.n[k],
                                c.calls[k] == 0 ? 0 : (double) c.nanos[k] / c.calls[k], c.nanos[k] / 1e3 / Math.max(1, c.n[k])));
                    SoldierGameTests.log("W4-IDLEWATCH-COST n=%d units=%d%s idleLines=%d", n, NullArmy.units().size(), b, lines.size());
                    return true;
                }
                if (t % COST_PHASE == 0) {
                    InputSession.debug = true;
                    GtInput.measure = true;
                    GtInput.nanos = GtInput.calls = 0;
                    c.phase = ph;
                }
                return false;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }
}
