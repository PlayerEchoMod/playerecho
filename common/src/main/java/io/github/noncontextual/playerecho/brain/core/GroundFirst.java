package io.github.noncontextual.playerecho.brain.core;

/**
 * 步兵地面优先（作者 11-12，docs/design/ground_first.md，AC-GROUND-FIRST-1）：哪些敌人对这名兵是「受限空中目标」。纯判断，事实由宿主按延迟视图给；
 * 怎么用在选目标里见 SimpleTargetPolicy（GROUND_FIRST 来源、Scan 的 deferred 排序）与 BotUnit.selectTarget。所有档一样，不抽随机数
 */
public final class GroundFirst {
    /** 连续不着地多少帧才算在天上（跳一下、被击飞一下不算） */
    public static final int AIR_TICKS = 15;
    /** 比兵的脚高多少格以上才算在天上；脚下多少格内有能站的格就不算 */
    public static final double ABOVE = 3, BELOW = 3;

    private GroundFirst() {}

    /** 一名敌人此刻的延迟视图：滑翔、着地、连续不着地帧数（往回数到 AIR_TICKS 为止）、脚比兵的脚高多少、脚下 BELOW 格内有没有能站的格 */
    public static boolean air(boolean gliding, boolean onGround, int airborneFrames, double aboveMyFeet, boolean standableBelow) {
        return gliding || !onGround && airborneFrames >= AIR_TICKS && aboveMyFeet > ABOVE && !standableBelow;
    }

    /** 步兵 = 此刻自己不在飞（不在滑翔、FollowLift 没在飞）且锤空中技能没占着 */
    public static boolean infantry(boolean flying, boolean airSkillBusy) {
        return !flying && !airSkillBusy;
    }

    /** 例外的手段（W4 R2 L6）：有会用的远程手段，或有可行的拉升手段（锤战包的风弹跳 / 珍珠风弹 / 鞘翅烟花起飞） */
    public static boolean means(boolean ranged, boolean lift) {
        return ranged || lift;
    }

    /** 受限：步兵眼里的空中目标，且兵没有会用的远程或拉升手段（means）、它也不在触及内 */
    public static boolean restricted(boolean infantry, boolean air, boolean means, boolean inReach) {
        return infantry && air && !means && !inReach;
    }

    /**
     * HIT_BY 送达时要不要换成这名攻击者：攻击者受限、兵手里正有一个不受限的目标时不换；没有目标或当前目标本身受限时照换
     * @param hasTarget 兵此刻有当前目标
     * @param currentRestricted 当前目标对兵受限
     */
    public static boolean acceptAttacker(boolean attackerRestricted, boolean hasTarget, boolean currentRestricted) {
        return !attackerRestricted || !hasTarget || currentRestricted;
    }
}
