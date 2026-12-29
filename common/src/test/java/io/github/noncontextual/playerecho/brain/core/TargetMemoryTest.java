package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 4c 目标记忆与听觉（docs/SKILLS.md §3.8.2–§3.8.3）：AC-4C-6..8 */
class TargetMemoryTest {
    private static final TargetMemory.Params M = new TargetMemory.Params(10, 120, 3, 1.5);
    private static final Hearing.Params H = new Hearing.Params(0.02, 0.1, 6, 0.8, 0.3, 0.25);

    /** AC-4C-6：估计位置 = 最后看见的位置按当时速度外推，最多 10 tick；听到时换成听到的位置、没有速度 */
    @Test
    void beliefExtrapolatesAtMostTenTicksThenHolds() {
        TargetMemory m = new TargetMemory(M);
        m.track(7);
        m.saw(100, new Vec3(0, 0, 0), new Vec3(0.3, 0, 0));
        m.unseen();
        assertEquals(1.5, m.belief(105).x(), 1e-9);
        assertEquals(3.0, m.belief(110).x(), 1e-9);
        assertEquals(3.0, m.belief(200).x(), 1e-9, "外推到 10 tick 为止");
        m.heard(150, new Vec3(5, 0, 5));
        assertEquals(new Vec3(5, 0, 5), m.belief(170), "听到的位置没有速度");
        m.track(8);
        assertFalse(m.known(), "换目标清空");
    }

    @Test void aGlancedTargetIsKnownButNotInViewAndIsNeverSearchedFor() {
        var m = new TargetMemory(M);
        m.track(7);
        for (int t = 0; t < 400; t++) {
            // 绕着我转，一直在画面外
            Vec3 at = new Vec3(2 * Math.cos(t * 0.15), 0, 2 * Math.sin(t * 0.15));
            m.glanced(t, at, Vec3.ZERO, Double.NEGATIVE_INFINITY);
            m.arrive(t, Vec3.ZERO);
            assertFalse(m.seen());
            assertTrue(m.tracked(t));
            assertFalse(m.arrived());
            assertFalse(m.lost(t, Rng.seeded(t), false, false));
            assertEquals(0, m.belief(t).sub(at).length(), 1e-9);
        }
        assertFalse(m.tracked(400));
    }

    @Test void descendingFixStopsAtObservedFloorWithoutHidingLowerTargets() {
        var m = new TargetMemory(M);
        m.track(7);
        m.saw(100, new Vec3(-1, 66, 0), new Vec3(.1, -1.5, 0), 64);
        m.unseen();
        assertEquals(64.5, m.belief(101).y());
        assertEquals(new Vec3(0, 64, 0), m.belief(170));
        m.arrive(170, new Vec3(0, 64, 0));
        assertTrue(m.arrived());
        m.saw(171, new Vec3(0, 61, 0), Vec3.ZERO, 64);
        m.unseen();
        assertEquals(61, m.belief(181).y());
        assertFalse(m.arrivedAt(181, new Vec3(0, 64, 0)));
    }

    @Test
    void forgettingIsAHazardRate() {
        assertEquals(Math.pow(1 - 1 / M.forgetMean(), 41), retainedAfter41Ticks(1, false), 0.02);
        assertEquals(Math.pow(1 - M.searchHazard() / M.forgetMean(), 41), retainedAfter41Ticks(1, true), 0.02);
    }

    @Test
    void forgettingIsIndependentOfDecisionRate() {
        assertEquals(Math.pow(1 - 1 / M.forgetMean(), 41), retainedAfter41Ticks(4, false), 0.02);
    }

    private static double retainedAfter41Ticks(int step, boolean atFix) {
        Rng rng = Rng.seeded(11);
        int kept = 0;
        for (int i = 0; i < 4000; i++) {
            var m = new TargetMemory(M);
            m.track(7);
            m.saw(0, Vec3.ZERO, Vec3.ZERO);
            m.unseen();
            if (atFix) m.arrive(1, Vec3.ZERO);
            for (int tick = 1; tick <= 41; tick += step) {
                if (m.lost(tick, rng, false, m.arrived())) break;
                m.searched(tick);
                if (tick == 41) kept++;
            }
        }
        return kept / 4000.0;
    }

