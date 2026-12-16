package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;

import java.util.Objects;
import java.util.UUID;

/**
 * 垫柱点认领（AI 助手 11-01，AC-BRIDGE-14）：往高处去要垫柱的兵认领一列（按 x、z），别人搜索时不在这一列垫。
 * 认领在 M7 预约表（route/Reservations，PILLAR：每兵一列、cell = 列键），CLAIM_TTL tick 不续就失效，NullArmy.clearNavTables() 清，测试之间不残留
 */
public final class PillarClaims {
    static final int CLAIM_TTL = 20;

    private static final Reservations R = Reservations.get();

    private PillarClaims() {}

    public static void clear() {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("PillarClaims.clear");
        R.clear(Reservations.Kind.PILLAR);
    }

    public static long column(int x, int z) {
        return io.github.noncontextual.playerecho.brain.core.CellKey.column(x, z);
    }

    private static Reservations.Resource res(String world, long col) {
        return new Reservations.Resource(Reservations.Kind.PILLAR, Objects.requireNonNull(world, "world"), col);
    }

    /** 认领 / 续上这一列；自己别的认领作废（别人认领着也覆盖，同改前） */
    public static void claim(String world, UUID me, long col, int now) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("PillarClaims.claim");
        R.claim(res(world, col), me, Reservations.NO_CELL, now, CLAIM_TTL);
    }

    public static void release(UUID me) {
        io.github.noncontextual.playerecho.brain.core.MtGuard.check("PillarClaims.release");
        R.release(me, Reservations.Kind.PILLAR);
    }

    /** 路里第一个垫柱步；没有 = null（TR1208 F2：认领按「这条路要不要垫柱」启用） */
    public static Path.Step firstPillar(Path path) {
        if (path == null) return null;
        for (Path.Step st : path.steps()) if (st.kind() == Moves.Kind.PILLAR) return st;
        return null;
    }

    /** 这次规划按认领来（TR1208 F2）：手上的路要垫柱，或目的地高出一格以上（跳不上去） */
    public static boolean trip(Path following, double rise) {
        return rise > 1 || firstPillar(following) != null;
    }

    /** 这一列被别人认领着（还没失效） */
    public static boolean takenByOther(String world, UUID me, long col, int now) {
        Reservations.Hold h = R.holder(res(world, col), now);
        return h != null && !h.owner.equals(me);
    }
}
