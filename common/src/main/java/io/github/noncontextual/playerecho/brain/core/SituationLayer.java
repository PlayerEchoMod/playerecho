package io.github.noncontextual.playerecho.brain.core;

/**
 * 情境分类（docs/SKILLS.md §6.1–6.2），每兵一份，带滞回状态。
 * 血量线、距离段、"近"、被连击触发各有进入 / 退出两条线，在边界附近来回时不翻转。
 */
public final class SituationLayer {
    public enum DistBand { MELEE, MID, FAR }

    /**
     * 全局距离线（situations.json distance、ESCAPE.nearHysteresis）：mid 进入 / 退出（格）；melee 进入 = kitReach + meleeEnterPad，
     * 退出 = kitReach + meleeExitPad；"近"的退出线比进入线多 nearExitPad [X2]
     */
    public record Geometry(double midEnter, double midExit, double meleeEnterPad, double meleeExitPad, double nearExitPad) {}

    /**
     * 来自档案的阈值；hp = health + absorption。kitReach 是 kit 中最长近战武器的触及，分配时固定 [T2]。
     */
    public record Thresholds(double retreatEnter, double retreatExit, double healEnter, double healExit,
                             int escapeHits, double kitReach, Geometry geo) {}

    /**
     * @param hp          health + absorption，比逃逸线 retreatHp
     * @param health      不含吸收，比回血线 healAt（录像量的就是它，§6.1）
     * @param escapeReach 可计入"近"的逃逸候选（有物品、档位会 ESCAPE、countsForNear，不看冷却）里
     *                    最大的有效距离上界；没有这样的候选时为 NaN
     */
    public record Input(boolean hasTarget, double hp, double health, int hitsInRow, double dist, boolean healItem, double escapeReach) {}

    private boolean lowE, lowH, hitTriggered, near;
    private DistBand distBand = DistBand.FAR;

    /**
     * 情境分类：血量线、距离段、"近"、被连击触发各有进入 / 退出两条线，在边界附近来回时不翻转
     */
    public Situation classify(Input in, Thresholds th) {
        lowE = lowE ? in.hp() < th.retreatExit() : in.hp() <= th.retreatEnter();
        lowH = lowH ? in.health() < th.healExit() : in.health() <= th.healEnter();
        hitTriggered = hitTriggered ? in.hitsInRow() > 0 : in.hitsInRow() >= th.escapeHits();

        if (!in.hasTarget()) {
            near = false;
            distBand = DistBand.FAR;
            // 打完残血照样吃（现行 heal() 没有敌人时直接开吃）；ESCAPE 要有目标
            return (lowE || lowH) && in.healItem() ? Situation.HEAL : Situation.IDLE;
        }

        double d = in.dist();
        double reach = in.escapeReach();
        Geometry g = th.geo();
        near = !Double.isNaN(reach) && (near ? d <= reach + g.nearExitPad() : d <= reach);

        boolean melee = distBand == DistBand.MELEE ? d <= th.kitReach() + g.meleeExitPad() : d <= th.kitReach() + g.meleeEnterPad();
        boolean mid = distBand != DistBand.FAR ? d <= g.midExit() : d <= g.midEnter();
        distBand = melee ? DistBand.MELEE : mid ? DistBand.MID : DistBand.FAR;

        if ((lowE || hitTriggered) && near) return Situation.ESCAPE;
        if ((lowE || lowH) && in.healItem()) return Situation.HEAL;
        return switch (distBand) {
            case MELEE -> Situation.ENGAGE;
            case MID -> Situation.APPROACH;
            case FAR -> Situation.CHASE;
        };
    }

    /** 桶变量 hpBand：用 HEAL 的滞回线（§6.1） */
    public boolean hpBandLow() {
        return lowH;
    }

    /** 逃逸线的滞回桶（retreatHp.enter 进、retreatHp.exit 出，比 health + absorption）：情境 lowHp 的滞回（同 lowHealth 读 hpBand） */
    public boolean escapeBandLow() {
        return lowE;
    }

    public boolean near() {
        return near;
    }

    public DistBand distBand() {
        return distBand;
    }
}
