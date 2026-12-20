package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;


/** 连续控制器（docs/SKILLS.md §4.5）挂成常驻技能的共用部分：门控恒真、每 tick 闭环、不计入"近" */
abstract class ControlSkill implements Skill {

    @Override
    public boolean ready(SkillContext c) {
        return true;
    }
}
