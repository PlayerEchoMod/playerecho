package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.DeployPlan;
import io.github.noncontextual.playerecho.deploy.GateRules;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-STRIKE-1（单元部分）：分批式默认参数的节拍与改动前的固定常量逐 tick 相同；参数生效；单波不走波次 */
class DeployPlanTest {
    /** 改动前 StrikeJob 的常量（1724652），只在这里留一份作对照 */
    private static final int[] OLD_WAVES = {40, 60, 80, 100, 120, 140};
    private static final int OLD_COMMAND_WAVE = 160;

    @Test
    void defaultBatchMatchesOldWaves() {
        DeployPlan p = DeployPlan.of(new StrikeSettings());
        assertEquals(new DeployPlan(StrikeSettings.Deploy.BATCH, 1, 20), p);
        assertEquals(OLD_COMMAND_WAVE, p.commandTick());
        for (int b = 0; b <= 300; b++) {
            final int t = b;
            boolean oldWave = Arrays.stream(OLD_WAVES).anyMatch(w -> w == t);
            assertEquals(oldWave ? 1 : 0, p.perGate(b), "tick " + b);
            assertEquals(b > OLD_COMMAND_WAVE, p.batchOver(b), "tick " + b);
        }
    }

    @Test
    void batchParametersApply() {
        DeployPlan p = new DeployPlan(StrikeSettings.Deploy.BATCH, 3, 10);
        assertEquals(100, p.commandTick());
        int waves = 0;
        for (int b = 0; b <= 200; b++) {
            if (p.perGate(b) > 0) {
                assertEquals(3, p.perGate(b));
                assertEquals(0, (b - 40) % 10, "tick " + b);
                waves++;
            }
        }
        assertEquals(DeployPlan.WAVES, waves);
        assertFalse(p.batchOver(100));
        assertTrue(p.batchOver(101));
    }

    /** AC-SCALE-WAVES-1 ①：W = max(6, ⌈n ÷ (每波每门 × 门数)⌉)（作者 11-07） */
    @Test
    void wavesGrowWithHeadcount() {
        StrikeSettings s = new StrikeSettings();
        DeployPlan big = DeployPlan.of(s, 700, 8);
        assertEquals(88, big.waves());
        assertEquals(40 + 88 * 20, big.commandTick());
        s.deployWave = 8;
        assertEquals(11, DeployPlan.of(s, 700, 8).waves());
        s.deployWave = 1;
        assertEquals(DeployPlan.of(s), DeployPlan.of(s, 48, 8), "48 or fewer with 8 gates: the old six waves");
        assertEquals(DeployPlan.WAVES, DeployPlan.of(s, 0, 0).waves());
        for (int n : new int[]{1, 49, 300, 500, 700})
            for (int gates : new int[]{1, 2, 8, 128})
                for (int wave : new int[]{1, 3, 8}) {
                    s.deployWave = wave;
                    DeployPlan p = DeployPlan.of(s, n, gates);
                    int sent = 0;
                    for (int b = 0; b < p.commandTick(); b++) sent += p.perGate(b) * gates;
                    assertTrue(sent >= n, "normal waves carry all " + n + " (gates " + gates + ", wave " + wave + ")");
                    assertTrue(p.waves() == DeployPlan.WAVES || sent - n < wave * gates, "no spare wave beyond the minimum six");
                }
        s.deploy = StrikeSettings.Deploy.SURGE;
        assertEquals(-1, DeployPlan.of(s, 700, 8).commandTick());
    }

    @Test
    void surgeHasNoWaves() {
        DeployPlan p = new DeployPlan(StrikeSettings.Deploy.SURGE, 1, 20);
        assertTrue(p.surge());
        assertEquals(-1, p.commandTick());
        for (int b = 0; b <= 300; b++) {
            assertEquals(0, p.perGate(b));
            assertFalse(p.batchOver(b));
        }
    }

