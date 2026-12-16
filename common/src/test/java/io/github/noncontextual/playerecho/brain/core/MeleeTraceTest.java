package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 磁带 M 行（docs/design/melee_trace.md §5）：手工快照输出的列数与顺序固定，离线脚本按 COLUMNS 校验 */
class MeleeTraceTest {
    @Test
    void columnsAndOrderWithTarget() {
        Snapshot s = new Snapshot();
        s.need = Need.FIGHT;
        s.self.attackProgress = 1f;
        s.self.sinceSwing = 13;
        s.self.onGround = false;
        s.self.vel = new Vec3(0.1, -0.25, 0);
        s.self.fallDistance = 0.5;
        s.self.sprinting = true;
        s.self.hurtTime = 4;
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = 77;
        t.visible = t.inReach = t.crosshair = true;
        t.reachDist = 2.5;
        t.dist = 3.25;
        t.hurtTime = 9;
        t.blocking = true;
        t.viewDelay = 2;
        s.targets.add(t);
        s.report.attack = Snapshot.Outcome.EXECUTED;
        String row = MeleeTrace.row(100, 42, s, "critTiming", 103, true, "critTiming", "engage", "footwork", "crit");
        assertEquals("M,100,42,FIGHT,critTiming,3,1,1.000,13,0,-0.250,0.500,1,0,4,77,1,1,1,0,2.500,3.250,9,1,2,EXECUTED,critTiming,engage,footwork,crit", row);
        assertEquals(MeleeTrace.COLUMNS, row.split(",", -1).length);
    }

    @Test
    void noTargetNoSlotWritesPlaceholders() {
        Snapshot s = new Snapshot();
        String row = MeleeTrace.row(5, 1, s, null, 9, false, "-", "?", "-", null);
        String[] f = row.split(",", -1);
        assertEquals(MeleeTrace.COLUMNS, f.length);
        assertEquals("-", f[4]);
        assertEquals("NA", f[5], "没有运行中的候选时 due 为 NA");
        assertEquals("-1", f[15]);
        for (int i = 16; i <= 24; i++) assertEquals("NA", f[i], "无目标时目标字段 " + i);
        assertEquals("NONE", f[25]);
        assertEquals("?", f[27]);
        assertEquals("-", f[29]);
    }

    @Test
    void noPlanAndNanReachDist() {
        Snapshot s = new Snapshot();
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.id = 3;
        s.targets.add(t);
        String[] f = MeleeTrace.row(5, 1, s, "plainHit", IntentOwner.NO_PLAN, false, "-", "-", "-", null).split(",", -1);
        assertEquals(MeleeTrace.COLUMNS, f.length);
        assertEquals("NA", f[5]);
        assertEquals("NA", f[20], "看不见时 reachDist 为 NaN，写 NA");
    }
}
