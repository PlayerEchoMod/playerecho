package io.github.noncontextual.playerecho.world;

import io.github.noncontextual.playerecho.brain.core.ModLog;
import java.util.function.BiConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * MSPT 保护（design/ux_package_design.md §3，0.8.0 part 9，AC-UX-3.*）：服务端平均每 tick 用时超过 high 持续 seconds 秒就暂停新生成
 * （NullStrike.stage、快速演示拒绝），降到 low 以下持续 seconds 秒恢复。11-07 作者裁决（§3.4）：只停新生成——开门、地狱门 / 珍珠 / 隐身出兵、召来照常，
 * 已在场的兵不清、AI 照常。
 * 与手动暂停（HOLD，StrikeJob 自己的状态）互不覆盖：这里只给出 throttled()，不写 job。
 * 测量：MinecraftServer.getAverageNanosPerTick()（1.21.11 Yarn，javap 核对：recentTickTimesNanos / min(100, ticks)，即最近 100 tick 的平均纳秒）。
 * 每 20 tick 采一次。设置在 playerecho.json 的 ux.mspt（UxSettings）；没存过 enabled 的存档默认关（作者 11-18「MSPT 保护默认关」）。
 */
public final class MsptGuard {
    /** 读数（毫秒）；测试换成可控值。null = 读服务端 */
    public static DoubleSupplier probe;
    public static final int SAMPLE_EVERY = 20;

    /** 纯状态机（单元测试用）：每次 sample 传一个读数，按"连续 seconds 秒"判切换 */
    public static final class Machine {
        public boolean enabled = false;
        public double high = 45, low = 35;
        public int seconds = 5;
        private boolean throttled;
        private int above, below;

        /** 一秒一次的读数；返回这次是否切换了状态 */
        public boolean sample(double ms) {
            if (!enabled) {
                boolean was = throttled;
                throttled = false;
                above = below = 0;
                return was;
            }
            if (!throttled) {
                above = ms >= high ? above + 1 : 0;
                if (above >= seconds) {
                    throttled = true;
                    above = below = 0;
                    return true;
                }
            } else {
                below = ms <= low ? below + 1 : 0;
                if (below >= seconds) {
                    throttled = false;
                    above = below = 0;
                    return true;
                }
            }
            return false;
        }

        public boolean throttled() {
            return throttled;
        }

        public void reset() {
            throttled = false;
            above = below = 0;
        }
    }

    public static final Machine STATE = new Machine();
    public static double last;
    public static volatile int lagMs;

    public static void clearRuntime() {
        probe = null;
        last = 0;
        lagMs = 0;
        STATE.reset();
    }

    private MsptGuard() {}

    public static boolean throttled() {
        return STATE.throttled();
    }

    /** NullStrike.tick 调；每 SAMPLE_EVERY tick 读一次 */
    public static void tick(MinecraftServer server, IntSupplier botCount, BiConsumer<ServerPlayer, String> notifyPlayer) {
        int lag = lagMs;
        if (lag > 0) {
            try {
                Thread.sleep(lag);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (server.getTickCount() % SAMPLE_EVERY != 0) return;
        last = probe != null ? probe.getAsDouble() : server.getAverageTickTimeNanos() / 1e6;
        if (!STATE.sample(last)) return;
        String msg = STATE.throttled()
                ? String.format(java.util.Locale.ROOT, "[PlayerEcho] 服务器 %.1f ms/tick 超过 %.0f，已暂停生成（待命与在场 %d 名照常）", last, STATE.high, botCount.getAsInt())
                : String.format(java.util.Locale.ROOT, "[PlayerEcho] 服务器 %.1f ms/tick，低于 %.0f，恢复生成", last, STATE.low);
        String notice = STATE.throttled() ? "生成：已暂停（性能保护，已待命与在场 Bot 照常）" : "生成：已恢复";
        for (var p : server.getPlayerList().getPlayers()) notifyPlayer.accept(p, notice);
        ModLog.LOG.info(msg);
    }

    public static String describe() {
        return STATE.enabled
                ? String.format(java.util.Locale.ROOT, "开（超过 %.0f ms 持续 %d 秒暂停生成，低于 %.0f ms 持续 %d 秒恢复；现在 %s，最近 %.1f ms）",
                STATE.high, STATE.seconds, STATE.low, STATE.seconds, STATE.throttled() ? "已暂停" : "正常", last)
                : "关";
    }
}
