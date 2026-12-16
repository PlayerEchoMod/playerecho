package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.skill.SkillContext;

/**
 * 游击打法（brain_v3_target §3；作者 Q1 照搬）：近战的接近 / 交战 + 阵型给的接近点（侧向 2.5 格，CommandLayer.approachPoint）+ 打中后的后撤窗口
 * （15–29 tick 举盾面朝目标按 S）。后撤那一 tick 的按键在本打法内交、提到 COMMAND 档压过自己的出手 / 侧移零件（原命令段 band，A31）。
 * 阵型读 CommandParams.formation；阵型写死各自为战，生产中不可达，阵型恢复可选之前不出现
 */
public final class SkirmishStyle extends MeleeFamily {
    public SkirmishStyle() {
        super(StyleDecl.SKIRMISH, null);
    }

    @Override public String id() { return "skirmishStyle"; }

    @Override boolean skirmish() { return true; }

    @Override public double selectionFactor(SkillContext c) { return AttackUtility.meleeFactor(c.snap, 0.25, 1.0); }
}
