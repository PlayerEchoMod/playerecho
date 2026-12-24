package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.LeashZoneBand;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** 跟随指令写的半径：跟随对象离锚点超过半径，锚点才挪到它此刻的位置 */
final class FollowRadius {
    private CommandLayer.Leader at;

    /** 没写半径、不是跟随为 0 */
    static int of(UnitOrders.State heard) {
        return heard != null && heard.order() != null && UnitOrders.FOLLOW.equals(heard.order().type()) ? heard.order().radius() : 0;
    }

    /** 追敌圈的圈心：跟随某编队 / 某玩家时是那个对象；跟随首领、别的指令为 null */
    static CommandLayer.Leader other(UnitOrders.State heard, OrderView view) {
        if (heard == null || heard.temp() != null || heard.order() == null) return null;
        return heard.order().squad() > 0 || heard.order().player() != null ? view.fixed() : null;
    }

    static double limit(UnitOrders.State heard, double scope) {
        return of(heard) > 0 ? Math.min(scope, LeashZoneBand.chase(of(heard))) : scope;
    }

    /** 首领在线、和这名兵同维度 */
    static boolean live(ServerPlayer p, Player master) {
        return master instanceof ServerPlayer && WorldScope.same(master, p) && p.level().getServer().getPlayerList().getPlayer(master.getUUID()) == master;
    }

    CommandLayer.Leader anchor(CommandLayer.Leader now, UnitOrders.State heard, boolean hunting) {
        int r = of(heard);
        if (r == 0 || now == null || hunting || heard.temp() != null) {
            at = null;
            return now;
        }
        if (at == null || !at.id().equals(now.id()) || !at.world().equals(now.world()) || at.pos().sub(now.pos()).length() > r) at = now;
        return at;
    }
}
