package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跟随起飞请求的执行前提。11-21 起飞不飞由选路 M0 定（o11_decision_registry #35-#39）：旧的「搭路改飞 overBridge / minLeg」两组断言作废
 * （作者 11-20 movement_fit_o11 §9-4：距离经 T 进来、不留门槛；§9-5：过地形手段统一进效用），改验「M0 选中的飞照旧受执行前提约束、不被排队 / 垫柱挡」
 */
class BridgeFlightTest {
    @Test void chosenFlightIsRequestedRegardlessOfQueueOrPillar() {
        assertTrue(BridgeFlight.requested(true, true, false, false, false, false, false, false, false, true, true), "M0 chose a pure glide: no rockets needed");
        assertTrue(BridgeFlight.requested(true, true, true, false, false, true, true, false, false, true, true), "bridge-head queue / pillar path do not hold it on the ground");
    }

    @Test void noChoiceNoTakeOff() {
        assertFalse(BridgeFlight.requested(true, true, true, false, false, false, false, false, false, false, false),
                "equipped, following, not chosen, no hard path: walk (no distance gate decides flight any more)");
    }

    @Test void executionPreconditionsStillBlock() {
        assertFalse(BridgeFlight.requested(false, true, true, false, false, false, false, false, false, true, true), "retry gate closed (repeated misses)");
        assertFalse(BridgeFlight.requested(true, true, true, false, true, false, false, false, false, true, true), "engaged in combat");
        assertTrue(BridgeFlight.requested(true, true, true, true, true, false, false, false, false, true, false), "horn call flies through enemies");
        assertFalse(BridgeFlight.requested(true, false, true, false, false, false, false, false, true, false, false), "not following");
    }

    @Test void hardPathForSoldiersOutsideM0() {
        assertTrue(BridgeFlight.requested(true, true, true, false, false, false, false, false, true, false, false));
        assertFalse(BridgeFlight.requested(true, true, false, false, false, false, false, false, true, false, false), "hard path still needs rockets");
    }
}
