package io.github.noncontextual.playerecho.brain.control.route;

/**
 * 全服门网的权限分流（gate_network_1210 §12.1 #3、#5）：谁进门，按谁的欲望与权限决定出口。纯函数，宿主（deploy/GateNetwork）填事实
 */
public final class GateAccess {
    private GateAccess() {}

    /** 进门的是谁 */
    public enum Entrant {
        /** 所属军队有 NETHER_GATE 的 Bot / Boss：主动规划借门，按自己此刻的目标点选出口 */
        GATE_BOT,
        /** 所属军队没有 NETHER_GATE 的 Bot：不主动用门，挤进来按随机 */
        BOT,
        /** 真人首领：设了个人目的地就按它，没设按随机 */
        LEADER,
        /** 别的真人与普通生物：随机 */
        OTHER
    }

    /** PASS = 不是网络门，交回原版；BLOCKED = 没有可达的门（§1.5）；GOAL = 按目标点用效用选；RANDOM = 全服其他网络门里随机一扇 */
    public enum Outcome { PASS, BLOCKED, GOAL, RANDOM }

    /**
     * network = 入口这批门开着网络功能；exits = 全服除入口外完好且已加载的网络门数；
     * goal = 有目标点（GATE_BOT：选路时记下的目标或跟随的首领；LEADER：个人目的地解析得到的点 / 门组）
     */
    public static Outcome decide(boolean network, int exits, Entrant who, boolean goal) {
        if (!network) return Outcome.PASS;
        if (exits <= 0) return Outcome.BLOCKED;
        return goal && (who == Entrant.GATE_BOT || who == Entrant.LEADER) ? Outcome.GOAL : Outcome.RANDOM;
    }

    /** 只有有传送门技能的 Bot / Boss 把网络门纳入选路（GateNetwork.offers） */
    public static boolean plans(Entrant who) {
        return who == Entrant.GATE_BOT;
    }

    /** 随机出口的下标：r ∈ [0, 1) */
    public static int random(int exits, double r) {
        return Math.min(exits - 1, Math.max(0, (int) (r * exits)));
    }
}
