package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.control.nav.SharedCorridors;
import io.github.noncontextual.playerecho.brain.control.nav.SharedRouteValidation;
import io.github.noncontextual.playerecho.brain.control.nav.SharedRoutes;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 共享路 / 共享走廊的借用与发布（SHARED，arch_split_0806 §2.4 第 4 步）：原 Navigator.sharedRoute / tryInFlightCorridor / adoptSharedRoute、
 * resolve 里的发布块与每兵的借用状态（类名避开全局表 brain.control.nav.SharedRoutes）。换路只经 PlanState.adopt（SHARED / SHARED_IN_FLIGHT）；
 * 释放垫柱认领与采用后的"想下去"判定经 Host 回到 Navigator
 */
final class SharedRouting {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    private static final SharedRoutes SHARED_ROUTES = new SharedRoutes();
    private static final SharedCorridors SHARED_CORRIDORS = new SharedCorridors();

    /** Navigator 一侧 */
    interface Host {
        /** Navigator.bridging（连续倒退搭路进行中） */
        boolean bridging(int now);

        /** 有在跑的侧路搜索（SideRoute.pending） */
        boolean sidePending();

        Moves.Style style();

        /** 采用之前：Navigator.releaseClaim */
        void releaseClaim(ServerPlayer p);

        /** 采用之后：Navigator.descendAfter（绕远路下山就"想下去"，否则作废） */
        void adopted(ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, Path route, int now);
    }

    private final PlanState plan;
    private final Host host;
    private final Navigator.Host rules;
    private int sharedRetryAt = Integer.MIN_VALUE, sharedHits, corridorHits;
    private int sharedSearchGrant = -1;
    /** F2：本 tick 共享路有候选、但公平队列还没轮到（额度 0）：不起私有搜索、不结算 owner，下 tick 再试共享路 */
    private boolean sharedWaiting;
    private long sharedCorridorPublication;

    private final java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails;

    SharedRouting(PlanState plan, Host host, Navigator.Host rules, java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails) {
        this.fails = fails;
        this.rules = rules;
        this.plan = plan;
        this.host = host;
    }

    static void clear() {
        SHARED_ROUTES.clear();
        SHARED_CORRIDORS.clear();
    }

    int hits() {
        return sharedHits;
    }

    int corridorHits() {
        return corridorHits;
    }

    int retryAt() {
        return sharedRetryAt;
    }

    /** tick 开头：A rejected shared hint and its private fallback are one logical searcher in this call. */
    void newTick() {
        sharedSearchGrant = -1;
        sharedWaiting = false;
    }

    /** 本 tick 在等公平队列轮到共享路（moveTo 收尾不结算 owner） */
    boolean waiting() {
        return sharedWaiting;
    }

    void stopWaiting() {
        sharedWaiting = false;
    }

    /** 主搜索推进取走共享路这一 tick 没花完的额度（-1 = 没有），取后作废 */
    int takeGrant() {
        int grant = sharedSearchGrant;
        sharedSearchGrant = -1;
        return grant;
    }

    /** 起新 A* 之前先借共享路 / 共享走廊（原 sharedRouteTimed）：true = 借到了，或在等公平队列轮到（这一 tick 不起私有搜索） */
    boolean borrow(McBlockGrid g, ServerPlayer p, int sx, int sy, int sz, PathSearch.Goal want, LivingEntity target, boolean exact, int now) {
        long t = System.nanoTime();
        try { return route(g, p, sx, sy, sz, want, target, exact, now); } finally { io.github.noncontextual.playerecho.brain.core.Prof.lap("nav:shared", t); }
    }

    private boolean route(McBlockGrid grid, ServerPlayer player, int sx, int sy, int sz,
                          PathSearch.Goal want, LivingEntity target, boolean exact, int now) {
        if (target != null || !player.onGround() || host.bridging(now) || plan.follow.path() != null || plan.search != null
                || host.sidePending() || now < sharedRetryAt || !worth(now)) return false;
        int retryBefore = sharedRetryAt;
        if (fails.get() == null) sharedRetryAt = now + RETRY;
        sharedCorridorPublication = SHARED_CORRIDORS.publication();
        String faction = rules.sharedFaction(player);
        if (faction == null) return false;
        Moves.Style style = host.style();
        NavParams params = exact ? P().withMaxFall(1) : P();
        var borrowed = SHARED_ROUTES.borrow(WorldScope.id(player), faction, player.getUUID().toString(), sx, sy, sz, want, now);
        if (borrowed == null) borrowed = SHARED_ROUTES.borrowSegment(WorldScope.id(player), faction, player.getUUID().toString(),
                sx, sy, sz, want, params, style, now);
        if (borrowed == null && !SHARED_CORRIDORS.hasCandidate(WorldScope.id(player), faction, player.getUUID().toString(),
                sx, sy, sz, want, params, now)) return missed(now);
        int grant = NavBudget.grantShared(player.getUUID(), P()), spent = 0;
        // A starved tick could not validate anything; it is not an attempt, so it must not cost the 40-tick back-off.
        if (grant <= 0) {
            sharedRetryAt = retryBefore;
            // F2: the fair queue admits new owners for the next tick; wait for that turn instead of
            // starting a private search, which would stop sharedRoute from being retried (search != null).
            if (!NavBudget.fairEnabled()) return false;
            sharedWaiting = true;
            return true;
        }
        Path route = null, rejectedGeometry = null;
        if (borrowed != null && grant >= borrowed.path().size() - 1) {
            Path saved = borrowed.path();
            var checked = grid.freshCells(() -> saved.complete() ? SharedRouteValidation.validate(grid, params, style, saved)
                    : SharedRouteValidation.validateSegment(grid, params, style, saved));
            spent += checked.expanded();
            if (checked.valid()) route = saved;
            else rejectedGeometry = saved;
        }
        if (route == null) {
            int remaining = grant - spent;
            Path rejectedThisSlice = rejectedGeometry;
            var corridor = grid.freshCells(() -> SHARED_CORRIDORS.borrow(grid, params, style, WorldScope.id(player), faction,
                    player.getUUID().toString(), sx, sy, sz, want, now, remaining, rejectedThisSlice));
            spent += corridor.expanded();
            route = corridor.path();
            if (route != null) corridorHits++;
        }
        NavBudget.spend(player.getUUID(), spent);
        sharedSearchGrant = grant - spent;
        if (route == null) return missed(now);
        return adopt(player,sx,sy,sz,want,route,now,false);
    }

