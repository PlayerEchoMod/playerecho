package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.brain.control.route.Reservations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AG1128 R2（S-T1 / S-T4）：停服清理的顺序点是 LeaderArmy.serverStopped（NullArmy.clear 调；NullArmy 在普通 JUnit 下初始化不起来，这里直接调它）。改前 WorldState 的 STOPPED 先丢军队表，NullArmy.clear 里松开各军引用的循环遍历的是空表；
 * 预约（落点 / 补缝 / 锤兵落点）停服不清，下一局 tick 从 0 起时 Hold.live 的 now − tick ≤ ttl 恒真，上一局的占用一直挡着
 */
class StopOrderTest {
    @AfterEach
    void reset() {
        LeaderArmy.clearAll();
        Reservations.get().clearAll();
    }

    @Test
    void stopDetachesArmiesThenDropsThem() {
        LeaderArmy a = LeaderArmy.of("gt_stop_order");
        a.carriers.add(null);
        LeaderArmy.serverStopped();
        assertTrue(a.carriers.isEmpty(), "the army let go of its carriers before the table was dropped");
        assertTrue(LeaderArmy.all().isEmpty(), "the army table is dropped by the same stop step");
    }

    @Test
    void reservationsFromTheLastServerDoNotSurviveATickRestart() {
        var r = Reservations.get();
        UUID soldier = UUID.randomUUID();
        var landing = Reservations.Resource.of(Reservations.Kind.LANDING, "minecraft:overworld", 10, 64, 10);
        var deck = Reservations.Resource.of(Reservations.Kind.DECK, "minecraft:overworld", 11, 64, 10);
        var lift = Reservations.Resource.of(Reservations.Kind.LIFT, "minecraft:overworld", 12, 70, 10);
        for (var res : new Reservations.Resource[]{landing, deck, lift}) assertTrue(r.reserve(res, soldier, 50_000, 40));
        assertNotNull(r.holder(landing, 5), "control: without the stop step the old hold reads as live at the next server's tick 5");
        LeaderArmy.serverStopped();
        for (var res : new Reservations.Resource[]{landing, deck, lift}) assertNull(r.holder(res, 5), res.kind() + " survived the stop");
        assertEquals(true, r.reserve(landing, UUID.randomUUID(), 5, 40), "another soldier can take the landing in the new session");
    }
}
