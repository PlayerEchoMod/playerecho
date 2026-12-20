package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.weapons.TntBombard;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.platform.CommandResult;
import net.minecraft.server.level.ServerPlayer;

public final class TntDeployment {
    private TntDeployment() {}

    /** army = 面板或命令对着的那支军队：矿车只从它自己开的门里喷，时期和参数也按它的 */
    public static String blockedReason(ServerPlayer leader, GateArmy army) {
        String eraNo = army.tntRefusal();
        if (eraNo != null) return eraNo;
        TntPlan.Settings settings = NullStrike.settings(leader, army).tnt;
        StrikeJob own = selectedJob(leader, army, settings);
        if (own == null && settings.batch != TntPlan.BATCH_AUTO) return TntBombard.missingBatch(settings);
        return blockedReason(leader, own, settings);
    }

    /** 手动入口和预览共用；自动化显式传 job 的入口不读这个偏好。 */
    public static StrikeJob selectedJob(ServerPlayer leader, GateArmy army, TntPlan.Settings settings) {
        if (settings.batch == TntPlan.BATCH_AUTO) return NullStrike.jobOf(army);
        GateBatches.Batch selected = GateBatches.manual(leader.getUUID(), army, settings.batch);
        return selected == null || selected.job.finished || selected.job.closingDown.closing ? null : selected.job;
    }

    public static String blockedReason(ServerPlayer leader, StrikeJob job, TntPlan.Settings settings) {
        return TntBombard.blockedReason(leader, job, settings, eraRefusal(job));
    }

    public static CommandResult fire(ServerPlayer leader, GateArmy army) {
        TntPlan.Settings settings = NullStrike.settings(leader, army).tnt;
        StrikeJob own = selectedJob(leader, army, settings);
        if (own == null && settings.batch != TntPlan.BATCH_AUTO) return CommandResult.no(TntBombard.missingBatch(settings));
        return fire(leader, own, GlobalRng.INSTANCE.nextLong());
    }

    public static CommandResult fire(ServerPlayer leader, StrikeJob job, long seed) {
        return TntBombard.fire(leader, job, () -> NullStrike.settings(leader, job == null ? NullStrike.gateRoster.root() : job.army).tnt, () -> eraRefusal(job), seed);
    }

    private static String eraRefusal(StrikeJob job) {
        return job == null ? NullStrike.gateRoster.root().tntRefusal() : job.eraRefusal();
    }
}
