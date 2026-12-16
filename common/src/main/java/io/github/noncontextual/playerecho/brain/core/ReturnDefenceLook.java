package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/** Keep return navigation's world direction when close physical defence borrows its gaze. */
public final class ReturnDefenceLook {
    private ReturnDefenceLook() {}

    public static void apply(Snapshot s, List<Intent> pending, IntentOwner command, double navYaw) {
        Snapshot.EnemyView target = s.target();
        if (!s.combatDefendOnly || target == null || !target.visible || !target.inReach) return;
        for (Intent intent : pending) {
            if (intent.owner() != command || intent.channels().size() != 1) continue;
            // 只降赶路看路；还手看目标压过看路时子优先级抬到 > 0（CommandCommon.DEFEND_GLANCE_SUB），不降——S1 起它与赶路同一 owner、同一张待提交表，
            // 一起降了就转不过去打不着（AC-LEASH patrol）
            if (intent.has(Channel.LOOK) && intent.subPriority() <= 0) intent.band(Band.BASELINE).subPriority(-1);
        }
        keepWorldDirection(pending, command, navYaw);
    }

    /**
     * owner 的 Move（相对视角的按键）换成「按 yaw 看着时这组键走的世界方向」的 Steer：视角被别人借走（只自卫还手、仪态朝向，hold_gaze_1108）时腿照原方向走，
     * 输入层按实际朝向量化成 WASD；不按 W 时原版疾跑规则自己松疾跑。松键（0, 0）不换
     */
    public static void keepWorldDirection(List<Intent> pending, IntentOwner owner, double yaw) {
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        for (Intent intent : pending) {
            if (intent.owner() != owner || intent.channels().size() != 1 || !(intent.get(Channel.MOVE_PLANAR) instanceof Move move)) continue;
            if (move.forward() == 0 && move.strafe() == 0) continue;
            intent.put(Channel.MOVE_PLANAR, new Steer(-sin * move.forward() + cos * move.strafe(), cos * move.forward() + sin * move.strafe()));
        }
    }

    /** 仪态设了朝向（或高低角）：视角归仪态（CeremonyPosture.sight，COMMAND 档 SIGHT_SUB），别的 owner 的 Move 要换成世界方向 */
    public static boolean postureOwnsGaze(Snapshot s) {
        return s != null && s.ceremony.settings.sight();
    }
}
