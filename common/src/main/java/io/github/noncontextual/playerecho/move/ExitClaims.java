package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.route.ExitClaimTable;

/**
 * 出水出口认领的入口；表本身归 M7 预约（route/Reservations.get().exits()，movement_fit_o11 §2.7；兵离场时随 Reservations.release 放掉）。
 * 原说明：唯一一份表（docs/design/water_exit.md §1）：NullArmy 级的共享状态，和 ClimbSlots / PillarClaims 一样由 NullArmy.clearNavTables() 清（停服与 GameTest reset）。
 * 只在服务端主线程用
 */
public final class ExitClaims {
    static final ExitClaimTable TABLE = io.github.noncontextual.playerecho.brain.control.route.Reservations.get().exits();

    private ExitClaims() {}

    public static void clear() {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("ExitClaims.clear");
        TABLE.clear();
    }
}
