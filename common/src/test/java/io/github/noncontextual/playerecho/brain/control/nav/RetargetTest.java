package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Goal;
import io.github.noncontextual.playerecho.brain.control.nav.Retarget.Action;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** navfix（NAVIGATION.md §6「追敌时目标挪动」，AC-NAV-RETARGET-1）：Retarget 的判定、路头接上与计数 */
class RetargetTest {
    private static final int REPATH = 10;
    private static final double MOVED = 2.0;

    /** 改前 Navigator.java:607 的第二分支原样：moved && far(search.goal, want) && now − lastSearch ≥ repathEvery */
    private static Action old(boolean moved, Goal a, Goal b, int since) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        boolean far = a.strict() != b.strict() || dx * dx + dy * dy + dz * dz > MOVED * MOVED;
        return moved && far && since >= REPATH ? Action.REPLACE : Action.NONE;
    }

    private static Action decide(boolean on, boolean chase, boolean moved, Goal old, boolean unstarted, Goal want, int since, int sx, int sy, int sz) {
        return Retarget.decide(on, chase, moved, old, unstarted, want, since, sx, sy, sz, REPATH, MOVED);
    }

    private static Goal goal(Random r, int span) {
        return new Goal(r.nextInt(2 * span + 1) - span, r.nextInt(9) - 4, r.nextInt(2 * span + 1) - span, r.nextInt(4) == 0 ? 0 : 2);
    }

    @AfterEach
    void off() {
        Prof.profile = false;
        Prof.COUNTS.clear();
        NavProf.clear();
    }

    @Test
    void aTargetThatDidNotMoveIsHandledExactlyAsBefore() {
        Random r = new Random(11);
        int n = 0;
        for (int i = 0; i < 200_000; i++) {
            Goal a = goal(r, 40);
            // 没挪出 goalMoved（同松紧、≤ 2 格）或 moved 为假：新旧规则都不动在跑的搜索
            Goal b = r.nextBoolean() ? a : new Goal(a.x() + r.nextInt(3) - 1, a.y() + r.nextInt(3) - 1, a.z(), a.radius());
            boolean moved = r.nextBoolean();
            int since = r.nextInt(40);
            for (boolean on : new boolean[]{false, true}) for (boolean chase : new boolean[]{false, true}) for (boolean unstarted : new boolean[]{false, true}) {
                Action got = decide(on, chase, moved, a, unstarted, b, since, r.nextInt(81) - 40, r.nextInt(9) - 4, r.nextInt(81) - 40);
                assertEquals(Action.NONE, got);
                assertEquals(old(moved, a, b, since), got);
                n++;
            }
            // 目标远远挪开、但 Navigator 判没挪（高处同层换格）：同样不动
            Goal far = new Goal(a.x() + 30, a.y(), a.z(), a.radius());
            assertEquals(Action.NONE, decide(true, true, false, a, r.nextBoolean(), far, since, 0, 0, 0));
        }
        assertTrue(n > 1_000_000);
    }

    @Test
    void switchOffOrNoCombatTargetIsTheOldRule() {
        Random r = new Random(7);
        for (int i = 0; i < 200_000; i++) {
            Goal a = goal(r, 40), b = r.nextInt(3) == 0 ? a : goal(r, 40);
            boolean moved = r.nextInt(4) != 0, unstarted = r.nextBoolean();
            int since = r.nextInt(30), sx = r.nextInt(81) - 40, sy = r.nextInt(9) - 4, sz = r.nextInt(81) - 40;
            assertEquals(old(moved, a, b, since), decide(false, r.nextBoolean(), moved, a, unstarted, b, since, sx, sy, sz));
            assertEquals(old(moved, a, b, since), decide(true, false, moved, a, unstarted, b, since, sx, sy, sz));
        }
    }

    @Test
    void anUnstartedSearchIsRetargetedRightAwayInsteadOfWaitingForTheRepathGate() {
        Goal a = new Goal(30, 0, 0, 2), b = new Goal(33, 0, 0, 2);
        assertEquals(Action.RETARGET, decide(true, true, true, a, true, b, 0, 0, 0, 0));
        assertEquals(Action.RETARGET, decide(true, true, true, a, true, b, 25, 0, 0, 0));
        // 松紧换了（离目标近、改成精确目标）也是重起：一个节点没花
        assertEquals(Action.RETARGET, decide(true, true, true, a, true, new Goal(30, 0, 0, 0), 0, 0, 0, 0));
        // 旧规则在门前不换、门后换（同一输入）
        assertEquals(Action.NONE, old(true, a, b, 0));
        assertEquals(Action.REPLACE, old(true, a, b, 25));
    }

    @Test
    void aStartedSearchIsKeptWhileTheShiftIsSmallRelativeToTheDistance() {
        Goal a = new Goal(30, 0, 0, 2);
        // 兵在原点，离旧目标 30 格：限 = max(2, 0.25 × 30) = 7.5 格
        assertEquals(Action.KEEP, decide(true, true, true, a, false, new Goal(33, 0, 0, 2), 10, 0, 0, 0));
        assertEquals(Action.KEEP, decide(true, true, true, a, false, new Goal(30, 0, 7, 2), 10, 0, 0, 0));
        assertEquals(Action.REPLACE, decide(true, true, true, a, false, new Goal(30, 0, 8, 2), 10, 0, 0, 0));
        // 门没到：照旧不动
        assertEquals(Action.NONE, decide(true, true, true, a, false, new Goal(33, 0, 0, 2), 9, 0, 0, 0));
        // 松紧换了：照旧换
        assertEquals(Action.REPLACE, decide(true, true, true, a, false, new Goal(31, 0, 0, 0), 10, 0, 0, 0));
        // 兵走近到旧目标 6 格内：限回到 goalMoved（2 格），与旧规则相同
        assertEquals(Action.REPLACE, decide(true, true, true, a, false, new Goal(33, 0, 0, 2), 10, 24, 0, 0));
        assertEquals(old(true, a, new Goal(33, 0, 0, 2), 10), decide(true, true, true, a, false, new Goal(33, 0, 0, 2), 10, 24, 0, 0));
    }

    @Test
    void withinEightBlocksTheStartedRuleEqualsTheOldRule() {
        Random r = new Random(3);
        int n = 0;
        for (int i = 0; i < 200_000; i++) {
            Goal a = goal(r, 40), b = goal(r, 40);
            int sx = a.x() + r.nextInt(11) - 5, sy = a.y() + r.nextInt(5) - 2, sz = a.z() + r.nextInt(11) - 5;
            double d = Math.sqrt((double) (a.x() - sx) * (a.x() - sx) + (double) (a.y() - sy) * (a.y() - sy) + (double) (a.z() - sz) * (a.z() - sz));
            if (d > MOVED / Retarget.FRAC) continue;
            int since = r.nextInt(30);
            Action got = decide(true, true, true, a, false, b, since, sx, sy, sz);
            Action was = old(true, a, b, since);
            assertEquals(was, got == Action.KEEP ? Action.NONE : got);
            assertNotEquals(Action.KEEP, got);
            n++;
        }
        assertTrue(n > 10_000);
    }

    private static Path line(int n, int editAt) {
        List<Path.Step> steps = new ArrayList<>();
        steps.add(new Path.Step(0, 0, 0, Moves.Kind.START, null));
        for (int i = 1; i < n; i++)
            steps.add(new Path.Step(i, 0, 0, i == editAt ? Moves.Kind.BRIDGE : Moves.Kind.WALK, i == editAt ? new long[]{Moves.pack(i, -1, 0)} : null));
        return new Path(List.copyOf(steps), true);
    }

    @Test
    void staleHeadMirrorsTheFollowDeviationCheck() {
        Path p = line(12, -1);
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        assertFalse(Retarget.staleHead(g, p, 0.5, 0, 0.5, true, 2.0));
        assertFalse(Retarget.staleHead(g, p, 4.4, 0, 0.5, true, 2.0));
        assertTrue(Retarget.staleHead(g, p, 5.5, 0, 0.5, true, 2.0));
        assertTrue(Retarget.staleHead(g, p, 0.5, 0, 3.0, true, 2.0));
        // W5 P0-1：START 按 Navigator.start 的吸附契约（脚下 START_DROP 格以内）认
        assertFalse(Retarget.staleHead(g, p, 0.5, 3.5, 0.5, true, 2.0));
        assertTrue(Retarget.staleHead(g, p, 0.5, 4.5, 0.5, true, 2.0));
        // 同一判据给 PathFollow：stale 的位置第一次 tick 判偏离；TR1208 F4：前方同层路点直走接得上，接上而不是 why 1
        PathFollow f = new PathFollow();
        f.set(p);
        PathFollow.Drive d = f.tick(new PathSearchTest.Grid(), PathSearchTest.P, 6.5, 0, 0.5, true, false, false);
        assertFalse(d.replan);
        assertTrue(f.index() >= 4);
    }

    @Test
    void joinHeadOnlyOnAnExactNodeWithNoEditBeforeIt() {
        Path p = line(12, -1);
        Path j = Retarget.joinHead(p, 6, 0, 0);
        assertNotNull(j);
        assertEquals(6, j.size());
        assertEquals(Moves.Kind.START, j.get(0).kind());
        assertEquals(p.last(), j.last());
        assertNull(Retarget.joinHead(p, 0, 0, 0));
        assertNull(Retarget.joinHead(p, 6, 0, 1));
        assertNull(Retarget.joinHead(p, 6, 1, 0));
        // 路头到兵脚下之间有搭 / 挖的步：不接（那一块没放过）
        assertNull(Retarget.joinHead(line(12, 3), 6, 0, 0));
        assertNotNull(Retarget.joinHead(line(12, 8), 6, 0, 0));
        // 接上后 PathFollow 不判偏离
        PathFollow f = new PathFollow();
        f.set(j);
        assertFalse(f.tick(new PathSearchTest.Grid(), PathSearchTest.P, 6.5, 0, 0.5, true, false, false).replan);
    }

    private static PathSearch search() {
        return new PathSearch(new PathSearchTest.Grid(), PathSearchTest.P, 0, 0, 0, new Goal(150, 0, 0, 0), false, Moves.Style.NONE);
    }

    private static long[] c(String k) {
        return Prof.COUNTS.get(k);
    }

    @Test
    void countersAreNoOpsWhenProfilingIsOff() {
        PathSearch a = search(), b = search();
        NavProf.retarget(a, b);
        NavProf.kept(a);
        NavProf.adopt(true, true);
        assertTrue(Prof.COUNTS.isEmpty());
        assertEquals(0, NavProf.live());
    }

    @Test
    void retargetCarriesTheAccountKeepCountsOncePerSearch() {
        Prof.profile = true;
        PathSearch a = search();
        NavProf.start(a, "directStuck:target", 10);
        NavProf.step(a, 0, 11);
        PathSearch b = search();
        NavProf.retarget(a, b);
        assertEquals(1, c("nav:retarget:unstarted")[0]);
        assertNull(c("nav:drop:targetMoved"));
        assertNull(c("nav:start:targetMoved"));
        assertEquals(1, NavProf.live());
        b.step(200);
        NavProf.step(b, 200, 12);
        NavProf.kept(b);
        NavProf.kept(b);
        assertEquals(1, c("nav:keep:near")[0]);
        NavProf.drop(b, "targetMoved");
        assertEquals(1, c("nav:keep:dropped")[0]);
        assertNull(c("nav:drop:zeroNodes"));
        // 账从 a 转到 b：存活按 a 的起点 tick 算
        assertArrayEquals(new long[]{2, 1}, c("nav:life:dropped"));
        assertEquals(0, NavProf.live());

        PathSearch z = search();
        NavProf.start(z, "first", 20);
        NavProf.drop(z, "DIRECT");
        assertEquals(1, c("nav:drop:zeroNodes")[0]);

        NavProf.adopt(false, false);
        NavProf.adopt(true, true);
        assertEquals(2, c("nav:adopt:chase")[0]);
        assertEquals(1, c("nav:adopt:staleHead")[0]);
        assertEquals(1, c("nav:adopt:joinHead")[0]);
    }

    @Test
    void keptSearchThatFinishesCountsEnded() {
        Prof.profile = true;
        PathSearch s = new PathSearch(new PathSearchTest.Grid(), PathSearchTest.P, 0, 0, 0, new Goal(5, 0, 0, 0), false, Moves.Style.NONE);
        NavProf.start(s, "first", 0);
        s.step(1);
        NavProf.kept(s);
        while (s.status() == PathSearch.Status.RUNNING) s.step(200);
        NavProf.end(s);
        assertEquals(1, c("nav:keep:ended")[0]);
        assertNull(c("nav:keep:dropped"));
    }
}
