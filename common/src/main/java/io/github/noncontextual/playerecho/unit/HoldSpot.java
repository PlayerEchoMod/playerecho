package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.LeaderStands;
import io.github.noncontextual.playerecho.move.RoadWork;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import net.minecraft.server.level.ServerPlayer;

/** 空闲站位：站哪一格、离多远算离开 */
public final class HoldSpot {
    private final BotUnit unit;

    io.github.noncontextual.playerecho.brain.core.Vec3 station(io.github.noncontextual.playerecho.brain.core.CommandLayer.Leader leader) {
        if (leader == null || unit.anchor != null || unit.huntTrail.huntUnknown != null || unit.ceremonySlot < 0) return null;
        var layout = unit.summonMarch == null ? unit.posture() : unit.summonMarch.layout();
        return io.github.noncontextual.playerecho.brain.core.CeremonyFormation.offset(layout.formation(), unit.ceremonySlot,
                unit.ceremonyCount, layout.spacing(), leader.yaw(), layout.columns());
    }

    HoldSpot(BotUnit unit) {
        this.unit = unit;
    }

    /**
     * 驻扎到了自己的站格（leader_commands §4.12，作者 10-31「多人队伍驻扎的话会拥挤」）：闲逛只在站格 HOLD_IDLE_RADIUS 内（落点 0.5–0.8 格），
     * 离站格超过 HOLD_FOLLOW_RADIUS 就走回去；跟随我时照旧按习惯的 regroup.followRadius（默认 2.5）。两个值 AI 助手代定；
     * HOLD_FOLLOW_RADIUS 1.2 → 1.0（fix-designs R3-13，AI 助手代定（11-05 夜，作者授权）：与验收线「站格 1 格内」一致，闲逛落点 ≤ 0.8 不受影响）
     */
    public static final double HOLD_IDLE_RADIUS = 1.5, HOLD_FOLLOW_RADIUS = 1.0;
    /**
     * 跟随站格（StandCells）上闲逛与被挤开（作者 11-14「闲置别挤」）：两名邻兵各朝对方逛 w，最近还隔「格距 − 2w」，要 ≥ STAND_CLEAR（0.8，挤的口径），
     * 所以闲逛最远 w = (格距 − STAND_CLEAR) / 2：隔 2.0 逛 0.6、斜邻 1.41 逛 0.3、相邻 1.0 只剩 Idle 的最小落点 STAND_WANDER_MIN（只站着看、跳、蹲）；
     * 隔得远的照跟随半径习惯（扣掉 Idle 落点余量 IDLE_WALK_MARGIN）逛，空闲的跑跳、来回跑照旧（AC-IDLE-19）。离格心超过 w + STAND_SLACK 才走回去
     *（不低于 STAND_LEAVE_MIN：11-14 实测 0.55 时密台面上一人走回去顶开邻格、一圈圈传开）。AI 助手代定
     */
    static final double STAND_CLEAR = 0.8, STAND_WANDER_MIN = 0.2, IDLE_WALK_MARGIN = 0.7, STAND_SLACK = 0.25, STAND_LEAVE_MIN = 0.6;
    /** 搭出去站（StandCells BUILD）是可搭可不搭的活：方块多于这么多才算会搭，留给真要搭的路（同可选路活 RoadWork 的留底 8 块，AC-ROAD reserve） */
    static final int STAND_BUILD_RESERVE = 8;
    /** 这名兵的站格离最近的别人的格多远（LeaderStands.gap） */
    double standGap = Double.NaN;
    /**
     * 离格心多远才走回去：闲逛最远处再加 Idle 自己留的落点余量（IDLE_WALK_MARGIN，闲逛的跑跳会冲过落点；同不分格时的跟随半径 2.5 = 落点 1.8 + 0.7），
     * 但两名邻兵都偏到这么远时还要隔 ≥ STAND_CLEAR − 2 × STAND_SLACK：邻格近时只加 STAND_SLACK。11-15 只加 0.25 时空闲走中起跳 0 次（AC-IDLE-13：跑跳冲出 2.05 就被叫回去）
     */
    double standLeave() {
        double g = Double.isNaN(standGap) ? io.github.noncontextual.playerecho.brain.control.nav.StandCells.GAP_MAX : standGap;
        return Math.min(standWander() + IDLE_WALK_MARGIN, Math.max(standWander(), (g - STAND_CLEAR) / 2) + STAND_SLACK);
    }