    @Test
    void namedTargetIsHeldWhileSelfAcquiredStillDecays() {
        var m = new TargetMemory(new TargetMemory.Params(10, 1, 3, 1.5, 20));
        var rng = Rng.seeded(21);
        m.track(7);
        assertTrue(m.lost(1, rng, true, false), "点名本身不给位置");
        m.saw(100, Vec3.ZERO, Vec3.ZERO);
        m.unseen();
        assertFalse(m.lost(119, rng, false, false));
        assertTrue(m.lost(120, rng, false, false));
        assertFalse(m.lost(120, rng, true, false));
    }

    /** AC-4C-8：听觉只给大致位置：误差随距离变大，从不给精确坐标；响度不够听不到 */
    @Test
    void hearingGivesBearingWithErrorGrowingWithDistance() {
        Rng rng = Rng.seeded(9);
        double[] med = new double[2];
        int k = 0;
        for (double d : new double[]{4, 12}) {
            List<Double> err = new ArrayList<>();
            int exact = 0;
            for (int i = 0; i < 4000; i++) {
                // 声源在正右方（yaw 180 面朝 −z，右手边 = −x），前后镜像不改变方位
                Hearing.Sound s = new Hearing.Sound(0, 1, -d, 1.6, 0, 1f, 16f);
                Hearing.Heard h = Hearing.perceive(s, new Vec3(0, 1.6, 0), 180f, 2, H, rng);
                if (h == null) continue;
                assertEquals(3, h.due(), "送达 = 下一 tick + 判断性反应");
                double e = Math.hypot(h.at().x() + d, h.at().z());
                if (e < 1e-6) exact++;
                err.add(e);
            }
            Collections.sort(err);
            med[k++] = err.get(err.size() / 2);
            assertEquals(0, exact, "从不给精确坐标");
        }
        assertTrue(med[1] > 2 * med[0], "12 格外的位置误差（" + med[1] + "）大于 4 格（" + med[0] + "）的两倍");
        assertNull(Hearing.perceive(new Hearing.Sound(0, 1, 15, 1.6, 0, 0.15f, 16f), new Vec3(0, 1.6, 0), 0f, 2, H, rng),
                "15 格外的脚步（音量 0.15）听不到");
    }

    /** 0.6.0 一审 #11：听到的高度也有误差（立体声没有高低线索） */
    @Test
    void hearingElevationIsUncertain() {
        Rng rng = Rng.seeded(12);
        int exact = 0, n = 0;
        for (int i = 0; i < 2000; i++) {
            Hearing.Heard h = Hearing.perceive(new Hearing.Sound(0, 1, -4, 5.6, 0, 1f, 16f), new Vec3(0, 1.6, 0), 180f, 2, H, rng);
            if (h == null) continue;
            n++;
            if (Math.abs(h.at().y() - 5.6) < 1e-6) exact++;
        }
        assertTrue(n > 1000);
        assertEquals(0, exact, "高度从不精确");
    }

    @Test
    void jumpingBesideTheRimDoesNotLeaveArrivalLatchedOnThePitFloor() {
        TargetMemory m = new TargetMemory(M);
        m.track(1);
        m.saw(0, new Vec3(38.4, 4, 40.5), Vec3.ZERO);
        m.unseen();
        m.arrive(1, new Vec3(39.5, 1.8, 40.4));
        assertTrue(m.arrived());
        m.arrive(2, new Vec3(39.5, 1, 40.4));
        assertFalse(m.arrived());
    }

    /** BF1128 #4：到没到估计位置按三维：同层、上下 1–2 格到了；坑底正上方 3 格、正下方 2 格不算到 */
    @Test
    void arrivalNeedsTheBodyNearEyeHeight() {
        for (double[] c : new double[][]{{0, 1}, {1, 1}, {-1, 1}, {2, 1}, {3, 0}, {-2, 0}}) {
            TargetMemory m = new TargetMemory(M);
            m.track(1);
            m.saw(0, new Vec3(0.7, c[0], 0), Vec3.ZERO);
            m.unseen();
            m.arrive(1, Vec3.ZERO);
            assertEquals(c[1] > 0, m.arrived(), "target " + c[0] + " above");
        }
    }

