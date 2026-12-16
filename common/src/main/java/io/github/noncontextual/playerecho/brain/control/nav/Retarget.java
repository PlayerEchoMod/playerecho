package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

/**
 * navfix（docs/NAVIGATION.md §6「追敌时目标挪动」，design/perf_p4.md「navfix 实现记录」）：追敌时在跑的主搜索遇到目标挪动怎么办。
 * 旧规则：目标格离搜索目标 &gt; goalMoved 且距上次起搜满 repathEvery 就丢掉、从头起新搜索，不看搜索有没有拿到过节点、离目标多远。
 * 新规则只管追敌（有战斗目标）且在跑的搜索；目标没挪（moved 为假，或没挪出 goalMoved）时与旧规则逐分支相同。纯函数，只按 tick / 格算（L-109）
 */
public final class Retarget {
    public static boolean on = true;
    /**
     * 已展开过节点的搜索：目标挪动超过 max(goalMoved, FRAC × 兵到旧搜索目标的距离) 才换。0.25 ≈ 方位偏差 ≤ 14°（AI 助手代定，11-06，待录像标定）；
     * 兵离旧目标 ≤ goalMoved / FRAC = 8 格时与旧规则相同
     */
    public static final double FRAC = 0.25;

    public enum Action {
        /** 不动：继续跑在跑的搜索（旧规则在这里也不换） */
        NONE,
        /** 第一阶段搜索还没展开过节点：在当前位置按新目标重起（一个节点都没花，不算丢；不等 repathEvery）。回退链（resolve 起的绕远 / 跳下 / 改地形）不走这条，照下面的门 */
        RETARGET,
        /** 旧规则会换、新规则留着：目标挪动在距离比例内，搜完后按 R2 走前一半再换（Navigator lazy） */
        KEEP,
        /** 换新搜索（旧规则同一处） */
        REPLACE
    }

    private Retarget() {}

    /**
     * 在跑的主搜索这一 tick 怎么处理。on / chase：开关与"有战斗目标"；moved：Navigator 的"目标挪了"（按发起搜索时的目标比，含高处同层换格不算挪）；
     * old：在跑搜索的目标；unstarted：它是起搜索那一处起的第一阶段搜索、还没展开过节点；want：这一 tick 的目标；sinceSearch = now − lastSearch；(sx, sy, sz) 兵此刻的起点格
     */
    public static Action decide(boolean on, boolean chase, boolean moved, PathSearch.Goal old, boolean unstarted, PathSearch.Goal want,
                                int sinceSearch, int sx, int sy, int sz, int repathEvery, double goalMoved) {
        boolean strictChanged = old.strict() != want.strict();
        double shift2 = d2(old.x() - want.x(), old.y() - want.y(), old.z() - want.z());
        if (!moved || !strictChanged && shift2 <= goalMoved * goalMoved) return Action.NONE;
        boolean gate = sinceSearch >= repathEvery;
        if (!on || !chase) return gate ? Action.REPLACE : Action.NONE;
        if (unstarted) return Action.RETARGET;
        if (!gate) return Action.NONE;
        if (strictChanged) return Action.REPLACE;
        double lim = Math.max(goalMoved, FRAC * Math.sqrt(d2(old.x() - sx, old.y() - sy, old.z() - sz)));
        return shift2 > lim * lim ? Action.REPLACE : Action.KEEP;
    }

