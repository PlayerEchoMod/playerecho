package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * brain_v3_target §2.4 场景权重核、§6 (a)（M1-d）：残血（开吃线 8、逃逸线 6 之下）、敌人贴身看得见够得着、在吃。用发货的 needs.json，
 * 场景里出现的每个非零权重（标签 × 需要）逐个 ±0.05，选出的需要不得翻转；回血的进食权重（eating +0.1）置 0 时结论也不变。
 * 一次只动一个权重（灵敏度扫描）；全部同时取最坏符号不在此列（承诺 0 先逃与默认前半口吃完对间距的要求互斥，见 n3_need_layer §5 第 21 条）
 */
class NeedWeightRobustnessTest {
    private static final SituationTags.Context CTX = new SituationTags.Context(8, 6, 4, 200);
    private static final double STEP = 0.05;

    /** 场景 (a) 的几种局面与应选的需要：承诺 = commit.eat ×（开吃 0.5、过半 1）；commit.eat 默认 0.5 */
    private record Case(String name, boolean eating, double lock, boolean fromHeal, Need want) {}

    private static final List<Case> CASES = List.of(
            new Case("not eating, fresh: pearl first (AC-N3-1)", false, 0, false, Need.AVOID),
            new Case("eating, fresh (e.g. a hunger bite when the hp drops)", true, 0, false, Need.AVOID),
            new Case("eating for HEAL, commitment 0: drop the bite and flee", true, 0, true, Need.AVOID),
            new Case("eating for HEAL, default first half (0.25): finish", true, 0.25, true, Need.HEAL),
            new Case("eating for HEAL, default past half (0.5): finish", true, 0.5, true, Need.HEAL));

    private static JsonObject shipped() {
        try (InputStream in = NeedWeightRobustnessTest.class.getResourceAsStream("/fakesoldiers/needs.json")) {
            assertNotNull(in, "needs.json on the test classpath");
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 每次新解析一份（Table.get() 是共享的，不能改） */
    private static NeedLayer.Table fresh() {
        return NeedLayer.Table.parse(shipped());
    }

    private static Snapshot scene(boolean eating, boolean enemy) {
        Snapshot s = new Snapshot();
        s.self.hp = 5;
        s.self.onGround = true;
        s.self.usingItem = s.self.activeConsumable = eating;
        if (enemy) {
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            e.visible = e.inReach = true;
            e.pos = new Vec3(1, 0, 0);
            e.dist = 1;
            s.targets.add(e);
        }
        return s;
    }

    private static Need decide(NeedLayer.Table t, Case c) {
        NeedLayer l = new NeedLayer(t);
        if (c.fromHeal()) {
            // 先在没有敌人时进回血（开吃），过了最短保持再让敌人贴上来
            assertEquals(Need.HEAL, l.update(scene(c.eating(), false), CTX, null, 0, null, 0), c.name() + ": setup must be HEAL");
            return l.update(scene(c.eating(), true), CTX, null, 100, null, c.lock());
        }
        return l.update(scene(c.eating(), true), CTX, null, 0, null, c.lock());
    }

    /** 场景里出现的非零权重：{标签下标, 需要序号} */
    private static List<int[]> involved(NeedLayer.Table t) {
        long tags = SituationTags.eval(scene(true, true), CTX) | SituationTags.eval(scene(false, true), CTX);
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < t.weight.length; i++)
            if ((tags & 1L << i) != 0) for (int n = 0; n < Need.values().length; n++) if (t.weight[i][n] != 0) out.add(new int[]{i, n});
        return out;
    }

    private static String cell(int[] w) {
        return SituationTags.TABLE.get(w[0]).id() + "." + Need.values()[w[1]].key();
    }

    @Test
    void shippedWeightsChooseTheExpectedNeedInEveryCase() {
        for (Case c : CASES) assertEquals(c.want(), decide(fresh(), c), c.name());
    }

    @Test
    void everyInvolvedWeightSweptByPlusMinusStepKeepsTheChoice() {
        List<int[]> cells = involved(fresh());
        assertTrue(cells.size() >= 8, "scenario touches lowHealth, lowHp, hasTarget, targetVisible, targetInReach, enemyNear, eating");
        List<String> flips = new ArrayList<>();
        for (int[] w : cells)
            for (double d : new double[]{-STEP, STEP})
                for (Case c : CASES) {
                    NeedLayer.Table t = fresh();
                    t.weight[w[0]][w[1]] += d;
                    Need got = decide(t, c);
                    if (got != c.want()) flips.add(cell(w) + (d > 0 ? "+" : "") + d + " / " + c.name() + " -> " + got);
                }
        assertEquals(List.of(), flips);
    }

    @Test
    void theConclusionDoesNotDependOnTheEatingWeight() {
        // v3.1 §2.4：结论不依赖 eating 的 +0.1
        int eating = SituationTags.index("eating");
        for (Case c : CASES) {
            NeedLayer.Table t = fresh();
            java.util.Arrays.fill(t.weight[eating], 0);
            assertEquals(c.want(), decide(t, c), "eating weight 0: " + c.name());
        }
    }
}
