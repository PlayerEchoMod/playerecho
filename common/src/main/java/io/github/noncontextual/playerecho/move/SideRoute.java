package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.NavBudget;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;

/**
 * 排队超额侧路（SIDE，arch_split_0806 §2.4 第 4 步）：原 Navigator.sideRoute / trySideRoute 与侧路状态。起搜分两半（prepare / started），
 * PathSearch 仍在 Navigator.trySideRoute 里构造（gametest ReplanConstructionMixin 注入那里的构造调用）。换路只经 PlanState.adopt（SIDE），
 * 采用后清排队计数经 QueueGate.sideAdopted
 */
final class SideRoute {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }

    private final PlanState plan;
    private final QueueGate queue;
    private PathSearch sideSearch;
    private ServerLevel sideWorld;
    private Vec3 sideTarget, sideStart;
    private BridgeQueue.Claim sideBlocker;
    private BlockPos sideWorksite;
    private int sideRetryAt, sideUntil, sideReplans, sideAttempts;

    private final Navigator.Host host;

    private final java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails;

    SideRoute(PlanState plan, QueueGate queue, Navigator.Host host, java.util.function.Supplier<io.github.noncontextual.playerecho.brain.core.AtomFailMemory> fails) {
        this.host = host;
        this.fails = fails;
        this.plan = plan;
        this.queue = queue;
    }

    /** 起侧路搜索用的网格、起点与挡路的桥头 */
    record Start(McBlockGrid grid, int x, int y, int z, BridgeQueue.Claim claim) {}

    /** 起侧路搜索的前提与网格（原 trySideRoute 前半）：null = 这一 tick 不起 */
    Start prepare(ServerPlayer p, Path path, int entrance, int hit, io.github.noncontextual.playerecho.brain.core.FallModel.JumpRule rule, int now) {
        if (sideSearch != null || now < sideRetryAt || plan.goal == null) return null;
        var step = path.get(hit);
        var claim = BridgeQueue.blocker(WorldScope.id(p),p.getUUID(),step.x(),step.y(),step.z(),now);
        if (claim == null || !worth(claim, now)) return null;
        var worker = p.level().getServer().getPlayerList().getPlayer(claim.owner());
        if (worker == null || !WorldScope.same(worker, p)) return null;
        int ax=Moves.unpackX(claim.at()),az=Moves.unpackZ(claim.at()),fx=Moves.unpackX(claim.feet()),fz=Moves.unpackZ(claim.feet());
        var approach = BridgeQueue.approachColumns(path,entrance,hit);
        var grid = new McBlockGrid(p,AllyBlocks.guard(host, p,pos->host.protectsBlock(p.level(),pos),now,"nav:keepAlly:plan"),io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p))
                .jumpRule(Navigator.fallModel(p),rule,p.getHealth(),false,Navigator.totem(p))
                .reservedColumns(col->{int x=(int)(col >> 32),z=(int)col;return approach.contains(col) || Math.abs(x-ax)<=2&&Math.abs(z-az)<=2 || Math.abs(x-fx)<=2&&Math.abs(z-fz)<=2;});
        long start = Navigator.start(grid,p);
        return new Start(grid, Moves.unpackX(start), Moves.unpackY(start), Moves.unpackZ(start), claim);
    }

    /** 侧路搜索起好了（原 trySideRoute 后半）：记下起搜时的世界、目的地、位置与挡路的桥头 */
    void started(PathSearch search, Start s, ServerPlayer p, Vec3 lastDest, int now) {
        sideSearch = search;
        sideAttempts++;
        sideWorld = p.level();
        sideTarget = lastDest;
        sideStart = p.position();
        sideBlocker = s.claim();
        sideUntil = now + 160;
    }

    /** 推进侧路搜索；找到且接得上就采用（原 sideRoute）。bridging / editOk / lastDest 是本 tick 的值，由调用方给 */
    void step(McBlockGrid grid, ServerPlayer p, PathSearch.Goal want, LivingEntity target, Vec3 lastDest, boolean bridging, boolean editOk, int now) {
        if (sideSearch == null) return;
        var worker = sideBlocker==null ? null : p.level().getServer().getPlayerList().getPlayer(sideBlocker.owner());
        if (target != null || !WorldScope.same(p, sideWorld) || sideTarget == null || lastDest == null
                || sideTarget.distanceToSqr(lastDest) > 9 || NavGeometry.far(sideSearch.goal(),want) || now >= sideUntil
                || !p.onGround() || bridging || p.position().distanceToSqr(sideStart) > 4
                || worker == null || !worker.isAlive() || host.navigatorOf(worker) == null || !WorldScope.same(worker, p)
                || !BridgeQueue.stillBlocking(WorldScope.id(p),sideBlocker,now)) {
            sideSearch = null;
            failed(now);
            return;
        }
        NavBudget.spend(p.getUUID(), sideSearch.step(NavBudget.grant(p.getUUID(), P())));
        if (sideSearch.status() == PathSearch.Status.RUNNING) return;
        long feet = Navigator.start(grid,p);
        int fx=Moves.unpackX(feet),fy=Moves.unpackY(feet),fz=Moves.unpackZ(feet);
        var joined = sideSearch.status() == PathSearch.Status.FOUND && Moves.standable(grid,fx,fy,fz)
                ? sideSearch.path().from(fx,fy,fz) : null;
        if (joined != null && p.getDeltaMovement().y >= -0.1 && sideSearch.used() <= io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.blockCount(p)
                && (sideSearch.used() == 0 || editOk && host.placeAllowed(p))) {
            plan.adopt(joined, PlanState.Source.SIDE, sideSearch.goal(), want, now);
            queue.sideAdopted();
            sideReplans++;
            sideWorksite = new BlockPos(Moves.unpackX(sideBlocker.at()),Moves.unpackY(sideBlocker.at()),Moves.unpackZ(sideBlocker.at()));
            sideRetryAt = now + RETRY;
        } else failed(now);
        sideSearch = null;
    }

    /** 侧路没起成 / 没接上（backoff_audit_1207 §6.7 a23）：键 = 挡路的桥头格，前提 = 认领桥头的兵，RETRY 作半衰期；采用之后的 RETRY 是防抖 */
    static final int RETRY = 40;

    private void failed(int now) {
        var f = fails.get();
        if (f == null) sideRetryAt = now + RETRY;
        else if (sideBlocker != null) f.record(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SIDE, sideBlocker.at(), sideBlocker.owner().hashCode(), now, RETRY);
    }

    private boolean worth(BridgeQueue.Claim claim, int now) {
        var f = fails.get();
        return f == null || f.worth(io.github.noncontextual.playerecho.brain.core.AtomFailMemory.Kind.SIDE, claim.at(), claim.owner().hashCode(), now,
                io.github.noncontextual.playerecho.brain.core.AtomFailMemory.RETRY_COST);
    }

    /** 丢掉侧路搜索与挡路的桥头（disengage、直线模式） */
    void drop() {
        sideSearch = null;
        sideBlocker = null;
    }

    boolean pending() {
        return sideSearch != null;
    }

    /** 诊断：侧路搜索状态（没有为 "-"） */
    Object status() {
        return sideSearch == null ? "-" : sideSearch.status();
    }

    int replans() {
        return sideReplans;
    }

    int attempts() {
        return sideAttempts;
    }

    BlockPos worksite() {
        return sideWorksite;
    }
}