    @Test
    void recentLossOfSightStillOrientsEvenAfterArrival() {
        TargetMemory m = new TargetMemory(new TargetMemory.Params(10, 120, 3, 2.0, 40));
        m.track(7);
        m.saw(100, new Vec3(0, 0, -1), Vec3.ZERO);
        m.unseen();
        m.arrive(101, new Vec3(0, 0, 0));
        assertTrue(m.arrived());
        Snapshot s = new Snapshot();
        s.tick = 101;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 0;
        s.self.pitch = 0;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 7;
        e.pos = new Vec3(0, 0, -1);
        s.targets.add(e);
        assertNotNull(m.orientPoint(s, 60, 45), "刚失视即使已到达也应立刻返回记忆点回头");
        s.self.yaw = 180; // turned to look at -Z, still unseen -> mark checked
        assertNull(m.orientPoint(s, 60, 45), "旧坐标已在屏内且无人应标记已检查");
        assertTrue(m.checked());
        s.self.yaw = 0; // turning away during sweep must not snap back to empty old spot
        assertNull(m.orientPoint(s, 60, 45), "已确认无人的旧坐标不再反复拉回头死盯");
        s.tick = 150;
        assertNull(m.orientPoint(s, 60, 45), "超过近期窗口后交回到达扫视");
    }

    /** F32 回归：确认旧天空点无人后平视，先扫两侧再查身后。 */
    @Test
    void checkedSkySpotSweepsLevelAndWidensBehind() {
        TargetMemory m = new TargetMemory(M);
        m.track(9);
        m.saw(10, new Vec3(0, 6, 4), Vec3.ZERO);
        m.unseen();
        Snapshot s = new Snapshot();
        s.tick = 11;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 0;
        s.self.pitch = -50;
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.id = 9;
        e.pos = new Vec3(0, 6, 4);
        s.targets.add(e);
        assertNull(m.orientPoint(s, 60, 45));
        assertTrue(m.checked(), "抬头看过旧天空点无人应标记 checked");
        assertEquals(85, m.lookYaw(12, 0, 10, 50), 1e-6);
        assertEquals(0, m.searchPitch(true, 45), "checked 后不再继续抬头看空天");
        assertEquals(-95, m.lookYaw(22, 0, 10, 50), 1e-6);
        assertEquals(155, m.lookYaw(32, 0, 10, 50), 1e-6, "第 3 拍起扩大偏航扫身后盲区");
        assertEquals(0, m.searchPitch(true, 45), "扩大扫视保持平视");
    }

    @Test
    void nearbyCuesKeepSweepTimingButDistantCueRestartsSearch() {
        var m = new TargetMemory(M);
        m.track(7);
        m.heard(0, new Vec3(-1.25, 0, 0));
        m.arrive(0, Vec3.ZERO);
        assertTrue(m.arrived());
        assertEquals(100, m.lookYaw(0, 0, 10, 100));
        Vec3 near = new Vec3(1.25, 0, 0);
        m.heard(5, near);
        assertEquals(near, m.belief(5));
        assertFalse(m.lookDue(5));
        m.arrive(5, Vec3.ZERO);
        assertEquals(-95, m.lookYaw(10, 0, 10, 35));
        m.heard(15, Vec3.ZERO);
        assertEquals(155, m.lookYaw(20, 0, 10, 35));
        m.heard(21, new Vec3(0, 0, 2.51));
        assertFalse(m.arrived());
        assertTrue(m.lookDue(21));
        assertEquals(85, Math.abs(m.lookYaw(21, 0, 10, 35)));
    }

    @Test
    void heardHitBreaksNearbySweepImmediately() {
        var m = new TargetMemory(M);
        m.track(7);
        m.heard(0, new Vec3(-1.0, 0, 0));
        m.arrive(0, Vec3.ZERO);
        assertTrue(m.arrived());
        assertEquals(100, m.lookYaw(0, 0, 20, 100));
        assertFalse(m.lookDue(5));
        m.holdOrientation(new Vec3(10, 0, 0), 25, 40);
        assertTrue(m.orienting(5));

        Vec3 hitAt = new Vec3(0.7, 0, 0);
        m.heardHit(5, hitAt);
        assertEquals(hitAt, m.belief(5));
        assertFalse(m.arrived());
        assertFalse(m.orienting(5));
        assertTrue(m.lookDue(5), "挨打应立刻打断旧扫视，不再等 lookHold 结束");
    }