    private static double d2(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * 搜索结果采用时兵已经不在路头：照原样采用的话下一次 follow.tick 就判偏离、要求重找（trig 11）。判据就是 PathFollow.offPath（W5 P0-1）
     */
    public static boolean staleHead(BlockGrid g, Path path, double px, double py, double pz, boolean onGround, double deviation) {
        return PathFollow.offPath(g, path, 0, deviation, px, py, pz, onGround);
    }

    /**
     * 兵脚下的格 (fx, fy, fz) 正好是路上第 k ≥ 1 个路点、且 1..k 都不改地形：从那一格接上（Path.from），否则 null（照原样采用）。
     * 只认完全相同的格，不认"离得近"（PathJoinTest：近不等于在路上）
     */
    public static Path joinHead(Path path, int fx, int fy, int fz) {
        for (int k = 1; k < path.size(); k++) {
            Path.Step s = path.get(k);
            if (s.edits() != null && s.edits().length > 0) return null;
            if (s.x() == fx && s.y() == fy && s.z() == fz) return path.from(fx, fy, fz);
        }
        return null;
    }

    /**
     * W5R-S3：兵脚下 (fx, fy, fz) 不在路上（joinHead 接不上）：取 joinNode 给的接续点 k（整条路，第一处改地形步之前），
     * 从脚下沿水平直线平走（4 邻接，每格都可站在 fy）走得到它，就在 k 前面补上脚下到 k 这几格 WALK、接着走 k 之后的路；否则 null
     */
    public static Path bridgeHead(BlockGrid g, NavParams p, Path path, int fx, int fy, int fz) {
        int k = joinNode(g, p, path, 0, path.size() - 1, fx + 0.5, fy, fz + 0.5);
        if (k < 0 || path.get(k).x() == fx && path.get(k).z() == fz) return null;
        Path.Step head = path.get(k);
        java.util.List<Path.Step> steps = new java.util.ArrayList<>();
        steps.add(new Path.Step(fx, fy, fz, Moves.Kind.START, null));
        int cx = fx, cz = fz, sx = head.x() > fx ? 1 : -1, sz = head.z() > fz ? 1 : -1;
        double dx = head.x() - fx, dz = head.z() - fz;
        double tdx = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx), tdz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double tmx = tdx / 2, tmz = tdz / 2;
        while (cx != head.x() || cz != head.z()) {
            if (steps.size() > Math.abs(dx) + Math.abs(dz)) return null;
            if (tmx < tmz) {
                cx += sx;
                tmx += tdx;
            } else {
                cz += sz;
                tmz += tdz;
            }
            if (!Moves.standable(g, cx, fy, cz)) return null;
            steps.add(new Path.Step(cx, fy, cz, Moves.Kind.WALK, null));
        }
        steps.addAll(path.steps().subList(k + 1, path.size()));
        return new Path(java.util.List.copyOf(steps), path.complete());
    }

    /**
     * TR1208 F4：路点 from..to 里从 (px, y, pz) 直走接得上的一个：只认 START / WALK、y 层、不带改地形，遇到第一个改地形步 / CLIMB 就停；
     * 按水平距离从近到远试 PathSearch.directLine，第一个通的；没有 = −1。bridgeHead（采纳时）与 PathFollow.rejoin（跟路时）共用
     */
    public static int joinNode(BlockGrid g, NavParams p, Path path, int from, int to, double px, int y, double pz) {
        int n = 0;
        int[] ks = new int[Math.max(0, to - from + 1)];
        double[] ds = new double[ks.length];
        for (int i = from; i <= to && i < path.size(); i++) {
            Path.Step s = path.get(i);
            if (s.edits() != null && s.edits().length > 0 || s.kind() == Moves.Kind.CLIMB) break;
            if (s.y() != y || s.kind() != Moves.Kind.START && s.kind() != Moves.Kind.WALK) continue;
            double dx = s.x() + 0.5 - px, dz = s.z() + 0.5 - pz, d = dx * dx + dz * dz;
            int j = n++;
            while (j > 0 && ds[j - 1] > d) {
                ks[j] = ks[j - 1];
                ds[j] = ds[j - 1];
                j--;
            }
            ks[j] = i;
            ds[j] = d;
        }
        for (int j = 0; j < n; j++) {
            Path.Step s = path.get(ks[j]);
            if (PathSearch.directLine(g, p, px, y, pz, s.x() + 0.5, s.y(), s.z() + 0.5)) return ks[j];
        }
        return -1;
    }
}
