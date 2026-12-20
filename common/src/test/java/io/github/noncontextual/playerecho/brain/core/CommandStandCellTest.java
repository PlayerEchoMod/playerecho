package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 命令层走向跟随站格（docs/design/stand_cells.md「到不了」）：寻路器的「走不通」只算这一格的，上一格留下的不封新格 */
class CommandStandCellTest {
    private static final UUID L = new UUID(5, 5);
    private static final String W = "w";
    private static final CommandLayer.Leader LEADER = new CommandLayer.Leader(L, W, new Vec3(0.5, 64, 0.5), 0f);

    private static CommandLayer.Params cell(double x, double z) {
        return new CommandLayer.Params(0.8, 0, 0.3, true, new Vec3(x + 0.5, 64, z + 0.5), false);
    }

    @Test
    void staleGiveUpDoesNotBanTheNextCell() {
        CommandLayer c = new CommandLayer(0, new CommandLayer.Home(5, 0.4, 0.6, 60, 0), Rng.seeded(1));
        c.grounded(true);
        Vec3 self = new Vec3(20.5, 64, 0.5);
        // 第 0 tick 寻路器对上一格放弃过（returnBlocked 还亮着 3 tick / 原地等的证据一直亮），宿主换了一格又一格：都不封
        c.nav(false, true, false);
        for (long t = 0; t < 6; t++) {
            c.update(t, FormationKind.ENCIRCLE, L, LEADER, W, self, false, cell(t, 0));
            assertFalse(c.cellHome.cellStalled(), "stale give-up banned cell " + t);
        }
        // 寻路器为这一格重新搜过（证据灭了一次），再放弃：这才算这一格到不了
        c.nav(false, false, false);
        c.update(6, FormationKind.ENCIRCLE, L, LEADER, W, self, false, cell(5, 0));
        assertFalse(c.cellHome.cellStalled());
        c.nav(false, true, false);
        c.update(7, FormationKind.ENCIRCLE, L, LEADER, W, self, false, cell(5, 0));
        assertTrue(c.cellHome.cellStalled(), "a give-up for this cell must ban it");
    }

    /** 格换了不等于首领挪了：看到的首领速度按真首领算（原来宿主把首领换成格心，换格时首领「瞬移」、速度跳到 2 格 / tick，步态当成长途疾跑） */
    @Test
    void cellChangeIsNotLeaderMotion() {
        CommandLayer c = new CommandLayer(0, new CommandLayer.Home(5, 0.4, 0.6, 60, 0), Rng.seeded(3));
        c.grounded(true);
        Vec3 self = new Vec3(10.5, 64, 0.5);
        c.nav(false, false, false);
        for (long t = 0; t < 40; t++) c.update(t, FormationKind.ENCIRCLE, L, LEADER, W, self, false, cell(t % 2 == 0 ? 3 : 9, t % 3));
        assertEquals(0, c.leaderSpeed(), 1e-9, "cell hops read as leader speed");
    }

    @Test
    void noProgressStillBansWhenTheNavigatorNeverClears() {
        CommandLayer c = new CommandLayer(0, new CommandLayer.Home(5, 0.4, 0.6, 60, 0), Rng.seeded(2));
        c.grounded(true);
        Vec3 self = new Vec3(20.5, 64, 0.5);
        c.nav(false, true, false);
        boolean stalled = false;
        long t = 0;
        for (; t <= CellHome.CELL_GIVE_UP + 2 && !stalled; t++) {
            c.update(t, FormationKind.ENCIRCLE, L, LEADER, W, self, false, cell(3, 0));
            stalled = c.cellHome.cellStalled();
        }
        assertTrue(stalled, "no progress for CELL_GIVE_UP ticks must still ban");
        assertTrue(t >= CellHome.CELL_GIVE_UP, "banned too early at " + t);
    }
}
