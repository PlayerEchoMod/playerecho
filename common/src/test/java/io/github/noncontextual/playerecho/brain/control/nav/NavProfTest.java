package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import io.github.noncontextual.playerecho.brain.core.Prof;

/** P4-0b（perf_p4.md §6）：寻路计数只在剖析开着时记，且不改搜索本身 */
class NavProfTest {
    private static final PathSearch.Goal FAR = new PathSearch.Goal(150, 0, 0, 0);

    private static PathSearch search() {
        return new PathSearch(new PathSearchTest.Grid(), PathSearchTest.P, 0, 0, 0, FAR, false, Moves.Style.NONE);
    }

    private static long[] c(String k) {
        return Prof.COUNTS.get(k);
    }

    @AfterEach
    void off() {
        Prof.profile = false;
        Prof.COUNTS.clear();
        NavProf.clear();
    }

    @Test
    void everyEntryIsANoOpWhenProfilingIsOff() {
        Prof.profile = false;
        Prof.COUNTS.clear();
        NavProf.clear();
        PathSearch s = search();
        NavProf.start(s, "first", 0);
        NavProf.step(s, 0, 1);
        NavProf.touch(s, 2);
        NavProf.granted(new UUID(0, 1), 5);
        NavProf.contactBlocked(true, true);
        NavProf.note("nav:start:side");
        NavProf.endTick(500);
        NavProf.drop(s, "x");
        NavProf.end(s);
        assertTrue(Prof.COUNTS.isEmpty());
        assertEquals(0, NavProf.live());
    }

    @Test
    void dropCountsReasonNodesAndLongestZeroGrantRun() {
        Prof.profile = true;
        PathSearch s = search();
        NavProf.start(s, "directStuck:target", 10);
        int[] grants = {0, 0, 0, 7, 0, 5};
        for (int i = 0; i < grants.length; i++) {
            s.step(grants[i]);
            NavProf.step(s, grants[i], 11 + i);
        }
        assertEquals(PathSearch.Status.RUNNING, s.status());
        NavProf.drop(s, "DIRECT");
        NavProf.drop(s, "DIRECT");
        assertArrayEquals(new long[]{1, 1}, c("nav:start:directStuck:target"));
        assertArrayEquals(new long[]{1, 1}, c("nav:drop:DIRECT"), "second drop of the same search is not counted");
        assertArrayEquals(new long[]{s.expanded(), 1}, c("nav:drop:grantedNodesBeforeDrop"));
        assertEquals(12, s.expanded());
        assertArrayEquals(new long[]{1, 1}, c("nav:grant0streak:3-5"));
        assertArrayEquals(new long[]{4, 1}, c("nav:grant0ticks/search"));
        assertArrayEquals(new long[]{6, 1}, c("nav:life:dropped"));
        assertEquals(0, NavProf.live());
    }

    @Test
    void finishedSearchIsAnEndNotADrop() {
        Prof.profile = true;
        PathSearch s = new PathSearch(new PathSearchTest.Grid(), PathSearchTest.P, 0, 0, 0, new PathSearch.Goal(3, 0, 0, 0), false, Moves.Style.NONE);
        NavProf.start(s, "first", 0);
        s.step(10_000);
        NavProf.step(s, 10_000, 1);
        assertNotEquals(PathSearch.Status.RUNNING, s.status());
        NavProf.drop(s, "DIRECT");
        assertNull(c("nav:drop:DIRECT"));
        NavProf.end(s);
        assertArrayEquals(new long[]{1, 1}, c("nav:grant0streak:0"));
        assertArrayEquals(new long[]{1, 1}, c("nav:life:ended"));
    }

    @Test
    void searchesStartedWhileOffAreNotAccounted() {
        PathSearch s = search();
        NavProf.start(s, "first", 0);
        Prof.profile = true;
        NavProf.drop(s, "DIRECT");
        assertTrue(Prof.COUNTS.isEmpty());
    }

    @Test
    void untouchedSearchIsAbandonedAfterTheLimit() {
        Prof.profile = true;
        PathSearch a = search(), b = search();
        NavProf.start(a, "first", 0);
        NavProf.start(b, "first", 0);
        NavProf.touch(b, 50);
        NavProf.endTick(NavProf.ABANDON_TICKS - 1);
        assertEquals(2, NavProf.live());
        NavProf.endTick(NavProf.ABANDON_TICKS);
        assertEquals(1, NavProf.live());
        assertArrayEquals(new long[]{1, 1}, c("nav:drop:abandoned"));
    }

    @Test
    void grantOrderComparesFirstTenPositiveGrantsWithLastTick() {
        Prof.profile = true;
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) ids.add(new UUID(0, i));
        for (UUID id : ids) NavProf.granted(id, 5);
        NavProf.granted(ids.get(0), 5);
        NavProf.endTick(1);
        assertNull(c("nav:grantOrder:same10/tick"), "no previous tick to compare with");
        NavProf.granted(ids.get(11), 0);
        for (UUID id : ids) NavProf.granted(id, 5);
        NavProf.endTick(2);
        assertArrayEquals(new long[]{1, 1}, c("nav:grantOrder:same10/tick"));
        NavProf.granted(ids.get(1), 5);
        NavProf.granted(ids.get(0), 5);
        NavProf.granted(ids.get(11), 5);
        NavProf.endTick(3);
        assertArrayEquals(new long[]{1, 2}, c("nav:grantOrder:same10/tick"));
        assertArrayEquals(new long[]{1, 2}, c("nav:grantOrder:sameSet10/tick"));
        assertArrayEquals(new long[]{12, 2}, c("nav:grantOrder:overlap10/tick"));
    }

    @Test
    void contactBlockedSplitsByTarget() {
        Prof.profile = true;
        NavProf.contactBlocked(true, true);
        NavProf.contactBlocked(true, false);
        NavProf.contactBlocked(false, false);
        assertArrayEquals(new long[]{2, 2}, c("nav:contactBlocked:target"));
        assertArrayEquals(new long[]{1, 1}, c("nav:contactBlocked:targetWithin3"));
        assertArrayEquals(new long[]{1, 1}, c("nav:contactBlocked:noTarget"));
    }

    /** 同一搜索、同一额度序列：剖析开着边步进边计数，与关着时的状态、展开数、路径逐步相同 */
    @Test
    void profilingDoesNotChangeTheSearch() {
        int[] grants = {0, 40, 0, 0, 120, 3, 0, 500, 2000, 2000};
        PathSearch off = search(), on = search();
        Prof.profile = false;
        for (int i = 0; i < grants.length; i++) off.step(grants[i]);
        Prof.profile = true;
        NavProf.start(on, "first", 0);
        for (int i = 0; i < grants.length; i++) {
            on.step(grants[i]);
            NavProf.step(on, grants[i], i + 1);
            NavProf.touch(on, i + 1);
            NavProf.endTick(i + 1);
        }
        assertEquals(off.status(), on.status());
        assertEquals(off.expanded(), on.expanded());
        assertEquals(off.path().steps(), on.path().steps());
    }
}
