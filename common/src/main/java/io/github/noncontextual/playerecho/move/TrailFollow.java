package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.brain.control.nav.LeaderTrail;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import io.github.noncontextual.playerecho.brain.data.NullTuning;
import io.github.noncontextual.playerecho.brain.mech.McBlockGrid;
import net.minecraft.server.level.ServerPlayer;

/**
 * R2 首领足迹（TRAIL，first_principles_1104「R2 规格」；arch_split_0806 §2.4 第 4 步）：原 Navigator.trailStep / extendTrail / onTrail 与足迹状态。
 * 换路只经 PlanState.adopt（TRAIL / TRAIL_EXTEND）；释放垫柱认领、"想下去"作废与接上计数经 Host 回到 Navigator
 */
final class TrailFollow {
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NavParams P() {
        return NullTuning.get().nav;
    }
    /** 当前注册表的调参（reload 后跟着换，AG1128 R6） */
    private static NullTuning TUNE() {
        return NullTuning.get();
    }

    /** Navigator 一侧 */
    interface Host {
        /** 接上之前：Navigator.releaseClaim */
        void releaseClaim(ServerPlayer p);

        /** 接上之后：descendAt = MIN；trailJoins++ */
        void joined();
    }

    private final PlanState plan;
    private final Host host;
    /**
     * 本次 moveTo 跟的首领足迹（宿主每次 moveTo 前给，只管这一次）；trailRoute = 当前跟的是沿足迹拼的路（trailPath），trailTo = 它接到的足迹序号；
     * trailMissAt = 最近一次接不上（之后才许起 A*）
     */
    private LeaderTrail trailNow, trailRoute;
    private Path trailPath;
    private long trailTo = -1;
    private int trailMissAt = Integer.MIN_VALUE / 2;

    TrailFollow(PlanState plan, Host host) {
        this.plan = plan;
        this.host = host;
    }

    /** 宿主每次 moveTo 前给的足迹（Navigator.trail） */
    void offer(LeaderTrail t) {
        trailNow = t;
    }

    /** 本次 moveTo 的足迹（不取走；爬回去选列用，ColumnClimb） */
    LeaderTrail peek() {
        return trailNow;
    }

    /** tick 开头取走本次 moveTo 的足迹：usable（不追打、不是搭上首领旁边那格）且足迹非空才用；用不用都清掉 */
    LeaderTrail take(boolean usable) {
        LeaderTrail t = usable && trailNow != null && trailNow.newest() >= 0 ? trailNow : null;
        trailNow = null;
        return t;
    }

