package io.github.noncontextual.playerecho.brain.skill;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.data.ProfParams;
import io.github.noncontextual.playerecho.brain.data.SkillDef;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 五个主力技巧接档表（I6，tier_table_mapping）的挂载参数，士兵宿主（SoldierHost.Soldier，S5 起唯一的宿主）经这一处挂：每个技巧按技能文件的 keyAtoms 第一个基本功
 * 读本兵的档（含小数插值，截到技能文件的 maxTier）取档表那一格。
 * <ul>
 * <li>本兵没有这个档位键（未经档位抽签的旧档案）：共用段 = 改前行为；</li>
 * <li>本兵有这个键、整数档为 0（显式"不会"，阵营 floor = 0 时可能出现）：null——技能门控为假，由 tier0Fallback 的技能（plainHit）顶上，不回落 共用段。</li>
 * </ul>
 */
public final class TechniqueMounts {
    private TechniqueMounts() {}

    public static final List<String> SKILLS = List.of("critTiming", "sprintHit", "jumpReset", "shieldUse", "strafe");

    /** 技巧 → 挂载参数（值可为 null = 不会） */
    public static Map<String, ProfParams> of(ContentRegistry reg, HabitView h) {
        Map<String, ProfParams> out = new LinkedHashMap<>();
        for (String id : SKILLS) out.put(id, mount(reg, h, id));
        return out;
    }

    /** 一个技巧的挂载参数（见类注释） */
    public static ProfParams mount(ContentRegistry reg, HabitView h, String id) {
        SkillDef d = reg.skill(id);
        String atom = Proficiency.atoms(id, d).getFirst();
        double raw = h.num("tier." + atom, Double.NaN);
        if (Double.isNaN(raw)) return d.tier(String.valueOf(d.maxTier));
        double x = Math.max(0, Math.min(d.maxTier, raw));
        if (x < 1) return null;
        return TierLerp.at(t -> d.tier(String.valueOf(t)), x);
    }
}
