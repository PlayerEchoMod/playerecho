package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/** COMPOSE1227 */
interface Opener extends Skill {
    interface Intercept extends Opener {
        double interceptGain(SkillContext c, int id);
        SkillRun beginFromGlide(SkillContext c, int id);
    }

    default boolean airborne() { return true; }
    default boolean canYieldRecovery(Snapshot s) { return false; }
    default boolean sustained(SkillContext c) { return false; }
    default String phase() { return "-"; }
    default MaceAir.Lift lift() { return null; }
    default boolean needsFall() { return true; }
    default boolean opening(SkillContext c) { return false; }
    default boolean watches() { return false; }
    /** 和留在地上打比多值多少生命点，做不到为 NaN；chance = 按熟练度和这一仗的实际战果，照推演做得成的概率 */
    double value(SkillContext c, double chance);
    /** 推演说有多大概率砸得到；没有推演的算一定成 */
    default double sure(SkillContext c) { return 1; }
}
