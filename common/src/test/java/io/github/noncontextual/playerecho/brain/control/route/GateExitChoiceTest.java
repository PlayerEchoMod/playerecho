package io.github.noncontextual.playerecho.brain.control.route;

import io.github.noncontextual.playerecho.brain.core.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class GateExitChoiceTest {
    @Test
    void noExitsMeansNoReachableGate() {
        assertNull(GateExitChoice.choose(List.of(), new Vec3(0, 64, 0), GateExitChoice.Weights.DEFAULT, null));
    }

    @Test
    void closestWinsWhenNobodyQueues() {
        var near = new GateExitChoice.Exit(1, new Vec3(5, 64, 0), 0, 0);
        var far = new GateExitChoice.Exit(2, new Vec3(40, 64, 0), 0, 0);
        assertEquals(1, GateExitChoice.choose(List.of(far, near), new Vec3(0, 64, 0), GateExitChoice.Weights.DEFAULT, null).id());
    }

    /** 作者用例：32 扇门围着目标，20 人依次进门，出口不能只有一扇；单扇最多不超过 25% */
    @Test
    void twentyArrivalsSpreadOverManyOfThirtyTwoGates() {
        Random r = new Random(7);
        Vec3 target = new Vec3(0, 64, 0);
        List<Vec3> gates = new ArrayList<>();
        for (int i = 0; i < 32; i++) gates.add(new Vec3(r.nextDouble() * 80 - 40, 64, r.nextDouble() * 80 - 40));
        Map<Long, Integer> used = new HashMap<>();
        for (int n = 0; n < 20; n++) {
            List<GateExitChoice.Exit> all = new ArrayList<>();
            for (int i = 0; i < gates.size(); i++) all.add(new GateExitChoice.Exit(i, gates.get(i), used.getOrDefault((long) i, 0), 0));
            List<GateExitChoice.Exit> cands = GateExitChoice.nearest(all, target, 8);
            double[] eps = new double[cands.size()];
            for (int i = 0; i < eps.length; i++) eps[i] = r.nextDouble() * 2 - 1;
            var x = GateExitChoice.choose(cands, target, GateExitChoice.Weights.DEFAULT, eps);
            used.merge(x.id(), 1, Integer::sum);
        }
        assertTrue(used.size() >= 6, "exits used: " + used);
        assertTrue(used.values().stream().allMatch(c -> c <= 5), "max share > 25%: " + used);
    }

    /** §12.1 #4：TNT 矿车的高空浮空门并入门网，但地面上的目标不该被送上去 */
    @Test
    void groundTargetSkipsHighFloatingTntGate() {
        Vec3 ground = new Vec3(0, 64, 0);
        var sky = new GateExitChoice.Exit(1, new Vec3(2, 100, 0), 0, 0);
        var walk = new GateExitChoice.Exit(2, new Vec3(30, 64, 0), 0, 0);
        List<GateExitChoice.Exit> cands = GateExitChoice.grounded(List.of(sky, walk), ground);
        assertEquals(List.of(walk), cands, "比目标高出 16 格以上的浮空门先剔掉");
        assertEquals(2, GateExitChoice.choose(GateExitChoice.nearest(List.of(sky, walk), ground, 1), ground, GateExitChoice.Weights.DEFAULT, null).id(),
                "即使不剔，高差惩罚也把 36 格高的门排到 30 格远的地面门后面");
    }

    @Test
    void airborneTargetStillUsesFloatingGate() {
        Vec3 air = new Vec3(0, 98, 0);
        var sky = new GateExitChoice.Exit(1, new Vec3(2, 100, 0), 0, 0);
        var walk = new GateExitChoice.Exit(2, new Vec3(30, 64, 0), 0, 0);
        assertEquals(2, GateExitChoice.grounded(List.of(sky, walk), air).size(), "目标在高处：浮空门不剔");
        assertEquals(1, GateExitChoice.choose(List.of(sky, walk), air, GateExitChoice.Weights.DEFAULT, null).id(), "高处目标照常借浮空门");
    }

    @Test
    void onlyHighGatesLeftAreKeptRatherThanStranding() {
        var sky = new GateExitChoice.Exit(1, new Vec3(2, 120, 0), 0, 0);
        assertEquals(List.of(sky), GateExitChoice.grounded(List.of(sky), new Vec3(0, 64, 0)), "剔完一扇不剩时原样返回");
    }

    @Test
    void smallStepsAreNotPenalised() {
        Vec3 t = new Vec3(0, 64, 0);
        assertEquals(5.0, GateExitChoice.reach(new Vec3(3, 68, 0), t, GateExitChoice.Weights.DEFAULT), 1e-9, "4 格以内的高差只算直线距离");
        assertEquals(Math.sqrt(9 + 100) + 4 * 6, GateExitChoice.reach(new Vec3(3, 74, 0), t, GateExitChoice.Weights.DEFAULT), 1e-9);
    }

    @Test
    void predictionUsesTheQueueAndRefillsTheNearestExitsAfterExcludingTheEntrance() {
        var target = new Vec3(0, 64, 0);
        var closest = new GateExitChoice.Exit(0, new Vec3(1, 64, 0), 4, 0);
        var open = new GateExitChoice.Exit(1, new Vec3(8, 64, 0), 0, 0);
        var next = new GateExitChoice.Exit(2, new Vec3(10, 64, 0), 0, 0);
        var all = List.of(next, closest, open);
        var near = GateExitChoice.shortlist(all, target, 2);
        assertEquals(List.of(closest, open), near);
        assertSame(open, GateExitChoice.forecast(all, near, target, 2, next.id()));
        assertSame(next, GateExitChoice.forecast(all, near, target, 2, open.id()));
        assertSame(open, GateExitChoice.forecast(all, near, target, 2, closest.id()));
        var clear = new GateExitChoice.Exit(0, closest.at(), 0, 0);
        var later = List.of(next, clear, open);
        assertSame(clear, GateExitChoice.forecast(later, GateExitChoice.shortlist(later, target, 2), target, 2, next.id()));
        assertSame(closest, GateExitChoice.forecast(all, GateExitChoice.shortlist(all, target, 1), target, 1, next.id()));
        assertEquals(List.of(closest, open), near);
    }

    @Test
    void theOnlyLowGateCanBeTheEntranceButCannotBeItsOwnExit() {
        var target = new Vec3(0, 64, 0);
        var low = new GateExitChoice.Exit(0, target, 0, 0);
        var sky = new GateExitChoice.Exit(1, new Vec3(0, 120, 0), 0, 0);
        var all = List.of(sky, low);
        var near = GateExitChoice.shortlist(all, target, 8);
        assertSame(sky, GateExitChoice.forecast(all, near, target, 8, low.id()));
        assertSame(low, GateExitChoice.forecast(all, near, target, 8, sky.id()));
        assertNull(GateExitChoice.forecast(List.of(low), List.of(low), target, 8, low.id()));
    }

    @Test
    void riskPushesAway() {
        var safe = new GateExitChoice.Exit(1, new Vec3(10, 64, 0), 0, 0);
        var hot = new GateExitChoice.Exit(2, new Vec3(5, 64, 0), 0, 40);
        assertEquals(1, GateExitChoice.choose(List.of(hot, safe), new Vec3(0, 64, 0), GateExitChoice.Weights.DEFAULT, null).id());
    }
}
