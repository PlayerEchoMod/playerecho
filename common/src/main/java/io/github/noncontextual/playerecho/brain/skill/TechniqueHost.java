package io.github.noncontextual.playerecho.brain.skill;

import java.util.List;

/**
 * 一个挂载里装着几个做法（v3_contracts §6 M5-A）：逃生挂载 EscapeSlot 管珍珠 / 风弹 / 鞘翅直飞 / 疾跑击退，共用一份资源声明与门（SkillClaims escape 行）。
 * Brain 把每个做法当一条候选（各自的 serves / feasible / preference / tier / tagWeight / fallback）；选中其一时这个挂载放行，由它开始被选中的那个
 * （Snapshot.primary = 做法 id）。做法列表建脑时取一次，之后不变
 */
public interface TechniqueHost {
    List<Skill> techniques();
}
