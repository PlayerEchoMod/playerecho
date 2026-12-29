package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.deploy.GateBatches;
import io.github.noncontextual.playerecho.deploy.GateSkills;
import io.github.noncontextual.playerecho.deploy.GateWave;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.platform.CommandBuilders;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.WorldState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Set;

/** 按编队自动补兵（AUTOFILL1226，docs/design/ontology.md §9.4）：开着的模板队每隔 REFILL_INTERVAL 按缺额补一次，新兵直接进这一队、从地狱门出来 */
public final class SquadRefill {
    private SquadRefill() {}

    /** 兵上线后站稳多久才出门；一直没上齐最多等多久 */
    private static final int SETTLE = 20, PATIENCE = 1000;

    static boolean gated(LeaderArmy army) {
        return Abilities.offered(army.faction(), StrikeSettings.transportAbility(StrikeSettings.Transport.GATE));
    }

    /** leader autofill <on|off|toggle> @n[,m…] */
    static CommandResult command(LeaderDispatcher.Action a, List<String> armies) {
        if (a.args().size() != 1 || a.selector() == null) return CommandResult.no(LeaderCommands.use("army", "autofill"));
        String f = TemplateCommands.oneArmy(armies);
        if (f == null) return CommandResult.no("名下有几支军队，要写阵营");
        LeaderArmy army = LeaderArmy.of(f);
        Set<Integer> only = a.selector().equals("all") ? null : TemplateCommands.templateSquads(a.selector()).orElse(Set.of());
        List<Squad> squads = java.util.stream.IntStream.rangeClosed(1, Squad.NUMBERED).filter(n -> only == null || only.contains(n))
                .mapToObj(n -> army.squads[n]).filter(SquadOps::custom).toList();
        if (squads.isEmpty()) return CommandResult.no("所选编队没有模板队");
        Boolean on = CommandBuilders.bool(a.args().getFirst(), squads.getFirst().autofill);
        if (on == null) return CommandResult.no(LeaderCommands.use("army", "autofill"));
        if (on && !gated(army)) return CommandResult.no(army.label() + " 没有地狱门出兵");
        for (Squad sq : squads) {
            sq.autofill = on;
            sq.refillAt = 0;
        }
        WorldState.markDirty();
        return CommandResult.ok("自动补兵 = " + (on ? "开" : "关") + "：" + String.join("、", squads.stream().map(Squad::label).toList()));
    }

    /** AutoSkills.tick 每 tick：首领在线且活着 */
    public static void tick(MinecraftServer server, LeaderArmy army, ServerPlayer leader) {
        int now = server.getTickCount();
        for (int n = 1; n <= Squad.NUMBERED; n++) {
            Squad sq = army.squads[n];
            if (!sq.autofill || !SquadOps.custom(sq) || now < sq.refillAt) continue;
            sq.refillAt = now + GateSkills.REFILL_INTERVAL;
            if (gated(army)) refill(server, army, leader, n);
        }
    }

    private static void refill(MinecraftServer server, LeaderArmy army, ServerPlayer leader, int n) {
        Squad sq = army.squads[n];
        var fill = SquadOps.fillSquad(leader, army, n, SquadOps.roster(army), new boolean[1], true);
        sq.refillOwed |= fill.spawned > 0 || fill.pulled > 0 || !fill.assigned.isEmpty();
        int came = army.stillHeld(n) + army.stagedPending(Set.of(n));
        if (came == 0) sq.refillOwed = false;
        if (!sq.refillOwed) return;
        StrikeSettings s = GateWave.batchSettings(StrikeSettings.Placement.SURFACE, GateSkills.waveGates(GateSkills.RAID_MAX_GATES, came));
        s.deploy = StrikeSettings.Deploy.SURGE;
        s.closeOrder = StrikeSettings.CloseOrder.RANDOM;
        int[] ready = {-1};
        try {
            var batch = GateBatches.openAuto(server, leader, army, leader.level(), leader.blockPosition(), s,
                    GateBatches.AutoOrder.deploy(null, Set.of(n)).gated(() -> {
                        int now = server.getTickCount();
                        if (ready[0] < 0 && army.stagedPending(Set.of(n)) == 0) ready[0] = now + SETTLE;
                        return ready[0] >= 0 && now >= ready[0];
                    }).waiting(PATIENCE), null, 2);
            GateWave.window(batch.job, leader.getBlockY(), s);
            ModLog.LOG.info("[gate] {} 第 {} 队自动补兵：{} 名", army.faction, n, came);
        } catch (IllegalArgumentException no) {
            ModLog.LOG.info("[gate] {} 第 {} 队自动补兵开不了门，兵留在待命区，下次再开：{}", army.faction, n, no.getMessage());
        }
    }
}
