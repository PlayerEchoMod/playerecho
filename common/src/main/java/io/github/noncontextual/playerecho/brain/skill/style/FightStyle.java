package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.Skill;

import java.util.List;

/** 打法（v3_contracts §1.6）：FIGHT 需要下的主技能，内部组合接近 / 出手 / 绕位 / 后撤 / 瞄准原子 */
public interface FightStyle extends Skill {
    int ATTACK = 0, DRAGON = 1;

    enum Motion { DEFAULT, MELEE, MACE }

    default Motion motion() { return Motion.DEFAULT; }
    default boolean controlsUse() { return false; }
    default boolean opensCompetition(Snapshot s) { return false; }
    default boolean yieldsHold(Snapshot s) { return false; }

    default boolean usesRocketCrossbow() { return false; }
    default List<String> reservedItems() { return List.of(); }

    @Override
    default Need serves() { return Need.FIGHT; }
}
