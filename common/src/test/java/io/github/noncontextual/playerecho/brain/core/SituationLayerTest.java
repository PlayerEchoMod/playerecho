package io.github.noncontextual.playerecho.brain.core;

import io.github.noncontextual.playerecho.brain.core.SituationLayer.DistBand;
import io.github.noncontextual.playerecho.brain.core.SituationLayer.Geometry;
import io.github.noncontextual.playerecho.brain.core.SituationLayer.Input;
import io.github.noncontextual.playerecho.brain.core.SituationLayer.Thresholds;
import org.junit.jupiter.api.Test;

import static io.github.noncontextual.playerecho.brain.core.Situation.*;
import static org.junit.jupiter.api.Assertions.*;

class SituationLayerTest {
    /** situations.json 的现值（ContentRegistryTest 核对两者相等） */
    static final Geometry GEO = new Geometry(20, 22, 0.5, 1.5, 1.5);
    private static final Thresholds LEGACY = new Thresholds(8, 14, 8, 14, 4, 3.0, GEO);
    /** 锤套作者档：healAt 13.1 / 19.1，逃逸线沿用 8 / 14 */
    private static final Thresholds SPLIT = new Thresholds(8, 14, 13.1, 19.1, 4, 3.0, GEO);
    private static final double PEARL = 12;
    private static final double NONE = Double.NaN;

    private final SituationLayer sl = new SituationLayer();

    private Situation at(double hp, double dist, double escapeReach, Thresholds th) {
        return sl.classify(new Input(true, hp, hp, 0, dist, true, escapeReach), th);
    }

    @Test
    void noTargetIsIdleUnlessLowWithHealItem() {
        assertEquals(IDLE, sl.classify(new Input(false, 20, 20, 0, Double.NaN, true, PEARL), LEGACY));
        assertEquals(HEAL, sl.classify(new Input(false, 4, 4, 0, Double.NaN, true, PEARL), LEGACY), "AC-C6-2：打完残血照样吃");
        assertEquals(IDLE, new SituationLayer().classify(new Input(false, 4, 4, 0, Double.NaN, false, PEARL), LEGACY), "没有回血物");
    }

    /** AC-C6-1：回血线比 health（不含吸收），逃逸线比 health + absorption */
    @Test
    void healLineIgnoresAbsorption() {
        // health 12、吸收 4：hp 16 不到逃逸线，health 12 ≤ 13.1 进 HEAL
        assertEquals(HEAL, sl.classify(new Input(true, 16, 12, 0, 15, true, PEARL), SPLIT));
        // 回到 health 19.1 才退出；吸收不帮着提前退出
        assertEquals(HEAL, sl.classify(new Input(true, 23, 19, 0, 15, true, PEARL), SPLIT));
        assertEquals(APPROACH, sl.classify(new Input(true, 23.1, 19.1, 0, 15, true, PEARL), SPLIT));
        // 金苹果用完：退出
        assertEquals(HEAL, sl.classify(new Input(true, 6, 6, 0, 15, true, NONE), LEGACY));
        assertEquals(APPROACH, sl.classify(new Input(true, 6, 6, 0, 15, false, NONE), LEGACY));
    }

    /** AC-C6-6：残血且近 → ESCAPE 先于 HEAL；同一血量不近时 HEAL */
    @Test
    void escapeBeforeHeal() {
        assertEquals(ESCAPE, at(6, 5, PEARL, LEGACY));
        assertTrue(sl.hpBandLow());
        SituationLayer noPearl = new SituationLayer();
        assertEquals(HEAL, noPearl.classify(new Input(true, 6, 6, 0, 5, true, NONE), LEGACY));
    }

    @Test
    void hpHysteresisDoesNotFlicker() {
        assertEquals(ENGAGE, at(13, 2, PEARL, LEGACY));
        assertEquals(ENGAGE, at(9, 2, PEARL, LEGACY), "8 以上未进入");
        assertEquals(ESCAPE, at(8, 2, PEARL, LEGACY));
        for (double hp : new double[]{9, 12, 13.9, 10, 13.5}) assertEquals(ESCAPE, at(hp, 2, PEARL, LEGACY), "hp " + hp);
        assertEquals(ENGAGE, at(14, 2, PEARL, LEGACY));
        for (double hp : new double[]{13, 9, 8.5}) assertEquals(ENGAGE, at(hp, 2, PEARL, LEGACY), "hp " + hp);
    }

