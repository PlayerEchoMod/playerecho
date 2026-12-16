package io.github.noncontextual.playerecho.brain.core;

/**
 * 跟随起飞请求的前提（SoldierHost.liftView 的 requested）。飞不飞、用哪种做法已由选路 M0（TravelIntent）在同一个效用里定（o11_decision_registry #35-#39：
 * 搭路改飞 overBridge、抽签、过水先飞、40 格必飞、回退飞删于 11-21，作者 11-20 movement_fit_o11 §9-4 / §9-5）；这里只剩执行前提：重试门开、跟随中、
 * 有做法（equipped 或 M0 选中的做法自带，如纯滑翔）、号角召来或没在交战；M0 选中的飞不被桥头排队、往上垫的路挡住。纯 Java
 */
public final class BridgeFlight {
    private BridgeFlight() {}

    /**
     * chosen = M0 选中了鞘翅族；hardPath = 不经 M0 的兵（号角之外、不在跟随活首领）命令层够不着高处 / 走不回来 / 地面路用尽；preferred = 号角召来或 chosen
     */
    public static boolean requested(boolean retryAllowed, boolean following, boolean equipped, boolean calling, boolean engaged,
            boolean queued, boolean climbing, boolean flyNow, boolean hardPath, boolean preferred, boolean chosen) {
        return retryAllowed && following && (equipped || chosen) && (calling || !engaged)
                && (!queued || chosen) && (!climbing || flyNow || chosen)
                && (hardPath || preferred || chosen);
    }
}
