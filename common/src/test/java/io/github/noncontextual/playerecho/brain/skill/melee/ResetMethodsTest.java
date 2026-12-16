package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.ResolvedProfile;
import io.github.noncontextual.playerecho.brain.assign.HabitDraw;
import io.github.noncontextual.playerecho.brain.assign.GaitDraw;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 重置做法（docs/SKILLS.md §4.7 重置与暴击做法总表）：潜行 / 举盾重置的按键时间线、人群里的份额（W / S 仍为主） */
class ResetMethodsTest {
    @Test
    void blockingMethodsKeepWAndSprintHeld() {
        SprintHit.Plan shift = new SprintHit.Plan(false, false, 0, 0, 2, SprintHit.Reset.SHIFT);
        assertEquals(SprintHit.Keys.SHIFT, SprintHit.keys(shift, 0, true, true, false), "命中那一 tick 就按住潜行（W、疾跑键照按）");
        assertEquals(SprintHit.Keys.SHIFT, SprintHit.keys(shift, 1, true, false, false), "服务端标志同步回来的那一 tick 还挡着");
        assertEquals(new SprintHit.Keys(new Move(1, 0), true, false), SprintHit.keys(shift, 2, true, false, false), "松开潜行，按回疾跑");
        assertNull(SprintHit.keys(shift, 3, true, true, false), "续上就结束");
        SprintHit.Plan shield = new SprintHit.Plan(false, false, 0, 1, 3, SprintHit.Reset.SHIELD);
        assertNull(SprintHit.keys(shield, 0, true, true, false), "起点 1：命中那一 tick 不动");
        assertEquals(SprintHit.Keys.SHIELD, SprintHit.keys(shield, 1, true, false, false));
        assertEquals(SprintHit.Keys.SHIELD, SprintHit.keys(shield, 3, true, false, true));
        assertEquals(new SprintHit.Keys(new Move(1, 0), true, true), SprintHit.keys(shield, 4, true, false, true), "按回疾跑那一 tick 同捆松盾");
    }

    @Test
    void populationMixKeepsWAndSDominant() {
        ResolvedProfile legacy = ContentRegistry.get().unit("null", null);
        Map<SprintHit.Reset, Integer> n = new EnumMap<>(SprintHit.Reset.class);
        int units = 2000, shiftUsers = 0, shieldUsers = 0, hits = 0;
        for (int i = 0; i < units; i++) {
            HabitDraw.Result r = GaitDraw.draw(HabitDraw.draw(legacy, Rng.seeded(i)), Rng.seeded(i ^ GaitDraw.SEED));
            if (r.profile().num("tap.shiftShare", 0) > 0) shiftUsers++;
            if (r.profile().num("tap.shieldShare", 0) > 0) shieldUsers++;
            Rng rng = Rng.seeded(7_000 + i);
            for (int h = 0; h < 20; h++) {
                SprintHit.Plan p = SprintHit.plan(r.profile(), rng, true);
                if (p.noReset()) continue;
                n.merge(p.how(), 1, Integer::sum);
                hits++;
            }
        }
        System.out.printf("reset methods per hit (shield in offhand): %s of %d; shift users %d, shield users %d of %d%n", n, hits, shiftUsers, shieldUsers, units);
        double w = n.getOrDefault(SprintHit.Reset.W, 0) / (double) hits, s = n.getOrDefault(SprintHit.Reset.S, 0) / (double) hits;
        double shift = n.getOrDefault(SprintHit.Reset.SHIFT, 0) / (double) hits, shield = n.getOrDefault(SprintHit.Reset.SHIELD, 0) / (double) hits;
        assertTrue(w > 0.70 && s > 0.08 && shift > 0.01 && shield > 0.02 && shift < 0.08 && shield < 0.10, "W 仍为主，S 其次，潜行 / 举盾少数");
        assertEquals(0.08, shiftUsers / (double) units, 0.02);
        assertEquals(0.15, shieldUsers / (double) units, 0.025);
    }
}
