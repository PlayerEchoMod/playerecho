package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.data.ProfParams;

/** 一个技能各档的参数（skills/&lt;id&gt;.json 的 tiers）；该档不会或没有这一档返回 null */
@FunctionalInterface
public interface TierTable {
    ProfParams at(int tier);
}
