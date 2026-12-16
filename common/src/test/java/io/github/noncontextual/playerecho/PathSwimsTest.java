package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.move.SwimControl;
import io.github.noncontextual.playerecho.move.FlightRoutes;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.control.nav.Path;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** AC-FLIGHT-WATER-1（群 N21）：地面路剩下的部分有游泳边 = 过水；走过去的那段不算。偏好飞行的兵据此先飞、航线最短降到 16 格 */
class PathSwimsTest {
    static Path.Step step(int x, Moves.Kind k) {
        return new Path.Step(x, 64, 0, k, null);
    }

    @Test void theRemainingPathCrossesWater() {
        Path p = new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.WALK), step(2, Moves.Kind.SWIM), step(3, Moves.Kind.SWIM), step(4, Moves.Kind.WALK)), true);
        assertTrue(SwimControl.swims(p, 0));
        assertTrue(SwimControl.swims(p, 3));
        assertFalse(SwimControl.swims(p, 4), "the river is behind");
        assertFalse(SwimControl.swims(null, 0), "no path");
        assertFalse(SwimControl.swims(new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.WALK)), true), 0), "dry route");
        assertTrue(FlightRoutes.MIN_LEG_WATER < FlightRoutes.MIN_LEG);
    }

    /** AC-FLIGHT-BRIDGE-1（作者 2026-11-17）：剩下的路要放块（搭路 / 垫高 / 阶梯）= 要搭；挖开与跳坑不算，走过去的那段不算 */
    @Test void theRemainingPathPlacesBlocks() {
        Path p = new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.WALK),
                new Path.Step(2, 64, 0, Moves.Kind.BRIDGE, new long[]{Moves.pack(2, 63, 0)}), step(3, Moves.Kind.WALK)), true);
        assertTrue(Navigator.builds(p, 0));
        assertTrue(Navigator.builds(p, 2));
        assertFalse(Navigator.builds(p, 3), "the bridge is behind");
        assertFalse(Navigator.builds(null, 0), "no path");
        assertFalse(Navigator.builds(new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.PARKOUR), step(5, Moves.Kind.WALK)), true), 0), "jumping a gap places nothing");
        assertFalse(Navigator.builds(new Path(List.of(step(0, Moves.Kind.START), new Path.Step(1, 64, 0, Moves.Kind.BREAK, new long[]{Moves.pack(1, 64, 0)})), true), 0), "digging places nothing");
        assertTrue(Navigator.builds(new Path(List.of(step(0, Moves.Kind.START), new Path.Step(0, 65, 0, Moves.Kind.PILLAR, new long[]{Moves.pack(0, 64, 0)})), true), 0), "pillar");
        assertTrue(FlightRoutes.MIN_LEG_GAP < FlightRoutes.MIN_LEG_WATER);
    }

    /**
     * 短程跳的纯滑翔条件（2026-11-17 下午起按原版滑翔物理推演，取代 1.5 ×（落差 + 1））：坑沿起跳、坑宽 = 落点距离 − 2、对岸低 drop 格，开翼起点按低 0.5 格（REACH_MARGIN）。
     * 11-17 上午 GameTest 的实测（低 3 格、13.3 格远的落点滑不到）推演也判滑不到
     */
    @Test void downhillGapsGlideLevelGapsUseARocket() {
        // 规划留 0.5 格高度余量（FlightRoutes.REACH_MARGIN）
        assertTrue(glides(6, 3));
        assertTrue(glides(4, 2));
        assertFalse(glides(13.3, 3), "11-17 repro: 3 lower, 13.3 away ended 1 block under the far edge");
        assertFalse(glides(10, 0), "level: rocket");
        assertFalse(glides(10, -2), "uphill");
        // 疾跑起跳、跳顶开翼（作者 11-17 录像：开翼高出沿口 1.2、水平 0.26）多出约 1.4 格高度：同一个 13.3 格、低 3 格的坑滑得到，同层与往上照旧要烟花
        assertTrue(glidesSprinting(13.3, 3), "sprint-jump launch: 3 lower, 13.3 away glides");
        assertTrue(glidesSprinting(6, 3));
        assertFalse(glidesSprinting(10, 0), "level: rocket");
        assertFalse(glidesSprinting(10, -2), "uphill");
    }

    private static boolean glides(double length, double drop) { return glides(length, drop, false); }

    private static boolean glidesSprinting(double length, double drop) { return glides(length, drop, true); }

    private static boolean glides(double length, double drop, boolean sprint) {
        int far = (int) Math.floor(length - 2);
        io.github.noncontextual.playerecho.brain.core.GlideHop.Clear open = (a, b, m) -> {
            double x0 = Math.min(a.x(), b.x()) - 0.3 - m, x1 = Math.max(a.x(), b.x()) + 0.3 + m, y0 = Math.min(a.y(), b.y()) - m, y1 = Math.max(a.y(), b.y()) + 0.6 + m;
            for (int x = (int) Math.floor(x0); x <= (int) Math.floor(x1 - 1e-9); x++)
                for (int y = (int) Math.floor(y0); y <= (int) Math.floor(y1 - 1e-9); y++)
                    if (x < 0 ? y < 0 : x >= far && y < -drop) return false;
            return true;
        };
        return FlightRoutes.glideReaches(new io.github.noncontextual.playerecho.brain.core.Vec3(-0.5, 0, 0.5), 1, 0, 0.5,
                new io.github.noncontextual.playerecho.brain.core.Vec3(length - 0.5, -drop, 0.5), open, sprint);
    }

    /** AC-SWIM-AIR-1：搜索穷尽、半截路停在水里 = 只通到水里出不去，不接受；预算用完的半截路、到终点的路、干地上的半截路照收 */
    @Test void anExhaustedPartialPathEndingInWaterIsADeadEnd() {
        Path wet = new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.WALK), step(2, Moves.Kind.SWIM)), false);
        assertTrue(SwimControl.wetDeadEnd(wet, io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.EXHAUSTED));
        assertFalse(SwimControl.wetDeadEnd(wet, io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.PARTIAL), "budget ran out: may still lead on");
        assertFalse(SwimControl.wetDeadEnd(new Path(wet.steps(), true), io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.EXHAUSTED), "complete");
        Path dry = new Path(List.of(step(0, Moves.Kind.START), step(1, Moves.Kind.SWIM), step(2, Moves.Kind.WALK)), false);
        assertFalse(SwimControl.wetDeadEnd(dry, io.github.noncontextual.playerecho.brain.control.nav.PathSearch.Status.EXHAUSTED), "ends on land");
    }
}
