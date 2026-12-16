package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** 真实空闲输入的照报；十分之一验参数，短录像中的实际次数受串长、耦合、饥饿与安全门影响。 */
public class IdleFidgetGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_idle_fidgets_spoke", structure="fakesoldiers-gametest:arena_open", maxTicks=3000)
    public void spokeFidgets(GameTestHelper ctx) { measure(ctx, "spoke"); }

    @GameTest(environment="fakesoldiers-gametest:ac_idle_fidgets_jamato", structure="fakesoldiers-gametest:arena_open", maxTicks=3000)
    public void jamatoFidgets(GameTestHelper ctx) { measure(ctx, "jamato"); }

    private static void measure(GameTestHelper ctx, String era) {
        reset(ctx, 111410); arena(ctx, 4);
        var root = WorldState.root();
        var old = root.has(LeaderArmy.ERA_KEY) ? root.get(LeaderArmy.ERA_KEY).deepCopy() : null;
        root.addProperty(LeaderArmy.ERA_KEY, era);
        String owner = "gt_fidgets";
        CritFixGameTests.spawn(ctx, owner, new Vec3(40.5, 1, 40.5), 0);
        var server = ctx.getLevel().getServer();
        boolean[] spawned = {false}, done = {false}; long[] start = {-1}, idleTicks = {0};
        var baseline = new HashMap<UUID, int[]>();
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                var master = server.getPlayerList().getPlayerByName(owner);
                if (master == null) return;
                if (!spawned[0]) {
                    for (int i = 0; i < 12; i++) spawn(ctx, new Vec3(34.5 + i % 4 * 3, 1, 34.5 + i / 4 * 3), 0, NullArmy.Rank.SOLDIER, master.getUUID());
                    spawned[0] = true; return;
                }
                var us = units(ctx);
                if (start[0] < 0) {
                    if (us.size() < 12) return;
                    start[0] = ctx.getTick();
                    for (var actor : us) {
                        var h = habits(actor);
                        ctx.assertTrue(h.num("idle.fidgetScale", -1) == (era.equals("jamato") ? 0.1 : 1), "era prefs must reach the constructed soldier");
                        h.override("idle.engine", "compose");
                        h.override("idle.compose.engagement", "restless");
                    }
                    // 构造后恢复世界时期；观察期间的兵必须保留自己的档案。
                    if (old == null) root.remove(LeaderArmy.ERA_KEY); else root.add(LeaderArmy.ERA_KEY, old);
                }
                long t = ctx.getTick() - start[0];
                int[] totals = new int[6];
                for (var actor : us) {
                    var probe = BrainProbe.of(NullArmy.unitOf(actor));
                    int[] counts = probe.legacy("shadow.idle.counts()", int[].class);
                    if (t <= 100) baseline.put(actor.getUUID(), counts);
                    else {
                        var snap = probe.legacy("shadow.snap", Snapshot.class);
                        if (snap.idle.on && !snap.idle.lookOnly) idleTicks[0]++;
                        int[] before = baseline.getOrDefault(actor.getUUID(), new int[6]);
                        for (int i = 0; i < totals.length; i++) totals[i] += counts[i] - before[i];
                    }
                }
                if (t < 2500) return;
                double minutes = idleTicks[0] / 1200.0;
                log("ERA-FIDGETS era=%s actors=%d idleTicks=%d soldierMinutes=%.3f counts=%s perMin jump=%.3f sneak=%.3f hotbar=%.3f eat=%.3f swing=%.3f punch=%.3f",
                        era, us.size(), idleTicks[0], minutes, java.util.Arrays.toString(totals),
                        totals[0]/minutes, totals[1]/minutes, totals[2]/minutes, totals[3]/minutes, totals[4]/minutes, totals[5]/minutes);
                ctx.assertTrue(minutes > 10, "measurement needs at least ten soldier-minutes of real idle exposure");
                done[0] = true; CritFixGameTests.kill(ctx, owner); finish(ctx);
            } catch (RuntimeException ex) {
                if (old == null) root.remove(LeaderArmy.ERA_KEY); else root.add(LeaderArmy.ERA_KEY, old);
                done[0] = true; CritFixGameTests.kill(ctx, owner); throw ex;
            }
        });
    }
}
