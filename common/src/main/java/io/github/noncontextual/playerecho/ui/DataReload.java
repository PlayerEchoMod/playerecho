package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.SituationRows;

import java.util.ArrayList;
import java.util.List;

/**
 * /playerecho reload（AG1128 R6 S-T3；裁决见 docs/waves/AG1128.md 第 1 组）：ContentRegistry 的全部文件（defaults.json、skills/、factions/、situations.json）
 * 按覆盖目录 + jar 重读一次，装上后所有按注册表派生的值（技能参数、注意力档、寻路 / 步态 / 跳下参数、阵营定义…）在下一次取时按新数据算。
 * 已在场的兵保留出生时抽到的习惯与按习惯建好的技能参数；之后生成的兵用新数据。
 * 结构性的两样进程内固定、改了拒绝整个 reload（要重启）：阵营集合（命令树按它建）、情境标签表 tags.rows（表序 = 位号）；
 * 内置打法的 layer 对新注册表查不过（习惯键或偏好键没了）也拒绝
 */
public final class DataReload {
    private DataReload() {}

    static final String APPLIED = "全局调参（注意力档、寻路、步态、阵营定义等）立即对所有 Bot 生效；已在场的 Bot 保留出生时抽到的习惯，之后生成的 Bot 用新数据";

    /** 有错返回错误（旧数据保留），成功返回空表 */
    public static List<String> reload(ContentRegistry.Source src) {
        return ContentRegistry.reload(src, DataReload::structural);
    }

    public static List<String> structural(ContentRegistry next) {
        List<String> bad = new ArrayList<>();
        if (!next.factionIds().equals(ContentRegistry.get().factionIds()))
            bad.add("factions/：阵营集合变了（" + ContentRegistry.get().factionIds() + " → " + next.factionIds() + "），命令树按它建，要重启");
        bad.addAll(io.github.noncontextual.playerecho.army.PresetCatalog.layerProblems(next));
        try {
            if (!SituationRows.parse(next.situations).equals(Situations.rows())) bad.add("situations.json：tags.rows 变了（表序 = 位号），要重启");
        } catch (IllegalArgumentException e) {
            bad.add(e.getMessage());
        }
        return bad;
    }
}
