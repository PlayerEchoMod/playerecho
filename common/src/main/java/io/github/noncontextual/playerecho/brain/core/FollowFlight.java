package io.github.noncontextual.playerecho.brain.core;

import java.util.List;

/**
 * 跟随起飞的交战前提（first_principles_1104 C7 / S3-3）："有目标"只算看得见且在 engageRadius 内的目标，这时不为跟随起飞。
 * 起飞还是走路的选择归选路 M0（TravelIntent，11-21 起；原 FlightDraw 加权抽签删，o11_decision_registry #36）。参数在 skills/mace.json 的 followLift 段
 */
public final class FollowFlight {
    public record Params(double engageRadius) {}

    private FollowFlight() {}

    /** 有看得见、且在交战半径内的目标：这时不为跟随起飞 */
    public static boolean engaged(Params k, List<Snapshot.EnemyView> targets) {
        for (Snapshot.EnemyView t : targets) if (t != null && t.visible && t.dist <= k.engageRadius()) return true;
        return false;
    }
}
