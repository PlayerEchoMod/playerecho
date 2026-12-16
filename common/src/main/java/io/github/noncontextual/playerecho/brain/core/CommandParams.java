package io.github.noncontextual.playerecho.brain.core;

/** 指令参数（v3_contracts §1.3）：anchor = 锚点（跟随 = 首领脚下、驻扎 = 驻扎点），radius = 站位半径（离阵位多远才走回去；交战范围 / 驻扎牵引不在这里，读 OrderView.leash），formation = 阵型名；starting / paused = 起步、听令停顿 */
public record CommandParams(CommandMode mode, Vec3 anchor, double radius, String formation, boolean starting, boolean paused) {
    public static final CommandParams NONE = new CommandParams(CommandMode.NONE, null, 0, "free", false, false);

    /**
     * 需要层说归队（v3_contracts §7，Brain 换到执行命令那一 tick）：同一锚点、站位半径、阵型改成归队，pause = 归队前的停顿里（听令停顿照留）；
     * 没有锚点照旧（命令层下一 tick 也会结束这一段）
     */
    public CommandParams regroup(boolean pause) {
        return regroup(pause, null);
    }

    /** 同上；at = 这一段回的地方（牵引区出界回区心，§7 缺口：换需要那一 tick 就用区心，不等命令层下一 tick），null = 原锚点 */
    public CommandParams regroup(boolean pause, Vec3 at) {
        Vec3 to = at != null ? at : anchor;
        return to == null ? this : new CommandParams(CommandMode.REGROUP, to, radius, formation, false, paused || pause);
    }
}
