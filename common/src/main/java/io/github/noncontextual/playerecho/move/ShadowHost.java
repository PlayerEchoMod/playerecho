package io.github.noncontextual.playerecho.move;

import io.github.noncontextual.playerecho.brain.control.nav.Path;
import io.github.noncontextual.playerecho.brain.control.route.MeansFamily;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntent;
import io.github.noncontextual.playerecho.brain.control.route.MoveIntentShadow;
import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.control.route.RouteContext;
import io.github.noncontextual.playerecho.brain.control.route.RouteShadow;
import io.github.noncontextual.playerecho.brain.control.route.Stock;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;

/**
 * O11 影子接线（M0 MoveIntentShadow、M3 RouteShadow 的比价行；赶路决策行见 RouteShadow.LISTENER，W3-11）的宿主侧：从玩家对象取 UUID / 服务器 tick / 位置 / 世界，交给 brain/control/route 里不见 MC 类的那一半。
 * 只在影子开关打开时被调（调用点先查 MoveIntentShadow.ON / RouteScorer.SHADOW）
 */
public final class ShadowHost {
    private ShadowHost() {}

    static long now(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }

    private static Vec3 pos(ServerPlayer p) {
        return new Vec3(p.getX(), p.getY(), p.getZ());
    }

    public static void initiated(ServerPlayer p, MoveIntent.Initiator by, MoveIntent.Act act, String detail) {
        MoveIntentShadow.initiated(p.getUUID(), now(p), by, act, detail);
    }

    public static void chose(ServerPlayer p, MeansFamily fam, MoveIntent.Initiator by, double predT, Vec3 via, double radius, boolean partial, String what) {
        MoveIntentShadow.chose(p.getUUID(), now(p), pos(p), fam, by, predT, via, radius, partial, what);
    }

    public static void heartbeat(ServerPlayer p) {
        MoveIntentShadow.heartbeat(p.getUUID(), now(p), p.getX(), p.getY(), p.getZ());
    }

    static void navCompare(ServerPlayer p, String point, boolean editChosen, Path walk, double walkTicks, Path edit, double editWalkTicks, int blocks) {
        RouteContext c = navContext(pos(p), p.onGround(), walk, walkTicks, edit, editWalkTicks, blocks);
        if (c != null) RouteShadow.navCompare(p.getName().getString(), point, editChosen, c, digTicks(c, editWalkTicks));
    }

    /** 比价的选路输入：终点 = 改地形路的末格，走路那条没走到 = 没路；两条路缺一条为 null（R1126 A5，原 RouteShadow.navCompare 的前半） */
    public static RouteContext navContext(Vec3 from, boolean onGround, Path walk, double walkTicks, Path edit, double editWalkTicks, int blocks) {
        if (walk == null || edit == null || edit.size() == 0) return null;
        RouteContext c = new RouteContext();
        c.from = from;
        Path.Step last = edit.get(edit.size() - 1);
        c.goal = new Vec3(last.x() + .5, last.y(), last.z() + .5);
        c.stock = Stock.of(Map.of(Stock.Item.BLOCKS, blocks), false);
        c.onGround = onGround;
        c.walkTicks = walk.complete() ? walkTicks : Double.NaN;
        c.noRoad = !walk.complete();
        c.edit = RouteInputs.editPlan(edit, editWalkTicks);
        return c;
    }

    /** 只挖不放那条的 T：走路部分 + 挖块原语 */
    public static double digTicks(RouteContext c, double editWalkTicks) {
        return editWalkTicks + Primitives.time(Primitives.Prim.BREAK, c.edit.mined(), c);
    }
}
