package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.deploy.GateSkills.Action;
import io.github.noncontextual.playerecho.deploy.GateSkills.Army;
import io.github.noncontextual.playerecho.deploy.GateSkills.Config;
import io.github.noncontextual.playerecho.deploy.GateSkills.RowDef;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static io.github.noncontextual.playerecho.deploy.GateSkills.*;
import static org.junit.jupiter.api.Assertions.*;

/** ontology §9 门技能的数字：固定种子的场景，世界换成一张在场 / 待命表（Sim），动作按 GateSkillRunner 的语义落到表上 */
class GateSkillsTest {
    static final Config ALL = Config.of(List.of("refill", "popWave", "raid", "antiAir"), "surge", 6);

    /** 假世界：Stage 一 tick 后进待命，Wave 从待命出到在场，Exit 移出待命；raidUses 由测试写 */
    static final class Sim implements View {
        final Map<String, Integer> field = new HashMap<>(), staged = new HashMap<>(), uses = new HashMap<>();
        final List<Action> log = new ArrayList<>();
        int spawned;

        public int field(String row) { return field.getOrDefault(row, 0); }

        public int staged(String row) { return staged.getOrDefault(row, 0); }

        public int raidUses(int batch) { return uses.getOrDefault("" + batch, 0); }

        void apply(List<Action> actions) {
            for (Action a : actions) {
                log.add(a);
                switch (a) {
                    case Action.Stage s -> { staged.merge(s.row(), s.n(), Integer::sum); spawned += s.n(); }
                    case Action.Wave w -> w.rows().forEach((r, n) -> {
                        staged.merge(r, -n, Integer::sum);
                        field.merge(r, n, Integer::sum);
                    });
                    case Action.Exit e -> staged.merge(e.row(), -e.n(), Integer::sum);
                    default -> {}
                }
            }
        }

        void kill(Army army, String row, int n) {
            for (int i = 0; i < n; i++) {
                field.merge(row, -1, Integer::sum);
                army.died(row);
            }
        }

        List<Wave> waves() { return log.stream().filter(a -> a instanceof Action.Wave).map(a -> (Action.Wave) a).map(w -> new Wave(w.rows(), w.pop())).toList(); }
    }

    record Wave(Map<String, Integer> rows, boolean pop) {}

    /** 召唤：按 initial 生成在场 + 待命（BossSummons 的首批） */
    static Army summon(Sim sim, int now, RowDef... rows) {
        for (RowDef r : rows) {
            int field = Math.min(r.count(), r.field());
            sim.field.put(r.id(), field);
            sim.staged.put(r.id(), initial(r.count(), r.field(), r.staged()) - field);
        }
        return Army.bot(ALL, List.of(rows), now);
    }

    static void run(Army a, Sim sim, int from, int to) {
        for (int t = from; t < to; t++) sim.apply(a.tick(t, sim));
    }

    @Test
    void stagedFormulaMatchesSection94() {
        assertEquals(8, stagedTarget(32, 16, 16, null), "Clown 士兵：在场满员时待命 = 维持在场的一半");
        assertEquals(16, stagedTarget(32, 8, 16, null), "在场 8：⌈24⌉ − 8 = 16，剩余够");
        assertEquals(4, stagedTarget(20, 16, 16, null), "剩余不够时先保在场：20 − 16");
        assertEquals(0, stagedTarget(16, 16, 16, null));
        assertEquals(0, stagedTarget(32, 30, 16, null), "溢出到 150% 以上不补待命，下限 0");
        assertEquals(1, stagedTarget(1, 0, 1, null), "人物行：剩余 1、维持 1");
        assertEquals(3, stagedTarget(10, 2, 2, 3), "预设写了维持待命数就用它");
        assertEquals(2, stagedTarget(4, 2, 2, 3), "覆盖值也受剩余约束");
        assertEquals(8, stagedTarget(INFINITE, 16, 16, null), "真人首领剩余无限，同一公式");
        assertEquals(24, initial(32, 16, null), "召唤时 Clown 士兵生成 16 在场 + 8 待命");
        assertEquals(21, initial(30, 14, null), "Spoke 士兵 30 / 14");
        assertEquals(1, initial(1, 1, null));
    }

