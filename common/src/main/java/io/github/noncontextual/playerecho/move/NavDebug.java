package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.nav.PathFollow;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;

/** Navigator 的诊断串（GameTest 追查、IdleWatch、[stall] 日志）：只读寻路器状态，Navigator 上留同名转发 */
final class NavDebug {
    private NavDebug() {}

    /** 当前与下一步（GameTest 追查用）：kind@x,y,z → kind@x,y,z；没路为 "-" */
    static String step(Navigator n) {
        PathFollow follow = n.plan.follow;
        Path fp = follow.path();
        if (fp == null) return "-";
        int i = Math.min(follow.index(), fp.size() - 1);
        Path.Step a = fp.get(i), b = fp.get(Math.min(fp.size() - 1, i + 1));
        return a.kind() + "@" + a.x() + "," + a.y() + "," + a.z() + ">" + b.kind() + "@" + b.x() + "," + b.y() + "," + b.z();
    }

    /** 诊断（GameTest）：想下去的记录、现在的目的地、原地等到几时、在不在搜 */
    static String descend(Navigator n, int now) {
        PlanState plan = n.plan;
        return "descendAt=" + (n.descendAt == Integer.MIN_VALUE ? "-" : String.valueOf(now - n.descendAt)) + " lastDest=" + n.lastDest + " giveUp=" + (plan.giveUpUntil - now)
                + " search=" + (plan.search != null) + " path=" + (plan.follow.path() != null);
    }

    /** GameTest 失败归因：名额模式、等候点、本 tick 目的地 */
    static String climb(Navigator n) {
        var waitAt = n.climb.waitAt;
        var lastDest = n.lastDest;
        return n.climb.mode + " waitAt=" + (waitAt == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", waitAt.x, waitAt.y, waitAt.z))
                + " dest=" + (lastDest == null ? "-" : String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", lastDest.x, lastDest.y, lastDest.z));
    }

    /** 诊断（GameTest）：跟路下标 / 路长、下一步、4 格坑退回目标 */
    static String follow(Navigator n) {
        PathFollow follow = n.plan.follow;
        Path fp = follow.path();
        if (fp == null) return "path=-";
        Path.Step s = fp.get(Math.min(fp.size() - 1, follow.index() + 1));
        return "path=" + follow.index() + "/" + fp.size() + " next=" + s.kind() + "@" + s.x() + "," + s.y() + "," + s.z() + " backTo=" + follow.backTo();
    }

    /** W4 idle watch：寻路器状态、路径进度、地面 M0 的上一次到不了 */
    static String idle(Navigator n, int now) {
        PlanState plan = n.plan;
        PathFollow follow = plan.follow;
        Path fp = follow.path();
        long since = n.m0.intent.unreachableSince();
        return (fp == null ? "path=-" : "path=" + follow.index() + "/" + fp.size()) + " direct=" + plan.direct + " search=" + (plan.search != null)
                + (now < plan.giveUpUntil ? " giveUp=" + ((long) plan.giveUpUntil - now) : "") + " queued=" + n.queued(now) + " climbing=" + n.climbing(now)
                + " noPath=" + (since == Long.MIN_VALUE ? "-" : (now - since) + "t") + "/" + n.m0.intent.lastFail() + " col=" + n.column.debug();
    }

    static String goal(Navigator n) {
        PathSearch.Goal gl = n.plan.asked != null ? n.plan.asked : n.plan.goal;
        return gl == null ? "-" : gl.x() + "," + gl.y() + "," + gl.z();
    }

    static String trig(Navigator n) {
        int[] trig = n.trig;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < trig.length; i++) if (trig[i] > 0) b.append(i).append(':').append(trig[i]).append(' ');
        return b.toString().trim();
    }

    /** GameTest 追查用：垫柱失败计数、最近放弃垫柱的 tick、原地等到哪一 tick、在不在排队 */
    static String pillar(Navigator n, int now) {
        PlanState plan = n.plan;
        PathFollow follow = plan.follow;
        String gaveUp = n.fails.unreachableAt <= Integer.MIN_VALUE / 4 ? "-" : String.valueOf((long) now - n.fails.unreachableAt);
        String wait = plan.giveUpUntil <= Integer.MIN_VALUE / 4 ? "-" : String.valueOf((long) plan.giveUpUntil - now);
        return "fails=" + n.fails.pillarFails + "@" + (n.fails.pillarFailAt == null ? "-" : n.fails.pillarFailAt.toShortString()) + " gaveUp=" + gaveUp + " wait=" + wait
                + " queued=" + n.queued(now) + " search=" + (plan.search != null) + " direct=" + plan.direct + " failMem=" + plan.fails.count() + " trig=" + trig(n)
                + " follow=" + (follow.path() == null ? "-" : follow.index() + "/" + follow.path().size() + " next="
                + (follow.index() + 1 < follow.path().size() ? follow.path().get(follow.index() + 1) : "-"));
    }

    static String queue(Navigator n) {
        return n.queue.total()+"/"+n.queue.max()+" side="+n.side.status()+" accepted="+n.side.replans()+" step="+step(n)+" replan="+n.plan.replanWhy;
    }
}
