package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import java.util.List;
import java.util.Locale;

/**
 * 人物表（design/squad_templates.md §2.2）：有固定名、全服唯一、可以进模板人物位的单位。每行 = 规格（UnitSpec：id、固定名、习惯层、kit）、阵营、计数上限；
 * 生成一律走 NullArmy.spawnPerson（NULL 兵、指挥官大脑）。具名角色往这里登记，模板、补兵、唯一性、界面都只认 id 与固定名
 */
public final class SquadPersons {
    public record Person(UnitSpec spec, String faction, int cap, String capLabel) {
        public String id() {
            return spec.placement().account();
        }

        public String name() {
            return spec.name();
        }

    }

    public static final List<Person> ALL = all();
    public static final UnitSpec SLICEE = required(UnitSpec.SLICEE_ID);
    public static final UnitSpec UNDERSCORE = required(UnitSpec.UNDERSCORE_ID);

    /**
     * 各阵营文件 persons 里写了规格的人物（design/army_model.md §4.1、S5.1：人物从阵营文件建；NULL 的 slicee / underscore 也在这里，作者 11-20）。
     * 阵营只在 ContentRegistry 已加载的里面找（同命令树与首领 kit 的枚举）；人物 id 与固定名全服唯一，重复的后一个丢掉
     */
    private static List<Person> all() {
        List<Person> out = new java.util.ArrayList<>();
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (FactionDefs.PersonDef d : FactionDefs.persons(faction)) {
                if (out.stream().anyMatch(p -> p.id().equals(d.id()) || p.name().equalsIgnoreCase(d.name()))) continue;
                String ref = "preset:person:" + d.name();
                UnitSpec spec = Players.preview(ref).at(new io.github.noncontextual.playerecho.unit.Placement(null, false, ref, null,
                            io.github.noncontextual.playerecho.unit.Position.Treatment.aux(d.id()), false));
                out.add(new Person(spec, faction, NullArmy.MAX_FIGHTERS, d.capLabel()));
            }
        return List.copyOf(out);
    }

    private static UnitSpec required(String id) {
        Person person = byId(id);
        if (person == null) throw new IllegalStateException("Missing person in faction files: " + id);
        return person.spec();
    }

    private SquadPersons() {}

    public static Person byId(String id) {
        for (Person p : ALL) if (p.id().equals(id)) return p;
        return null;
    }

    /** 名字是人物表里某行的固定名（不分大小写）→ 那一行；否则 null（判定规则 §2.2） */
    public static Person byName(String name) {
        for (Person p : ALL) if (p.name().equalsIgnoreCase(name)) return p;
        return null;
    }

    /** 任何个体卡的固定名（人物表、外援与导入人物、首领 kit 的那名玩家；不分大小写）：随机名不得与它相同（generation_1206 §1.1 硬约束，G1.3） */
    public static boolean fixedName(String name) {
        return name != null && FixedNames.ALL.contains(name.toLowerCase(Locale.ROOT));
    }

    private static final class FixedNames {
        static final java.util.Set<String> ALL = build();

        private static java.util.Set<String> build() {
            java.util.Set<String> out = new java.util.HashSet<>();
            for (Person p : SquadPersons.ALL) if (p.name() != null) out.add(p.name().toLowerCase(Locale.ROOT));
            for (var b : PresetCatalog.bots().values()) if (b.nick() != null) out.add(b.nick().toLowerCase(Locale.ROOT));
            return java.util.Set.copyOf(out);
        }
    }

    public static List<Person> of(String faction) {
        return ALL.stream().filter(p -> p.faction().equals(faction)).toList();
    }
}
