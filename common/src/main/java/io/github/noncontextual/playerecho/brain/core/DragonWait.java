package io.github.noncontextual.playerecho.brain.core;

/** 高空龙的地面等待门（end_campaign §2.10），只读观察与自身状态。 */
public final class DragonWait {
    private static final double JUMP_TOP = 1.2522, REACH = 3;

    private DragonWait() {}

    public static boolean wanted(Snapshot s) {
        Snapshot.EnemyView t = s.target();
        return t != null && t.dragon && t.visible && !t.inReach && !t.crosshair && !s.mace.spearCrosshair && !s.ringWork
                && s.self.onGround && !s.self.gliding && !s.self.inWater && s.self.hurtTime == 0
                && !s.self.freshHit && t.pos.y() - s.self.eye.y() > REACH + JUMP_TOP;
    }
}
