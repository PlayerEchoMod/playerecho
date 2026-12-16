package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 寻路失败记忆（first_principles_1104 S3-1 B0；R1126 H10）：每兵一份。
 * 失败步 = （to 格, 动作种类）：从哪一格进来都算同一处失败（R1126 H10）。同一处再失败：计次、失败期顺延上一次到这一次的间隔；
 * 规划时按 {@link #penalty} 加代价，计次到 {@link #STRIKES} 判这一步做不到（经 BlockGrid.failPenalty 交给 Moves）。
 * 失败计数 = 同一（脚格, 目标）连续失败几次，到上限交给命令层"到不了"。上行 / 平地 / 下行一视同仁。纯数据，不读 Minecraft
 */
public final class FailMemory {
    /** R1126 H10 */
    public static final int STRIKES = 3, REMEMBER = 600;

    private record Edge(long to, Moves.Kind kind) {}

    /** until = 失败期到哪一 tick；last = 上一次失败时调用方给的 until；n = 记忆期内失败几次 */
    private static final class Strike {
        int until, last, n;
    }

    private final java.util.LinkedHashMap<Edge, Strike> edges = new java.util.LinkedHashMap<>();
    private long countAt = Long.MIN_VALUE;
    private int goalX, goalY, goalZ, count;

    /** from → to 这一步（kind）失败：until 之前规划不再便宜地用进 to 的这一种步；记忆期内再失败按 R1126 H10 顺延、加码 */
    public void failEdge(long from, long to, Moves.Kind kind, int until) {
        Edge e = new Edge(to, kind);
        Strike s = edges.get(e);
        if (s == null) {
            s = new Strike();
            s.until = s.last = until;
            s.n = 1;
            edges.put(e, s);
            return;
        }
        int gap = Math.max(0, Math.min(REMEMBER, until - s.last));
        s.n++;
        s.last = until;
        s.until = Math.max(s.until, until + gap);
    }

    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap cells = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();

    /** 往 cell 放块失败（有实体站着、放不下）：until 之前规划不再往这一格放块，从哪个方向来都一样 */
    public void failCell(long cell, int until) {
        cells.put(cell, Math.max(until, cells.getOrDefault(cell, Integer.MIN_VALUE)));
    }

    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap avoid = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();

    /** 被困过的蛛网格：until 之前规划不走进去（McBlockGrid 只在这一格还是网时算）。返回 true = 这一格原来没记着（新记） */
    public boolean avoidCell(long cell, int until) {
        int was = avoid.getOrDefault(cell, Integer.MIN_VALUE);
        avoid.put(cell, Math.max(until, was));
        return was == Integer.MIN_VALUE;
    }

    /** now 时 cell 还在「被困过、别走进去」期内 */
    public boolean avoided(long cell, int now) {
        if (avoid.isEmpty()) return false;
        int until = avoid.getOrDefault(cell, Integer.MIN_VALUE);
        return now < until;
    }

    /** edits 里有还在失败期内的放块格 */
    public boolean failedEdit(long[] edits, int now) {
        if (cells.isEmpty() || edits == null) return false;
        for (long c : edits) if (cells.containsKey(c) && now < cells.get(c)) return true;
        return false;
    }

    /** now 时这一步还在失败期内 */
    public boolean failed(long from, long to, Moves.Kind kind, int now) {
        if (edges.isEmpty()) return false;
        Strike s = edges.get(new Edge(to, kind));
        return s != null && now < s.until;
    }

    /** 规划时这一步另加的代价（tick）：不在失败期 0；期内 unit × 失败次数；次数到 STRIKES 为 +∞（R1126 H10） */
    public double penalty(long from, long to, Moves.Kind kind, int now, double unit) {
        if (edges.isEmpty()) return 0;
        Strike s = edges.get(new Edge(to, kind));
        if (s == null || now >= s.until) return 0;
        return s.n >= STRIKES ? Double.POSITIVE_INFINITY : unit * s.n;
    }

    /** 有没有未到期的失败步 / 失败格（没有时 Moves 不包一层过滤）；过了记忆期的失败步在这里清掉 */
    public boolean any(int now) {
        if (edges.isEmpty() && cells.isEmpty() && avoid.isEmpty()) return false;
        boolean live = false;
        for (var it = edges.values().iterator(); it.hasNext(); ) {
            Strike s = it.next();
            if (now >= s.until + REMEMBER) it.remove();
            else live |= now < s.until;
        }
        cells.long2IntEntrySet().removeIf(en -> now >= en.getIntValue());
        avoid.long2IntEntrySet().removeIf(en -> now >= en.getIntValue());
        return live || !cells.isEmpty() || !avoid.isEmpty();
    }

    /**
     * 在脚格 at、朝目标 (gx, gy, gz) 失败一次：同一脚格且目标挪动不超过 slack 格（水平）、高差 ≤ 1 算同一处，累加；否则从 1 重数。
     * 累计到 limit 返回 true（并清零），调用方按"到不了"上报
     */
    public boolean count(long at, int gx, int gy, int gz, double slack, int limit) {
        boolean same = countAt == at && Math.abs(gy - goalY) <= 1 && Math.hypot(gx - goalX, gz - goalZ) <= slack;
        count = same ? count + 1 : 1;
        countAt = at;
        goalX = gx;
        goalY = gy;
        goalZ = gz;
        if (count < limit) return false;
        count = 0;
        countAt = Long.MIN_VALUE;
        return true;
    }

    /** 当前累计的失败次数（诊断） */
    public int count() {
        return count;
    }

    public void clear() {
        edges.clear();
        cells.clear();
        avoid.clear();
        count = 0;
        countAt = Long.MIN_VALUE;
    }
}
