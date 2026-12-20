package io.github.noncontextual.playerecho.input;

import io.github.noncontextual.playerecho.brain.core.Dbg;
import io.github.noncontextual.playerecho.brain.core.DebugCat;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import java.util.function.Consumer;

public final class InputSession {
    private InputSession() {}

    /** 调试日志的开服默认：-Dplayerecho.debug=true 启动即开（批量定位用，build.gradle -PgtDebug） */
    public static final boolean DEBUG_DEFAULT = DebugCat.GENERAL;
    /**
     * 调试日志（AG1128 S-T7：只在本次开服有效，不进存档、不进共享配置）。唯一来源就是这个字段：命令 / 面板 / 测试直接改它，
     * 每 tick 开头 {@link #refreshDebugLogs} 跟上；每次开服回到 DEBUG_DEFAULT
     */
    public static boolean debug = DEBUG_DEFAULT;
    /** DebugStats 的 [dbg] 计数行，和 debug（物理审计）分开开关；同 debug 只在本次开服有效 */
    public static boolean stats;
    private static boolean debugWired;

    private static Consumer<Boolean> debugLogs;

    public static boolean debugEnabled() {
        return debug;
    }

    public static void installDebugLogs(Consumer<Boolean> callback) {
        debugLogs = callback;
        applyDebugLogs();
    }

    private static void applyDebugLogs() {
        debugWired = debug;
        debugLogs.accept(debug);
    }

    public static void refreshDebugLogs() {
        if (debug != debugWired) applyDebugLogs();
    }

    /** 开服：调试 / 计数 / LOD 回到启动参数给的默认（S-T7） */
    public static void resetSessionSwitches() {
        debug = DEBUG_DEFAULT;
        Dbg.diag = DebugCat.AUDIT.on;
        stats = false;
        io.github.noncontextual.playerecho.brain.BrainSystem.lod = io.github.noncontextual.playerecho.brain.BrainSystem.LOD_DEFAULT;
        applyDebugLogs();
        if (!DebugCat.unknown().isEmpty())
            ModLog.LOG.warn("[debug] -Dplayerecho.debug 里认不出的类别 {}（类别见 brain/core/DebugCat）", DebugCat.unknown());
    }

}
