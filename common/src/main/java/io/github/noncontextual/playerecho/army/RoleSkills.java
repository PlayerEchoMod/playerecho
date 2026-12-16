package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.brain.data.ContentRegistry;

import java.util.List;

/**
 * 特殊角色在场时自动释放的技能（docs/design/special_role_autoskills_1210.md）：定义表。
 * 开关存在 LeaderArmy.roleSkills（缺省全关）；首领面板右上角子页按本表渲染；执行在 boss/UnderscoreCannon（角色自己放）
 */
public final class RoleSkills {
    private RoleSkills() {}

    /** key = 「角色:技能」，存档与命令都用它 */
    public record Skill(String key, String faction, String role, String label, String note) {}

    public static final String WITHER = "underscore:witherCannon", MOBS = "underscore:mobOrbital";

    static final List<Skill> ALL = List.of(
            new Skill(WITHER, ContentRegistry.NULL, "_________", "凋零炮", "首次锁定有效目标 2.5 分钟后才放；每波发数为面板模板的一半，会炸门"),
            new Skill(MOBS, ContentRegistry.NULL, "_________", "怪物轨道炮", "按怪物轨道炮的冷却与射程，对 _________ 锁定的敌人投放"));

    /** 这支军队可配置的特殊角色自动技能（本期只有 NULL 阵营的 _________；其余阵营为空） */
    public static List<Skill> of(LeaderArmy army) {
        String faction = army.era() == null ? army.faction : army.era().faction();
        return ALL.stream().filter(s -> s.faction().equals(faction)).toList();
    }

    public static boolean known(String key) {
        return ALL.stream().anyMatch(s -> s.key().equals(key));
    }

    public static Skill byKey(String key) {
        return ALL.stream().filter(s -> s.key().equals(key)).findFirst().orElse(null);
    }
}