    /** 跟随站格上闲逛最远离格心多远（见 STAND_CLEAR） */
    double standWander() {
        double g = Double.isNaN(standGap) ? io.github.noncontextual.playerecho.brain.control.nav.StandCells.GAP_MAX : standGap;
        return Math.max(STAND_WANDER_MIN, Math.min(unit.habits.profile().required("regroup.followRadius") - IDLE_WALK_MARGIN, (g - STAND_CLEAR) / 2));
    }

    /** 本 tick 分到的跟随站格（LeaderStands）；没有为 null */
    public io.github.noncontextual.playerecho.brain.control.nav.StandCells.Slot standCell;
    /** 本 tick 的锚点是驻扎的每兵站格（LeaderArmy.view 每 tick 写）；holdingCell = 已经到了、受拴绳 */
    public boolean holdCell;
    public boolean holdingCell() {
        return holdCell && unit.view.leashAt() != null && unit.anchor != null;
    }

    /** 编队交战姿态是停火（stance_v3 §2）：只打首要目标、不躲不撤、不应呼救 */
    public boolean ceasefire() {
        return unit.view != null && unit.view.gate() == io.github.noncontextual.playerecho.brain.core.OrderView.Gate.CEASEFIRE;
    }

    /** 编队移动命令是坚守原地（stance_v3 §3） */
    public boolean standing() {
        return unit.view != null && unit.view.station() == io.github.noncontextual.playerecho.brain.core.OrderView.Station.STAND;
    }

    /** 坚守原地且被推离了自己的站点（水平 > HOLD_FOLLOW_RADIUS，同站格的「要走回去」）：只有这时脚可以动，命令层走回去 */
    public boolean standAway(ServerPlayer p) {
        if (!standing() || unit.anchor == null) return false;
        double dx = p.getX() - unit.anchor.pos().x(), dz = p.getZ() - unit.anchor.pos().z();
        return dx * dx + dz * dz > HOLD_FOLLOW_RADIUS * HOLD_FOLLOW_RADIUS;
    }

    /** 本兵站格离最近队友站格的水平距离（分格时算，LeaderArmy.view 每 tick 写）；NaN = 不是分到的站格 */
    public double holdGap = Double.NaN;
    /**
     * 站格挤时缩小闲逛半径（11-01，AC-HOLD-SPREAD-1 台面 8 人）：格距 ≥ HoldCells.SPACING 照旧 HOLD_IDLE_RADIUS（落点 0.5–0.8 格）；
     * 格距每少 0.1 半径少 0.3，到 2.0 时落点 ≤ 0.2 格，下限 0.9（落点 ≤ 0.2 格）。系数 AI 助手代定
     */
    double idleRadius() {
        // 跟随站格：落点最远 standWander（Idle 的半径要加回它扣的落点余量）
        if (standCell != null) return standWander() + IDLE_WALK_MARGIN;
        if (!holdingCell()) return Double.NaN;
        if (Double.isNaN(holdGap) || holdGap >= io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING) return HOLD_IDLE_RADIUS;
        return Math.max(0.9, HOLD_IDLE_RADIUS - 3.0 * (io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING - holdGap));
    }

    /** 离站格多远走回去：同 idleRadius 按格距缩（格距 2.2 起 1.0，约 2.07 及以下到下限 0.6；站格挤时被推开、闲逛转身留下的偏移不攒到 1.0 才回） */
    double holdFollowRadius() {
        if (Double.isNaN(holdGap) || holdGap >= io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING) return HOLD_FOLLOW_RADIUS;
        return Math.max(0.6, HOLD_FOLLOW_RADIUS - 3.0 * (io.github.noncontextual.playerecho.brain.control.nav.HoldCells.SPACING - holdGap));
    }

}
