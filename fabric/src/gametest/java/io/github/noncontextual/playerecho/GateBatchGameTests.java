package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.StrikeJob;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.world.TargetKind;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import java.util.List;

/**
 * 地狱门分批（docs/design/restock_gates_auto_1115.md 二与「作者 11-15 的回答」2、3）：每人至多 9 批、各批互不影响；关掉一批时没出完的兵留在待命，
 * 同一批到别处重开接着出；关门按这一批的顺序 / 间隔一座座拆，拆的时候批次号已空出；自动批次玩家看不到、不占 9 批，绑的指令做不起来就自己关
 */
public class GateBatchGameTests {
    private static StrikeSettings small(StrikeSettings s) {
        s.kind = TargetKind.SELF;
        s.gates = 1;
        s.layers = 1;
        s.closeOrder = StrikeSettings.CloseOrder.ALL;
        return s;
    }

    /** 两批同时开、同一批号拒第二次、关掉没出完的那一批记下余下的、重开同一批接着出（作者「重新关门后换位开门投放」）；对照：出完的那一批关掉不记 */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_batches", structure = "fakesoldiers-gametest:arena", maxTicks = 300)
    public void batchesOpenSideBySideAndAClosedOneResumes(GameTestHelper ctx) {
        int[] phase = {0};
        LeaderPanelGameTests.run(ctx, "gt_batch_a", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            try {
                small(NullStrike.settings(leader, a));
                String m1 = NullStrike.start(leader, a, List.of(), 1), m2 = NullStrike.start(leader, a, List.of(), 2);
                GateBatches.Batch one = GateBatches.manual(leader.getUUID(), a, 1), two = GateBatches.manual(leader.getUUID(), a, 2);
                ctx.assertTrue(one != null && two != null && one.job != two.job && NullStrike.job == two.job, "two batches open side by side, the newer is current: " + m1 + " / " + m2);
                String again = NullStrike.start(leader, a, List.of(), 1);
                ctx.assertTrue(again.contains("第 1 批开着") && GateBatches.manual(leader.getUUID(), a, 1) == one, "the same batch number is refused while open: " + again);
                ctx.assertTrue(GateBatches.freeSlot(leader.getUUID(), a) == 3, "the first free batch number is 3");
                // 第 1 批出到一半被关：记下这一轮的范围
                one.job.battle = 3;
                one.job.requested = 5;
                one.job.spawned = 2;
                one.job.squads = java.util.Set.of(1);
                NullStrike.close(one.job);
                ctx.assertTrue(one.job.finished && GateBatches.manual(leader.getUUID(), a, 1) == null && GateBatches.resume(leader.getUUID(), LeaderArmy.nul(), 1) != null
                        && GateBatches.resume(leader.getUUID(), LeaderArmy.nul(), 1).squads().equals(java.util.Set.of(1)), "closing a batch mid-round keeps the rest for that batch number");
                // 对照：第 2 批没在出兵，关掉不记
                NullStrike.close(two.job);
                ctx.assertTrue(GateBatches.resume(leader.getUUID(), LeaderArmy.nul(), 2) == null, "control: a batch closed between rounds leaves nothing to resume");
                // 重开第 1 批：接着出（门开好后开始），记录用掉
                NullStrike.start(leader, a, List.of(), 1);
                GateBatches.Batch re = GateBatches.manual(leader.getUUID(), a, 1);
                ctx.assertTrue(re != null && GateBatches.resume(leader.getUUID(), LeaderArmy.nul(), 1) == null && (re.job.send || NullStrike.deploy(server, null, re.job) != null),
                        "re-opening the batch picks the rest up (or says why it cannot)");
                for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                return true;
            } catch (RuntimeException failed) {
                for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                throw failed;
            }
        });
    }

    /**
     * 关门顺序 / 间隔（作者 11-15「关门也可以选择顺序 / 间隔时间」「还有随机关」）：倒序、间隔 3 tick、三座门 → 关的这一刻批次号就空出、还在一座座拆，
     * 拆完 finished。对照：一齐关当场拆完
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_close_order", structure = "fakesoldiers-gametest:arena", maxTicks = 400)
    public void aBatchClosesGateByGateInItsOrder(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        GateBatches.Batch[] b = {null};
        LeaderPanelGameTests.run(ctx, "gt_batch_c", (leader, tick) -> {
            if (tick < 3) return false;
            LeaderArmy a = LeaderArmy.nul();
            try {
                if (phase[0] == 0) {
                    StrikeSettings s = small(NullStrike.settings(leader, a));
                    s.gates = 3;
                    s.closeOrder = StrikeSettings.CloseOrder.REVERSE;
                    s.closeInterval = 3;
                    NullStrike.start(leader, a, List.of(), 1);
                    b[0] = GateBatches.manual(leader.getUUID(), a, 1);
                    ctx.assertTrue(b[0] != null, "batch 1 opened");
                    phase[0] = 1;
                    return false;
                }
                if (phase[0] == 1) {
                    if (!b[0].job.all) return false;
                    ctx.assertTrue(b[0].job.gateCount() >= 2, "fixture: at least two gates opened, got " + b[0].job.gateCount());
                    NullStrike.close(b[0].job);
                    ctx.assertTrue(b[0].job.closingDown.closing && !b[0].job.finished && GateBatches.manual(leader.getUUID(), a, 1) == null && GateBatches.of(b[0].job) != null,
                            "closing in order: the batch number is free at once, the gates come down one by one");
                    at[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (!b[0].job.finished) {
                        ctx.assertTrue(tick - at[0] < 60, "the ordered close never finished");
                        return false;
                    }
                    ctx.assertTrue(tick - at[0] >= 3 && GateBatches.of(b[0].job) == null, "it took at least one interval and left the table: " + (tick - at[0]) + " ticks");
                    // 对照：一齐关
                    small(NullStrike.settings(leader, a));
                    NullStrike.start(leader, a, List.of(), 1);
                    StrikeJob j = GateBatches.manual(leader.getUUID(), a, 1).job;
                    NullStrike.close(j);
                    ctx.assertTrue(j.finished && !j.closingDown.closing, "control: all-at-once closes on the spot");
                    ctx.assertTrue(StrikeSettings.CloseOrder.valueOf("RANDOM").label.equals("随机"), "the random close order exists");
                    for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                    return true;
                }
                return false;
            } catch (RuntimeException failed) {
                for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                throw failed;
            }
        });
    }

    /**
     * 自动批次（boss / 自动化）：玩家看不到（不进他的 9 批、jobOf 不给他）、绑的出兵指令没有兵可出时门开好 AUTO_START_TIMEOUT tick 后自己关。
     * 对照：同一时刻他开的手动批次照常是他的
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_gate_auto", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void anAutoBatchIsInvisibleAndClosesItself(GameTestHelper ctx) {
        int[] phase = {0}, at = {0};
        GateBatches.Batch[] auto = {null};
        boolean[] staged = {false};
        LeaderPanelGameTests.run(ctx, "gt_batch_auto", (leader, tick) -> {
            if (tick < 3) return false;
            var server = ctx.getLevel().getServer();
            LeaderArmy a = LeaderArmy.nul();
            try {
                if (phase[0] == 0) {
                    StrikeSettings s = small(new StrikeSettings());
                    auto[0] = GateBatches.openAuto(server, leader, a, ctx.getLevel(), leader.blockPosition().offset(6, 0, 0), s,
                            GateBatches.AutoOrder.deploy(() -> staged[0] = true, null));
                    ctx.assertTrue(auto[0].auto() && GateBatches.manual(leader.getUUID()).isEmpty() && NullStrike.jobOf(a) == null && NullStrike.job == null,
                            "the auto batch is not one of his batches and player commands cannot reach it");
                    small(NullStrike.settings(leader, a));
                    NullStrike.start(leader, a, List.of(), 1);
                    ctx.assertTrue(GateBatches.manual(leader.getUUID(), a, 1) != null && NullStrike.jobOf(a) == GateBatches.manual(leader.getUUID(), a, 1).job,
                            "control: his manual batch is his");
                    NullStrike.close(NullStrike.jobOf(a));
                    at[0] = tick;
                    phase[0] = 1;
                    return false;
                }
                if (GateBatches.of(auto[0].job) != null) {
                    ctx.assertTrue(tick - at[0] < 600, "the auto batch with nothing to deploy never closed itself");
                    return false;
                }
                ctx.assertTrue(auto[0].job.finished && staged[0], "the bound order ran its stage step once the gates were open, then the batch closed itself");
                for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                return true;
            } catch (RuntimeException failed) {
                for (GateBatches.Batch x : GateBatches.all()) if (leader.getUUID().equals(x.owner)) x.job.abort();
                throw failed;
            }
        });
    }
}
