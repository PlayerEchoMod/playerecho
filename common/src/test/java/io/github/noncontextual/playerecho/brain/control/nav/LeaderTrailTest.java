package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LeaderTrailTest {
    private static final NavParams P = PathSearchTest.P;

    private static LeaderTrail trail() {
        return new LeaderTrail(8, 3, 5);
    }

    @Test
    void recordsOnlyGroundedCellChanges() {
        LeaderTrail t = trail();
        assertEquals(-1, t.newest());
        assertFalse(t.record(0, 0, 0, false, false));
        assertTrue(t.record(0, 0, 0, true, false));
        assertFalse(t.record(0, 0, 0, true, false));
        assertTrue(t.record(1, 0, 0, true, false));
        assertEquals(1, t.newest());
        assertEquals(Moves.pack(1, 0, 0), t.cell(1));
        assertTrue(t.starts(0));
        assertFalse(t.starts(1));
    }

    @Test
    void flightPearlsClimbsAndDropsStartNewSegments() {
        LeaderTrail t = trail();
        t.record(0, 0, 0, true, false);
        t.record(1, 0, 0, true, false);
        t.record(1, 0, 0, false, true);
        t.record(2, 0, 0, true, false);
        assertTrue(t.starts(2), "flight");
        t.record(9, 0, 0, true, false);
        assertTrue(t.starts(3), "horizontal jump > gap");
        t.record(10, 2, 0, true, false);
        assertTrue(t.starts(4), "up 2");
        t.record(11, 3, 0, true, false);
        assertFalse(t.starts(5), "step up 1");
        t.record(12, -1, 0, true, false);
        assertTrue(t.starts(6), "drop 4 > maxFall");
        assertEquals(6, t.segmentStart());
        t.cut();
        t.record(13, -1, 0, true, false);
        assertEquals(7, t.segmentStart());
    }

    @Test
    void ringOverwritesOldestAndClearInvalidatesHeldSequences() {
        LeaderTrail t = trail();
        for (int x = 0; x < 20; x++) t.record(x, 0, 0, true, false);
        assertEquals(19, t.newest());
        assertEquals(12, t.oldest());
        assertFalse(t.has(11));
        assertEquals(Moves.pack(12, 0, 0), t.cell(12));
        assertEquals(12, t.segmentStart(), "the segment start was overwritten");
        t.clear();
        assertEquals(-1, t.newest());
        assertFalse(t.has(19));
        t.record(0, 0, 0, true, false);
        assertEquals(20, t.newest());
        assertTrue(t.starts(20));
    }

    @Test
    void joinTriesNearestFirstWithinTheNewestSegmentAndScanLimit() {
        LeaderTrail t = new LeaderTrail(64, 3, 5);
        for (int x = 0; x < 10; x++) t.record(x, 0, 0, true, false);
        t.record(20, 0, 0, true, false);
        for (int x = 21; x < 30; x++) t.record(x, 0, 0, true, false);
        List<Long> asked = new ArrayList<>();
        long seq = t.join(24.5, 0, 3.5, 32, c -> {
            asked.add(c);
            return Moves.unpackX(c) >= 26;
        });
        assertEquals(Moves.pack(24, 0, 0), asked.get(0));
        assertEquals(26, Moves.unpackX(t.cell(seq)));
        for (long c : asked) assertTrue(Moves.unpackX(c) >= 20, "never across the break");
        assertEquals(-1, t.join(24.5, 0, 3.5, 32, c -> false));
        asked.clear();
        t.join(0, 0, 0, 3, c -> {
            asked.add(c);
            return false;
        });
        assertEquals(List.of(Moves.pack(27, 0, 0), Moves.pack(28, 0, 0), Moves.pack(29, 0, 0)), asked);
    }

    @Test
    void joinPrefersTheNewerOfTwoEquallyNearPoints() {
        LeaderTrail t = trail();
        t.record(0, 0, 1, true, false);
        t.record(0, 0, 2, true, false);
        t.record(0, 0, 3, true, false);
        assertEquals(2, t.join(0.5, 0, 2.5, 32, c -> Moves.unpackZ(c) != 2));
    }

    @Test
    void routeExpandsGapsAlongTheTrailAndStopsWhereItCannotWalk() {
        var g = new PathSearchTest.Grid();
        LeaderTrail t = new LeaderTrail(64, 3, 5);
        // L：沿 x 走到 5，再沿 z 走到 5；中间 (3,0,*) 跳了一格也照样展开
        for (int x : new int[]{0, 1, 3, 4, 5}) t.record(x, 0, 0, true, false);
        for (int z = 1; z <= 5; z++) t.record(5, 0, z, true, false);
        var r = t.route(g, P, 0, 0, 2, 0, 512);
        assertNotNull(r);
        assertTrue(r.path().complete());
        assertEquals(t.newest(), r.to());
        Path p = r.path();
        assertEquals(Moves.Kind.START, p.get(0).kind());
        for (int i = 1; i < p.size(); i++) {
            var a = p.get(i - 1);
            var b = p.get(i);
            assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()), "4-connected at " + i);
        }
        assertEquals(5, p.last().x());
        assertEquals(5, p.last().z());

        // 沟：x = 3 那列挖空 6 格深，走不过去，截在 x = 1 那一点
        g.box(3, -6, -3, 3, -1, 8, Cell.OPEN);
        var cut = t.route(g, P, 0, 0, 0, 0, 512);
        assertNotNull(cut);
        assertFalse(cut.path().complete());
        assertEquals(1, cut.to());
        assertEquals(1, cut.path().last().x());
        assertNull(t.route(g, P, 2, 0, 0, 3, 512), "cannot reach the join point itself");
        assertNull(t.route(g, P, 5, 0, 5, t.newest(), 512), "already standing on the newest point");
    }

    /** B1（11-05 夜）：足迹最新点比兵自己离目的地近才接；只剩首领起点一个点（传送钉位后）、落在兵身后的足迹不接 */
    @Test
    void trailLeadsOnlyWhenItsNewestPointIsCloserToTheGoalThanTheFollower() {
        var goal = new PathSearch.Goal(20, 0, 0, 2.5);
        LeaderTrail t = trail();
        t.record(0, 0, 0, true, false);
        assertFalse(LeaderTrail.leads(t.cell(t.newest()), 8, 0, 0, goal), "only the leader's start point, behind the follower");
        assertFalse(LeaderTrail.leads(t.cell(t.newest()), 0, 0, 0, goal), "as far as the follower: nothing gained");
        t.record(1, 0, 0, true, false);
        t.record(2, 0, 0, true, false);
        assertTrue(LeaderTrail.leads(t.cell(t.newest()), 0, 0, 0, goal), "leader walked ahead toward the goal");
        assertTrue(LeaderTrail.leads(Moves.pack(19, 0, 1), 8, 0, -6, goal), "around a wall: newest point by the goal");
    }

    /** B1：沿足迹拼的路终点不比手上正在走的路离目的地更远才换 */
    @Test
    void trailRouteReplacesTheCurrentPathOnlyWhenItEndsNoFartherFromTheGoal() {
        var goal = new PathSearch.Goal(20, 0, 0, 2.5);
        Path toGoal = path(new int[][]{{5, 0, 0}, {6, 0, 0}, {19, 0, 0}});
        Path backToStart = path(new int[][]{{5, 0, 0}, {4, 0, 0}, {0, 0, 0}});
        Path alongTrail = path(new int[][]{{5, 0, 0}, {5, 0, 1}, {19, 0, 1}});
        assertFalse(LeaderTrail.replaces(backToStart, toGoal, goal));
        assertTrue(LeaderTrail.replaces(alongTrail, backToStart, goal));
        assertTrue(LeaderTrail.replaces(toGoal, toGoal, goal), "equally far: may replace");
        assertFalse(LeaderTrail.replaces(alongTrail, toGoal, goal), "ends 1 block off vs on the line");
    }

    /** B1：撑着的方块离身体所在格最多 1 格（站在边上、含斜角）照用；更远是没更新的旧值 */
    @Test
    void supportingColumnFartherThanOneBlockFromTheBodyIsStale() {
        assertFalse(LeaderTrail.supportStale(0, 0, 0, 0));
        assertFalse(LeaderTrail.supportStale(1, 1, 0, 0), "diagonal edge");
        assertFalse(LeaderTrail.supportStale(-1, 0, 0, 0));
        assertTrue(LeaderTrail.supportStale(2, 0, 0, 0));
        assertTrue(LeaderTrail.supportStale(0, 0, 30, -12), "teleported: support still at the old spot");
    }

    /** R2-6（11-05 夜）：截弯取直——从接入点往最新点方向，直线走得到的最远一点；从最新往回问，不问接入点及更旧的 */
    @Test
    void pullSkipsToTheFarthestDirectlyWalkablePointTowardTheNewest() {
        LeaderTrail t = new LeaderTrail(64, 3, 5);
        for (int x = 0; x <= 5; x++) t.record(x, 0, 0, true, false);
        for (int z = 1; z <= 5; z++) t.record(5, 0, z, true, false);
        List<Long> asked = new ArrayList<>();
        long far = t.pull(2, c -> {
            asked.add(c);
            return Moves.unpackX(c) == 5 && Moves.unpackZ(c) == 2;
        });
        assertEquals(7, far, "(5,0,2) is the farthest point a straight walk reaches");
        assertEquals(List.of(Moves.pack(5, 0, 5), Moves.pack(5, 0, 4), Moves.pack(5, 0, 3), Moves.pack(5, 0, 2)), asked, "asked newest first, stops at the first hit");
        asked.clear();
        assertEquals(2, t.pull(2, c -> {
            asked.add(c);
            return false;
        }), "nothing farther: stay at the join point");
        assertEquals(t.newest() - 2, asked.size(), "never asks the join point itself or older ones");
        assertEquals(t.newest(), t.pull(t.newest(), c -> true));
    }

    /** R2-6：目的地本身直线走得到就不接足迹（只问目的地一次）；否则接最近的可达点再截弯取直 */
    @Test
    void joinStraightSkipsTheTrailWhenTheGoalIsDirectlyWalkable() {
        LeaderTrail t = new LeaderTrail(64, 3, 5);
        for (int x = 0; x <= 5; x++) t.record(x, 0, 0, true, false);
        for (int z = 1; z <= 5; z++) t.record(5, 0, z, true, false);
        long goal = Moves.pack(5, 0, 20);
        List<Long> asked = new ArrayList<>();
        assertEquals(LeaderTrail.STRAIGHT, t.joinStraight(1.5, 0, 1.5, 32, goal, c -> {
            asked.add(c);
            return true;
        }));
        assertEquals(List.of(goal), asked, "the trail is not even scanned");
        // 目的地不通：最近的可达点是 (1,0,0)（序号 1），截到可达的最远点 (5,0,3)（序号 8）
        long seq = t.joinStraight(1.5, 0, 1.5, 32, goal, c -> c != goal && (Moves.unpackZ(c) <= 3));
        assertEquals(1, t.join(1.5, 0, 1.5, 32, c -> c != goal && Moves.unpackZ(c) <= 3), "nearest reachable point");
        assertEquals(8, seq);
        assertEquals(-1, t.joinStraight(1.5, 0, 1.5, 32, goal, c -> false), "nothing reachable");
    }

    /**
     * R2-6 route_c 形状（真直线检查）：首领往北走再往西拐，兵在拐角西南、往西直线通——接上后不回到首领往北那一段，直接朝西边的足迹走；
     * 墙挡住最新点时截在墙前最远的可达点
     */
    @Test
    void joiningNearACornerCutsItInsteadOfRetracingTheLeader() {
        var g = new PathSearchTest.Grid();
        LeaderTrail t = new LeaderTrail(64, 3, 5);
        for (int z = 10; z >= 0; z--) t.record(10, 0, z, true, false);
        for (int x = 9; x >= 0; x--) t.record(x, 0, 0, true, false);
        long goal = Moves.pack(-(P.directMax() + 50), 0, 0);
        double px = 8.5, pz = 8.5;
        java.util.function.LongPredicate direct = c -> PathSearch.directLine(g, P, px, 0, pz, Moves.unpackX(c) + 0.5, Moves.unpackY(c), Moves.unpackZ(c) + 0.5);
        long near = t.join(px, 0, pz, 32, direct);
        assertEquals(10, Moves.unpackX(t.cell(near)), "the nearest point is on the leader's northward leg");
        long seq = t.joinStraight(px, 0, pz, 32, goal, direct);
        assertEquals(t.newest(), seq, "open ground: straight to the newest point");
        var r = t.route(g, P, 8, 0, 8, seq, 512);
        assertNotNull(r);
        for (Path.Step s : r.path().steps()) assertTrue(s.x() <= 9, "never walks back onto the northward leg: " + s);

        // 西北一堵 2 格高的墙挡住到最新点的直线：截在可达的最远点，再往新的都不可达
        g.box(0, 0, 2, 4, 1, 8, Cell.SOLID);
        long cut = t.joinStraight(px, 0, pz, 32, goal, direct);
        assertTrue(cut > t.join(px, 0, pz, 32, direct) && cut < t.newest(), "between the join point and the newest: " + cut);
        assertTrue(direct.test(t.cell(cut)));
        for (long s = cut + 1; s <= t.newest(); s++) assertFalse(direct.test(t.cell(s)), "farther point " + s + " is not straight-walkable");
    }

    private static Path path(int[][] cells) {
        List<Path.Step> s = new ArrayList<>();
        for (int i = 0; i < cells.length; i++)
            s.add(new Path.Step(cells[i][0], cells[i][1], cells[i][2], i == 0 ? Moves.Kind.START : Moves.Kind.WALK, null));
        return new Path(List.copyOf(s), true);
    }
}
