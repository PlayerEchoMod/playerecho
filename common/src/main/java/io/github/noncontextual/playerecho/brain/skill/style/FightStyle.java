package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.skill.Skill;

/** 打法（v3_contracts §1.6）：FIGHT 需要下的主技能，内部组合接近 / 出手 / 绕位 / 后撤 / 瞄准原子 */
public interface FightStyle extends Skill {
    int ATTACK = 0, DRAGON = 1;

    @Override
    default Need serves() { return Need.FIGHT; }
}
