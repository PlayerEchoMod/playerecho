package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v3_contracts §1.3（M4）：命令层给出的指令参数——模式按命令与锚点种类分，停顿只来自听令与归队前的停顿 */
class CommandParamsTest {
    private static final Vec3 DEST = new Vec3(3, 64, 4);
    private final CommandLayer layer = new CommandLayer(0, new CommandLayer.Home(3, 0.5, 0.5, 60, 0), Rng.seeded(1));

    private CommandParams of(CommandLayer.Order o, OrderView.Anchor kind, OrderView.Station st, boolean hunting, boolean callout) {
        return layer.params(o, kind, st, hunting, callout, FormationKind.ENCIRCLE, 2.5);
    }

    private static CommandLayer.Order follow(boolean move) {
        return new CommandLayer.Order(CommandLayer.Mode.FOLLOW, DEST, move, move);
    }

    @Test
    void noOrderIsNone() {
        assertSame(CommandParams.NONE, of(null, OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false));
    }

    /** v3_contracts §7 第 3 条：有目标的 tick 命令照旧在、站着不走（交战是打的需要的事，不另给 ATTACK） */
    @Test
    void targetTicksKeepTheStandingCommandAndCarryTheAnchor() {
        for (CommandLayer.Mode m : new CommandLayer.Mode[]{CommandLayer.Mode.ENGAGE, CommandLayer.Mode.RETREAT}) {
            CommandParams p = of(new CommandLayer.Order(m, DEST, false, false), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false);
            assertEquals(CommandMode.WANDER, p.mode());
            assertEquals(DEST, p.anchor());
            assertFalse(p.paused());
            assertEquals(CommandMode.HOLD, of(new CommandLayer.Order(m, DEST, false, false), OrderView.Anchor.POINT, OrderView.Station.FORMATION, false, false).mode());
        }
    }

    /** 需要层说归队（Brain 换到执行命令那一 tick）：同锚点改成归队，停顿按归队前的停顿，听令停顿照留；没有锚点照旧 */
    @Test
    void needLayerRegroupRewritesTheTick() {
        CommandParams follow = of(follow(true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false);
        CommandParams r = follow.regroup(true);
        assertEquals(CommandMode.REGROUP, r.mode());
        assertEquals(DEST, r.anchor());
        assertTrue(r.paused());
        assertFalse(r.starting());
        assertFalse(follow.regroup(false).paused());
        assertTrue(of(follow(true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, true).regroup(false).paused(), "听令停顿照留");
        assertSame(CommandParams.NONE, CommandParams.NONE.regroup(true));
    }

    @Test
    void regroupPausesUntilItMoves() {
        CommandParams pause = of(new CommandLayer.Order(CommandLayer.Mode.REGROUP, DEST, false, false), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false);
        assertEquals(CommandMode.REGROUP, pause.mode());
        assertTrue(pause.paused(), "归队前的停顿");
        CommandParams walk = of(new CommandLayer.Order(CommandLayer.Mode.REGROUP, DEST, true, true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false);
        assertEquals(CommandMode.REGROUP, walk.mode());
        assertFalse(walk.paused());
    }

    @Test
    void travelModeFollowsTheAnchorKind() {
        assertEquals(CommandMode.FOLLOW, of(follow(true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false).mode());
        assertEquals(CommandMode.PATROL, of(follow(true), OrderView.Anchor.ROUTE, OrderView.Station.FORMATION, false, false).mode());
        for (OrderView.Anchor k : new OrderView.Anchor[]{OrderView.Anchor.POINT, OrderView.Anchor.SELF, OrderView.Anchor.LOCAL, OrderView.Anchor.SEARCH})
            assertEquals(CommandMode.MOVE_TO, of(follow(true), k, OrderView.Station.FORMATION, false, false).mode(), k.name());
        assertEquals(CommandMode.MOVE_TO, of(follow(true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, true, false).mode(), "追猎搜索点");
    }

    @Test
    void standingAtTheStationIsHoldOrWander() {
        assertEquals(CommandMode.HOLD, of(follow(false), OrderView.Anchor.POINT, OrderView.Station.FORMATION, false, false).mode());
        assertEquals(CommandMode.HOLD, of(follow(false), OrderView.Anchor.SELF, OrderView.Station.FORMATION, false, false).mode());
        assertEquals(CommandMode.WANDER, of(follow(false), OrderView.Anchor.POINT, OrderView.Station.WANDER, false, false).mode(), "自由活动");
        assertEquals(CommandMode.WANDER, of(follow(false), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false).mode(), "首领身边闲着");
        assertFalse(of(follow(false), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, false).paused(), "闲逛不是停顿");
    }

    @Test
    void calloutPausesAnyModeAndParamsCarryRadiusAndFormation() {
        CommandParams p = of(follow(true), OrderView.Anchor.LEADER, OrderView.Station.FORMATION, false, true);
        assertEquals(CommandMode.FOLLOW, p.mode());
        assertTrue(p.paused(), "听到喊话站住");
        assertEquals(2.5, p.radius());
        assertEquals("encircle", p.formation());
        assertFalse(p.starting());
    }
}
