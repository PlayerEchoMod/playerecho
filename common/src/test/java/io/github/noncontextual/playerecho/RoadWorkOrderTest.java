package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** AC-ROAD-ORDER-1（作者 11-08）：随手放方块（RoadWork 接路 / 拓宽 / 起伏）只在移动命令是自由活动或跟随首领时做 */
class RoadWorkOrderTest {
    private static UnitOrders.State order(String type, int squad, UUID player) {
        return new UnitOrders.State("active", new UnitOrders.Order(type, null, null, 0, squad, player, player == null ? null : "X"), null);
    }

    @Test
    void onlyFreeAndFollowTheLeaderBuildCasually() {
        assertTrue(SoldierNavHost.casualBuild(order("free", 0, null)), "自由活动");
        assertTrue(SoldierNavHost.casualBuild(order("follow", 0, null)), "跟随首领");
        assertTrue(SoldierNavHost.casualBuild(null), "no order heard yet = the spawn default 跟随首领");
        for (String type : new String[]{"hold", "stand", "patrol"}) assertFalse(SoldierNavHost.casualBuild(order(type, 0, null)), type);
        assertFalse(SoldierNavHost.casualBuild(order("follow", 2, null)), "跟随某编队");
        assertFalse(SoldierNavHost.casualBuild(order("follow", 0, UUID.randomUUID())), "跟随某玩家");
        UnitOrders.Order free = new UnitOrders.Order("free", null, null, 0);
        assertFalse(SoldierNavHost.casualBuild(new UnitOrders.State("active", free, new UnitOrders.Temp("attack", 1, UUID.randomUUID(), "X", null, free))),
                "a temporary order (attack / recall) is not 自由活动");
    }
}
