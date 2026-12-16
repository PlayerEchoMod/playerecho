package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import io.github.noncontextual.playerecho.brain.core.Prof;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 桥头占用与窄地排队（end_campaign §2.1）：一条正在搭的桥同一时刻只有一名兵在桥头搭，按维度与方块坐标登记（要放的格、搭路人的脚格）；
 * 窄地（只 1 格宽，O11 §2.4 作者 11-20「3 格宽三个人并排都能走呀」）上按到达先后单列过。占用状态在 M7 预约表（route/Reservations：
 * BRIDGE_HEAD、NARROW），这里只留桥头 1 格邻域与窄地几何的规则
 */
public final class BridgeQueue {
    /** 搭路人多久没续上就算放手（tick）：搭完最后一块走开后，后面的兵最多再等这么久 */
    static final int CLAIM_TTL = 10;
    /** 两次"在窄地上"之间断开超过这么多 tick 就算离开了窄地，下次重新排 */
    static final int NARROW_TTL = 5;

    private static final Reservations R = Reservations.get();

    /** 一条桥头占用：放块格 at、搭路人脚格 feet、最近续上的 tick */
    public record Claim(UUID owner, long at, long feet, int tick) {
        static Claim of(Reservations.Hold h) {
            return h == null ? null : new Claim(h.owner, h.res.cell(), h.aux, (int) h.tick());
        }
    }

    private BridgeQueue() {}

    public static void clear() {
        R.clear(Reservations.Kind.BRIDGE_HEAD, Reservations.Kind.NARROW, Reservations.Kind.BRIDGE_PLAN);
    }

    /** 搭路人续上占用：放块格 at、脚格 feet；它之前的登记作废 */
    public static void claim(String world, UUID me, int ax, int ay, int az, int fx, int fy, int fz, int now) {
        long time = Prof.t0();
        try {
            R.claim(Reservations.Resource.of(Reservations.Kind.BRIDGE_HEAD, world, ax, ay, az), me, Moves.pack(fx, fy, fz), now, CLAIM_TTL);
        } finally {
            Prof.lap("nav:bridgeClaim", time);
        }
    }

    /** 不搭了（在排队等别人）：自己的登记作废，不挡先到的那名 */
    public static void release(UUID me) {
        R.release(me, Reservations.Kind.BRIDGE_HEAD);
    }

    /** (x, y, z) 水平 1 格内、高差 ≤ 1 有别人还有效的桥头（放块格或搭路人的脚格） */
    public static boolean claimedByOther(String world, UUID me, int x, int y, int z, int now) {
        return blocker(world,me,x,y,z,now) != null;
    }

    /** A candidate depends on this worker's current worksite, not a replacement's nearby claim. */
    public static boolean stillBlocking(String world, Claim previous, int now) {
        int x=Moves.unpackX(previous.at),y=Moves.unpackY(previous.at),z=Moves.unpackZ(previous.at);
        return R.first(Reservations.Kind.BRIDGE_HEAD, world, now, h -> h.owner.equals(previous.owner) && (near(h.res.cell(),x,y,z) || near(h.aux,x,y,z))) != null;
    }

    public static Claim blocker(String world, UUID me, int x, int y, int z, int now) {
        return Claim.of(R.first(Reservations.Kind.BRIDGE_HEAD, world, now, h -> !h.owner.equals(me) && (near(h.res.cell(), x, y, z) || near(h.aux, x, y, z))));
    }

    static boolean unplaced(BlockGrid g, Path.Step s) {
        if (s.kind() != Moves.Kind.BRIDGE && s.kind() != Moves.Kind.STAIR || s.edits() == null) return false;
        for (long e : s.edits()) if (!Cell.floor(g.cell(Moves.unpackX(e), Moves.unpackY(e), Moves.unpackZ(e)))) return true;
        return false;
    }

    public static int blockingStep(String world, BlockGrid g, UUID me, Path path, int from, int feetY, int look, int now) {
        return scan(g, path, from, feetY, look, (index, x, y, z) -> claimedByOther(world, me, x, y, z, now));
    }

    @FunctionalInterface
    private interface Check {
        boolean blocked(int index, int x, int y, int z);
    }

    private record Probe(int step, long cell) {}

    static final class Draft {
        private final Path path;
        private final int index, feetY;
        private final List<Probe> probes;
        final long claim;

        private Draft(Path path, int index, int feetY, List<Probe> probes, long claim) {
            this.path = path;
            this.index = index;
            this.feetY = feetY;
            this.probes = probes;
            this.claim = claim;
        }

        boolean matches(Path path, int index, int feetY) {
            return this.path == path && this.index == index && this.feetY == feetY;
        }

        int blockingStep(String world, UUID me, int now) {
            for (var probe : probes) {
                long cell = probe.cell;
                if (claimedByOther(world, me, Moves.unpackX(cell), Moves.unpackY(cell), Moves.unpackZ(cell), now))
                    return probe.step;
            }
            return -1;
        }
    }

    static Draft draft(BlockGrid grid, Path path, int index, int feetY, int look, int maxFall) {
        List<Probe> probes = new ArrayList<>();
        scan(grid, path, index, feetY, look, (step, x, y, z) -> {
            probes.add(new Probe(step, Moves.pack(x, y, z)));
            return false;
        });
        return new Draft(path, index, feetY, List.copyOf(probes), pendingClaim(grid, path, index, maxFall));
    }

