package io.github.noncontextual.playerecho.deploy;

/**
 * 出兵节拍（docs/NULL_STRIKE.md「出兵方式」，TODO 4z2j），不碰 Minecraft 类型（便于单测）。battle = 出兵开始后第几 tick（从 0 数，暂停时不走）。
 * 分批式：第 FIRST tick 起每隔 gap tick 一波、共 waves 波，每波每座门送 wave 名普通兵；之后一个 gap 是指挥官波（指挥官 / 重锤手先出，剩下的全部送完），
 * 过了指挥官波本轮结束。默认参数（1 名、20 tick）、人数 ≤ 6 × wave × 门数 = 改动前的固定波次 40…140 / 160。
 * 波数随人数（作者 11-07，NULL_STRIKE.md「出兵方式」）：waves = max(WAVES, ⌈n ÷ (wave × 门数)⌉)，普通波就能送完，指挥官波不再一 tick 倒出几百名。
 * 单波挤压式：从第 0 tick 起每 tick 每座门送 1 名，指挥官 / 重锤手排在最前；送完（没有可送的、也没有等上线的待命兵）本轮结束。
 * 成对走出（作者 11-15，design/army_model.md S6.1）：每座门一次送 2 名、一人一列并排，排前的兵种在前；下一对在上一对两人都离开门口 PAIR_CLEAR 格之后送，
 * 最短隔 pairGap tick、最多等 pairWait tick（两个数在阵营文件 deploy.gate）；结束条件同单波
 */
public record DeployPlan(StrikeSettings.Deploy mode, int wave, int gap, int waves) {
    public static final int FIRST = 40, WAVES = 6;
    /**
     * 成对：上一对离门口（传送门内框中心）水平这么远算走开了。站在门外第 1 格正中的兵离内框中心 1.12 格（不算走开），
     * 走到门前第 2 格那个点附近停下的兵至少 1.39 格（UnitOrders.GateStep.ARRIVE 0.7 格内算到）——取两者之间
     */
    static final double PAIR_CLEAR = 1.25;

    public DeployPlan(StrikeSettings.Deploy mode, int wave, int gap) {
        this(mode, wave, gap, WAVES);
    }

    public static DeployPlan of(StrikeSettings s) {
        return new DeployPlan(s.deploy, s.deployWave, s.deployGap);
    }

    /** 本轮开始时 n 名待命、gates 座门 */
    public static DeployPlan of(StrikeSettings s, int n, int gates) {
        return new DeployPlan(s.deploy, s.deployWave, s.deployGap, waves(n, s.deployWave, gates));
    }

    /** 同一组参数换一个节拍（这支军队实际用的那个，StrikeSettings.cadence） */
    public DeployPlan with(StrikeSettings.Deploy mode) {
        return mode == this.mode ? this : new DeployPlan(mode, wave, gap, waves);
    }

    public static int waves(int n, int wave, int gates) {
        int per = Math.max(1, wave * Math.max(1, gates));
        return Math.max(WAVES, (n + per - 1) / per);
    }

    public boolean batch() {
        return mode == StrikeSettings.Deploy.BATCH;
    }

    public boolean surge() {
        return mode == StrikeSettings.Deploy.SURGE;
    }

    public boolean pairs() {
        return mode == StrikeSettings.Deploy.PAIRS;
    }

    /** 分批式的指挥官波；单波、成对为 -1 */
    public int commandTick() {
        return batch() ? FIRST + waves * gap : -1;
    }

    /** 这一 tick 每座门送几名普通兵（分批式的普通波）；不是普通波为 0。单波、成对不走这里 */
    public int perGate(int battle) {
        if (!batch() || battle < FIRST || battle >= commandTick() || (battle - FIRST) % gap != 0) return 0;
        return wave;
    }

    /** 分批式：送完这一 tick 后本轮是否结束 */
    public boolean batchOver(int battle) {
        return batch() && battle > commandTick();
    }

    /**
     * 成对：一座门现在能不能送下一对。since = 这座门上一对送出后过了几 tick（还没送过传一个很大的数）；cleared = 上一对两人都走开了
     *（不在线、不在这个维度、离门口超过 PAIR_CLEAR 都算走开）
     */
    public static boolean pairDue(int since, boolean cleared, int pairGap, int pairWait) {
        return since >= pairGap && (cleared || since >= pairWait);
    }
}
