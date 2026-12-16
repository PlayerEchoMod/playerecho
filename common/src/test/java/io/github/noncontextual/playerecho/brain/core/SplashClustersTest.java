package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 喷隐身合用一瓶（stance_v3 §5，AC-STANCE3-7）：团内两两 ≤ 3 格、同维度；每团离团心最近的有药兵扔脚下，其余不扔；单独的按习惯 */
class SplashClustersTest {
    private static SplashClusters.Member m(String n, double x, double z, boolean potion) {
        return new SplashClusters.Member(n, "overworld", x, 64, z, potion);
    }

    @Test
    void threeHuddledSoldiersShareOnePotionAndTheCentreOneThrows() {
        var roles = SplashClusters.assign(List.of(m("a", 0, 0, true), m("b", 2, 0, true), m("c", 1, 0.5, true)), SplashClusters.RADIUS);
        assertEquals(Map.of("a", SplashClusters.Role.SKIP, "b", SplashClusters.Role.SKIP, "c", SplashClusters.Role.FEET), roles, "c is nearest the centre (1, 0.17)");
    }

    @Test
    void spreadSoldiersEachThrowTheirOwn() {
        var roles = SplashClusters.assign(List.of(m("a", 0, 0, true), m("b", 10, 0, true), m("c", 0, 10, false)), SplashClusters.RADIUS);
        assertEquals(SplashClusters.Role.SOLO, roles.get("a"));
        assertEquals(SplashClusters.Role.SOLO, roles.get("b"));
        assertEquals(SplashClusters.Role.SOLO, roles.get("c"), "alone without a potion: skips as before (no potion = done at once)");
    }

    @Test
    void pairwiseDistanceAndWorldBoundTheCluster() {
        // a–b 3 格、b–c 3 格、a–c 6 格：链上的不算一团（两两 ≤ 3）
        var chain = SplashClusters.assign(List.of(m("a", 0, 0, true), m("b", 3, 0, true), m("c", 6, 0, true)), SplashClusters.RADIUS);
        assertEquals(SplashClusters.Role.SOLO, chain.get("c"), "c is 6 blocks from a: its own cluster");
        assertEquals(1, chain.values().stream().filter(r -> r == SplashClusters.Role.FEET).count(), "a and b share one: " + chain);
        var worlds = SplashClusters.assign(List.of(m("a", 0, 0, true), new SplashClusters.Member("b", "nether", 0, 64, 0, true)), SplashClusters.RADIUS);
        assertEquals(Map.of("a", SplashClusters.Role.SOLO, "b", SplashClusters.Role.SOLO), worlds, "same spot in another world is not close");
    }

    @Test
    void onlyAPotionHolderThrowsAndAPotionlessClusterSkips() {
        var roles = SplashClusters.assign(List.of(m("a", 0, 0, false), m("b", 2.5, 0, true), m("c", 1, 0, false)), SplashClusters.RADIUS);
        assertEquals(SplashClusters.Role.FEET, roles.get("b"), "the nearest-to-centre soldier has no potion: the nearest holder throws");
        assertEquals(SplashClusters.Role.SKIP, roles.get("a"));
        var none = SplashClusters.assign(List.of(m("a", 0, 0, false), m("b", 1, 0, false)), SplashClusters.RADIUS);
        assertFalse(none.containsValue(SplashClusters.Role.FEET), "nobody to throw");
        assertEquals(roles, SplashClusters.assign(List.of(m("c", 1, 0, false), m("b", 2.5, 0, true), m("a", 0, 0, false)), SplashClusters.RADIUS),
                "the input order does not change the result");
    }
}
