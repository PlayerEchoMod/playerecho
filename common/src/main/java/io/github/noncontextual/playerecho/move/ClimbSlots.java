package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.route.ClimbSlotTable;

/**
 * N4 搭上去名额的入口；表本身归 M7 预约（route/Reservations.get().climb()，movement_fit_o11 §2.7）。原说明：唯一一份表（docs/design/nav_backoff.md §6）：NullArmy 级的共享状态，和 PillarClaims 一样由 NullArmy.clearNavTables() 清（停服与 GameTest reset），测试之间不残留。
 * 只在服务端主线程用
 */
public final class ClimbSlots {
    public static final ClimbSlotTable TABLE = io.github.noncontextual.playerecho.brain.control.route.Reservations.get().climb();
    /** 爬回去的柱子列认领与按首领共享的候选列（ColumnClimb，docs/design/climb_back.md）：同表一起清 */
    public static final io.github.noncontextual.playerecho.brain.control.nav.ClimbColumns COLUMNS = new io.github.noncontextual.playerecho.brain.control.nav.ClimbColumns();

    private ClimbSlots() {}

    public static void clear() {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("ClimbSlots.clear");
        TABLE.clear();
        COLUMNS.clear();
    }
}