    @Test
    void refillEveryTwoMinutesMergesRowDeficitsIntoOneWave() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null), new RowDef("m2", 1, 1, null), new RowDef("m3", 1, 1, null));
        sim.kill(a, "m1", 5);
        sim.kill(a, "m2", 1);
        run(a, sim, 0, REFILL_INTERVAL - 1);
        assertTrue(sim.waves().isEmpty(), "间隔没到不出兵");
        run(a, sim, REFILL_INTERVAL - 1, REFILL_INTERVAL + 1);
        assertEquals(List.of(new Wave(Map.of("m1", 5), false)), sim.waves(), "两行的缺口汇成一波；m2 人物剩余 0 不再生成，没有待命可出");
        assertEquals(27, a.remaining("m1"));
        assertEquals(0, a.remaining("m2"));
        assertEquals(16, sim.field("m1"));
        assertEquals(8, sim.staged("m1"), "取完按维持待命数现生成补回：min(27 − 16, 24 − 16) = 8");
        sim.kill(a, "m1", 3);
        run(a, sim, REFILL_INTERVAL + 1, 2 * REFILL_INTERVAL);
        assertEquals(1, sim.waves().size(), "下一波要再等满 2 分钟");
        run(a, sim, 2 * REFILL_INTERVAL, 2 * REFILL_INTERVAL + 1);
        assertEquals(new Wave(Map.of("m1", 3), false), sim.waves().get(1));
    }

    @Test
    void noDeficitMeansNoWaveButTheIntervalStillRuns() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        run(a, sim, 0, REFILL_INTERVAL + 1);
        assertTrue(sim.waves().isEmpty());
        assertEquals(2 * REFILL_INTERVAL, a.refillAt());
    }

    @Test
    void popWaveRefreshesRefillCooldownAndOverflowsTo150Percent() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        sim.kill(a, "m1", 2);
        run(a, sim, 0, 1000);
        assertEquals(10, sim.staged("m1"), "在场 14：待命目标 min(30 − 14, 24 − 14) = 10");
        int spawned = sim.spawned;
        sim.apply(a.popWave(1000, sim));
        assertEquals(List.of(new Wave(Map.of("m1", 10), true)), sim.waves(), "补到 ⌈1.5 × 16⌉ = 24：缺 2 + 溢出 8，全从待命出");
        assertEquals(spawned, sim.spawned, "本波不现生成");
        assertEquals(24, sim.field("m1"));
        assertEquals(1000 + REFILL_INTERVAL, a.refillAt(), "刷新补兵冷却");
        run(a, sim, 1000, 1000 + REFILL_INTERVAL + 1);
        assertEquals(1, sim.waves().size(), "溢出的不再补：在场 24 ≥ 维持 16，补兵波没有缺口");
        assertEquals(0, sim.staged("m1"), "待命目标 min(30 − 24, 24 − 24) = 0");
        sim.kill(a, "m1", 10);
        run(a, sim, 1000 + REFILL_INTERVAL + 1, 1000 + 2 * REFILL_INTERVAL + 1);
        assertEquals(new Wave(Map.of("m1", 2), false), sim.waves().get(1), "掉回维持数以下才恢复正常补：在场 14，缺 2");
    }

    @Test
    void popWaveFullStagedReachesExactly150Percent() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 40, 16, null));
        sim.staged.put("m1", 20);
        sim.apply(a.popWave(5, sim));
        assertEquals(24, sim.field("m1"), "⌈1.5 × 16⌉ = 24");
    }

    @Test
    void raidSpawnsNobodyOpensTwoBatchesAndRespectsItsCooldown() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        int before = sim.spawned;
        sim.apply(a.raid(100, sim));
        assertEquals(List.of(new Action.Raid(1, 2)), sim.log.stream().filter(x -> !(x instanceof Action.Stage)).toList());
        assertEquals(before, sim.spawned, "突袭不出兵、不扣剩余");
        assertEquals(32, a.remaining("m1"));
        assertTrue(a.raid(100 + RAID_COOLDOWN - 1, sim).isEmpty(), "冷却 1 分钟");
        assertEquals(List.of(new Action.Raid(3, 4)), a.raid(100 + RAID_COOLDOWN, sim));
    }

    @Test
    void raidCapOf18BatchesClosesTheLeastUsedGates() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        int t = 0;
        for (int i = 0; i < RAID_BATCH_CAP / RAID_BATCHES; i++, t += RAID_COOLDOWN) sim.apply(a.raid(t, sim));
        assertEquals(18, a.openRaids(), "同时至多 9 次突袭");
        Random rng = new Random(1217);
        for (int id = 1; id <= 18; id++) sim.uses.put("" + id, 5 + rng.nextInt(20));
        sim.uses.put("7", 0);
        sim.uses.put("12", 1);
        var next = a.raid(t, sim);
        assertEquals(List.of(new Action.CloseRaid(7), new Action.CloseRaid(12), new Action.Raid(19, 20)), next, "到上限后先关被 Bot 使用次数最少的门");
        assertEquals(18, a.openRaids());
        sim.uses.put("19", 0);
        sim.uses.put("20", 0);
        sim.uses.put("1", 0);
        assertEquals(List.of(new Action.CloseRaid(1), new Action.CloseRaid(19), new Action.Raid(21, 22)), a.raid(t + RAID_COOLDOWN, sim),
                "同次数关先开的");
    }

    /** 12-25 群友：补一两名兵也开满一批门，多出来的门没人走又不关 */
    @Test
    void waveGatesFollowTheNumberOfBots() {
        assertEquals(1, waveGates(16, 2));
        assertEquals(4, waveGates(16, 7));
        assertEquals(16, waveGates(16, 60));
    }

    @Test
    void raidGatesAsManyAsTravellersNeed() {
        assertEquals(1, raidGates(0, 1));
        assertEquals(7, raidGates(19, 0));
        assertEquals(10, raidGates(19, 0.5));
        assertEquals(13, raidGates(19, 1));
        assertEquals(RAID_MAX_GATES, raidGates(500, 0.5));
    }

    @Test
    void antiAirHasNoBotClosesAfterTenSecondsAndCoolsTenSeconds() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        int spawned = sim.spawned;
        assertEquals(List.of(new Action.AntiAir(1)), a.antiAir(50));
        assertEquals(spawned, sim.spawned, "不出 Bot");
        assertTrue(a.antiAir(51).isEmpty());
        assertFalse(a.tick(50 + ANTI_AIR_OPEN - 1, sim).contains(new Action.CloseAntiAir(1)));
        assertTrue(a.tick(50 + ANTI_AIR_OPEN, sim).contains(new Action.CloseAntiAir(1)), "开 10 秒就关");
        assertTrue(a.antiAir(50 + ANTI_AIR_OPEN + ANTI_AIR_COOLDOWN - 1).isEmpty(), "冷却 10 秒");
        assertEquals(List.of(new Action.AntiAir(2)), a.antiAir(50 + ANTI_AIR_OPEN + ANTI_AIR_COOLDOWN));
        for (int i = 0; i < 30; i++) a.antiAir(1000 + i * (ANTI_AIR_OPEN + ANTI_AIR_COOLDOWN));
        assertEquals(0, a.openRaids(), "防空门与突袭批次分开计算，不设批次上限");
    }

    @Test
    void leaderDeathExitsStagedFreezesRemainingAndDisbandsAtZero() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null), new RowDef("m2", 1, 1, null));
        sim.kill(a, "m1", 4);
        // 作者 12-17：模板 count 是总数；剩余是运行时值 = 总数 − 阵亡
        assertEquals(32, a.total("m1"));
        assertEquals(28, a.remaining("m1"), "剩余 = 总数 32 − 阵亡 4");
        run(a, sim, 0, 10);
        sim.apply(a.leaderDied(sim));
        assertTrue(sim.log.contains(new Action.Exit("m1", 12)), "待命全部退场（在场 12 时待命目标 12）");
        assertEquals(0, sim.staged("m1"));
        assertEquals(12, a.remaining("m1"), "剩余改为此刻在场人数，退场的不计入");
        assertEquals(32, a.total("m1"), "总数不随剩余变");
        assertEquals(1, a.remaining("m2"));
        int spawned = sim.spawned;
        sim.kill(a, "m1", 2);
        run(a, sim, 10, 3 * REFILL_INTERVAL);
        assertEquals(spawned, sim.spawned, "首领死了就不增加了只减少");
        assertTrue(sim.waves().isEmpty());
        assertTrue(a.raid(5000, sim).isEmpty() && a.antiAir(5000).isEmpty() && a.popWave(5000, sim).isEmpty(), "没有首领开门");
        assertEquals(10, a.remaining("m1"));
        sim.kill(a, "m1", 10);
        assertFalse(a.disbanded(), "人物行还剩 1");
        sim.kill(a, "m2", 1);
        var last = a.tick(3 * REFILL_INTERVAL, sim);
        assertEquals(List.of(new Action.Disband()), last, "到 0 军队消失");
        assertTrue(a.disbanded());
        assertTrue(a.tick(3 * REFILL_INTERVAL + 1, sim).isEmpty());
    }

    @Test
    void humanLeaderNeedsMaintainFieldAndHasInfiniteRemaining() {
        Sim sim = new Sim();
        Army a = Army.human(ALL, Map.of("m1", 4), 0);
        sim.apply(a.tick(0, sim));
        assertEquals(List.of(new Action.Stage("m1", 6)), sim.log, "在场 0：待命 = ⌈6⌉ − 0，从没设维持数的行不生成");
        for (int round = 1; round <= 5; round++) {
            run(a, sim, (round - 1) * REFILL_INTERVAL + 1, round * REFILL_INTERVAL + 1);
            sim.kill(a, "m1", sim.field("m1"));
        }
        assertEquals(5, sim.waves().size(), "缺额照旧可补，剩余无限");
        assertTrue(a.remaining("m1") >= INFINITE - 1);
        assertEquals(-1, a.maintain("other"), "没设的行不参与");
    }

    @Test
    void takeoverOfBotLeaderTokenKeepsRemainingFinite() {
        Sim sim = new Sim();
        Army a = summon(sim, 0, new RowDef("m1", 32, 16, null));
        sim.kill(a, "m1", 6);
        sim.apply(a.leaderDied(sim));
        assertEquals(10, a.remaining("m1"));
        a.takenOver(500);
        assertTrue(a.leaderAlive());
        int spawned = sim.spawned;
        sim.kill(a, "m1", 3);
        run(a, sim, 500, 500 + 3 * REFILL_INTERVAL);
        assertEquals(spawned, sim.spawned, "接手的军队剩余数仍只减不增：不再生成");
        assertEquals(7, a.remaining("m1"));
        assertFalse(a.raid(600, sim).isEmpty(), "门技能随新首领恢复");
    }

    /** 固定种子：随机阵亡、图腾、突袭下 10 分钟，§9.1 的约束每 tick 都成立 */
    @Test
    void seededMeleeKeepsSection91Invariants() {
        for (long seed : new long[]{1, 1217, 20261217}) {
            Random rng = new Random(seed);
            Sim sim = new Sim();
            Army a = summon(sim, 0, new RowDef("m1", 32, 16, null), new RowDef("m2", 1, 1, null), new RowDef("m3", 30, 14, 4));
            long[] last = {a.remaining("m1"), a.remaining("m2"), a.remaining("m3")};
            for (int t = 0; t < 12000; t++) {
                if (rng.nextInt(200) == 0) {
                    String row = List.of("m1", "m2", "m3").get(rng.nextInt(3));
                    if (sim.field(row) > 0) sim.kill(a, row, 1);
                }
                if (rng.nextInt(3000) == 0) sim.apply(a.popWave(t, sim));
                if (rng.nextInt(400) == 0) sim.apply(a.raid(t, sim));
                if (t == 9000) sim.apply(a.leaderDied(sim));
                sim.apply(a.tick(t, sim));
                for (int i = 0; i < 3; i++) {
                    String row = "m" + (i + 1);
                    assertTrue(sim.staged(row) + sim.field(row) <= a.remaining(row), seed + " t" + t + " " + row + ": 待命 + 在场 ≤ 剩余");
                    assertTrue(a.remaining(row) <= last[i], "剩余只减不增");
                    last[i] = a.remaining(row);
                }
                assertTrue(a.openRaids() <= RAID_BATCH_CAP);
            }
            assertEquals(0, sim.staged("m1") + sim.staged("m3"), seed + "：首领死后没有待命");
        }
    }

    /** 审计：固定昵称行同时最多 1 名；真人无限军队维持 1 时公式要 2 名，只补 1 名（不再整批申请、整批回滚） */
    @Test void fixedNickRowsNeverAskForASecondBody() {
        Sim sim = new Sim();
        Army a = Army.human(ALL, Map.of("ferre", 1, "soldier", 4), Map.of("ferre", 1), 0);
        sim.apply(a.tick(1, sim));
        assertEquals(1, sim.staged("ferre"), "cap 1, not ⌈1.5⌉ = 2");
        assertEquals(6, sim.staged("soldier"));
        Army b = Army.bot(ALL, List.of(new RowDef("ferre", 1, 1, null, 1)), 0);
        sim = new Sim();
        sim.apply(b.tick(1, sim));
        assertEquals(1, sim.staged("ferre"));
    }

    /** 审计：同一支军队的第二队并进同一份模型，各行都推进 */
    @Test void secondSquadJoinsTheSameArmy() {
        Sim sim = new Sim();
        Army a = Army.bot(ALL, List.of(new RowDef("m1", 32, 16, null)), 0);
        a.join(List.of(new RowDef("1#m1", 10, 4, null)));
        assertEquals(List.of("m1", "1#m1"), a.rowIds());
        sim.field.put("m1", 16);
        sim.field.put("1#m1", 4);
        sim.apply(a.tick(1, sim));
        assertEquals(8, sim.staged("m1"));
        assertEquals(2, sim.staged("1#m1"));
        sim.apply(a.leaderDied(sim));
        assertEquals(4, a.remaining("1#m1"), "leader death freezes every squad of the army");
    }

    /** 审计：没有门技能的 Bot 首领军队，首领死亡照样冻结剩余、待命退场 */
    @Test void leaderDeathFreezesArmiesWithoutGateSkills() {
        Sim sim = new Sim();
        Army a = Army.bot(Config.NONE, List.of(new RowDef("m1", 30, 14, null)), 0);
        sim.field.put("m1", 14);
        sim.staged.put("m1", 16);
        assertTrue(a.tick(1, sim).isEmpty(), "no gate skill acts");
        var out = a.leaderDied(sim);
        assertEquals(List.of(new Action.Exit("m1", 16)), out);
        assertEquals(14, a.remaining("m1"));
    }

    /** 没有补兵门技能的 Bot 首领军队（LAW）首批只生成 §9.4 的待命，用掉后从剩余数补回待命，不靠预生成 */
    @Test void botArmiesWithoutGateSkillsRestockStandbyFromRemaining() {
        Sim sim = new Sim();
        Army a = Army.bot(Config.NONE, List.of(new RowDef("m12", 200, 50, null)), 0);
        assertEquals(75, initial(200, 50, null), "50 在场 + 25 待命");
        sim.field.put("m12", 50);
        sim.staged.put("m12", 25);
        assertTrue(a.tick(1, sim).isEmpty(), "standby full");
        sim.staged.put("m12", 0);
        sim.field.put("m12", 75);
        sim.kill(a, "m12", 30);
        assertEquals(List.of(new Action.Stage("m12", 30)), a.tick(2, sim), "⌈1.5 × 50⌉ − 45 在场 = 30，剩余 170 够");
        assertEquals(170, a.remaining("m12"));
    }

    /** 审计：防空门按 tick 关（closeDue 每 tick 可问，不等 20 tick 一次的扫描） */
    @Test void antiAirClosesOnTheDueTick() {
        Army a = Army.bot(ALL, List.of(new RowDef("m1", 1, 1, null)), 0);
        var open = a.antiAir(2);
        int gate = ((Action.AntiAir) open.getFirst()).gate();
        assertTrue(a.closeDue(2 + ANTI_AIR_OPEN - 1).isEmpty());
        assertEquals(List.of(new Action.CloseAntiAir(gate)), a.closeDue(2 + ANTI_AIR_OPEN));
        assertTrue(a.closeDue(2 + ANTI_AIR_OPEN + 1).isEmpty());
    }
}
