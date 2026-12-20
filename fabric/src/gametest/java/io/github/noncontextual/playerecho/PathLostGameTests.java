package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

public class PathLostGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_path_lost_names", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2500)
    public void blockedMembersReportIndividuallyAndSkipRemovedMember(GameTestHelper ctx) { lost(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:ac_path_lost_recover", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2500)
    public void recoveredMembersCancelQueuedReports(GameTestHelper ctx) { lost(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:ac_path_lost_solo", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2500)
    public void independentFighterUsesItsOwnLabel(GameTestHelper ctx) { lost(ctx, 2); }

    private static void lost(GameTestHelper ctx, int mode) {
        boolean recover = mode == 1;
        String leaderName = recover ? "gt_lost_recover" : mode == 2 ? "gt_lost_solo" : "gt_lost_names";
        int[] phase = {0}, first = {-1};
        Vec3[] anchor = {ctx.absoluteVec(new Vec3(2.5, 1, 2.5))};
        var units = new ArrayList<BotUnit>(); var cleared = new java.util.HashSet<java.util.UUID>();
        var expected = new LinkedHashMap<String, String>();
        var forced = new LinkedHashSet<ChunkPos>();
        var world = ctx.getLevel();
        boolean oldTerrain = LeaderArmy.nul().terrain;
        Runnable cleanup = () -> {
            var lead = world.getServer().getPlayerList().getPlayerByName(leaderName);
            if (lead != null) for (var unit : List.copyOf(NullArmy.units().values())) if (unit.standalone() && lead.getUUID().equals(unit.owner)) {
                var actor = world.getServer().getPlayerList().getPlayer(unit.id);
                if (actor != null) CritFixGameTests.kill(ctx, actor.getName().getString());
            }
            LeaderArmy.nul().terrain = oldTerrain; MessageLog.stop(); LeaderNotify.clear();
            for (var chunk : forced) world.setChunkForced(chunk.x, chunk.z, false);
        };
        LeaderPanelGameTests.run(ctx, leaderName, (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 2300, "real blocked followers did not produce the expected named reports: phase=" + phase[0] + " messages=" + MessageLog.MSGS);
                leader.snapTo(anchor[0]);
                if (phase[0] == 0) {
                    LeaderNotify.clear(); MessageLog.track(leaderName); LeaderArmy.nul().terrain = false;
                    for (int x = 0; x <= 96; x++) for (int z = 0; z <= 16; z++) {
                        BlockPos pos = ctx.absolutePos(new BlockPos(x, 0, z));
                        var chunk = new ChunkPos(pos);
                        if (forced.add(chunk)) world.setChunkForced(chunk.x, chunk.z, true);
                        world.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
                    }
                    int[] groups = {1, 2, Squad.POOL_SOLDIER, 4};
                    for (int i = 0; i < 4; i++) {
                        int cx = 60 + i * 6;
                        for (int x = cx - 1; x <= cx + 1; x++) for (int z = 7; z <= 9; z++) for (int y = 0; y <= 3; y++)
                            world.setBlock(ctx.absolutePos(new BlockPos(x, y, z)), x == cx && z == 8 && y > 0 && y < 3
                                    ? Blocks.AIR.defaultBlockState() : Blocks.BEDROCK.defaultBlockState(), 3);
                        var pos = ctx.absoluteVec(new Vec3(cx + .5, 1, 8.5));
                        boolean spawned = mode == 2 && i == 0
                                ? GtFixtures.fighter(world, pos, "gt_lost_mace", leader.getUUID(), false)
                                : GtFixtures.troop(world, pos, 0, TroopFixture.SOLDIER, leader.getUUID(), false, groups[i]);
                        ctx.assertTrue(spawned, "spawn a real caged follower");
                    }
                    phase[0] = 1;
                }
                if (phase[0] == 1) {
                    var ready = NullArmy.units().values().stream().filter(u -> leader.getUUID().equals(u.owner)).toList();
                    if (ready.size() == 4 && ready.stream().allMatch(u -> world.getServer().getPlayerList().getPlayer(u.id) != null)) {
                        units.addAll(ready.stream().sorted(java.util.Comparator.comparingDouble(u -> world.getServer().getPlayerList().getPlayer(u.id).getX())).toList());
                        String[] labels = {mode == 2 ? "独立" : "第1队", "第2队", "未编队·士兵", "第4队"};
                        for (int i = 0; i < units.size(); i++) {
                            var actor = world.getServer().getPlayerList().getPlayer(units.get(i).id);
                            String name = actor.getName().getString();
                            expected.put(name, labels[i] + "-" + name + " 路径丢失");
                        }
                        phase[0] = 2;
                    }
                }
                if (phase[0] <= 2) {
                    var reports = MessageLog.MSGS.stream().filter(m -> m.text().contains("路径丢失")).toList();
                    ctx.assertTrue(reports.isEmpty(), "command feedback must take priority over queued path reports");
                    LeaderNotify.actionBar(leader, "设置已更新");
                    if (phase[0] == 2 && units.stream().allMatch(u -> BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class))) {
                        phase[0] = 3;
                        ModLog.LOG.info("[path-lost] all four native followers reached FAR_GIVE_UP at tick={}", tick);
                    }
                    return false;
                }
                List<MessageLog.Msg> reports = MessageLog.MSGS.stream().filter(m -> m.text().contains("路径丢失")).toList();
                for (var report : reports) ctx.assertTrue(report.overlay() && expected.containsValue(report.text()), "report must identify the current squad/member in the action bar: " + report);
                if (first[0] < 0 && !reports.isEmpty()) {
                    first[0] = tick;
                    if (recover) anchor[0] = anchor[0].add(20, 0, 0);
                    else {
                        String victim = expected.keySet().stream().filter(n -> !expected.get(n).equals(reports.getFirst().text())
                                && !expected.get(n).startsWith("未编队") && !expected.get(n).startsWith("独立")).reduce((a, b) -> b).orElseThrow();
                        CritFixGameTests.kill(ctx, victim); expected.remove(victim);
                    }
                }
                // 首领挪动后每名兵的原丢失状态都要真的清掉过一次；仍关在笼里会被导航立刻重新判丢失，那是同一次持续丢失（不再提示），不算没清
                if (recover && first[0] >= 0) for (var u : units) if (!BrainProbe.of(u).legacy("command.returnTries.cantReturn()",Boolean.class)) cleared.add(u.id);
                int wanted = recover ? 1 : 3;
                ctx.assertTrue(reports.size() <= wanted, "recovered/removed members or unchanged losses must not produce extra reports: wanted=" + wanted + " reports=" + reports + " messages=" + MessageLog.MSGS);
                if (reports.size() != wanted || tick - first[0] < 180) return false;
                ctx.assertTrue(reports.stream().map(MessageLog.Msg::text).distinct().count() == wanted, "each lost member is reported once");
                for (int i = 1; i < reports.size(); i++) ctx.assertTrue(reports.get(i).tick() - reports.get(i - 1).tick() >= BotUnit.PATH_LOST_GAP, "reports must remain readable instead of overwriting one another");
                if (recover) ctx.assertTrue(units.stream().allMatch(u -> cleared.contains(u.id)), "moving the actual leader must clear the original lost state: cleared " + cleared.size() + "/" + units.size());
                ctx.assertTrue(MessageLog.MSGS.stream().noneMatch(m -> m.text().contains("名兵回不来")), "the anonymous total must be gone");
                ModLog.LOG.info("[path-lost] recover={} actual reports={}", recover, reports);
                cleanup.run(); return true;
            } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        });
    }
}