    static long pendingClaim(BlockGrid grid, Path path, int from, int maxFall) {
        for (int k = from + 1; k < path.size() && k <= from + 2; k++) {
            Path.Step step = path.get(k);
            if (!unplaced(grid, step)) continue;
            long cell = step.edits()[0];
            if (step.kind() == Moves.Kind.BRIDGE && overDrop(grid, cell, maxFall)) return cell;
            break;
        }
        return Reservations.NO_CELL;
    }

    static boolean overDrop(BlockGrid grid, long cell, int maxFall) {
        int x = Moves.unpackX(cell), y = Moves.unpackY(cell), z = Moves.unpackZ(cell);
        for (int k = 1; k <= maxFall + 1; k++) if (Cell.floor(grid.cell(x, y - k, z))) return false;
        return true;
    }

    private static int scan(BlockGrid g, Path path, int from, int feetY, int look, Check check) {
        for (int k = from; k < path.size() && k <= from + look; k++) {
            Path.Step s = path.get(k);
            if (s.kind() == Moves.Kind.PILLAR || Math.abs(s.y() - feetY) > 1) break;
            if (check.blocked(k, s.x(), s.y(), s.z())) return k;
            if (unplaced(g,s)) {
                for (long e : s.edits())
                    if (check.blocked(k, Moves.unpackX(e), Moves.unpackY(e), Moves.unpackZ(e))) return k;
                // A later busy merge cannot prevent building a free approach; recheck it once this block exists.
                break;
            }
        }
        return -1;
    }

    /** The alternate route must leave the congested entrance, rather than reuse it before a later detour. */
    static Set<Long> approachColumns(Path path, int from, int hit) {
        Set<Long> columns = new HashSet<>();
        for (int k = from; k <= hit; k++) {
            Path.Step step = path.get(k);
            for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
                columns.add(io.github.noncontextual.playerecho.brain.core.CellKey.column(step.x()+dx, step.z()+dz));
        }
        return columns;
    }

    private static boolean near(long p, int x, int y, int z) {
        return Math.abs(Moves.unpackX(p) - x) <= 1 && Math.abs(Moves.unpackZ(p) - z) <= 1 && Math.abs(Moves.unpackY(p) - y) <= 1;
    }

    /** 这名兵这一 tick 在窄地上（或下一步就上）：返回它这一趟上窄地的 tick（到达先后） */
    public static int narrowSince(String world, UUID me, int now) {
        return (int) R.passage(world, me, now, NARROW_TTL);
    }

    /** 别人这一趟上窄地的 tick；不在窄地上为 Integer.MAX_VALUE */
    public static int narrowSinceOf(String world, UUID id, int now) {
        long s = R.passageOf(world, id, now);
        return s == Long.MAX_VALUE ? Integer.MAX_VALUE : (int) s;
    }

    /**
     * 窄地（§2.1、O11 §2.4）：站在能站的格 (x, y, z) 沿 (ux, uz) 走，垂直走向的两侧紧挨着都是虚空或往下超过安全落差，即只 1 格宽；
     * N 格宽允许 N 人并排，悬空边不额外让格（作者 11-20）。台边一侧是台面就不是窄地
     */
    static boolean narrow(BlockGrid g, int maxFall, int x, int y, int z, int ux, int uz) {
        return narrow(g, maxFall, x, y, z, ux, uz, false);
    }

    /** upTo2 = 旧判定（≤ 2 格宽：一侧悬空、另一侧 2 格内悬空也算）：躲龙站位仍按它挑格（被撞飞的余量，不是排队规则） */
    static boolean narrow(BlockGrid g, int maxFall, int x, int y, int z, int ux, int uz, boolean upTo2) {
        // 只判能站的格：身体中心越过台边时脚下那格是空气，两侧当然也是空的，不是窄地（直线往前数格也会数到台边外）
        if (!Moves.standable(g, x, y, z)) return false;
        int px = -uz, pz = ux;
        boolean a1 = drop(g, maxFall, x + px, y, z + pz), b1 = drop(g, maxFall, x - px, y, z - pz);
        if (a1 && b1) return true;
        if (!upTo2) return false;
        if (a1) return drop(g, maxFall, x - 2 * px, y, z - 2 * pz);
        if (b1) return drop(g, maxFall, x + 2 * px, y, z + 2 * pz);
        return false;
    }

    /** 不论走向：沿 x 或沿 z 走都算窄 */
    static boolean narrowAny(BlockGrid g, int maxFall, int x, int y, int z) {
        return narrow(g, maxFall, x, y, z, 1, 0) || narrow(g, maxFall, x, y, z, 0, 1);
    }

    /** 宽 ≤ 2 的窄地（旧判定），躲龙用 */
    public static boolean narrowUpTo2(BlockGrid g, int maxFall, int x, int y, int z) {
        return narrow(g, maxFall, x, y, z, 1, 0, true) || narrow(g, maxFall, x, y, z, 0, 1, true);
    }

    /** 这一列在脚高身体能进去，往下 maxFall 格内没有能站的面（虚空或会摔伤） */
    static boolean drop(BlockGrid g, int maxFall, int x, int y, int z) {
        if (!Moves.body(g, x, y, z)) return false;
        for (int k = 0; k <= maxFall; k++) if (Moves.standable(g, x, y - k, z)) return false;
        return true;
    }
}