    @Test
    void namedSearchExpiresOnlyOnCommitAndCanReacquire() {
        var policy = new SimpleTargetPolicy(20);
        var hunt = new SimpleTargetPolicy.Choice(7, SimpleTargetPolicy.Source.EXPLICIT);
        var m = new TargetMemory(M);
        var rng = Rng.seeded(1);
        policy.commit(100, hunt, m);
        m.saw(100, Vec3.ZERO, Vec3.ZERO);
        m.unseen();
        for (int t = 101; t < 220; t++) {
            if (t % 10 == 0) m.heard(t, Vec3.ZERO);
            m.arrive(t, Vec3.ZERO);
            assertTrue(m.arrived());
            assertFalse(m.lost(t, rng, true, m.arrived()));
            m.searched(t);
        }
        assertFalse(policy.hunt(7, false, true, () -> m.lost(220, rng, true, m.arrived())));
        assertTrue(m.known(), "试算不清记忆");
        policy.commit(220, new SimpleTargetPolicy.Choice(-1, SimpleTargetPolicy.Source.NONE), m);
        assertFalse(m.known());
        assertFalse(m.arrived());
        assertFalse(policy.hunt(7, false, true, () -> fail("没有新线索")));
        assertTrue(policy.hunt(7, true, true, () -> fail("新线索无需试算旧记忆")));
        policy.commit(230, hunt, m);
        m.heard(230, Vec3.ZERO);
        assertFalse(m.lost(231, rng, true, false));
        assertTrue(m.known());
    }

    @Test
    void oldPointOneBlockBelowSweepsLevelAfterInspection() {
        var m = new TargetMemory(new TargetMemory.Params(10, 200, 1.5, 1.5, 100));
        var s = new Snapshot();
        var e = new Snapshot.EnemyView();
        e.id = 7;
        e.pos = new Vec3(-0.31, -1, -0.31);
        s.targets.add(e);
        s.self.eye = new Vec3(0, 1.62, 0);
        m.track(e.id);
        m.saw(0, e.pos, Vec3.ZERO);
        m.unseen();
        m.arrive(1, Vec3.ZERO);
        assertTrue(m.arrived());
        s.tick = 1;
        s.self.yaw = 135;
        s.self.pitch = 66;
        assertNull(m.orientation(s, 60, 45));
        assertTrue(m.checked());
        s.self.pitch = 0;
        for (s.tick = 2; s.tick < 120; s.tick += 10) {
            s.self.yaw = (float) m.lookYaw(s.tick, 135, 10, 50);
            assertEquals(0, m.searchPitch(m.belief(s.tick).y() > 0, 45));
            assertNull(m.orientation(s, 60, 45), "扫视时不应重新盯住脚下旧点");
        }
    }

    @Test
    void clearingThreatPositionPreservesRecognitionUntilRetarget() {
        var m = new TargetMemory(M);
        m.track(7);
        m.sawMace(100);
        m.saw(100, Vec3.ZERO, Vec3.ZERO);
        m.clearPosition();
        assertFalse(m.known());
        assertTrue(m.remembersMace());
        assertFalse(m.stale(220));
        m.track(8);
        assertFalse(m.remembersMace());
        assertTrue(m.stale(220));
    }

    /** 没见过他的锤：展翅扑下来、快到了才换回胸甲，照样当他有；落了地就不算 */
    @Test
    void aManWhoSwoopsDownIsTakenToHaveAMace() {
        var m = new TargetMemory(M);
        m.track(7);
        var v = new Snapshot.ThreatView();
        v.id = 7;
        v.visible = v.gliding = true;
        v.mainHandClass = "other";
        for (int t = 0; t < 12; t++) {
            v.pos = new Vec3(0, 100 - 1.7 * t, 0);
            v.vel = v.vel3 = new Vec3(0, -1.7, 0);
            v.gliding = t < 6;
            m.descent(v, 100 + t);
            assertTrue(m.mayMace());
            assertFalse(m.remembersMace());
        }
        v.onGround = true;
        m.descent(v, 112);
        assertFalse(m.mayMace());
    }