    /** 借不到共享路（backoff_audit_1207 §6.9 a32）：SHARED 记录，前提 = 两张表的发布计数，RETRY 作半衰期；有人新发布就立刻再借 */
    static final int RETRY = 40;

    private static long premise() {
        return io.github.noncontextual.playerecho.brain.core.AtomFailMemory.sig(SHARED_ROUTES.publication(), SHARED_CORRIDORS.publication());
    }

    private boolean missed(int now) {
        var f = fails.get();
        if (f != null) f.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SHARED, 0, premise(), now, RETRY);
        return false;
    }

    private boolean worth(int now) {
        var f = fails.get();
        return f == null || f.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SHARED, 0, premise(), now, io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    /** 主搜索在跑时有新发布的共享走廊（原 tryInFlightCorridor，Navigator 留同名门面）：借到就停掉私有搜索、采用走廊 */
    boolean inFlight(McBlockGrid grid,ServerPlayer player,int sx,int sy,int sz,
                     PathSearch.Goal want,LivingEntity target,boolean exact,int now) {
        PathSearch search=plan.search;
        if(search==null||search.status()!=PathSearch.Status.RUNNING||search.edits()||plan.searchWide||plan.searchFall!=0||plan.searchEmergency
                ||!search.goal().equals(want)||target!=null||!player.onGround()||host.bridging(now)||plan.follow.path()!=null||host.sidePending())return false;
        long published=SHARED_CORRIDORS.publication(),after=sharedCorridorPublication;
        if(published==after)return false;
        // Consume this publication event before metadata/validation, including a miss. No waiting or repeated old-hint work.
        sharedCorridorPublication=published;
        String faction=rules.sharedFaction(player);if(faction==null)return false;
        Moves.Style style=host.style();
        NavParams params=exact?P().withMaxFall(1):P();
        if(!SHARED_CORRIDORS.hasCandidateAfter(WorldScope.id(player),faction,player.getUUID().toString(),sx,sy,sz,want,params,now,after))return false;
        int grant=NavBudget.grantShared(player.getUUID(),P());
        var corridor=grid.freshCells(()->SHARED_CORRIDORS.borrowAfter(grid,params,style,WorldScope.id(player),faction,
                player.getUUID().toString(),sx,sy,sz,want,now,grant,null,after));
        NavBudget.spend(player.getUUID(),corridor.expanded());sharedSearchGrant=grant-corridor.expanded();
        if(corridor.path()==null)return false;
        // Cancel only after adoption is validated (PlanState.adopt SHARED_IN_FLIGHT). A miss keeps the same private search and its unused grant.
        corridorHits++;
        return adopt(player,sx,sy,sz,want,corridor.path(),now,true);
    }

    private boolean adopt(ServerPlayer player,int sx,int sy,int sz,PathSearch.Goal want,Path route,int now,boolean keepProgress) {
        // Following resumes outside freshCells; retire only this route's potentially stale classifications.
        BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
        for (Path.Step step : route.steps())
            for (int dy = -1; dy <= 2; dy++) McBlockGrid.forget(player.level(), cell.set(step.x(), step.y() + dy, step.z()));
        host.releaseClaim(player);
        plan.adopt(route, keepProgress ? PlanState.Source.SHARED_IN_FLIGHT : PlanState.Source.SHARED, want, want, now);
        host.adopted(player, sx, sy, sz, want, route, now);
        sharedHits++;
        return true;
    }

    /** resolve 接受了一条不改地形、不追打的路（条件由调用方判）：完整的发布成共享路，不完整的发布成共享路段与共享走廊 */
    void publish(ServerPlayer p, PathSearch s, Path result, int now) {
        String faction = rules.sharedFaction(p);
        if (faction == null) return;
        Moves.Style style = host.style();
        if (result.complete()) SHARED_ROUTES.offer(WorldScope.id(p), faction, p.getUUID().toString(), result, now);
        else SHARED_ROUTES.offerSegment(WorldScope.id(p), faction, p.getUUID().toString(), result, s.goal(),
                P().withMaxFall(s.fall()), style, now);
        if (!result.complete()) SHARED_CORRIDORS.offer(WorldScope.id(p), faction, p.getUUID().toString(),
                result, s.goal(), style, s.cost(), now);
    }
}
