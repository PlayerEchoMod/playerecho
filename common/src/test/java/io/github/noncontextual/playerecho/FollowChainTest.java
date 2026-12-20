package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 跟随第 N 队的成环检测、目标变空回退、持久化与合并目标（leader_commands §2.1、§4.1；AC-CMD-40 ②⑥、AC-CMD-39 ⑥ 的单元部分） */
class FollowChainTest {
    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
    }

    private static int[] chain(int... pairs) {
        int[] f = new int[Squad.COUNT];
        for (int i = 0; i < pairs.length; i += 2) f[pairs[i]] = pairs[i + 1];
        return f;
    }

    @Test
    void cycle() {
        // B(2) 跟随 A(1)、C(3) 跟随 B：A 跟随 C 成环（间接），A 跟随 B 成环（直接）
        int[] f = chain(2, 1, 3, 2);
        assertTrue(Squad.cycle(f, 1, 3));
        assertTrue(Squad.cycle(f, 1, 2));
        // 自环
        assertTrue(Squad.cycle(f, 5, 5));
        // 链 A→B→我：A(1) 跟随 B(2)、B 跟随我，允许
        int[] g = chain();
        assertFalse(Squad.cycle(g, 1, 2));
        g[1] = 2;
        assertFalse(Squad.cycle(g, 4, 1));
        // 池跟随编队：未编队·士兵(28) 跟随 1，1 再跟随 28 不可能（28 不是第 1–27 队），1 跟随 3 允许
        int[] h = chain(Squad.POOL_SOLDIER, 1);
        assertFalse(Squad.cycle(h, 1, 3));
    }

    @Test
    void mergeTarget() {
        int slicee = Squad.personPool("slicee");
        assertEquals(5, Squad.mergeTarget(List.of(slicee, 5)));
        assertEquals(5, Squad.mergeTarget(List.of(Squad.POOL_SOLDIER, Squad.POOL_GENERAL, Squad.POOL_COMMANDER, slicee, 5)));
        assertEquals(3, Squad.mergeTarget(List.of(Squad.POOL_SOLDIER, 3, 9)));
        assertEquals(2, Squad.mergeTarget(List.of(27, 2, 14)));
        assertEquals(-1, Squad.mergeTarget(List.of(Squad.POOL_SOLDIER, slicee)));
    }

    @Test
    void emptyTargetRevertsToFollowMe() {
        LeaderArmy a = LeaderArmy.of("null");
        a.join("s1", 1);
        a.squads[2].set(new UnitOrders.State("passive", new UnitOrders.Order("follow", null, null, 0, 1), null));
        a.squads[Squad.POOL_SOLDIER].set(new UnitOrders.State("active", new UnitOrders.Order("follow", null, null, 0, 1), null));
        assertEquals(1, a.squads[2].following());
        int seq = a.squads[2].seq;
        a.followCheck();
        assertEquals(1, a.squads[2].following(), "target still has a member");
        a.forget("s1");
        assertEquals(0, a.squads[2].following());
        assertEquals("follow", a.squads[2].state.order().type());
        assertEquals("passive", a.squads[2].state.stance(), "stance kept");
        assertEquals(seq + 1, a.squads[2].seq);
        assertEquals(0, a.squads[Squad.POOL_SOLDIER].following());
    }

    @Test
    void attackFallbackFollowingRevertsToo() {
        LeaderArmy a = LeaderArmy.of("null");
        UnitOrders.Order f = new UnitOrders.Order("follow", null, null, 0, 4);
        a.squads[6].set(new UnitOrders.State("active", f, new UnitOrders.Temp("attack", 1, java.util.UUID.randomUUID(), "x", null, f)));
        a.followCheck();
        assertEquals(0, a.squads[6].following());
        assertEquals(0, a.squads[6].state.temp().fallback().squad());
        assertEquals(0, a.squads[6].state.order().squad());
    }

    @Test
    void persistence() {
        LeaderArmy a = LeaderArmy.of("null");
        a.join("s1", 3);
        a.squads[5].set(new UnitOrders.State("active", new UnitOrders.Order("follow", null, null, 0, 3), null));
        String saved = a.file.json().toString();
        assertTrue(saved.contains("\"squad\":3"), saved);
        LeaderArmy.clearAll();
        LeaderArmy b = LeaderArmy.of("null");
        b.file.read(JsonParser.parseString(saved).getAsJsonObject());
        assertEquals(3, b.squads[5].following());
        assertEquals(saved, b.file.json().toString());
        // 不是领袖锚点的指令不带跟随目标；超出 1–27 的丢掉
        UnitOrders.Order bad = Squad.readOrder(JsonParser.parseString("{\"type\":\"follow\",\"squad\":40}"));
        assertEquals(0, bad.squad());
        // 同一目标 same；不同目标 / 跟随我 不 same
        assertTrue(new UnitOrders.Order("follow", null, null, 0, 3).same(new UnitOrders.Order("follow", null, null, 9, 3)));
        assertFalse(new UnitOrders.Order("follow", null, null, 0, 3).same(new UnitOrders.Order("follow", null, null, 0, 0)));
    }
}