    @Test
    void rejectedHuntCannotReplaceOrExpireCurrentMemory() {
        var policy = new SimpleTargetPolicy(20);
        var m = new TargetMemory(M);
        policy.commit(1, new SimpleTargetPolicy.Choice(7, SimpleTargetPolicy.Source.EXPLICIT), m);
        m.saw(1, new Vec3(4, 5, 6), Vec3.ZERO);
        assertFalse(policy.hunt(8, true, false, () -> fail("rejected candidate rolled memory")));
        assertFalse(policy.hunt(7, false, false, () -> fail("rejected retention rolled memory")));
        assertTrue(policy.hunt(7, false, true, () -> false));
        assertFalse(policy.hunt(8, false, true, () -> false));
        assertEquals(7, policy.current());
        assertEquals(7, m.id());
        assertTrue(m.seen());
        assertEquals(new Vec3(4, 5, 6), m.belief(200));
        assertTrue(m.lost(200, Rng.seeded(1), true, false));
        assertTrue(m.known(), "candidate check is read-only");
    }

    @Test
    void retargetAndDropClearOrientationAndBossTrackingIsNotSight() {
        var policy = new SimpleTargetPolicy(20);
        var m = new TargetMemory(M);
        for (int id : new int[]{7, 8, -1}) {
            policy.commit(10, new SimpleTargetPolicy.Choice(id, id < 0 ? SimpleTargetPolicy.Source.NONE : SimpleTargetPolicy.Source.EXPLICIT), m);
            assertFalse(m.orienting(11));
            assertFalse(m.known());
            if (id < 0) break;
            m.bossLock(10, Vec3.ZERO);
            assertFalse(m.seen());
            assertEquals(Vec3.ZERO, m.belief(11));
            m.holdOrientation(new Vec3(id, 0, 0), 20, 40);
            policy.commit(11, new SimpleTargetPolicy.Choice(id, SimpleTargetPolicy.Source.RETAINED), m);
            assertTrue(m.orienting(11));
        }
    }

    @Test
    void findingTheAttackerReleasesOnlyItsOwnSearchDirection() {
        var m = new TargetMemory(M);
        var s = new Snapshot();
        s.self.eye = new Vec3(0, 1.62, 0);
        var attacker = new Snapshot.EnemyView();
        attacker.id = 7;
        s.targets.add(attacker);
        var behind = new Vec3(0, 0, -2);
        m.track(attacker.id);
        m.heard(10, behind);
        s.tick = 10;
        var look = m.orientation(s, 60, 45);
        assertNotNull(look);
        m.holdOrientation(look, 20, 30);
        m.saw(11, new Vec3(1, 0, 2), Vec3.ZERO);
        s.tick = 11;
        assertFalse(m.orienting(s.tick));
        assertNull(m.orientation(s, 60, 45));
        m.unseen();
        s.tick = 12;
        assertNull(m.orientation(s, 60, 45), "失视后旧方向也不能复活");
    }

    @Test
    void aHeldCueIsReleasedOnlyForItsSource() {
        for (int source : new int[]{7, 8, -1}) {
            var m = new TargetMemory(M);
            m.track(7);
            var s = new Snapshot();
            s.self.eye = new Vec3(0, 1.62, 0);
            s.searchCues.add(new Snapshot.SearchCue(new Vec3(0, 0, -2), source));
            var look = m.orientation(s, 60, 45);
            assertNotNull(look);
            m.holdOrientation(look, 10, 20);
            s.searchCues.clear();
            m.saw(1, Vec3.ZERO, Vec3.ZERO);
            s.tick = 1;
            assertEquals(source == 7 ? null : look, m.orientation(s, 60, 45));
        }
    }

    @Test void onlyVisibleFlightOfTheTrackedEnemyGivesOneSearchFix() {
        var m = new TargetMemory(M);
        m.track(7);
        Vec3 at = new Vec3(3, 66, 0), v = new Vec3(1.2, 0.9, 0);
        m.pearl(10, 7, 21, false, at, v, 64);
        m.pearl(10, 8, 21, true, at, v, 64);
        assertFalse(m.known());
        m.saw(11, at, Vec3.ZERO);
        m.pearl(11, 7, 21, true, at, v, 64);
        m.saw(12, at, Vec3.ZERO);
        assertEquals(at, m.belief(12));
        m.unseen();
        var search = m.belief(13);
        assertFalse(m.seen());
        assertTrue(search.x() > 48);
        assertEquals(64, search.y());
        assertEquals(0, search.z());
        m.pearl(14, 7, 21, true, at, v.scale(-1), 64);
        assertEquals(search, m.belief(14));
        m.pearl(15, 7, 22, true, at, new Vec3(0, 0.9, 1.2), 64);
        assertTrue(m.belief(15).z() > 40);
        assertFalse(m.seen());
        m.track(8);
        assertFalse(m.known());
    }

