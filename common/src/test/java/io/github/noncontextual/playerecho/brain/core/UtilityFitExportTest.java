package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UtilityFitExportTest {
    private static final SituationTags.Context CTX = new SituationTags.Context(8, 6, 4, 600);
    private static final String PREFIX = "UT1206-FIT ";

    @Test
    void exportsTheRuntimeScoreForAllSixAlternatives() throws Exception {
        var export = new UtilityFitExport();
        Snapshot s = snapshot(100, false, 20, false, true);
        var row = export.sample("fixture", s, CTX, null, null, Need.SUPPLY);
        assertEquals(Need.values().length, row.alternatives().size());
        var layer = new NeedLayer();
        layer.update(s, CTX, null, s.tick);
        for (Need need : Need.values()) {
            var value = row.alternatives().get(need.key());
            double runtime = s.needUrgency[need.ordinal()];
            if (runtime == Double.NEGATIVE_INFINITY) assertNull(value);
            else assertEquals(runtime, value.baseline());
        }
        assertEquals(1.50, row.alternatives().get("supply").baseline(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> export.sample("fixture", s, CTX, null, null, Need.HEAL));
    }

    @Test
    void emitsSyntheticBoutsForTheFittingSmokeTest() throws Exception {
        var export = new UtilityFitExport();
        System.out.println(PREFIX + export.headerJson());
        for (int i = 0; i < 10; i++) {
            String bout = "synthetic-" + i;
            sample(export, bout, snapshot(0, true, 20, false, false), i % 4 == 0 ? Need.IDLE : Need.FIGHT);
            sample(export, bout, snapshot(20, false, 20, true, false), Need.COMMAND);
            sample(export, bout, snapshot(40, true, 5, false, false), i % 2 == 0 ? Need.AVOID : Need.HEAL);
            sample(export, bout, snapshot(60, false, 20, false, true), Need.SUPPLY);
            sample(export, bout, snapshot(80, false, 20, false, false), Need.IDLE);
        }
    }

    private static void sample(UtilityFitExport export, String bout, Snapshot s, Need choice) {
        System.out.println(PREFIX + export.json(export.sample(bout, s, CTX, null, null, choice)));
    }

    private static Snapshot snapshot(long tick, boolean target, float hp, boolean command, boolean supply) {
        var s = new Snapshot();
        s.tick = tick;
        s.self.hp = hp;
        s.self.onGround = true;
        s.commandMove = command;
        if (target) {
            var enemy = new Snapshot.EnemyView();
            enemy.visible = true;
            enemy.inReach = true;
            s.targets.add(enemy);
            s.needValue[Need.FIGHT.ordinal()] = hp < 6 ? -15 : -5;
            s.needValue[Need.AVOID.ordinal()] = s.needValue[Need.HEAL.ordinal()] = -10;
            s.needValue[Need.SUPPLY.ordinal()] = -20;
        }
        if (supply) {
            s.restock.working = true;
            s.inv.invisibilityInv = 16;
        }
        return s;
    }
}
