package io.github.noncontextual.playerecho.brain.control.nav;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 起跳包络（ledge_guard §3）：轨迹外扩 margin 扫到的列里有没有悬崖列；身体中心到最近悬崖列的距离 */
class LedgeEnvelopeTest {
    /** 3 格宽（z = 0..2）、x = -10..30 的屋顶条，顶面 y = 0（脚在 y = 0），两侧 40 格深 */
    private static PathSearchTest.Grid strip() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        g.box(-14, -40, -5, 34, 3, 7, Cell.OPEN);
        g.box(-10, -1, 0, 30, -1, 2, Cell.SOLID);
        return g;
    }

    private static long hit(PathSearchTest.Grid g, double[][] path, double margin) {
        double[] xs = new double[path.length], zs = new double[path.length];
        for (int i = 0; i < path.length; i++) {
            xs[i] = path[i][0];
            zs[i] = path[i][1];
        }
        return LedgeEnvelope.hit(g, 0, xs, zs, path.length, margin, 3, 64);
    }

    @Test
    void aJumpAlongTheMiddleOfAThreeWideStripIsClearAtTheMeasuredMargins() {
        double[][] middle = {{0.5, 1.5}, {1.5, 1.5}, {2.5, 1.5}, {3.5, 1.5}, {4.2, 1.5}};
        for (double m : new double[]{0.75, 1.04, 1.17}) assertEquals(LedgeEnvelope.NONE, hit(strip(), middle, m), "margin " + m);
        // 1.5 = 中线到两侧悬崖列的距离：再大就扫到了
        assertNotEquals(LedgeEnvelope.NONE, hit(strip(), middle, 1.51));
    }

    @Test
    void aJumpAlongTheSideColumnTouchesTheDrop() {
        double[][] side = {{0.5, 0.5}, {2.5, 0.5}, {4.2, 0.6}};
        long k = hit(strip(), side, 0.75);
        assertNotEquals(LedgeEnvelope.NONE, k);
        assertEquals(-1, LedgeEnvelope.unpackZ(k), "the drop column on the -z side");
    }

    @Test
    void aJumpThatLandsInAGapIsSeenAtAnyMargin() {
        PathSearchTest.Grid g = strip();
        g.box(5, -1, 0, 5, -1, 2, Cell.OPEN);
        double[][] intoGap = {{3.5, 1.5}, {4.5, 1.5}, {5.5, 1.5}};
        long k = hit(g, intoGap, 0.01);
        assertEquals(5, LedgeEnvelope.unpackX(k));
    }

    @Test
    void lowStepsAndWaterAreNotDrops() {
        PathSearchTest.Grid g = new PathSearchTest.Grid();
        g.box(-6, -40, -6, 6, 3, 6, Cell.OPEN);
        g.box(-6, -1, -6, 6, -1, 6, Cell.SOLID);
        // 一侧低 3 格（maxFall 内），另一侧 40 格深但底下是水
        g.box(2, -1, -6, 6, -1, 6, Cell.OPEN);
        g.box(2, -4, -6, 6, -4, 6, Cell.SOLID);
        g.box(-6, -39, -6, -2, -1, 6, Cell.OPEN);
        g.box(-6, -40, -6, -2, -40, 6, Cell.WATER);
        double[][] hop = {{0.5, 0.5}, {1.0, 0.5}};
        assertEquals(LedgeEnvelope.NONE, hit(g, hop, 1.17));
        assertEquals(Double.POSITIVE_INFINITY, LedgeEnvelope.nearest(g, 0.5, 0, 0.5, 2, 3, 64));
    }

    @Test
    void nearestMeasuresFromTheCentreToTheColumnSquare() {
        PathSearchTest.Grid g = strip();
        assertEquals(0.5, LedgeEnvelope.nearest(g, 0.5, 0, 0.5, 2, 3, 16), 1e-9);
        assertEquals(1.5, LedgeEnvelope.nearest(g, 0.5, 0, 1.5, 2, 3, 16), 1e-9);
        assertEquals(0, LedgeEnvelope.nearest(g, 0.5, 0, -0.2, 2, 3, 16), 1e-9, "centre already over the drop column");
        assertEquals(Double.POSITIVE_INFINITY, LedgeEnvelope.nearest(g, 0.5, 0, 1.5, 1.4, 3, 16), "nothing within r");
    }
}
