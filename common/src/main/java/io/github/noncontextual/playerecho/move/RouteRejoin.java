package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.CombatNav;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.control.nav.NavProf;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathReuse;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.WalkRejoin;
import io.github.noncontextual.playerecho.brain.core.Prof;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;

/**
 * 被挤离路线后接回原路：从脚下到原路上一格跑一次只走路的小搜索，拼上原路其余部分。
 * 三种路各记最近采纳的一条：改地形的完整路接在第一个改地形步骤之前，追敌路和走路路接在丢处前面离得最近的一格
 */
final class RouteRejoin {
    /** 小搜索一次用完的节点数；本 tick 剩余预算不够时不接 */
    static final int NODES = 256;
    /** 改地形的路：到手后多久内接回（tick）、离入口格多远以内 */
    static final int EDIT_TTL = 200, EDIT_R = 24;

    /** goal = 采纳时搜索的终点，asked = 当时要去的 */
    private record Kept(Path path, PathSearch.Goal goal, PathSearch.Goal asked, int at) {
        Kept with(Path joined) { return new Kept(joined, goal, asked, at); }
    }

    private final PlanState plan;
    private Kept edit, chase, walk;
    /** 最近一次因偏离丢掉的路、丢时走到第几步 */
    private Path lost;
    private int lostIndex, lostAt = Integer.MIN_VALUE / 2;
    /** 最近一次以半截路收场的搜索：目标、起点、tick */
    private PathSearch.Goal capGoal;
    private Path.Step capStart;
    private int capAt;
    /** 下一次换路是接回原路：路的编号不换 */
    private boolean continuing;

    RouteRejoin(PlanState plan) {
        this.plan = plan;
    }

    void keepEdit(Path path, PathSearch.Goal goal, int now) { edit = new Kept(path, goal, goal, now); }

    void keepChase(Path path, PathSearch.Goal goal, int now) { chase = new Kept(path, goal, goal, now); }

    void keepWalk(Path path, PathSearch.Goal goal, PathSearch.Goal asked, int now) { walk = new Kept(path, goal, asked, now); }

    PathSearch.Goal editGoal() { return edit == null ? null : edit.goal; }

    void forget() { edit = chase = walk = null; }

    void lost(Path path, int index, int now) {
        lost = path;
        lostIndex = index;
        lostAt = now;
    }

    void capped(PathSearch.Goal goal, Path.Step start, int now) {
        capGoal = goal;
        capStart = start;
        capAt = now;
    }

    boolean throttled(PathSearch.Goal want, int sx, int sy, int sz, int now) {
        return capGoal != null && WalkRejoin.throttled(capGoal, capStart.x(), capStart.y(), capStart.z(), capAt, want, sx, sy, sz, now);
    }

    boolean takeContinuing() {
        boolean was = continuing;
        continuing = false;
        return was;
    }

    boolean edit(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, boolean edits, Moves.Style style, int now) {
        Kept old = edit;
        if (old == null || NavBudget.remaining() < NODES || !plan.reuseMatchesConstruction(old.goal, want)) return false;
        int entry = PathReuse.entry(old.path);
        Path.Step at = entry < 0 ? null : old.path.get(entry);
        String no = now - old.at > EDIT_TTL ? "ttl" : plan.brokenAt >= old.at ? "broken" : !edits ? "noEdits"
                : old.goal.y() != want.y() || NavGeometry.far(old.goal, want) ? "goal" : at == null ? "noEntry"
                : Math.abs(at.y() - sy) > 1 || Math.max(Math.abs(at.x() - sx), Math.abs(at.z() - sz)) > EDIT_R ? "far" : null;
        if (no != null) return refused(p, "", no, now);
        Path joined = join(g, p, sx, sy, sz, old, entry, want, PlanState.Source.RESOLVE_CLIMB, "nav:reuse", "", style, now);
        if (joined != null) edit = old.with(joined);
        return joined != null;
    }

