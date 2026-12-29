package io.github.noncontextual.playerecho.brain.skill.mace;

/**
 * 鞘翅空战只看两件事（FLY1218）：敌人在下 / 差不多高 / 在上，身上此刻是滑翔、穿着鞘翅没展开、还是胸甲。
 * 没有阶段：每 tick 重新查表
 */
final class FlightTable {
    enum Where { BELOW, LEVEL, ABOVE }

    enum Body { GLIDING, WINGS, CHEST }

    /** DIVE 朝他俯冲，CLIMB 抬头放烟花，STALL 换胸甲停住，OPEN 展开，WINGS 换回鞘翅，STRIKE 掉下去砸，SWAP 换胸甲接着砸，WAIT 等停住，COAST 平着滑（不用两段式、不带推进俯冲的人等推进结束），DODGE 横着闪开（AirCounter 定方向，不查表） */
    enum Move { DIVE, CLIMB, STALL, OPEN, WINGS, STRIKE, SWAP, WAIT, DODGE, COAST }

    /** 高出这么多、已经在往下，就算他在下面；低这么多算在上面 */
    static final double HIGH = 5, LOW = 2;
    /** 上冲还快过这个才值得换胸甲停；慢过这个算停住了 */
    static final double RISING = 0.6, STILL = 0.1;

    private FlightTable() {}

    /**
     * @param above 我比他高几格
     * @param apex 此刻停下来、靠惯性能到的高度比他高几格
     * @param need 要多高才够
     */
    static Where where(double above, double apex, double vy, double need, boolean rocket) {
        if (above < -LOW && vy <= RISING) return Where.ABOVE;
        if (apex >= need || above >= HIGH && vy <= STILL || !rocket && above > 0) return Where.BELOW;
        return Where.LEVEL;
    }

    /** lands = 现在就穿着胸甲掉下去砸得到；rocket = 有烟花可放或正在推 */
    static Move move(Where w, Body b, double vy, boolean lands, boolean rocket) {
        if (lands) return b == Body.CHEST ? Move.STRIKE : Move.SWAP;
        if (b == Body.WINGS) return Move.OPEN;
        if (b == Body.CHEST) return w != Where.ABOVE && vy > STILL ? Move.WAIT : Move.WINGS;
        if (w == Where.BELOW) return vy > RISING ? Move.STALL : Move.DIVE;
        return rocket ? Move.CLIMB : Move.DIVE;
    }
}