    @Test void inspectedWindBurstIsNotReorientedRepeatedly() {
        var m = new TargetMemory(M);
        m.track(7);
        var s = new Snapshot();
        s.tick = 100;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 0;
        s.self.pitch = 0;
        Vec3 burst = new Vec3(0, 0, -6);
        s.searchCues.add(new Snapshot.SearchCue(burst, -1));
        Vec3 look = m.orientation(s, 60, 45);
        assertNotNull(look, "首次收到身后风弹线索应回头看");
        m.holdOrientation(look, 110, 115);
        // 转头看向风弹上方
        s.tick = 105;
        s.self.yaw = 180;
        s.self.pitch = -50;
        assertEquals(look, m.orientation(s, 60, 45));
        // 结束后转回原方向，旧风弹不能再把头拽回去
        s.tick = 120;
        s.self.yaw = 0;
        s.self.pitch = 0;
        assertNull(m.orientation(s, 60, 45), "已看过的风弹线索不应反复拉回头");
    }

    /** 绕到背后的目标：它最后的位置压过附近的风弹，不被一声风弹拉走 */
    @Test void lostTargetBeatsANearerWindBurst() {
        var m = new TargetMemory(M);
        m.track(7);
        m.saw(100, new Vec3(0, 0, 4), Vec3.ZERO);
        m.unseen();
        var s = new Snapshot();
        s.tick = 101;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 180;
        s.self.pitch = 0;
        var e = new Snapshot.EnemyView();
        e.id = 7;
        e.pos = new Vec3(0, 0, 4);
        s.targets.add(e);
        s.searchCues.add(new Snapshot.SearchCue(new Vec3(3, 0, 0), -1));
        Vec3 look = m.orientPoint(s, 60, 45);
        assertNotNull(look);
        assertEquals(4, look.z(), 1e-9, "看目标最后的位置（+Z 身后），不看更近的风弹（+X）");
    }

    /** 正在打一个看得见的目标：别处的风弹不把头拉走 */
    @Test void windBurstDoesNotPullGazeFromAVisibleTarget() {
        var m = new TargetMemory(M);
        m.track(7);
        var s = new Snapshot();
        s.tick = 100;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 0;
        s.self.pitch = 0;
        var e = new Snapshot.EnemyView();
        e.id = 7;
        e.pos = new Vec3(0, 0, 2);
        e.visible = true;
        s.targets.add(e);
        s.searchCues.add(new Snapshot.SearchCue(new Vec3(0, 0, -6), -1));
        assertNull(m.orientPoint(s, 60, 45));
        s.searchCues.add(new Snapshot.SearchCue(new Vec3(0, 0, -3), 11));
        assertNotNull(m.orientPoint(s, 60, 45), "别人打我（受击线索）照样回头");
    }

    /** 远处风弹最多看爆点上方 WIND_RISE 格，不仰到天顶 */
    @Test void farWindBurstIsLookedAtNoHigherThanTheJump() {
        var m = new TargetMemory(M);
        m.track(-1);
        var s = new Snapshot();
        s.tick = 100;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.yaw = 0;
        s.self.pitch = 0;
        s.searchCues.add(new Snapshot.SearchCue(new Vec3(0, 0, -30), -1));
        Vec3 look = m.orientPoint(s, 60, 45);
        assertNotNull(look);
        assertTrue(look.y() <= TargetMemory.EYE + TargetMemory.WIND_RISE + 1e-9, "y=" + look.y());
    }

    @Test void prolongedSearchInterleavesOverheadSkyScans() {
        var m = new TargetMemory(M);
        m.track(9);
        m.saw(10, new Vec3(0, 6, 4), Vec3.ZERO);
        m.unseen();
        m.lookYaw(10, 0, 10, 50); // step 1
        m.lookYaw(20, 0, 10, 50); // step 2
        m.lookYaw(30, 0, 10, 50); // step 3
        m.lookYaw(40, 0, 10, 50); // step 4
        assertTrue(m.searchPitch(true, 35) <= -50f, "第 4 拍起穿插高仰角扫头顶天空");
        m.lookYaw(50, 0, 10, 50); // step 5
        assertEquals(0f, m.searchPitch(true, 35), "奇数拍保持平视");
    }
}
