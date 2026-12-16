package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.HabitView;

/**
 * 行军看向的两件小动作（fix-designs R6-4，ComposeDrive 行军段里用，不另开一套看向）：
 * <ul>
 * <li>微转向（作者 11-06「加真人式微转向」）：看路自由时偏航围绕看路朝向漂开又修正——每半个周期换一次目标偏角，
 *     越过行进方向到另一侧，幅度 = 本兵 compose.march.microTurn × U(0.6, 1)，半周期 = compose.march.microTurnPeriod / 2 × U(0.7, 1.3)。
 *     换边一次转过两侧偏角之和：&gt; aim 的 throwDeg（10°）时是一次 Fitts 主运动（约 3 tick、每 tick &gt; 2°），否则按 trackGain 跟过去（约 1 tick &gt; 2°），都不瞬转。
 *     校准（11-06 r6c 实测 AC-COMP-1 ① 0.119）：首版 U(0.3, 1) × 中位 6°、周期 U(15, 45) 时换边多在 10° 以下，每半周期只有约 1 tick 计入，
 *     看路自由又只占移动 tick 的约 21%，① 几乎没动；改成中位 8°、U(0.6, 1)、周期 U(10, 30)。</li>
 * <li>倒走（作者 11-06「行军加一个 3% 概率朝后看倒着往前走几秒」）：可倒走的 tick 每攒满 20 个判一次，概率 compose.march.backwalkP；
 *     触发后看向看路朝向 + 180°（按 aim 速度转过去），持续 U[backwalkMin, backwalkMax] tick。移动键由命令层的世界方向移动按实际朝向量化，
 *     朝后时就是 S（量化后没有前进键，疾跑随之停下）。不可倒走（宿主给的 backOk 为假）或看路朝向自开始时转过 BACK_TURN 立即结束。</li>
 * </ul>
 * 自己一条随机流（不动技能共用的 c.rng）；不是每 tick 调（中间断了）就从头开始，进行中的倒走作废。
 */
final class MarchTurn {
    /** 每攒满这么多可倒走 tick 判一次（作者原话的 3% 按每秒计） */
    static final int CHECK = 20;
    /** 倒走中看路朝向转过这么多度（首领转向要掉头）就结束；同 ComposeDrive.TURN_CANCEL、Navigator.LOOK_FREE_HOLD */
    static final double BACK_TURN = 20;
    /** 习惯缺省（defaults.json compose.march 同值）与夹紧范围 */
    static final double AMP = 8, AMP_LO = 2, AMP_HI = 15, PERIOD = 20, PERIOD_LO = 10, PERIOD_HI = 45, BACK_P = 0.03;
    /** 每次偏角 = 幅度 × U(SWING_LO, 1) */
    static final double SWING_LO = 0.6;
    static final int BACK_MIN = 40, BACK_MAX = 80;

    private final Rng rng;
    private long last = Long.MIN_VALUE;
    // 微转向
    private long turnAt;
    private double off;
    // 倒走
    private int eligible;
    private long backUntil = Long.MIN_VALUE;
    private double backNav;
    /** 照报计数（单元 / GameTest）：判过几次、倒走几次、微转向换向几次 */
    int checks, backwalks, turns;

    MarchTurn(long seed) {
        rng = Rng.seeded(seed ^ 0x3A2C7E9L);
    }

    /** 上一 tick 起在倒走（中间断了的不算：下次 tick 会从头开始） */
    boolean backwalking(long now) {
        return now < backUntil && last >= now - 1;
    }

    /**
     * 行军且看路自由的每个 tick 调一次。microOk = 这一 tick 可以微转向（没在环顾）；backOk = 这一 tick 可以倒走 / 倒走可以继续
     * （着地、平整、无敌、没挨打、没在环顾，宿主判）。返回相对看路朝向的偏航（度）：倒走中 180，否则微转向偏角（microOk 为假时 0）
     */
    double tick(long now, double navYaw, boolean microOk, boolean backOk, HabitView h) {
        if (last != now - 1) {
            off = 0;
            turnAt = now + half(h);
            eligible = 0;
            backUntil = Long.MIN_VALUE;
        }
        last = now;
        if (now < backUntil && (!backOk || Math.abs(Angles.wrap(navYaw - backNav)) > BACK_TURN)) backUntil = now;
        if (now >= backUntil && backOk && ++eligible % CHECK == 0) {
            checks++;
            if (rng.nextDouble() < Math.max(0, Math.min(1, h.num("compose.march.backwalkP", BACK_P)))) {
                int lo = (int) Math.max(1, h.num("compose.march.backwalkMin", BACK_MIN)), hi = (int) Math.max(lo, h.num("compose.march.backwalkMax", BACK_MAX));
                backUntil = now + lo + rng.nextInt(hi - lo + 1);
                backNav = navYaw;
                backwalks++;
            }
        }
        if (now < backUntil) return 180;
        if (now >= turnAt) {
            double amp = Math.max(AMP_LO, Math.min(AMP_HI, h.num("compose.march.microTurn", AMP)));
            // 越过行进方向到另一侧：漂开的一侧被修正回来时常带过头
            double side = off > 0 ? -1 : off < 0 ? 1 : rng.nextBoolean() ? 1 : -1;
            off = side * amp * (SWING_LO + (1 - SWING_LO) * rng.nextDouble());
            turnAt = now + half(h);
            turns++;
        }
        return microOk ? off : 0;
    }

    private long half(HabitView h) {
        double period = Math.max(PERIOD_LO, Math.min(PERIOD_HI, h.num("compose.march.microTurnPeriod", PERIOD)));
        return Math.max(3, Math.round(period / 2 * (0.7 + 0.6 * rng.nextDouble())));
    }
}