    @Test
    void healUsesItsOwnLine() {
        assertEquals(HEAL, at(13, 15, PEARL, SPLIT), "13 ≤ healAt 13.1：回血，不逃逸");
        assertEquals(HEAL, at(18, 15, PEARL, SPLIT));
        assertTrue(sl.hpBandLow());
        assertEquals(APPROACH, at(19.1, 15, PEARL, SPLIT));
        assertFalse(sl.hpBandLow());
    }

    @Test
    void nearDoesNotFlipInsideExitPad() {
        assertEquals(HEAL, at(6, 13, PEARL, LEGACY), "13 > 12：不近，回血");
        assertEquals(ESCAPE, at(6, 12, PEARL, LEGACY));
        assertEquals(ESCAPE, at(6, 13.4, PEARL, LEGACY), "退出线 12 + 1.5");
        assertEquals(ESCAPE, at(6, 11, PEARL, LEGACY));
        assertEquals(HEAL, at(6, 13.6, PEARL, LEGACY));
        assertEquals(HEAL, at(6, 12.5, PEARL, LEGACY), "重新进入要回到 12 以内");
    }

    @Test
    void nearIgnoresCooldownBecauseCallerPassesReachRegardless() {
        // 珍珠冷却中 escapeReach 照传：情境不随冷却翻转
        for (int t = 0; t < 40; t++) assertEquals(ESCAPE, at(6, 5, PEARL, LEGACY));
    }

    @Test
    void noEscapeMeansNeverNear() {
        assertEquals(HEAL, at(5, 2, NONE, LEGACY));
        assertFalse(sl.near());
        assertEquals(ENGAGE, sl.classify(new Input(true, 5, 5, 0, 2, false, NONE), LEGACY), "无回血物：回落近战");
        assertTrue(sl.hpBandLow(), "回落的 ENGAGE 查 hpBand = low");
    }

    @Test
    void hitsInRowTriggersEscapeOnlyWhenNear() {
        assertEquals(ESCAPE, sl.classify(new Input(true, 20, 20, 4, 2, true, PEARL), LEGACY));
        assertEquals(ESCAPE, sl.classify(new Input(true, 20, 20, 2, 2, true, PEARL), LEGACY), "连击未清零前保持");
        assertEquals(ENGAGE, sl.classify(new Input(true, 20, 20, 0, 2, true, PEARL), LEGACY));
        assertEquals(ENGAGE, sl.classify(new Input(true, 20, 20, 3, 2, true, PEARL), LEGACY));

        SituationLayer other = new SituationLayer();
        assertEquals(ENGAGE, other.classify(new Input(true, 20, 20, 6, 2, true, NONE), LEGACY), "无逃逸手段不进 ESCAPE");
    }

    @Test
    void distanceBandsHaveHysteresis() {
        assertEquals(CHASE, at(20, 30, NONE, LEGACY));
        assertEquals(CHASE, at(20, 21, NONE, LEGACY), "进入 mid 要 ≤ 20");
        assertEquals(APPROACH, at(20, 20, NONE, LEGACY));
        assertEquals(APPROACH, at(20, 22, NONE, LEGACY), "退出 mid 要 > 22");
        assertEquals(APPROACH, at(20, 3.6, NONE, LEGACY), "进入 melee 要 ≤ 3.5");
        assertEquals(ENGAGE, at(20, 3.5, NONE, LEGACY));
        assertEquals(ENGAGE, at(20, 4.5, NONE, LEGACY), "退出 melee 要 > 4.5");
        assertEquals(DistBand.MELEE, sl.distBand());
        assertEquals(APPROACH, at(20, 4.6, NONE, LEGACY));
        assertEquals(CHASE, at(20, 22.1, NONE, LEGACY));
    }

    @Test
    void meleeBandDependsOnKitReachNotHeldItem() {
        // 切矛（触及 4.5）时距离段不变：kitReach 是分配时固定的参数，分类不读当前手持
        Thresholds spearKit = new Thresholds(8, 14, 8, 14, 4, 4.5, GEO);
        assertEquals(ENGAGE, at(20, 5.0, NONE, spearKit));
        assertEquals(APPROACH, sl.classify(new Input(true, 20, 20, 0, 6.5, true, NONE), spearKit));
    }
}
