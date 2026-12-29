package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.WeaponLane;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S4：矛线判定换次序后，返回值与「对录像带有副作用的 seenBox 调用」（非 quiet 的人）的序列都与改前相同 */
class SpearLaneOrderTest {
    @Test
    void reorderedLaneMatchesOldResultAndSideEffects() {
        Random r = new Random(3);
        int skippedRays = 0, hits = 0;
        for (int round = 0; round < 50000; round++) {
            int n = r.nextInt(40);
            List<Integer> cands = new ArrayList<>();
            boolean[] quiet = new boolean[n], see = new boolean[n], box = new boolean[n];
            double pSee = r.nextDouble(), pBox = r.nextDouble() * 0.2, pQuiet = r.nextDouble();
            for (int i = 0; i < n; i++) {
                cands.add(i);
                quiet[i] = r.nextDouble() < pQuiet;
                see[i] = r.nextDouble() < pSee;
                box[i] = r.nextDouble() < pBox;
            }
            List<Integer> oldCalls = new ArrayList<>(), newCalls = new ArrayList<>();
            int[] rays = {0, 0};
            // 改前：先对全部人求视线（只读），再对看得见的依次判碰撞箱
            List<Integer> visible = new ArrayList<>();
            for (int i : cands) { rays[0]++; if (see[i]) visible.add(i); }
            boolean old = false;
            for (int i : visible) {
                if (!quiet[i]) oldCalls.add(i);
                if (box[i]) { old = true; break; }
            }
            boolean now = WeaponLane.blocked(cands, 1, i -> quiet[i], i -> { rays[1]++; return see[i]; }, i -> {
                if (!quiet[i]) newCalls.add(i);
                return box[i] ? 1 : 0;
            }) != 0;
            assertEquals(old, now);
            assertEquals(oldCalls, newCalls);
            if (now) hits++;
            skippedRays += rays[0] - rays[1];
        }
        assertTrue(hits > 1000 && skippedRays > 100000);
    }
}
