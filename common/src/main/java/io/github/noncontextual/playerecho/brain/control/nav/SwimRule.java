package io.github.noncontextual.playerecho.brain.control.nav;

/**
 * 水下换气（TODO 4zal，N21 repro：对岸上不去时兵在河底不按键待了约 700 tick）：整个人没在水下（眼睛在水面下）、这一帧没按跳也没潜行（潜行 = 往下潜）、
 * 不在滑翔 / 载具上 → 按住跳往上游，像人一样浮上来换气；浮出水面后眼睛出水就不再强按，自然在水面上下浮
 */
public final class SwimRule {
    private SwimRule() {}

    /** 涉水步行可以看敌人，潜泳和脱困仍靠视角控制游向。 */
    public static boolean canTrackOnFoot(boolean visible, boolean submerged, boolean swimming, boolean driven, boolean surfacing, boolean escaping) {
        return visible && !submerged && !swimming && !driven && !surfacing && !escaping;
    }

    public static boolean surfaceForAir(boolean submerged, boolean jump, boolean sneak, boolean gliding, boolean vehicle) {
        return submerged && !jump && !sneak && !gliding && !vehicle;
    }
}
