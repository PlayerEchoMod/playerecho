package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LeaderCommandSnapshotTest {
    @AfterEach void reset() { LeaderArmy.clearAll(); OrderFixtures.reset(); }
    @Test void failedOrderRestoresTemporaryAttackRuntimePointsAndIdentity() {
        var army = LeaderArmy.nul(); var sq = army.squads[1];
        var point = new UnitOrders.Pt("minecraft:overworld", 1, 64, 2, 0);
        var fallback = new UnitOrders.Order("hold", point, null, 7);
        var temp = new UnitOrders.Temp("attack", 9, UUID.randomUUID(), "enemy", point, fallback);
        sq.state = new UnitOrders.State("passive", fallback, temp); sq.seq = 12;
        sq.wp = 3; sq.dir = -1; sq.stuck = 18; sq.unseen = 41; sq.paused = true;
        army.nextId = 99; army.lastAttack = temp.target(); army.lastAttackPlayer = true; army.lastAttackTick = 55;
        var points = army.pts("unit"); points.slot = point; points.travel = true; points.travelStart = 6;
        points.hold.put(point.world(), point);
        var identity = sq.identity; var state = sq.state;
        var snapshot = new LeaderArmy.CommandSnapshot(army, List.of(sq), null);
        army.order(null, List.of(sq), new UnitOrders.Order("follow", null, null, 0), 90);
        army.points.clear(); army.lastAttack = null; army.lastAttackPlayer = false; army.lastAttackTick = 101;
        snapshot.rollback();
        assertSame(state, sq.state); assertSame(temp, sq.state.temp()); assertEquals(identity, sq.identity);
        assertEquals(12, sq.seq); assertEquals(3, sq.wp); assertEquals(-1, sq.dir); assertEquals(18, sq.stuck);
        assertEquals(41, sq.unseen); assertTrue(sq.paused); assertEquals(99, army.nextId);
        assertEquals(temp.target(), army.lastAttack); assertTrue(army.lastAttackPlayer); assertEquals(55, army.lastAttackTick);
        var restored = army.points.get("unit"); assertTrue(restored.travel); assertSame(point, restored.slot);
        assertEquals(6, restored.travelStart); assertEquals(point, restored.hold.get(point.world()));
    }
}
