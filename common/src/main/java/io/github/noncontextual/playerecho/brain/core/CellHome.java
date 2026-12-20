package io.github.noncontextual.playerecho.brain.core;



/** 站格回位：走没走到、卡住放弃 */
public final class CellHome {
    private final CommandLayer layer;

    CellHome(CommandLayer layer) {
        this.layer = layer;
    }

    /** 站格：要走过去（没到 / 被挤开了）；这一格与开始走它的 tick；离格心的最近距离与那一 tick；上一次判的 tick */
    boolean cellHome = true, cellStalled, cellNavArmed;
    Vec3 cellAt;
    double cellBest = Double.POSITIVE_INFINITY;
    long cellBestAt, cellSeen = Long.MIN_VALUE / 2;
    /** 走向站格 CELL_GIVE_UP tick 没再走近（排队等前车算进展）就报到不了；离格心 CELL_SPRINT 格内不疾跑；中间断了 CELL_GAP tick 以上（交战、归队、换锚点）重新起算。AI 助手代定 */
    static final int CELL_GIVE_UP = 200, CELL_GAP = 20;
    static final double CELL_SPRINT = 4, CELL_BUILD_NEAR = 4;
    /** 这一 tick 走向站格长时间没进展或寻路放弃（宿主据此对这名兵封掉这一格、分别的格） */
    public boolean cellStalled() {
        return cellStalled;
    }

    boolean cellGo(long tick, Vec3 self, Vec3 cell, CommandLayer.Params p) {
        if (cellAt == null || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(cellAt, cell) > 1e-6 || Math.abs(cellAt.y() - cell.y()) > 1e-6 || tick - cellSeen > CELL_GAP) {
            if (cellAt == null || io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(cellAt, cell) > 1e-6 || Math.abs(cellAt.y() - cell.y()) > 1e-6) cellHome = true;
            cellAt = cell;
            cellNavArmed = false;
            cellBest = Double.POSITIVE_INFINITY;
            cellBestAt = tick;
        }
        cellSeen = tick;
        double d = io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(self, cell), dy = Math.abs(self.y() - cell.y());
        if (cellHome) {
            if (layer.grounded && dy < CommandLayer.VERTICAL_CLIMB && d <= p.homeArrive()) cellHome = false;
        } else if (d > p.followRadius() || layer.grounded && dy > CommandLayer.EXACT_DY) {
            cellHome = true;
            cellBest = Double.POSITIVE_INFINITY;
            cellBestAt = tick;
        }
        if (!cellHome) return false;
        double prog = d + dy;
        if (prog < cellBest - 0.05 || layer.navQueued) {
            cellBest = Math.min(cellBest, prog);
            cellBestAt = tick;
        }
        // 寻路器的「走不通」只认这一格的：换格那一刻它还亮着，是上一格（上一个目的地）留下的——要先灭过一次再亮才算。
        // 否则一次放弃会接连封掉新给的几格（邻格离上一格不到 goalMoved，寻路器不重搜，旧证据一直在），3 次就整段不给格
        if (!layer.navUnreachable) cellNavArmed = true;
        cellStalled = cellNavArmed && layer.navUnreachable || tick - cellBestAt >= CELL_GIVE_UP;
        return true;
    }
}