    /**
     * R2 跟随首领（first_principles_1104「R2 规格」第 2 条）：直线走不通时沿首领足迹走。正沿足迹走、快到头时把新记的足迹接上；没路、或跟着的
     * 走路路的目标挪了时，按（tick + 相位）每 trailEvery tick 找一次接入点，接不上才放 A*。返回 true = 这一 tick 不起 A*
     */
    boolean step(McBlockGrid g, ServerPlayer p, LeaderTrail trail, int sx, int sy, int sz, PathSearch.Goal want, boolean moved, boolean bridging,
                 int rawPhase, int now) {
        if (bridging || plan.search != null) return false;
        Path fp = plan.follow.path();
        if (fp != null && fp == trailPath && trailRoute == trail && !plan.replan) {
            if (plan.follow.remaining() <= 4 && trail.newest() > trailTo) extend(g, trail, now);
            return true;
        }
        if (fp != null && (PlanState.hasEdits(fp) || !moved && !plan.replan)) return false;
        if (now - trailMissAt <= TUNE().trailEvery) return false;
        // B1：足迹落后（最新点不比兵自己离目的地近）就放弃足迹，照常起 A*：首领传送钉位后只剩起点一个点时，接上就是往回走，
        // 每 trailEvery tick 用通往起点的足迹路换掉朝目的地的路，原地来回（route_a 被困兵 64 次 join seq 0 → 0）
        if (!LeaderTrail.leads(trail.cell(trail.newest()), sx, sy, sz, want)) return false;
        // 按相位节流只对"手上有路"的重新接足迹；没有路时当场试一次、接不上立即放 A*——
        // 否则没路的兵朝首领直走带跳，"着地且轮到相位"永远凑不上，A* 永远起不来（AC-BRIDGE-14 原地连跳 46 次，11-04）
        // 节流只对"手上有路且没要求重找"的兵：要求重找时（例如贴墙连跳）照样放 A*，否则离地的 tick 永远凑不上相位（ground_return_wall_sealed，11-04）
        if (fp != null && !plan.replan && (Math.floorMod(now + rawPhase, TUNE().trailEvery) != 0 || !p.onGround())) return true;
        if (fp != null && plan.replan && (Math.floorMod(now + rawPhase, TUNE().trailEvery) != 0 || !p.onGround())) return false;
        double px = p.getX(), pz = p.getZ();
        long goal = Moves.pack(want.x(), want.y(), want.z());
        long[] at = {-1};
        LeaderTrail.Route r = g.readOnly(() -> {
            // 同一条直线检查（PathSearch.directLine，直线层 / Navigator 直走用的那条）：接入点、截弯取直、目的地直达三处共用
            java.util.function.LongPredicate direct = c -> PathSearch.directLine(g, P(), px, sy, pz, Moves.unpackX(c) + 0.5, Moves.unpackY(c), Moves.unpackZ(c) + 0.5);
            // R2-6：目的地本身直线走得到不接；接上时跳到直线走得到的最远足迹点（朝最新点），不沿首领绕过的弯走
            long seq = trail.joinStraight(px, sy, pz, TUNE().trailScan, goal, direct);
            at[0] = seq;
            if (seq < 0) return null;
            LeaderTrail.Route pulled = trail.route(g, P(), sx, sy, sz, seq, 2 * TUNE().trailPoints);
            if (pulled != null) return pulled;
            // 截到的点按足迹路的逐格展开接不上（直线检查从实际坐标出发、展开从格中心出发，贴墙时可能不一致）：退回最近的接入点
            long near = trail.join(px, sy, pz, TUNE().trailScan, direct);
            at[0] = near;
            return near < 0 || near == seq ? null : trail.route(g, P(), sx, sy, sz, near, 2 * TUNE().trailPoints);
        });
        // 目的地直线走得到：不接足迹，也不算接不上（直走 / A* 照常）
        if (at[0] == LeaderTrail.STRAIGHT) return false;
        if (r == null) {
            trailMissAt = now;
            return false;
        }
        // B1：手上正在走的朝目的地的整条路（A* 走到了目标、没要求重找）终点离目的地更近时，不拿足迹路换它；记一次接不上。
        // 只护整条路：半截路多半卡在墙前（直线上近），绕墙正是足迹的用处
        if (fp != null && fp.complete() && !plan.replan && !LeaderTrail.replaces(r.path(), fp, want)) {
            trailMissAt = now;
            return false;
        }
        if (InputSession.debug) ModLog.LOG.info("[nav] {} trail join seq {} -> {} ({} steps) at {} join {}", p.getName().getString(), r.to(), trail.newest(), r.path().size(), p.blockPosition().toShortString(), at[0]);
        host.releaseClaim(p);
        plan.adopt(r.path(), PlanState.Source.TRAIL, want, want, now);
        trailPath = r.path();
        trailRoute = trail;
        trailTo = r.to();
        host.joined();
        return true;
    }

    /** 沿足迹的路快走完：从这条路最后一格把之后新记的足迹拼上（已走过的部分丢掉）；拼不上返回 false */
    boolean extend(McBlockGrid g, LeaderTrail trail, int now) {
        Path cur = plan.follow.path();
        Path.Step last = cur.last();
        LeaderTrail.Route r = trail.has(trailTo + 1) ? g.readOnly(() -> trail.route(g, P(), last.x(), last.y(), last.z(), trailTo + 1, 2 * TUNE().trailPoints)) : null;
        if (r == null) return false;
        java.util.List<Path.Step> steps = new java.util.ArrayList<>();
        Path.Step here = cur.get(plan.follow.index());
        steps.add(new Path.Step(here.x(), here.y(), here.z(), Moves.Kind.START, null));
        steps.addAll(cur.steps().subList(plan.follow.index() + 1, cur.size()));
        steps.addAll(r.path().steps().subList(1, r.path().size()));
        Path joined = new Path(java.util.List.copyOf(steps), r.path().complete());
        plan.adopt(joined, PlanState.Source.TRAIL_EXTEND, null, null, now);
        trailPath = joined;
        trailTo = r.to();
        return true;
    }

    /** 走到足迹路的尽头、首领又往前走了：该往后拼（tick T12 问） */
    boolean wantsExtend(LeaderTrail trail) {
        return plan.follow.path() == trailPath && trailRoute == trail && trail.newest() > trailTo;
    }

    /** 跟随看门狗要求重找时：足迹上这一步走不通（不是被挤偏）就记一次接不上，下次直接起 A*，不再接同一段足迹 */
    void watchdog(Path stuckPath, int why, int now) {
        if (stuckPath != null && stuckPath == trailPath && why != 1) trailMissAt = now;
    }

    /** 往后拼不上（断点、跳坑）：记一次接不上 */
    void miss(int now) {
        trailMissAt = now;
    }

    int missAt() {
        return trailMissAt;
    }

    /** 当前跟的是首领足迹（接力跟随：足迹优先，不接力） */
    boolean on() {
        return plan.follow.path() != null && plan.follow.path() == trailPath;
    }
}