    boolean chase(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, boolean edits, Moves.Style style, int now) {
        Kept old = chase;
        if (!justLost(old, now)) return false;
        String no = now - old.at > CombatNav.REJOIN_TTL ? "ttl" : lostIndex > CombatNav.REJOIN_FIRST ? "late" : plan.brokenAt >= old.at ? "broken"
                : NavGeometry.far(old.goal, want) ? "goal" : PlanState.hasEdits(old.path) && !edits ? "noEdits" : null;
        int k = no != null ? -1 : PathReuse.nearestAhead(old.path, lostIndex, CombatNav.REJOIN_SPAN, p.getX(), p.getZ(), sy, CombatNav.REJOIN_R);
        if (k < 0) return refused(p, "chase ", no == null ? "noStep" : no, now);
        Path joined = join(g, p, sx, sy, sz, old, k, want, PlanState.Source.RESOLVE, "nav:chaseRejoin", "chase ", style, now);
        if (joined != null) chase = old.with(joined);
        return joined != null;
    }

    boolean walk(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, PathSearch.Goal asked, Moves.Style style, int now) {
        Kept old = walk;
        if (!justLost(old, now)) return false;
        PathSearch.Goal match = plan.reuseMatchesConstruction(old.goal, asked) && WalkRejoin.sameGoal(old.asked, asked) ? asked : want;
        if (!plan.reuseMatchesConstruction(old.goal, match)) return false;
        long t0 = Prof.t0();
        String no = WalkRejoin.refuse(now, old.at, plan.brokenAt, old.asked, match);
        int k = no != null ? -1 : PathReuse.nearestAhead(old.path, lostIndex, WalkRejoin.SPAN, p.getX(), p.getZ(), sy, WalkRejoin.REJOIN_R);
        Path joined = null;
        if (k < 0) {
            if (no == null) no = "noStep";
            NavProf.note("nav:walkRejoin:no:" + no);
            refused(p, "walk ", no, now);
        } else joined = join(g, p, sx, sy, sz, old, k, want, PlanState.Source.RESOLVE, "nav:walkRejoin", "walk ", style, now);
        if (joined != null) walk = old.with(joined);
        Prof.lap("nav:walkRejoin", t0);
        return joined != null;
    }

    private boolean justLost(Kept old, int now) {
        return old != null && lost == old.path && now - lostAt <= 2 && NavBudget.remaining() >= NODES;
    }

    private static boolean refused(ServerPlayer p, String label, String why, int now) {
        if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "U " + label + "no " + why);
        return false;
    }

    /** 从脚下接到原路第 k 步并采纳；接不上返回 null */
    private Path join(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, Kept old, int k, PathSearch.Goal want, PlanState.Source source,
                      String prof, String label, Moves.Style style, int now) {
        Path.Step at = old.path.get(k);
        PathSearch search = new PathSearch(g, NullTuning.get().nav, sx, sy, sz, new PathSearch.Goal(at.x(), at.y(), at.z(), 0), false, style);
        int n = search.step(NODES);
        NavBudget.spend(p.getUUID(), n);
        if (Prof.profile) Prof.count(prof + ":nodes", n);
        Path head = search.path();
        if (search.status() != PathSearch.Status.FOUND || !head.complete() || head.last().x() != at.x() || head.last().y() != at.y() || head.last().z() != at.z()) {
            NavProf.note(prof + ":miss");
            if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "U " + label + "miss " + search.status() + " " + n);
            return null;
        }
        Path joined = PathReuse.splice(head, old.path, k);
        continuing = true;
        plan.adoptFresh(joined, source, old.goal, want, now);
        NavProf.note(prof + ":joined");
        if (Navigator.trace.enabled()) Navigator.trace.event(p, now, "U " + label + "joined " + n + " " + head.size() + "+" + (old.path.size() - k - 1));
        return joined;
    }
}
