package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** 走不通时挖开、往上挖、比一比挖和绕哪个快 */
public final class StuckDig {
    private final Navigator nav;

    StuckDig(Navigator nav) {
        this.nav = nav;
    }

    /**
     * 卡住兜底（D，作者 11-08，NAVIGATION §6）：在往目的地走（追打目标或按命令赶路）却找不到路 / 没有进展满每兵的延迟（habits build.stuckDigTicks，
     * 3–5 秒）就朝目的地挖开一步（Unstick.digToward）。锤兵交战中也做（第二阶段不改地形的那条规矩只管规划），「地形破坏」关着不做
     */
    final io.github.noncontextual.playerecho.brain.control.nav.StuckWatch stuckWatch = new io.github.noncontextual.playerecho.brain.control.nav.StuckWatch(80);
    public void stuckDig(boolean ok) {
        nav.stuckDigOk = ok;
    }

    /** 卡住兜底（D）：返回 true = 这一 tick 在朝目的地挖 / 走进挖开的格（不再寻路、走路） */
    boolean stuckDig(McBlockGrid g, ServerPlayer p, Vec3 dest, boolean going, int now) {
        boolean ok = nav.stuckDigOk && going && nav.host.digAllowed(p);
        nav.stuckDigOk = false;
        if (nav.clutter.unsticker.forcedActive()) {
            // 兜底起的这一步还在做：命令技能 / 打法这一 tick 没先调 unstick 时由这里接着做
            if (!ok) return false;
            return nav.clutter.unsticker.ranThisTick(now) || nav.clutter.unsticker.unstick(p, Navigator.stuckAim(dest, nav.airAsked));
        }
        Vec3 aim = Navigator.stuckAim(dest, nav.airAsked);
        double dx = aim.x - p.getX(), dy = aim.y - p.getY(), dz = aim.z - p.getZ(), dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (nav.clutter.unsticker.takeForcedEnd()) nav.stuckEdit = Navigator.stepOpened(nav.m0, stuckWatch, p.getX(), p.getZ(), dist, now, nav.editTick);
        // 在往还没到的目的地走：着地、离目的地 3 格以外（近战触及），不在改地形（兜底自己这一步不算）/ 倒退搭路 / 排队 / 爬梯
        boolean active = ok && p.onGround() && !p.isPassenger() && dist > 3 && !Navigator.editingElse(now, nav.editTick, nav.stuckEdit) && !nav.bridging(now) && !nav.queued(now) && !nav.climbing(now);
        if (!stuckWatch.tick(p.getX(), p.getZ(), dist, active, now)) return false;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} stuck {} ticks (dist {}), dig toward {}", p.getName().getString(), stuckWatch.delay(),
                String.format(java.util.Locale.ROOT, "%.1f", dist), aim);
        boolean dug = nav.clutter.unsticker.digToward(p, g, aim, now);
        // 挖不开（四面都是硬名单 / 没有要挖的）：从现在重新计时，不每 tick 再找
        stuckWatch.anchor(p.getX(), p.getZ(), dist, now);
        if (dug) nav.plan.invalidate(PlanState.Reason.UNSTICK);
        return dug;
    }

    /**
     * 挖 / 绕比价的复查（A，11-08 GameTest：出兵当 tick 第一次规划时镐还没到手，挖直线估价是 +∞，走路的路采用后追敌的"旧路走完一半再换"一直不重找，
     * 兵照着绕 20 格的路走向缺口）：跟着一条只走路的完整路时每 CMP_RECHECK tick（按兵错峰）算一次从脚下起的挖直线估价，
     * 比剩下这段路的走路耗时（Navigator.remainingWalk，只计疾跑 / 斜走 / 跳上，偏低）还便宜就要求重找，重找的走路结果照常进比价。
     * 同一目标（2 格内）比输过（M0 失败记忆）不复查
     */
    boolean digRecheck(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, int now) {
        Path fp = nav.follow.path();
        if (fp == null || !fp.complete() || Navigator.hasEdits(fp) || nav.plan.search != null || nav.plan.replan || !nav.editOk || !nav.host.terrainAllowed(p)) return false;
        if ((now + nav.phase) % Navigator.CMP_RECHECK != 0) return false;
        if (nav.m0.digQuiet(want, Navigator.P().goalMoved(), now)) return false;
        double rest = Navigator.remainingWalk(fp, nav.follow.index());
        double est = g.readOnly(() -> PathSearch.digLine(g, Navigator.P(), nav.style, sx, sy, sz, want));
        if (!nav.m0.digWorth(want, rest, est, now)) return false;
        if (InputSession.debug) ModLog.LOG.info("[nav] {} dig recheck: rest of walk {} > dig line {}, replan", p.getName().getString(),
                String.format(java.util.Locale.ROOT, "%.1f", rest), String.format(java.util.Locale.ROOT, "%.1f", est));
        return true;
    }

    /** 走路的完整路比挖直线的估价贵：存起来、起比价的第二阶段搜索（返回 true，这次 resolve 结束）。改地形不允许、在跳下搜索里、刚比输过同一处时不比 */
    boolean digCompare(McBlockGrid g, ServerPlayer p, PathSearch s, Path result, int sx, int sy, int sz, int now) {
        if (s.edits() || !result.complete() || nav.plan.searchFall > 0 || !nav.editOk || !nav.host.terrainAllowed(p)) return false;
        if (nav.m0.digQuiet(s.goal(), Navigator.P().goalMoved(), now)) return false;
        PathSearch.Goal goal = s.goal();
        double est = g.readOnly(() -> PathSearch.digLine(g, Navigator.P(), nav.style, sx, sy, sz, goal));
        if (!nav.m0.digWorth(goal, s.cost(), est, now)) return false;
        cmpWalk = s;
        cmpWalkPath = result;
        cmpSearch = nav.plan.search = new PathSearch(g, Navigator.P(), sx, sy, sz, goal, true, nav.style);
        nav.plan.searchFall = 0;
        nav.started(p, "fallback:digCompare", sx, sy, sz, now);
        if (InputSession.debug) ModLog.LOG.info("[nav] {} dig compare start: walk {} steps cost={} > dig line {}", p.getName().getString(), result.size(),
                String.format(java.util.Locale.ROOT, "%.1f", s.cost()), String.format(java.util.Locale.ROOT, "%.1f", est));
        return true;
    }

    /**
     * F1（docs/research/replay_city_hill_1120.md §4.1，作者 11-20「阶梯式挖穿山……不合理」）：目标高出 maxFall、第一条就是改地形搜索（editFirst）
     * 且拿到了带挖 / 放的完整路时，存起来、再起一条只走路的搜索（同一份节点额度），跑完按同一 s.cost() 取便宜的。
     * 改地形搜索的启发 × 13.5 近似贪心，找到的路可以比走路贵几倍（city 录像：挖台阶 1693 对走坡 492），原来只有「先有走路」时才比
     */
    boolean upCompare(McBlockGrid g, ServerPlayer p, PathSearch s, Path result, int sx, int sy, int sz, int now) {
        // 精确目标（搭上首领旁边那格，exactNow 用 maxFall 1）不比：只走路的那条按 maxFall 3 会往别人柱顶上跳（AC-EDGE-1）
        if (!s.edits() || s.goal().strict() || !result.complete() || !Navigator.hasEdits(result) || s.goal().y() - sy <= Navigator.P().maxFall()) return false;
        if (nav.m0.upQuiet(s.goal(), now)) return false;
        upEdit = s;
        upEditPath = result;
        upWalk = nav.plan.search = new PathSearch(g, Navigator.P(), sx, sy, sz, s.goal(), false, nav.style);
        nav.plan.searchFall = 0;
        nav.started(p, "fallback:upCompare", sx, sy, sz, now);
        return true;
    }

    /**
     * 挖 / 绕比价（A，作者 11-08「绕路远时便宜的挖路要能赢」，NAVIGATION §3.2）：走路搜索找到完整的路、但它比挖直线的估价（PathSearch.digLine）贵时，
     * 先不采用，起一次第二阶段搜索；跑完时它完整且代价更低就用挖的路，否则用存着的走路的路
     */
    PathSearch cmpSearch, cmpWalk;
    Path cmpWalkPath;
    /** F1 反向比价（upCompare）：在跑的只走路搜索、存着的改地形搜索与路；上次比的目的地、到期 tick、走路赢没赢（赢了期内往那里去不先跑改地形） */
    PathSearch upWalk, upEdit;
    Path upEditPath;
    /**
     * 往高处去时连第二阶段都找不到路（自己那一列头顶被别人搭的块盖住、旁边的列都被认领）：下一次搜索 NO_PATH_IGNORE tick 内不避开别人认领的列；
     * 同一格连续 PILLAR_GIVE_UP 次找不到路就按"到不了"交给命令层（AC-BRIDGE-14 G1：兵在 y 14 的柱顶上每 40 tick 找一次都没路，站到超时）
     */
    void noPathClimb(ServerPlayer p, PathSearch.Goal gl, int sy, int now) {
        if (gl.y() - sy <= Navigator.P().maxFall() || !nav.editOk || !nav.host.placeAllowed(p)) return;
        nav.ignoreClaimsUntil = now + Navigator.NO_PATH_IGNORE;
        BlockPos here = p.blockPosition();
        if (nav.noPathAt != null && nav.noPathAt.equals(here)) nav.noPathN++;
        else {
            nav.noPathAt = here.immutable();
            nav.noPathN = 1;
        }
        if (nav.noPathN < StepFailures.PILLAR_GIVE_UP) return;
        nav.noPathN = 0;
        nav.noPathAt = null;
        nav.fails.unreachableAt = now;
    }
}
