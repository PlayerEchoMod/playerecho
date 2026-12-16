package io.github.noncontextual.playerecho.brain.perception;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShieldFeedbackTest {
    private static final int FOE = 7;

    private static Snapshot.EnemyView front() {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = FOE;
        e.crosshair = true;
        e.raising = true;
        e.raiseTicks = 20;
        e.facingDot = 1;
        e.dist = 2.5;
        e.viewDelay = 4;
        return e;
    }

    private static int swingThenSkippedHit(SnapshotBuilder b, Snapshot.EnemyView e) {
        b.swungNow = true;
        b.shieldFeedback(e, FOE, 100, true, true, 0, 1, "t");
        b.swungNow = false;
        b.shieldFeedback(e, FOE, 101, true, false, 0, 0, "t");
        b.shieldFeedback(e, FOE, 102, true, false, 0, 0, "t");
        b.shieldFeedback(e, FOE, 103, true, true, 9, 3, "t");
        return e.shieldLeaks;
    }

    @Test
    void hitInsideSkippedFramesStillCountsAsLeak() {
        SnapshotBuilder b = new SnapshotBuilder();
        assertEquals(1, swingThenSkippedHit(b, front()), "跳帧后仍看见红闪");
        assertEquals(2, swingThenSkippedHit(b, front()), "连续漏照样累加");
    }

    @Test
    void blockedHitClearsLeaksAndLogsTheJump() {
        SnapshotBuilder b = new SnapshotBuilder();
        List<String> lines = new ArrayList<>();
        SnapshotBuilder.shieldDebug = lines::add;
        try {
            assertEquals(1, swingThenSkippedHit(b, front()));
            // 盾挡没有伤害广播，等到观察窗口结束。
            Snapshot.EnemyView e = front();
            b.swungNow = true;
            b.shieldFeedback(e, FOE, 120, true, true, 0, 1, "t");
            b.swungNow = false;
            assertEquals(0, WorldTape.flashTicks(123, null));
            assertEquals(9, WorldTape.flashTicks(123, 122L));
            b.shieldFeedback(e, FOE, 123, true, true, 0, 3, "t");
            assertEquals(1, e.shieldLeaks);
            b.shieldFeedback(e, FOE, 128, true, true, 0, 5, "t");
            assertEquals(0, e.shieldLeaks);
        } finally {
            SnapshotBuilder.shieldDebug = null;
        }
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("leaks 1->0") && lines.get(0).contains("jump=5") && lines.get(0).contains("by=sword"), lines.get(0));
    }
}
