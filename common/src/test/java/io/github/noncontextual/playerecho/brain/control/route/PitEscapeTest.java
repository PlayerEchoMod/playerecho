package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 坑底脱身：坑壁往上再读出坑沿、垫到坑沿的候选只在地面没路且块够、比风弹跳门高时出 */
class PitEscapeTest {
    private static final Vec3 FROM = new Vec3(0.5, 40, 0.5);

    /** 坑底 y 40（x &lt; 6），x ≥ 6 是墙、顶面站立高度 rim；读法同 WorldColumns：顶面落在 yRef + UP（8）+ 1 以内才读得到，否则参考高度处是墙 = SOLID */
    private static Affordances.ColumnSource pit(int rim) {
        return (x, z, yRef) -> x < 6 ? Affordances.Column.at(40, false, false)
                : rim <= yRef + 9 ? Affordances.Column.at(rim, false, false) : Affordances.Column.SOLID;
    }

    private static RouteContext ctx(Vec3 goal, int blocks, boolean noRoad) {
        Map<Stock.Item, Integer> n = MeansTest.full();
        n.put(Stock.Item.BLOCKS, blocks);
        RouteContext c = MeansTest.ctx(FROM, goal, n, false);
        c.noRoad = noRoad;
        return c;
    }

    @Test
    void decisionNeedsNoRoadARiseAboveTheWindGateAndEnoughBlocks() {
        assertTrue(PitEscape.pillar(true, 15, 17));
        assertFalse(PitEscape.pillar(true, 15, 16), "块要垫满高差再多 SPARE 块");
        assertFalse(PitEscape.pillar(false, 15, 64), "地面还有路：归寻路器");
        assertFalse(PitEscape.pillar(true, RouteParams.WIND_DY, 64), "风弹跳够得着的台阶归风弹跳 / 寻路器");
        assertEquals(17, PitEscape.blocks(15));
        assertEquals(18, PitEscape.blocks(15.2));
    }

    @Test
    void aDeepPitWallIsReadUpToTheRimWhenTheGoalIsAbove() {
        Vec3 goal = new Vec3(20.5, 55, 0.5);
        Affordances a = Affordances.scan(FROM, goal, 0, pit(55), 3);
        assertFalse(a.ledges.isEmpty(), "坑壁读成台阶：" + a);
        Affordances.Ledge wall = a.ledges.getFirst();
        assertEquals(15, wall.rise(), 1e-9);
        assertEquals(55, wall.top().y(), 1e-9);
        assertSame(wall, PitEscape.wall(a, FROM));
        assertTrue(a.landings.stream().anyMatch(l -> l.at().y() == 55), "坑沿上有珍珠落点：" + a.landings);
        // 25 格深（两步往上读）
        Affordances deep = Affordances.scan(FROM, new Vec3(20.5, 65, 0.5), 0, pit(65), 3);
        assertEquals(25, deep.ledges.getFirst().rise(), 1e-9);
    }

    @Test
    void theWallStaysSolidWhenTheGoalIsNotAboveTheWindow() {
        Affordances a = Affordances.scan(FROM, new Vec3(20.5, 41, 0.5), 0, pit(55), 3);
        assertTrue(a.ledges.isEmpty(), "目标不在上面：不多读，墙照旧是 SOLID");
        assertEquals(Affordances.State.SOLID, a.profile.get(6).state());
    }

    @Test
    void editPathOffersPillarToTheRimOnlyFromADeepPitWithNoRoad() {
        Vec3 goal = new Vec3(20.5, 55, 0.5);
        Affordances a = Affordances.scan(FROM, goal, 0, pit(55), 3);
        EditPath m = new EditPath();
        List<Candidate> cs = m.propose(a, ctx(goal, 64, true));
        Candidate pit = cs.stream().filter(x -> PitEscape.DETAIL.equals(x.detail())).findFirst().orElse(null);
        assertNotNull(pit, "地面没路、块够：出垫到坑沿的候选 " + cs);
        assertEquals(55, pit.via().y(), 1e-9);
        assertEquals(PitEscape.blocks(15), (int) pit.span());
        Features f = m.estimate(pit, ctx(goal, 64, true));
        assertTrue(f.feasible() && Double.isFinite(f.T()) && f.items() == PitEscape.blocks(15), String.valueOf(f));
        assertFalse(m.estimate(pit, ctx(goal, 10, true)).feasible(), "块不够不可行");
        assertTrue(m.propose(a, ctx(goal, 64, false)).stream().noneMatch(x -> PitEscape.DETAIL.equals(x.detail())), "地面有路不出");
        assertTrue(m.propose(a, ctx(goal, 12, true)).stream().noneMatch(x -> PitEscape.DETAIL.equals(x.detail())), "块不够不出");
        Affordances shallow = Affordances.scan(FROM, new Vec3(20.5, 45, 0.5), 0, pit(45), 3);
        assertTrue(m.propose(shallow, ctx(new Vec3(20.5, 45, 0.5), 64, true)).stream().noneMatch(x -> PitEscape.DETAIL.equals(x.detail())),
                "5 格的坑：风弹跳 / 寻路器的事");
    }
}
