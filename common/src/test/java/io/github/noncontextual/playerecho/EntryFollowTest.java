package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 到场跟随的判定（AC-CMD-46 单元，leader_commands §4.13） */
class EntryFollowTest {
    private static final UnitOrders.Pt AT = new UnitOrders.Pt("minecraft:overworld", 10, 64, 10, 0);
    private static final UnitOrders.Route ROUTE = new UnitOrders.Route("minecraft:overworld", true,
            List.of(AT, new UnitOrders.Pt("minecraft:overworld", 20, 64, 10, 0)));

    @AfterEach
    void restore() {
        OrderFixtures.reset();
        LeaderArmy.clearAll();
    }

    private static UnitOrders.State st(UnitOrders.Order o) {
        return new UnitOrders.State("active", o, null);
    }

    @Test
    void systemFallbackInRangeFollows() {
        // 系统退回的状态：无点自由活动、无点驻扎
        assertTrue(LeaderArmy.entryFollows(st(new UnitOrders.Order("free", null, null, 0)), 30, 40, 51.2));
        assertTrue(LeaderArmy.entryFollows(st(new UnitOrders.Order("hold", null, null, 0)), 0, 0, 51.2));
        // 圈边上算在圈内
        assertTrue(LeaderArmy.entryFollows(st(new UnitOrders.Order("free", null, null, 0)), 0, 51.2, 51.2));
    }

    @Test
    void outOfRangeOrNoRadiusKeepsCurrent() {
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("free", null, null, 0)), 0, 51.3, 51.2));
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("free", null, null, 0)), 0, 0, 0));
    }

    @Test
    void deliberateOrdersAndAttackWin() {
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("hold", AT, null, 3)), 0, 0, 51.2), "hold with a point is a leader order");
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("free", AT, null, 3)), 0, 0, 51.2), "free with a point is a leader order");
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("patrol", null, ROUTE, 3)), 0, 0, 51.2));
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("follow", null, null, 0)), 0, 0, 51.2), "already following");
        assertFalse(LeaderArmy.entryFollows(st(new UnitOrders.Order("follow", null, null, 0, 4)), 0, 0, 51.2), "follow squad 4");
        UnitOrders.Order free = new UnitOrders.Order("free", null, null, 0);
        UnitOrders.Temp attack = new UnitOrders.Temp("attack", 9, UUID.randomUUID(), "enemy", AT, free);
        assertFalse(LeaderArmy.entryFollows(new UnitOrders.State("active", free, attack), 0, 0, 51.2), "an attack in progress is a leader order");
    }

    @Test
    void followOrderIsTheLeaderAnchoredOption() {
        assertEquals("follow", LeaderArmy.followOrder());
    }

    @Test
    void standDownWritesTheFallbackTheRuleRecognises() {
        // standDown（C7）经 order() 分发后锚点编号 > 0、无点无路线；真卸任见 GameTest ac_cmd_46_*
        LeaderArmy a = LeaderArmy.nul();
        a.order(null, List.of(a.squads), new UnitOrders.Order("free", null, null, 0), 0);
        for (Squad sq : a.squads) assertTrue(sq.state.order().anchor() > 0 && LeaderArmy.fallback(sq.state.order()), sq.label() + " " + sq.state);
    }

    @Test
    void firstLeaderAfterLoadResumesOnlyLeftovers() {
        LeaderArmy a = LeaderArmy.nul();
        UUID lead = UUID.randomUUID();
        a.tickLeader(lead, 0);
        a.resume(null, 0);
        UnitOrders.Order free = new UnitOrders.Order("free", null, null, 0);
        a.order(null, List.of(a.squads), free, 1);
        UnitOrders.Order hold = new UnitOrders.Order("hold", AT, null, 5);
        a.squads[3].set(new UnitOrders.State("passive", hold, null));
        UnitOrders.Temp attack = new UnitOrders.Temp("attack", 9, UUID.randomUUID(), "enemy", AT, a.squads[4].state.order());
        a.squads[4].set(new UnitOrders.State("active", a.squads[4].state.order(), attack));
        int seq7 = a.squads[7].seq;
        // 开服以后没有在线首领满宽限期：不卸任，命令不动；只在刚好满的那一 tick 报一次（等首领输入的批次在这一刻中断）
        assertFalse(a.tickLeader(null, 10));
        assertTrue(a.tickLeader(null, LeaderArmy.GRACE), "exactly GRACE ticks after the last tick with a leader");
        assertFalse(a.tickLeader(null, LeaderArmy.GRACE + 1));
        assertTrue(a.leaderGone(LeaderArmy.GRACE) && !a.leaderGone(LeaderArmy.GRACE - 1));
        a.tickLeader(UUID.randomUUID(), 700);
        assertEquals(0, a.resume(null, 700), "a leader coming back in the same session resumes nothing");
        assertEquals("free", a.squads[7].state.order().type());
        assertEquals(seq7, a.squads[7].seq);
        // 读档后（本次开服还没有过首领）第一次有首领：之前留下的系统退回整军改回跟随
        a.hadLeader = false;
        a.tickLeader(null, 750);
        assertEquals(0, a.resume(null, 750), "no leader yet: nothing resumes");
        a.tickLeader(UUID.randomUUID(), 800);
        int changed = a.resume(null, 800);
        assertEquals(a.squads.length - 2, changed);
        assertEquals("follow", a.squads[7].state.order().type());
        assertTrue(a.squads[7].seq > seq7, "resume goes through order(): seq bumps so members hear it");
        assertEquals("passive", a.squads[3].state.stance());
        assertTrue(a.squads[3].state.order().same(hold), "explicit hold kept");
        assertTrue(a.squads[4].state.temp() != null, "attack kept");
        assertEquals(0, a.resume(null, 801), "only once per take-over");
        // 一直有领袖时卸任写下的状态（测试直接调 standDown 那种）不由 resume 改，留给到场跟随
        a.order(null, List.of(a.squads[7]), free, 802);
        a.tickLeader(lead, 803);
        assertEquals(0, a.resume(null, 803));
    }
}
