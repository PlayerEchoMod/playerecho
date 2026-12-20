package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseLeg;
import io.github.noncontextual.playerecho.brain.control.route.coarse.CoarseRoute;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;

/** 远路的粗规划：估可不可达、接到主干上 */
public final class CoarseTrunk {
    private final Navigator nav;

    CoarseTrunk(Navigator nav) {
        this.nav = nav;
    }

    /** 回退链起了一次新搜索（plan.search）：剖析计数与逐兵追查 */
    /** O11 对照：提前规划下一段的搜索与它要接的那条路；接上的次数（测试读） */
    PathSearch aheadSearch;
    Path aheadOf;
    public int aheadSplices;
    static final int UNBOXED_AHEAD = 42;
    /** O11 M4 粗路线（每兵一份路标进度；路线本身按军共享在 CoarseRoute 里） */
    public final CoarseLeg coarse = new CoarseLeg();
    public void clearCoarse() {
        coarse.clear();
    }

    /** W5-7：在跑的细搜索是哪一个、第一次看到它的 tick 与身体位置（起点过期判定） */
    PathSearch searchBorn;
    int searchBornAt;
    double searchBornX, searchBornZ;
    /** W5-0b：挖直线估价找工具用时时，从兵脚下沿直线最多看几步找第一块要挖的格 */
    static final int VERDICT_PROBE = 64;
    /**
     * W5-0b 比价（宿主调 M3，粗层不引 M3）：粗路线剩余步行 tick 对挖直线估计 tick（盒摘要：直线步行 + 估计格数 ×（工具 tick + breakPenalty × style.dig），
     * 直线经过挖不动的格 / 这名兵不许挖 = +∞）。选挖 = 不跟粗路线（返回 null，细搜索去原终点、可改地形），否则照 steer 给的路标。
     * 工具 tick 取直线上第一块要挖的格的 breakTicks（事件：每条路线到手一次，≤ 2 × VERDICT_PROBE 次读格）
     */
    int[] coarseVerdict(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, boolean mayDig, int[] at, int now) {
        int gx = coarse.goalX(), gy = coarse.goalY(), gz = coarse.goalZ();
        double digCost = Double.POSITIVE_INFINITY;
        if (mayDig && nav.host.digAllowed(p) && nav.host.terrainAllowed(p)) {
            CoarseRoute.DigLine d = CoarseRoute.of(p.level()).digLine(g, sx, sy, sz, gx, gy, gz);
            int tool = d.hard() ? io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK : firstDigTicks(g, sx, sy, sz, gx, gy, gz);
            if (tool != io.github.noncontextual.playerecho.brain.control.nav.BlockGrid.NO_BREAK) digCost = d.length() * Moves.SPRINT + d.solid() * (tool + Navigator.P().breakPenalty() * nav.style.dig());
        }
        CoarseCall c = coarseCall(coarse, digCost, now);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} coarse verdict {} walk={} dig={}", p.getName().getString(), c.dig() ? "dig" : "detour",
                String.format(java.util.Locale.ROOT, "%.0f", c.walk()), String.format(java.util.Locale.ROOT, "%.0f", digCost));
        return c.dig() ? null : at;
    }

    public record CoarseCall(boolean dig, double walk) {}

    /** 比价并交给 CoarseLeg；walk 在 verdict 之前读（选挖时 verdict 清掉路标，之后再读恒为 +∞） */
    public static CoarseCall coarseCall(CoarseLeg coarse, double digCost, int now) {
        double walk = coarse.walkCost();
        boolean dig = io.github.noncontextual.playerecho.brain.control.route.RouteScorer.detourOrDig(walk, digCost);
        coarse.verdict(dig, now);
        return new CoarseCall(dig, walk);
    }

    /** 从脚下沿直线（脚、头两格）第一块挡身体的格的挖掘 tick；VERDICT_PROBE 步内没有 = 0（近处不用挖）；挖不动 = NO_BREAK */
    static int firstDigTicks(McBlockGrid g, int sx, int sy, int sz, int gx, int gy, int gz) {
        int n = Math.max(Math.abs(gx - sx), Math.abs(gz - sz));
        for (int i = 1; i <= Math.min(n, VERDICT_PROBE); i++) {
            int x = sx + Math.round((float) (gx - sx) * i / n), z = sz + Math.round((float) (gz - sz) * i / n), y = sy + Math.round((float) (gy - sy) * i / n);
            for (int yy = y; yy <= y + 1; yy++)
                if (!Cell.head(g.cell(x, yy, z)) && !Cell.feet(g.cell(x, yy, z))) return g.breakTicks(x, yy, z);
        }
        return 0;
    }

    /** 接上主干路的次数（测试读） */
    public int trunkJoins;
    /**
     * O11 M4 主干路（§2.4，-Dplayerecho.coarseRoute）：手上有粗路线、要起新搜索时先接按军共享的细主干路（CoarseLeg.trunk）；
     * true = 采用了（或主干路 / 接驳在算，这一 tick 不起自己的搜索）
     */
    boolean coarseTrunk(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, PathSearch.Goal asked, int now) {
        CoarseLeg.Join j = coarse.trunk(CoarseRoute.of(p.level()), nav.host.coarseGroup(p), g, Navigator.P(), p.getUUID(), nav.style, sx, sy, sz, p.getX(), p.getZ(), now);
        if (j == null) return false;
        if (j.path() == null) return true;
        nav.plan.adoptFresh(j.path(), PlanState.Source.RESOLVE, want, want, now);
        trunkJoins++;
        if (!Navigator.hasEdits(j.path())) nav.rejoin.keepWalk(j.path(), want, asked, now);
        if (Navigator.MI_ON) ShadowHost.initiated(p, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Initiator.COARSE_LEG, io.github.noncontextual.playerecho.brain.control.route.MoveIntent.Act.SWITCH, "trunk");
        if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "T trunk " + j.path().size());
        return true;
    }
}
