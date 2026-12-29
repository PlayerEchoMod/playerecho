package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;

public interface CartCounter {
    double STEP_KILL = 4.5, TRAP_DISTANCE = 3.0, TRAP_RANGE = TRAP_DISTANCE + STEP_KILL;

    int counterCarts();
    void positioning(boolean active);
    boolean canCounter(SkillContext c);
    double setupRange(SkillContext c);
    boolean railFrom(Snapshot s, Vec3 feet, Vec3 enemy);
    void counter(SkillContext c, int id);
    /** CARTWORTH1226 */
    double punish(SkillContext c, int id, Vec3 stand, Vec3 feet, double wait, double held);
}