    /** S6.1：成对走出没有波次；一座门的下一对要等上一对走开、最短隔 pairGap、最多等 pairWait；三个值各是各的 */
    @Test
    void pairsHaveNoWavesAndWaitForTheLastPair() {
        DeployPlan p = new DeployPlan(StrikeSettings.Deploy.PAIRS, 1, 20);
        assertTrue(p.pairs() && !p.surge() && !p.batch());
        assertEquals(-1, p.commandTick());
        for (int b = 0; b <= 300; b++) {
            assertEquals(0, p.perGate(b));
            assertFalse(p.batchOver(b));
        }
        assertFalse(DeployPlan.pairDue(19, true, 20, 60), "not before the minimum gap, even with the gate clear");
        assertTrue(DeployPlan.pairDue(20, true, 20, 60));
        assertFalse(DeployPlan.pairDue(59, false, 20, 60), "the last pair still stands in the doorway");
        assertTrue(DeployPlan.pairDue(60, false, 20, 60), "the wait is bounded");
        assertTrue(DeployPlan.pairDue(Integer.MAX_VALUE / 2, true, 20, 60), "a gate that has not sent yet");
        DeployPlan batch = new DeployPlan(StrikeSettings.Deploy.BATCH, 3, 10, 9);
        assertEquals(new DeployPlan(StrikeSettings.Deploy.PAIRS, 3, 10, 9), batch.with(StrikeSettings.Deploy.PAIRS));
        assertTrue(batch.batch() && !batch.pairs() && batch.with(StrikeSettings.Deploy.BATCH) == batch);
        assertTrue(new DeployPlan(StrikeSettings.Deploy.SURGE, 1, 20).surge() && !new DeployPlan(StrikeSettings.Deploy.SURGE, 1, 20).batch());
    }

    /** S6.1 / S6.4：能选哪几种节拍是阵营数据。NULL 三种、缺省分批；下界王国只有成对；珍珠方式没有成对，存着的成对换成分批 */
    @Test
    void cadencesComeFromTheFactionFile() {
        assertEquals(java.util.List.of(StrikeSettings.Deploy.BATCH, StrikeSettings.Deploy.SURGE, StrikeSettings.Deploy.PAIRS), GateRules.forFaction("null").cadences());
        assertEquals(StrikeSettings.Deploy.BATCH, GateRules.forFaction("null").def());
        // 作者 11-15「clown 也可以三种出兵」：三种都能选，缺省成对
        assertEquals(java.util.List.of(StrikeSettings.Deploy.BATCH, StrikeSettings.Deploy.SURGE, StrikeSettings.Deploy.PAIRS), GateRules.forFaction("nether").cadences());
        assertEquals(StrikeSettings.Deploy.PAIRS, GateRules.forFaction("nether").def());
        assertEquals(GateRules.DEFAULT, GateRules.forFaction("no_such_faction"));
        StrikeSettings s = new StrikeSettings();
        assertEquals(StrikeSettings.Deploy.BATCH, s.cadence(GateRules.forFaction("null")));
        assertEquals(StrikeSettings.Deploy.BATCH, s.cadence(GateRules.forFaction("nether")), "the Nether Kingdom uses what the setting holds");
        s.deploy = StrikeSettings.Deploy.PAIRS;
        assertEquals(StrikeSettings.Deploy.PAIRS, s.cadence(GateRules.forFaction("null")));
        s.switchTransport(StrikeSettings.Transport.PEARL);
        // 作者 11-15「珍珠应当也只有一波的」
        assertEquals(StrikeSettings.Deploy.SURGE, s.deploy, "the pearl transport has one wave only");
        s.deploy = StrikeSettings.Deploy.PAIRS;
        assertEquals(StrikeSettings.Deploy.SURGE, s.cadence(GateRules.forFaction("null")), "pairs is never used with pearls");
        s.clamp();
        assertEquals(StrikeSettings.Deploy.SURGE, s.deploy, "and is not kept in the setting");
        s.switchTransport(StrikeSettings.Transport.GATE);
        assertEquals(StrikeSettings.Deploy.PAIRS, s.deploy, "the gate transport remembers pairs");
        assertEquals(20, GateRules.forFaction("nether").pairGap());
        assertEquals(2, GateRules.forFaction("nether").pairStep());
    }
}
