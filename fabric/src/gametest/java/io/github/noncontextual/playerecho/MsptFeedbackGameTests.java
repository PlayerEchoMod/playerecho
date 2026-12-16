package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.MsptGuard;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

public class MsptFeedbackGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_mspt_feedback", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void performanceProtectionNotifiesPauseAndRecoveryOnlyOnActionBar(GameTestHelper ctx) {
        boolean enabled = MsptGuard.STATE.enabled;
        double high = MsptGuard.STATE.high, low = MsptGuard.STATE.low, last = MsptGuard.last;
        int seconds = MsptGuard.STATE.seconds;
        var previousProbe = MsptGuard.probe;
        int[] stage = {0}, paused = {-1}, resumed = {-1};
        double[] reading = {60};
        LeaderPanelGameTests.run(ctx, "gt_mspt_feedback", (player, tick) -> {
            Runnable cleanup = () -> {
                MessageLog.stop(); LeaderNotify.clear(); MsptGuard.STATE.reset();
                MsptGuard.STATE.enabled = enabled; MsptGuard.STATE.high = high; MsptGuard.STATE.low = low;
                MsptGuard.STATE.seconds = seconds; MsptGuard.last = last; MsptGuard.probe = previousProbe;
            };
            try {
                if (tick < 3) return false;
                if (stage[0] == 0) {
                    MessageLog.track(player.getName().getString());
                    MsptGuard.STATE.reset(); MsptGuard.STATE.enabled = true;
                    MsptGuard.STATE.high = 45; MsptGuard.STATE.low = 35; MsptGuard.STATE.seconds = 5;
                    MsptGuard.probe = () -> reading[0]; stage[0] = 1;
                }
                if (stage[0] == 1 && MsptGuard.throttled()) {
                    paused[0] = tick;
                    ctx.assertTrue(tick >= 83, "pause must still require the original five samples");
                    reading[0] = 30; stage[0] = 2;
                }
                if (stage[0] == 2 && !MsptGuard.throttled()) {
                    resumed[0] = tick;
                    ctx.assertTrue(resumed[0] - paused[0] >= 100, "recovery must still require five low samples");
                    stage[0] = 3;
                }
                if (stage[0] < 3 || tick < resumed[0] + 4) return false;
                ctx.assertTrue(MessageLog.MSGS.stream().allMatch(MessageLog.Msg::overlay), "performance notices must not be duplicated in chat: " + MessageLog.MSGS);
                ctx.assertTrue(MessageLog.MSGS.stream().filter(m -> m.text().contains("生成：已暂停") && m.text().contains("已待命与在场 Bot 照常")).count() == 1,  // 作者 11-17「小写 bot 统一成 Bot」
                        "one actual pause notice must say only generation stops and staged / present bots continue (AC-SCALE-MSPT-1): " + MessageLog.MSGS);
                ctx.assertTrue(MessageLog.MSGS.stream().filter(m -> m.text().contains("生成：已恢复")).count() == 1, "one actual recovery notice: " + MessageLog.MSGS);
                ModLog.LOG.info("[mspt-feedback] paused={} resumed={} messages={}", paused[0], resumed[0], MessageLog.MSGS);
                cleanup.run(); return true;
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }
}
